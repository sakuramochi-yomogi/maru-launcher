package jp.maruclaude.diagnostic

import android.Manifest
import android.app.Activity
import android.app.ActivityOptions
import android.app.ActivityManager
import android.content.ClipData
import android.content.ComponentName
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Display
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

/**
 * メイン画面 (まるランチャー 1.1)。
 * デザインは Astryx (Matchaテーマ) のトークンとコンポーネント指針を
 * AndroidネイティブViewへ翻訳したもの:
 * - 余白は4dp刻みの spacing スケール (ページ16 / カード内16 / 項目間12〜16)
 * - 角丸は radius-container=12 (カード・ボタン)、バッジは radius-full
 * - 色は意味役割で使い分け: 深緑=primary、クリーム=surface、
 *   抹茶色=accent、緑=success、橙=warning
 * - Switchは「ラベル左・スイッチ右 (spread)」で即時反映、行の高さは56dp以上
 * - バッジは状態表示だけに絞る (推奨 / 完了 / 未設定)
 * - カードは独立して触れるもの (権限カード) だけに使い、
 *   設定は1枚のカードに区切り線でまとめる (SwitchSettingsPanel方式)
 */
class MainActivity : Activity() {

    // Astryxトークン翻訳 (Matcha系パレット + 既存の深緑/クリーム)
    private object T {
        val bg = Color.parseColor("#F3F0E2")          // background-body (クリーム)
        val surface = Color.parseColor("#FFFDF4")     // background-card
        val primary = Color.parseColor("#102A26")     // 深緑 (音声画面と統一)
        val onPrimary = Color.parseColor("#FFF6DC")
        val accent = Color.parseColor("#5F7A3A")      // 抹茶色
        val accentMuted = Color.parseColor("#E4EAD2")
        val textPrimary = Color.parseColor("#1C2A24")
        val textSecondary = Color.parseColor("#5A6B60")
        val border = Color.parseColor("#D8DCC8")
        val success = Color.parseColor("#2E7D32")
        val successMuted = Color.parseColor("#DDEBD8")
        val warning = Color.parseColor("#9A5B00")
        val warningMuted = Color.parseColor("#F5E3C2")
        const val radiusContainer = 12                // --radius-container
        const val radiusElement = 8                   // --radius-element
    }

    private lateinit var displayManager: DisplayManager
    private lateinit var reportView: TextView
    private lateinit var launchButtons: LinearLayout
    private lateinit var appButtons: LinearLayout
    private lateinit var boundsCheck: CheckBox
    private lateinit var setupContainer: LinearLayout
    private lateinit var devLayout: LinearLayout
    private lateinit var devToggle: Button
    private lateinit var bubbleSwitch: Switch
    private lateinit var autoBubbleSwitch: Switch
    private lateinit var autoCopySwitch: Switch
    private lateinit var notifSwitch: Switch
    private lateinit var segFull: TextView
    private lateinit var segSquare: TextView
    private var report: String = ""
    private var syncing = false
    private var setupExpanded: Boolean? = null

    private val listener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {
            DiagLog.add("onDisplayAdded displayId=$displayId ${describeBrief(displayId)}")
            refresh()
        }

        override fun onDisplayRemoved(displayId: Int) {
            DiagLog.add("onDisplayRemoved displayId=$displayId")
            refresh()
        }

        override fun onDisplayChanged(displayId: Int) {
            DiagLog.add("onDisplayChanged displayId=$displayId ${describeBrief(displayId)}")
            refresh()
        }
    }

    private fun describeBrief(displayId: Int): String {
        val d = try {
            displayManager.getDisplay(displayId)
        } catch (_: Throwable) {
            null
        } ?: return "(getDisplay=null)"
        return "name=${d.name} state=${d.state} flags=0x${d.flags.toString(16)}"
    }

    /** 推奨デフォルトを初回だけ適用する。ユーザーがOFFにしたら尊重する。 */
    private fun applyRecommendedDefaults() {
        val prefs = AppCatalog.prefs(this)
        if (!prefs.getBoolean("defaults_applied_v11", false)) {
            AppCatalog.setAutoBubble(this, true)
            AppCatalog.setAutoCopyVoice(this, true)
            prefs.edit()
                .putBoolean(AppCatalog.KEY_NOTIFICATION_ON, true)
                .putBoolean("defaults_applied_v11", true)
                .apply()
            DiagLog.add("推奨デフォルトを適用した (自動表示/自動コピー/常駐通知=ON)")
        }
        maybePostNotification()
    }

    /** 常駐通知がONで通知許可があれば出す (許可直後の自動表示用)。 */
    private fun maybePostNotification() {
        if (LauncherNotification.isOn(this) && !LauncherNotification.isPosted() &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            LauncherNotification.post(this)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        DiagLog.init(this)
        displayManager = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        applyRecommendedDefaults()
        DiagLog.add(
            "MainActivity onCreate displayId=${display?.displayId} " +
                "window=${windowSize()} config=${configSummary(resources.configuration)}"
        )

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(20), dp(16), dp(24))
            setBackgroundColor(T.bg)
        }

        // ---------- 見出し ----------
        root.addView(TextView(this).apply {
            text = "まるランチャー"
            textSize = 24f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(T.textPrimary)
        })
        root.addView(TextView(this).apply {
            text = "閉じたまま、丸画面でアプリを開く"
            textSize = 13f
            setTextColor(T.textSecondary)
            setPadding(0, dp(2), 0, dp(16))
        })

        // ---------- 主役: 起動ボタン ----------
        root.addView(primaryLaunchButton())
        root.addView(TextView(this).apply {
            text = "押したら本体を閉じて、指紋認証してね"
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(T.textSecondary)
            setPadding(0, dp(8), 0, dp(12))
        })
        root.addView(voiceButton())

        // ---------- セットアップ (権限カード) ----------
        root.addView(sectionTitle("セットアップ"))
        setupContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(setupContainer)

        // ---------- 設定 (1枚カード + スイッチ) ----------
        root.addView(sectionTitle("設定"))
        root.addView(settingsCard())

        // ---------- 使い方 (3行だけ) ----------
        root.addView(sectionTitle("使い方"))
        root.addView(card().apply {
            addView(usageRow("👆", "Jollyボタン タップ = 戻る"))
            addView(divider())
            addView(usageRow("✋", "Jollyボタン 長押し = ランチャー"))
            addView(divider())
            addView(usageRow("🎤", "話す → 文字がコピーされる → 貼り付け"))
        })

        // ---------- 開発者向け診断 (折りたたみ) ----------
        root.addView(sectionTitle("開発者向け"))
        devToggle = secondaryButton("開発者向け診断を開く").apply {
            setOnClickListener {
                val open = devLayout.visibility != View.VISIBLE
                devLayout.visibility = if (open) View.VISIBLE else View.GONE
                text = if (open) "開発者向け診断を閉じる" else "開発者向け診断を開く"
            }
        }
        root.addView(devToggle)
        devLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        root.addView(devLayout)
        buildDevSection(devLayout)

        setContentView(ScrollView(this).apply {
            setBackgroundColor(T.bg)
            addView(root)
        })
        displayManager.registerDisplayListener(listener, null)
        populateAppButtons()
        refresh()
    }

    // ================= 部品 =================

    private fun rounded(fill: Int, radiusDp: Int, stroke: Int? = null) =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(fill)
            if (stroke != null) setStroke(dp(1), stroke)
        }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(T.surface, T.radiusContainer, T.border)
        setPadding(dp(16), dp(8), dp(16), dp(8))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(12) }
    }

    private fun divider() = View(this).apply {
        setBackgroundColor(T.border)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(1)
        )
    }

    private fun sectionTitle(text: String) = TextView(this).apply {
        this.text = text
        textSize = 17f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        setTextColor(T.textPrimary)
        setPadding(0, dp(20), 0, dp(8))
    }

    private fun badge(label: String, fill: Int, fg: Int) = TextView(this).apply {
        text = label
        textSize = 11f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        setTextColor(fg)
        background = rounded(fill, 999)
        setPadding(dp(8), dp(2), dp(8), dp(2))
    }

    /** 最上部の大きな起動ボタン (primary)。 */
    private fun primaryLaunchButton(): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(T.primary, T.radiusContainer)
            setPadding(dp(20), dp(18), dp(20), dp(18))
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener {
                val ok = AppCatalog.launchLauncher(this@MainActivity, "メイン画面ボタン")
                Toast.makeText(
                    this@MainActivity,
                    if (ok) "出したよ。本体を閉じて指紋認証してね"
                    else "出せなかった。開発者向け診断のログを見てね",
                    Toast.LENGTH_LONG
                ).show()
                refresh()
            }
        }
        row.addView(ImageView(this).apply {
            setImageResource(R.drawable.maru_jolly_chibi)
            layoutParams = LinearLayout.LayoutParams(dp(56), dp(56))
        })
        row.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), 0, 0, 0)
            addView(TextView(this@MainActivity).apply {
                text = "丸画面ランチャーを起動"
                textSize = 20f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(T.onPrimary)
            })
            addView(TextView(this@MainActivity).apply {
                text = "アプリ一覧が丸画面に出るよ"
                textSize = 13f
                setTextColor(T.accentMuted)
                setPadding(0, dp(2), 0, 0)
            })
        })
        return row
    }

    /** 中サイズの音声入力ボタン (secondary)。 */
    private fun voiceButton(): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(T.surface, T.radiusContainer, T.border)
            setPadding(dp(20), dp(14), dp(20), dp(14))
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener {
                val ok = AppCatalog.launchVoice(this@MainActivity, "メイン画面ボタン")
                Toast.makeText(
                    this@MainActivity,
                    if (ok) "出したよ。本体を閉じて指紋認証してね"
                    else "出せなかった。開発者向け診断のログを見てね",
                    Toast.LENGTH_LONG
                ).show()
                refresh()
            }
        }
        row.addView(TextView(this).apply {
            text = "🎤"
            textSize = 24f
        })
        row.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, 0, 0)
            addView(TextView(this@MainActivity).apply {
                text = "音声入力を起動"
                textSize = 17f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(T.textPrimary)
            })
            addView(TextView(this@MainActivity).apply {
                text = "話した言葉が文字になってコピーされる"
                textSize = 13f
                setTextColor(T.textSecondary)
                setPadding(0, dp(2), 0, 0)
            })
        })
        return row
    }

    private fun secondaryButton(label: String) = Button(this).apply {
        text = label
        textSize = 15f
        isAllCaps = false
        setTextColor(T.primary)
        background = rounded(T.surface, T.radiusElement, T.border)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(52)
        ).apply { bottomMargin = dp(8) }
    }

    private fun usageRow(icon: String, label: String): View =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(10))
            addView(TextView(this@MainActivity).apply {
                text = icon
                textSize = 18f
                layoutParams = LinearLayout.LayoutParams(dp(36), LinearLayout.LayoutParams.WRAP_CONTENT)
            })
            addView(TextView(this@MainActivity).apply {
                text = label
                textSize = 15f
                setTextColor(T.textPrimary)
            })
        }

    // ================= セットアップ =================

    private fun a11yDone() = MaruAccessibilityService.instance != null
    private fun overlayDone() = Settings.canDrawOverlays(this)
    private fun micDone() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED
    private fun setupReady() = a11yDone() && overlayDone()

    private fun rebuildSetup() {
        if (!::setupContainer.isInitialized) return
        setupContainer.removeAllViews()
        val ready = setupReady()
        val expanded = setupExpanded ?: !ready
        if (ready && !expanded) {
            // 準備OK: 小さく畳む
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = rounded(T.successMuted, T.radiusContainer)
                setPadding(dp(16), dp(12), dp(16), dp(12))
                isClickable = true
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(12) }
                setOnClickListener {
                    setupExpanded = true
                    rebuildSetup()
                }
            }
            row.addView(TextView(this).apply {
                text = "✓ 準備OK"
                textSize = 16f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(T.success)
                layoutParams = LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                )
            })
            row.addView(TextView(this).apply {
                text = "設定を見る ›"
                textSize = 13f
                setTextColor(T.textSecondary)
            })
            setupContainer.addView(row)
            return
        }
        setupContainer.addView(permissionCard(
            icon = "↩",
            title = "戻るボタン",
            desc = "ユーザー補助で「まるランチャー 戻るボタン」をON",
            extra = "灰色で押せないときは 設定→アプリ→まるランチャー→︙→「制限付き設定を許可」",
            done = a11yDone(),
            optional = false
        ) {
            DiagLog.add("ユーザー補助設定を開いた 有効=${a11yDone()}")
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        setupContainer.addView(permissionCard(
            icon = "🫧",
            title = "Jollyボタン表示",
            desc = "「他のアプリの上に表示」を許可",
            extra = null,
            done = overlayDone(),
            optional = false
        ) {
            DiagLog.add("オーバーレイ許可設定を開いた canDraw=${overlayDone()}")
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
            )
        })
        setupContainer.addView(permissionCard(
            icon = "🎤",
            title = "マイク",
            desc = "音声入力を使うときだけ",
            extra = null,
            done = micDone(),
            optional = true
        ) {
            DiagLog.add("メイン画面からマイク許可を求めた")
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 3)
        })
        if (ready) {
            setupContainer.addView(TextView(this).apply {
                text = "✓ 準備OK　畳む ›"
                textSize = 14f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(T.success)
                gravity = Gravity.CENTER
                setPadding(0, dp(4), 0, dp(8))
                isClickable = true
                setOnClickListener {
                    setupExpanded = false
                    rebuildSetup()
                }
            })
        }
    }

    private fun permissionCard(
        icon: String,
        title: String,
        desc: String,
        extra: String?,
        done: Boolean,
        optional: Boolean,
        onTap: () -> Unit
    ): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(T.surface, T.radiusContainer, T.border)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
            setOnClickListener { onTap() }
        }
        card.addView(TextView(this).apply {
            text = if (done) "✓" else icon
            textSize = 22f
            gravity = Gravity.CENTER
            setTextColor(if (done) T.success else T.accent)
            background = rounded(
                if (done) T.successMuted else T.accentMuted, 999
            )
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
        })
        card.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, dp(8), 0)
            layoutParams = LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
            )
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(TextView(this@MainActivity).apply {
                    text = title
                    textSize = 16f
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    setTextColor(T.textPrimary)
                    setPadding(0, 0, dp(8), 0)
                })
                if (optional) addView(badge("任意", T.accentMuted, T.accent))
            })
            addView(TextView(this@MainActivity).apply {
                text = desc
                textSize = 13f
                setTextColor(T.textSecondary)
                setPadding(0, dp(2), 0, 0)
            })
            if (extra != null && !done) {
                addView(TextView(this@MainActivity).apply {
                    text = extra
                    textSize = 12f
                    setTextColor(T.warning)
                    setPadding(0, dp(4), 0, 0)
                })
            }
        })
        card.addView(
            if (done) badge("✓ 完了", T.successMuted, T.success)
            else badge("未設定 ›", T.warningMuted, T.warning)
        )
        return card
    }

    // ================= 設定 =================

    private fun settingsCard(): View {
        val card = card()
        bubbleSwitch = Switch(this)
        card.addView(switchRow(
            "Jollyボタンを表示", "丸画面の隅に浮かぶ戻るボタン",
            recommended = false, switch = bubbleSwitch
        ) { on ->
            val showing = if (on) RoundBubble.show(this, "メイン画面スイッチ")
            else {
                RoundBubble.hide(this, "メイン画面スイッチ"); false
            }
            if (on && !showing) {
                Toast.makeText(
                    this, "出せなかった。上のセットアップを確認してね",
                    Toast.LENGTH_LONG
                ).show()
            }
            refresh()
        })
        card.addView(divider())
        autoBubbleSwitch = Switch(this)
        card.addView(switchRow(
            "Jollyボタンを自動で出す", "ランチャーを開いたとき一緒に出す",
            recommended = true, switch = autoBubbleSwitch
        ) { on -> AppCatalog.setAutoBubble(this, on) })
        card.addView(divider())
        autoCopySwitch = Switch(this)
        card.addView(switchRow(
            "話した言葉を自動コピー", "音声入力の結果をすぐ貼れるように",
            recommended = true, switch = autoCopySwitch
        ) { on -> AppCatalog.setAutoCopyVoice(this, on) })
        card.addView(divider())
        notifSwitch = Switch(this)
        card.addView(switchRow(
            "常駐通知", "通知タップでランチャーを開く",
            recommended = true, switch = notifSwitch
        ) { on ->
            if (on && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                DiagLog.add("常駐通知ON前に通知許可を求めた")
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
            }
            LauncherNotification.setOn(this, on)
            refresh()
        })
        card.addView(divider())
        card.addView(displaySizeRow())
        return card
    }

    /** Astryx Switch の spread 配置: ラベル左・スイッチ右、説明は1行。 */
    private fun switchRow(
        title: String,
        desc: String,
        recommended: Boolean,
        switch: Switch,
        onChange: (Boolean) -> Unit
    ): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(56)
            setPadding(0, dp(8), 0, dp(8))
        }
        row.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
            )
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(TextView(this@MainActivity).apply {
                    text = title
                    textSize = 16f
                    setTextColor(T.textPrimary)
                    setPadding(0, 0, dp(8), 0)
                })
                if (recommended) addView(badge("推奨", T.accentMuted, T.accent))
            })
            addView(TextView(this@MainActivity).apply {
                text = desc
                textSize = 13f
                setTextColor(T.textSecondary)
                setPadding(0, dp(2), 0, 0)
            })
        })
        switch.setOnCheckedChangeListener { _, checked ->
            if (!syncing) onChange(checked)
        }
        row.addView(switch)
        row.setOnClickListener { switch.toggle() }
        return row
    }

    private fun displaySizeRow(): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(56)
            setPadding(0, dp(8), 0, dp(8))
        }
        row.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
            )
            addView(TextView(this@MainActivity).apply {
                text = "アプリの表示サイズ"
                textSize = 16f
                setTextColor(T.textPrimary)
            })
            addView(TextView(this@MainActivity).apply {
                text = "四角は四隅まで見えるけど小さめ"
                textSize = 13f
                setTextColor(T.textSecondary)
                setPadding(0, dp(2), 0, 0)
            })
        })
        val seg = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = rounded(T.accentMuted, 999)
            setPadding(dp(3), dp(3), dp(3), dp(3))
        }
        segFull = segmentLabel("全画面") {
            AppCatalog.setSquareMode(this, false); refresh()
        }
        segSquare = segmentLabel("四角") {
            AppCatalog.setSquareMode(this, true); refresh()
        }
        seg.addView(segFull)
        seg.addView(segSquare)
        row.addView(seg)
        return row
    }

    private fun segmentLabel(label: String, onTap: () -> Unit) =
        TextView(this).apply {
            text = label
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(6), dp(14), dp(6))
            isClickable = true
            setOnClickListener { onTap() }
        }

    private fun updateSegmented() {
        if (!::segFull.isInitialized) return
        val square = AppCatalog.squareMode(this)
        for ((view, selected) in listOf(segFull to !square, segSquare to square)) {
            view.background = if (selected) rounded(T.primary, 999) else null
            view.setTextColor(if (selected) T.onPrimary else T.textSecondary)
            view.typeface = if (selected)
                Typeface.create(Typeface.DEFAULT, Typeface.BOLD) else Typeface.DEFAULT
        }
    }

    // ================= ライフサイクル =================

    override fun onResume() {
        super.onResume()
        DiagLog.add(
            "MainActivity onResume displayId=${display?.displayId} window=${windowSize()}"
        )
        maybePostNotification()
        if (::reportView.isInitialized) refresh()
    }

    override fun onPause() {
        DiagLog.add("MainActivity onPause displayId=${display?.displayId}")
        super.onPause()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        DiagLog.add(
            "MainActivity onConfigurationChanged displayId=${display?.displayId} " +
                "window=${windowSize()} config=${configSummary(newConfig)}"
        )
        if (::reportView.isInitialized) refresh()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        DiagLog.add(
            "権限結果 request=$requestCode " +
                permissions.indices.joinToString(", ") {
                    "${permissions[it]}=${grantResults.getOrNull(it) == PackageManager.PERMISSION_GRANTED}"
                }
        )
        maybePostNotification()
        refresh()
    }

    override fun onDestroy() {
        DiagLog.add("MainActivity onDestroy")
        displayManager.unregisterDisplayListener(listener)
        super.onDestroy()
    }

    private fun windowSize(): String {
        val m = resources.displayMetrics
        return "${m.widthPixels}x${m.heightPixels}"
    }

    private fun configSummary(c: Configuration): String =
        "orientation=${c.orientation} screen=${c.screenWidthDp}x${c.screenHeightDp}dp " +
            "smallest=${c.smallestScreenWidthDp}dp densityDpi=${c.densityDpi} " +
            "uiMode=0x${c.uiMode.toString(16)}"

    private fun section(text: String) = TextView(this).apply {
        this.text = text
        textSize = 17f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(T.textPrimary)
        setPadding(0, dp(16), 0, dp(4))
    }

    private fun note(text: String) = TextView(this).apply {
        this.text = text
        textSize = 13f
        setTextColor(T.textSecondary)
        setPadding(0, dp(2), 0, dp(6))
    }

    private fun refresh() {
        if (!::reportView.isInitialized) return
        report = Diagnostics.buildReport(this, display?.displayId)
        reportView.text = report
        rebuildSetup()
        syncing = true
        if (::bubbleSwitch.isInitialized) bubbleSwitch.isChecked = RoundBubble.isShowing()
        if (::autoBubbleSwitch.isInitialized)
            autoBubbleSwitch.isChecked = AppCatalog.autoBubble(this)
        if (::autoCopySwitch.isInitialized)
            autoCopySwitch.isChecked = AppCatalog.autoCopyVoice(this)
        if (::notifSwitch.isInitialized)
            notifSwitch.isChecked = LauncherNotification.isOn(this)
        if (::boundsCheck.isInitialized)
            boundsCheck.isChecked = AppCatalog.squareMode(this)
        syncing = false
        updateSegmented()

        launchButtons.removeAllViews()
        val visible = displayManager.displays
            .map { it.displayId }
            .filter { it != Display.DEFAULT_DISPLAY }
        for (id in visible) {
            launchButtons.addView(Button(this).apply {
                text = "見えている displayId=$id へ丸画面テストを起動"
                setOnClickListener { launchTo(id) }
            })
        }
        for (id in 1..4) {
            if (id in visible) continue
            launchButtons.addView(Button(this).apply {
                text = "見えていない displayId=$id へ強制起動を試す"
                setOnClickListener { launchTo(id) }
            })
        }
    }

    /** 従来の診断・実験機能。機能は消さず、ここにまとめる。 */
    private fun buildDevSection(dev: LinearLayout) {
        dev.addView(note(
            "不具合の切り分け用です。通常の利用では開く必要はありません。"
        ))
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(Button(this).apply {
            text = "再読み込み"
            setOnClickListener {
                DiagLog.add("手動再読み込み displayId=${display?.displayId} window=${windowSize()}")
                refresh()
            }
        })
        actions.addView(Button(this).apply {
            text = "コピー"
            setOnClickListener { copyReport() }
        })
        actions.addView(Button(this).apply {
            text = "共有"
            setOnClickListener { shareReport() }
        })
        actions.addView(Button(this).apply {
            text = "ログ消去"
            setOnClickListener {
                DiagLog.clear()
                refresh()
            }
        })
        dev.addView(actions)
        dev.addView(Button(this).apply {
            text = "ログだけコピー (直近30行)"
            setOnClickListener { copyRecentLog() }
        })
        dev.addView(Button(this).apply {
            text = "戻るを実行 (テスト)"
            setOnClickListener {
                val ok = MaruAccessibilityService.performBack("メイン画面テスト")
                Toast.makeText(
                    this@MainActivity,
                    if (ok) "戻るを実行しました" else "戻るを実行できませんでした。ユーザー補助がONか確認してください",
                    Toast.LENGTH_SHORT
                ).show()
                refresh()
            }
        })
        dev.addView(Button(this).apply {
            text = "ホームを実行 (テスト)"
            setOnClickListener {
                val ok = MaruAccessibilityService.performHome("メイン画面テスト")
                Toast.makeText(
                    this@MainActivity,
                    if (ok) "ホームを実行しました" else "ホームを実行できませんでした。ユーザー補助がONか確認してください",
                    Toast.LENGTH_SHORT
                ).show()
                refresh()
            }
        })

        dev.addView(section("丸画面テストの起動先"))
        dev.addView(note(
            "見えている非デフォルト画面に加え、見えていないid=1..4へも" +
                "launchDisplayId指定で強制起動を試します。押したら本体を閉じて丸画面を見てください。"
        ))
        launchButtons = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        dev.addView(launchButtons)

        dev.addView(section("他のアプリを丸画面へ強制起動"))
        dev.addView(note(
            "起動できるアプリ一覧です。タップで丸画面へ起動、長押しでお気に入り登録/解除。" +
                "表示サイズは上の設定 (全画面/四角) に従います。"
        ))
        boundsCheck = CheckBox(this).apply {
            text = "四角表示にする (中央329、参考アプリ方式)"
            isChecked = AppCatalog.squareMode(this@MainActivity)
            setOnCheckedChangeListener { _, checked ->
                if (!syncing) {
                    AppCatalog.setSquareMode(this@MainActivity, checked)
                    refresh()
                }
            }
        }
        dev.addView(boundsCheck)
        dev.addView(Button(this).apply {
            text = "アプリ一覧を再読み込み"
            setOnClickListener {
                populateAppButtons()
                refresh()
            }
        })
        appButtons = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        dev.addView(appButtons)

        dev.addView(section("ZTE系システムアプリを探す"))
        dev.addView(note(
            "サブ画面担当アプリと、その入口 (exportedな部品) を列挙します。" +
                "追加権限なし。数秒かかることがあります。"
        ))
        dev.addView(Button(this).apply {
            text = "システムアプリを調べる"
            setOnClickListener {
                isEnabled = false
                text = "調べ中…"
                Thread {
                    SystemScan.run(this@MainActivity)
                    runOnUiThread {
                        isEnabled = true
                        text = "システムアプリを調べる"
                        refresh()
                    }
                }.start()
            }
        })

        dev.addView(section("通知テスト (任意: 通知許可)"))
        dev.addView(note(
            "アクションボタン付き通知を出します。丸画面に出るか、ボタンが効くか見るためです。"
        ))
        dev.addView(Button(this).apply {
            text = "通知許可を求める"
            setOnClickListener {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
            }
        })
        dev.addView(Button(this).apply {
            text = "テスト通知を出す"
            setOnClickListener {
                NotificationTest.post(this@MainActivity)
                refresh()
            }
        })

        dev.addView(section("メディアセッションテスト (任意: 通知許可)"))
        dev.addView(note(
            "Jollyをアルバムアートにした再生中通知を出します。音は出ません。" +
                "丸画面の「音楽」に乗れるか、再生/次へが届くか見るためです。"
        ))
        dev.addView(Button(this).apply {
            text = "メディア通知を出す"
            setOnClickListener {
                MediaTest.post(this@MainActivity)
                refresh()
            }
        })

        dev.addView(section("メイン画面バブルテスト (任意: 他アプリの上に表示)"))
        dev.addView(note(
            "メイン画面側に小さなJollyバブルを浮かべる旧テストです。" +
                "ドラッグ移動、タップで記録、長押しで消えます。"
        ))
        dev.addView(Button(this).apply {
            text = "メイン画面Jollyバブルを出す / 消す"
            setOnClickListener {
                OverlayTest.toggle(this@MainActivity)
                refresh()
            }
        })

        reportView = TextView(this).apply {
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            setPadding(0, dp(12), 0, 0)
        }
        dev.addView(reportView)
    }

    /**
     * 起動可能アプリ一覧。お気に入り→名前順 (開発者向け診断内)。
     * タップで丸画面へ起動、長押しでお気に入り登録/解除。
     */
    private fun populateAppButtons() {
        appButtons.removeAllViews()
        val apps = AppCatalog.loadApps(this)
        val favCount = apps.count { AppCatalog.isFavorite(this, it) }
        DiagLog.add("アプリ一覧構築: ${apps.size}件 (お気に入り${favCount}件)")
        appButtons.addView(note(
            "起動可能アプリ ${apps.size}件 (お気に入り${favCount}件)。" +
                "長押しでお気に入り登録/解除できます。お気に入りはランチャーの先頭に来ます。"
        ))
        for (app in apps) {
            val fav = AppCatalog.isFavorite(this, app)
            appButtons.addView(Button(this).apply {
                text = "${if (fav) "♥ " else ""}${app.label} を丸画面へ\n(${app.pkg})"
                setOnClickListener { launchAppToRound(app.label, app.pkg, app.cls) }
                setOnLongClickListener {
                    val nowFav = AppCatalog.toggleFavorite(this@MainActivity, app)
                    Toast.makeText(
                        this@MainActivity,
                        if (nowFav) "♥ ${app.label} をお気に入りにしました"
                        else "${app.label} のお気に入りを外しました",
                        Toast.LENGTH_SHORT
                    ).show()
                    populateAppButtons()
                    true
                }
            })
        }
    }

    /** 他アプリのランチャーActivityを丸画面へ起動する (開発者向け診断用)。 */
    private fun launchAppToRound(label: String, pkg: String, cls: String) {
        val square = AppCatalog.squareMode(this)
        val mode = if (square) "表示=四角(中央329)" else "表示=全画面(466)"
        DiagLog.add("他アプリ起動試行: $label [$pkg/$cls] -> displayId=2 $mode")
        val intent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
            component = ComponentName(pkg, cls)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            val am = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            DiagLog.add(
                "isActivityStartAllowedOnDisplay($label, displayId=2)=" +
                    am.isActivityStartAllowedOnDisplay(this, 2, intent)
            )
        } catch (e: Throwable) {
            DiagLog.add("isActivityStartAllowedOnDisplay例外 ($label): ${e.javaClass.simpleName}: ${e.message}")
        }
        val options = ActivityOptions.makeBasic().setLaunchDisplayId(2)
        if (square) options.launchBounds = Rect(68, 68, 397, 397)
        try {
            startActivity(intent, options.toBundle())
            DiagLog.add(
                "他アプリstartActivity例外なし: $label ($mode)。" +
                    "実際に丸画面に出たかは目で確認してください"
            )
            Toast.makeText(
                this,
                "$label を丸画面へ起動しました。本体を閉じて指紋認証を通して見てください",
                Toast.LENGTH_LONG
            ).show()
        } catch (e: Throwable) {
            DiagLog.add(
                "他アプリstartActivity例外: $label ($mode): " +
                    "${e.javaClass.name}: ${e.message}"
            )
            Toast.makeText(this, "起動で例外: ${e.javaClass.simpleName}", Toast.LENGTH_LONG)
                .show()
        }
        refresh()
    }

    private fun launchTo(displayId: Int) {
        DiagLog.add("起動試行: launchDisplayId=$displayId")
        val intent = Intent(this, RoundActivity::class.java).apply {
            putExtra(RoundActivity.EXTRA_REQUESTED_DISPLAY_ID, displayId)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val options = ActivityOptions.makeBasic().setLaunchDisplayId(displayId)
        try {
            startActivity(intent, options.toBundle())
            DiagLog.add(
                "startActivity例外なし (displayId=$displayId)。" +
                    "実際に丸画面に出たかは目で確認してください"
            )
            Toast.makeText(
                this,
                "displayId=$displayId へ起動しました。本体を閉じて丸画面を見てください",
                Toast.LENGTH_LONG
            ).show()
        } catch (e: Throwable) {
            DiagLog.add(
                "startActivity例外 (displayId=$displayId): " +
                    "${e.javaClass.name}: ${e.message}"
            )
            Toast.makeText(this, "起動で例外: ${e.javaClass.simpleName}", Toast.LENGTH_LONG)
                .show()
        }
        refresh()
    }

    private fun copyRecentLog() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = "=== まるランチャー 起動ログ (直近30行) ===\n" + DiagLog.recent(30)
        cm.setPrimaryClip(ClipData.newPlainText("まるランチャーログ", text))
        Toast.makeText(this, "直近30行のログをコピーしました", Toast.LENGTH_SHORT).show()
    }

    private fun copyReport() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("まるランチャー診断レポート", report))
        Toast.makeText(this, "診断レポートをコピーしました", Toast.LENGTH_SHORT).show()
    }

    private fun shareReport() {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "まるランチャー診断レポート")
            putExtra(Intent.EXTRA_TEXT, report)
        }
        startActivity(Intent.createChooser(intent, "診断レポートを共有"))
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
