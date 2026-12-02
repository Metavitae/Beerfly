// beer: the room seen through a golden lager (deeper where the light goes through more of it), glowing when the
// room's main light is behind it, with thin streams of bubbles rising from a few spots on the bottom
void main(){
  vec2 ndc = vClip.xy / vClip.w;
  float vis = seen(camUv(ndc));
  vec3 N = normalize(vN); vec3 V = normalize(vToEye);
  float c = abs(dot(N, V));
  HP float y = vLocal.y;
  float deep = clamp((0.27 - y) / 0.63, 0.0, 1.0);
  vec2 off = (uViewR * N).xy * 0.13;      // a round glass of beer is a lens: the room behind is bent and flipped
  vec3 bg = lin(texture2D(uCam, camUv(ndc - off)).rgb);
  float path = mix(0.55, 1.5, c) + deep * 0.35;
  vec3 absorb = pow(vec3(0.97, 0.66, 0.17), vec3(path * 1.7));
  vec3 L = normalize(uSunDir);
  vec3 amber = vec3(0.95, 0.52, 0.07);
  vec3 col = bg * absorb * 0.85
           + (irr(vec3(0.0, 1.0, 0.0)) * 0.7 + irr(N) * 0.3) * amber * mix(0.75, 0.45, deep)  // light scattered inside: it glows gold
           + uSunCol * vec3(1.0, 0.62, 0.12) * pow(max(dot(-V, L), 0.0), 3.0) * 0.55;       // backlit: it glows
  // bubbles: 7 streams, each from one spot on the bottom, small at the bottom and a bit bigger as they rise
  HP float a01 = atan(vLocal.z, vLocal.x) / 6.2831853 + 0.5;
  float bub = 0.0;
  for (int k = 0; k < 7; k++) {
    HP float fk = float(k);
    HP float ak = h21(vec2(fk, uSeed + 1.7));
    HP float da = (a01 - ak); da -= floor(da + 0.5);
    HP float dx = da * 2.2 + 0.006 * sin(y * 40.0 + fk);
    if (abs(dx) > 0.03) continue;
    HP float rise = (y + 0.36) * (1.0 + (y + 0.36) * 0.6);
    HP float q = rise / 0.045 - uTime * mix(5.0, 8.0, h21(vec2(fk, 4.2)));
    if (h21(vec2(floor(q), fk + uSeed)) > 0.45) continue;           // not every place in the stream has a bubble
    HP float cell = (fract(q) - 0.5 + 0.25 * (h21(vec2(floor(q), fk)) - 0.5)) * 0.045;
    float r = mix(0.0035, 0.007, clamp(y + 0.36, 0.0, 0.7));
    float d = length(vec2(dx, cell)) / r;
    bub = max(bub, smoothstep(1.0, 0.5, d) + smoothstep(1.2, 1.0, d) * 0.4);
  }
  col += (irr(vec3(0.0, 1.0, 0.0)) * 0.6 + uSunCol * 0.25) * vec3(1.0, 0.92, 0.7) * bub * 0.4;
  col += uGlow * vec3(0.35, 0.25, 0.04);
  float al = vis * uFade;
  if (al < 0.02) discard;
  gl_FragColor = vec4(outc(col), al);
}
