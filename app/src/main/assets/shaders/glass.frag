// glass: thick, dimpled, bends the real room seen through it, reflects the room, catches the room's main light,
// and sweats: a cold mist, beads of water, and now and then a drop that runs down and leaves a clear streak.
// Output is "premultiplied" (drawn with ONE, ONE_MINUS_SRC_ALPHA): what shows through it is added, and alpha
// says how much of what is behind (the beer) it covers.
uniform float uCold;   // 0..1 how much this mug sweats
uniform float uPx;     // how many screen pixels one mug-height is, 1 m away (so beads too small to see melt into the mist)

// one layer of beads: n cells around the mug, cells about as tall as wide
void beads(HP float a01, HP float y, HP float n, HP float seed, float keep, inout vec2 dn, inout float m, inout float clr){
  HP float cy = 2.4 / n;
  float w = smoothstep(1.2, 3.5, cy * 0.5 * uPx / max(vDepth, 0.05));   // a bead's size on screen, in pixels
  if (w < 0.02) return;
  HP vec2 g = vec2(a01 * n, y / cy);
  HP vec2 id = floor(g); HP vec2 f = fract(g) - 0.5;
  HP float h = h21(id + seed);
  if (h > keep) return;
  vec2 o = (vec2(h21(id + seed + 3.1), h21(id + seed + 7.7)) - 0.5) * 0.3;
  float r = mix(0.14, 0.34, pow(h21(id + seed + 11.3), 2.0));
  vec2 d = (vec2(f) - o); d.y *= 0.85;
  float L = length(d) / r;
  clr = min(clr, mix(1.0, smoothstep(1.0, 1.8, L), w));
  if (L < 1.0) { m = max(m, smoothstep(1.0, 0.8, L) * w); dn = d / r; }
}
float vnoise(HP vec2 p){ HP vec2 i = floor(p); vec2 f = fract(p); f = f * f * (3.0 - 2.0 * f);
  return mix(mix(h21(i), h21(i + vec2(1.0, 0.0)), f.x), mix(h21(i + vec2(0.0, 1.0)), h21(i + vec2(1.0, 1.0)), f.x), f.y); }

void main(){
  vec2 ndc = vClip.xy / vClip.w;
  vec3 N = normalize(vN); vec3 V = normalize(vToEye);
  if (dot(N, V) < 0.0) N = -N;
  float vis = seen(camUv(ndc)) * uFade;
  HP float y = vLocal.y;
  float e = vExtra;
  float isOut = step(0.9, e), isHandle = step(0.5, e) * (1.0 - isOut);
  float solid = max(smoothstep(-0.33, -0.40, y) * (1.0 - step(0.9, e) * step(-0.44, y)), isHandle);   // the thick base and the handle

  // ---- the sweat (outside only, where the cold beer is; the handle a little)
  float zone = (isOut + 0.35 * isHandle) * uCold * smoothstep(0.50, 0.38, y) * smoothstep(-0.52, -0.42, y);
  vec2 dn = vec2(0.0); float dm = 0.0; float clr = 1.0; float run = 0.0;
  if (zone > 0.01) {
    HP float a01 = atan(vLocal.z, vLocal.x) / 6.2831853 + 0.5;
    beads(a01, y, 64.0, 1.0, 0.38, dn, dm, clr);
    beads(a01, y + 0.37, 110.0, 5.0, 0.42, dn, dm, clr);
    beads(a01, y + 0.11, 190.0, 9.0, 0.55, dn, dm, clr);
    // running drops: some lanes have one sliding down, stop-and-go, leaving a clear trail
    HP float lanes = 40.0; HP float ln = floor(a01 * lanes); float hl = h21(vec2(ln, 3.7));
    if (hl < 0.30 * uCold) {
      HP float ph = fract(uTime * mix(0.035, 0.08, h21(vec2(ln, 9.1))) + hl * 7.0);
      HP float yh = 0.40 - (ph + 0.025 * sin(ph * 37.0)) * 1.05;
      HP float xc = (ln + 0.5 + 0.18 * sin(y * 31.0 + hl * 20.0)) / lanes;
      HP float dx = (a01 - xc) * 2.4;            // around, in mug units
      HP vec2 hd = vec2(dx, (y - yh) * 0.75) / 0.016;
      float L = length(hd);
      if (L < 1.0) { dm = max(dm, smoothstep(1.0, 0.8, L)); dn = hd; }
      float above = y - yh;
      float trail = smoothstep(0.009, 0.003, abs(dx)) * step(0.0, above) * exp(-above * 2.2) * smoothstep(0.42, 0.30, y);
      run = trail;
      clr = min(clr, 1.0 - trail);
    }
  }
  float haze = zone * (0.62 + 0.38 * vnoise(vec2(atan(vLocal.z, vLocal.x) * 30.0, y * 75.0))) * clr * (1.0 - dm);

  // the surface normal with the bead on it (a bead is a tiny dome of water)
  vec3 Nd = N;
  if (dm > 0.0) { float l2 = min(dot(dn, dn), 0.98); Nd = normalize(N * sqrt(1.0 - l2) + (vT * dn.x + vU * dn.y) * 0.9); }

  // ---- what is seen through: the room, bent by the glass (more through the thick base and the handle), and
  // flipped small inside each bead
  vec3 Nv = uViewR * N; vec3 Ndv = uViewR * Nd;
  vec2 off = Nv.xy * (0.018 + 0.06 * solid * (1.0 - 0.5 * isHandle)) - (Ndv.xy - Nv.xy) * 0.07;
  vec3 bg = lin(texture2D(uCam, camUv(ndc - off)).rgb);
  float c = clamp(dot(Nd, V), 0.0, 1.0);
  vec3 tint = mix(vec3(1.0), vec3(0.84, 0.95, 0.90), solid * 0.8 + (1.0 - c) * 0.3);   // thick glass is a little green

  // ---- what is reflected: the room all around, and the main light as a sharp highlight
  // every bead catches the light: a small bright spot on its upper side
  float glint = dm * smoothstep(0.32, 0.0, length(dn - vec2(-0.25, 0.4)));
  vec3 R = reflect(-V, Nd);
  float F = 0.04 + 0.96 * pow(1.0 - c, 5.0);
  vec3 L = normalize(uSunDir);
  float sp = pow(max(dot(R, L), 0.0), 900.0) * 30.0 + pow(max(dot(R, L), 0.0), 90.0) * 0.6;
  vec3 refl = env(R) * F * 1.4 + uSunCol * sp * (1.0 - haze);
  refl += (uSunCol * 0.35 + irr(N) * 0.5) * glint;
  // the mist: tiny droplets scatter light, a pale frost lit by the room
  vec3 frost = (irr(N) * 0.75 + uSunCol * max(dot(N, L), 0.0) * 0.25) * 0.9;
  // a bead's edge is dark (it bends light away), its middle is clear
  float rim = dm * smoothstep(0.55, 0.95, length(dn)) * 0.28;

  // coverage: thin glass over the beer barely covers it; edges, the base and the handle show the bent room
  float cover = clamp(0.06 + 0.75 * pow(1.0 - abs(dot(N, V)), 2.0) + 0.75 * solid * (1.0 - 0.45 * isHandle), 0.0, 0.95);
  cover = max(cover, rim);
  float a = clamp(cover + haze * 0.55 + run * 0.05, 0.0, 1.0);
  vec3 trans = bg * tint * (cover - rim) * (1.0 - haze * 0.5) + frost * haze * 0.55;
  vec3 add = refl + uGlow * vec3(1.0, 0.72, 0.18) * (0.15 + F * 1.2);
  // back to the camera's own colours: what covers (premultiplied by how much it covers) plus what shines on top
  // (worked out as if the room were behind, which it mostly is; over the beer it is close enough)
  vec3 behind = lin(texture2D(uCam, camUv(ndc)).rgb);
  vec3 o = max(outc(behind * (1.0 - a) + trans + add) - outc(behind) * (1.0 - a), 0.0);
  if (a * vis < 0.01 && dot(add, add) < 0.0001) discard;
  gl_FragColor = vec4(o * vis, a * vis);
}
