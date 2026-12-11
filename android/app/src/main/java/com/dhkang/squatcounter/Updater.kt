// GitHub Releases에 새 버전이 올라오면 내려받아 설치한다.
package com.dhkang.squatcounter

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

data class Update(val version: String, val url: String)

object Updater {
    private const val REPO = "chatbleu-collab/squat-chatbleu"
    private const val ASSET = "squat-counter.apk"
    private val main by lazy { Handler(Looper.getMainLooper()) }

    fun currentVersion(context: Context): String =
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "0"

    fun isNewer(remote: String, local: String): Boolean {
        val a = remote.split('.').map { it.toIntOrNull() ?: 0 }
        val b = local.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(a.size, b.size)) {
            val d = a.getOrElse(i) { 0 } - b.getOrElse(i) { 0 }
            if (d != 0) return d > 0
        }
        return false
    }

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 8000
        readTimeout = 15000
        setRequestProperty("User-Agent", "squat-counter-app")
    }

    /** ok=false 는 확인 실패(인터넷 없음 등) */
    fun check(context: Context, done: (update: Update?, ok: Boolean) -> Unit) {
        val local = currentVersion(context)
        thread {
            val result = runCatching {
                val c = open("https://api.github.com/repos/$REPO/releases/latest")
                val json = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
                val version = json.getString("tag_name").removePrefix("v")
                val assets = json.getJSONArray("assets")
                val url = (0 until assets.length()).map { assets.getJSONObject(it) }
                    .first { it.getString("name") == ASSET }.getString("browser_download_url")
                require(url.startsWith("https://github.com/$REPO/"))
                if (isNewer(version, local)) Update(version, url) else null
            }
            main.post { done(result.getOrNull(), result.isSuccess) }
        }
    }

    /** 설치 허용이 꺼져 있으면 설정 화면을 연다 */
    fun canInstall(context: Context) = context.packageManager.canRequestPackageInstalls()

    fun openInstallSetting(context: Context) = context.startActivity(
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
    )

    fun install(context: Context, update: Update, done: () -> Unit) {
        val app = context.applicationContext
        thread {
            runCatching {
                val installer = app.packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                params.setAppPackageName(app.packageName)
                val id = installer.createSession(params)
                installer.openSession(id).use { session ->
                    session.openWrite("app", 0, -1).use { out ->
                        open(update.url).inputStream.use { it.copyTo(out) }
                        session.fsync(out)
                    }
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                        if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                    val pi = PendingIntent.getBroadcast(app, id, Intent(app, InstallReceiver::class.java), flags)
                    session.commit(pi.intentSender)
                }
            }.onFailure {
                main.post { Toast.makeText(app, "업데이트를 받지 못했습니다. 인터넷을 확인해 주세요.", Toast.LENGTH_LONG).show() }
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
            else -> Toast.makeText(context, "업데이트 설치에 실패했습니다.", Toast.LENGTH_LONG).show()
        }
    }
}
