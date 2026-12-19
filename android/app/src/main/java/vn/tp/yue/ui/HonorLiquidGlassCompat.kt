package vn.tp.yue.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.res.Resources
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Outline
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.Window
import android.view.WindowManager
import android.webkit.WebView
import android.widget.FrameLayout
import java.util.WeakHashMap

/**
 * Yue Liquid Glass & Frost Glass engine (inspired by MeeTube/Kyant AGSL Backdrop + MagicOS 11 window blur):
 * - In-window views (`API 31+` RenderNode + `API 33+` AGSL `RuntimeShader` lens refraction & RGB dispersion):
 *   records sibling backdrop views behind the bar/pill, blurs (`1.5dp`), bends edges (`20dp` depth, `26dp` strength),
 *   and overlays a specular glass rim.
 * - Dialog / Bottom Sheet windows (`API 31+`): real MagicOS `FLAG_BLUR_BEHIND` blurring the live webpage behind.
 */
interface GlassBackdropSource {
    fun getGlassSourceNode(): RenderNode?
}

object HonorLiquidGlassCompat {

    private const val CLS_MATERIAL_MANAGER = "com.hihonor.android.graphics.material.HnMaterialManager"
    private const val CLS_LIQUID_GLASS_MATERIAL = "com.hihonor.android.graphics.material.HnLiquidGlassMaterial"
    private const val CLS_GLASS_PARAM_EX = "com.hihonor.android.graphics.material.atomiceffect.GlassParamEx"
    private const val CLS_VISUAL_EFFECT_LAYOUT = "com.hihonor.uikit.transparency.api.HnVisualEffectLayout"
    private const val CLS_VISUAL_EFFECT = "com.hihonor.uikit.transparency.api.HnVisualEffect"
    private const val CLS_GLASS_EFFECT = "com.hihonor.uikit.transparency.api.HnGlassEffect"
    private const val CLS_MATERIAL_TYPE = "com.hihonor.uikit.transparency.api.HnMaterialType"
    private const val CLS_TRANSPARENCY_COMPAT_API = "com.hihonor.uikit.transparency.api.TransparencyCompat"
    private const val CLS_TRANSPARENCY_COMPAT = "com.hihonor.uikit.transparency.TransparencyCompat"

    enum class GlassStyle {
        LIQUID, // AGSL refractive lens + RGB dispersion + specular rim
        FROST   // Frosted translucent surface
    }

    data class Capability(
        val isHonorDevice: Boolean,
        val hasMaterialManager: Boolean,
        val hasLiquidGlassMaterial: Boolean,
        val hasGlassParamEx: Boolean,
        val hasVisualEffectLayout: Boolean,
        val hasGlassEffect: Boolean,
        val hasTransparencyCompat: Boolean,
        val transparencyMode: Int,
        val supportsTransparencyView: Boolean,
        val supportsHardwareBlur: Boolean
    ) {
        val hasRealHonorSdk: Boolean
            get() = (hasMaterialManager && hasLiquidGlassMaterial) ||
                (hasVisualEffectLayout && hasGlassEffect) ||
                supportsTransparencyView || transparencyMode >= 3

        val isSupported: Boolean
            get() = hasRealHonorSdk || supportsHardwareBlur
    }

    @Volatile
    private var cachedCap: Capability? = null

    fun probe(ctx: Context): Capability {
        cachedCap?.let { return it }
        val manufacturer = Build.MANUFACTURER.orEmpty()
        val brand = Build.BRAND.orEmpty()
        val isHonor = manufacturer.contains("HONOR", true) || brand.contains("HONOR", true)

        val hasMatMgr = hasClass(CLS_MATERIAL_MANAGER)
        val hasLiquid = hasClass(CLS_LIQUID_GLASS_MATERIAL)
        val hasParamEx = hasClass(CLS_GLASS_PARAM_EX)
        val hasVisualLayout = hasClass(CLS_VISUAL_EFFECT_LAYOUT)
        val hasGlassEff = hasClass(CLS_GLASS_EFFECT)
        val compatClass = loadClassOrNull(CLS_TRANSPARENCY_COMPAT_API) ?: loadClassOrNull(CLS_TRANSPARENCY_COMPAT)
        val mode = readHonorTransparencyMode(ctx)
        val supportsView = invokeTransparencySupport(compatClass, ctx)

        return Capability(
            isHonorDevice = isHonor,
            hasMaterialManager = hasMatMgr,
            hasLiquidGlassMaterial = hasLiquid,
            hasGlassParamEx = hasParamEx,
            hasVisualEffectLayout = hasVisualLayout,
            hasGlassEffect = hasGlassEff,
            hasTransparencyCompat = compatClass != null,
            transparencyMode = mode,
            supportsTransparencyView = supportsView,
            supportsHardwareBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        ).also { cachedCap = it }
    }

    fun wrapWithVisualEffectLayout(
        ctx: Context,
        child: View,
        cornerRadiusDp: Float,
        isDark: Boolean
    ): View = child

    fun applyToolbarGlass(
        ctx: Context,
        target: View,
        baseColor: Int,
        isDark: Boolean,
        alpha: Int = 204,
        cornerRadiusDp: Float = 0f,
        blurRadius: Int = 24,
        style: GlassStyle = GlassStyle.FROST
    ) {
        if (Build.VERSION.SDK_INT >= 23) {
            target.foreground = null
        }
        val rPx = if (cornerRadiusDp > 0f) YueTheme.dpF(ctx, cornerRadiusDp) else 0f
        val isLiquid = style == GlassStyle.LIQUID
        val effAlpha = alpha.coerceIn(110, 255) / 255f
        val tintAlpha = if (isLiquid) {
            (effAlpha * if (isDark) 0.44f else 0.36f).coerceIn(0.18f, 0.56f)
        } else {
            (effAlpha * if (isDark) 0.54f else 0.46f).coerceIn(0.24f, 0.68f)
        }
        val staticAlpha = if (isLiquid) {
            (effAlpha * if (isDark) 1.00f else 1.04f).coerceIn(0.74f, 0.90f)
        } else {
            (effAlpha * if (isDark) 1.04f else 1.08f).coerceIn(0.80f, 0.94f)
        }
        val effBlurDp = (blurRadius.coerceIn(6, 48) / 3f).coerceIn(4f, 16f)
        val clearOverlay = makeOverlayDrawable(ctx, baseColor, cornerRadiusDp, isDark, tintAlpha, withStroke = false)
        val staticFallback = makeOverlayDrawable(
            ctx,
            baseColor,
            cornerRadiusDp,
            isDark,
            staticAlpha,
            withStroke = cornerRadiusDp > 0f
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            target.background = LiquidBackdropDrawable(
                host = target,
                overlay = clearOverlay,
                staticGlass = staticFallback,
                radius = rPx,
                density = ctx.resources.displayMetrics.density,
                blurDp = effBlurDp,
                isLiquid = isLiquid
            )
        } else {
            target.background = staticFallback
        }
        target.clipToOutline = cornerRadiusDp > 0f
    }

    private fun makeOverlayDrawable(
        ctx: Context,
        baseColor: Int,
        cornerRadiusDp: Float,
        isDark: Boolean,
        opacity: Float,
        withStroke: Boolean = true
    ): GradientDrawable {
        val a = (opacity.coerceIn(0.04f, 0.95f) * 255f).toInt()
        val topTint = YueTheme.withAlpha(if (isDark) baseColor else 0xFFFFFFFF.toInt(), a)
        val botTint = YueTheme.withAlpha(baseColor, (a * 0.9f).toInt())
        return GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(topTint, botTint)).apply {
            if (cornerRadiusDp > 0f) cornerRadius = YueTheme.dpF(ctx, cornerRadiusDp)
            if (withStroke) {
                val stroke = if (isDark) 0x44FFFFFF else 0xCCFFFFFF.toInt()
                setStroke(YueTheme.dp(ctx, 1f).coerceAtLeast(1), stroke)
            }
        }
    }

    /** Applies Honor Liquid or Frost Glass onto any app card/panel when active theme enables `honorLiquidGlass`. */
    fun applyGlassIfActive(
        ctx: Context,
        target: View,
        baseColor: Int,
        isDark: Boolean,
        cornerRadiusDp: Float = 16f,
        style: GlassStyle = GlassStyle.FROST
    ): Boolean {
        val skin = YueThemeEngine.activeSkin(ctx)
        if (skin?.honorLiquidGlass != true) return false
        applyToolbarGlass(
            ctx = ctx,
            target = target,
            baseColor = baseColor,
            isDark = isDark,
            alpha = if (style == GlassStyle.FROST) skin.toolbarAlpha.coerceAtLeast(210) else skin.toolbarAlpha,
            cornerRadiusDp = cornerRadiusDp,
            blurRadius = skin.blurRadius.takeIf { it > 0 } ?: 32,
            style = style
        )
        return true
    }

    fun rimDrawable(ctx: Context, cornerRadiusDp: Float): Drawable {
        val density = ctx.resources.displayMetrics.density
        val cornerPx = cornerRadiusDp * density
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = density
            maskFilter = android.graphics.BlurMaskFilter(0.25f * density, android.graphics.BlurMaskFilter.Blur.NORMAL)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                blendMode = android.graphics.BlendMode.PLUS
            }
        }
        val rect = RectF()
        val hlShader = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            MeeTubeGlassShaders.createHighlight()
        } else null
        return object : Drawable() {
            override fun onBoundsChange(bounds: Rect) {
                rect.set(bounds)
                val w = bounds.width()
                val h = bounds.height()
                if (w <= 0 || h <= 0) {
                    paint.shader = null
                    return
                }
                val r = minOf(cornerPx, minOf(w, h) / 2f)
                paint.shader = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && hlShader != null) {
                    MeeTubeGlassShaders.updateHighlight(hlShader, w, h, r)
                    hlShader
                } else {
                    android.graphics.LinearGradient(
                        0f, 0f, 0f, h.toFloat(),
                        intArrayOf(0x66FFFFFF, 0x14FFFFFF, 0x0AFFFFFF, 0x2EFFFFFF),
                        floatArrayOf(0f, 0.35f, 0.7f, 1f),
                        Shader.TileMode.CLAMP
                    )
                }
            }

            override fun draw(canvas: Canvas) {
                if (paint.shader != null) {
                    canvas.drawRoundRect(rect, cornerPx, cornerPx, paint)
                }
            }

            override fun setAlpha(alpha: Int) {
                paint.alpha = alpha
            }

            override fun setColorFilter(colorFilter: ColorFilter?) {
                paint.colorFilter = colorFilter
            }

            @Deprecated("Deprecated in Java")
            override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
        }
    }

    fun applyDialogCardGlass(
        act: Activity,
        target: View,
        baseColor: Int,
        isDark: Boolean,
        cornerRadiusDp: Float = 24f
    ): Boolean {
        val skin = YueThemeEngine.activeSkin(act)
        if (skin?.honorLiquidGlass != true) return false
        val rPx = YueTheme.dpF(act, cornerRadiusDp)
        val effAlpha = skin.toolbarAlpha.coerceIn(110, 255) / 255f
        val effBlurDp = (skin.blurRadius.takeIf { it > 0 }?.coerceIn(6, 48) ?: 36) / 3f
        val tintAlpha = (effAlpha * if (isDark) 0.50f else 0.44f).coerceIn(0.28f, 0.62f)
        val clearOverlay = makeOverlayDrawable(act, baseColor, cornerRadiusDp, isDark, tintAlpha, withStroke = false)
        val staticFallback = makeOverlayDrawable(
            act,
            baseColor,
            cornerRadiusDp,
            isDark,
            if (isDark) 0.80f else 0.86f,
            withStroke = true
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val contentRoot = act.findViewById<View>(android.R.id.content) ?: act.window?.decorView
            target.background = DialogLiquidBackdropDrawable(
                host = target,
                sourceRoot = contentRoot,
                overlay = clearOverlay,
                staticGlass = staticFallback,
                radius = rPx,
                density = act.resources.displayMetrics.density,
                blurDp = effBlurDp.coerceIn(6f, 16f)
            )
        } else {
            target.background = staticFallback
        }
        target.clipToOutline = cornerRadiusDp > 0f
        return true
    }

    fun glassButtonDrawable(ctx: Context, cornerRadiusDp: Float, isDark: Boolean): Drawable {
        val fill = if (isDark) 0x2AFFFFFF else 0x52FFFFFF
        val stroke = if (isDark) 0x40FFFFFF else 0xA8FFFFFF.toInt()
        return YueTheme.ripple(ctx, fill, cornerRadiusDp, isDark, stroke, 0.9f)
    }

    fun clearGlass(target: View) {
        LiquidSync.detach(target)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { target.setRenderEffect(null) }
        }
        target.clipToOutline = false
    }

    fun applyWindowGlassIfSupported(window: Window?, enable: Boolean, blurRadius: Int = 32) {
        if (window == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        try {
            if (enable) {
                window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                window.attributes = window.attributes.apply {
                    blurBehindRadius = blurRadius.coerceIn(8, 80)
                }
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                window.attributes = window.attributes.apply {
                    blurBehindRadius = 0
                }
            }
        } catch (_: Throwable) {}
    }

    fun applyWindowGlassIfSupported(activity: Activity, enable: Boolean, blurRadius: Int = 32) {
        applyWindowGlassIfSupported(activity.window, enable, blurRadius)
    }

    private fun readHonorTransparencyMode(ctx: Context): Int {
        return try {
            val res = ctx.packageManager.getResourcesForApplication("androidhnext")
            val id = res.getIdentifier("launcher_transparency_mode", "integer", "androidhnext")
            if (id != 0) res.getInteger(id) else -1
        } catch (_: Throwable) {
            try {
                val res = Resources.getSystem()
                val id = res.getIdentifier("launcher_transparency_mode", "integer", "androidhnext")
                if (id != 0) res.getInteger(id) else -1
            } catch (_: Throwable) {
                -1
            }
        }
    }

    private fun invokeTransparencySupport(cls: Class<*>?, ctx: Context): Boolean {
        if (cls == null) return false
        return runCatching {
            cls.getMethod("isSupportTransparencyView", Context::class.java).invoke(null, ctx) as? Boolean
        }.getOrNull()
            ?: runCatching {
                cls.getMethod("isSupportTransparencyView").invoke(null) as? Boolean
            }.getOrNull()
            ?: false
    }

    private fun hasClass(name: String): Boolean = loadClassOrNull(name) != null

    private fun loadClassOrNull(name: String): Class<*>? =
        runCatching { Class.forName(name, false, HonorLiquidGlassCompat::class.java.classLoader) }.getOrNull()
}

private object LiquidSync {
    private val handler = Handler(Looper.getMainLooper())
    private val targets = java.util.WeakHashMap<View, LiquidBackdropDrawable>()
    private val observers = WeakHashMap<ViewTreeObserver, Boolean>()
    private var lastFire = 0L
    private var pending = false
    @Volatile
    var isRecording = false

    private val scrollListener = ViewTreeObserver.OnScrollChangedListener {
        if (isRecording) return@OnScrollChangedListener
        val now = SystemClock.uptimeMillis()
        if (now - lastFire < 32L) return@OnScrollChangedListener
        // Skip scheduling entirely when no visible target is actually using a live backdrop (e.g. while browsing a webpage)
        var anyLive = false
        for ((host, drawable) in targets) {
            if (host.isAttachedToWindow && host.isShown && drawable.needsLiveScrollRefresh()) {
                anyLive = true
                break
            }
        }
        if (anyLive) schedule()
    }

    private val run = Runnable {
        pending = false
        fire()
    }

    private fun schedule() {
        if (pending) return
        pending = true
        handler.postDelayed(run, 16L)
    }

    private fun fire() {
        lastFire = SystemClock.uptimeMillis()
        for ((host, drawable) in targets) {
            if (host.isAttachedToWindow && host.isShown && drawable.needsLiveScrollRefresh()) {
                host.invalidate()
            }
        }
    }

    fun attach(host: View, drawable: LiquidBackdropDrawable) {
        targets[host] = drawable
        val vto = host.viewTreeObserver
        if (vto.isAlive && !observers.containsKey(vto)) {
            observers[vto] = true
            vto.addOnScrollChangedListener(scrollListener)
        }
    }

    fun detach(host: View) {
        targets.remove(host)
    }
}

@SuppressLint("NewApi")
private class LiquidBackdropDrawable(
    private val host: View,
    private val overlay: Drawable,
    private val staticGlass: Drawable,
    private val radius: Float,
    private val density: Float,
    private val blurDp: Float,
    private val isLiquid: Boolean
) : Drawable() {

    private val node = RenderNode("yue-liquid")
    private val clip = Path()
    private val loc = IntArray(2)
    private val srcLoc = IntArray(2)
    private val rimRect = RectF()
    private val noisePaint = android.graphics.Paint().apply {
        shader = android.graphics.BitmapShader(
            MeeTubeGlassShaders.noiseBitmap(),
            Shader.TileMode.REPEAT,
            Shader.TileMode.REPEAT
        )
        alpha = 10
    }
    private val rimPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE
        strokeWidth = density
        maskFilter = android.graphics.BlurMaskFilter(0.25f * density, android.graphics.BlurMaskFilter.Blur.NORMAL)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            blendMode = android.graphics.BlendMode.PLUS
        }
    }

    private var sources: List<View> = emptyList()
    private var backdropParent: ViewGroup? = null
    private var effectW = -1
    private var effectH = -1
    private var webBehind = false
    private var lensShader: RuntimeShader? = null
    private var highlightShader: RuntimeShader? = null

    private val attachListener = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) {
            LiquidSync.attach(host, this@LiquidBackdropDrawable)
        }

        override fun onViewDetachedFromWindow(v: View) {
            LiquidSync.detach(host)
        }
    }

    init {
        host.addOnAttachStateChangeListener(attachListener)
        if (host.isAttachedToWindow) LiquidSync.attach(host, this)
    }

    private fun effectiveRadius(w: Int, h: Int): Float =
        minOf(radius, minOf(w, h) / 2f)

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        val w = bounds.width()
        val h = bounds.height()
        val r = effectiveRadius(w, h)
        clip.reset()
        clip.addRoundRect(RectF(bounds), r, r, Path.Direction.CW)
        rimRect.set(bounds)
        effectW = -1
        effectH = -1
        overlay.setBounds(bounds)
        staticGlass.setBounds(bounds)
        if (isLiquid && w > 0 && h > 0) {
            rimPaint.shader = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val hl = highlightShader ?: MeeTubeGlassShaders.createHighlight().also { highlightShader = it }
                MeeTubeGlassShaders.updateHighlight(hl, w, h, r)
                hl
            } else {
                android.graphics.LinearGradient(
                    0f, 0f, 0f, h.toFloat(),
                    intArrayOf(0x66FFFFFF, 0x14FFFFFF, 0x0AFFFFFF, 0x2EFFFFFF),
                    floatArrayOf(0f, 0.35f, 0.7f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
        }
    }

    override fun draw(canvas: Canvas) {
        val w = bounds.width()
        val h = bounds.height()
        if (w <= 0 || h <= 0) return
        val r = effectiveRadius(w, h)
        val save = canvas.save()
        if (r > 0f) canvas.clipPath(clip)
        if (canvas.isHardwareAccelerated && !isWebBehind()) {
            var drew = false
            try {
                drew = drawBackdrop(canvas, w, h, r)
            } catch (_: Throwable) {}
            if (drew) overlay.draw(canvas) else staticGlass.draw(canvas)
        } else {
            staticGlass.draw(canvas)
        }
        if (isLiquid) {
            canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), noisePaint)
            if (rimPaint.shader != null) {
                canvas.drawRoundRect(rimRect, r, r, rimPaint)
            }
        }
        canvas.restoreToCount(save)
    }

    private fun drawBackdrop(canvas: Canvas, w: Int, h: Int, r: Float): Boolean {
        val list = resolveSources()
        if (list.isEmpty()) return false

        // Double-check live WebView right before recording so we never capture a transitioning WebView into a RenderNode.
        if (list.any { containsLiveWeb(it, 0) }) return false

        host.getLocationInWindow(loc)
        if (w != effectW || h != effectH) rebuildEffect(w, h, r)

        node.setPosition(0, 0, w, h)
        LiquidSync.isRecording = true
        val rec = node.beginRecording(w, h)
        try {
            val par = backdropParent
            val pbg = par?.background
            if (par != null && pbg != null && par.isAttachedToWindow) {
                par.getLocationInWindow(srcLoc)
                val sv = rec.save()
                rec.translate((srcLoc[0] - loc[0]).toFloat(), (srcLoc[1] - loc[1]).toFloat())
                pbg.setBounds(0, 0, par.width, par.height)
                pbg.draw(rec)
                rec.restoreToCount(sv)
            }
            for (s in list) {
                if (s.visibility != View.VISIBLE || !s.isAttachedToWindow) continue
                if (s.width <= 0 || s.height <= 0) continue
                s.getLocationInWindow(srcLoc)
                val save = rec.save()
                rec.translate((srcLoc[0] - loc[0]).toFloat(), (srcLoc[1] - loc[1]).toFloat())
                val srcNode = (s as? GlassBackdropSource)?.getGlassSourceNode()
                if (srcNode != null) {
                    rec.drawRenderNode(srcNode)
                } else {
                    s.draw(rec)
                }
                rec.restoreToCount(save)
            }
        } finally {
            node.endRecording()
            LiquidSync.isRecording = false
        }

        canvas.drawRenderNode(node)
        return true
    }

    private fun rebuildEffect(w: Int, h: Int, r: Float) {
        effectW = w
        effectH = h
        val blurPx = (blurDp * density).coerceAtLeast(0.5f)
        val saturate = android.graphics.ColorMatrix().apply { setSaturation(1.5f) }
        val frost = RenderEffect.createBlurEffect(
            blurPx,
            blurPx,
            RenderEffect.createColorFilterEffect(android.graphics.ColorMatrixColorFilter(saturate)),
            Shader.TileMode.CLAMP
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && isLiquid) {
            val lens = lensShader ?: MeeTubeGlassShaders.createLens().also { lensShader = it }
            node.setRenderEffect(MeeTubeGlassShaders.chainLens(lens, frost, w, h, r, density))
        } else {
            node.setRenderEffect(frost)
        }
    }

    fun needsLiveScrollRefresh(): Boolean = !isWebBehind()

    private fun isWebBehind(): Boolean {
        val list = resolveSources()
        if (list.isEmpty()) return true
        // Never serve a stale `false` across NTP -> WebView transitions (causes initial page-load jank).
        val nowWeb = list.any { containsLiveWeb(it, 0) }
        webBehind = nowWeb
        return nowWeb
    }

    private fun containsLiveWeb(v: View, depth: Int): Boolean {
        if (v.visibility != View.VISIBLE) return false
        if (v is WebView) return true
        if (depth >= 8 || v !is ViewGroup) return false
        for (i in 0 until v.childCount) {
            if (containsLiveWeb(v.getChildAt(i), depth + 1)) return true
        }
        return false
    }

    private fun resolveSources(): List<View> {
        if (sources.isNotEmpty() && sources.all { it.isAttachedToWindow }) return sources
        var v: View = host
        while (true) {
            val p = v.parent as? ViewGroup ?: return emptyList()
            if (p is FrameLayout && p.childCount >= 2) {
                val idx = p.indexOfChild(v)
                if (idx > 0) {
                    val list = ArrayList<View>(idx)
                    for (i in 0 until idx) list.add(p.getChildAt(i))
                    backdropParent = p
                    sources = list
                    return list
                }
            }
            v = p
        }
    }

    override fun setAlpha(alpha: Int) {
        overlay.alpha = alpha
        staticGlass.alpha = alpha
        node.setAlpha(alpha / 255f)
        invalidateSelf()
    }

    override fun getAlpha(): Int = overlay.alpha

    override fun getOutline(outline: Outline) {
        outline.setRoundRect(bounds, radius)
        outline.alpha = if (isLiquid && radius > 0f) 0.35f else 0.7f
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        overlay.colorFilter = colorFilter
        staticGlass.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

@SuppressLint("NewApi")
private class DialogLiquidBackdropDrawable(
    private val host: View,
    private val sourceRoot: View?,
    private val overlay: Drawable,
    private val staticGlass: Drawable,
    private val radius: Float,
    private val density: Float,
    private val blurDp: Float
) : Drawable() {

    private val node = RenderNode("yue-dialog-liquid")
    private val clip = Path()
    private val loc = IntArray(2)
    private val srcLoc = IntArray(2)
    private val rimRect = RectF()
    private val noisePaint = android.graphics.Paint().apply {
        shader = android.graphics.BitmapShader(
            MeeTubeGlassShaders.noiseBitmap(),
            Shader.TileMode.REPEAT,
            Shader.TileMode.REPEAT
        )
        alpha = 10
    }
    private val rimPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE
        strokeWidth = density
        maskFilter = android.graphics.BlurMaskFilter(0.25f * density, android.graphics.BlurMaskFilter.Blur.NORMAL)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            blendMode = android.graphics.BlendMode.PLUS
        }
    }

    private var effectW = -1
    private var effectH = -1
    private var recorded = false
    private var lensShader: RuntimeShader? = null
    private var highlightShader: RuntimeShader? = null

    private fun effectiveRadius(w: Int, h: Int): Float =
        minOf(radius, minOf(w, h) / 2f)

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        val w = bounds.width()
        val h = bounds.height()
        val r = effectiveRadius(w, h)
        clip.reset()
        clip.addRoundRect(RectF(bounds), r, r, Path.Direction.CW)
        rimRect.set(bounds)
        effectW = -1
        effectH = -1
        recorded = false
        overlay.setBounds(bounds)
        staticGlass.setBounds(bounds)
        if (w > 0 && h > 0) {
            rimPaint.shader = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val hl = highlightShader ?: MeeTubeGlassShaders.createHighlight().also { highlightShader = it }
                MeeTubeGlassShaders.updateHighlight(hl, w, h, r)
                hl
            } else {
                android.graphics.LinearGradient(
                    0f, 0f, 0f, h.toFloat(),
                    intArrayOf(0x66FFFFFF, 0x14FFFFFF, 0x0AFFFFFF, 0x2EFFFFFF),
                    floatArrayOf(0f, 0.35f, 0.7f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
        }
    }

    override fun draw(canvas: Canvas) {
        val w = bounds.width()
        val h = bounds.height()
        if (w <= 0 || h <= 0) return
        val r = effectiveRadius(w, h)
        val save = canvas.save()
        if (r > 0f) canvas.clipPath(clip)
        val root = sourceRoot
        val hasWeb = root != null && containsVisibleWebView(root, 0)
        if (!hasWeb && canvas.isHardwareAccelerated && root != null && root.isAttachedToWindow && root.width > 0 && root.height > 0) {
            var ok = recorded
            if (!recorded || w != effectW || h != effectH) {
                ok = recordSnapshot(root, w, h, r)
                recorded = ok
            }
            if (ok) {
                canvas.drawRenderNode(node)
                overlay.draw(canvas)
            } else {
                staticGlass.draw(canvas)
            }
        } else {
            staticGlass.draw(canvas)
        }
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), noisePaint)
        if (rimPaint.shader != null) {
            canvas.drawRoundRect(rimRect, r, r, rimPaint)
        }
        canvas.restoreToCount(save)
    }

    private fun recordSnapshot(root: View, w: Int, h: Int, r: Float): Boolean {
        return try {
            if (w != effectW || h != effectH) {
                effectW = w
                effectH = h
                val blurPx = (blurDp * density).coerceAtLeast(0.5f)
                val saturate = android.graphics.ColorMatrix().apply { setSaturation(1.5f) }
                val frost = RenderEffect.createBlurEffect(
                    blurPx,
                    blurPx,
                    RenderEffect.createColorFilterEffect(android.graphics.ColorMatrixColorFilter(saturate)),
                    Shader.TileMode.CLAMP
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    val lens = lensShader ?: MeeTubeGlassShaders.createLens().also { lensShader = it }
                    node.setRenderEffect(MeeTubeGlassShaders.chainLens(lens, frost, w, h, r, density))
                } else {
                    node.setRenderEffect(frost)
                }
            }
            host.getLocationOnScreen(loc)
            root.getLocationOnScreen(srcLoc)
            node.setPosition(0, 0, w, h)
            val rec = node.beginRecording(w, h)
            try {
                rec.translate((srcLoc[0] - loc[0]).toFloat(), (srcLoc[1] - loc[1]).toFloat())
                val srcNode = findGlassSourceNode(root)
                if (srcNode != null) {
                    rec.drawRenderNode(srcNode)
                } else {
                    root.draw(rec)
                }
            } finally {
                node.endRecording()
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun containsVisibleWebView(v: View, depth: Int): Boolean {
        if (v.visibility != View.VISIBLE) return false
        if (v is WebView) return true
        if (depth >= 8 || v !is ViewGroup) return false
        for (i in 0 until v.childCount) {
            if (containsVisibleWebView(v.getChildAt(i), depth + 1)) return true
        }
        return false
    }

    private fun findGlassSourceNode(v: View): RenderNode? {
        if (v is GlassBackdropSource) return v.getGlassSourceNode()
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                val found = findGlassSourceNode(v.getChildAt(i))
                if (found != null) return found
            }
        }
        return null
    }

    override fun setAlpha(alpha: Int) {
        overlay.alpha = alpha
        staticGlass.alpha = alpha
        node.setAlpha(alpha / 255f)
        invalidateSelf()
    }

    override fun getAlpha(): Int = overlay.alpha

    override fun getOutline(outline: Outline) {
        outline.setRoundRect(bounds, radius)
        outline.alpha = 0.45f
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        overlay.colorFilter = colorFilter
        staticGlass.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

@SuppressLint("NewApi")
private object MeeTubeGlassShaders {
    private const val ROUNDED_RECT_SDF = """
float sdRoundedRect(float2 coord, float2 halfSize, float radius) {
    float2 cornerCoord = abs(coord) - (halfSize - float2(radius));
    float outside = length(max(cornerCoord, 0.0)) - radius;
    float inside = min(max(cornerCoord.x, cornerCoord.y), 0.0);
    return outside + inside;
}
float2 gradSdRoundedRect(float2 coord, float2 halfSize, float radius) {
    float2 cornerCoord = abs(coord) - (halfSize - float2(radius));
    if (cornerCoord.x >= 0.0 || cornerCoord.y >= 0.0) {
        return sign(coord) * normalize(max(cornerCoord, 0.0));
    } else {
        float gradX = step(cornerCoord.y, cornerCoord.x);
        return sign(coord) * float2(gradX, 1.0 - gradX);
    }
}
"""

    private const val REFRACTION_AGSL = """
uniform shader content;
uniform float2 size;
uniform float radius;
uniform float refractionHeight;
uniform float refractionAmount;
uniform float depthEffect;
uniform float chromaticAberration;
""" + ROUNDED_RECT_SDF + """
float circleMap(float x) {
    return 1.0 - sqrt(1.0 - x * x);
}
half4 main(float2 coord) {
    float2 halfSize = size * 0.5;
    float2 centeredCoord = coord - halfSize;
    float sd = sdRoundedRect(centeredCoord, halfSize, radius);
    if (-sd >= refractionHeight) {
        return content.eval(coord);
    }
    sd = min(sd, 0.0);
    float d = circleMap(1.0 - -sd / refractionHeight) * refractionAmount;
    float gradRadius = min(radius * 1.5, min(halfSize.x, halfSize.y));
    float2 grad = normalize(gradSdRoundedRect(centeredCoord, halfSize, gradRadius)
        + depthEffect * normalize(centeredCoord));
    float2 refractedCoord = coord + d * grad;
    float dispersionIntensity = chromaticAberration
        * ((centeredCoord.x * centeredCoord.y) / (halfSize.x * halfSize.y));
    float2 dispersedCoord = d * grad * dispersionIntensity;
    half4 color = half4(0.0);
    half4 red = content.eval(refractedCoord + dispersedCoord);
    color.r += red.r / 3.5;
    color.a += red.a / 7.0;
    half4 orange = content.eval(refractedCoord + dispersedCoord * (2.0 / 3.0));
    color.r += orange.r / 3.5;
    color.g += orange.g / 7.0;
    color.a += orange.a / 7.0;
    half4 yellow = content.eval(refractedCoord + dispersedCoord * (1.0 / 3.0));
    color.r += yellow.r / 3.5;
    color.g += yellow.g / 3.5;
    color.a += yellow.a / 7.0;
    half4 green = content.eval(refractedCoord);
    color.g += green.g / 3.5;
    color.a += green.a / 7.0;
    half4 cyan = content.eval(refractedCoord - dispersedCoord * (1.0 / 3.0));
    color.g += cyan.g / 3.5;
    color.b += cyan.b / 3.0;
    color.a += cyan.a / 7.0;
    half4 blue = content.eval(refractedCoord - dispersedCoord * (2.0 / 3.0));
    color.b += blue.b / 3.0;
    color.a += blue.a / 7.0;
    half4 purple = content.eval(refractedCoord - dispersedCoord);
    color.r += purple.r / 7.0;
    color.b += purple.b / 3.0;
    color.a += purple.a / 7.0;
    return color;
}
"""

    private const val HIGHLIGHT_AGSL = """
uniform float2 size;
uniform float radius;
layout(color) uniform half4 color;
uniform float angle;
uniform float falloff;
""" + ROUNDED_RECT_SDF + """
half4 main(float2 coord) {
    float2 halfSize = size * 0.5;
    float2 centeredCoord = coord - halfSize;
    float gradRadius = min(radius * 1.5, min(halfSize.x, halfSize.y));
    float2 grad = gradSdRoundedRect(centeredCoord, halfSize, gradRadius);
    float2 normal = float2(cos(angle), sin(angle));
    float d = dot(grad, normal);
    float intensity = pow(abs(d), falloff);
    return color * intensity;
}
"""

    @Volatile
    private var sNoise: android.graphics.Bitmap? = null

    fun noiseBitmap(): android.graphics.Bitmap {
        sNoise?.let { return it }
        val size = 96
        val px = IntArray(size * size)
        val rng = java.util.Random(7)
        for (i in px.indices) {
            val v = rng.nextInt(256)
            px[i] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
        return android.graphics.Bitmap.createBitmap(px, size, size, android.graphics.Bitmap.Config.ARGB_8888)
            .also { sNoise = it }
    }

    fun createLens(): RuntimeShader = RuntimeShader(REFRACTION_AGSL)

    fun chainLens(
        lens: RuntimeShader,
        frost: RenderEffect,
        w: Int,
        h: Int,
        radius: Float,
        density: Float
    ): RenderEffect {
        val refrH = minOf(12f * density, h * 0.28f).coerceAtLeast(1f)
        val refrA = -minOf(10f * density, h * 0.22f)
        lens.setFloatUniform("size", w.toFloat(), h.toFloat())
        lens.setFloatUniform("radius", radius)
        lens.setFloatUniform("refractionHeight", refrH)
        lens.setFloatUniform("refractionAmount", refrA)
        lens.setFloatUniform("depthEffect", 0.6f)
        lens.setFloatUniform("chromaticAberration", 0.28f)
        return RenderEffect.createChainEffect(RenderEffect.createRuntimeShaderEffect(lens, "content"), frost)
    }

    fun createHighlight(): RuntimeShader = RuntimeShader(HIGHLIGHT_AGSL).apply {
        setColorUniform("color", 0x80FFFFFF.toInt())
        setFloatUniform("angle", Math.toRadians(45.0).toFloat())
        setFloatUniform("falloff", 1f)
    }

    fun updateHighlight(shader: RuntimeShader, w: Int, h: Int, radius: Float) {
        shader.setFloatUniform("size", w.toFloat(), h.toFloat())
        shader.setFloatUniform("radius", radius)
    }
}
