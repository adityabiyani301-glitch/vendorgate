# VendorGate

Takes a vendor's documents and answers **approved**, **pending** or **rejected**, with the reasons, an email to the vendor, a PDF report and a full audit trail.

## Run it on your computer

Double-click `start.cmd`, wait for `Started BackendApplication`, then open <http://localhost:8080>. The database starts by itself.
Close the window to stop. `test.cmd` runs all tests.

To look inside the local database with DBeaver while the app is running: PostgreSQL, host `localhost`, port `5433`, database `postgres`, user `postgres`, no password. Ready-made queries are in `database/queries.sql`.

For testing by hand, **New submission** has two downloads, each with a checklist of the expected answers:

- 391 right, wrong and incomplete submissions of Indian businesses. Folder `10-not-in-our-database` has 42 of businesses that are in no record, each with a different mistake. Folder `11-strange-layouts` has a letter, a chat, a handwritten sheet, a poster, a photo taken upside down and other papers that look nothing like a form.
- 58 submissions in German, French, Spanish, Chinese, Hindi, Italian and English, in 12 form designs, as PDF, scan, phone photo, PNG and Word. These all need AI.

## Uploading

**New submission** has three ways:

- **One vendor**: all files belong together. If their forms are from different businesses, each vendor still gets a case of their own.
- **Many vendors (bulk)**: hundreds of files at once.
- **A whole folder**: every PDF, JPEG, PNG and Word file in it is taken, also from the folders inside.

Until it is sent, every file stays in a list, also the ones added earlier. Each one can be opened, renamed, swapped for another file or removed. The list survives a visit to another page of the site, but not a reload.

For bulk and folder uploads, all files are read first and then sorted by vendor. Every registration form is a vendor. A certificate, PAN record, cheque or other paper without a form goes to the form with the same PAN, tax number, account or name, and otherwise to the only form in its folder that still misses a paper. Every vendor then gets separate checks, a separate decision and a separate email. A case that still holds the forms of several businesses, such as one PDF with two vendors in it, is never approved by itself. It goes to a person.

## How it works

1. **Receive** the files and check they open. PDF, JPEG, PNG and Word (`.docx`) are accepted. Photos and Word files are turned into a PDF for checking, and the original is kept.
2. **Read** them. Text inside a PDF is read directly. Gemini reads photos, Word files, pages that are pictures, unknown documents, and anything sent for a deep read.
3. **Check nothing is missing**: documents, fields, signature, declaration. A detail that is blank on the form is taken from the document that proves it: PAN from the PAN record, GSTIN, state and business type from the GST certificate, the tax number from the tax document, account number and IFSC from the cheque or bank letter, name and address from the registration papers. The report says where it came from. The vendor is asked only for what no document shows. Contact person, email, phone, signature and declaration must be on the form.
4. **Check every value**: ID formats and check characters, phone and email, dates that do not exist or lie in the future, PIN code and state, IFSC and bank, business type and name, placeholders such as "N/A", details crossed out by hand, misspelt words, totals on invoices, expired certificates.
5. **Compare the documents** with each other, including the PAN and state inside the GSTIN. A difference is explained, for example "digits 6 and 7 are swapped".
6. **Check our records**: original details of the business, tax registry, bank confirmation, blocklist, existing vendors. A person can fetch the original details with one click and sees every box that is missing or different.
7. **Decide** with fixed rules.
8. **Tell the vendor** by email, with a link to send what is missing. Every mail, for one vendor or a bulk upload, is saved in the database and listed on the **Mailboxes** page, also when no address is known. With an email service set up, a copy of each one goes to one real inbox of your own, one after the other. When the service refuses, for example because its daily limit is reached, the copies wait and follow by themselves. A vendor who does not react gets reminders (`REMINDER_AFTER`, `REMINDER_MAX`), then a person takes over. If no email can reach the vendor, a person takes over after the same waiting time. An approved vendor gets a success email.

A step that has nothing to compare is shown in grey and says why. It is never shown as passed.

**A business that is in no record** gets every check of steps 3 to 5. Mistakes go back to the vendor as usual. When nothing is wrong, the case still goes to a person, because nobody has confirmed the tax registration and the bank account yet. Once a person approves it, the business is in the vendor list.

**All details.** This tab of a case shows the pages with a box around every detail, also details that nobody asked for, and a list beside them:

| Box | Meaning |
|---|---|
| Red | Wrong. The vendor has to correct it. |
| Pink, dashed | Missing, although it is needed |
| Orange | May be fine, but a person should look |
| Green | A check confirmed it |
| Blue | Blank here, but shown on another document |
| Grey | Only read. There is nothing to check it against. |

The PDF report has the same boxes. For cases from before this tab existed, the button **List every detail** asks AI for the full list once.

**Papers that do not look like a form.** AI answers two questions about a file: what the usual values are, and what every single detail on the pages is and where. The two answers are put together, so one often fills a gap of the other. When there is no form, a letter, an email or a chat with the vendor's details is checked like one. An invoice or a quotation is not. When the list of details fails because Google is busy, it is asked for again up to three times, and an open case is checked again if the list shows something new.

**Businesses outside India** are not asked for PAN, GSTIN, GST certificate or IFSC. They send the form, a tax document of their country and a bank letter. When the registers (`tax_registry_abroad`, `bank_registry_abroad`) confirm the tax number and the bank account, the business is approved like any other. If they do not know it, a person decides. Check digits are known for the United States, United Kingdom, Germany, France, Spain, Mexico and China. For other countries the numbers are only compared between the documents.

**Languages.** Gemini reads documents in any language and copies names and addresses in their own letters. Names are compared inside one alphabet: `ü`, `ue` and `u` count as the same, and so do `GmbH` and `Gesellschaft mit beschränkter Haftung`. When one document has a name only in Chinese or Hindi and another only in English, a person compares them.

AI only reads. It never decides, so the same file always gets the same answer and every decision can be explained.
When a Gemini model has no calls left or is overloaded, a backup model takes over (`GEMINI_BACKUP_MODELS`). If all are unavailable, the case goes to a person, who types in the details and gets the same checks.

## Choices worth explaining

| Choice | Why |
|---|---|
| Reject only on confirmed facts | A wrong rejection loses a good vendor. Doubts go to a person. |
| Changed bank details always need a phone call to the number on file | The new form could come from a fraudster, including its phone number and email. |
| The vendor is told what to correct, but never about the blocklist, other vendors or signs of an edited file | An honest vendor can fix it. A dishonest one does not learn what gave them away. |
| Bank account in a registered trading name is fine | It is the same business. Blocking it would create needless work. |
| Audit entries cannot be edited or deleted | The database itself refuses. |

## Limits

- Word files keep their text, tables, tick boxes and pictures, but not their exact layout. Old `.doc` files have to be saved as `.docx` first. Hindi and Chinese letters are drawn with a font of the computer that runs the app. Letters that no font there has become question marks.
- A signature on a Word form, or on a photo that does not show the whole page, may need a person to compare it.
- All companies, IDs, banks and registries are made up. In real use, the lookups in step 6 would be outside services.
- Signatures and stamps are compared by shape with the pictures in the `specimens` table. A careful copy would pass, so this does not prove who signed. The limits were set on made-up marks and need setting again for real ones.
- AI can misread bad handwriting or put a typing mistake right without saying so. Where its two readings of a number differ, the page says so. For an account number or bank code that nothing else confirms, a person has to look.
- The place of a box comes from the text of a PDF and is exact. On photos and scans AI estimates it, so a box can sit a little beside the word.
- There is no login. Anyone with the address can use the app, so use it only with made-up data.
- "Reset demo data" clears everything, including the audit trail. It exists for rehearsing demos.

## Folders

- `backend` Java and Spring Boot. Rules are in `rules/RuleEngine.java`.
- `frontend` React website.
- `database/queries.sql` ready-made queries for DBeaver. The tables themselves are created by the files in `backend/src/main/resources/db/migration`, and the made-up vendors are filled in at the first start.
- `sample-maker` creates the foreign test documents with the records that belong to them, and the strange layouts (`strange.mjs`). It needs Chrome and Microsoft Word. The app itself does not need it.
- `Dockerfile`, `render.yaml` for putting it online.
- `.env.example` lists the settings. Copy it to `.env` and fill in your keys there. `.env` never goes to GitHub.
