package jp.maruclaude.diagnostic

import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Point
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.SystemClock
import android.view.Display
import java.util.concurrent.ConcurrentHashMap

/** 起動可能アプリ1件分。 */
data class AppEntry(val label: String, val pkg: String, val cls: String) {
    val key: String get() = "$pkg/$cls"
}

/**
 * アプリ一覧・お気に入り・丸画面への起動をまとめた共通部品。
 * v3実機確認済み: launchDisplayId=2 で他アプリも丸画面に表示されタップも効く。
 * v2.0: 丸画面のdisplayIdは roundDisplayId() で解決する (実績のある2を優先し、
 * 無ければ丸い/正方形の非デフォルト画面を自動探索するフォールバック付き)。
 */
object AppCatalog {
    /** Libero Flipで実績のある丸画面displayId。まずこれを確認する。 */
    const val DEFAULT_ROUND_DISPLAY_ID = 2

    /** Museアプリのパッケージ名 (実機で起動確認済み)。音声送り先のデフォルト。 */
    const val DEFAULT_VOICE_TARGET_PACKAGE = "com.facebook.aura"
    const val DEFAULT_VOICE_TARGET_LABEL = "Muse"
    private const val PREFS = "maru_launcher"
    private const val KEY_FAVORITES = "favorites"
    const val KEY_NOTIFICATION_ON = "notification_on"
    private const val KEY_AUTO_BUBBLE = "auto_bubble"
    private const val KEY_AUTO_COPY_VOICE = "auto_copy_voice"
    private const val KEY_SQUARE_MODE = "square_mode"
    private const val KEY_VOLUME_KEY_LONG_PRESS = "volume_key_long_press"
    private const val KEY_SHAKE_GESTURE = "shake_gesture"
    private const val KEY_FAVORITES_ONLY = "favorites_only"
    private const val KEY_CLEAR_TASK_ON_LAUNCH = "clear_task_on_launch"
    private const val KEY_VOICE_TARGET_PKG = "voice_target_pkg"
    private const val KEY_VOICE_TARGET_CLS = "voice_target_cls"
    private const val KEY_VOICE_TARGET_LABEL = "voice_target_label"

    /**
     * 他アプリの表示サイズ設定 (旧・四角モード)。
     * 実機実験 (1.2〜1.3) で、launchBoundsによる四角指定は自作画面でも
     * 466x466のまま無視され、フリーフォーム指定も不可と確認済みのため、
     * 1.4で一般向けUIから切り替えを外し、通常起動は全画面固定にした。
     * この設定値は開発者向け診断の再検証用に残すだけで、通常起動では使わない。
     */
    fun squareMode(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SQUARE_MODE, false)

    fun setSquareMode(context: Context, square: Boolean) {
        prefs(context).edit().putBoolean(KEY_SQUARE_MODE, square).apply()
        DiagLog.add("表示サイズを${if (square) "四角(中央329)" else "全画面(466)"}にした")
    }

    /** 現在の表示サイズ設定を分かりやすい名前で返す。 */
    fun squareModeLabel(context: Context): String =
        if (squareMode(context)) "四角" else "全画面"

    /** ランチャー起動時に丸画面バブルも自動で出すか (デフォルトON)。 */
    fun autoBubble(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_BUBBLE, true)

    fun setAutoBubble(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_BUBBLE, on).apply()
        DiagLog.add("バブル自動表示を${if (on) "ON" else "OFF"}にした")
    }

    /** 音声認識完了時に自動でクリップボードへコピーするか (デフォルトON)。 */
    fun autoCopyVoice(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_COPY_VOICE, true)

    fun setAutoCopyVoice(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_COPY_VOICE, on).apply()
        DiagLog.add("音声認識の自動コピーを${if (on) "ON" else "OFF"}にした")
    }

    /**
     * 音量キー長押しで戻る/ランチャーするか (デフォルトON)。
     * PayPayや設定画面のようにJollyボタンが隠れるアプリ向けの代替手段。
     */
    fun volumeKeyLongPress(context: Context): Boolean =
        prefs(context).getBoolean(KEY_VOLUME_KEY_LONG_PRESS, true)

    fun setVolumeKeyLongPress(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(KEY_VOLUME_KEY_LONG_PRESS, on).apply()
        DiagLog.add("音量キー長押しを${if (on) "ON" else "OFF"}にした")
    }

    /**
     * 振る操作で戻る/ランチャーするか (デフォルトOFF)。
     * 誤爆しやすいので任意ON。ボタンが見えないアプリ用。
     */
    fun shakeGesture(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SHAKE_GESTURE, false)

    fun setShakeGesture(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(KEY_SHAKE_GESTURE, on).apply()
        DiagLog.add("振る操作を${if (on) "ON" else "OFF"}にした")
        // センサー登録はONのときだけにするため、サービスへ即時反映を頼む
        MaruAccessibilityService.instance?.refreshShakeSensor()
    }

    /** ランチャーにお気に入りだけ表示するか (デフォルトOFF=全アプリ)。 */
    fun favoritesOnly(context: Context): Boolean =
        prefs(context).getBoolean(KEY_FAVORITES_ONLY, false)

    fun setFavoritesOnly(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(KEY_FAVORITES_ONLY, on).apply()
        DiagLog.add("お気に入りのみ表示を${if (on) "ON" else "OFF"}にした")
    }

    /**
     * 他アプリ起動時に既存タスクをクリアするか (デフォルトOFF)。
     * メイン画面側に残った既存タスクを引き継いで真っ暗になるアプリ向け。
     * OFFでも、同じアプリを短時間に開き直した場合は自動でクリアして再試行する。
     */
    fun clearTaskOnLaunch(context: Context): Boolean =
        prefs(context).getBoolean(KEY_CLEAR_TASK_ON_LAUNCH, false)

    fun setClearTaskOnLaunch(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(KEY_CLEAR_TASK_ON_LAUNCH, on).apply()
        DiagLog.add("起動時にタスクをクリアを${if (on) "ON" else "OFF"}にした")
    }

    /** 音声入力の送り先アプリ。未設定ならMuse (com.facebook.aura)。 */
    fun voiceTarget(context: Context): AppEntry {
        val p = prefs(context)
        val pkg = p.getString(KEY_VOICE_TARGET_PKG, null)
        val label = p.getString(KEY_VOICE_TARGET_LABEL, null)
        return if (pkg.isNullOrBlank()) {
            AppEntry(DEFAULT_VOICE_TARGET_LABEL, DEFAULT_VOICE_TARGET_PACKAGE, "")
        } else {
            AppEntry(
                label?.takeIf { it.isNotBlank() } ?: pkg,
                pkg,
                p.getString(KEY_VOICE_TARGET_CLS, "") ?: ""
            )
        }
    }

    fun setVoiceTarget(context: Context, entry: AppEntry) {
        prefs(context).edit()
            .putString(KEY_VOICE_TARGET_PKG, entry.pkg)
            .putString(KEY_VOICE_TARGET_CLS, entry.cls)
            .putString(KEY_VOICE_TARGET_LABEL, entry.label)
            .apply()
        DiagLog.add("音声入力の送り先を ${entry.label} [${entry.pkg}] にした")
    }

    // ---- 丸画面displayIdの解決 (v2.0) ----

    @Volatile
    private var cachedRoundDisplayId: Int = -1

    @Volatile
    private var cachedRoundDisplayReason: String = "未解決"

    /** 丸画面使用中判定の内訳。音量キー等の切り分けログ用。 */
    data class RoundDisplayState(
        val roundDisplayId: Int,
        val resolutionReason: String,
        val roundState: Int?,
        val mainState: Int?,
        val active: Boolean
    ) {
        fun describe(): String =
            "丸画面id=$roundDisplayId($resolutionReason) " +
                "丸画面state=${stateName(roundState)} " +
                "メインstate=${stateName(mainState)} 使用中=$active"

        private fun stateName(state: Int?): String = when (state) {
            null -> "取得不可"
            Display.STATE_OFF -> "OFF"
            Display.STATE_ON -> "ON"
            Display.STATE_DOZE -> "DOZE"
            Display.STATE_DOZE_SUSPEND -> "DOZE_SUSPEND"
            Display.STATE_ON_SUSPEND -> "ON_SUSPEND"
            else -> state.toString()
        }
    }

    /**
     * 丸画面のdisplayIdを解決する。
     * まず実績のある2を確認し、丸い/正方形の画面として存在すればそれを使う。
     * 無ければ id=1..8 を走査し、FLAG_ROUND または正方形 (300〜600px) の
     * 非デフォルト画面を探す。どちらも無ければ2を返す (従来動作)。
     * 結果はキャッシュし、画面が消えていたら再探索する。
     */
    fun roundDisplayId(context: Context): Int =
        roundDisplayIdWithReason(context).first

    /** 解決したdisplayIdと、その理由 (ログ用) を返す。 */
    fun roundDisplayIdWithReason(context: Context): Pair<Int, String> {
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
            ?: return DEFAULT_ROUND_DISPLAY_ID to "DisplayManager取得不可のため既定値"
        val cached = cachedRoundDisplayId
        if (cached >= 0) {
            val d = try { dm.getDisplay(cached) } catch (_: Throwable) { null }
            if (d != null && isRoundLike(d)) {
                // フォールバック中でも、実績のある2が戻ってきたらそちらを優先
                if (cached == DEFAULT_ROUND_DISPLAY_ID) {
                    return cached to cachedRoundDisplayReason
                }
                val preferred = try {
                    dm.getDisplay(DEFAULT_ROUND_DISPLAY_ID)
                } catch (_: Throwable) {
                    null
                }
                if (preferred == null || !isRoundLike(preferred)) {
                    return cached to cachedRoundDisplayReason
                }
            }
            cachedRoundDisplayId = -1
            cachedRoundDisplayReason = "未解決"
        }
        val (resolved, reason) = resolveRoundDisplayId(dm)
        DiagLog.add("丸画面displayIdを解決: $resolved ($reason)")
        cachedRoundDisplayId = resolved
        cachedRoundDisplayReason = reason
        return resolved to reason
    }

    private fun resolveRoundDisplayId(dm: DisplayManager): Pair<Int, String> {
        val preferred = try {
            dm.getDisplay(DEFAULT_ROUND_DISPLAY_ID)
        } catch (_: Throwable) {
            null
        }
        if (preferred != null && isRoundLike(preferred)) {
            return DEFAULT_ROUND_DISPLAY_ID to "実績のあるid=2が丸い/正方形画面として存在"
        }
        for (id in 1..8) {
            if (id == Display.DEFAULT_DISPLAY) continue
            val d = try { dm.getDisplay(id) } catch (_: Throwable) { null } ?: continue
            if (isRoundLike(d)) {
                return id to "id=2が使えないため自動探索で発見"
            }
        }
        return DEFAULT_ROUND_DISPLAY_ID to "候補が見つからないため既定値"
    }

    /** 丸画面らしい画面か: FLAG_ROUND、または300〜600pxの正方形。 */
    private fun isRoundLike(display: Display): Boolean {
        if (display.flags and Display.FLAG_ROUND != 0) return true
        val size = Point()
        @Suppress("DEPRECATION")
        display.getRealSize(size)
        return size.x == size.y && size.x in 300..600
    }

    /** 丸画面使用中判定と、その内訳を返す。 */
    fun roundDisplayState(context: Context): RoundDisplayState {
        val (roundId, reason) = roundDisplayIdWithReason(context)
        return try {
            val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
            val roundState = dm?.getDisplay(roundId)?.state
            val mainState = dm?.getDisplay(Display.DEFAULT_DISPLAY)?.state
            RoundDisplayState(
                roundDisplayId = roundId,
                resolutionReason = reason,
                roundState = roundState,
                mainState = mainState,
                active = roundState == Display.STATE_ON &&
                    mainState == Display.STATE_OFF
            )
        } catch (_: Throwable) {
            RoundDisplayState(roundId, reason, null, null, false)
        }
    }

    /**
     * 丸画面が使用中か (丸画面ON かつ メイン画面OFF)。
     * 音量キー長押し・振る操作の有効条件。Jollyボタンの表示状態には
     * 依存しないので、ボタンが見えないアプリやオーバーレイ未許可でも効く。
     */
    fun isRoundDisplayActive(context: Context): Boolean =
        roundDisplayState(context).active

    fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun favorites(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_FAVORITES, emptySet()) ?: emptySet()

    fun isFavorite(context: Context, entry: AppEntry): Boolean =
        entry.key in favorites(context)

    /** お気に入りを切り替えて、切り替え後の状態(true=お気に入り)を返す。 */
    fun toggleFavorite(context: Context, entry: AppEntry): Boolean {
        val now = favorites(context).toMutableSet()
        val added = if (entry.key in now) {
            now.remove(entry.key); false
        } else {
            now.add(entry.key); true
        }
        prefs(context).edit().putStringSet(KEY_FAVORITES, now).apply()
        DiagLog.add("お気に入り${if (added) "追加" else "解除"}: ${entry.label} [${entry.key}]")
        return added
    }

    // アプリ一覧のメモリキャッシュ (v2.0)。ランチャー復帰のたびに
    // 全アプリを再取得しないよう、短時間は使い回す。
    // お気に入りの並び替えはキャッシュ取得後に毎回行うので即時反映される。
    @Volatile
    private var cachedApps: List<AppEntry>? = null

    @Volatile
    private var cachedAppsAtMs: Long = 0L

    private const val APPS_CACHE_TTL_MS = 60_000L

    /** アプリ一覧キャッシュを捨てる (手動再読み込み用)。 */
    fun invalidateAppsCache() {
        cachedApps = null
        cachedAppsAtMs = 0L
    }

    /**
     * 起動可能アプリ(MAIN/LAUNCHER)一覧。自分自身は除く。
     * 並び順: お気に入り → 名前順。
     * force=false のときは60秒以内のキャッシュを使い回す。
     */
    fun loadApps(context: Context, force: Boolean = false): List<AppEntry> {
        val now = SystemClock.elapsedRealtime()
        val cached = cachedApps
        val base = if (!force && cached != null &&
            now - cachedAppsAtMs < APPS_CACHE_TTL_MS
        ) {
            cached
        } else {
            queryApps(context).also {
                cachedApps = it
                cachedAppsAtMs = now
            }
        }
        val favs = favorites(context)
        fun priority(a: AppEntry): Int = if (a.key in favs) 0 else 1
        return base.sortedWith(
            compareBy({ priority(it) }, { it.label.lowercase() }, { it.pkg })
        )
    }

    private fun queryApps(context: Context): List<AppEntry> {
        val pm = context.packageManager
        val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = try {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(query, 0)
        } catch (e: Throwable) {
            DiagLog.add("アプリ一覧取得で例外: ${e.javaClass.name}: ${e.message}")
            emptyList()
        }
        val seen = mutableSetOf<String>()
        val apps = mutableListOf<AppEntry>()
        for (ri in resolved) {
            val ai = ri.activityInfo ?: continue
            if (ai.packageName == context.packageName) continue
            val key = "${ai.packageName}/${ai.name}"
            if (!seen.add(key)) continue
            val label = try {
                ri.loadLabel(pm).toString()
            } catch (_: Throwable) {
                ai.packageName
            }
            apps.add(AppEntry(label, ai.packageName, ai.name))
        }
        return apps
    }

    /** 四角表示のbounds。円に内接する中央329x329 (参考アプリ方式)。 */
    fun squareBounds(): Rect = Rect(68, 68, 397, 397)

    /** 全画面表示のbounds (466x466)。フリーフォームON時でも勝手な縮小枠を防ぐために明示する。 */
    fun fullBounds(): Rect = Rect(0, 0, 466, 466)

    /**
     * 他アプリを丸画面へ起動する。成功したらtrue。
     * 表示は全画面固定 (四角指定は現在の端末/Android 15では効かないため)。
     */
    @Volatile
    private var lastLaunchedAppKey: String? = null

    @Volatile
    private var lastLaunchedAppAtMs: Long = 0L

    /** アプリごとに前回起動した表示モード (全画面/四角) を記憶し、切替時はCLEAR_TASKで反映させる。 */
    private val lastModeByApp = ConcurrentHashMap<String, Boolean>()

    /** 同じアプリを開き直したとみなす間隔。真っ暗だった場合の再試行用。 */
    private const val RELAUNCH_CLEAR_TASK_WINDOW_MS = 30_000L

    fun launchAppToRound(context: Context, entry: AppEntry, source: String): Boolean {
        val now = SystemClock.elapsedRealtime()
        val square = squareMode(context)
        val prevMode = lastModeByApp[entry.key]
        val modeChanged = prevMode != null && prevMode != square
        val retrySameApp = entry.key == lastLaunchedAppKey &&
            now - lastLaunchedAppAtMs in 0..RELAUNCH_CLEAR_TASK_WINDOW_MS
        val clearBySetting = clearTaskOnLaunch(context)
        val clearTask = clearBySetting || modeChanged || retrySameApp
        val clearReason = when {
            clearBySetting -> "設定ON"
            modeChanged -> "表示サイズ切替のため"
            retrySameApp -> "同じアプリを30秒以内に再タップしたため真っ暗対策"
            else -> "通常起動"
        }
        lastLaunchedAppKey = entry.key
        lastLaunchedAppAtMs = now
        lastModeByApp[entry.key] = square
        return launchAppVariant(
            context, entry, source,
            square = square,
            clearTask = clearTask,
            freeform = false,
            clearTaskReason = clearReason
        )
    }

    /**
     * 四角表示の実験用起動 (開発者向け診断)。
     * square=bounds付与、clearTask=既存タスクを消して新規起動、
     * freeform=リフレクションでsetLaunchWindowingMode(FREEFORM)を試す。
     */
    fun launchAppExperiment(
        context: Context,
        entry: AppEntry,
        variant: String,
        clearTask: Boolean,
        freeform: Boolean
    ): Boolean = launchAppVariant(
        context, entry, "四角実験$variant",
        square = true, clearTask = clearTask, freeform = freeform,
        forceBubble = true
    )

    private fun launchAppVariant(
        context: Context,
        entry: AppEntry,
        source: String,
        square: Boolean,
        clearTask: Boolean,
        freeform: Boolean,
        forceBubble: Boolean = false,
        clearTaskReason: String = if (clearTask) "実験指定" else "通常起動"
    ): Boolean {
        val (displayId, displayReason) = roundDisplayIdWithReason(context)
        DiagLog.add(
            "他アプリ起動試行($source): ${entry.label} [${entry.key}] " +
                "-> launchDisplayId=$displayId ($displayReason) " +
                "表示=${if (square) "四角(中央329)" else "全画面(466)"} " +
                "clearTask=$clearTask ($clearTaskReason) freeform=$freeform"
        )
        val intent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
            component = ComponentName(entry.pkg, entry.cls)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (clearTask) addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
        }
        val options = ActivityOptions.makeBasic().setLaunchDisplayId(displayId)
        options.launchBounds = if (square) squareBounds() else fullBounds()
        if (freeform) trySetFreeform(options, source)
        // 起動前に必ずバブルを出す/最前面化する (戻れなくなる防止)。
        // 実験経路では自動表示OFFでも強制表示する。
        RoundBubble.ensureForLaunch(context, "$source 起動前", force = forceBubble)
        return try {
            context.startActivity(intent, options.toBundle())
            DiagLog.add(
                "他アプリstartActivity例外なし($source): ${entry.label} " +
                    "launchDisplayId=$displayId clearTask=$clearTask"
            )
            true
        } catch (e: Throwable) {
            DiagLog.add(
                "他アプリstartActivity例外($source): ${entry.label}: " +
                    "${e.javaClass.name}: ${e.message}"
            )
            false
        }
    }

    /**
     * ActivityOptions.setLaunchWindowingMode はhidden APIなので
     * リフレクションで試す。5 = WINDOWING_MODE_FREEFORM。
     * hidden API制限で失敗したら、その理由が分かるようログに残す。
     */
    private fun trySetFreeform(options: ActivityOptions, source: String) {
        try {
            val method = ActivityOptions::class.java.getMethod(
                "setLaunchWindowingMode", Int::class.javaPrimitiveType
            )
            method.invoke(options, 5)
            DiagLog.add("setLaunchWindowingMode(FREEFORM=5) リフレクション成功($source)")
        } catch (e: Throwable) {
            val cause = (e as? java.lang.reflect.InvocationTargetException)?.cause ?: e
            DiagLog.add(
                "setLaunchWindowingMode(FREEFORM=5) リフレクション失敗($source): " +
                    "${cause.javaClass.name}: ${cause.message}"
            )
        }
    }

    /**
     * 実験D: 自作RoundActivityをbounds付きで丸画面へ起動する。
     * 自作画面でboundsが効くか (windowが329になるか) の切り分け用。
     * 既存タスク再利用でboundsが無視されないようCLEAR_TASK付き。
     */
    fun launchRoundTestWithBounds(context: Context): Boolean {
        DiagLog.add(
            "四角実験D: RoundActivityをbounds=${squareBounds()}付きで" +
                "displayId=${roundDisplayId(context)} へ起動 (CLEAR_TASK付き)"
        )
        val intent = Intent(context, RoundActivity::class.java).apply {
            putExtra(RoundActivity.EXTRA_REQUESTED_DISPLAY_ID, roundDisplayId(context))
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        }
        val options = ActivityOptions.makeBasic().setLaunchDisplayId(roundDisplayId(context))
        options.launchBounds = squareBounds()
        RoundBubble.ensureForLaunch(context, "四角実験D 起動前", force = true)
        return try {
            context.startActivity(intent, options.toBundle())
            DiagLog.add("四角実験D startActivity例外なし")
            true
        } catch (e: Throwable) {
            DiagLog.add(
                "四角実験D startActivity例外: ${e.javaClass.name}: ${e.message}"
            )
            false
        }
    }

    fun launcherIntent(context: Context, source: String): Intent =
        Intent(context, MaruLauncherActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(MaruLauncherActivity.EXTRA_SOURCE, source)
        }

    /** 丸画面ランチャーを丸画面へ起動する。成功したらtrue。 */
    fun launchLauncher(context: Context, source: String): Boolean {
        DiagLog.add("丸画面ランチャー起動試行($source) -> displayId=${roundDisplayId(context)}")
        val options = ActivityOptions.makeBasic().setLaunchDisplayId(roundDisplayId(context))
        options.launchBounds = fullBounds()
        RoundBubble.ensureForLaunch(context, "ランチャー起動前($source)")
        return try {
            context.startActivity(launcherIntent(context, source), options.toBundle())
            DiagLog.add("丸画面ランチャーstartActivity例外なし($source)")
            true
        } catch (e: Throwable) {
            DiagLog.add(
                "丸画面ランチャーstartActivity例外($source): " +
                    "${e.javaClass.name}: ${e.message}"
            )
            false
        }
    }

    fun voiceIntent(context: Context, source: String): Intent =
        Intent(context, MaruVoiceActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(MaruVoiceActivity.EXTRA_SOURCE, source)
        }

    /** 音声入力画面を丸画面へ起動する。成功したらtrue。 */
    fun launchVoice(context: Context, source: String): Boolean {
        DiagLog.add("音声画面起動試行($source) -> displayId=${roundDisplayId(context)}")
        val options = ActivityOptions.makeBasic().setLaunchDisplayId(roundDisplayId(context))
        options.launchBounds = fullBounds()
        RoundBubble.ensureForLaunch(context, "音声画面起動前($source)")
        return try {
            context.startActivity(voiceIntent(context, source), options.toBundle())
            DiagLog.add("音声画面startActivity例外なし($source)")
            true
        } catch (e: Throwable) {
            DiagLog.add(
                "音声画面startActivity例外($source): " +
                    "${e.javaClass.name}: ${e.message}"
            )
            false
        }
    }

    /**
     * 通知/QSタイル用。ActivityOptionsに丸画面のlaunchDisplayIdを入れたPendingIntent。
     * タップ時にシステムが表示先を尊重するかは実機テストで確認する。
     */
    fun launcherPendingIntent(context: Context, source: String): PendingIntent {
        val options = ActivityOptions.makeBasic().setLaunchDisplayId(roundDisplayId(context))
        options.launchBounds = fullBounds()
        return PendingIntent.getActivity(
            context,
            4202,
            launcherIntent(context, source),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            options.toBundle()
        )
    }
}
