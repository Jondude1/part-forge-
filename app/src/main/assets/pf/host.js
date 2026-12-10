// PartForge's side of the bridge to SolidCraft. Runs before the page's own scripts on every page
// of the app's origin, and talks to Android only through window.PFNative.postMessage.
(() => {
  if (window.__pf) return;
  const N = window.PFNative;
  const send = (m) => { try { N && N.postMessage(JSON.stringify(m)); } catch (e) {} };
  const engine = location.pathname.startsWith('/engine/');

  // SolidCraft registers a service worker for offline use and keeps a second 220 MB copy of its
  // wasm for it. PartForge already serves every file from the tablet, so the worker is not offered.
  // The boot page keeps a handle to it, only to remove a worker an earlier start registered.
  try { if (!engine) window.__pfOldSw = navigator.serviceWorker; } catch (e) {}
  try { delete Navigator.prototype.serviceWorker; } catch (e) {}

  // Downloads: SolidCraft saves a file by clicking a blob: link. A WebView can't save those, so the
  // bytes are handed to Android in chunks instead, where they land in PartForge's exports.
  let nextFile = 1;
  const CHUNK = 384 * 1024; // bytes per message, a multiple of 3 so base64 chunks join cleanly
  const sendFile = async (name, href) => {
    const fid = nextFile++;
    try {
      const buf = new Uint8Array(await (await fetch(href)).arrayBuffer());
      send({ t: 'fb', fid, name: String(name || 'export'), size: buf.length });
      for (let i = 0; i < buf.length; i += CHUNK) {
        const part = buf.subarray(i, Math.min(i + CHUNK, buf.length));
        let s = '';
        for (let j = 0; j < part.length; j += 0x8000) s += String.fromCharCode.apply(null, part.subarray(j, j + 0x8000));
        send({ t: 'fc', fid, b64: btoa(s) });
      }
      send({ t: 'fe', fid });
    } catch (e) {
      send({ t: 'fx', fid, error: String(e && e.message || e) });
    }
  };
  const origClick = HTMLAnchorElement.prototype.click;
  HTMLAnchorElement.prototype.click = function () {
    try {
      if (this.hasAttribute('download') && /^(blob|data):/.test(this.href)) {
        sendFile(this.getAttribute('download') || 'export', this.href);
        return;
      }
    } catch (e) {}
    return origClick.apply(this, arguments);
  };

  // Calls from Android: __pf.call(id, kind, name, paramsJson). The answer comes back as a 'reply'.
  window.__pf = {
    call(id, kind, name, params) {
      (async () => {
        const sc = window.solidcraft;
        if (!sc) throw new Error('the modeler is still starting');
        const p = params ? JSON.parse(params) : {};
        switch (kind) {
          case 'execute': return await sc.execute(name, p);
          case 'request': return await sc.request(name, p);
          case 'inspect': return await sc.inspect(p);
          case 'commands': return await sc.commands();
          default: throw new Error('unknown call ' + kind);
        }
      })().then(
        (r) => send({ t: 'reply', id, ok: true, data: r === undefined ? null : r }),
        (e) => send({ t: 'reply', id, ok: false, error: String(e && e.message || e) })
      );
    },
  };

  if (!engine) return;

  // Every error is logged for the loading screen's details. A Rust panic ends the wasm with
  // "unreachable"; after that nothing answers, so Android offers a reload.
  let logged = 0;
  const log = (msg) => { if (logged++ < 60) send({ t: 'log', msg: String(msg).slice(0, 400) }); };
  const fatal = (msg) => /unreachable|RuntimeError|panicked|out of memory|memory access out of bounds/i.test(msg);
  addEventListener('error', (e) => {
    const m = String(e.message || (e.error && e.error.message) || (e.target && e.target.src ? 'failed to load ' + e.target.src : 'error'));
    log('error: ' + m);
    if (fatal(m)) send({ t: 'crash', msg: m.slice(0, 500) });
  }, true);
  addEventListener('unhandledrejection', (e) => {
    const m = String(e.reason && (e.reason.message || e.reason) || 'rejected');
    log('unhandled: ' + m);
    if (fatal(m)) send({ t: 'crash', msg: m.slice(0, 500) });
  });
  addEventListener('TrunkApplicationStarted', () => log('engine code compiled and started'));
  log('engine page opened; WebGPU offered: ' + !!navigator.gpu + '; isolated: ' + !!window.crossOriginIsolated);

  const started = Date.now();
  const wait = setInterval(() => {
    if (window.solidcraft && typeof window.solidcraft.execute === 'function') {
      clearInterval(wait);
      send({ t: 'ready', ms: Date.now() - started });
      log('ready after ' + Math.round((Date.now() - started) / 1000) + ' s');
    }
  }, 250);
})();
