precision mediump float;
varying vec4 vc;
void main(){
  vec2 d = gl_PointCoord - 0.5;
  float a = smoothstep(0.5, 0.3, length(d));
  if (a * vc.a < 0.02) discard;
  gl_FragColor = vec4(vc.rgb, vc.a * a);
}
