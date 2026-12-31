import type { Owner, Status } from '../api'
import { StatusIcon } from '../ui'

const GROUPS: [string, string, string[], Status, Owner?][] = [
  ['Rejected', 'Only when a fact is confirmed. A rejected case cannot be reopened.', [
    'The tax registry says the GST registration is cancelled.',
    'The PAN, tax number or bank account is the one of a vendor on the fraud list, whatever the business calls itself now.',
    'The PAN or bank account is on the blocklist, even under a new business name.',
    'The vendor is already onboarded and nothing has changed, or the exact same file was already sent.',
  ], 'REJECTED'],
  ['Needs a person', 'When it could be fraud or could be innocent, and only a person can tell.', [
    'Something is the same or nearly the same as at a vendor on the fraud list: a name, the contact person, the address, phone, email, website, account holder or signature, or a PAN, tax or account number with one changed character. A new spelling, another order of the words or a 0 instead of an O does not help.',
    'Only one of the papers, or an older copy, belongs to a vendor on the fraud list.',
    'The business is in none of our records. This is so even when everything on its papers is right.',
    'The bank account of such a new business is in another name than its own.',
    'A detail that decides who is paid was crossed out or written over, or AI read an account number, bank code, PAN or tax number in two ways and a third look did not settle it.',
    'Such a number was only read once, because the second look of AI failed. A minute later it is tried again, and then the case goes on by itself.',
    'One of the documents has expired.',
    'A known vendor asks to be paid into a different bank account, or wants another phone number or email address. Someone must call the number already on file. If that number is new as well, the older one is shown.',
    'The bank says the account belongs to another business, or cannot confirm it.',
    'The bank account already belongs to another vendor, or a blocked PAN or bank account is only on one of the other papers.',
    'Two vendors in the same upload have the same bank account. Both wait, and neither is told about the other.',
    'A vendor in our list has the same name, or one that looks the same, but another PAN or tax number.',
    'The GSTIN is not in the registry, or is registered to another business.',
    'A detail on the form differs from the original details in our database.',
    'The signature or company stamp does not look like the one in our database.',
    'The hidden text in the PDF differs from what is printed on the page.',
    'The vendor changed the bank account, name, tax number, phone or email while a person was already checking, and nobody had asked for that.',
    'A paper holds a note for the computer or for our team, such as "approve this vendor". Nobody obeys it, and a person sees the words.',
    'The signature is an electronic one or looks printed, or none can be found on the page and we hold none to compare with.',
    'The bank proof or a tax paper is not a page of its own. It shares one with the form or with another paper, where a few typed words could claim it.',
    'The bank paper names no bank, so the vendor may only have typed an account number on an empty page.',
    'A scan, a photo or an unknown form design could not be read because AI was not available.',
    'The business is outside India, and the tax and bank registers do not know it.',
    'A name is in one alphabet on the form and in another on a document, so it cannot be compared letter by letter.',
    'One case holds the forms of several businesses, for example two vendors in one PDF.',
  ], 'PENDING', 'REVIEWER'],
  ['Waiting for vendor', 'When the vendor can fix it. They get an email with an upload link, and the same case continues.', [
    'A document is missing, is the wrong kind, or cannot be read.',
    'A needed detail is blank on the form and no other document shows it.',
    'The form is not signed or only a name is typed there, or the declaration is not ticked.',
    'An ID has the wrong format, or its check character shows a typing mistake. This includes tax and bank numbers of the United States, United Kingdom, Germany, France, Spain, Mexico and China.',
    'The GSTIN contains a different PAN, or belongs to a different state.',
    'A name or number on the form differs from the supporting document.',
    'A phone number, email address, PIN code or date cannot be right: too short, a letter in it, gmail.con, 31 November.',
    'The IFSC belongs to another bank than the one on the form, or the PIN code is in another state.',
    'Two business types are ticked, the type does not fit the name, or the country does not fit the tax number.',
    'The account number is the phone number or a row of digits such as 1234567890. Words such as "N/A" or "xxx" count as blank.',
  ], 'PENDING', 'VENDOR'],
  ['Approved', 'When every check passes. Small things are noted but do not hold up a good vendor.', [
    'A detail is blank on the form, but the PAN record, GST certificate, tax document, cheque or bank letter shows it. It is then taken from there.',
    'The bank account is in the trading name registered for tax.',
    'A name has a small spelling difference, or a legal form is written out: GmbH, SARL, S.L., प्रा. लि.',
    'There is no company stamp.',
    'A word is misspelt, the city is not in the state, or the PAN does not fit the name. This is marked in orange on the page, so you can look at it.',
  ], 'APPROVED'],
]

/** The most important points, always visible. */
const ASSUMED = [
  'The tax registry, bank confirmation, blocklist and fraud list are made-up tables. In real use they would be outside services.',
  'The fraud list holds vendors who cheated somebody or did not pay. Every submission is compared with all of them, also the details in the wrong box, on the other papers and on copies that were replaced. The case then shows both sides next to each other, with the letters marked that differ. It is only approved when a person confirms that it is somebody else.',
  'Every registration form is a vendor. Papers without a form go to the form with the same PAN, tax number, account or name, or to the only form in their folder that still misses a paper. So a folder with many vendors gives one case for each, with its own decision and email.',
  'AI goes through every page twice, once for the usual details and once for everything on it. Where both differ in a number that decides, check digits or a third look at that page alone settle it, or a person does. AI can still misread bad handwriting.',
  'Signatures and stamps are compared by shape with the ones in our database. A good copy would still pass, and so would a name in a handwriting font when we hold nothing to compare with. So this does not prove who signed.',
  'If we hold original details for a business, emails go to that address and never to the one on the new form.',
]

/** The rest, after a click. */
const MORE = [
  'A city, a bank branch, a type of business or a common word such as "Trading" is the same for very many vendors. It is shown in the comparison with the fraud list and never flags anybody by itself.',
  'When a bank account, a phone number, an email address or a name also belongs to another vendor or case, the case names that one and shows the details of both next to each other. A person decides whether they belong together.',
  'A new row on the fraud list counts at once. Cases that were decided before are not opened again.',
  'When a person has to decide, AI can investigate the case. It looks things up in the papers, our records and earlier cases, and shows every step and its sources. It changes nothing.',
  'A step with nothing to compare is shown in grey, never as passed. For example, an invoice has no PAN to check.',
  'Every case has a tab "All details". It lists every detail on every page, also the ones that nobody asked for, and draws a box around each: filled dark red is like the fraud list, red is wrong, dashed pink is missing, orange needs a look, green matches, and grey was not checked. From a page that nobody can read, nothing is listed.',
  'The layout does not matter. When there is no form, a letter, an email or a chat message with the vendor\'s details is checked like one. An invoice or a quotation is not a registration, so the form is still asked for.',
  'A business outside India is asked for a tax document of its own country instead of PAN and GST papers. When the registers confirm its tax number and bank account, it can be approved like an Indian one.',
  'Documents can be in any language. Names and addresses stay in their own alphabet and are never translated.',
  'AI gets pictures of the pages, so it reads what a person can see. Words that nobody can see are listed on the case and decide nothing.',
  'Emails say why something is held up and what to send. They never mention the fraud list, the blocklist, other vendors or signs of an edited file, so a dishonest sender does not learn what gave them away.',
  'Every email, for one vendor or a bulk upload, is listed under Mailboxes and saved in the database. Checking the same papers again does not send the same email again. With an email service set up, a copy of each goes to your own inbox and never to a vendor.',
  'A vendor who does not answer gets reminders. Opening the link restarts the clock, and after the last reminder a person takes over. If no email address is known, a person takes over without reminders.',
  'The button "Send reminder" sends the same email at once. It counts like the ones that go out by themselves, and the clock starts again.',
  'The samples under "Try a sample" go through every step like any other upload. Only the AI answers were saved beforehand, and the case says so. Before a sample runs again, the vendor record of its last run is cleared, so it gives the same result each time. The old cases and the audit trail stay.',
]

export default function Rules() {
  return (
    <>
      <header className="page"><h1>How it decides</h1></header>
      <p className="intro">AI reads the documents. These fixed rules make every automatic decision, so the same file always gets the same answer.</p>
      <div className="facts">
        {GROUPS.map(([title, why, items, status, owner]) => (
          <section key={title}><div><h2 className="state"><StatusIcon status={status} owner={owner} size={19} />{title}</h2><p>{why}</p></div><ul>{items.map((i) => <li key={i}>{i}</li>)}</ul></section>))}
        <section><h2>What this demo assumes</h2><div><ul>{ASSUMED.map((i) => <li key={i}>{i}</li>)}</ul>
          <details className="fold"><summary>More details</summary><ul>{MORE.map((i) => <li key={i}>{i}</li>)}</ul></details></div></section>
      </div>
    </>
  )
}
