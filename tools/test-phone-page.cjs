// node tools/test-phone-page.cjs with Playwright and Chromium installed. No network or TV.
const { chromium } = require('playwright');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const root = path.join(__dirname, '../app/src/main/assets/phone');
const site = 'http://192.168.0.2:48116/';
const code = 'a'.repeat(22) + '.' + 'b'.repeat(43);
const policy = "default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self' data:; connect-src 'self'";
const png = 'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=';
const icon = 'data:image/png;base64,' + png;
const app = {title:'Netflix', ref:'n', icon};
const title = '<img src=x onerror=alert(1)>';
const fixture = {ref: 'r', title, kind:'Film', year:'2024', service:'Netflix', open:'Open on TV'};

async function guides(context) {
  const cases = [
    ['Version/18.0 Mobile/15E148 Safari/604.1', 'Safari', 'Open as Web App'],
    ['CriOS/130 Mobile Safari/604.1', 'Share next to Chrome', 'Add to Home Screen'],
    ['FxiOS/129 Mobile Safari/604.1', 'Firefox’s address bar', 'Add to Home Screen'],
    ['EdgiOS/131 Mobile Safari/604.1', 'Edge menu and tap Share', 'Add to Home Screen']
  ];
  const devices = [];
  for (const device of ['iPhone', 'iPad', 'Macintosh']) {
    for (const [ua, first, second] of cases) devices.push([device + ' AppleWebKit ' + ua, first, second]);
  }
  devices.push(
    ['Android Chrome/131 Safari/537', 'More in Chrome', 'Create shortcut'],
    ['Android SamsungBrowser/25 Chrome/130', 'Samsung Internet menu', 'Add page to'],
    ['Android Firefox/130', 'Firefox menu', 'Add again'],
    ['Android Chrome/132 EdgA/132', 'Edge menu', 'Add to phone'],
    ['Unknown', 'browser’s menu', 'Create shortcut']
  );
  const page = await context.newPage();
  page.setDefaultTimeout(3500);
  await page.exposeFunction('request', () => ({ok:true}));
  await page.addInitScript(() => {
    Object.defineProperty(navigator, 'userAgent', {value: window.name});
    Object.defineProperty(navigator, 'maxTouchPoints', {value:5});
  });
  await page.goto(site);
  for (const [ua, first, second] of devices) {
    await page.evaluate(name => { window.name = name; }, ua);
    await page.goto(site);
    await page.locator('#keep').click();
    const steps = await page.locator('#steps').textContent();
    assert(steps.includes(first) && steps.includes(second), ua + ' ' + steps);
    assert.equal(await page.locator('#steps li svg').count(), 3);
    assert.equal(await page.locator('#helper.point').count(), /^(Macintosh|iPad).*Version/.test(ua) ? 1 : 0);
    await page.evaluate(() => unreachable(Error('network')));
    assert.equal(await page.locator('#problem').getByText(/Local Network/).count(),
      /^iPhone/.test(ua) && !ua.includes('Version') ? 1 : 0);
    await page.locator('#helper .close').click();
    assert.equal(page.url(), site);
  }
  for (const ua of ['Android; wv) Chrome/120', 'iPhone AppleWebKit Instagram']) {
    await page.evaluate(name => { window.name = name; }, ua);
    await page.goto(site);
    await page.locator('#keep').click();
    assert.equal(await page.locator('#address').inputValue(), site + '#' + code);
    await page.evaluate(() => { document.execCommand = () => false; });
    await page.locator('#copy').click();
    await page.getByText(/Touch and hold/).waitFor();
    await page.keyboard.press('Escape');
    assert.equal(page.url(), site);
    assert.equal(await page.locator('#address').inputValue(), '');
  }
  await page.close();
}

async function connections(page, calls) {
  const input = page.getByRole('searchbox');
  const alert = page.locator('#problem');
  const online = () => page.getByText('Connected', {exact:true}).waitFor();
  const change = (failure, type = 'wifi') => page.evaluate(({failure, type}) => {
    window.failure = failure;
    Object.defineProperty(navigator, 'onLine', {configurable:true, value:type !== 'offline'});
    Object.defineProperty(navigator, 'connection', {configurable:true, value:{type}});
  }, {failure, type});
  await page.clock.install();
  await input.fill('Keep this');
  await page.getByText(title, {exact:true}).waitFor();
  await change('asleep');
  await page.locator('article .primary').click();
  await alert.getByText('Your TV is asleep.').waitFor();
  await page.getByText('Asleep', {exact:true}).waitFor();
  assert(await page.locator('#retry').isHidden());
  // The search that was still waiting to go out must not count as a try of its own.
  const start = calls.length;
  await page.clock.fastForward(3100);
  await page.waitForFunction(() => !connecting);
  assert.equal(calls.slice(start).filter(c => c.op === 'hello').length, 1);
  await page.clock.fastForward(3500);
  assert.equal(calls.slice(start).filter(c => c.op === 'hello').length, 1);
  await change('');
  await page.clock.fastForward(2200);
  await online();
  assert.equal(calls.filter(c => c.op === 'open').length, 1);
  // Waking: quick checks while it starts, then the remote if it never does. Each tap asks once.
  const wake = page.getByRole('button', {name:'Wake TV'});
  const asked = () => calls.filter(c => c.op === 'wake').length;
  await change('asleep');
  await page.evaluate(() => { window.wakes = 'no'; connect(); });
  await wake.click();
  await alert.getByText('Waking your TV…').waitFor();
  assert(await wake.isDisabled());
  for (let i = 0; i < 14; i++) { await page.clock.runFor(1000); await page.waitForFunction(() => !connecting); }
  await alert.getByText('didn’t wake. Turn it on with the remote.').waitFor();
  assert.equal(asked(), 1);
  await page.evaluate(() => { window.wakes = 'refused'; });
  await wake.click();
  await alert.getByText('didn’t wake').waitFor();
  await page.evaluate(() => { window.wakes = 'yes'; });
  await wake.click();
  await online();
  assert.equal(asked(), 3);
  assert(await page.locator('#connection').isHidden());
  assert.equal(await input.inputValue(), 'Keep this');
  for (const [type, message] of [['offline', "Your phone isn't connected. Join your home Wi-Fi."],
    ['cellular', 'Your phone is using mobile data. Join your home Wi-Fi.']]) {
    await change('failed', type);
    await page.evaluate(() => window.dispatchEvent(new Event('offline')));
    await alert.getByText(message).waitFor();
    await change('');
    await page.evaluate(() => window.dispatchEvent(new Event('online')));
    await online();
    assert.equal(await input.inputValue(), 'Keep this');
    assert.equal(await alert.textContent(), '');
  }
  await change('failed');
  await page.evaluate(() => connect());
  await alert.getByText("Can't reach your TV").waitFor();
  for (const check of ['TV is on','guest network','VPN']) assert((await alert.textContent()).includes(check));
  assert.equal(await alert.getByText(/address may have changed/).count(), 0);
  const visible = value => page.evaluate(value => {
    Object.defineProperty(document,'hidden',{configurable:true,value:!value});
    document.dispatchEvent(new Event('visibilitychange'));
  }, value);
  await visible(false);
  const count = () => page.evaluate(() => window.requests);
  const before = await count();
  await page.clock.fastForward(57000);
  assert.equal(await count(), before);
  assert.equal(await alert.getByText(/address may have changed/).count(), 0);
  await visible(true);
  await page.clock.fastForward(4000);
  await alert.getByText(/address may have changed.*replace the icon/).waitFor();
  await change('');
  await page.getByRole('button', {name:'Try again'}).click();
  await online();
  assert.equal(await input.inputValue(), 'Keep this');
  assert.equal(await alert.textContent(), '');
  await change('403');
  await page.evaluate(() => connect());
  await alert.getByText('This phone is no longer connected. Scan a new code on your TV.').waitFor();
  const stopped = await count();
  await visible(false);
  await visible(true);
  await page.clock.fastForward(90000);
  assert.equal(await count(), stopped);
  assert(await page.locator('#retry').isHidden());
  await change('');
  await page.evaluate(newCode => { location.hash = newCode; }, 'z' + code.slice(1));
  await online();
  await page.getByText(title, {exact:true}).waitFor();
  assert.equal(await input.inputValue(), 'Keep this');
  assert.equal(await alert.textContent(), '');
  // Focus probes double as the visible page heartbeat. No polling from a hidden tab.
  await page.goto(site);
  await online();
  await page.waitForFunction(() => !connecting);
  const probes = async seconds => {
    const before = calls.filter(c => c.op === 'searchTargets').length;
    await page.clock.runFor(seconds * 1000);
    await page.evaluate(() => window.request({op:'settle'}));
    return calls.filter(c => c.op === 'searchTargets').length - before;
  };
  assert(await probes(10) >= 1);
  await page.evaluate(() => Object.defineProperty(document, 'hidden', {configurable:true, value:true}));
  assert.equal(await probes(60), 0);
}

async function test(browser) {
  const context = await browser.newContext({viewport: {width: 375, height: 800}, colorScheme:'dark'});
  const page = await context.newPage();
  const errors = [];
  page.on('pageerror', e => errors.push(e.message));
  const calls = [];
  let finishSlow, alreadyPaired = false, tvField = false, restart = '';
  await context.route('**/*', route => {
    const url = route.request().url();
    assert(url.startsWith(site));
    const file = url.slice(site.length) || 'index.html';
    // Mock only the transport. Its production implementation runs against Kotlin in PhoneLinkTest.
    if (file === 'icon.png') return route.fulfill({body:Buffer.from(png,'base64'),contentType:'image/png'});
    const body = file === 'wire.js' ? `
      window.requests = 0;
      const phoneWire = {send: async (_, req) => {
        window.requests++;
        const result = await window.request(req);
        if (req.op === 'wake') {
          if (window.wakes === 'yes') window.failure = '';
          return window.wakes === 'refused' ? {error:'no'} : {ok:true};
        }
        if (window.failure === 'asleep') return {asleep:true};
        if (window.failure || result.rejected) throw Error(window.failure || '403');
        return result;
      }}` :
      fs.readFileSync(path.join(root, file));
    return route.fulfill({body, contentType:file.endsWith('.html') ? 'text/html' :
      file.endsWith('.js') ? 'application/javascript' : 'text/css', headers:{'Content-Security-Policy':policy}});
  });
  await page.exposeFunction('request', req => {
    calls.push(req);
    if (req.value === 'slow') return new Promise(resolve => { finishSlow = resolve; });
    if (alreadyPaired && req.op === 'pair') return {rejected:true};
    if (req.op === 'info') return {overview:'A <b>quiet</b> night',cast:'Holly Fern',trailer:true};
    if (req.op === 'searchTargets') return {...(restart ? {restart} : {}), items:[
      ...(tvField ? [{ref:'field1', title:'Netflix', field:true, prompt:tvField, icon}] : []),
      {ref:'direct1', title:'YouTube', field:false, icon}
    ]};
    if (req.op === 'appSearch' && req.value === 'Moved') return {error:'Check the TV field again.'};
    if (req.op === 'search') return {items:req.value ? [fixture] : [], shortcuts:req.value ? [] : [app], youtube:true};
    if (req.op === 'reasons') return {items:[{title:'For the rain', ref:'rain'}]};
    if (req.op === 'picks') return {reduced:calls.some(c => c.op === 'less') ? 1 : 0, items:[{...fixture, reason:'For the rain', thumb:icon, genres:'Mystery', length:'1 h 23 min'}]};
    if (req.op === 'rated') return {items:[{...fixture, liked:true}]};
    if (req.op === 'saved' || req.op === 'hidden') return {items:[fixture]};
    if (req.op === 'apps') return {items:[app]};
    return {ok:true};
  });
  page.setDefaultTimeout(4000);
  await page.goto(site + '#' + code);
  await page.getByText('Connected', {exact:true}).waitFor();
  assert.equal(page.url(), site);
  const input = page.getByRole('searchbox');
  // TMDB and JustWatch ask to be named where their data is shown.
  await page.getByText(/Where to watch comes from JustWatch.*not endorsed, certified, or otherwise approved by TMDB/).waitFor();
  await page.getByRole('img',{name:'TMDB'}).waitFor();
  await page.locator('#shortcuts img').waitFor();
  await page.locator('#shortcuts button').click();
  await page.locator('#show').click();
  assert.equal(page.url(), site + '#' + code);
  await page.getByText(/This icon works at home/).waitFor();
  await page.getByText(/Don’t share/).waitFor();
  await page.keyboard.press('Escape');
  assert.equal(page.url(), site);
  await page.getByText('Not now').click();
  assert(await page.locator('#invite').isHidden());
  await page.reload();
  await page.locator('#keep').waitFor();
  await guides(context);
  await page.locator('#keep').click();
  await page.getByText('I’ve added it').click();
  await page.reload();
  await page.locator('#shortcuts img').waitFor();
  assert(await page.locator('#keep').isHidden());
  assert(await page.locator('#invite').isHidden());
  await page.evaluate(() => localStorage.removeItem('firesky-kept'));
  // Android can open a normal tab. The same key may also open with fresh, separate storage.
  for (const fresh of [false,true]) {
    if (fresh) await page.evaluate(() => localStorage.clear());
    alreadyPaired = true;
    await page.goto('about:blank');
    await page.goto(site + '#' + code);
    await page.locator('#shortcuts img').waitFor();
    assert.equal(page.url(),site);
    assert(await page.locator('#keep').isHidden());
    assert(await page.locator('#invite').isHidden());
  }
  alreadyPaired = false;
  await page.goto(site);
  await page.locator('#shortcuts img').waitFor();
  assert(await page.locator('#keep').isHidden());
  assert(await page.locator('#invite').isHidden());
  // Opening a TV search field automatically brings up its app icon and send arrow.
  assert.equal(await page.getByRole('button',{name:'Search in an app'}).count(),0);
  tvField = 'focus1';
  const field = page.getByLabel('Type in Netflix');
  const type = page.getByRole('button',{name:'Send text to Netflix'});
  await type.waitFor({timeout:6500});
  await page.locator('#appMark img').waitFor();
  assert(await type.isDisabled());
  assert.equal(await page.locator('#heading').textContent(), 'Netflix');
  assert(await page.locator('#shortcuts').isHidden());
  await field.fill('Unsaved');
  tvField = 'focus2';
  await page.evaluate(() => checkTV());
  await page.waitForFunction(() => document.getElementById('appText').value === '');
  assert(!calls.some(c => c.op === 'appSearch'));
  await field.fill('Moved');
  await type.click();
  await page.getByText('Check the TV field again.').waitFor();
  await field.fill('വെളിച്ചം');
  await type.click();
  await page.getByText('Sent to Netflix').waitFor();
  assert.equal(await field.inputValue(),'');
  assert(!calls.some(c => c.op === 'search' && c.value));
  await page.getByRole('button',{name:'Close TV typing'}).click();
  await page.evaluate(() => checkTV());
  assert(await field.isHidden());
  tvField = false;
  // After an update the TV has to start again before it can read a field.
  restart = 'Sun NXT';
  await page.evaluate(() => checkTV());
  await page.getByText('To type in Sun NXT from here, restart your TV once.').waitFor();
  restart = '';
  await page.evaluate(() => checkTV());
  await page.locator('#restart').waitFor({state:'hidden'});
  await input.fill('Indian films');
  await page.getByText(title, {exact:true}).waitFor();
  tvField = 'focus3';
  await page.evaluate(() => checkTV());
  assert(await field.isHidden());
  assert.equal(await input.inputValue(), 'Indian films');
  tvField = false;
  await page.evaluate(() => checkTV());
  assert.equal(await page.getByRole('button',{name:/Search YouTube/}).count(), 1);
  await page.locator('#appTargets').getByRole('button',{name:'Search YouTube'}).click();
  await page.getByText('Opening YouTube').waitFor();
  assert.deepEqual(calls.filter(c => c.op === 'appSearch').map(c => [c.ref,c.value]),
    [['field1','Moved'],['field1','വെളിച്ചം'],['direct1','Indian films']]);
  await page.getByRole('button',{name:'Clear search'}).click();
  await page.locator('#shortcuts img').waitFor();
  await input.fill('slow');
  await page.getByText('Searching…').waitFor();
  while (!finishSlow) await page.waitForTimeout(20);
  await input.fill('f');
  await input.fill('fi');
  await input.fill('film');
  await page.getByText(title, {exact:true}).waitFor();
  assert.equal(await page.locator('img[src=x]').count(), 0);
  finishSlow({items:[]});
  await page.waitForTimeout(100);
  assert.equal(await page.getByText(title).count(), 1);
  assert.deepEqual(calls.filter(c => c.op === 'search' && c.value).map(c => c.value), ['Indian films','slow','film']);
  await page.getByRole('button',{name:/Search YouTube/}).click();
  assert(calls.some(c => c.op === 'appSearch' && c.ref === 'direct1' && c.value === 'film'));
  // Typing on keeps the last results, dimmed, until the next ones are in.
  finishSlow = null;
  await input.fill('slow');
  while (!finishSlow) await page.waitForTimeout(20);
  assert.equal(await page.getByText(title).count(), 1);
  assert.equal(await page.locator('#results.old').count(), 1);
  finishSlow({items:[fixture]});
  await page.locator('#results:not(.old)').waitFor();
  // Clearing a query should not bring back either shortcut prompt.
  await page.getByRole('button',{name:'Clear search'}).click();
  assert.equal(await input.inputValue(),'');
  await page.locator('#shortcuts img').waitFor();
  assert(await page.locator('#keep').isHidden());
  assert(await page.locator('#invite').isHidden());
  await input.fill('film');
  assert.equal(await page.evaluate(() => location.hash), '');
  await page.getByText(title, {exact:true}).waitFor();
  await page.getByRole('button',{name:'Apps',exact:true}).click();
  await page.locator('#results img').waitFor();
  await page.getByRole('button',{name:/Netflix/}).click();
  assert(calls.some(c => c.op === 'app' && c.value === 'n'));
  await page.getByRole('button',{name:'Search',exact:true}).click();
  await page.getByRole('button',{name:/More actions/}).click();
  await page.getByRole('button',{name:/Save for later/}).click();
  await page.locator('article .reason', {hasText:'Saved'}).waitFor();
  await page.getByRole('button',{name:'For you'}).click();
  await page.getByText('For the rain').waitFor();
  await page.locator('.feature img').waitFor();
  await page.getByText('Mystery').waitFor();
  await page.getByRole('button',{name:/^Info/}).click();
  await page.locator('#info').getByText('A <b>quiet</b> night').waitFor();
  assert.equal(await page.locator('#info b').count(),0);
  await page.locator('#info').getByText('Trailer on TV').click();
  assert(calls.some(c => c.op === 'trailer' && c.value === 'r'));
  await page.getByRole('button',{name:/More actions/}).click();
  await page.getByRole('button',{name:/Not interested/}).click();
  await page.locator('#feedback').getByText('Undo').click();
  assert(calls.some(c => c.op === 'undo' && c.value === 'r'));
  await page.getByRole('button',{name:/Less of this/}).click();
  await page.getByRole('button',{name:/Showing less of/}).click();
  await page.getByRole('button',{name:/Undo/}).click();
  assert(calls.some(c => c.op === 'less' && c.value === 'r'));
  assert(calls.some(c => c.op === 'restore' && c.value === 'rain'));
  await page.getByRole('button',{name:'Back to For you'}).click();
  await page.getByRole('button',{name:/More actions/}).click();
  await page.getByRole('button',{name:/Seen it/}).click();
  await page.getByRole('button',{name:/Liked it/}).click();
  await page.getByRole('button',{name:'Library'}).click();
  await page.getByRole('button',{name:/^Info/}).click();
  await page.locator('#detail').getByText('With Holly Fern').waitFor();
  await page.keyboard.press('Escape');
  await page.getByRole('button',{name:/Remove from saved/}).click();
  await page.getByRole('button',{name:'Rated'}).click();
  await page.locator('#results').getByRole('button',{name:/^Info/}).waitFor();
  await page.getByRole('button',{name:/Remove rating/}).click();
  await page.getByRole('button',{name:'Not interested',exact:true}).click();
  await page.getByRole('button',{name:/Undo/}).click();
  for (const op of ['save','like','remove','unrate','undo']) assert(calls.some(c => c.op === op && c.value === 'r'));
  await page.emulateMedia({colorScheme:'light'});
  await page.setViewportSize({width:320, height:680});
  assert(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth));
  await page.getByRole('button',{name:'Search',exact:true}).click();
  await connections(page, calls);
  assert.deepEqual(errors, []);
  await context.close();
}

(async () => {
  const browser = await chromium.launch({executablePath:process.env.CHROMIUM || '/usr/bin/chromium'});
  try { await test(browser); } finally { await browser.close(); }
})().catch(error => { console.error(error); process.exitCode = 1; });
