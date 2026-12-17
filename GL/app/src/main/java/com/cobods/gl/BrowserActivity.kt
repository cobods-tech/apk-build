package com.cobods.gl

import android.app.Activity
import android.app.AlertDialog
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
import android.widget.FrameLayout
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
    private lateinit var root: FrameLayout
    private var homeUrl = "https://www.google.com/"
    private var floatMenu: LinearLayout? = null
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
    private var airportLogin = false
    private lateinit var monitorLayer: FrameLayout
    private var accountLabel = "浏览器"
    private var captchaDialog: AlertDialog? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        email = intent.getStringExtra("account_email").orEmpty()
        password = intent.getStringExtra("account_password").orEmpty()
        airportLogin = intent.getBooleanExtra("airport_login", false)
        accountLabel = intent.getStringExtra("account_label").orEmpty().ifBlank { "浏览器" }
        buildUi()
        resizeCompactWindow()
        reportProgress("正在打开浏览器")
        val initialUrl = intent.getStringExtra("url").orEmpty()
        if (initialUrl.isBlank()) addBlankTab() else addTab(initialUrl)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        email = intent.getStringExtra("account_email").orEmpty()
        password = intent.getStringExtra("account_password").orEmpty()
        airportLogin = intent.getBooleanExtra("airport_login", false)
        accountLabel = intent.getStringExtra("account_label").orEmpty().ifBlank { "浏览器" }
        val url = intent.getStringExtra("url").orEmpty()
        if (url.isBlank()) {
            if (tabs.isEmpty()) addBlankTab() else showCurrent()
        } else addTab(url)
    }

    private fun buildUi() {
        window.setBackgroundDrawableResource(android.R.color.transparent)
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        window.attributes = window.attributes.apply { dimAmount = 0.32f }
        root = FrameLayout(this).apply {
            setBackground(android.graphics.drawable.GradientDrawable().apply {
                setColor(0xFFF8FAFD.toInt()); cornerRadius = dp(18).toFloat()
                setStroke(dp(1), 0xFFE0E8F0.toInt())
            })
            clipToOutline = true
        }
        address = EditText(this).apply {
            isSingleLine = true; textSize = 12f; hint = "输入网址"; setPadding(dp(9), 0, dp(9), 0)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.WHITE); cornerRadius = dp(9).toFloat(); setStroke(dp(1), 0xFFE0E7EF.toInt())
            }
            setOnEditorActionListener { _, _, _ -> navigate(text.toString()); true }
        }
        tabStrip = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        status = TextView(this).apply { text = "准备中"; textSize = 10f; setTextColor(0xFF52677D.toInt()); setPadding(dp(8), dp(4), dp(8), dp(4)); maxLines = 1 }
        stopButton = makeButton("刷新") { stopOrContinue() }
        val toolbar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        toolbar.addView(TextView(this).apply { text = "GL 浏览器"; textSize = 13f; setTextColor(0xFF23364D.toInt()) }, LinearLayout.LayoutParams(dp(72), dp(42)))
        toolbar.addView(status, LinearLayout.LayoutParams(0, dp(42), 1f))
        fun control(label: String, action: () -> Unit) {
            toolbar.addView(makeButton(label) { action() }.apply {
                textSize = 9f; minWidth = dp(42); setPadding(dp(2), 0, dp(2), 0)
                setTextColor(0xFF315B80.toInt())
                backgroundTintList = android.content.res.ColorStateList.valueOf(0xFFEAF2FA.toInt())
            }, LinearLayout.LayoutParams(dp(48), dp(38)).apply { leftMargin = dp(2) })
        }
        stopButton = makeButton("刷新") { stopOrContinue() }.apply { textSize = 9f; minWidth = dp(48) }
        toolbar.addView(stopButton, LinearLayout.LayoutParams(dp(52), dp(38)))
        control("标签") { showTabsDialog() }
        control("监控") { setMonitorLocked(true) }
        control("最小化") { minimizeBrowser() }
        control("销毁") { destroyBrowser(true) }
        root.addView(toolbar, FrameLayout.LayoutParams(-1, dp(44), Gravity.TOP))
        root.addView(address, FrameLayout.LayoutParams(-1, dp(36), Gravity.TOP).apply { setMargins(dp(7), dp(46), dp(7), 0) })
        monitorLayer = FrameLayout(this)
        monitorLayer.addView(View(this).apply {
            setBackgroundColor(0x1A55A9E8); isClickable = true; isFocusable = true
            setOnTouchListener { _, _ -> true }
        }, FrameLayout.LayoutParams(-1, -1))
        val unlock = TextView(this).apply {
            text = "×"; textSize = 22f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
            background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(0xDD277DBB.toInt()) }
            setOnClickListener { monitorLayer.visibility = View.GONE; status.text = "手动操作模式" }
        }
        monitorLayer.addView(unlock, FrameLayout.LayoutParams(dp(34), dp(34), Gravity.TOP or Gravity.END).apply { setMargins(0, dp(7), dp(7), 0) })
        root.addView(monitorLayer, FrameLayout.LayoutParams(-1, -1).apply { topMargin = dp(86) })
        setContentView(root)
    }

    private fun resizeCompactWindow() {
        val dm = resources.displayMetrics
        window.setLayout((dm.widthPixels * 0.92f).toInt(), (dm.heightPixels * 0.78f).toInt())
        window.setGravity(Gravity.CENTER)
    }

    private fun setMonitorLocked(locked: Boolean) {
        monitorLayer.visibility = if (locked) View.VISIBLE else View.GONE
        status.text = if (locked) "监控模式 · 仅查看" else "手动操作模式"
    }

    private fun reportProgress(action: String, finished: Boolean = false) {
        if (::status.isInitialized) status.text = action
        val now = System.currentTimeMillis()
        val prefs = getSharedPreferences("gl_data", MODE_PRIVATE)
        val previous = try { JSONObject(prefs.getString("browser_progress", "{}") ?: "{}").optLong("time", now) } catch (_: Exception) { now }
        val duration = ((now - previous).coerceAtLeast(0L) / 1000L).toInt()
        val event = JSONObject().put("time", now).put("account", accountLabel)
            .put("action", action).put("finished", finished).put("durationSeconds", duration)
        prefs.edit().putString("browser_progress", event.toString()).apply()
        try {
            val rows = org.json.JSONArray(prefs.getString("message_logs", "[]") ?: "[]")
            rows.put(JSONObject().put("time", now).put("type", "operation")
                .put("title", "【$accountLabel】$action").put("detail", if (duration > 0) "上一阶段耗时 ${duration}s" else ""))
            while (rows.length() > 100) rows.remove(0)
            prefs.edit().putString("message_logs", rows.toString()).apply()
        } catch (_: Exception) { }
    }

    private fun minimizeBrowser() {
        reportProgress("浏览器已最小化，任务继续执行")
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP))
    }
    private fun dp(value: Int): Int    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun toggleBrowserMenu() { /* legacy floating browser orb removed */ }

    private fun addBlankTab() {
        if (tabs.size >= 12) { toast("最多同时打开 12 个标签页"); return }
        val view = WebView(this)
        view.settings.javaScriptEnabled = false
        view.settings.domStorageEnabled = false
        view.settings.textZoom = 80
        view.setBackgroundColor(Color.WHITE)
        view.webViewClient = WebViewClient()
        val html = """<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1"><style>body{font-family:sans-serif;font-size:80%;color:#667085;padding:28px;background:#f7f9fc}h2{font-size:1.2em;color:#243b53}p{line-height:1.7}</style></head><body><h2>新标签页</h2><p>点击右下角悬浮球，选择地址栏打开网页。</p></body></html>"""
        tabs.add(Tab(view, "新标签页", ""))
        current = tabs.lastIndex
        root.addView(view, 0, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        view.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
        refreshTabs()
    }

    private fun showAddressDialog() {
        val input = EditText(this).apply {
            setSingleLine(true); setText(active()?.url.orEmpty()); selectAll()
            hint = "https://… 或输入搜索内容"
        }
        AlertDialog.Builder(this).setTitle("地址栏")
            .setView(input)
            .setNegativeButton("取消", null)
            .setPositiveButton("前往") { _, _ ->
                val raw = input.text.toString().trim()
                val candidate = if (raw.contains("://") || raw.contains(".") && !raw.contains(" ")) raw
                    else "https://www.google.com/search?q=" + android.net.Uri.encode(raw)
                navigate(candidate)
            }.show()
    }

    private fun showTabsDialog() {
        val labels = tabs.mapIndexed { index, tab ->
            (if (index == current) "✓ " else "") + (tab.title.ifBlank { tab.url })
        }.toMutableList()
        labels.add("＋ 新建标签页")
        AlertDialog.Builder(this).setTitle("标签页")
            .setItems(labels.toTypedArray()) { _, which ->
                if (which == tabs.size) addTab(homeUrl) else { current = which; showCurrent() }
            }.setNegativeButton("关闭", null).show()
    }

    private fun makeButton(label: String, action: () -> Unit): Button =
        Button(this).apply { text = label; textSize = 10f; isAllCaps = false; setOnClickListener { action() } }

    private fun active(): Tab? = tabs.getOrNull(current)

    private fun addTab(rawUrl: String) {
        if (rawUrl.isBlank()) { addBlankTab(); return }
        val url = normalizeUrl(rawUrl) ?: run { toast("仅支持有效的 HTTP/HTTPS 地址"); return }
        if (tabs.isEmpty()) homeUrl = url
        if (tabs.size >= 12) { toast("最多同时打开 12 个标签页"); return }
        val view = WebView(this)
        view.settings.javaScriptEnabled = true
        view.settings.domStorageEnabled = true
        view.settings.loadsImagesAutomatically = true
        view.settings.cacheMode = android.webkit.WebSettings.LOAD_DEFAULT
        view.settings.databaseEnabled = true
        view.settings.useWideViewPort = true
        view.settings.textZoom = 80
        view.settings.loadWithOverviewMode = true
        view.setInitialScale(80)
        view.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        view.settings.javaScriptCanOpenWindowsAutomatically = false
        view.webChromeClient = WebChromeClient()
        view.addJavascriptInterface(AirportBridge(), "GLAirport")
        view.webViewClient = object : WebViewClient() {
            override fun onPageStarted(v: WebView, url: String, favicon: android.graphics.Bitmap?) {
                if (::status.isInitialized) status.text = "正在加载页面…"
                if (::stopButton.isInitialized) stopButton.text = "暂停"
                reportProgress("正在加载网页")
            }
            override fun onPageFinished(v: WebView, finishedUrl: String) {
                if (::status.isInitialized) { status.text = "加载完成"; stopButton.text = "刷新"; handler.postDelayed({ if (::status.isInitialized) status.text = "" }, 1200) }
                if (airportLogin && email.isNotBlank() && password.isNotBlank()) handler.postDelayed({ if (!ended) { reportProgress("正在输入账户"); injectAirportLogin(v) } }, 450)
                val tab = tabs.firstOrNull { it.web === v } ?: return
                tab.url = finishedUrl
                tab.title = v.title?.take(18)?.ifBlank { finishedUrl } ?: finishedUrl
                if (tabs.indexOf(tab) == current) { address.setText(finishedUrl); refreshTabs() }
            }
        }
        val tab = Tab(view, "新标签", url)
        tabs.add(tab)
        current = tabs.lastIndex
        root.addView(view, 0, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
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
        tabStrip.addView(makeButton("＋") { if (tabs.size < 12) addTab("https://www.google.com/") else toast("最多 12 个标签页") })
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

    inner class AirportBridge {
        @android.webkit.JavascriptInterface fun onCaptcha() { runOnUiThread { showCaptchaDialog() } }
        @android.webkit.JavascriptInterface fun onStatus(message: String) { runOnUiThread { if (::status.isInitialized) reportProgress(message) } }
    }
    private fun showCaptchaDialog() {
        if (isFinishing || captchaDialog?.isShowing == true) return
        captchaDialog = AlertDialog.Builder(this).setTitle("需要人工验证")
            .setMessage("机场网站要求完成人机验证。点击“验证”后，请在网页中手动完成；GL 不会绕过验证。")
            .setNegativeButton("关闭") { _, _ -> destroyBrowser(true) }
            .setPositiveButton("验证") { dialog, _ -> dialog.dismiss(); active()?.web?.evaluateJavascript("window.__glManualVerify=true", null); status.text = "请在机场网页中完成验证，完成后将继续登录流程" }
            .setCancelable(false).create().also { it.show() }
    }
    private fun injectAirportLogin(view: WebView) {
        val script = "(function(){\n if(window.__glAirportLoginStarted)return; window.__glAirportLoginStarted=true;\n const user=__USER__,pass=__PASS__;\n const visible=x=>{const r=x.getBoundingClientRect();return r.width>0&&r.height>0&&!x.disabled};\n const set=(x,v)=>{if(!x)return false;const d=Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value');if(d&&d.set)d.set.call(x,v);else x.value=v;x.dispatchEvent(new Event('input',{bubbles:true}));x.dispatchEvent(new Event('change',{bubbles:true}));return true};\n const challenge=()=>[...document.querySelectorAll('iframe,input,[class*=captcha],[id*=captcha],[class*=geetest],[class*=turnstile]')].some(x=>visible(x)&&/captcha|verify|verification|验证码|人机验证|geetest|turnstile|recaptcha/i.test([x.name,x.id,x.placeholder,x.className,x.src,x.title,x.getAttribute('aria-label')].join(' ')));\n const submit=()=>[...document.querySelectorAll('button,input[type=submit],[role=button]')].find(x=>visible(x)&&/登录|登入|sign in|log in|submit/i.test(x.innerText||x.value||''));\n let clicked=false,asked=false;\n const tick=()=>{const fields=[...document.querySelectorAll('input')].filter(visible),pw=fields.find(x=>x.type==='password'),em=fields.find(x=>/email|text|tel/.test(x.type)&&x!==pw);\n if(pw&&em){GLAirport.onStatus('正在输入账户');set(em,user);GLAirport.onStatus('正在输入密码');set(pw,pass);}\n if(challenge()){if(!asked){asked=true;GLAirport.onStatus('等待人工验证');GLAirport.onCaptcha();}return;}\n if(asked&&!window.__glManualVerify)return;\n if(pw&&em&&!clicked){const btn=submit();if(btn){clicked=true;GLAirport.onStatus('正在提交登录');btn.click();}}\n if(!pw&&asked)GLAirport.onStatus('验证完成，正在检查登录状态');\n };\n tick();window.__glAirportTimer=setInterval(tick,1200);\n})();".replace("__USER__", JSONObject.quote(email)).replace("__PASS__", JSONObject.quote(password))
        view.evaluateJavascript(script, null)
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
        if (web.progress in 1..99 && !paused) { web.stopLoading(); paused = true; stopButton.text = "刷新"; reportProgress("已暂停网页加载") }
        else { web.reload(); paused = false; stopButton.text = "暂停"; reportProgress("正在刷新网页") }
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

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean = super.dispatchTouchEvent(ev)

    private fun endTask() { /* task lifecycle is owned by the shared task manager */ }

    private fun destroyBrowser(manual: Boolean) {
        reportProgress("正在销毁浏览器")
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
        reportProgress("浏览器已销毁", true)
        if (manual) toast("浏览器已销毁，会话数据已清理")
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
        reportProgress("浏览器已最小化，任务继续执行")
        // Keep this shared Activity and its live WebViews in the task.
        startActivity(Intent(this, MainActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP
        ))
    }

    override fun onDestroy() {
        autoClose?.let { handler.removeCallbacks(it) }
        endClose?.let { handler.removeCallbacks(it) }
        super.onDestroy()
    }
}
