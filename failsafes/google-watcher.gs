/**
 * Looks at the Sentinel website every 5 minutes, from your own Google account. When it does not answer, this asks Render to
 * start it again and sends you an email. You get a second email when it is back.
 *
 * Set up once:  1. Gear on the left > Script Properties > add HOOK (the Deploy Hook of Render, a secret). Never write it in here.
 *               2. Choose "start" next to "Debug" above, click "Run" and allow it.
 * More:         "testRestart" starts the website again although nothing is wrong. "stop" switches the watcher off.
 */
const SITE = 'https://sentinel-vendor-onboarding.onrender.com';
const EVERY_MINUTES = 5;
/** Minutes to wait before Render is asked again. Each start uses about 3 of the 500 build minutes in a month. */
const PAUSES = [0, 15, 30, 60];
/** The database is free as well, and it should be able to sleep. So it is only looked at now and then. */
const DATABASE_EVERY_HOURS = 3, SECOND_EVERY_HOURS = 24;
/** Milliseconds by which the timer may be off. */
const LATE = 120000;

function start() {
  const hook = box_().getProperty('HOOK') || '';
  if (!/^https:\/\/api\.render\.com\/deploy\/srv-[\w-]+\?key=[\w-]+$/.test(hook.trim())) {
    throw new Error('Add HOOK first: gear on the left > Script Properties. It starts with https://api.render.com/deploy/srv-');
  }
  stop();
  ['downSince', 'asked', 'lastAsked', 'databaseAt', 'secondAt'].forEach(name => box_().deleteProperty(name));
  ScriptApp.newTrigger('look').timeBased().everyMinutes(EVERY_MINUTES).create();
  const code = ask_(SITE + '/actuator/health');
  mail_('The Sentinel watcher is on', 'It looks at your website every ' + EVERY_MINUTES + ' minutes. Right now the website ' + (code === 200 ? 'answers.' : 'does not answer (' + said_(code) + ').')
    + '\n\nYou only hear from it again when something is wrong.');
}

function stop() {
  ScriptApp.getProjectTriggers().forEach(t => ScriptApp.deleteTrigger(t));
}

/** Proves that the link in HOOK works. The website stays online meanwhile. */
function testRestart() {
  const code = askRender_();
  mail_(code === 200 || code === 202 ? 'Test: Render accepted the restart' : 'Test: Render refused the restart',
    code === 200 || code === 202 ? 'The link in HOOK works. In about 4 minutes there is a new entry under "Events" at Render.' : refused_(code));
}

/** The timer calls this. */
function look() {
  const lock = LockService.getScriptLock();
  if (!lock.tryLock(1000)) return; // the last look is not finished yet
  try {
    const box = box_(), known = Number(box.getProperty('downSince')) || 0;
    let code = ask_(SITE + '/actuator/health');
    // One missed answer means nothing. While it is known to be down, one look is enough.
    for (let i = 0; i < 2 && down_(code) && !known; i++) {
      Utilities.sleep(20000);
      code = ask_(SITE + '/actuator/health');
    }
    if (down_(code)) gone_(box, known, code);
    else {
      if (known) back_(box, known);
      others_(box);
    }
  } finally {
    lock.releaseLock();
  }
}

function gone_(box, known, code) {
  const now = Date.now(), since = known || now, asked = Number(box.getProperty('asked')) || 0, last = Number(box.getProperty('lastAsked')) || 0;
  if (!known) box.setProperty('downSince', String(now));
  // A little less than that, because the timer is not exact.
  if (now - last < PAUSES[Math.min(asked, PAUSES.length - 1)] * 60000 - LATE) return;
  const answer = askRender_(), taken = answer === 200 || answer === 202;
  box.setProperties({ asked: String(asked + 1), lastAsked: String(now) });
  // The first time, and once more when it takes longer than it should.
  if (asked === 0 || asked === 2) {
    mail_(taken ? 'Sentinel is down, a restart is on its way' : 'Sentinel is down and could not be restarted',
      'Your website has not answered since ' + time_(since) + ' (' + said_(code) + ').\n\n'
      + (taken ? 'Render was asked to start it again. That usually takes about 4 minutes. You get an email when it is back.' : refused_(answer))
      + '\n\nBy hand: open https://dashboard.render.com, click the service, then "Manual Deploy" > "Restart service".');
  }
}

function back_(box, since) {
  ['downSince', 'asked', 'lastAsked'].forEach(name => box.deleteProperty(name));
  mail_('Sentinel is back', 'Your website answers again. It was away from ' + time_(since) + ' to ' + time_(Date.now()) + ', for ' + Math.max(1, Math.round((Date.now() - since) / 60000)) + ' minutes.');
}

/** The database, and the second home of the website when there is one. */
function others_(box) {
  if (due_(box, 'databaseAt', DATABASE_EVERY_HOURS) && !patient_(SITE + '/api/stats')) {
    mail_('The database of Sentinel does not answer', 'The website is online, but its database is not. Look at https://console.neon.tech: is the project there, and are there compute hours left for this month?');
  }
  const second = (box.getProperty('SECOND') || '').trim().replace(/\/+$/, '');
  if (second && due_(box, 'secondAt', SECOND_EVERY_HOURS) && !patient_(second + '/actuator/health')) {
    mail_('The second home of Sentinel does not answer', 'Visitors notice nothing, because the website itself is fine. But nobody would step in for it now. Look at ' + second + ' and at https://railway.com/dashboard.');
  }
}

/** True when it is time again. Remembers that right away. */
function due_(box, name, hours) {
  if (Date.now() - (Number(box.getProperty(name)) || 0) < hours * 3600000 - LATE) return false;
  box.setProperty(name, String(Date.now()));
  return true;
}

/** Something that was asleep needs a moment. */
function patient_(address) {
  for (let i = 0; i < 4; i++) {
    if (i) Utilities.sleep(15000);
    if (ask_(address) === 200) return true;
  }
  return false;
}

/** 403 and 429 say that only this watcher is not welcome at the moment. */
function down_(code) {
  return code !== 200 && code !== 403 && code !== 429;
}

/** @return the number of the answer, or 0 when there was none */
function ask_(address, method) {
  try {
    return UrlFetchApp.fetch(address, { method: method || 'get', muteHttpExceptions: true, followRedirects: false }).getResponseCode();
  } catch (e) {
    return 0;
  }
}

function askRender_() {
  return ask_((box_().getProperty('HOOK') || '').trim(), 'post');
}

function box_() {
  return PropertiesService.getScriptProperties();
}

function refused_(code) {
  return 'Render answered ' + said_(code) + '. ' + (code === 409
    ? 'So it has switched the website off itself. Most likely one of the free limits of this month is used up: look at "Billing" at https://dashboard.render.com.'
    : 'Copy the Deploy Hook again and put it into HOOK.');
}

function said_(code) {
  return code ? 'error ' + code : 'no answer at all';
}

function time_(ms) {
  return Utilities.formatDate(new Date(ms), 'Asia/Kolkata', 'HH:mm');
}

/** To yourself, so no address has to be written in here. */
function mail_(subject, text) {
  MailApp.sendEmail(Session.getEffectiveUser().getEmail(), subject, text + '\n\n' + SITE);
}
