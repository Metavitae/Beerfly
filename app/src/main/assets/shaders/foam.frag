// the foam head: thousands of tiny bubbles (small in the middle, bigger ones at the edge), creamy white, soft where
// light passes into it; it twirls with the beerfly's turns (uTwirl)
uniform float uTwirl;
// distance to the nearest and second-nearest bubble centre
vec2 cells(HP vec2 p){
  HP vec2 i = floor(p); HP vec2 f = fract(p); float d1 = 8.0, d2 = 8.0;
  for (int y = -1; y <= 1; y++) for (int x = -1; x <= 1; x++) {
    HP vec2 g = vec2(float(x), float(y));
    HP vec2 o = vec2(h21(i + g), h21(i + g + 17.3));
    float d = length(g + o - f);
    if (d < d1) { d2 = d1; d1 = d; } else if (d < d2) d2 = d;
  }
  return vec2(d1, d2);
}
void main(){
  vec2 cu = camUv(vClip.xy / vClip.w);
  float vis = seen(cu);
  vec3 N = normalize(vN); vec3 V = normalize(vToEye);
  HP float r = length(vLocal.xz);
  HP float a = atan(vLocal.z, vLocal.x) + uTwirl * (1.2 - r * 1.5);
  // the top seen from above, the sides seen around
  HP vec2 q = vLocal.y > 0.5 ? vec2(cos(a), sin(a)) * r : vec2(a * 0.42, vLocal.y);
  float edge = smoothstep(0.30, 0.43, r);
  vec2 c1 = cells(q * mix(70.0, 34.0, edge));
  vec2 c2 = cells(q * 150.0 + 3.1);
  // each bubble a little rounded hollow: soft shading inside, never a dark crack
  float b1 = smoothstep(0.0, 0.9, c1.x), b2 = smoothstep(0.0, 0.9, c2.x);
  float ao = mix(1.0, 0.86, b1 * b1) * mix(1.0, 0.93, b2);
  vec3 L = normalize(uSunDir);
  float wrap = pow(max(dot(N, L) * 0.6 + 0.4, 0.0), 1.5);          // light goes a little into foam
  vec3 base = lin(vec3(0.98, 0.95, 0.86));
  vec3 col = base * (irr(N) * ao + uSunCol * wrap * 0.6 * ao);
  // a glint on some bubbles
  vec3 R = reflect(-V, N);
  float gl = (1.0 - smoothstep(0.0, 0.25, c1.x)) * pow(max(dot(R, L), 0.0), 24.0);
  col += uSunCol * gl * 0.5 + env(R) * 0.04;
  col += uGlow * vec3(0.3, 0.22, 0.05);
  float al = vis * uFade;
  if (al < 0.02) discard;
  gl_FragColor = vec4(outc(col), al);
}
