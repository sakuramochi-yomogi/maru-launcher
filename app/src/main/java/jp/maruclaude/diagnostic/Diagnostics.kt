package jp.maruclaude.diagnostic

import android.Manifest
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.ComponentInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.os.Build
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Display
import android.view.Surface
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Diagnostics {

    fun buildReport(context: Context, currentDisplayId: Int?): String {
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val sb = StringBuilder()
        val now = SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.JAPAN).format(Date())

        sb.appendLine("=== まるランチャー診断レポート ${appVersionName(context)} ===")
        sb.appendLine("日時: $now")
        sb.appendLine("端末: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})")
        sb.appendLine("Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
        sb.appendLine("ビルド: ${Build.DISPLAY}")
        sb.appendLine("この画面のdisplayId: ${currentDisplayId ?: "不明"}")
        sb.appendLine(
            "FEATURE_ACTIVITIES_ON_SECONDARY_DISPLAYS: " +
                context.packageManager.hasSystemFeature(
                    PackageManager.FEATURE_ACTIVITIES_ON_SECONDARY_DISPLAYS
                )
        )
        sb.appendLine(
            "FEATURE_FREEFORM_WINDOW_MANAGEMENT: " +
                context.packageManager.hasSystemFeature(
                    PackageManager.FEATURE_FREEFORM_WINDOW_MANAGEMENT
                )
        )
        sb.appendLine(
            "POST_NOTIFICATIONS許可: " + (
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                    PackageManager.PERMISSION_GRANTED
                )
        )
        sb.appendLine("オーバーレイ許可(canDrawOverlays): ${Settings.canDrawOverlays(context)}")
        sb.appendLine("ユーザー補助サービス有効: ${MaruAccessibilityService.instance != null}")
        sb.appendLine()

        // 全文は長くて貼れないことがあったので、直近ログを冒頭にも置く
        sb.appendLine("--- 起動ログ (直近30行) ---")
        sb.appendLine(DiagLog.recent(30))
        sb.appendLine()

        val all = dm.displays
        sb.appendLine("--- カテゴリ別の見え方 ---")
        sb.appendLine("category=null (全て): ${all.size}枚 ids=${all.map { it.displayId }}")
        val presentation = dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
        sb.appendLine(
            "category=PRESENTATION: ${presentation.size}枚 " +
                "ids=${presentation.map { it.displayId }}"
        )
        sb.appendLine()

        sb.appendLine("--- ディスプレイ詳細 (category=null) ---")
        if (all.isEmpty()) sb.appendLine("(なし)")
        for (d in all) sb.append(describe(d))
        sb.appendLine()

        // 一覧に出なくても getDisplay(id) で実体が取れるか id=0..8 を総当たり
        sb.appendLine("--- getDisplay(id) 総当たり id=0..8 ---")
        for (id in 0..8) {
            val d = try {
                dm.getDisplay(id)
            } catch (e: Throwable) {
                sb.appendLine("id=$id: 例外 ${e.javaClass.simpleName}: ${e.message}")
                continue
            }
            if (d == null) {
                sb.appendLine("id=$id: null")
            } else {
                @Suppress("DEPRECATION")
                val size = Point().also { d.getRealSize(it) }
                sb.appendLine(
                    "id=$id: 実体あり name=${d.name} state=${stateName(d.state)} " +
                        "flags=0x${d.flags.toString(16)} ${flagNames(d.flags)} " +
                        "size=${size.x}x${size.y} isValid=${d.isValid}"
                )
            }
        }
        sb.appendLine()

        sb.appendLine("--- isActivityStartAllowedOnDisplay (丸画面Activity) id=0..8 ---")
        val probe = Intent(context, RoundActivity::class.java)
        for (id in 0..8) {
            val result = try {
                am.isActivityStartAllowedOnDisplay(context, id, probe).toString()
            } catch (e: Throwable) {
                "例外 ${e.javaClass.simpleName}: ${e.message}"
            }
            sb.appendLine("displayId=$id: $result")
        }
        sb.appendLine()

        sb.appendLine("--- 丸画面の解決結果 ---")
        sb.appendLine(
            "roundDisplayId=${AppCatalog.roundDisplayId(context)} " +
                "使用中=${AppCatalog.isRoundDisplayActive(context)}"
        )
        sb.appendLine()

        sb.appendLine("--- ZTE系システムアプリ候補 ---")
        sb.appendLine(SystemScan.cached ?: "(未実行。メイン画面の「システムアプリを調べる」を押してね)")
        sb.appendLine()

        sb.appendLine("--- 永続ログ (開閉・起動試行・通知/メディア/オーバーレイ操作) ---")
        sb.appendLine(DiagLog.snapshot())
        return sb.toString()
    }

    /** アプリの実バージョン名 (レポート表記ズレ防止)。 */
    private fun appVersionName(context: Context): String = try {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(context.packageName, 0).versionName
            ?: "不明"
    } catch (_: Throwable) {
        "不明"
    }

    private fun describe(d: Display): String {
        val sb = StringBuilder()
        sb.appendLine("[displayId=${d.displayId}] ${d.name}")
        sb.appendLine("  isDefault=${d.displayId == Display.DEFAULT_DISPLAY} isValid=${d.isValid}")
        sb.appendLine("  state=${d.state} (${stateName(d.state)})")
        sb.appendLine("  flags=0x${d.flags.toString(16)} ${flagNames(d.flags)}")
        sb.appendLine("  rotation=${d.rotation} (${rotationName(d.rotation)})")

        val mode = d.mode
        sb.appendLine(
            "  mode: ${mode.physicalWidth}x${mode.physicalHeight} " +
                "@${"%.1f".format(mode.refreshRate)}Hz (modeId=${mode.modeId})"
        )
        val modes = d.supportedModes.joinToString(", ") {
            "${it.physicalWidth}x${it.physicalHeight}@${"%.0f".format(it.refreshRate)}"
        }
        sb.appendLine("  supportedModes: $modes")

        @Suppress("DEPRECATION")
        val size = Point().also { d.getRealSize(it) }
        sb.appendLine("  realSize: ${size.x}x${size.y}")

        @Suppress("DEPRECATION")
        val metrics = DisplayMetrics().also { d.getRealMetrics(it) }
        sb.appendLine(
            "  densityDpi=${metrics.densityDpi} density=${metrics.density} " +
                "scaledDensity=${metrics.scaledDensity} " +
                "xdpi=${"%.1f".format(metrics.xdpi)} ydpi=${"%.1f".format(metrics.ydpi)}"
        )
        sb.appendLine("  uniqueId: ${uniqueId(d)}")
        return sb.toString()
    }

    /** uniqueIdは公開APIにないので、取れるかどうか自体も診断材料として試す。 */
    private fun uniqueId(d: Display): String = try {
        val m = d.javaClass.getMethod("getUniqueId")
        m.invoke(d)?.toString() ?: "(null)"
    } catch (e: Throwable) {
        "(取得不可: ${e.javaClass.simpleName})"
    }

    private fun stateName(state: Int): String = when (state) {
        Display.STATE_UNKNOWN -> "UNKNOWN"
        Display.STATE_OFF -> "OFF"
        Display.STATE_ON -> "ON"
        Display.STATE_DOZE -> "DOZE"
        Display.STATE_DOZE_SUSPEND -> "DOZE_SUSPEND"
        Display.STATE_VR -> "VR"
        Display.STATE_ON_SUSPEND -> "ON_SUSPEND"
        else -> "?"
    }

    private fun rotationName(rotation: Int): String = when (rotation) {
        Surface.ROTATION_0 -> "0度"
        Surface.ROTATION_90 -> "90度"
        Surface.ROTATION_180 -> "180度"
        Surface.ROTATION_270 -> "270度"
        else -> "?"
    }

    private fun flagNames(flags: Int): String {
        val names = mutableListOf<String>()
        if (flags and Display.FLAG_PRESENTATION != 0) names.add("PRESENTATION")
        if (flags and Display.FLAG_PRIVATE != 0) names.add("PRIVATE")
        if (flags and Display.FLAG_ROUND != 0) names.add("ROUND")
        if (flags and Display.FLAG_SECURE != 0) names.add("SECURE")
        if (flags and Display.FLAG_SUPPORTS_PROTECTED_BUFFERS != 0) {
            names.add("SUPPORTS_PROTECTED_BUFFERS")
        }
        return if (names.isEmpty()) "(なし)" else names.joinToString("|")
    }
}

/**
 * ZTEのサブ画面担当アプリと、その入口 (exportedな部品) を探す。
 * QUERY_ALL_PACKAGESは使わないので、パッケージ可視性の制限で
 * 見えないものがあるかもしれない。その旨も結果に書く。
 */
object SystemScan {
    @Volatile
    var cached: String? = null
        private set

    private val keywords = listOf(
        "zte", "nubia", "cover", "sub", "display", "flip", "external",
        "glance", "aod", "always", "fold", "second", "mini", "round"
    )
    private val interestingPermissionWords = listOf(
        "DISPLAY", "WINDOW", "OVERLAY", "ACCESSIBILITY", "NOTIFICATION",
        "MEDIA", "WAKE", "DEVICE_POWER", "MANAGE", "SYSTEM", "BIND",
        "WRITE_SETTINGS", "READ_LOGS", "DUMP", "INTERNAL", "PRIVILEGED"
    )

    fun run(context: Context): String {
        val pm = context.packageManager
        val flags = PackageManager.GET_ACTIVITIES or PackageManager.GET_SERVICES or
            PackageManager.GET_RECEIVERS or PackageManager.GET_PERMISSIONS or
            PackageManager.MATCH_DISABLED_COMPONENTS or PackageManager.MATCH_SYSTEM_ONLY
        val packages: List<PackageInfo> = try {
            @Suppress("DEPRECATION")
            pm.getInstalledPackages(flags)
        } catch (e: Throwable) {
            val msg = "列挙で例外: ${e.javaClass.name}: ${e.message}"
            cached = msg
            return msg
        }

        val matched = mutableListOf<PackageInfo>()
        var systemCount = 0
        for (pkg in packages) {
            val app = pkg.applicationInfo ?: continue
            val isSystem = (app.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            if (!isSystem) continue
            systemCount++
            val label = try {
                app.loadLabel(pm).toString()
            } catch (_: Throwable) {
                ""
            }
            val hay = (pkg.packageName + " " + label).lowercase(Locale.ROOT)
            if (keywords.any { hay.contains(it) }) matched.add(pkg)
        }
        matched.sortBy { it.packageName }

        val sb = StringBuilder()
        sb.appendLine(
            "システムアプリ総数(見えた分): $systemCount / キーワード一致: ${matched.size}" +
                " (QUERY_ALL_PACKAGES不使用のため見えないものがあり得る)"
        )
        for (pkg in matched.take(40)) {
            val app = pkg.applicationInfo
            val label = try {
                app?.loadLabel(pm)?.toString() ?: ""
            } catch (_: Throwable) {
                ""
            }
            val updated = app != null &&
                (app.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
            sb.appendLine(
                "- $label [${pkg.packageName}] v=${pkg.versionName} " +
                    "enabled=${app?.enabled} updatedSystem=$updated"
            )
            sb.appendLine("    exported Activity: ${exportedNames(pkg.activities)}")
            sb.appendLine("    exported Service: ${exportedNames(pkg.services)}")
            sb.appendLine("    exported Receiver: ${exportedNames(pkg.receivers)}")
            val perms = pkg.requestedPermissions?.toList() ?: emptyList()
            val interesting = perms.filter { p ->
                interestingPermissionWords.any { p.contains(it) }
            }
            sb.appendLine(
                "    要求権限: 全${perms.size}件, 気になるもの: " +
                    if (interesting.isEmpty()) "(なし)" else interesting.joinToString(", ")
            )
        }
        if (matched.size > 40) sb.appendLine("(40件で打ち切り、全${matched.size}件)")
        val result = sb.toString().trimEnd()
        cached = result
        DiagLog.add("システムアプリ走査完了: 一致${matched.size}件")
        return result
    }

    private fun exportedNames(components: Array<out ComponentInfo>?): String {
        if (components.isNullOrEmpty()) return "(なし)"
        val exported = components.filter { it.exported }
        if (exported.isEmpty()) return "(全${components.size}件中 exportedなし)"
        val names = exported.take(12).joinToString(", ") { c ->
            val short = c.name.substringAfterLast('.')
            val perm = when (c) {
                is android.content.pm.ActivityInfo -> c.permission
                is android.content.pm.ServiceInfo -> c.permission
                else -> null
            }
            if (perm.isNullOrEmpty()) short else "$short(要:$perm)"
        }
        val more = if (exported.size > 12) " 他${exported.size - 12}件" else ""
        return "$names$more"
    }
}
