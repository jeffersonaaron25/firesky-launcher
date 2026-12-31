// node tools/test-phone-page.cjs with Playwright and Chromium installed. No network or TV.
const { chromium } = require('playwright');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const root = path.join(__dirname, '../app/src/main/assets/phone');
const site = 'http://192.168.0.2:48116/';
const code = 'a'.repeat(22) + '.' + 'b'.repeat(43);
const policy = "default-src 'none'; script-src 'self'; style-src 'self'; img-src data:; connect-src 'self'";
const title = '<img src=x onerror=alert(1)>';
const fixture = {ref: 'r', title, kind:'Film', year:'2024', service:'Netflix', open:'Open on TV'};

async function test(browser) {
  const context = await browser.newContext({viewport: {width: 375, height: 800}, colorScheme:'dark'});
  const page = await context.newPage();
  const errors = [];
  page.on('pageerror', e => errors.push(e.message));
  const calls = [];
  let finishSlow;
  await context.route('**/*', route => {
    const url = route.request().url();
    assert(url.startsWith(site));
    const file = url.slice(site.length) || 'index.html';
    // Mock only the transport. Its production implementation runs against Kotlin in PhoneLinkTest.
    const body = file === 'wire.js' ? 'const phoneWire = {send: (_, req) => window.request(req)}' :
      fs.readFileSync(path.join(root, file));
    return route.fulfill({body, contentType:file.endsWith('.html') ? 'text/html' :
      file.endsWith('.js') ? 'application/javascript' : 'text/css', headers:{'Content-Security-Policy':policy}});
  });
  await page.exposeFunction('request', req => {
    calls.push(req);
    if (req.value === 'slow') return new Promise(resolve => { finishSlow = resolve; });
    if (req.value === 'asleep') return {asleep:true};
    if (req.value === 'offline') throw Error('unreachable');
    if (req.op === 'search') return {items:req.value ? [fixture] : [], youtube:true};
    if (req.op === 'reasons') return {items:[{title:'For the rain', ref:'rain'}]};
    if (req.op === 'picks') return {reduced:calls.some(c => c.op === 'less') ? 1 : 0, items:[{...fixture, reason:'For the rain'}]};
    if (req.op === 'rated') return {items:[{...fixture, liked:true}]};
    if (req.op === 'saved' || req.op === 'hidden') return {items:[fixture]};
    if (req.op === 'apps') return {items:[{title:'Netflix', ref:'n'}]};
    return {ok:true};
  });
  page.setDefaultTimeout(4000);
  await page.goto(site + '#' + code);
  await page.getByText('Connected', {exact:true}).waitFor();
  assert.equal(page.url(), site);
  const input = page.getByRole('searchbox');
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
  assert.deepEqual(calls.filter(c => c.op === 'search' && c.value).map(c => c.value), ['slow','film']);
  await page.getByRole('button',{name:/Search YouTube/}).click();
  assert(calls.some(c => c.op === 'youtube' && c.value === 'film'));
  // Typing on keeps the last results, dimmed, until the next ones are in.
  finishSlow = null;
  await input.fill('slow');
  while (!finishSlow) await page.waitForTimeout(20);
  assert.equal(await page.getByText(title).count(), 1);
  assert.equal(await page.locator('#results.old').count(), 1);
  finishSlow({items:[fixture]});
  await page.locator('#results:not(.old)').waitFor();
  // The key is in the address only while an icon is being made.
  await input.fill('');
  await page.getByRole('button',{name:/home screen/}).click();
  assert.equal(await page.evaluate(() => location.hash), '#' + code);
  await input.fill('film');
  assert.equal(await page.evaluate(() => location.hash), '');
  await page.getByText(title, {exact:true}).waitFor();
  await page.getByRole('button',{name:'Apps',exact:true}).click();
  await page.getByRole('button',{name:/Netflix/}).click();
  assert(calls.some(c => c.op === 'app' && c.value === 'n'));
  await page.getByRole('button',{name:'Search',exact:true}).click();
  await page.getByRole('button',{name:/More actions/}).click();
  await page.getByRole('button',{name:/Save for later/}).click();
  await page.locator('article .reason', {hasText:'Saved'}).waitFor();
  await page.getByRole('button',{name:'For you'}).click();
  await page.getByText('For the rain').waitFor();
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
  await page.getByRole('button',{name:/Remove from saved/}).click();
  await page.getByRole('button',{name:'Rated'}).click();
  await page.getByRole('button',{name:/Remove rating/}).click();
  await page.getByRole('button',{name:'Not interested',exact:true}).click();
  await page.getByRole('button',{name:/Undo/}).click();
  for (const op of ['save','like','remove','unrate','undo']) assert(calls.some(c => c.op === op && c.value === 'r'));
  await page.emulateMedia({colorScheme:'light'});
  await page.setViewportSize({width:320, height:680});
  assert(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth));
  await page.getByRole('button',{name:'Search',exact:true}).click();
  await input.fill('asleep');
  await page.getByText(/Your TV is asleep/).waitFor();
  await input.fill('offline');
  await page.getByText(/Wake it/).waitFor();
  assert.deepEqual(errors, []);
  await context.close();
}

(async () => {
  const browser = await chromium.launch({executablePath:process.env.CHROMIUM || '/usr/bin/chromium'});
  try { await test(browser); } finally { await browser.close(); }
})().catch(error => { console.error(error); process.exitCode = 1; });
