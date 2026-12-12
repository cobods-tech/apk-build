package com.cobods.gl

import android.Manifest
import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.google.zxing.integration.android.IntentIntegrator
import org.json.JSONArray
import java.util.concurrent.TimeUnit

class MainActivity : Activity() {
    private lateinit var web: WebView
    private val prefs by lazy { getSharedPreferences("gl_data", Context.MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        createNotificationChannel()
        web = WebView(this)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.allowFileAccess = true
        web.webChromeClient = WebChromeClient()
        web.webViewClient = WebViewClient()
        web.addJavascriptInterface(Bridge(), "GLNative")
        setContentView(web)
        web.loadUrl("file:///android_asset/index.html")
        if (prefs.getBoolean("airport_monitor_enabled", true)) scheduleMonitor()
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 301)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel("gl_airport", "机场流量提醒", NotificationManager.IMPORTANCE_HIGH)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun scheduleMonitor() {
        val request = PeriodicWorkRequestBuilder<AirportMonitorWorker>(1, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(this).enqueueUniquePeriodicWork("gl_airport_hourly", ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    inner class Bridge {
        @JavascriptInterface fun saveAirports(json: String) {
            prefs.edit().putString("airport_accounts", json).apply()
            if (prefs.getBoolean("airport_monitor_enabled", true)) scheduleMonitor()
        }
        @JavascriptInterface fun loadAirports(): String = prefs.getString("airport_accounts", "[]") ?: "[]"
        @JavascriptInterface fun loadAirportStats(): String = prefs.getString("airport_stats", "{}") ?: "{}"
        @JavascriptInterface fun isAirportMonitoringEnabled(): Boolean = prefs.getBoolean("airport_monitor_enabled", true)
        @JavascriptInterface fun setAirportMonitoring(enabled: Boolean) {
            prefs.edit().putBoolean("airport_monitor_enabled", enabled).apply()
            if (enabled) scheduleMonitor() else WorkManager.getInstance(this@MainActivity).cancelUniqueWork("gl_airport_hourly")
        }
        @JavascriptInterface fun runAirportCheck() {
            if (prefs.getBoolean("airport_monitor_enabled", true)) {
                val request = androidx.work.OneTimeWorkRequestBuilder<AirportMonitorWorker>()
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
                WorkManager.getInstance(this@MainActivity).enqueue(request)
            }
        }
        @JavascriptInterface fun scanQr() {
            runOnUiThread {
                try { IntentIntegrator(this@MainActivity).setDesiredBarcodeFormats(IntentIntegrator.QR_CODE).setPrompt("扫描电视或设备上的登录二维码").setBeepEnabled(false).setOrientationLocked(false).initiateScan() }
                catch (_: Exception) { showNotice("扫码暂不可用", "请检查相机权限后重试") }
            }
        }
        @JavascriptInterface fun openExternal(url: String) {
            runOnUiThread {
                try {
                    val uri = android.net.Uri.parse(url)
                    if (uri.scheme == "https" || uri.scheme == "http") startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, uri))
                } catch (_: Exception) {}
            }
        }
        @JavascriptInterface fun showNotice(title: String, message: String) {
            val n = NotificationCompat.Builder(this@MainActivity, "gl_airport")
                .setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle(title).setContentText(message)
                .setPriority(NotificationCompat.PRIORITY_HIGH).setAutoCancel(true).build()
            getSystemService(NotificationManager::class.java).notify((System.currentTimeMillis() % 100000).toInt(), n)
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        val result = IntentIntegrator.parseActivityResult(requestCode, resultCode, data)
        if (result != null && result.contents != null) {
            val value = result.contents
            web.evaluateJavascript("window.onQrScanned && window.onQrScanned(" + org.json.JSONObject.quote(value) + ")", null)
        } else super.onActivityResult(requestCode, resultCode, data)
    }

    @Deprecated("Deprecated in Android")
    override fun onBackPressed() {
        if (::web.isInitialized && web.canGoBack()) web.goBack() else super.onBackPressed()
    }
}
