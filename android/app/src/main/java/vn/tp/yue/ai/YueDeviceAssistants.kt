package vn.tp.yue.ai

import android.app.SearchManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import java.text.Normalizer
import java.util.Locale

/**
 * Discovers installed system assistants and AI apps using scoped Android <queries>
 * (never uses QUERY_ALL_PACKAGES), provides a zero-token Vietnamese -> Chinese phrasebook
 * for Honor YOYO commands, copies handoff prompts to Clipboard, and launches target assistants.
 */
object YueDeviceAssistants {

    data class AssistantInfo(
        val packageName: String,
        val label: String,
        val supportsAssistIntent: Boolean,
        val supportsVoiceCommand: Boolean
    )

    data class YoyoTranslation(
        val chineseCommand: String,
        val hintVi: String
    )

    private val KNOWN_AI_PACKAGES = setOf(
        "com.google.android.googlequicksearchbox",
        "com.google.android.apps.bard",
        "com.hihonor.magicvoice",
        "com.hihonor.awareness",
        "com.huawei.vassistant",
        "com.samsung.android.bixby.agent",
        "com.openai.chatgpt",
        "com.microsoft.copilot",
        "com.deepseek.chat",
        "ai.perplexity.app.android",
        "com.anthropic.claude"
    )

    private val YOYO_ZH_PHRASEBOOK = listOf(
        listOf("don bo nho", "don rac", "giai phong ram", "tang toc") to YoyoTranslation("\u8BF7\u5E2E\u6211\u6E05\u7406\u624B\u673A\u5185\u5B58", "Dọn bộ nhớ và tăng tốc máy"),
        listOf("tiet kiem pin", "bat tiet kiem pin", "pin") to YoyoTranslation("\u5F00\u542F\u7701\u7535\u6A21\u5F0F", "Bật chế độ tiết kiệm pin"),
        listOf("den pin", "bat den pin", "bat den") to YoyoTranslation("\u6253\u5F00\u624B\u7535\u7B52", "Bật đèn pin"),
        listOf("tat den pin", "tat den") to YoyoTranslation("\u5173\u95ED\u624B\u7535\u7B52", "Tắt đèn pin"),
        listOf("che do may bay", "may bay") to YoyoTranslation("\u6253\u5F00\u98DE\u884C\u6A21\u5F0F", "Bật chế độ máy bay"),
        listOf("chup man hinh", "chup anh man hinh") to YoyoTranslation("\u622A\u5C4F", "Chụp ảnh màn hình"),
        listOf("khong lam phien", "im lang") to YoyoTranslation("\u5F00\u542F\u514D\u6253\u6270\u6A21\u5F0F", "Bật chế độ Không làm phiền"),
        listOf("do sang", "tang do sang") to YoyoTranslation("\u8C03\u9AD8\u5C4F\u5E55\u4EAE\u5EA6", "Tăng độ sáng màn hình"),
        listOf("giam do sang", "toi bot") to YoyoTranslation("\u8C03\u4F4E\u5C4F\u5E55\u4EAE\u5EA6", "Giảm độ sáng màn hình"),
        listOf("am luong", "tang am luong") to YoyoTranslation("\u628A\u97F3\u91CF\u8C03\u5927\u4E00\u70B9", "Tăng âm lượng"),
        listOf("wifi", "wi-fi", "bat wifi") to YoyoTranslation("\u6253\u5F00Wi-Fi", "Bật Wi-Fi"),
        listOf("bluetooth", "bat bluetooth") to YoyoTranslation("\u6253\u5F00\u84DD\u7259", "Bật Bluetooth"),
        listOf("diem phat song", "phat wifi", "hotspot") to YoyoTranslation("\u6253\u5F00\u4E2A\u4EBA\u70ED\u70B9", "Bật Điểm phát sóng cá nhân"),
        listOf("thoi tiet", "troi hom nay") to YoyoTranslation("\u4ECA\u5929\u5929\u6C14\u600E\u4E48\u6837", "Hỏi thời tiết hôm nay"),
        listOf("quet ma", "ma qr") to YoyoTranslation("\u6253\u5F00\u626B\u4E00\u626B", "Mở quét mã QR")
    )

    fun translateForYoyoOffline(viQuery: String): YoyoTranslation? {
        val decomposed = Normalizer.normalize(viQuery.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        val norm = decomposed.replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "").replace('đ', 'd').trim()
        if (norm.isEmpty()) return null
        for ((keys, res) in YOYO_ZH_PHRASEBOOK) {
            if (keys.any { norm.contains(it) }) return res
        }
        return null
    }

    fun discoverAssistants(ctx: Context): List<AssistantInfo> {
        val pm = ctx.packageManager
        val selfPkg = ctx.packageName
        val found = LinkedHashMap<String, AssistantInfo>()

        fun addMatch(pkg: String, label: String, assist: Boolean, voice: Boolean) {
            if (pkg.isBlank() || pkg == selfPkg) return
            val existing = found[pkg]
            if (existing == null) {
                found[pkg] = AssistantInfo(pkg, label, assist, voice)
            } else {
                found[pkg] = existing.copy(
                    supportsAssistIntent = existing.supportsAssistIntent || assist,
                    supportsVoiceCommand = existing.supportsVoiceCommand || voice
                )
            }
        }

        val visIntent = Intent("android.service.voice.VoiceInteractionService")
        for (ri in queryServicesCompat(pm, visIntent)) {
            val pkg = ri.serviceInfo?.packageName ?: continue
            val label = ri.loadLabel(pm).toString().ifBlank { pkg }
            addMatch(pkg, label, assist = true, voice = true)
        }

        for (ri in queryActivitiesCompat(pm, Intent(Intent.ACTION_ASSIST))) {
            val pkg = ri.activityInfo?.packageName ?: continue
            val label = ri.loadLabel(pm).toString().ifBlank { pkg }
            addMatch(pkg, label, assist = true, voice = false)
        }

        for (ri in queryActivitiesCompat(pm, Intent(Intent.ACTION_VOICE_COMMAND))) {
            val pkg = ri.activityInfo?.packageName ?: continue
            val label = ri.loadLabel(pm).toString().ifBlank { pkg }
            addMatch(pkg, label, assist = false, voice = true)
        }

        val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        for (ri in queryActivitiesCompat(pm, mainIntent)) {
            val pkg = ri.activityInfo?.packageName ?: continue
            if (pkg in KNOWN_AI_PACKAGES) {
                val label = ri.loadLabel(pm).toString().ifBlank { pkg }
                addMatch(pkg, label, assist = false, voice = false)
            }
        }

        return found.values.toList()
    }

    fun formatSummaryForPrompt(ctx: Context): String {
        val list = discoverAssistants(ctx)
        if (list.isEmpty()) return ""
        return list.joinToString(", ") { "${it.label} (${it.packageName})" }
    }

    fun isYoyoAssistant(info: AssistantInfo): Boolean {
        val p = info.packageName.lowercase(Locale.ROOT)
        val l = info.label.lowercase(Locale.ROOT)
        return p.contains("hihonor") || p.contains("magicvoice") || l.contains("yoyo")
    }

    fun copyToClipboard(ctx: Context, text: String) {
        if (text.isBlank()) return
        runCatching {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
            cm.setPrimaryClip(ClipData.newPlainText("A Yue Command", text))
        }
    }

    fun handoffToAssistant(ctx: Context, target: AssistantInfo, query: String): Boolean {
        val pm = ctx.packageManager
        val cleanQuery = query.trim()
        if (cleanQuery.isNotEmpty()) {
            copyToClipboard(ctx, cleanQuery)
        }

        if (cleanQuery.isNotEmpty()) {
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                setPackage(target.packageName)
                putExtra(Intent.EXTRA_TEXT, cleanQuery)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (sendIntent.resolveActivity(pm) != null) {
                ctx.startActivity(sendIntent)
                return true
            }
            val searchIntent = Intent(Intent.ACTION_WEB_SEARCH).apply {
                setPackage(target.packageName)
                putExtra(SearchManager.QUERY, cleanQuery)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (searchIntent.resolveActivity(pm) != null) {
                ctx.startActivity(searchIntent)
                return true
            }
        }

        if (target.supportsVoiceCommand) {
            val voiceIntent = Intent(Intent.ACTION_VOICE_COMMAND).apply {
                setPackage(target.packageName)
                if (cleanQuery.isNotEmpty()) putExtra(Intent.EXTRA_TEXT, cleanQuery)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (voiceIntent.resolveActivity(pm) != null) {
                ctx.startActivity(voiceIntent)
                return true
            }
        }

        if (target.supportsAssistIntent) {
            val assistIntent = Intent(Intent.ACTION_ASSIST).apply {
                setPackage(target.packageName)
                if (cleanQuery.isNotEmpty()) putExtra(Intent.EXTRA_TEXT, cleanQuery)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (assistIntent.resolveActivity(pm) != null) {
                ctx.startActivity(assistIntent)
                return true
            }
        }

        val launch = pm.getLaunchIntentForPackage(target.packageName)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } ?: return false
        ctx.startActivity(launch)
        return true
    }

    private fun queryActivitiesCompat(pm: PackageManager, intent: Intent) =
        if (Build.VERSION.SDK_INT >= 33) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
        }

    private fun queryServicesCompat(pm: PackageManager, intent: Intent) =
        if (Build.VERSION.SDK_INT >= 33) {
            pm.queryIntentServices(intent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentServices(intent, 0)
        }
}
