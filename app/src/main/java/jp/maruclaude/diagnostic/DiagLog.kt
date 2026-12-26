package jp.maruclaude.diagnostic

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 時刻付きの永続ログ。アプリが閉じたり本体を開閉したりしても残るよう
 * filesDir/diag-log.txt に追記する。レポートにそのまま含める。
 */
object DiagLog {
    private const val TAG = "MaruDiag"
    private const val MAX_LINES = 400
    private val fmt = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.JAPAN)
    private var file: File? = null
    private val memory = mutableListOf<String>()

    @Synchronized
    fun init(context: Context) {
        if (file == null) {
            file = File(context.applicationContext.filesDir, "diag-log.txt")
        }
    }

    @Synchronized
    fun add(message: String) {
        val line = "[${fmt.format(Date())}] $message"
        Log.i(TAG, message)
        memory.add(line)
        if (memory.size > MAX_LINES) memory.removeAt(0)
        try {
            file?.appendText(line + "\n")
        } catch (_: Throwable) {
            // ログ書き込み失敗で診断自体を止めない
        }
    }

    @Synchronized
    fun snapshot(): String {
        val lines = try {
            file?.takeIf { it.exists() }?.readLines()?.takeLast(MAX_LINES)
        } catch (_: Throwable) {
            null
        }
        val use = if (!lines.isNullOrEmpty()) lines else memory
        return if (use.isEmpty()) "(まだ記録なし)" else use.joinToString("\n")
    }

    /** 直近n行だけ。レポート冒頭や「ログだけコピー」用。 */
    @Synchronized
    fun recent(n: Int): String {
        val lines = try {
            file?.takeIf { it.exists() }?.readLines()?.takeLast(n)
        } catch (_: Throwable) {
            null
        }
        val use = if (!lines.isNullOrEmpty()) lines else memory.takeLast(n)
        return if (use.isEmpty()) "(まだ記録なし)" else use.joinToString("\n")
    }

    @Synchronized
    fun clear() {
        memory.clear()
        try {
            file?.writeText("")
        } catch (_: Throwable) {
        }
        add("ログをクリアした")
    }
}

/** 旧コード互換の別名。 */
object LaunchLog {
    fun add(message: String) = DiagLog.add(message)
    fun snapshot(): String = DiagLog.snapshot()
}
