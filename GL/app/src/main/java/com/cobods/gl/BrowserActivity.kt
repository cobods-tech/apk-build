package com.cobods.gl

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.google.zxing.integration.android.IntentIntegrator
import org.json.JSONObject

class BrowserActivity : Activity() {
    private data class Tab(val web: WebView, var title: String, var url: String)
    private val tabs = mutableListOf<Tab>()
    private var current = 0
    private lateinit var root: LinearLayout
    private lateinit var tabStrip: LinearLayout
    private lateinit var address: EditText
    private lateinit var status: TextView
    private lateinit var stopButton: Button
    private var email = ""
    private var password = ""
    private var ended = false
    private var paused = false
    private val handler = Handler(Looper.getMainLooper())
    private var autoClose: Runnable? = null
    private var endClose: Runnable? = null
    private var manualInteraction = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        email = intent.getStringExtra("account_email").orEmpty()
        password = intent.getStringExtra("account_password").orEmpty()
        buildUi()
        addTab(intent.getStringExtra("url") ?: "https://www.netflix.com/login")
        scheduleInitialAutoClose()
    }

    private fun buildUi() {
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.rgb(245,247,251)) }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(8,8,8,8) }
        address = EditText(this).apply { isSingleLine = true; textSize = 13f; hint = "输入网址（仅 HTTPS）"; setTextColor(Color.DKGRAY) }
        top.addView(address, LinearLayout.LayoutParams(0, 46, 1f))
        top.addView(makeButton("前往") { navigate(address.text.toString()) })
        root.addView(top)
        val tabsScroll = HorizontalScrollView(this)
        tabStrip = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        tabsScroll.addView(tabStrip)
        root.addView(tabsScroll)
        val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; setPadding(4,6,4,6) }
        controls.addView(makeButton("刷新") { active()?.web?.reload() }, LinearLayout.LayoutParams(0, 44, 1f))
        controls.addView(makeButton("扫码") { launchScanner() }, LinearLayout.LayoutParams(0, 44, 1f))
        controls.addView(makeButton("填入账号") { fillCredentials() }, LinearLayout.LayoutParams(0, 44, 1f))
        stopButton = makeButton("停止") { stopOrContinue() }
        controls.addView(stopButton, LinearLayout.LayoutParams(0, 44, 1f))
        controls.addView(makeButton("结束") { endTask() }, LinearLayout.LayoutParams(0, 44, 1f))
        controls.addView(makeButton("关闭") { destroyBrowser(true) }, LinearLayout.LayoutParams(0, 44, 1f))
        root.addView(controls)
        status = TextView(this).apply { text = "自动关闭倒计时：2 分钟（触摸网页后转为手动模式）"; textSize = 11f; setTextColor(Color.GRAY); setPadding(12,5,12,8) }
        root.addView(status)
        setContentView(root)
    }

    private fun makeButton(label: String, action: () -> Unit): Button =
        Button(this).apply { text = label; textSize = 10f; isAllCaps = false; setOnClickListener { action() } }

    private fun active(): Tab? = tabs.getOrNull(current)

    private fun addTab(rawUrl: String) {
        val url = normalizeUrl(rawUrl) ?: run { toast("仅支持有效的 HTTP/HTTPS 地址"); return }
        if (tabs.size >= 3) { toast("最多同时打开 3 个标签页"); return }
        val view = WebView(this)
        view.settings.javaScriptEnabled = true
        view.settings.domStorageEnabled = true
        view.settings.loadsImagesAutomatically = true
        view.settings.javaScriptCanOpenWindowsAutomatically = false
        view.webChromeClient = WebChromeClient()
        view.webViewClient = object : WebViewClient() {
            override fun onPageFinished(v: WebView, finishedUrl: String) {
                val tab = tabs.firstOrNull { it.web === v } ?: return
                tab.url = finishedUrl
                tab.title = v.title?.take(18)?.ifBlank { finishedUrl } ?: finishedUrl
                if (tabs.indexOf(tab) == current) { address.setText(finishedUrl); refreshTabs() }
            }
        }
        val tab = Tab(view, "新标签", url)
        tabs.add(tab)
        current = tabs.lastIndex
        root.addView(view, root.indexOfChild(status), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        view.loadUrl(url)
        refreshTabs()
    }

    private fun refreshTabs() {
        tabStrip.removeAllViews()
        tabs.forEachIndexed { index, tab ->
            val b = makeButton((if (index == current) "● " else "") + (tab.title.ifBlank { "标签" })) { current = index; showCurrent() }
            tabStrip.addView(b)
            tabStrip.addView(makeButton("×") { removeTab(index) })
        }
        tabStrip.addView(makeButton("＋") { if (tabs.size < 3) addTab("https://www.google.com/") else toast("最多 3 个标签页") })
    }

    private fun showCurrent() {
        tabs.forEachIndexed { index, tab -> tab.web.visibility = if (index == current) View.VISIBLE else View.GONE }
        active()?.let { address.setText(it.url) }
        refreshTabs()
    }

    private fun removeTab(index: Int) {
        if (tabs.size <= 1) { destroyBrowser(true); return }
        val tab = tabs.removeAt(index)
        tab.web.stopLoading()
        root.removeView(tab.web)
        destroyWebView(tab.web)
        if (current >= tabs.size) current = tabs.lastIndex else if (index < current) current--
        showCurrent()
    }

    private fun normalizeUrl(raw: String): String? {
        var value = raw.trim()
        if (value.isEmpty()) return null
        if (!value.contains("://")) value = "https://$value"
        val uri = android.net.Uri.parse(value)
        if (uri.scheme != "https" && uri.scheme != "http") return null
        if (uri.host.isNullOrBlank()) return null
        return value
    }

    private fun navigate(raw: String) {
        val url = normalizeUrl(raw) ?: run { toast("网址格式不正确"); return }
        active()?.let { it.url = url; it.web.loadUrl(url); address.setText(url) }
    }

    private fun fillCredentials() {
        val tab = active() ?: return
        if (android.net.Uri.parse(tab.url).scheme != "https") { toast("为保护密码，只允许在 HTTPS 页面填入"); return }
        if (email.isBlank() && password.isBlank()) { toast("当前没有关联账号，请从账号管理页面进入登录"); return }
        val js = """
            (function(){
              const e=${JSONObject.quote(email)}, p=${JSONObject.quote(password)};
              const inputs=[...document.querySelectorAll('input')];
              const user=inputs.find(x=>/email|user|login|identifier/i.test((x.type||'')+' '+(x.name||'')+' '+(x.id||'')+' '+(x.autocomplete||''))) || inputs.find(x=>x.type==='email') || inputs.find(x=>x.type==='text');
              const pass=inputs.find(x=>x.type==='password');
              function set(el,val){if(!el)return false;const setter=Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value').set;setter.call(el,val);el.dispatchEvent(new Event('input',{bubbles:true}));el.dispatchEvent(new Event('change',{bubbles:true}));return true}
              const a=set(user,e), b=set(pass,p); return a||b;
            })();
        """.trimIndent()
        tab.web.evaluateJavascript(js) { result -> toast(if (result == "true") "已尝试填入账号密码，请核对后手动登录" else "未识别到登录输入框，可在页面手动填写") }
    }

    private fun stopOrContinue() {
        val web = active()?.web ?: return
        if (!paused) { web.stopLoading(); paused = true; stopButton.text = "继续"; toast("已停止当前页面加载") }
        else { web.reload(); paused = false; stopButton.text = "停止"; toast("已继续加载当前页面") }
    }

    private fun launchScanner() {
        try { IntentIntegrator(this).setDesiredBarcodeFormats(IntentIntegrator.QR_CODE).setPrompt("扫描登录二维码").setBeepEnabled(false).setOrientationLocked(false).initiateScan() }
        catch (_: Exception) { toast("扫码启动失败") }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val result = IntentIntegrator.parseActivityResult(requestCode, resultCode, data)
        if (result != null) {
            if (result.contents != null) {
                val url = normalizeUrl(result.contents)
                if (url != null) addTab(url) else toast("二维码不是可打开的网址")
            }
        } else super.onActivityResult(requestCode, resultCode, data)
    }

    private fun scheduleInitialAutoClose() {
        autoClose = Runnable { if (!manualInteraction && !ended) destroyBrowser(false) }.also { handler.postDelayed(it, 120_000) }
    }

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        if (!ended && !manualInteraction) {
            manualInteraction = true
            autoClose?.let { handler.removeCallbacks(it) }
            status.text = "手动浏览模式 · 关闭按钮可立即清理浏览器会话"
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun endTask() {
        if (ended) return
        ended = true
        paused = true
        stopButton.isEnabled = false
        active()?.web?.stopLoading()
        autoClose?.let { handler.removeCallbacks(it) }
        status.text = "任务已结束；页面将在 2 分钟后清理并关闭"
        endClose = Runnable { destroyBrowser(false) }.also { handler.postDelayed(it, 120_000) }
    }

    private fun destroyBrowser(manual: Boolean) {
        autoClose?.let { handler.removeCallbacks(it) }
        endClose?.let { handler.removeCallbacks(it) }
        tabs.forEach { it.web.stopLoading() }
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
        WebStorage.getInstance().deleteAllData()
        tabs.forEach { destroyWebView(it.web) }
        tabs.clear()
        password = ""
        email = ""
        if (manual) toast("浏览器已关闭，会话数据已清理")
        finish()
    }

    private fun destroyWebView(web: WebView) {
        try {
            web.loadUrl("about:blank")
            web.clearHistory()
            web.clearCache(true)
            web.clearFormData()
            (web.parent as? ViewGroup)?.removeView(web)
            web.destroy()
        } catch (_: Exception) {}
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    @Deprecated("Deprecated in Android")
    override fun onBackPressed() {
        destroyBrowser(true)
    }

    override fun onDestroy() {
        autoClose?.let { handler.removeCallbacks(it) }
        endClose?.let { handler.removeCallbacks(it) }
        super.onDestroy()
    }
}
