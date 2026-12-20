package com.often591.batterywatch

import android.content.Context

/** 本機分析：把最近 24 小時和你自己前幾天的耗電比較（不需要網路、不需要帳號）。 */
object Analyzer {
    class Result(val level: Int, val title: String, val lines: List<String>) {
        fun text(): String = title + "\n" + lines.joinToString("\n")
    }

    // 耗電沒有統一標準，會隨訊號、亮度、App、使用習慣變化。
    // 所以主要和「你自己前幾天的平均」比；基準還沒累積夠之前，只對極端值提醒。
    private const val OFF_EXTREME = 100.0   // 熄屏超過這個值才在沒有基準時提醒
    private const val ON_EXTREME = 1200.0
    private const val REL_WARN = 1.3
    private const val REL_BAD = 1.6
    private const val DAY_MS = 24 * 3600_000L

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
        val now = System.currentTimeMillis()
        val offDtK = LongArray(8); val offMahK = DoubleArray(8)
        val onDtK = LongArray(8); val onMahK = DoubleArray(8)
        f.readLines().drop(1).forEach { l ->
            val p = l.split(",")
            if (p.size < 16) return@forEach
            val ts = p[0].toLongOrNull() ?: return@forEach
            if (p[11].isNotEmpty()) {
                val k = ((now - ts) / DAY_MS).toInt()
                val d0 = p[13].toLongOrNull()
                val m0 = p[14].toDoubleOrNull()
                if (k in 0..7 && d0 != null && m0 != null) {
                    if (p[11] == "off") { offDtK[k] += d0; offMahK[k] += m0 } else { onDtK[k] += d0; onMahK[k] += m0 }
                }
            }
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

        // 個人基準：前幾天（每天至少 2 小時資料）的中位數
        fun baseline(dtK: LongArray, mahK: DoubleArray, minH: Double): Pair<Double, Int> {
            val rates = (1..7).filter { dtK[it] / 3600000.0 >= minH }
                .map { mahK[it] / (dtK[it] / 3600000.0) }.sorted()
            if (rates.isEmpty()) return Pair(0.0, 0)
            val med = if (rates.size % 2 == 1) rates[rates.size / 2] else (rates[rates.size / 2 - 1] + rates[rates.size / 2]) / 2
            return Pair(med, rates.size)
        }
        fun judge(name: String, r: Double, h: Double, base: Pair<Double, Int>, extreme: Double): Int {
            val (b0, n) = base
            val lv: Int
            if (n >= 2) {
                lv = if (r <= b0 * REL_WARN) 0 else if (r <= b0 * REL_BAD) 1 else 2
                lines.add("%s：平均 %.0f mA（%.1f 小時），你前 %d 天的常態約 %.0f mA %s".format(
                    name, r, h, n, b0, when (lv) { 0 -> "✓ 在常態內"; 1 -> "⚠ 比常態高"; else -> "❌ 明顯高於常態" }))
            } else {
                lv = if (r > extreme) 2 else 0
                lines.add("%s：平均 %.0f mA（%.1f 小時）。還在累積你自己的基準（需要 2 天以上），先看數字%s".format(
                    name, r, h, if (lv == 2) "，這個數值已經很高" else ""))
            }
            return lv
        }
        if (offH >= 1.0) {
            level = maxOf(level, judge("熄屏待機", offMah / offH, offH, baseline(offDtK, offMahK, 2.0), OFF_EXTREME))
        } else lines.add("熄屏資料只有 %.1f 小時，暫不判斷待機耗電".format(offH))
        if (onH >= 0.5) {
            level = maxOf(level, judge("亮屏使用", onMah / onH, onH, baseline(onDtK, onMahK, 1.0), ON_EXTREME))
        } else lines.add("亮屏資料只有 %.1f 小時，暫不判斷亮屏耗電".format(onH))

        // 行動數據 vs WiFi（熄屏）
        val offMobH = hours { it == "off|mobile" }
        val offWifiH = hours { it == "off|wifi" }
        if (offMobH >= 1.0 && offWifiH >= 1.0) {
            val rm = sumMah { it == "off|mobile" } / offMobH
            val rw = sumMah { it == "off|wifi" } / offWifiH
            if (rm > rw * 1.5 && rm - rw > 10) {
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
