package vn.tp.yue.ui

import android.content.Context
import vn.tp.yue.R
import vn.tp.yue.ai.AiBlockKind
import vn.tp.yue.ai.AiEffort
import vn.tp.yue.ai.AiProvider
import vn.tp.yue.ai.YueAiKeyStore
import vn.tp.yue.ai.YueAiModelCatalog
import vn.tp.yue.ai.YueAiQuota

/** Usage of one service for Settings: requests today, models waiting for quota, rejected keys. */
object YueAiUsageText {
    private fun models(ctx: Context, p: AiProvider): List<String> =
        (YueAiModelCatalog.resolve(ctx, p, AiEffort.QUICK) + YueAiModelCatalog.resolve(ctx, p, AiEffort.DEEP)).distinct()

    fun requestsToday(ctx: Context, p: AiProvider): Int = YueAiQuota.ledger(ctx).requestsToday(p)

    /** One line per model that is out of quota on every key, with the time it opens again. */
    fun waiting(ctx: Context, p: AiProvider): List<String> {
        val ledger = YueAiQuota.ledger(ctx)
        val keys = YueAiKeyStore.getKeyPool(ctx, p)
        if (keys.isEmpty()) return emptyList()
        return models(ctx, p).mapNotNull { m ->
            val slots = keys.map { ledger.blockKind(p, it, m) to ledger.blockedUntil(p, it, m) }
            if (slots.all { it.first == AiBlockKind.DAY || it.first == AiBlockKind.MINUTE }) {
                ctx.getString(R.string.ai_usage_wait, m.substringAfterLast('/'), YueAiErrorText.resumeLabel(ctx, slots.minOf { it.second }))
            } else null
        }
    }

    /** Every saved key of this service was turned down recently. */
    fun allRejected(ctx: Context, p: AiProvider): Boolean {
        val keys = YueAiKeyStore.getKeyPool(ctx, p)
        return keys.isNotEmpty() && keys.all { isRejected(ctx, p, it) }
    }

    fun isRejected(ctx: Context, p: AiProvider, key: String): Boolean =
        YueAiQuota.ledger(ctx).blockKind(p, key, "") == AiBlockKind.BAD_KEY
}
