package com.often591.batterywatch

import android.app.usage.UsageStatsManager
import android.content.Context

/** 過去 24 小時各 App 的前景使用時間（需用 Shizuku 開一次「使用情況存取」權限）。 */
object UsageInfo {
    fun grant(c: Context) {
        try {
            if (ShizukuUtil.available() && ShizukuUtil.granted())
                ShizukuUtil.run("appops set ${c.packageName} GET_USAGE_STATS allow")
        } catch (e: Throwable) { }
    }

    fun top(c: Context, n: Int = 15): String {
        return try {
            val usm = c.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            val now = System.currentTimeMillis()
            val m = usm.queryAndAggregateUsageStats(now - 24 * 3600_000L, now)
            val list = m.values.filter { it.totalTimeInForeground > 60_000L }
                .sortedByDescending { it.totalTimeInForeground }.take(n)
            if (list.isEmpty()) "（沒有資料：可能尚未授權，請先按 ① 授權 Shizuku 後重開 App）"
            else list.joinToString("\n") { "${it.packageName}  ${it.totalTimeInForeground / 60000} 分鐘" }
        } catch (e: Throwable) { "（讀取失敗：${e.javaClass.simpleName}）" }
    }
}
