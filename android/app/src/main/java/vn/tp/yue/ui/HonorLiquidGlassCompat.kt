package vn.tp.yue.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.res.Resources
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Outline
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
import android.os.PowerManager
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.Window
import android.view.WindowManager
import android.webkit.WebView
import android.widget.FrameLayout
import vn.tp.yue.data.YuePrefsClient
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

    /** Ruby: glass is wired only into sheets/dialogs — always on there. */
    fun isEnabled(ctx: android.content.Context): Boolean = true

    // Ruby: frosted glass is a built-in look — enabled unless an installed .yth theme opts out.
    private const val RUBY_GLASS_TOOLBAR_ALPHA = 210
    private const val RUBY_GLASS_BLUR_RADIUS = 26
    private fun glassOn(skin: YueThemeEngine.ThemeSkin?): Boolean =
        skin == null || skin.honorLiquidGlass
    private fun glassAccent(skin: YueThemeEngine.ThemeSkin?, isDark: Boolean): Int =
        skin?.palette?.accent ?: if (isDark) 0xFF38BDF8.toInt() else 0xFF0EA5E9.toInt()
    private fun glassUseBaseColors(skin: YueThemeEngine.ThemeSkin?): Boolean =
        skin?.useBaseUiColors ?: true
    private fun glassToolbarAlpha(skin: YueThemeEngine.ThemeSkin?): Int =
        skin?.toolbarAlpha ?: RUBY_GLASS_TOOLBAR_ALPHA
    private fun glassBlurRadius(skin: YueThemeEngine.ThemeSkin?): Int =
        skin?.blurRadius?.takeIf { it > 0 } ?: RUBY_GLASS_BLUR_RADIUS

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
        LIQUID, // AGSL refractive lens + specular rim (FULL tier only; falls back cleanly on BALANCED/LITE)
        FROST   // Frosted translucent surface
    }

    enum class GlassTier(val level: Int) {
        FULL(0),      // API 33+, smooth GPU/RenderThread: blur + subtle lens refraction + window blur
        BALANCED(1),  // API 31+ or mid-range: single light blur pass, no lens shader, no translucent Settings
        LITE(2)       // API < 31, low-RAM, battery saver, or auto-stepped down: crisp static tinted glass (0 RenderEffect)
    }

    const val QUALITY_AUTO = 0
    const val QUALITY_FULL = 1
    const val QUALITY_LITE = 2

    @Volatile
    private var cachedAutoTier: Int = -1
    @Volatile
    private var cachedVerCode: Long = -1L
    @Volatile
    private var cachedIsLowRam: Boolean? = null

    private fun appVersionCode(ctx: Context): Long {
        if (cachedVerCode >= 0L) return cachedVerCode
        val vc = runCatching {
            val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pi.longVersionCode else @Suppress("DEPRECATION") pi.versionCode.toLong()
        }.getOrDefault(0L)
        cachedVerCode = vc
        return vc
    }

    private fun isLowRam(ctx: Context): Boolean {
        cachedIsLowRam?.let { return it }
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val low = am?.isLowRamDevice == true
        cachedIsLowRam = low
        return low
    }

    private fun readAutoStepdownTier(ctx: Context): Int {
        val ver = appVersionCode(ctx)
        if (cachedAutoTier >= 0) return cachedAutoTier
        val savedVer = YuePrefsClient.getLong(ctx, YuePrefsClient.KEY_GLASS_AUTO_VER, -1L)
        val saved = if (savedVer == ver) {
            YuePrefsClient.getInt(ctx, YuePrefsClient.KEY_GLASS_AUTO_TIER, 0).coerceIn(0, 2)
        } else {
            0
        }
        cachedAutoTier = saved
        return saved
    }

    fun resetAutoTier(ctx: Context) {
        cachedAutoTier = 0
        YuePrefsClient.putInt(ctx, YuePrefsClient.KEY_GLASS_AUTO_TIER, 0)
        YuePrefsClient.putLong(ctx, YuePrefsClient.KEY_GLASS_AUTO_VER, appVersionCode(ctx))
        LiquidSync.notifySceneChanged()
    }

    /**
     * Resolves the active glass rendering tier across all Android devices (API 24–37+):
     * combines OS capability, battery saver, low-RAM flag, user preference, and FrameMetrics auto-stepdown.
     */
    fun resolveTier(ctx: Context): GlassTier {
        val quality = YuePrefsClient.getInt(ctx, YuePrefsClient.KEY_GLASS_QUALITY, QUALITY_AUTO)
        if (quality == QUALITY_LITE) return GlassTier.LITE
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return GlassTier.LITE
        val base = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) GlassTier.FULL else GlassTier.BALANCED
        if (quality == QUALITY_FULL) return base
        val power = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager
        if (power?.isPowerSaveMode == true || isLowRam(ctx)) return GlassTier.LITE
        val stepped = readAutoStepdownTier(ctx)
        return when (maxOf(base.level, stepped)) {
            0 -> GlassTier.FULL
            1 -> GlassTier.BALANCED
            else -> GlassTier.LITE
        }
    }

    fun shouldUseLiveBackdrop(ctx: Context): Boolean = resolveTier(ctx) != GlassTier.LITE

    fun shouldUseWindowBlur(ctx: Context): Boolean = resolveTier(ctx) == GlassTier.FULL

    fun notifySceneChanged() {
        LiquidSync.notifySceneChanged()
    }

    private val frameListeners = WeakHashMap<Activity, Window.OnFrameMetricsAvailableListener>()

    /**
     * Lightweight O(1) FrameMetrics monitor that automatically steps down glass tier
     * (FULL → BALANCED → LITE) when sustained RenderThread draw+issue jank is detected on any SoC/GPU.
     */
    fun attachFrameMonitor(act: Activity) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return
        if (frameListeners.containsKey(act)) return
        if (!glassOn(YueThemeEngine.activeSkin(act))) return
        if (YuePrefsClient.getInt(act, YuePrefsClient.KEY_GLASS_QUALITY, QUALITY_AUTO) != QUALITY_AUTO) return
        if (resolveTier(act) == GlassTier.LITE) return

        val appCtx = act.applicationContext ?: act
        val window = act.window ?: return
        var warmup = 15
        var windowCount = 0
        var slowCount = 0
        val listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
            if (warmup > 0) {
                warmup--
                return@OnFrameMetricsAvailableListener
            }
            val totalNs = metrics.getMetric(FrameMetrics.TOTAL_DURATION)
            // Ignore extreme app-switch / resume / GC spikes
            if (totalNs <= 0L || totalNs > 500_000_000L) return@OnFrameMetricsAvailableListener
            val drawNs = metrics.getMetric(FrameMetrics.DRAW_DURATION)
            val issueNs = metrics.getMetric(FrameMetrics.COMMAND_ISSUE_DURATION)
            val drawIssueMs = (drawNs + issueNs) / 1_000_000.0
            windowCount++
            if (drawIssueMs > 13.5) slowCount++
            if (windowCount >= 30) {
                val triggered = slowCount >= 18
                windowCount = 0
                slowCount = 0
                if (triggered) {
                    val cur = resolveTier(appCtx)
                    if (cur != GlassTier.LITE) {
                        val nextLevel = (cur.level + 1).coerceAtMost(GlassTier.LITE.level)
                        cachedAutoTier = nextLevel
                        YuePrefsClient.putInt(appCtx, YuePrefsClient.KEY_GLASS_AUTO_TIER, nextLevel)
                        YuePrefsClient.putLong(appCtx, YuePrefsClient.KEY_GLASS_AUTO_VER, appVersionCode(appCtx))
                        LiquidSync.notifySceneChanged()
                        if (nextLevel >= GlassTier.LITE.level) {
                            detachFrameMonitor(act)
                        }
                    }
                }
            }
        }
        runCatching {
            window.addOnFrameMetricsAvailableListener(listener, Handler(Looper.getMainLooper()))
            frameListeners[act] = listener
        }
    }

    fun detachFrameMonitor(act: Activity) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return
        val listener = frameListeners.remove(act) ?: return
        runCatching { act.window?.removeOnFrameMetricsAvailableListener(listener) }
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

    /** Single source of truth: `useBaseUiColors` frosted themes strictly stay on `FROST`. */
    fun styleFor(skin: YueThemeEngine.ThemeSkin?): GlassStyle =
        if (skin?.useBaseUiColors != false) GlassStyle.FROST else GlassStyle.LIQUID

    /** Ruby Zen: frosted bar with real backdrop blur (PixelCopy + RenderEffect, API 31+). */
    fun rubyFrostedBarDrawable(
        ctx: Context,
        host: View,
        baseColor: Int,
        isDark: Boolean,
        cornerRadiusDp: Float = 26f
    ): Drawable = RubyFrostBarDrawable(ctx, host, baseColor, isDark, cornerRadiusDp)

    data class CardBackdropInfo(
        val bitmap: android.graphics.Bitmap,
        val anchorY: Float = 0.50f,
        val veilArgb: Int = 0
    )

    fun applyToolbarGlass(
        ctx: Context,
        target: View,
        baseColor: Int,
        isDark: Boolean,
        alpha: Int = 204,
        cornerRadiusDp: Float = 0f,
        blurRadius: Int = 24,
        style: GlassStyle = GlassStyle.FROST,
        hairlineEdge: Int = android.view.Gravity.NO_GRAVITY
    ) {
        if (Build.VERSION.SDK_INT >= 23) {
            target.foreground = null
        }
        val rPx = if (cornerRadiusDp > 0f) YueTheme.dpF(ctx, cornerRadiusDp) else 0f
        val tier = resolveTier(ctx)
        val isLiquid = style == GlassStyle.LIQUID && tier == GlassTier.FULL
        val effAlpha = alpha.coerceIn(110, 255) / 255f
        val skin = YueThemeEngine.activeSkin(ctx)
        val accentColor = skin?.palette?.accent ?: if (isDark) 0xFF38BDF8.toInt() else 0xFF0EA5E9.toInt()
        val isSuongVanFrost = style == GlassStyle.FROST
        val tintAlpha = if (isLiquid) {
            (effAlpha * if (isDark) 0.44f else 0.36f).coerceIn(0.18f, 0.56f)
        } else {
            // Tịch Phong Sương Vân toolbar mist alpha (~0.444 dark / ~0.439 light in Nhạc Quán RealGlassBackdropLayer).
            (if (isDark) 0.45f else 0.48f) * (effAlpha / 0.77f).coerceIn(0.88f, 1.12f)
        }.coerceIn(0.18f, 0.78f)
        val staticAlpha = if (isLiquid) {
            (effAlpha * if (isDark) 1.00f else 1.04f).coerceIn(0.76f, 0.90f)
        } else {
            // Balanced mist readability over WebView (WCAG >= 5.2:1 even over white/black pages).
            if (isDark) 0.68f else 0.76f
        }
        val effBlurDp = if (isSuongVanFrost) {
            val raw = blurRadius.coerceIn(6, 48).toFloat()
            // Match Nhạc Quán tich-phong-suong-kinh (26dp FULL, lighter 16dp BALANCED).
            if (tier == GlassTier.FULL) raw.coerceIn(10f, 26f) else raw.coerceIn(8f, 16f)
        } else {
            val maxBlur = if (tier == GlassTier.FULL) 8.5f else 5.5f
            (blurRadius.coerceIn(6, 48) / 3.8f).coerceIn(3.5f, maxBlur)
        }
        val clearOverlay = if (isSuongVanFrost) {
            makeFrostMistDrawable(
                ctx, baseColor, accentColor, cornerRadiusDp, isDark, tintAlpha,
                withStroke = cornerRadiusDp > 0f,
                hairlineEdge = hairlineEdge
            )
        } else {
            makeOverlayDrawable(ctx, baseColor, cornerRadiusDp, isDark, tintAlpha, withStroke = false)
        }
        val staticFallback = if (isSuongVanFrost) {
            makeFrostMistDrawable(
                ctx, baseColor, accentColor, cornerRadiusDp, isDark, staticAlpha,
                withStroke = cornerRadiusDp > 0f,
                hairlineEdge = hairlineEdge
            )
        } else {
            makeOverlayDrawable(
                ctx,
                baseColor,
                cornerRadiusDp,
                isDark,
                staticAlpha,
                withStroke = cornerRadiusDp > 0f
            )
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && tier != GlassTier.LITE) {
            target.background = LiquidBackdropDrawable(
                host = target,
                overlay = clearOverlay,
                staticGlass = staticFallback,
                radius = rPx,
                density = ctx.resources.displayMetrics.density,
                blurDp = effBlurDp,
                isLiquid = isLiquid,
                tier = tier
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

    /**
     * Uniform diagonal frosted-mist surface inspired by Nhạc Quán's "Tịch Phong Sương Vân":
     * smooth top-to-bottom readability with delicate diagonal pearl/accent sheen (no hard white cut line).
     */
    internal fun makeFrostMistDrawable(
        ctx: Context,
        baseColor: Int,
        accentColor: Int,
        cornerRadiusDp: Float,
        isDark: Boolean,
        opacity: Float,
        withStroke: Boolean = true,
        hairlineEdge: Int = android.view.Gravity.NO_GRAVITY
    ): Drawable {
        val rPx = if (cornerRadiusDp > 0f) YueTheme.dpF(ctx, cornerRadiusDp) else 0f
        val baseAlpha = (opacity.coerceIn(0.08f, 0.95f) * 255f).toInt()
        val strokePx = Math.round(0.9f * ctx.resources.displayMetrics.density).coerceAtLeast(1)
        val strokeColor = if (isDark) 0x3DFFFFFF else 0x8FFFFFFF.toInt()
        val baseLayer = GradientDrawable().apply {
            setColor(YueTheme.withAlpha(baseColor, baseAlpha))
            if (rPx > 0f) cornerRadius = rPx
        }
        // Matched to NhacQuanSkinBackdrop.kt frostMistBrush stops (0.18/0.10/0.06/0.14 dark, 0.40/0.08/0.18/0.28 light).
        val mistColors = if (isDark) {
            intArrayOf(
                0x2EFFFFFF, // 0.18 pearl highlight
                YueTheme.withAlpha(accentColor, 0x1A), // 0.10 soft accent veil
                0x0FFFFFFF, // 0.06 mist middle
                0x24FFFFFF  // 0.14 lower specular
            )
        } else {
            intArrayOf(
                0x66FFFFFF, // 0.40 pearl highlight
                YueTheme.withAlpha(accentColor, 0x14), // 0.08 soft accent veil
                0x2EFFFFFF, // 0.18 mist middle
                0x47FFFFFF  // 0.28 lower specular
            )
        }
        val mistLayer = GradientDrawable(GradientDrawable.Orientation.TL_BR, mistColors).apply {
            if (rPx > 0f) cornerRadius = rPx
            if (withStroke) {
                setStroke(strokePx, strokeColor)
            }
        }
        if (withStroke || cornerRadiusDp > 0f || hairlineEdge == android.view.Gravity.NO_GRAVITY) {
            return android.graphics.drawable.LayerDrawable(arrayOf(baseLayer, mistLayer))
        }
        val edgeLayer = GradientDrawable().apply {
            setColor(strokeColor)
        }
        val layers = android.graphics.drawable.LayerDrawable(arrayOf(baseLayer, mistLayer, edgeLayer))
        val h = strokePx.coerceAtLeast(1)
        when (hairlineEdge) {
            android.view.Gravity.TOP -> {
                layers.setLayerGravity(2, android.view.Gravity.TOP or android.view.Gravity.FILL_HORIZONTAL)
                layers.setLayerHeight(2, h)
            }
            android.view.Gravity.BOTTOM -> {
                layers.setLayerGravity(2, android.view.Gravity.BOTTOM or android.view.Gravity.FILL_HORIZONTAL)
                layers.setLayerHeight(2, h)
            }
        }
        return layers
    }

    /** Frosted-mist pill/tile drawable for controls inside glass sheets & overlays (with crisp ripple). */
    fun frostMistButtonDrawable(
        ctx: Context,
        baseColor: Int,
        cornerRadiusDp: Float,
        isDark: Boolean
    ): Drawable {
        val skin = YueThemeEngine.activeSkin(ctx)
        val accentColor = skin?.palette?.accent ?: if (isDark) 0xFF38BDF8.toInt() else 0xFF0EA5E9.toInt()
        val mistFill = makeFrostMistDrawable(
            ctx = ctx,
            baseColor = baseColor,
            accentColor = accentColor,
            cornerRadiusDp = cornerRadiusDp,
            isDark = isDark,
            opacity = if (isDark) 0.22f else 0.42f,
            withStroke = true
        )
        val rippleColor = if (isDark) 0x26FFFFFF else 0x1A0F172A
        val mask = GradientDrawable().apply {
            setColor(android.graphics.Color.WHITE)
            if (cornerRadiusDp > 0f) cornerRadius = YueTheme.dpF(ctx, cornerRadiusDp)
        }
        return android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(rippleColor),
            mistFill,
            mask
        )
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
        if (!glassOn(skin)) return false
        val toolbarAlpha = glassToolbarAlpha(skin)
        applyToolbarGlass(
            ctx = ctx,
            target = target,
            baseColor = baseColor,
            isDark = isDark,
            alpha = if (style == GlassStyle.FROST) toolbarAlpha.coerceAtLeast(196) else toolbarAlpha,
            cornerRadiusDp = cornerRadiusDp,
            blurRadius = glassBlurRadius(skin),
            style = style
        )
        return true
    }

    /**
     * Frosted-mist surface for cards sitting inside a scrollable screen (e.g. NTP cards, Settings cards).
     * Matches Tịch Phong Sương Vân (0.62 dark / 0.72 light) and draws a coordinate-aligned pre-blurred
     * wallpaper bitmap behind the mist sheen when [backdropRoot] + [backdropProvider] are supplied.
     */
    fun applyCardGlassIfActive(
        ctx: Context,
        target: View,
        baseColor: Int,
        isDark: Boolean,
        cornerRadiusDp: Float = 20f,
        backdropRoot: View? = null,
        backdropProvider: (() -> CardBackdropInfo?)? = null
    ): Boolean {
        val skin = YueThemeEngine.activeSkin(ctx)
        if (!glassOn(skin)) return false
        val accentColor = glassAccent(skin, isDark)
        val cardAlpha = if (glassUseBaseColors(skin)) {
            if (isDark) 0.62f else 0.72f
        } else {
            val effAlpha = glassToolbarAlpha(skin).coerceIn(110, 255) / 255f
            (effAlpha * if (isDark) 0.86f else 0.92f).coerceIn(0.68f, 0.86f)
        }
        val mistOverlay = makeFrostMistDrawable(
            ctx = ctx,
            baseColor = baseColor,
            accentColor = accentColor,
            cornerRadiusDp = cornerRadiusDp,
            isDark = isDark,
            opacity = cardAlpha,
            withStroke = true
        )
        target.background = if (backdropRoot != null && backdropProvider != null) {
            FrostedCardBackdropDrawable(
                host = target,
                root = backdropRoot,
                overlay = mistOverlay,
                radiusPx = if (cornerRadiusDp > 0f) YueTheme.dpF(ctx, cornerRadiusDp) else 0f,
                backdropProvider = backdropProvider
            )
        } else {
            mistOverlay
        }
        if (Build.VERSION.SDK_INT >= 23) {
            target.foreground = null
        }
        target.clipToOutline = cornerRadiusDp > 0f
        return true
    }

    /** Crisp hardware-accelerated specular rim (zero BlurMaskFilter / zero BlendMode.PLUS / zero AGSL). */
    fun rimDrawable(ctx: Context, cornerRadiusDp: Float): Drawable {
        val density = ctx.resources.displayMetrics.density
        val cornerPx = cornerRadiusDp * density
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = (0.9f * density).coerceAtLeast(1f)
        }
        val rect = RectF()
        return object : Drawable() {
            override fun onBoundsChange(bounds: Rect) {
                rect.set(bounds)
                val inset = paint.strokeWidth * 0.5f
                rect.inset(inset, inset)
                val h = bounds.height()
                if (bounds.width() <= 0 || h <= 0) {
                    paint.shader = null
                    return
                }
                paint.shader = LinearGradient(
                    0f, 0f, 0f, h.toFloat(),
                    intArrayOf(0x66FFFFFF, 0x16FFFFFF, 0x0AFFFFFF, 0x2EFFFFFF),
                    floatArrayOf(0f, 0.35f, 0.7f, 1f),
                    Shader.TileMode.CLAMP
                )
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
        if (!glassOn(skin)) return false
        val tier = resolveTier(act)
        val rPx = YueTheme.dpF(act, cornerRadiusDp)
        val isSuongVanFrost = glassUseBaseColors(skin)
        val accentColor = glassAccent(skin, isDark)
        val effBlurDp = if (isSuongVanFrost) {
            val raw = (skin?.blurRadius?.takeIf { it > 0 }?.coerceIn(6, 48) ?: 26).toFloat()
            if (tier == GlassTier.FULL) raw.coerceIn(10f, 26f) else raw.coerceIn(8f, 16f)
        } else {
            val maxBlur = if (tier == GlassTier.FULL) 8.5f else 5.5f
            ((skin?.blurRadius?.takeIf { it > 0 }?.coerceIn(6, 48) ?: 36) / 3.8f).coerceIn(3.5f, maxBlur)
        }
        val windowBlurOn = shouldUseWindowBlur(act)
        val tintAlpha = if (isSuongVanFrost) {
            if (isDark) 0.54f else 0.62f
        } else {
            val effAlpha = glassToolbarAlpha(skin).coerceIn(110, 255) / 255f
            (effAlpha * if (isDark) 0.50f else 0.44f).coerceIn(0.28f, 0.62f)
        }
        val clearOverlay = if (isSuongVanFrost) {
            makeFrostMistDrawable(act, baseColor, accentColor, cornerRadiusDp, isDark, tintAlpha, withStroke = false)
        } else {
            makeOverlayDrawable(act, baseColor, cornerRadiusDp, isDark, tintAlpha, withStroke = false)
        }
        val frostStaticAlpha = when {
            windowBlurOn && isDark -> 0.68f // >= 5.2:1 over white webpage behind live 26dp FLAG_BLUR_BEHIND
            windowBlurOn -> 0.72f
            isDark -> 0.78f
            else -> 0.84f
        }
        val staticFallback = if (isSuongVanFrost) {
            makeFrostMistDrawable(act, baseColor, accentColor, cornerRadiusDp, isDark, frostStaticAlpha, withStroke = true)
        } else {
            makeOverlayDrawable(
                act,
                baseColor,
                cornerRadiusDp,
                isDark,
                if (isDark) 0.84f else 0.88f,
                withStroke = true
            )
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && tier != GlassTier.LITE) {
            val contentRoot = act.findViewById<View>(android.R.id.content) ?: act.window?.decorView
            target.background = DialogLiquidBackdropDrawable(
                host = target,
                sourceRoot = contentRoot,
                overlay = clearOverlay,
                staticGlass = staticFallback,
                radius = rPx,
                density = act.resources.displayMetrics.density,
                blurDp = effBlurDp,
                tier = tier,
                isLiquid = !isSuongVanFrost
            )
        } else {
            target.background = staticFallback
        }
        target.clipToOutline = cornerRadiusDp > 0f
        return true
    }

    fun glassButtonDrawable(ctx: Context, cornerRadiusDp: Float, isDark: Boolean): Drawable {
        val fill = if (isDark) 0x22FFFFFF else 0x59FFFFFF
        val stroke = if (isDark) 0x2AFFFFFF else 0x80FFFFFF.toInt()
        return YueTheme.ripple(ctx, fill, cornerRadiusDp, isDark, stroke, 0.85f)
    }

    fun clearGlass(target: View) {
        LiquidSync.detach(target)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { target.setRenderEffect(null) }
        }
        target.clipToOutline = false
    }

    fun windowBlurRadiusPx(ctx: Context, blurRadiusDp: Int = 26): Int {
        val px = (blurRadiusDp.coerceIn(8, 36) * ctx.resources.displayMetrics.density).toInt()
        return px.coerceIn(24, 96)
    }

    fun applyWindowGlassIfSupported(window: Window?, enable: Boolean, blurRadiusDp: Int = 26) {
        if (window == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val allow = enable && shouldUseWindowBlur(window.context)
        try {
            if (allow) {
                window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                window.attributes = window.attributes.apply {
                    blurBehindRadius = windowBlurRadiusPx(window.context, blurRadiusDp)
                }
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                window.attributes = window.attributes.apply {
                    blurBehindRadius = 0
                }
            }
        } catch (_: Throwable) {}
    }

    fun applyWindowGlassIfSupported(activity: Activity, enable: Boolean, blurRadiusDp: Int = 26) {
        applyWindowGlassIfSupported(activity.window, enable, blurRadiusDp)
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
                drawable.markBackdropDirty()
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

    fun notifySceneChanged() {
        for ((host, drawable) in targets) {
            if (host.isAttachedToWindow) {
                drawable.invalidateScene()
                host.invalidate()
            }
        }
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
    private val isLiquid: Boolean,
    private val tier: HonorLiquidGlassCompat.GlassTier
) : Drawable() {

    private val node = RenderNode("yue-liquid")
    private val loc = IntArray(2)
    private val srcLoc = IntArray(2)
    private val rimRect = RectF()
    private val noisePaint = if (isLiquid && tier == HonorLiquidGlassCompat.GlassTier.FULL && radius > 0f) {
        android.graphics.Paint().apply {
            shader = android.graphics.BitmapShader(
                MeeTubeGlassShaders.noiseBitmap(),
                Shader.TileMode.REPEAT,
                Shader.TileMode.REPEAT
            )
            alpha = 10
        }
    } else null
    private val rimPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE
        strokeWidth = (0.9f * density).coerceAtLeast(1f)
    }

    private var sources: List<View> = emptyList()
    private var backdropParent: ViewGroup? = null
    private var effectW = -1
    private var effectH = -1
    private var webBehind = false
    private var lastWebCheckMs = 0L
    private var backdropDirty = true
    private var lastLocX = Int.MIN_VALUE
    private var lastLocY = Int.MIN_VALUE
    private var lensShader: RuntimeShader? = null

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
        rimRect.set(bounds)
        val inset = rimPaint.strokeWidth * 0.5f
        rimRect.inset(inset, inset)
        effectW = -1
        effectH = -1
        backdropDirty = true
        overlay.setBounds(bounds)
        staticGlass.setBounds(bounds)
        if (isLiquid && radius > 0f && w > 0 && h > 0) {
            rimPaint.shader = LinearGradient(
                0f, 0f, 0f, h.toFloat(),
                intArrayOf(0x66FFFFFF, 0x16FFFFFF, 0x0AFFFFFF, 0x2EFFFFFF),
                floatArrayOf(0f, 0.35f, 0.7f, 1f),
                Shader.TileMode.CLAMP
            )
        } else {
            rimPaint.shader = null
        }
    }

    override fun draw(canvas: Canvas) {
        val w = bounds.width()
        val h = bounds.height()
        if (w <= 0 || h <= 0) return
        val liveAllowed = HonorLiquidGlassCompat.shouldUseLiveBackdrop(host.context)
        if (!liveAllowed || !canvas.isHardwareAccelerated) {
            staticGlass.draw(canvas)
            return
        }
        val list = resolveSources()
        val now = SystemClock.uptimeMillis()
        val hasWeb = if (now - lastWebCheckMs >= 250L || lastWebCheckMs == 0L) {
            lastWebCheckMs = now
            val detected = list.isEmpty() || list.any { containsLiveWeb(it, 0) }
            if (webBehind && !detected) backdropDirty = true
            webBehind = detected
            detected
        } else {
            webBehind
        }
        // Fast zero-overhead path while browsing WebView / playing video: no RenderNode, no noise, no rim shader
        if (hasWeb) {
            staticGlass.draw(canvas)
            return
        }
        val r = effectiveRadius(w, h)
        var drew = false
        try {
            drew = drawBackdrop(canvas, list, w, h, r)
        } catch (_: Throwable) {}
        if (drew) overlay.draw(canvas) else staticGlass.draw(canvas)
        if (isLiquid && r > 0f) {
            noisePaint?.let { canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), it) }
            if (rimPaint.shader != null) {
                canvas.drawRoundRect(rimRect, r, r, rimPaint)
            }
        }
    }

    private fun drawBackdrop(canvas: Canvas, list: List<View>, w: Int, h: Int, r: Float): Boolean {
        if (list.isEmpty()) return false

        host.getLocationInWindow(loc)
        val needEffect = w != effectW || h != effectH
        if (needEffect) rebuildEffect(w, h, r)
        val moved = loc[0] != lastLocX || loc[1] != lastLocY
        if (!backdropDirty && !needEffect && !moved && node.hasDisplayList()) {
            canvas.drawRenderNode(node)
            return true
        }
        lastLocX = loc[0]
        lastLocY = loc[1]
        backdropDirty = false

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
        val frost = if (tier == HonorLiquidGlassCompat.GlassTier.FULL) {
            RenderEffect.createBlurEffect(
                blurPx,
                blurPx,
                MeeTubeGlassShaders.saturateEffect(),
                Shader.TileMode.CLAMP
            )
        } else {
            RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            tier == HonorLiquidGlassCompat.GlassTier.FULL &&
            isLiquid &&
            r > 0f
        ) {
            val lens = lensShader ?: MeeTubeGlassShaders.createLens().also { lensShader = it }
            node.setRenderEffect(MeeTubeGlassShaders.chainLens(lens, frost, w, h, r, density))
        } else {
            node.setRenderEffect(frost)
        }
    }

    fun markBackdropDirty() {
        backdropDirty = true
    }

    fun invalidateScene() {
        lastWebCheckMs = 0L
        backdropDirty = true
    }

    fun needsLiveScrollRefresh(): Boolean =
        HonorLiquidGlassCompat.shouldUseLiveBackdrop(host.context) && !isWebBehind()

    private fun isWebBehind(): Boolean {
        val list = resolveSources()
        if (list.isEmpty()) return true
        // Never serve a stale `false` across NTP -> WebView transitions (causes initial page-load jank).
        val nowWeb = list.any { containsLiveWeb(it, 0) }
        if (webBehind && !nowWeb) backdropDirty = true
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
    private val blurDp: Float,
    private val tier: HonorLiquidGlassCompat.GlassTier,
    private val isLiquid: Boolean = false
) : Drawable() {

    private val node = RenderNode("yue-dialog-liquid")
    private val loc = IntArray(2)
    private val srcLoc = IntArray(2)
    private val rimRect = RectF()
    private val rimPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE
        strokeWidth = (0.9f * density).coerceAtLeast(1f)
    }

    private var effectW = -1
    private var effectH = -1
    private var recorded = false
    private var lensShader: RuntimeShader? = null

    private fun effectiveRadius(w: Int, h: Int): Float =
        minOf(radius, minOf(w, h) / 2f)

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        val w = bounds.width()
        val h = bounds.height()
        rimRect.set(bounds)
        val inset = rimPaint.strokeWidth * 0.5f
        rimRect.inset(inset, inset)
        effectW = -1
        effectH = -1
        recorded = false
        overlay.setBounds(bounds)
        staticGlass.setBounds(bounds)
        if (w > 0 && h > 0) {
            rimPaint.shader = LinearGradient(
                0f, 0f, 0f, h.toFloat(),
                intArrayOf(0x66FFFFFF, 0x16FFFFFF, 0x0AFFFFFF, 0x2EFFFFFF),
                floatArrayOf(0f, 0.35f, 0.7f, 1f),
                Shader.TileMode.CLAMP
            )
        }
    }

    override fun draw(canvas: Canvas) {
        val w = bounds.width()
        val h = bounds.height()
        if (w <= 0 || h <= 0) return
        val r = effectiveRadius(w, h)
        val root = sourceRoot
        val liveAllowed = HonorLiquidGlassCompat.shouldUseLiveBackdrop(host.context)
        val hasWeb = root != null && containsVisibleWebView(root, 0)
        if (liveAllowed && !hasWeb && canvas.isHardwareAccelerated && root != null && root.isAttachedToWindow && root.width > 0 && root.height > 0) {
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
        if (rimPaint.shader != null && r > 0f) {
            canvas.drawRoundRect(rimRect, r, r, rimPaint)
        }
    }

    private fun recordSnapshot(root: View, w: Int, h: Int, r: Float): Boolean {
        return try {
            if (w != effectW || h != effectH) {
                effectW = w
                effectH = h
                val blurPx = (blurDp * density).coerceAtLeast(0.5f)
                val frost = if (tier == HonorLiquidGlassCompat.GlassTier.FULL) {
                    RenderEffect.createBlurEffect(
                        blurPx,
                        blurPx,
                        MeeTubeGlassShaders.saturateEffect(),
                        Shader.TileMode.CLAMP
                    )
                } else {
                    RenderEffect.createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    tier == HonorLiquidGlassCompat.GlassTier.FULL &&
                    isLiquid &&
                    r > 0f
                ) {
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
""" + ROUNDED_RECT_SDF + """
float circleMap(float x) {
    return 1.0 - sqrt(max(0.0, 1.0 - x * x));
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
    float2 dir = centeredCoord / max(length(centeredCoord), 0.001);
    float2 grad = normalize(gradSdRoundedRect(centeredCoord, halfSize, gradRadius) + depthEffect * dir);
    // Clean single-tap optical refraction (7x lighter on GPU than 7-tap RGB dispersion, smoother 120Hz glass)
    return content.eval(coord + d * grad);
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

    @Volatile
    private var sSaturate: RenderEffect? = null

    fun saturateEffect(): RenderEffect {
        sSaturate?.let { return it }
        // Matched to Tịch Phong Sương Vân (soft, clear mist without oversaturation).
        val cm = android.graphics.ColorMatrix().apply { setSaturation(1.12f) }
        return RenderEffect.createColorFilterEffect(android.graphics.ColorMatrixColorFilter(cm))
            .also { sSaturate = it }
    }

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
        lens.setFloatUniform("depthEffect", 0.55f)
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

private class FrostedCardBackdropDrawable(
    private val host: View,
    private val root: View,
    private val overlay: Drawable,
    private val radiusPx: Float,
    private val backdropProvider: () -> HonorLiquidGlassCompat.CardBackdropInfo?
) : Drawable() {
    private val loc = IntArray(2)
    private val rootLoc = IntArray(2)
    private val matrix = android.graphics.Matrix()
    private val imgPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG)
    private val veilPaint = android.graphics.Paint()
    private val rect = RectF()
    private val clipPath = android.graphics.Path()

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        overlay.bounds = bounds
    }

    override fun draw(canvas: Canvas) {
        val w = bounds.width().toFloat()
        val h = bounds.height().toFloat()
        if (w <= 0f || h <= 0f) return
        val info = backdropProvider()
        val bmp = info?.bitmap
        if (info != null && bmp != null && !bmp.isRecycled && root.width > 0 && root.height > 0 && host.isAttachedToWindow) {
            host.getLocationInWindow(loc)
            root.getLocationInWindow(rootLoc)
            val vw = root.width.toFloat()
            val vh = root.height.toFloat()
            val bw = bmp.width.toFloat().coerceAtLeast(1f)
            val bh = bmp.height.toFloat().coerceAtLeast(1f)
            val scale = maxOf(vw / bw, vh / bh)
            val dx = (vw - bw * scale) * 0.5f + (rootLoc[0] - loc[0])
            val dy = (vh - bh * scale) * info.anchorY + (rootLoc[1] - loc[1])
            matrix.setScale(scale, scale)
            matrix.postTranslate(dx, dy)
            val save = canvas.save()
            if (radiusPx > 0f) {
                rect.set(bounds)
                clipPath.reset()
                clipPath.addRoundRect(rect, radiusPx, radiusPx, android.graphics.Path.Direction.CW)
                canvas.clipPath(clipPath)
            } else {
                canvas.clipRect(bounds)
            }
            canvas.drawBitmap(bmp, matrix, imgPaint)
            if (info.veilArgb != 0) {
                veilPaint.color = info.veilArgb
                canvas.drawRect(bounds, veilPaint)
            }
            canvas.restoreToCount(save)
        }
        overlay.draw(canvas)
    }

    override fun setAlpha(alpha: Int) {
        imgPaint.alpha = alpha
        overlay.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        imgPaint.colorFilter = colorFilter
        overlay.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/**
 * Ruby Zen frosted bar: real blur of whatever is behind the view.
 *
 * Periodically snapshots the view's window region with [android.view.PixelCopy],
 * downsamples + blurs it through a [RenderNode] [RenderEffect] (API 31+), then
 * draws a thin frosted-mist veil on top — the same look as the app's sheets,
 * but with genuine backdrop blur even over a live WebView.
 */
private class RubyFrostBarDrawable(
    ctx: Context,
    private val host: View,
    baseColor: Int,
    isDark: Boolean,
    cornerRadiusDp: Float
) : Drawable() {

    private val density = ctx.resources.displayMetrics.density
    private val radiusPx = cornerRadiusDp * density
    private val mist = HonorLiquidGlassCompat.makeFrostMistDrawable(
        ctx, baseColor, vn.tp.yue.ui.YueTheme.accentColor(ctx, isDark),
        cornerRadiusDp, isDark,
        opacity = if (isDark) 0.42f else 0.48f,
        withStroke = true
    )
    private val clip = android.graphics.Path()
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG)

    private val handler = Handler(Looper.getMainLooper())
    private val loc = IntArray(2)
    private var activity: Activity? = findActivity(ctx)
    private var node: RenderNode? = null
    private var reusableBmp: android.graphics.Bitmap? = null
    private var nodeW = 0
    private var nodeH = 0
    private var hasSnapshot = false
    private var pending = false
    private var attached = false

    private val captureRunnable = object : Runnable {
        override fun run() {
            if (!attached || !host.isShown) {
                handler.postDelayed(this, 500L)
                return
            }
            capture()
            handler.postDelayed(this, CAPTURE_INTERVAL_MS)
        }
    }

    private val attachListener = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) {
            attached = true
            activity = activity ?: findActivity(v.context)
            handler.post(captureRunnable)
        }
        override fun onViewDetachedFromWindow(v: View) {
            attached = false
            handler.removeCallbacks(captureRunnable)
        }
    }

    init {
        host.addOnAttachStateChangeListener(attachListener)
        if (host.isAttachedToWindow) {
            attached = true
            handler.post(captureRunnable)
        }
    }

    private fun findActivity(c: Context): Activity? {
        var cur: Context? = c
        while (cur != null) {
            if (cur is Activity) return cur
            cur = (cur as? android.content.ContextWrapper)?.baseContext
        }
        return null
    }

    private fun capture() {
        if (pending) return
        val act = activity ?: findActivity(host.context).also { activity = it } ?: return
        val win = act.window ?: return
        if (!host.isShown || host.width <= 0 || host.height <= 0) return
        host.getLocationInWindow(loc)
        val rect = Rect(loc[0], loc[1], loc[0] + host.width, loc[1] + host.height)
        if (rect.width() <= 4 || rect.height() <= 4) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        var bmp = reusableBmp
        if (bmp == null || bmp.width != rect.width() || bmp.height != rect.height()) {
            bmp = android.graphics.Bitmap.createBitmap(rect.width(), rect.height(), android.graphics.Bitmap.Config.ARGB_8888)
            reusableBmp = bmp
        }
        pending = true
        runCatching {
            PixelCopyCompat.request(win, rect, bmp) { result ->
                pending = false
                if (result && bmp.width > 0) {
                    processSnapshot(bmp)
                    invalidateSelf()
                }
            }
        }.onFailure { pending = false }
    }

    private fun processSnapshot(src: android.graphics.Bitmap) {
        // ~1/4 resolution keeps the blur cheap; RenderEffect radius is in small-bmp px.
        val scale = 4
        val sw = (src.width / scale).coerceAtLeast(8)
        val sh = (src.height / scale).coerceAtLeast(8)
        val small = android.graphics.Bitmap.createScaledBitmap(src, sw, sh, true)
        val n = node ?: RenderNode("ruby-frost-bar").also { node = it }
        n.setPosition(0, 0, sw, sh)
        val rec = n.beginRecording(sw, sh)
        rec.drawBitmap(small, null, Rect(0, 0, sw, sh), paint)
        n.endRecording()
        n.setRenderEffect(
            RenderEffect.createBlurEffect(BLUR_RADIUS_SMALL_PX, BLUR_RADIUS_SMALL_PX, Shader.TileMode.CLAMP)
        )
        nodeW = sw
        nodeH = sh
        hasSnapshot = true
    }

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        clip.reset()
        if (radiusPx > 0f) {
            clip.addRoundRect(RectF(bounds), radiusPx, radiusPx, android.graphics.Path.Direction.CW)
        } else {
            clip.addRect(RectF(bounds), android.graphics.Path.Direction.CW)
        }
        mist.bounds = bounds
    }

    override fun draw(canvas: Canvas) {
        val w = bounds.width()
        val h = bounds.height()
        if (w <= 0 || h <= 0) return
        val n = node
        if (hasSnapshot && n != null && nodeW > 0 && nodeH > 0) {
            val save = canvas.save()
            canvas.clipPath(clip)
            canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
            canvas.scale(w.toFloat() / nodeW, h.toFloat() / nodeH)
            canvas.drawRenderNode(n)
            canvas.restoreToCount(save)
        }
        mist.draw(canvas)
    }

    override fun setAlpha(alpha: Int) {
        mist.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        mist.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    companion object {
        private const val CAPTURE_INTERVAL_MS = 200L
        private const val BLUR_RADIUS_SMALL_PX = 7f
    }
}

private object PixelCopyCompat {
    fun request(window: Window, rect: Rect, bmp: android.graphics.Bitmap, onDone: (Boolean) -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            onDone(false)
            return
        }
        runCatching {
            android.view.PixelCopy.request(
                window, rect, bmp,
                { result -> onDone(result == android.view.PixelCopy.SUCCESS) },
                Handler(Looper.getMainLooper())
            )
        }.onFailure { onDone(false) }
    }
}
