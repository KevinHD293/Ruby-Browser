package vn.tp.yue.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.TypedValue
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import vn.tp.yue.ai.AgentActionCard
import vn.tp.yue.core.YueBrowserActivity

/**
 * Interactive YOYO/Gemini-style Action Card rendered inline inside A Yue chat turns.
 */
object YueAiActionCardView {

    fun build(ctx: Context, card: AgentActionCard, palette: YueTheme.Palette): LinearLayout {
        val iconPath = when (card.kind) {
            "web" -> YueIcons.EXTERNAL
            "timer", "alarm" -> YueIcons.CLOCK
            "dial", "sms" -> YueIcons.SHARE
            "assistant" -> YueIcons.YUE_STAR
            "memory", "skill" -> YueIcons.STAR
            "reminder" -> YueIcons.BELL
            "watch" -> YueIcons.RELOAD
            "screenshot" -> YueIcons.IMAGE
            else -> YueIcons.FLASH
        }

        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(YueTheme.dp(ctx, 12f), YueTheme.dp(ctx, 9f), YueTheme.dp(ctx, 12f), YueTheme.dp(ctx, 9f))
            background = YueTheme.ripple(ctx, palette.pillBg, 14f, palette.isDark)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = YueTheme.dp(ctx, 6f)
            }

            addView(ImageView(ctx).apply {
                scaleType = ImageView.ScaleType.CENTER
                setImageDrawable(YueIcons.stroke(ctx, iconPath, palette.accent, 17f))
                layoutParams = LinearLayout.LayoutParams(YueTheme.dp(ctx, 28f), YueTheme.dp(ctx, 28f)).apply {
                    marginEnd = YueTheme.dp(ctx, 8f)
                }
            })

            val col = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            col.addView(TextView(ctx).apply {
                text = card.title
                setTextColor(palette.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                maxLines = 1
            })
            if (card.subtitle.isNotBlank()) {
                col.addView(TextView(ctx).apply {
                    text = card.subtitle
                    setTextColor(palette.textSecondary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    maxLines = 1
                })
            }
            addView(col)

            if (card.actionUrl.isNotBlank() || card.actionPackage.isNotBlank()) {
                addView(ImageView(ctx).apply {
                    scaleType = ImageView.ScaleType.CENTER
                    setImageDrawable(YueIcons.stroke(ctx, YueIcons.CHEVRON_RIGHT, palette.textSecondary, 15f))
                    layoutParams = LinearLayout.LayoutParams(YueTheme.dp(ctx, 24f), YueTheme.dp(ctx, 24f))
                })
                setOnClickListener {
                    if (card.actionUrl.isNotBlank()) {
                        val uri = Uri.parse(card.actionUrl)
                        val isHttp = uri.scheme.equals("http", true) || uri.scheme.equals("https", true)
                        if (isHttp && card.actionPackage.isBlank()) {
                            ctx.startActivity(
                                Intent(ctx, YueBrowserActivity::class.java).apply {
                                    action = Intent.ACTION_VIEW
                                    data = uri
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                            )
                        } else {
                            val extIntent = Intent(Intent.ACTION_VIEW).apply {
                                if (card.kind == "screenshot" && uri.scheme.equals("content", true)) {
                                    setDataAndType(uri, "image/*")
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                } else {
                                    data = uri
                                }
                                if (card.actionPackage.isNotBlank()) setPackage(card.actionPackage)
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            runCatching { ctx.startActivity(extIntent) }.onFailure {
                                if (card.actionPackage.isNotBlank()) {
                                    ctx.packageManager.getLaunchIntentForPackage(card.actionPackage)?.let { launch ->
                                        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        ctx.startActivity(launch)
                                    }
                                }
                            }
                        }
                    } else if (card.actionPackage.isNotBlank()) {
                        ctx.packageManager.getLaunchIntentForPackage(card.actionPackage)?.let { launch ->
                            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            ctx.startActivity(launch)
                        }
                    }
                }
            }
        }
    }
}
