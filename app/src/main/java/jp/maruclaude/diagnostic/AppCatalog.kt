package jp.maruclaude.diagnostic

import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Rect

/** 起動可能アプリ1件分。 */
data class AppEntry(val label: String, val pkg: String, val cls: String) {
    val key: String get() = "$pkg/$cls"
}

/**
 * アプリ一覧・お気に入り・丸画面(displayId=2)への起動をまとめた共通部品。
 * v3実機確認済み: launchDisplayId=2 で他アプリも丸画面に表示されタップも効く。
 */
object AppCatalog {
    const val ROUND_DISPLAY_ID = 2
    private const val PREFS = "maru_launcher"
    private const val KEY_FAVORITES = "favorites"
    const val KEY_NOTIFICATION_ON = "notification_on"
    private const val KEY_AUTO_BUBBLE = "auto_bubble"
    private const val KEY_AUTO_COPY_VOICE = "auto_copy_voice"
    private const val KEY_SQUARE_MODE = "square_mode"

    /**
     * 他アプリの表示サイズ。false=全画面 (466x466、四隅は円で切れる)、
     * true=四角 (中央329x329、Rect(68,68,397,397)。円に収まるので
     * 四隅まで見えるが小さくなる。参考アプリ方式)。デフォルトは全画面。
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

    /**
     * 起動可能アプリ(MAIN/LAUNCHER)一覧。自分自身は除く。
     * 並び順: お気に入り → 名前順。
     */
    fun loadApps(context: Context): List<AppEntry> {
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
        val favs = favorites(context)
        fun priority(a: AppEntry): Int = if (a.key in favs) 0 else 1
        apps.sortWith(compareBy({ priority(it) }, { it.label.lowercase() }, { it.pkg }))
        return apps
    }

    /** 他アプリを丸画面(displayId=2)へ起動する。成功したらtrue。 */
    fun launchAppToRound(context: Context, entry: AppEntry, source: String): Boolean {
        val square = squareMode(context)
        DiagLog.add(
            "他アプリ起動試行($source): ${entry.label} [${entry.key}] -> displayId=$ROUND_DISPLAY_ID " +
                "表示=${if (square) "四角(中央329)" else "全画面(466)"}"
        )
        val intent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
            component = ComponentName(entry.pkg, entry.cls)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val options = ActivityOptions.makeBasic().setLaunchDisplayId(ROUND_DISPLAY_ID)
        if (square) options.launchBounds = Rect(68, 68, 397, 397)
        return try {
            context.startActivity(intent, options.toBundle())
            DiagLog.add("他アプリstartActivity例外なし($source): ${entry.label}")
            true
        } catch (e: Throwable) {
            DiagLog.add(
                "他アプリstartActivity例外($source): ${entry.label}: " +
                    "${e.javaClass.name}: ${e.message}"
            )
            false
        }
    }

    fun launcherIntent(context: Context, source: String): Intent =
        Intent(context, MaruLauncherActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(MaruLauncherActivity.EXTRA_SOURCE, source)
        }

    /** 丸画面ランチャーをdisplayId=2へ起動する。成功したらtrue。 */
    fun launchLauncher(context: Context, source: String): Boolean {
        DiagLog.add("丸画面ランチャー起動試行($source) -> displayId=$ROUND_DISPLAY_ID")
        val options = ActivityOptions.makeBasic().setLaunchDisplayId(ROUND_DISPLAY_ID)
        return try {
            context.startActivity(launcherIntent(context, source), options.toBundle())
            DiagLog.add("丸画面ランチャーstartActivity例外なし($source)")
            if (autoBubble(context)) {
                RoundBubble.show(context, "ランチャー起動時($source)")
            }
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

    /** 音声入力画面をdisplayId=2へ起動する。成功したらtrue。 */
    fun launchVoice(context: Context, source: String): Boolean {
        DiagLog.add("音声画面起動試行($source) -> displayId=$ROUND_DISPLAY_ID")
        val options = ActivityOptions.makeBasic().setLaunchDisplayId(ROUND_DISPLAY_ID)
        return try {
            context.startActivity(voiceIntent(context, source), options.toBundle())
            DiagLog.add("音声画面startActivity例外なし($source)")
            if (autoBubble(context)) {
                RoundBubble.show(context, "音声画面起動時($source)")
            }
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
     * 通知/QSタイル用。ActivityOptionsにlaunchDisplayId=2を入れたPendingIntent。
     * タップ時にシステムが表示先を尊重するかは実機テストで確認する。
     */
    fun launcherPendingIntent(context: Context, source: String): PendingIntent {
        val options = ActivityOptions.makeBasic().setLaunchDisplayId(ROUND_DISPLAY_ID)
        return PendingIntent.getActivity(
            context,
            4202,
            launcherIntent(context, source),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            options.toBundle()
        )
    }
}
