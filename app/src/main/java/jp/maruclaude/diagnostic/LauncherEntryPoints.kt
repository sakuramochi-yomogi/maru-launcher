package jp.maruclaude.diagnostic

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * ランチャーの呼び出し口2つ:
 * - 常駐通知 (任意ON/OFF、低優先度)。タップで丸画面ランチャーを開く想定。
 *   v5でアクションボタン「戻る」「ランチャー」「ホーム」を追加し、
 *   v6で表示できる3枠に合わせて「戻る」「音声」「ホーム」に変更
 *   (ランチャーは通知本体のタップで開く)。
 *   丸画面の通知から押せるかは実機テスト項目 (バブルがダメな場合の代替)。
 * - Quick Settingsタイル。タップで同じく丸画面ランチャーを開く想定。
 * どちらも PendingIntent に launchDisplayId=2 の ActivityOptions を入れている。
 */
object LauncherNotification {
    private const val CHANNEL_ID = "maru_launcher"
    private const val NOTIFICATION_ID = 4202

    fun isOn(context: Context): Boolean =
        AppCatalog.prefs(context).getBoolean(AppCatalog.KEY_NOTIFICATION_ON, false)

    private var posted = false

    fun isPosted(): Boolean = posted

    /** ON/OFFを設定する。ONなら通知を出し、OFFなら消す。 */
    fun setOn(context: Context, on: Boolean) {
        AppCatalog.prefs(context).edit()
            .putBoolean(AppCatalog.KEY_NOTIFICATION_ON, on).apply()
        if (on) post(context) else cancel(context)
        DiagLog.add("常駐通知を${if (on) "ON" else "OFF"}にした")
    }

    /** ON/OFFを切り替えて切り替え後の状態を返す。 */
    fun toggle(context: Context): Boolean {
        val next = !isOn(context)
        AppCatalog.prefs(context).edit()
            .putBoolean(AppCatalog.KEY_NOTIFICATION_ON, next).apply()
        if (next) post(context) else cancel(context)
        DiagLog.add("常駐通知を${if (next) "ON" else "OFF"}にした")
        return next
    }

    fun post(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "まるランチャー",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "タップで丸画面ランチャーを開く常駐通知。「戻る」「音声」ボタン付き"
                    setShowBadge(false)
                }
            )
        }
        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.maru_jolly_chibi)
            .setContentTitle("まるランチャー")
            .setContentText("タップでランチャー。「音声」で音声入力、「戻る」でアプリから戻れるよ")
            .setOngoing(true)
            .setContentIntent(AppCatalog.launcherPendingIntent(context, "常駐通知"))
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(
                        context, android.R.drawable.ic_media_previous
                    ),
                    "戻る",
                    ActionReceiver.pending(context, "round-back")
                ).build()
            )
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(context, R.drawable.maru_jolly_chibi),
                    "音声",
                    ActionReceiver.pending(context, "round-voice")
                ).build()
            )
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(
                        context, android.R.drawable.ic_menu_close_clear_cancel
                    ),
                    "ホーム",
                    ActionReceiver.pending(context, "round-home")
                ).build()
            )
            .build()
        try {
            nm.notify(NOTIFICATION_ID, notification)
            posted = true
            DiagLog.add("常駐通知を出した (id=$NOTIFICATION_ID)")
        } catch (e: Throwable) {
            DiagLog.add("常駐通知で例外: ${e.javaClass.name}: ${e.message}")
        }
    }

    fun cancel(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(NOTIFICATION_ID)
        posted = false
    }
}

/** Quick Settingsタイル「まるランチャー」。 */
class MaruTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        DiagLog.init(this)
        qsTile?.apply {
            label = "まるランチャー"
            state = Tile.STATE_INACTIVE
            icon = Icon.createWithResource(this@MaruTileService, R.drawable.maru_jolly_chibi)
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        DiagLog.init(this)
        DiagLog.add("QSタイルがタップされた")
        val pendingIntent = AppCatalog.launcherPendingIntent(this, "QSタイル")
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(pendingIntent)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(AppCatalog.launcherIntent(this, "QSタイル"))
            }
            DiagLog.add("QSタイルからstartActivityAndCollapse例外なし")
        } catch (e: Throwable) {
            DiagLog.add("QSタイル起動で例外: ${e.javaClass.name}: ${e.message}")
        }
    }
}
