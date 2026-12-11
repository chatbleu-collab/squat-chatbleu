// 구글 드라이브의 APK 한 파일을 '새 버전'으로 덮어 올리면, 앱이 알아채고 업데이트한다. (라디오 앱과 같은 방식)
package com.dhkang.squatcounter

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

data class Update(val version: String)

object Updater {
    /** 이 파일을 지우고 새로 올리면 ID가 바뀌어 업데이트가 끊긴다 */
    private const val DRIVE_ID = "1K1nDniRUaYIepG7rPJss9KMtPjbZ-FHb"
    private const val URL_APK = "https://drive.usercontent.google.com/download?id=$DRIVE_ID&export=download&confirm=t"
    private val main by lazy { Handler(Looper.getMainLooper()) }

    val samsung get() = Build.MANUFACTURER.equals("samsung", ignoreCase = true)

    private fun prefs(c: Context) = c.getSharedPreferences("update", Context.MODE_PRIVATE)
    private fun apk(c: Context) = File(File(c.cacheDir, "update").apply { mkdirs() }, "update.apk")

    @Suppress("DEPRECATION")
    private fun code(i: PackageInfo) = if (Build.VERSION.SDK_INT >= 28) i.longVersionCode else i.versionCode.toLong()
    private fun mine(c: Context) = c.packageManager.getPackageInfo(c.packageName, 0)

    fun currentVersion(c: Context): String = mine(c).versionName ?: "0"

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 10000
        readTimeout = 30000
    }

    /** 받아 둔 APK가 지금 것보다 새것일 때만 알린다. 이미 설치했으면 지운다 */
    private fun ready(c: Context): Update? {
        val f = apk(c).takeIf { it.exists() } ?: return null
        val i = c.packageManager.getPackageArchiveInfo(f.path, 0)
        if (i != null && i.packageName == c.packageName && code(i) > code(mine(c))) return Update(i.versionName ?: "")
        f.delete()
        return null
    }

    /** ok=false 는 확인 실패(인터넷 없음, 공유 꺼짐 등) */
    fun check(context: Context, force: Boolean, done: (update: Update?, ok: Boolean) -> Unit) {
        val c = context.applicationContext
        thread {
            val result = runCatching {
                val p = prefs(c)
                val now = System.currentTimeMillis()
                if (!force && now - p.getLong("last", 0) < 60_000) return@runCatching ready(c)
                // 1바이트만 받아 파일이 바뀐 시각을 보고, 바뀌었을 때만 APK를 받는다
                val head = open(URL_APK).apply { setRequestProperty("Range", "bytes=0-0") }
                head.inputStream.use { it.readBytes() }
                val modified = head.getHeaderField("Last-Modified")
                if (force || modified == null || modified != p.getString("modified", null)) {
                    val part = File(apk(c).path + ".part")
                    open(URL_APK).inputStream.use { i -> part.outputStream().use { i.copyTo(it) } }
                    val valid = c.packageManager.getPackageArchiveInfo(part.path, 0)?.packageName == c.packageName
                    if (!valid) {
                        part.delete()
                        error("APK가 아닌 응답")
                    }
                    check(part.renameTo(apk(c)))
                    p.edit().putString("modified", modified).apply()
                }
                p.edit().putLong("last", now).apply()
                ready(c)
            }
            main.post { done(result.getOrNull(), result.isSuccess) }
        }
    }

    fun canInstall(c: Context) = c.packageManager.canRequestPackageInstalls()

    fun openInstallSetting(c: Context) = c.startActivity(
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${c.packageName}"))
    )

    /** 삼성 '보안 위험 자동 차단' 설정 화면을 열기만 한다. 스위치는 사용자가 누른다 */
    fun openBlocker(c: Context) {
        prefs(c).edit().putLong("reblock", code(mine(c))).apply()
        runCatching { c.startActivity(Intent("com.samsung.android.rampart.action.MAIN_SETTING_ACTIVITY")) }
            .onFailure { runCatching { c.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) } }
    }

    /** 차단을 끄고 새 버전을 깔았으면 '다시 켜기'를 알려야 한다 */
    fun reblockDue(c: Context): Boolean {
        val before = prefs(c).getLong("reblock", 0)
        return before != 0L && code(mine(c)) > before
    }

    fun clearReblock(c: Context) = prefs(c).edit().remove("reblock").apply()

    fun install(context: Context, done: () -> Unit) {
        val c = context.applicationContext
        thread {
            runCatching {
                val file = apk(c)
                val installer = c.packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                params.setAppPackageName(c.packageName)
                val id = installer.createSession(params)
                installer.openSession(id).use { session ->
                    session.openWrite("app", 0, file.length()).use { out ->
                        file.inputStream().use { it.copyTo(out) }
                        session.fsync(out)
                    }
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                        if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                    val pi = PendingIntent.getBroadcast(c, id, Intent(c, InstallReceiver::class.java), flags)
                    session.commit(pi.intentSender)
                }
            }.onFailure {
                main.post { Toast.makeText(c, "설치를 시작하지 못했습니다.", Toast.LENGTH_LONG).show() }
            }
            main.post(done)
        }
    }
}

class InstallReceiver : BroadcastReceiver() {
    @Suppress("DEPRECATION")
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS, PackageInstaller.STATUS_FAILURE_ABORTED -> {}
            else -> Toast.makeText(context, "폰이 설치를 막았습니다. '자동 차단'을 끄고 다시 눌러 주세요.", Toast.LENGTH_LONG).show()
        }
    }
}
