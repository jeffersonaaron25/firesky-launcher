// Run by the Robolectric loopback test with an ephemeral test invitation on stdin.
const fs = require('node:fs');
const vm = require('node:vm');
const assert = require('node:assert/strict');
const dir = __dirname + '/../app/src/main/assets/phone/';
const wire = vm.runInNewContext(['noble.js','wire.js'].map(f => fs.readFileSync(dir+f,'utf8')).join('\n')+'\nphoneWire',
  { TextEncoder, TextDecoder, crypto: require('node:crypto').webcrypto, atob, btoa, Uint8Array });
(async () => {
  const url = new URL(fs.readFileSync(0, 'utf8'));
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
