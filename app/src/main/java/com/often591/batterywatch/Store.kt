package com.often591.batterywatch

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Store {
    const val HEADER = "ts,time,reason,level,chargeUAh,charging,screen,net,dataType,sigLevel,sigDbm," +
        "ivScreen,ivNet,dtMs,dmAh,rateMA,bright,autoBright"

    fun dir(c: Context): File = (c.getExternalFilesDir(null) ?: c.filesDir).also { it.mkdirs() }
    fun samples(c: Context) = File(dir(c), "samples.csv")
    fun eventsDir(c: Context) = File(dir(c), "events").also { it.mkdirs() }

    private val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
    fun timeStr(ts: Long): String = fmt.format(Date(ts))
    fun fileTime(ts: Long): String = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(ts))

    @Synchronized
    fun appendSample(c: Context, line: String) {
        val f = samples(c)
        if (!f.exists() || f.length() == 0L) f.writeText(HEADER + "\n")
        else {
            val all = f.readLines()
            if (all.isNotEmpty() && all[0] != HEADER && all[0].startsWith("ts,")) f.writeText(HEADER + "\n" + all.drop(1).joinToString("\n") + "\n")
        }
        f.appendText(line + "\n")
        // 簡單限制大小：超過約 3MB 就只留後半
        if (f.length() > 3_000_000) {
            val lines = f.readLines()
            f.writeText(HEADER + "\n" + lines.drop(lines.size / 2).joinToString("\n") + "\n")
        }
    }

    fun tailSamples(c: Context, n: Int): List<String> {
        val f = samples(c)
        if (!f.exists()) return emptyList()
        return f.readLines().takeLast(n)
    }

    fun eventFiles(c: Context): List<File> =
        eventsDir(c).listFiles()?.sortedBy { it.name } ?: emptyList()

    fun clearAll(c: Context) {
        samples(c).delete()
        eventsDir(c).listFiles()?.forEach { it.delete() }
        Prefs.of(c).edit().remove("lastTs").apply()
    }
}

object Prefs {
    fun of(c: Context) = c.getSharedPreferences("bw", Context.MODE_PRIVATE)
    // 自動門檻：用自己手機的歷史中位數 ×1.8；資料不足時用保守預設值
    fun offMa(c: Context) = autoLimit(c, "off", 80f, 50f)
    fun onMa(c: Context) = autoLimit(c, "on", 900f, 600f)

    private fun autoLimit(c: Context, state: String, default: Float, floor: Float): Float {
        return try {
            val rates = Store.tailSamples(c, 1500).mapNotNull { l ->
                val p = l.split(",")
                if (p.size < 16 || p[11] != state) return@mapNotNull null
                val dt = p[13].toLongOrNull() ?: return@mapNotNull null
                if (dt < 5 * 60_000L) return@mapNotNull null
                p[15].toFloatOrNull()
            }.sorted()
            if (rates.size < 10) default else maxOf(floor, rates[rates.size / 2] * 1.8f)
        } catch (e: Throwable) { default }
    }
    fun running(c: Context) = of(c).getBoolean("running", false)
    fun setRunning(c: Context, v: Boolean) = of(c).edit().putBoolean("running", v).apply()
}
