package vn.tp.yue.ui

import android.content.Context
import android.text.format.DateUtils
import vn.tp.yue.R
import vn.tp.yue.ai.YueAiClient

/** Turns client failures into one plain sentence, including when a used-up quota reopens. */
object YueAiErrorText {
    fun describe(ctx: Context, e: Throwable): String {
        val ai = e as? YueAiClient.AiException
        return when {
            e.message == "NO_API_KEY" -> ctx.getString(R.string.ai_err_no_key)
            e.message == "NO_VISION_MODEL" -> ctx.getString(R.string.ai_err_no_vision)
            e.message == "OFFLINE" -> ctx.getString(R.string.ai_err_offline)
            ai == null -> e.message ?: ctx.getString(R.string.ai_err_service)
            ai.statusCode == 401 || ai.statusCode == 403 -> ctx.getString(R.string.ai_err_invalid_key)
            ai.statusCode == 429 && ai.resumeAtMs > 0L -> ctx.getString(R.string.ai_err_quota_until, resumeLabel(ctx, ai.resumeAtMs))
            ai.statusCode == 429 -> ctx.getString(R.string.ai_err_quota)
            ai.statusCode >= 500 -> ctx.getString(R.string.ai_err_service)
            else -> ai.message ?: ctx.getString(R.string.ai_err_service)
        }
    }

    fun resumeLabel(ctx: Context, atMs: Long): String {
        val flags = DateUtils.FORMAT_SHOW_TIME or if (DateUtils.isToday(atMs)) 0 else DateUtils.FORMAT_SHOW_DATE
        return DateUtils.formatDateTime(ctx, atMs, flags)
    }
}
