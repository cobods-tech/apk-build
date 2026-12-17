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
import androidx.core.view.WindowCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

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
    private lateinit var scanButton: TextView
    private lateinit var stopButton: TextView
    private var email = ""
    private var password = ""
    private var ended = false
    private var paused = false
    private val handler = Handler(Looper.getMainLooper())
    private var autoClose: Runnable? = null
    private var endClose: Runnable? = null
    private var manualInteraction = false
    private var minimizedByUser = false
    private var lastBackAt = 0L
    private var statusExpanded = false
    private var statusHide: Runnable? = null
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
        // Keep Android's status bar visible. Browser content must never draw underneath it.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.rgb(12, 14, 18)
        window.navigationBarColor = Color.rgb(12, 14, 18)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)

        val bg = Color.rgb(12, 14, 18)
        val bar = Color.rgb(18, 21, 26)
        val activeTab = Color.rgb(48, 55, 64)
        val inactiveTab = Color.rgb(27, 32, 39)
        val green = Color.rgb(0, 230, 145)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
        }
        // Apply only the top status-bar inset. Do not reserve bottom gesture space:
        // the browser dock is intentionally anchored to the physical bottom edge.
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val topInset = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top
            view.setPadding(0, topInset, 0, 0)
            insets
        }
        webFrame = FrameLayout(this).apply { setBackgroundColor(Color.WHITE) }
        root.addView(webFrame, LinearLayout.LayoutParams(-1, 0, 1f))

        // Reuse the browser's existing task/status channel as a compact black + green line.
        status = TextView(this).apply {
            text = "任务空闲"
            textSize = 11f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(7), 0, dp(7), 0)
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.rgb(78, 98, 119))
            setOnClickListener {
                statusExpanded = !statusExpanded
                maxLines = if (statusExpanded) 3 else 1
                ellipsize = if (statusExpanded) null else android.text.TextUtils.TruncateAt.END
                layoutParams = (layoutParams as LinearLayout.LayoutParams).apply { height = dp(if (statusExpanded) 42 else 20) }
                requestLayout()
                if (statusExpanded) statusHide?.let { handler.removeCallbacks(it) }
            }
        }
        root.addView(status, LinearLayout.LayoutParams(-1, dp(20)))

        tabStrip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(1), dp(4), dp(1))
            setBackgroundColor(bg)
        }
        val tabsScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setFillViewport(false)
            addView(tabStrip, ViewGroup.LayoutParams(-2, -1))
        }
        root.addView(tabsScroll, LinearLayout.LayoutParams(-1, dp(30)))

        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(1), dp(4), dp(1))
            setBackgroundColor(bar)
        }

        val addressGroup = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(5), 0, dp(3), 0)
            setBackgroundColor(Color.rgb(31, 36, 43))
        }
        val globe = TextView(this).apply {
            text = "◎"; textSize = 21f; gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
        }
        addressGroup.addView(globe, LinearLayout.LayoutParams(dp(24), dp(27)))
        address = EditText(this).apply {
            isSingleLine = true
            textSize = 11f
            setTextColor(Color.WHITE)
            setHintTextColor(0xFF929BA6.toInt())
            hint = "URL"
            setPadding(dp(3), 0, dp(2), 0)
            background = null
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_GO
            setOnEditorActionListener { _, _, _ -> navigate(text.toString()); true }
        }
        addressGroup.addView(address, LinearLayout.LayoutParams(0, dp(27), 1f))

        stopButton = TextView(this).apply {
            text = "↻"; textSize = 23f; gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setOnClickListener { stopOrContinue() }
        }
        addressGroup.addView(stopButton, LinearLayout.LayoutParams(dp(29), dp(27)))

        scanButton = TextView(this).apply {
            text = "▣"; textSize = 20f; gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setOnClickListener { launchScanner() }
        }
        addressGroup.addView(scanButton, LinearLayout.LayoutParams(dp(27), dp(27)))
        toolbar.addView(addressGroup, LinearLayout.LayoutParams(0, dp(30), 0.35f))

        fun icon(glyph: String, description: String, action: () -> Unit) {
            val item = TextView(this).apply {
                text = glyph
                contentDescription = description
                textSize = 20f
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                setOnClickListener { action() }
                setBackgroundResource(android.R.drawable.list_selector_background)
            }
            toolbar.addView(item, LinearLayout.LayoutParams(0, dp(30), 0.13f))
        }
        icon("⌂", "主页") { navigate(homeUrl) }
        icon("—", "最小化") { minimizeBrowser() }
        icon("▢", "标签页") { showTabsDialog() }
        icon("⋮", "菜单") { showBrowserActions() }
        icon("☢", "销毁浏览器") { destroyBrowser(true) }

        // Attach the completed single-row address/controls dock below the tab strip.
        root.addView(toolbar, LinearLayout.LayoutParams(-1, dp(32)))

        // The address group occupies exactly 35% of the toolbar; all remaining controls stay on this row.
        setContentView(root)
        showMonitor()
        refreshTabs()
    }
    private fun showMonitor() {
        if (!::webFrame.isInitialized || monitorOverlay != null) return
        val overlay=FrameLayout(this).apply { setBackgroundColor(0x1A55A8FF); isClickable=true; isFocusable=true }
        val close=Button(this).apply {
            text="×"; textSize=22f; isAllCaps=false
            background=android.graphics.drawable.GradientDrawable().apply { shape=android.graphics.drawable.GradientDrawable.OVAL; setColor(0xCC2563EB.toInt()) }
            setTextColor(Color.WHITE)
            setOnClickListener { webFrame.removeView(overlay); monitorOverlay=null; setTaskStatus("手动操作模式") }
        }
        overlay.addView(close,FrameLayout.LayoutParams(dp(42),dp(42),Gravity.END or Gravity.TOP).apply { setMargins(0,dp(7),dp(7),0) })
        webFrame.addView(overlay,FrameLayout.LayoutParams(-1,-1)); monitorOverlay=overlay
        setTaskStatus("监控模式 · 网页触摸已锁定")
    }

    private fun showBrowserActions() {
        val choices=arrayOf("刷新页面","地址栏","监控模式","最小化","销毁")
        AlertDialog.Builder(this).setTitle("浏览器").setItems(choices) { _,i ->
            when(i) { 0->active()?.web?.reload(); 1->showAddressDialog(); 2->showMonitor(); 3->minimizeBrowser(); 4->destroyBrowser(true) }
        }.show()
    }

    private fun minimizeBrowser() {
        minimizedByUser = true
        startActivity(Intent(this,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP))
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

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
            (if (index == this@BrowserActivity.current) "✓ " else "") + (tab.title.ifBlank { tab.url })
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
                if (::status.isInitialized) setTaskStatus("正在加载页面…")
                if (::stopButton.isInitialized) stopButton.text = "×"
            }
            override fun onPageFinished(v: WebView, finishedUrl: String) {
                if (::status.isInitialized) setTaskStatus("加载完成")
                if (::stopButton.isInitialized) stopButton.text = "↻"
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
        webFrame.addView(view, 0, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        view.loadUrl(url)
        refreshTabs()
    }

    private fun refreshTabs() {
        if (!::tabStrip.isInitialized) return
        tabStrip.removeAllViews()
        tabs.forEachIndexed { index, tab ->
            val selected = index == this.current
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(6), 0, dp(3), 0)
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(if (selected) 0xFF303740.toInt() else 0xFF1B2027.toInt())
                    cornerRadius = dp(5).toFloat()
                }
            }
            val label = TextView(this).apply {
                text = (tab.title.ifBlank { "新标签页" }).take(10)
                textSize = 10f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(if (selected) Color.WHITE else 0xFF9AA3AE.toInt())
                gravity = Gravity.CENTER_VERTICAL
                setOnClickListener { current = index; showCurrent() }
            }
            card.addView(label, LinearLayout.LayoutParams(0, dp(26), 1f))
            val close = TextView(this).apply {
                text = "×"
                textSize = 19f
                gravity = Gravity.CENTER
                setTextColor(if (selected) 0xFFE6E9ED.toInt() else 0xFF7E8792.toInt())
                setOnClickListener { removeTab(index) }
            }
            card.addView(close, LinearLayout.LayoutParams(dp(20), dp(26)))
            val lp = LinearLayout.LayoutParams(dp(96), dp(26))
            lp.marginEnd = dp(5)
            tabStrip.addView(card, lp)
        }
        val plus = TextView(this).apply {
            text = "+"
            textSize = 25f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setOnClickListener { if (tabs.size < 12) addBlankTab() else toast("最多 12 个标签页") }
        }
        tabStrip.addView(plus, LinearLayout.LayoutParams(dp(34), dp(26)))
        val blank = active()?.url.isNullOrBlank()
        if (::stopButton.isInitialized) {
            stopButton.visibility = if (blank) View.GONE else View.VISIBLE
            stopButton.text = if (active()?.web?.progress in 1..99) "×" else "↻"
        }
        if (::scanButton.isInitialized) scanButton.visibility = if (blank) View.VISIBLE else View.GONE
        if (::address.isInitialized && !address.hasFocus()) address.setText(active()?.url.orEmpty())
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
        webFrame.removeView(tab.web)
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
        @android.webkit.JavascriptInterface fun onStatus(message: String) { runOnUiThread { if (::status.isInitialized) setTaskStatus("机场登录：" + message) } }
    }
    private fun showCaptchaDialog() {
        if (isFinishing || captchaDialog?.isShowing == true) return
        captchaDialog = AlertDialog.Builder(this).setTitle("需要人工验证")
            .setMessage("机场网站要求完成人机验证。点击“验证”后，请在网页中手动完成；GL 不会绕过验证。")
            .setNegativeButton("关闭") { _, _ -> destroyBrowser(true) }
            .setPositiveButton("验证") { dialog, _ -> dialog.dismiss(); active()?.web?.evaluateJavascript("window.__glManualVerify=true", null); setTaskStatus("请在机场网页中完成验证，完成后将继续登录流程") }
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
        if (web.progress in 1..99) {
            web.stopLoading()
            paused = true
            stopButton.text = "▶"
            setTaskStatus("页面加载已暂停")
        } else {
            paused = false
            web.reload()
            stopButton.text = "暂停"
            setTaskStatus("正在刷新页面…")
        }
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

    private fun scheduleMinimizedDestroy() {
        autoClose?.let { handler.removeCallbacks(it) }
        val delay = if (monitorOverlay != null) 15_000L else 120_000L
        autoClose = Runnable {
            if (minimizedByUser && !isFinishing) destroyBrowser(false)
        }.also { handler.postDelayed(it, delay) }
    }

    override fun onStop() {
        super.onStop()
        if (minimizedByUser && !isFinishing) scheduleMinimizedDestroy()
    }

    override fun onResume() {
        super.onResume()
        if (minimizedByUser) {
            minimizedByUser = false
            autoClose?.let { handler.removeCallbacks(it) }
            autoClose = null
        }
    }

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean = super.dispatchTouchEvent(ev)

    private fun endTask() {
        if (ended) return
        ended = true
        paused = true
        stopButton.isEnabled = false
        active()?.web?.stopLoading()
        autoClose?.let { handler.removeCallbacks(it) }
        endClose?.let { handler.removeCallbacks(it) }
        setTaskStatus("任务已结束")
    }

    private fun setTaskStatus(message: String) {
        if (!::status.isInitialized) return
        statusHide?.let { handler.removeCallbacks(it) }
        status.visibility = View.VISIBLE
        status.text = message
        if (statusExpanded) return
        val lower = message.lowercase()
        val isError = listOf("失败", "错误", "异常", "error", "failed", "exception").any { lower.contains(it) }
        val isFinished = isError || listOf("完成", "已结束", "成功").any { message.contains(it, ignoreCase = true) }
        if (isFinished) {
            val delay = if (isError) 15_000L else 5_000L
            statusHide = Runnable {
                if (!statusExpanded && ::status.isInitialized) status.visibility = View.GONE
            }.also { handler.postDelayed(it, delay) }
        }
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
        if (monitorOverlay != null) {
            destroyBrowser(true)
            return
        }
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastBackAt <= 600L) {
            destroyBrowser(true)
        } else {
            lastBackAt = now
            toast("再按一次返回键关闭浏览器")
        }
    }

    override fun onDestroy() {
        autoClose?.let { handler.removeCallbacks(it) }
        endClose?.let { handler.removeCallbacks(it) }
        statusHide?.let { handler.removeCallbacks(it) }
        super.onDestroy()
    }
}
