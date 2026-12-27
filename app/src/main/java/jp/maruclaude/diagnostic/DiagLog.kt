package jp.maruclaude.diagnostic

import android.content.Context
import android.util.Log
import java.io.File
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 時刻付きの永続ログ。アプリが閉じたり本体を開閉したりしても残るよう
 * filesDir/diag-log.txt に追記する。レポートにそのまま含める。
 *
 * v2.0: ファイルが無限に肥大化しないよう、100KBを超えたら直近400行だけで
 * 上書きローテーションする。読み出し (snapshot/recent) はメモリキャッシュ
 * から返し、メインスレッドでファイル全文を読まない。
 */
object DiagLog {
    private const val TAG = "MaruDiag"
    private const val MAX_LINES = 400
    private const val MAX_FILE_BYTES = 100 * 1024L

    /** 起動時にファイル末尾から読む最大バイト数 (直近400行分に十分な量)。 */
    private const val TAIL_READ_BYTES = 128 * 1024L

    private val fmt = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.JAPAN)
    private var file: File? = null
    private var loaded = false
    private var fileBytes = 0L
    private val memory = mutableListOf<String>()

    @Synchronized
    fun init(context: Context) {
        if (file == null) {
            file = File(context.applicationContext.filesDir, "diag-log.txt")
        }
        if (!loaded) {
            loaded = true
            loadTail()
        }
    }

    /** ファイル末尾だけ読んでメモリへ載せる。大きすぎればその場で切り詰める。 */
    private fun loadTail() {
        val f = file ?: return
        try {
            if (!f.exists()) {
                fileBytes = 0L
                return
            }
            val length = f.length()
            val lines = readTailLines(f, length).takeLast(MAX_LINES)
            // init前にメモリへ入っていた行 (通常はない) は後ろに残す
            val pending = memory.toList()
            memory.clear()
            memory.addAll(lines)
            memory.addAll(pending)
            while (memory.size > MAX_LINES) memory.removeAt(0)
            if (length > MAX_FILE_BYTES) {
                rotateLocked()
            } else {
                fileBytes = length
            }
        } catch (_: Throwable) {
            // ログ読み込み失敗で診断自体を止めない
        }
    }

    private fun readTailLines(f: File, length: Long): List<String> {
        if (length <= TAIL_READ_BYTES) {
            return f.readLines()
        }
        RandomAccessFile(f, "r").use { raf ->
            val start = length - TAIL_READ_BYTES
            raf.seek(start)
            val buf = ByteArray(TAIL_READ_BYTES.toInt())
            raf.readFully(buf)
            val text = String(buf, Charsets.UTF_8)
            // 先頭の途切れた行は捨てる
            return text.substringAfter('\n', "").lines().filter { it.isNotEmpty() }
        }
    }

    /** メモリの直近400行だけでファイルを上書きする。 */
    private fun rotateLocked() {
        val f = file ?: return
        try {
            val text = memory.joinToString("\n", postfix = "\n")
            f.writeText(text)
            fileBytes = text.toByteArray(Charsets.UTF_8).size.toLong()
        } catch (_: Throwable) {
            // ローテーション失敗で診断自体を止めない
        }
    }

    @Synchronized
    fun add(message: String) {
        val line = "[${fmt.format(Date())}] $message"
        Log.i(TAG, message)
        memory.add(line)
        if (memory.size > MAX_LINES) memory.removeAt(0)
        try {
            val f = file ?: return
            val bytes = (line + "\n").toByteArray(Charsets.UTF_8)
            f.appendBytes(bytes)
            fileBytes += bytes.size
            if (fileBytes > MAX_FILE_BYTES) rotateLocked()
        } catch (_: Throwable) {
            // ログ書き込み失敗で診断自体を止めない
        }
    }

    @Synchronized
    fun snapshot(): String =
        if (memory.isEmpty()) "(まだ記録なし)" else memory.joinToString("\n")

    /** 直近n行だけ。レポート冒頭や「ログだけコピー」用。 */
    @Synchronized
    fun recent(n: Int): String {
        val use = memory.takeLast(n)
        return if (use.isEmpty()) "(まだ記録なし)" else use.joinToString("\n")
    }

    @Synchronized
    fun clear() {
        memory.clear()
        try {
            file?.writeText("")
            fileBytes = 0L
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
