package com.often591.batterywatch

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Store {
    const val HEADER = "ts,time,reason,level,chargeUAh,charging,screen,net,dataType,sigLevel,sigDbm," +
        "ivScreen,ivNet,dtMs,dmAh,rateMA"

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
    fun offMa(c: Context) = of(c).getFloat("offMa", 80f)
    fun onMa(c: Context) = of(c).getFloat("onMa", 900f)
    fun running(c: Context) = of(c).getBoolean("running", false)
    fun setRunning(c: Context, v: Boolean) = of(c).edit().putBoolean("running", v).apply()
}
