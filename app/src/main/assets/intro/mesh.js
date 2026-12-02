// The beerfly's body, made here (free, no outside model). ONE source for every place the mug appears:
// - run with node (node app/src/main/assets/intro/mesh.js): saves plain number files in assets/mesh/ for the game (Mesh.kt)
// - loaded in a page (the opening, the preview): builds the same mug in the page as window.BEERFLY_MESH
// Every vertex: x y z, normal x y z, and one extra number e:
//  glass: 1 = the outside (where it sweats), 0.6 = the handle, 0.2 = the underside, 0 = the inside and the rim's inner edge
//  beer and foam: how much it follows the slosh (0 = still, 1 = the surface)
//  wings: how far out from the hinge (0 = hinge, 1 = the wing's edge)
// A mug 1 unit tall (drawn about 17 cm). Forward is -z, up is +y, the handle trails behind (+z), wings out of the sides.
'use strict';
(function () {
const NODE = typeof window === 'undefined';
const fs = NODE ? require('fs') : null, path = NODE ? require('path') : null;
const OUT = NODE ? path.join(__dirname, '..', 'mesh') : '';
const PI = Math.PI, TAU = 2 * PI;
const RIM_R = 0.40, WALL = 0.04, INNER_FLOOR = -0.36, LEVEL = 0.27;

class B {
  constructor() { this.f = []; }
  v(p, n, e) { this.f.push(p[0], p[1], p[2], n[0], n[1], n[2], e); }
  tri(a, b, c, na, nb, nc, ea, eb, ec) {
    const u = sub(b, a), w = sub(c, a), cr = cross(u, w), n = add(add(na, nb), nc);
    if (dot(cr, n) >= 0) { this.v(a, na, ea); this.v(b, nb, eb); this.v(c, nc, ec); } else { this.v(a, na, ea); this.v(c, nc, ec); this.v(b, nb, eb); }
  }
  quad(a, b, c, d, na, nb, nc, nd, ea = 0, eb = 0, ec = 0, ed = 0) { this.tri(a, b, c, na, nb, nc, ea, eb, ec); this.tri(a, c, d, na, nc, nd, ea, ec, ed); }
  // a grid of points P[i][j] with normals N[i][j] and extras E[i][j]; wraps in i when wrapI
  grid(P, N, E, wrapI) {
    const I = P.length, J = P[0].length;
    for (let i = 0; i < (wrapI ? I : I - 1); i++) { const i2 = (i + 1) % I;
      for (let j = 0; j < J - 1; j++) this.quad(P[i][j], P[i2][j], P[i2][j + 1], P[i][j + 1], N[i][j], N[i2][j], N[i2][j + 1], N[i][j + 1], E[i][j], E[i2][j], E[i2][j + 1], E[i][j + 1]);
    }
  }
  save(name) { const a = new Float32Array(this.f); if (NODE) { fs.writeFileSync(path.join(OUT, name + '.bin'), Buffer.from(a.buffer)); console.log(name, a.length / 7, 'vertices'); } return a; }
}
const sub = (a, b) => [a[0] - b[0], a[1] - b[1], a[2] - b[2]], add = (a, b) => [a[0] + b[0], a[1] + b[1], a[2] + b[2]];
const dot = (a, b) => a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
const cross = (a, b) => [a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]];
const len = a => Math.hypot(a[0], a[1], a[2]);
const nrm = a => { const l = Math.max(len(a), 1e-9); return [a[0] / l, a[1] / l, a[2] / l]; };
const sm = x => x <= 0 ? 0 : x >= 1 ? 1 : x * x * (3 - 2 * x);

// ---------------------------------------------------------------- the glass: a classic dimpled mug
// outer radius (without the dimples): a foot ring at the bottom, then a body that widens a little up to the rim
function rBody(y) { return 0.356 + 0.046 * Math.pow(Math.max(0, (y + 0.40) / 0.90), 0.85); }
function rOut(y) { if (y < -0.40) { const x = (y + 0.50) / 0.10; return rBody(-0.40) + 0.030 * Math.pow(Math.sin(PI * Math.min(1, x * 0.92 + 0.04)), 2); } return rBody(y); }
const rIn = y => rBody(Math.max(y, -0.40)) - WALL;
// the dimples ("thumbprints"): 12 around, 4 rows, set like a honeycomb, each a shallow hollow with a rounded edge
const NDIM = 12, RREF = 0.375, W = TAU * RREF / NDIM, DY = W * 0.866, DEPTH = 0.021;
const ROWS = [-1.5, -0.5, 0.5, 1.5].map(k => 0.0 + k * DY);
function dimple(a, y) {  // a = angle, y = height -> how deep (0..1)
  const u = a * RREF; let best = 9;
  ROWS.forEach((yc, j) => {
    const off = (j % 2) * W / 2; const k = Math.round((u - off) / W);
    for (let d = -1; d <= 1; d++) {
      let du = u - ((k + d) * W + off); du -= Math.round(du / (TAU * RREF)) * TAU * RREF;
      const dv = y - yc;
      const hd = Math.max(Math.abs(du), Math.abs(0.5 * du + 0.866 * dv), Math.abs(-0.5 * du + 0.866 * dv)) / (W / 2);
      best = Math.min(best, hd);
    }
  });
  if (best >= 1) return 0;
  const x = best; return Math.pow(1 - x * x, 0.7) * sm((1 - x) / 0.12);   // a rounded ridge between them
}
function glass() {
  // the profile, bottom-centre round to the top and back down inside: [r, y, e, dimpled]
  const prof = [];
  for (let k = 0; k <= 6; k++) { const r = 0.335 * k / 6; prof.push([r, -0.488 - 0.010 * (1 - Math.pow(r / 0.335, 2)) * -1 * -1 + 0.0, 0.2, 0]); }  // a slight hollow under the base
  prof.forEach(p => { p[1] = -0.500 + 0.012 * (1 - Math.pow(p[0] / 0.335, 2)); });
  for (let k = 1; k <= 4; k++) { const t = k / 4 * PI / 2; prof.push([0.335 + 0.022 * Math.sin(t), -0.5 + 0.022 * (1 - Math.cos(t)), 0.2 + 0.8 * k / 4, 0]); }
  for (let y = -0.474; y < 0.488; y += 0.018) prof.push([rOut(y), y, 1, 1]);
  const rr = 0.018, cy = 0.5 - rr, cO = RIM_R - rr;          // the rounded rim, a fat lip
  for (let k = 0; k <= 8; k++) { const t = k / 8 * PI; prof.push([cO + rr * Math.cos(t) + (k > 4 ? -(WALL - 2 * rr) * (k - 4) / 4 : 0), cy + rr * Math.sin(t), k < 5 ? 1 : 0, 0]); }
  for (let y = 0.47; y > INNER_FLOOR + 0.03; y -= 0.05) prof.push([rIn(y), y, 0, 0]);
  for (let k = 0; k <= 4; k++) { const t = k / 4 * PI / 2, R = 0.03; prof.push([rIn(INNER_FLOOR + R) - R + R * Math.cos(t), INNER_FLOOR + R - R * Math.sin(t), 0, 0]); }
  for (let k = 5; k >= 0; k--) prof.push([(rIn(INNER_FLOOR) - 0.03) * k / 6, INNER_FLOOR, 0, 0]);
  const NA = NDIM * 7, P = [], N = [], E = [];
  for (let i = 0; i < NA; i++) {
    const a = i / NA * TAU, c = Math.cos(a), s = Math.sin(a); P.push([]); E.push([]);
    for (const [r, y, e, dim] of prof) {
      const rr2 = dim ? r - DEPTH * dimple(a, y) : r;
      P[i].push([rr2 * c, y, rr2 * s]); E[i].push(e);
    }
  }
  const J = prof.length;
  for (let i = 0; i < NA; i++) { N.push([]);
    for (let j = 0; j < J; j++) {
      const ta = sub(P[(i + 1) % NA][j], P[(i + NA - 1) % NA][j]);
      const tk = sub(P[i][Math.min(J - 1, j + 1)], P[i][Math.max(0, j - 1)]);
      let n = cross(tk, ta);
      if (len(n) < 1e-7) n = [0, prof[j][1] < -0.45 ? -1 : 1, 0];
      N[i].push(nrm(n));
    }
  }
  const b = new B(); b.grid(P, N, E, true);
  handle(b);
  return b;
}
// the handle: a flattened glass loop behind the mug, with a thumb rest on top
function handle(b) {
  const C = [[0.33, 0.335], [0.47, 0.37], [0.60, 0.31], [0.665, 0.12], [0.655, -0.08], [0.60, -0.21], [0.47, -0.285], [0.33, -0.29]];
  function cr(t) { // Catmull-Rom through C
    const n = C.length - 1, x = Math.min(n - 1e-6, Math.max(0, t * n)), k = Math.floor(x), f = x - k;
    const p0 = C[Math.max(0, k - 1)], p1 = C[k], p2 = C[k + 1], p3 = C[Math.min(n, k + 2)];
    const q = i => 0.5 * ((2 * p1[i]) + (-p0[i] + p2[i]) * f + (2 * p0[i] - 5 * p1[i] + 4 * p2[i] - p3[i]) * f * f + (-p0[i] + 3 * p1[i] - 3 * p2[i] + p3[i]) * f * f * f);
    return [q(0), q(1)];
  }
  const ST = 44, SD = 18, P = [], E = [], Cn = [];
  for (let i = 0; i <= ST; i++) {
    const t = i / ST, c = cr(t), c2 = cr(Math.min(1, t + 0.01)), c1 = cr(Math.max(0, t - 0.01));
    const tg = nrm([0, c2[1] - c1[1], c2[0] - c1[0]]);            // along the path (x, y, z)
    const out = nrm([0, tg[2], -tg[1]]);                            // in the y-z plane, away from the loop's inside
    const thumb = 0.022 * Math.exp(-Math.pow((t - 0.12) / 0.06, 2));
    const centre = [0, c[1], c[0]];
    const wx = 0.052 * (1 - 0.15 * Math.sin(PI * t)), wy = 0.036 + thumb * 0.6;
    P.push([]); E.push([]); Cn.push(centre);
    for (let k = 0; k <= SD; k++) {
      const ph = k / SD * TAU, cc = Math.cos(ph), ss = Math.sin(ph);
      const sx = Math.sign(cc) * Math.pow(Math.abs(cc), 0.75), sy = Math.sign(ss) * Math.pow(Math.abs(ss), 0.75);
      const lift = ss > 0 ? thumb * ss : 0;
      P[i].push([sx * wx, centre[1] + out[1] * (sy * wy + lift), centre[2] + out[2] * (sy * wy + lift)]); E[i].push(0.6);
    }
  }
  const N = [];
  for (let i = 0; i <= ST; i++) { N.push([]);
    for (let k = 0; k <= SD; k++) {
      const ta = sub(P[i][(k + 1) % SD], P[i][(k + SD - 1) % SD]), tl = sub(P[Math.min(ST, i + 1)][k], P[Math.max(0, i - 1)][k]);
      let n = nrm(cross(ta, tl)); if (dot(n, sub(P[i][k], Cn[i])) < 0) n = n.map(v => -v);
      N[i].push(n);
    }
  }
  // grid over (path, around) — not wrapping in the path direction
  const PT = P[0].map((_, k) => P.map(r => r[k])), NT = N[0].map((_, k) => N.map(r => r[k])), ET = E[0].map((_, k) => E.map(r => r[k]));
  b.grid(PT, NT, ET, false);
}

// ---------------------------------------------------------------- the beer: its side, its bottom and its surface
function beer() {
  const b = new B(), NA = 48, up = [0, 1, 0], dn = [0, -1, 0];
  const r = y => rIn(y) - 0.004, y0 = INNER_FLOOR + 0.003, rows = 6;
  for (let i = 0; i < NA; i++) {
    const a0 = i / NA * TAU, a1 = (i + 1) / NA * TAU, c0 = Math.cos(a0), s0 = Math.sin(a0), c1 = Math.cos(a1), s1 = Math.sin(a1);
    for (let k = 0; k < rows; k++) {
      const ya = y0 + (LEVEL - y0) * k / rows, yb = y0 + (LEVEL - y0) * (k + 1) / rows, ea = k / rows, eb = (k + 1) / rows;
      const fa = Math.pow(ea, 3), fb = Math.pow(eb, 3);   // only the top moves much
      b.quad([r(ya) * c0, ya, r(ya) * s0], [r(ya) * c1, ya, r(ya) * s1], [r(yb) * c1, yb, r(yb) * s1], [r(yb) * c0, yb, r(yb) * s0],
        [c0, 0, s0], [c1, 0, s1], [c1, 0, s1], [c0, 0, s0], fa, fa, fb, fb);
    }
    const rl = r(LEVEL), rb = r(y0);
    b.tri([0, LEVEL, 0], [rl * c0, LEVEL, rl * s0], [rl * c1, LEVEL, rl * s1], up, up, up, 1, 1, 1);
    b.tri([0, y0, 0], [rb * c0, y0, rb * s0], [rb * c1, y0, rb * s1], dn, dn, dn, 0, 0, 0);
  }
  return b;
}

// ---------------------------------------------------------------- the foam head: lumpy, over the rim, spilling a little
function foam() {
  const b = new B(), NA = 56, rings = 10, rOutF = RIM_R + 0.03;
  const lump = (r, a) => 0.022 * Math.sin(5 * a + 1.3) * Math.sin(r * 17) + 0.014 * Math.sin(9 * a + r * 23) + 0.01 * Math.cos(13 * a) + 0.006 * Math.sin(21 * a + r * 40);
  const top = (j, a) => { const r = rOutF * j / rings, dome = 0.065 * (1 - (r / rOutF) ** 2); return [r * Math.cos(a), 0.535 + dome + lump(r, a) * (j / rings), r * Math.sin(a)]; };
  const nn = q => nrm([q[0] * 0.9, 1, q[2] * 0.9]);
  const rInF = rIn(0.49) - 0.006;
  for (let i = 0; i < NA; i++) {
    const a0 = i / NA * TAU, a1 = (i + 1) / NA * TAU, c0 = Math.cos(a0), s0 = Math.sin(a0), c1 = Math.cos(a1), s1 = Math.sin(a1);
    for (let j = 0; j < rings; j++) { const q0 = top(j, a0), q1 = top(j, a1), q2 = top(j + 1, a1), q3 = top(j + 1, a0); b.quad(q0, q1, q2, q3, nn(q0), nn(q1), nn(q2), nn(q3), 0.5, 0.5, 0.5, 0.5); }
    const e0 = top(rings, a0), e1 = top(rings, a1);
    const sp0 = 0.47 - 0.03 * Math.max(0, Math.sin(3 * a0 + 1)) ** 4, sp1 = 0.47 - 0.03 * Math.max(0, Math.sin(3 * a1 + 1)) ** 4;   // a few spills a bit lower
    const lip0 = [rOutF * c0, sp0, rOutF * s0], lip1 = [rOutF * c1, sp1, rOutF * s1];
    b.quad(e0, e1, lip1, lip0, nrm([c0, 0.4, s0]), nrm([c1, 0.4, s1]), nrm([c1, -0.2, s1]), nrm([c0, -0.2, s0]), 0.5, 0.5, 0.3, 0.3);
    const in0 = [rInF * c0, LEVEL + 0.01, rInF * s0], in1 = [rInF * c1, LEVEL + 0.01, rInF * s1], tip0 = [rInF * c0, 0.49, rInF * s0], tip1 = [rInF * c1, 0.49, rInF * s1];
    b.quad(tip0, tip1, in1, in0, [c0, 0, s0], [c1, 0, s1], [c1, 0, s1], [c0, 0, s0], 0.5, 0.5, 1, 1);
  }
  return b;
}

// ---------------------------------------------------------------- the ten wings (same shapes as before; the table is in Mesh.kt)
const WINGS = [[1.00, 36, -18, 0.66, 26, 48], [1.10, 34, -25, 0.90, 30, 40], [1.15, 14, -10, 1.00, 12, 14], [0.75, 16, -12, 0.50, 14, 22], [1.05, 15, -8, 0.60, 16, 20],
  [1.00, 22, -35, 0.35, 18, 30], [1.00, 10, 5, 0.0, 10, 40], [1.10, 12, 25, 0.50, 14, 60], [1.20, 8, -6, 1.15, 8, 12], [0.55, 12, 20, 0.40, 10, 40]];
function wing(t) {
  const [fore, foreS, foreAt, hind, hindS, hindAt] = WINGS[t], b = new B(), n = 48, rings = 4, up = [0, 1, 0];
  const g = (x, s) => Math.exp(-(x / s) * (x / s)), reach = phi => Math.max(fore * g(phi - foreAt, foreS), hind * g(phi - hindAt, hindS)) * 0.95 + 0.06;
  for (let i = 0; i < n; i++) {
    const f0 = -85 + 170 * i / n, f1 = -85 + 170 * (i + 1) / n, r0 = reach(f0), r1 = reach(f1), d0 = f0 * PI / 180, d1 = f1 * PI / 180;
    for (let k = 0; k < rings; k++) { const a = k / rings, bb = (k + 1) / rings, pt = (r, d, t2) => [r * t2 * Math.cos(d), 0, r * t2 * Math.sin(d)];
      b.quad(pt(r0, d0, a), pt(r1, d1, a), pt(r1, d1, bb), pt(r0, d0, bb), up, up, up, up, a, a, bb, bb); }
  }
  return b;
}

if (NODE) {
  fs.mkdirSync(OUT, { recursive: true });
  glass().save('glass'); beer().save('beer'); foam().save('foam');
  for (let t = 0; t < 10; t++) wing(t).save('wing' + t);
} else {
  window.BEERFLY_MESH = { glass: glass().save(), beer: beer().save(), foam: foam().save(), wing: t => wing(t).save() };
}
})();
