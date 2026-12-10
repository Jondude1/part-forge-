// PartForge's coach guide layer: the coach points at what to tap and shows a see-through
// preview ("ghost") of the shape a step will make, drawn on the part and kept in place as the
// view turns.
//
// The coach describes a guide in plain data:
//   { targets: ["cmd:solid.extrude", "field:Distance", "button:OK"],
//     points:  [[20, 12, 10]],                       // spots on the part, in mm
//     ghosts:  [{ shape: "rect", plane: "XY", p0: [0, 0], p1: [40, 25] },
//               { shape: "box", from: [0, 0, 0], size: [40, 25, 10] }],
//     label:   "Extrude it 10 mm" }
// Targets name SolidCraft's own buttons and fields; the tool rail on the left is native, so
// PartForge lights that up itself. GuideShapes turns ghosts into 3D outlines and is plain math,
// tested in Node.
(function (root) {
  'use strict';

  // ---------------------------------------------------------------- ghost shapes

  const SEGMENTS = 48;

  // Sketch-plane points to the world, the same way SolidCraft maps them, so the coach can copy
  // the numbers it gives sketch commands: XY is (u, v, offset); XZ is (u, offset, -v); YZ is
  // (offset, u, v).
  function onPlane(plane, u, v, offset) {
    const o = +offset || 0;
    switch (String(plane || 'XY').toUpperCase()) {
      case 'XZ': return [u, o, -v];
      case 'YZ': return [o, u, v];
      default: return [u, v, o];
    }
  }

  const num = (x) => typeof x === 'number' && isFinite(x);
  const vec = (a, n) => Array.isArray(a) && a.length >= n && a.slice(0, n).every(num);
  const ring2 = (cx, cy, r) => { const o = []; for (let i = 0; i < SEGMENTS; i++) { const a = (i / SEGMENTS) * Math.PI * 2; o.push([cx + r * Math.cos(a), cy + r * Math.sin(a)]); } return o; };

  // A circle of radius r around an axis ('X', 'Y' or 'Z') through c.
  function ring3(c, r, axis) {
    return ring2(0, 0, r).map(([a, b]) => {
      switch (axis) {
        case 'X': return [c[0], c[1] + a, c[2] + b];
        case 'Y': return [c[0] + a, c[1], c[2] + b];
        default: return [c[0] + a, c[1] + b, c[2]];
      }
    });
  }
  const shift = (pts, d) => pts.map((p) => [p[0] + d[0], p[1] + d[1], p[2] + d[2]]);

  // One ghost to { loops: closed outlines, lines: open lines, fills: faces to shade, label }, all
  // in world mm. Returns null for a ghost that can't be drawn, with the reason in .error.
  function build(g) {
    if (!g || typeof g !== 'object') return { error: 'not a ghost' };
    const label = typeof g.label === 'string' ? g.label.slice(0, 60) : '';
    const plane = g.plane, off = g.offset;
    switch (g.shape) {
      case 'rect': {
        if (!vec(g.p0, 2) || !vec(g.p1, 2)) return { error: 'rect needs p0 and p1' };
        const [a, b] = [g.p0, g.p1];
        const loop = [[a[0], a[1]], [b[0], a[1]], [b[0], b[1]], [a[0], b[1]]].map(([u, v]) => onPlane(plane, u, v, off));
        return { loops: [loop], lines: [], fills: [loop], label };
      }
      case 'circle': {
        if (!vec(g.center, 2) || !num(g.radius) || g.radius <= 0) return { error: 'circle needs center and radius' };
        const loop = ring2(g.center[0], g.center[1], g.radius).map(([u, v]) => onPlane(plane, u, v, off));
        return { loops: [loop], lines: [], fills: [loop], label };
      }
      case 'line': {
        let pts;
        if (Array.isArray(g.points) && g.points.length >= 2 && g.points.every((p) => vec(p, 3))) pts = g.points.map((p) => p.slice(0, 3));
        else if (Array.isArray(g.points) && g.points.length >= 2 && g.points.every((p) => vec(p, 2))) pts = g.points.map((p) => onPlane(plane, p[0], p[1], off));
        else return { error: 'line needs two or more points' };
        return { loops: g.closed ? [pts] : [], lines: g.closed ? [] : [pts], fills: [], label };
      }
      case 'box': {
        if (!vec(g.from, 3) || !vec(g.size, 3)) return { error: 'box needs from and size' };
        const [x, y, z] = g.from, [dx, dy, dz] = g.size;
        const bottom = [[x, y, z], [x + dx, y, z], [x + dx, y + dy, z], [x, y + dy, z]];
        const top = shift(bottom, [0, 0, dz]);
        const sides = [0, 1, 2, 3].map((i) => [bottom[i], bottom[(i + 1) % 4], top[(i + 1) % 4], top[i]]);
        return { loops: [bottom, top], lines: [0, 1, 2, 3].map((i) => [bottom[i], top[i]]), fills: [bottom, top, ...sides], label };
      }
      case 'cylinder': {
        if (!vec(g.center, 3) || !num(g.radius) || g.radius <= 0 || !num(g.height)) return { error: 'cylinder needs center, radius and height' };
        const axis = String(g.axis || 'Z').toUpperCase();
        const d = axis === 'X' ? [g.height, 0, 0] : axis === 'Y' ? [0, g.height, 0] : [0, 0, g.height];
        const base = ring3(g.center, g.radius, axis), lid = shift(base, d);
        const q = SEGMENTS / 4;
        return { loops: [base, lid], lines: [0, q, 2 * q, 3 * q].map((i) => [base[i], lid[i]]), fills: [base, lid], label };
      }
      case 'arrow': {
        if (!vec(g.from, 3) || !vec(g.to, 3)) return { error: 'arrow needs from and to' };
        return { loops: [], lines: [[g.from.slice(0, 3), g.to.slice(0, 3)]], fills: [], arrows: [[g.from.slice(0, 3), g.to.slice(0, 3)]], label };
      }
      default: return { error: 'unknown shape ' + g.shape };
    }
  }

  // Names the coach may use for a SolidCraft target, to the handle names SolidCraft reports.
  const FAMILY = { 'sketch.line': 'Line', 'sketch.rectangle': 'Rectangle', 'sketch.circle': 'Circle', 'sketch.arc': 'Arc' };
  function candidates(target) {
    const t = String(target || '').trim();
    const i = t.indexOf(':');
    const kind = i < 0 ? '' : t.slice(0, i), rest = i < 0 ? t : t.slice(i + 1);
    switch (kind) {
      case 'cmd': {
        const fam = Object.keys(FAMILY).find((k) => rest === k || rest.startsWith(k + '.'));
        const out = ['toolbar:' + rest, 'button:' + rest, 'ribbon:constraint:' + rest];
        if (fam) out.push('family:' + FAMILY[fam]);
        if (rest === 'sketch.finish') out.push('sketch_palette:finish');
        return { names: out, suffix: ':' + rest };
      }
      case 'field': return { names: ['dialog:' + rest, 'dialog:row:' + rest, 'dialog:control:' + rest] };
      case 'button': {
        // The panel's own footer (Done, Apply, Cancel) is dialog:ok / dialog:apply / dialog:cancel;
        // Done shows on screen but is named ok. Those come first so a toast's OK isn't picked.
        const low = rest.toLowerCase();
        const footer = low === 'done' || low === 'ok' ? 'ok' : low;
        return { names: ['dialog:' + footer, 'dialog:button::' + rest, 'dialog:button:' + rest, 'dialog:action:' + low.replace(/ /g, '_')] };
      }
      case 'tab': return { names: ['tab:' + rest.toUpperCase(), 'tab:' + rest] };
      case 'view': return { names: ['axis_view:' + rest, 'nav:slot:' + rest] };
      case 'browser': return { names: ['row:' + rest, 'indent:' + rest] };
      case 'handle': return { names: [rest] };
      default: return { names: [t] };
    }
  }
  // The handle a target points at, from a list of {name, x, y}, or null.
  function resolve(target, handles) {
    const c = candidates(target);
    const byName = new Map();
    for (const h of handles || []) if (h && !byName.has(h.name) && num(h.x) && num(h.y)) byName.set(h.name, h);
    for (const n of c.names) if (byName.has(n)) return byName.get(n);
    if (c.suffix) for (const h of handles || []) if (h && String(h.name).endsWith(c.suffix) && num(h.x) && num(h.y)) return h;
    return null;
  }

  const GuideShapes = { build, onPlane, resolve, candidates, SEGMENTS };
  if (typeof module !== 'undefined' && module.exports) { module.exports = GuideShapes; return; }
  root.GuideShapes = GuideShapes;

  // ---------------------------------------------------------------- the page layer

  if (!root.location || !root.location.pathname.startsWith('/engine/')) return;
  if (root.__pfGuide) return;

  const send = (m) => { try { root.PFNative && root.PFNative.postMessage(JSON.stringify(m)); } catch (e) {} };
  const ask = async (name, params) => { const s = root.solidcraft; if (!s) throw new Error('not ready'); return s.request(name, params || {}); };

  const HIT = 40;            // CSS px: a tap this close to a ring counts as tapping it
  const BLUE = 'rgba(72, 226, 196, ';   // teal, apart from the modeler's own blue
  const AMBER = 'rgba(255, 184, 77, ';

  let guide = null;          // the guide being shown
  let world = [];            // every 3D point the guide needs, projected together
  let shapes = [];           // built ghosts, with index ranges into world
  let screen = [];           // world points on screen, CSS px
  let rings = [];            // {target, x, y, done, missing}
  let scale = 1, handlesAt = 0, busy = false, canvas = null, frame = 0, started = 0;

  function canvasEl() { return document.getElementById('solidcraft_canvas') || document.querySelector('canvas:not([data-pf])'); }
  function origin() { const c = canvasEl(); if (!c) return [0, 0]; const r = c.getBoundingClientRect(); return [r.left, r.top]; }

  function layer() {
    if (canvas && canvas.isConnected) return canvas;
    canvas = document.createElement('canvas');
    canvas.setAttribute('data-pf', 'guide');
    canvas.style.cssText = 'position:fixed;left:0;top:0;width:100vw;height:100vh;pointer-events:none;z-index:2147483646';
    document.body.appendChild(canvas);
    return canvas;
  }
  function removeLayer() { if (canvas) { canvas.remove(); canvas = null; } }

  // Projects the ghosts and finds the targets again; one request at a time.
  async function update() {
    if (!guide || busy || document.hidden) return;
    busy = true;
    try {
      const o = origin();
      if (Date.now() - handlesAt > 700 || !handlesAt) {
        const [prefs, handles] = await Promise.all([ask('ui.prefs'), ask('ui.handles', { prefix: '' })]);
        scale = prefs && +prefs.ui_scale > 0 ? +prefs.ui_scale : scale;
        const list = Array.isArray(handles) ? handles : (handles && handles.handles) || [];
        for (const r of rings) {
          if (r.done) continue;
          const h = resolve(r.target, list);
          r.missing = !h;
          if (h) { r.x = h.x * scale + o[0]; r.y = h.y * scale + o[1]; }
        }
        handlesAt = Date.now();
      }
      if (world.length) {
        const r = await ask('ui.worldToScreen', { points: world });
        const pts = Array.isArray(r) ? r : (r && r.points) || [];
        screen = pts.map((p) => (Array.isArray(p) && num(p[0]) && num(p[1]) ? [p[0] * scale + o[0], p[1] * scale + o[1]] : null));
      }
    } catch (e) {
      // The modeler may be busy or reloading; the next tick tries again.
    } finally {
      busy = false;
    }
  }

  const at = (i) => screen[i] || null;
  function path(ctx, idx, close) {
    let first = true;
    for (const i of idx) {
      const p = at(i);
      if (!p) return false;
      if (first) { ctx.moveTo(p[0], p[1]); first = false; } else ctx.lineTo(p[0], p[1]);
    }
    if (close) ctx.closePath();
    return !first;
  }

  function draw(now) {
    frame = 0;
    if (!guide) return;
    const c = layer(), dpr = root.devicePixelRatio || 1;
    const w = Math.round(root.innerWidth * dpr), h = Math.round(root.innerHeight * dpr);
    if (c.width !== w || c.height !== h) { c.width = w; c.height = h; }
    const ctx = c.getContext('2d');
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    ctx.clearRect(0, 0, w, h);
    const pulse = 0.5 + 0.5 * Math.sin((now - started) / 260);

    // Ghosts: shaded faces, dashed outlines, a label.
    for (const s of shapes) {
      ctx.fillStyle = BLUE + '0.13)';
      for (const f of s.fills) { ctx.beginPath(); if (path(ctx, f, true)) ctx.fill(); }
      ctx.strokeStyle = BLUE + '0.95)';
      ctx.lineWidth = 2.2;
      ctx.setLineDash([9, 6]);
      ctx.lineDashOffset = -(now - started) / 40;
      for (const l of s.loops) { ctx.beginPath(); if (path(ctx, l, true)) ctx.stroke(); }
      for (const l of s.lines) { ctx.beginPath(); if (path(ctx, l, false)) ctx.stroke(); }
      ctx.setLineDash([]);
      for (const [a, b] of s.arrows) {
        const p = at(a), q = at(b);
        if (!p || !q) continue;
        const ang = Math.atan2(q[1] - p[1], q[0] - p[0]);
        ctx.fillStyle = BLUE + '0.95)';
        ctx.beginPath();
        ctx.moveTo(q[0], q[1]);
        ctx.lineTo(q[0] - 16 * Math.cos(ang - 0.45), q[1] - 16 * Math.sin(ang - 0.45));
        ctx.lineTo(q[0] - 16 * Math.cos(ang + 0.45), q[1] - 16 * Math.sin(ang + 0.45));
        ctx.closePath();
        ctx.fill();
      }
      const lp = s.anchor >= 0 ? at(s.anchor) : null;
      if (s.label && lp) tag(ctx, s.label, lp[0] + 10, lp[1] - 12, BLUE);
    }

    // Spots on the part.
    for (const i of guide.pointIdx) {
      const p = at(i);
      if (!p) continue;
      ring(ctx, p[0], p[1], 14 + 6 * pulse, AMBER, 0.9);
      ctx.fillStyle = AMBER + '1)';
      ctx.beginPath(); ctx.arc(p[0], p[1], 4, 0, Math.PI * 2); ctx.fill();
    }

    // Buttons and fields to tap.
    let first = true;
    for (const r of rings) {
      if (r.done || r.missing || !num(r.x)) continue;
      ring(ctx, r.x, r.y, 22 + 8 * pulse, AMBER, first ? 1 : 0.55);
      if (first && guide.label) tag(ctx, guide.label, r.x + 30, r.y - 26, AMBER);
      first = false;
    }
    frame = root.requestAnimationFrame(draw);
  }

  function ring(ctx, x, y, r, color, alpha) {
    ctx.lineWidth = 3;
    ctx.strokeStyle = color + alpha + ')';
    ctx.beginPath(); ctx.arc(x, y, r, 0, Math.PI * 2); ctx.stroke();
    ctx.lineWidth = 8;
    ctx.strokeStyle = color + alpha * 0.25 + ')';
    ctx.beginPath(); ctx.arc(x, y, r + 5, 0, Math.PI * 2); ctx.stroke();
  }

  function tag(ctx, text, x, y, color) {
    ctx.font = '600 14px system-ui, sans-serif';
    const w = ctx.measureText(text).width + 16;
    const left = Math.max(6, Math.min(x, root.innerWidth - w - 6)), top = Math.max(6, Math.min(y - 14, root.innerHeight - 34));
    ctx.fillStyle = 'rgba(20, 24, 32, 0.88)';
    ctx.beginPath();
    if (ctx.roundRect) ctx.roundRect(left, top, w, 26, 8); else ctx.rect(left, top, w, 26);
    ctx.fill();
    ctx.strokeStyle = color + '0.9)';
    ctx.lineWidth = 1.5;
    ctx.stroke();
    ctx.fillStyle = '#ffffff';
    ctx.fillText(text, left + 8, top + 18);
  }

  function start() { if (!frame) frame = root.requestAnimationFrame(draw); }

  function clear(reason) {
    const had = !!guide;
    guide = null; world = []; shapes = []; screen = []; rings = [];
    if (frame) { root.cancelAnimationFrame(frame); frame = 0; }
    removeLayer();
    if (had && reason) send({ t: 'guide', cleared: reason });
  }

  function show(spec) {
    clear();
    if (!spec || typeof spec !== 'object') return { ok: false, error: 'no guide' };
    const errors = [];
    world = []; shapes = [];
    const pointIdx = [];
    for (const g of Array.isArray(spec.ghosts) ? spec.ghosts.slice(0, 8) : []) {
      const b = build(g);
      if (!b || b.error) { errors.push(b ? b.error : 'bad ghost'); continue; }
      const index = (pts) => pts.map((p) => { world.push(p); return world.length - 1; });
      const s = { loops: b.loops.map(index), lines: b.lines.map(index), fills: b.fills.map(index), arrows: (b.arrows || []).map(index), label: b.label };
      const firstLoop = s.loops[0] || s.lines[0] || [];
      s.anchor = firstLoop.length ? firstLoop[0] : -1;
      shapes.push(s);
    }
    for (const p of Array.isArray(spec.points) ? spec.points.slice(0, 6) : []) {
      if (vec(p, 3)) { world.push(p.slice(0, 3)); pointIdx.push(world.length - 1); } else errors.push('a point needs [x, y, z]');
    }
    rings = (Array.isArray(spec.targets) ? spec.targets.slice(0, 6) : []).filter((t) => typeof t === 'string' && t).map((t) => ({ target: t, done: false, missing: false }));
    if (!shapes.length && !rings.length && !pointIdx.length) { guide = null; return { ok: false, error: errors.join('; ') || 'nothing to show' }; }
    guide = { label: typeof spec.label === 'string' ? spec.label.slice(0, 60) : '', pointIdx };
    started = performance.now();
    handlesAt = 0;
    update().then(start);
    return { ok: true, errors };
  }

  // Tapping a ring marks it done, so the next one takes the lead. The tap still goes to the
  // modeler: this listener only watches.
  root.addEventListener('pointerdown', (e) => {
    if (!guide) return;
    const r = rings.find((q) => !q.done && !q.missing && num(q.x) && Math.hypot(q.x - e.clientX, q.y - e.clientY) < HIT);
    if (!r) return;
    r.done = true;
    send({ t: 'guide', tapped: r.target });
    if (rings.every((q) => q.done || q.missing) && !shapes.length && !guide.pointIdx.length) setTimeout(() => clear('done'), 400);
  }, { capture: true, passive: true });

  setInterval(update, 150);

  root.__pfGuide = {
    show,
    clear() { clear(); return true; },
    state() {
      return {
        on: !!guide,
        targets: rings.map((r) => ({ target: r.target, found: !r.missing && num(r.x), done: r.done })),
        ghosts: shapes.length,
        projected: screen.filter(Boolean).length + '/' + world.length,
      };
    },
  };
})(typeof window !== 'undefined' ? window : globalThis);
