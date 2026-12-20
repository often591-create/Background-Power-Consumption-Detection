package com.often591.batterywatch

import android.content.pm.PackageManager
import rikka.shizuku.Shizuku
import java.util.concurrent.TimeUnit

object ShizukuUtil {
    fun available(): Boolean = try { Shizuku.pingBinder() } catch (e: Throwable) { false }

    fun granted(): Boolean = try {
        available() && !Shizuku.isPreV11() &&
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (e: Throwable) { false }

    /** 用 Shizuku 的 shell 身分執行指令，stderr 合併進輸出。 */
    fun run(cmd: String, timeoutSec: Long = 25): String {
        if (!granted()) return "(Shizuku 未授權，無法執行)"
        return try {
            val m = Shizuku::class.java.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java, Array<String>::class.java, String::class.java
            )
            m.isAccessible = true
            val p = m.invoke(null, arrayOf("sh", "-c", "$cmd 2>&1"), null, null) as Process
            val out = p.inputStream.bufferedReader().readText()
            p.waitFor(timeoutSec, TimeUnit.SECONDS)
            out
        } catch (e: Throwable) {
            "(執行失敗: ${e.javaClass.simpleName}: ${e.message})"
        }
    }
}
