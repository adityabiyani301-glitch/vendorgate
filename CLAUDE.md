# Sentinel

Vendor onboarding, from submission to approval. Java and Spring Boot in `backend`, React in `frontend`, PostgreSQL. `README.md` says what it does and why. All vendors are made up.

## Name

- Site name: **Sentinel**. Subtitle: **Vendor Onboarding**.
- Tagline: "Every vendor checked before approval."
- Full form: Submission Evaluation with Name, Tax and Identity checks, Notification, Escalation and Logging.
- Logo meaning: "The letter i is a lighthouse. It keeps watch and warns of danger early."

The project was called VendorGate before. Folders, Java packages, the database, the settings and the GitHub repository keep that name on purpose. Nobody who uses the site sees it.

## Brand files

The four files are in `backend/src/main/resources/public/brand`, and the site serves them at `/brand/`. Never redraw, recolour, stretch or edit them. A test notices when one of them has changed.

| File | Where it goes |
|---|---|
| `sentinel-logo.svg` | Header of the website, the page of the vendor, and the PDF report. `Logo.java` draws the file itself into the report. |
| `sentinel-logo-dark.svg` | The header and the page of the vendor in dark mode. Only on dark backgrounds. |
| `sentinel-icon.svg` | Browser tab |
| `sentinel-icon.png` | Top of every email, with "Sentinel" as its alt text. Real emails load it from the public address of the site. That setting is `PUBLIC_URL` here, not `APP_URL`. |

## Colours

Every colour has a name at the top of `frontend/src/styles.css`, with one value for light and one for dark mode. Use the names.

| Colour | For | Not for |
|---|---|---|
| Dark green `#123B3A` | Main buttons, the title of the report | A status |
| Lighter green `#12605A` | Links, the line under the chosen tab, the frame of what has the keyboard focus | A status |
| Amber `#F5A524` | Only inside the logo files | Buttons, decoration, warnings |
| Very light grey `#F4F6F5`, and white | The page, and the menu, buttons and boxes on it | |

- Every status has its own colour and always comes with a word and an icon: approved is green `#1C7046`, rejected is red `#A93027`, "Needs a person" is brown `#96540A`, "Waiting for vendor" is blue `#2C5AA8`. `StatusBadge` and `StatusIcon` in `ui.tsx` do that.
- The approved green must look clearly different from the brand green.
- Nobody could read `#123B3A` on a dark page. So the dark mode uses lighter tones of the same green: `#6FCDBD` for links and `#1F7A6E` for main buttons.
- The thin bar on the dashboard has its own lighter tones of the four status colours (`--share-…`), with the numbers and words below it. They are for that bar only.
- Text needs a contrast of at least 4.5 to 1, in both modes.

## Look

- The site opens in the light mode, and the browser remembers the choice of the visitor. The switch is at the bottom of the menu.
- Few boxes. Thin lines divide a page, corners are small: 5 pixels for a label, 6 for a button or field, 8 for a box.
- The menu only has the pages, how much of the AI is used today, and the switch.
- What needs a person comes first. Passed checks, notes and technical details, such as the name of the AI model, are in sections that open on a click.
- Files are named after their vendor. No name of a sample says what is wrong in it.
- Below 1024 pixels a wide table becomes a list (`stack` in `styles.css`). On no screen has anything to be pushed sideways, also with long texts without a space.

## Case Investigator

The package `agent` lets AI look things up for a person who has to decide. Its tools only read: a new tool must not change, send or decide anything, and must not take a case id from the model. No transaction and no database connection may be open during a call to Gemini, because there are only a few connections. Bank accounts go out as "ends 1234" (`CaseTools.Accounts`), never whole, and no link of a vendor goes out at all. `ReportCheck` is plain code and checks every report before anybody sees it. The words for the model are in `Investigator`, and the answers of the page in `Investigation.tsx`.

## Before a change to the website is done

Look at it in light and in dark mode, on a laptop and on a phone. The header has to work on a screen that is 320 pixels wide.
Then run `test.cmd` and a production build (`npm run build` in `frontend`).
The folder `frontend/saved` makes a copy of the website that needs no server, for a day without Render. Run `node frontend/saved/make.mjs <folder>` too: it stops when it does not fit the code any more.
