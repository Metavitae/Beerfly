// the beerfly's soft shadow on the real floor (a round blur, fainter and wider the higher it flies)
uniform float uShadow;
void main(){
  vec2 cu = camUv(vClip.xy / vClip.w);
  float r = length(vLocal.xz);
  float s = pow(max(1.0 - r * r, 0.0), 2.0) * uShadow * seen(cu) * uFade;
  if (s < 0.004) discard;
  gl_FragColor = vec4(0.0, 0.0, 0.0, s);
}
