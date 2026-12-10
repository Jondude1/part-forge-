// Tests for the coach's ghost shapes and target names in assets/pf/guide.js.
// Run: node app/src/test/js/guide.test.js
'use strict';
const path = require('path');
const assert = require('assert');
const G = require(path.join(__dirname, '../../main/assets/pf/guide.js'));

let failed = 0, passed = 0;
function test(name, fn) {
  try { fn(); passed++; console.log('ok   ' + name); }
  catch (e) { failed++; console.log('FAIL ' + name + '\n     ' + (e && e.message)); }
}
const near = (a, b) => assert.ok(a.length === b.length && a.every((v, i) => Math.abs(v - b[i]) < 1e-9), JSON.stringify(a) + ' != ' + JSON.stringify(b));

test('sketch planes map to the world the way SolidCraft maps them', () => {
  near(G.onPlane('XY', 10, 5, 0), [10, 5, 0]);
  near(G.onPlane('XY', 10, 5, 20), [10, 5, 20]);
  near(G.onPlane('XZ', 10, 5, 0), [10, 0, -5]);
  near(G.onPlane('YZ', 10, 5, 0), [0, 10, 5]);
  near(G.onPlane(undefined, 1, 2), [1, 2, 0]);
});
test('a rectangle ghost is one shaded outline with four corners', () => {
  const b = G.build({ shape: 'rect', plane: 'XY', p0: [0, 0], p1: [40, 25], label: '40 x 25' });
  assert.strictEqual(b.loops.length, 1);
  assert.strictEqual(b.loops[0].length, 4);
  near(b.loops[0][2], [40, 25, 0]);
  assert.strictEqual(b.fills.length, 1);
  assert.strictEqual(b.label, '40 x 25');
});
test('a circle ghost on a raised face sits at that height', () => {
  const b = G.build({ shape: 'circle', plane: 'XY', center: [20, 10], radius: 5, offset: 12 });
  assert.strictEqual(b.loops[0].length, G.SEGMENTS);
  assert.ok(b.loops[0].every((p) => Math.abs(p[2] - 12) < 1e-9 && Math.abs(Math.hypot(p[0] - 20, p[1] - 10) - 5) < 1e-9));
});
test('a box ghost has a top, a bottom, four sides and four upright edges', () => {
  const b = G.build({ shape: 'box', from: [0, 0, 0], size: [40, 25, 10] });
  assert.strictEqual(b.loops.length, 2);
  assert.strictEqual(b.lines.length, 4);
  assert.strictEqual(b.fills.length, 6);
  near(b.loops[1][2], [40, 25, 10]);
});
test('a cylinder ghost stands on its axis', () => {
  const z = G.build({ shape: 'cylinder', center: [0, 0, 0], radius: 3, height: 8 });
  assert.ok(z.loops[1].every((p) => Math.abs(p[2] - 8) < 1e-9));
  const x = G.build({ shape: 'cylinder', center: [0, 0, 0], radius: 3, height: 8, axis: 'x' });
  assert.ok(x.loops[1].every((p) => Math.abs(p[0] - 8) < 1e-9));
});
test('lines take world points or sketch points', () => {
  near(G.build({ shape: 'line', points: [[0, 0, 0], [5, 5, 5]] }).lines[0][1], [5, 5, 5]);
  near(G.build({ shape: 'line', plane: 'YZ', points: [[0, 0], [5, 6]] }).lines[0][1], [0, 5, 6]);
  assert.strictEqual(G.build({ shape: 'line', points: [[0, 0], [1, 1], [2, 0]], closed: true }).loops.length, 1);
});
test('an arrow keeps its tip for the arrowhead', () => {
  const b = G.build({ shape: 'arrow', from: [0, 0, 10], to: [0, 0, 20] });
  near(b.arrows[0][1], [0, 0, 20]);
});
test('bad ghosts say what is missing instead of drawing junk', () => {
  assert.ok(G.build({ shape: 'rect', p0: [0, 0] }).error.includes('p1'));
  assert.ok(G.build({ shape: 'circle', center: [0, 0], radius: -1 }).error);
  assert.ok(G.build({ shape: 'blob' }).error.includes('unknown'));
  assert.ok(G.build(null).error);
});
const handles = [
  { name: 'toolbar:solid.extrude', x: 300, y: 80 }, { name: 'button:solid.extrude', x: 300, y: 80 },
  { name: 'family:Rectangle', x: 120, y: 80 }, { name: 'sketch_palette:finish', x: 900, y: 200 },
  { name: 'dialog:Distance', x: 1180, y: 548 }, { name: 'dialog:button::OK', x: 975, y: 656 },
  { name: 'dialog:ok', x: 1200, y: 760 }, { name: 'dialog:apply', x: 1120, y: 760 }, { name: 'dialog:button::Invert', x: 1040, y: 440 },
  { name: 'tab:SOLID', x: 200, y: 40 }, { name: 'axis_view:z', x: 1200, y: 100 },
  { name: 'ribbon:constraint:sketch.constraint.coincident', x: 400, y: 80 }, { name: 'row:Sketch1', x: 50, y: 300 },
];
test('targets find SolidCraft buttons, fields and tabs', () => {
  assert.strictEqual(G.resolve('cmd:solid.extrude', handles).name, 'toolbar:solid.extrude');
  assert.strictEqual(G.resolve('cmd:sketch.rectangle.two_point', handles).name, 'family:Rectangle');
  assert.strictEqual(G.resolve('cmd:sketch.finish', handles).name, 'sketch_palette:finish');
  assert.strictEqual(G.resolve('cmd:sketch.constraint.coincident', handles).name, 'ribbon:constraint:sketch.constraint.coincident');
  assert.strictEqual(G.resolve('field:Distance', handles).name, 'dialog:Distance');
  assert.strictEqual(G.resolve('button:Done', handles).name, 'dialog:ok');
  assert.strictEqual(G.resolve('button:OK', handles).name, 'dialog:ok');
  assert.strictEqual(G.resolve('button:Apply', handles).name, 'dialog:apply');
  assert.strictEqual(G.resolve('button:Invert', handles).name, 'dialog:button::Invert');
  assert.strictEqual(G.resolve('tab:solid', handles).name, 'tab:SOLID');
  assert.strictEqual(G.resolve('view:z', handles).name, 'axis_view:z');
  assert.strictEqual(G.resolve('browser:Sketch1', handles).name, 'row:Sketch1');
  assert.strictEqual(G.resolve('handle:tab:SOLID', handles).name, 'tab:SOLID');
});
test('a target that is not on screen resolves to nothing', () => {
  assert.strictEqual(G.resolve('cmd:solid.loft', handles), null);
  assert.strictEqual(G.resolve('field:Radius', handles), null);
});

console.log(`\n${passed} passed, ${failed} failed`);
process.exit(failed ? 1 : 0);
