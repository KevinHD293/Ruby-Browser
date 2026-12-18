package vn.tp.yue.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * Pure Android SQLite storage (zero Room/ORM bloat) backing YueDataProvider.
 * Safely synchronized across processes through YueDataProvider in the main process.
 */
class YueDbHelper(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE kv_settings (
                k TEXT PRIMARY KEY NOT NULL,
                v TEXT NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE tabs (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                url TEXT NOT NULL,
                title TEXT NOT NULL,
                is_active INTEGER NOT NULL DEFAULT 0,
                updated_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE history (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                url TEXT NOT NULL UNIQUE,
                title TEXT NOT NULL,
                visited_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_history_visited ON history(visited_ms DESC)")

        db.execSQL(
            """
            CREATE TABLE bookmarks (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                url TEXT NOT NULL UNIQUE,
                title TEXT NOT NULL,
                created_ms INTEGER NOT NULL,
                folder TEXT NOT NULL DEFAULT '',
                favorite INTEGER NOT NULL DEFAULT 0,
                read_later INTEGER NOT NULL DEFAULT 0,
                offline_path TEXT NOT NULL DEFAULT '',
                position INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL("CREATE TABLE bookmark_folders (name TEXT PRIMARY KEY NOT NULL, position INTEGER NOT NULL DEFAULT 0)")
        db.execSQL(
            """
            CREATE TABLE shortcuts (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                title TEXT NOT NULL,
                url TEXT NOT NULL,
                position INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE site_settings (
                host TEXT PRIMARY KEY NOT NULL,
                shields_disabled INTEGER NOT NULL DEFAULT 0,
                custom_ua TEXT NOT NULL DEFAULT '',
                allow_external_app INTEGER NOT NULL DEFAULT 0,
                block_js INTEGER NOT NULL DEFAULT 0,
                allow_popups INTEGER NOT NULL DEFAULT 0,
                remember_desktop INTEGER NOT NULL DEFAULT 0,
                allow_location INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE downloads (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                external_id INTEGER NOT NULL,
                filename TEXT NOT NULL,
                url TEXT NOT NULL,
                local_uri TEXT NOT NULL DEFAULT '',
                mime_type TEXT NOT NULL DEFAULT '',
                total_bytes INTEGER NOT NULL DEFAULT 0,
                downloaded_bytes INTEGER NOT NULL DEFAULT 0,
                status INTEGER NOT NULL DEFAULT 0,
                is_hls INTEGER NOT NULL DEFAULT 0,
                referer_url TEXT NOT NULL DEFAULT '',
                part_path TEXT NOT NULL DEFAULT '',
                error_code INTEGER NOT NULL DEFAULT 0,
                thumb_path TEXT NOT NULL DEFAULT '',
                thumb_url TEXT NOT NULL DEFAULT '',
                created_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE adblock_subscriptions (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL,
                url TEXT NOT NULL UNIQUE,
                enabled INTEGER NOT NULL DEFAULT 1,
                builtin INTEGER NOT NULL DEFAULT 0,
                rule_count INTEGER NOT NULL DEFAULT 0,
                last_updated_ms INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        seedDefaultShortcuts(db)
        seedBuiltinSubscriptions(db)
        createV3Tables(db)
    }

    private fun createV3Tables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS userscripts (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL,
                version TEXT NOT NULL DEFAULT '1.0',
                description TEXT NOT NULL DEFAULT '',
                match_rules TEXT NOT NULL DEFAULT '',
                include_rules TEXT NOT NULL DEFAULT '',
                exclude_rules TEXT NOT NULL DEFAULT '',
                run_at TEXT NOT NULL DEFAULT 'document-end',
                code TEXT NOT NULL,
                source_url TEXT NOT NULL DEFAULT '',
                enabled INTEGER NOT NULL DEFAULT 1,
                updated_ms INTEGER NOT NULL DEFAULT 0,
                namespace TEXT NOT NULL DEFAULT '',
                author TEXT NOT NULL DEFAULT '',
                update_url TEXT NOT NULL DEFAULT '',
                meta_json TEXT NOT NULL DEFAULT '{}'
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS credentials (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                host TEXT NOT NULL,
                username TEXT NOT NULL,
                password_enc TEXT NOT NULL,
                updated_ms INTEGER NOT NULL DEFAULT 0,
                UNIQUE(host, username)
            )
            """.trimIndent()
        )
        createAiTables(db)
    }

    private fun createAiTables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS ai_sessions (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                title TEXT NOT NULL,
                persona_id TEXT NOT NULL DEFAULT 'a_yue',
                provider TEXT NOT NULL DEFAULT 'gemini',
                model TEXT NOT NULL DEFAULT '',
                created_ms INTEGER NOT NULL,
                updated_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS ai_messages (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                session_id INTEGER NOT NULL,
                role TEXT NOT NULL,
                content TEXT NOT NULL,
                attached_url TEXT NOT NULL DEFAULT '',
                attached_title TEXT NOT NULL DEFAULT '',
                cards_json TEXT NOT NULL DEFAULT '',
                created_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_ai_msg_session ON ai_messages(session_id, id ASC)")
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS ai_memory (
                k TEXT PRIMARY KEY NOT NULL,
                v TEXT NOT NULL,
                updated_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS ai_skills (
                name TEXT PRIMARY KEY NOT NULL,
                trigger_keywords TEXT NOT NULL,
                instructions TEXT NOT NULL,
                updated_ms INTEGER NOT NULL,
                source TEXT NOT NULL DEFAULT 'user',
                version INTEGER NOT NULL DEFAULT 0,
                enabled INTEGER NOT NULL DEFAULT 1
            )
            """.trimIndent()
        )
        createAgentTables(db)
    }

    /** Reminders and watched pages A Yue keeps on the user's behalf (DB v14). */
    private fun createAgentTables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS ai_reminders (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                text TEXT NOT NULL,
                due_ms INTEGER NOT NULL,
                created_ms INTEGER NOT NULL,
                done INTEGER NOT NULL DEFAULT 0,
                repeat_rule TEXT NOT NULL DEFAULT '',
                ai_prompt TEXT NOT NULL DEFAULT ''
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS page_watches (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                url TEXT NOT NULL,
                title TEXT NOT NULL DEFAULT '',
                keyword TEXT NOT NULL DEFAULT '',
                every_hours INTEGER NOT NULL DEFAULT 3,
                line_hashes TEXT NOT NULL DEFAULT '',
                last_check_ms INTEGER NOT NULL DEFAULT 0,
                last_change_ms INTEGER NOT NULL DEFAULT 0,
                last_change_text TEXT NOT NULL DEFAULT '',
                fail_count INTEGER NOT NULL DEFAULT 0,
                created_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            // Upgrade existing installs cleanly with official uBlock Origin lists for YouTube & Mobile
            val uboSubs = listOf(
                Triple("uBlock Filters (Ads & YouTube)", "https://ublockorigin.github.io/uAssets/filters/filters.txt", 1),
                Triple("uBlock Quick Fixes (YouTube)", "https://ublockorigin.github.io/uAssets/filters/quick-fixes.txt", 1),
                Triple("uBlock Unbreak", "https://ublockorigin.github.io/uAssets/filters/unbreak.txt", 1)
            )
            for ((name, url, en) in uboSubs) {
                val cv = ContentValues().apply {
                    put("name", name)
                    put("url", url)
                    put("enabled", en)
                    put("builtin", 1)
                    put("rule_count", 0)
                    put("last_updated_ms", 0L)
                }
                db.insertWithOnConflict("adblock_subscriptions", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
            }
        }
        if (oldVersion < 3) {
            val cols = arrayOf(
                "ALTER TABLE site_settings ADD COLUMN block_js INTEGER NOT NULL DEFAULT 0",
                "ALTER TABLE site_settings ADD COLUMN allow_popups INTEGER NOT NULL DEFAULT 0",
                "ALTER TABLE site_settings ADD COLUMN remember_desktop INTEGER NOT NULL DEFAULT 0",
                "ALTER TABLE site_settings ADD COLUMN allow_location INTEGER NOT NULL DEFAULT 0"
            )
            for (sql in cols) {
                runCatching { db.execSQL(sql) }
            }
            createV3Tables(db)
        }
        if (oldVersion < 4) {
            val v4Cols = arrayOf(
                "ALTER TABLE downloads ADD COLUMN referer_url TEXT NOT NULL DEFAULT ''",
                "ALTER TABLE downloads ADD COLUMN part_path TEXT NOT NULL DEFAULT ''"
            )
            for (sql in v4Cols) {
                runCatching { db.execSQL(sql) }
            }
        }
        if (oldVersion < 5) {
            val v5Cols = arrayOf(
                "ALTER TABLE userscripts ADD COLUMN namespace TEXT NOT NULL DEFAULT ''",
                "ALTER TABLE userscripts ADD COLUMN author TEXT NOT NULL DEFAULT ''",
                "ALTER TABLE userscripts ADD COLUMN update_url TEXT NOT NULL DEFAULT ''",
                "ALTER TABLE userscripts ADD COLUMN meta_json TEXT NOT NULL DEFAULT '{}'"
            )
            for (sql in v5Cols) {
                runCatching { db.execSQL(sql) }
            }
        }
        if (oldVersion < 6) {
            runCatching {
                db.execSQL("UPDATE adblock_subscriptions SET name = 'AdGuard Mobile Ads' WHERE name = 'AdGuard Mobile Ads (Via)'")
            }
        }
        if (oldVersion < 7) {
            val v7Cols = arrayOf(
                "ALTER TABLE downloads ADD COLUMN error_code INTEGER NOT NULL DEFAULT 0",
                "ALTER TABLE downloads ADD COLUMN thumb_path TEXT NOT NULL DEFAULT ''",
                "ALTER TABLE downloads ADD COLUMN thumb_url TEXT NOT NULL DEFAULT ''"
            )
            for (sql in v7Cols) {
                runCatching { db.execSQL(sql) }
            }
        }
        if (oldVersion < 8) {
            // Bookmark folders, favorites (new tab bar), read later with an offline copy, manual order.
            val v8 = arrayOf(
                "ALTER TABLE bookmarks ADD COLUMN folder TEXT NOT NULL DEFAULT ''",
                "ALTER TABLE bookmarks ADD COLUMN favorite INTEGER NOT NULL DEFAULT 0",
                "ALTER TABLE bookmarks ADD COLUMN read_later INTEGER NOT NULL DEFAULT 0",
                "ALTER TABLE bookmarks ADD COLUMN offline_path TEXT NOT NULL DEFAULT ''",
                "ALTER TABLE bookmarks ADD COLUMN position INTEGER NOT NULL DEFAULT 0",
                "CREATE TABLE IF NOT EXISTS bookmark_folders (name TEXT PRIMARY KEY NOT NULL, position INTEGER NOT NULL DEFAULT 0)"
            )
            for (sql in v8) {
                runCatching { db.execSQL(sql) }
            }
        }
        if (oldVersion < 9) {
            // AdGuard lists (uBlock syntax builds). Base + EasyList is on; the rest are opt-in.
            for ((name, url, en) in ADGUARD_V9) {
                val cv = ContentValues().apply {
                    put("name", name)
                    put("url", url)
                    put("enabled", en)
                    put("builtin", 1)
                    put("rule_count", 0)
                    put("last_updated_ms", 0L)
                }
                db.insertWithOnConflict("adblock_subscriptions", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
            }
            runCatching {
                db.execSQL("UPDATE adblock_subscriptions SET name = 'AdGuard Tracking Protection (large)' WHERE url = 'https://filters.adtidy.org/extension/ublock/filters/3.txt'")
            }
        }
        if (oldVersion < 10) {
            // Yue's own quick-fix list, served by the Yue Hub worker between app releases.
            val cv = ContentValues().apply {
                put("name", YUE_HOTFIX.first)
                put("url", YUE_HOTFIX.second)
                put("enabled", 1)
                put("builtin", 1)
                put("rule_count", 0)
                put("last_updated_ms", 0L)
            }
            db.insertWithOnConflict("adblock_subscriptions", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
        }
        if (oldVersion < 11) {
            createAiTables(db)
        }
        if (oldVersion < 12) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS ai_memory (
                    k TEXT PRIMARY KEY NOT NULL,
                    v TEXT NOT NULL,
                    updated_ms INTEGER NOT NULL
                )
                """.trimIndent()
            )
        }
        if (oldVersion < 13) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS ai_skills (
                    name TEXT PRIMARY KEY NOT NULL,
                    trigger_keywords TEXT NOT NULL,
                    instructions TEXT NOT NULL,
                    updated_ms INTEGER NOT NULL
                )
                """.trimIndent()
            )
        }
        if (oldVersion < 14) {
            // A table created by the v13 step above already has these columns.
            val cols = db.rawQuery("PRAGMA table_info(ai_skills)", null).use { c ->
                buildSet { while (c.moveToNext()) add(c.getString(1)) }
            }
            if ("source" !in cols) db.execSQL("ALTER TABLE ai_skills ADD COLUMN source TEXT NOT NULL DEFAULT 'user'")
            if ("version" !in cols) db.execSQL("ALTER TABLE ai_skills ADD COLUMN version INTEGER NOT NULL DEFAULT 0")
            if ("enabled" !in cols) db.execSQL("ALTER TABLE ai_skills ADD COLUMN enabled INTEGER NOT NULL DEFAULT 1")
            createAgentTables(db)
        }
        if (oldVersion < 15) {
            val msgCols = db.rawQuery("PRAGMA table_info(ai_messages)", null).use { c ->
                buildSet { while (c.moveToNext()) add(c.getString(1)) }
            }
            if (msgCols.isNotEmpty() && "cards_json" !in msgCols) {
                db.execSQL("ALTER TABLE ai_messages ADD COLUMN cards_json TEXT NOT NULL DEFAULT ''")
            }
            val remCols = db.rawQuery("PRAGMA table_info(ai_reminders)", null).use { c ->
                buildSet { while (c.moveToNext()) add(c.getString(1)) }
            }
            if (remCols.isNotEmpty()) {
                if ("repeat_rule" !in remCols) {
                    db.execSQL("ALTER TABLE ai_reminders ADD COLUMN repeat_rule TEXT NOT NULL DEFAULT ''")
                }
                if ("ai_prompt" !in remCols) {
                    db.execSQL("ALTER TABLE ai_reminders ADD COLUMN ai_prompt TEXT NOT NULL DEFAULT ''")
                }
            }
        }
    }

    private fun seedDefaultShortcuts(db: SQLiteDatabase) {
        val defaults = listOf(
            "Google" to "https://www.google.com/",
            "YouTube" to "https://m.youtube.com/",
            "VnExpress" to "https://vnexpress.net/",
            "Dân Trí" to "https://dantri.com.vn/",
            "Tinh Tế" to "https://tinhte.vn/",
            "Wikipedia" to "https://vi.wikipedia.org/",
            "GitHub" to "https://github.com/"
        )
        defaults.forEachIndexed { idx, (title, url) ->
            val cv = ContentValues().apply {
                put("title", title)
                put("url", url)
                put("position", idx)
            }
            db.insert("shortcuts", null, cv)
        }
    }

    private fun seedBuiltinSubscriptions(db: SQLiteDatabase) {
        // Full union of Velo + Via + Brave + uBlock Origin filter lists
        data class Sub(val name: String, val url: String, val enabled: Int)
        val subs = listOf(
            Sub("Brave Specific", "https://raw.githubusercontent.com/brave/adblock-lists/master/brave-lists/brave-specific.txt", 1),
            Sub("Brave Android Mobile", "https://raw.githubusercontent.com/brave/adblock-lists/master/brave-lists/brave-android-specific.txt", 1),
            Sub("Brave Unbreak", "https://raw.githubusercontent.com/brave/adblock-lists/master/brave-lists/brave-unbreak.txt", 1),
            Sub("uBlock Filters (Ads & YouTube)", "https://ublockorigin.github.io/uAssets/filters/filters.txt", 1),
            Sub("uBlock Quick Fixes (YouTube)", "https://ublockorigin.github.io/uAssets/filters/quick-fixes.txt", 1),
            Sub("uBlock Unbreak", "https://ublockorigin.github.io/uAssets/filters/unbreak.txt", 1),
            Sub("ABPVN (Vietnam Ads)", "https://easylist-downloads.adblockplus.org/abpvn.txt", 1),
            Sub("Peter Lowe AdServers", "https://pgl.yoyo.org/adservers/serverlist.php?hostformat=adblockplus&showintro=0&mimetype=plaintext", 1),
            Sub("AdGuard Mobile Ads", "https://filters.adtidy.org/extension/ublock/filters/11.txt", 1),
            Sub("Cookie Notices (EasyList)", "https://secure.fanboy.co.nz/fanboy-cookiemonster.txt", 1),
            Sub("EasyList (Global Ads)", "https://easylist.to/easylist/easylist.txt", 0),
            Sub("EasyPrivacy (Trackers)", "https://easylist.to/easylist/easyprivacy.txt", 0),
            Sub("uBlock Annoyances", "https://ublockorigin.github.io/uAssets/filters/annoyances-others.txt", 0),
            Sub("AdGuard Tracking Protection (large)", "https://filters.adtidy.org/extension/ublock/filters/3.txt", 0)
        ) + ADGUARD_V9.map { Sub(it.first, it.second, it.third) } + Sub(YUE_HOTFIX.first, YUE_HOTFIX.second, 1)
        for (s in subs) {
            val cv = ContentValues().apply {
                put("name", s.name)
                put("url", s.url)
                put("enabled", s.enabled)
                put("builtin", 1)
                put("rule_count", 0)
                put("last_updated_ms", 0L)
            }
            db.insert("adblock_subscriptions", null, cv)
        }
    }

    companion object {
        private const val DB_NAME = "yue_browser.db"
        private const val DB_VERSION = 15

        private val YUE_HOTFIX = "Yue Hotfix" to "${YueHub.BASE_URL}/shields/hotfix.txt"

        private val ADGUARD_V9 = listOf(
            Triple("AdGuard Base + EasyList", "https://filters.adtidy.org/extension/ublock/filters/2.txt", 1),
            Triple("AdGuard URL Tracking", "https://filters.adtidy.org/extension/ublock/filters/17.txt", 0),
            Triple("AdGuard Annoyances", "https://filters.adtidy.org/extension/ublock/filters/14.txt", 0),
            Triple("AdGuard Social Media", "https://filters.adtidy.org/extension/ublock/filters/4.txt", 0),
            Triple("AdGuard Cookie Notices", "https://filters.adtidy.org/extension/ublock/filters/18.txt", 0)
        )
    }
}
