package jp.maruclaude.diagnostic

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.os.BatteryManager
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
 * v4 丸画面ランチャー本体。丸画面 (466x466の円) で動く前提。
 * - アイコン+名前を3x3グリッド、左右スワイプでページ切替、ドットで位置表示
 * - お気に入りが先頭に来る。アイコン長押しでお気に入り登録/解除
 * - 上部に小型Jollyと時計とバッテリー残量。時計部分の長押しで閉じる
 * v2.0: スワイプ成立時に子ViewへACTION_CANCELを送って長押し誤爆を防ぐ。
 * お気に入りのみ表示設定とアイコンキャッシュに対応。
 * サイズは実ピクセル基準 (466pxを1.0として比例) なので密度に依存しない。
 */
class MaruLauncherActivity : Activity() {

    private var apps: List<AppEntry> = emptyList()
    private var page = 0
    private var scale = 1f
    private lateinit var grid: LinearLayout
    private lateinit var dots: TextView
    private lateinit var sizeChip: TextView
    private lateinit var clock: TextView
    private lateinit var battery: TextView
    private val iconCache = mutableMapOf<String, Drawable>()
    private val handler = Handler(Looper.getMainLooper())
    private val clockTick = object : Runnable {
        override fun run() {
            updateClock()
            handler.postDelayed(this, 10_000)
        }
    }

    private var downX = 0f
    private var downY = 0f
    private var swipeCancelSent = false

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
        battery = TextView(this).apply {
            setTextColor(Color.rgb(180, 220, 205))
            textSize = px(24) / resources.displayMetrics.scaledDensity
            setPadding(px(10), 0, 0, 0)
        }
        header.addView(battery)
        column.addView(header)

        grid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, px(6), 0, 0)
        }
        column.addView(grid)

        // フッター: ページドット + 全画面/四角(329)のワンタップ切替チップ (v2.2)
        val footerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, px(4), 0, 0)
        }
        dots = TextView(this).apply {
            setTextColor(Color.rgb(180, 220, 205))
            textSize = px(24) / resources.displayMetrics.scaledDensity
            gravity = Gravity.CENTER
        }
        footerRow.addView(dots)
        sizeChip = TextView(this).apply {
            textSize = px(20) / resources.displayMetrics.scaledDensity
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(px(14), px(4), px(14), px(4))
            isClickable = true
            setOnClickListener {
                val next = !AppCatalog.squareMode(this@MaruLauncherActivity)
                AppCatalog.setSquareMode(this@MaruLauncherActivity, next)
                updateSizeChip()
            }
        }
        footerRow.addView(
            sizeChip,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(px(14), 0, 0, 0) }
        )
        column.addView(footerRow)
        updateSizeChip()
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
        updateSizeChip()
        updateClock()
    }

    override fun onResume() {
        super.onResume()
        DiagLog.add("MaruLauncher onResume displayId=${display?.displayId} page=$page")
        // QSタイル/通知経由など launchLauncher を通らない経路でもバブルを出す
        RoundBubble.ensureForLaunch(this, "ランチャー表示時")
        reloadApps()
        updateSizeChip()
        handler.removeCallbacks(clockTick)
        handler.post(clockTick)
    }

    override fun onPause() {
        handler.removeCallbacks(clockTick)
        DiagLog.add("MaruLauncher onPause displayId=${display?.displayId}")
        super.onPause()
    }

    /**
     * 左右スワイプでページ切替。
     * スワイプと判定した時点で子ViewへACTION_CANCELを送り、アイコンの
     * 長押し (お気に入り) や押下状態が誤爆しないようにする。
     */
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                swipeCancelSent = false
            }
            MotionEvent.ACTION_MOVE -> {
                if (swipeCancelSent) return true
                val dx = ev.x - downX
                val dy = ev.y - downY
                if (kotlin.math.abs(dx) > px(24) &&
                    kotlin.math.abs(dx) > kotlin.math.abs(dy)
                ) {
                    val cancel = MotionEvent.obtain(ev).apply {
                        action = MotionEvent.ACTION_CANCEL
                    }
                    super.dispatchTouchEvent(cancel)
                    cancel.recycle()
                    swipeCancelSent = true
                    return true
                }
            }
            MotionEvent.ACTION_UP -> {
                val dx = ev.x - downX
                val dy = ev.y - downY
                if (kotlin.math.abs(dx) > px(70) &&
                    kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.5f
                ) {
                    movePage(if (dx < 0) 1 else -1)
                    return true // クリックにしない
                }
                if (swipeCancelSent) return true
            }
            MotionEvent.ACTION_CANCEL -> {
                if (swipeCancelSent) return true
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
        val all = AppCatalog.loadApps(this)
        apps = if (AppCatalog.favoritesOnly(this)) {
            val favs = AppCatalog.favorites(this)
            all.filter { it.key in favs }
        } else {
            all
        }
        page = page.coerceIn(0, pageCount() - 1)
        if (::grid.isInitialized) renderPage()
    }

    private fun renderPage() {
        grid.removeAllViews()
        val start = page * PAGE_SIZE
        val items = apps.drop(start).take(PAGE_SIZE)
        if (items.isEmpty()) {
            grid.addView(TextView(this).apply {
                text = if (AppCatalog.favoritesOnly(this@MaruLauncherActivity)) {
                    "お気に入りがまだないよ\n長押し♥で登録してね"
                } else {
                    "アプリが見つからないよ"
                }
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
                // バブル表示/最前面化は launchAppToRound 内で起動前に行う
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
        updateSizeChip()
                true
            }
        }
    }

    private fun entryIcon(entry: AppEntry): Drawable =
        iconCache.getOrPut(entry.key) {
            packageManager.getActivityIcon(
                android.content.ComponentName(entry.pkg, entry.cls)
            )
        }

    private fun updateSizeChip() {
        if (!::sizeChip.isInitialized) return
        val square = AppCatalog.squareMode(this)
        sizeChip.text = if (square) "四角 329" else "全画面"
        sizeChip.setTextColor(if (square) Color.WHITE else Color.rgb(200, 232, 220))
        sizeChip.background = GradientDrawable().apply {
            cornerRadius = px(16).toFloat()
            setColor(if (square) Color.rgb(46, 125, 96) else Color.rgb(28, 66, 58))
            setStroke(
                px(2).coerceAtLeast(1),
                if (square) Color.rgb(165, 235, 205) else Color.rgb(95, 150, 138)
            )
        }
    }

    private fun updateClock() {
        if (::clock.isInitialized) {
            clock.text = SimpleDateFormat("HH:mm", Locale.JAPAN).format(Date())
        }
        if (::battery.isInitialized) {
            val level = try {
                val bm = getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
                bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
            } catch (_: Throwable) {
                -1
            }
            battery.text = if (level in 0..100) "$level%" else ""
        }
    }

    private fun px(value: Int): Int = (value * scale).toInt().coerceAtLeast(1)

    companion object {
        const val EXTRA_SOURCE = "source"
        private const val PAGE_SIZE = 9
        private const val CELL = 104
    }
}
