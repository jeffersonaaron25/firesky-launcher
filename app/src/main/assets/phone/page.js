'use strict';
const $ = id => document.getElementById(id);
const invitation = location.hash.slice(1);
if (location.hash) history.replaceState(null, '', '/');
let credential = null;
let pairing = false;

async function rpc(body, signal) {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), 23000);
  const stop = () => controller.abort();
  signal?.addEventListener('abort', stop);
  try {
    const result = await phoneWire.send(credential, body, controller.signal);
    $('status').textContent = 'Connected';
    $('retry').hidden = true;
    return result;
  } finally {
    clearTimeout(timer);
    signal?.removeEventListener('abort', stop);
  }
}

function unreachable(error) {
  const rejected = error.message === '403';
  $('status').textContent = rejected ? 'Pair again' : 'Offline';
  $('message').textContent = rejected ? 'Open FireSky settings on your TV and scan a new Phone code.' :
    error.message === '429' ? 'Too many attempts. Wait a minute and try again.' :
    'Can’t reach your TV. Wake it and check that both devices are on the same home Wi-Fi.';
  $('retry').hidden = false;
}

async function connect() {
  try {
    const previous = localStorage.getItem('firesky-phone');
    if (!credential) {
      pairing = Boolean(invitation && invitation !== previous);
      credential = invitation || previous;
    }
    if (!credential || !/^[a-zA-Z0-9_-]{22}\.[a-zA-Z0-9_-]{43}$/.test(credential)) throw Error('403');
    const name = navigator.userAgent.match(/iPhone|iPad|Android/)?.[0] || 'Phone';
    const result = await rpc(pairing ? {op:'pair', name} : {op:'hello'});
    if (!result.ok) throw Error();
    if (pairing) localStorage.setItem('firesky-phone', credential);
    pairing = false;
    $('message').textContent = 'Your phone is connected to FireSky. Bookmark this page for next time.';
  } catch (error) { unreachable(error); }
}
$('retry').onclick = connect;
connect();
