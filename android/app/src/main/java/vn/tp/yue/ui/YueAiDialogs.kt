package vn.tp.yue.ui

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.Window
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import vn.tp.yue.R
import vn.tp.yue.ai.AiSession
import vn.tp.yue.ai.YueAiRepository
import vn.tp.yue.ai.YueDeviceAssistants
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Yue-styled bottom sheets for A Yue conversation history and device assistant handoff.
 */
object YueAiDialogs {

    private fun showSheet(
        activity: Activity,
        palette: YueTheme.Palette,
        title: String,
        contentBuilder: (YueSheetDialog, LinearLayout) -> Unit
    ) {
        if (activity.isFinishing || activity.isDestroyed) return
        val dialog = YueSheetDialog(activity, bottomSheet = true)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setCancelable(true)

        val outer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.BOTTOM
            setBackgroundColor(Color.TRANSPARENT)
            setOnClickListener { dialog.dismiss() }
        }
        val wrap = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = YueTheme.rounded(palette.bg, 22f, activity)
            setPadding(0, YueTheme.dp(activity, 12f), 0, YueTheme.dp(activity, 12f))
            setOnClickListener { }
        }
        wrap.addView(TextView(activity).apply {
            text = title
            setTextColor(palette.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f)
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(YueTheme.dp(activity, 18f), YueTheme.dp(activity, 4f), YueTheme.dp(activity, 18f), YueTheme.dp(activity, 10f))
        })
        val scroll = ScrollView(activity)
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(YueTheme.dp(activity, 16f), 0, YueTheme.dp(activity, 16f), YueTheme.dp(activity, 8f))
        }
        contentBuilder(dialog, content)
        scroll.addView(content)
        wrap.addView(scroll)
        outer.addView(wrap)
        dialog.setContentView(outer)
        dialog.attach(outer, wrap, scroll)
        dialog.window?.apply {
            decorView.setPadding(0, 0, 0, 0)
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setGravity(Gravity.BOTTOM)
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
        }
        dialog.show()
    }

    fun showHistorySheet(
        activity: Activity,
        palette: YueTheme.Palette,
        repo: YueAiRepository,
        onSelect: (AiSession) -> Unit,
        onDeletedCurrent: (Long) -> Unit
    ) {
        val sessions = repo.listSessions()
        showSheet(activity, palette, activity.getString(R.string.ai_history)) { sheet, content ->
            if (sessions.isEmpty()) {
                content.addView(TextView(activity).apply {
                    text = activity.getString(R.string.ai_history_empty)
                    setTextColor(palette.textSecondary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    setPadding(0, YueTheme.dp(activity, 16f), 0, YueTheme.dp(activity, 16f))
                })
            } else {
                val fmt = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault())
                for (s in sessions) {
                    val row = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(YueTheme.dp(activity, 12f), YueTheme.dp(activity, 10f), YueTheme.dp(activity, 8f), YueTheme.dp(activity, 10f))
                        background = YueTheme.ripple(activity, palette.surface, 14f, palette.isDark)
                        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = YueTheme.dp(activity, 8f)
                        }
                        setOnClickListener {
                            sheet.dismiss()
                            onSelect(s)
                        }
                    }
                    val textCol = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    textCol.addView(TextView(activity).apply {
                        text = s.title
                        setTextColor(palette.textPrimary)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                        maxLines = 1
                    })
                    textCol.addView(TextView(activity).apply {
                        text = fmt.format(Date(s.updatedMs))
                        setTextColor(palette.textSecondary)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    })
                    val delBtn = ImageView(activity).apply {
                        scaleType = ImageView.ScaleType.CENTER
                        setImageDrawable(YueIcons.stroke(activity, YueIcons.TRASH, palette.danger, 17f))
                        background = YueTheme.ripple(activity, Color.TRANSPARENT, 18f, palette.isDark)
                        layoutParams = LinearLayout.LayoutParams(YueTheme.dp(activity, 36f), YueTheme.dp(activity, 36f))
                        setOnClickListener {
                            repo.deleteSession(s.id)
                            onDeletedCurrent(s.id)
                            sheet.dismiss()
                        }
                    }
                    row.addView(textCol)
                    row.addView(delBtn)
                    content.addView(row)
                }
            }
        }
    }

    fun showDeviceAssistantsSheet(
        activity: Activity,
        palette: YueTheme.Palette,
        currentDraft: String
    ) {
        val list = YueDeviceAssistants.discoverAssistants(activity)
        showSheet(activity, palette, activity.getString(R.string.ai_device_assistants)) { sheet, content ->
            if (list.isEmpty()) {
                content.addView(TextView(activity).apply {
                    text = activity.getString(R.string.ai_device_assistants_empty)
                    setTextColor(palette.textSecondary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    setPadding(0, YueTheme.dp(activity, 12f), 0, YueTheme.dp(activity, 12f))
                })
            } else {
                for (info in list) {
                    val row = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(YueTheme.dp(activity, 14f), YueTheme.dp(activity, 11f), YueTheme.dp(activity, 14f), YueTheme.dp(activity, 11f))
                        background = YueTheme.ripple(activity, palette.surface, 14f, palette.isDark)
                        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = YueTheme.dp(activity, 8f)
                        }
                        setOnClickListener {
                            sheet.dismiss()
                            YueDeviceAssistants.handoffToAssistant(activity, info, currentDraft)
                        }
                    }
                    row.addView(TextView(activity).apply {
                        text = activity.getString(R.string.ai_handoff_prefix, info.label)
                        setTextColor(palette.textPrimary)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                    })
                    row.addView(TextView(activity).apply {
                        text = info.packageName
                        setTextColor(palette.textSecondary)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    })
                    content.addView(row)
                }
            }
        }
    }

    fun showMemoryManagerSheet(
        activity: Activity,
        palette: YueTheme.Palette,
        repo: YueAiRepository,
        onChanged: () -> Unit
    ) {
        val mems = repo.listMemories()
        showSheet(activity, palette, activity.getString(R.string.ai_memory_title)) { sheet, content ->
            if (mems.isEmpty()) {
                content.addView(TextView(activity).apply {
                    text = activity.getString(R.string.ai_memory_empty)
                    setTextColor(palette.textSecondary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    setPadding(0, YueTheme.dp(activity, 12f), 0, YueTheme.dp(activity, 12f))
                })
            } else {
                for ((k, v) in mems) {
                    val row = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(YueTheme.dp(activity, 14f), YueTheme.dp(activity, 10f), YueTheme.dp(activity, 8f), YueTheme.dp(activity, 10f))
                        background = YueTheme.rounded(palette.surface, 14f, activity)
                        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = YueTheme.dp(activity, 8f)
                        }
                    }
                    val col = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    col.addView(TextView(activity).apply {
                        text = k
                        setTextColor(palette.accent)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        setTypeface(null, android.graphics.Typeface.BOLD)
                    })
                    col.addView(TextView(activity).apply {
                        text = v
                        setTextColor(palette.textPrimary)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    })
                    val delBtn = ImageView(activity).apply {
                        scaleType = ImageView.ScaleType.CENTER
                        setImageDrawable(YueIcons.stroke(activity, YueIcons.TRASH, palette.danger, 17f))
                        background = YueTheme.ripple(activity, Color.TRANSPARENT, 18f, palette.isDark)
                        layoutParams = LinearLayout.LayoutParams(YueTheme.dp(activity, 36f), YueTheme.dp(activity, 36f))
                        setOnClickListener {
                            repo.deleteMemory(k)
                            onChanged()
                            sheet.dismiss()
                            showMemoryManagerSheet(activity, palette, repo, onChanged)
                        }
                    }
                    row.addView(col)
                    row.addView(delBtn)
                    content.addView(row)
                }
                content.addView(TextView(activity).apply {
                    text = activity.getString(R.string.ai_clear_memories)
                    gravity = Gravity.CENTER
                    setTextColor(palette.danger)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    setTypeface(null, android.graphics.Typeface.BOLD)
                    setPadding(YueTheme.dp(activity, 12f), YueTheme.dp(activity, 11f), YueTheme.dp(activity, 12f), YueTheme.dp(activity, 11f))
                    background = YueTheme.ripple(activity, YueTheme.withAlpha(palette.danger, if (palette.isDark) 36 else 20), 14f, palette.isDark)
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = YueTheme.dp(activity, 4f)
                    }
                    setOnClickListener {
                        repo.clearMemories()
                        onChanged()
                        sheet.dismiss()
                    }
                })
            }
        }
    }

    fun showSkillsManagerSheet(
        activity: Activity,
        palette: YueTheme.Palette,
        repo: YueAiRepository,
        onChanged: () -> Unit
    ) {
        repo.seedDefaultSkillsIfEmpty()
        val skills = repo.listSkills(32)
        showSheet(activity, palette, activity.getString(R.string.ai_skills_title)) { sheet, content ->
            if (skills.isEmpty()) {
                content.addView(TextView(activity).apply {
                    text = activity.getString(R.string.ai_skills_empty)
                    setTextColor(palette.textSecondary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    setPadding(0, YueTheme.dp(activity, 12f), 0, YueTheme.dp(activity, 12f))
                })
            } else {
                for (sk in skills) {
                    val row = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(YueTheme.dp(activity, 14f), YueTheme.dp(activity, 10f), YueTheme.dp(activity, 8f), YueTheme.dp(activity, 10f))
                        background = YueTheme.rounded(palette.surface, 14f, activity)
                        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = YueTheme.dp(activity, 8f)
                        }
                    }
                    val col = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    col.addView(TextView(activity).apply {
                        text = sk.name
                        setTextColor(palette.textPrimary)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                        setTypeface(null, android.graphics.Typeface.BOLD)
                    })
                    col.addView(TextView(activity).apply {
                        text = sk.triggerKeywords
                        setTextColor(palette.accent)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        setPadding(0, YueTheme.dp(activity, 2f), 0, YueTheme.dp(activity, 2f))
                    })
                    col.addView(TextView(activity).apply {
                        text = sk.instructions
                        setTextColor(palette.textSecondary)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                        maxLines = 2
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    })
                    val delBtn = ImageView(activity).apply {
                        scaleType = ImageView.ScaleType.CENTER
                        setImageDrawable(YueIcons.stroke(activity, YueIcons.TRASH, palette.danger, 17f))
                        background = YueTheme.ripple(activity, Color.TRANSPARENT, 18f, palette.isDark)
                        layoutParams = LinearLayout.LayoutParams(YueTheme.dp(activity, 36f), YueTheme.dp(activity, 36f))
                        setOnClickListener {
                            repo.deleteSkill(sk.name)
                            onChanged()
                            sheet.dismiss()
                            showSkillsManagerSheet(activity, palette, repo, onChanged)
                        }
                    }
                    row.addView(col)
                    row.addView(delBtn)
                    content.addView(row)
                }
            }
        }
    }
}
