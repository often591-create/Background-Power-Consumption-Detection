package com.often591.batterywatch

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.telephony.TelephonyManager
import java.io.File

/** 取一筆樣本，和上一筆比較算出這段時間的耗電率，異常時用 Shizuku 抓證據。 */
object Sampler {
    private const val MIN_DT_MS = 5 * 60_000L
    private const val EVENT_COOLDOWN_MS = 60 * 60_000L
    private const val FORCE_SNAPSHOT_MS = 12 * 3600_000L

    @Synchronized
    fun sample(c: Context, reason: String) {
        val now = System.currentTimeMillis()
        val p = Prefs.of(c)
        val bm = c.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val level = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val cc = bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER) // µAh
        val charging = bm.isCharging
        var screen = (c.getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive
        if (reason == "android.intent.action.SCREEN_ON") screen = true
        if (reason == "android.intent.action.SCREEN_OFF") screen = false

        val net = netType(c)
        val tm = c.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
        val dataType = try { netName(tm.dataNetworkType) } catch (e: Throwable) { "?" }
        var sigLevel = -1
        var sigDbm = 0
        try {
            val ss = tm.signalStrength
            if (ss != null) {
                sigLevel = ss.level
                sigDbm = ss.cellSignalStrengths.firstOrNull()?.dbm ?: 0
            }
        } catch (e: Throwable) { }

        // 與上一筆比較
        val prevTs = p.getLong("lastTs", 0L)
        var ivScreen = ""
        var ivNet = ""
        var dt = 0L
        var dmAh = 0.0
        var rate = 0.0
        var valid = false
        if (prevTs > 0) {
            val prevCc = p.getLong("lastCc", 0L)
            val prevCharging = p.getBoolean("lastCharging", false)
            val prevScreen = p.getBoolean("lastScreen", false)
            val prevNet = p.getString("lastNet", "?") ?: "?"
            dt = now - prevTs
            dmAh = (prevCc - cc) / 1000.0
            if (!prevCharging && !charging && dt > 0 && dmAh >= 0 && dmAh < 3000) {
                valid = true
                ivScreen = if (prevScreen) "on" else "off"
                ivNet = prevNet
                rate = dmAh / (dt / 3600000.0)
            }
        }

        val line = listOf(
            now, Store.timeStr(now), reason.substringAfterLast('.'), level, cc, charging, screen,
            net, dataType, sigLevel, sigDbm,
            ivScreen, ivNet, if (valid) dt else 0, if (valid) "%.1f".format(dmAh) else "",
            if (valid) "%.0f".format(rate) else "",
            bright(c)
        ).joinToString(",")
        Store.appendSample(c, line)

        // 異常判斷
        var anomaly: String? = null
        if (valid && dt >= MIN_DT_MS) {
            val limit = if (ivScreen == "off") Prefs.offMa(c) else Prefs.onMa(c)
            if (rate > limit) {
                anomaly = "區間${if (ivScreen == "off") "熄屏" else "亮屏"}平均 ${"%.0f".format(rate)} mA，" +
                    "超過門檻 ${"%.0f".format(limit)} mA（${dt / 60000} 分鐘耗 ${"%.1f".format(dmAh)} mAh，網路 $ivNet）"
            }
        }
        val lastEvent = p.getLong("lastEvent", 0L)
        val force = !charging && now - lastEvent > FORCE_SNAPSHOT_MS
        if ((anomaly != null && now - lastEvent > EVENT_COOLDOWN_MS) || force) {
            p.edit().putLong("lastEvent", now).apply()
            capture(c, now, anomaly ?: "定期快照（每 12 小時）", level, net, dataType, sigLevel, sigDbm)
        }

        p.edit()
            .putLong("lastTs", now).putLong("lastCc", cc)
            .putBoolean("lastCharging", charging).putBoolean("lastScreen", screen)
            .putString("lastNet", net).apply()
    }

    /** 螢幕亮度原始值,與是否自動亮度（不需權限）。 */
    private fun bright(c: Context): String = try {
        val cr = c.contentResolver
        val b = android.provider.Settings.System.getInt(cr, android.provider.Settings.System.SCREEN_BRIGHTNESS, -1)
        val a = android.provider.Settings.System.getInt(cr, android.provider.Settings.System.SCREEN_BRIGHTNESS_MODE, 0)
        "$b,$a"
    } catch (e: Throwable) { "-1,0" }

    fun measureStart(c: Context) {
        sample(c, "measure_start")
        Prefs.of(c).edit().putLong("mStart", System.currentTimeMillis()).apply()
    }

    fun measuring(c: Context) = Prefs.of(c).getLong("mStart", 0L) > 0L

    /** 結束手動量測：回傳這段期間的耗電結果文字，並存進紀錄（會一起上傳）。 */
    fun measureEnd(c: Context): String {
        val p = Prefs.of(c)
        val start = p.getLong("mStart", 0L)
        if (start <= 0L) return "還沒開始量測"
        sample(c, "measure_end")
        val end = System.currentTimeMillis()
        p.edit().putLong("mStart", 0L).apply()
        val dt = HashMap<String, Long>(); val mah = HashMap<String, Double>()
        var totDt = 0L; var totMah = 0.0
        Store.tailSamples(c, 3000).forEach { l ->
            val f = l.split(",")
            if (f.size < 16) return@forEach
            val ts = f[0].toLongOrNull() ?: return@forEach
            if (ts <= start || ts > end) return@forEach
            val d = f[13].toLongOrNull() ?: return@forEach
            val m = f[14].toDoubleOrNull() ?: return@forEach
            if (d <= 0) return@forEach
            val k = (if (f[11] == "on") "亮屏" else "熄屏") + " " + f[12]
            dt[k] = (dt[k] ?: 0L) + d; mah[k] = (mah[k] ?: 0.0) + m
            totDt += d; totMah += m
        }
        val sb = StringBuilder()
        sb.append("量測 ${Store.timeStr(start)} → ${Store.timeStr(end)}（共 ${(end - start) / 60000} 分鐘）\n")
        if (totDt < 60_000L) {
            sb.append("有效資料太少（可能中途有充電）")
        } else {
            sb.append("合計 ${"%.1f".format(totMah)} mAh，平均 ${"%.0f".format(totMah / (totDt / 3600000.0))} mA\n")
            dt.keys.sorted().forEach { k ->
                val h = dt[k]!! / 3600000.0
                sb.append("・$k：${dt[k]!! / 60000} 分，${"%.0f".format(mah[k]!! / h)} mA\n")
            }
        }
        capture(c, end, "手動量測結束", 0, netType(c), "?", -1, 0)
        val old = p.getString("measures", "") ?: ""
        p.edit().putString("measures", (listOf(sb.toString().trim()) + old.split("\n---\n").filter { it.isNotBlank() }).take(15).joinToString("\n---\n")).apply()
        return sb.toString().trim()
    }

    fun capture(
        c: Context, ts: Long, why: String, level: Int, net: String, dataType: String, sigLevel: Int, sigDbm: Int
    ) {
        val sb = StringBuilder()
        sb.append("時間: ${Store.timeStr(ts)}\n原因: $why\n電量: $level%  網路: $net/$dataType  訊號: $sigLevel ($sigDbm dBm)\n")
        sb.append("機型: ${Build.MODEL}  版本: ${Build.DISPLAY}  Android ${Build.VERSION.RELEASE}\n\n")
        sb.append("== 最近樣本 ==\n").append(Store.tailSamples(c, 12).joinToString("\n")).append("\n\n")
        if (ShizukuUtil.granted()) {
            sb.append("== 過去 24 小時各 App 前景時間 ==\n").append(UsageInfo.top(c)).append("\n\n")
            sb.append("== batterystats ==\n")
            sb.append(ShizukuUtil.run(
                "dumpsys batterystats | grep -iE \"Estimated power use|Uid u0a|Wake lock|Kernel Wake|Screen on|Time on battery|Discharge|Mobile radio|signal\" | head -700"
            )).append("\n\n")
            sb.append("== 目前持有的 wakelock ==\n")
            sb.append(ShizukuUtil.run("dumpsys power | grep -iE \"WAKE_LOCK|Wake Locks\" | head -40")).append("\n\n")
            sb.append("== 目前 CPU 佔用前 15 ==\n")
            sb.append(ShizukuUtil.run("top -b -n 1 -m 15")).append("\n\n")
            sb.append("== 電話/訊號狀態 ==\n")
            sb.append(ShizukuUtil.run("dumpsys telephony.registry | grep -iE \"mSignalStrength|mServiceState|mDataConnectionState|mCellInfo\" | head -30")).append("\n")
        } else {
            sb.append("(Shizuku 未授權，只有基本樣本資料)\n")
        }
        File(Store.eventsDir(c), "event_${Store.fileTime(ts)}.txt").writeText(sb.toString())
        // 只保留最近 40 份
        Store.eventFiles(c).dropLast(40).forEach { it.delete() }
    }

    fun netType(c: Context): String {
        return try {
            val cm = c.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val caps = cm.getNetworkCapabilities(cm.activeNetwork)
            when {
                caps == null -> "none"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "mobile"
                else -> "other"
            }
        } catch (e: Throwable) { "?" }
    }

    private fun netName(t: Int): String = when (t) {
        TelephonyManager.NETWORK_TYPE_NR -> "5G"
        TelephonyManager.NETWORK_TYPE_LTE -> "4G"
        TelephonyManager.NETWORK_TYPE_UNKNOWN -> "-"
        else -> "t$t"
    }
}
