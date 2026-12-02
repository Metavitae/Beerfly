// glass: bends the real room seen through it, bright at the edges, a sharp highlight; glows gold when aimed at
void main(){
  vec2 ndc = vClip.xy / vClip.w;
  vec3 N = normalize(vN); vec3 V = normalize(vToEye);
  if (dot(N, V) < 0.0) N = -N;
  float vis = seen(camUv(ndc));
  vec3 bg = texture2D(uCam, camUv(ndc - N.xy * 0.05)).rgb;
  float fr = pow(1.0 - abs(dot(N, V)), 3.0);
  float spec = pow(max(dot(reflect(-V, N), normalize(SUN)), 0.0), 80.0);
  vec3 col = mix(bg * vec3(0.96, 0.99, 1.0), vec3(1.0), fr * 0.55) + spec * 1.3 + uGlow * vec3(1.0, 0.72, 0.18) * (0.4 + fr * 1.6);
  float al = clamp(0.16 + 0.7 * fr + spec + uGlow * 0.3, 0.0, 1.0) * vis * uFade;
  if (al < 0.02) discard;
  gl_FragColor = vec4(col * uLight, al);
}
