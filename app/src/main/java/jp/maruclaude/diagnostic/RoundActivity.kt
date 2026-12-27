package jp.maruclaude.diagnostic

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.content.res.Configuration
import android.os.Bundle
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 丸画面テスト: 小型デフォルメJollyと、実際に表示されているdisplayId、
 * タップ回数を大きく出す。タップで反応、長押しで終了。
 */
class RoundActivity : Activity() {

    private var taps = 0
    private var requestedDisplayId = -1
    private lateinit var infoView: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DiagLog.init(this)
        requestedDisplayId = intent.getIntExtra(EXTRA_REQUESTED_DISPLAY_ID, -1)
        LaunchLog.add(
            "RoundActivity onCreate: 指定displayId=$requestedDisplayId " +
                "実際displayId=${display?.displayId}"
        )

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.rgb(16, 42, 38))
            isClickable = true
            isLongClickable = true
            setOnClickListener {
                taps++
                DiagLog.add("RoundActivityタップ #$taps displayId=${display?.displayId}")
                updateInfo()
            }
            setOnLongClickListener {
                LaunchLog.add(
                    "RoundActivity長押し終了: 実際displayId=${display?.displayId} タップ=$taps"
                )
                finish()
                true
            }
        }

        root.addView(
            ImageView(this).apply {
                setImageResource(R.drawable.maru_jolly_chibi)
                scaleType = ImageView.ScaleType.CENTER_CROP
                contentDescription = "小型デフォルメJolly"
            },
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        infoView = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setShadowLayer(6f, 0f, 2f, Color.BLACK)
        }
        val overlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            // 丸画面の端で切れないよう内側に寄せる
            setPadding(dp(36), dp(28), dp(36), dp(28))
            addView(infoView)
            addView(TextView(this@RoundActivity).apply {
                text = "タップで+1 / 長押しで終了"
                setTextColor(Color.WHITE)
                textSize = 13f
                gravity = Gravity.CENTER
                setShadowLayer(6f, 0f, 2f, Color.BLACK)
            })
        }
        root.addView(
            overlay,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            )
        )

        setContentView(root)
        // レイアウト確定後に実際のwindowサイズを記録・表示する
        // (四角実験D: boundsが効けば329x329前後になるはず)
        root.post {
            DiagLog.add(
                "RoundActivity window実測: decor=${window.decorView.width}x${window.decorView.height} " +
                    "metrics=${windowMetricsSize()} displayId=${display?.displayId}"
            )
            updateInfo()
        }
        updateInfo()
    }

    /** currentWindowMetricsのboundsサイズ (取得できなければ"不明")。 */
    private fun windowMetricsSize(): String = try {
        val b = windowManager.currentWindowMetrics.bounds
        "${b.width()}x${b.height()}"
    } catch (e: Throwable) {
        "不明(${e.javaClass.simpleName})"
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        DiagLog.add(
            "RoundActivity onConfigurationChanged displayId=${display?.displayId} " +
                "screen=${newConfig.screenWidthDp}x${newConfig.screenHeightDp}dp " +
                "windowMetrics=${windowMetricsSize()}"
        )
        if (::infoView.isInitialized) updateInfo()
    }

    override fun onPause() {
        DiagLog.add("RoundActivity onPause displayId=${display?.displayId} タップ=$taps")
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        LaunchLog.add(
            "RoundActivity onResume: 指定displayId=$requestedDisplayId " +
                "実際displayId=${display?.displayId}"
        )
        if (::infoView.isInitialized) updateInfo()
    }

    private fun updateInfo() {
        infoView.text =
            "displayId: ${display?.displayId ?: "不明"}\n" +
                "指定: $requestedDisplayId / タップ: $taps\n" +
                "window: ${window.decorView.width}x${window.decorView.height}"
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_REQUESTED_DISPLAY_ID = "requested_display_id"
    }
}
