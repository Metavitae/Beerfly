// the foam head: creamy, bubbly, and it twirls with the beerfly's turns (uTwirl)
uniform float uTwirl;
void main(){
  vec2 cu = camUv(vClip.xy / vClip.w);
  float vis = seen(cu);
  vec3 N = normalize(vN); vec3 V = normalize(vToEye);
  float r = length(vLocal.xz);
  float a = atan(vLocal.z, vLocal.x) + uTwirl * (1.2 - r * 1.5);
  float swirl = 0.5 + 0.5 * sin(a * 3.0 + r * 16.0);
  float cells = 0.5 + 0.5 * sin(vLocal.x * 60.0 + sin(a * 4.0)) * sin(vLocal.z * 60.0 + vLocal.y * 30.0);
  vec3 col = vec3(1.0, 0.97, 0.90) * (0.80 + 0.12 * swirl + 0.08 * cells);
  float dif = max(dot(N, normalize(SUN)), 0.0);
  col = col * uLight * (0.75 + 0.3 * dif) + uGlow * vec3(0.3, 0.22, 0.05);
  float al = vis * uFade;
  if (al < 0.02) discard;
  gl_FragColor = vec4(col, al);
}
