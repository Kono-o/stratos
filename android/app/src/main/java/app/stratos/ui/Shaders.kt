package app.stratos.ui

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.toArgb

/** Live shaders need Android 13. Older phones get the drawn visuals instead. */
val canShade = Build.VERSION.SDK_INT >= 33

/**
 * Drops of liquid metal that pull together and split with the music.
 * A sum of soft circles gives the outline; its slope gives the surface; a made-up sky in the skin's colours gives the reflection.
 */
private const val CHROME = """
uniform float2 size; uniform float time; uniform float4 beat; uniform float2 lean; uniform float spread;
layout(color) uniform half4 c0; layout(color) uniform half4 c1; layout(color) uniform half4 c2; layout(color) uniform half4 c3; layout(color) uniform half4 c4;
layout(color) uniform half4 base;

float drops(float2 p) {
    float f = 0.0;
    for (int i = 0; i < 7; i++) {
        float k = float(i);
        float b = i < 2 ? beat.x : (i < 4 ? beat.y : (i < 6 ? beat.z : beat.w));
        float orbit = (0.2 + 0.075 * k) * spread;
        float2 c = orbit * float2(sin(time * (0.23 + 0.05 * k) + k * 2.4), cos(time * (0.31 - 0.03 * k) + k * 1.7));
        if (i == 0) c *= 0.25;
        float r = (i == 0 ? 0.33 : 0.2 - 0.014 * k) * (0.74 + 0.3 * b);
        float2 d = p - c;
        f += r * r / (dot(d, d) + 0.012);
    }
    return f;
}

half3 sky(float3 n) {
    float y = n.y * 0.5 + 0.5 + 0.09 * sin(n.x * 3.2 + lean.x * 2.0 + time * 0.15) + lean.y * 0.12;
    half3 c = mix(c4.rgb, c3.rgb, smoothstep(0.0, 0.12, y));
    c = mix(c, c2.rgb, smoothstep(0.08, 0.32, y));
    c = mix(c, c0.rgb * 0.55, smoothstep(0.34, 0.5, y));
    c = mix(c, c1.rgb, smoothstep(0.5, 0.68, y));
    c = mix(c, c3.rgb, smoothstep(0.76, 0.92, y));
    return mix(c, c4.rgb, smoothstep(0.93, 1.0, y));
}

half4 main(float2 at) {
    float unit = min(size.x, size.y);
    float2 p = (at - size * 0.5) / unit * 1.25;
    float f = drops(p);
    float e = 0.008;
    float2 slope = float2(drops(p + float2(e, 0.0)) - f, drops(p + float2(0.0, e)) - f) / e;
    float edge = 1.0;
    float height = clamp(1.0 - edge / f, 0.0, 1.0);
    float lift = sqrt(height * (2.0 - height));
    float3 n = normalize(float3(-slope / (f * f) * 1.1 * (1.0 - lift * 0.55), 0.16 + lift));
    n = float3(-n.x, -n.y, n.z);
    half3 metal = sky(n);
    float rimLight = pow(1.0 - n.z, 2.2);
    metal += c3.rgb * rimLight * 0.35;
    float spot = pow(max(0.0, dot(n, normalize(float3(-0.35 - lean.x * 0.6, -0.6 + lean.y * 0.4, 0.75)))), 34.0);
    metal += half3(spot * 0.75);
    float inside = smoothstep(edge - 0.012 * length(slope), edge + 0.012 * length(slope) + 0.01, f);
    float halo = smoothstep(0.25, 1.0, f) * 0.3;
    half3 back = mix(base.rgb, c1.rgb, halo * (0.45 + beat.x * 0.7));
    return half4(mix(back, clamp(metal, 0.0, 1.0), inside), 1.0);
}
"""

@RequiresApi(33)
private class Metal {
    val shader = RuntimeShader(CHROME)
    val brush = ShaderBrush(shader)
}

/** Liquid metal filling the space. [spread] is how far apart the drops drift. */
@Composable
fun Chrome(meter: Meter, modifier: Modifier = Modifier, spread: () -> Float = { 1f }) {
    if (!canShade) {
        val beams = remember { Beams() }
        return Canvas(modifier) { meter.frame; beams.draw(this, meter) }
    }
    val metal = remember { Metal() }
    Canvas(modifier) {
        meter.frame
        val b = meter.bands
        fun part(from: Int, to: Int): Float { var sum = 0f; for (i in from until to) sum += b[i]; return sum / (to - from) }
        val s = Ink.skin
        metal.shader.run {
            setFloatUniform("size", size.width, size.height)
            setFloatUniform("time", meter.time * 1.6f)
            setFloatUniform("beat", part(0, 5), part(5, 11), part(11, 18), part(18, 24))
            setFloatUniform("lean", Tilt.x, Tilt.y)
            setFloatUniform("spread", spread())
            s.spectrum.forEachIndexed { i, c -> setColorUniform("c$i", c.toArgb()) }
            setColorUniform("base", s.glass.toArgb())
        }
        drawRect(metal.brush)
    }
}
