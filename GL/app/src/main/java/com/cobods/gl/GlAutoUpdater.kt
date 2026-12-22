package com.cobods.gl

import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.widget.Toast
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

class GlAutoUpdater(private val activity: Activity) {
    private val prefs = activity.getSharedPreferences("gl_update", Context.MODE_PRIVATE)
    private val executor = Executors.newSingleThreadExecutor()
    private var receiverRegistered = false
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != DownloadManager.ACTION_DOWNLOAD_COMPLETE) return
            val id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
            if (id != prefs.getLong("download_id", -2L)) return
            val manager = activity.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            val query = DownloadManager.Query().setFilterById(id)
            manager.query(query).use { cursor ->
                if (!cursor.moveToFirst()) return
                val status = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                if (status == DownloadManager.STATUS_SUCCESSFUL) {
                    val uri = manager.getUriForDownloadedFile(id) ?: return
                    prefs.edit().putString("install_uri", uri.toString()).apply()
                    Toast.makeText(activity, "GL 更新包已下载", Toast.LENGTH_LONG).show()
                    installPending()
                } else if (status == DownloadManager.STATUS_FAILED) {
                    Toast.makeText(activity, "更新包下载失败，请稍后重试", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    fun start() {
        if (!receiverRegistered) {
            val filter = IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE)
            if (Build.VERSION.SDK_INT >= 33) activity.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            else registerLegacyReceiver(filter)
            receiverRegistered = true
        }
        installPending()
        val last = prefs.getLong("last_check", 0L)
        if (System.currentTimeMillis() - last > 6L * 60L * 60L * 1000L) checkForUpdates(false)
    }

    @Suppress("DEPRECATION")
    private fun registerLegacyReceiver(filter: IntentFilter) {
        activity.registerReceiver(receiver, filter)
    }

    fun checkForUpdates(manual: Boolean) {
        executor.execute {
            try {
                val connection = (URL("https://api.github.com/repos/cobods-tech/apk-build-web/releases/tags/latest").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 12000
                    readTimeout = 15000
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "GL-web-Android-Updater")
                }
                val json = connection.inputStream.bufferedReader().use { it.readText() }
                connection.disconnect()
                val release = JSONObject(json)
                val assets = release.optJSONArray("assets") ?: throw IllegalStateException("没有可下载的 APK")
                var downloadUrl = ""
                var remoteVersion = ""
                var assetName = ""
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    val name = asset.optString("name")
                    val match = Regex("""GL-web-(\d+\.\d+\.\d+)-coexist\.apk""").matchEntire(name) ?: continue
                    assetName = name
                    remoteVersion = match.groupValues[1]
                    downloadUrl = asset.optString("browser_download_url")
                    break
                }
                if (downloadUrl.isBlank()) throw IllegalStateException("最新版发布记录中没有 APK")
                prefs.edit().putLong("last_check", System.currentTimeMillis()).apply()
                val updateAvailable = compareVersions(remoteVersion, BuildConfig.VERSION_NAME) > 0
                activity.runOnUiThread {
                    if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                    if (updateAvailable) {
                        AlertDialog.Builder(activity)
                            .setTitle("发现 GL 新版本")
                            .setMessage("当前版本：${BuildConfig.VERSION_NAME}\n最新版本：$remoteVersion\n\n是否下载更新包？")
                            .setNegativeButton("稍后") { _, _ -> }
                            .setPositiveButton("下载更新") { _, _ -> download(downloadUrl, assetName) }
                            .show()
                    } else if (manual) {
                        Toast.makeText(activity, "当前已经是最新版本", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (e: Exception) {
                activity.runOnUiThread {
                    if (manual && !activity.isFinishing) Toast.makeText(activity, "检查更新失败：" + (e.message ?: "网络错误"), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun compareVersions(left: String, right: String): Int {
        val a = left.split(".").map { it.toIntOrNull() ?: 0 }
        val b = right.split(".").map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(a.size, b.size)) {
            val diff = (a.getOrNull(i) ?: 0).compareTo(b.getOrNull(i) ?: 0)
            if (diff != 0) return diff
        }
        return 0
    }

    private fun download(url: String, fileName: String) {
        try {
            val request = DownloadManager.Request(Uri.parse(url))
                .setTitle("GL 更新包")
                .setDescription("正在下载 $fileName")
                .setMimeType("application/vnd.android.package-archive")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalFilesDir(activity, Environment.DIRECTORY_DOWNLOADS, fileName)
            val manager = activity.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            val id = manager.enqueue(request)
            prefs.edit().putLong("download_id", id).apply()
            Toast.makeText(activity, "已开始下载 GL 更新包", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(activity, "无法开始下载：" + (e.message ?: "未知错误"), Toast.LENGTH_LONG).show()
        }
    }

    fun installPending() {
        val raw = prefs.getString("install_uri", null) ?: return
        val uri = Uri.parse(raw)
        if (Build.VERSION.SDK_INT >= 26 && !activity.packageManager.canRequestPackageInstalls()) {
            try {
                activity.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + activity.packageName)))
                Toast.makeText(activity, "请允许 GL 安装应用，然后返回 GL 继续安装", Toast.LENGTH_LONG).show()
            } catch (_: Exception) {
                Toast.makeText(activity, "请在系统设置中允许安装未知应用", Toast.LENGTH_LONG).show()
            }
            return
        }
        try {
            val install = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            activity.startActivity(install)
            prefs.edit().remove("install_uri").apply()
        } catch (e: Exception) {
            Toast.makeText(activity, "无法启动系统安装程序：" + (e.message ?: "未知错误"), Toast.LENGTH_LONG).show()
        }
    }

    fun stop() {
        if (receiverRegistered) {
            try { activity.unregisterReceiver(receiver) } catch (_: Exception) { }
            receiverRegistered = false
        }
        executor.shutdown()
    }
}
