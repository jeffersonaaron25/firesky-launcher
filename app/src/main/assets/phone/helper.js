'use strict';

// Some iPads request desktop sites. Match named browsers before the Safari token they share.
function browserGuide(ua, touches) {
  const phone = /iPhone|iPod/.test(ua);
  const ipad = /iPad/.test(ua) || /Macintosh|MacIntel/.test(ua) && touches > 1;
  const ios = phone || ipad;
  const android = /Android/.test(ua);
  const safari = ios && /Version\/.*Safari\//.test(ua) && !/CriOS|EdgiOS|FxiOS|OPiOS|DuckDuckGo/.test(ua);
  const embedded = /FBAN|FBAV|Instagram|Line\/|MicroMessenger|TikTok|GSA\/|; wv\)/i.test(ua) ||
    ios && /AppleWebKit/.test(ua) && !/Safari|CriOS|EdgiOS|FxiOS|OPiOS/.test(ua);
  const guide = {phone, ipad, safari, embedded, steps:[]};
  if (embedded) return guide;
  const home = ['home', 'Choose Add to Home Screen. Scroll down or tap View More if needed.'];
  const add = ['add', 'Tap Add to confirm.'];
  if (ios && (safari || /CriOS|FxiOS|EdgiOS/.test(ua))) {
    const share = /EdgiOS/.test(ua) ? ['menu', 'Open the Edge menu and tap Share.'] :
      /FxiOS/.test(ua) ? ['share', 'Tap Share in Firefox’s address bar.'] :
      /CriOS/.test(ua) ? ['share', 'Tap Share next to Chrome’s address bar.'] :
      ipad ? ['share', 'Tap Share in the Safari toolbar.'] :
      ['share', 'Tap Share in Safari. In the compact layout, open the Page Menu (…) first.'];
    const addToHome = safari && phone ? ['home', 'Choose Add to Home Screen. If missing, scroll down to Edit Actions.'] : home;
    guide.steps = [share, addToHome, safari ? ['add', 'Turn on Open as Web App if offered, then tap Add.'] : add];
    // Phone toolbars can move to the bottom. Only point at the fixed iPad Safari toolbar.
    guide.point = ipad && safari;
  } else if (android && /SamsungBrowser/.test(ua)) {
    guide.steps = [['menu', 'Open the Samsung Internet menu.'], ['plus', 'Tap Add page to, then Home screen.'], add];
  } else if (android && /Firefox/.test(ua)) {
    guide.steps = [['dots', 'Open the Firefox menu.'], home, ['add', 'Tap Add, then Add again if asked.']];
  } else if (android && /EdgA/.test(ua)) {
    guide.steps = [['menu', 'Open the Edge menu.'], ['home', 'Find Add to phone or Add to Home screen in the menu tools.'], add];
  } else if (android && /Chrome/.test(ua) && !/OPR\/|YaBrowser|Vivaldi|DuckDuckGo/.test(ua)) {
    guide.steps = [['dots', 'Tap More in Chrome.'], ['home', 'Tap Add to Home screen, then Create shortcut if offered.'],
      ['add', 'Tap Add. Confirm placement if asked.']];
  } else {
    guide.steps = [['menu', 'Open your browser’s menu or Share.'], ['home', 'Look for Add to Home screen or Create shortcut.'], add];
  }
  return guide;
}

const guide = browserGuide(navigator.userAgent, navigator.maxTouchPoints);
const helper = document.getElementById('helper');
const drawings = {
  menu: 'M3 6h18M3 12h18M3 18h18',
  dots: 'M12 5h.01M12 12h.01M12 19h.01',
  share: 'M12 15V2m-4 4 4-4 4 4M6 9H4v13h16V9h-2',
  home: 'M3 3h18v18H3zM7 12h10M12 7v10',
  plus: 'M12 3v18M3 12h18',
  add: 'M3 4h18v16H3zM7 12l3 3 7-7'
};
function stepDrawing(name) {
  const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
  const path = document.createElementNS(svg.namespaceURI, 'path');
  path.setAttribute('d', drawings[name]);
  if (name === 'dots') path.setAttribute('stroke-width', '3.8');
  svg.setAttribute('viewBox', '0 0 24 24');
  svg.setAttribute('aria-hidden', 'true');
  svg.append(path);
  return svg;
}

function showHelper() {
  if (!credential || removed || helper.open) return;
  $('steps').replaceChildren(...guide.steps.map(([name, label]) => {
    const step = document.createElement('li');
    step.append(stepDrawing(name), text('span', label));
    return step;
  }));
  helper.classList.toggle('point', !!guide.point);
  $('embedded').hidden = !guide.embedded;
  helper.querySelector('.done').hidden = guide.embedded;
  $('copied').textContent = '';
  helper.showModal();
  // An icon can have its own storage. Give it the key in the fragment only during this sheet.
  history.replaceState(null, '', '/#' + credential);
  if (guide.embedded) $('address').value = location.href;
}
function forgetAddress() {
  if (location.hash) history.replaceState(null, '', '/');
  $('address').value = '';
  if (helper.open) helper.close();
}
function offerHelper() {
  const hidden = !credential || removed || fromIcon ||
    localStorage.getItem('firesky-kept') === credential.split('.')[0];
  const later = !hidden && localStorage.getItem('firesky-later') === credential.split('.')[0];
  $('keep').hidden = !later;
  $('invite').hidden = hidden || later;
}
document.getElementById('later').onclick = () => {
  localStorage.setItem('firesky-later', credential.split('.')[0]);
  offerHelper();
  $('keep').focus();
};
document.getElementById('show').onclick = document.getElementById('keep').onclick = showHelper;
document.getElementById('copy').onclick = () => {
  const link = $('address');
  link.focus();
  link.select();
  link.setSelectionRange(0, link.value.length);
  let copied = false;
  try { copied = document.execCommand('copy'); } catch (_) { /* Manual selection works over HTTP. */ }
  $('copied').textContent = copied ? 'Link copied.' : 'Touch and hold the selected link, then choose Copy.';
};
for (const sheet of document.querySelectorAll('dialog')) {
  const close = () => sheet === helper ? forgetAddress() : sheet.close();
  for (const button of sheet.querySelectorAll('.close, .done')) button.onclick = close;
  sheet.oncancel = event => { event.preventDefault(); close(); };
  sheet.onclick = event => {
    if (event.target === sheet && event.clientY < sheet.getBoundingClientRect().top) close();
  };
}
function rememberIcon() {
  if (!credential || removed) return;
  localStorage.setItem('firesky-kept', credential.split('.')[0]);
  offerHelper();
}
helper.querySelector('.done').onclick = () => { rememberIcon(); forgetAddress(); };
window.addEventListener('appinstalled', rememberIcon);
window.addEventListener('storage', e => { if (e.key === 'firesky-kept') offerHelper(); });
helper.onclose = () => { if (!helper.open) forgetAddress(); };
window.addEventListener('pagehide', forgetAddress);
