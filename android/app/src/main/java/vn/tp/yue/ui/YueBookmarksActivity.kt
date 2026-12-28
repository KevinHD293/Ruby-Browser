package vn.tp.yue.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.annotation.SuppressLint
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import vn.tp.yue.R
import vn.tp.yue.core.WindowInsetsControllerCompat
import vn.tp.yue.data.YueFavicons
import vn.tp.yue.data.YuePrefsClient
import vn.tp.yue.nativecore.YueNative

/**
 * Dedicated Enterprise Fullscreen Bookmarks Manager (MagicOS 11 × Brave × Tịch Phong):
 * - Instant live search across titles & URLs
 * - Folders, Favorites (shown on the new tab page), Read later with a saved readable copy
 * - Site icons, drag to reorder
 * - Add, Edit, Copy, Open in New Tab, and Delete bookmarks
 * - Clean MagicOS 11 grouped 20dp cards + SVG Hero empty state
 */
class YueBookmarksActivity : Activity() {

    private lateinit var palette: YueTheme.Palette
    private lateinit var listCol: LinearLayout
    private lateinit var chipRow: LinearLayout
    private lateinit var scroll: android.widget.ScrollView
    private lateinit var reorderBtn: ImageView
    private var isIncognito: Boolean = false
    private var allBookmarks: List<YuePrefsClient.BookmarkEntry> = emptyList()
    private var folders: List<String> = emptyList()
    private var currentQuery: String = ""
    /** "" = all, FILTER_FAV, FILTER_LATER, or "f:<folder name>". */
    private var filter: String = ""
    private var reorderMode = false

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(YueLocaleHelper.wrap(newBase))
    }

    private fun dp(v: Float) = YueTheme.dp(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        isIncognito = intent.getBooleanExtra(EXTRA_INCOGNITO, false)
        filter = savedInstanceState?.getString("filter") ?: ""
        palette = YueTheme.resolve(this, isIncognito)
        YueTheme.applySystemBars(this, palette)
        val canvasBg = YueTheme.settingsCanvas(palette)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(canvasBg)
        }
        WindowInsetsControllerCompat.applySystemInsets(root, applyTop = true, applyBottom = true)

        reorderBtn = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = getString(R.string.bm_reorder)
            layoutParams = LinearLayout.LayoutParams(dp(44f), dp(44f))
            setOnClickListener { toggleReorder() }
        }
        styleReorderBtn()
        val addBtn = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(this@YueBookmarksActivity, YueIcons.PLUS, palette.accent, 21f))
            background = YueTheme.ripple(this@YueBookmarksActivity, palette.accentSoft, 22f, palette.isDark)
            contentDescription = getString(R.string.bookmarks_add)
            layoutParams = LinearLayout.LayoutParams(dp(44f), dp(44f)).apply { marginStart = dp(6f) }
            setOnClickListener { showAddOrEditDialog(null) }
        }
        val moreBtn = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(this@YueBookmarksActivity, YueIcons.MORE_VERT, palette.textPrimary, 20f))
            background = YueTheme.ripple(this@YueBookmarksActivity, Color.TRANSPARENT, 22f, palette.isDark)
            contentDescription = getString(R.string.bookmarks_export_html)
            layoutParams = LinearLayout.LayoutParams(dp(44f), dp(44f)).apply { marginStart = dp(4f) }
            setOnClickListener {
                YueDialogs.showActionMenu(
                    ctx = this@YueBookmarksActivity,
                    title = getString(R.string.bookmarks),
                    items = listOf(
                        YueDialogs.MenuItem(getString(R.string.bookmarks_export_html), YueIcons.EXPORT) {
                            val i = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                                addCategory(Intent.CATEGORY_OPENABLE)
                                type = "text/html"
                                putExtra(Intent.EXTRA_TITLE, "yue_bookmarks.html")
                            }
                            runCatching { startActivityForResult(i, REQ_EXPORT_BM) }
                        },
                        YueDialogs.MenuItem(getString(R.string.bookmarks_import_html), YueIcons.IMPORT) {
                            val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                                addCategory(Intent.CATEGORY_OPENABLE)
                                type = "*/*"
                            }
                            runCatching { startActivityForResult(i, REQ_IMPORT_BM) }
                        }
                    ),
                    iconPath = YueIcons.BOOKMARK,
                    palette = palette
                )
            }
        }
        root.addView(YueTheme.buildPageHeader(this, palette, getString(R.string.bookmarks), { finish() }, listOf(reorderBtn, addBtn, moreBtn)))

        val (searchBox, _) = YueTheme.buildSearchBar(this, palette, getString(R.string.bookmarks_search_hint)) { q ->
            currentQuery = q.trim()
            if (currentQuery.isNotEmpty() && reorderMode) toggleReorder() else renderList()
        }
        root.addView(searchBox)

        chipRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(16f), dp(2f), dp(16f), dp(8f))
        }
        root.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(chipRow)
        })

        listCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(2f), dp(16f), dp(24f))
        }
        scroll = YueTheme.createScrollView(this, listCol, maxWidthDp = 680f)
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        setContentView(root)
        reloadData()
        pruneReadLaterFiles()
    }

    /** Saved copies whose bookmark was removed elsewhere (e.g. the toolbar star) are deleted. */
    private fun pruneReadLaterFiles() {
        val keep = allBookmarks.map { it.offlinePath }.filter { it.isNotEmpty() }.toHashSet()
        java.io.File(filesDir, "read_later").listFiles()?.forEach { f ->
            if (f.absolutePath !in keep && System.currentTimeMillis() - f.lastModified() > 60_000) f.delete()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("filter", filter)
    }

    override fun onResume() {
        super.onResume()
        val live = YueTheme.resolve(this, isIncognito)
        if (live != palette) {
            recreate()
            return
        }
        YueTheme.applySystemBars(this, palette)
        if (::listCol.isInitialized) reloadData()
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        val live = YueTheme.resolve(this, isIncognito, newConfig.uiMode)
        if (live != palette) recreate()
    }

    private fun reloadData() {
        allBookmarks = YuePrefsClient.loadBookmarks(this)
        folders = YuePrefsClient.loadBookmarkFolders(this)
        if (filter.startsWith("f:") && filter.removePrefix("f:") !in folders) filter = ""
        renderChips()
        renderList()
    }

    private fun styleReorderBtn() {
        val tint = if (reorderMode) palette.accent else palette.textPrimary
        reorderBtn.setImageDrawable(YueIcons.stroke(this, if (reorderMode) YueIcons.CHECK else YueIcons.DRAG, tint, 20f))
        reorderBtn.background = YueTheme.ripple(this, if (reorderMode) palette.accentSoft else Color.TRANSPARENT, 22f, palette.isDark)
        reorderBtn.contentDescription = getString(if (reorderMode) R.string.done else R.string.bm_reorder)
    }

    private fun toggleReorder() {
        reorderMode = !reorderMode && currentQuery.isEmpty()
        styleReorderBtn()
        if (reorderMode) YueToast.show(this, getString(R.string.bm_drag_hint))
        renderList()
    }

    private fun renderChips() {
        chipRow.removeAllViews()
        fun chip(label: String, icon: String?, key: String?, onLong: (() -> Unit)? = null, onClick: (() -> Unit)? = null) {
            val active = key != null && key == filter
            val fg = if (active) YueTheme.onAccent(palette) else palette.textPrimary
            val c = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = YueTheme.ripple(this@YueBookmarksActivity, if (active) palette.accent else YueTheme.settingsCard(palette), 16f, palette.isDark)
                setPadding(dp(12f), 0, dp(14f), 0)
                if (icon != null) {
                    addView(ImageView(this@YueBookmarksActivity).apply {
                        setImageDrawable(YueIcons.stroke(this@YueBookmarksActivity, icon, fg, 15f))
                    }, LinearLayout.LayoutParams(dp(16f), dp(16f)).apply { marginEnd = dp(6f) })
                }
                addView(YueTheme.text(this@YueBookmarksActivity, label, 13f, fg, medium = active).apply { maxLines = 1 })
                setOnClickListener {
                    if (onClick != null) onClick() else if (key != null) {
                        filter = key
                        if (reorderMode) toggleReorder()
                        renderChips()
                        renderList()
                    }
                }
                if (onLong != null) setOnLongClickListener { onLong(); true }
            }
            chipRow.addView(c, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34f)).apply { marginEnd = dp(8f) })
        }
        chip(getString(R.string.bm_all), YueIcons.BOOKMARK, "")
        chip(getString(R.string.bm_favorites), YueIcons.STAR, FILTER_FAV)
        chip(getString(R.string.bm_read_later), YueIcons.BOOK_OPEN, FILTER_LATER)
        for (f in folders) chip(f, YueIcons.FOLDER, "f:$f", onLong = { showFolderMenu(f) })
        chip(getString(R.string.bm_new_folder), YueIcons.PLUS, null, onClick = { promptNewFolder(null) })
    }

    private fun visibleList(): List<YuePrefsClient.BookmarkEntry> {
        val base = when {
            filter == FILTER_FAV -> allBookmarks.filter { it.favorite }
            filter == FILTER_LATER -> allBookmarks.filter { it.readLater }
            filter.startsWith("f:") -> filter.removePrefix("f:").let { f -> allBookmarks.filter { it.folder == f } }
            else -> allBookmarks
        }
        if (currentQuery.isEmpty()) return base
        return base.filter {
            it.title.contains(currentQuery, ignoreCase = true) ||
                it.url.contains(currentQuery, ignoreCase = true) ||
                it.folder.contains(currentQuery, ignoreCase = true)
        }
    }

    private fun renderList() {
        listCol.removeAllViews()
        val filtered = visibleList()

        if (filtered.isEmpty()) {
            val emptyCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                background = YueTheme.rounded(YueTheme.settingsCard(palette), 20f, this@YueBookmarksActivity)
                setPadding(dp(20f), dp(22f), dp(20f), dp(26f))
            }
            emptyCard.addView(View(this).apply {
                background = YueIllustrations.heroIllustration(this@YueBookmarksActivity, YueIllustrations.HeroType.BOOKMARKS, palette)
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(100f)))
            val msg = if (currentQuery.isNotEmpty()) getString(R.string.search_no_results) else getString(R.string.bookmarks_empty)
            emptyCard.addView(YueTheme.text(this, msg, 14f, palette.textSecondary).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(10f), 0, 0)
            })
            listCol.addView(emptyCard)
            return
        }

        listCol.addView(YueTheme.text(this, getString(R.string.bookmarks_count, filtered.size).uppercase(), 11.5f, palette.textSecondary, medium = true).apply {
            letterSpacing = 0.08f
            setPadding(dp(10f), dp(4f), 0, dp(8f))
        })

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = YueTheme.rounded(YueTheme.settingsCard(palette), 20f, this@YueBookmarksActivity)
            clipToOutline = !reorderMode
            clipChildren = !reorderMode
        }
        filtered.forEachIndexed { idx, bm ->
            if (idx > 0 && !reorderMode) {
                card.addView(View(this).apply {
                    setBackgroundColor(palette.divider)
                    alpha = 0.5f
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
                        marginStart = dp(64f)
                        marginEnd = dp(16f)
                    }
                })
            }
            card.addView(buildBookmarkRow(bm, card))
        }
        listCol.addView(card)
    }

    private fun iconView(bm: YuePrefsClient.BookmarkEntry): View {
        val icon = if (isIncognito) null else YueFavicons.load(this, bm.url)
        if (icon != null) {
            return ImageView(this).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                setImageBitmap(icon)
                background = YueTheme.rounded(palette.pillBg, 12f, this@YueBookmarksActivity)
                setPadding(dp(8f), dp(8f), dp(8f), dp(8f))
                clipToOutline = true
            }
        }
        val letter = bm.title.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "Y"
        return YueTheme.text(this, letter, 15.5f, palette.accent, medium = true).apply {
            gravity = Gravity.CENTER
            background = YueTheme.rounded(palette.accentSoft, 12f, this@YueBookmarksActivity)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildBookmarkRow(bm: YuePrefsClient.BookmarkEntry, card: LinearLayout): LinearLayout {
        val host = YueNative.nativeExtractHost(bm.url).ifBlank { bm.url }
        val row = LinearLayout(this)
        row.tag = bm.url
        return row.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = if (reorderMode) YueTheme.rounded(YueTheme.settingsCard(palette), 16f, this@YueBookmarksActivity)
            else YueTheme.ripple(this@YueBookmarksActivity, Color.TRANSPARENT, 0f, palette.isDark)
            setPadding(dp(14f), dp(12f), dp(8f), dp(12f))
            addView(iconView(bm), LinearLayout.LayoutParams(dp(38f), dp(38f)))

            val info = LinearLayout(this@YueBookmarksActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12f), 0, dp(4f), 0)
                addView(YueTheme.text(this@YueBookmarksActivity, bm.title.ifBlank { host }, 14.5f, palette.textPrimary, medium = true).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                val meta = buildList {
                    add(host)
                    if (bm.folder.isNotEmpty() && !filter.startsWith("f:")) add(bm.folder)
                    if (bm.offlinePath.isNotEmpty()) add(getString(R.string.bm_offline_badge))
                }.joinToString(" • ")
                addView(YueTheme.text(this@YueBookmarksActivity, meta, 12f, palette.textSecondary).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, dp(2f), 0, 0)
                })
            }
            addView(info, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

            if (bm.favorite && !reorderMode) {
                addView(ImageView(this@YueBookmarksActivity).apply {
                    scaleType = ImageView.ScaleType.CENTER
                    setImageDrawable(YueIcons.fill(this@YueBookmarksActivity, YueIcons.STAR, palette.accent, 15f))
                    contentDescription = getString(R.string.bm_favorites)
                }, LinearLayout.LayoutParams(dp(22f), dp(22f)))
            }

            if (reorderMode) {
                addView(ImageView(this@YueBookmarksActivity).apply {
                    scaleType = ImageView.ScaleType.CENTER
                    contentDescription = getString(R.string.bm_reorder)
                    setImageDrawable(YueIcons.stroke(this@YueBookmarksActivity, YueIcons.DRAG, palette.textSecondary, 20f))
                    setOnTouchListener(DragHandler(row, card))
                }, LinearLayout.LayoutParams(dp(44f), dp(44f)))
            } else {
                addView(ImageView(this@YueBookmarksActivity).apply {
                    scaleType = ImageView.ScaleType.CENTER
                    contentDescription = getString(R.string.menu_expand_more)
                    setImageDrawable(YueIcons.stroke(this@YueBookmarksActivity, YueIcons.MORE_VERT, palette.textSecondary, 18f))
                    background = YueTheme.ripple(this@YueBookmarksActivity, Color.TRANSPARENT, 22f, palette.isDark)
                    setOnClickListener { showItemMenu(bm) }
                }, LinearLayout.LayoutParams(dp(44f), dp(44f)))
                setOnClickListener {
                    if (filter == FILTER_LATER && bm.offlinePath.isNotEmpty()) openOffline(bm) else deliverOpen(bm.url, newTab = false)
                }
                setOnLongClickListener {
                    showItemMenu(bm)
                    true
                }
            }
        }
    }

    /** Moves a row while its handle is held; swaps with a neighbour once it passes half of it. */
    private inner class DragHandler(private val row: View, private val card: LinearLayout) : View.OnTouchListener {
        private var lastY = 0f

        override fun onTouch(v: View, e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastY = e.rawY
                    scroll.requestDisallowInterceptTouchEvent(true)
                    row.elevation = dp(6f).toFloat()
                    row.animate().scaleX(1.02f).scaleY(1.02f).setDuration(120).start()
                }
                MotionEvent.ACTION_MOVE -> {
                    row.translationY += e.rawY - lastY
                    lastY = e.rawY
                    val idx = card.indexOfChild(row)
                    if (row.translationY > 0 && idx < card.childCount - 1) {
                        val next = card.getChildAt(idx + 1)
                        if (row.translationY > next.height / 2f) {
                            card.removeView(next)
                            card.addView(next, idx)
                            row.translationY -= next.height
                            next.translationY = next.height.toFloat()
                            next.animate().translationY(0f).setDuration(140).start()
                        }
                    } else if (row.translationY < 0 && idx > 0) {
                        val prev = card.getChildAt(idx - 1)
                        if (-row.translationY > prev.height / 2f) {
                            card.removeView(prev)
                            card.addView(prev, idx)
                            row.translationY += prev.height
                            prev.translationY = -prev.height.toFloat()
                            prev.animate().translationY(0f).setDuration(140).start()
                        }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    scroll.requestDisallowInterceptTouchEvent(false)
                    row.animate().translationY(0f).scaleX(1f).scaleY(1f).setDuration(140)
                        .withEndAction { row.elevation = 0f }.start()
                    commitOrder(card)
                }
            }
            return true
        }
    }

    /** The visible rows get the slots they held in the full list, in their new order. */
    private fun commitOrder(card: LinearLayout) {
        val newVisible = (0 until card.childCount).mapNotNull { card.getChildAt(it).tag as? String }
        val visibleSet = newVisible.toHashSet()
        val iter = newVisible.iterator()
        val merged = allBookmarks.map { bm -> if (bm.url in visibleSet && iter.hasNext()) iter.next() else bm.url }
        if (merged == allBookmarks.map { bm -> bm.url }) return
        YuePrefsClient.reorderBookmarks(this, merged)
        val byUrl = allBookmarks.associateBy { it.url }
        allBookmarks = merged.mapNotNull { byUrl[it] }
    }

    private fun showItemMenu(bm: YuePrefsClient.BookmarkEntry) {
        val items = mutableListOf(
            YueDialogs.MenuItem(getString(R.string.open_in_new_tab), YueIcons.PLUS) {
                deliverOpen(bm.url, newTab = true)
            }
        )
        if (bm.offlinePath.isNotEmpty()) {
            items += YueDialogs.MenuItem(getString(R.string.bm_open_offline), YueIcons.BOOK_OPEN) { openOffline(bm) }
        }
        items += YueDialogs.MenuItem(getString(if (bm.favorite) R.string.bm_remove_favorite else R.string.bm_add_favorite), YueIcons.STAR) {
            YuePrefsClient.setBookmarkMeta(this, bm.url, favorite = !bm.favorite)
            reloadData()
        }
        if (bm.readLater) {
            items += YueDialogs.MenuItem(getString(R.string.bm_mark_read), YueIcons.CHECK) {
                dropOfflineCopy(bm)
                YuePrefsClient.setBookmarkMeta(this, bm.url, readLater = false, offlinePath = "")
                reloadData()
            }
        }
        items += YueDialogs.MenuItem(getString(R.string.bm_move_to), YueIcons.FOLDER) { pickFolder(bm.folder) { f -> moveTo(bm, f) } }
        items += YueDialogs.MenuItem(getString(R.string.edit), YueIcons.SLIDERS) { showAddOrEditDialog(bm) }
        items += YueDialogs.MenuItem(getString(R.string.copy_link), YueIcons.COPY) {
            val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Bookmark", bm.url))
            YueToast.show(this, getString(R.string.copied), YueToast.Kind.SUCCESS)
        }
        items += YueDialogs.MenuItem(getString(R.string.delete), YueIcons.TRASH, danger = true) {
            dropOfflineCopy(bm)
            YuePrefsClient.deleteBookmark(this, bm.url)
            reloadData()
        }
        YueDialogs.showActionMenu(
            ctx = this,
            title = bm.title.ifBlank { bm.url },
            subtitle = bm.url,
            iconPath = YueIcons.BOOKMARK,
            palette = palette,
            items = items
        )
    }

    private fun moveTo(bm: YuePrefsClient.BookmarkEntry, folder: String) {
        YuePrefsClient.setBookmarkMeta(this, bm.url, folder = folder)
        reloadData()
    }

    /** Folder choice: "No folder", every folder, then a new one. Calls back with the name ("" = none). */
    private fun pickFolder(current: String, onPick: (String) -> Unit) {
        val names = listOf(getString(R.string.bm_no_folder)) + folders + ("+ " + getString(R.string.bm_new_folder))
        val sel = if (current.isEmpty()) 0 else (folders.indexOf(current) + 1).coerceAtLeast(0)
        YueDialogs.showSingleChoice(this, getString(R.string.bm_move_to), names, sel, YueIcons.FOLDER, palette) { i ->
            when {
                i == 0 -> onPick("")
                i <= folders.size -> onPick(folders[i - 1])
                else -> promptNewFolder(onPick)
            }
        }
    }

    private fun promptNewFolder(onCreated: ((String) -> Unit)?) {
        YueDialogs.showTextInput(
            ctx = this,
            title = getString(R.string.bm_new_folder),
            hint = getString(R.string.bm_folder_name),
            iconPath = YueIcons.FOLDER,
            palette = palette
        ) { raw ->
            val name = raw.trim().take(80)
            if (name.isEmpty()) return@showTextInput
            YuePrefsClient.saveBookmarkFolder(this, "", name)
            if (onCreated != null) onCreated(name) else filter = "f:$name"
            reloadData()
        }
    }

    private fun showFolderMenu(name: String) {
        YueDialogs.showActionMenu(
            ctx = this,
            title = name,
            iconPath = YueIcons.FOLDER,
            palette = palette,
            items = listOf(
                YueDialogs.MenuItem(getString(R.string.bm_rename_folder), YueIcons.SLIDERS) {
                    YueDialogs.showTextInput(
                        ctx = this,
                        title = getString(R.string.bm_rename_folder),
                        hint = getString(R.string.bm_folder_name),
                        initialValue = name,
                        iconPath = YueIcons.FOLDER,
                        palette = palette
                    ) { raw ->
                        val n = raw.trim().take(80)
                        if (n.isEmpty() || n == name) return@showTextInput
                        YuePrefsClient.saveBookmarkFolder(this, name, n)
                        if (filter == "f:$name") filter = "f:$n"
                        reloadData()
                    }
                },
                YueDialogs.MenuItem(getString(R.string.bm_delete_folder), YueIcons.TRASH, danger = true) {
                    YueDialogs.showConfirm(
                        ctx = this,
                        title = getString(R.string.bm_delete_folder),
                        message = getString(R.string.bm_delete_folder_msg),
                        positiveText = getString(R.string.delete),
                        negativeText = getString(R.string.cancel),
                        iconPath = YueIcons.FOLDER,
                        danger = true,
                        palette = palette,
                        onPositive = {
                            YuePrefsClient.deleteBookmarkFolder(this, name)
                            if (filter == "f:$name") filter = ""
                            reloadData()
                        }
                    )
                }
            )
        )
    }

    private fun showAddOrEditDialog(existing: YuePrefsClient.BookmarkEntry?) {
        YueDialogs.showDualInput(
            ctx = this,
            title = getString(if (existing == null) R.string.bookmarks_add else R.string.bookmarks_edit),
            hint1 = getString(R.string.shortcut_title),
            val1 = existing?.title ?: "",
            hint2 = getString(R.string.shortcut_url),
            val2 = existing?.url ?: "https://",
            positiveText = getString(R.string.save),
            iconPath = YueIcons.BOOKMARK,
            palette = palette
        ) { rawTitle, rawUrl ->
            val t = rawTitle.trim()
            val rawU = rawUrl.trim()
            val u = if (rawU.equals("https://", ignoreCase = true) || rawU.equals("http://", ignoreCase = true)) "" else rawU
            if (u.isNotEmpty()) {
                val normalized = if (u.contains("://")) u else "https://$u"
                // A new bookmark lands in the folder or list being viewed.
                val folder = if (existing == null && filter.startsWith("f:")) filter.removePrefix("f:") else null
                YuePrefsClient.saveBookmark(
                    this, existing?.url ?: "", normalized, t.ifEmpty { normalized },
                    folder = folder, favorite = existing == null && filter == FILTER_FAV
                )
                if (existing == null && filter == FILTER_LATER) YuePrefsClient.setBookmarkMeta(this, normalized, readLater = true)
                reloadData()
            }
        }
    }

    private fun openOffline(bm: YuePrefsClient.BookmarkEntry) {
        if (!java.io.File(bm.offlinePath).isFile) {
            YuePrefsClient.setBookmarkMeta(this, bm.url, offlinePath = "")
            deliverOpen(bm.url, newTab = false)
            return
        }
        startActivity(Intent(this, YueReaderActivity::class.java).apply {
            putExtra(YueReaderActivity.EXTRA_URL, bm.url)
            putExtra(YueReaderActivity.EXTRA_INCOGNITO, isIncognito)
            putExtra(YueReaderActivity.EXTRA_PAYLOAD_FILE, bm.offlinePath)
            putExtra(YueReaderActivity.EXTRA_KEEP_PAYLOAD, true)
        })
    }

    private fun dropOfflineCopy(bm: YuePrefsClient.BookmarkEntry) {
        if (bm.offlinePath.isNotEmpty()) runCatching { java.io.File(bm.offlinePath).delete() }
    }

    private fun deliverOpen(url: String, newTab: Boolean) {
        setResult(RESULT_OK, Intent().apply {
            putExtra(EXTRA_OPEN_URL, url)
            putExtra(EXTRA_NEW_TAB, newTab)
        })
        finish()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        when (requestCode) {
            REQ_EXPORT_BM -> Thread {
                val ok = vn.tp.yue.data.YueBackupManager.exportBookmarksHtml(applicationContext, uri)
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        YueToast.show(this, getString(if (ok) R.string.backup_export_ok else R.string.export_failed), if (ok) YueToast.Kind.SUCCESS else YueToast.Kind.ERROR)
                    }
                }
            }.start()
            REQ_IMPORT_BM -> Thread {
                val n = vn.tp.yue.data.YueBackupManager.importBookmarksHtml(applicationContext, uri)
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        YueToast.show(this, getString(R.string.bookmarks_imported_count, n), YueToast.Kind.SUCCESS)
                        reloadData()
                    }
                }
            }.start()
        }
    }

    companion object {
        const val EXTRA_INCOGNITO = "incognito"
        const val EXTRA_OPEN_URL = "open_url"
        const val EXTRA_NEW_TAB = "new_tab"
        private const val FILTER_FAV = "fav"
        private const val FILTER_LATER = "later"
        private const val REQ_EXPORT_BM = 4601
        private const val REQ_IMPORT_BM = 4602
    }
}
