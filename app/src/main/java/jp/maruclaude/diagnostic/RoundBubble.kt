package jp.maruclaude.diagnostic

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.SystemClock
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
 * v5: 丸画面側に出す小さなJollyバブル。戻る手段の本命。
 * - タップ: ユーザー補助経由で「戻る」(GLOBAL_ACTION_BACK)
 * - 長押し: 丸画面ランチャーを丸画面へ起動
 * - ドラッグ: 移動 (v2.0: 円の外へ出ないようクランプし、位置を保存する)
 * v2.0: 放置すると半透明になり、触ると濃く戻る。
 * メイン画面側の既存バブルテスト (OverlayTest) とは別物で、
 * createDisplayContext(丸画面) の WindowManager に
 * TYPE_APPLICATION_OVERLAY で追加する。
 * 追加が例外になる場合はログに残す (その場合は通知アクションが主)。
 */
object RoundBubble {
    private var bubble: View? = null
    private var windowManager: WindowManager? = null
    private var params: WindowManager.LayoutParams? = null
    private var appContext: Context? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var lastBringToFrontAt = 0L
    private var displaySide = 466
    private var bubbleSize = 93

    /** 放置で半透明化する遅延処理。 */
    private val fadeRunnable = Runnable {
        bubble?.animate()?.alpha(IDLE_ALPHA)?.setDuration(300)?.start()
    }

    /** 濃く表示し、一定時間後に半透明化を予約する。 */
    private fun wakeBubble() {
        mainHandler.removeCallbacks(fadeRunnable)
        bubble?.animate()?.cancel()
        bubble?.alpha = 1f
        mainHandler.postDelayed(fadeRunnable, FADE_DELAY_MS)
    }

    /**
     * バブルの左上座標を、丸画面の円の中に収まるようクランプする。
     * バブルの中心が「中心から半径-バブル半径以内」になるよう制限するので、
     * 四隅へドラッグしても円の外に消えない。
     */
    private fun clampPosition(x: Int, y: Int): Pair<Int, Int> {
        val center = displaySide / 2f
        val maxDist = (displaySide - bubbleSize) / 2f
        var cx = x + bubbleSize / 2f - center
        var cy = y + bubbleSize / 2f - center
        val dist = kotlin.math.sqrt(cx * cx + cy * cy)
        if (dist > maxDist && dist > 0f) {
            val scale = maxDist / dist
            cx *= scale
            cy *= scale
        }
        return Pair(
            (center + cx - bubbleSize / 2f).toInt(),
            (center + cy - bubbleSize / 2f).toInt()
        )
    }

    fun isShowing(): Boolean = bubble != null

    /**
     * 他アプリを丸画面へ起動する直前に呼ぶ。
     * 自動表示設定がOFFなら出さない (設定尊重)。ただしforce=true
     * (四角実験など、戻れなくなるのを防ぎたい経路) では設定OFFでも出す。
     * 既に出ている場合は最前面化 (remove→add) する。
     */
    fun ensureForLaunch(context: Context, source: String, force: Boolean = false): Boolean {
        DiagLog.init(context)
        if (!force && !AppCatalog.autoBubble(context)) {
            DiagLog.add("丸画面バブル: 自動表示OFFのため出さない ($source)")
            return false
        }
        if (force && !AppCatalog.autoBubble(context)) {
            DiagLog.add("丸画面バブル: 自動表示OFFだが実験経路のため強制表示する ($source)")
        }
        return show(context, source)
    }

    /**
     * 既存バブルを remove→add で再追加して最前面化する (位置は保持)。
     * 他アプリのウィンドウが後から前面に来てバブルが隠れる場合の対策。
     */
    fun bringToFront(context: Context, source: String): Boolean {
        DiagLog.init(context)
        val view = bubble ?: return show(context, source)
        val wm = windowManager
        val lp = params
        if (wm == null || lp == null) {
            DiagLog.add("丸画面バブル最前面化不可 ($source): WindowManager/paramsが無い。再表示を試す")
            bubble = null; windowManager = null; params = null
            return show(context, "$source (再表示)")
        }
        appContext = context.applicationContext
        return try {
            wm.removeViewImmediate(view)
            wm.addView(view, lp)
            lastBringToFrontAt = SystemClock.elapsedRealtime()
            wakeBubble()
            DiagLog.add(
                "丸画面バブルを再追加して最前面化 ($source, 位置 x=${lp.x} y=${lp.y})"
            )
            true
        } catch (e: Throwable) {
            DiagLog.add(
                "丸画面バブル最前面化で例外 ($source): ${e.javaClass.name}: ${e.message}。" +
                    "作り直して再表示を試す"
            )
            bubble = null; windowManager = null; params = null
            show(context, "$source (最前面化失敗後の再表示)")
        }
    }

    /** バブルを出す。既に出ていればそのまま。出せたらtrue。 */
    fun show(context: Context, source: String): Boolean {
        DiagLog.init(context)
        if (bubble != null) {
            return bringToFront(context, source)
        }
        if (!Settings.canDrawOverlays(context)) {
            DiagLog.add("丸画面バブル: オーバーレイ許可がないので出せない ($source)")
            Toast.makeText(context, "先にオーバーレイ許可をしてね", Toast.LENGTH_LONG).show()
            return false
        }
        val displayManager =
            context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val roundId = AppCatalog.roundDisplayId(context)
        val display = try {
            displayManager.getDisplay(roundId)
        } catch (e: Throwable) {
            DiagLog.add("丸画面バブル: getDisplay($roundId)例外: ${e.javaClass.name}: ${e.message}")
            null
        }
        if (display == null) {
            DiagLog.add("丸画面バブル: displayId=$roundId が見つからないので出せない ($source)")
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
        displaySide = side
        bubbleSize = size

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
            // 保存済みの位置があればそこ、無ければ円の右下寄りに初期配置
            val prefs = AppCatalog.prefs(context)
            val savedX = prefs.getInt(KEY_BUBBLE_X, Int.MIN_VALUE)
            val savedY = prefs.getInt(KEY_BUBBLE_Y, Int.MIN_VALUE)
            val start = if (savedX != Int.MIN_VALUE && savedY != Int.MIN_VALUE) {
                clampPosition(savedX, savedY)
            } else {
                clampPosition(
                    (side - size - side / 9).coerceAtLeast(0),
                    (side * 62 / 100).coerceAtLeast(0)
                )
            }
            x = start.first
            y = start.second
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
                    wakeBubble()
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
                    val clamped = clampPosition(startX + dx, startY + dy)
                    lp.x = clamped.first; lp.y = clamped.second
                    try {
                        wm.updateViewLayout(v, lp)
                    } catch (e: Throwable) {
                        DiagLog.add("丸画面バブル移動で例外: ${e.javaClass.simpleName}: ${e.message}")
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    handler.removeCallbacks(longPressAction)
                    if (moved) {
                        AppCatalog.prefs(appContext).edit()
                            .putInt(KEY_BUBBLE_X, lp.x)
                            .putInt(KEY_BUBBLE_Y, lp.y)
                            .apply()
                    }
                    wakeBubble()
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
            this.appContext = appContext
            lastBringToFrontAt = SystemClock.elapsedRealtime()
            wakeBubble()
            DiagLog.add(
                "丸画面バブルをdisplayId=$roundId へ出した ($source, size=${size}px, " +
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
        mainHandler.removeCallbacks(fadeRunnable)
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

    private const val KEY_BUBBLE_X = "bubble_x"
    private const val KEY_BUBBLE_Y = "bubble_y"

    /** 放置時の透明度。 */
    private const val IDLE_ALPHA = 0.45f

    /** 触ってから半透明化するまでの時間。 */
    private const val FADE_DELAY_MS = 3000L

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
