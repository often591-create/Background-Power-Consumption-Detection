package com.often591.batterywatch

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import rikka.shizuku.Shizuku
import java.io.File

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var summary: TextView
    private lateinit var verdict: TextView
    private lateinit var cloudView: TextView
    private lateinit var tokenEdit: EditText
    private lateinit var offEdit: EditText
    private lateinit var onEdit: EditText

    private val permListener = Shizuku.OnRequestPermissionResultListener { _, _ -> runOnUiThread { refresh() } }
    private val binderListener = Shizuku.OnBinderReceivedListener { runOnUiThread { refresh() } }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun btn(text: String, onClick: () -> Unit) = Button(this).apply {
        this.text = text
        setOnClickListener { onClick() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(24))
        }
        status = TextView(this).apply { textSize = 15f }
        summary = TextView(this).apply { textSize = 13f; setPadding(0, dp(8), 0, dp(8)) }
        verdict = TextView(this).apply { textSize = 16f; setPadding(0, 0, 0, dp(10)); text = "分析中…" }
        root.addView(verdict)
        root.addView(status)
        root.addView(btn("① 授權 Shizuku") {
            if (!ShizukuUtil.available()) toast("請先啟動 Shizuku App")
            else if (!ShizukuUtil.granted()) Shizuku.requestPermission(1)
            else toast("已授權")
        })
        root.addView(btn("② 允許通知與電話狀態（讀訊號用）") {
            val perms = mutableListOf(Manifest.permission.READ_PHONE_STATE)
            if (Build.VERSION.SDK_INT >= 33) perms.add(Manifest.permission.POST_NOTIFICATIONS)
            requestPermissions(perms.toTypedArray(), 2)
        })
        root.addView(btn("③ 不限制電池（避免被系統殺掉）") {
            try {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                    .setData(Uri.parse("package:$packageName")))
            } catch (e: Throwable) { toast("請到系統設定手動設為不限制") }
        })
        root.addView(btn("開始 / 停止背景記錄") {
            if (Prefs.running(this)) WatchService.stop(this) else WatchService.start(this)
            refresh()
        })

        root.addView(TextView(this).apply { text = "\n自動存證據的門檻（只影響要不要存證據，不影響上面的結論）"; textSize = 14f })
        offEdit = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER; hint = "熄屏 mA"
            setText(Prefs.offMa(this@MainActivity).toInt().toString())
        }
        onEdit = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER; hint = "亮屏 mA"
            setText(Prefs.onMa(this@MainActivity).toInt().toString())
        }
        root.addView(TextView(this).apply { text = "熄屏平均電流 mA（預設 80，約每小時 1.3%）" })
        root.addView(offEdit)
        root.addView(TextView(this).apply { text = "亮屏平均電流 mA（預設 900）" })
        root.addView(onEdit)
        root.addView(btn("儲存門檻") {
            Prefs.of(this).edit()
                .putFloat("offMa", offEdit.text.toString().toFloatOrNull() ?: 80f)
                .putFloat("onMa", onEdit.text.toString().toFloatOrNull() ?: 900f).apply()
            toast("已儲存")
        })

        root.addView(TextView(this).apply { text = "\nClaude 每日分析（每晚充電時自動上傳）"; textSize = 14f })
        cloudView = TextView(this).apply { textSize = 13f; setPadding(0, dp(4), 0, dp(4)) }
        root.addView(cloudView)
        tokenEdit = EditText(this).apply {
            hint = "貼上 GitHub token（只需貼一次）"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setText(Cloud.token(this@MainActivity))
        }
        root.addView(tokenEdit)
        root.addView(btn("儲存 token 並立即上傳、讀取分析") {
            Cloud.setToken(this, tokenEdit.text.toString())
            Thread {
                Cloud.upload(applicationContext)
                Cloud.fetchVerdict(applicationContext)
                runOnUiThread { refresh() }
            }.start()
            toast("處理中…")
        })

        root.addView(TextView(this).apply { text = "\n最近 24 小時平均耗電"; textSize = 14f })
        root.addView(summary)
        root.addView(btn("重新整理") { refresh() })
        root.addView(btn("匯出報告並分享") { share() })
        root.addView(btn("立即抓一次證據（測試）") {
            Thread {
                Sampler.sample(applicationContext, "manual")
                Prefs.of(this).edit().putLong("lastEvent", 0).apply()
                Sampler.sample(applicationContext, "manual")
                runOnUiThread { refresh(); toast("已記錄") }
            }.start()
        })
        root.addView(btn("清除所有資料") {
            Store.clearAll(this); refresh(); toast("已清除")
        })
        setContentView(ScrollView(this).apply { addView(root) })
    }

    override fun onStart() {
        super.onStart()
        try {
            Shizuku.addRequestPermissionResultListener(permListener)
            Shizuku.addBinderReceivedListenerSticky(binderListener)
        } catch (e: Throwable) { }
    }

    override fun onStop() {
        try {
            Shizuku.removeRequestPermissionResultListener(permListener)
            Shizuku.removeBinderReceivedListener(binderListener)
        } catch (e: Throwable) { }
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun showCloud() {
        val v = Cloud.verdict(this)
        cloudView.text = "上傳狀態：${Cloud.status(this)}\n" +
            if (v.isEmpty()) "Claude 的分析：還沒有（上傳後的隔天早上會出現）" else "Claude 的分析：\n$v"
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun refresh() {
        val shz = when {
            !ShizukuUtil.available() -> "未啟動（請開 Shizuku）"
            !ShizukuUtil.granted() -> "已啟動，尚未授權"
            else -> "已授權 ✓"
        }
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        val ign = if (pm.isIgnoringBatteryOptimizations(packageName)) "是 ✓" else "否（請按③）"
        val events = Store.eventFiles(this).size
        status.text = "背景記錄：${if (Prefs.running(this)) "執行中 ✓" else "已停止"}\n" +
            "Shizuku：$shz\n不限制電池：$ign\n已存異常證據：$events 份"
        Thread {
            val s = buildSummary()
            val r = Analyzer.analyze(this)
            runOnUiThread { summary.text = s; verdict.text = r.text(); showCloud() }
        }.start()
        Thread {
            Cloud.fetchVerdict(applicationContext)
            runOnUiThread { showCloud() }
        }.start()
    }

    /** 依「亮/熄屏 × 網路」統計最近 24 小時的平均電流。 */
    private fun buildSummary(): String {
        val f = Store.samples(this)
        if (!f.exists()) return "還沒有資料"
        val since = System.currentTimeMillis() - 24 * 3600_000L
        val dtSum = HashMap<String, Long>()
        val mahSum = HashMap<String, Double>()
        f.readLines().drop(1).forEach { l ->
            val p = l.split(",")
            if (p.size < 16) return@forEach
            val ts = p[0].toLongOrNull() ?: return@forEach
            if (ts < since || p[11].isEmpty()) return@forEach
            val dt = p[13].toLongOrNull() ?: return@forEach
            val mah = p[14].toDoubleOrNull() ?: return@forEach
            val key = (if (p[11] == "on") "亮屏" else "熄屏") + " / " + when (p[12]) {
                "wifi" -> "WiFi"; "mobile" -> "行動數據"; "none" -> "無網路"; else -> p[12]
            }
            dtSum[key] = (dtSum[key] ?: 0L) + dt
            mahSum[key] = (mahSum[key] ?: 0.0) + mah
        }
        if (dtSum.isEmpty()) return "資料還不夠（需要至少兩筆、非充電的區間）"
        return dtSum.keys.sorted().joinToString("\n") { k ->
            val h = dtSum[k]!! / 3600000.0
            val mah = mahSum[k]!!
            "$k：%.1f 小時，共 %.0f mAh，平均 %.0f mA".format(h, mah, if (h > 0) mah / h else 0.0)
        }
    }

    private fun share() {
        val out = File(Store.dir(this), "report.txt")
        out.writeText(Report.build(this, events = 8, samples = 400))
        val uri = FileProvider.getUriForFile(this, "$packageName.files", out)
        startActivity(Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "分享報告"
        ))
    }
}
