package com.often591.batterywatch

import android.content.Context
import android.os.Build

object Report {
    fun build(c: Context, events: Int, samples: Int): String {
        val sb = StringBuilder()
        sb.append("耗電記錄器報告 ${Store.timeStr(System.currentTimeMillis())}\n")
        sb.append("機型: ${Build.MODEL}  系統: ${Build.DISPLAY}  Android ${Build.VERSION.RELEASE}\n")
        sb.append("自動門檻: 熄屏 ${Prefs.offMa(c)} mA / 亮屏 ${Prefs.onMa(c)} mA\n\n")
        sb.append("== 本機分析結論 ==\n").append(Analyzer.analyze(c).text()).append("\n\n")
        sb.append("== 過去 24 小時各 App 前景使用時間 ==\n").append(UsageInfo.top(c)).append("\n\n")
        val ms = Prefs.of(c).getString("measures", "") ?: ""
        if (ms.isNotBlank()) sb.append("== 手動量測紀錄 ==\n").append(ms).append("\n\n")
        sb.append("== 樣本（最近 $samples 筆；bright=亮度原始值，autoBright=1 表自動亮度）==\n").append(Store.HEADER).append("\n")
        sb.append(Store.tailSamples(c, samples).filter { !it.startsWith("ts,") }.joinToString("\n")).append("\n\n")
        Store.eventFiles(c).takeLast(events).forEach {
            sb.append("======== ${it.name} ========\n").append(it.readText()).append("\n")
        }
        return sb.toString()
    }
}
