package vn.tp.yue.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import org.json.JSONArray
import org.json.JSONObject
import vn.tp.yue.data.YuePrefsClient
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.util.zip.ZipInputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Yue Theme Engine (.yth / .json / .zip):
 * - Default Yue theme ("Tịch Phong") remains active when KEY_ACTIVE_THEME_ID is empty.
 * - Parses native Yue .yth schema AND Chrome/Firefox WebExtension manifest.json (`theme.colors` + `theme.images`).
 * - Applies WCAG contrast guard so user-created themes never produce unreadable text.
 */
object YueThemeEngine {

    const val OFFICIAL_AUTHOR = "Yue Browser Official Team"
    private const val THEMES_DIR = "themes"
    private const val THEME_JSON = "theme.json"
    private const val NTP_BG_FILE = "ntp_bg.img"
    private const val NTP_BG_WIDE_FILE = "ntp_bg_wide.img"
    private const val TOOLBAR_BG_FILE = "toolbar_bg.img"

    data class ThemeSkin(
        val id: String,
        val name: String,
        val author: String,
        val version: String,
        val description: String,
        val palette: YueTheme.Palette,
        val honorLiquidGlass: Boolean = false,
        val useBaseUiColors: Boolean = false,
        val toolbarAlpha: Int = 255,
        val blurRadius: Int = 0,
        val pillRadiusDp: Float = 20f,
        val useLunarHalo: Boolean = true,
        val scrimAlpha: Int = 0,
        val pattern: String = "",
        val patternAlpha: Int = 36,
        val ntpImagePath: String = "",
        val ntpWideImagePath: String = "",
        val wallpaperAnchor: String = "center",
        val toolbarImagePath: String = ""
    )

    data class InstalledThemeMeta(
        val id: String,
        val name: String,
        val author: String,
        val version: String,
        val description: String,
        val isDark: Boolean,
        val honorLiquidGlass: Boolean,
        val accentColor: Int,
        val bgColor: Int,
        val surfaceColor: Int
    )

    @Volatile
    private var cachedThemeId: String? = null

    @Volatile
    private var cachedSkin: ThemeSkin? = null

    @Volatile
    private var cachedWpPath: String = ""

    @Volatile
    private var cachedWpMtime: Long = 0L

    @Volatile
    private var cachedWpBmp: Bitmap? = null

    @Volatile
    private var cachedWpIsLight: Boolean = false

    @Volatile
    private var cachedWpWidePath: String = ""

    @Volatile
    private var cachedWpWideMtime: Long = 0L

    @Volatile
    private var cachedWpWideBmp: Bitmap? = null

    @Volatile
    private var cachedWpBlurredPath: String = ""

    @Volatile
    private var cachedWpBlurredMtime: Long = 0L

    @Volatile
    private var cachedWpBlurredBmp: Bitmap? = null

    @Volatile
    private var cachedWpWideBlurredPath: String = ""

    @Volatile
    private var cachedWpWideBlurredMtime: Long = 0L

    @Volatile
    private var cachedWpWideBlurredBmp: Bitmap? = null

    private val wpLock = Any()

    @Volatile
    private var cachedWpWideIsLight: Boolean = false

    fun invalidateCache() {
        synchronized(wpLock) {
            cachedThemeId = null
            cachedSkin = null
            cachedWpPath = ""
            cachedWpMtime = 0L
            cachedWpBmp = null
            cachedWpIsLight = false
            cachedWpWidePath = ""
            cachedWpWideMtime = 0L
            cachedWpWideBmp = null
            cachedWpWideIsLight = false
            cachedWpBlurredPath = ""
            cachedWpBlurredMtime = 0L
            cachedWpBlurredBmp = null
            cachedWpWideBlurredPath = ""
            cachedWpWideBlurredMtime = 0L
            cachedWpWideBlurredBmp = null
        }
    }

    /** Returns a lightweight (~180px) pre-blurred copy of the active theme wallpaper for frosted NTP cards. */
    fun loadBlurredThemeWallpaper(ctx: Context, skin: ThemeSkin?, wantWide: Boolean = false): Bitmap? {
        val widePath = skin?.ntpWideImagePath.orEmpty()
        val useWide = wantWide && widePath.isNotEmpty() && File(widePath).isFile
        val path = if (useWide) widePath else skin?.ntpImagePath.orEmpty()
        if (path.isEmpty()) return null
        val file = File(path)
        if (!file.isFile) return null
        val mtime = file.lastModified()
        if (useWide) {
            val c = cachedWpWideBlurredBmp
            if (c != null && !c.isRecycled && path == cachedWpWideBlurredPath && mtime == cachedWpWideBlurredMtime) return c
        } else {
            val c = cachedWpBlurredBmp
            if (c != null && !c.isRecycled && path == cachedWpBlurredPath && mtime == cachedWpBlurredMtime) return c
        }
        val base = loadThemeWallpaper(ctx, skin, wantWide)?.first ?: return null
        val blurred = blurBitmapFast(base, radius = 6, maxDim = 180) ?: return null
        synchronized(wpLock) {
            if (useWide) {
                cachedWpWideBlurredPath = path
                cachedWpWideBlurredMtime = mtime
                cachedWpWideBlurredBmp = blurred
            } else {
                cachedWpBlurredPath = path
                cachedWpBlurredMtime = mtime
                cachedWpBlurredBmp = blurred
            }
        }
        return blurred
    }

    /** Fast downscaled 2-pass box blur (API 24+, ~1ms once per wallpaper, ~75 KB RAM). */
    fun blurBitmapFast(src: Bitmap, radius: Int = 6, maxDim: Int = 180): Bitmap? {
        if (src.isRecycled || src.width <= 0 || src.height <= 0) return null
        return runCatching {
            val scale = maxDim.toFloat() / max(src.width, src.height).toFloat()
            val w = (src.width * min(scale, 1f)).toInt().coerceAtLeast(16)
            val h = (src.height * min(scale, 1f)).toInt().coerceAtLeast(16)
            val small = Bitmap.createScaledBitmap(src, w, h, true)
            val pixels = IntArray(w * h)
            val temp = IntArray(w * h)
            small.getPixels(pixels, 0, w, 0, 0, w, h)
            if (small !== src) small.recycle()
            val r = radius.coerceIn(1, 16)
            val div = r * 2 + 1
            repeat(2) {
                // Horizontal pass
                for (y in 0 until h) {
                    val row = y * w
                    var rSum = 0; var gSum = 0; var bSum = 0
                    for (i in -r..r) {
                        val c = pixels[row + i.coerceIn(0, w - 1)]
                        rSum += (c ushr 16) and 0xFF
                        gSum += (c ushr 8) and 0xFF
                        bSum += c and 0xFF
                    }
                    for (x in 0 until w) {
                        temp[row + x] = (0xFF shl 24) or ((rSum / div) shl 16) or ((gSum / div) shl 8) or (bSum / div)
                        val cOut = pixels[row + (x - r).coerceIn(0, w - 1)]
                        val cIn = pixels[row + (x + r + 1).coerceIn(0, w - 1)]
                        rSum += ((cIn ushr 16) and 0xFF) - ((cOut ushr 16) and 0xFF)
                        gSum += ((cIn ushr 8) and 0xFF) - ((cOut ushr 8) and 0xFF)
                        bSum += (cIn and 0xFF) - (cOut and 0xFF)
                    }
                }
                // Vertical pass
                for (x in 0 until w) {
                    var rSum = 0; var gSum = 0; var bSum = 0
                    for (i in -r..r) {
                        val c = temp[i.coerceIn(0, h - 1) * w + x]
                        rSum += (c ushr 16) and 0xFF
                        gSum += (c ushr 8) and 0xFF
                        bSum += c and 0xFF
                    }
                    for (y in 0 until h) {
                        pixels[y * w + x] = (0xFF shl 24) or ((rSum / div) shl 16) or ((gSum / div) shl 8) or (bSum / div)
                        val cOut = temp[(y - r).coerceIn(0, h - 1) * w + x]
                        val cIn = temp[(y + r + 1).coerceIn(0, h - 1) * w + x]
                        rSum += ((cIn ushr 16) and 0xFF) - ((cOut ushr 16) and 0xFF)
                        gSum += ((cIn ushr 8) and 0xFF) - ((cOut ushr 8) and 0xFF)
                        bSum += (cIn and 0xFF) - (cOut and 0xFF)
                    }
                }
            }
            Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
        }.getOrNull()
    }

    /** Returns the active theme's downsampled wallpaper bitmap (portrait or wide for tablets/foldables). */
    fun loadThemeWallpaper(ctx: Context, skin: ThemeSkin?, wantWide: Boolean = false): Pair<Bitmap, Boolean>? {
        val widePath = skin?.ntpWideImagePath.orEmpty()
        val useWide = wantWide && widePath.isNotEmpty() && File(widePath).isFile
        val path = if (useWide) widePath else skin?.ntpImagePath.orEmpty()
        if (path.isEmpty()) return null
        val file = File(path)
        if (!file.isFile) return null
        val mtime = file.lastModified()
        if (useWide) {
            val cached = cachedWpWideBmp
            if (cached != null && !cached.isRecycled && path == cachedWpWidePath && mtime == cachedWpWideMtime) {
                return cached to cachedWpWideIsLight
            }
        } else {
            val cached = cachedWpBmp
            if (cached != null && !cached.isRecycled && path == cachedWpPath && mtime == cachedWpMtime) {
                return cached to cachedWpIsLight
            }
        }
        synchronized(wpLock) {
            // Re-check inside lock so concurrent draws never double-decode
            if (useWide) {
                val cached = cachedWpWideBmp
                if (cached != null && !cached.isRecycled && path == cachedWpWidePath && mtime == cachedWpWideMtime) {
                    return cached to cachedWpWideIsLight
                }
            } else {
                val cached = cachedWpBmp
                if (cached != null && !cached.isRecycled && path == cachedWpPath && mtime == cachedWpMtime) {
                    return cached to cachedWpIsLight
                }
            }
            val decoded = runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(path, bounds)
                val dm = ctx.resources.displayMetrics
                val targetW = if (useWide) max(dm.widthPixels, dm.heightPixels).coerceAtLeast(1280) else dm.widthPixels.coerceAtLeast(720)
                val targetH = if (useWide) min(dm.widthPixels, dm.heightPixels).coerceAtLeast(720) else dm.heightPixels.coerceAtLeast(1280)
                var sample = 1
                while ((bounds.outWidth / (sample * 2)) >= targetW && (bounds.outHeight / (sample * 2)) >= targetH) {
                    sample *= 2
                }
                BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
            }.getOrNull() ?: return null
            val light = isBitmapLight(decoded)
            if (useWide) {
                cachedWpWidePath = path
                cachedWpWideMtime = mtime
                cachedWpWideBmp = decoded
                cachedWpWideIsLight = light
            } else {
                cachedWpPath = path
                cachedWpMtime = mtime
                cachedWpBmp = decoded
                cachedWpIsLight = light
            }
            return decoded to light
        }
    }

    /**
     * Unified theme artwork backdrop Drawable for all UI screens (NTP, Settings, Store, Tab Switcher, Sheets, A Yue AI):
     * automatically picks the wide `16:10` artwork (`ntp_bg_wide.img`) on unfolded foldables / landscape tablets,
     * honors `wallpaperAnchor` (`top` / `center` / `bottom`), applies a tint veil + contrast guard, and supports rounding.
     */
    fun createThemeWallpaperDrawable(
        ctx: Context,
        palette: YueTheme.Palette,
        skin: ThemeSkin?,
        veilColor: Int = palette.bg,
        veilAlpha: Int = if (palette.isDark) 110 else 120,
        cornerRadiusDp: Float = 0f,
        strokeColor: Int = 0,
        strokeDp: Float = 0f
    ): Drawable? {
        val hasPortrait = skin?.ntpImagePath?.isNotEmpty() == true && File(skin.ntpImagePath).isFile
        val hasWide = skin?.ntpWideImagePath?.isNotEmpty() == true && File(skin.ntpWideImagePath).isFile
        if (!hasPortrait && !hasWide) return null
        val appCtx = ctx.applicationContext ?: ctx
        val cfgCtxRef = java.lang.ref.WeakReference(ctx)
        val anchorY = when (skin?.wallpaperAnchor) {
            "bottom" -> 0.80f
            "top" -> 0.20f
            else -> 0.50f
        }
        val radiusPx = if (cornerRadiusDp > 0f) YueTheme.dpF(ctx, cornerRadiusDp) else 0f
        val strokePx = if (strokeColor != 0 && strokeDp > 0f) YueTheme.dpF(ctx, strokeDp) else 0f
        val imgPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val veilPaint = Paint()
        val strokePaint = if (strokePx > 0f) Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = strokeColor
            strokeWidth = strokePx
        } else null
        val matrix = Matrix()
        val rect = RectF()
        val clipPath = Path()
        return object : Drawable() {
            override fun draw(canvas: Canvas) {
                val b = bounds
                val vw = b.width().toFloat()
                val vh = b.height().toFloat()
                if (vw <= 0f || vh <= 0f) return
                // Base wide vs portrait on WINDOW/SCREEN configuration (not short Bottom Sheet / collapsed card height!)
                // so a portrait phone strictly decodes ONLY the single portrait bitmap across the entire app.
                val cfg = (cfgCtxRef.get() ?: appCtx).resources.configuration
                val wantWide = cfg.screenWidthDp >= cfg.screenHeightDp * 0.85f
                val chosen = (if (wantWide && hasWide) {
                    loadThemeWallpaper(appCtx, skin, wantWide = true)
                } else {
                    loadThemeWallpaper(appCtx, skin, wantWide = false)
                }) ?: (if (hasWide) loadThemeWallpaper(appCtx, skin, wantWide = true) else null) ?: return
                val bmp = chosen.first
                val isLight = chosen.second
                if (bmp.isRecycled) return

                val bw = bmp.width.toFloat()
                val bh = bmp.height.toFloat()
                val scale = max(vw / bw, vh / bh)
                val dx = (vw - bw * scale) * 0.5f + b.left
                val dy = (vh - bh * scale) * anchorY + b.top
                matrix.setScale(scale, scale)
                matrix.postTranslate(dx, dy)

                val effVeil = when {
                    palette.isDark && isLight -> maxOf(veilAlpha, 190)
                    !palette.isDark && !isLight -> maxOf(veilAlpha, 190)
                    else -> veilAlpha
                }.coerceIn(0, 240)
                veilPaint.color = YueTheme.withAlpha(veilColor, effVeil)

                val save = canvas.save()
                if (radiusPx > 0f) {
                    rect.set(b)
                    clipPath.reset()
                    clipPath.addRoundRect(rect, radiusPx, radiusPx, Path.Direction.CW)
                    canvas.clipPath(clipPath)
                } else {
                    canvas.clipRect(b)
                }
                canvas.drawBitmap(bmp, matrix, imgPaint)
                if (effVeil > 0) canvas.drawRect(b, veilPaint)
                if (strokePaint != null) {
                    rect.set(b)
                    rect.inset(strokePx * 0.5f, strokePx * 0.5f)
                    if (radiusPx > 0f) canvas.drawRoundRect(rect, radiusPx, radiusPx, strokePaint)
                    else canvas.drawRect(rect, strokePaint)
                }
                canvas.restoreToCount(save)
            }

            override fun setAlpha(alpha: Int) {
                imgPaint.alpha = alpha
            }

            override fun setColorFilter(colorFilter: ColorFilter?) {
                imgPaint.colorFilter = colorFilter
            }

            @Deprecated("Deprecated in Java")
            override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
        }
    }

    private fun isBitmapLight(bmp: Bitmap): Boolean {
        val w = bmp.width
        val h = bmp.height
        if (w <= 0 || h <= 0) return false
        var sum = 0.0
        var count = 0
        val steps = 8
        for (iy in 0 until steps) {
            val y = ((iy + 0.5f) * h / steps).toInt().coerceIn(0, h - 1)
            for (ix in 0 until steps) {
                val x = ((ix + 0.5f) * w / steps).toInt().coerceIn(0, w - 1)
                val px = bmp.getPixel(x, y)
                sum += relativeLuminance(px)
                count++
            }
        }
        return count > 0 && (sum / count) >= 0.55
    }

    fun activeThemeId(ctx: Context): String =
        YuePrefsClient.getString(ctx, YuePrefsClient.KEY_ACTIVE_THEME_ID, "")

    fun setActiveThemeId(ctx: Context, id: String) {
        YuePrefsClient.putString(ctx, YuePrefsClient.KEY_ACTIVE_THEME_ID, id)
        invalidateCache()
    }

    fun resetToDefault(ctx: Context) {
        setActiveThemeId(ctx, "")
    }

    fun activeSkin(ctx: Context): ThemeSkin? {
        val id = activeThemeId(ctx)
        if (id.isEmpty()) return null
        if (id == cachedThemeId && cachedSkin != null) return cachedSkin
        val dir = themeDir(ctx, id)
        val file = File(dir, THEME_JSON)
        if (!file.exists()) return null
        val skin = runCatching {
            val json = JSONObject(file.readText(Charsets.UTF_8))
            parseYueThemeObject(
                json = json,
                fallbackId = id,
                ntpPath = File(dir, NTP_BG_FILE).takeIf { it.exists() }?.absolutePath.orEmpty(),
                toolbarPath = File(dir, TOOLBAR_BG_FILE).takeIf { it.exists() }?.absolutePath.orEmpty(),
                ntpWidePath = File(dir, NTP_BG_WIDE_FILE).takeIf { it.exists() }?.absolutePath.orEmpty()
            )
        }.getOrNull()
        cachedThemeId = id
        cachedSkin = skin
        return skin
    }

    fun listInstalled(ctx: Context): List<InstalledThemeMeta> {
        val root = File(ctx.filesDir, THEMES_DIR)
        if (!root.exists()) return emptyList()
        val out = ArrayList<InstalledThemeMeta>()
        val dirs = root.listFiles()?.filter { it.isDirectory } ?: return emptyList()
        for (d in dirs) {
            val f = File(d, THEME_JSON)
            if (!f.exists()) continue
            runCatching {
                val json = JSONObject(f.readText(Charsets.UTF_8))
                val skin = parseYueThemeObject(json, d.name, "", "")
                out.add(
                    InstalledThemeMeta(
                        id = skin.id,
                        name = skin.name,
                        author = skin.author,
                        version = skin.version,
                        description = skin.description,
                        isDark = skin.palette.isDark,
                        honorLiquidGlass = skin.honorLiquidGlass,
                        accentColor = skin.palette.accent,
                        bgColor = skin.palette.bg,
                        surfaceColor = skin.palette.surface
                    )
                )
            }
        }
        return out.sortedBy { it.name.lowercase() }
    }

    fun isInstalled(ctx: Context, id: String): Boolean {
        val clean = sanitizeId(id)
        return clean.isNotEmpty() && File(themeDir(ctx, clean), THEME_JSON).exists()
    }

    fun getInstalledVersion(ctx: Context, id: String): String {
        val clean = sanitizeId(id)
        if (clean.isEmpty()) return ""
        val f = File(themeDir(ctx, clean), THEME_JSON)
        if (!f.exists()) return ""
        return runCatching { JSONObject(f.readText(Charsets.UTF_8)).optString("version", "") }.getOrDefault("")
    }

    fun uninstall(ctx: Context, id: String) {
        val clean = sanitizeId(id)
        if (clean.isEmpty()) return
        if (activeThemeId(ctx) == clean) {
            resetToDefault(ctx)
        }
        themeDir(ctx, clean).deleteRecursively()
        invalidateCache()
    }

    fun installFromJsonText(ctx: Context, rawText: String, overrideId: String? = null): Result<ThemeSkin> {
        return runCatching {
            val root = JSONObject(rawText)
            val normalized = if (root.has("theme") && !root.has("colors")) {
                convertFirefoxManifest(root, overrideId ?: "custom-${System.currentTimeMillis()}")
            } else {
                root
            }
            val id = sanitizeId(overrideId ?: normalized.optString("id")).ifEmpty {
                sanitizeId(normalized.optString("name")).ifEmpty { "theme-${System.currentTimeMillis()}" }
            }
            normalized.put("id", id)
            val dir = themeDir(ctx, id).apply { mkdirs() }
            File(dir, THEME_JSON).writeText(normalized.toString(2), Charsets.UTF_8)
            invalidateCache()
            parseYueThemeObject(normalized, id, "", "")
        }
    }

    fun installFromStream(ctx: Context, input: InputStream, hintName: String = ""): Result<ThemeSkin> {
        return runCatching {
            val bytes = input.readBytes()
            require(bytes.isNotEmpty()) { "Empty theme file" }
            require(bytes.size <= 16 * 1024 * 1024) { "Theme file exceeds 16 MB" }

            val isZip = bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()
            if (!isZip) {
                val text = bytes.toString(Charsets.UTF_8).trim()
                val fallbackId = sanitizeId(hintName.substringBeforeLast('.'))
                return installFromJsonText(ctx, text, fallbackId.ifEmpty { null })
            }

            val entries = LinkedHashMap<String, ByteArray>()
            ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory && !entry.name.contains("..")) {
                        val bos = ByteArrayOutputStream()
                        val buf = ByteArray(8192)
                        var n: Int
                        var total = 0
                        while (zis.read(buf).also { n = it } > 0) {
                            total += n
                            require(total <= 16 * 1024 * 1024) { "Zip entry too large" }
                            bos.write(buf, 0, n)
                        }
                        entries[entry.name.trimStart('/')] = bos.toByteArray()
                    }
                    entry = zis.nextEntry
                }
            }

            val manifestBytes = entries["theme.json"] ?: entries["manifest.json"]
                ?: error("Missing theme.json or manifest.json inside .yth/.zip")
            val rawJson = JSONObject(manifestBytes.toString(Charsets.UTF_8))
            val isFirefox = rawJson.has("theme") && !rawJson.has("colors")
            val fallbackId = sanitizeId(hintName.substringBeforeLast('.')).ifEmpty { "theme-${System.currentTimeMillis()}" }
            val normalized = if (isFirefox) convertFirefoxManifest(rawJson, fallbackId) else rawJson
            val id = sanitizeId(normalized.optString("id")).ifEmpty { fallbackId }
            normalized.put("id", id)

            val dir = themeDir(ctx, id).apply { mkdirs() }
            var ntpPath = ""
            var ntpWidePath = ""
            var toolbarPath = ""
            val ntpObj = normalized.optJSONObject("ntp")
            val ntpRef = if (isFirefox) {
                rawJson.optJSONObject("theme")?.optJSONObject("images")?.optString("theme_ntp_background").orEmpty()
            } else {
                ntpObj?.optString("backgroundImage").orEmpty().ifEmpty {
                    ntpObj?.optString("wallpaper").orEmpty()
                }
            }
            if (ntpRef.isNotEmpty()) {
                entries[ntpRef.trimStart('/')]?.let { img ->
                    val f = File(dir, NTP_BG_FILE)
                    f.writeBytes(img)
                    ntpPath = f.absolutePath
                }
            }
            val ntpWideRef = if (isFirefox) "" else {
                ntpObj?.optString("backgroundImageWide").orEmpty().ifEmpty {
                    ntpObj?.optString("wallpaperWide").orEmpty()
                }
            }
            if (ntpWideRef.isNotEmpty()) {
                entries[ntpWideRef.trimStart('/')]?.let { img ->
                    val f = File(dir, NTP_BG_WIDE_FILE)
                    f.writeBytes(img)
                    ntpWidePath = f.absolutePath
                }
            }
            val tbRef = if (isFirefox) {
                rawJson.optJSONObject("theme")?.optJSONObject("images")?.optString("theme_frame").orEmpty()
            } else {
                normalized.optJSONObject("effects")?.optString("toolbarImage").orEmpty()
            }
            if (tbRef.isNotEmpty()) {
                entries[tbRef.trimStart('/')]?.let { img ->
                    val f = File(dir, TOOLBAR_BG_FILE)
                    f.writeBytes(img)
                    toolbarPath = f.absolutePath
                }
            }

            File(dir, THEME_JSON).writeText(normalized.toString(2), Charsets.UTF_8)
            invalidateCache()
            parseYueThemeObject(normalized, id, ntpPath, toolbarPath, ntpWidePath)
        }
    }

    fun exportThemeJson(ctx: Context, id: String): String? {
        val clean = sanitizeId(id)
        if (clean.isEmpty()) return null
        val f = File(themeDir(ctx, clean), THEME_JSON)
        return if (f.exists()) f.readText(Charsets.UTF_8) else null
    }

    fun buildThemeJson(
        id: String,
        name: String,
        author: String,
        description: String,
        isDark: Boolean,
        bg: Int,
        toolbarBg: Int,
        surface: Int,
        pillBg: Int,
        accent: Int,
        honorLiquidGlass: Boolean = false,
        toolbarAlpha: Int = 255,
        blurRadius: Int = 0,
        pillRadiusDp: Float = 20f
    ): String {
        val textPrimary = if (isDark) 0xFFF1F5F9.toInt() else 0xFF0F172A.toInt()
        val textSecondary = if (isDark) 0xFF94A3B8.toInt() else 0xFF475569.toInt()
        val divider = if (isDark) 0xFF334155.toInt() else 0xFFE2E8F0.toInt()
        val accentSoft = YueTheme.withAlpha(accent, if (isDark) 44 else 32)
        val danger = if (isDark) 0xFFF87171.toInt() else 0xFFDC2626.toInt()
        val colors = JSONObject().apply {
            put("bg", hexColor(bg))
            put("toolbarBg", hexColor(toolbarBg))
            put("surface", hexColor(surface))
            put("pillBg", hexColor(pillBg))
            put("divider", hexColor(divider))
            put("textPrimary", hexColor(textPrimary))
            put("textSecondary", hexColor(textSecondary))
            put("accent", hexColor(accent))
            put("accentSoft", hexColor(accentSoft))
            put("danger", hexColor(danger))
        }
        val effects = JSONObject().apply {
            put("honorLiquidGlass", honorLiquidGlass)
            put("toolbarAlpha", toolbarAlpha.coerceIn(110, 255))
            put("blurRadius", blurRadius.coerceIn(0, 80))
            put("pillRadiusDp", pillRadiusDp.coerceIn(8f, 28f).toDouble())
        }
        val ntp = JSONObject().apply {
            put("useLunarHalo", true)
            put("scrimAlpha", 0)
        }
        return JSONObject().apply {
            put("schemaVersion", 1)
            put("id", sanitizeId(id).ifEmpty { "custom-theme" })
            put("name", name.ifBlank { "Custom Theme" })
            put("author", author.ifBlank { "Yue User" })
            put("version", "1.0.0")
            put("description", description)
            put("isDark", isDark)
            put("colors", colors)
            put("effects", effects)
            put("ntp", ntp)
        }.toString(2)
    }

    private fun convertFirefoxManifest(manifest: JSONObject, fallbackId: String): JSONObject {
        val theme = manifest.optJSONObject("theme") ?: JSONObject()
        val colors = theme.optJSONObject("colors") ?: JSONObject()

        val frame = parseFlexColor(colors, "frame", "toolbar", "ntp_background") ?: 0xFFFFFFFF.toInt()
        val toolbar = parseFlexColor(colors, "toolbar", "frame") ?: frame
        val bg = parseFlexColor(colors, "ntp_background", "frame", "toolbar") ?: toolbar
        val surface = parseFlexColor(colors, "popup", "toolbar", "ntp_background") ?: toolbar
        val pill = parseFlexColor(colors, "toolbar_field", "button_background_hover", "popup")
            ?: blendColor(toolbar, if (isColorDark(toolbar)) Color.WHITE else Color.BLACK, 0.08f)
        val isDark = isColorDark(bg)
        val textPri = parseFlexColor(colors, "toolbar_text", "ntp_text", "tab_background_text", "popup_text")
            ?: if (isDark) 0xFFF1F5F9.toInt() else 0xFF0F172A.toInt()
        val textSec = parseFlexColor(colors, "icons", "toolbar_field_text", "tab_background_text")
            ?: YueTheme.withAlpha(textPri, 175)
        val accent = parseFlexColor(colors, "tab_line", "toolbar_field_border_focus", "icons_attention")
            ?: 0xFF0D9488.toInt()
        val divider = parseFlexColor(colors, "toolbar_bottom_separator", "toolbar_top_separator", "popup_border")
            ?: if (isDark) 0xFF2B3544.toInt() else 0xFFE2E8F0.toInt()

        val outColors = JSONObject().apply {
            put("bg", hexColor(bg))
            put("toolbarBg", hexColor(toolbar))
            put("surface", hexColor(surface))
            put("pillBg", hexColor(pill))
            put("divider", hexColor(divider))
            put("textPrimary", hexColor(textPri))
            put("textSecondary", hexColor(textSec))
            put("accent", hexColor(accent))
            put("accentSoft", hexColor(YueTheme.withAlpha(accent, if (isDark) 44 else 32)))
            put("danger", if (isDark) "#F87171" else "#DC2626")
        }
        return JSONObject().apply {
            put("schemaVersion", 1)
            put("id", sanitizeId(fallbackId).ifEmpty { "firefox-theme" })
            put("name", manifest.optString("name").ifBlank { "Imported Theme" })
            put("author", manifest.optString("author").ifBlank { "Community" })
            put("version", manifest.optString("version").ifBlank { "1.0.0" })
            put("description", manifest.optString("description"))
            put("isDark", isDark)
            put("colors", outColors)
            put("effects", JSONObject().apply {
                put("honorLiquidGlass", false)
                put("toolbarAlpha", 255)
                put("blurRadius", 0)
                put("pillRadiusDp", 20)
            })
            put("ntp", JSONObject().apply {
                put("useLunarHalo", true)
                put("scrimAlpha", 0)
            })
        }
    }

    private fun parseYueThemeObject(
        json: JSONObject,
        fallbackId: String,
        ntpPath: String,
        toolbarPath: String,
        ntpWidePath: String = ""
    ): ThemeSkin {
        val c = json.optJSONObject("colors") ?: JSONObject()
        val isDark = json.optBoolean("isDark", false)
        val bg = parseColorHex(c.optString("bg"), if (isDark) 0xFF0F172A.toInt() else 0xFFF8FAFC.toInt())
        val toolbarBg = parseColorHex(c.optString("toolbarBg"), if (isDark) 0xFF1E293B.toInt() else 0xFFFFFFFF.toInt())
        val surface = parseColorHex(c.optString("surface"), toolbarBg)
        val pillBg = parseColorHex(c.optString("pillBg"), if (isDark) 0xFF273549.toInt() else 0xFFEFF3F8.toInt())
        val divider = parseColorHex(c.optString("divider"), if (isDark) 0xFF334155.toInt() else 0xFFE2E8F0.toInt())
        val rawTextPrimary = parseColorHex(c.optString("textPrimary"), if (isDark) 0xFFF1F5F9.toInt() else 0xFF0F172A.toInt())
        val rawTextSecondary = parseColorHex(c.optString("textSecondary"), if (isDark) 0xFF94A3B8.toInt() else 0xFF64748B.toInt())
        val accent = parseColorHex(c.optString("accent"), 0xFF0D9488.toInt())
        val accentSoft = parseColorHex(c.optString("accentSoft"), YueTheme.withAlpha(accent, if (isDark) 44 else 32))
        val danger = parseColorHex(c.optString("danger"), if (isDark) 0xFFF87171.toInt() else 0xFFDC2626.toInt())

        // WCAG contrast guard so user themes remain readable on bg and surface
        val textPrimary = ensureReadableText(rawTextPrimary, surface, isDark)
        val textSecondary = ensureReadableSecondary(rawTextSecondary, surface, isDark)

        val eff = json.optJSONObject("effects") ?: JSONObject()
        val ntp = json.optJSONObject("ntp") ?: JSONObject()

        return ThemeSkin(
            id = sanitizeId(json.optString("id")).ifEmpty { fallbackId },
            name = json.optString("name").ifBlank { fallbackId },
            author = json.optString("author").ifBlank { "Community" },
            version = json.optString("version").ifBlank { "1.0.0" },
            description = json.optString("description"),
            palette = YueTheme.Palette(
                isDark = isDark,
                bg = bg,
                toolbarBg = toolbarBg,
                surface = surface,
                pillBg = pillBg,
                divider = divider,
                textPrimary = textPrimary,
                textSecondary = textSecondary,
                accent = accent,
                accentSoft = accentSoft,
                danger = danger
            ),
            honorLiquidGlass = eff.optBoolean("honorLiquidGlass", false),
            useBaseUiColors = json.optBoolean("useBaseUiColors", false),
            toolbarAlpha = eff.optInt("toolbarAlpha", 255).coerceIn(110, 255),
            blurRadius = eff.optInt("blurRadius", 0).coerceIn(0, 80),
            pillRadiusDp = eff.optDouble("pillRadiusDp", 20.0).toFloat().coerceIn(8f, 28f),
            useLunarHalo = ntp.optBoolean("useLunarHalo", true),
            scrimAlpha = ntp.optInt("scrimAlpha", 0).coerceIn(0, 200),
            pattern = ntp.optString("pattern", "").trim(),
            patternAlpha = ntp.optInt("patternAlpha", 36).coerceIn(10, 120),
            ntpImagePath = ntpPath,
            ntpWideImagePath = ntpWidePath,
            wallpaperAnchor = ntp.optString("anchor", "center").trim().lowercase(),
            toolbarImagePath = toolbarPath
        )
    }

    private fun parseFlexColor(obj: JSONObject, vararg keys: String): Int? {
        for (k in keys) {
            if (!obj.has(k)) continue
            val v = obj.opt(k)
            when (v) {
                is String -> parseColorHexOrNull(v)?.let { return it }
                is JSONArray -> if (v.length() >= 3) {
                    val r = v.optInt(0, 0).coerceIn(0, 255)
                    val g = v.optInt(1, 0).coerceIn(0, 255)
                    val b = v.optInt(2, 0).coerceIn(0, 255)
                    val a = if (v.length() >= 4) {
                        val rawA = v.optDouble(3, 1.0)
                        if (rawA <= 1.0) (rawA * 255.0).toInt().coerceIn(0, 255) else rawA.toInt().coerceIn(0, 255)
                    } else 255
                    return Color.argb(a, r, g, b)
                }
            }
        }
        return null
    }

    fun parseColorHex(raw: String, fallback: Int): Int = parseColorHexOrNull(raw) ?: fallback

    private fun parseColorHexOrNull(raw: String): Int? {
        val s = raw.trim()
        if (s.isEmpty()) return null
        return try {
            Color.parseColor(if (s.startsWith("#")) s else "#$s")
        } catch (_: Throwable) {
            null
        }
    }

    private fun hexColor(c: Int): String = String.format("#%08X", c)

    fun blendColor(from: Int, to: Int, ratio: Float): Int {
        val r = ratio.coerceIn(0f, 1f)
        val inv = 1f - r
        return Color.argb(
            (Color.alpha(from) * inv + Color.alpha(to) * r).toInt(),
            (Color.red(from) * inv + Color.red(to) * r).toInt(),
            (Color.green(from) * inv + Color.green(to) * r).toInt(),
            (Color.blue(from) * inv + Color.blue(to) * r).toInt()
        )
    }

    private fun ensureReadableText(fg: Int, bg: Int, isDark: Boolean): Int {
        if (contrastRatio(fg, bg) >= 4.2) return fg
        return if (isColorDark(bg) || isDark) 0xFFF1F5F9.toInt() else 0xFF0F172A.toInt()
    }

    private fun ensureReadableSecondary(fg: Int, bg: Int, isDark: Boolean): Int {
        if (contrastRatio(fg, bg) >= 2.8) return fg
        return if (isColorDark(bg) || isDark) 0xFF94A3B8.toInt() else 0xFF475569.toInt()
    }

    private fun isColorDark(color: Int): Boolean = relativeLuminance(color) < 0.42

    private fun contrastRatio(fg: Int, bg: Int): Double {
        val l1 = relativeLuminance(fg)
        val l2 = relativeLuminance(bg)
        val hi = max(l1, l2)
        val lo = min(l1, l2)
        return (hi + 0.05) / (lo + 0.05)
    }

    private fun relativeLuminance(color: Int): Double {
        fun lin(c: Int): Double {
            val v = c / 255.0
            return if (v <= 0.03928) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * lin(Color.red(color)) + 0.7152 * lin(Color.green(color)) + 0.0722 * lin(Color.blue(color))
    }

    private fun sanitizeId(raw: String): String =
        raw.lowercase().replace(Regex("[^a-z0-9_-]"), "-").trim('-').take(48)

    private fun themeDir(ctx: Context, id: String): File =
        File(File(ctx.filesDir, THEMES_DIR), sanitizeId(id))
}
