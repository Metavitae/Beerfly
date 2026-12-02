#extension GL_OES_EGL_image_external : require
precision mediump float;
// shared by every part of a beerfly (put in front of each part's own code when it loads)
uniform samplerExternalOES uCam; uniform sampler2D uDepth;
uniform vec2 uC0; uniform vec2 uC1; uniform vec2 uC2; uniform vec2 uC3;
uniform float uDepthOn;   // 1 = real things in front of it hide it (Google AR depth)
uniform vec3 uLight;      // the room's light (colour and brightness)
uniform float uFade;      // appearing / vanishing
uniform float uGlow;      // aimed at: a warm glow that grows with the ring
uniform float uTime;
varying vec4 vClip; varying float vDepth; varying vec3 vN; varying vec3 vToEye; varying vec3 vLocal; varying float vExtra;
vec2 camUv(vec2 ndc){ vec2 s = ndc * 0.5 + 0.5; return mix(mix(uC0, uC1, s.x), mix(uC2, uC3, s.x), s.y); }
// hidden where something real is clearly in front (within 3 m, where the phone's depth is good)
float seen(vec2 cu){
  if (uDepthOn < 0.5) return 1.0;
  vec2 ra = texture2D(uDepth, cu).ra;
  float m = dot(ra, vec2(255.0, 65280.0)) / 1000.0;
  if (m > 0.05 && m < 3.0) return clamp((m - vDepth + 0.12) / 0.1, 0.0, 1.0);
  return 1.0;
}
const vec3 SUN = vec3(0.30, 0.90, 0.30);
