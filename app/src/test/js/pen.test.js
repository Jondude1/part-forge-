// Tests for the S Pen shape recognizer in assets/pf/pen.js. Run: node app/src/test/js/pen.test.js
'use strict';
const path = require('path');
const assert = require('assert');
const P = require(path.join(__dirname, '../../main/assets/pf/pen.js'));

let failed = 0, passed = 0;
function test(name, fn) {
  try { fn(); passed++; console.log('ok   ' + name); }
  catch (e) { failed++; console.log('FAIL ' + name + '\n     ' + (e && e.message)); }
}
// A little hand wobble, the same every run.
let seed = 7;
const rnd = () => { seed = (seed * 16807) % 2147483647; return seed / 2147483647 - 0.5; };
const wobble = (pts, w) => pts.map(([x, y]) => [x + rnd() * w, y + rnd() * w]);
function seg(a, b, n) { const out = []; for (let i = 0; i <= n; i++) out.push([a[0] + (b[0] - a[0]) * i / n, a[1] + (b[1] - a[1]) * i / n]); return out; }
function path_(corners, n) { let out = []; for (let i = 1; i < corners.length; i++) out = out.concat(seg(corners[i - 1], corners[i], n).slice(i > 1 ? 1 : 0)); return out; }
function ring(cx, cy, r, from, to, n) { const out = []; for (let i = 0; i <= n; i++) { const a = from + (to - from) * i / n; out.push([cx + r * Math.cos(a), cy + r * Math.sin(a)]); } return out; }

test('a straight stroke is a line', () => {
  const s = P.recognize(wobble(seg([100, 100], [400, 130], 40), 3));
  assert.strictEqual(s.kind, 'line');
});
test('a tiny stroke is a dot, not a shape', () => {
  assert.strictEqual(P.recognize([[10, 10], [13, 12], [15, 11]]).kind, 'dot');
});
test('a closed four-cornered stroke is a rectangle', () => {
  const s = P.recognize(wobble(path_([[100, 100], [400, 100], [400, 300], [100, 300], [104, 106]], 30), 4));
  assert.strictEqual(s.kind, 'rectangle', JSON.stringify(s));
});
test('a round closed stroke is a circle with the right size', () => {
  const s = P.recognize(wobble(ring(300, 300, 120, 0, Math.PI * 2 * 0.97, 90), 5));
  assert.strictEqual(s.kind, 'circle');
  assert.ok(Math.abs(s.radius - 120) < 8, 'radius ' + s.radius);
  assert.ok(Math.abs(s.center[0] - 300) < 8 && Math.abs(s.center[1] - 300) < 8);
});
test('a bend with no corner is an arc', () => {
  const s = P.recognize(wobble(ring(300, 300, 150, Math.PI, Math.PI * 1.6, 60), 2));
  assert.strictEqual(s.kind, 'arc', JSON.stringify(s.kind));
});
test('an open stroke with corners is a chain of lines', () => {
  const s = P.recognize(wobble(path_([[100, 300], [200, 100], [300, 300], [400, 100]], 25), 2));
  assert.strictEqual(s.kind, 'polyline');
  assert.strictEqual(s.points.length, 4);
  assert.strictEqual(s.closed, false);
});
test('a closed triangle stays an outline', () => {
  const s = P.recognize(wobble(path_([[100, 300], [250, 80], [400, 300], [102, 298]], 30), 2));
  assert.strictEqual(s.kind, 'polyline');
  assert.strictEqual(s.closed, true);
  assert.strictEqual(s.points.length, 3);
});
test('a homography maps the 4 points and inverts', () => {
  const src = [[0, 0], [100, 0], [0, 100], [100, 100]];
  const dst = [[50, 400], [250, 380], [80, 200], [290, 170]];
  const H = P.homography(src, dst), inv = P.invert3(H);
  for (let i = 0; i < 4; i++) {
    const a = P.apply3(H, src[i]); assert.ok(Math.hypot(a[0] - dst[i][0], a[1] - dst[i][1]) < 1e-6);
    const b = P.apply3(inv, dst[i]); assert.ok(Math.hypot(b[0] - src[i][0], b[1] - src[i][1]) < 1e-6);
  }
});
test('steps are 1, 2 or 5 times a power of ten', () => {
  assert.strictEqual(P.niceStep(0.9), 1); assert.strictEqual(P.niceStep(2.4), 2); assert.strictEqual(P.niceStep(4), 5);
  assert.strictEqual(P.niceStep(0.03), 0.02); assert.strictEqual(P.niceStep(9), 10);
});
// Screen px to sketch mm with y up, 0.5 mm per px, origin at (100, 500).
const toSketch = ([x, y]) => [(x - 100) * 0.5, (500 - y) * 0.5];
test('a nearly flat line becomes exactly horizontal and rounds to the step', () => {
  const c = P.toCommand({ kind: 'line', points: [[120, 400], [319, 405]] }, toSketch, 1, [[0, 0]], 3);
  assert.strictEqual(c.name, 'sketch.line');
  const [a, b] = c.params.points;
  assert.strictEqual(a[1], b[1]);
  assert.deepStrictEqual(a, [10, 50]);
});
test('a line end near the origin snaps onto it', () => {
  const c = P.toCommand({ kind: 'line', points: [[102, 497], [300, 300]] }, toSketch, 1, [[0, 0]], 3);
  assert.deepStrictEqual(c.params.points[0], [0, 0]);
});
test('a square-on rectangle becomes a two-point rectangle in sketch units', () => {
  const c = P.toCommand({ kind: 'rectangle', corners: [[100, 500], [181, 500], [181, 449], [100, 449]] }, toSketch, 1, [[0, 0]], 3);
  assert.strictEqual(c.name, 'sketch.rectangle.two_point');
  assert.deepStrictEqual(c.params.p0, [0, 0]);
  assert.deepStrictEqual(c.params.p1, [41, 26]);
  assert.ok(/41 × 26/.test(c.label));
});
test('a tilted rectangle keeps its outline as four lines', () => {
  const c = P.toCommand({ kind: 'rectangle', corners: [[200, 400], [300, 350], [350, 450], [250, 500]] }, toSketch, 1, [], 3);
  assert.strictEqual(c.name, 'sketch.line');
  assert.strictEqual(c.params.closed, true);
});
test('a circle keeps its center and a rounded radius', () => {
  const c = P.toCommand({ kind: 'circle', center: [300, 300], radius: 41 }, toSketch, 1, [], 3);
  assert.strictEqual(c.name, 'sketch.circle.center');
  assert.deepStrictEqual(c.params.center, [100, 100]);
  assert.strictEqual(c.params.radius, 21);
});
test('an arc gives start, end and a point on it', () => {
  const c = P.toCommand({ kind: 'arc', start: [100, 300], through: [200, 220], end: [300, 300] }, toSketch, 1, [], 3);
  assert.strictEqual(c.name, 'sketch.arc.three_point');
  assert.deepStrictEqual(c.params.start, [0, 100]);
  assert.deepStrictEqual(c.params.end, [100, 100]);
});
console.log(`${passed} passed, ${failed} failed`);
process.exit(failed ? 1 : 0);
