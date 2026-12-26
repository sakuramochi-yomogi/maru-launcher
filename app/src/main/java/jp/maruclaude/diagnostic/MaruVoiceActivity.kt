package jp.maruclaude.diagnostic

import android.Manifest
import android.app.Activity
import android.app.ActivityOptions
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.Locale

/**
 * v6/v7 音声入力画面。displayId=2 (466x466の円) で動く前提。
 * - 大きな小型Jollyをタップで音声認識開始 (SpeechRecognizer, ja-JP, 部分結果表示)。
 *   もう一度タップで停止。SpeechRecognizerが使えない場合は
 *   RecognizerIntent (端末の音声入力画面) へフォールバック。
 * - 結果は丸画面に大きく表示。「Museへ」でクリップボードへコピーして
 *   Museアプリを丸画面へ起動 (貼り付けは手動)。「読み上げ」はTTS (ja)。
 * - 認識テキスト・音声はこのアプリからは外部送信しない。
 *   音声認識そのものは端末の音声認識サービス任せ。
 * - ログには認識テキスト全文を残さない (文字数だけ)。
 */
class MaruVoiceActivity : Activity() {

    private enum class State { IDLE, LISTENING, RESULT, ERROR }

    private var scale = 1f
    private var state = State.IDLE
    private var resultText = ""

    private lateinit var ring: FrameLayout
    private lateinit var status: TextView
    private lateinit var resultView: TextView
    private lateinit var resultScroll: ScrollView
    private lateinit var buttonsRow: LinearLayout
    private lateinit var shareRow: LinearLayout
    private lateinit var permissionButton: Button

    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    private val handler = Handler(Looper.getMainLooper())
    private var pulseOn = false
    private val pulse = object : Runnable {
        override fun run() {
            if (state != State.LISTENING) return
            pulseOn = !pulseOn
            val s = if (pulseOn) 1.06f else 1.0f
            ring.animate().scaleX(s).scaleY(s).setDuration(420).start()
            setRingColor(if (pulseOn) Color.rgb(255, 183, 77) else Color.rgb(129, 199, 132))
            handler.postDelayed(this, 450)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DiagLog.init(this)
        val source = intent.getStringExtra(EXTRA_SOURCE) ?: "不明"
        DiagLog.add(
            "MaruVoice onCreate: 経由=$source 実際displayId=${display?.displayId} " +
                "window=${resources.displayMetrics.widthPixels}x${resources.displayMetrics.heightPixels} " +
                "マイク許可=${hasMicPermission()} " +
                "SpeechRecognizer利用可=${SpeechRecognizer.isRecognitionAvailable(this)}"
        )
        val m = resources.displayMetrics
        scale = minOf(m.widthPixels, m.heightPixels) / 466f
        buildUi()
        updateUi()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        DiagLog.add("MaruVoice onNewIntent 経由=${intent.getStringExtra(EXTRA_SOURCE)}")
    }

    override fun onResume() {
        super.onResume()
        DiagLog.add("MaruVoice onResume displayId=${display?.displayId} state=$state")
        if (AppCatalog.autoBubble(this)) {
            RoundBubble.show(this, "音声画面表示時")
        }
        updateUi()
    }

    override fun onPause() {
        if (state == State.LISTENING) stopListening("画面が離れた")
        handler.removeCallbacks(pulse)
        super.onPause()
    }

    override fun onDestroy() {
        handler.removeCallbacks(pulse)
        try {
            recognizer?.destroy()
        } catch (_: Throwable) {
        }
        recognizer = null
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Throwable) {
        }
        tts = null
        super.onDestroy()
    }

    // ---------- UI ----------

    private fun buildUi() {
        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.rgb(16, 42, 38))
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(px(36), px(30), px(36), px(24))
        }

        // Jolly + 波紋リング。タップで聞き取り開始/停止
        ring = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(40, 255, 255, 255))
                setStroke(px(5), Color.rgb(129, 199, 132))
            }
            isClickable = true
            contentDescription = "Jolly。タップで話す"
            setOnClickListener { onJollyTap() }
        }
        ring.addView(
            ImageView(this).apply {
                setImageResource(R.drawable.maru_jolly_chibi)
                scaleType = ImageView.ScaleType.CENTER_CROP
            },
            FrameLayout.LayoutParams(px(150), px(150), Gravity.CENTER)
        )
        column.addView(ring, LinearLayout.LayoutParams(px(186), px(186)))

        status = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = px(34) / resources.displayMetrics.scaledDensity
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(0, px(10), 0, px(4))
        }
        column.addView(status)

        resultView = TextView(this).apply {
            setTextColor(Color.rgb(224, 242, 233))
            textSize = px(32) / resources.displayMetrics.scaledDensity
            gravity = Gravity.CENTER
        }
        resultScroll = ScrollView(this).apply {
            isFillViewport = false
            addView(resultView)
        }
        column.addView(
            resultScroll,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, px(96)
            )
        )

        permissionButton = Button(this).apply {
            text = "マイクを許可する"
            textSize = px(28) / resources.displayMetrics.scaledDensity
            setOnClickListener { requestMicPermission() }
        }
        column.addView(permissionButton)

        buttonsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        buttonsRow.addView(roundButton("Museへ") { sendToClaude() })
        buttonsRow.addView(roundButton("読み上げ") { speakResult() })
        buttonsRow.addView(roundButton("もう一度") { startListening() })
        column.addView(buttonsRow)

        // v7: 手動貼り付けを減らす受け渡し (共有インテント)
        shareRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        shareRow.addView(smallButton("共有で送る") { shareToClaude() })
        shareRow.addView(smallButton("共有先を選ぶ") { shareChooser() })
        column.addView(shareRow)

        column.addView(TextView(this).apply {
            text = "文字はコピーされるよ。好きなアプリに貼り付けてね"
            setTextColor(Color.rgb(150, 190, 178))
            textSize = px(20) / resources.displayMetrics.scaledDensity
            gravity = Gravity.CENTER
            setPadding(0, px(6), 0, 0)
        })

        root.addView(
            column,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        setContentView(root)
    }

    private fun roundButton(label: String, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            textSize = px(27) / resources.displayMetrics.scaledDensity
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(px(4), 0, px(4), 0) }
        }

    private fun smallButton(label: String, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            textSize = px(23) / resources.displayMetrics.scaledDensity
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(px(4), 0, px(4), 0) }
        }

    private fun setRingColor(color: Int) {
        (ring.background as? GradientDrawable)?.setStroke(px(5), color)
    }

    private fun updateUi() {
        if (!::status.isInitialized) return
        val mic = hasMicPermission()
        permissionButton.visibility =
            if (mic) android.view.View.GONE else android.view.View.VISIBLE
        val showActions = state == State.RESULT && resultText.isNotEmpty()
        buttonsRow.visibility =
            if (showActions) android.view.View.VISIBLE else android.view.View.GONE
        shareRow.visibility =
            if (showActions) android.view.View.VISIBLE else android.view.View.GONE
        when (state) {
            State.IDLE -> {
                status.text = if (mic) "タップして話してね" else "マイクの許可が要るよ"
                if (resultText.isEmpty()) resultView.text = ""
                setRingColor(Color.rgb(129, 199, 132))
            }
            State.LISTENING -> {
                status.text = "聞いてるよ… (タップで停止)"
                setRingColor(Color.rgb(255, 183, 77))
            }
            State.RESULT -> {
                status.text = "聞き取れたよ"
                resultView.text = resultText
                setRingColor(Color.rgb(129, 199, 132))
            }
            State.ERROR -> {
                // status.text はエラー側で設定済み
                setRingColor(Color.rgb(229, 115, 115))
            }
        }
    }

    // ---------- 音声認識 ----------

    private fun onJollyTap() {
        when (state) {
            State.LISTENING -> stopListening("タップで停止")
            else -> startListening()
        }
    }

    private fun hasMicPermission(): Boolean =
        checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    private fun requestMicPermission() {
        DiagLog.add("MaruVoice マイク許可を求めた")
        requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_MIC) {
            val granted = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
            DiagLog.add("MaruVoice マイク許可結果: granted=$granted")
            if (granted) {
                state = State.IDLE
                updateUi()
                startListening()
            } else {
                state = State.ERROR
                status.text = "マイクが許可されてないよ"
                resultView.text =
                    "下のボタンでもう一度求めるか、設定→アプリ→まるランチャー→権限で許可してね"
                permissionButton.text = "設定を開く"
                permissionButton.setOnClickListener {
                    try {
                        startActivity(
                            Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:$packageName")
                            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    } catch (e: Throwable) {
                        DiagLog.add("MaruVoice 設定を開けなかった: ${e.message}")
                    }
                }
                updateUi()
            }
        }
    }

    private fun startListening() {
        if (!hasMicPermission()) {
            requestMicPermission()
            return
        }
        tts?.stop()
        if (SpeechRecognizer.isRecognitionAvailable(this)) {
            startWithSpeechRecognizer()
        } else {
            DiagLog.add("MaruVoice SpeechRecognizer利用不可のためRecognizerIntentへ")
            startWithRecognizerIntent()
        }
    }

    private fun startWithSpeechRecognizer() {
        try {
            if (recognizer == null) {
                recognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
                    setRecognitionListener(listener)
                }
            }
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                )
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ja-JP")
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            resultText = ""
            resultView.text = ""
            state = State.LISTENING
            updateUi()
            handler.removeCallbacks(pulse)
            handler.post(pulse)
            recognizer?.startListening(intent)
            DiagLog.add("MaruVoice 音声認識開始 (SpeechRecognizer, ja-JP)")
        } catch (e: Throwable) {
            DiagLog.add(
                "MaruVoice SpeechRecognizer開始で例外: ${e.javaClass.name}: ${e.message}。" +
                    "RecognizerIntentへフォールバック"
            )
            recognizer = null
            startWithRecognizerIntent()
        }
    }

    private fun startWithRecognizerIntent() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ja-JP")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "話してね")
        }
        try {
            state = State.LISTENING
            updateUi()
            @Suppress("DEPRECATION")
            startActivityForResult(intent, REQ_RECOGNIZE)
            DiagLog.add("MaruVoice 音声認識開始 (RecognizerIntent, ja-JP)")
        } catch (e: Throwable) {
            DiagLog.add(
                "MaruVoice RecognizerIntent開始で例外: ${e.javaClass.name}: ${e.message}"
            )
            showError("音声入力が使えないみたい", "端末の音声認識サービスを確認してね")
        }
    }

    private fun stopListening(reason: String) {
        DiagLog.add("MaruVoice 音声認識停止要求: $reason")
        handler.removeCallbacks(pulse)
        ring.animate().scaleX(1f).scaleY(1f).setDuration(200).start()
        try {
            recognizer?.stopListening()
        } catch (_: Throwable) {
        }
        // 結果/エラーコールバックが来ない場合に備え、少し待って待機状態へ
        handler.postDelayed({
            if (state == State.LISTENING) {
                state = if (resultText.isNotEmpty()) State.RESULT else State.IDLE
                updateUi()
            }
        }, 1500)
    }

    @Deprecated("startActivityForResultの結果受け取り用")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_RECOGNIZE) return
        handler.removeCallbacks(pulse)
        val text = data
            ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            ?.firstOrNull()
            ?.trim()
            .orEmpty()
        if (resultCode == RESULT_OK && text.isNotEmpty()) {
            onRecognized(text, "RecognizerIntent")
        } else {
            DiagLog.add("MaruVoice RecognizerIntent結果なし resultCode=$resultCode")
            showError("聞き取れなかったよ", "Jollyをタップしてもう一度どうぞ")
        }
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            DiagLog.add("MaruVoice 認識準備OK")
        }

        override fun onBeginningOfSpeech() {
            status.text = "聞いてるよ…"
        }

        override fun onRmsChanged(rmsdB: Float) {
            // 声の大きさでリングを少し膨らませる
            if (state == State.LISTENING) {
                val s = 1f + (rmsdB.coerceIn(0f, 10f) / 10f) * 0.08f
                ring.scaleX = s
                ring.scaleY = s
            }
        }

        override fun onBufferReceived(buffer: ByteArray?) {}

        override fun onEndOfSpeech() {
            status.text = "考えてるよ…"
        }

        override fun onError(error: Int) {
            handler.removeCallbacks(pulse)
            ring.animate().scaleX(1f).scaleY(1f).setDuration(200).start()
            DiagLog.add("MaruVoice 認識エラー code=$error (${errorName(error)})")
            // 部分結果があればそれを結果として採用する
            if (resultText.isNotBlank()) {
                state = State.RESULT
                maybeAutoCopy()
                updateUi()
                return
            }
            when (error) {
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                    showError("マイクの許可が要るよ", "下のボタンから許可してね")
                SpeechRecognizer.ERROR_NO_MATCH,
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                    showError("聞き取れなかったよ", "Jollyをタップしてもう一度どうぞ")
                SpeechRecognizer.ERROR_NETWORK,
                SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
                SpeechRecognizer.ERROR_SERVER ->
                    showError("認識サービスにつながらないよ", "少し待って再試行してね")
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> {
                    // 少し待ってから再試行できるよう待機状態へ
                    state = State.IDLE
                    updateUi()
                }
                else ->
                    showError("うまくいかなかったよ", "Jollyをタップして再試行してね")
            }
        }

        override fun onResults(results: Bundle?) {
            handler.removeCallbacks(pulse)
            ring.animate().scaleX(1f).scaleY(1f).setDuration(200).start()
            val text = results
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
                ?.trim()
                .orEmpty()
            if (text.isNotEmpty()) {
                onRecognized(text, "SpeechRecognizer")
            } else if (resultText.isNotBlank()) {
                state = State.RESULT
                maybeAutoCopy()
                updateUi()
            } else {
                showError("聞き取れなかったよ", "Jollyをタップしてもう一度どうぞ")
            }
        }

        override fun onPartialResults(partialResults: Bundle?) {
            val text = partialResults
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
                ?.trim()
                .orEmpty()
            if (text.isNotEmpty()) {
                resultText = text
                resultView.text = text
                resultScroll.post { resultScroll.fullScroll(ScrollView.FOCUS_DOWN) }
            }
        }

        override fun onEvent(eventType: Int, params: Bundle?) {}
    }

    private fun onRecognized(text: String, method: String) {
        resultText = text
        state = State.RESULT
        DiagLog.add("MaruVoice 認識成功 ($method) ${text.length}文字")
        maybeAutoCopy()
        updateUi()
        resultScroll.post { resultScroll.fullScroll(ScrollView.FOCUS_UP) }
    }

    private fun showError(title: String, hint: String) {
        state = State.ERROR
        status.text = title
        resultView.text = hint
        updateUi()
        // updateUiはERROR時にstatusを上書きしないので、ここで再設定
        status.text = title
    }

    private fun errorName(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_AUDIO -> "ERROR_AUDIO"
        SpeechRecognizer.ERROR_CLIENT -> "ERROR_CLIENT"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "ERROR_INSUFFICIENT_PERMISSIONS"
        SpeechRecognizer.ERROR_NETWORK -> "ERROR_NETWORK"
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "ERROR_NETWORK_TIMEOUT"
        SpeechRecognizer.ERROR_NO_MATCH -> "ERROR_NO_MATCH"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "ERROR_RECOGNIZER_BUSY"
        SpeechRecognizer.ERROR_SERVER -> "ERROR_SERVER"
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "ERROR_SPEECH_TIMEOUT"
        else -> "UNKNOWN"
    }

    // ---------- 結果アクション ----------

    private fun copyResult(source: String) {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("音声入力", resultText))
        DiagLog.add("MaruVoice 認識テキスト(${resultText.length}文字)をコピー ($source)")
    }

    /** 設定ONなら認識完了時に自動コピー (貼り付け派の手間を1つ減らす)。 */
    private fun maybeAutoCopy() {
        if (resultText.isNotBlank() && AppCatalog.autoCopyVoice(this)) {
            copyResult("認識完了時の自動コピー")
        }
    }

    /**
     * v7: ACTION_SEND をClaudeアプリ宛てに直接送る。
     * 文章入りの状態で開けば、手動貼り付けが要らなくなる。
     */
    private fun shareToClaude() {
        if (resultText.isBlank()) return
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, resultText)
            setPackage(CLAUDE_PACKAGE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        DiagLog.add(
            "MaruVoice 受け渡し試行: 共有で送る (ACTION_SEND -> $CLAUDE_PACKAGE, " +
                "${resultText.length}文字) -> displayId=${AppCatalog.ROUND_DISPLAY_ID}"
        )
        launchShare(intent, "共有で送る")
    }

    /** v7: 共有先を選ぶ画面 (chooser) を丸画面へ出す。 */
    private fun shareChooser() {
        if (resultText.isBlank()) return
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, resultText)
        }
        val chooser = Intent.createChooser(send, "送る先を選んでね").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        DiagLog.add(
            "MaruVoice 受け渡し試行: 共有先を選ぶ (chooser, ${resultText.length}文字) " +
                "-> displayId=${AppCatalog.ROUND_DISPLAY_ID}"
        )
        launchShare(chooser, "共有先を選ぶ")
    }

    private fun launchShare(intent: Intent, method: String) {
        val options = ActivityOptions.makeBasic()
            .setLaunchDisplayId(AppCatalog.ROUND_DISPLAY_ID)
        try {
            startActivity(intent, options.toBundle())
            DiagLog.add("MaruVoice 受け渡し起動例外なし: $method")
        } catch (e: ActivityNotFoundException) {
            DiagLog.add("MaruVoice 受け渡し失敗: $method ActivityNotFound: ${e.message}")
            Toast.makeText(
                this,
                "受け取れる画面が見つからなかったよ。「Museへ」→貼り付けでどうぞ",
                Toast.LENGTH_LONG
            ).show()
        } catch (e: Throwable) {
            DiagLog.add(
                "MaruVoice 受け渡しで例外: $method ${e.javaClass.name}: ${e.message}"
            )
            Toast.makeText(this, "共有で送れなかったよ。ログを見てね", Toast.LENGTH_LONG).show()
        }
    }

    private fun sendToClaude() {
        if (resultText.isBlank()) return
        copyResult("Museへボタン")
        DiagLog.add("MaruVoice 受け渡し試行: Museへ (コピー+起動, ${resultText.length}文字)")
        Toast.makeText(
            this,
            "コピーしたよ。入力欄を長押しして貼り付けてね",
            Toast.LENGTH_LONG
        ).show()
        val launch = packageManager.getLaunchIntentForPackage(CLAUDE_PACKAGE)
        if (launch == null) {
            DiagLog.add("MaruVoice Museアプリ($CLAUDE_PACKAGE)の起動Intentが見つからない")
            Toast.makeText(this, "Museアプリが見つからなかったよ", Toast.LENGTH_LONG).show()
            return
        }
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val options = ActivityOptions.makeBasic()
            .setLaunchDisplayId(AppCatalog.ROUND_DISPLAY_ID)
        try {
            startActivity(launch, options.toBundle())
            DiagLog.add("MaruVoice Muse起動例外なし -> displayId=${AppCatalog.ROUND_DISPLAY_ID}")
        } catch (e: Throwable) {
            DiagLog.add("MaruVoice Muse起動で例外: ${e.javaClass.name}: ${e.message}")
            Toast.makeText(this, "Museを起動できなかったよ", Toast.LENGTH_LONG).show()
        }
    }

    private fun speakResult() {
        if (resultText.isBlank()) return
        if (tts == null) {
            tts = TextToSpeech(this) { statusCode ->
                ttsReady = statusCode == TextToSpeech.SUCCESS
                if (ttsReady) {
                    val lang = tts?.setLanguage(Locale.JAPAN)
                    DiagLog.add("MaruVoice TTS初期化OK setLanguage=$lang")
                    doSpeak()
                } else {
                    DiagLog.add("MaruVoice TTS初期化失敗 status=$statusCode")
                    Toast.makeText(this, "読み上げが使えないみたい", Toast.LENGTH_SHORT).show()
                }
            }
        } else if (ttsReady) {
            doSpeak()
        } else {
            Toast.makeText(this, "読み上げの準備中だよ", Toast.LENGTH_SHORT).show()
        }
    }

    private fun doSpeak() {
        DiagLog.add("MaruVoice 読み上げ開始 ${resultText.length}文字")
        tts?.speak(resultText, TextToSpeech.QUEUE_FLUSH, null, "maru-voice")
    }

    private fun px(value: Int): Int = (value * scale).toInt().coerceAtLeast(1)

    companion object {
        const val EXTRA_SOURCE = "source"
        private const val CLAUDE_PACKAGE = "com.facebook.aura"
        private const val REQ_MIC = 61
        private const val REQ_RECOGNIZE = 62
    }
}
