// Served locally. Only the sequence number is shared between tabs in IndexedDB.
const phoneWire = (() => {
  const utf8 = new TextEncoder();
  const decode = s => Uint8Array.from(atob(s.replace(/-/g, '+').replace(/_/g, '/')), c => c.charCodeAt(0));
  function encode(bytes) {
    let s = '';
    for (let i = 0; i < bytes.length; i += 8192) s += String.fromCharCode(...bytes.subarray(i, i + 8192));
    return btoa(s).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
  }
  function cipher(key, id, n, iv, direction) {
    return noble.gcm(decode(key), decode(iv), utf8.encode('firesky.1|' + id + '|' + n + '|' + direction));
  }
  function seal(code, n, body) {
    const [id, key] = code.split('.');
    const iv = encode(crypto.getRandomValues(new Uint8Array(12)));
    const data = utf8.encode(JSON.stringify(body));
    const box = encode(cipher(key, id, n, iv, 'request').encrypt(data));
    return {id, n, iv, box};
  }
  function open(code, request, reply) {
    const [id, key] = code.split('.');
    if (reply.id !== id || reply.n !== request.n) throw Error();
    const gcm = cipher(key, id, request.n, reply.iv, 'reply|' + request.iv);
    return JSON.parse(new TextDecoder().decode(gcm.decrypt(decode(reply.box))));
  }
  // A read/write transaction serializes the increments across all tabs. Resolve only on commit.
  // Numbers start at the time of day and go up by one, so storage that was cleared, restored from a
  // backup, or belongs to an icon on the home screen is still ahead of what the TV has seen.
  function next(id, jump) {
    return new Promise((resolve, reject) => {
      const req = indexedDB.open('firesky', 1);
      req.onupgradeneeded = () => req.result.createObjectStore('sequence');
      req.onerror = () => reject(Error());
      req.onsuccess = () => {
        const db = req.result;
        const tx = db.transaction('sequence', 'readwrite');
        const store = tx.objectStore('sequence');
        let number;
        const read = store.get(id);
        read.onsuccess = () => {
          number = Math.max((read.result || 0) + 1, jump || !read.result ? Date.now() : 0);
          store.put(number, id);
        };
        tx.oncomplete = () => { db.close(); resolve(number); };
        tx.onabort = () => { db.close(); reject(Error()); };
      };
    });
  }
  async function send(code, body, signal) {
    const id = code.split('.')[0];
    let frame, res;
    // Refused once may only mean this copy of the page has fallen behind. The TV did nothing with
    // it, so it's safe to ask again from further on.
    for (const jump of body.op === 'pair' ? [false] : [false, true]) {
      frame = seal(code, await next(id, jump), body);
      res = await fetch('/api', {
        method: 'POST', credentials: 'omit', cache: 'no-store', redirect: 'error', signal,
        headers: {'Content-Type': 'application/json'}, body: JSON.stringify(frame)
      });
      if (res.status !== 403) break;
    }
    if (!res.ok) throw Error(String(res.status));
    return open(code, frame, await res.json());
  }
  return {seal, open, send};
})();
