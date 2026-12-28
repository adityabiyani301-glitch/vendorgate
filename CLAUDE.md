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
| Dark green `#123B3A` | Header text, links, main buttons, the title of the report | A status |
| Amber `#F5A524` | Only inside the logo files | Buttons, decoration, warnings |
| White, and very light grey `#F4F6F5` | Background of the page | |

- Approved, pending and rejected keep their own colours and always come with a word and an icon. `StatusBadge` and `StatusIcon` in `ui.tsx` do that.
- The approved green `#006C10` must look clearly different from the brand green.
- Nobody could read `#123B3A` on a dark page. So the dark mode uses lighter tones of the same green: `#8FD0CA` for links and `#2A7873` for main buttons.
- Text needs a contrast of at least 4.5 to 1, in both modes.

## Before a change to the website is done

Look at it in light and in dark mode, on a laptop and on a phone. The header has to work on a screen that is 320 pixels wide.
Then run `test.cmd` and a production build (`npm run build` in `frontend`).
