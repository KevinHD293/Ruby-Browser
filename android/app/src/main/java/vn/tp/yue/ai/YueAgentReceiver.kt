package vn.tp.yue.ai

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Reminder alarms and their notification buttons; after a reboot or update, sets everything up again. */
class YueAgentReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getLongExtra(EXTRA_ID, -1L)
        val pending = goAsync()
        Thread {
            try {
                when (intent.action) {
                    ACTION_REMINDER_FIRE -> if (id > 0) YueReminders.fire(context, id)
                    ACTION_REMINDER_DONE -> if (id > 0) YueReminders.markDone(context, id)
                    ACTION_REMINDER_SNOOZE -> if (id > 0) YueReminders.snooze(context, id)
                    ACTION_DAILY_BRIEF -> YueDailyBrief.fire(context)
                    Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
                    "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED" -> {
                        YueReminders.rescheduleAll(context)
                        YueDailyBrief.scheduleNext(context)
                        if (YuePageWatch.list(context).isNotEmpty()) YuePageWatch.scheduleJob(context)
                    }
                }
            } finally {
                pending.finish()
            }
        }.start()
    }

    companion object {
        const val ACTION_REMINDER_FIRE = "vn.tp.yue.action.REMINDER_FIRE"
        const val ACTION_REMINDER_DONE = "vn.tp.yue.action.REMINDER_DONE"
        const val ACTION_REMINDER_SNOOZE = "vn.tp.yue.action.REMINDER_SNOOZE"
        const val ACTION_DAILY_BRIEF = "vn.tp.yue.action.DAILY_BRIEF"
        const val EXTRA_ID = "id"
    }
}
