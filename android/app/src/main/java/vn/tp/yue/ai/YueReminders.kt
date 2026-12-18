package vn.tp.yue.ai

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import vn.tp.yue.R
import vn.tp.yue.data.YueDbHelper
import vn.tp.yue.ui.YueAiChatActivity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Reminders A Yue sets for the user ("chiều mai nhắc anh gọi khách"): kept in the database,
 * fired by AlarmManager into [YueAgentReceiver], shown as a notification with Done and Snooze.
 * Exact timing needs the "Alarms & reminders" permission on Android 12+; without it the
 * reminder still comes, a few minutes late at most.
 */
object YueReminders {

    data class Reminder(val id: Long, val text: String, val dueMs: Long, val done: Boolean)

    const val CHANNEL = "ayue_reminders"
    const val MAX_ACTIVE = 50
    const val SNOOZE_MIN = 10
    private const val NOTIF_BASE = 0x5A0000

    fun add(ctx: Context, text: String, dueMs: Long): Reminder? {
        val clean = text.trim().take(300)
        if (clean.isEmpty()) return null
        if (list(ctx).size >= MAX_ACTIVE) return null
        val cv = ContentValues().apply {
            put("text", clean)
            put("due_ms", dueMs)
            put("created_ms", System.currentTimeMillis())
            put("done", 0)
        }
        val id = db(ctx).writableDatabase.insert("ai_reminders", null, cv)
        if (id <= 0) return null
        schedule(ctx, id, dueMs)
        return Reminder(id, clean, dueMs, false)
    }

    /** Upcoming (not done) reminders, soonest first. */
    fun list(ctx: Context): List<Reminder> {
        val out = ArrayList<Reminder>()
        db(ctx).readableDatabase.rawQuery(
            "SELECT id, text, due_ms, done FROM ai_reminders WHERE done = 0 ORDER BY due_ms ASC LIMIT 100", null
        ).use { c -> while (c.moveToNext()) out.add(Reminder(c.getLong(0), c.getString(1), c.getLong(2), c.getInt(3) == 1)) }
        return out
    }

    fun get(ctx: Context, id: Long): Reminder? =
        db(ctx).readableDatabase.rawQuery("SELECT id, text, due_ms, done FROM ai_reminders WHERE id = ?", arrayOf(id.toString())).use { c ->
            if (c.moveToFirst()) Reminder(c.getLong(0), c.getString(1), c.getLong(2), c.getInt(3) == 1) else null
        }

    fun cancel(ctx: Context, id: Long): Boolean {
        alarms(ctx).cancel(firePending(ctx, id))
        notifications(ctx).cancel(notifId(id))
        return db(ctx).writableDatabase.delete("ai_reminders", "id = ?", arrayOf(id.toString())) > 0
    }

    fun markDone(ctx: Context, id: Long) {
        alarms(ctx).cancel(firePending(ctx, id))
        notifications(ctx).cancel(notifId(id))
        db(ctx).writableDatabase.update("ai_reminders", ContentValues().apply { put("done", 1) }, "id = ?", arrayOf(id.toString()))
        // Finished reminders are only history; keep the table small.
        db(ctx).writableDatabase.delete("ai_reminders", "done = 1 AND due_ms < ?", arrayOf((System.currentTimeMillis() - 30L * 86_400_000L).toString()))
    }

    fun snooze(ctx: Context, id: Long, minutes: Int = SNOOZE_MIN) {
        val due = System.currentTimeMillis() + minutes * 60_000L
        db(ctx).writableDatabase.update("ai_reminders", ContentValues().apply { put("due_ms", due) }, "id = ?", arrayOf(id.toString()))
        notifications(ctx).cancel(notifId(id))
        schedule(ctx, id, due)
    }

    /** After a reboot or an app update: alarms are gone, so set them again; ones missed while off fire now. */
    fun rescheduleAll(ctx: Context) {
        val now = System.currentTimeMillis()
        for (r in list(ctx)) {
            if (r.dueMs <= now) fire(ctx, r.id) else schedule(ctx, r.id, r.dueMs)
        }
    }

    fun exactAllowed(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 31 || alarms(ctx).canScheduleExactAlarms()

    private fun schedule(ctx: Context, id: Long, dueMs: Long) {
        val pi = firePending(ctx, id)
        val am = alarms(ctx)
        runCatching {
            if (exactAllowed(ctx)) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, dueMs, pi)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, dueMs, pi)
        }.onFailure { am.set(AlarmManager.RTC_WAKEUP, dueMs, pi) }
    }

    fun fire(ctx: Context, id: Long) {
        val r = get(ctx, id) ?: return
        if (r.done) return
        ensureChannel(ctx)
        val open = PendingIntent.getActivity(
            ctx, notifId(id),
            Intent(ctx, YueAiChatActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val late = System.currentTimeMillis() - r.dueMs > 15 * 60_000L
        val builder = notificationBuilder(ctx)
            .setSmallIcon(R.drawable.ic_stat_yue)
            .setContentTitle(
                if (late) ctx.getString(R.string.ai_reminder_was_due, formatDue(ctx, r.dueMs))
                else ctx.getString(R.string.ai_reminder_title)
            )
            .setContentText(r.text)
            .setStyle(android.app.Notification.BigTextStyle().bigText(r.text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setCategory(android.app.Notification.CATEGORY_REMINDER)
            .addAction(android.app.Notification.Action.Builder(null, ctx.getString(R.string.ai_reminder_done), actionPending(ctx, YueAgentReceiver.ACTION_REMINDER_DONE, id)).build())
            .addAction(android.app.Notification.Action.Builder(null, ctx.getString(R.string.ai_reminder_snooze, SNOOZE_MIN), actionPending(ctx, YueAgentReceiver.ACTION_REMINDER_SNOOZE, id)).build())
        @Suppress("DEPRECATION")
        if (Build.VERSION.SDK_INT < 26) builder.setPriority(android.app.Notification.PRIORITY_HIGH).setDefaults(android.app.Notification.DEFAULT_ALL)
        runCatching { notifications(ctx).notify(notifId(id), builder.build()) }
    }

    fun formatDue(ctx: Context, ms: Long): String {
        val vi = ctx.resources.configuration.locales[0].language == "vi"
        val pattern = if (vi) "HH:mm, EEEE dd/MM" else "HH:mm, EEE d MMM"
        return SimpleDateFormat(pattern, if (vi) Locale("vi") else Locale.getDefault()).format(Date(ms))
    }

    fun ensureChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = notifications(ctx)
        if (nm.getNotificationChannel(CHANNEL) != null) return
        nm.createNotificationChannel(NotificationChannel(CHANNEL, ctx.getString(R.string.ai_reminder_channel), NotificationManager.IMPORTANCE_HIGH))
    }

    @Suppress("DEPRECATION")
    private fun notificationBuilder(ctx: Context): android.app.Notification.Builder =
        if (Build.VERSION.SDK_INT >= 26) android.app.Notification.Builder(ctx, CHANNEL) else android.app.Notification.Builder(ctx)

    private fun firePending(ctx: Context, id: Long): PendingIntent =
        actionPending(ctx, YueAgentReceiver.ACTION_REMINDER_FIRE, id)

    private fun actionPending(ctx: Context, action: String, id: Long): PendingIntent =
        PendingIntent.getBroadcast(
            ctx,
            (action.hashCode() * 31) xor id.toInt(),
            Intent(ctx, YueAgentReceiver::class.java).setAction(action).putExtra(YueAgentReceiver.EXTRA_ID, id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    private fun notifId(id: Long) = NOTIF_BASE + (id and 0xFFFF).toInt()
    @Volatile private var helper: YueDbHelper? = null
    private fun db(ctx: Context): YueDbHelper =
        helper ?: synchronized(this) { helper ?: YueDbHelper(ctx.applicationContext).also { helper = it } }
    private fun alarms(ctx: Context) = ctx.getSystemService(AlarmManager::class.java)
    private fun notifications(ctx: Context) = ctx.getSystemService(NotificationManager::class.java)
}
