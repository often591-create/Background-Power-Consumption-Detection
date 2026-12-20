package com.often591.batterywatch

import android.content.Context
import android.util.Base64
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 把報告上傳到私人 GitHub 資料庫，並讀回 Claude 寫的每日分析結論。 */
object Cloud {
    private const val OWNER = "often591-create"
    private const val REPO = "BatteryWatch-Data"
    private const val API = "https://api.github.com/repos/$OWNER/$REPO/contents/"

    fun token(c: Context) = Prefs.of(c).getString("token", "")?.trim() ?: ""
    fun setToken(c: Context, t: String) = Prefs.of(c).edit().putString("token", t.trim()).apply()
    fun status(c: Context) = Prefs.of(c).getString("cloudStatus", "尚未上傳") ?: "尚未上傳"
    fun verdict(c: Context) = Prefs.of(c).getString("cloudVerdict", "") ?: ""

    private fun setStatus(c: Context, s: String) =
        Prefs.of(c).edit().putString("cloudStatus", "${Store.timeStr(System.currentTimeMillis())} $s").apply()

    private fun open(c: Context, path: String, method: String): HttpURLConnection {
        val u = URL(API + path)
        val h = u.openConnection() as HttpURLConnection
        h.requestMethod = method
        h.connectTimeout = 15000
        h.readTimeout = 30000
        h.setRequestProperty("Authorization", "Bearer " + token(c))
        h.setRequestProperty("Accept", "application/vnd.github+json")
        h.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
        h.setRequestProperty("User-Agent", "BatteryWatch")
        return h
    }

    private fun existingSha(c: Context, path: String): String? {
        val h = open(c, path, "GET")
        return try {
            if (h.responseCode == 200) JSONObject(h.inputStream.bufferedReader().readText()).optString("sha") else null
        } finally { h.disconnect() }
    }

    /** 上傳今日報告。成功回傳 true。 */
    fun upload(c: Context): Boolean {
        if (token(c).isEmpty()) { setStatus(c, "未設定 token"); return false }
        return try {
            val day = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
            val path = "reports/$day.txt"
            val body = Report.build(c, events = 3, samples = 600).toByteArray(Charsets.UTF_8)
            val json = JSONObject()
                .put("message", "report $day")
                .put("content", Base64.encodeToString(body, Base64.NO_WRAP))
            existingSha(c, path)?.let { json.put("sha", it) }
            val h = open(c, path, "PUT")
            h.doOutput = true
            h.outputStream.use { it.write(json.toString().toByteArray()) }
            val code = h.responseCode
            h.disconnect()
            if (code in 200..201) {
                Prefs.of(c).edit().putLong("lastUpload", System.currentTimeMillis()).apply()
                setStatus(c, "上傳成功（$day）")
                true
            } else { setStatus(c, "上傳失敗 HTTP $code"); false }
        } catch (e: Throwable) {
            setStatus(c, "上傳失敗：${e.javaClass.simpleName}"); false
        }
    }

    /** 讀回 Claude 寫的最新分析結論。 */
    fun fetchVerdict(c: Context) {
        if (token(c).isEmpty()) return
        try {
            val h = open(c, "verdict/latest.txt", "GET")
            h.setRequestProperty("Accept", "application/vnd.github.raw+json")
            if (h.responseCode == 200) {
                val t = h.inputStream.bufferedReader().readText()
                Prefs.of(c).edit().putString("cloudVerdict", t).apply()
            }
            h.disconnect()
        } catch (e: Throwable) { }
    }
}
