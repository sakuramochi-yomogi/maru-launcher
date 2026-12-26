package jp.maruclaude.diagnostic

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast

/**
 * v5: 丸画面(displayId=2)側に出す小さなJollyバブル。戻る手段の本命。
 * - タップ: ユーザー補助経由で「戻る」(GLOBAL_ACTION_BACK)
 * - 長押し: 丸画面ランチャーをdisplayId=2へ起動
 * - ドラッグ: 移動
 * メイン画面側の既存バブルテスト (OverlayTest) とは別物で、
 * createDisplayContext(getDisplay(2)) の WindowManager に
 * TYPE_APPLICATION_OVERLAY で追加する。
 * display2への追加が例外になる場合はログに残す (その場合は通知アクションが主)。
 */
object RoundBubble {
    private var bubble: View? = null
    private var windowManager: WindowManager? = null
    private var params: WindowManager.LayoutParams? = null

    fun isShowing(): Boolean = bubble != null

    /** バブルを出す。既に出ていればそのまま。出せたらtrue。 */
    fun show(context: Context, source: String): Boolean {
        DiagLog.init(context)
        if (bubble != null) {
            DiagLog.add("丸画面バブルは既に出ている ($source)")
            return true
        }
        if (!Settings.canDrawOverlays(context)) {
            DiagLog.add("丸画面バブル: オーバーレイ許可がないので出せない ($source)")
            Toast.makeText(context, "先にオーバーレイ許可をしてね", Toast.LENGTH_LONG).show()
            return false
        }
        val displayManager =
            context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val display = try {
            displayManager.getDisplay(AppCatalog.ROUND_DISPLAY_ID)
        } catch (e: Throwable) {
            DiagLog.add("丸画面バブル: getDisplay(2)例外: ${e.javaClass.name}: ${e.message}")
            null
        }
        if (display == null) {
            DiagLog.add("丸画面バブル: displayId=2 が見つからないので出せない ($source)")
            return false
        }

        val appContext = context.applicationContext
        val displayContext = appContext.createDisplayContext(display)
        val wm = displayContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager

        val realSize = Point()
        @Suppress("DEPRECATION")
        display.getRealSize(realSize)
        val side = minOf(realSize.x, realSize.y).takeIf { it > 0 } ?: 466
        val size = (side / 5).coerceIn(72, 140)

        val view = FrameLayout(displayContext).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(215, 16, 42, 38))
                setStroke((size / 28).coerceAtLeast(2), Color.argb(220, 255, 255, 255))
            }
            contentDescription = "まる画面バブル: タップで戻る、長押しでランチャー"
            addView(
                ImageView(displayContext).apply {
                    setImageResource(R.drawable.maru_jolly_chibi)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                },
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                ).apply {
                    val pad = size / 8
                    setMargins(pad, pad, pad, pad)
                }
            )
            addView(
                TextView(displayContext).apply {
                    text = "↩"
                    setTextColor(Color.WHITE)
                    typeface = Typeface.DEFAULT_BOLD
                    textSize = size / 3.2f / displayContext.resources.displayMetrics.scaledDensity
                    gravity = Gravity.CENTER
                    setShadowLayer(4f, 0f, 0f, Color.BLACK)
                },
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                )
            )
        }

        val lp = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            // 円の右下寄り、切れない位置に初期配置
            x = (side - size - side / 9).coerceAtLeast(0)
            y = (side * 62 / 100).coerceAtLeast(0)
        }

        val handler = Handler(Looper.getMainLooper())
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var moved = false
        var longPressed = false
        val longPressAction = Runnable {
            if (!moved) {
                longPressed = true
                DiagLog.add("丸画面バブル長押し -> ランチャー起動")
                AppCatalog.launchLauncher(appContext, "丸画面バブル長押し")
            }
        }
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX; downY = event.rawY
                    startX = lp.x; startY = lp.y
                    moved = false; longPressed = false
                    handler.postDelayed(longPressAction, 600)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downX).toInt()
                    val dy = (event.rawY - downY).toInt()
                    if (kotlin.math.abs(dx) + kotlin.math.abs(dy) > 14) {
                        moved = true
                        handler.removeCallbacks(longPressAction)
                    }
                    lp.x = startX + dx; lp.y = startY + dy
                    try {
                        wm.updateViewLayout(v, lp)
                    } catch (e: Throwable) {
                        DiagLog.add("丸画面バブル移動で例外: ${e.javaClass.simpleName}: ${e.message}")
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    handler.removeCallbacks(longPressAction)
                    if (event.actionMasked == MotionEvent.ACTION_UP &&
                        !moved && !longPressed
                    ) {
                        DiagLog.add(
                            "丸画面バブルタップ -> 戻る " +
                                "(displayId=${v.display?.displayId})"
                        )
                        val ok = MaruAccessibilityService.performBack("丸画面バブル")
                        if (!ok) {
                            Toast.makeText(
                                appContext,
                                "ユーザー補助「まるランチャー 戻るボタン」をONにしてね",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                    true
                }
                else -> false
            }
        }

        return try {
            wm.addView(view, lp)
            bubble = view
            windowManager = wm
            params = lp
            DiagLog.add(
                "丸画面バブルをdisplayId=2へ出した ($source, size=${size}px, " +
                    "display=${realSize.x}x${realSize.y})。閉じて指紋認証後に見えるか確認してね"
            )
            true
        } catch (e: Throwable) {
            DiagLog.add(
                "丸画面バブル追加で例外 ($source): ${e.javaClass.name}: ${e.message}。" +
                    "この場合は常駐通知の「戻る」アクションを使ってね"
            )
            bubble = null
            windowManager = null
            params = null
            false
        }
    }

    fun hide(context: Context, source: String) {
        DiagLog.init(context)
        val view = bubble ?: run {
            DiagLog.add("丸画面バブルは出ていない ($source)")
            return
        }
        try {
            windowManager?.removeView(view)
            DiagLog.add("丸画面バブルを消した ($source)")
        } catch (e: Throwable) {
            DiagLog.add("丸画面バブル削除で例外: ${e.javaClass.name}: ${e.message}")
        }
        bubble = null
        windowManager = null
        params = null
    }

    /** ON/OFFを切り替えて、切り替え後に表示中かどうかを返す。 */
    fun toggle(context: Context, source: String): Boolean {
        return if (isShowing()) {
            hide(context, source)
            false
        } else {
            show(context, source)
        }
    }
}
