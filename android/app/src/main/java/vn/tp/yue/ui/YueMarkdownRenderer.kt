package vn.tp.yue.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.net.Uri
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.method.LinkMovementMethod
import android.text.style.BackgroundColorSpan
import android.text.style.ClickableSpan
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import vn.tp.yue.R
import vn.tp.yue.core.YueBrowserActivity
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Tier-2 Generative UI Widget Studio v2 (12 widget types) & Tier-3 Rich Markdown Pro Renderer (pure Android Views/Canvas).
 */
object YueMarkdownRenderer {

    private const val COLOR_EMERALD = 0xFF2E9E5B.toInt()
    private const val COLOR_CRIMSON = 0xFFD94B4B.toInt()
    private const val COLOR_AZURE = 0xFF3B8BEB.toInt()
    private const val COLOR_AMBER = 0xFFD98A2B.toInt()
    private const val COLOR_PLUM = 0xFF8E63D9.toInt()
    private const val COLOR_ROSE = 0xFFD95B6B.toInt()

    private val FENCE_RE = Regex("```([a-zA-Z0-9_-]*)\\n?([\\s\\S]*?)```")
    private val WIDGET_FENCE_RE = Regex("```yue-widget[\\s\\S]*?```", RegexOption.IGNORE_CASE)
    private val URL_RE = Regex("https?://[^\\s)<>\"']+")
    private val NUMBERED_RE = Regex("^(\\d{1,2}\\.)\\s+(.*)$")
    private val HR_RE = Regex("^[-*_]{3,}$")
    private val TABLE_SEP_RE = Regex("^\\|?\\s*:?-{2,}:?\\s*(\\|\\s*:?-{2,}:?\\s*)+\\|?$")

    fun stripWidgetsForSpeech(raw: String): String {
        val noWidgets = WIDGET_FENCE_RE.replace(raw, " ")
        val idx = noWidgets.indexOf("```yue-widget", ignoreCase = true)
        val trimmed = if (idx >= 0) noWidgets.substring(0, idx) else noWidgets
        return FENCE_RE.replace(trimmed, " ").replace(Regex("[#*>|`]+"), " ").replace(Regex("\\s{2,}"), " ").trim()
    }

    fun streamingSafeSpeechText(raw: String): String {
        val noClosed = FENCE_RE.replace(raw, " ")
        val openFence = noClosed.indexOf("```")
        val stable = if (openFence >= 0) noClosed.substring(0, openFence) else noClosed.trimEnd('`')
        return stable.replace(Regex("[#*>`|]"), " ")
    }

    fun hideWidgetCodeForStream(raw: String): String {
        val replacedClosed = WIDGET_FENCE_RE.replace(raw, "\n\u2026\n")
        val idx = replacedClosed.indexOf("```yue-widget", ignoreCase = true)
        return if (idx >= 0) "${replacedClosed.substring(0, idx)}\n\u2026" else replacedClosed
    }

    fun renderInto(
        ctx: Context,
        container: LinearLayout,
        markdown: String,
        palette: YueTheme.Palette,
        maxWidthPx: Int,
        onMarkdownMutated: ((String) -> Unit)? = null
    ) {
        container.removeAllViews()
        var liveMd = markdown
        var cursor = 0
        for (match in FENCE_RE.findAll(markdown)) {
            if (match.range.first > cursor) {
                val prose = markdown.substring(cursor, match.range.first).trim()
                if (prose.isNotEmpty()) renderProseBlocks(ctx, container, prose, palette, maxWidthPx)
            }
            val lang = match.groupValues[1].trim()
            val rawFence = match.value
            val body = match.groupValues[2].trim()
            if (lang.equals("yue-widget", ignoreCase = true)) {
                var currentFence = rawFence
                val onSaveJson: ((JSONObject) -> Unit)? = if (onMarkdownMutated != null) {
                    { updatedObj ->
                        val nextFence = "```yue-widget\n$updatedObj\n```"
                        if (liveMd.contains(currentFence)) {
                            liveMd = liveMd.replace(currentFence, nextFence)
                            currentFence = nextFence
                            onMarkdownMutated(liveMd)
                        }
                    }
                } else null
                runCatching { buildWidget(ctx, JSONObject(body), palette, maxWidthPx, onSaveJson) }
                    .getOrNull()?.let { container.addView(it) }
            } else {
                container.addView(buildCodeCard(ctx, lang, match.groupValues[2].trimEnd(), palette, maxWidthPx))
            }
            cursor = match.range.last + 1
        }
        if (cursor < markdown.length) {
            val tail = markdown.substring(cursor).trim()
            if (tail.isNotEmpty()) renderProseBlocks(ctx, container, tail, palette, maxWidthPx)
        } else if (container.childCount == 0) {
            renderProseBlocks(ctx, container, markdown, palette, maxWidthPx)
        }
    }

    private fun renderProseBlocks(ctx: Context, container: LinearLayout, raw: String, palette: YueTheme.Palette, maxWidthPx: Int) {
        val lines = raw.split('\n')
        val buf = ArrayList<String>()
        var i = 0
        fun flush() {
            val txt = buf.joinToString("\n").trim()
            buf.clear()
            if (txt.isNotEmpty()) container.addView(proseView(ctx, txt, palette, maxWidthPx))
        }
        while (i < lines.size) {
            val t = lines[i].trim()
            if (HR_RE.matches(t)) {
                flush()
                container.addView(View(ctx).apply {
                    setBackgroundColor(palette.divider)
                    layoutParams = lp(ctx, -1f, 0f, 8f, 8f).apply { height = 1 }
                })
                i++
                continue
            }
            if (t.startsWith("> ")) {
                flush()
                val qs = ArrayList<String>()
                while (i < lines.size && lines[i].trim().startsWith(">")) {
                    qs.add(lines[i].trim().removePrefix(">").trim())
                    i++
                }
                container.addView(buildCallout(ctx, qs.joinToString("\n"), palette, maxWidthPx))
                continue
            }
            if (t.contains('|') && i + 1 < lines.size && TABLE_SEP_RE.matches(lines[i + 1].trim())) {
                flush()
                val rows = ArrayList<List<String>>()
                rows.add(splitRow(lines[i]))
                i += 2
                while (i < lines.size && lines[i].trim().contains('|') && lines[i].trim().isNotEmpty()) {
                    rows.add(splitRow(lines[i]))
                    i++
                }
                container.addView(buildTable(ctx, rows, palette))
                continue
            }
            buf.add(lines[i])
            i++
        }
        flush()
    }

    private fun splitRow(line: String) = line.trim().removePrefix("|").removeSuffix("|").split('|').map { it.trim() }

    private fun minWidgetW(ctx: Context): Int =
        min(dp(ctx, 340f), (ctx.resources.displayMetrics.widthPixels * 0.80f).toInt())

    private fun chartPalette(palette: YueTheme.Palette): IntArray =
        intArrayOf(palette.accent, COLOR_EMERALD, COLOR_AZURE, COLOR_AMBER, COLOR_PLUM, COLOR_ROSE)

    private fun JSONObject.firstArr(vararg keys: String): JSONArray? {
        for (k in keys) optJSONArray(k)?.let { if (it.length() > 0) return it }
        return null
    }

    private fun JSONObject.firstStr(vararg keys: String): String {
        for (k in keys) {
            val v = optString(k).trim()
            if (v.isNotEmpty() && v != "null") return v
        }
        return ""
    }

    private fun buildTable(ctx: Context, rows: List<List<String>>, palette: YueTheme.Palette): View {
        val cols = rows.maxOfOrNull { it.size } ?: return View(ctx)
        val wrap = ll(ctx, true, YueTheme.rounded(palette.pillBg, 14f, ctx, palette.divider, 0.8f), 0f, 0f).apply {
            minimumWidth = minWidgetW(ctx)
        }
        val scroll = HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false }
        val table = ll(ctx, true, null, 0f, 0f)
        for ((rIdx, row) in rows.withIndex()) {
            val rv = ll(ctx, false, null, 0f, 0f).apply {
                when {
                    rIdx == 0 -> setBackgroundColor(palette.accentSoft)
                    rIdx % 2 == 0 -> setBackgroundColor(YueTheme.withAlpha(palette.bg, if (palette.isDark) 70 else 95))
                }
            }
            for (c in 0 until cols) {
                val cell = TextView(ctx)
                cell.text = formatInlineAndBlocks(ctx, row.getOrElse(c) { "" }, palette)
                cell.setTextColor(if (rIdx == 0) palette.accent else palette.textPrimary)
                cell.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                if (rIdx == 0) cell.setTypeface(cell.typeface, Typeface.BOLD)
                cell.setPadding(dp(ctx, 11f), dp(ctx, 8f), dp(ctx, 11f), dp(ctx, 8f))
                cell.minWidth = dp(ctx, 76f)
                cell.maxWidth = dp(ctx, 220f)
                rv.addView(cell)
            }
            table.addView(rv)
            if (rIdx < rows.lastIndex) {
                table.addView(View(ctx).apply {
                    setBackgroundColor(palette.divider)
                    layoutParams = LinearLayout.LayoutParams(-1, 1)
                })
            }
        }
        scroll.addView(table)
        wrap.addView(scroll)
        return wrap
    }

    private fun buildCallout(ctx: Context, text: String, palette: YueTheme.Palette, maxWidthPx: Int): LinearLayout {
        val box = ll(ctx, false, YueIllustrations.tintedCardBackground(ctx, palette.accent, palette, 13f, ripple = false), 11f, 9f)
        box.addView(View(ctx).apply {
            background = YueTheme.rounded(palette.accent, 2f, ctx)
            layoutParams = LinearLayout.LayoutParams(dp(ctx, 3f), -1).apply { marginEnd = dp(ctx, 10f) }
        })
        box.addView(proseView(ctx, text, palette, maxWidthPx).apply { setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f) })
        return box
    }

    private fun buildWidget(
        ctx: Context,
        obj: JSONObject,
        palette: YueTheme.Palette,
        maxWidthPx: Int,
        onSaveJson: ((JSONObject) -> Unit)? = null
    ): View? =
        when (obj.optString("type").trim().lowercase()) {
            "metrics" -> wMetrics(ctx, obj, palette)
            "timeline" -> wTimeline(ctx, obj, palette)
            "checklist" -> wChecklist(ctx, obj, palette, onSaveJson)
            "compare" -> wCompare(ctx, obj, palette)
            "bars" -> wBars(ctx, obj, palette)
            "quote" -> wQuote(ctx, obj, palette, maxWidthPx)
            "steps" -> wSteps(ctx, obj, palette, maxWidthPx)
            "alert" -> wAlert(ctx, obj, palette, maxWidthPx)
            "vocab" -> wVocab(ctx, obj, palette, maxWidthPx)
            "profile", "specs", "kv" -> wProfile(ctx, obj, palette)
            "recipe" -> wRecipe(ctx, obj, palette)
            "donut", "pie", "breakdown" -> wDonut(ctx, obj, palette)
            else -> null
        }

    // 1. Metrics KPI grid with trend pills
    private fun wMetrics(ctx: Context, obj: JSONObject, palette: YueTheme.Palette): LinearLayout? {
        val items = obj.firstArr("items", "metrics", "data") ?: return null
        val card = shell(ctx, obj.firstStr("title"), palette, iconPath = YueIcons.FLASH)
        val n = min(6, items.length())
        var idx = 0
        while (idx < n) {
            val row = ll(ctx, false, null, 0f, 0f).apply { layoutParams = lp(ctx, -1f, 0f, 6f) }
            for (c in 0..1) {
                val it = if (idx < n) items.optJSONObject(idx++) else null
                val tileBg = if (it != null) YueTheme.rounded(palette.bg, 11f, ctx, palette.divider, 0.7f) else null
                val tile = ll(ctx, true, tileBg, 10f, 9f).apply {
                    layoutParams = lp(ctx, 0f, 1f).apply { if (c == 0) marginEnd = dp(ctx, 6f) }
                }
                if (it != null) {
                    tile.addView(wtv(ctx, it.firstStr("label", "name", "title"), 11f, palette.textSecondary, false))
                    tile.addView(wtv(ctx, it.firstStr("value", "val"), 16.5f, palette.textPrimary, true).apply {
                        setPadding(0, dp(ctx, 2f), 0, 0)
                    })
                    val d = it.firstStr("delta", "change")
                    if (d.isNotEmpty()) {
                        val trendCol = when {
                            d.startsWith("+") -> COLOR_EMERALD
                            d.startsWith("-") -> COLOR_CRIMSON
                            else -> palette.accent
                        }
                        tile.addView(pill(ctx, d, trendCol, palette).apply {
                            layoutParams = lp(ctx, -2f, 0f, 4f)
                        })
                    }
                }
                row.addView(tile)
            }
            card.addView(row)
        }
        return card
    }

    // 2. Timeline with accent time pills and soft rails
    private fun wTimeline(ctx: Context, obj: JSONObject, palette: YueTheme.Palette): LinearLayout? {
        val steps = obj.firstArr("steps", "items", "events") ?: return null
        val card = shell(ctx, obj.firstStr("title"), palette, iconPath = YueIcons.CLOCK)
        val n = min(10, steps.length())
        for (i in 0 until n) {
            val st = steps.optJSONObject(i) ?: continue
            val row = ll(ctx, false, null, 0f, 0f).apply { layoutParams = lp(ctx, -1f, 0f, 8f) }
            val rail = ll(ctx, true, null, 0f, 0f).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(dp(ctx, 18f), -1).apply { marginEnd = dp(ctx, 8f) }
            }
            rail.addView(View(ctx).apply {
                background = YueTheme.rounded(palette.accent, 6f, ctx)
                layoutParams = LinearLayout.LayoutParams(dp(ctx, 9f), dp(ctx, 9f)).apply { topMargin = dp(ctx, 5f) }
            })
            if (i < n - 1) {
                rail.addView(View(ctx).apply {
                    setBackgroundColor(YueTheme.withAlpha(palette.accent, 75))
                    layoutParams = LinearLayout.LayoutParams(dp(ctx, 2f), 0, 1f).apply { topMargin = dp(ctx, 4f) }
                })
            }
            row.addView(rail)
            val col = ll(ctx, true, null, 0f, 0f).apply { layoutParams = lp(ctx, 0f, 1f) }
            val tm = st.firstStr("time", "step")
            val tt = st.firstStr("title", "name")
            if (tm.isNotEmpty()) {
                val hdr = ll(ctx, false, null, 0f, 0f).apply { gravity = Gravity.CENTER_VERTICAL }
                hdr.addView(pill(ctx, tm, palette.accent, palette).apply {
                    layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(ctx, 7f) }
                })
                hdr.addView(wtv(ctx, tt, 13f, palette.textPrimary, true).apply { layoutParams = lp(ctx, 0f, 1f) })
                col.addView(hdr)
            } else {
                col.addView(wtv(ctx, tt, 13f, palette.textPrimary, true))
            }
            st.firstStr("detail", "desc", "description").takeIf { it.isNotEmpty() }?.let {
                col.addView(wtv(ctx, it, 12f, palette.textSecondary, false).apply {
                    setPadding(0, dp(ctx, 3f), 0, 0)
                })
            }
            row.addView(col)
            card.addView(row)
        }
        return card
    }

    // 3. Interactive Checklist with live progress counter & bar
    private fun wChecklist(
        ctx: Context,
        obj: JSONObject,
        palette: YueTheme.Palette,
        onSaveJson: ((JSONObject) -> Unit)? = null
    ): LinearLayout? {
        val items = obj.firstArr("items", "tasks") ?: return null
        val counterPill = pill(ctx, "0/0", palette.accent, palette)
        val card = shell(ctx, obj.firstStr("title"), palette, iconPath = YueIcons.CHECK, badgeView = counterPill)

        val track = ll(ctx, false, YueTheme.rounded(palette.bg, 3f, ctx), 0f, 0f).apply {
            layoutParams = LinearLayout.LayoutParams(-1, dp(ctx, 5f)).apply {
                topMargin = dp(ctx, 6f)
                bottomMargin = dp(ctx, 4f)
            }
        }
        val fillBar = View(ctx).apply { background = YueTheme.rounded(palette.accent, 3f, ctx) }
        val remainBar = View(ctx)
        track.addView(fillBar)
        track.addView(remainBar)
        card.addView(track)

        val states = ArrayList<Boolean>()
        fun updateProgress() {
            val total = states.size.coerceAtLeast(1)
            val doneCnt = states.count { it }
            counterPill.text = "$doneCnt/${states.size}"
            (fillBar.layoutParams as LinearLayout.LayoutParams).weight = doneCnt.toFloat()
            (remainBar.layoutParams as LinearLayout.LayoutParams).weight = (total - doneCnt).coerceAtLeast(0).toFloat()
            fillBar.layoutParams = fillBar.layoutParams
            remainBar.layoutParams = remainBar.layoutParams
            track.requestLayout()
        }

        for (i in 0 until min(12, items.length())) {
            val raw = items.opt(i)
            val itemObj = raw as? JSONObject
            var done = itemObj?.let { it.optBoolean("done", it.optBoolean("checked", false)) } ?: false
            val txt = itemObj?.firstStr("text", "title", "label") ?: raw?.toString()?.trim().orEmpty()
            if (txt.isEmpty()) continue
            val rowIdx = states.size
            states.add(done)
            val row = ll(ctx, false, null, 0f, 5f).apply { gravity = Gravity.CENTER_VERTICAL }
            val box = ImageView(ctx).apply {
                scaleType = ImageView.ScaleType.CENTER
                layoutParams = LinearLayout.LayoutParams(dp(ctx, 20f), dp(ctx, 20f)).apply { marginEnd = dp(ctx, 10f) }
            }
            val tv = wtv(ctx, txt, 13f, palette.textPrimary, false).apply { layoutParams = lp(ctx, 0f, 1f) }
            fun sync() {
                box.background = if (done) YueTheme.rounded(palette.accent, 6f, ctx) else YueTheme.rounded(Color.TRANSPARENT, 6f, ctx, palette.accent, 1.5f)
                box.setImageDrawable(if (done) YueIcons.stroke(ctx, YueIcons.CHECK, YueTheme.onAccent(palette), 13f) else null)
                tv.setTextColor(if (done) palette.textSecondary else palette.textPrimary)
                tv.paintFlags = if (done) tv.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG else tv.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
            }
            sync()
            row.setOnClickListener {
                done = !done
                states[rowIdx] = done
                sync()
                updateProgress()
                val updated = itemObj ?: JSONObject().put("text", txt)
                updated.put("done", done)
                if (itemObj == null) runCatching { items.put(i, updated) }
                onSaveJson?.invoke(obj)
            }
            row.addView(box)
            row.addView(tv)
            card.addView(row)
        }
        updateProgress()
        return card
    }

    // 4. Option Comparison with price/score pills and tinted pros/cons
    private fun wCompare(ctx: Context, obj: JSONObject, palette: YueTheme.Palette): LinearLayout? {
        val opts = obj.firstArr("options", "items") ?: return null
        val card = shell(ctx, obj.firstStr("title"), palette)
        for (i in 0 until min(4, opts.length())) {
            val opt = opts.optJSONObject(i) ?: continue
            val badge = opt.firstStr("badge", "tag")
            val priceOrScore = opt.firstStr("price", "score", "rating")
            val box = ll(ctx, true, YueTheme.rounded(palette.bg, 12f, ctx, if (badge.isNotEmpty()) palette.accent else palette.divider, if (badge.isNotEmpty()) 1.2f else 0.7f), 11f, 9f).apply {
                layoutParams = lp(ctx, -1f, 0f, 7f)
            }
            val top = ll(ctx, false, null, 0f, 0f).apply { gravity = Gravity.CENTER_VERTICAL }
            top.addView(wtv(ctx, opt.firstStr("name", "title"), 13.5f, palette.textPrimary, true).apply { layoutParams = lp(ctx, 0f, 1f) })
            if (priceOrScore.isNotEmpty()) {
                top.addView(pill(ctx, priceOrScore, COLOR_AZURE, palette).apply {
                    layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(ctx, 5f) }
                })
            }
            if (badge.isNotEmpty()) {
                top.addView(pill(ctx, badge, palette.accent, palette).apply {
                    layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(ctx, 5f) }
                })
            }
            box.addView(top)
            tagList(ctx, box, opt.firstArr("pros", "advantages"), "+", COLOR_EMERALD, palette)
            tagList(ctx, box, opt.firstArr("cons", "disadvantages"), "-", COLOR_CRIMSON, palette)
            card.addView(box)
        }
        return card
    }

    private fun tagList(ctx: Context, box: LinearLayout, arr: JSONArray?, sign: String, color: Int, palette: YueTheme.Palette) {
        if (arr == null) return
        for (j in 0 until min(4, arr.length())) {
            val txt = arr.optString(j).trim().takeIf { it.isNotEmpty() } ?: continue
            val row = ll(ctx, false, null, 0f, 0f).apply {
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = lp(ctx, -1f, 0f, 5f)
            }
            val dot = TextView(ctx).apply {
                text = sign
                setTextColor(color)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTypeface(typeface, Typeface.BOLD)
                gravity = Gravity.CENTER
                background = YueTheme.rounded(YueTheme.withAlpha(color, if (palette.isDark) 42 else 26), 5f, ctx)
                layoutParams = LinearLayout.LayoutParams(dp(ctx, 18f), dp(ctx, 18f)).apply { marginEnd = dp(ctx, 7f) }
            }
            row.addView(dot)
            row.addView(wtv(ctx, txt, 12f, palette.textPrimary, false).apply { layoutParams = lp(ctx, 0f, 1f) })
            box.addView(row)
        }
    }

    // 5. Horizontal Bars with harmonious 6-color palette & smooth rounded track
    private fun wBars(ctx: Context, obj: JSONObject, palette: YueTheme.Palette): LinearLayout? {
        val items = obj.firstArr("items", "bars", "data") ?: return null
        val card = shell(ctx, obj.firstStr("title"), palette)
        val colors = chartPalette(palette)
        for (i in 0 until min(6, items.length())) {
            val it = items.optJSONObject(i) ?: continue
            val valStr = it.firstStr("value", "val")
            var pct = it.optInt("pct", it.optInt("percent", it.optInt("percentage", -1)))
            if (pct < 0) pct = Regex("\\d{1,3}").find(valStr)?.value?.toIntOrNull() ?: 0
            pct = pct.coerceIn(0, 100)
            val barCol = colors[i % colors.size]

            val head = ll(ctx, false, null, 0f, 0f).apply { layoutParams = lp(ctx, -1f, 0f, 8f) }
            head.addView(wtv(ctx, it.firstStr("label", "name"), 12.5f, palette.textPrimary, false).apply { layoutParams = lp(ctx, 0f, 1f) })
            head.addView(wtv(ctx, valStr.ifBlank { "$pct%" }, 12f, barCol, true))
            card.addView(head)

            val track = ll(ctx, false, YueTheme.rounded(palette.bg, 5f, ctx), 0f, 0f).apply {
                layoutParams = LinearLayout.LayoutParams(-1, dp(ctx, 9f)).apply { topMargin = dp(ctx, 4f) }
            }
            if (pct > 0) track.addView(View(ctx).apply {
                background = YueTheme.rounded(barCol, 5f, ctx)
                layoutParams = LinearLayout.LayoutParams(0, -1, pct.toFloat())
            })
            if (pct < 100) track.addView(View(ctx).apply { layoutParams = LinearLayout.LayoutParams(0, -1, (100 - pct).toFloat()) })
            card.addView(track)
        }
        return card
    }

    // 6. Quote (Poetic seal bar vs Copyable draft template with labeled pill button)
    private fun wQuote(ctx: Context, obj: JSONObject, palette: YueTheme.Palette, maxWidthPx: Int): LinearLayout? {
        val body = obj.firstStr("text", "content", "body", "message")
        if (body.isEmpty()) return null
        val isCopy = obj.optString("style").equals("copy", ignoreCase = true)
        val bg = if (isCopy) {
            YueTheme.rounded(palette.pillBg, 16f, ctx, palette.divider, 0.9f)
        } else {
            YueIllustrations.tintedCardBackground(ctx, palette.accent, palette, 18f, ripple = false)
        }
        val wrap = ll(ctx, false, bg, 13f, 11f).apply { minimumWidth = minWidgetW(ctx) }
        if (!isCopy) {
            wrap.addView(View(ctx).apply {
                background = YueTheme.rounded(palette.accent, 2f, ctx)
                layoutParams = LinearLayout.LayoutParams(dp(ctx, 3.5f), -1).apply { marginEnd = dp(ctx, 11f) }
            })
        }
        val card = ll(ctx, true, null, 0f, 0f).apply { layoutParams = lp(ctx, 0f, 1f) }
        val head = ll(ctx, false, null, 0f, 0f).apply { gravity = Gravity.CENTER_VERTICAL }
        val hdrTitle = obj.firstStr("title").ifBlank { if (isCopy) "M\u1EABu so\u1EA1n s\u1EB5n" else "T\u1ECBch Phong" }
        head.addView(wtv(ctx, hdrTitle, 11.5f, palette.accent, true).apply { layoutParams = lp(ctx, 0f, 1f) })
        if (isCopy) {
            val copyPill = ll(ctx, false, YueTheme.ripple(ctx, palette.accentSoft, 8f, palette.isDark), 8f, 4f).apply {
                gravity = Gravity.CENTER_VERTICAL
                setOnClickListener {
                    (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                        .setPrimaryClip(ClipData.newPlainText("ayue", body))
                    YueToast.show(ctx, ctx.getString(R.string.ai_copied))
                }
            }
            copyPill.addView(ImageView(ctx).apply {
                scaleType = ImageView.ScaleType.CENTER
                setImageDrawable(YueIcons.stroke(ctx, YueIcons.COPY, palette.accent, 13f))
                layoutParams = LinearLayout.LayoutParams(dp(ctx, 14f), dp(ctx, 14f)).apply { marginEnd = dp(ctx, 4f) }
            })
            copyPill.addView(wtv(ctx, "Sao ch\u00E9p", 11f, palette.accent, true))
            head.addView(copyPill)
        }
        card.addView(head)
        card.addView(TextView(ctx).apply {
            text = body
            setTextColor(palette.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            if (!isCopy) setTypeface(typeface, Typeface.ITALIC)
            setLineSpacing(0f, 1.24f)
            setTextIsSelectable(true)
            maxWidth = maxWidthPx
            setPadding(0, dp(ctx, 5f), 0, 0)
        })
        obj.firstStr("author", "source").takeIf { it.isNotEmpty() }?.let {
            card.addView(wtv(ctx, "\u2014 $it", 11.5f, palette.textSecondary, false).apply { setPadding(0, dp(ctx, 5f), 0, 0) })
        }
        wrap.addView(card)
        return wrap
    }

    // 7. Numbered Step-by-step How-To Guide
    private fun wSteps(ctx: Context, obj: JSONObject, palette: YueTheme.Palette, maxWidthPx: Int): LinearLayout? {
        val steps = obj.firstArr("steps", "items") ?: return null
        val card = shell(ctx, obj.firstStr("title"), palette, iconPath = YueIcons.MENU)
        val n = min(10, steps.length())
        for (i in 0 until n) {
            val raw = steps.opt(i)
            val sObj = raw as? JSONObject
            val title = sObj?.firstStr("title", "name") ?: raw?.toString()?.trim().orEmpty()
            val detail = sObj?.firstStr("detail", "desc", "description").orEmpty()
            val tip = sObj?.firstStr("tip", "note").orEmpty()
            if (title.isEmpty()) continue

            val row = ll(ctx, false, null, 0f, 0f).apply { layoutParams = lp(ctx, -1f, 0f, 8f) }
            row.addView(TextView(ctx).apply {
                text = (i + 1).toString()
                setTextColor(YueTheme.onAccent(palette))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTypeface(typeface, Typeface.BOLD)
                gravity = Gravity.CENTER
                background = YueTheme.rounded(palette.accent, 11f, ctx)
                layoutParams = LinearLayout.LayoutParams(dp(ctx, 22f), dp(ctx, 22f)).apply {
                    marginEnd = dp(ctx, 10f)
                    topMargin = dp(ctx, 1f)
                }
            })
            val col = ll(ctx, true, null, 0f, 0f).apply { layoutParams = lp(ctx, 0f, 1f) }
            col.addView(wtv(ctx, title, 13.5f, palette.textPrimary, true))
            if (detail.isNotEmpty()) {
                col.addView(TextView(ctx).apply {
                    text = detail
                    setTextColor(palette.textSecondary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setLineSpacing(0f, 1.15f)
                    maxWidth = maxWidthPx
                    setPadding(0, dp(ctx, 2f), 0, 0)
                })
            }
            if (tip.isNotEmpty()) {
                col.addView(TextView(ctx).apply {
                    text = tip
                    setTextColor(palette.accent)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    background = YueTheme.rounded(palette.accentSoft, 7f, ctx)
                    setPadding(dp(ctx, 8f), dp(ctx, 4f), dp(ctx, 8f), dp(ctx, 4f))
                    layoutParams = lp(ctx, -1f, 0f, 4f)
                })
            }
            row.addView(col)
            card.addView(row)
        }
        return card
    }

    // 8. Semantic Alert / Callout Card (info | tip | warn | danger)
    private fun wAlert(ctx: Context, obj: JSONObject, palette: YueTheme.Palette, maxWidthPx: Int): LinearLayout? {
        val body = obj.firstStr("text", "content", "body", "message")
        val title = obj.firstStr("title")
        if (body.isEmpty() && title.isEmpty()) return null
        val level = obj.firstStr("level", "style", "variant").lowercase()
        val (tint, iconPath, fallbackTitle) = when (level) {
            "tip", "success" -> Triple(COLOR_EMERALD, YueIcons.STAR, "M\u1EB9o nhanh")
            "warn", "warning" -> Triple(COLOR_AMBER, YueIcons.WARN, "L\u01B0u \u00FD")
            "danger", "error" -> Triple(COLOR_CRIMSON, YueIcons.WARN, "C\u1EA3nh b\u00E1o")
            else -> Triple(COLOR_AZURE, YueIcons.INFO, "Th\u00F4ng tin")
        }
        val box = ll(ctx, false, YueIllustrations.tintedCardBackground(ctx, tint, palette, 16f, ripple = false), 12f, 10f).apply {
            minimumWidth = minWidgetW(ctx)
        }
        box.addView(View(ctx).apply {
            background = YueTheme.rounded(tint, 2f, ctx)
            layoutParams = LinearLayout.LayoutParams(dp(ctx, 3.5f), -1).apply { marginEnd = dp(ctx, 10f) }
        })
        val col = ll(ctx, true, null, 0f, 0f).apply { layoutParams = lp(ctx, 0f, 1f) }
        val hdr = ll(ctx, false, null, 0f, 0f).apply { gravity = Gravity.CENTER_VERTICAL }
        hdr.addView(ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(ctx, iconPath, tint, 15f))
            layoutParams = LinearLayout.LayoutParams(dp(ctx, 18f), dp(ctx, 18f)).apply { marginEnd = dp(ctx, 6f) }
        })
        hdr.addView(wtv(ctx, title.ifBlank { fallbackTitle }, 13.5f, tint, true).apply { layoutParams = lp(ctx, 0f, 1f) })
        col.addView(hdr)
        if (body.isNotEmpty()) {
            col.addView(TextView(ctx).apply {
                text = body
                setTextColor(palette.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setLineSpacing(0f, 1.2f)
                setTextIsSelectable(true)
                maxWidth = maxWidthPx
                setPadding(0, dp(ctx, 4f), 0, 0)
            })
        }
        box.addView(col)
        return box
    }

    // 9. Language / Translation Vocabulary Card
    private fun wVocab(ctx: Context, obj: JSONObject, palette: YueTheme.Palette, maxWidthPx: Int): LinearLayout? {
        val term = obj.firstStr("term", "word", "source")
        val meaning = obj.firstStr("meaning", "translation", "def")
        if (term.isEmpty() && meaning.isEmpty()) return null
        val phonetic = obj.firstStr("phonetic", "reading", "pinyin", "ipa")
        val example = obj.firstStr("example", "sample")
        val exampleVi = obj.firstStr("example_vi", "example_meaning")

        val card = ll(ctx, true, YueIllustrations.tintedCardBackground(ctx, COLOR_PLUM, palette, 18f, ripple = false), 14f, 11f).apply {
            minimumWidth = minWidgetW(ctx)
        }
        val top = ll(ctx, false, null, 0f, 0f).apply { gravity = Gravity.CENTER_VERTICAL }
        val col = ll(ctx, true, null, 0f, 0f).apply { layoutParams = lp(ctx, 0f, 1f) }
        col.addView(TextView(ctx).apply {
            text = term.ifBlank { meaning }
            setTextColor(palette.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setTypeface(typeface, Typeface.BOLD)
            setTextIsSelectable(true)
        })
        if (phonetic.isNotEmpty()) {
            col.addView(pill(ctx, phonetic, COLOR_PLUM, palette).apply {
                layoutParams = lp(ctx, -2f, 0f, 4f)
            })
        }
        top.addView(col)
        top.addView(copyIcon(ctx, palette, "vocab", term.ifBlank { meaning }))
        card.addView(top)

        if (meaning.isNotEmpty() && term.isNotEmpty()) {
            card.addView(wtv(ctx, meaning, 14f, palette.textPrimary, true).apply {
                setPadding(0, dp(ctx, 7f), 0, 0)
            })
        }
        if (example.isNotEmpty()) {
            card.addView(View(ctx).apply {
                setBackgroundColor(palette.divider)
                layoutParams = lp(ctx, -1f, 0f, 8f, 7f).apply { height = 1 }
            })
            card.addView(TextView(ctx).apply {
                text = example
                setTextColor(palette.textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTypeface(typeface, Typeface.ITALIC)
                setLineSpacing(0f, 1.18f)
                setTextIsSelectable(true)
                maxWidth = maxWidthPx
            })
            if (exampleVi.isNotEmpty()) {
                card.addView(wtv(ctx, exampleVi, 12f, palette.textPrimary, false).apply {
                    setPadding(0, dp(ctx, 3f), 0, 0)
                })
            }
        }
        return card
    }

    // 10. Profile / Specs Knowledge Panel
    private fun wProfile(ctx: Context, obj: JSONObject, palette: YueTheme.Palette): LinearLayout? {
        val rows = obj.firstArr("rows", "items", "specs")
        val title = obj.firstStr("title", "name")
        if (title.isEmpty() && rows == null) return null
        val badge = obj.firstStr("badge", "rating", "score")
        val subtitle = obj.firstStr("subtitle", "category")
        val badgeView = if (badge.isNotEmpty()) pill(ctx, badge, palette.accent, palette) else null
        val card = shell(ctx, title, palette, iconPath = YueIcons.BOOKMARK, badgeView = badgeView)
        if (subtitle.isNotEmpty()) {
            card.addView(wtv(ctx, subtitle, 12f, palette.textSecondary, false).apply { setPadding(0, dp(ctx, 2f), 0, 0) })
        }
        val tags = obj.optJSONArray("tags")
        if (tags != null && tags.length() > 0) {
            val strip = ll(ctx, false, null, 0f, 0f).apply { layoutParams = lp(ctx, -1f, 0f, 6f) }
            for (i in 0 until min(4, tags.length())) {
                val t = tags.optString(i).trim().takeIf { it.isNotEmpty() } ?: continue
                strip.addView(pill(ctx, t, palette.accent, palette).apply {
                    layoutParams = LinearLayout.LayoutParams(-2, -2).apply { if (strip.childCount > 0) marginStart = dp(ctx, 5f) }
                })
            }
            if (strip.childCount > 0) card.addView(strip)
        }
        if (rows != null && rows.length() > 0) {
            val n = min(10, rows.length())
            for (i in 0 until n) {
                val r = rows.optJSONObject(i) ?: continue
                val lbl = r.firstStr("label", "key", "name")
                val v = r.firstStr("value", "val")
                if (lbl.isEmpty() && v.isEmpty()) continue
                card.addView(View(ctx).apply {
                    setBackgroundColor(palette.divider)
                    layoutParams = lp(ctx, -1f, 0f, if (i == 0) 8f else 6f, 6f).apply { height = 1 }
                })
                val rowView = ll(ctx, false, null, 0f, 0f).apply { gravity = Gravity.CENTER_VERTICAL }
                rowView.addView(wtv(ctx, lbl, 12f, palette.textSecondary, false).apply { layoutParams = lp(ctx, 0f, 1f) })
                rowView.addView(wtv(ctx, v, 12.5f, palette.textPrimary, true).apply {
                    gravity = Gravity.END
                    layoutParams = lp(ctx, 0f, 1.2f)
                })
                card.addView(rowView)
            }
        }
        return card
    }

    // 11. Recipe / Drink Formula Card
    private fun wRecipe(ctx: Context, obj: JSONObject, palette: YueTheme.Palette): LinearLayout? {
        val ingredients = obj.firstArr("ingredients", "items")
        val steps = obj.firstArr("steps", "directions")
        if (ingredients == null && steps == null) return null
        val card = shell(ctx, obj.firstStr("title", "name"), palette, iconPath = YueIcons.STAR, tintColor = COLOR_AMBER)

        val metaPills = listOf(obj.firstStr("time"), obj.firstStr("servings"), obj.firstStr("difficulty"))
            .filter { it.isNotEmpty() }
        if (metaPills.isNotEmpty()) {
            val metaRow = ll(ctx, false, null, 0f, 0f).apply { layoutParams = lp(ctx, -1f, 0f, 6f) }
            for ((idx, m) in metaPills.withIndex()) {
                metaRow.addView(pill(ctx, m, COLOR_AMBER, palette).apply {
                    layoutParams = LinearLayout.LayoutParams(-2, -2).apply { if (idx > 0) marginStart = dp(ctx, 5f) }
                })
            }
            card.addView(metaRow)
        }

        if (ingredients != null && ingredients.length() > 0) {
            card.addView(wtv(ctx, "Nguy\u00EAn li\u1EC7u", 11.5f, COLOR_AMBER, true).apply {
                setPadding(0, dp(ctx, 8f), 0, dp(ctx, 5f))
            })
            val n = min(10, ingredients.length())
            var idx = 0
            while (idx < n) {
                val row = ll(ctx, false, null, 0f, 0f).apply { layoutParams = lp(ctx, -1f, 0f, 0f, 4f) }
                for (c in 0..1) {
                    val itemTxt = if (idx < n) ingredients.optString(idx++).trim() else ""
                    if (itemTxt.isNotEmpty()) {
                        val tile = wtv(ctx, itemTxt, 11.5f, palette.textPrimary, false).apply {
                            background = YueTheme.rounded(palette.bg, 8f, ctx, palette.divider, 0.7f)
                            setPadding(dp(ctx, 8f), dp(ctx, 5f), dp(ctx, 8f), dp(ctx, 5f))
                            layoutParams = lp(ctx, 0f, 1f).apply { if (c == 0) marginEnd = dp(ctx, 5f) }
                        }
                        row.addView(tile)
                    } else {
                        row.addView(View(ctx).apply { layoutParams = lp(ctx, 0f, 1f).apply { if (c == 0) marginEnd = dp(ctx, 5f) } })
                    }
                }
                card.addView(row)
            }
        }

        if (steps != null && steps.length() > 0) {
            card.addView(wtv(ctx, "C\u00E1ch l\u00E0m", 11.5f, COLOR_AMBER, true).apply {
                setPadding(0, dp(ctx, 6f), 0, dp(ctx, 4f))
            })
            for (i in 0 until min(8, steps.length())) {
                val s = steps.optString(i).trim().takeIf { it.isNotEmpty() } ?: continue
                card.addView(wtv(ctx, "${i + 1}. $s", 12.5f, palette.textPrimary, false).apply {
                    setPadding(0, dp(ctx, 3f), 0, dp(ctx, 2f))
                })
            }
        }
        return card
    }

    // 12. Pure Canvas Donut Chart + Legend
    private fun wDonut(ctx: Context, obj: JSONObject, palette: YueTheme.Palette): LinearLayout? {
        val rawItems = obj.firstArr("items", "segments", "data") ?: return null
        data class Slice(val label: String, val valueText: String, val weight: Float, val pct: Int, val color: Int)
        val paletteCols = chartPalette(palette)
        val rawWeights = ArrayList<Triple<String, String, Float>>()
        for (i in 0 until min(6, rawItems.length())) {
            val it = rawItems.optJSONObject(i) ?: continue
            val lbl = it.firstStr("label", "name")
            val valStr = it.firstStr("value", "val")
            val explicitPct = it.optDouble("pct", it.optDouble("percent", -1.0))
            val num = if (explicitPct > 0.0) explicitPct.toFloat() else {
                Regex("[\\d.]+").find(valStr)?.value?.toFloatOrNull()?.coerceAtLeast(0.1f) ?: 1f
            }
            if (lbl.isNotEmpty() || valStr.isNotEmpty()) rawWeights.add(Triple(lbl, valStr, num))
        }
        if (rawWeights.isEmpty()) return null
        val totalW = rawWeights.sumOf { it.third.toDouble() }.toFloat().coerceAtLeast(1f)
        val slices = rawWeights.mapIndexed { idx, (lbl, valStr, w) ->
            val p = ((w / totalW) * 100f).roundToInt().coerceIn(1, 100)
            Slice(lbl, valStr.ifBlank { "$p%" }, w, p, paletteCols[idx % paletteCols.size])
        }

        val card = shell(ctx, obj.firstStr("title"), palette)
        val body = ll(ctx, false, null, 0f, 0f).apply {
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = lp(ctx, -1f, 0f, 8f)
        }
        val chart = DonutChartView(
            ctx,
            slices.map { it.weight to it.color },
            obj.firstStr("center_value", "total"),
            obj.firstStr("center_label"),
            palette
        ).apply {
            layoutParams = LinearLayout.LayoutParams(dp(ctx, 112f), dp(ctx, 112f)).apply { marginEnd = dp(ctx, 12f) }
        }
        body.addView(chart)

        val legend = ll(ctx, true, null, 0f, 0f).apply { layoutParams = lp(ctx, 0f, 1f) }
        for ((idx, sl) in slices.withIndex()) {
            val lr = ll(ctx, false, null, 0f, 0f).apply {
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = lp(ctx, -1f, 0f, if (idx == 0) 0f else 5f)
            }
            lr.addView(View(ctx).apply {
                background = YueTheme.rounded(sl.color, 4f, ctx)
                layoutParams = LinearLayout.LayoutParams(dp(ctx, 8f), dp(ctx, 8f)).apply { marginEnd = dp(ctx, 7f) }
            })
            lr.addView(wtv(ctx, sl.label, 12f, palette.textPrimary, false).apply { layoutParams = lp(ctx, 0f, 1f) })
            lr.addView(wtv(ctx, "${sl.valueText} (${sl.pct}%)", 11.5f, palette.textSecondary, true))
            legend.addView(lr)
        }
        body.addView(legend)
        card.addView(body)
        return card
    }

    private class DonutChartView(
        ctx: Context,
        private val slices: List<Pair<Float, Int>>,
        private val centerValue: String,
        private val centerLabel: String,
        private val palette: YueTheme.Palette
    ) : View(ctx) {
        private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val valPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.textPrimary
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        private val lblPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.textSecondary
            textAlign = Paint.Align.CENTER
        }
        private val oval = RectF()

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val size = min(width, height).toFloat()
            if (size <= 4f || slices.isEmpty()) return
            val stroke = max(dp(context, 11f).toFloat(), size * 0.14f)
            val inset = stroke * 0.5f + 2f
            val left = (width - size) * 0.5f + inset
            val top = (height - size) * 0.5f + inset
            oval.set(left, top, left + size - inset * 2f, top + size - inset * 2f)
            arcPaint.strokeWidth = stroke

            val total = slices.sumOf { it.first.toDouble() }.toFloat().coerceAtLeast(1f)
            val gap = if (slices.size > 1) 4f else 0f
            var startAngle = -90f
            for ((w, col) in slices) {
                val sweep = (w / total) * 360f
                val drawSweep = (sweep - gap).coerceAtLeast(2f)
                arcPaint.color = col
                canvas.drawArc(oval, startAngle + gap * 0.5f, drawSweep, false, arcPaint)
                startAngle += sweep
            }

            if (centerValue.isNotEmpty()) {
                val cx = width * 0.5f
                val cy = height * 0.5f
                valPaint.textSize = size * 0.15f
                lblPaint.textSize = size * 0.105f
                if (centerLabel.isNotEmpty()) {
                    canvas.drawText(centerValue.take(10), cx, cy + valPaint.textSize * 0.12f, valPaint)
                    canvas.drawText(centerLabel.take(12), cx, cy + valPaint.textSize * 0.12f + lblPaint.textSize * 1.25f, lblPaint)
                } else {
                    canvas.drawText(centerValue.take(10), cx, cy + valPaint.textSize * 0.35f, valPaint)
                }
            }
        }
    }

    private fun shell(
        ctx: Context,
        title: String,
        palette: YueTheme.Palette,
        iconPath: String? = null,
        tintColor: Int = palette.accent,
        badgeView: View? = null
    ): LinearLayout =
        ll(ctx, true, YueIllustrations.tintedCardBackground(ctx, tintColor, palette, 18f, ripple = false), 14f, 11f).apply {
            minimumWidth = minWidgetW(ctx)
            if (title.isNotBlank() || badgeView != null) {
                val hdr = ll(ctx, false, null, 0f, 0f).apply { gravity = Gravity.CENTER_VERTICAL }
                if (iconPath != null) {
                    hdr.addView(ImageView(ctx).apply {
                        scaleType = ImageView.ScaleType.CENTER
                        setImageDrawable(YueIcons.stroke(ctx, iconPath, tintColor, 13f))
                        background = YueTheme.rounded(YueTheme.withAlpha(tintColor, if (palette.isDark) 42 else 26), 7f, ctx)
                        layoutParams = LinearLayout.LayoutParams(dp(ctx, 22f), dp(ctx, 22f)).apply { marginEnd = dp(ctx, 7f) }
                    })
                }
                hdr.addView(wtv(ctx, title, 14f, tintColor, true).apply { layoutParams = lp(ctx, 0f, 1f) })
                if (badgeView != null) hdr.addView(badgeView)
                addView(hdr)
            }
        }

    private fun pill(ctx: Context, label: String, color: Int, palette: YueTheme.Palette): TextView = TextView(ctx).apply {
        text = label
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
        setTypeface(typeface, Typeface.BOLD)
        background = YueTheme.rounded(YueTheme.withAlpha(color, if (palette.isDark) 42 else 26), 7f, ctx)
        setPadding(dp(ctx, 7f), dp(ctx, 2.5f), dp(ctx, 7f), dp(ctx, 2.5f))
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    private fun ll(ctx: Context, vert: Boolean, bg: Drawable?, px: Float, py: Float) = LinearLayout(ctx).apply {
        orientation = if (vert) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        if (bg != null) {
            background = bg
            layoutParams = lp(ctx, -1f, 0f, 6f, 6f)
        }
        if (px > 0 || py > 0) setPadding(dp(ctx, px), dp(ctx, py), dp(ctx, px), dp(ctx, py))
    }

    private fun lp(ctx: Context, wDp: Float, weight: Float = 0f, top: Float = 0f, bottom: Float = 0f) =
        LinearLayout.LayoutParams(if (wDp < 0) -1 else dp(ctx, wDp), -2, weight).apply {
            topMargin = dp(ctx, top)
            bottomMargin = dp(ctx, bottom)
        }

    private fun wtv(ctx: Context, value: String, sp: Float, color: Int, bold: Boolean) = TextView(ctx).apply {
        text = value
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        if (bold) setTypeface(typeface, Typeface.BOLD)
        ellipsize = TextUtils.TruncateAt.END
    }

    private fun copyIcon(ctx: Context, palette: YueTheme.Palette, label: String, textToCopy: String) = ImageView(ctx).apply {
        scaleType = ImageView.ScaleType.CENTER
        setImageDrawable(YueIcons.stroke(ctx, YueIcons.COPY, palette.textSecondary, 14f))
        background = YueTheme.ripple(ctx, Color.TRANSPARENT, 12f, palette.isDark)
        layoutParams = LinearLayout.LayoutParams(dp(ctx, 28f), dp(ctx, 28f))
        setOnClickListener {
            (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                .setPrimaryClip(ClipData.newPlainText(label, textToCopy))
            YueToast.show(ctx, ctx.getString(R.string.ai_copied))
        }
    }

    private fun proseView(ctx: Context, text: String, palette: YueTheme.Palette, maxWidthPx: Int) = TextView(ctx).apply {
        this.text = formatInlineAndBlocks(ctx, text, palette)
        setTextColor(palette.textPrimary)
        setLinkTextColor(palette.accent)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
        setLineSpacing(0f, 1.18f)
        setTextIsSelectable(true)
        movementMethod = LinkMovementMethod.getInstance()
        maxWidth = maxWidthPx
    }

    private fun buildCodeCard(ctx: Context, lang: String, code: String, palette: YueTheme.Palette, maxWidthPx: Int): LinearLayout {
        val card = ll(ctx, true, YueTheme.rounded(palette.pillBg, 14f, ctx, palette.divider, 0.8f), 11f, 9f)
        val header = ll(ctx, false, null, 0f, 0f).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(wtv(ctx, lang.ifBlank { "code" }, 11.5f, palette.accent, true).apply { layoutParams = lp(ctx, 0f, 1f) })
        header.addView(copyIcon(ctx, palette, "code", code))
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
        for ((idx, rawLine) in raw.split('\n').withIndex()) {
            if (idx > 0) sb.append('\n')
            val line = rawLine.trimEnd()
            val numMatch = NUMBERED_RE.matchEntire(line)
            when {
                line.startsWith("### ") -> appendStyledLine(ctx, sb, line.removePrefix("### "), palette, 1.08f)
                line.startsWith("## ") -> appendStyledLine(ctx, sb, line.removePrefix("## "), palette, 1.14f)
                line.startsWith("# ") -> appendStyledLine(ctx, sb, line.removePrefix("# "), palette, 1.2f)
                line.startsWith("- ") || line.startsWith("* ") -> {
                    sb.append("  \u2022 ")
                    appendInlineSpans(ctx, sb, line.substring(2), palette)
                }
                numMatch != null -> {
                    val ns = sb.length
                    sb.append(numMatch.groupValues[1]).append(' ')
                    sb.setSpan(StyleSpan(Typeface.BOLD), ns, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    sb.setSpan(ForegroundColorSpan(palette.accent), ns, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    appendInlineSpans(ctx, sb, numMatch.groupValues[2], palette)
                }
                else -> appendInlineSpans(ctx, sb, line, palette)
            }
        }
        return sb
    }

    private fun appendStyledLine(ctx: Context, sb: SpannableStringBuilder, text: String, palette: YueTheme.Palette, scale: Float) {
        val start = sb.length
        appendInlineSpans(ctx, sb, text, palette)
        val end = sb.length
        if (end > start) {
            sb.setSpan(StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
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
                    val s = sb.length
                    sb.append(input.substring(i + 2, close))
                    sb.setSpan(StyleSpan(Typeface.BOLD), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    i = close + 2
                    continue
                }
            }
            if (input[i] == '`') {
                val close = input.indexOf('`', i + 1)
                if (close > i + 1) {
                    val s = sb.length
                    sb.append(input.substring(i + 1, close))
                    sb.setSpan(TypefaceSpan("monospace"), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    sb.setSpan(BackgroundColorSpan(palette.pillBg), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    i = close + 1
                    continue
                }
            }
            if (input[i] == '*' && i + 1 < input.length && input[i + 1] != ' ') {
                val close = input.indexOf('*', i + 1)
                if (close > i + 1) {
                    val s = sb.length
                    sb.append(input.substring(i + 1, close))
                    sb.setSpan(StyleSpan(Typeface.ITALIC), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    i = close + 1
                    continue
                }
            }
            sb.append(input[i])
            i++
        }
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

    private fun dp(ctx: Context, v: Float) = YueTheme.dp(ctx, v)
}
