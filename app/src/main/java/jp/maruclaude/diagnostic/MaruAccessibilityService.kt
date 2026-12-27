package jp.maruclaude.diagnostic

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioManager
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import kotlin.math.abs

/**
 * 任意ONのユーザー補助サービス。主目的は、丸画面で起動したアプリから
 * 戻れるよう performGlobalAction(GLOBAL_ACTION_BACK / GLOBAL_ACTION_HOME) を
 * 実行すること (丸画面には戻る/ホーム操作がないため)。
 * canRetrieveWindowContent=false のまま、画面の文字や内容は読み取らない。
 *
 * v1.9: PayPayや設定画面のようにJollyボタン(オーバーレイ)が隠れて
 * 見えないアプリ向けに、オーバーレイに頼らない戻る手段を追加した。
 * - 音量キー長押し (本命・デフォルトON): 音量下長押し=戻る / 音量上長押し=ランチャー
 * - 振る操作 (補助・デフォルトOFF): 横に強く振る=戻る / 縦に強く振る=ランチャー
 * v2.0: 有効条件を「丸画面ONかつメイン画面OFF」に変更し、Jollyボタン非表示や
 * オーバーレイ未許可でも効くようにした。加速度センサーは振る操作ONかつ
 * 丸画面使用中だけ登録する (電池節約)。
 * v2.1: 音量キーのDOWN/UPと条件判定をログに残し、効かない場合に切り分け
 * できるようにした。
 */
class MaruAccessibilityService : AccessibilityService(), SensorEventListener {

    private val handler = Handler(Looper.getMainLooper())

    // ---- 音量キー長押し ----
    private var pendingKeyCode: Int = KeyEvent.KEYCODE_UNKNOWN
    private var longPressFired = false
    private val longPressRunnable = Runnable {
        val keyCode = pendingKeyCode
        if (keyCode == KeyEvent.KEYCODE_UNKNOWN) return@Runnable
        val state = AppCatalog.roundDisplayState(this)
        val settingOn = AppCatalog.volumeKeyLongPress(this)
        DiagLog.add(
            "音量キー長押しタイマー発火: key=${keyName(keyCode)} 設定ON=$settingOn ${state.describe()}"
        )
        if (!settingOn || !state.active) {
            DiagLog.add("音量キー長押しを取り消した (発火時点で条件を満たしていない)")
            return@Runnable
        }
        longPressFired = true
        when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_DOWN -> {
                DiagLog.add("音量下キー長押し検出 -> 戻る")
                performBack("音量下キー長押し")
            }
            KeyEvent.KEYCODE_VOLUME_UP -> {
                DiagLog.add("音量上キー長押し検出 -> ランチャー起動")
                AppCatalog.launchLauncher(this, "音量上キー長押し")
            }
        }
    }

    // ---- 振る操作 ----
    private var sensorManager: SensorManager? = null
    private var sensorRegistered = false
    @Volatile
    private var shakeEnabled = false
    private var lastShakeAtMs = 0L

    /** 画面の開閉に合わせてセンサー登録を切り替えるためのリスナー。 */
    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = refreshShakeSensor()
        override fun onDisplayRemoved(displayId: Int) = refreshShakeSensor()
        override fun onDisplayChanged(displayId: Int) = refreshShakeSensor()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        DiagLog.init(this)
        instance = this
        DiagLog.add(
            "ユーザー補助サービス有効化 (戻る/ホーム実行可、" +
                "音量キー長押し=${AppCatalog.volumeKeyLongPress(this)}、" +
                "振る操作=${AppCatalog.shakeGesture(this)})"
        )
        try {
            val dm = getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
            dm?.registerDisplayListener(displayListener, handler)
        } catch (e: Throwable) {
            DiagLog.add("DisplayListener登録で例外: ${e.javaClass.name}: ${e.message}")
        }
        refreshShakeSensor()
    }

    /**
     * 加速度センサーの登録状態を現在の設定・画面状態に合わせる。
     * 振る操作ONかつ丸画面使用中 (丸画面ON・メイン画面OFF) のときだけ登録し、
     * それ以外は解除する。設定スイッチ変更時と画面開閉時に呼ばれる。
     */
    fun refreshShakeSensor() {
        shakeEnabled = AppCatalog.shakeGesture(this)
        val want = shakeEnabled &&
            AppCatalog.isRoundDisplayActive(this)
        if (want == sensorRegistered) return
        try {
            if (want) {
                val sm = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
                val accel = sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
                if (sm != null && accel != null) {
                    sm.registerListener(this, accel, SensorManager.SENSOR_DELAY_GAME)
                    sensorManager = sm
                    sensorRegistered = true
                    DiagLog.add("加速度センサーを登録した (振る操作ON・丸画面使用中)")
                } else {
                    DiagLog.add("加速度センサーが見つからない (振る操作は使えない)")
                }
            } else {
                sensorManager?.unregisterListener(this)
                sensorRegistered = false
                DiagLog.add("加速度センサーの登録を解除した")
            }
        } catch (e: Throwable) {
            DiagLog.add("加速度センサー登録切替で例外: ${e.javaClass.name}: ${e.message}")
        }
    }

    /**
     * 音量キー監視。丸画面使用中 (丸画面ON・メイン画面OFF) かつ設定ONの
     * ときだけキーを消費して長押し判定する。それ以外は false で素通し。
     * Jollyボタンの表示状態には依存しない。
     * 短押しは離した時点で自前で音量変更を再現するので、普段の音量操作は
     * そのまま使える (長押し判定の間だけ反応が少し遅れる)。
     */
    override fun onKeyEvent(event: KeyEvent): Boolean {
        val keyCode = event.keyCode
        if (keyCode != KeyEvent.KEYCODE_VOLUME_UP &&
            keyCode != KeyEvent.KEYCODE_VOLUME_DOWN
        ) return false

        val actionName = when (event.action) {
            KeyEvent.ACTION_DOWN -> "DOWN"
            KeyEvent.ACTION_UP -> "UP"
            else -> "action=${event.action}"
        }
        val settingOn = AppCatalog.volumeKeyLongPress(this)
        val state = AppCatalog.roundDisplayState(this)
        val enabled = settingOn && state.active

        // リピートDOWNは数が多いので、初回DOWNとUP、条件外の初回だけ残す。
        if (event.action == KeyEvent.ACTION_UP || event.repeatCount == 0) {
            DiagLog.add(
                "音量キー$actionName: key=${keyName(keyCode)} repeat=${event.repeatCount} " +
                    "設定ON=$settingOn ${state.describe()} 有効=$enabled " +
                    "保留中=${keyName(pendingKeyCode)} 長押し発火済み=$longPressFired"
            )
        }

        if (!enabled) {
            // 対象外のときは保留中の判定も消して素通しする
            if (pendingKeyCode == keyCode) {
                handler.removeCallbacks(longPressRunnable)
                pendingKeyCode = KeyEvent.KEYCODE_UNKNOWN
                longPressFired = false
                DiagLog.add(
                    "音量キー長押し判定を取り消して素通し: key=${keyName(keyCode)} " +
                        "理由=${if (!settingOn) "設定OFF" else "丸画面使用中ではない"}"
                )
            }
            return false
        }
        when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                if (event.repeatCount == 0) {
                    pendingKeyCode = keyCode
                    longPressFired = false
                    handler.removeCallbacks(longPressRunnable)
                    handler.postDelayed(longPressRunnable, LONG_PRESS_MS)
                    DiagLog.add(
                        "音量キー長押し判定を開始: key=${keyName(keyCode)} " +
                            "${LONG_PRESS_MS}ms後に発火予定"
                    )
                }
                // リピートも消費して、長押し中に音量が連続で変わらないようにする
                return true
            }
            KeyEvent.ACTION_UP -> {
                handler.removeCallbacks(longPressRunnable)
                val wasPending = pendingKeyCode == keyCode
                pendingKeyCode = KeyEvent.KEYCODE_UNKNOWN
                DiagLog.add(
                    "音量キーUP処理: key=${keyName(keyCode)} 保留中だった=$wasPending " +
                        "長押し発火済み=$longPressFired " +
                        "結果=${if (wasPending && !longPressFired) "短押しとして音量変更" else "音量変更なし"}"
                )
                if (wasPending && !longPressFired) {
                    // 短押し: 通常の音量変更を自前で再現する
                    adjustVolume(keyCode)
                }
                longPressFired = false
                return true
            }
        }
        return false
    }

    private fun keyName(keyCode: Int): String = when (keyCode) {
        KeyEvent.KEYCODE_VOLUME_UP -> "VOLUME_UP"
        KeyEvent.KEYCODE_VOLUME_DOWN -> "VOLUME_DOWN"
        KeyEvent.KEYCODE_UNKNOWN -> "なし"
        else -> keyCode.toString()
    }

    private fun adjustVolume(keyCode: Int) {
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            val direction = if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) {
                AudioManager.ADJUST_RAISE
            } else {
                AudioManager.ADJUST_LOWER
            }
            am.adjustVolume(direction, AudioManager.FLAG_SHOW_UI)
            DiagLog.add(
                "音量キー短押し -> 音量${if (direction == AudioManager.ADJUST_RAISE) "上げ" else "下げ"}"
            )
        } catch (e: Throwable) {
            DiagLog.add("音量変更で例外: ${e.javaClass.name}: ${e.message}")
        }
    }

    /**
     * 振る操作。横方向(x軸)・縦方向(y軸)の加速度がしきい値を超え、
     * かつその軸が支配的なときだけ発火する。クールダウン1秒で連続発火を防ぐ。
     * センサー自体が振る操作ONかつ丸画面使用中だけ登録される。
     */
    override fun onSensorChanged(event: SensorEvent?) {
        if (event == null || event.sensor?.type != Sensor.TYPE_ACCELEROMETER) return
        if (!shakeEnabled) return
        val now = System.currentTimeMillis()
        if (now - lastShakeAtMs < SHAKE_COOLDOWN_MS) return
        val x = event.values.getOrNull(0) ?: return
        val y = event.values.getOrNull(1) ?: return
        val ax = abs(x)
        val ay = abs(y)
        val horizontal = ax >= SHAKE_THRESHOLD && ax >= ay * SHAKE_DOMINANCE
        val vertical = ay >= SHAKE_THRESHOLD && ay >= ax * SHAKE_DOMINANCE
        if (!horizontal && !vertical) return
        if (!AppCatalog.isRoundDisplayActive(this)) return
        lastShakeAtMs = now
        if (horizontal) {
            DiagLog.add("横振り検出 (x=%.1f y=%.1f) -> 戻る".format(x, y))
            performBack("横振り")
        } else {
            DiagLog.add("縦振り検出 (x=%.1f y=%.1f) -> ランチャー起動".format(x, y))
            AppCatalog.launchLauncher(this, "縦振り")
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        // 何もしない
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // 画面内容は読まない方針 (canRetrieveWindowContent=false) のため、
        // ウィンドウ一覧には頼らない。ここでは何もしない。
        // (v2.0で、事実上発火しなかったバブル最前面化のデッドコードを整理)
    }

    override fun onInterrupt() {
        DiagLog.add("ユーザー補助サービス onInterrupt")
    }

    override fun onDestroy() {
        handler.removeCallbacks(longPressRunnable)
        try {
            val dm = getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
            dm?.unregisterDisplayListener(displayListener)
        } catch (_: Throwable) {
        }
        try {
            sensorManager?.unregisterListener(this)
        } catch (_: Throwable) {
        }
        sensorManager = null
        sensorRegistered = false
        if (instance === this) instance = null
        DiagLog.add("ユーザー補助サービス終了")
        super.onDestroy()
    }

    companion object {
        /** 音量キー長押しとみなす時間。 */
        private const val LONG_PRESS_MS = 600L

        /** 振る操作の加速度しきい値 (m/s^2、重力込み)。強く振ったときだけ届く値。 */
        private const val SHAKE_THRESHOLD = 20f

        /** 振る方向の判定: 主軸がもう一方の何倍以上ならその方向とみなすか。 */
        private const val SHAKE_DOMINANCE = 1.4f

        /** 振る操作の連続発火防止。 */
        private const val SHAKE_COOLDOWN_MS = 1000L

        @Volatile
        var instance: MaruAccessibilityService? = null
            private set

        /** 「戻る」を実行する。サービス未有効ならfalse。結果はDiagLogへ。 */
        fun performBack(source: String): Boolean =
            performGlobal(GLOBAL_ACTION_BACK, "戻る", source)

        /** 「ホーム」を実行する。サービス未有効ならfalse。結果はDiagLogへ。 */
        fun performHome(source: String): Boolean =
            performGlobal(GLOBAL_ACTION_HOME, "ホーム", source)

        private fun performGlobal(action: Int, name: String, source: String): Boolean {
            val service = instance
            if (service == null) {
                DiagLog.add(
                    "ユーザー補助「$name」実行不可 ($source): サービス未有効。" +
                        "設定→ユーザー補助→インストール済みアプリ→「まるランチャー 戻るボタン」をONにしてね"
                )
                return false
            }
            return try {
                val ok = service.performGlobalAction(action)
                DiagLog.add("ユーザー補助「$name」実行 ($source): 結果=$ok")
                ok
            } catch (e: Throwable) {
                DiagLog.add(
                    "ユーザー補助「$name」実行で例外 ($source): " +
                        "${e.javaClass.name}: ${e.message}"
                )
                false
            }
        }

    }
}
