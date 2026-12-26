// Every made-up business and what is wrong with its papers.
import { COUNTRIES, WORDS } from './words.mjs'
import { bank, indian, tax, typo } from './numbers.mjs'

const APPROVED = ['1-should-be-approved', 'Approved', 'Onboarding successful'], FIX = ['2-vendor-must-fix', 'Pending: waiting for vendor', 'We need something from you, then reminders'],
  PERSON = ['3-person-must-check', 'Pending: needs a person', 'We are reviewing your registration'], REJECT = ['4-should-be-rejected', 'Rejected', 'Your vendor registration']

const ROOT = { DE: ['Musterweg', 'Musterstadt', '00124'], FR: ['rue de l’Exemple', 'Villexemple', '00130'], ES: ['Calle del Ejemplo', 'Villaejemplo', '00142'], MX: ['Avenida Muestra', 'Ciudad Muestra', '00155'],
  US: ['Sample Avenue', 'Sampleville', '00163'], UK: ['Example Lane', 'Exampleton', 'ZZ9 9ZZ'], IT: ['Via dell’Esempio', 'Villaesempio', '00171'], AE: ['Sample Street', 'Sample City', ''] }
const PEOPLE = { DE: ['Jörg Probemann', 'Anke Testhoff', 'Uwe Beispielmeier', 'Käthe Vorlagner'], FR: ['Hélène Exemplier', 'Benoît Essaimont', 'Aurélie Modèlin'], ES: ['Lucía Ejemplar', 'Íñigo Pruebas', 'Marta Modelez'],
  MX: ['Ximena Muestrario', 'Óscar Ensayo', 'Noemí Ficticia'], US: ['Dana Sampleton', 'Riley Mockwell', 'Casey Trialman'], UK: ['Imogen Testerby', 'Alfie Exampleton', 'Nell Draftwood'], IT: ['Chiara Esempiari'], AE: ['Omar Sampleh'],
  CN: ['样小明', '试丽华', '范例文', '测建国'], HI: ['आशा नमूनेकर', 'रोहित परीक्षित', 'मीना उदाहरणे'], IN: ['Asha Testwala', 'Rohit Demokar', 'Meena Sampleja'] }
const STATES = [['27', 'Maharashtra', 'महाराष्ट्र', 'Pune', 'पुणे'], ['08', 'Rajasthan', 'राजस्थान', 'Jaipur', 'जयपुर'], ['09', 'Uttar Pradesh', 'उत्तर प्रदेश', 'Noida', 'नोएडा'], ['24', 'Gujarat', 'गुजरात', 'Ahmedabad', 'अहमदाबाद']]
const DATES = { DE: '14.12.2026', FR: '14/12/2026', ES: '14/12/2026', MX: '14/12/2026', US: '12/14/2026', UK: '14 December 2026', IT: '14/12/2026', AE: '14 December 2026', CN: '2026年12月14日', HI: '14/12/2026', IN: '14/12/2026' }

const list = []
/**
 * @param look  design of the form, of the tax paper and of the bank paper
 * @param out   pdf, scan (pictures inside a PDF), photo, png, word, mixed
 */
function add(id, group, c, look, out, slug, legal, legalForm, situation, expect, change = () => {}) {
  const n = list.length + 1, country = COUNTRIES[c], code = slug.split('-')[0]
  const person = PEOPLE[c][n % PEOPLE[c].length], number = String((n * 17) % 89 + 3)
  const v = { code: 'R-F' + String(n).padStart(3, '0'), legalName: legal, tradeName: null, entityType: legalForm, contactName: person, email: `${{ DE: 'einkauf', FR: 'contact', ES: 'compras', MX: 'compras', IT: 'info' }[c] ?? 'accounts'}@${slug}.example`,
    bankName: country.bank, accountHolder: legal, date: DATES[c] }
  const india = c === 'IN' || c === 'HI'
  const dial = { DE: '+49', FR: '+33', ES: '+34', MX: '+52', US: '+1', UK: '+44', IT: '+39', AE: '+971', CN: '+86', IN: '+91', HI: '+91' }[c]
  v.phone = `${dial} 00000 ${20000 + n}`
  const [account, bankCode] = bank[india ? 'IN' : c](slug)
  v.accountNumber = account
  if (india) {
    const s = STATES[n % STATES.length], letter = { 'Private Limited': 'C', 'LLP / Partnership': 'F' }[legalForm]
    const [pan, gstin] = indian(n, letter, code[0].toUpperCase(), s[0])
    Object.assign(v, { pan, gstin, state: s[1], ownState: c === 'HI' ? s[2] : s[1], ifsc: bankCode, msme: n % 2 ? 'Yes' : 'No',
      address: c === 'HI' ? `${number}, नमूना औद्योगिक क्षेत्र, ${s[4]}` : `${number}, Sample Industrial Estate, ${s[3]}` })
  } else {
    const r = ROOT[c]
    Object.assign(v, { country: country.english, taxNumber: tax[c](slug, legal), bankCode,
      address: c === 'CN' ? `示例省样本市测试路${number}号` : c === 'FR' ? `${number} ${r[0]}, ${r[2]} ${r[1]}` : c === 'US' ? `${number} ${r[0]}, ${r[1]}, ZZ ${r[2]}` : c === 'UK' ? `${number} ${r[0]}, ${r[1]}, ${r[2]}`
        : c === 'AE' ? `Unit ${number}, ${r[0]}, ${r[1]}` : `${r[0]} ${number}, ${r[2]} ${r[1]}` })
  }
  // What each paper shows, and what the registers say. A case then changes one of these.
  const x = { id, n, c, look, out, slug, situation, expect, group: group[0], status: group[1], mail: group[2], india, words: WORDS[country.lang], country, v,
    form: { ...v }, tax: { ...v }, gst: { ...v }, pan: { ...v }, bank: { ...v }, kind: 0, signed: true, stamped: true, declared: true, pages: india ? ['form', 'gst', 'pan', 'bank'] : ['form', 'tax', 'bank'],
    onFile: 'applicant', taxRecord: { legalName: legal, status: 'ACTIVE' }, bankRecord: { holderName: legal }, blocked: null, blur: 0, pen: n }
  // For papers the vendor can fix, the same papers with everything right, to send back through the link in the mail.
  if (group === FIX) x.corrected = { ...structuredClone(x), words: x.words, country, out: 'pdf' }
  change(x)
  list.push(x)
}
const both = (...where) => (field, value) => where.forEach((w) => { w[field] = value })

// ---------------------------------------------------------------- should be approved
add('01', APPROVED, 'DE', ['table', 'certificate', 'letter'], 'pdf', 'lindquell-technik', 'Lindquell Technik GmbH', 'GmbH', 'German, classic table form, everything correct', 'All checks pass')
add('02', APPROVED, 'DE', ['cards', 'letter', 'statement'], 'pdf', 'bergfalter-verpackungen', 'Bergfalter Verpackungen GmbH', 'GmbH', 'German. The tax paper writes the legal form out: Gesellschaft mit beschränkter Haftung', 'Treated as the same name',
  (x) => { x.tax.legalName = 'Bergfalter Verpackungen Gesellschaft mit beschränkter Haftung' })
add('03', APPROVED, 'DE', ['hand', 'certificate', 'slip'], 'scan', 'muehlbrueck-werkzeugbau', 'Mühlbrück Werkzeugbau GmbH', 'GmbH', 'German, filled in by hand and scanned. The bank writes ue instead of ü', 'Treated as the same name',
  (x) => { x.bank.accountHolder = 'Muehlbrueck Werkzeugbau GmbH' })
add('04', APPROVED, 'FR', ['official', 'extract', 'slip'], 'pdf', 'ateliers-brunoval', 'Ateliers Brunoval SARL', 'SARL', 'French, form with numbered sections, everything correct', 'All checks pass')
add('05', APPROVED, 'FR', ['comb', 'extract', 'slip'], 'pdf', 'papeterie-clairmontel', 'Papeterie Clairmontel SAS', 'SAS', 'French, one letter per box. The tax paper shows only the SIREN, which is part of the VAT number', 'Treated as the same tax number',
  (x) => { x.tax.taxNumber = x.v.taxNumber.slice(4); x.tax.taxLabel = 'SIREN' })
add('06', APPROVED, 'FR', ['word', 'certificate', 'slip'], 'mixed', 'traiteur-mirabeline', 'Traiteur Mirabeline SARL', 'SARL', 'French, three files: Word form, PNG tax paper, JPEG bank slip', 'All checks pass')
add('07', APPROVED, 'ES', ['sidebar', 'card', 'letter'], 'pdf', 'talleres-riomadera', 'Talleres Riomadera S.L.', 'S.L.', 'Spanish, coloured side column. The tax paper writes Sociedad Limitada', 'Treated as the same name',
  (x) => { x.tax.legalName = 'Talleres Riomadera Sociedad Limitada' })
add('08', APPROVED, 'ES', ['letter', 'certificate', 'statement'], 'pdf', 'limpiezas-solventana', 'Limpiezas Solventana S.L.', 'S.L.', 'Spanish, a letter in sentences instead of a form', 'All checks pass')
add('09', APPROVED, 'MX', ['typewriter', 'extract', 'letter'], 'pdf', 'servicios-quetzalmar', 'Servicios Quetzalmar S.A. de C.V.', 'S.A. de C.V.', 'Mexican, typewriter look, no bank code. The CLABE already contains the bank', 'The bank code is not asked for',
  (x) => { x.form.bankCode = null; x.bank.bankCode = null })
add('10', APPROVED, 'MX', ['cards', 'extract', 'statement'], 'png', 'empaques-nopalera', 'Empaques Nopalera Azul S.A. de C.V.', 'S.A. de C.V.', 'Mexican, three PNG pictures', 'All checks pass')
add('11', APPROVED, 'CN', ['table', 'certificate', 'letter'], 'pdf', 'yunshan-baozhuang', '云杉样例包装有限公司', '有限责任公司', 'Chinese, classic table form, everything correct', 'All checks pass')
add('12', APPROVED, 'CN', ['bilingual', 'certificate', 'slip'], 'pdf', 'qinghe-dianzi', '青禾示范电子有限公司 / Qinghe Shifan Electronics Co., Ltd.', '有限责任公司 / Limited company', 'Chinese and English on the form, only Chinese on the business licence', 'The Chinese names are compared',
  (x) => { both(x.tax, x.bank)('legalName', '青禾示范电子有限公司'); x.bank.accountHolder = '青禾示范电子有限公司'; x.form.accountHolder = '青禾示范电子有限公司' })
add('13', APPROVED, 'CN', ['official', 'certificate', 'statement'], 'photo', 'lanqiao-wuliu', '蓝桥虚构物流有限公司', '有限责任公司', 'Chinese, three phone photos', 'All checks pass')
add('14', APPROVED, 'HI', ['bilingual', 'certificate', 'letter'], 'pdf', 'jyoti-packaging', 'नमूना ज्योति पैकेजिंग प्राइवेट लिमिटेड / Namuna Jyoti Packaging Private Limited', 'Private Limited', 'Hindi and English on the form, English on the GST and PAN papers', 'The English names are compared',
  (x) => { const en = 'Namuna Jyoti Packaging Private Limited'; both(x.gst, x.pan)('legalName', en); x.gst.english = x.pan.english = true })
add('15', APPROVED, 'HI', ['cards', 'table', 'slip'], 'pdf', 'suryakiran-vastra', 'सूर्यकिरण नमूना वस्त्र प्राइवेट लिमिटेड', 'Private Limited', 'Hindi only, with Hindi digits for the account and phone. The bank writes प्रा. लि.', 'Read as 0 to 9, and treated as the same name',
  (x) => { x.bank.accountHolder = 'सूर्यकिरण नमूना वस्त्र प्रा. लि.'; x.form.ownDigits = true })
add('16', APPROVED, 'HI', ['word', 'table', 'letter'], 'mixed', 'gangotri-mudran', 'गंगोत्री नमूना मुद्रण प्राइवेट लिमिटेड', 'Private Limited', 'Hindi Word form with the other papers as PNG and JPEG', 'All checks pass')
add('17', APPROVED, 'US', ['dense', 'letter', 'letter'], 'pdf', 'maplewick-tools', 'Maplewick Sample Tools LLC', 'LLC', 'American, wide page with small print, everything correct', 'All checks pass')
add('18', APPROVED, 'US', ['word', 'letter', 'statement'], 'mixed', 'harborfinch-packaging', 'Harborfinch Packaging Inc.', 'Corporation', 'American Word form, PNG tax letter, JPEG bank statement', 'All checks pass')
add('19', APPROVED, 'UK', ['official', 'certificate', 'letter'], 'pdf', 'thistlemere-joinery', 'Thistlemere Joinery Ltd', 'Private limited company', 'British, sort code instead of a SWIFT code. The certificate writes Limited', 'Treated as the same name',
  (x) => { x.tax.legalName = 'Thistlemere Joinery Limited' })
add('20', APPROVED, 'UK', ['hand', 'certificate', 'slip'], 'photo', 'willowgate-catering', 'Willowgate Catering Limited', 'Private limited company', 'British, filled in by hand, phone photos, no company stamp', 'Note: No company stamp', (x) => { x.stamped = false })
add('21', APPROVED, 'IN', ['sidebar', 'certificate', 'letter'], 'pdf', 'vasantika-supplies', 'Vasantika Office Supplies Private Limited', 'Private Limited', 'Indian business on a form design the app has never seen', 'All checks pass')
add('22', APPROVED, 'IN', ['letter', 'table', 'slip'], 'pdf', 'marudhara-interiors', 'Marudhara Test Interiors LLP', 'LLP / Partnership', 'Indian business, a letter in sentences instead of a form', 'All checks pass')
add('23', APPROVED, 'IT', ['portal', 'certificate', 'letter'], 'pdf', 'officine-montespiga', 'Officine Montespiga S.r.l.', 'S.r.l.', 'Italian, a language you did not ask for, print-out of a web page', 'All checks pass')

// ---------------------------------------------------------------- the vendor can fix it
add('24', FIX, 'DE', ['official', 'letter', 'letter'], 'pdf', 'nordwiesel-logistik', 'Nordwiesel Logistik GmbH', 'GmbH', 'German, tax paper is missing', 'Tax registration document is missing', (x) => { x.pages = ['form', 'bank'] })
add('25', FIX, 'DE', ['comb', 'certificate', 'slip'], 'pdf', 'kranzhoefer-druckerei', 'Kranzhöfer Druckerei GmbH', 'GmbH', 'German, one wrong digit in the IBAN on every paper', 'Account number is not in a valid format',
  (x) => both(x.form, x.bank)('accountNumber', typo(x.v.accountNumber, 13)))
add('26', FIX, 'DE', ['dense', 'certificate', 'statement'], 'pdf', 'silberquast-elektro', 'Silberquast Elektrotechnik GmbH', 'GmbH', 'German, the certificate has another tax number than the form', 'Tax number differs between the form and the Tax registration document',
  (x) => { x.tax.taxNumber = tax.DE('anderer-betrieb') })
add('27', FIX, 'FR', ['cards', 'extract', 'slip'], 'pdf', 'menuiserie-dorvalette', 'Menuiserie Dorvalette SAS', 'SAS', 'French, not signed', 'The form is not signed', (x) => { x.signed = false })
add('28', FIX, 'FR', ['portal', 'certificate', 'slip'], 'pdf', 'nettoyage-florizelle', 'Nettoyage Florizelle SARL', 'SARL', 'French, contact person and phone are empty', 'The form has empty fields', (x) => { x.form.contactName = x.form.phone = null })
add('29', FIX, 'FR', ['sidebar', 'extract', 'slip'], 'pdf', 'imprimerie-quenoval', 'Imprimerie Quenoval SARL', 'SARL', 'French, the bank slip is in the name of a private person', 'Account holder name differs between the form and the Cancelled cheque or bank letter',
  (x) => { x.bank.accountHolder = 'Benoît Essaimont' })
add('30', FIX, 'ES', ['portal', 'card', 'letter'], 'pdf', 'embalajes-cantoluna', 'Embalajes Cantoluna S.L.', 'S.L.', 'Spanish, one wrong digit in the NIF on every paper', 'Tax number is not valid', (x) => both(x.form, x.tax)('taxNumber', typo(x.v.taxNumber, 5)))
add('31', FIX, 'ES', ['hand', 'bill', 'letter'], 'scan', 'carpinteria-valdenube', 'Carpintería Valdenube S.A.', 'S.A.', 'Spanish, an electricity bill instead of the tax paper', 'Tax registration document is missing', (x) => { x.pages = ['form', 'bill', 'bank'] })
add('32', FIX, 'MX', ['official', 'extract', 'letter'], 'pdf', 'comercializadora-jacarandela', 'Comercializadora Jacarandela S.A. de C.V.', 'S.A. de C.V.', 'Mexican, the declaration is not ticked', 'The declaration is not ticked', (x) => { x.declared = false })
add('33', FIX, 'MX', ['comb', 'certificate', 'statement'], 'pdf', 'herramientas-maguelin', 'Herramientas Maguelín S.A. de C.V.', 'S.A. de C.V.', 'Mexican, one wrong digit in the CLABE on every paper', 'Account number is not in a valid format', (x) => both(x.form, x.bank)('accountNumber', typo(x.v.accountNumber, 9)))
add('34', FIX, 'CN', ['cards', 'certificate', 'slip'], 'pdf', 'songyue-jixie', '松月样本机械有限公司', '有限责任公司', 'Chinese, one wrong digit in the credit code on every paper', 'Tax number is not valid', (x) => both(x.form, x.tax)('taxNumber', typo(x.v.taxNumber, 12)))
add('35', FIX, 'CN', ['dense', 'certificate', 'letter'], 'pdf', 'xinghe-yinshua', '星河示例印刷有限公司', '有限责任公司', 'Chinese, the business licence belongs to another company name', 'Legal name of business differs between the form and the Tax registration document', (x) => { x.tax.legalName = '晨露模拟纸业有限公司' })
add('36', FIX, 'CN', ['portal', 'certificate', 'letter'], 'png', 'bailu-fangzhi', '白鹭演示纺织有限公司', '有限责任公司', 'Chinese, no bank paper', 'Cancelled cheque or bank letter is missing', (x) => { x.pages = ['form', 'tax'] })
add('37', APPROVED, 'HI', ['table', 'table', 'letter'], 'pdf', 'hariyali-krishi', 'हरियाली नमूना कृषि प्राइवेट लिमिटेड', 'Private Limited', 'Hindi, the GSTIN is blank on the form, but the certificate shows it', 'Blank on the form, but shown on another document', (x) => { x.form.gstin = null })
add('38', FIX, 'HI', ['official', 'certificate', 'slip'], 'scan', 'nilkamal-furniture', 'नीलकमल नमूना फ़र्नीचर प्राइवेट लिमिटेड', 'Private Limited', 'Hindi, scanned, not signed', 'The form is not signed', (x) => { x.signed = false })
add('39', FIX, 'US', ['portal', 'letter', 'letter'], 'pdf', 'cedarquill-printing', 'Cedarquill Printing LLC', 'LLC', 'American, one wrong digit in the routing number on every paper', 'Routing number is not valid', (x) => both(x.form, x.bank)('bankCode', typo(x.v.bankCode, 6)))
add('40', FIX, 'UK', ['sidebar', 'certificate', 'letter'], 'pdf', 'foxhollow-textiles', 'Foxhollow Demo Textiles Ltd', 'Private limited company', 'British, the bank letter has another account number', 'Account number differs between the form and the Cancelled cheque or bank letter', (x) => { x.bank.accountNumber = bank.UK('another account')[0] })
add('41', FIX, 'IN', ['comb', 'certificate', 'letter'], 'pdf', 'neelgagan-electricals', 'Neelgagan Electricals Private Limited', 'Private Limited', 'Indian business, new form design, one wrong digit in the GSTIN on every paper', 'GSTIN has a typing mistake',
  (x) => both(x.form, x.gst)('gstin', typo(x.v.gstin, 8)))
add('42', FIX, 'FR', ['hand', 'extract', 'slip'], 'photo', 'textiles-aubrivelle', 'Textiles Aubrivelle SAS', 'SAS', 'French, photos so blurred that nobody can read them', 'Vendor registration form is not readable', (x) => { x.blur = 1 })

// ---------------------------------------------------------------- a person has to decide
add('43', PERSON, 'DE', ['letter', 'letter', 'letter'], 'pdf', 'wolkenried-software', 'Wolkenried Software GmbH', 'GmbH', 'German, a letter in sentences. The registers do not know this business', 'A person has to confirm this foreign business', (x) => { x.onFile = x.taxRecord = x.bankRecord = null })
add('44', PERSON, 'FR', ['dense', 'extract', 'slip'], 'pdf', 'transports-verdanelle', 'Transports Verdanelle SAS', 'SAS', 'French, the bank says the account belongs to someone else', 'Bank account belongs to a different business', (x) => { x.bankRecord.holderName = 'Conseil Fictif Marlonne SARL' })
add('45', PERSON, 'ES', ['table', 'card', 'letter'], 'pdf', 'suministros-altorroble', 'Suministros Altorroble S.L.', 'S.L.', 'Spanish, a vendor we already pay wants a new account', 'Existing vendor wants to be paid into a new account',
  (x) => { x.onFile = 'vendor'; x.kind = 1; both(x.form, x.bank)('accountNumber', bank.ES('nueva cuenta')[0]) })
add('46', PERSON, 'CN', ['bilingual', 'certificate', 'slip'], 'pdf', 'yudeng-maoyi', '玉灯样品贸易有限公司', '有限责任公司', 'Only the English company name is on the form, only the Chinese one on the licence', 'Legal name of business is written in another alphabet',
  (x) => { const en = 'Yudeng Yangpin Trading Co., Ltd.'; both(x.form)('legalName', en); x.form.accountHolder = en })
add('47', PERSON, 'HI', ['dense', 'certificate', 'letter'], 'pdf', 'madhuban-snacks', 'मधुबन नमूना नमकीन प्राइवेट लिमिटेड', 'Private Limited', 'Only the Hindi name is on the form, only the English one on the other papers', 'Legal name of business is written in another alphabet',
  (x) => { const en = 'Madhuban Namuna Namkeen Private Limited'; both(x.gst, x.pan)('legalName', en); x.gst.english = x.pan.english = true; x.taxRecord.legalName = en })
add('48', PERSON, 'US', ['typewriter', 'letter', 'letter'], 'pdf', 'bluethistle-labs', 'Bluethistle Mock Laboratories Inc.', 'Corporation', 'American, the tax office has another business under this EIN', 'Tax number is registered to another business', (x) => { x.taxRecord.legalName = 'Copperlatch Holdings LLC' })
add('49', PERSON, 'UK', ['letter', 'certificate', 'statement'], 'pdf', 'pennywhistle-couriers', 'Pennywhistle Couriers Ltd', 'Private limited company', 'British, the same bank account is used by a vendor we already have', 'Bank account already belongs to another vendor', (x) => { x.sharedWith = true })
add('50', PERSON, 'AE', ['cards', 'certificate', 'letter'], 'pdf', 'palmcrescent-trading', 'Palmcrescent Sample Trading LLC', 'LLC', 'United Arab Emirates, a country without its own rules, and nobody knows the business', 'A person has to confirm this foreign business', (x) => { x.onFile = x.taxRecord = x.bankRecord = null })
add('51', PERSON, 'MX', ['word', 'extract', 'letter'], 'mixed', 'textiles-cenotillo', 'Textiles Cenotillo S.A. de C.V.', 'S.A. de C.V.', 'Mexican Word form, phone and address are not the ones in our database', 'Details differ from the original record',
  (x) => { x.form.phone = '+52 00000 77777'; both(x.form, x.tax)('address', 'Avenida Ficticia 201, 00188 Ciudad Muestra') })
add('52', PERSON, 'FR', ['table', 'extract', 'letter'], 'pdf', 'electricite-montcernel', 'Électricité Montcernel SARL', 'SARL', 'French, the IBAN on the bank letter was changed after the letter was made', "The PDF's hidden text differs from what is printed",
  (x) => { x.bank.hidden = typo(x.v.accountNumber, 20) })

// ---------------------------------------------------------------- rejected
add('53', REJECT, 'DE', ['typewriter', 'certificate', 'letter'], 'pdf', 'tannenfink-moebelbau', 'Tannenfink Möbelbau GmbH', 'GmbH', 'German, the tax registration was cancelled', 'Tax registration is cancelled', (x) => { x.taxRecord.status = 'CANCELLED' })
add('54', REJECT, 'CN', ['table', 'certificate', 'slip'], 'scan', 'jinfeng-jiaju', '金枫测试家具有限公司', '有限责任公司', 'Chinese, scanned, the registration was cancelled', 'Tax registration is cancelled', (x) => { x.taxRecord.status = 'CANCELLED' })
add('55', REJECT, 'ES', ['cards', 'card', 'statement'], 'pdf', 'muebles-campoespino', 'Muebles Campoespino S.L.', 'S.L.', 'Spanish, the bank account is on the blocklist', 'This bank account is on the blocklist', (x) => { x.blocked = 'Used by a vendor removed for false invoices (demo case, Spain).' })
add('56', REJECT, 'US', ['cards', 'letter', 'letter'], 'pdf', 'stonepetal-supplies', 'Stonepetal Supplies Inc.', 'Corporation', 'American, already our vendor and nothing has changed', 'This vendor is already onboarded', (x) => { x.onFile = 'vendor' })
add('57', REJECT, 'HI', ['sidebar', 'table', 'letter'], 'pdf', 'chandni-prakashan', 'चाँदनी नमूना प्रकाशन प्राइवेट लिमिटेड', 'Private Limited', 'Hindi, the GST registration was cancelled', 'GST registration is cancelled', (x) => { x.taxRecord.status = 'CANCELLED' })
add('58', REJECT, 'UK', ['table', 'certificate', 'statement'], 'pdf', 'oakenshade-print', 'Oakenshade Print Ltd', 'Private limited company', 'British, the bank account is on the blocklist', 'This bank account is on the blocklist', (x) => { x.blocked = 'Used by a vendor removed for false invoices (demo case, United Kingdom).' })

/** The exact reasons that have to stop each case. Used by the automatic test, so a right answer for a wrong reason fails. */
const STOPS = {
  24: 'MISSING_DOCUMENT', 25: 'ACCOUNT_FORMAT', 26: 'DOCUMENT_MISMATCH', 27: 'NOT_SIGNED', 28: 'MISSING_FIELDS', 29: 'NAME_MISMATCH', 30: 'TAX_NUMBER_FORMAT', 31: 'WRONG_DOCUMENT', 32: 'DECLARATION_NOT_TICKED',
  33: 'ACCOUNT_FORMAT', 34: 'TAX_NUMBER_FORMAT', 35: 'NAME_MISMATCH', 36: 'MISSING_DOCUMENT', 38: 'NOT_SIGNED', 39: 'BANK_CODE_FORMAT', 40: 'DOCUMENT_MISMATCH', 41: 'GSTIN_CHECKSUM', 42: 'UNREADABLE',
  43: 'FOREIGN_NOT_CONFIRMED', 44: 'ACCOUNT_OTHER_BUSINESS', 45: 'BANK_DETAILS_CHANGED', 46: 'NAME_IN_OTHER_ALPHABET', 47: 'NAME_IN_OTHER_ALPHABET', 48: 'TAX_NUMBER_OTHER_BUSINESS', 49: 'ACCOUNT_USED_BY_OTHER_VENDOR',
  50: 'FOREIGN_NOT_CONFIRMED', 51: 'ORIGINAL_DIFFERS', 52: 'HIDDEN_TEXT_CONFLICT', 53: 'TAX_CANCELLED', 54: 'TAX_CANCELLED', 55: 'BLOCKLISTED', 56: 'ALREADY_ONBOARDED', 57: 'GST_CANCELLED', 58: 'BLOCKLISTED',
}
for (const x of list) x.stops = STOPS[x.n] ? [STOPS[x.n]] : []

export const CASES = list
