package vn.tp.yue.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.view.RoundedCorner
import android.view.View
import androidx.annotation.RequiresApi
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

/** What A Yue is doing; drives the aurora around the screen and the wave beside the status line. */
enum class AyueMode { IDLE, LISTENING, THINKING, SPEAKING }

/** Colours of A Yue's light, all derived from the active theme accent so every Yue skin keeps its own aurora. */
internal fun auroraColors(palette: YueTheme.Palette): IntArray {
    val hsv = FloatArray(3)
    Color.colorToHSV(palette.accent, hsv)
    fun tone(shift: Float, sat: Float, value: Float): Int =
        Color.HSVToColor(floatArrayOf((hsv[0] + shift + 360f) % 360f, sat, value))
    val sat = hsv[1].coerceIn(0.45f, 0.78f)
    return intArrayOf(
        tone(0f, sat, 0.96f),
        tone(36f, (sat * 0.92f).coerceAtMost(0.7f), 1f),
        tone(-34f, (sat * 0.85f).coerceAtMost(0.66f), 0.98f),
        tone(8f, 0.14f, 1f)
    )
}

/**
 * A Yue's light. On open a wave of colour rises from the bottom of the screen and runs up the
 * edges, then gathers into a soft halo around the sheet. While A Yue listens, thinks or speaks
 * the edges and the halo keep flowing. Android 13+ draws it with one AGSL shader; older versions
 * use gradients. At rest it is a still picture: no frames are requested.
 */
class YueAuroraView(context: Context) : View(context) {

    private val density = resources.displayMetrics.density
    private var mode = AyueMode.IDLE
    private var colors = IntArray(4) { Color.WHITE }

    private var sheet: View? = null
    /** Distance from the sheet's top to its visible top while it unfolds. */
    var sheetFold = 0f
    var sheetRadius = 0f
    /** The sheet fills the screen: light only the screen edges, on top of the content. */
    var fullscreen = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    private var openedAt = 0L
    private var durationScale = 1f
    private var lastFrame = 0L
    private var time = 0f
    private var speed = 1f
    private var edge = 0f
    private var halo = 0f
    private var rms = 0f
    private var rmsTarget = 0f

    private val card = RectF()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val aurora: Any? = if (Build.VERSION.SDK_INT >= 33) runCatching { AuroraShader() }.getOrNull() else null

    fun attachSheet(view: View) {
        sheet = view
    }

    fun setPalette(palette: YueTheme.Palette) {
        colors = auroraColors(palette)
        if (Build.VERSION.SDK_INT >= 33) (aurora as? AuroraShader)?.setColors(colors)
        invalidate()
    }

    /** Plays the rising wave. */
    fun open() {
        durationScale = if (Build.VERSION.SDK_INT >= 33) ValueAnimator.getDurationScale().coerceAtLeast(0.1f) else 1f
        openedAt = if (animationsOn()) SystemClock.uptimeMillis() else 0L
        lastFrame = 0L
        invalidate()
    }

    fun setMode(newMode: AyueMode) {
        if (mode == newMode) return
        mode = newMode
        if (newMode != AyueMode.LISTENING) rmsTarget = 0f
        lastFrame = 0L
        invalidate()
    }

    /** SpeechRecognizer levels usually span -2 to 10 dB. */
    fun updateRmsDb(db: Float) {
        rmsTarget = ((db + 2f) / 12f).coerceIn(0f, 1f)
    }

    private fun animationsOn(): Boolean =
        if (Build.VERSION.SDK_INT >= 26) ValueAnimator.areAnimatorsEnabled()
        else Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f

    private fun screenCorner(): Float {
        if (Build.VERSION.SDK_INT >= 31) {
            val c = rootWindowInsets?.getRoundedCorner(RoundedCorner.POSITION_BOTTOM_LEFT)
            if (c != null) return c.radius.toFloat()
        }
        return 0f
    }

    override fun onDraw(canvas: Canvas) {
        if (width == 0 || height == 0) return
        val now = SystemClock.uptimeMillis()
        val moving = animationsOn()
        val dt = if (lastFrame == 0L) 0.016f else ((now - lastFrame) / 1000f).coerceIn(0f, 0.05f)
        lastFrame = now

        val t = if (openedAt == 0L) 1f else ((now - openedAt) / (INTRO_MS * durationScale)).coerceIn(0f, 1f)
        if (t >= 1f) openedAt = 0L
        val intro = openedAt != 0L

        val (edgeGoal, haloGoal, speedGoal) = when (mode) {
            AyueMode.IDLE -> Triple(0f, 0.42f, 0.6f)
            AyueMode.LISTENING -> Triple(0.42f + 0.58f * rmsTarget, 0.72f + 0.28f * rmsTarget, 1.2f + rmsTarget)
            AyueMode.THINKING -> Triple(0.5f, 0.95f, 2.4f)
            AyueMode.SPEAKING -> Triple(0.4f, 0.8f, 1.1f)
        }
        if (moving) {
            val k = 1f - exp(-dt * 6f)
            edge += (edgeGoal - edge) * k
            halo += (haloGoal - halo) * k
            speed += (speedGoal - speed) * k
            rms += (rmsTarget - rms) * (1f - exp(-dt * 14f))
            time += dt * speed
        } else {
            edge = edgeGoal
            halo = haloGoal
        }

        // Wave front in screen heights: starts below the bottom edge, leaves over the top.
        val rise = YueMotion.STANDARD.getInterpolation((t / 0.72f).coerceAtMost(1f))
        val front = if (intro) 1.12f - 1.5f * rise else -0.4f
        val wash = if (intro) 0.62f * (1f - smooth(0.30f, 0.80f, t)) * smooth(0f, 0.08f, t) else 0f
        val introEdge = if (intro) 1f - smooth(0.55f, 1f, t) else 0f
        val edgeNow = maxOf(edge, introEdge)
        val haloNow = if (fullscreen) 0f else halo

        measureCard()
        if (Build.VERSION.SDK_INT >= 33 && aurora is AuroraShader && canvas.isHardwareAccelerated) {
            aurora.draw(canvas, front, wash, edgeNow, haloNow)
        } else {
            drawGradients(canvas, front, wash, edgeNow, haloNow)
        }

        val settled = abs(edge - edgeGoal) < 0.004f && abs(halo - haloGoal) < 0.004f
        if (moving && (intro || mode != AyueMode.IDLE || !settled)) postInvalidateOnAnimation()
    }

    private fun measureCard() {
        val v = sheet ?: return
        val l = v.left + v.translationX + v.pivotX * (1f - v.scaleX)
        val top = v.top + v.translationY + v.pivotY * (1f - v.scaleY)
        card.set(l, top + sheetFold * v.scaleY, l + v.width * v.scaleX, top + v.height * v.scaleY)
    }

    private fun smooth(a: Float, b: Float, x: Float): Float {
        val k = ((x - a) / (b - a)).coerceIn(0f, 1f)
        return k * k * (3f - 2f * k)
    }

    /** Android 12 and older: the same wave, edges and halo out of plain gradients. */
    private fun drawGradients(canvas: Canvas, front: Float, wash: Float, edgeNow: Float, haloNow: Float) {
        val w = width.toFloat()
        val h = height.toFloat()
        val sway = sin(time * 0.9f) * 0.5f + 0.5f
        val a = YueThemeBlend.mix(colors[0], colors[1], sway)
        val b = YueThemeBlend.mix(colors[2], colors[0], sway)
        paint.style = Paint.Style.FILL
        if (wash > 0.01f) {
            val y = front * h
            val half = h * 0.26f
            paint.shader = LinearGradient(
                0f, y - half, 0f, y + half,
                intArrayOf(Color.TRANSPARENT, alpha(a, wash), alpha(b, wash * 0.4f), Color.TRANSPARENT),
                floatArrayOf(0f, 0.45f, 0.7f, 1f), Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, y - half, w, y + half, paint)
        }
        if (edgeNow > 0.01f) {
            val band = 26f * density * (0.8f + 0.4f * rms)
            val top = (front * h).coerceIn(0f, h)
            fun strip(x0: Float, y0: Float, x1: Float, y1: Float, l: Float, t: Float, r: Float, bt: Float, c: Int) {
                paint.shader = LinearGradient(
                    x0, y0, x1, y1,
                    intArrayOf(alpha(c, edgeNow * 0.85f), alpha(c, edgeNow * 0.28f), Color.TRANSPARENT),
                    floatArrayOf(0f, 0.3f, 1f), Shader.TileMode.CLAMP
                )
                canvas.drawRect(l, t, r, bt, paint)
            }
            strip(0f, 0f, band, 0f, 0f, top, band, h, a)
            strip(w, 0f, w - band, 0f, w - band, top, w, h, b)
            strip(0f, h, 0f, h - band, 0f, h - band, w, h, b)
            if (top <= 0f) strip(0f, 0f, 0f, band, 0f, 0f, w, band, a)
        }
        if (haloNow > 0.01f && !card.isEmpty) {
            paint.style = Paint.Style.STROKE
            paint.shader = LinearGradient(card.left, card.top, card.right, card.bottom, intArrayOf(a, b, colors[3], a), null, Shader.TileMode.CLAMP)
            val steps = 9
            val step = 2.2f * density
            paint.strokeWidth = step + 0.5f
            for (i in 0 until steps) {
                val o = step * (i + 0.5f)
                paint.alpha = (255f * haloNow * 0.55f * exp(-i * 0.42f)).toInt().coerceIn(0, 255)
                canvas.drawRoundRect(card.left - o, card.top - o, card.right + o, card.bottom + o, sheetRadius + o, sheetRadius + o, paint)
            }
            paint.alpha = 255
        }
        paint.shader = null
    }

    private fun alpha(c: Int, a: Float): Int = YueTheme.withAlpha(c, (a * 255f).toInt().coerceIn(0, 255))

    @RequiresApi(33)
    private inner class AuroraShader {
        private val shader = RuntimeShader(AURORA_AGSL)
        private val fill = Paint().apply { this.shader = this@AuroraShader.shader }

        fun setColors(c: IntArray) {
            for (i in 0..3) shader.setColorUniform("uC$i", c[i])
        }

        fun draw(canvas: Canvas, front: Float, wash: Float, edge: Float, halo: Float) {
            if (wash < 0.004f && edge < 0.004f && halo < 0.004f) return
            shader.setFloatUniform("uSize", width.toFloat(), height.toFloat())
            shader.setFloatUniform("uTime", time)
            shader.setFloatUniform("uFront", front)
            shader.setFloatUniform("uWash", wash)
            shader.setFloatUniform("uEdge", edge)
            shader.setFloatUniform("uHalo", halo)
            shader.setFloatUniform("uDp", density * (1f + 0.35f * rms))
            shader.setFloatUniform("uCorner", screenCorner())
            shader.setFloatUniform("uCard", card.left, card.top, card.right, card.bottom)
            shader.setFloatUniform("uCardR", sheetRadius)
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), fill)
        }
    }

    private companion object {
        const val INTRO_MS = 1500f

        const val AURORA_AGSL = """
uniform float2 uSize;
uniform float uTime;
uniform float uFront;
uniform float uWash;
uniform float uEdge;
uniform float uHalo;
uniform float uDp;
uniform float uCorner;
uniform float4 uCard;
uniform float uCardR;
layout(color) uniform half4 uC0;
layout(color) uniform half4 uC1;
layout(color) uniform half4 uC2;
layout(color) uniform half4 uC3;

float box(float2 p, float2 c, float2 h, float r) {
    float2 q = abs(p - c) - h + r;
    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
}

half4 main(float2 p) {
    float2 uv = p / uSize;
    float edge = 0.0;
    float wash = 0.0;
    float halo = 0.0;

    if (uEdge > 0.004) {
        float d = max(-box(p, uSize * 0.5, uSize * 0.5, uCorner), 0.0);
        float flow = sin(uv.y * 5.0 - uTime * 1.7) + sin(uv.x * 4.0 + uv.y * 2.0 + uTime * 1.3);
        float lit = smoothstep(uFront - 0.02, uFront + 0.30, uv.y);
        float w = uDp * (14.0 + 4.5 * flow);
        edge = (exp(-d / w) * 0.72 + exp(-d * d / (uDp * uDp * 6.0)) * 0.28) * uEdge * lit;
    }
    if (uWash > 0.004) {
        float b = uv.y - uFront - 0.045 * sin(uv.x * 5.2 + uTime * 2.2) - 0.02 * sin(uv.x * 11.0 - uTime * 1.6);
        float crest = exp(-b * b / (b < 0.0 ? 0.010 : 0.055));
        wash = crest * uWash;
    }
    if (uHalo > 0.004) {
        float2 c = (uCard.xy + uCard.zw) * 0.5;
        float2 h = max((uCard.zw - uCard.xy) * 0.5, 1.0);
        float d = box(p, c, h, min(uCardR, min(h.x, h.y)));
        if (d > -uDp) {
            float o = max(d, 0.0);
            float run = 0.72 + 0.28 * sin(uv.x * 6.0 + uv.y * 9.0 - uTime * 2.2);
            halo = (exp(-o / (uDp * 15.0)) * 0.6 + exp(-o / (uDp * 2.4)) * 0.4) * run * uHalo;
        }
    }

    float a = 1.0 - (1.0 - min(edge, 1.0)) * (1.0 - wash) * (1.0 - halo);
    if (a < 0.004) { return half4(0.0); }

    float m1 = 0.5 + 0.5 * sin(uv.x * 3.1 + uTime * 0.9 + sin(uv.y * 2.6 - uTime * 0.6) * 1.5);
    float m2 = 0.5 + 0.5 * sin(uv.y * 3.7 - uTime * 0.7 + sin(uv.x * 3.3 + uTime * 0.5) * 1.3);
    float m3 = 0.5 + 0.5 * sin((uv.x + uv.y) * 4.2 + uTime * 1.1);
    half3 c = mix(mix(uC0.rgb, uC1.rgb, half(m1)), uC2.rgb, half(m2 * 0.75));
    c = mix(c, uC3.rgb, half(m3 * m3 * 0.35));

    // A little grain hides banding in the long fades.
    float n = fract(sin(dot(p, float2(12.9898, 78.233))) * 43758.5453) - 0.5;
    a = clamp(a + n * 0.012, 0.0, 1.0);
    return half4(c * half(a), half(a));
}
"""
    }
}

private object YueThemeBlend {
    fun mix(a: Int, b: Int, t: Float): Int = Color.rgb(
        (Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt(),
        (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt(),
        (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt()
    )
}

/** Small five-bar wave beside the status line while A Yue listens, thinks or speaks. */
class YueVoiceWaveView(context: Context) : View(context) {

    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var mode = AyueMode.IDLE
    private var level = 0f
    private var levelTarget = 0f
    private var colors = intArrayOf(Color.WHITE, Color.WHITE)

    init {
        visibility = GONE
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun setPalette(palette: YueTheme.Palette) {
        val aurora = auroraColors(palette)
        colors = intArrayOf(palette.accent, if (palette.isDark) aurora[1] else aurora[2])
        invalidate()
    }

    fun setMode(newMode: AyueMode) {
        if (mode == newMode) return
        mode = newMode
        levelTarget = 0f
        visibility = if (newMode == AyueMode.IDLE) GONE else VISIBLE
        invalidate()
    }

    fun updateRmsDb(db: Float) {
        levelTarget = ((db + 2f) / 12f).coerceIn(0f, 1f)
    }

    override fun onDraw(canvas: Canvas) {
        if (mode == AyueMode.IDLE || width == 0) return
        level += (levelTarget - level) * 0.22f
        val t = SystemClock.uptimeMillis() % 60_000L / 1000.0
        val (amp, rate) = when (mode) {
            AyueMode.LISTENING -> (0.22f + 0.78f * level) to 9.0
            AyueMode.THINKING -> 0.4f to 5.0
            else -> 0.7f to 7.0
        }
        val bar = 3f * density
        val gap = (width - BARS * bar) / (BARS - 1)
        val mid = height * 0.5f
        for (i in 0 until BARS) {
            val swing = (sin(t * rate - i * 2.0 * PI / BARS).toFloat() + 1f) * 0.5f
            val shape = 1f - abs(i - BARS / 2) * 0.2f
            val half = (bar + (height - bar) * amp * shape * (0.25f + 0.75f * swing)) * 0.5f
            paint.color = YueThemeBlend.mix(colors[0], colors[1], i / (BARS - 1f))
            val x = i * (bar + gap)
            canvas.drawRoundRect(x, mid - half, x + bar, mid + half, bar * 0.5f, bar * 0.5f, paint)
        }
        val on = Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled()
        if (on) postInvalidateOnAnimation()
    }

    private companion object {
        const val BARS = 5
    }
}
