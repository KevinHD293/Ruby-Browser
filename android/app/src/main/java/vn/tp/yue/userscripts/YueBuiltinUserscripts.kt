package vn.tp.yue.userscripts

import android.content.Context
import vn.tp.yue.data.YuePrefsClient
import vn.tp.yue.nativecore.YueNative
import java.util.concurrent.Executors

/**
 * Built-in userscripts shipped inside the APK (`assets/userscripts/`).
 *
 * On first launch each bundled script is seeded into the regular userscript store so it
 * behaves exactly like an installed script: it appears in the Extensions manager, can be
 * toggled on/off per page rules, and uses the same GM_* bridge. Entries seeded here carry
 * [SOURCE_PREFIX] + asset name as `sourceUrl`, which the UI uses to mark them as built-in
 * (they cannot be deleted, only disabled; bundled updates replace the stored code while
 * preserving the user's enabled flag and GM storage).
 */
object YueBuiltinUserscripts {

    const val SOURCE_PREFIX = "builtin:"
    private const val ASSET_DIR = "userscripts"

    private val seedExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "YueBuiltinUserscripts").apply { isDaemon = true }
    }

    /** Display names the script shipped under before rebrands — still count as the same install. */
    private val LEGACY_NAMES = mapOf(
        "yue-voice-reader" to setOf("Yue Voice — Đọc truyện và báo")
    )

    @Volatile
    private var started = false

    /** Schedules the one-time-per-process seed check. Safe to call from any thread. */
    fun ensureSeeded(ctx: Context) {
        if (started) return
        started = true
        val appCtx = ctx.applicationContext
        seedExecutor.execute { runCatching { seed(appCtx) } }
    }

    private fun seed(ctx: Context) {
        val names = runCatching {
            ctx.assets.list(ASSET_DIR)?.filter { it.endsWith(".user.js") }.orEmpty()
        }.getOrDefault(emptyList())
        if (names.isEmpty()) return

        var changed = false
        for (fileName in names) {
            val code = runCatching {
                ctx.assets.open("$ASSET_DIR/$fileName").bufferedReader(Charsets.UTF_8)
                    .use { it.readText() }
            }.getOrNull() ?: continue
            val meta = YueNative.parseUserscriptMeta(code) ?: continue
            val fileKey = fileName.removeSuffix(".user.js")
            val sourceUrl = SOURCE_PREFIX + fileKey
            // Stable marker inside the script's metadata block; survives @name changes.
            val marker = "@x-builtin-id $fileKey"
            val legacyNames = LEGACY_NAMES[fileKey].orEmpty()
            val installed = YuePrefsClient.loadUserscripts(ctx)
            val existing = installed.firstOrNull { it.sourceUrl == sourceUrl }
            if (existing != null) {
                // Keep the bundled copy fresh: same id keeps GM storage and the enabled flag.
                if (existing.version != meta.version || existing.code.trim() != code.trim()) {
                    val deps = UserscriptAssetStore.prepareAndCacheDependencies(ctx, meta)
                    val entry = UserscriptAssetStore.buildEntryFromParsed(
                        existingId = existing.id,
                        meta = meta,
                        rawCode = code,
                        sourceUrl = sourceUrl,
                        metaJson = deps.metaJson,
                        enabled = existing.enabled
                    )
                    YuePrefsClient.saveUserscript(ctx, entry)
                    changed = true
                }
                continue
            }
            // A manually installed copy of the same script wins: never run two copies of it
            // on the same page. Match by the stable marker, a legacy display name, or the
            // regular namespace+name pair.
            val manualDup = installed.any {
                it.code.contains(marker) ||
                    (it.namespace.equals(meta.namespace, ignoreCase = true) &&
                        (it.name.equals(meta.name, ignoreCase = true) || it.name in legacyNames))
            }
            if (manualDup ||
                UserscriptAssetStore.findMatchingInstalledScript(installed, meta, "") != null
            ) continue

            val deps = UserscriptAssetStore.prepareAndCacheDependencies(ctx, meta)
            val entry = UserscriptAssetStore.buildEntryFromParsed(
                existingId = 0L,
                meta = meta,
                rawCode = code,
                sourceUrl = sourceUrl,
                metaJson = deps.metaJson,
                enabled = true
            )
            YuePrefsClient.saveUserscript(ctx, entry)
            changed = true
        }
        if (changed) {
            YueUserscriptEngine.invalidate()
            UserscriptAssetStore.pruneUnusedAssets(ctx, YuePrefsClient.loadUserscripts(ctx))
        }
    }

    fun isBuiltin(sourceUrl: String?): Boolean =
        sourceUrl?.startsWith(SOURCE_PREFIX) == true

    /**
     * Ruby: entries seeded before `sourceUrl` was persisted (or re-imported without it)
     * still carry the `@x-builtin-id` marker inside their metadata block — treat those
     * as built-in too so they never leak into the Extensions manager.
     */
    fun isBuiltinEntry(entry: YuePrefsClient.UserscriptEntry): Boolean =
        isBuiltin(entry.sourceUrl) || entry.code.contains("@x-builtin-id")
}
