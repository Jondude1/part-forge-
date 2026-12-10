// PartForge's S Pen layer: the pen draws straight onto the part, as a pencil does on paper.
//
// A pen stroke in the open view (no modeler tool running, not on a panel) is drawn as ink and,
// when the pen lifts, turned into an exact sketch shape: a line, a chain of lines, a rectangle, a
// circle or an arc. Drawing on a flat face starts a sketch on that face; drawing on empty space
// starts one on the ground plane that faces the view best. A pen tap, a double tap or a held pen
// are handed to the modeler unchanged, so tapping selects as it always did. Fingers are never
// touched here: they keep moving the view.
//
// The shape recognizer (PenShapes) is plain math with no page in it, so it is tested in Node.
(function (root) {
  'use strict';

  // ---------------------------------------------------------------- shape recognizer

  const dist = (a, b) => Math.hypot(a[0] - b[0], a[1] - b[1]);
  const pathLength = (pts) => { let s = 0; for (let i = 1; i < pts.length; i++) s += dist(pts[i - 1], pts[i]); return s; };

  // Ramer-Douglas-Peucker: the corners of a stroke.
  function simplify(pts, tol) {
    if (pts.length < 3) return pts.slice();
    const keep = new Array(pts.length).fill(false);
    keep[0] = keep[pts.length - 1] = true;
    const stack = [[0, pts.length - 1]];
    while (stack.length) {
      const [a, b] = stack.pop();
      let best = -1, at = -1;
      const [ax, ay] = pts[a], [bx, by] = pts[b];
      const len = Math.hypot(bx - ax, by - ay) || 1e-9;
      for (let i = a + 1; i < b; i++) {
        const d = Math.abs((bx - ax) * (ay - pts[i][1]) - (ax - pts[i][0]) * (by - ay)) / len;
        if (d > best) { best = d; at = i; }
      }
      if (best > tol) { keep[at] = true; stack.push([a, at], [at, b]); }
    }
    return pts.filter((_, i) => keep[i]);
  }

  // The circle through three points, or null when they are in a line.
  function circleThrough(a, b, c) {
    const d = 2 * (a[0] * (b[1] - c[1]) + b[0] * (c[1] - a[1]) + c[0] * (a[1] - b[1]));
    if (Math.abs(d) < 1e-9) return null;
    const a2 = a[0] * a[0] + a[1] * a[1], b2 = b[0] * b[0] + b[1] * b[1], c2 = c[0] * c[0] + c[1] * c[1];
    const x = (a2 * (b[1] - c[1]) + b2 * (c[1] - a[1]) + c2 * (a[1] - b[1])) / d;
    const y = (a2 * (c[0] - b[0]) + b2 * (a[0] - c[0]) + c2 * (b[0] - a[0])) / d;
    return { center: [x, y], radius: dist([x, y], a) };
  }

  // Least-squares circle (Kasa fit) through all points.
  function fitCircle(pts) {
    let mx = 0, my = 0;
    for (const p of pts) { mx += p[0]; my += p[1]; }
    mx /= pts.length; my /= pts.length;
    let suu = 0, svv = 0, suv = 0, suuu = 0, svvv = 0, suvv = 0, svuu = 0;
    for (const p of pts) {
      const u = p[0] - mx, v = p[1] - my;
      suu += u * u; svv += v * v; suv += u * v;
      suuu += u * u * u; svvv += v * v * v; suvv += u * v * v; svuu += v * u * u;
    }
    const det = suu * svv - suv * suv;
    if (Math.abs(det) < 1e-12) return null;
    const r1 = 0.5 * (suuu + suvv), r2 = 0.5 * (svvv + svuu);
    const uc = (r1 * svv - r2 * suv) / det, vc = (r2 * suu - r1 * suv) / det;
    const center = [uc + mx, vc + my];
    const radius = Math.sqrt(uc * uc + vc * vc + (suu + svv) / pts.length);
    let worst = 0;
    for (const p of pts) worst = Math.max(worst, Math.abs(dist(p, center) - radius));
    return { center, radius, error: worst / radius };
  }

  // How far a corner turns, in degrees (0 = straight on, 90 = square).
  function turn(a, b, c) {
    const u = [b[0] - a[0], b[1] - a[1]], v = [c[0] - b[0], c[1] - b[1]];
    const cos = (u[0] * v[0] + u[1] * v[1]) / ((Math.hypot(u[0], u[1]) * Math.hypot(v[0], v[1])) || 1e-9);
    return Math.acos(Math.max(-1, Math.min(1, cos))) * 180 / Math.PI;
  }

  // What a stroke is. `pts` are screen points (CSS px). Answers one of
  //   {kind:'line', points:[a,b]}, {kind:'polyline', points, closed},
  //   {kind:'rectangle', corners:[4 pts]}, {kind:'circle', center, radius},
  //   {kind:'arc', start, through, end}, or {kind:'dot'} for a stroke too small to be a shape.
  function recognize(pts) {
    if (!pts || pts.length < 2) return { kind: 'dot' };
    const len = pathLength(pts);
    if (len < 12) return { kind: 'dot' };
    const first = pts[0], last = pts[pts.length - 1];
    const gap = dist(first, last);
    const closed = pts.length > 8 && gap < Math.max(18, len * 0.12);
    const tol = Math.max(5, Math.min(14, len * 0.025));
    const corners = simplify(pts, tol);

    if (closed) {
      const circle = fitCircle(pts);
      // A rectangle drawn with round corners can fit a circle loosely; the corners decide.
      const ring = corners.slice();
      if (ring.length > 2 && dist(ring[0], ring[ring.length - 1]) < Math.max(18, len * 0.12)) ring.pop();
      // Merge corners that are almost straight on (a wobble along a side).
      let changed = true;
      while (changed && ring.length > 3) {
        changed = false;
        for (let i = 0; i < ring.length; i++) {
          const a = ring[(i + ring.length - 1) % ring.length], b = ring[i], c = ring[(i + 1) % ring.length];
          if (turn(a, b, c) < 28) { ring.splice(i, 1); changed = true; break; }
        }
      }
      const sharp = ring.length >= 3 && ring.length <= 8 &&
        ring.every((b, i) => turn(ring[(i + ring.length - 1) % ring.length], b, ring[(i + 1) % ring.length]) > 45);
      if (circle && circle.error < 0.2 && !(sharp && ring.length <= 6)) {
        return { kind: 'circle', center: circle.center, radius: circle.radius };
      }
      if (ring.length === 4 && ring.every((b, i) => Math.abs(turn(ring[(i + 3) % 4], b, ring[(i + 1) % 4]) - 90) < 30)) {
        return { kind: 'rectangle', corners: ring };
      }
      if (ring.length >= 3) return { kind: 'polyline', points: ring, closed: true };
      if (circle) return { kind: 'circle', center: circle.center, radius: circle.radius };
    }

    if (corners.length === 2) return { kind: 'line', points: [first, last] };

    // A smooth bend with no corner is an arc.
    const mid = pts[Math.floor(pts.length / 2)];
    const c3 = circleThrough(first, mid, last);
    if (c3) {
      let worst = 0;
      for (const p of pts) worst = Math.max(worst, Math.abs(dist(p, c3.center) - c3.radius));
      const chord = dist(first, last);
      let sag = 0;
      for (const p of pts) {
        const d = Math.abs((last[0] - first[0]) * (first[1] - p[1]) - (first[0] - p[0]) * (last[1] - first[1])) / (chord || 1e-9);
        sag = Math.max(sag, d);
      }
      const bendsEvenly = corners.slice(1, -1).every((b, i) => turn(corners[i], b, corners[i + 2]) < 50);
      if (worst < Math.max(4, c3.radius * 0.1) && sag > chord * 0.12 && bendsEvenly) {
        return { kind: 'arc', start: first, through: mid, end: last };
      }
    }
    return { kind: 'polyline', points: corners, closed: false };
  }

  // A tidy step for rounding: 1, 2 or 5 times a power of ten, near `raw`.
  function niceStep(raw) {
    if (!(raw > 0) || !isFinite(raw)) return 1;
    const p = Math.pow(10, Math.floor(Math.log10(raw)));
    const m = raw / p;
    return (m < 1.5 ? 1 : m < 3.5 ? 2 : m < 7.5 ? 5 : 10) * p;
  }
  const roundTo = (v, step) => { const r = Math.round(v / step) * step; return +r.toFixed(6); };

  // ---------------------------------------------------------------- screen and sketch planes

  // The 3x3 matrix taking 4 source points to 4 destination points.
  function homography(src, dst) {
    const A = [], bv = [];
    for (let i = 0; i < 4; i++) {
      const [x, y] = src[i], [u, v] = dst[i];
      A.push([x, y, 1, 0, 0, 0, -u * x, -u * y]); bv.push(u);
      A.push([0, 0, 0, x, y, 1, -v * x, -v * y]); bv.push(v);
    }
    const n = 8;
    for (let c = 0; c < n; c++) {
      let piv = c;
      for (let r = c + 1; r < n; r++) if (Math.abs(A[r][c]) > Math.abs(A[piv][c])) piv = r;
      if (Math.abs(A[piv][c]) < 1e-12) return null;
      [A[c], A[piv]] = [A[piv], A[c]]; [bv[c], bv[piv]] = [bv[piv], bv[c]];
      for (let r = 0; r < n; r++) {
        if (r === c) continue;
        const f = A[r][c] / A[c][c];
        if (!f) continue;
        for (let k = c; k < n; k++) A[r][k] -= f * A[c][k];
        bv[r] -= f * bv[c];
      }
    }
    const h = bv.map((v, i) => v / A[i][i]);
    return [[h[0], h[1], h[2]], [h[3], h[4], h[5]], [h[6], h[7], 1]];
  }
  function invert3(m) {
    const [[a, b, c], [d, e, f], [g, h, i]] = m;
    const A = e * i - f * h, B = -(d * i - f * g), C = d * h - e * g;
    const det = a * A + b * B + c * C;
    if (Math.abs(det) < 1e-12) return null;
    return [[A / det, -(b * i - c * h) / det, (b * f - c * e) / det],
      [B / det, (a * i - c * g) / det, -(a * f - c * d) / det],
      [C / det, -(a * h - b * g) / det, (a * e - b * d) / det]];
  }
  function apply3(m, p) {
    const w = m[2][0] * p[0] + m[2][1] * p[1] + m[2][2];
    return [(m[0][0] * p[0] + m[0][1] * p[1] + m[0][2]) / w, (m[1][0] * p[0] + m[1][1] * p[1] + m[1][2]) / w];
  }

  // Turn a recognized stroke (screen px) into one modeler command in sketch units.
  // `toSketch` maps a screen point to the sketch; `step` is the rounding step in sketch units;
  // `known` are sketch points an end may snap to (the origin, earlier ends).
  function toCommand(shape, toSketch, step, known, snapDist) {
    const R = (v) => roundTo(v, step);
    const snap = (p) => {
      let best = null, bd = snapDist;
      for (const k of known) { const d = dist(p, k); if (d <= bd) { bd = d; best = k; } }
      return best ? best.slice() : [R(p[0]), R(p[1])];
    };
    const fmt = (v) => String(+v.toFixed(1));
    switch (shape.kind) {
      case 'line': {
        let [a, b] = shape.points.map(toSketch).map(snap);
        const ang = Math.atan2(b[1] - a[1], b[0] - a[0]) * 180 / Math.PI;
        const off = (x) => Math.abs(((x % 180) + 180) % 180);
        if (Math.min(off(ang), 180 - off(ang)) < 7) b = [b[0], a[1]];
        else if (Math.abs(off(ang) - 90) < 7) b = [a[0], b[1]];
        if (dist(a, b) < step / 2) return null;
        return { name: 'sketch.line', params: { points: [a, b], infer: true },
          ends: [a, b], label: 'Line ' + fmt(dist(a, b)) };
      }
      case 'polyline': {
        const pts = shape.points.map(toSketch).map(snap);
        const clean = pts.filter((p, i) => i === 0 || dist(p, pts[i - 1]) >= step / 2);
        if (shape.closed && clean.length > 2 && dist(clean[0], clean[clean.length - 1]) < step / 2) clean.pop();
        if (clean.length < 2) return null;
        return { name: 'sketch.line', params: { points: clean, closed: !!shape.closed && clean.length > 2, infer: true },
          ends: clean, label: (shape.closed ? 'Outline, ' : 'Lines, ') + (clean.length - (shape.closed ? 0 : 1)) + ' sides' };
      }
      case 'rectangle': {
        const c = shape.corners.map(toSketch);
        // Square to the sketch when the sides are near its axes; otherwise keep the drawn outline.
        const side = [c[1][0] - c[0][0], c[1][1] - c[0][1]];
        const ang = Math.abs(Math.atan2(side[1], side[0]) * 180 / Math.PI) % 90;
        if (Math.min(ang, 90 - ang) > 12) {
          const pts = c.map(snap);
          return { name: 'sketch.line', params: { points: pts, closed: true, infer: true }, ends: pts, label: 'Outline, 4 sides' };
        }
        const xs = c.map((p) => p[0]), ys = c.map((p) => p[1]);
        const p0 = snap([Math.min(...xs), Math.min(...ys)]), p1 = snap([Math.max(...xs), Math.max(...ys)]);
        if (Math.abs(p1[0] - p0[0]) < step || Math.abs(p1[1] - p0[1]) < step) return null;
        return { name: 'sketch.rectangle.two_point', params: { p0, p1 },
          ends: [p0, p1, [p0[0], p1[1]], [p1[0], p0[1]]],
          label: 'Rectangle ' + fmt(p1[0] - p0[0]) + ' × ' + fmt(p1[1] - p0[1]) };
      }
      case 'circle': {
        const center = snap(toSketch(shape.center));
        const edge = toSketch([shape.center[0] + shape.radius, shape.center[1]]);
        const edge2 = toSketch([shape.center[0], shape.center[1] + shape.radius]);
        const raw = (dist(toSketch(shape.center), edge) + dist(toSketch(shape.center), edge2)) / 2;
        const radius = Math.max(step, R(raw));
        return { name: 'sketch.circle.center', params: { center, radius }, ends: [center],
          label: 'Circle ⌀' + fmt(radius * 2) };
      }
      case 'arc': {
        const start = snap(toSketch(shape.start)), end = snap(toSketch(shape.end));
        const through = toSketch(shape.through).map(R);
        if (!circleThrough(start, through, end)) return null;
        return { name: 'sketch.arc.three_point', params: { start, end, through }, ends: [start, end], label: 'Arc' };
      }
      default: return null;
    }
  }

  const PenShapes = { recognize, simplify, fitCircle, circleThrough, niceStep, homography, invert3, apply3, toCommand, pathLength };
  if (typeof module !== 'undefined' && module.exports) { module.exports = PenShapes; return; }
  root.PenShapes = PenShapes;

  // ---------------------------------------------------------------- the page layer

  if (!root.location || !root.location.pathname.startsWith('/engine/')) return;
  if (root.__pfPen) return;

  const send = (m) => { try { root.PFNative && root.PFNative.postMessage(JSON.stringify(m)); } catch (e) {} };
  const sc = () => root.solidcraft;
  const ask = async (name, params) => { const s = sc(); if (!s) throw new Error('not ready'); return s.request(name, params || {}); };
  const run = async (name, params) => { const s = sc(); if (!s) throw new Error('not ready'); return s.execute(name, params || {}); };

  const settings = { enabled: true, scale: 1 };
  // What the modeler is doing, refreshed while the pen hovers or draws.
  const state = { at: 0, tool: null, dialog: null, viewport: null, covers: [], handles: [], scale: 1, busy: false };
  const ignore = new WeakSet(); // events this layer made itself (replays)

  function canvasEl() { return document.getElementById('solidcraft_canvas') || document.querySelector('canvas'); }
  function origin() { const c = canvasEl(); if (!c) return [0, 0]; const r = c.getBoundingClientRect(); return [r.left, r.top]; }
  const toPoints = (x, y) => { const o = origin(); return [(x - o[0]) / state.scale, (y - o[1]) / state.scale]; };
  const fromPoints = (p) => { const o = origin(); return [p[0] * state.scale + o[0], p[1] * state.scale + o[1]]; };

  // Rough rectangles of the modeler's panels inside the view, from where their controls sit.
  const GROUPS = { indent: 'b', fold: 'b', radio: 'b', row: 'b', eye: 'b', browser: 'b',
    sketch_palette: 'p', dialog: 'p', history: 'h', timeline: 'h', axis_view: 'c', nav: 'n' };
  function coverRects(handles) {
    const boxes = {};
    for (const h of handles || []) {
      const g = GROUPS[String(h.name).split(':')[0]];
      if (!g || !isFinite(h.x) || !isFinite(h.y)) continue;
      const b = boxes[g] || (boxes[g] = [h.x, h.y, h.x, h.y]);
      b[0] = Math.min(b[0], h.x); b[1] = Math.min(b[1], h.y); b[2] = Math.max(b[2], h.x); b[3] = Math.max(b[3], h.y);
    }
    const pad = { b: [40, 40], p: [70, 50], h: [40, 30], c: [40, 30], n: [30, 24] };
    return Object.keys(boxes).map((g) => { const b = boxes[g], [px, py] = pad[g]; return [b[0] - px, b[1] - py, b[2] + px, b[3] + py]; });
  }

  let refreshing = null;
  function refresh() {
    if (refreshing) return refreshing;
    refreshing = (async () => {
      try {
        const [ins, handles, prefs] = await Promise.all([ask('ui.inspect'), ask('ui.handles', { prefix: '' }), ask('ui.prefs')]);
        state.scale = prefs && +prefs.ui_scale > 0 ? +prefs.ui_scale : settings.scale;
        state.tool = ins && ins.tool || null;
        state.dialog = ins && ins.dialog || null;
        state.viewport = ins && ins.viewport || null;
        state.busy = !!(ins && (ins.home || ins.file_dialog_open || ins.sheet_page || (ins.render && ins.render.active)));
        state.handles = Array.isArray(handles) ? handles : [];
        state.covers = coverRects(state.handles);
        state.at = Date.now();
      } catch (e) { /* the modeler is busy; keep the last picture */ }
      refreshing = null;
    })();
    return refreshing;
  }

  // Whether a pen press at (x, y) CSS px is the pen's to draw with.
  function drawable(x, y) {
    if (!settings.enabled || !sc() || state.tool || state.dialog || state.busy || !state.viewport) return false;
    const [px, py] = toPoints(x, y);
    const v = state.viewport;
    if (px < v[0] + 4 || py < v[1] + 4 || px > v[2] - 4 || py > v[3] - 4) return false;
    if (state.covers.some((r) => px >= r[0] && py >= r[1] && px <= r[2] && py <= r[3])) return false;
    if (state.handles.some((h) => Math.abs(h.x - px) < 22 && Math.abs(h.y - py) < 18)) return false;
    return true;
  }

  // ---- ink
  let ink = null, inkCtx = null;
  function ensureInk() {
    if (ink && ink.isConnected) return;
    ink = document.createElement('canvas');
    ink.style.cssText = 'position:fixed;left:0;top:0;width:100vw;height:100vh;pointer-events:none;z-index:2147483000';
    (document.body || document.documentElement).appendChild(ink);
    inkCtx = ink.getContext('2d');
  }
  function sizeInk() {
    ensureInk();
    const dpr = root.devicePixelRatio || 1;
    const w = Math.round(root.innerWidth * dpr), h = Math.round(root.innerHeight * dpr);
    if (ink.width !== w || ink.height !== h) { ink.width = w; ink.height = h; }
    inkCtx.setTransform(dpr, 0, 0, dpr, 0, 0);
  }
  let labels = [];
  function paint(stroke) {
    sizeInk();
    inkCtx.clearRect(0, 0, root.innerWidth, root.innerHeight);
    if (stroke && stroke.length > 1) {
      inkCtx.lineCap = 'round'; inkCtx.lineJoin = 'round';
      inkCtx.strokeStyle = 'rgba(255,170,60,0.95)';
      for (let i = 1; i < stroke.length; i++) {
        inkCtx.lineWidth = 1.5 + 2.5 * (stroke[i][2] || 0.5);
        inkCtx.beginPath(); inkCtx.moveTo(stroke[i - 1][0], stroke[i - 1][1]); inkCtx.lineTo(stroke[i][0], stroke[i][1]); inkCtx.stroke();
      }
    }
    const now = Date.now();
    labels = labels.filter((l) => l.until > now);
    for (const l of labels) {
      inkCtx.font = '600 15px system-ui, sans-serif';
      const w = inkCtx.measureText(l.text).width + 16;
      inkCtx.fillStyle = 'rgba(20,24,32,0.88)';
      inkCtx.fillRect(l.x - w / 2, l.y - 34, w, 24);
      inkCtx.fillStyle = l.error ? '#ffb4a8' : '#ffd28a';
      inkCtx.textAlign = 'center'; inkCtx.textBaseline = 'middle';
      inkCtx.fillText(l.text, l.x, l.y - 22);
    }
    if (labels.length) setTimeout(() => paint(current ? current.points : null), 250);
  }
  function say(text, x, y, error) {
    labels.push({ text, x, y, until: Date.now() + 1800, error });
    paint(current ? current.points : null);
  }

  // ---- the modeler's side of a stroke

  // A screen-to-sketch map for the open sketch, or null when no sketch is open.
  async function sketchMap() {
    const S = 100;
    const src = [[0, 0], [S, 0], [0, S], [S, S]];
    let r;
    try { r = await ask('ui.sketchToScreen', { points: src }); } catch (e) { return null; }
    const pts = Array.isArray(r) ? r : r && (r.points || r.screen);
    if (!Array.isArray(pts) || pts.length !== 4 || pts.some((p) => !p || !isFinite(p[0]) || !isFinite(p[1]))) return null;
    const css = pts.map(fromPoints);
    const H = homography(src, css);
    const inv = H && invert3(H);
    if (!inv) return { edgeOn: true };
    // A plane seen nearly edge-on squeezes the sketch into a sliver: drawing on it can't be exact.
    const a = css[1], b = css[2], o = css[0];
    const area = Math.abs((a[0] - o[0]) * (b[1] - o[1]) - (a[1] - o[1]) * (b[0] - o[0]));
    const lens = dist(a, o) * dist(b, o);
    if (!(lens > 0) || area / lens < 0.12) return { edgeOn: true };
    const toSketch = (p) => apply3(inv, p);
    const perPx = (dist(toSketch([o[0], o[1]]), toSketch([o[0] + 1, o[1]])) + dist(toSketch([o[0], o[1]]), toSketch([o[0], o[1] + 1]))) / 2;
    return { toSketch, perPx };
  }

  // Start a sketch where the stroke began: on the face under it, or on the ground plane that
  // faces the view best.
  async function startSketch(x, y) {
    const dpr = root.devicePixelRatio || 1;
    const o = origin();
    let pick = null;
    try { pick = await ask('ui.pick', { pixels: [[(x - o[0]) * dpr, (y - o[1]) * dpr]], edges: false }); } catch (e) {}
    const hits = pick && (pick.hits || pick.results);
    const hit = Array.isArray(hits) ? hits.find((h) => h && h.point) : null;
    if (hit) {
      try { await run('sketch.create', { plane: { face: hit.point } }); return 'face'; } catch (e) {
        return { error: 'That face is curved. Draw on a flat face, or on empty space.' };
      }
    }
    let plane = 'XY';
    const cam = pick && pick.camera;
    if (cam && cam.eye && cam.target) {
      const d = [cam.eye[0] - cam.target[0], cam.eye[1] - cam.target[1], cam.eye[2] - cam.target[2]];
      const ax = Math.abs(d[0]), ay = Math.abs(d[1]), az = Math.abs(d[2]);
      plane = az >= ax && az >= ay ? 'XY' : ay >= ax ? 'XZ' : 'YZ';
    }
    try { await run('sketch.create', { plane }); return plane; } catch (e) { return { error: String(e && e.message || e) }; }
  }

  const ends = { key: null, points: [] }; // ends drawn in the open sketch, for snapping
  let working = Promise.resolve();

  async function commit(stroke) {
    const pts = stroke.map((p) => [p[0], p[1]]);
    const shape = recognize(pts);
    const at = pts[pts.length - 1];
    if (shape.kind === 'dot') return;
    let started = null;
    let map = await sketchMap();
    if (!map) {
      started = await startSketch(pts[0][0], pts[0][1]);
      if (started && started.error) { say(started.error, at[0], at[1], true); return; }
      map = await sketchMap();
    }
    if (!map || map.edgeOn) {
      say('Turn the view so the sketch faces you, then draw again', at[0], at[1], true);
      return;
    }
    const key = started ? Date.now() : ends.key;
    if (ends.key !== key || started) { ends.key = key; ends.points = []; }
    // Read the shape on the sketch's own plane, not the screen: a square seen at an angle is a
    // diamond on the screen and still a square on the part. The plane is scaled so one unit is
    // about one screen pixel, which the recognizer's tolerances expect.
    const k = map.perPx;
    const onPlane = pts.map((p) => { const q = map.toSketch(p); return [q[0] / k, q[1] / k]; });
    const planeShape = recognize(onPlane);
    const step = niceStep(k * 4);
    const known = [[0, 0]].concat(ends.points);
    const cmd = toCommand(planeShape.kind === 'dot' ? shape : planeShape,
      planeShape.kind === 'dot' ? map.toSketch : (q) => [q[0] * k, q[1] * k], step, known, k * 14);
    if (!cmd) { say('Too small to draw', at[0], at[1], true); return; }
    try {
      await run(cmd.name, cmd.params);
      ends.points.push(...cmd.ends);
      say(cmd.label, at[0], at[1], false);
      send({ t: 'pen', what: shape.kind, label: cmd.label, command: cmd.name, params: cmd.params, sketchStarted: !!started });
    } catch (e) {
      const msg = String(e && e.message || e);
      say("Couldn't draw that: " + msg.slice(0, 60), at[0], at[1], true);
      send({ t: 'pen', what: shape.kind, error: msg.slice(0, 300) });
    }
  }

  // ---------------------------------------------------------------- pen events

  // One pen contact this layer holds back from the modeler until it knows what it is.
  // phase: 'wait' (could still be a tap or a hold), 'draw' (a stroke), 'pass' (the modeler's).
  let current = null;
  let lastPen = 0;
  const blockedTouches = new Set();
  const MOVE = 7;      // CSS px a press may wander and still be a tap
  const HOLD = 600;    // ms a still press takes to become the modeler's hold (menu, Select Other)

  function copyEvent(e, type) {
    return {
      type: type || e.type, target: e.target, init: {
        bubbles: true, cancelable: true, composed: true, view: root,
        pointerId: e.pointerId, pointerType: e.pointerType, isPrimary: e.isPrimary,
        clientX: e.clientX, clientY: e.clientY, screenX: e.screenX, screenY: e.screenY,
        button: e.button, buttons: e.buttons, pressure: e.pressure, tangentialPressure: e.tangentialPressure,
        tiltX: e.tiltX, tiltY: e.tiltY, twist: e.twist, width: e.width, height: e.height,
        altKey: e.altKey, ctrlKey: e.ctrlKey, shiftKey: e.shiftKey, metaKey: e.metaKey,
      },
    };
  }
  function replay(saved) {
    for (const s of saved) {
      const ev = new PointerEvent(s.type, s.init);
      ignore.add(ev);
      (s.target && s.target.isConnected ? s.target : canvasEl() || root).dispatchEvent(ev);
    }
  }
  function handOver() {
    if (!current) return;
    current.phase = 'pass';
    clearTimeout(current.timer);
    replay(current.saved);
    current.saved = [];
  }
  function stop(e) { e.stopImmediatePropagation(); if (e.cancelable) e.preventDefault(); }

  function onPointer(e) {
    if (ignore.has(e)) return;
    if (e.pointerType === 'touch') {
      // A palm landing while the pen draws stays out of the view's navigation.
      if (current && current.phase !== 'pass') stop(e);
      return;
    }
    if (e.pointerType !== 'pen') return;
    lastPen = Date.now();
    if (e.type === 'pointermove' && !e.buttons && (!current || current.id !== e.pointerId)) {
      if (Date.now() - state.at > 400) refresh();
      return;
    }
    if (e.type === 'pointerover' || e.type === 'pointerenter') { if (Date.now() - state.at > 400) refresh(); return; }

    if (e.type === 'pointerdown') {
      if (current && current.id !== e.pointerId) return;
      // Only the tip: the side button, the eraser and a second pen are the modeler's.
      if (e.button !== 0 || (e.buttons & ~1)) return;
      if (!drawable(e.clientX, e.clientY)) { refresh(); return; }
      current = { id: e.pointerId, phase: 'wait', start: [e.clientX, e.clientY], t0: Date.now(),
        points: [[e.clientX, e.clientY, e.pressure]], saved: [copyEvent(e)] };
      current.timer = setTimeout(() => { if (current && current.phase === 'wait') handOver(); }, HOLD);
      refresh();
      stop(e);
      return;
    }
    if (!current || current.id !== e.pointerId) return;
    if (current.phase === 'pass') {
      if (e.type === 'pointerup' || e.type === 'pointercancel') current = null;
      return;
    }
    // Ours: 'wait' or 'draw'.
    if (e.type === 'pointermove') {
      const list = typeof e.getCoalescedEvents === 'function' ? e.getCoalescedEvents() : [];
      for (const c of (list.length ? list : [e])) current.points.push([c.clientX, c.clientY, c.pressure]);
      if (current.phase === 'wait') {
        current.saved.push(copyEvent(e));
        if (dist(current.start, [e.clientX, e.clientY]) > MOVE) {
          // A stroke, unless a modeler tool started meanwhile: then the stroke is the tool's.
          if (state.tool || state.dialog) { handOver(); return; }
          current.phase = 'draw';
          clearTimeout(current.timer);
          current.saved = [];
        }
      }
      if (current.phase === 'draw') paint(current.points);
      stop(e);
      return;
    }
    if (e.type === 'pointerup') {
      const c = current;
      clearTimeout(c.timer);
      if (c.phase === 'wait') {
        // A tap: the modeler's, exactly as the pen made it (it selects, or with two, picks the body).
        c.saved.push(copyEvent(e));
        current = { id: c.id, phase: 'pass' };
        stop(e);
        replay(c.saved);
        current = null;
        return;
      }
      stop(e);
      current = null;
      const stroke = c.points;
      working = working.then(() => commit(stroke)).catch((err) => send({ t: 'log', msg: 'pen: ' + (err && err.message || err) }))
        .then(() => { paint(null); refresh(); });
      return;
    }
    if (e.type === 'pointercancel' || e.type === 'lostpointercapture') {
      if (current.phase === 'draw' || current.phase === 'wait') { clearTimeout(current.timer); current = null; paint(null); }
      stop(e);
    }
  }

  // The pen's touch events (and a palm's) stay out of the modeler while the pen is drawing.
  function onTouch(e) {
    if (e.type === 'touchstart' && current && current.phase !== 'pass') {
      for (const t of e.changedTouches) blockedTouches.add(t.identifier);
    }
    if (!blockedTouches.size) return;
    const all = [...e.changedTouches].every((t) => blockedTouches.has(t.identifier));
    if (e.type === 'touchend' || e.type === 'touchcancel') for (const t of e.changedTouches) blockedTouches.delete(t.identifier);
    if (all) stop(e);
  }
  function onMouse(e) {
    // Compatibility mouse events for a pen press this layer holds.
    if (current && current.phase !== 'pass' && !ignore.has(e)) stop(e);
  }

  for (const t of ['pointerdown', 'pointermove', 'pointerup', 'pointercancel', 'pointerover', 'pointerenter', 'lostpointercapture']) {
    root.addEventListener(t, onPointer, { capture: true, passive: false });
  }
  for (const t of ['touchstart', 'touchmove', 'touchend', 'touchcancel']) root.addEventListener(t, onTouch, { capture: true, passive: false });
  for (const t of ['mousedown', 'mousemove', 'mouseup']) root.addEventListener(t, onMouse, { capture: true, passive: false });
  root.addEventListener('resize', () => { if (ink) paint(null); });

  root.__pfPen = {
    set(o) {
      if (o && typeof o.enabled === 'boolean') settings.enabled = o.enabled;
      if (o && o.scale > 0) { settings.scale = +o.scale; state.scale = +o.scale; }
      state.at = 0;
      return { enabled: settings.enabled, scale: state.scale };
    },
    state() { return { enabled: settings.enabled, tool: state.tool, dialog: state.dialog, scale: state.scale, covers: state.covers, viewport: state.viewport, phase: current && current.phase }; },
    refresh,
    drawable,
    idle() { return working; },
    // Draw a stroke of screen points as the pen would (used by tests and the coach).
    draw(points) { working = working.then(() => commit(points.map((p) => [p[0], p[1], 0.5]))).then(() => paint(null)); return working; },
  };
  // Keep the picture fresh so a first press already knows it: often while the pen is in use,
  // rarely otherwise.
  setInterval(() => {
    if (!sc() || document.hidden || !settings.enabled) return;
    const age = Date.now() - state.at;
    if (age > (Date.now() - lastPen < 30000 ? 2500 : 10000)) refresh();
  }, 1500);
})(typeof window !== 'undefined' ? window : globalThis);
