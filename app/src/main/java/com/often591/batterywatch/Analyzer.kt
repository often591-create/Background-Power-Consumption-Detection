package com.often591.batterywatch

import android.content.Context

/** 本機規則分析：看最近 24 小時的耗電是否正常（不需要網路、不需要帳號）。 */
object Analyzer {
    class Result(val level: Int, val title: String, val lines: List<String>) {
        fun text(): String = title + "\n" + lines.joinToString("\n")
    }

    // 經驗值（非官方標準）：旗艦機熄屏待機約 15–35 mA，亮屏一般使用約 350–650 mA
    private const val OFF_WARN = 35.0
    private const val OFF_BAD = 60.0
    private const val ON_WARN = 650.0
    private const val ON_BAD = 900.0

    fun analyze(c: Context): Result {
        val f = Store.samples(c)
        if (!f.exists()) return Result(3, "⏳ 資料還不夠", listOf("請先開啟背景記錄，用一段時間再看。"))
        val since = System.currentTimeMillis() - 24 * 3600_000L
        val dt = HashMap<String, Long>()
        val mah = HashMap<String, Double>()
        var mobileDt = 0L
        var weakDt = 0L
        var lastCc = 0L
        var lastLevel = 0
        f.readLines().drop(1).forEach { l ->
            val p = l.split(",")
            if (p.size < 16) return@forEach
            val ts = p[0].toLongOrNull() ?: return@forEach
            if (ts < since) return@forEach
            if (p[5] == "false") {
                lastCc = p[4].toLongOrNull() ?: lastCc
                lastLevel = p[3].toIntOrNull() ?: lastLevel
            }
            if (p[11].isEmpty()) return@forEach
            val d = p[13].toLongOrNull() ?: return@forEach
            val m = p[14].toDoubleOrNull() ?: return@forEach
            val key = p[11] + "|" + p[12]
            dt[key] = (dt[key] ?: 0L) + d
            mah[key] = (mah[key] ?: 0.0) + m
            if (p[12] == "mobile") {
                mobileDt += d
                val sig = p[9].toIntOrNull() ?: -1
                if (sig in 0..1) weakDt += d
            }
        }
        fun hours(pred: (String) -> Boolean) = dt.filterKeys(pred).values.sum() / 3600000.0
        fun sumMah(pred: (String) -> Boolean) = mah.filterKeys(pred).values.sum()
        val offH = hours { it.startsWith("off|") }
        val onH = hours { it.startsWith("on|") }
        val offMah = sumMah { it.startsWith("off|") }
        val onMah = sumMah { it.startsWith("on|") }

        if (offH + onH < 1.0) return Result(3, "⏳ 資料還不夠", listOf("目前只累積 %.1f 小時，至少需要 1 小時（建議一整天）。".format(offH + onH)))

        var level = 0
        val lines = ArrayList<String>()

        if (offH >= 1.0) {
            val r = offMah / offH
            val lv = if (r <= OFF_WARN) 0 else if (r <= OFF_BAD) 1 else 2
            level = maxOf(level, lv)
            lines.add("熄屏待機：平均 %.0f mA（共 %.1f 小時）%s".format(
                r, offH, when (lv) { 0 -> " ✓ 正常"; 1 -> " ⚠ 偏高"; else -> " ❌ 異常" }))
        } else lines.add("熄屏資料只有 %.1f 小時，暫不判斷待機耗電".format(offH))

        if (onH >= 0.5) {
            val r = onMah / onH
            val lv = if (r <= ON_WARN) 0 else if (r <= ON_BAD) 1 else 2
            level = maxOf(level, lv)
            lines.add("亮屏使用：平均 %.0f mA（共 %.1f 小時）%s".format(
                r, onH, when (lv) { 0 -> " ✓ 正常"; 1 -> " ⚠ 偏高"; else -> " ❌ 異常" }))
        } else lines.add("亮屏資料只有 %.1f 小時，暫不判斷亮屏耗電".format(onH))

        // 行動數據 vs WiFi（熄屏）
        val offMobH = hours { it == "off|mobile" }
        val offWifiH = hours { it == "off|wifi" }
        if (offMobH >= 1.0 && offWifiH >= 1.0) {
            val rm = sumMah { it == "off|mobile" } / offMobH
            val rw = sumMah { it == "off|wifi" } / offWifiH
            if (rm > rw * 1.5 && rm > OFF_WARN) {
                level = maxOf(level, 1)
                lines.add("⚠ 熄屏時用行動數據（%.0f mA）比 WiFi（%.0f mA）耗電明顯多，可能和訊號／基地台有關".format(rm, rw))
            } else lines.add("熄屏：行動數據 %.0f mA、WiFi %.0f mA，沒有明顯差異".format(rm, rw))
        }
        if (mobileDt >= 3600_000L) {
            val share = weakDt * 100 / mobileDt
            if (share >= 30) {
                level = maxOf(level, 1)
                lines.add("⚠ 用行動數據時有 $share% 的時間訊號偏弱，弱訊號會讓手機更耗電")
            }
        }
        val events = Store.eventFiles(c).count { it.lastModified() >= since }
        if (events >= 3) {
            level = maxOf(level, 1)
            lines.add("⚠ 最近 24 小時已觸發 $events 次異常證據")
        } else if (events > 0) lines.add("最近 24 小時觸發 $events 次異常證據")

        val totalH = offH + onH
        if (totalH >= 3 && lastCc > 0 && lastLevel in 5..100) {
            val cap = lastCc / 1000.0 / lastLevel * 100.0
            val avg = (offMah + onMah) / totalH
            if (avg > 0) {
                val runtime = cap / avg
                lines.add("照這 24 小時的用法，滿電約可用 %.0f 小時（亮屏約 %.1f 小時）".format(runtime, runtime * onH / totalH))
            }
        }
        val title = when (level) { 0 -> "✅ 耗電正常"; 1 -> "⚠️ 耗電偏高"; else -> "❌ 耗電異常" }
        return Result(level, title, lines)
    }
}
