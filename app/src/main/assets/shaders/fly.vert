attribute vec3 p; attribute vec3 n; attribute float e;
uniform mat4 uVP; uniform mat4 uView; uniform mat4 uModel; uniform vec3 uEyePos;
uniform vec2 uTilt;     // the beer's tilt (how far it sloshes, in the mug's own x and z)
uniform float uSlosh;   // 1 = this part sloshes (beer, foam)
uniform float uWaveT;   // ripples
uniform float uBend;    // wings: the tip lags behind the stroke
varying vec4 vClip; varying float vDepth; varying vec3 vN; varying vec3 vToEye; varying vec3 vLocal; varying float vExtra;
varying vec3 vT; varying vec3 vU;
void main(){
  vec3 q = p;
  if (uSlosh > 0.5) {
    q.y += e * (dot(p.xz, uTilt) + 0.018 * sin(uWaveT * 7.0 + p.x * 9.0) + 0.014 * sin(uWaveT * 5.3 + p.z * 11.0));
  }
  q.y += uBend * e * e;
  vLocal = p; vExtra = e;
  vec4 wp = uModel * vec4(q, 1.0);
  vN = normalize((uModel * vec4(n, 0.0)).xyz);
  vT = normalize((uModel * vec4(-p.z, 0.0, p.x + 1e-4, 0.0)).xyz);
  vU = normalize((uModel * vec4(0.0, 1.0, 0.0, 0.0)).xyz);
  vToEye = uEyePos - wp.xyz;
  vDepth = -(uView * wp).z;
  vClip = uVP * wp;
  gl_Position = vClip;
}
