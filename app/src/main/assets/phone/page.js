'use strict';
const $ = id => document.getElementById(id);
let invitation = location.hash.slice(1);
if (location.hash) history.replaceState(null, '', '/');
let credential = null;
const standalone = !!navigator.standalone || matchMedia('(display-mode: standalone)').matches;
let fromIcon = standalone;
const tab = Math.random().toString(36).slice(2);

let retryTimer, addressTimer, noAnswerSince, problem;
let attempts = 0, connecting = false, removed = false, waking = 0;
function connected() {
  clearTimeout(retryTimer);
  clearTimeout(addressTimer);
  noAnswerSince = problem = null;
  attempts = waking = 0;
  $('status').classList.add('online');
  if ($('status').textContent !== 'Connected') $('status').textContent = 'Connected';
  $('connection').hidden = true;
  $('problem').replaceChildren();
}

async function rpc(body, signal) {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), ['hello', 'pair'].includes(body.op) ? 5000 : 23000);
  const stop = () => controller.abort();
  signal?.addEventListener('abort', stop);
  const key = credential;
  try {
    const result = await phoneWire.send(key, body, controller.signal);
    if (signal?.aborted || key !== credential || removed) throw Error('cancelled');
    if (result.asleep && body.op !== 'hello') throw Error('asleep');
    if (!result.asleep && body.op !== 'wake' && body.op !== 'searchTargets') connected();
    return result;
  } catch (e) {
    if (key !== credential) throw Error('cancelled');
    throw e;
  } finally {
    clearTimeout(timer);
    signal?.removeEventListener('abort', stop);
  }
}

function showProblem() {
  clearTimeout(addressTimer);
  const box = $('problem');
  const wasHidden = $('connection').hidden;
  const message = document.createDocumentFragment();
  const say = line => message.append(text('p', line));
  if (removed) say("This phone is no longer connected. Scan a new code on your TV.");
  else if (problem === 'asleep') say(!waking ? 'Your TV is asleep.' : Date.now() - waking < 12000 ? 'Waking your TV…' :
    'Your TV didn’t wake. Turn it on with the remote.');
  else if (problem === '429') say('Too many attempts. Wait a minute and try again.');
  else if (navigator.connection?.type === 'cellular') say('Your phone is using mobile data. Join your home Wi-Fi.');
  else if (!navigator.onLine) say("Your phone isn't connected. Join your home Wi-Fi.");
  else {
    message.append(text('h2', "Can't reach your TV"));
    const list = document.createElement('ul');
    for (const line of ['Make sure your TV is on.', 'Join the same home Wi-Fi as your TV, not a guest network.', 'Turn off any VPN.']) {
      list.append(text('li', line));
    }
    if (guide.phone && !guide.safari && !guide.embedded) {
      list.append(text('li', 'If this browser asked for access, check iPhone Settings → Privacy & Security → Local Network.'));
    }
    message.append(list);
    const remaining = 60000 - (Date.now() - noAnswerSince);
    if (remaining > 0) addressTimer = setTimeout(showProblem, remaining);
    else say("If all that looks right, your TV's address may have changed. Scan a new code in the TV's Phone panel, then replace the icon.");
  }
  // Repeated probes should not keep interrupting a screen reader.
  if (box.textContent !== message.textContent) box.replaceChildren(message);
  $('connection').hidden = false;
  $('status').classList.remove('online');
  const asleep = problem === 'asleep' && !removed;
  const status = removed ? 'Pair again' : asleep && !waking ? 'Asleep' : 'Reconnecting…';
  if ($('status').textContent !== status) $('status').textContent = status;
  $('wake').hidden = !asleep;
  $('wake').disabled = asleep && waking > 0 && Date.now() - waking < 12000;
  $('retry').hidden = removed || asleep;
  if (wasHidden) $('connection').scrollIntoView({block:'nearest'});
}

function unreachable(error) {
  if (error.message === 'cancelled' || removed) return;
  problem = error.message;
  clearTimeout(retryTimer);
  // A search still waiting to go out would only find the same. It's asked again once the TV answers.
  clearTimeout(debounce);
  request?.abort();
  $('info').close();
  revision = '';
  if (error.message === '403') { appText.value = ''; displayTargets([]); }
  showTargets();
  $('welcome').hidden = true;
  $('shortcuts').hidden = true;
  results.hidden = true;
  $('message').textContent = '';
  if (problem === '403') {
    removed = true;
    credential = null;
    invitation = '';
    forgetAddress();
    offerHelper();
    query.disabled = true;
    results.replaceChildren();
    $('shortcuts').replaceChildren();
    $('feedback').hidden = true;
  }
  if (removed || problem === 'asleep' || problem === '429' || !navigator.onLine || navigator.connection?.type === 'cellular') {
    noAnswerSince = null;
  } else noAnswerSince ??= Date.now();
  showProblem();
  if (!document.hidden && !removed) {
    const seconds = problem === '429' ? 60 : waking && Date.now() - waking < 12000 ? 1 : [3, 5, 8, 15, 30][Math.min(4, attempts++)];
    retryTimer = setTimeout(connect, seconds * 1000);
  }
}

const validCode = code => /^[a-zA-Z0-9_-]{22}\.[a-zA-Z0-9_-]{43}$/.test(code || '');
// A fresh scan can pair once. A shortcut might share storage with this tab, or open in its own store.
async function identify() {
  const previous = localStorage.getItem('firesky-phone');
  const name = guide.ipad ? 'iPad' : navigator.userAgent.match(/iPhone|Android/)?.[0] || 'Phone';
  const ways = [[invitation, 'pair'], [invitation, 'hello'], [previous, 'hello']];
  for (const [code, op] of invitation === previous ? ways.slice(2) : ways) {
    if (!validCode(code)) continue;
    credential = code;
    let answer;
    try {
      answer = await rpc(op === 'pair' ? {op, name} : {op});
      if (!answer.ok && !answer.asleep) throw Error();
    } catch (error) {
      credential = null;
      if (error.message !== '403') throw error;
      continue;
    }
    // An authenticated sleep reply also proves this key is paired. Don't try to pair again.
    fromIcon = standalone || (op === 'hello' && code === invitation);
    localStorage.setItem('firesky-phone', code);
    if (fromIcon) rememberIcon();
    invitation = '';
    if (answer.asleep) throw Error('asleep');
    return;
  }
  throw Error('403');
}

// Retry a handshake and the current read only. Never replay a tap to open, save or rate something.
async function connect() {
  if (document.hidden || connecting || removed) return;
  clearTimeout(retryTimer);
  connecting = true;
  try {
    if (!credential) await identify();
    else {
      const answer = await rpc({op:'hello'});
      if (answer.asleep) throw Error('asleep');
      if (!answer.ok) throw Error();
    }
    offerHelper();
    query.disabled = false;
    showTargets();
    checkTV();
    load();
  } catch (error) { unreachable(error); }
  finally { connecting = false; }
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

function notify(message, undo) {
  clearTimeout(feedback);
  $('feedback').textContent = message;
  if (undo) $('feedback').append(button('Undo', undo));
  $('feedback').hidden = false;
  feedback = setTimeout(() => { $('feedback').hidden = true; }, undo ? 10000 : 3200);
}

const marks = {save:'saved', remove:null, like:'rated', dislike:'rated', hide:'hidden', undo:null};
const said = {saved:'Saved', rated:'Seen it', hidden:'Not interested'};

async function send(op, value, origin, item) {
  try {
    const answer = await rpc({op, value});
    if (answer.stale) return notify('That took too long. Check your TV before trying again.');
    if ($('info').open) $('info').close();
    notify(answer.error || confirmation[op] || 'Opening on TV',
      !answer.error && op === 'hide' ? () => send('undo', value, results, item) : null);
    if (op === 'undo' && origin === results) { load(); return; }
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

function picture(src, wide) {
  const img = document.createElement('img');
  img.alt = '';
  img.src = src;
  if (wide) img.className = 'wide';
  return img;
}

let detailRequest;
$('info').onclose = () => {
  if ($('info').open) return;
  detailRequest?.abort();
  $('detail').replaceChildren();
  $('infoTitle').textContent = '';
};
async function showInfo(item, origin) {
  const dialog = $('info');
  const content = $('detail');
  $('infoTitle').textContent = item.title;
  const waiting = text('p', 'Loading details…');
  content.replaceChildren(waiting);
  dialog.showModal();
  detailRequest?.abort();
  detailRequest = new AbortController();
  const signal = detailRequest.signal;
  try {
    const data = await rpc({op:'info', value:item.ref}, signal);
    if (!dialog.open || signal.aborted) return;
    const detail = {...item, ...data};
    const article = titleRow(detail, origin);
    content.replaceChildren(article);
    dialog.scrollTop = 0;
  } catch (error) { if (!signal.aborted) unreachable(error); }
}

function titleRow(item, origin = null) {
  const row = document.createElement('article');
  const detail = !!origin;
  if (item.thumb) {
    row.className = 'feature';
    row.append(picture(item.thumb, true));
  } else if (item.poster) row.append(picture(item.poster));
  const info = document.createElement('div');
  const mode = current();
  const service = mode === 'hidden' || mode === 'rated' ? '' :
    item.service || 'Not on your installed apps';
  if (item.reason) {
    const reason = text('p', item.reason);
    reason.className = 'reason';
    const why = document.createElement('div');
    why.className = 'why';
    info.append(why);
    why.append(reason);
    if (mode === 'picks') {
      const less = button('Less of this', () => send('less', item.ref, origin || row, item), item.reason);
      less.className = 'less';
      why.append(less);
    }
  }
  if (!detail) info.append(text('h2', item.title));
  info.append(text('p', [item.year, item.kind, item.length, item.rated, service].filter(Boolean).join(' · ')));
  if (item.genres) info.append(text('p', item.genres));
  if (detail) {
    info.append(text('p', item.error || item.overview || 'A description isn’t available for this title.'));
    if (item.by) info.append(text('p', item.by));
    if (item.cast) info.append(text('p', 'With ' + item.cast));
    if (item.score) info.append(text('p', 'TMDB · ' + Number(item.score).toFixed(1) + '/10'));
  } else if (item.overview) {
    const synopsis = text('p', item.overview);
    synopsis.className = 'synopsis';
    info.append(synopsis);
  }
  if (item.mark) {
    const mark = text('p', said[item.mark]);
    mark.className = 'reason';
    info.append(mark);
  }
  const actions = document.createElement('div');
  actions.className = 'actions';
  const action = (label, op) => button(label, () => send(op, item.ref, origin || row, item), item.title);
  if (item.open && mode !== 'hidden' && mode !== 'rated') {
    const open = action(item.open, 'open');
    open.className = 'primary';
    actions.append(open);
  }
  if (!detail) {
    const details = button('Info', () => showInfo(item, row), item.title);
    details.setAttribute('aria-haspopup', 'dialog');
    actions.append(details);
  } else if (item.trailer) actions.append(action('Trailer on TV', 'trailer'));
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
    if (detail) {
      actions.append(more);
      toggle.click();
    } else actions.append(toggle, more);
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
  if (item.icon) tile.prepend(picture(item.icon));
  if (item.input) tile.append(text('small', 'HDMI ' + item.input));
  return tile;
}

async function load(wait = false) {
  clearTimeout(debounce);
  if (removed || !credential) return;
  request?.abort();
  request = new AbortController();
  const signal = request.signal;
  const op = current();
  const value = op === 'search' ? query.value.trim() : '';
  // What's on screen stays, dimmed, until its replacement is in. Only a different list starts empty.
  $('shortcuts').hidden = true;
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
    if (signal.aborted) return;
    if (data.stale) {
      results.classList.remove('old');
      $('message').textContent = 'That took too long. Try again.';
      return;
    }
    if (data.shortcuts?.length) {
      $('shortcuts').replaceChildren(...data.shortcuts.map(appTile));
      $('shortcuts').hidden = false;
    }
    results.hidden = false;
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
    results.append(...items.map(op === 'apps' ? appTile : op === 'reasons' ? reasonRow : item => titleRow(item)));
    if (data.page || data.more) {
      const controls = document.createElement('div');
      controls.className = 'pages';
      const go = n => { page = n; window.scrollTo(0, 0); load(); };
      if (data.page) controls.append(button('Previous', () => go(data.page - 1)));
      if (data.more) controls.append(button('Next', () => go(data.page + 1)));
      results.append(controls);
    }
    // Retain the previous YouTube route if app shortcuts aren't available.
    if (value && data.youtube && !direct.length) {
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
    showTargets();
    window.scrollTo(0, 0);
    if (!query.disabled && !problem) load();
  };
}
for (const tab of document.querySelectorAll('#lists button')) {
  tab.onclick = () => {
    $('lists').querySelector('[aria-pressed=true]').setAttribute('aria-pressed', 'false');
    tab.setAttribute('aria-pressed', 'true');
    list = tab.dataset.list;
    page = 0;
    if (!query.disabled && !problem) load();
  };
}
// A distinct field keeps TV typing out of TMDB. Never move focus or transfer
// an unfinished query to another app when the TV changes underneath it.
const appText = $('appText');
let focused, dismissed, revision = '', checking = false, sending = false;
let direct = [], restart = '';
function iconFor(item) {
  if (item.icon) return picture(item.icon);
  const fallback = text('span', item.title.slice(0, 2).toUpperCase());
  fallback.setAttribute('aria-hidden', 'true');
  return fallback;
}

function showTargets() {
  const search = section === 'search';
  const compose = !!focused && dismissed !== focused.prompt && !problem &&
    (!search || (!query.value && document.activeElement !== query));
  $('appField').parentElement.classList.toggle('typing', search && compose);
  if (search) $('heading').textContent = compose ? focused.title : 'Search';
  $('appField').hidden = !compose;
  $('field').hidden = !search || compose;
  if (compose) {
    const label = 'Type in ' + focused.title;
    appText.placeholder = label;
    appText.setAttribute('aria-label', label);
    $('appSend').setAttribute('aria-label', 'Send text to ' + focused.title);
    $('appSend').disabled = sending || !appText.value.trim();
    $('appMark').replaceChildren(iconFor(focused));
  }
  $('appTargets').hidden = !search || !query.value.trim() || !direct.length || !!problem;
  // An update can't read the TV's fields until Fire TV has started again.
  const waiting = restart ? 'To type in ' + restart + ' from here, restart your TV once.' : '';
  if ($('restart').textContent !== waiting) $('restart').textContent = waiting;
  $('restart').hidden = !search || !restart || compose || !!query.value || !!problem;
}

function displayTargets(items) {
  const next = items.find(item => item.field);
  if (next?.prompt !== focused?.prompt) appText.value = '';
  focused = next;
  direct = items.filter(item => !item.field);
  if (direct.length) $('youtube')?.remove();
  $('appTargets').replaceChildren(...direct.map(item => {
    const target = button('', () => sendToApp(item, query.value));
    target.setAttribute('aria-label', 'Search ' + item.title);
    target.title = 'Search ' + item.title;
    target.append(iconFor(item));
    return target;
  }));
  showTargets();
}

async function checkTV() {
  if (document.hidden || !credential || query.disabled || problem || checking || sending) return;
  const key = credential;
  checking = true;
  try {
    const data = await rpc({op:'searchTargets', value:revision});
    if (!document.hidden && key === credential && !problem && !sending && data.items) {
      revision = data.revision || '';
      restart = data.restart || '';
      displayTargets(data.items);
    }
  } catch (error) {
    if (error.message === '403' || error.message === 'asleep') unreachable(error);
  } finally { checking = false; }
}

async function sendToApp(item, words) {
  const value = words.trim();
  if (!value || !item || sending || problem) return;
  sending = true;
  $('appSend').disabled = true;
  try {
    const response = await rpc({op:'appSearch', ref:item.ref, value});
    if (!response.ok) notify(response.error || 'Check the TV before trying again.');
    else {
      if (item.field && focused?.prompt === item.prompt) appText.value = '';
      notify(item.field ? 'Sent to ' + item.title : 'Opening ' + item.title);
    }
  } catch (error) { unreachable(error); }
  finally {
    sending = false;
    revision = '';
    showTargets();
    checkTV();
  }
}
$('appClose').onclick = () => {
  dismissed = focused?.prompt;
  appText.value = '';
  showTargets();
  if (section === 'search') query.focus();
};
appText.oninput = () => { $('appSend').disabled = sending || !appText.value.trim(); };
$('appSend').onclick = () => sendToApp(focused, appText.value);
query.onblur = () => { if (!query.value) showTargets(); };
// This visible-only check also tells the TV the paired page is in use.
setInterval(checkTV, 3000);
query.oninput = () => {
  $('clear').hidden = !query.value;
  showTargets();
  if (!problem) load(true);
};
query.onkeydown = event => {
  if (event.key === 'Enter') { query.blur(); problem ? connect() : load(); }
};
$('clear').onclick = () => {
  query.value = '';
  $('clear').hidden = true;
  query.focus();
  showTargets();
  if (!problem) load();
};
document.addEventListener('visibilitychange', () => {
  clearTimeout(retryTimer);
  if (!document.hidden) { revision = ''; connect(); }
});
window.addEventListener('online', connect);
window.addEventListener('offline', () => unreachable(Error('offline')));
navigator.connection?.addEventListener?.('change', () => { if (problem) connect(); });
// Scanning a replacement code can navigate just the fragment or pair in another tab.
function replacePairing(code) {
  if (!validCode(code) || connecting) return;
  forgetAddress();
  request?.abort();
  credential = null;
  revision = '';
  displayTargets([]);
  removed = false;
  invitation = code;
  connect();
}
window.addEventListener('hashchange', () => {
  const code = location.hash.slice(1);
  forgetAddress();
  replacePairing(code);
});
window.addEventListener('storage', event => {
  if (removed && event.key === 'firesky-phone' && validCode(event.newValue)) replacePairing(event.newValue);
});
$('retry').onclick = connect;
$('wake').onclick = async () => {
  waking = Date.now();
  showProblem();
  try {
    const answer = await rpc({op:'wake'});
    if (answer.error) { waking = 1; showProblem(); }
    else { clearTimeout(retryTimer); connect(); }
  } catch (error) { unreachable(error); }
};
connect();
