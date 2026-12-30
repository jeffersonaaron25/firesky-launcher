// Run by the Robolectric loopback test with an ephemeral test invitation on stdin.
const fs = require('node:fs');
const vm = require('node:vm');
const assert = require('node:assert/strict');
const dir = __dirname + '/../app/src/main/assets/phone/';
const wire = vm.runInNewContext(['noble.js','wire.js'].map(f => fs.readFileSync(dir+f,'utf8')).join('\n')+'\nphoneWire',
  { TextEncoder, TextDecoder, crypto: require('node:crypto').webcrypto, atob, btoa, Uint8Array });
(async () => {
  const url = new URL(fs.readFileSync(0, 'utf8'));
  if (process.env.FIRESKY_BROWSER_TEST === '1') {
    // Optional end-to-end check with the real headers, storage and simultaneous tabs.
    const browser = await require('playwright').chromium.launch({
      executablePath:process.env.CHROMIUM || '/usr/bin/chromium'
    });
    try {
      const context = await browser.newContext();
      const page = await context.newPage();
      await page.goto(url.href);
      await page.getByText('Connected', {exact:true}).waitFor({timeout:3000});
      assert.equal(page.url(), url.origin + '/');
      const other = await context.newPage();
      await Promise.all([page.reload(), other.goto(url.origin)]);
      for (const tab of [page, other]) {
        await tab.getByText('Connected', {exact:true}).waitFor({timeout:3000});
      }
      assert.deepEqual(await Promise.all([page, other].map(tab => tab.evaluate(
        async () => (await rpc({op:'hello'})).ok))), [true, true]);
    } finally { await browser.close(); }
    return;
  }
  const code = url.hash.slice(1);
  const send = async packet => fetch(url.origin + '/api', {method:'POST',
    headers: {Origin: url.origin,'Content-Type':'application/json'}, body:JSON.stringify(packet)});
  const pair = wire.seal(code, 1, {op:'pair',name:'iPhone'});
  const response = await send(pair);
  const reply = await response.json();
  assert.equal(wire.open(code,pair,reply).ok, true);
  assert.throws(() => wire.open(code,pair,pair));
  assert.equal((await send(pair)).status,403);
  const a = wire.seal(code,2,{op:'hello'});
  const b = wire.seal(code,3,{op:'hello'});
  for (const frame of [b,a]) {
    const answer = await (await send(frame)).json();
    assert.equal(wire.open(code,frame,answer).ok,true);
    assert.throws(() => wire.open(code,pair,answer));
  }
})().catch(() => process.exitCode = 1);
