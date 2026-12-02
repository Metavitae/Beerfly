#extension GL_OES_EGL_image_external : require
precision mediump float;
#ifdef GL_FRAGMENT_PRECISION_HIGH
#define HP highp
#else
#define HP mediump
#endif
// shared by every part of a beerfly (put in front of each part's own code when it loads)
uniform samplerExternalOES uCam; uniform sampler2D uDepth;
uniform vec2 uC0; uniform vec2 uC1; uniform vec2 uC2; uniform vec2 uC3;
uniform float uDepthOn;   // 1 = real things in front of it hide it (Google AR depth)
uniform vec3 uLight;      // the room's light, one colour (kept for the wings' film)
uniform float uFade;      // appearing / vanishing
uniform float uGlow;      // aimed at: a warm glow that grows with the ring
uniform HP float uTime;   // seconds (wraps every 10 minutes)
// the room's real light (Google AR "environmental HDR"): the main light's direction and colour, the soft light from all
// around (9 numbers per colour), and a small picture of the room all around for reflections
uniform vec3 uSunDir; uniform vec3 uSunCol; uniform vec3 uSH[9];
uniform samplerCube uEnv; uniform float uEnvOn; uniform float uEnvGain;
uniform mat3 uViewR;      // world -> camera directions (for bending what's seen through)
uniform float uSeed;      // each beerfly its own
varying vec4 vClip; varying float vDepth; varying vec3 vN; varying vec3 vToEye; varying HP vec3 vLocal; varying float vExtra;
varying vec3 vT; varying vec3 vU;   // the mug's "around" and "up" directions at this point (world)
vec2 camUv(vec2 ndc){ vec2 s = ndc * 0.5 + 0.5; return mix(mix(uC0, uC1, s.x), mix(uC2, uC3, s.x), s.y); }
// hidden where something real is clearly in front (within 3 m, where the phone's depth is good)
float seen(vec2 cu){
  if (uDepthOn < 0.5) return 1.0;
  vec2 ra = texture2D(uDepth, cu).ra;
  float m = dot(ra, vec2(255.0, 65280.0)) / 1000.0;
  if (m > 0.05 && m < 3.0) return clamp((m - vDepth + 0.12) / 0.1, 0.0, 1.0);
  return 1.0;
}
// light maths in "linear" light (the camera picture is not: square it in, square-root it out)
vec3 lin(vec3 c){ return c * c; }
vec3 outc(vec3 c){ return sqrt(clamp(c, 0.0, 1.0)); }
// the soft light arriving at a surface facing n, from all around the room
vec3 irr(vec3 n){
  vec3 r = uSH[0] + uSH[1] * n.y + uSH[2] * n.z + uSH[3] * n.x + uSH[4] * (n.y * n.x) + uSH[5] * (n.y * n.z)
         + uSH[6] * (3.0 * n.z * n.z - 1.0) + uSH[7] * (n.z * n.x) + uSH[8] * (n.x * n.x - n.y * n.y);
  return max(r, vec3(0.0));
}
// what the room looks like in direction r (for reflections)
vec3 env(vec3 r){
  if (uEnvOn > 0.5) { vec3 c = textureCube(uEnv, r).rgb; return c * c * uEnvGain; }
  return irr(r) * (0.6 + 0.5 * smoothstep(-0.2, 0.6, r.y));
}
HP float h21(HP vec2 p){ p = fract(p * vec2(123.34, 456.21)); p += dot(p, p + 45.32); return fract(p.x * p.y); }
