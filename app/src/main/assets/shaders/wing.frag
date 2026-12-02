// wings: clear film with a rainbow sheen, veins fanning out from the hinge, a darker edge vein
uniform vec3 uVein;   // the vein colour (each wing type its own)
uniform vec3 uFilm;   // the film's tint (each wing type its own)
uniform float uBlur;  // fast wings blur: fainter, smeared
void main(){
  vec2 cu = camUv(vClip.xy / vClip.w);
  float vis = seen(cu);
  vec3 N = normalize(vN); vec3 V = normalize(vToEye);
  float c = abs(dot(N, V));
  vec2 w = vLocal.xz;
  float a = atan(w.y, w.x);
  float fan = abs(fract(a * 2.6) - 0.5);
  float vein = smoothstep(0.06, 0.0, fan * (0.3 + vExtra)) * step(0.08, vExtra);
  float xv = smoothstep(0.05, 0.0, abs(fract(vExtra * 3.0) - 0.5) - 0.44) * step(0.2, vExtra);
  float edge = smoothstep(0.86, 0.97, vExtra);
  float veins = clamp(vein + xv * 0.6 + edge, 0.0, 1.0);
  vec3 iri = 0.5 + 0.5 * cos(6.2831 * (c * 1.4 + vExtra * 0.5 + vec3(0.0, 0.33, 0.67)));
  vec3 film = mix(uFilm, iri, 0.4);
  float fr = pow(1.0 - c, 2.0);
  vec3 col = mix(film, uVein, veins) * uLight + uGlow * vec3(0.5, 0.35, 0.05);
  // the room reflected on the film, and the main light's glint
  vec3 R = reflect(-V, N);
  col += outc(env(R) * fr * 0.35 + uSunCol * pow(max(dot(R, normalize(uSunDir)), 0.0), 60.0) * 0.5 * (1.0 - uBlur));
  float al = (0.18 + 0.4 * fr + 0.7 * veins * (1.0 - 0.6 * uBlur)) * (1.0 - 0.45 * uBlur) * vis * uFade;
  if (al < 0.02) discard;
  gl_FragColor = vec4(col, al);
}
