# Failsafes

What keeps the website online when one of the free services fails. Nothing here costs money or asks for a card.

| What goes wrong | What happens by itself |
|---|---|
| The server at Render stops answering | Google looks every 5 minutes (`google-watcher.gs`), GitHub about every 10 to 20 (`.github/workflows/keep-online.yml`). Both ask Render to start the website again. Google sends you an email when it is gone and when it is back. |
| Render as a whole is away, or has switched the website off | The website also runs at Azure, another company, with the same database. The front door, a small page at GitHub, opens Render, and Azure when Render has been silent for four seconds. A page that is open already shows a link to the other server after half a minute. |
| Both of them are away | After ten seconds the front door opens a saved copy of the website. Every page, case, file and report can be opened there, but nothing can be uploaded or decided. As soon as the website at Render answers again, a link leads back to it. |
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

### 3. The second server at Azure, for students

It needs no card. Students of a college get $100 for a year. The server costs 1.7 cents an hour in Indonesia, so the credit lasts about eight months. When it is used up, Azure switches the server off and sends no bill.

1. Open <https://signup.azure.com/studentverification?offerType=1>, sign in with a personal Microsoft account and confirm the email at your college address. <https://portal.azure.com> then lists **Azure for Students** under **Subscriptions**.
2. Install the Azure tool from <https://aka.ms/installazurecliwindows>, open a terminal in the folder of this project and run these steps, one after the other. The first one opens the sign-in of Microsoft in your browser.

   ```
   node failsafes/azure/azure.mjs login
   node failsafes/azure/azure.mjs look
   node failsafes/azure/azure.mjs make
   node failsafes/azure/azure.mjs settings <file with the address of the database>
   node failsafes/azure/azure.mjs deploy <vendorgate.jar>
   node failsafes/azure/azure.mjs check
   ```

   `make` takes the nearest region that the subscription may use. `settings` reads the keys from `.env` and the address of the database from a text file, and shows none of them. `check` compares every case, page and report with Render.
3. After a few minutes <https://sentinel-vendor-onboarding.azurewebsites.net> shows the same cases. It never sleeps.

"Reset demo data" does not work there, because its PIN is a random one that nobody knows. Use it at Render.

After a change of the website, Render takes the new version by itself and Azure does not. For Azure, run `npm run build` in `frontend`, then `.\mvnw.cmd package "-Dmaven.test.skip=true"` in `backend`, then `deploy` again. The older version goes on working there until the new one is ready, about two minutes later. After a change to the tables of the database, do it right away.

### 4. Tell Render about the reserve

Open your service at Render, click **Environment** and add the variable `DATABASE_BACKUP_URL` with the connection string of the branch **import** from step 2. Save and deploy. The website stays online meanwhile.

Five minutes later, <https://sentinel-vendor-onboarding.onrender.com/api/status> says behind `"reserve"` whether it would work:

| Words | Meaning |
|---|---|
| `ready, with 5 cases` | It works, and has the cases up to the import |
| `ready, still empty` | It works, without the earlier cases |
| `does not answer` | The connection string is wrong. Copy it again at Neon |
| `the same as the usual database` | The connection string is the one of the first project. Take the one of `sentinel-reserve` |
| `none` | The variable is missing, or its name is not written exactly like above |

### 5. The front door and the saved copy at GitHub

1. Open a terminal in the folder of this project and run `node frontend/saved/make.mjs D:\sentinel-pages`. It reads the cases from the website, changes nothing there, and puts all files into that folder within a minute or two. If it says that a package is missing, run `npm install` in `frontend` first.
2. Open <https://github.com/new>. Name: `sentinel`. Choose **Public**, because GitHub shows pages of private repositories only for money. Everybody can then read the made-up vendors and the cases, as on the website itself. No key is in the files, and the personal links in the emails are shortened. Click **Create repository**.
3. Click **uploading an existing file**, drag everything that is in `D:\sentinel-pages` into the window and click **Commit changes**. GitHub takes 100 files at once. With more than about eight cases, use git instead.
4. Click **Settings**, then **Pages**. Under **Branch** choose **main** and click **Save**.
5. After a minute or two the page is at `https://<your GitHub name>.github.io/sentinel/`. This is the address to give to others. The saved copy is behind it, at `/sentinel/saved/`.
6. Open your service at Render, click **Environment** and add the variable `OTHER_HOME` with the value `https://sentinel-vendor-onboarding.azurewebsites.net`. Save and deploy. Now somebody who is on the website when its server goes away gets a link to the same page at Azure. Without step 3, take `https://<your GitHub name>.github.io/sentinel/saved`, and take the second address out of `HOMES` and out of the links in `front-door/index.html`.

The saved copy shows the cases of the day on which it was made. When you want newer ones in it, do 1 and 3 again. In the repository the button is then **Add file**, **Upload files**.

To show a video to somebody who has to wait, write its address between the two quotes of `const VIDEO = ''` in `index.html`.

### 6. Have Google look at the second server too

Open the project of step 1 again, click the gear and add the script property `SECOND` with the value `https://sentinel-vendor-onboarding.azurewebsites.net`. Google then opens it once a day and writes to you when it does not answer.

## When something is wrong

- **Look first** at the front door. When it opens the website, visitors can use it, whatever else is broken. When it opens the saved copy, a note on top says so.
- **Render**: the page **Events** of your service says what happened. **Manual Deploy** starts it again. The traffic of this month is under **Metrics**. A second free service in the same workspace would use up its 750 free hours.
- **Neon**: the first page of the project shows how many of its free hours are used.
- **Azure**: <https://portal.azure.com> shows the website under **App Services**, with **Restart** on top, and what is left of the credit under **Education**.
