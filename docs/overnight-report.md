**Ready to use: no** (work in progress, this line changes at the end)

# Report of the night: the Case Investigator

- Start: 29 December 2026, about 06:00
- Branches: `before-investigator` (the state before this work) and `investigator` (this work). Both start from `main` at commit `dfdcb11`.
- `main` was not changed by this work and nothing of it was pushed.

## Progress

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
