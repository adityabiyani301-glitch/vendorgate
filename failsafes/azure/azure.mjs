// node failsafes/azure/azure.mjs <step>     runs the website at Azure App Service as a second server, with the same database
//
// It needs the Azure tool from https://aka.ms/installazurecliwindows. Steps, one after the other:
//   login      opens the sign-in of Microsoft in the browser of this PC
//   look       says which subscription it is and in which regions it may be used
//   make       makes the server and an empty website on it
//   settings <file>   gives the website its settings. The keys are those in .env, and the address of the database is in the file. Prints no value
//   deploy <jar>      uploads the program and waits until it runs. Needed after every change of the website, because only Render takes those by itself
//   check      waits until it answers and compares it with the website at Render
import { execFile } from 'node:child_process'
import { randomBytes } from 'node:crypto'
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const HERE = dirname(fileURLToPath(import.meta.url)), PROJECT = resolve(HERE, '../..'), OWN = mkdtempSync(join(tmpdir(), 'azure-'))
const GROUP = 'sentinel', PLAN = 'sentinel-plan', NAME = 'sentinel-vendor-onboarding', RENDER = 'https://sentinel-vendor-onboarding.onrender.com', HOME = process.env.HOME_URL ?? `https://${NAME}.azurewebsites.net`
/** The Python that belongs to the Azure tool. It is asked directly, because a command file would take some signs in a value for its own. */
const PYTHON = process.env.AZ_PYTHON ?? 'C:/Program Files/Microsoft SDKs/Azure/CLI2/python.exe'
const clock = () => new Date().toLocaleTimeString('en-GB')
const env = { ...process.env, AZ_INSTALLER: 'MSI', AZURE_CORE_COLLECT_TELEMETRY: 'false', AZURE_CORE_NO_COLOR: 'true', AZURE_CORE_LOGIN_EXPERIENCE_V2: 'off', AZURE_CORE_ENABLE_BROKER_ON_WINDOWS: 'false', PYTHONUTF8: '1' }
/** Runs the Azure tool without a shell, so that no sign in a value is taken for something else. */
const run = (args) => new Promise((done, fail) => execFile(PYTHON, ['-IBm', 'azure.cli', ...args], { env, maxBuffer: 1 << 28 },
  (e, out, err) => e ? fail(new Error((err || e.message).replace(/\s+/g, ' ').trim())) : done(out.trim())))
const az = async (...args) => { const out = await run([...args, '--only-show-errors', '-o', 'json']); return out ? JSON.parse(out) : null }
const get = async (home, path, ms = 60000) => { const r = await fetch(home + path, { signal: AbortSignal.timeout(ms) }); return { status: r.status, body: Buffer.from(await r.arrayBuffer()) } }
const pause = (ms) => new Promise((go) => setTimeout(go, ms))
/** When the program that answers was started, or nothing when none answers. */
const started = () => get(HOME, '/api/version', 20000).then((r) => JSON.parse(r.body).started).catch(() => undefined)
const short = (e) => e.message.replace(/^.*?(ERROR: |\()/, '$1').slice(0, 330)

/** What a new student subscription may use. Azure keeps the list in a policy with changing names, so every list of places in it counts. */
async function regions() {
  const found = new Set()
  for (const p of await az('policy', 'assignment', 'list')) for (const [k, v] of Object.entries(p.parameters ?? {})) if (/location|region/i.test(k) && Array.isArray(v?.value)) v.value.forEach((r) => found.add(String(r).toLowerCase().replace(/\s/g, '')))
  // The nearest to the database in Singapore comes first.
  const near = ['southeastasia', 'malaysiawest', 'indonesiacentral', 'centralindia', 'southindia', 'eastasia', 'koreacentral', 'japaneast', 'japanwest', 'australiaeast', 'uaenorth', 'westeurope', 'swedencentral', 'germanywestcentral', 'francecentral', 'northeurope', 'eastus2', 'eastus', 'centralus', 'westus2', 'canadacentral']
  const all = found.size ? [...found] : near
  return { known: found.size > 0, list: all.sort((a, b) => (near.indexOf(a) + 1 || 99) - (near.indexOf(b) + 1 || 99)) }
}

const steps = {
  async login() {
    const subs = await az('login')
    for (const s of subs) console.log(`${s.name} | ${s.state} | ${s.isDefault ? 'chosen' : ''}`)
  },
  async look() {
    const s = await az('account', 'show'); console.log('subscription:', s.name, '|', s.state)
    const r = await regions(); console.log(r.known ? 'allowed regions:' : 'no list of allowed regions, so these are tried:', r.list.join(', '))
    console.log('websites are', (await az('provider', 'show', '-n', 'Microsoft.Web').catch(() => null))?.registrationState ?? 'not known')
  },
  async make() {
    console.log(clock(), 'switching websites on for this subscription'); await az('provider', 'register', '-n', 'Microsoft.Web', '--wait')
    const { list } = await regions(); let at
    if (await az('group', 'exists', '-n', GROUP) !== true) for (const r of list) try { await az('group', 'create', '-n', GROUP, '-l', r); console.log(clock(), 'group in', r); break } catch (e) { console.log(clock(), 'no group in', r, '|', short(e)) }
    const old = (await az('appservice', 'plan', 'list', '-g', GROUP)).find((p) => p.name === PLAN); if (old) at = old.location
    // B1 costs about 12 dollars of the 100 in a month and never sleeps. F1 is free and has only one hour of work a day.
    for (const sku of ['B1', 'F1']) for (const r of list) if (!at) try { await az('appservice', 'plan', 'create', '-g', GROUP, '-n', PLAN, '--is-linux', '--sku', sku, '-l', r); at = r; console.log(clock(), 'server', sku, 'in', r) } catch (e) { console.log(clock(), 'no', sku, 'in', r, '|', short(e)) }
    if (!at) throw new Error('No region gave a server')
    if (!(await az('webapp', 'list', '-g', GROUP)).some((w) => w.name === NAME)) await az('webapp', 'create', '-g', GROUP, '-p', PLAN, '-n', NAME, '--runtime', 'JAVA:25-java25', '--https-only', 'true')
    const w = await az('webapp', 'show', '-g', GROUP, '-n', NAME); console.log(clock(), 'website', w.defaultHostName, '|', w.siteConfig?.linuxFxVersion ?? w.linuxFxVersion, '|', w.state)
    const basic = (await az('appservice', 'plan', 'show', '-g', GROUP, '-n', PLAN)).sku.name !== 'F1'
    writeFileSync(join(OWN, 'health.json'), JSON.stringify({ healthCheckPath: '/actuator/health' }))
    await az('webapp', 'config', 'set', '-g', GROUP, '-n', NAME, '--startup-file', '/home/site/scripts/startup.sh', '--always-on', String(basic), '--ftps-state', 'Disabled', '--http20-enabled', 'true', '--generic-configurations', '@' + join(OWN, 'health.json'))
    await az('webapp', 'log', 'config', '-g', GROUP, '-n', NAME, '--docker-container-logging', 'filesystem'); console.log(clock(), 'made')
  },
  async settings(source) {
    const own = Object.fromEntries(readFileSync(join(PROJECT, '.env'), 'utf8').split(/\r?\n/).filter((l) => /^\s*[A-Z_]+=/.test(l)).map((l) => { const i = l.indexOf('='); return [l.slice(0, i).trim(), l.slice(i + 1).trim().replace(/^(["'])(.*)\1$/, '$2')] }))
    const database = [...new Set(readFileSync(source, 'utf8').match(/postgres(?:ql)?:\/\/[^\s"'<>]+\.neon\.tech[^\s"'<>]*/g) ?? [])]
    if (database.length !== 1) throw new Error(`${database.length} different addresses of a database in that file`)
    const before = new Set((await az('webapp', 'config', 'appsettings', 'list', '-g', GROUP, '-n', NAME)).map((s) => s.name))
    const values = {
      DATABASE_URL: database[0], GEMINI_API_KEY: own.GEMINI_API_KEY, BREVO_API_KEY: own.BREVO_API_KEY, MAIL_FROM: own.MAIL_FROM, MAIL_REDIRECT_TO: own.MAIL_REDIRECT_TO,
      GEMINI_MODEL: 'gemini-3.5-flash-lite', GEMINI_BACKUP_MODELS: 'gemini-3.1-flash-lite,gemini-3.5-flash', AI_DAILY_LIMIT: '500', PUBLIC_URL: HOME, OTHER_HOME: RENDER, WORKERS: '1', WEBSITES_CONTAINER_START_TIME_LIMIT: '900',
      // Without a PIN everybody could empty the database here. Nobody knows this one, so that only works at Render, with the PIN of the owner.
      ...(before.has('ADMIN_PIN') ? {} : { ADMIN_PIN: own.ADMIN_PIN || randomBytes(18).toString('hex') }),
    }
    const empty = Object.entries(values).filter(([, v]) => !v).map(([k]) => k); if (empty.length) throw new Error('No value for ' + empty)
    const file = join(OWN, 'settings.json')
    try { writeFileSync(file, JSON.stringify(Object.entries(values).map(([name, value]) => ({ name, value, slotSetting: false })))); await az('webapp', 'config', 'appsettings', 'set', '-g', GROUP, '-n', NAME, '--settings', '@' + file) } finally { rmSync(file, { force: true }) }
    console.log(clock(), 'set:', (await az('webapp', 'config', 'appsettings', 'list', '-g', GROUP, '-n', NAME)).map((s) => s.name).sort().join(', '))
  },
  async deploy(jar = join(PROJECT, 'backend/target/vendorgate.jar')) {
    const names = (await az('webapp', 'config', 'appsettings', 'list', '-g', GROUP, '-n', NAME)).filter((s) => s.value).map((s) => s.name)
    if (names.includes('DATABASE_URL') && !names.includes('ADMIN_PIN')) throw new Error('There is no PIN, so anybody could empty the database')
    const before = await started() ?? await pause(5000).then(started)
    await az('webapp', 'deploy', '-g', GROUP, '-n', NAME, '--type', 'startup', '--src-path', join(HERE, 'startup.sh'), '--restart', 'false', '--track-status', 'false'); console.log(clock(), 'startup file is there')
    await az('webapp', 'deploy', '-g', GROUP, '-n', NAME, '--type', 'jar', '--src-path', jar, '--restart', 'true', '--track-status', 'false'); console.log(clock(), 'program is there')
    // The older program answers until the new one is ready. That takes about two minutes.
    const t0 = Date.now(); for (let now; !now || now === before; now = await started()) { if (Date.now() - t0 > 540000) throw new Error('The new version did not start within nine minutes'); await pause(5000) }
    console.log(clock(), 'the new version runs')
  },
  async check() {
    const t0 = Date.now()
    for (;;) { const r = await get(HOME, '/actuator/health', 20000).catch((e) => ({ status: e.cause?.code ?? e.name })); if (r.status === 200) break; if (Date.now() - t0 > 540000) throw new Error('No answer after nine minutes, the last one was ' + r.status); await pause(5000) }
    console.log(clock(), 'it answers after', Math.round((Date.now() - t0) / 1000), 's'); const s = JSON.parse((await get(HOME, '/api/status')).body)
    console.log('PIN needed:', s.resetNeedsPin, '| AI', s.aiReady, '| email', s.emailReady, '| other home', s.otherHome, '| reserve', s.reserve); if (!s.resetNeedsPin) throw new Error('NO PIN')
    const sorted = (v) => Array.isArray(v) ? v.map(sorted) : v && typeof v === 'object' ? Object.fromEntries(Object.keys(v).sort().map((k) => [k, sorted(v[k])])) : v
    const cases = JSON.parse((await get(RENDER, '/api/cases?size=100')).body).rows, paths = ['/api/stats', '/api/cases?size=100', '/api/vendors', '/api/fraud-list', '/api/mailboxes', '/api/mailboxes/messages']
    for (const c of cases) { paths.push('/api/cases/' + c.id, `/api/cases/${c.id}/marks`, `/api/cases/${c.id}/report.pdf`); for (const f of JSON.parse((await get(RENDER, '/api/cases/' + c.id)).body).files) for (let n = 1; n <= f.pages; n++) paths.push(`/api/files/${f.id}/page/${n}`) }
    let same = 0; for (let i = 0; i < paths.length; i += 3) await Promise.all(paths.slice(i, i + 3).map(async (p) => { const [a, b] = await Promise.all([get(HOME, p), get(RENDER, p)]), json = a.body[0] === 123 || a.body[0] === 91, equal = a.status === 200 && (json ? JSON.stringify(sorted(JSON.parse(a.body))) === JSON.stringify(sorted(JSON.parse(b.body))) : a.body.equals(b.body) || (p.endsWith('.pdf') && Math.abs(a.body.length - b.body.length) < 200)); if (equal) same++; else console.log('NOT THE SAME', p.replace(/[0-9a-f]{8}-[0-9a-f-]{27}/, '<id>'), a.status, a.body.length, '/', b.status, b.body.length) }))
    console.log(clock(), paths.length, 'answers compared with Render,', same, 'the same')
  },
}
const [step, ...rest] = process.argv.slice(2)
if (!steps[step]) { console.log('Steps:', Object.keys(steps).join(', ')); process.exit(2) }
steps[step](...rest).catch((e) => { console.log(clock(), 'STOPPED:', e.message.slice(0, 900)); process.exitCode = 1 }).finally(() => rmSync(OWN, { recursive: true, force: true }))
