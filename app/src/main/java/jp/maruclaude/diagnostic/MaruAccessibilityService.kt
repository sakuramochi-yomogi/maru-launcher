package jp.maruclaude.diagnostic

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.view.accessibility.AccessibilityEvent

/**
 * 任意ONのユーザー補助サービス。v5の主目的は、丸画面で起動したアプリから
 * 戻れるよう performGlobalAction(GLOBAL_ACTION_BACK / GLOBAL_ACTION_HOME) を
 * 実行すること (丸画面には戻る/ホーム操作がないため)。
 * canRetrieveWindowContent=false のまま、画面の文字や内容は読み取らない。
 * ウィンドウのdisplayId・種別・位置の記録 (診断) も従来どおり。
 */
class MaruAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        DiagLog.init(this)
        instance = this
        DiagLog.add("ユーザー補助サービス有効化 (戻る/ホーム実行可)。ウィンドウ一覧: ${windowsSummary()}")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // v7: 定常イベント (type=32等) は記録しない。ログが洪水になって
        // 戻る/ホーム実行結果などの重要ログが直近30行から押し出されるため。
    }

    override fun onInterrupt() {
        DiagLog.add("ユーザー補助サービス onInterrupt")
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        DiagLog.add("ユーザー補助サービス終了")
        super.onDestroy()
    }

    private fun windowsSummary(): String = try {
        val ws = windows
        if (ws.isNullOrEmpty()) "0件"
        else ws.joinToString(" / ") { w -> "displayId=${w.displayId} type=${w.type}" }
    } catch (e: Throwable) {
        "取得例外 ${e.javaClass.simpleName}: ${e.message}"
    }

    companion object {
        @Volatile
        var instance: MaruAccessibilityService? = null
            private set

        /** 「戻る」を実行する。サービス未有効ならfalse。結果はDiagLogへ。 */
        fun performBack(source: String): Boolean =
            performGlobal(GLOBAL_ACTION_BACK, "戻る", source)

        /** 「ホーム」を実行する。サービス未有効ならfalse。結果はDiagLogへ。 */
        fun performHome(source: String): Boolean =
            performGlobal(GLOBAL_ACTION_HOME, "ホーム", source)

        private fun performGlobal(action: Int, name: String, source: String): Boolean {
            val service = instance
            if (service == null) {
                DiagLog.add(
                    "ユーザー補助「$name」実行不可 ($source): サービス未有効。" +
                        "設定→ユーザー補助→インストール済みアプリ→「まるランチャー 戻るボタン」をONにしてね"
                )
                return false
            }
            return try {
                val ok = service.performGlobalAction(action)
                DiagLog.add("ユーザー補助「$name」実行 ($source): 結果=$ok")
                ok
            } catch (e: Throwable) {
                DiagLog.add(
                    "ユーザー補助「$name」実行で例外 ($source): " +
                        "${e.javaClass.name}: ${e.message}"
                )
                false
            }
        }

        fun windowsSnapshot(): String {
            val service = instance
                ?: return "(ユーザー補助サービス無効。有効化すると丸画面側ウィンドウの有無が分かる)"
            return try {
                val ws = service.windows
                if (ws.isNullOrEmpty()) {
                    "(ウィンドウ0件)"
                } else {
                    ws.mapIndexed { i, w ->
                        val bounds = Rect().also { w.getBoundsInScreen(it) }
                        val rootPackage = try {
                            w.root?.packageName?.toString()
                        } catch (_: Throwable) {
                            null
                        }
                        "[$i] displayId=${w.displayId} type=${w.type} layer=${w.layer} " +
                            "active=${w.isActive} focused=${w.isFocused} " +
                            "bounds=$bounds title=${w.title} rootPackage=$rootPackage"
                    }.joinToString("\n")
                }
            } catch (e: Throwable) {
                "取得例外 ${e.javaClass.name}: ${e.message}"
            }
        }
    }
}
