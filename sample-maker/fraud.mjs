// Writes the made-up fraud list: node fraud.mjs
// Every business, person and number in it is invented. No company with one of these names was found on the web
// (December 2026), the tax and account numbers are from ranges that are not given out, and phones start with 00000.
import fs from 'node:fs'
import path from 'node:path'
import { bank, indian, tax } from './numbers.mjs'
import { COUNTRIES } from './words.mjs'

const LETTER = { 'Private Limited': 'C', 'Public Limited': 'C', 'LLP / Partnership': 'F', 'Sole Proprietor': 'P' }
const BANKS = [['Navdeep Demo Bank', 'ZNDB'], ['Sahyog Test Bank', 'ZSTB'], ['Udaan Sample Bank', 'ZUSB']]
let n = 0

/** The numbers start at 2900 and the branches at 0901, where no other made-up business is. */
function india(kind, name, type, [code, state], address, person, reason, more = {}) {
  n++
  const owner = type === 'Sole Proprietor' ? person : name, initial = more.initial ?? (owner === name ? name[0] : person.split(' ').at(-1)[0])
  const [pan, gstin] = indian(900 + n, LETTER[type], initial, code), [bankName, letters] = BANKS[n % 3]
  return { kind, reason, since: since(), legalName: owner, tradeName: owner === name ? null : name, entityType: type, pan, gstin, state, address, contactName: person,
    email: `accounts@${name.split(' ')[0].toLowerCase()}.example`, phone: phone('+91', n), bankName, accountHolder: owner, accountNumber: '9966' + bank.IN('fraud ' + n)[0].slice(4),
    ifsc: `${letters}0000${900 + n}`, signed: true, ...more, initial: undefined }
}

/** Every four weeks another one, from March 2025 to December 2026. */
const since = () => new Date(Date.UTC(2025, 1, 3 + n * 28)).toISOString().slice(0, 10)

/** 90137, 90174, 90211 …: two of them never differ in one digit only. */
const phone = (country, i) => `${country} 00000 ${90100 + i * 37}`

function abroad(kind, id, name, country, address, person, reason, more = {}) {
  n++
  const [accountNumber, bankCode] = bank[id]('fraud ' + n)
  return { kind, reason, since: since(), legalName: name, address, contactName: person, email: `kontakt@${more.site}.example`, phone: phone(more.calls, n), bankName: COUNTRIES[id].bank, accountHolder: name, accountNumber,
    country, taxNumber: tax[id]('fraud ' + n, name), bankCode, ...more, site: undefined, calls: undefined }
}

const MH = ['27', 'Maharashtra'], KA = ['29', 'Karnataka'], DL = ['07', 'Delhi'], TN = ['33', 'Tamil Nadu'], GJ = ['24', 'Gujarat'], TS = ['36', 'Telangana'], WB = ['19', 'West Bengal'], RJ = ['08', 'Rajasthan'],
  KL = ['32', 'Kerala'], UP = ['09', 'Uttar Pradesh'], MP = ['23', 'Madhya Pradesh'], PB = ['03', 'Punjab']
const PVT = 'Private Limited', LTD = 'Public Limited', LLP = 'LLP / Partnership', SOLE = 'Sole Proprietor'

const list = [
  india('FRAUD', 'Gribzolan Trading Company Private Limited', PVT, MH, 'Unit 407, Mirage Trade Tower, Phantom Lane, Pune - 411037', 'Manohar Farziwala',
    'Sent forged bank letters to have payments for other vendors moved to its own account.'),
  india('FRAUD', 'Dholmirex Industries Private Limited', PVT, GJ, 'Shed 63, Shadow Works Compound, Decoy Road, Ahmedabad - 382415', 'Savitri Naklikar',
    'Took advance payments for steel racks and never delivered. The factory at its address did not exist.'),
  india('DEFAULTER', 'Skarvenik Enterprises LLP', LLP, KA, '218, Hollow Chambers, Pretend Cross Road, Bengaluru - 560068', 'Girish Bahanewala',
    'Has not paid back an advance for 14 months. Five reminders and a legal notice stayed unanswered.'),
  india('FRAUD', 'Ghatvorin Infra Projects Private Limited', PVT, DL, 'Office 92, Vanish Plaza, Empty Quarter Marg, New Delhi - 110045', 'Nandita Chhadmani',
    'Applied under three names with the same bank account.', { tradeName: 'Snorvelle Buildcon' }),
  india('DEFAULTER', 'Jhunkarix Metals Private Limited', PVT, WB, '57/3, Echo Foundry Yard, Fogbound Street, Kolkata - 700088', 'Prakash Dikhawati',
    'Three cheques came back unpaid, and the amount is still open.'),
  india('FRAUD', 'Kubrandol Freight Carriers Private Limited', PVT, TN, 'Bay 24, Nowhere Transport Nagar, Dummy Bypass, Chennai - 600119', 'Trupti Kalpanik',
    'Billed 38 truck loads that were never driven.'),
  india('FRAUD', 'Pashkrivo Garments', SOLE, RJ, 'Shop 15, Bogus Bazaar, Hoax Gate Road, Jaipur - 302029', 'Harish Mukhotewala',
    'Handed in the GST certificate of another business with its own name pasted over it.'),
  india('DEFAULTER', 'Oxbrudel Polymers Limited', LTD, TS, 'Plot 341, Illusion Industrial Area, Blank Phase 2, Hyderabad - 500098', 'Bhaskar Adrishyakar',
    'Owes money to several buyers. Its GST returns were not filed for two years.'),
  india('FRAUD', 'Rungholav Steel Tubes Private Limited', PVT, MP, 'Gala 8, Trickster Compound, Smoke Mill Road, Indore - 452013', 'Vikram Parchhaiwala',
    'Issued false invoices so that others could claim tax back.'),
  india('FRAUD', 'Udvagrin Manpower Services LLP', LLP, UP, 'Cabin 130, Facade Business Park, Pretext Avenue, Noida - 201305', 'Urmila Farziwala',
    'Charged wages for 60 workers who do not exist.'),
  india('DEFAULTER', 'Cragnivolt Power Systems Private Limited', PVT, PB, '76, Lost Cable Estate, Overdue Link Road, Ludhiana - 141008', 'Yogesh Naklikar',
    'Stopped the work halfway and kept the advance.'),
  india('FRAUD', 'Tzumarelo Foods Private Limited', PVT, KL, 'Door 19/88, Mimic Cold Stores, Swindle Jetty Road, Kochi - 682029', 'Leela Bahanewala',
    'Sent an email in the name of a known vendor to change its bank account.'),
  india('FRAUD', 'Bhutrasco Commodities LLP', LLP, MH, 'Desk 512, Vapour House, Counterfeit Circle, Mumbai - 400093', 'Hemant Chhadmani',
    'The owners use a new company name every few months.'),
  india('DEFAULTER', 'Mrigzanta Agro Traders', SOLE, GJ, 'Godown 6, Barren Market Yard, Arrears Road, Surat - 395023', 'Kavita Dikhawati',
    'Delivered half of the goods and did not pay the money back for the rest.'),
  india('FRAUD', 'Zhokravel Infotech Private Limited', PVT, TS, 'Level 11, Ghost Server Towers, Loophole Street, Hyderabad - 500114', 'Omkar Kalpanik',
    'Sold licences that turned out to be copied.', { tradeName: 'Blenthika Cloud' }),
  india('DEFAULTER', 'Wuldraneth Solar Limited', LTD, TN, 'Block 47, Sunless Tech Park, Default Avenue, Coimbatore - 641049', 'Rupesh Mukhotewala',
    'Did not honour a bank guarantee, and its accounts are frozen.'),
  india('FRAUD', 'Vrontaq Scrap Dealers', SOLE, UP, '204/1, Rustless Yard, Forged Seal Lane, Kanpur - 208027', 'Sudhir Adrishyakar',
    'Used a copied signature and a self-made stamp on a contract.'),
  india('FRAUD', 'काजलकोठरी नमूना ट्रेडर्स', SOLE, UP, '39, छलावा बाज़ार, दिखावा मार्ग, लखनऊ - 226031', 'देवराज नक़लीकर',
    'Asked for the advance twice under two spellings of its name.', { state: 'उत्तर प्रदेश', email: 'accounts@kajalkothri.example', initial: 'N' }),
  abroad('FRAUD', 'DE', 'Zwirnkauz Handels GmbH', 'Germany', 'Attrappenstraße 77, 00739 Scheinhausen', 'Kord Attrappenberg',
    'The web shop took payments and was switched off a week later.', { entityType: 'GmbH', site: 'zwirnkauz', calls: '+49' }),
  abroad('DEFAULTER', 'FR', 'Négoce Brumevaline SARL', 'France', '64 impasse du Leurre, 00483 Trompeville', 'Odile Facticelle',
    'Insolvent, and still takes orders that it cannot deliver.', { entityType: 'SARL', site: 'brumevaline', calls: '+33' }),
  abroad('FRAUD', 'ES', 'Distribuciones Valtorcaz S.L.', 'Spain', 'Paseo del Engaño 31, 00652 Villafalsa', 'Fausto Simulado',
    'Sent invoices for deliveries that never arrived.', { entityType: 'S.L.', site: 'valtorcaz', calls: '+34' }),
  abroad('FRAUD', 'UK', 'Crowmarrow Supplies Ltd', 'United Kingdom', '86 Decoy Wharf, Shamford, ZZ9 4QX', 'Percy Shamworth',
    'Posed as the supplier of another company and asked for its open invoices to be paid.', { entityType: 'Limited company', site: 'crowmarrow', calls: '+44' }),
  abroad('DEFAULTER', 'US', 'Driftmoor Procurement LLC', 'United States', '1450 Nowhere Turnpike, Suite 29, Hoaxville, ZZ 00861', 'Wade Phonyman',
    'Has not paid a court judgment about unpaid deliveries.', { entityType: 'LLC', site: 'driftmoor', calls: '+1' }),
  abroad('FRAUD', 'CN', '暗礁演示贸易有限公司', 'China', '虚拟省幻影市假设路72号', '假名远',
    'Asked for a deposit for machines that belong to somebody else.', { entityType: '有限责任公司', site: 'anjiao-maoyi', calls: '+86' }),
]
const out = path.resolve(import.meta.dirname, '../backend/src/main/resources/fraud-list.json')
fs.writeFileSync(out, JSON.stringify(list, null, 1) + '\n')
console.log(`${list.length} businesses in ${out}`)
