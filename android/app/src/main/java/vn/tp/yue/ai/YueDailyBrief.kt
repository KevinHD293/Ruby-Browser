package vn.tp.yue.ai

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import vn.tp.yue.R
import vn.tp.yue.ui.YueAiChatActivity
import java.util.Calendar
import java.util.Locale

/**
 * 100% Local 0-Token Morning/Evening Brief for A Yue:
 * - Combines local cached/fresh weather, Vietnamese Lunar Date + Solar Term + Ram/Mung 1 highlights,
 *   active upcoming reminders, and recent watched-page updates without spending any LLM tokens.
 */
object YueDailyBrief {

    private const val PREFS = "yue_ai_daily_brief"
    private const val K_ENABLED = "enabled"
    private const val K_HOUR = "hour"
    private const val K_MINUTE = "minute"
    private const val NOTIF_ID = 0x5A7700

    fun isEnabled(ctx: Context): Boolean =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(K_ENABLED, false)

    fun getTime(ctx: Context): Pair<Int, Int> {
        val p = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return p.getInt(K_HOUR, 7).coerceIn(0, 23) to p.getInt(K_MINUTE, 0).coerceIn(0, 59)
    }

    fun setSchedule(ctx: Context, enabled: Boolean, hour: Int = getTime(ctx).first, minute: Int = getTime(ctx).second) {
        val h = hour.coerceIn(0, 23)
        val m = minute.coerceIn(0, 59)
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(K_ENABLED, enabled).putInt(K_HOUR, h).putInt(K_MINUTE, m).apply()
        if (enabled) scheduleNext(ctx) else cancel(ctx)
    }

    fun scheduleNext(ctx: Context) {
        if (!isEnabled(ctx)) return
        val (h, m) = getTime(ctx)
        val now = System.currentTimeMillis()
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, h)
            set(Calendar.MINUTE, m)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= now + 30_000L) add(Calendar.DAY_OF_MONTH, 1)
        }
        val am = ctx.applicationContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = pendingIntent(ctx)
        runCatching {
            if (YueReminders.exactAllowed(ctx)) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.timeInMillis, pi)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.timeInMillis, pi)
        }.onFailure { am.set(AlarmManager.RTC_WAKEUP, cal.timeInMillis, pi) }
    }

    fun cancel(ctx: Context) {
        val am = ctx.applicationContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.cancel(pendingIntent(ctx))
    }

    /** Zero-token brief composer: safe to run offline and tested deterministically in unit tests. */
    fun buildBriefText(ctx: Context): Pair<String, String> {
        val isVi = ctx.resources.configuration.locales[0].language.equals("vi", ignoreCase = true)
        val cal = Calendar.getInstance()
        val lunar = YueLunar.describe(
            cal.get(Calendar.DAY_OF_MONTH),
            cal.get(Calendar.MONTH) + 1,
            cal.get(Calendar.YEAR)
        )
        val ld = lunar.optInt("lunar_day", 0)
        val lm = lunar.optInt("lunar_month", 0)
        val lunarNote = if (isVi) {
            when (ld) {
                1 -> "M\u00F9ng 1 ($ld/$lm \u00C2m)"
                15 -> "Ng\u00E0y R\u1EB1m ($ld/$lm \u00C2m)"
                else -> "$ld/$lm \u00C2m"
            }
        } else {
            "Lunar $ld/$lm"
        }
        val title = if (cal.get(Calendar.HOUR_OF_DAY) < 12) {
            ctx.getString(R.string.ai_brief_notif_morning, lunarNote)
        } else {
            ctx.getString(R.string.ai_brief_notif_evening, lunarNote)
        }
        val parts = ArrayList<String>(4)
        val wx = runCatching { YueWeatherHelper.refreshIfStale(ctx, false) }.getOrNull()
            ?: YueWeatherHelper.getCachedBrief(ctx)
        if (wx != null) {
            val loc = wx.city.ifBlank { if (isVi) "Hi\u1EC7n t\u1EA1i" else "Current" }
            parts.add("$loc: ${wx.tempC}\u00B0C, ${wx.conditionText(isVi)}")
        }
        val term = lunar.optString("solar_term")
        val dayCC = lunar.optString("day_can_chi")
        if (dayCC.isNotBlank()) {
            parts.add(
                if (isVi) "\u00C2m l\u1ECBch: ${lunar.optString("lunar")} ($dayCC, ti\u1EBFt $term)"
                else "Lunar: ${lunar.optString("lunar")} ($dayCC, $term)"
            )
        }

        val upcoming = YueReminders.list(ctx)
        if (upcoming.isNotEmpty()) {
            val first = upcoming.first()
            val extra = if (upcoming.size > 1) " (+${upcoming.size - 1})" else ""
            parts.add(if (isVi) "Nh\u1EAFc vi\u1EC7c: ${first.text.take(60)}$extra" else "Reminder: ${first.text.take(60)}$extra")
        }
        val changedWatches = YuePageWatch.list(ctx).count {
            it.lastChangeMs > System.currentTimeMillis() - 86_400_000L
        }
        if (changedWatches > 0) {
            parts.add(if (isVi) "$changedWatches trang theo d\u00F5i c\u00F3 n\u1ED9i dung m\u1EDBi" else "$changedWatches watched page updates")
        }

        val body = if (parts.isEmpty()) ctx.getString(R.string.ai_brief_default_body) else parts.joinToString("\n")
        return title to body
    }

    fun fire(ctx: Context) {
        if (!isEnabled(ctx)) return
        YueReminders.ensureChannel(ctx)
        val (title, body) = buildBriefText(ctx)
        val open = PendingIntent.getActivity(
            ctx,
            NOTIF_ID,
            Intent(ctx, YueAiChatActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        @Suppress("DEPRECATION")
        val b = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(ctx, YueReminders.CHANNEL)
        } else {
            Notification.Builder(ctx).setPriority(Notification.PRIORITY_DEFAULT)
        }
        val notif = b.setSmallIcon(R.drawable.ic_stat_yue)
            .setContentTitle(title)
            .setContentText(body.lineSequence().firstOrNull().orEmpty())
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        val nm = ctx.applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        runCatching { nm.notify(NOTIF_ID, notif) }
        scheduleNext(ctx)
    }

    private fun pendingIntent(ctx: Context): PendingIntent = PendingIntent.getBroadcast(
        ctx,
        NOTIF_ID,
        Intent(ctx, YueAgentReceiver::class.java).setAction(YueAgentReceiver.ACTION_DAILY_BRIEF),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
}
