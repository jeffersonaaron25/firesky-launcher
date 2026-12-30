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
  function next(id) {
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
          number = (read.result || 0) + 1;
          store.put(number, id);
        };
        tx.oncomplete = () => { db.close(); resolve(number); };
        tx.onabort = () => { db.close(); reject(Error()); };
      };
    });
  }
  async function send(code, body, signal) {
    const frame = seal(code, await next(code.split('.')[0]), body);
    const res = await fetch('/api', {
      method: 'POST', credentials: 'omit', cache: 'no-store', redirect: 'error', signal,
      headers: {'Content-Type': 'application/json'}, body: JSON.stringify(frame)
    });
    if (!res.ok) throw Error(String(res.status));
    return open(code, frame, await res.json());
  }
  return {seal, open, send};
})();
