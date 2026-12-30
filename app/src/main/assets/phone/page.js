'use strict';
const $ = id => document.getElementById(id);
const invitation = location.hash.slice(1);
if (location.hash) history.replaceState(null, '', '/');
let credential = null;
let pairing = false;

async function rpc(body, signal) {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), body.op === "hello" ? 5000 : 23000);
  const stop = () => controller.abort();
  signal?.addEventListener('abort', stop);
  try {
    const result = await phoneWire.send(credential, body, controller.signal);
    if (signal?.aborted) throw Error();
    $('status').classList.add('online');
    $('status').textContent = 'Connected';
    $('retry').hidden = true;
    return result;
  } finally {
    clearTimeout(timer);
    signal?.removeEventListener('abort', stop);
  }
}

function unreachable(error) {
  $('status').classList.remove('online');
  $('welcome').hidden = true;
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
    $('query').disabled = false;
    load();
  } catch (error) { unreachable(error); }
}

const results = $('results');
const query = $('query');
let page = 'search';
let request, debounce, feedback;
function text(tag, value) {
  const node = document.createElement(tag);
  node.textContent = value;
  return node;
}

function button(label, run, context) {
  const node = text('button', label);
  if (context) node.setAttribute('aria-label', label + ' · ' + context);
  node.onclick = async () => {
    node.disabled = true;
    try { await run(); } finally { node.disabled = false; }
  };
  return node;
}

function notify(message) {
  clearTimeout(feedback);
  $('feedback').textContent = message;
  $('feedback').hidden = false;
  feedback = setTimeout(() => { $('feedback').hidden = true; }, 3200);
}

async function send(op, value) {
  try {
    const answer = await rpc({op, value});
    notify(answer.error || 'Opening on TV');
  } catch (error) { unreachable(error); }
}

function titleRow(item) {
  const row = document.createElement('article');
  if (item.poster) {
    const img = document.createElement('img');
    img.src = item.poster;
    img.alt = '';
    row.append(img);
  }
  const info = document.createElement('div');
  info.append(text('h2', item.title), text('p', [item.year, item.kind,
    item.service || 'Not on your installed apps'].filter(Boolean).join(' · ')));
  if (item.open) {
    const open = button(item.open, () => send('open', item.ref), item.title);
    open.className = 'primary';
    info.append(open);
  }
  row.append(info);
  return row;
}

function appTile(item) {
  const tile = button(item.title, () => send('app', item.ref));
  if (item.input) tile.append(text('small', 'HDMI ' + item.input));
  return tile;
}

async function load(wait = false) {
  clearTimeout(debounce);
  request?.abort();
  request = new AbortController();
  const signal = request.signal;
  const value = page === 'search' ? query.value.trim() : '';
  results.replaceChildren();
  results.className = page === 'apps' ? 'grid' : '';
  $('welcome').hidden = true;
  $('message').textContent = '';
  if (wait) {
    debounce = setTimeout(() => load(), 320);
    return;
  }
  $('message').textContent = value ? 'Searching…' : 'Loading…';
  try {
    const data = await rpc({op:page, value}, signal);
    if (signal.aborted) return;
    const items = data.items || [];
    const welcome = page === 'search' && !value && !data.error;
    $('welcome').hidden = !welcome;
    $('message').textContent = data.error || (welcome || items.length ? '' :
      page === 'apps' ? 'No apps to show.' : 'No matches. Try another title.');
    results.append(...items.map(page === 'apps' ? appTile : titleRow));
    if (value && data.youtube) {
      const yt = button('Search YouTube for “' + value + '”', () => send('youtube', value));
      yt.id = 'youtube';
      results.append(yt);
    }
  } catch (error) { if (!signal.aborted) unreachable(error); }
}

for (const tab of document.querySelectorAll('nav button')) {
  tab.onclick = () => {
    document.querySelector('nav [aria-current]').removeAttribute('aria-current');
    tab.setAttribute('aria-current', 'page');
    page = tab.dataset.page;
    $('heading').textContent = tab.textContent;
    $('field').hidden = page !== 'search';
    window.scrollTo(0, 0);
    if (!query.disabled) load();
  };
}
query.oninput = () => load(true);
query.onkeydown = event => {
  if (event.key === 'Enter') { query.blur(); load(); }
};
$('retry').onclick = connect;
connect();
