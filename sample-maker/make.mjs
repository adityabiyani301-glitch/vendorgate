// Makes the made-up test files for other countries and languages: node make.mjs <empty work folder> [only these numbers, such as 03,13]
// Needs Google Chrome and Microsoft Word. Writes the files to test-data, and what the app needs to backend/src.
import { execFileSync, spawn } from 'node:child_process'
import fs from 'node:fs'
import path from 'node:path'
import { CASES } from './cases.mjs'
import { CSS, bankPaper, billPaper, form, gstPaper, gstShown, panPaper, pictures, taxPaper, wordForm } from './pages.mjs'

const root = path.resolve(import.meta.dirname, '..'), work = path.resolve(process.argv[2]), only = process.argv[3]?.split(',')
const target = path.join(root, 'test-data', '9-foreign-and-languages')
fs.mkdirSync(work, { recursive: true })

// ---------------------------------------------------------------- Chrome
const wait = (ms) => new Promise((r) => setTimeout(r, ms)), browsers = []

/** Every worker has its own Chrome, because Chrome takes no pictures of a tab that is behind another one. */
async function tab(no) {
  const port = 9371 + no
  browsers.push(spawn('C:/Program Files/Google/Chrome/Application/chrome.exe', ['--headless=new', '--disable-gpu', '--no-first-run', '--allow-file-access-from-files', `--remote-debugging-port=${port}`, `--user-data-dir=${work}/chrome-${no}`, 'about:blank']))
  let t
  for (let i = 0; i < 80 && !t; i++) try { t = (await (await fetch(`http://localhost:${port}/json`)).json()).find((p) => p.type === 'page') } catch { await wait(250) }
  const ws = new WebSocket(t.webSocketDebuggerUrl), open = {}
  await new Promise((r) => (ws.onopen = r))
  let n = 0
  ws.onmessage = (e) => { const m = JSON.parse(e.data); if (m.id) { m.error ? open[m.id].no(new Error(m.error.message)) : open[m.id].yes(m.result); delete open[m.id] } }
  const send = (method, params = {}) => new Promise((yes, no) => { open[++n] = { yes, no }; const mine = n; setTimeout(() => open[mine] && no(new Error('Chrome did not answer: ' + method)), 30000).unref(); ws.send(JSON.stringify({ id: n, method, params })) })
  let file = 0
  const me = `${work}/tab-${no}`
  const show = async (html) => {
    const f = `${me}-${++file}.html`
    fs.writeFileSync(f, `<!doctype html><meta charset="utf-8"><style>${CSS}</style>${html}`)
    await send('Page.navigate', { url: 'file:///' + f.replace(/\\/g, '/') })
    for (let i = 0; i < 100; i++) {
      const r = await send('Runtime.evaluate', { awaitPromise: true, returnByValue: true, expression: `(async()=>{if(document.readyState!=='complete'||!location.href.endsWith('-${file}.html'))return false;await document.fonts.ready;await Promise.all([...document.images].map(i=>i.decode()));
        for(const c of document.querySelectorAll('canvas.shown')){const g=c.getContext('2d');g.fillStyle='#fff';g.fillRect(0,0,760,52);g.fillStyle='#1c1c1c';g.font="700 31px 'Segoe UI'";g.fillText(c.dataset.text,0,37)}
        return [...document.querySelectorAll('.page')].filter(p=>{const n=p.querySelector('.note');return n&&[...p.querySelectorAll('*')].some(e=>e!==n&&e.tagName!=='HR'&&!(e.style.position==='absolute'&&e.style.inset)&&(e.getBoundingClientRect().bottom>n.getBoundingClientRect().top||e.getBoundingClientRect().right>p.getBoundingClientRect().right+1))}).length?'too full':'ok'})()` })
      if (r.result?.value === 'too full') tooFull.push(f)
      if (r.result?.value) return
      await wait(40)
    }
    throw new Error('page did not load')
  }
  return {
    async pdf(html, wide) {
      await show(html)
      const r = await send('Page.printToPDF', { printBackground: true, paperWidth: wide ? 11.69 : 8.27, paperHeight: wide ? 8.27 : 11.69, marginTop: 0, marginBottom: 0, marginLeft: 0, marginRight: 0, preferCSSPageSize: false })
      return Buffer.from(r.data, 'base64')
    },
    async picture(html, w, h, scale, type, quality) {
      await show(html)
      const r = await send('Page.captureScreenshot', { format: type, ...(type === 'jpeg' ? { quality } : {}), captureBeyondViewport: true, clip: { x: 0, y: 0, width: w, height: h, scale } })
      return Buffer.from(r.data, 'base64')
    },
  }
}

const url = (type, bytes) => `data:image/${type};base64,${bytes.toString('base64')}`
const speckle = (x, strong) => `<svg style="position:absolute;inset:0;width:100%;height:100%;opacity:${strong};mix-blend-mode:multiply"><filter id="n"><feTurbulence type="fractalNoise" baseFrequency=".8" numOctaves="2" seed="${x.n}"/><feColorMatrix values="0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 -7 4.2"/></filter><rect width="100%" height="100%" filter="url(#n)"/></svg>`

/** A sheet that went through an office scanner: grey, slightly crooked, with dust. */
const scanned = (x, sheet, w, h) => `<div style="position:relative;width:${w}px;height:${h}px;overflow:hidden;background:#f3f2ee"><img src="${sheet}" style="width:${w}px;transform:rotate(${(x.n % 2 ? 1 : -1) * 0.8}deg) scale(.985);filter:grayscale(1) contrast(1.12) blur(.35px)">${speckle(x, 0.22)}</div>`

/** A sheet on a desk, photographed with a phone. */
const photographed = (x, sheet, w, h) => `<div style="position:relative;width:${w + 160}px;height:${h + 170}px;overflow:hidden;background:repeating-linear-gradient(92deg,#8a6a4a 0 22px,#7f6043 22px 47px,#91714f 47px 61px);perspective:2600px"><img src="${sheet}" style="position:absolute;left:80px;top:85px;width:${w}px;transform:rotateX(${3 + (x.n % 3)}deg) rotate(${(x.n % 2 ? 1 : -1) * 1.6}deg);box-shadow:0 14px 40px #0009;filter:brightness(.95) ${x.blur ? 'blur(6.5px) contrast(.8)' : 'blur(.4px)'}">
  <div style="position:absolute;inset:0;background:linear-gradient(${115 + x.n * 3}deg,#fff3 0,#0000 38%,#0005 100%)"></div>${speckle(x, 0.12)}</div>`

// ------------------------------------------------------- what is on a paper

const LANG = (x, english) => (english ? 'English' : x.words.language)
const clean = (o) => Object.fromEntries(Object.entries(o).filter(([, v]) => v != null))
const PAPERS = {
  form: [form, (x) => { const f = x.form, w = x.words; return ['REGISTRATION_FORM', { requestType: x.kind ? 'Change to existing details' : 'New vendor', legalName: f.legalName, entityType: f.entityType, address: f.address, state: f.state, pan: f.pan, gstin: f.gstin, msme: f.msme, contactName: f.contactName, email: f.email, phone: f.phone,
    bankName: f.bankName, accountHolder: f.accountHolder, accountNumber: f.accountNumber, ifsc: f.ifsc, language: w.language, country: x.country.english, taxNumber: f.taxNumber, bankCode: f.bankCode, date: f.date, declaration: x.declared ? 'yes' : 'no', signed: x.signed ? 'yes' : 'no', stamped: x.stamped ? 'yes' : 'no' }] }],
  tax: [taxPaper, (x) => ['TAX_DOCUMENT', { legalName: x.tax.legalName, entityType: x.tax.entityType, address: x.tax.address, language: LANG(x), country: x.country.english, taxNumber: x.tax.taxNumber }]],
  gst: [gstPaper, (x) => ['GST_CERTIFICATE', { legalName: x.gst.legalName, gstin: x.gst.gstin, address: gstShown(x).address, state: x.v.state, language: LANG(x, x.gst.english), country: 'India' }]],
  pan: [panPaper, (x) => ['PAN_CARD', { legalName: x.pan.legalName, pan: x.pan.pan, language: LANG(x, x.pan.english), country: 'India' }]],
  bank: [bankPaper, (x) => ['BANK_PROOF', { accountHolder: x.bank.accountHolder, accountNumber: x.bank.accountNumber, bankCode: x.bank.bankCode, ifsc: x.bank.ifsc, bankName: x.bank.bankName, language: LANG(x), country: x.country.english }]],
  bill: [billPaper, (x) => ['OTHER', { legalName: x.v.legalName, address: x.v.address, language: x.words.language, country: x.country.english }, 'an electricity bill']],
}
const FILE = { form: 'form', tax: 'tax-paper', gst: 'gst-certificate', pan: 'pan', bank: 'bank-paper', bill: 'electricity-bill' }
const truth = {}
const know = (x, name, papers) => {
  truth[name.replace(/\.\w+$/, '')] = papers.map((p, i) => { const [type, fields, note] = PAPERS[p][1](x); return { type, page: i + 1, legibility: x.blur ? 'unreadable' : 'good', note: note ?? null, ...clean(fields) } })
}

const words = [] // Word files are made together at the end, because starting Word is slow

async function make(x, t, folder, name) {
  const wide = x.look[0] === 'dense', size = (p) => (p === 'form' && wide ? [1122, 793] : [794, 1122])
  const sheet = (p) => PAPERS[p][0](x)
  const photo = async (p, how, quality) => {
    const [w, h] = size(p), flat = await t.picture(sheet(p), w, h, 2, 'png'), html = how(x, url('png', flat), w, h)
    return how === photographed ? t.picture(html, w + 160, h + 170, 1.6, 'jpeg', quality) : t.picture(html, w, h, 1.7, 'jpeg', quality)
  }
  if (x.out === 'pdf' || x.out === 'scan') {
    fs.mkdirSync(folder, { recursive: true })
    const parts = []
    for (const p of x.pages) {
      const isWide = p === 'form' && wide
      if (x.out === 'pdf') parts.push([sheet(p), isWide])
      else { const [w, h] = size(p); parts.push([`<section class="page ${isWide ? 'wide' : ''}" style="padding:0"><img src="${url('jpeg', await photo(p, scanned, 72))}" style="width:${w}px;height:${h}px;display:block"></section>`, isWide]) }
    }
    // Chrome prints one paper size per file, so a wide form is printed alone and joined afterwards.
    if (wide) {
      const pieces = [[parts[0][0], true], [parts.slice(1).map((p) => p[0]).join(''), false]], files = []
      for (const [html, w] of pieces) { const f = `${work}/${name}-${files.length}.pdf`; fs.writeFileSync(f, await t.pdf(html, w)); files.push(f) }
      joins.push([path.join(folder, name + '.pdf'), ...files])
    } else fs.writeFileSync(path.join(folder, name + '.pdf'), await t.pdf(parts.map((p) => p[0]).join(''), false))
    know(x, name, x.pages)
    return [name + '.pdf']
  }
  const dir = path.join(folder, name), files = []
  fs.mkdirSync(dir, { recursive: true })
  for (const [i, p] of x.pages.entries()) {
    const kind = x.out === 'photo' ? 'jpg' : x.out === 'png' ? 'png' : p === 'form' ? 'docx' : i % 2 ? 'png' : 'jpg', f = `${x.id}-${FILE[p]}.${kind}`
    if (kind === 'docx') {
      const pics = pictures(x), base = `${work}/${x.id}`
      fs.writeFileSync(`${base}-sign.png`, await t.picture(`<div>${pics.sign}</div>`, 215, 78, 3, 'png'))
      fs.writeFileSync(`${base}-stamp.png`, await t.picture(pics.stamp, 215, 92, 3, 'png'))
      fs.writeFileSync(`${base}-form.html`, '\ufeff' + wordForm(x, (k) => `${x.id}-${k}.png`))
      words.push([path.resolve(`${base}-form.html`), path.join(dir, f)])
    } else {
      const [w, h] = size(p)
      fs.writeFileSync(path.join(dir, f), kind === 'png' ? await t.picture(sheet(p), w, h, 1.6, 'png') : x.out === 'mixed' ? await t.picture(sheet(p), w, h, 1.7, 'jpeg', 82) : await photo(p, photographed, 74))
    }
    know(x, f, [p])
    files.push(f)
  }
  return files
}

// -------------------------------------------------------------------- run
process.on('exit', () => browsers.forEach((b) => b.kill()))
const tooFull = [], joins = [], todo = CASES.filter((x) => !only || only.includes(x.id)), sheet = [], started = Date.now()
if (!only) fs.rmSync(target, { recursive: true, force: true })
const queue = [...todo]
await Promise.all([1, 2, 3, 4].map(async (no) => {
  const t = await tab(no)
  for (let x; (x = queue.shift());) {
    const name = `${x.id}-${x.words.language.toLowerCase()}-${x.look[0]}`, files = await make(x, t, path.join(target, x.group), name)
    let corrected = ''
    if (x.corrected) { corrected = `${x.id}-corrected.pdf`; await make(x.corrected, t, path.join(target, 'corrected-files'), `${x.id}-corrected`) }
    sheet.push({ x, name, files, corrected })
  }
}))
browsers.forEach((b) => b.kill())
if (tooFull.length) console.log('These pages do not fit on the paper:', tooFull)
if (joins.length) execFileSync('D:/dev-tools/java/jdk-25/bin/java', ['-cp', process.env.PDFBOX, path.join(import.meta.dirname, 'Join.java'), ...joins.flatMap((j) => [...j, ';'])], { stdio: 'inherit' })
if (words.length) {
  const list = `${work}/word.txt`
  fs.writeFileSync(list, '\ufeff' + words.map((w) => w.join('|')).join('\r\n'))
  execFileSync('powershell', ['-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', path.join(import.meta.dirname, 'word.ps1'), list], { stdio: 'inherit' })
}
if (only) process.exit(0)

// ------------------------------------------- checklist, records and answers
sheet.sort((a, b) => a.x.n - b.x.n)
const HOW = { pdf: 'PDF', scan: 'Scanned PDF', photo: 'Phone photos (JPEG)', png: 'Pictures (PNG)', mixed: 'Word, PNG and JPEG' }
const csv = [['No', 'Folder', 'File or folder to upload', 'Language', 'Country', 'Form design', 'Format', 'Situation', 'Expected status', 'What to look for', 'Email in Mailboxes', 'Corrected file to send back', 'My result'],
  ...sheet.map(({ x, name, files, corrected }) => [x.id, x.group, files.length > 1 || x.out !== 'pdf' && x.out !== 'scan' ? `${name}\\ (upload all ${files.length} files together)` : files[0], x.words.language, x.country.english, x.look[0], HOW[x.out], x.situation, x.status, x.expect, x.mail, corrected, ''])]
fs.writeFileSync(path.join(target, 'foreign-checklist.csv'), '\ufeff' + csv.map((r) => r.map((c) => `"${String(c).replace(/"/g, '""')}"`).join(',')).join('\r\n') + '\r\n')

const vendor = (x, more = {}) => clean({ code: x.v.code, legalName: x.v.legalName, entityType: x.v.entityType, pan: x.v.pan, gstin: x.v.gstin, state: x.v.state, address: x.v.address, contactName: x.v.contactName, email: x.v.email, phone: x.v.phone, bankName: x.v.bankName,
  accountHolder: x.v.accountHolder, accountNumber: x.v.accountNumber, ifsc: x.v.ifsc, country: x.india ? null : x.country.english, taxNumber: x.v.taxNumber, bankCode: x.v.bankCode, ...more })
const world = { vendors: [], applicants: [], taxRegistry: [], bankRegistry: [], blocklist: [] }
for (const x of CASES) {
  if (x.onFile === 'vendor') world.vendors.push(vendor(x, { code: x.v.code.replace('R-', 'V-') }))
  if (x.onFile === 'applicant') world.applicants.push(vendor(x))
  if (x.sharedWith) world.vendors.push(vendor(x, { code: 'V-F900', legalName: 'Brindlecott Sample Foods Ltd', taxNumber: 'GB012345612', accountHolder: 'Brindlecott Sample Foods Ltd', email: 'accounts@brindlecott-foods.example', phone: '+44 00000 20900', address: '61 Example Lane, Exampleton, ZZ9 9ZZ' }))
  if (x.taxRecord) world.taxRegistry.push(clean({ country: x.india ? null : x.country.english, number: x.v.taxNumber ?? x.v.gstin, pan: x.v.pan, state: x.v.state, ...x.taxRecord }))
  if (x.bankRecord) for (const account of new Set([x.v.accountNumber, ...(x.kind ? [x.form.accountNumber] : [])])) world.bankRegistry.push(clean({ india: x.india || null, account, code: x.v.bankCode ?? x.v.ifsc, holderName: x.bankRecord.holderName, bankName: x.v.bankName }))
  if (x.blocked) world.blocklist.push({ kind: 'ACCOUNT', value: x.v.accountNumber, reason: x.blocked })
}
const lines = (o) => '{\n' + Object.entries(o).map(([k, v]) => `"${k}": [\n${v.map((r) => JSON.stringify(r)).join(',\n')}\n]`).join(',\n') + '\n}\n'
fs.writeFileSync(path.join(root, 'backend/src/main/resources/abroad.json'), lines(world))
fs.writeFileSync(path.join(root, 'backend/src/test/resources/abroad-answers.json'), JSON.stringify({ papers: truth, cases: sheet.map(({ x, name, files, corrected }) => ({ id: x.id, folder: x.group, name, files, alone: x.out === 'pdf' || x.out === 'scan', corrected, status: x.status, stops: x.stops, expect: x.expect, mail: x.mail })) }, null, 1))
console.log(`${sheet.length} cases in ${Math.round((Date.now() - started) / 1000)} s`)

// The same files for the download button on the website.
const zip = path.join(root, 'backend/src/main/resources/samples/foreign-test-cases.zip')
fs.mkdirSync(path.dirname(zip), { recursive: true })
fs.rmSync(zip, { force: true })
execFileSync('C:/Windows/System32/tar.exe', ['-a', '-c', '-f', zip, '-C', target, ...fs.readdirSync(target)])
