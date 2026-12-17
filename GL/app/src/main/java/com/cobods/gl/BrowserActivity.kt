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
    private lateinit var root: LinearLayout
    private lateinit var webFrame: FrameLayout
    private var monitorOverlay: FrameLayout? = null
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
    private var captchaDialog: AlertDialog? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        email = intent.getStringExtra("account_email").orEmpty()
        password = intent.getStringExtra("account_password").orEmpty()
        airportLogin = intent.getBooleanExtra("airport_login", false)
        buildUi()
        val initialUrl = intent.getStringExtra("url").orEmpty()
        if (initialUrl.isBlank()) addBlankTab() else addTab(initialUrl)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        email = intent.getStringExtra("account_email").orEmpty()
        password = intent.getStringExtra("account_password").orEmpty()
        airportLogin = intent.getBooleanExtra("airport_login", false)
        val url = intent.getStringExtra("url").orEmpty()
        if (url.isBlank()) {
            if (tabs.isEmpty()) addBlankTab() else showCurrent()
        } else addTab(url)
    }

    private fun buildUi() {
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.WHITE) }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(5), dp(4), dp(5), dp(4)); setBackgroundColor(0xFFF7F8FA.toInt()) }
        stopButton = Button(this).apply { text = "刷新"; textSize = 11f; isAllCaps = false; setOnClickListener { stopOrContinue() } }
        top.addView(stopButton, LinearLayout.LayoutParams(0, dp(42), 1f))
        fun addTop(label: String, action: () -> Unit) { val b=Button(this).apply { text=label; textSize=11f; isAllCaps=false; setOnClickListener { action() } }; top.addView(b, LinearLayout.LayoutParams(0,dp(42),1f)) }
        addTop("标签") { showTabsDialog() }
        addTop("监控") { showMonitor() }
        addTop("最小化") { minimizeBrowser() }
        addTop("销毁") { destroyBrowser(true) }
        root.addView(top, LinearLayout.LayoutParams(-1, dp(50)))
        val addressRow=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL; setPadding(dp(9),dp(4),dp(9),dp(4)); setBackgroundColor(0xFFF7F8FA.toInt()) }
        address=EditText(this).apply { isSingleLine=true; textSize=14f; hint="输入网址或搜索内容"; setOnEditorActionListener { _,_,_-> navigate(text.toString()); true } }
        addressRow.addView(address,LinearLayout.LayoutParams(0,dp(44),1f))
        val go=Button(this).apply { text="前往"; textSize=11f; isAllCaps=false; setOnClickListener { navigate(address.text.toString()) } }
        addressRow.addView(go,LinearLayout.LayoutParams(dp(58),dp(44)))
        root.addView(addressRow,LinearLayout.LayoutParams(-1,dp(54)))
        status=TextView(this).apply { text="正在连接…"; textSize=11f; setPadding(dp(10),dp(3),dp(10),dp(3)); setTextColor(0xFF64748B.toInt()); setBackgroundColor(0xFFF7F8FA.toInt()) }
        root.addView(status,LinearLayout.LayoutParams(-1,dp(22)))
        webFrame=FrameLayout(this).apply { setBackgroundColor(Color.WHITE) }
        root.addView(webFrame,LinearLayout.LayoutParams(-1,0,1f))
        val bottom=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL; setPadding(dp(5),dp(3),dp(5),dp(3)); setBackgroundColor(0xFFF2F3F5.toInt()) }
        fun addBottom(label:String, action:()->Unit) { val b=Button(this).apply { text=label; textSize=11f; isAllCaps=false; setOnClickListener { action() } }; bottom.addView(b,LinearLayout.LayoutParams(0,dp(48),1f)) }
        addBottom("后退") { active()?.web?.let { if(it.canGoBack()) it.goBack() } }
        addBottom("主页") { navigate(homeUrl) }
        addBottom("前进") { active()?.web?.let { if(it.canGoForward()) it.goForward() } }
        addBottom("标签") { showTabsDialog() }
        addBottom("菜单") { showBrowserActions() }
        root.addView(bottom,LinearLayout.LayoutParams(-1,dp(54)))
        setContentView(root)
    }

    private fun showMonitor() {
        if (!::webFrame.isInitialized || monitorOverlay != null) return
        val overlay=FrameLayout(this).apply { setBackgroundColor(0x1A55A8FF); isClickable=true; isFocusable=true }
        val close=Button(this).apply {
            text="×"; textSize=22f; isAllCaps=false
            background=android.graphics.drawable.GradientDrawable().apply { shape=android.graphics.drawable.GradientDrawable.OVAL; setColor(0xCC2563EB.toInt()) }
            setTextColor(Color.WHITE)
            setOnClickListener { webFrame.removeView(overlay); monitorOverlay=null; status.text="手动操作模式" }
        }
        overlay.addView(close,FrameLayout.LayoutParams(dp(42),dp(42),Gravity.END or Gravity.TOP).apply { setMargins(0,dp(7),dp(7),0) })
        webFrame.addView(overlay,FrameLayout.LayoutParams(-1,-1)); monitorOverlay=overlay
        status.text="监控模式 · 网页触摸已锁定"
    }

    private fun showBrowserActions() {
        val choices=arrayOf("刷新页面","地址栏","监控模式","最小化","销毁")
        AlertDialog.Builder(this).setTitle("浏览器").setItems(choices) { _,i ->
            when(i) { 0->active()?.web?.reload(); 1->showAddressDialog(); 2->showMonitor(); 3->minimizeBrowser(); 4->destroyBrowser(true) }
        }.show()
    }

    private fun minimizeBrowser() {
        startActivity(Intent(this,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP))
    }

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
        webFrame.addView(view, 0, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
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
            }
            override fun onPageFinished(v: WebView, finishedUrl: String) {
                if (::status.isInitialized) { status.text = "加载完成"; handler.postDelayed({ if (::status.isInitialized) status.text = "" }, 1200) }
                if (airportLogin && email.isNotBlank() && password.isNotBlank()) handler.postDelayed({ if (!ended) injectAirportLogin(v) }, 450)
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
        @android.webkit.JavascriptInterface fun onStatus(message: String) { runOnUiThread { if (::status.isInitialized) status.text = "机场登录：" + message } }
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
        val script = "(function(){\n if(window.__glAirportLoginStarted)return; window.__glAirportLoginStarted=true;\n const user=__USER__,pass=__PASS__;\n const visible=x=>{const r=x.getBoundingClientRect();return r.width>0&&r.height>0&&!x.disabled};\n const set=(x,v)=>{if(!x)return false;const d=Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value');if(d&&d.set)d.set.call(x,v);else x.value=v;x.dispatchEvent(new Event('input',{bubbles:true}));x.dispatchEvent(new Event('change',{bubbles:true}));return true};\n const challenge=()=>[...document.querySelectorAll('iframe,input,[class*=captcha],[id*=captcha],[class*=geetest],[class*=turnstile]')].some(x=>visible(x)&&/captcha|verify|verification|验证码|人机验证|geetest|turnstile|recaptcha/i.test([x.name,x.id,x.placeholder,x.className,x.src,x.title,x.getAttribute('aria-label')].join(' ')));\n const submit=()=>[...document.querySelectorAll('button,input[type=submit],[role=button]')].find(x=>visible(x)&&/登录|登入|sign in|log in|submit/i.test(x.innerText||x.value||''));\n let clicked=false,asked=false;\n const tick=()=>{const fields=[...document.querySelectorAll('input')].filter(visible),pw=fields.find(x=>x.type==='password'),em=fields.find(x=>/email|text|tel/.test(x.type)&&x!==pw);\n if(pw&&em){set(em,user);set(pw,pass);}\n if(challenge()){if(!asked){asked=true;GLAirport.onStatus('等待人工验证');GLAirport.onCaptcha();}return;}\n if(asked&&!window.__glManualVerify)return;\n if(pw&&em&&!clicked){const btn=submit();if(btn){clicked=true;GLAirport.onStatus('正在提交登录');btn.click();}}\n if(!pw&&asked)GLAirport.onStatus('验证完成，正在检查登录状态');\n };\n tick();window.__glAirportTimer=setInterval(tick,1200);\n})();".replace("__USER__", JSONObject.quote(email)).replace("__PASS__", JSONObject.quote(password))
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
        if (ev.action == android.view.MotionEvent.ACTION_DOWN) {
            val menu = floatMenu
            if (menu != null) {
                val pos = IntArray(2)
                menu.getLocationOnScreen(pos)
                val insideMenu = ev.rawX >= pos[0] && ev.rawX <= pos[0] + menu.width &&
                    ev.rawY >= pos[1] && ev.rawY <= pos[1] + menu.height
                val orb = root.findViewWithTag<View>("gl_float_orb")
                val orbPos = IntArray(2)
                orb?.getLocationOnScreen(orbPos)
                val insideOrb = orb != null && ev.rawX >= orbPos[0] && ev.rawX <= orbPos[0] + orb.width &&
                    ev.rawY >= orbPos[1] && ev.rawY <= orbPos[1] + orb.height
                if (!insideMenu && !insideOrb) {
                    root.removeView(menu)
                    floatMenu = null
                }
            }
        }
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
