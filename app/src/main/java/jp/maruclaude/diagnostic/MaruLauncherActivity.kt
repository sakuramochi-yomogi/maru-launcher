package jp.maruclaude.diagnostic

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * v4 丸画面ランチャー本体。displayId=2 (466x466の円) で動く前提。
 * - アイコン+名前を3x3グリッド、左右スワイプでページ切替、ドットで位置表示
 * - お気に入りが先頭に来る。アイコン長押しでお気に入り登録/解除
 * - 上部に小型Jollyと時計。時計部分の長押しでランチャーを閉じる
 * サイズは実ピクセル基準 (466pxを1.0として比例) なので密度に依存しない。
 */
class MaruLauncherActivity : Activity() {

    private var apps: List<AppEntry> = emptyList()
    private var page = 0
    private var scale = 1f
    private lateinit var grid: LinearLayout
    private lateinit var dots: TextView
    private lateinit var clock: TextView
    private lateinit var sizeToggle: TextView
    private val handler = Handler(Looper.getMainLooper())
    private val clockTick = object : Runnable {
        override fun run() {
            updateClock()
            handler.postDelayed(this, 10_000)
        }
    }

    private var downX = 0f
    private var downY = 0f

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DiagLog.init(this)
        val source = intent.getStringExtra(EXTRA_SOURCE) ?: "不明"
        DiagLog.add(
            "MaruLauncher onCreate: 経由=$source 実際displayId=${display?.displayId} " +
                "window=${resources.displayMetrics.widthPixels}x${resources.displayMetrics.heightPixels}"
        )
        val m = resources.displayMetrics
        scale = minOf(m.widthPixels, m.heightPixels) / 466f

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.rgb(16, 42, 38))
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, px(18), 0, px(8))
        }

        // ヘッダー: 小型Jolly + 時計。タップで音声画面 (v6)、長押しで閉じる
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            isClickable = true
            isLongClickable = true
            setOnClickListener {
                AppCatalog.launchVoice(this@MaruLauncherActivity, "ランチャーヘッダー")
            }
            setOnLongClickListener {
                DiagLog.add("MaruLauncher ヘッダー長押しで終了 displayId=${display?.displayId}")
                finish()
                true
            }
        }
        header.addView(
            ImageView(this).apply {
                setImageResource(R.drawable.maru_jolly_chibi)
                scaleType = ImageView.ScaleType.CENTER_CROP
                contentDescription = "小型デフォルメJolly"
            },
            LinearLayout.LayoutParams(px(48), px(48))
        )
        clock = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = px(36) / resources.displayMetrics.scaledDensity
            typeface = Typeface.DEFAULT_BOLD
            setPadding(px(10), 0, 0, 0)
        }
        header.addView(clock)
        column.addView(header)

        grid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, px(6), 0, 0)
        }
        column.addView(grid)

        // フッター: ページドット + 表示サイズ切替 (タップで全画面⇄四角)
        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        dots = TextView(this).apply {
            setTextColor(Color.rgb(180, 220, 205))
            textSize = px(24) / resources.displayMetrics.scaledDensity
            gravity = Gravity.CENTER
            setPadding(0, 0, px(18), 0)
        }
        footer.addView(dots)
        sizeToggle = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = px(24) / resources.displayMetrics.scaledDensity
            gravity = Gravity.CENTER
            setPadding(px(16), px(4), px(16), px(4))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = px(20).toFloat()
                setColor(Color.argb(56, 255, 255, 255))
            }
            isClickable = true
            setOnClickListener {
                val next = !AppCatalog.squareMode(this@MaruLauncherActivity)
                AppCatalog.setSquareMode(this@MaruLauncherActivity, next)
                updateSizeToggle()
                Toast.makeText(
                    this@MaruLauncherActivity,
                    if (next) "表示サイズ: 四角 (四隅まで見える)" else "表示サイズ: 全画面 (大きく見える)",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
        footer.addView(sizeToggle)
        column.addView(footer)
        updateSizeToggle()
        column.addView(TextView(this).apply {
            text = "Jollyタップで音声 / 長押し♥ / 時計長押しで閉じる"
            setTextColor(Color.rgb(150, 190, 178))
            textSize = px(19) / resources.displayMetrics.scaledDensity
            gravity = Gravity.CENTER
        })

        root.addView(
            column,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        setContentView(root)
        reloadApps()
        updateClock()
    }

    override fun onResume() {
        super.onResume()
        DiagLog.add("MaruLauncher onResume displayId=${display?.displayId} page=$page")
        // QSタイル/通知経由など launchLauncher を通らない経路でもバブルを出す
        if (AppCatalog.autoBubble(this)) {
            RoundBubble.show(this, "ランチャー表示時")
        }
        reloadApps()
        updateSizeToggle()
        handler.removeCallbacks(clockTick)
        handler.post(clockTick)
    }

    override fun onPause() {
        handler.removeCallbacks(clockTick)
        DiagLog.add("MaruLauncher onPause displayId=${display?.displayId}")
        super.onPause()
    }

    /** 左右スワイプでページ切替。スワイプ時はタップ(クリック)を握りつぶす。 */
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
            }
            MotionEvent.ACTION_UP -> {
                val dx = ev.x - downX
                val dy = ev.y - downY
                if (kotlin.math.abs(dx) > px(70) && kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.5f) {
                    movePage(if (dx < 0) 1 else -1)
                    return true // クリックにしない
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun pageCount(): Int = maxOf(1, (apps.size + PAGE_SIZE - 1) / PAGE_SIZE)

    private fun movePage(delta: Int) {
        val next = (page + delta).coerceIn(0, pageCount() - 1)
        if (next != page) {
            page = next
            DiagLog.add("MaruLauncher ページ切替 -> ${page + 1}/${pageCount()}")
            renderPage()
        }
    }

    private fun reloadApps() {
        apps = AppCatalog.loadApps(this)
        page = page.coerceIn(0, pageCount() - 1)
        if (::grid.isInitialized) renderPage()
    }

    private fun renderPage() {
        grid.removeAllViews()
        val start = page * PAGE_SIZE
        val items = apps.drop(start).take(PAGE_SIZE)
        if (items.isEmpty()) {
            grid.addView(TextView(this).apply {
                text = "アプリが見つからないよ"
                setTextColor(Color.WHITE)
                textSize = px(28) / resources.displayMetrics.scaledDensity
                gravity = Gravity.CENTER
                setPadding(0, px(80), 0, px(80))
            })
        }
        for (row in 0 until 3) {
            val rowLayout = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            for (col in 0 until 3) {
                val idx = row * 3 + col
                if (idx < items.size) {
                    rowLayout.addView(cell(items[idx]))
                } else {
                    rowLayout.addView(
                        FrameLayout(this),
                        LinearLayout.LayoutParams(px(CELL), px(CELL))
                    )
                }
            }
            grid.addView(rowLayout)
        }
        dots.text = (0 until pageCount()).joinToString(" ") { if (it == page) "●" else "○" }
    }

    private fun cell(entry: AppEntry): LinearLayout {
        val fav = AppCatalog.isFavorite(this, entry)
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(px(4), px(6), px(4), px(2))
            isClickable = true
            isLongClickable = true
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = px(18).toFloat()
                setColor(Color.argb(38, 255, 255, 255))
            }
            layoutParams = LinearLayout.LayoutParams(px(CELL), px(CELL)).apply {
                setMargins(px(4), px(4), px(4), px(4))
            }
            addView(
                ImageView(this@MaruLauncherActivity).apply {
                    try {
                        setImageDrawable(entryIcon(entry))
                    } catch (e: Throwable) {
                        DiagLog.add("アイコン取得失敗: ${entry.label}: ${e.message}")
                    }
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    contentDescription = entry.label
                },
                LinearLayout.LayoutParams(px(58), px(58))
            )
            addView(TextView(this@MaruLauncherActivity).apply {
                text = (if (fav) "♥" else "") + entry.label
                setTextColor(Color.WHITE)
                textSize = px(22) / resources.displayMetrics.scaledDensity
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            setOnClickListener {
                if (AppCatalog.autoBubble(this@MaruLauncherActivity)) {
                    RoundBubble.show(this@MaruLauncherActivity, "アプリ起動時")
                }
                val ok = AppCatalog.launchAppToRound(this@MaruLauncherActivity, entry, "ランチャー")
                if (!ok) {
                    Toast.makeText(
                        this@MaruLauncherActivity,
                        "${entry.label} を起動できなかったよ",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
            setOnLongClickListener {
                val nowFav = AppCatalog.toggleFavorite(this@MaruLauncherActivity, entry)
                Toast.makeText(
                    this@MaruLauncherActivity,
                    if (nowFav) "♥ ${entry.label} をお気に入りにしたよ"
                    else "${entry.label} のお気に入りを外したよ",
                    Toast.LENGTH_SHORT
                ).show()
                reloadApps()
                true
            }
        }
    }

    private fun entryIcon(entry: AppEntry) =
        packageManager.getActivityIcon(
            android.content.ComponentName(entry.pkg, entry.cls)
        )

    private fun updateSizeToggle() {
        if (::sizeToggle.isInitialized) {
            sizeToggle.text = "表示: ${AppCatalog.squareModeLabel(this)} ⇄"
        }
    }

    private fun updateClock() {
        if (::clock.isInitialized) {
            clock.text = SimpleDateFormat("HH:mm", Locale.JAPAN).format(Date())
        }
    }

    private fun px(value: Int): Int = (value * scale).toInt().coerceAtLeast(1)

    companion object {
        const val EXTRA_SOURCE = "source"
        private const val PAGE_SIZE = 9
        private const val CELL = 104
    }
}
