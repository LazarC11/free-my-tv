package io.freemytv;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.os.Build;

import java.util.HashMap;
import java.util.Map;

/**
 * Liquid glass panels (Settings › Home screen › Glass): the background bent at the rim like a thick lens, its colours
 * split a little there, light just inside the edge, a rim light, a reflection on the top and a soft shadow.
 * An AGSL port of the clear glass of Liquid Glass UI (github.com/bilalgursen/liquid-glass, MIT, © 2026 Bilal
 * Abdullah Gürşen): its shader's rounded box, bevel, edge bend, inner shading, rim light, top reflection, caustic and
 * drop shadow, with its default values for clear glass. Left out: droplets, melting into other glass, frost, mirrors
 * and the pointer light. Android 13+ (RuntimeShader); elsewhere `available()` is false and the panels stay plain.
 */
final class LiquidGlass {
    private static final String AGSL =
        "uniform shader back;\n"
        + "uniform shader soft;\n"
        + "uniform float2 center;\n"     // the panel's middle, px
        + "uniform float2 size;\n"       // half its width and height, px
        + "uniform float radius;\n"      // its corner radius, px
        + "uniform float bandR;\n"       // corner radius of the shape the bend follows (>= radius)
        + "uniform float band;\n"        // how deep the bend goes in (0: as deep as the bevel's band)
        + "uniform float bevel;\n"       // the bevel's width, px
        + "uniform float refr;\n"        // the bend at the very edge, px
        + "uniform float u;\n"           // px per design unit (the library draws glass 120 units high)
        + "uniform float shiftY;\n"      // where the panel is on the screen: local y + shiftY
        + "uniform float gone;\n"        // scrolled down: the background is blurred and darkened this much
        + "uniform float3 tint;\n"
        + "uniform float tintAmt;\n"
        + "uniform float split;\n"       // how far apart the colours are read at the rim
        + "uniform float shadowOn;\n"
        + "uniform float alpha;\n"
        + "float roundRect(float2 p, float2 b, float r) {\n"
        + "  float2 q = abs(p) - b + r;\n"
        + "  return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;\n"
        + "}\n"
        + "float shape(float2 p) { return roundRect(p, size, radius); }\n"
        + "float fieldD(float2 p) { return roundRect(p, size, bandR); }\n"
        + "float height(float2 p) {\n"
        + "  float t = pow(clamp(-shape(p) / bevel, 0.0, 1.0), 1.0 / 1.4);\n"
        + "  return sqrt(1.0 - (1.0 - t) * (1.0 - t));\n"
        + "}\n"
        + "float dimf(float k) { return pow(clamp(k, 0.0, 1.0), 1.0 / 2.2); }\n"
        // What is behind at a point of the screen; `blur` 0 to 1 moves towards the soft copy.
        + "float3 page(float2 s, float blur) {\n"
        + "  float2 at = float2(s.x, s.y + shiftY);\n"
        + "  float3 sharp = back.eval(at).rgb;\n"
        + "  float3 blurred = soft.eval(at).rgb;\n"
        + "  return mix(sharp, blurred, max(blur, gone)) * (1.0 - 0.5 * gone);\n"
        + "}\n"
        + "half4 main(float2 p) {\n"
        + "  float2 local = p - center;\n"
        + "  float dist = shape(local);\n"
        + "  float ny = local.y / size.y;\n"
        + "  float nx = local.x / size.x;\n"
        // Drop shadow: tight + ambient, kept near the glass.
        + "  float shA = 0.0;\n"
        + "  if (shadowOn > 0.5) {\n"
        + "    float soft2 = 20.4 * u, off = 11.0 * u;\n"
        + "    float vFade = smoothstep(-0.1, 0.9, ny) * 0.92 + 0.08;\n"
        + "    float outside = smoothstep(-4.0 * u, 14.0 * u, dist);\n"
        + "    float nearS = 1.0 - smoothstep(-6.0 * u, soft2, shape(local - float2(0.0, off)));\n"
        + "    float farS = 1.0 - smoothstep(-10.0 * u, soft2 * 1.5, shape(local - float2(0.0, off * 1.6)));\n"
        + "    float sh = clamp((nearS + farS) * 0.066 * vFade * outside, 0.0, 0.85);\n"
        + "    shA = 1.0 - dimf(1.0 - sh);\n"
        + "  }\n"
        + "  float mask = 1.0 - smoothstep(-0.75, 0.75, dist);\n"
        + "  if (mask <= 0.0) return half4(0.0, 0.0, 0.0, shA * alpha);\n"
        // Surface normal from the bevel's height.
        + "  float e = 1.25 * u;\n"
        + "  float h = height(local);\n"
        + "  float2 grad = float2(height(local + float2(e, 0.0)) - h, height(local + float2(0.0, e)) - h) / e;\n"
        + "  float3 normal = normalize(float3(-grad * 42.0 * u, 1.0));\n"
        + "  float depth = clamp(1.0 - h, 0.0, 1.0);\n"
        + "  float edge = 1.0 - smoothstep(0.0, bevel * 0.35, -dist);\n"
        + "  float2 dir = normalize(float2(shape(local + float2(e, 0.0)) - dist, shape(local + float2(0.0, e)) - dist) + 1e-6);\n"
        // The bend: inwards at the rim, along a shape whose corners are at least as round as the bend is deep.
        + "  float bendEdge = edge;\n"
        + "  float2 bendDir = dir;\n"
        + "  if (band > 0.0) {\n"
        + "    float fd = fieldD(local);\n"
        + "    bendDir = normalize(float2(fieldD(local + float2(e, 0.0)) - fd, fieldD(local + float2(0.0, e)) - fd) + 1e-6);\n"
        + "    bendEdge = 1.0 - smoothstep(0.0, band, -fd);\n"
        + "  }\n"
        + "  float2 bend = -bendDir * refr * pow(bendEdge, 1.6);\n"
        + "  float blur = 0.6 * pow(bendEdge, 1.3);\n"
        + "  float2 at = center + local;\n"
        + "  float3 glass = float3(page(at + bend * (1.0 + split), blur).r, page(at + bend, blur).g,\n"
        + "      page(at + bend * (1.0 - split), blur).b);\n"
        // Top reflection, then the tint (Transparency).
        + "  float top = (1.0 - smoothstep(-0.05, 0.75, ny)) * (1.0 - nx * 0.12) * 0.18 + 0.02;\n"
        + "  glass *= pow(clamp(1.0 - float3(1.0, 1.0, 0.72) * top, 0.0, 1.0), float3(1.0 / 2.2));\n"
        + "  glass = mix(glass, tint, tintAmt);\n"
        // Inner shading: just inside the rim, a wide band on the left, a deep ring.
        + "  float up = clamp(-dir.y, 0.0, 1.0), right = clamp(dir.x, 0.0, 1.0);\n"
        + "  float left = clamp(-dir.x, 0.0, 1.0), down = clamp(dir.y, 0.0, 1.0);\n"
        + "  float innerBand = smoothstep(bevel * -0.19, bevel * -0.024, dist);\n"
        + "  glass *= dimf(1.0 - innerBand * (up + left * 0.6 + right * 0.3 + down * 0.15) * 0.22);\n"
        + "  float deepBand = smoothstep(bevel * -0.73, bevel * -0.13, dist);\n"
        + "  glass *= dimf(1.0 - deepBand * left * 0.2);\n"
        + "  float hx = (dist + bevel * 0.45) / (bevel * 0.26);\n"
        + "  glass *= dimf(1.0 - exp(-hx * hx) * (right * 0.9 + up * 0.5 + left * 0.4 + down * 0.3) * 0.15);\n"
        // Rim light and fresnel.
        + "  float fresnel = pow(clamp(1.0 - normal.z, 0.0, 1.0), 6.0);\n"
        + "  float rimW = max(1.1, u);\n"
        + "  float rimLine = 1.0 - smoothstep(0.0, rimW * 1.6, abs(dist + rimW * 1.8));\n"
        + "  float fy = local.y / (30.0 * u);\n"
        + "  float studio = right * right * exp(-fy * fy) * 0.9 + down * down * 0.2 + left * left * 0.55;\n"
        + "  float3 rimCol = mix(float3(1.0), float3(0.6), left * 0.85);\n"
        + "  glass += rimCol * (rimLine * studio * 0.55 + fresnel * right * 0.02);\n"
        // Caustic: warm light gathering inside the bottom edge.
        + "  glass += float3(1.0, 0.92, 0.86) * smoothstep(0.72, 0.98, depth) * down * 0.08;\n"
        + "  float4 col = mix(float4(0.0, 0.0, 0.0, shA), float4(clamp(glass, 0.0, 1.0), 1.0), mask);\n"
        + "  return half4(col * alpha);\n"
        + "}\n";

    private static Boolean works;

    /** Android 13+ with a shader that compiles here. */
    static boolean available() {
        if (works == null) {
            works = false;
            if (Build.VERSION.SDK_INT >= 33) {
                try {
                    new RuntimeShader(AGSL);
                    works = true;
                } catch (RuntimeException e) {
                    AppLog.w("liquid glass: " + e.getMessage());
                }
            }
        }
        return works;
    }

    private final RuntimeShader shader;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Map<Bitmap, BitmapShader> shaders = new HashMap<>();
    private final Matrix matrix = new Matrix();
    private final RectF area = new RectF();

    LiquidGlass() {
        shader = new RuntimeShader(AGSL);
        paint.setShader(shader);
    }

    /**
     * The panel at `rect` over `bg` (filling `screenW` × `screenH`; `soft`: its blurred copy, or null). The canvas is
     * moved `shiftY` down from the screen (-scroll); `gone`: how far the background has blurred and darkened for the
     * rows below. `tint` and `tintAmt` darken it for the text on it.
     */
    void draw(Canvas c, RectF rect, float radius, Bitmap bg, Bitmap soft, int screenW, int screenH, float k,
              float shiftY, float gone, int tint, float tintAmt, boolean shadow, float alpha) {
        float hx = rect.width() / 2, hy = rect.height() / 2, r = Math.min(radius, Math.min(hx, hy));
        // The library's glass is 120 units high; large panels keep a button's bend (a unit at most 1.2 px at 1080p).
        float u = Math.min(Math.min(hx, hy) * 2 / 120f, 1.2f * k);
        float bevel = Math.min(50.4f * u, Math.min(hx, hy));
        boolean pill = r >= Math.min(hx, hy) - 0.5f;
        float band = pill ? 0 : bevel * 0.35f;
        shader.setInputShader("back", shaderOf(bg, screenW, screenH));
        shader.setInputShader("soft", shaderOf(soft != null ? soft : bg, screenW, screenH));
        shader.setFloatUniform("center", rect.centerX(), rect.centerY());
        shader.setFloatUniform("size", hx, hy);
        shader.setFloatUniform("radius", r);
        shader.setFloatUniform("bandR", Math.max(r, band));
        shader.setFloatUniform("band", band);
        shader.setFloatUniform("bevel", Math.max(2, bevel));
        shader.setFloatUniform("refr", 44 * u);
        shader.setFloatUniform("u", u);
        shader.setFloatUniform("shiftY", shiftY);
        shader.setFloatUniform("gone", gone);
        shader.setFloatUniform("tint", ((tint >> 16) & 255) / 255f, ((tint >> 8) & 255) / 255f, (tint & 255) / 255f);
        shader.setFloatUniform("tintAmt", tintAmt);
        shader.setFloatUniform("split", 0.12f * 0.35f);
        shader.setFloatUniform("shadowOn", shadow ? 1 : 0);
        shader.setFloatUniform("alpha", alpha);
        // Room around the glass for its shadow.
        float pad = shadow ? 52 * u : 2;
        area.set(rect.left - pad, rect.top - pad, rect.right + pad, rect.bottom + pad + (shadow ? 18 * u : 0));
        c.drawRect(area, paint);
    }

    /** One shader per bitmap (the background, the next one fading in, their soft copies), made once. */
    private BitmapShader shaderOf(Bitmap b, int screenW, int screenH) {
        BitmapShader s = shaders.get(b);
        if (s == null) {
            if (shaders.size() > 6) shaders.clear();
            s = new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            s.setFilterMode(BitmapShader.FILTER_MODE_LINEAR);
            shaders.put(b, s);
        }
        matrix.setScale(screenW / (float) b.getWidth(), screenH / (float) b.getHeight());
        s.setLocalMatrix(matrix);
        return s;
    }
}
