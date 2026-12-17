package vn.tp.yue.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.method.LinkMovementMethod
import android.text.style.BackgroundColorSpan
import android.text.style.ClickableSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import vn.tp.yue.R
import vn.tp.yue.core.YueBrowserActivity

/**
 * Pure Kotlin lightweight Markdown renderer for A Yue chat bubbles (zero external dependencies):
 * - Separates fenced ```code``` blocks into rounded monospace cards with 1-tap Copy
 * - Renders headings, bullet lists, **bold**, *italic*, `inline code`, and clickable URLs
 */
object YueMarkdownRenderer {

    private val FENCE_RE = Regex("```([a-zA-Z0-9_-]*)\\n?([\\s\\S]*?)```")
    private val URL_RE = Regex("https?://[^\\s)<>\"']+")

    fun renderInto(ctx: Context, container: LinearLayout, markdown: String, palette: YueTheme.Palette, maxWidthPx: Int) {
        container.removeAllViews()
        var cursor = 0
        for (match in FENCE_RE.findAll(markdown)) {
            if (match.range.first > cursor) {
                val prose = markdown.substring(cursor, match.range.first).trim()
                if (prose.isNotEmpty()) {
                    container.addView(buildProseView(ctx, prose, palette, maxWidthPx))
                }
            }
            val lang = match.groupValues[1].trim()
            val code = match.groupValues[2].trimEnd()
            container.addView(buildCodeCard(ctx, lang, code, palette, maxWidthPx))
            cursor = match.range.last + 1
        }
        if (cursor < markdown.length) {
            val tail = markdown.substring(cursor).trim()
            if (tail.isNotEmpty()) {
                container.addView(buildProseView(ctx, tail, palette, maxWidthPx))
            }
        } else if (container.childCount == 0) {
            container.addView(buildProseView(ctx, markdown, palette, maxWidthPx))
        }
    }

    private fun buildProseView(ctx: Context, text: String, palette: YueTheme.Palette, maxWidthPx: Int): TextView {
        return TextView(ctx).apply {
            this.text = formatInlineAndBlocks(ctx, text, palette)
            setTextColor(palette.textPrimary)
            setLinkTextColor(palette.accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            setTextIsSelectable(true)
            movementMethod = LinkMovementMethod.getInstance()
            maxWidth = maxWidthPx
        }
    }

    private fun buildCodeCard(
        ctx: Context,
        lang: String,
        code: String,
        palette: YueTheme.Palette,
        maxWidthPx: Int
    ): LinearLayout {
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = YueTheme.rounded(palette.pillBg, 12f, ctx)
            setPadding(YueTheme.dp(ctx, 10f), YueTheme.dp(ctx, 8f), YueTheme.dp(ctx, 10f), YueTheme.dp(ctx, 10f))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = YueTheme.dp(ctx, 6f)
                bottomMargin = YueTheme.dp(ctx, 6f)
            }
        }
        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(TextView(ctx).apply {
            text = lang.ifBlank { "code" }
            setTextColor(palette.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        header.addView(ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(ctx, YueIcons.COPY, palette.textSecondary, 14f))
            background = YueTheme.ripple(ctx, Color.TRANSPARENT, 12f, palette.isDark)
            layoutParams = LinearLayout.LayoutParams(YueTheme.dp(ctx, 28f), YueTheme.dp(ctx, 28f))
            setOnClickListener {
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("code", code))
                YueToast.show(ctx, ctx.getString(R.string.ai_copied))
            }
        })
        card.addView(header)
        card.addView(TextView(ctx).apply {
            text = code
            typeface = Typeface.MONOSPACE
            setTextColor(palette.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextIsSelectable(true)
            maxWidth = maxWidthPx
        })
        return card
    }

    private fun formatInlineAndBlocks(ctx: Context, raw: String, palette: YueTheme.Palette): CharSequence {
        val sb = SpannableStringBuilder()
        val lines = raw.split('\n')
        for ((idx, rawLine) in lines.withIndex()) {
            if (idx > 0) sb.append('\n')
            val line = rawLine.trimEnd()
            when {
                line.startsWith("### ") -> appendStyledLine(ctx, sb, line.removePrefix("### "), palette, bold = true, scale = 1.08f)
                line.startsWith("## ") -> appendStyledLine(ctx, sb, line.removePrefix("## "), palette, bold = true, scale = 1.14f)
                line.startsWith("# ") -> appendStyledLine(ctx, sb, line.removePrefix("# "), palette, bold = true, scale = 1.2f)
                line.startsWith("- ") || line.startsWith("* ") -> {
                    sb.append("  \u2022 ")
                    appendInlineSpans(ctx, sb, line.substring(2), palette)
                }
                else -> appendInlineSpans(ctx, sb, line, palette)
            }
        }
        return sb
    }

    private fun appendStyledLine(
        ctx: Context,
        sb: SpannableStringBuilder,
        text: String,
        palette: YueTheme.Palette,
        bold: Boolean,
        scale: Float
    ) {
        val start = sb.length
        appendInlineSpans(ctx, sb, text, palette)
        val end = sb.length
        if (end > start) {
            if (bold) sb.setSpan(StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(RelativeSizeSpan(scale), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private fun appendInlineSpans(ctx: Context, sb: SpannableStringBuilder, input: String, palette: YueTheme.Palette) {
        val segmentStart = sb.length
        var i = 0
        while (i < input.length) {
            if (input.startsWith("**", i)) {
                val close = input.indexOf("**", i + 2)
                if (close > i + 2) {
                    val start = sb.length
                    sb.append(input.substring(i + 2, close))
                    sb.setSpan(StyleSpan(Typeface.BOLD), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    i = close + 2
                    continue
                }
            }
            if (input[i] == '`') {
                val close = input.indexOf('`', i + 1)
                if (close > i + 1) {
                    val start = sb.length
                    sb.append(input.substring(i + 1, close))
                    sb.setSpan(TypefaceSpan("monospace"), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    sb.setSpan(BackgroundColorSpan(palette.pillBg), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    i = close + 1
                    continue
                }
            }
            if (input[i] == '*' && (i + 1 < input.length && input[i + 1] != ' ')) {
                val close = input.indexOf('*', i + 1)
                if (close > i + 1) {
                    val start = sb.length
                    sb.append(input.substring(i + 1, close))
                    sb.setSpan(StyleSpan(Typeface.ITALIC), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    i = close + 1
                    continue
                }
            }
            sb.append(input[i])
            i++
        }

        // Linkify URLs inside the newly appended segment
        val segment = sb.subSequence(segmentStart, sb.length).toString()
        for (m in URL_RE.findAll(segment)) {
            val url = m.value.trimEnd('.', ',', ';', ')')
            val s = segmentStart + m.range.first
            val e = s + url.length
            if (e <= sb.length) {
                sb.setSpan(object : ClickableSpan() {
                    override fun onClick(widget: View) {
                        ctx.startActivity(Intent(ctx, YueBrowserActivity::class.java).apply {
                            action = Intent.ACTION_VIEW
                            data = Uri.parse(url)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        })
                    }
                }, s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
    }
}
