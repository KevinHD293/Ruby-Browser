package vn.tp.yue.data

import android.content.Context
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import android.os.Build
import android.util.Base64
import android.webkit.CookieManager
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/**
 * Best-effort encrypted-backup helper for Android System WebView cookies (`app_webview/Default/Cookies`).
 *
 * - Export: flushes CookieManager, copies Cookies + WAL/SHM to a temp dir, runs `wal_checkpoint(TRUNCATE)`
 *   on the COPY (never touching the live DB), and encodes the single consistent SQLite file as Base64.
 * - Restore: validates SQLite header + size, writes to `filesDir/pending_restore/Cookies.pending`, and
 *   [applyStagedIfPresent] swaps it cleanly in [vn.tp.yue.YueApp.onCreate] BEFORE any WebView initializes.
 *
 * Only ever included inside password-encrypted `.yuebak` (`YUEB1`) containers, never in plain `.json`.
 */
object YueCookieBackup {

    const val MAX_COOKIE_DB_BYTES = 8 * 1024 * 1024
    private const val PENDING_DIR = "pending_restore"
    private const val PENDING_FILE = "Cookies.pending"
    private const val PENDING_META = "cookies_meta.json"
    private val SQLITE_MAGIC = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)

    data class CookieSnapshot(
        val dbBase64: String,
        val webViewVersion: String,
        val sizeBytes: Int
    )

    fun isValidSqliteBytes(bytes: ByteArray): Boolean {
        if (bytes.size < 100 || bytes.size > MAX_COOKIE_DB_BYTES) return false
        for (i in SQLITE_MAGIC.indices) {
            if (bytes[i] != SQLITE_MAGIC[i]) return false
        }
        return true
    }

    fun webViewVersion(ctx: Context): String = runCatching {
        if (Build.VERSION.SDK_INT >= 26) {
            android.webkit.WebView.getCurrentWebViewPackage()?.versionName.orEmpty()
        } else {
            val pi = ctx.packageManager.getPackageInfo("com.google.android.webview", PackageManager.GET_META_DATA)
            pi.versionName.orEmpty()
        }
    }.getOrDefault("")

    private fun cookieDbFile(ctx: Context): File {
        val primary = File(ctx.applicationInfo.dataDir, "app_webview/Default/Cookies")
        val legacy = File(ctx.applicationInfo.dataDir, "app_webview/Cookies")
        return if (!primary.isFile && legacy.isFile) legacy else primary
    }

    /** Flush WebView cookies on caller's thread (safe from main thread before copying). */
    fun flushCookieManager() {
        runCatching { CookieManager.getInstance().flush() }
    }

    /** Snapshots the WebView cookie DB off the main thread. Returns null if absent or invalid. */
    fun snapshotCookies(ctx: Context): CookieSnapshot? {
        val live = cookieDbFile(ctx)
        if (!live.isFile) return null
        val snapDir = File(ctx.cacheDir, "cookie_snap_${System.nanoTime()}").apply { mkdirs() }
        return try {
            val copy = File(snapDir, "Cookies")
            live.copyTo(copy, overwrite = true)
            for (suffix in listOf("-wal", "-shm", "-journal")) {
                val side = File(live.parentFile, live.name + suffix)
                if (side.isFile) side.copyTo(File(snapDir, copy.name + suffix), overwrite = true)
            }
            // Checkpoint the COPY into a single self-contained SQLite file.
            runCatching {
                SQLiteDatabase.openDatabase(copy.absolutePath, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                    db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
                }
            }
            if (copy.length() <= 0L || copy.length() > MAX_COOKIE_DB_BYTES) return null
            val bytes = copy.readBytes()
            if (!isValidSqliteBytes(bytes)) return null
            CookieSnapshot(
                dbBase64 = Base64.encodeToString(bytes, Base64.NO_WRAP),
                webViewVersion = webViewVersion(ctx),
                sizeBytes = bytes.size
            )
        } catch (_: Exception) {
            null
        } finally {
            runCatching { snapDir.deleteRecursively() }
        }
    }

    /**
     * Stages a decoded Cookie DB for safe swap on the next cold start.
     * Returns a warning string if the source WebView version differs materially, or null.
     */
    fun stageRestore(ctx: Context, dbBase64: String, sourceWebViewVersion: String): Boolean {
        if (dbBase64.isBlank()) return false
        val bytes = runCatching { Base64.decode(dbBase64, Base64.DEFAULT) }.getOrNull() ?: return false
        if (!isValidSqliteBytes(bytes)) return false
        return runCatching {
            val dir = File(ctx.filesDir, PENDING_DIR).apply { mkdirs() }
            val tmp = File(dir, "$PENDING_FILE.tmp")
            FileOutputStream(tmp).use { fos ->
                fos.write(bytes)
                fos.fd.sync()
            }
            val pending = File(dir, PENDING_FILE)
            if (pending.exists()) pending.delete()
            check(tmp.renameTo(pending))
            File(dir, PENDING_META).writeText(
                JSONObject()
                    .put("source_webview", sourceWebViewVersion)
                    .put("target_path", cookieDbFile(ctx).absolutePath)
                    .toString(),
                Charsets.UTF_8
            )
            true
        }.getOrDefault(false)
    }

    fun isVersionMismatch(ctx: Context, sourceWebViewVersion: String): Boolean {
        if (sourceWebViewVersion.isBlank()) return false
        val cur = webViewVersion(ctx)
        if (cur.isBlank()) return false
        return sourceWebViewVersion.substringBefore('.') != cur.substringBefore('.')
    }

    /**
     * Runs once at the very start of [vn.tp.yue.YueApp.onCreate] (main process ONLY, before any WebView opens).
     * Atomically replaces the live Cookies DB and removes stale WAL/SHM/journal sidecars.
     */
    fun applyStagedIfPresent(ctx: Context): Boolean {
        val dir = File(ctx.filesDir, PENDING_DIR)
        val pending = File(dir, PENDING_FILE)
        if (!pending.isFile) return false
        return try {
            val bytes = pending.readBytes()
            if (!isValidSqliteBytes(bytes)) return false
            val metaFile = File(dir, PENDING_META)
            val targetPath = runCatching {
                JSONObject(metaFile.readText(Charsets.UTF_8)).optString("target_path", "")
            }.getOrDefault("")
            val target = if (targetPath.isNotBlank()) File(targetPath) else File(ctx.applicationInfo.dataDir, "app_webview/Default/Cookies")
            target.parentFile?.mkdirs()
            for (suffix in listOf("-wal", "-shm", "-journal")) {
                val side = File(target.parentFile, target.name + suffix)
                if (side.exists()) side.delete()
            }
            val tmpTarget = File(target.parentFile, "${target.name}.restore_tmp")
            FileOutputStream(tmpTarget).use { fos ->
                fos.write(bytes)
                fos.fd.sync()
            }
            if (target.exists()) target.delete()
            tmpTarget.renameTo(target)
        } catch (_: Exception) {
            false
        } finally {
            runCatching { dir.deleteRecursively() }
        }
    }

    fun hasStagedRestore(ctx: Context): Boolean =
        File(File(ctx.filesDir, PENDING_DIR), PENDING_FILE).isFile

    fun hasCookieDb(ctx: Context): Boolean = cookieDbFile(ctx).isFile
}
