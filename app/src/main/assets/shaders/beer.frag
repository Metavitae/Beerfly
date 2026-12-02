// golden beer: deeper amber at the bottom, light where it is thin, bubbles rising
void main(){
  vec2 cu = camUv(vClip.xy / vClip.w);
  float vis = seen(cu);
  vec3 N = normalize(vN); vec3 V = normalize(vToEye);
  float h = clamp((vLocal.y + 0.41) / 0.68, 0.0, 1.0);
  float rim = pow(1.0 - abs(dot(N, V)), 2.0);
  vec3 col = mix(vec3(0.80, 0.42, 0.04), vec3(1.0, 0.78, 0.22), h * 0.65 + rim * 0.35);
  float a = atan(vLocal.z, vLocal.x);
  float lane = floor(a * 5.0);
  float by = fract(vLocal.y * 4.0 - uTime * 0.55 + fract(sin(lane * 12.9898) * 43758.5453));
  float bx = fract(a * 5.0);
  float bub = smoothstep(0.12, 0.0, length(vec2(bx - 0.5, (by - 0.5) * 1.8)));
  col += vec3(1.0, 0.95, 0.75) * bub * 0.45;
  float dif = max(dot(N, normalize(SUN)), 0.0);
  float spec = pow(max(dot(reflect(-V, N), normalize(SUN)), 0.0), 30.0);
  col = col * uLight * (0.72 + 0.4 * dif) + spec * 0.5 + uGlow * vec3(0.35, 0.25, 0.04);
  float al = 0.94 * vis * uFade;
  if (al < 0.02) discard;
  gl_FragColor = vec4(col, al);
}
