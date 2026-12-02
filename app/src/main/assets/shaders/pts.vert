// little round things in the room: beer drops, foam flecks, sparkles, the play area's edge
attribute vec3 p; attribute vec4 c; attribute float s;
uniform mat4 uVP; uniform float uPx;
varying vec4 vc;
void main(){
  gl_Position = uVP * vec4(p, 1.0);
  gl_PointSize = clamp(s * uPx / max(gl_Position.w, 0.05), 1.0, 64.0);
  vc = c;
}
