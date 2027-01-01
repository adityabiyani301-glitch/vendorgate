// node frontend/saved/make.mjs <folder> [address of the website]
//
// Makes a copy of the website that needs no server: the same pages, with the answers that the live website gives right now.
// It only reads there. The folder is then put online at GitHub, where the front door opens it when the live website is away.
import { cpSync, mkdirSync, readFileSync, readdirSync, rmSync, writeFileSync } from 'node:fs'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import react from '@vitejs/plugin-react'
import { build } from 'vite'

const HERE = dirname(fileURLToPath(import.meta.url)), ROOT = resolve(HERE, '../..')
const OUT = resolve(process.argv[2] ?? ''), LIVE = process.argv[3] ?? 'https://sentinel-vendor-onboarding.onrender.com'
/** The repository at GitHub is called sentinel, and its pages are in a folder of that name. */
const BASE = '/sentinel/saved/', TO = join(OUT, 'saved')
if (!process.argv[2]) throw new Error('Name the folder for the copy')

// ---------------------------------------------------------------- the answers

const write = (name, content) => {
  mkdirSync(dirname(join(TO, name)), { recursive: true })
  writeFileSync(join(TO, name), content)
}
async function get(path) {
  const r = await fetch(LIVE + path, { signal: AbortSignal.timeout(60000) })
  if (!r.ok) throw new Error(`${path} answers ${r.status}`)
  return r
}
const read = async (path) => (await get(path)).json()
/** Whoever has the link in an email can send papers for that vendor. So its key stays out of a folder that everybody can read. */
const writeAnswer = (name, value) => write(name, JSON.stringify(value).replace(/(\/respond\/)[0-9a-f]+/g, '$1…'))
const keep = async (path, name, type) => {
  const r = await get(path)
  if (!r.headers.get('content-type')?.startsWith(type)) throw new Error(`${path} is ${r.headers.get('content-type')}`)
  write(name, Buffer.from(await r.arrayBuffer()))
}
const pairs = async (keys, value) => Object.fromEntries(await Promise.all(keys.map(async (k) => [k, await value(k)])))

rmSync(TO, { recursive: true, force: true })
const at = new Date().toISOString()
const [status, stats, cases, vendors, countries, fraudList, mail, boxes] = await Promise.all(['/api/status', '/api/stats', '/api/cases?size=100', '/api/vendors', '/api/vendors/countries', '/api/fraud-list',
  '/api/mailboxes/messages?size=2000', '/api/mailboxes'].map(read))
if (cases.total > cases.rows.length || mail.total > mail.rows.length) throw new Error('There are more cases than a saved copy is made for')
if (stats.processing > 0 || stats.sorting.files > 0) throw new Error('A case is being checked. Try again in a minute')
const originals = {}
for (const { id } of cases.rows) { // one after the other, because the live website has little of a processor
  const detail = await read(`/api/cases/${id}`), runs = detail.runs.map((r) => r.id), of = (part) => read(`/api/cases/${id}/${part}`)
  const [marks, investigations, original, sheets, like] = await Promise.all([of('marks'), of('investigations'), of('original').catch(() => null),
    pairs(runs, (run) => of(`sheet?run=${run}`)), pairs(runs, (run) => of(`like?run=${run}`))])
  writeAnswer(`answers/cases/${id}.json`, { detail, marks, investigations, original, sheets, like })
  await keep(`/api/cases/${id}/report.pdf`, `reports/${id}.pdf`, 'application/pdf')
  for (const f of detail.files) {
    await keep(`/api/files/${f.id}`, `files/${f.id}.pdf`, 'application/pdf')
    for (let n = 1; n <= f.pages; n++) await keep(`/api/files/${f.id}/page/${n}`, `files/${f.id}-${n}.jpg`, 'image/jpeg')
    if (f.originalKind) await keep(`/api/files/${f.id}/original`, `files/${f.id}-original.${originals[f.id] = { WORD: 'docx', JPEG: 'jpg', PNG: 'png' }[f.originalKind]}`, 'application/')
  }
}
for (const v of fraudList.filter((v) => v.signed)) await keep(`/api/fraud-list/${v.code}/signature`, `signatures/${v.code}.png`, 'image/png')
writeAnswer('answers/lists.json', {
  status: { ...status, otherHome: '' }, stats, cases: cases.rows, vendors, countries, fraudList, mail: mail.rows, inbox: boxes.inbox,
  reasons: await pairs(stats.reasons.map((r) => r.title), async (title) => (await read(`/api/cases?size=100&reason=${encodeURIComponent(title)}`)).rows.map((c) => c.id)),
  histories: await pairs(vendors.filter((v) => v.changes > 0).map((v) => v.id), (v) => read(`/api/vendors/${v}/history`)),
  uploads: await pairs([...new Set(cases.rows.map((c) => c.batchId).filter(Boolean))], (b) => read(`/api/uploads/${b}`)),
})

// ------------------------------------------------------------------ the pages

/** What is different in the code of the website. When something of it is not there any more, this stops instead of making a copy that is half right. */
const CHANGES = {
  'src/api.ts': [['r = await fetch(url, init)', 'r = await ask(url, init)'], ['r = await fetch(url)', 'r = await ask(url)']],
  'src/FileList.tsx': [["await fetch('/api/preview'", "await ask('/api/preview'"]],
  'src/main.tsx': [
    ["import NewSubmission from './pages/NewSubmission'", "import { OnlyLive as NewSubmission, SavedNotice } from '../saved/pages'"],
    ['<BrowserRouter>', '<BrowserRouter basename={BASE.slice(0, -1)}>'],
    ['{data?.onReserve && <p className="notice">The main database is away at the moment. This is its reserve, so some cases can be missing here. They come back by themselves.</p>}', '<SavedNotice />']],
  // The vendor's own page needs the server, so the link in an email stays plain text.
  'src/ui.tsx': [["const own = i % 2 ? part.match(/^https?:\\/\\/[^/]+(\\/respond\\/[0-9a-f]+)/)?.[1] : null", 'const own = null']],
  'src/pages/Investigation.tsx': [['href={s.link}', 'href={where(s.link)}']],
}
const savedCopy = {
  name: 'saved-copy',
  enforce: 'pre',
  transform(code, id) {
    const file = id.split('?')[0].replaceAll('\\', '/').split('/frontend/')[1]
    if (!file?.startsWith('src/') || !/\.tsx?$/.test(file)) return null
    for (const [from, to] of CHANGES[file] ?? []) {
      if (code.split(from).length !== 2) throw new Error(`${file} has changed, so look at CHANGES in saved/make.mjs: ${from}`)
      code = code.replace(from, () => to)
    }
    code = code.replace(/\b(src|href)=\{(`\/api\/[^`]*`)\}/g, '$1={where($2)}').replaceAll('src="/brand/', `src="${BASE}brand/`)
    return { code: `import { ask, BASE, where } from '${'../'.repeat(file.split('/').length - 1)}saved/answers'\n${code}`, map: null }
  },
  transformIndexHtml: (html) => html.replaceAll('"/brand/', `"${BASE}brand/`),
}
await build({
  root: join(ROOT, 'frontend'), base: BASE, configFile: false, logLevel: 'warn', plugins: [savedCopy, react()],
  define: { __SAVED__: JSON.stringify({ at, live: LIVE, originals }) }, build: { outDir: TO, emptyOutDir: false },
})
cpSync(join(ROOT, 'backend/src/main/resources/public/brand'), join(TO, 'brand'), { recursive: true })
const page = readFileSync(join(TO, 'index.html'), 'utf8')
// An address inside the website is a folder of its own here, so it can be opened and loaded again like any other.
for (const path of ['new', 'vendors', 'fraud-list', 'mailboxes', 'rules', 'about', ...cases.rows.map((c) => `cases/${c.id}`)]) write(`${path}/index.html`, page)
// GitHub would leave out files that begin with an underscore.
writeFileSync(join(OUT, '.nojekyll'), '')
for (const file of readdirSync(join(ROOT, 'failsafes/front-door'))) cpSync(join(ROOT, 'failsafes/front-door', file), join(OUT, file))

console.log(`${cases.rows.length} cases, ${vendors.length} vendors, ${mail.rows.length} emails, as of ${at}`)
