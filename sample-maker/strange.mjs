// Makes forms in layouts that nobody expects, from made-up businesses that are in no record: node strange.mjs <empty work folder>
// Needs Google Chrome. Writes test-data/11-strange-layouts and the zip that the app adds to its test cases.
import { execFile, execFileSync } from 'node:child_process'
import fs from 'node:fs'
import path from 'node:path'
import { promisify } from 'node:util'
import { indian } from './numbers.mjs'

const root = path.resolve(import.meta.dirname, '..'), work = path.resolve(process.argv[2]), out = path.join(root, 'test-data', '11-strange-layouts'), run = promisify(execFile)
const only = process.argv[3]?.split(',')
fs.mkdirSync(work, { recursive: true })
fs.mkdirSync(out, { recursive: true })

// ---------------------------------------------------------------- businesses
const v = (n, name, o = {}) => {
  const letter = o.letter ?? 'C', state = o.stateCode ?? '27', [pan, gstin] = indian(300 + n, letter, name[0], state)
  return { n, name, pan, gstin, type: 'Private Limited', address: `${40 + n}, Sample Industrial Estate, Pune - 411001`, state: 'Maharashtra', person: 'Asha Testwala', mail: `accounts@${name.toLowerCase().replace(/ (private limited|llp)$/, '').replace(/\W/g, '')}.example`,
    phone: `+91 00000 31${String(100 + n)}`, bank: 'Navdeep Demo Bank', holder: name, account: '9966' + String(10_000_019 + n * 7919), ifsc: 'ZNDB0000' + (300 + n), date: '18 December 2026', ...o }
}
const note = '<div class="made">Made-up test document. Not a real record and not issued by any authority.</div>'
const sign = (seed, color = '#1b2d7a') => {
  let d = 'M4 44', s = seed * 7919
  const r = () => (s = (s * 16807) % 2147483647) / 2147483647
  for (let x = 10; x < 150; x += 14) d += ` C${x} ${r() * 46},${x + 8} ${20 + r() * 40},${x + 13} ${14 + r() * 34}`
  return `<svg width="170" height="64" viewBox="0 0 170 64"><path d="${d} q14 8 20 -6" fill="none" stroke="${color}" stroke-width="2.4" stroke-linecap="round"/></svg>`
}

/** Certificate, PAN record and cheque, each on a page of its own. They always show the right details. */
const papers = (x) => `
  <section class="page" style="font-family:Georgia,serif"><div style="border:6px double #6b7f52;margin:12mm;padding:14mm;height:225mm"><h2 style="text-align:center">Certificate of GST Registration</h2>
    ${[['GSTIN', x.gstin], ['Legal name', x.name], ['Constitution', x.type], ['Principal place of business', x.address], ['State', x.state]].map(([a, b]) => `<p style="margin:9mm 0"><i>${a}</i><br><b style="font-size:19px">${b}</b></p>`).join('')}</div>${note}</section>
  <section class="page"><div style="margin:40mm auto;width:125mm;height:74mm;border-radius:10px;background:linear-gradient(120deg,#cfe3f3,#f3dfd0);padding:8mm"><b>PERMANENT ACCOUNT NUMBER RECORD</b><p style="margin-top:9mm">Name<br><b>${x.name.toUpperCase()}</b></p><p style="font:700 24px Consolas;letter-spacing:3px">${x.pan}</p></div>${note}</section>
  <section class="page"><div style="margin:30mm 12mm;height:82mm;background:#eaf3ee;border:1px solid #89a;padding:7mm;position:relative"><b style="font-size:20px">${x.bank}</b><span style="position:absolute;right:7mm">IFSC: ${x.ifsc}</span>
    <p style="margin-top:9mm">Pay ______________________________________________ or bearer</p><p style="font:700 20px Consolas">A/c No. ${x.account}</p><p style="position:absolute;right:7mm;bottom:5mm;text-align:right">For <b>${x.holder}</b></p>
    <div style="position:absolute;left:35%;top:38%;transform:rotate(-14deg);font:700 34px Arial;color:#b33;border:solid #b33;border-width:2px 0;padding:0 24px">CANCELLED</div></div>${note}</section>`

// ------------------------------------------------------------------- layouts
const files = {
  '01-a-letter-in-sentences.pdf': () => {
    const x = v(1, 'Zyntara Glassworks Private Limited')
    return `<section class="page" style="padding:24mm 26mm;font:16px/1.75 Georgia,serif"><p style="text-align:right">${x.date}</p><p>To the accounts department</p><p><b>Request to be registered as your vendor</b></p>
      <p>Dear Sir or Madam,</p><p>we, <b>${x.name.replace('Private', 'Privte')}</b>, a private limited company with our registered office at ${x.address}, in the state of ${x.state}, would like to supply glass to you.</p>
      <p>Our permanent account number is ${x.pan} and our goods and services tax number is ${x.gstin}. If you have a question, please ask for ${x.person}, who can be reached on +91 00000 3110 or by writing to ${x.mail}.</p>
      <p>Please pay us into our account ${x.account.slice(0, 7)}${(+x.account[7] + 1) % 10}${x.account.slice(8)} with ${x.bank}. The account is in the name of ${x.holder} and the branch has the IFSC ${x.ifsc}.</p>
      <p>We confirm that everything in this letter is true and complete.</p><p>Yours faithfully,</p>${sign(1)}<p>${x.person}<br>Director</p>${note}</section>` + papers(x)
  },
  '02-handwritten-on-lined-paper.jpg': () => {
    const x = v(12, 'Quillora Garments LLP', { letter: 'F', type: 'LLP / Partnership', person: 'Bhavin Demokar' }), row = (a, b) => `<div class="ln"><span>${a}</span> ${b}</div>`
    return { w: 900, h: 1270, html: `<div style="width:900px;height:1270px;background:repeating-linear-gradient(#fdfbf0 0 44px,#b9cfe6 44px 46px);position:relative;overflow:hidden;font:30px/46px 'Segoe Print','Ink Free',cursive;color:#20357f;padding:46px 40px 0 120px">
      <style>.ln{height:46px;white-space:nowrap}.ln span{color:#4a4a4a}</style><div style="position:absolute;left:96px;top:0;bottom:0;border-left:3px solid #e39b9b"></div>
      <div class="ln" style="text-decoration:underline">New vendor registration</div>${row('Firm:', x.name)}${row('Type:', 'LLP')}${row('Address:', '52, Sample Industrial Estate,')}<div class="ln" style="padding-left:150px">Pune - 411001</div>${row('State:', x.state)}
      ${row('PAN:', x.pan)}${row('GSTIN:', x.gstin)}${row('Contact:', x.person)}${row('Mobile:', x.phone)}${row('Mail:', 'quillora.garments@gmail')}<div class="ln"></div>
      ${row('Bank:', x.bank)}${row('A/c name:', x.holder)}${row('A/c no:', `<span style="color:#20357f;position:relative">990055512345<i style="position:absolute;left:-6px;right:-6px;top:20px;border-top:4px solid #20357f;transform:rotate(-2deg)"></i></span> ${x.account}`)}${row('IFSC:', x.ifsc)}<div class="ln"></div>
      <div class="ln">All of the above is true and complete. &#10003;</div>${row('Date:', '18.12.2026')}<div style="margin-top:8px">${sign(2)}</div><small style="font:12px Arial;color:#777;position:absolute;bottom:8px">Made-up test document. Not a real record.</small></div>` }
  },
  '03-a-chat-on-a-phone.png': () => {
    const x = v(3, 'Tamrind Kitchens Private Limited', { person: 'Meera Sampleja' }), me = (t) => `<div class="b me">${t}</div>`, them = (t) => `<div class="b">${t}</div>`
    return { w: 560, h: 1180, html: `<div style="width:560px;height:1180px;background:#e8e0d5;font:19px/1.4 'Segoe UI';overflow:hidden"><style>.b{background:#fff;border-radius:12px;padding:9px 14px;margin:9px 70px 0 14px;width:fit-content;box-shadow:0 1px 1px #0002}.me{background:#d6f5c8;margin:9px 14px 0 auto;max-width:400px}</style>
      <div style="background:#1f5d53;color:#fff;padding:16px 20px;font-weight:600">Tamrind Kitchens (new vendor)</div>
      ${me('Hello, please send me your details for the vendor registration')}${them('Sure 👍 Our company is ' + x.name)}${them('PAN ' + x.pan + '<br>GSTIN ' + x.gstin)}${me('Thanks. And the address?')}${them('We are in Pune, Maharashtra')}
      ${them('Our bank is ' + x.bank + '.<br>Account ' + x.account + '<br>IFSC ' + x.ifsc.replace('B0', 'BO') + '<br>in the name of ' + x.holder)}${me('Who can we call?')}${them('Me, ' + x.person + '. This number: ' + x.phone)}${me('Email?')}${them('I will send it later')}
      <div style="position:relative;top:14px;text-align:center;font-size:12px;color:#777">Made-up test document. Not a real record.</div></div>` }
  },
  '04-labels-under-the-lines.pdf': () => {
    const x = v(4, 'Wrenfield Pumps Private Limited', { person: 'Kavita Protokar' }), cell = (a, b, w) => `<div style="width:${w}%;padding-right:14px;margin-bottom:9mm"><div style="border-bottom:1px solid #222;height:25px;font:16px 'Courier New'">${b}</div><small style="font:10px Arial">${a}</small></div>`
    return `<section class="page" style="padding:18mm"><h2 style="border-bottom:4px solid #000">SUPPLIER INFORMATION</h2><div style="display:flex;flex-wrap:wrap;margin-top:10mm">
      ${cell('NAME (as shown on your income tax return)', x.name, 100)}${cell('BUSINESS NAME, if different from above', '', 100)}${cell('NUMBER AND STREET', '44, Sample Industrial Estate', 60)}${cell('CITY AND PIN CODE', 'Pune - 411001', 40)}${cell('STATE', 'Pune', 34)}${cell('ENTITY', 'Pvt Ltd company', 33)}${cell('PAN', x.pan, 33)}
      ${cell('GSTIN', x.gstin, 50)}${cell('NAME OF CONTACT', x.person, 50)}${cell('TELEPHONE', x.phone, 50)}${cell('EMAIL', x.mail, 50)}${cell('NAME OF FINANCIAL INSTITUTION', x.bank, 60)}${cell('IFSC', x.ifsc, 40)}${cell('ACCOUNT TITLE', x.holder, 60)}${cell('ACCOUNT NUMBER', x.account, 40)}</div>
      <p style="font-size:13px">Under penalty of law, I certify that the information on this page is correct and complete.</p><div style="display:flex;margin-top:22mm">${cell('SIGNATURE OF AUTHORISED PERSON', '', 60)}${cell('DATE', '18/12/2026', 40)}</div>${note}</section>` + papers(x)
  },
  '05-one-box-for-each-letter.pdf': () => {
    const x = v(5, 'Ombrix Paints Private Limited', { person: 'Harish Trialkar' }), comb = (a, b, n) => `<div style="margin:0 0 5mm"><div style="font:600 11px Arial;color:#a0360a">${a}</div><div style="display:flex">${[...b.toUpperCase().padEnd(n)].map((c) => `<span style="width:6.05mm;height:7.6mm;border:1px solid #e08a5e;margin-right:-1px;display:grid;place-items:center;font:15px Consolas">${c === ' ' ? '' : c}</span>`).join('')}</div></div>`
    const pan = x.pan.slice(0, 5) + x.pan[6] + x.pan[5] + x.pan.slice(7)
    return `<section class="page" style="padding:13mm 15mm"><div style="background:#e8743b;color:#fff;padding:4mm;font:700 20px Arial;margin-bottom:7mm">FORM V-7 &nbsp; VENDOR REGISTRATION &nbsp; (fill in capitals, one letter in each box)</div>
      ${comb('1. NAME OF THE BUSINESS', x.name, 30)}${comb('2. PAN', pan, 10)}${comb('3. GSTIN', x.gstin, 15)}${comb('4. ADDRESS', '45 Sample Industrial Estate Pune', 30)}${comb('5. STATE', x.state, 20)}${comb('6. PIN CODE', '41100', 6)}${comb('7. CONTACT PERSON', x.person, 26)}${comb('8. MOBILE', x.phone.replace('+91', '').replace(/ /g, ''), 10)}${comb('9. E-MAIL', x.mail, 30)}
      ${comb('10. BANK', x.bank, 26)}${comb('11. NAME ON THE ACCOUNT', x.holder, 30)}${comb('12. ACCOUNT NUMBER', x.account, 18)}${comb('13. IFSC', x.ifsc, 11)}<div style="display:flex;gap:16mm;align-items:end"><span style="font:13px Arial">&#9746; Private Limited &nbsp; &#9744; LLP &nbsp; &#9744; Proprietor<br><br>&#9746; I declare that all details are true.<br><br>Date: 18-12-2026</span><span>${sign(5)}<br><small>Signature</small></span></div>${note}</section>` + papers(x)
  },
  '06-a-spreadsheet-with-extra-lines.pdf': () => {
    const x = v(6, 'Nimbora Castings Private Limited', { person: 'Lokesh Mockery' })
    const rows = [['Vendor name', x.name], ['Legal status', x.type], ['Regd. office', x.address], ['State', x.state], ['PAN', x.pan], ['GSTIN', x.gstin], ['CIN', 'U27310MH2017PT30606'], ['Udyam no.', 'UDYAM-MH-26-0030606'], ['TAN', 'PNEN0306A'], ['Turnover last year', 'INR 4.2 crore'], ['Employees', '38'], ['ISO 9001 valid until', '30 June 2025'],
      ['Contact', x.person], ['Tel.', x.phone], ['E-mail', x.mail], ['Website', 'www.nimboracastings.example'], ['Bank', x.bank], ['Beneficiary', x.holder], ['Account', x.account], ['IFSC', x.ifsc], ['MICR', '41124001'], ['Payment terms', '45 days'], ['Goods', 'Grey iron castings'], ['Declared true by', x.person + ', 18 Dec 2026']]
    return `<section class="page" style="padding:12mm;font:13px Calibri,Arial"><table style="border-collapse:collapse;width:100%"><tr>${['', 'A', 'B', 'C'].map((c) => `<th style="background:#e6e6e6;border:1px solid #bbb;padding:2px">${c}</th>`).join('')}</tr>${rows.map(([a, b], i) => `<tr><td style="background:#e6e6e6;border:1px solid #bbb;width:9mm;text-align:center">${i + 1}</td><td style="border:1px solid #ccc;padding:5px;width:52mm">${a}</td><td style="border:1px solid #ccc;padding:5px">${b}</td><td style="border:1px solid #ccc;width:22mm"></td></tr>`).join('')}</table>
      <div style="margin-top:6mm">${sign(6)}<br>Signed</div>${note}</section>` + papers(x)
  },
  '07-photographed-upside-down.jpg': () => {
    const x = v(7, 'Velmont Textiles Private Limited', { person: 'Rekha Exampuri' })
    return { w: 900, h: 1240, html: `<div style="width:900px;height:1240px;background:#8a7a68;overflow:hidden"><div style="transform:rotate(178deg);width:800px;height:1130px;margin:48px;background:linear-gradient(160deg,#fff,#e9e6df);box-shadow:0 8px 30px #0008;padding:46px 56px;font:19px/1.35 'Times New Roman'"><h2 style="text-align:center">Vendor Data Sheet</h2>
      ${[['Name of firm', x.name], ['Constitution', x.type], ['Address', x.address], ['State', x.state], ['PAN', x.pan], ['GSTIN', x.gstin], ['Person to contact', x.person], ['Phone', '+91 00000 311'], ['E-mail', x.mail], ['Bank', x.bank], ['Account holder', x.holder], ['Account number', x.account], ['IFSC', x.ifsc]].map(([a, b]) => `<p style="margin:15px 0"><span style="display:inline-block;width:220px">${a}</span>: <b>${b}</b></p>`).join('')}
      <p>[x] We declare that these details are correct.</p><p>Date: ${x.date}</p><div style="display:flex;gap:120px">${sign(7)}<span style="border:3px solid #a33;color:#a33;border-radius:50%;width:104px;height:104px;display:grid;place-items:center;font:700 13px Arial;text-align:center;transform:rotate(-12deg)">VELMONT<br>TEXTILES<br>PUNE</span></div><small style="font-size:11px;color:#777">Made-up test document. Not a real record.</small></div></div>` }
  },
  '08-a-dark-poster.png': () => {
    const x = v(8, 'Aurelix Events Private Limited', { person: 'Farhan Fictori' }), box = (a, b) => `<div style="background:#2b2350;border-radius:18px;padding:16px 20px"><div style="font-size:13px;color:#b8a7ff;letter-spacing:2px">${a}</div><div style="font-size:21px;overflow-wrap:anywhere">${b}</div></div>`
    return { w: 1000, h: 1250, html: `<div style="width:1000px;height:1250px;background:radial-gradient(circle at 80% 10%,#6a3df0,#120d2b 60%);color:#fff;font:600 20px 'Segoe UI';padding:44px"><div style="font-size:46px">✦ ${x.name}</div><div style="color:#c9bdff;margin:4px 0 24px">Everything you need to work with us</div><div style="display:grid;grid-template-columns:1fr 1fr;gap:16px">
      ${box('WHERE WE ARE', '48, Sample Industrial Estate, Pune - 560001')}${box('STATE', x.state)}${box('PAN', x.pan)}${box('GST', x.gstin.slice(0, 8) + ((+x.gstin[8] + 1) % 10) + x.gstin.slice(9))}${box('CALL', x.person + '<br>' + x.phone)}${box('WRITE', x.mail)}${box('PAY TO', x.holder)}${box('AT', x.bank)}${box('ACCOUNT', x.account)}${box('IFSC', x.ifsc)}${box('KIND OF COMPANY', x.type)}${box('ON', '31 November 2026')}</div>
      <p>✔ We confirm that all of this is true</p><div style="background:#fff;border-radius:12px;width:190px;padding:6px">${sign(8)}</div><small style="font-size:12px;color:#aaa">Made-up test document. Not a real record.</small></div>` }
  },
  '09-hindi-and-english-mixed.pdf': () => {
    const x = v(9, 'Suvarnix Foods Private Limited', { person: 'Pallavi Namunekar' }), r = (a, b) => `<tr><td style="border:1px solid #777;padding:7px;width:74mm;background:#fff6e5">${a}</td><td style="border:1px solid #777;padding:7px"><b>${b}</b></td></tr>`
    return `<section class="page" style="padding:14mm;font:15px 'Nirmala UI',Arial"><h2 style="text-align:center">विक्रेता पंजीकरण प्रपत्र / Vendor Registration</h2><table style="border-collapse:collapse;width:100%">${r('फर्म का नाम / Name of firm', x.name)}${r('संगठन का प्रकार / Type', '☑ Private Limited &nbsp; ☑ Proprietor &nbsp; ☐ LLP')}${r('पता / Address', x.address)}${r('राज्य / State', 'महाराष्ट्र')}${r('पैन / PAN', x.pan)}${r('जीएसटीआईएन / GSTIN', x.gstin)}${r('संपर्क व्यक्ति / Contact', x.person)}${r('फ़ोन / Phone', x.phone)}${r('ईमेल / Email', x.mail)}
      ${r('बैंक का नाम / Bank', 'Udaan Sample Bank')}${r('खाताधारक / Account holder', x.holder)}${r('खाता संख्या / Account no.', x.account)}${r('आईएफएससी / IFSC', x.ifsc)}</table><p>☑ मैं घोषणा करता हूँ कि ऊपर दी गई जानकारी सही है। / I declare that the details are true.</p><p>दिनांक / Date: 18/12/2026</p>${sign(9)}<br>हस्ताक्षर / Signature${note}</section>` + papers(x)
  },
  '10-a-quotation-instead-of-a-form.pdf': () => {
    const x = v(10, 'Brinovo Lighting Private Limited', { person: 'Uday Dummani' })
    return `<section class="page" style="padding:18mm;font:14px Arial"><div style="display:flex;justify-content:space-between"><div><b style="font-size:22px;color:#0a6">${x.name}</b><br>${x.address}<br>GSTIN: ${x.gstin}7<br>Tel. ${x.phone}</div><div style="text-align:right"><b style="font-size:26px">QUOTATION</b><br>No. Q-2026-118<br>18 December 2026<br>Valid until: 10 December 2026</div></div>
      <p style="margin-top:10mm">For:<br><b>Sample Buyer India Pvt. Ltd.</b><br>7, Example Street, Mumbai - 400001<br>GSTIN: 27ZZSAMPLE0Z0</p><table style="width:100%;border-collapse:collapse;margin-top:8mm">${[['Item', 'Qty', 'Rate', 'Amount'], ['LED street light 60 W', '40', '1,850.00', '74,000.00'], ['Mounting arm', '40', '220.00', '8,800.00']].map((r, i) => `<tr>${r.map((c) => `<td style="border:1px solid #bbb;padding:7px;${i ? '' : 'font-weight:700;background:#e5f5ee'}">${c}</td>`).join('')}</tr>`).join('')}</table>
      <div style="text-align:right;margin-top:6mm;line-height:1.9">Subtotal: INR 82,800.00<br>GST 18%: INR 14,904.00<br><b>Total: INR 99,704.00</b></div><p style="margin-top:10mm">Bank: ${x.bank}, account ${x.account}, IFSC ${x.ifsc}</p>${note}</section>`
  },
  '11-spread-over-two-pages.pdf': () => {
    const x = v(11, 'Kestoria Security Private Limited', { person: 'Zubin Testwala' }), q = (i, a, b) => `<p style="margin:7mm 0"><b>${i}.</b> ${a}<br><span style="font:italic 18px Georgia;color:#123c9c;margin-left:9mm">${b}</span></p>`
    return `<section class="page" style="padding:18mm;font:15px Arial"><h2>Questions for new suppliers</h2><p>Page 1 of 2. Please answer every question.</p>${q(1, 'What is the full legal name of your company?', x.name)}${q(2, 'What kind of company is it?', x.type)}${q(3, 'Where is it registered?', x.address + ', ' + x.state)}${q(4, 'Which PAN do you have?', x.pan)}${q(5, 'And which GSTIN?', x.gstin)}${q(6, 'Who should we talk to?', 'Accounts Department')}${q(7, 'On which phone number?', x.phone)}${q(8, 'Which email address do you use?', x.mail)}${note}</section>
      <section class="page" style="padding:18mm;font:15px Arial"><p>Page 2 of 2</p>${q(9, 'Which bank do you use?', x.bank)}${q(10, 'What is the name on the account?', 'Rohan Fictori')}${q(11, 'What is the account number?', x.account)}${q(12, 'And the IFSC?', x.ifsc)}${q(13, 'Is everything you wrote true?', 'Yes, it is')}${q(14, 'Date and signature', x.date)}<div style="margin-left:9mm">${sign(11)}</div>${note}</section>` + papers(x)
  },
}

// ------------------------------------------------------- what has to be found
const PERSON = 'Pending: needs a person', VENDOR = 'Pending: waiting for vendor'
const ASK = 'We need something from you, then reminders', WAIT = 'We are reviewing your registration', NOBODY = 'Saved in the case, not delivered, because no email address is given'
const ANSWERS = {
  '01': ['The details are inside the sentences of a letter', VENDOR, 'The letter is checked like a form. Phone has nine digits, one account digit is not the one on the cheque, "Privte" is misspelt', ASK],
  '02': ['Written by hand on lined paper. Only the form was sent', PERSON, 'The account number was crossed out and written again. Also three documents are missing, and the email address has no ending', NOBODY],
  '03': ['A picture of a chat on a phone', VENDOR, 'The chat is checked like a form. No email, no street, nobody signed, and three documents are missing. The letter O in the IFSC is pointed out', NOBODY],
  '04': ['The labels stand under the lines instead of before them', VENDOR, 'Not signed. Also marked: a city is written in the box for the state', ASK],
  '05': ['One small box for every letter', VENDOR, 'Two digits of the PAN are swapped, and the PIN code has five digits', ASK],
  '06': ['A spreadsheet with lines that our form does not have', PERSON, 'New business. Also marked: CIN, TAN and MICR code are too short, and the ISO certificate has expired', WAIT],
  '07': ['A photo taken upside down', VENDOR, 'Phone number is too short, and three documents are missing', ASK],
  '08': ['A dark poster with coloured tiles', VENDOR, 'GSTIN has a typing mistake, the PIN code is in Karnataka, 31 November does not exist, and three documents are missing', ASK],
  '09': ['Hindi and English side by side', VENDOR, 'Two business types are ticked, and the IFSC belongs to another bank', ASK],
  '10': ['A quotation, not a form', VENDOR, 'All four documents are missing. On the quotation the GSTIN has 16 characters, the total should be INR 97,704.00, and the offer has expired', NOBODY],
  '11': ['Questions and answers over two pages', PERSON, 'The bank account is in the name of a person, and a department is written as contact person', ASK],
}

const CSS = `@page{size:A4;margin:0}*{box-sizing:border-box}body{margin:0}.page{width:210mm;height:296.5mm;position:relative;overflow:hidden;page-break-after:always;font-family:Arial}.page:last-child{page-break-after:auto}.made{position:absolute;bottom:6mm;left:18mm;font:10px Arial;color:#666}`
const chrome = 'C:/Program Files/Google/Chrome/Application/chrome.exe'
const jobs = Object.entries(files).filter(([f]) => !only || only.includes(f.slice(0, 2))).map(async ([file, make]) => {
  const made = make(), html = path.join(work, file + '.html'), pdf = typeof made === 'string', target = path.join(out, file)
  fs.writeFileSync(html, `<!doctype html><meta charset="utf-8"><style>${CSS}</style>${pdf ? made : made.html}`)
  const base = ['--headless=new', '--disable-gpu', '--no-first-run', '--hide-scrollbars', `--user-data-dir=${path.join(work, 'chrome-' + file.slice(0, 2))}`, '--virtual-time-budget=2500']
  const url = 'file:///' + html.replace(/\\/g, '/')
  if (pdf) await run(chrome, [...base, '--no-pdf-header-footer', `--print-to-pdf=${target}`, url])
  else {
    const png = path.join(work, file + '.png')
    await run(chrome, [...base, `--window-size=${made.w},${made.h}`, `--force-device-scale-factor=1.5`, `--screenshot=${png}`, url])
    if (file.endsWith('.png')) fs.copyFileSync(png, target)
    else await run('powershell', ['-NoProfile', '-Command', `Add-Type -AssemblyName System.Drawing; $i=[Drawing.Image]::FromFile('${png}'); $i.Save('${target}',[Drawing.Imaging.ImageFormat]::Jpeg); $i.Dispose()`])
  }
  return `${file} ${Math.round(fs.statSync(target).size / 1024)} KB`
})
console.log((await Promise.all(jobs)).join('\n'))

fs.writeFileSync(path.join(out, 'answers.json'), JSON.stringify(Object.fromEntries(Object.keys(files).map((f) => [f, ANSWERS[f.slice(0, 2)]])), null, 1))
const zip = path.join(root, 'backend/src/main/resources/samples/strange-layouts.zip')
fs.rmSync(zip, { force: true })
execFileSync('powershell', ['-NoProfile', '-Command', `Compress-Archive -Path '${out}\\*' -DestinationPath '${zip}'`])
fs.rmSync(path.join(out, 'answers.json'))
