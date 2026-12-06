#version 300 es
precision highp float;

// felt's illustrations: small objects in liquid chrome with roses wrapped round
// them. The look is the app icon's (the crystal ball from magical.cash): the
// same studio, the same pink tint, the same film of colour on the metal.
// Each object is a distance field, picked by uShape.

uniform vec2 uRes;
uniform sampler2D uRoses;   // the roses, top row first, with mipmaps
uniform int uShape;         // 0 ball, 1 hourglass, 2 magnifier, 3 pot, 4 padlock
uniform int uStage;         // 1 on the dark stage, 0 on nothing
uniform float uZoom;        // half the view's height, over its distance: smaller is closer in

out vec4 outColor;

#define TAU 6.2831853
const vec3 F0 = vec3(0.86, 0.87, 0.9);
const vec3 TINT = vec3(1.0, 0.85, 0.92);
const float MIRROR = 0.9;
const float FILM = 0.57;
const vec3 GLOW = vec3(1.0, 0.45, 0.7);
const float POT_TIP = -0.62;

float hash13(vec3 p3) {
  p3 = fract(p3 * 0.1031);
  p3 += dot(p3, p3.zyx + 31.32);
  return fract((p3.x + p3.y) * p3.z);
}

float noise(vec3 p) {
  vec3 i = floor(p);
  vec3 f = fract(p);
  vec3 u = f * f * f * (f * (f * 6.0 - 15.0) + 10.0);
  return mix(
    mix(mix(hash13(i), hash13(i + vec3(1, 0, 0)), u.x),
        mix(hash13(i + vec3(0, 1, 0)), hash13(i + vec3(1, 1, 0)), u.x), u.y),
    mix(mix(hash13(i + vec3(0, 0, 1)), hash13(i + vec3(1, 0, 1)), u.x),
        mix(hash13(i + vec3(0, 1, 1)), hash13(i + vec3(1, 1, 1)), u.x), u.y),
    u.z);
}

float smin(float a, float b, float k) {
  float h = max(k - abs(a - b), 0.0) / k;
  return min(a, b) - h * h * k * 0.25;
}

mat2 rot(float a) {
  float c = cos(a), s = sin(a);
  return mat2(c, -s, s, c);
}

// A cylinder `r` wide and `h` tall either side of its middle, its edges rounded by `round`.
float roundedCylinder(vec3 p, float r, float h, float round) {
  vec2 d = vec2(length(p.xz) - r + round, abs(p.y) - h + round);
  return min(max(d.x, d.y), 0.0) + length(max(d, 0.0)) - round;
}

// A ring facing the viewer: `r` to the middle of the tube, `tube` thick.
float ring(vec3 p, float r, float tube) {
  return length(vec2(length(p.xy) - r, p.z)) - tube;
}

// A rod from `a` to `b` with round ends.
float rod(vec3 p, vec3 a, vec3 b, float r) {
  vec3 pa = p - a, ba = b - a;
  return length(pa - ba * clamp(dot(pa, ba) / dot(ba, ba), 0.0, 1.0)) - r;
}

// The crystal ball, run down into its stand in a fat neck of goo.
float ball(vec3 p) {
  float sphere = length(p - vec3(0.0, 0.2, 0.0)) - 0.58;
  float stand = roundedCylinder(p - vec3(0.0, -0.6, 0.0), 0.42, 0.09, 0.07);
  return smin(sphere, stand, 0.24);
}

// An hourglass: two bulbs pinched together between two plates.
float hourglass(vec3 p) {
  p.y -= 0.02;
  float upper = length(p - vec3(0.0, 0.35, 0.0)) - 0.34;
  float lower = length(p - vec3(0.0, -0.35, 0.0)) - 0.34;
  float glass = smin(upper, lower, 0.13);
  float plates = min(roundedCylinder(p - vec3(0.0, 0.75, 0.0), 0.4, 0.06, 0.05),
                     roundedCylinder(p - vec3(0.0, -0.75, 0.0), 0.4, 0.06, 0.05));
  return smin(glass, plates, 0.14);
}

// A magnifying glass with nothing in it: a ring and a handle, turned a little.
float magnifier(vec3 p) {
  p -= vec3(-0.15, 0.2, 0.0);
  p.xz *= rot(0.3);
  float lens = ring(p, 0.43, 0.1);
  float handle = rod(p, vec3(0.37, -0.37, 0.0), vec3(0.72, -0.72, 0.0), 0.115);
  return smin(lens, handle, 0.12);
}

// A cone standing upright, cut off at both ends: `h` tall either side of its middle,
// `r1` wide at the bottom and `r2` at the top.
float cone(vec3 p, float h, float r1, float r2) {
  vec2 q = vec2(length(p.xz), p.y);
  vec2 k1 = vec2(r2, h);
  vec2 k2 = vec2(r2 - r1, 2.0 * h);
  vec2 ca = vec2(q.x - min(q.x, (q.y < 0.0) ? r1 : r2), abs(q.y) - h);
  vec2 cb = q - k1 + k2 * clamp(dot(k1 - q, k2) / dot(k2, k2), 0.0, 1.0);
  float s = (cb.x < 0.0 && ca.y < 0.0) ? -1.0 : 1.0;
  return s * sqrt(min(dot(ca, ca), dot(cb, cb)));
}

float smax(float a, float b, float k) {
  return -smin(-a, -b, k);
}

// An empty flower pot, tipped towards the viewer so its empty inside shows.
float pot(vec3 p) {
  p.y -= 0.02;
  p.yz *= rot(POT_TIP);
  p /= 0.98;
  float body = cone(p - vec3(0.0, -0.12, 0.0), 0.4, 0.33, 0.5) - 0.03;
  float rim = roundedCylinder(p - vec3(0.0, 0.36, 0.0), 0.6, 0.11, 0.05);
  float hollow = cone(p - vec3(0.0, 0.08, 0.0), 0.48, 0.24, 0.47);
  return smax(smin(body, rim, 0.06), -hollow, 0.05) * 0.98;
}

// A box `b` to each side of its middle, its edges rounded by `round`.
float roundedBox(vec3 p, vec3 b, float round) {
  vec3 q = abs(p) - b + round;
  return length(max(q, 0.0)) + min(max(q.x, max(q.y, q.z)), 0.0) - round;
}

// A padlock: a soft, pillowy block with its shackle run into it and a
// keyhole pressed into its face, turned a little. The block bulges so that it
// catches the roses the way the ball does; a flat face would show one colour.
float padlock(vec3 p) {
  p.y += 0.05;
  p.xz *= rot(-0.42);
  vec3 c = p - vec3(0.0, -0.3, 0.0);
  float box = roundedBox(c, vec3(0.5, 0.38, 0.22), 0.17);
  float puff = (length(c / vec3(0.66, 0.5, 0.36)) - 1.0) * 0.36;
  float body = mix(box, puff, 0.6);
  float shackle = ring(p - vec3(0.0, 0.2, 0.0), 0.27, 0.085);
  float hole = min(length(c - vec3(0.0, 0.04, 0.3)) - 0.085,
                   rod(c, vec3(0.0, 0.0, 0.31), vec3(0.0, -0.17, 0.3), 0.045));
  return smax(smin(body, shackle, 0.1), -hole, 0.04) * 0.8;
}

float scene(vec3 p) {
  if (uShape == 4) return padlock(p);
  if (uShape == 1) return hourglass(p);
  if (uShape == 2) return magnifier(p);
  if (uShape == 3) return pot(p);
  return ball(p);
}

vec3 normalAt(vec3 p) {
  const vec2 k = vec2(1.0, -1.0);
  const float e = 0.0008;
  return normalize(k.xyy * scene(p + k.xyy * e) + k.yyx * scene(p + k.yyx * e)
                 + k.yxy * scene(p + k.yxy * e) + k.xxx * scene(p + k.xxx * e));
}

// ---- lighting ----

float softbox(vec3 d, vec3 l, vec3 up, vec2 size, float soft) {
  float c = dot(d, l);
  if (c <= 0.0) return 0.0;
  vec3 u = normalize(up - l * dot(up, l));
  vec3 v = cross(l, u);
  vec2 q = abs(vec2(dot(d, u), dot(d, v)) / c) - size;
  return 1.0 - smoothstep(-soft, soft, max(q.x, q.y));
}

vec3 env(vec3 d, float blur) {
  vec3 sky = mix(vec3(0.12, 0.125, 0.14), vec3(0.42, 0.44, 0.48), smoothstep(0.0, 0.85, d.y));
  vec3 ground = mix(vec3(0.035, 0.035, 0.04), vec3(0.006), smoothstep(0.0, -0.5, d.y));
  vec3 col = mix(ground, sky, smoothstep(-0.015 - blur, 0.015 + blur, d.y)) * TINT;
  float line = 1.0 / 70.0;
  col += vec3(0.8, 0.85, 0.9) * exp(-abs(d.y - 0.01) / (line + blur)) * 0.6 * line / (line + blur);
  vec2 uv = vec2(0.5 + d.x * 0.42, 0.5 - d.y * 0.42);
  col = mix(col, pow(textureLod(uRoses, uv, 1.5 + blur * 6.0).rgb, vec3(2.2)) * 1.5, MIRROR);
  col += vec3(1.0) * 5.0 * softbox(d, normalize(vec3(0.2, 1.0, 0.35)), vec3(1, 0, 0), vec2(1.4, 0.18), 0.08 + blur);
  col += vec3(0.9, 0.95, 1.0) * 3.5 * softbox(d, normalize(vec3(-1.0, 0.15, 0.4)), vec3(0, 1, 0), vec2(0.6, 0.12), 0.06 + blur);
  col += vec3(1.0, 0.96, 0.92) * 2.5 * softbox(d, normalize(vec3(1.0, 0.05, -0.2)), vec3(0, 1, 0), vec2(0.8, 0.2), 0.08 + blur);
  col += vec3(0.25, 0.45, 1.0) * 0.35 * pow(max(dot(d, normalize(vec3(-0.8, -0.3, 0.5))), 0.0), 3.0);
  col += vec3(1.0, 0.35, 0.6) * 0.28 * pow(max(dot(d, normalize(vec3(0.9, -0.4, 0.3))), 0.0), 3.0);
  return col;
}

vec3 aces(vec3 x) {
  return clamp((x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14), 0.0, 1.0);
}

// The stage: near-black, a touch lighter in the middle.
vec3 stage(vec2 uv) {
  float v = length(uv * vec2(0.8, 1.0));
  return mix(vec3(0.075, 0.078, 0.09), vec3(0.012, 0.012, 0.016), smoothstep(0.1, 1.4, v));
}

void main() {
  vec2 uv = (2.0 * gl_FragCoord.xy - uRes) / uRes.y;
  // A little from above, so a stand shows its top.
  vec3 ro = vec3(0.0, 0.55, 3.2);
  vec3 fwd = normalize(vec3(0.0, 0.04, 0.0) - ro);
  vec3 right = normalize(cross(fwd, vec3(0.0, 1.0, 0.0)));
  vec3 up = cross(right, fwd);
  vec3 rd = normalize(fwd + (uv.x * right + uv.y * up) * uZoom);

  float t = 0.0;
  float closest = 1e3;
  bool hit = false;
  for (int i = 0; i < 200; i++) {
    float d = scene(ro + rd * t);
    closest = min(closest, d);
    if (d < 0.0004) {
      hit = true;
      break;
    }
    t += d * 0.8;
    if (t > 6.0) break;
  }

  vec3 n = hit ? normalAt(ro + rd * t) : -rd;
  vec3 r = reflect(rd, n);
  float blur = min(0.5 * length(fwidth(r)), 0.5);
  float ndv = clamp(dot(n, -rd), 0.0, 1.0);
  float thick = noise(n * 2.2 + 4.0);
  vec3 film = 0.5 + 0.5 * cos(TAU * (thick * 1.6 + ndv * 0.9 + vec3(0.0, 0.33, 0.67)));
  vec3 sheen = mix(vec3(1.0), film, FILM * (0.2 + pow(1.0 - ndv, 2.0)));
  vec3 fresnel = F0 + (1.0 - F0) * pow(1.0 - ndv, 5.0);
  vec3 chrome = pow(aces(env(r, blur) * fresnel * sheen), vec3(1.0 / 2.2));

  if (uStage == 1) {
    vec3 col = stage(uv) + GLOW * 0.1 * exp(-max(closest, 0.0) * 7.0);
    outColor = vec4(hit ? chrome : col, 1.0);
  } else {
    outColor = vec4(chrome, hit ? 1.0 : 0.0);
  }
}
