# Sentinel

**Vendor Onboarding.** Every vendor checked before approval.

Takes a vendor's documents and answers **approved**, **pending** or **rejected**, with the reasons, an email to the vendor, a PDF report and a full audit trail.

- **Website:** <https://sentinel-vendor-onboarding.onrender.com> (no login, all vendors are made up)
- **Video, 5 minutes:** <https://www.loom.com/share/0fe1494508624838bed58140658016dc>
- **If the website does not open:** <https://adityabiyani301-glitch.github.io/sentinel/> finds a server that runs.

## Run it on your computer

Double-click `start.cmd`, wait for `Started LocalApplication`, then open <http://localhost:8080>. The database starts by itself.
Only this computer can open the site, not others in the same network. Close the window to stop. `test.cmd` runs all tests.
The site opens in the light mode. The button **Light or dark** at the bottom of the menu switches it, and the browser remembers the choice.
It fits every screen from a small phone (320 pixels) up, and is tested in Chrome, Firefox and WebKit, the engine of Safari. Edge uses the engine of Chrome.

To look inside the local database with DBeaver while the app is running: PostgreSQL, host `localhost`, port `5433`, database `postgres`, user `postgres`, no password. Ready-made queries are in `database/queries.sql`.

For testing by hand, **New submission** has two downloads, each with a checklist of the expected answers:

- 413 right, wrong and incomplete submissions of Indian businesses. Folder `10-not-in-our-database` has 42 of businesses that are in no record, each with a different mistake. Folder `11-strange-layouts` has a letter, a chat, a handwritten sheet, a poster, a photo taken upside down and other papers that look nothing like a form. Folder `13-fraud-list` has 18 that have something in common with a vendor on the fraud list, and 4 honest ones that only look a little like one. There is no folder 12.
- 58 submissions in German, French, Spanish, Chinese, Hindi, Italian and English, in 12 form designs, as PDF, scan, phone photo, PNG and Word. These all need AI.

Every file has the number of its line in the checklist and the name of its vendor, such as `083-quorila-media.pdf`. The name does not say what is wrong in it. The folder does.

## Try a sample

**New submission** has a button for each of these. One click sends the papers of a made-up vendor through the same process as an upload.

- Samples 01, 02, 03 and 05, and a batch of five vendors in one upload (01, 02, 05, 06 and 07).
- Thirteen edge cases, one for each kind of folder in the test cases: a half-empty form, an ID with a wrong digit, a look-alike email address, a cancelled registration, a grainy scan, four loose files, a locked file, a signature of somebody else, a company from China, a company nobody knows, an email instead of a form, a note to the computer, and a perfect form with two small details of a vendor on the fraud list.

The descriptions do not give the result away. The samples need no key and cost no AI call: the answers of the AI were saved beforehand, and the case says "Read from saved result". Everything after the reading runs live.
The same button always gives the same result. For that, the vendor record that its last run has added is cleared before the next one, and nothing else. Cases, emails and audit entries stay, and both cases get an audit entry about it.

## Uploading

**New submission** has three ways:

- **One vendor**: all files belong together. If their forms are from different businesses, each vendor still gets a case of their own.
- **Many vendors (bulk)**: hundreds of files at once.
- **A whole folder**: every PDF, JPEG, PNG and Word file in it is taken, also from the folders inside.

Until it is sent, every file stays in a list, also the ones added earlier. Each one can be opened, renamed, swapped for another file or removed. The list survives a visit to another page of the site, but not a reload. When the connection breaks on the way, the page sends the files again by itself, and they still count only once.

For bulk and folder uploads, all files are read first and then sorted by vendor. Every registration form is a vendor. A certificate, PAN record, cheque or other paper without a form goes to the form with the same PAN, tax number, account or name, and otherwise to the only form in its folder that still misses a paper. Every vendor then gets separate checks, a separate decision and a separate email. A case that still holds the forms of several businesses, such as one PDF with two vendors in it, is never approved by itself. It goes to a person.

## How it works

1. **Receive** the files and check they open. PDF, JPEG, PNG and Word (`.docx`) are accepted. Photos and Word files are turned into a PDF for checking, and the original is kept. A file that was built to do harm, for example a small one that unpacks to gigabytes, is refused or stopped.
2. **Read** them. The text of our own form as a PDF is read directly, if every letter on the page looks like what is stored in the file. Gemini reads photos, Word files, pages that are pictures, unknown documents, and anything sent for a deep read.
3. **Check nothing is missing**: documents, fields, signature, declaration. A detail that is blank on the form is taken from the document that proves it: PAN from the PAN record, GSTIN, state and business type from the GST certificate, the tax number from the tax document, account number and IFSC from the cheque or bank letter, name and address from the registration papers. The report says where it came from. The vendor is asked only for what no document shows. Contact person, email, phone, signature and declaration must be on the form.
4. **Check every value**: ID formats and check characters, phone and email, dates that do not exist or lie in the future, PIN code and state, IFSC and bank, business type and name, placeholders such as "N/A", details crossed out by hand, misspelt words, totals on invoices, expired certificates.
5. **Compare the documents** with each other, including the PAN and state inside the GSTIN. A difference is explained, for example "digits 6 and 7 are swapped".
6. **Compare with the fraud list**: every detail on every paper with every vendor on that list, see below.
7. **Check our records**: original details of the business, tax registry, bank confirmation, blocklist, existing vendors, and the other vendors in the same upload. A person can fetch the original details with one click and sees every box that is missing or different.
8. **Decide** with fixed rules.
9. **Tell the vendor** by email, with a link to send what is missing. The link only takes files while something is asked for. Every mail, for one vendor or a bulk upload, is saved in the database and listed on the **Mailboxes** page, also when no address is known. With an email service set up, a copy of each one goes to one real inbox of your own, one after the other. The icon on top of it is loaded from the public address of the site (`PUBLIC_URL`), so in a real inbox it only appears once the site is online. The website and the reports only show that address with stars, such as `ra**ku**rs**205@demo.test`. When the service refuses, for example because its daily limit is reached, the copies wait and follow by themselves. A vendor who does not react gets reminders (`REMINDER_AFTER`, `REMINDER_MAX`), then a person takes over. The list and the case show how long a vendor has been waiting, and the button **Send reminder** sends the next reminder at once. It counts as one of them, and the time to the next one starts again. When the same papers are only checked again, the vendor does not get the same email a second time. If no email can reach the vendor, a person takes over after the same waiting time. An approved vendor gets a success email.

A step that has nothing to compare is shown in grey and says why. It is never shown as passed.

**A business that is in no record** gets every check of steps 3 to 6. Mistakes go back to the vendor as usual. When nothing is wrong, the case still goes to a person, because nobody has confirmed the tax registration and the bank account yet. Once a person approves it, the business is in the vendor list.

**The fraud list.** The table `fraud_vendors` holds vendors who cheated somebody or did not pay what they owed. It starts with 24 made-up ones, 16 frauds and 8 defaulters, from India and six other countries. The page **Fraud list** shows them all.

| What a submission has in common with one of them | What happens |
|---|---|
| PAN (also inside a GSTIN), tax number or bank account | Rejected |
| One of these three, but only on another paper or on a copy that was replaced since | A person compares the two |
| Name, trading name, account holder, contact person, address, phone, email, website or signature, the same or nearly the same. Or a PAN, tax or account number with one other character | A person compares the two |
| Only what many have in common: the city, the bank, the surname, words such as "Traders" | Nothing |

Details in the wrong box or in an extra line of the form count as well. Another spelling, another order of the words, another kind of company, `0` instead of `O` or another ending of a web address hides nobody.
A flagged case has the label "Fraud match" in the list of all cases. It shows both sides next to each other, with the letters marked that differ, and it can only be approved when a person confirms that this is somebody else. The vendor is not told. To put somebody on the list, add a row to the table. It counts from the next submission on. `database/queries.sql` has a query for that.

**Something in common with another vendor.** A check can find the bank account, the phone number, the email address or the name of a submission at another vendor or in another case. That may be one company with two businesses, or one person who poses as two. The case then names the other one and puts the details of both next to each other, with a link to it, and the list of all cases says "Same bank account as" with its number. The same is there for a file or a business that was sent before. This only shows it to a person. It changes no decision.

**All details.** This tab of a case shows the pages with a box around every detail, also details that nobody asked for, and a list beside them. It starts with only the problems, if there are any:

| Box | Meaning |
|---|---|
| Dark red, filled | The same as, or nearly the same as, a vendor on the fraud list |
| Red | Wrong. The vendor has to correct it. |
| Pink, dashed | Missing, although it is needed |
| Orange | May be fine, but a person should look |
| Green | Matches. A check confirmed it. |
| Blue | Blank here, but shown on another document |
| Grey | Not checked. There is nothing to check it against. |

The PDF report has the same boxes. For cases from before this tab existed, the button **List every detail** asks AI for the full list once. From a page that nobody can read, nothing is listed, because AI would make the details up. The tab says so, and the vendor has to send a better copy.

**Papers that do not look like a form.** AI answers two questions about a file: what the usual values are, and what every single detail on the pages is and where. The two answers are put together, so one often fills a gap of the other. When there is no form, a letter, an email or a chat with the vendor's details is checked like one. An invoice or a quotation is not. When the list of details fails because Google is busy, it is asked for again up to three times, and an open case is checked again if the list shows something new.

**Businesses outside India** are not asked for PAN, GSTIN, GST certificate or IFSC. They send the form, a tax document of their country and a bank letter. When the registers (`tax_registry_abroad`, `bank_registry_abroad`) confirm the tax number and the bank account, the business is approved like any other. If they do not know it, a person decides. Check digits are known for the United States, United Kingdom, Germany, France, Spain, Mexico and China. For other countries the numbers are only compared between the documents.

**Languages.** Gemini reads documents in any language and copies names and addresses in their own letters. Names are compared inside one alphabet: `ü`, `ue` and `u` count as the same, and so do `GmbH` and `Gesellschaft mit beschränkter Haftung`. When one document has a name only in Chinese or Hindi and another only in English, a person compares them.

AI reads the documents, and it can investigate a case for a person. It never decides. Fixed rules do, so the same file always gets the same answer and every decision can be explained.
When a Gemini model has no calls left or is overloaded, a backup model takes over (`GEMINI_BACKUP_MODELS`). When it only takes long, a backup model is asked at the same time, and the first good answer counts. If all are unavailable, the case goes to a person, who types in the details and gets the same checks.

## Case Investigator

When a case needs a person, its page has the button **Investigate this case**. AI then looks for what that person needs to know. It chooses each lookup because of what it has found so far, and the steps appear one by one. At the end it writes a short summary, what matches, what does not match, what is unclear, a next step and, if it helps, a question for the vendor. Every point names its sources.

| Tool | What it looks at |
|---|---|
| `read_document` | Every value that was read from one of the papers |
| `compare_details` | The form, the other papers and our records next to each other |
| `search_records` | Who else in our records has this PAN, GSTIN, tax number, bank account, phone, email or name |
| `check_registers` | Tax registry, bank registry and blocklist |
| `compare_fraud_list` | The case next to an entry on the fraud list |
| `find_related_cases` | Other cases with the same number, account, name, file, upload or fraud list entry |

**What it cannot do.** It cannot approve, reject, change a detail or write to anybody. All its tools only read, and none of them can open another case. The question for the vendor can be copied, and nothing sends it. A text in a document that gives orders to the computer is evidence for it, and never an order.

**How a made-up claim is stopped.** Plain code checks the report, not the AI. Every point needs a source that was really shown in this investigation, and every number and code in it must be in the case or in the results. Otherwise the point is left out, and the page says how many were. A report that recommends to approve or to reject goes back once and then loses that part. A question that would tell the vendor about the fraud list, other vendors or an edited file is left out. This check cannot see whether a sentence without a number is right, so read the sources before you decide.

**Limits.** At most 8 lookups, 12 questions to Gemini and 90 seconds for one investigation, one at a time, and `AGENT_DAILY_LIMIT` (20) in 24 hours for the whole site. It only starts while enough questions are left for the day, because they are the same ones that reading documents needs. When Gemini fails in the middle, the page shows the facts that were found, without a report. Without a Gemini key the button is off.

**What goes to Google.** For an investigation, the values of the case that the lookups show, such as names, addresses, phone numbers and tax numbers, also those of other vendors that share something with it. Bank accounts only with their last four digits. No pictures, no emails and no link of a vendor.

## Choices worth explaining

| Choice | Why |
|---|---|
| Reject only on confirmed facts | A wrong rejection loses a good vendor. Doubts go to a person. |
| Changed bank details, phone numbers and email addresses always need a phone call to the number on file | The new form could come from a fraudster, including its phone number and email. One who gets the phone number changed first could later confirm the new bank account. |
| Being like a vendor on the fraud list does not reject anybody. The same PAN, tax number or bank account does | Two honest businesses can share a building or a name. Nobody shares a PAN by chance. |
| The vendor is told what to correct, but never about the fraud list, the blocklist, other vendors or signs of an edited file | An honest vendor can fix it. A dishonest one does not learn what gave them away. |
| AI only gets pictures of the pages. Sentences that speak to the computer are shown to a person | "Approve this vendor", in white letters or in plain sight, must not work. |
| A cheque or certificate that shares its page with the form or another paper goes to a person | A few typed words on a tax paper passed as a cancelled cheque. |
| A bank paper that names no bank goes to a person, and a letter in which the vendor writes down its own account is no bank paper | "Our cheque book is finished, these are our bank details" counted as proof. |
| A saved answer of the AI only counts for the question it was given to | After an update, papers that were read before would still have been judged by the old answers. |
| What counts is what the page shows, not what is stored in the file | A PDF can show one account number and hold another. |
| AI sees the form apart from the other papers, and reads a page alone when a number on it is in doubt | It expects the same account number everywhere. Beside the form, it read the number of the form on cheques that showed another one. |
| When a detail changes while a person is checking, they see the old and the new one, and an approval only counts for the papers on their screen | Otherwise a confirmed bank account could be swapped just before the approval. |
| No links or odd names from the papers in our emails | Otherwise a stranger could write to a real vendor in our name. |
| Bank account in a registered trading name is fine | It is the same business. Blocking it would create needless work. |
| AI may choose its lookups in an investigation, but plain code checks its report, and only a person decides | A model can sound sure and be wrong. A number without a source is not shown. |
| Audit entries cannot be edited or deleted | The database itself refuses. |

## Limits

- Word files keep their text, tables, tick boxes and pictures, but not their exact layout. Old `.doc` files have to be saved as `.docx` first. Hindi and Chinese letters are drawn with a font of the computer that runs the app. Letters that no font there has become question marks.
- A signature on a Word form, or on a photo that does not show the whole page, may need a person to compare it.
- All companies, IDs, banks and registries are made up. In real use, the lookups in steps 6 and 7 would be outside services.
- Signatures and stamps are compared by shape with the pictures in the `specimens` table. A careful copy would pass, so this does not prove who signed. The limits were set on made-up marks and need setting again for real ones.
- Somebody who changes every single detail, the signature too, is not recognised as one from the fraud list.
- A font that imitates handwriting passes for a signature when there is no picture on file to compare it with.
- Google's free tier answers 500 questions a day for the main model, but only about 20 for `gemini-3.5-flash`, the last one that steps in for it. A file needs about three questions, or twice as many while Google is busy, and an investigation two to six, never more than twelve. When no model is left, a person has to look.
- A new kind of harmful file can still force the app to start again. That takes about ten seconds and happens at most twice for each file. No case is lost.
- AI can misread bad handwriting or put a typing mistake right without saying so. An account number, bank code, PAN or tax number on a picture only counts when two looks agree on it. Where they differ, or one of them fails, AI looks at that page once more. If that does not settle it, a person has to.
- The place of a box comes from the text of a PDF and is exact. On photos and scans AI estimates it, so a box can sit a little beside the word.
- There is no login. Anyone with the address can use the app, so use it only with made-up data. Pages that AI reads and the values of an investigation go to Google.
- On the free plan of Render the app falls asleep after 15 minutes without a visitor, and the next one waits about a minute. While it sleeps, no reminders and no copies of emails go out. What was waiting follows when it is awake again. It stays awake while it still has files to check.
- Render may also switch a free server off at any time. On 1 January 2027 it was off for more than two hours. What keeps the website online anyway, and how to set it up, is in [failsafes/README.md](failsafes/README.md).
- Without a card, Render switches the website off for the rest of a month in which it has sent 5 GB. The pages that AI looks at take most of it, about 3 MB for a file and up to 10 MB for bad photos. So at Render, AI may send 1.2 GB, which is about 400 files, and 70 MB more with each day of the month. When that is used up, AI reading rests until the next day, scans go to a person, and the menu says so. Of the three large downloads for testing, five can go out at once, and after that about one in four days. Do tests with hundreds of files on your own computer, where nothing of this counts.
- A free database at Neon holds 1 GB and can be awake for 400 hours a month. When it is almost full, the app takes no new files and says so, and everything else goes on working. "Reset demo data" makes room again. A page that nobody has touched for half an hour stops asking for news, so that the database can sleep.
- "Reset demo data" on the page **About** clears everything, including the audit trail and what you added to the fraud list. It exists for rehearsing demos.

## Folders

- `backend` Java and Spring Boot. Rules are in `rules/RuleEngine.java`, the Case Investigator is in `agent`. The logo and the icon are in `src/main/resources/public/brand`.
- `frontend` React website.
- `database/queries.sql` ready-made queries for DBeaver. The tables themselves are created by the files in `backend/src/main/resources/db/migration`, and the made-up vendors are filled in at the first start.
- `sample-maker` creates the foreign test documents with the records that belong to them, the strange layouts (`strange.mjs`) and the vendors on the fraud list (`fraud.mjs`). It needs Chrome and Microsoft Word. The app itself does not need it. `samples.mjs` and `Numbered.java` make the papers for **Try a sample**, together with `SampleMaker.java` in the tests. After a change to those papers or to the questions for the AI, `RecordSamples.java` in the tests has to read them once more. It says how.
- `Dockerfile`, `render.yaml` for putting it online. While the image is built, `backend/practice.sh` starts the app once. After that it starts in less than half the time.
- `failsafes` and `.github/workflows/keep-online.yml` keep the website online when a hosting company fails. `frontend/saved` makes a saved copy of it that needs no server. `failsafes/azure` puts a second one at Azure.
- `CLAUDE.md` says how the name, the logo and the colours are used.
- `.env.example` lists the settings. Copy it to `.env` and fill in your keys there. `.env` never goes to GitHub.
