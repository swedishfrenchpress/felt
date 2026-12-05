// The quiet field behind onboarding: soft ribbons of colour drifting up from
// the bottom edge under a little film grain, in the colours of the roses in
// felt's icon.
//
// The ribbons are the "ribbons" look of ittybitty/wrap by Blake
// (https://ittybitty.dev/shaders/wrap), ported from GLSL and cut down to the
// one look felt uses. That work is under the MIT License:
//
//   MIT License
//
//   Copyright (c) 2026 Blake
//
//   Permission is hereby granted, free of charge, to any person obtaining a copy
//   of this software and associated documentation files (the "Software"), to deal
//   in the Software without restriction, including without limitation the rights
//   to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
//   copies of the Software, and to permit persons to whom the Software is
//   furnished to do so, subject to the following conditions:
//
//   The above copyright notice and this permission notice shall be included in all
//   copies or substantial portions of the Software.
//
//   THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
//   IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
//   FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
//   AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
//   LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
//   OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
//   SOFTWARE.

#include <SwiftUI/SwiftUI_Metal.h>
using namespace metal;

static inline float hash12(float2 p) {
    float3 q = fract(float3(p.x, p.y, p.x) * 0.1031);
    q += dot(q, q.yzx + 33.33);
    return fract((q.x + q.y) * q.z);
}

static inline float hash11(float p) {
    p = fract(p * 0.1031);
    p *= p + 33.33;
    p *= p + p;
    return fract(p);
}

static inline float valueNoise(float2 x) {
    float2 i = floor(x);
    float2 f = fract(x);
    f = f * f * (3.0 - 2.0 * f);
    return mix(mix(hash12(i), hash12(i + float2(1.0, 0.0)), f.x),
               mix(hash12(i + float2(0.0, 1.0)), hash12(i + 1.0), f.x), f.y);
}

// The ribbons look: a haze at the edge (strength, spread, taper), slow bends
// (warp), and streaks along a lane (cell length, lane, scatter, thickness).
static constant float3 kGlow = float3(0.12, 0.3, 0.3);
static constant float kWarp = 0.3;
static constant float4 kStreak = float4(0.22, 0.22, 0.14, 0.055);

// Heat from one source on the edge that `dir` points at. `p` is in canvas
// heights with y down; `mid` is the canvas's middle.
static float ribbonHeat(float2 p, float2 mid, float2 dir, float t, float scale) {
    float aspect = 2.0 * mid.x;
    float edge = min(0.5 / max(abs(dir.y), 1e-3), 0.5 * aspect / max(abs(dir.x), 1e-3));
    float2 v = p - mid;
    // Source frame: u across the edge, e the distance in from it.
    float u = dot(v, float2(-dir.y, dir.x)) / scale;
    float e = (edge - dot(v, dir)) / scale;
    // Slow, large bends, so the ribbons fold without breaking up.
    float2 w = float2(valueNoise(float2(u, e) * 2.3 + float2(t * 0.35, 1.7)),
                      valueNoise(float2(u, e) * 2.3 + float2(4.1, -t * 0.3))) - 0.5;
    u += kWarp * w.x;
    e += kWarp * w.y;
    // One soft, stretched blob per cell along the edge, each with its own
    // length, line, thickness and heat, all sliding slowly along it.
    float cell = kStreak.x;
    float x = u / cell + t * 0.09;
    float id = floor(x);
    float h = 0.0;
    for (int i = -4; i <= 4; i++) {
        float c = id + float(i);
        float dx = (x - c - hash11(c * 1.37 + 0.5)) * cell;
        float len = cell * mix(0.6, 1.4, hash11(c * 2.11 + 3.1));
        float lane = kStreak.y + kStreak.z * (hash11(c * 3.07 + 7.3) - 0.5) * 2.0
            + 0.025 * sin(t * 0.9 + 6.2831853 * hash11(c * 9.1 + 2.3));
        float th = kStreak.w * mix(0.6, 1.3, hash11(c * 5.03 + 1.9));
        float de = e - lane - 0.15 * dx * (hash11(c * 7.7 + 4.4) - 0.5);
        h += mix(0.55, 1.05, hash11(c * 4.21 + 9.7)) * exp(-dx * dx / (len * len) - de * de / (th * th));
    }
    float ein = max(e, 0.0);
    float haze = kGlow.x * exp(-(ein * ein + u * u * kGlow.z * kGlow.z) / (kGlow.y * kGlow.y));
    return haze + (1.0 - haze) * (1.0 - exp(-2.4 * h));
}

static inline float3 oklabToSrgb(float3 lab) {
    float l = lab.x + 0.3963377774 * lab.y + 0.2158037573 * lab.z;
    float m = lab.x - 0.1055613458 * lab.y - 0.0638541728 * lab.z;
    float s = lab.x - 0.0894841775 * lab.y - 1.2914855480 * lab.z;
    l = l * l * l;
    m = m * m * m;
    s = s * s * s;
    float3 c = max(float3(4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s,
                          -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
                          -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s), 0.0);
    return mix(c * 12.92, 1.055 * pow(c, float3(1.0 / 2.4)) - 0.055, step(0.0031308, c));
}

// `stops` holds the palette from cold (the page itself) to hot: four floats a
// stop, OKLab L, a, b and the stop's position, positions rising.
static float3 palette(float x, device const float *stops, int count) {
    int n = count / 4;
    float3 c = float3(stops[0], stops[1], stops[2]);
    for (int i = 1; i < n; i++) {
        float from = stops[(i - 1) * 4 + 3];
        float to = stops[i * 4 + 3];
        c = mix(c, float3(stops[i * 4], stops[i * 4 + 1], stops[i * 4 + 2]),
                clamp((x - from) / max(to - from, 1e-4), 0.0, 1.0));
    }
    return oklabToSrgb(c);
}

// position: the pixel, in points. size: the view, in points. time: seconds of
// the effect's own clock. strength: how far the field stands out from the
// page, 0 (not at all) to 1 (as the original). grain: the film grain's
// strength. pixelScale: device pixels per point. turn: degrees the source is
// turned from the bottom edge. scale: larger draws the ribbons bigger.
[[ stitchable ]] half4 wrapField(float2 position, half4 color, float2 size, float time,
                                 float strength, float grain, float pixelScale, float turn,
                                 float scale, device const float *stops, int stopCount) {
    float2 p = position / size.y;
    float2 mid = float2(0.5 * size.x / size.y, 0.5);
    float a = turn * 0.01745329252;
    float heat = 1.1 * ribbonHeat(p, mid, float2(sin(a), cos(a)), time, scale);

    float3 page = palette(0.0, stops, stopCount);
    float3 colour = mix(page, palette(clamp(heat, 0.0, 1.0), stops, stopCount), strength);

    // Film grain: grey, about one device pixel across, new every 30th of a
    // second. It sits like a soft-light layer: faint in the shadows and the
    // highlights, strongest in the mid-tones.
    float frame = floor(time * 30.0);
    float g = hash12(floor(position * pixelScale) + float2(frame * 37.0, frame * 91.0)) - 0.5;
    float l = dot(colour, float3(0.2126, 0.7152, 0.0722));
    colour += g * grain * strength * (6.4 + 78.0 * l * (1.0 - l)) / 255.0;

    return half4(half3(colour), 1.0);
}
