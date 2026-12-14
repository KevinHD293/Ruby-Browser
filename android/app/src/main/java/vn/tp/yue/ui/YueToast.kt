package vn.tp.yue.ui

import android.app.Activity
import android.app.Application
import android.content.Context
import android.graphics.PixelFormat
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import vn.tp.yue.YueApp
import java.lang.ref.WeakReference

/**
 * Yue's own toast: a rounded card in the app palette with an icon and an optional action,
 * shown in a small window of its own so it also sits above open sheets and dialogs.
 * One toast at a time; a new one replaces the current one. Thread-safe.
 * With no Yue screen in front (a download finishing in the background), it falls back to a plain
 * system toast so the message is not lost.
 */
object YueToast {

    enum class Kind { INFO, SUCCESS, ERROR, DOWNLOAD }

    private const val SHORT_MS = 2_200L
    private const val LONG_MS = 3_600L
    private const val ACTION_MS = 4_500L

    private val main = Handler(Looper.getMainLooper())
    private var resumed: WeakReference<Activity>? = null
    private var current: Shown? = null
    private var installed = false

    private class Shown(val activity: Activity, val root: View, val card: View, val hide: Runnable)

    /** Called once from [YueApp.onCreate] in every process. */
    fun install(app: Application) {
        if (installed) return
        installed = true
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(a: Activity) { resumed = WeakReference(a) }
            override fun onActivityPaused(a: Activity) {
                if (resumed?.get() === a) resumed = null
                if (current?.activity === a) removeNow()
            }
            override fun onActivityDestroyed(a: Activity) {
                if (current?.activity === a) removeNow()
            }
            override fun onActivityCreated(a: Activity, s: Bundle?) {}
            override fun onActivityStarted(a: Activity) {}
            override fun onActivityStopped(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, outState: Bundle) {}
        })
    }

    fun show(ctx: Context, resId: Int, kind: Kind = Kind.INFO, long: Boolean = false) =
        show(ctx, ctx.getString(resId), kind, long)

    fun show(
        ctx: Context,
        text: CharSequence,
        kind: Kind = Kind.INFO,
        long: Boolean = false,
        actionLabel: CharSequence? = null,
        onAction: (() -> Unit)? = null
    ) {
        val appCtx = ctx.applicationContext
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { show(appCtx, text, kind, long, actionLabel, onAction) }
            return
        }
        val activity = resumed?.get()?.takeIf { !it.isFinishing && !it.isDestroyed && it.window?.decorView?.windowToken != null }
        if (activity == null) {
            removeNow()
            Toast.makeText(appCtx, text, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
            return
        }
        try {
            present(activity, text, kind, long, actionLabel, onAction)
        } catch (_: RuntimeException) {
            removeNow()
            Toast.makeText(appCtx, text, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
        }
    }

    private fun present(
        act: Activity,
        text: CharSequence,
        kind: Kind,
        long: Boolean,
        actionLabel: CharSequence?,
        onAction: (() -> Unit)?
    ) {
        removeNow()
        val p = YueTheme.resolve(act, YueApp.isIncognitoProcess)
        val tint = if (kind == Kind.ERROR) p.danger else p.accent
        val soft = if (kind == Kind.ERROR) (p.danger and 0x00FFFFFF) or 0x24000000 else p.accentSoft
        val iconPath = when (kind) {
            Kind.SUCCESS -> YueIcons.CHECK_CIRCLE
            Kind.ERROR -> YueIcons.WARN
            Kind.DOWNLOAD -> YueIcons.DOWNLOAD
            Kind.INFO -> YueIcons.INFO
        }
        val dp = { v: Float -> YueTheme.dp(act, v) }

        val card = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = YueTheme.rounded(
                p.surface, 20f, act,
                if (p.isDark) p.divider else 0,
                if (p.isDark) 0.8f else 0f
            )
            elevation = YueTheme.dpF(act, 8f)
            minimumHeight = dp(52f)
            setPadding(dp(10f), dp(8f), dp(if (actionLabel != null) 6f else 18f), dp(8f))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val bubble = ImageView(act).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(act, iconPath, tint, 18f))
            background = YueTheme.rounded(soft, 16f, act)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            layoutParams = LinearLayout.LayoutParams(dp(32f), dp(32f)).apply { marginEnd = dp(12f) }
        }
        val label = TextView(act).apply {
            this.text = text
            setTextColor(p.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = YueTheme.typefaceMedium()
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.MIDDLE
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        card.addView(bubble)
        card.addView(label)

        val root = FrameLayout(act).apply {
            // Room around the card for its shadow, which the small window would otherwise clip.
            setPadding(dp(16f), dp(12f), dp(16f), dp(16f))
            clipToPadding = false
        }
        val maxW = minOf(act.resources.displayMetrics.widthPixels, dp(520f))
        root.addView(card, FrameLayout.LayoutParams(maxW - dp(32f), ViewGroup.LayoutParams.WRAP_CONTENT))

        val hide = Runnable { dismiss() }
        if (actionLabel != null && onAction != null) {
            card.addView(TextView(act).apply {
                this.text = actionLabel
                setTextColor(tint)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                typeface = YueTheme.typefaceMedium()
                gravity = Gravity.CENTER
                minWidth = dp(56f)
                setPadding(dp(12f), 0, dp(12f), 0)
                background = YueTheme.rounded(soft, 14f, act)
                isClickable = true
                setOnClickListener {
                    dismiss()
                    runCatching { onAction() }
                }
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36f)).apply { marginStart = dp(8f) }
            })
        }

        val lp = WindowManager.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                (if (onAction == null) WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE else 0),
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            // Above Yue's bottom toolbar; the window manager already keeps it clear of the navigation bar.
            y = dp(64f)
            windowAnimations = 0
            title = "YueToast"
        }
        act.windowManager.addView(root, lp)

        card.alpha = 0f
        card.translationY = YueTheme.dpF(act, 20f)
        card.scaleX = 0.96f
        card.scaleY = 0.96f
        card.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
            .setDuration(YueMotion.ENTER_MS - 60L).setInterpolator(YueMotion.DECELERATE).start()

        current = Shown(act, root, card, hide)
        main.postDelayed(hide, if (onAction != null) ACTION_MS else if (long) LONG_MS else SHORT_MS)
    }

    /** Fades the current toast out. */
    fun dismiss() {
        val s = current ?: return
        main.removeCallbacks(s.hide)
        s.card.animate().cancel()
        s.card.animate().alpha(0f).translationY(YueTheme.dpF(s.activity, 12f))
            .setDuration(YueMotion.EXIT_MS).setInterpolator(YueMotion.ACCELERATE)
            .withEndAction { if (current === s) removeNow() }
            .start()
    }

    private fun removeNow() {
        val s = current ?: return
        current = null
        main.removeCallbacks(s.hide)
        s.card.animate().cancel()
        runCatching { s.activity.windowManager.removeViewImmediate(s.root) }
    }
}
