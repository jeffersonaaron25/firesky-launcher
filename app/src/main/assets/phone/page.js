'use strict';
const $ = id => document.getElementById(id);
const invitation = location.hash.slice(1);
if (location.hash) history.replaceState(null, '', '/');
let credential = null;
const tab = Math.random().toString(36).slice(2);

async function rpc(body, signal) {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), body.op === 'hello' ? 5000 : 23000);
  const stop = () => controller.abort();
  signal?.addEventListener('abort', stop);
  try {
    const result = await phoneWire.send(credential, body, controller.signal);
    if (signal?.aborted) throw Error();
    if (result.asleep) throw Error('asleep');
    $('status').classList.add('online');
    $('status').textContent = 'Connected';
    if (!$('retry').hidden) $('message').textContent = '';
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
  const asleep = error.message === 'asleep';
  $('status').textContent = rejected ? 'Pair again' : asleep ? 'Asleep' : 'Offline';
  $('message').textContent = rejected ? 'Open FireSky settings on your TV and scan a new Phone code.' :
    asleep ? 'Your TV is asleep. Wake it with the remote and try again.' :
    error.message === '429' ? 'Too many attempts. Wait a minute and try again.' :
    'Can’t reach your TV. Wake it and check that both devices are on the same home Wi-Fi.';
  $('retry').hidden = false;
}

// A code from the address is new, or comes from an icon this phone was given when it paired. One that
// no longer works gives way to the one remembered here.
async function identify() {
  const previous = localStorage.getItem('firesky-phone');
  const name = navigator.userAgent.match(/iPhone|iPad|Android/)?.[0] || 'Phone';
  const ways = [[invitation, 'pair'], [invitation, 'hello'], [previous, 'hello']];
  for (const [code, op] of invitation === previous ? ways.slice(2) : ways) {
    if (!/^[a-zA-Z0-9_-]{22}\.[a-zA-Z0-9_-]{43}$/.test(code || '')) continue;
    credential = code;
    try {
      if (!(await rpc(op === 'pair' ? {op, name} : {op})).ok) throw Error();
      localStorage.setItem('firesky-phone', code);
      return;
    } catch (error) {
      credential = null;
      if (error.message !== '403') throw error;
    }
  }
  throw Error('403');
}

async function connect() {
  try {
    // An icon on the home screen is already where it's going.
    $('keep').hidden = Boolean(navigator.standalone || matchMedia('(display-mode: standalone)').matches);
    if (!credential) await identify();
    else if (!(await rpc({op:'hello'})).ok) throw Error();
    $('query').disabled = false;
    load();
  } catch (error) { unreachable(error); }
}

const results = $('results');
const query = $('query');
let section = 'search';
let list = 'saved';
let reviewing = false;
let page = 0;
let shown = '';
const current = () => reviewing ? 'reasons' : section === 'library' ? list : section;
const empty = {
  search: 'No matches. Try another title.', apps: 'No apps to show.',
  picks: 'No suggestions right now. Try a search.',
  saved: 'Save a film or show from Search or For you to find it here.',
  rated: 'Choose Seen it on a title to rate it.',
  reasons: 'You have no reduced suggestions. Those reasons can appear again.',
  hidden: 'You haven’t marked any titles Not interested.'
};
const confirmation = {
  save: 'Saved for later', remove: 'Removed from saved',
  like: 'Liked it', dislike: 'Didn’t like it', unrate: 'Rating removed',
  less: 'We’ll suggest less of this', restore: 'This reason can appear again',
  hide: 'Hidden from suggestions', undo: 'Can be suggested again'
};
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

const marks = {save:'saved', remove:null, like:'rated', dislike:'rated', hide:'hidden', undo:null};
const said = {saved:'Saved', rated:'Seen it', hidden:'Not interested'};

async function send(op, value, origin, item) {
  try {
    const answer = await rpc({op, value});
    notify(answer.error || confirmation[op] || 'Opening on TV');
    if (answer.error || !origin?.isConnected) return;
    if (section !== 'search') load();
    else if (op in marks) {
      item.mark = marks[op];
      const row = titleRow(item);
      origin.replaceWith(row);
      row.querySelector('[aria-expanded]').focus({preventScroll:true});
    }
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
  const mode = current();
  const service = mode === 'hidden' || mode === 'rated' ? '' :
    item.service || 'Not on your installed apps';
  if (item.reason) {
    const reason = text('p', item.reason);
    reason.className = 'reason';
    info.append(reason);
    if (mode === 'picks') {
      const less = button('Less of this', () => send('less', item.ref, row, item), item.reason);
      less.className = 'less';
      info.append(less);
    }
  }
  info.append(text('h2', item.title), text('p', [item.year, item.kind, service].filter(Boolean).join(' · ')));
  if (item.mark) {
    const mark = text('p', said[item.mark]);
    mark.className = 'reason';
    info.append(mark);
  }
  const actions = document.createElement('div');
  actions.className = 'actions';
  const action = (label, op) => button(label, () => send(op, item.ref, row, item), item.title);
  if (item.open && mode !== 'hidden' && mode !== 'rated') {
    const open = action(item.open, 'open');
    open.className = 'primary';
    actions.append(open);
  }
  const rating = liked => {
    const rate = action(liked ? 'Liked it' : 'Didn’t like it', liked ? 'like' : 'dislike');
    if (mode === 'rated') rate.setAttribute('aria-pressed', String(item.liked === liked));
    return rate;
  };
  if (mode === 'hidden') actions.append(action('Undo', 'undo'));
  else if (mode === 'saved') actions.append(action('Remove from saved', 'remove'));
  else if (mode === 'rated') actions.append(rating(true), rating(false), action('Remove rating', 'unrate'));
  else {
    const more = document.createElement('div');
    more.className = 'more';
    more.hidden = true;
    const toggle = button(item.open ? '•••' : 'More actions', () => {
      more.hidden = !more.hidden;
      toggle.setAttribute('aria-expanded', String(!more.hidden));
      more.replaceChildren(item.mark === 'saved' ? action('Remove from saved', 'remove') : action('Save for later', 'save'), button('Seen it', () => {
        more.replaceChildren(rating(true), rating(false));
        more.firstChild.focus();
      }, item.title), item.mark === 'hidden' ? action('Undo not interested', 'undo') : action('Not interested', 'hide'));
    });
    toggle.setAttribute('aria-label', 'More actions · ' + item.title);
    toggle.setAttribute('aria-expanded', 'false');
    if (item.open) toggle.className = 'toggle';
    actions.append(toggle, more);
  }
  info.append(actions);
  row.append(info);
  return row;
}

function reasonRow(item) {
  const row = document.createElement('article');
  const label = text('div', item.title);
  row.className = 'preference';
  row.append(label, button('Undo', () => send('restore', item.ref, row, item), item.title));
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
  const op = current();
  const value = op === 'search' ? query.value.trim() : '';
  // What's on screen stays, dimmed, until its replacement is in. Only a different list starts empty.
  const keep = shown === op && results.children.length > 0 && (op !== 'search' || value !== '');
  results.classList.toggle('old', keep);
  if (!keep) {
    results.replaceChildren();
    results.className = op === 'apps' ? 'grid' : '';
    $('welcome').hidden = true;
    $('message').textContent = value ? 'Searching…' : '';
  }
  shown = op;
  if (wait) {
    debounce = setTimeout(() => load(), 320);
    return;
  }
  if (!keep) $('message').textContent = value ? 'Searching…' : 'Loading…';
  try {
    const data = await rpc({op, value, page, tab}, signal);
    if (signal.aborted || data.stale) return;
    const items = data.items || [];
    results.replaceChildren();
    results.classList.remove('old');
    const welcome = op === 'search' && !value && !data.error;
    $('welcome').hidden = !welcome;
    const invitation = data.invite ? 'Search for a few favourites, then choose Seen it and Liked it to help shape your suggestions.' : '';
    $('message').textContent = data.error || invitation || (welcome || items.length ? '' : empty[op]);
    if ((op === 'picks' && data.reduced) || op === 'reasons') {
      results.append(button(reviewing ? 'Back to For you' : 'Showing less of (' + data.reduced + ')', () => {
        reviewing = !reviewing;
        page = 0;
        window.scrollTo(0, 0);
        load();
      }));
    }
    results.append(...items.map(op === 'apps' ? appTile : op === 'reasons' ? reasonRow : titleRow));
    if (data.page || data.more) {
      const controls = document.createElement('div');
      controls.className = 'pages';
      const go = n => { page = n; window.scrollTo(0, 0); load(); };
      if (data.page) controls.append(button('Previous', () => go(data.page - 1)));
      if (data.more) controls.append(button('Next', () => go(data.page + 1)));
      results.append(controls);
    }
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
    reviewing = false;
    section = tab.dataset.page;
    page = 0;
    forgetAddress();
    $('lists').hidden = section !== 'library';
    $('heading').textContent = tab.textContent;
    $('field').hidden = section !== 'search';
    window.scrollTo(0, 0);
    if (!query.disabled) load();
  };
}
for (const tab of document.querySelectorAll('#lists button')) {
  tab.onclick = () => {
    $('lists').querySelector('[aria-pressed=true]').setAttribute('aria-pressed', 'false');
    tab.setAttribute('aria-pressed', 'true');
    list = tab.dataset.list;
    page = 0;
    if (!query.disabled) load();
  };
}
// The address holds this phone's key only while you're making the icon, which needs it: an icon opens
// apart from the browser, and Safari forgets what a page keeps after a week without a visit.
$('keep').onclick = () => {
  history.replaceState(null, '', '/#' + credential);
  $('how').textContent = (/iPhone|iPad/.test(navigator.userAgent) ? 'Tap Share, then Add to Home Screen.' :
    'Open your browser’s menu, then choose Add to Home screen.') + ' The icon is a key to your TV, so don’t share it.';
  $('how').hidden = false;
};
function forgetAddress() {
  if (location.hash) history.replaceState(null, '', '/');
  $('how').hidden = true;
}
query.oninput = () => { forgetAddress(); load(true); };
query.onkeydown = event => {
  if (event.key === 'Enter') { query.blur(); load(); }
};
document.addEventListener('visibilitychange', () => {
  if (!document.hidden && !query.disabled) connect();
});
$('retry').onclick = connect;
connect();
