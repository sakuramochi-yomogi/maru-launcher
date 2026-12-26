package jp.maruclaude.diagnostic

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.PixelFormat
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.ImageView
import android.widget.Toast

/** 通知アクションやメディア操作の受け口。全部ログに残す。 */
class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        DiagLog.init(context)
        val what = intent.getStringExtra(EXTRA_WHAT) ?: "(不明)"
        DiagLog.add("通知/メディア操作を受信: $what")
        when (what) {
            "round-back" -> MaruAccessibilityService.performBack("常駐通知アクション")
            "round-home" -> MaruAccessibilityService.performHome("常駐通知アクション")
            "round-launcher" -> AppCatalog.launchLauncher(context, "常駐通知アクション")
            "round-voice" -> AppCatalog.launchVoice(context, "常駐通知アクション")
            "media-play" -> MediaTest.transport(context, "play")
            "media-pause" -> MediaTest.transport(context, "pause")
            "media-next" -> MediaTest.transport(context, "next")
            "media-prev" -> MediaTest.transport(context, "prev")
        }
        Toast.makeText(context, "まるランチャー: $what を記録したよ", Toast.LENGTH_SHORT).show()
    }

    companion object {
        const val EXTRA_WHAT = "what"

        fun pending(context: Context, what: String): PendingIntent {
            val intent = Intent(context, ActionReceiver::class.java)
                .putExtra(EXTRA_WHAT, what)
            return PendingIntent.getBroadcast(
                context, what.hashCode(), intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }
}

private fun ensureChannel(context: Context, id: String, name: String) {
    val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    if (nm.getNotificationChannel(id) == null) {
        nm.createNotificationChannel(
            NotificationChannel(id, name, NotificationManager.IMPORTANCE_DEFAULT)
        )
    }
}

private fun jollyBitmap(context: Context) =
    BitmapFactory.decodeResource(context.resources, R.drawable.maru_jolly_chibi)

/** アクションボタン付き通常通知。丸画面に出るか、ボタンが効くかを見る。 */
object NotificationTest {
    private const val CHANNEL = "maru-diag"
    private const val ID = 1001

    fun post(context: Context) {
        DiagLog.init(context)
        ensureChannel(context, CHANNEL, "まるランチャー")
        val open = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setLargeIcon(jollyBitmap(context))
            .setContentTitle("まるランチャーテスト通知")
            .setContentText("丸画面に出てる？ ボタンが効くか試してね")
            .setContentIntent(open)
            .setAutoCancel(false)
            .addAction(
                Notification.Action.Builder(
                    null, "効いた", ActionReceiver.pending(context, "notif-ok")
                ).build()
            )
            .addAction(
                Notification.Action.Builder(
                    null, "効かない", ActionReceiver.pending(context, "notif-ng")
                ).build()
            )
            .build()
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        try {
            nm.notify(ID, notification)
            DiagLog.add("テスト通知を出した (id=$ID)。本体を閉じて丸画面を見てね")
        } catch (e: Throwable) {
            DiagLog.add("テスト通知で例外: ${e.javaClass.name}: ${e.message}")
        }
    }
}

/**
 * JollyをアルバムアートにしたMediaSession + MediaStyle通知。
 * 丸画面の「音楽」機能に乗れるか、操作が届くかを見る。音は出さない。
 */
object MediaTest {
    private const val CHANNEL = "maru-diag-media"
    private const val ID = 1002
    private var session: MediaSession? = null
    private var playing = false

    fun post(context: Context) {
        DiagLog.init(context)
        ensureChannel(context, CHANNEL, "まるランチャーメディア")
        val s = session ?: MediaSession(context, "MaruDiag").also { created ->
            created.setCallback(object : MediaSession.Callback() {
                override fun onPlay() {
                    playing = true
                    DiagLog.add("MediaSession onPlay")
                    updateState()
                }

                override fun onPause() {
                    playing = false
                    DiagLog.add("MediaSession onPause")
                    updateState()
                }

                override fun onSkipToNext() = DiagLog.add("MediaSession onSkipToNext")
                override fun onSkipToPrevious() = DiagLog.add("MediaSession onSkipToPrevious")
                override fun onStop() {
                    playing = false
                    DiagLog.add("MediaSession onStop")
                    updateState()
                }

                override fun onSeekTo(pos: Long) = DiagLog.add("MediaSession onSeekTo $pos")
            })
            session = created
        }
        s.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, "まるランチャーテスト曲")
                .putString(MediaMetadata.METADATA_KEY_ARTIST, "Jolly")
                .putString(MediaMetadata.METADATA_KEY_ALBUM, "まるランチャー")
                .putLong(MediaMetadata.METADATA_KEY_DURATION, 180_000)
                .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, jollyBitmap(context))
                .build()
        )
        playing = true
        updateState()
        s.isActive = true

        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setLargeIcon(jollyBitmap(context))
            .setContentTitle("まるランチャーテスト曲")
            .setContentText("Jolly")
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setStyle(
                Notification.MediaStyle()
                    .setMediaSession(s.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
            )
            .addAction(
                Notification.Action.Builder(
                    android.R.drawable.ic_media_previous, "前へ",
                    ActionReceiver.pending(context, "media-prev")
                ).build()
            )
            .addAction(
                Notification.Action.Builder(
                    android.R.drawable.ic_media_pause, "一時停止",
                    ActionReceiver.pending(context, "media-pause")
                ).build()
            )
            .addAction(
                Notification.Action.Builder(
                    android.R.drawable.ic_media_next, "次へ",
                    ActionReceiver.pending(context, "media-next")
                ).build()
            )
            .build()
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        try {
            nm.notify(ID, notification)
            DiagLog.add("メディア通知を出した (id=$ID, 再生中扱い)。本体を閉じて丸画面の音楽を見てね")
        } catch (e: Throwable) {
            DiagLog.add("メディア通知で例外: ${e.javaClass.name}: ${e.message}")
        }
    }

    fun transport(context: Context, what: String) {
        val controls = session?.controller?.transportControls
        if (controls == null) {
            DiagLog.add("メディア操作 $what: セッションがないので無視")
            return
        }
        when (what) {
            "play" -> controls.play()
            "pause" -> controls.pause()
            "next" -> controls.skipToNext()
            "prev" -> controls.skipToPrevious()
        }
    }

    private fun updateState() {
        val state = if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED
        session?.setPlaybackState(
            PlaybackState.Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
                        PlaybackState.ACTION_SKIP_TO_NEXT or
                        PlaybackState.ACTION_SKIP_TO_PREVIOUS or
                        PlaybackState.ACTION_STOP or PlaybackState.ACTION_SEEK_TO
                )
                .setState(state, 30_000, if (playing) 1f else 0f)
                .build()
        )
    }
}

/**
 * 小さなJollyバブルをオーバーレイ表示する。閉じたとき丸画面へ出るかを見る。
 * ドラッグで移動、タップでログ、長押しで消える。
 */
object OverlayTest {
    private var bubble: ImageView? = null
    private var params: WindowManager.LayoutParams? = null

    fun toggle(context: Context) {
        DiagLog.init(context)
        if (bubble != null) {
            remove(context)
            return
        }
        if (!Settings.canDrawOverlays(context)) {
            DiagLog.add("オーバーレイ: 許可がないので出せない。設定で許可してね")
            Toast.makeText(context, "先にオーバーレイ許可をしてね", Toast.LENGTH_LONG).show()
            return
        }
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val density = context.resources.displayMetrics.density
        val size = (84 * density).toInt()
        val view = ImageView(context).apply {
            setImageResource(R.drawable.maru_jolly_chibi)
            scaleType = ImageView.ScaleType.CENTER_CROP
            contentDescription = "Jollyバブル"
        }
        val lp = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (24 * density).toInt()
            y = (120 * density).toInt()
        }
        var downX = 0f
        var downY = 0f
        var startX = 0
        var startY = 0
        var moved = false
        var downAt = 0L
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX; downY = event.rawY
                    startX = lp.x; startY = lp.y
                    moved = false; downAt = System.currentTimeMillis()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downX).toInt()
                    val dy = (event.rawY - downY).toInt()
                    if (kotlin.math.abs(dx) + kotlin.math.abs(dy) > 12) moved = true
                    lp.x = startX + dx; lp.y = startY + dy
                    try {
                        wm.updateViewLayout(v, lp)
                    } catch (_: Throwable) {
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val held = System.currentTimeMillis() - downAt
                    when {
                        held > 700 && !moved -> {
                            DiagLog.add("オーバーレイバブル長押しで消した")
                            remove(context)
                        }
                        !moved -> DiagLog.add(
                            "オーバーレイバブルがタップされた " +
                                "(displayId=${v.display?.displayId})"
                        )
                    }
                    true
                }
                else -> false
            }
        }
        try {
            wm.addView(view, lp)
            bubble = view
            params = lp
            DiagLog.add(
                "オーバーレイバブルを出した (displayId=${view.display?.displayId})。" +
                    "本体を閉じて丸画面に出るか見てね"
            )
        } catch (e: Throwable) {
            DiagLog.add("オーバーレイ追加で例外: ${e.javaClass.name}: ${e.message}")
        }
    }

    fun remove(context: Context) {
        val view = bubble ?: return
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        try {
            wm.removeView(view)
            DiagLog.add("オーバーレイバブルを消した")
        } catch (e: Throwable) {
            DiagLog.add("オーバーレイ削除で例外: ${e.javaClass.name}: ${e.message}")
        }
        bubble = null
        params = null
    }
}
