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

package com.swedishfrenchpress.felt.ui.onboarding

import kotlin.math.cbrt
import kotlin.math.pow

/**
 * The field as an AGSL shader for `android.graphics.RuntimeShader`, the twin
 * of iOS's `Shaders/WrapField.metal`: the same functions in the same order
 * with the same numbers, so the two apps draw the same ribbons.
 *
 * Uniforms:
 * - `size`: the drawn area, in the pixels the shader is asked for.
 * - `time`: seconds of the field's own clock.
 * - `strength`: how far the field stands out from the page, 0 (not at all)
 *   to 1 (as the original).
 * - `grain`: the film grain's strength.
 * - `pixelScale`: grain cells per pixel of `size`; 1 draws one cell a pixel.
 * - `turn`: degrees the source is turned from the bottom edge.
 * - `scale`: larger draws the ribbons bigger.
 * - `stops`: the palette from cold (the page itself) to hot, one `float4` a
 *   stop: OKLab L, a, b and the stop's position, positions rising.
 */
internal const val WRAP_FIELD_AGSL: String = """
uniform float2 size;
uniform float time;
uniform float strength;
uniform float grain;
uniform float pixelScale;
uniform float turn;
uniform float scale;
uniform float4 stops[6];

float hash12(float2 p) {
    float3 q = fract(float3(p.x, p.y, p.x) * 0.1031);
    q += dot(q, q.yzx + 33.33);
    return fract((q.x + q.y) * q.z);
}

float hash11(float p) {
    p = fract(p * 0.1031);
    p *= p + 33.33;
    p *= p + p;
    return fract(p);
}

float valueNoise(float2 x) {
    float2 i = floor(x);
    float2 f = fract(x);
    f = f * f * (3.0 - 2.0 * f);
    return mix(mix(hash12(i), hash12(i + float2(1.0, 0.0)), f.x),
               mix(hash12(i + float2(0.0, 1.0)), hash12(i + 1.0), f.x), f.y);
}

// The ribbons look: a haze at the edge (strength, spread, taper), slow bends
// (warp), and streaks along a lane (cell length, lane, scatter, thickness).
const float3 kGlow = float3(0.12, 0.3, 0.3);
const float kWarp = 0.3;
const float4 kStreak = float4(0.22, 0.22, 0.14, 0.055);

// Heat from one source on the edge that dir points at. p is in canvas
// heights with y down; mid is the canvas's middle.
float ribbonHeat(float2 p, float2 mid, float2 dir, float t, float ribbonScale) {
    float aspect = 2.0 * mid.x;
    float edge = min(0.5 / max(abs(dir.y), 1e-3), 0.5 * aspect / max(abs(dir.x), 1e-3));
    float2 v = p - mid;
    // Source frame: u across the edge, e the distance in from it.
    float u = dot(v, float2(-dir.y, dir.x)) / ribbonScale;
    float e = (edge - dot(v, dir)) / ribbonScale;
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

float3 oklabToSrgb(float3 lab) {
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

// Blended in OKLab, so the run between two colours stays even.
float3 palette(float x) {
    float3 c = stops[0].xyz;
    float from = stops[0].w;
    for (int i = 1; i < 6; i++) {
        float to = stops[i].w;
        c = mix(c, stops[i].xyz, clamp((x - from) / max(to - from, 1e-4), 0.0, 1.0));
        from = to;
    }
    return oklabToSrgb(c);
}

half4 main(float2 position) {
    float2 p = position / size.y;
    float2 mid = float2(0.5 * size.x / size.y, 0.5);
    float a = turn * 0.01745329252;
    float heat = 1.1 * ribbonHeat(p, mid, float2(sin(a), cos(a)), time, scale);

    float3 page = palette(0.0);
    float3 colour = mix(page, palette(clamp(heat, 0.0, 1.0)), strength);

    // Film grain: grey, about one pixel across, new every 30th of a second.
    // It sits like a soft-light layer: faint in the shadows and the
    // highlights, strongest in the mid-tones.
    float frame = floor(time * 30.0);
    float g = hash12(floor(position * pixelScale) + float2(frame * 37.0, frame * 91.0)) - 0.5;
    float l = dot(colour, float3(0.2126, 0.7152, 0.0722));
    colour += g * grain * strength * (6.4 + 78.0 * l * (1.0 - l)) / 255.0;

    return half4(half3(clamp(colour, 0.0, 1.0)), 1.0);
}
"""

/** The numbers that make the field felt's, shared with iOS's `WrapFieldView`. */
internal object WrapFieldLook {
    /** For a field sitting behind text and buttons: present, never prominent. */
    const val BACKGROUND_STRENGTH = 0.2f

    /** The curtain is the one place the field is the subject for a moment. */
    const val CURTAIN_STRENGTH = 0.5f

    /** Kept quiet: it is there to break up banding in the soft gradients, not to be seen. */
    const val GRAIN = 0.35f

    /** The ribbons come up from the bottom edge, turned a little so they run on a diagonal. */
    const val TURN_DEGREES = 28f
    const val SCALE = 1.15f

    /** Where the field's clock starts, a moment the ribbons look settled at. */
    const val TIME_OFFSET_SECONDS = 2.71f
    const val FRAMES_PER_SECOND = 30

    /** How many colours a palette has; the shader's `stops` is this long. */
    const val STOP_COUNT = 6

    /**
     * The owner's mask, as fractions of the height from the top: fully clear
     * down to [MASK_CLEAR_END], so the title sits on the plain page, and
     * fully there from [MASK_FULL_START].
     */
    const val MASK_CLEAR_END = 0.3f
    const val MASK_FULL_START = 0.6f

    /** From cold (the page itself) to hot, as a position and an sRGB hex. */
    val DarkPalette: List<Pair<Float, Int>> = listOf(
        0f to 0x000000, 0.25f to 0x173326, 0.45f to 0x3B6B52,
        0.62f to 0x8C3A5C, 0.8f to 0xD4699A, 1f to 0xF7C5DC,
    )
    val LightPalette: List<Pair<Float, Int>> = listOf(
        0f to 0xFFFFFF, 0.25f to 0xFBE6EF, 0.45f to 0xF2A9C8,
        0.62f to 0xD4699A, 0.8f to 0x5F8F74, 1f to 0x234A38,
    )

    val DarkStops: FloatArray = oklabStops(DarkPalette)
    val LightStops: FloatArray = oklabStops(LightPalette)

    fun stops(dark: Boolean): FloatArray = if (dark) DarkStops else LightStops

    /** Four floats a stop for the shader: OKLab L, a, b, then the position. */
    fun oklabStops(palette: List<Pair<Float, Int>>): FloatArray {
        require(palette.size == STOP_COUNT) { "The shader takes exactly $STOP_COUNT colours." }
        val out = FloatArray(palette.size * 4)
        palette.forEachIndexed { index, (position, hex) ->
            val lab = oklab(hex)
            out[index * 4] = lab[0].toFloat()
            out[index * 4 + 1] = lab[1].toFloat()
            out[index * 4 + 2] = lab[2].toFloat()
            out[index * 4 + 3] = position
        }
        return out
    }

    /** An sRGB hex colour as OKLab L, a, b. */
    fun oklab(hex: Int): DoubleArray {
        fun linear(channel: Int): Double {
            val c = channel / 255.0
            return if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        }
        val r = linear((hex shr 16) and 0xFF)
        val g = linear((hex shr 8) and 0xFF)
        val b = linear(hex and 0xFF)
        val l = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
        val m = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
        val s = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
        return doubleArrayOf(
            0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s,
            1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s,
            0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s,
        )
    }
}
