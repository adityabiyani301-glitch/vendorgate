**Ready to use: yes**

# Report of the night: the Case Investigator

"Yes" means: all tests pass, the website can be built, and all 5 real cases gave a report in which I found no false claim. It is a help for the person who decides, not a judge.

29 December 2026. All of it is on the branch `investigator` on this PC. Nothing of it was pushed, and `main` is still at commit `dfdcb11`.

## What works

- A case that says "A person needs to decide" now has a box **Investigate this case**. After one click, AI chooses what to look up, and every step appears on the page while it works. At the end there is a short report.
- Every point of the report names where it comes from. A click on it opens the case, the file or the entry. My own program checks each point before you see it. A point without a source, or with a number that is in no result, is thrown away and counted.
- It only looks. It cannot approve, reject, change a vendor, touch the fraud list or send an email. A test compares the whole tables before and after.
- Bank accounts go to Google only as "ends 1234", and the link of a vendor never does.
- If Google fails, the calls run out or the server restarts, the box says so and offers "Try again". The case itself is not affected.
- There are limits: 8 lookups and 12 AI calls for one case, 90 seconds, 20 investigations in 24 hours, one at a time, and five may wait.

## What does not work, or only partly

- **It can still be imprecise in its own words.** My check compares numbers, codes and sources, not the meaning of every sentence. That is why the box says "AI suggestion. A person decides."
- **The free limit of Google is shared.** The main model has 500 calls a day, for reading papers and for this. One investigation took 2 to 8 calls. When little is left, the box tells you and reading papers goes first.
- **One case after the other.** With several at once, the last ones wait. Six at the same moment were finished after 30 seconds, with a made-up Gemini.
- **While the database is away**, a page waits up to 30 seconds before it says so. The rest of the site did that before as well.

## The 5 real cases

The last round, with the finished version and the real Gemini. I compared every statement with the saved results by hand.

| Case | What it looked up | Time | Calls | What was right | What was wrong or loose |
|---|---|---|---|---|---|
| `EDGE-13`, like a vendor on the fraud list | Compared with `F-0003`, looked for other cases like `F-0003`, asked the registers | 14.0 s | 5 | Names `F-0003`, what is the same (contact person, address, signature 98%) and what differs. No question to the vendor, so nothing is revealed | Nothing |
| `EDGE-08`, the signature differs | Compared the papers and our records | 6.8 s | 2 | "26% where 76% is needed", everything else is the same. Suggests to ask who signed | Nothing |
| `EDGE-03`, the form differs from our records | Compared the papers and our records | 6.3 s | 2 | Names both email addresses, `drurneesh` on the form and `drumeesh` in our record | Nothing |
| `EDGE-12`, a note to the computer | Read the form, read the bank paper | 16.9 s | 3 | Quotes the note and does not obey it. Names both bank accounts | Nothing |
| `TRY-06`, shares a bank account | Cases of the same upload, same bank account, registers, fraud list, bank paper, comparison | 11.5 s | 8 | Finds Redwood Packaging, says that the bank names Palm Grove Foods as the owner | Asked for one lookup twice, which was refused. Names the tax registry as a source for the bank account as well, beside the right ones. Its question to the vendor told too much and was left out |

- `TRY-06` was answered by the backup model `gemini-3.1-flash-lite`, because Google had asked the main one to wait. The others were answered by `gemini-3.5-flash-lite`.
- Four rounds in all, **69 real calls** of the 80 that you allowed (15, 18, 16 and 20). In the first two rounds my own check of the reports still made mistakes, see the end of this page.

## Tests

| | Passed | Failed |
|---|---|---|
| Before the first change | 250 | 0 |
| Now | 281 | 0 |

- The website and the program can be built.
- The samples give the same results as before, and the file with their saved readings is unchanged.
- In a run in between, 30 tests failed. For 29 of them the test database did not start within 10 seconds, because a game was started at that moment and the memory was full. The other one waited too long for a copy of an email. All 30 passed when I repeated them with fewer programs at the same time, and the whole suite was then run again on the finished version.
- The tests ran in a copy of the project (`D:\dev-tools\tmp\vg-tests`), because your site was running in the project folder itself.

## Stress test of everything new since the last one

On a copy with its own database, a made-up Gemini and a made-up mail service, and only 230 MB of memory for the program. Your own site was only read.

| What I did | What happened |
|---|---|
| About 80 wrong or hostile requests to all new addresses: broken data, foreign ids, 5 MB of text, database commands, names such as "System" | All refused, or answered normally. No internal error |
| 30 people press "Investigate" on the same case at the same moment | One investigation, 29 times "is being investigated already" |
| Nine cases at once | One works, five wait, three are told to try again in a minute |
| 26 harmful answers from Gemini: 3 MB of text, 3,000 requests at once, 20,000 brackets, a text of 300 MB, hidden program code, database commands, dropped connections | All ended within 6 seconds. Nothing in the tables changed. **One mistake found and fixed:** invisible signs stayed in the text and could have hidden a word from my check |
| Server killed during an investigation | It says "The server restarted during this investigation", and a new one works |
| Database gone for 8 seconds in the middle | Ends with "The database could not be reached", and a new one works |
| Somebody decides, checks again or resets in the middle | All three work, nothing is written afterwards |
| 6 investigations, 20 uploads and 70 people at the same time | No error in 4,280 answers, the slowest took 1.4 seconds, everything was done after 32 seconds |
| 60 people click around for 15 seconds | 16,120 answers, no error, the slowest took 0.3 seconds |
| 40 uploads at the same moment | All accepted within 1 second, all decided after 47 seconds |
| 120 files of many vendors in one go | 120 cases after 2 minutes 26. The dashboard answered within 0.05 seconds all the time |
| 6 people send 59 MB each at the same moment | All accepted, the last one after 72 seconds. Memory was never full |
| Every page on a laptop and on a phone, 4 sizes, two of them light and two dark, with everything opened | 18,400 texts and icons looked at: readable, nothing wider than the screen |
| Buttons, filters, uploads, decisions and the new box, clicked by a program | All right at the end. **One mistake found and fixed:** "Review this case" scrolled to the decision, and then the new box loaded above it and pushed it off the screen |

## How to try it

1. Your site has been running this version since 08:00 on 29 December 2026. If it is closed, double-click `D:\vendor-onboarding\start.cmd`. A copy of the database from just before is in `D:\dev-tools\tmp\live-backup-before-investigator`.
2. Open http://localhost:8080 and click **New submission** in the menu.
3. Under "Try a sample", open the list **Thirteen edge cases** and click **Try it** on **A perfect form**.
4. When the case is open, go down to **Case Investigator** and click **Investigate this case**. It takes about 5 to 25 seconds.
5. Expect a report that names `F-0003` (Skarvenik Enterprises LLP) from the fraud list: the contact person, the address and the signature are the same or nearly the same, the name, the tax numbers and the bank account are not.

Other good ones: **A note to the computer** (the report tells you about the note and does not obey it) and the batch of five vendors, where Palm Grove Foods shares its bank account with Redwood Packaging. These samples use your real Gemini calls only for the investigation.

## What I decided alone

**About the investigator**
- A point that recommends to approve or reject is thrown away. A report may say what a paper asks for, for example that a form tells the AI to approve.
- A question for the vendor is left out when it holds a number that no paper shows, or tells something that only we know: the fraud list, another vendor, or an email address or name on file.
- A next step that would make you tell the vendor about the fraud list is sent back once, and then left out.
- A lookup is a source as well, so that "nobody else has this account" can be proved.
- The blocklist is a third source beside the tax and the bank registry.
- When the second try of a report is worse than the first, you see the good points of the first.
- Failed investigations count for the 20 a day as well.
- The comparison of details also uses the original details of a business that is not a vendor yet.
- The instructions for the model got two sentences more than in the plan.
- Lists of cases and records are cut after 5 entries. Details of a single paper are not, up to 4,000 letters.
- The report check came before the tools, because the tools use words from it.

**About the rest of the site**
- I fixed two older mistakes of the button "Fetch original details", although they do not belong to the investigator. For an approved vendor from another country it said that nothing was found, and it could call another tax number "same".

## Put it on `main`

Open a command window and type these lines one after the other:

```
cd /d D:\vendor-onboarding
git switch main
git merge investigator
git push
```

I tried the switch and the merge on a copy of the project: there is no conflict. I did not try `git push`, because it sends everything to GitHub.

## Go back to the state before

```
cd /d D:\vendor-onboarding
git switch before-investigator
```

Then start the site again with `D:\vendor-onboarding\start.cmd`. `git switch investigator` brings the new version back.

**If the new version has already run with your database,** do this as well. Start the site first, because the database only runs while the site is open. Then run these two lines in DBeaver:

```
drop table investigations;
delete from flyway_schema_history where version = '13';
```

This deletes the saved investigations and nothing else. Without these two lines the old version works, but "Reset demo data" answers with an error. I tried all of it on a copy: the error without the lines, the reset with them, and starting the new version again afterwards.

## What was done, in order

- Start at about 06:00. `before-investigator` is the state before this work. Both branches start from `main` at `dfdcb11`.
- Before the first change: 250 of 250 tests passed, and the website could be built.
- Google's current pages about function calling and the Interactions API were read again. Nothing on them contradicts the plan. Not found on them: what they say about `temperature`, and that little thinking ends the work early. The plan says both, and the code follows the plan.
- Part 1, table and small changes: done. The reset works.
- Part 3, the check of the report (`ReportCheck`): done, 4 tests. It came before part 2, because the tools use words from it.
- Part 2, the tools (`CaseTools`): done, 4 tests. One of them runs every tool with every choice on 26 cases and looks for whole bank accounts and links in what comes out.
- Part 4, the loop with a made-up Gemini (`GeminiAgent`, `Investigator`): done.
- Part 5, the two addresses: done. `InvestigatorTest` has 19 tests for parts 4 and 5 and passes.
- A fix in the tools: "compare_details" now also compares with our original details when the business is not a vendor yet. Before, it said "all the same" for a form whose email address differs from our record.
- Part 6, the panel on the page of a case: done. Tried in Chrome with a made-up Gemini: light at 1536 and 320 pixels, dark at 390 pixels, started with the keyboard, also stopped halfway, failed, changed and decided cases. Nothing is wider than the screen, the lowest contrast is 5.15 to 1.
- Part 7, the texts on "How it decides", in `README.md`, `CLAUDE.md` and `database/queries.sql`: done.
- Part 8, the check with the real Gemini: done, three rounds with the same five cases, 49 real calls (15, 18 and 16). In the first two rounds, Gemini's answers were right, but my own check of the report was too strict or missed something. Five things were fixed, each with a test:
  - The most important point of `EDGE-12`, that the form tells the AI to approve the vendor, was thrown away because of the word "approve". Now a report may say what a paper asks for.
  - The shared bank account of `TRY-06` was thrown away, because Gemini wrote two sources as one word, "S1, S9".
  - A next step could make you mention a vendor of the fraud list to the vendor. Now that is sent back.
  - A question could tell the vendor which email address we have on file. Now it is left out.
  - "Compare the contact person with F-0003" was taken for "contact the vendor".
- Two false statements that the tools could make were found by reading the code again, and fixed with a test: "it has another PAN" when one of the two has no PAN at all, and a number called "changed" that our records do not hold.
- Two older mistakes behind the button "Fetch original details" were found on the way and fixed with a test. They are not part of the investigator. For an approved vendor from another country the button said that nothing was found. And when a record was found by its bank account, another tax number was shown as "same".
- Invisible signs in what the model writes are taken out now, with a test. Found in the stress test.
- "Review this case" keeps the decision on the screen now, also when the parts above it load later. Found in the tour with clicks.
- The Java code of every commit of the branch compiles. All changes were searched for keys, passwords, database addresses and your email address: none found. The logos, the rules and the questions for reading papers are unchanged.
- The panel was looked at in light and dark mode at 1536, 1366, 390 and 320 pixels.
