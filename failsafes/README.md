# Failsafes

What keeps the website online when one of the free services fails. Nothing here costs money or asks for a card.

| What goes wrong | What happens by itself |
|---|---|
| The server at Render stops answering | Google looks every 5 minutes (`google-watcher.gs`), GitHub about every 10 to 20 (`.github/workflows/keep-online.yml`). Both ask Render to start the website again. Google sends you an email when it is gone and when it is back. |
| Render as a whole is away, or has switched the website off | A second copy runs at Railway, another company, with the same cases. The front door, a small page at GitHub, opens the copy that answers. A page that is open already shows a link to the other copy after half a minute. |
| The website sends more than the 5 GB that Render allows in a month | The two things that could do that have a limit of their own: the pages for the AI and the large sample files. When the limit of the AI is reached, it rests until the next day, scans go to a person, and the menu says so. |
| The database at Neon is away, or its free hours are used up | After a few minutes the website starts again with a reserve, and says so on top of every page. It returns to the usual one by itself, as soon as that is back and no case was checked for ten minutes. Once a day it tries whether the reserve would work. |
| Gemini has no questions left for today | Two other models take over. After that, scans go to a person, and the samples under **Try a sample** still work. |
| Brevo takes no more emails today | They wait in the database and follow by themselves. |
| A new version of the code does not start | Render keeps the old one online. |
| Somebody finds the button "Reset demo data" | It asks for your PIN. |

## Set up once

Do them in this order. Each one helps by itself, so you can stop after any of them. Never put a key, a password or the Deploy Hook into a file, a chat or a screenshot.

### 1. The watcher at Google

1. Open <https://script.google.com>, click **New project** and replace everything in the editor with the text of `google-watcher.gs`. Save with Ctrl+S.
2. Click the gear on the left, then **Add script property**. Property: `HOOK`. Value: the **Deploy Hook** from the settings of your service at Render. Click **Save script properties**.
3. Go back to the editor, choose **start** beside **Debug** and click **Run**. Google warns because the script is not checked by Google. It is yours, so click **Advanced**, **Go to ...** and **Allow**.
4. You get the email "The Sentinel watcher is on". Then choose **testRestart** and click **Run** once. The email "Render accepted the restart" proves that the link works. The website stays online meanwhile.

### 2. The reserve database at Neon

1. Open <https://console.neon.tech> and the project of the website. Click **Connect**, switch **Connection pooling** off and copy the connection string.
2. Go to the list of your projects and click **Import database** beside **New Project**. Paste the string and click **Run Checks**. Warnings are fine.
3. Click **Create new Neon project**. Name: `sentinel-reserve`. Choose another region than the first one, for example Sydney, and the same version of Postgres. Then click **Start import process**. It only reads from the first database.
4. Open the new project, click **Connect**, choose the branch **import** and copy its connection string. You need it in step 4.

If the import does not work, create an empty project instead. The website makes its tables and vendors in it by itself, and only the earlier cases are missing.

### 3. The second copy at Railway

1. Open <https://railway.com> and log in with GitHub. Click **New Project**, then **GitHub Repository**, and give Railway only the repository `vendorgate`. Choose it. In a project that is there already, it is **+ Add**, then **GitHub Repository**. If the list does not have it, give Railway access at <https://github.com/apps/railway-app/installations/new>.
2. In the same project click **+ Add**, then **Database**, then **PostgreSQL**. This is the reserve of this copy.
3. Click the box `vendorgate`, then **Variables**, then **RAW Editor**. Paste this, with the values that your service at Render has under **Environment**:

   ```
   DATABASE_URL=as at Render
   DATABASE_BACKUP_URL=${{Postgres.DATABASE_URL}}
   GEMINI_API_KEY=as at Render
   GEMINI_MODEL=gemini-3.5-flash-lite
   GEMINI_BACKUP_MODELS=gemini-3.1-flash-lite,gemini-3.5-flash
   AI_DAILY_LIMIT=500
   BREVO_API_KEY=as at Render
   MAIL_FROM=as at Render
   MAIL_REDIRECT_TO=as at Render
   ADMIN_PIN=as at Render
   OTHER_HOME=https://sentinel-vendor-onboarding.onrender.com
   ```

4. Click **Settings**. Under **Networking** click **Generate Domain**, then the pencil beside the address, and change its name to `sentinel-vendor-onboarding`. If you can choose a region under **Scale**, take **Southeast Asia**, which is next to the database. Then click **Deploy** on top.
5. After a few minutes <https://sentinel-vendor-onboarding.up.railway.app> shows the same cases. When nobody uses it, it sleeps, and the first visitor waits up to a minute. Do not add this address to UptimeRobot, because awake all day it would use up the free $5 of a month.

If Railway says that deploys on free and trial plans are paused, it has too much to do. Try again some hours later. Until then, do the other steps without this copy: leave out `OTHER_HOME` in step 4, and the whole step 6.

If this copy has no cases and a note about a reserve, Railway has not verified your GitHub account and blocks the way to the database at Neon. Open <https://railway.com/verify>. Until then, this copy works with its own database, without the earlier cases.

Railway gives a new account 30 days on trial. After that, or when Railway writes that the trial is over, choose the plan **Free** under **Plans** and click **Redeploy** at the service. Otherwise this copy stays off.

If your copy got another name, change it in `front-door/index.html`, where it stands twice.

### 4. Tell Render about both

Open your service at Render, click **Environment** and add two variables:

- `DATABASE_BACKUP_URL`: the connection string of the branch **import** from step 2.
- `OTHER_HOME`: `https://sentinel-vendor-onboarding.up.railway.app`

Save and deploy. The website stays online meanwhile.

Five minutes later, <https://sentinel-vendor-onboarding.onrender.com/api/status> says behind `"reserve"` whether it would work:

| Words | Meaning |
|---|---|
| `ready, with 5 cases` | It works, and has the cases up to the import |
| `ready, still empty` | It works, without the earlier cases |
| `does not answer` | The connection string is wrong. Copy it again at Neon |
| `the same as the usual database` | The connection string is the one of the first project. Take the one of `sentinel-reserve` |
| `none` | The variable is missing, or its name is not written exactly like above |

### 5. The front door at GitHub

1. Open <https://github.com/new>. Name: `sentinel`. Choose **Public**, because GitHub shows pages of private repositories only for money. There is nothing secret in the three files. Click **Create repository**.
2. Click **uploading an existing file**, drag the three files from `failsafes\front-door` into the window and click **Commit changes**.
3. Click **Settings**, then **Pages**. Under **Branch** choose **main** and click **Save**.
4. After a minute or two the page is at `https://<your GitHub name>.github.io/sentinel/`. This is the address to give to others.

To show a video to somebody who has to wait, write its address between the two quotes of `const VIDEO = ''` in `index.html`.

### 6. Have Google look at the second copy too

Open the project of step 1 again, click the gear and add the script property `SECOND` with the value `https://sentinel-vendor-onboarding.up.railway.app`. Google then opens that copy once a day and writes to you when it does not answer.

## When something is wrong

- **Look first** at the front door. When it opens the website, visitors can use it, whatever else is broken.
- **Render**: the page **Events** of your service says what happened. **Manual Deploy** starts it again. The traffic of this month is under **Metrics**. A second free service in the same workspace would use up its 750 free hours.
- **Neon**: the first page of the project shows how many of its free hours are used.
- **Railway**: the box of the service shows whether it runs, sleeps or has stopped, and **Usage** shows what is left of the $5 of this month.
