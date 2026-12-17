package vn.tp.yue.ui

import android.content.Context
import vn.tp.yue.R
import vn.tp.yue.ai.AiBlockKind
import vn.tp.yue.ai.AiEffort
import vn.tp.yue.ai.AiProvider
import vn.tp.yue.ai.YueAiKeyStore
import vn.tp.yue.ai.YueAiModelCatalog
import vn.tp.yue.ai.YueAiQuota

/** Per-service usage lines for Settings: requests today and which models are waiting, with reopen time. */
object YueAiUsageText {
    fun build(ctx: Context): String {
        val ledger = YueAiQuota.ledger(ctx)
        val lines = ArrayList<String>()
        for (p in AiProvider.entries) {
            val keys = YueAiKeyStore.getKeyPool(ctx, p)
            if (keys.isEmpty()) continue
            val models = (YueAiModelCatalog.resolve(ctx, p, AiEffort.QUICK) + YueAiModelCatalog.resolve(ctx, p, AiEffort.DEEP)).distinct()
            val limited = models.mapNotNull { m ->
                val slots = keys.map { ledger.blockKind(p, it, m) to ledger.blockedUntil(p, it, m) }
                val waiting = slots.all { it.first == AiBlockKind.DAY || it.first == AiBlockKind.MINUTE }
                if (waiting) m.substringAfterLast('/') to slots.minOf { it.second } else null
            }
            lines.add(ctx.getString(R.string.ai_usage_line, p.displayName, ledger.requestsToday(p)))
            for ((m, until) in limited) lines.add(ctx.getString(R.string.ai_usage_wait, m, YueAiErrorText.resumeLabel(ctx, until)))
        }
        return lines.joinToString("\n")
    }
}
