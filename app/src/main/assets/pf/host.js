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

  // Brings a mesh file into the open model the way a person would: drop it on the canvas, then
  // press OK on SolidCraft's File Units dialog (millimetres, left where it is). Answers with the
  // names of the bodies that appeared, so Android can turn the mesh into a solid.
  const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
  const handleList = (h) => (Array.isArray(h) ? h : (h && h.handles) || []);
  const bodyNames = (ins) => ((ins && ins.bodies) || []).map((b) => String(b.name != null ? b.name : b.id != null ? b.id : JSON.stringify(b)));
  async function importMesh(sc, p) {
    const canvas = document.getElementById('solidcraft_canvas') || document.querySelector('canvas:not([data-pf])');
    if (!canvas) throw new Error('the modeler has no drawing area yet');
    const res = await fetch(p.url);
    if (!res.ok) throw new Error('the scanned part could not be read (' + res.status + ')');
    const file = new File([await res.arrayBuffer()], String(p.file || 'scan.stl'), { type: 'model/stl' });
    const before = new Set(bodyNames(await sc.inspect({})));
    const dt = new DataTransfer();
    dt.items.add(file);
    const r = canvas.getBoundingClientRect();
    const at = { bubbles: true, cancelable: true, dataTransfer: dt, clientX: r.left + r.width / 2, clientY: r.top + r.height / 2 };
    for (const t of ['dragenter', 'dragover', 'drop']) canvas.dispatchEvent(new DragEvent(t, at));
    // The units dialog takes a moment to open.
    let ok = null;
    for (let i = 0; i < 60 && !ok; i++) {
      await sleep(250);
      ok = handleList(await sc.request('ui.handles', { prefix: 'dialog:ok' })).find((h) => h.name === 'dialog:ok');
    }
    if (!ok) throw new Error('SolidCraft did not ask about the file\'s units');
    const prefs = await sc.request('ui.prefs', {});
    const scale = +((prefs && (prefs.ui_scale || (prefs.prefs && prefs.prefs.ui_scale))) || 1);
    const press = async (h) => {
      const box = canvas.getBoundingClientRect();
      const o = { bubbles: true, cancelable: true, clientX: box.left + h.x * scale, clientY: box.top + h.y * scale, pointerId: 1, pointerType: 'mouse', isPrimary: true, button: 0 };
      canvas.dispatchEvent(new PointerEvent('pointermove', { ...o, buttons: 0 }));
      await sleep(80);
      canvas.dispatchEvent(new PointerEvent('pointerdown', { ...o, buttons: 1 }));
      canvas.dispatchEvent(new MouseEvent('mousedown', { ...o, buttons: 1 }));
      await sleep(80);
      canvas.dispatchEvent(new PointerEvent('pointerup', { ...o, buttons: 0 }));
      canvas.dispatchEvent(new MouseEvent('mouseup', { ...o, buttons: 0 }));
      canvas.dispatchEvent(new MouseEvent('click', { ...o, buttons: 0 }));
    };
    // The dialog may still be settling when its button first shows, so press again while it stays.
    await sleep(400);
    for (let tries = 0; tries < 5 && ok; tries++) {
      await press(ok);
      await sleep(1200);
      ok = handleList(await sc.request('ui.handles', { prefix: 'dialog:ok' })).find((h) => h.name === 'dialog:ok');
    }
    for (let i = 0; i < 120; i++) {
      await sleep(250);
      const ins = await sc.inspect({});
      const added = bodyNames(ins).filter((n) => !before.has(n));
      if (added.length) return { bodies: added, inspect: ins };
    }
    throw new Error('the scanned part did not appear in the model');
  }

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
          case 'importMesh': return await importMesh(sc, p);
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
