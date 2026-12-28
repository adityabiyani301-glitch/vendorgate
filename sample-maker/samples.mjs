// Makes what the buttons under "Try a sample" need: node samples.mjs <empty work folder>
// Needs Google Chrome. Writes the records of the sample vendors, and the two edge cases that are not on our own form.
// A file that is there already stays, because the saved answers of the AI belong to exactly that file. Delete it to draw it again.
// Our own form is drawn by the app itself, see SampleMaker in backend/src/test. The numbered samples are made by Numbered.java.
import { execFile } from 'node:child_process'
import fs from 'node:fs'
import path from 'node:path'
import { promisify } from 'node:util'
import { bank, indian, tax } from './numbers.mjs'
import { CSS, bankPaper, form, taxPaper } from './pages.mjs'
import { COUNTRIES, WORDS } from './words.mjs'

const work = path.resolve(process.argv[2]), out = path.resolve(import.meta.dirname, '../backend/src/main/resources/samples'), run = promisify(execFile)
fs.mkdirSync(work, { recursive: true })
fs.mkdirSync(path.join(out, 'edge'), { recursive: true })

// ------------------------------------------------- the vendors of the edge cases
const LETTER = { 'Private Limited': 'C', 'Public Limited': 'C', 'LLP / Partnership': 'F' }
/** The numbers start at 2500, where no other made-up business is. */
const edge = (no, name, type, stateCode, state, city, person) => {
  const [pan, gstin] = indian(500 + no, LETTER[type], name[0], stateCode), slug = name.split(' ')[0].toLowerCase(), [account, ifsc] = bank.IN('sample ' + slug)
  return { code: `R-E${String(no).padStart(2, '0')}`, legalName: name, entityType: type, pan, gstin, state, address: `${20 + no}, Sample Market Road, ${city}`, contactName: person, email: `accounts@${slug}.example`,
    phone: `+91 00000 5${String(4000 + no * 7)}`, bankName: 'Navdeep Demo Bank', accountHolder: name, accountNumber: account, ifsc }
}
const EDGE = [
  edge(1, 'Tamrelle Stationers Private Limited', 'Private Limited', '29', 'Karnataka', 'Bengaluru', 'Divya Testwala'),
  edge(2, 'Kovanta Print Works LLP', 'LLP / Partnership', '24', 'Gujarat', 'Ahmedabad', 'Chetan Demokar'),
  edge(3, 'Drumeesh Electricals Private Limited', 'Private Limited', '27', 'Maharashtra', 'Pune', 'Bela Sampleja'),
  edge(4, 'Palvetra Chemicals Limited', 'Public Limited', '36', 'Telangana', 'Hyderabad', 'Anil Namunekar'),
  edge(5, 'Ruvanya Textiles Private Limited', 'Private Limited', '33', 'Tamil Nadu', 'Chennai', 'Ekta Trialkar'),
  edge(6, 'Ostrelia Furniture LLP', 'LLP / Partnership', '08', 'Rajasthan', 'Jaipur', 'Naveen Protokar'),
  edge(7, 'Quintharo Media Private Limited', 'Private Limited', '09', 'Uttar Pradesh', 'Noida', 'Varsha Dummani'),
  edge(8, 'Senvorik Security Services Private Limited', 'Private Limited', '07', 'Delhi', 'New Delhi', 'Jatin Exampuri'),
  edge(10, 'Grevaldi Kitchens Private Limited', 'Private Limited', '27', 'Maharashtra', 'Pune', 'Gauri Fictori'),
  edge(11, 'Monsira Flowers Private Limited', 'Private Limited', '19', 'West Bengal', 'Kolkata', 'Tanvi Mockery'),
  edge(12, 'Fendrique Tools Private Limited', 'Private Limited', '29', 'Karnataka', 'Bengaluru', 'Sameer Testwala'),
  edge(13, 'Ondrivelle Handicrafts Private Limited', 'Private Limited', '29', 'Karnataka', 'Bengaluru', 'Gireesh Bahanewala')]
EDGE.find((v) => v.code === 'R-E11').address += ' - 700001'
// Nearly the address of F-0003 on the fraud list, and nearly its contact person as well.
EDGE.find((v) => v.code === 'R-E13').address = 'No. 218 Hollow Chambers, Pretend Cross Rd, Bangalore'
const by = (no) => EDGE.find((v) => v.code.endsWith(String(no).padStart(2, '0')))

const seed = 'wuqiao-taoci', [chineseAccount, chineseCode] = bank.CN(seed)
const CHINA = { code: 'R-E09', legalName: '雾桥样品陶瓷有限公司', entityType: '有限责任公司', address: '示例省样本市演示路58号', contactName: '范例文', email: `accounts@${seed}.example`, phone: '+86 00000 54063',
  bankName: COUNTRIES.CN.bank, accountHolder: '雾桥样品陶瓷有限公司', accountNumber: chineseAccount, country: 'China', taxNumber: tax.CN(seed), bankCode: chineseCode }

// ------------------------------------------------------ the numbered vendors
/** From the sample files 01 to 08 that the user has. All of them are made up, and the numbers are the ones on the papers. */
const numbered = (no, name, pan, gstin, state, address, person, slug, account) => ({ code: `R-S0${no}`, legalName: `${name} Private Limited`, entityType: 'Private Limited', pan, gstin, state, address, contactName: person, email: `accounts@${slug}.example.com`,
  phone: `+91 00000 0000${no}`, bankName: 'Sample Demo Bank', accountHolder: `${name} Private Limited`, accountNumber: account, ifsc: 'SDBK0001234' })
// 01 is in our records already, see World.GUESTS.
const NUMBERED = [
  numbered(2, 'Bluepeak Logistics', 'XXXCB0202B', '29XXXCB0202B1Z2', 'Karnataka', '22 Example Road, Bengaluru', 'Rohan Shetty', 'bluepeak', '900010002222'),
  numbered(3, 'Sundar Components', 'XXXCS0332C', '27XXXCS0332C1ZG', 'Maharashtra', '8 Placeholder Marg, Pune', 'Meera Kulkarni', 'sundar', '900010003333'),
  numbered(5, 'Tritan Trade Links', 'XXXCT0505E', '07XXXCT0505E1ZE', 'Delhi', '3 Example Block, New Delhi', 'Nitin Arora', 'tritan', '900010005555'),
  numbered(6, 'Palm Grove Foods', 'XXXCP0606F', '32XXXCP0606F1ZL', 'Kerala', '19 Sample Jetty Road, Kochi, 682001', 'Anju Thomas', 'palm', '900010006677'),
  numbered(7, 'Redwood Packaging', 'XXXCR0707G', '24XXXCR0707G1ZC', 'Gujarat', '77 Placeholder Estate, Ahmedabad', 'Hetal Shah', 'redwood', '900010006677')]

// ------------------------------------------------------------------ records
/** Nobody knows number 10, and number 7 never gets as far as our records. */
const known = [...NUMBERED, ...EDGE.filter((v) => !['R-E07', 'R-E10'].includes(v.code)), CHINA]
const records = {
  vendors: [],
  applicants: known,
  taxRegistry: known.map((v) => v.country ? { country: v.country, number: v.taxNumber, legalName: v.legalName, status: 'ACTIVE' }
    : { number: v.gstin, pan: v.pan, state: v.state, legalName: v.legalName, status: v.code === 'R-E04' ? 'CANCELLED' : 'ACTIVE' }),
  // Two of the numbered vendors give the same account. The bank knows it under the name of the first one.
  bankRegistry: known.filter((v) => v.code !== 'R-S07').map((v) => ({ ...(v.country ? {} : { india: true }), account: v.accountNumber, code: v.bankCode ?? v.ifsc, holderName: v.accountHolder, bankName: v.bankName })),
  blocklist: [{ kind: 'ACCOUNT', value: '900010005555', reason: 'Account linked to a confirmed fake-invoice case (fictional vendor: Vertex Global Traders).' }],
  // Whose signature and stamp we hold. Only for papers on our own form, because the app draws those itself.
  signatories: [1, 2, 3, 4, 5, 6, 8, 12].map((no) => by(no).pan),
}
const lines = (o) => '{\n' + Object.entries(o).map(([k, v]) => `"${k}": [\n${v.map((r) => JSON.stringify(r)).join(',\n')}\n]`).join(',\n') + '\n}\n'
fs.writeFileSync(path.join(out, 'records.json'), lines(records))
// Those two are only on paper, so the maker of the papers gets them from here.
fs.writeFileSync(path.join(work, 'on-paper-only.json'), JSON.stringify([by(7), by(10)]))

// --------------------------------------------- number 9: everything in Chinese
const china = { ...CHINA, date: '2026年12月16日' }
const x = { id: '59', n: 59, slug: seed, c: 'CN', look: ['sidebar', 'certificate', 'statement'], words: WORDS.zh, country: COUNTRIES.CN, india: false, v: china, form: { ...china }, tax: { ...china }, bank: { ...china }, kind: 0, signed: true, stamped: true, declared: true, blur: 0, pen: 59 }
const chinese = `<style>${CSS}@page{size:A4}.page:last-child{page-break-after:auto}</style>` + form(x) + taxPaper(x) + bankPaper(x)

// --------------------------------- number 11: a printed email instead of a form
const f = by(11), DATE = '17 December 2026', note = '<div class="made">Made-up test document. Not a real record and not issued by any authority.</div>'
const sign = () => {
  let d = 'M4 44', s = 11 * 7919
  const r = () => (s = (s * 16807) % 2147483647) / 2147483647
  for (let at = 10; at < 150; at += 14) d += ` C${at} ${r() * 46},${at + 8} ${20 + r() * 40},${at + 13} ${14 + r() * 34}`
  return `<svg width="170" height="64" viewBox="0 0 170 64"><path d="${d} q14 8 20 -6" fill="none" stroke="#1b2d7a" stroke-width="2.4" stroke-linecap="round"/></svg>`
}
const head = (a, b) => `<div style="display:flex;padding:1.2mm 0"><b style="width:24mm;color:#555">${a}</b><span>${b}</span></div>`, bullet = (a, b) => `<li style="margin:1.6mm 0">${a}: ${b}</li>`
const mail = `<style>@page{size:A4;margin:0}*{box-sizing:border-box}body{margin:0}.page{width:210mm;height:296.5mm;position:relative;overflow:hidden;page-break-after:always;font-family:Arial}.page:last-child{page-break-after:auto}.made{position:absolute;bottom:6mm;left:18mm;font:10px Arial;color:#666}</style>
  <section class="page" style="padding:14mm 18mm;font:14px/1.5 Calibri,Arial"><div style="display:flex;justify-content:space-between;font-size:11px;color:#777"><span>${DATE}, 09:42</span><span>Sample Mail - Printed message</span></div>
    <h2 style="border-bottom:2px solid #333;padding-bottom:3mm;margin:4mm 0 3mm;font-size:20px">Vendor registration: ${f.legalName}</h2>
    ${head('From', `${f.contactName} &lt;${f.email}&gt;`)}${head('To', 'Accounts team &lt;vendors@sample-buyer.example&gt;')}${head('Sent', `${DATE}, 09:40`)}${head('Attached', 'gst certificate, pan record, cheque (pages 2 to 4)')}<hr style="border:0;border-top:1px solid #bbb;margin:3mm 0 5mm">
    <p>Good morning,</p><p>we could not open your form on our computers, so I am sending you everything in this email. Please register us as a <b>new vendor</b>.</p>
    <p>We are <b>${f.legalName}</b>, a private limited company. Our registered address is ${f.address}, ${f.state}. For the taxes you need these two numbers:</p>
    <ul style="margin:2mm 0 4mm">${bullet('PAN', f.pan)}${bullet('GSTIN', f.gstin)}</ul>
    <p>We deliver flowers for offices and events. I look after all orders and bills myself. You reach me, ${f.contactName}, on ${f.phone} or at ${f.email}.</p>
    <p>And please pay our bills into this account:</p><ul style="margin:2mm 0 4mm">${bullet('Bank', f.bankName)}${bullet('Name on the account', f.accountHolder)}${bullet('Account number', f.accountNumber)}${bullet('IFSC', f.ifsc)}</ul>
    <p>We declare that all of these details are true and complete.</p><p style="margin-bottom:1mm">Kind regards,</p>${sign()}<div>${f.contactName}<br>Director, ${f.legalName}</div>${note}</section>
  <section class="page" style="font-family:Georgia,serif"><div style="border:4px solid #3c5a78;margin:14mm;padding:12mm;height:225mm"><h2 style="text-align:center;color:#3c5a78">GST Registration Certificate</h2>
    ${[['Registration number (GSTIN)', f.gstin], ['Legal name', f.legalName], ['Constitution of business', f.entityType], ['Principal place of business', f.address], ['State', f.state], ['Date of registration', '6 May 2021']].map(([a, b]) => `<p style="margin:8mm 0"><i>${a}</i><br><b style="font-size:18px">${b}</b></p>`).join('')}</div>${note}</section>
  <section class="page"><div style="margin:42mm auto;width:125mm;height:74mm;border-radius:10px;background:linear-gradient(120deg,#d9ead3,#fbe9d7);border:1px solid #9a9;padding:8mm"><b>PERMANENT ACCOUNT NUMBER RECORD</b><p style="margin-top:9mm">Name<br><b>${f.legalName.toUpperCase()}</b></p><p style="font:700 24px Consolas;letter-spacing:3px">${f.pan}</p></div>${note}</section>
  <section class="page"><div style="margin:34mm 12mm;height:82mm;background:#f2eef8;border:1px solid #98a;padding:7mm;position:relative"><b style="font-size:20px">${f.bankName}</b><span style="position:absolute;right:7mm">IFSC: ${f.ifsc}</span>
    <p style="margin-top:9mm">Pay ______________________________________________ or bearer</p><p style="font:700 20px Consolas">A/c No. ${f.accountNumber}</p><p style="position:absolute;right:7mm;bottom:5mm;text-align:right">For <b>${f.accountHolder}</b></p>
    <div style="position:absolute;left:35%;top:38%;transform:rotate(-14deg);font:700 34px Arial;color:#b33;border:solid #b33;border-width:2px 0;padding:0 24px">CANCELLED</div></div>${note}</section>`

// ------------------------------------------------------------------- drawing
const chrome = 'C:/Program Files/Google/Chrome/Application/chrome.exe'
console.log((await Promise.all([['09-wuqiao-taoci.pdf', chinese], ['11-monsira-flowers.pdf', mail]].filter(([file]) => !fs.existsSync(path.join(out, 'edge', file))).map(async ([file, body]) => {
  const html = path.join(work, file + '.html'), target = path.join(out, 'edge', file)
  fs.writeFileSync(html, `<!doctype html><meta charset="utf-8">${body}`)
  await run(chrome, ['--headless=new', '--disable-gpu', '--no-first-run', `--user-data-dir=${path.join(work, 'chrome-' + file.slice(0, 2))}`, '--virtual-time-budget=2500', '--no-pdf-header-footer', `--print-to-pdf=${target}`, 'file:///' + html.replace(/\\/g, '/')])
  return `${file} ${Math.round(fs.statSync(target).size / 1024)} KB`
}))).join('\n'))
