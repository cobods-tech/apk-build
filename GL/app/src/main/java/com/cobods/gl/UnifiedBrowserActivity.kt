package com.cobods.gl

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import com.google.zxing.BinaryBitmap
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.integration.android.IntentIntegrator
import org.json.JSONArray
import org.json.JSONObject
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoPreferenceController
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebRequestError
import org.mozilla.geckoview.WebResponse
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * GL-web browser shell: GeckoView browsing with a blue speed-dial home,
 * a white compact bottom toolbar, quick tab strip, tab manager and a two-page swipe menu.
 */
class UnifiedBrowserActivity : Activity() {
    private data class BrowserTab(
        var url: String = "",
        var title: String = "主页",
        var session: GeckoSession? = null,
        var favicon: Bitmap? = null,
        var canGoBack: Boolean = false,
        var canGoForward: Boolean = false,
        var loading: Boolean = false,
        var pageStart: Long = 0L
    )

    private data class Shortcut(val mark: String, val title: String, val url: String)
    private data class SniffedResource(val url: String, val kind: String, val requestType: String, val time: Long)
    private data class MenuEntry(
        val label: String,
        val glyph: String,
        val active: () -> Boolean = { false },
        val action: () -> Unit
    )
    private data class SheetRow(
        val glyph: String,
        val title: String,
        val subtitle: String = "",
        val meta: String = "",
        val bitmap: Bitmap? = null,
        val trailingGlyph: String? = "close",
        val onClick: () -> Unit = {},
        val onTrailing: (() -> Unit)? = null,
        val secondaryActions: List<Pair<String, () -> Unit>> = emptyList()
    )

    private lateinit var store: BrowserStore
    private lateinit var learningPlugin: BrowserLearningPlugin
    private var learningRecording = false
    private var learningBall: Button? = null
    private var learningStartUrl = ""
    private var learningAccountId = ""
    private var airportEmail = ""
    private var airportPassword = ""
    private var pendingAutoLearning = false
    private var pendingAutoReplay = false
    private var learnerExtension: WebExtension? = null
    private val learnerCommandQueue = java.util.ArrayDeque<JSONObject>()
    private val learnerCallbacks = mutableMapOf<String, (JSONObject) -> Unit>()
    private var replayRunning = false
    private var replayScheduled = false
    private var replayWorkflowId = ""
    private var replayIndex = 0
    private lateinit var rootFrame: FrameLayout
    private lateinit var mainColumn: LinearLayout
    private lateinit var contentFrame: FrameLayout
    private lateinit var browserView: GeckoView
    private lateinit var homePanel: ScrollView
    private lateinit var quickBar: LinearLayout
    private lateinit var quickScroll: HorizontalScrollView
    private lateinit var quickRow: LinearLayout
    private lateinit var bottomBar: LinearLayout
    private lateinit var address: EditText
    private lateinit var rightAction: GlLineIconView
    private lateinit var tabCountView: GlLineIconView
    private lateinit var overlayLayer: FrameLayout
    private var overlayScrim: View? = null
    private var overlaySheet: View? = null
    private var overlayKind: String = ""
    private lateinit var findBar: LinearLayout
    private lateinit var findInput: EditText
    private lateinit var findResult: TextView
    private lateinit var fullscreenExit: FrameLayout
    private var menuPager: SnappingPager? = null
    private var menuDots: List<View> = emptyList()
    private var menuCurrentPage = 0

    private val tabs = mutableListOf(BrowserTab())
    private var activeIndex = 0
    private val handler = Handler(Looper.getMainLooper())
    private val faviconExecutor = Executors.newFixedThreadPool(2)
    private val faviconCache = mutableMapOf<String, Bitmap>()
    private val sniffedResources = LinkedHashMap<String, SniffedResource>()
    private var snifferExtension: WebExtension? = null
    private var chromeHidden = false
    private var webFullscreen = false
    private var imagePickerRequest = 9101
    private var downloadSequence = System.currentTimeMillis()

    private val iconColor = Color.rgb(31, 41, 55)
    private val mutedColor = Color.rgb(107, 114, 128)
    private val activeColor = Color.rgb(37, 99, 235)
    private val homeBlue = Color.rgb(35, 100, 170)
    private val quickBarHeight = 44
    private val bottomBarHeight = 58
    private val barsHeight = quickBarHeight + bottomBarHeight
    private val desktopUa = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private val homeShortcuts = listOf(
        Shortcut("G", "Google", "https://www.google.com/"),
        Shortcut("GH", "github", "https://github.com/"),
        Shortcut("A", "Apple", "https://www.apple.com/"),
        Shortcut("N", "Netflix", "https://www.netflix.com/"),
        Shortcut("翻", "翻译", "https://translate.google.com/"),
        Shortcut("Y", "YouTube", "https://www.youtube.com/"),
        Shortcut("网", "网易", "https://www.163.com/"),
        Shortcut("R", "rancho", "https://rancho.mcwy.net/"),
        Shortcut("APK", "APKMirror", "https://www.apkmirror.com/"),
        Shortcut("S", "搜索", "https://www.google.com/"),
        Shortcut("D", "DeepSeek", "https://chat.deepseek.com/"),
        Shortcut("U", "Uptodown", "https://www.uptodown.com/"),
        Shortcut("L", "LuCI", "https://openwrt.org/"),
        Shortcut("AS", "ASUS", "https://www.asus.com/"),
        Shortcut("V", "Venice", "https://venice.ai/"),
        Shortcut("M", "MDN", "https://developer.mozilla.org/")
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = BrowserStore(this)
        learningPlugin = BrowserLearningPlugin(this)
        airportEmail = intent.getStringExtra("account_email").orEmpty()
        airportPassword = intent.getStringExtra("account_password").orEmpty()
        learningAccountId = intent.getStringExtra("airport_id").orEmpty()
        pendingAutoLearning = intent.getBooleanExtra("start_learning", false)
        pendingAutoReplay = intent.getBooleanExtra("auto_replay", false)
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            or View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            or View.SYSTEM_UI_FLAG_LAYOUT_STABLE)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        buildUi()
        installSnifferExtension()
        installLearnerExtension()
        val initial = intent.getStringExtra("url").orEmpty()
        if (initial.isNotBlank()) navigateTo(initial) else showHome()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun rounded(color: Int, radius: Int): GradientDrawable = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    private fun topRounded(color: Int, radius: Int): GradientDrawable = GradientDrawable().apply {
        setColor(color)
        val r = dp(radius).toFloat()
        cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
    }

    private fun strokeRounded(fill: Int, stroke: Int, width: Int, radius: Int): GradientDrawable = GradientDrawable().apply {
        setColor(fill)
        setStroke(dp(width), stroke)
        cornerRadius = dp(radius).toFloat()
    }

    private fun label(text: String, size: Float, color: Int = iconColor, bold: Boolean = false): TextView =
        TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(color)
            gravity = Gravity.CENTER
            includeFontPadding = false
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

    private fun iconView(glyph: String, size: Int, tint: Int = iconColor): GlLineIconView =
        GlLineIconView(this, glyph, tint).apply {
            layoutParams = if (size > 0) LinearLayout.LayoutParams(dp(size), dp(size)) else layoutParams
            contentDescription = glyph
        }

    private fun iconTouch(glyph: String, iconSize: Int, tint: Int = iconColor, description: String = glyph, onClick: () -> Unit): FrameLayout =
        FrameLayout(this).apply {
            isClickable = true
            isFocusable = true
            contentDescription = description
            setOnClickListener { onClick() }
            addView(GlLineIconView(this@UnifiedBrowserActivity, glyph, tint).apply { contentDescription = description },
                FrameLayout.LayoutParams(dp(iconSize), dp(iconSize), Gravity.CENTER))
        }

    private fun toolbarSlot(glyph: String, weight: Float, description: String, onClick: () -> Unit): FrameLayout =
        FrameLayout(this).apply {
            isClickable = true
            isFocusable = true
            contentDescription = description
            setOnClickListener { onClick() }
            addView(GlLineIconView(this@UnifiedBrowserActivity, glyph, iconColor).apply { contentDescription = description },
                FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER))
            layoutParams = LinearLayout.LayoutParams(0, dp(bottomBarHeight), weight)
        }

    private fun buildUi() {
        rootFrame = FrameLayout(this).apply { setBackgroundColor(Color.WHITE) }
        mainColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
        }

        contentFrame = FrameLayout(this).apply { setBackgroundColor(Color.WHITE) }
        browserView = GeckoView(this).apply {
            visibility = View.GONE
            setBackgroundColor(Color.WHITE)
        }
        contentFrame.addView(browserView, FrameLayout.LayoutParams(-1, -1))
        homePanel = buildHomePanel()
        contentFrame.addView(homePanel, FrameLayout.LayoutParams(-1, -1))
        buildFindBar()
        buildFullscreenExit()
        mainColumn.addView(contentFrame, LinearLayout.LayoutParams(-1, 0, 1f))

        quickBar = buildQuickBar()
        mainColumn.addView(quickBar, LinearLayout.LayoutParams(-1, dp(quickBarHeight)))

        bottomBar = buildBottomBar()
        mainColumn.addView(bottomBar, LinearLayout.LayoutParams(-1, dp(bottomBarHeight)))

        rootFrame.addView(mainColumn, FrameLayout.LayoutParams(-1, -1))
        overlayLayer = FrameLayout(this).apply { isClickable = false }
        rootFrame.addView(overlayLayer, FrameLayout.LayoutParams(-1, -1))
        setContentView(rootFrame)
        refreshTabChrome()
    }

    private fun buildHomePanel(): ScrollView {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(homeBlue)
            isFillViewport = true
        }
        val grid = android.widget.GridLayout(this).apply {
            columnCount = 7
            alignmentMode = android.widget.GridLayout.ALIGN_BOUNDS
            useDefaultMargins = false
            setPadding(dp(14), dp(150), dp(14), dp(30))
        }
        homeShortcuts.forEach { shortcut ->
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(1), dp(6), dp(1), dp(6))
                isClickable = true
                isFocusable = true
                setOnClickListener { navigateTo(shortcut.url) }
            }
            val mark = label(shortcut.mark, if (shortcut.mark.length > 2) 15f else 21f, Color.WHITE)
            cell.addView(mark, LinearLayout.LayoutParams(-1, dp(38)))
            val title = label(shortcut.title, 10f, 0xFFF1F7FD.toInt())
            title.maxLines = 1
            title.ellipsize = TextUtils.TruncateAt.END
            cell.addView(title, LinearLayout.LayoutParams(-1, dp(26)))
            val lp = android.widget.GridLayout.LayoutParams().apply {
                width = 0
                height = dp(70)
                columnSpec = android.widget.GridLayout.spec(android.widget.GridLayout.UNDEFINED, 1f)
            }
            grid.addView(cell, lp)
        }
        scroll.addView(grid, ViewGroup.LayoutParams(-1, -2))
        return scroll
    }

    private fun buildQuickBar(): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.WHITE)
            setPadding(dp(8), 0, dp(4), 0)
            elevation = dp(3).toFloat()
        }
        quickScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            isFillViewport = false
        }
        quickRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        quickScroll.addView(quickRow, FrameLayout.LayoutParams(-2, -1))
        bar.addView(quickScroll, LinearLayout.LayoutParams(0, dp(quickBarHeight), 1f))
        val divider = View(this).apply { setBackgroundColor(0xFFE5E7EB.toInt()) }
        bar.addView(divider, LinearLayout.LayoutParams(dp(1), dp(20)).apply { leftMargin = dp(3); rightMargin = dp(3) })
        val plus = iconTouch("plus", 22, iconColor, "新建标签页") { addNewTab() }
        bar.addView(plus, LinearLayout.LayoutParams(dp(40), dp(quickBarHeight)))
        return bar
    }

    private fun buildBottomBar(): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.WHITE)
            setPadding(dp(8), 0, dp(8), 0)
            elevation = dp(5).toFloat()
        }
        val addressGroup = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), 0, dp(4), 0)
            background = rounded(0xFFF1F2F4.toInt(), 22)
        }
        val search = GlLineIconView(this, "search", mutedColor).apply {
            isClickable = true
            isFocusable = true
            contentDescription = "地址栏"
            setOnClickListener { focusAddress() }
        }
        addressGroup.addView(search, LinearLayout.LayoutParams(dp(20), dp(36)).apply { rightMargin = dp(2) })
        address = EditText(this).apply {
            hint = "搜索或输入网址"
            textSize = 12f
            setSingleLine(true)
            setTextColor(iconColor)
            setHintTextColor(0xFF9CA3AF.toInt())
            setPadding(dp(3), 0, dp(2), 0)
            background = null
            includeFontPadding = false
            imeOptions = EditorInfo.IME_ACTION_GO
            inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_URI
            ellipsize = TextUtils.TruncateAt.MIDDLE
        }
        addressGroup.addView(address, LinearLayout.LayoutParams(0, dp(36), 1f))
        rightAction = GlLineIconView(this, "scan", iconColor).apply {
            isClickable = true
            isFocusable = true
            contentDescription = "扫码"
            setOnClickListener { onRightAddressAction() }
        }
        addressGroup.addView(rightAction, LinearLayout.LayoutParams(dp(26), dp(36)))
        bar.addView(addressGroup, LinearLayout.LayoutParams(0, dp(38), 4f).apply { rightMargin = dp(2) })

        bar.addView(toolbarSlot("home", 2f, "主页") { showHome() })

        val tabSlot = FrameLayout(this).apply {
            isClickable = true
            isFocusable = true
            contentDescription = "标签页"
            setOnClickListener { showTabSheet() }
            this@UnifiedBrowserActivity.tabCountView = GlLineIconView(this@UnifiedBrowserActivity, "tab_count", iconColor).apply {
                contentDescription = "标签页"
            }
            addView(tabCountView, FrameLayout.LayoutParams(dp(27), dp(27), Gravity.CENTER))
        }
        tabSlot.layoutParams = LinearLayout.LayoutParams(0, dp(bottomBarHeight), 2f)
        bar.addView(tabSlot)

        bar.addView(toolbarSlot("menu", 2f, "菜单") { showMenuSheet() })

        address.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE || actionId == EditorInfo.IME_ACTION_SEARCH) {
                submitAddress()
                true
            } else false
        }
        address.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                val tab = activeTab()
                address.setText(if (tab.url.isBlank()) "" else tab.url)
                address.setSelection(address.text.length)
                address.hint = if (tab.url.isBlank()) "搜索或输入网址" else null
            } else {
                refreshAddressDisplay()
            }
        }
        return bar
    }

    private fun buildFindBar() {
        findBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), 0, dp(4), 0)
            background = strokeRounded(Color.WHITE, 0xFFE5E7EB.toInt(), 1, 22)
            elevation = dp(7).toFloat()
            visibility = View.GONE
        }
        findBar.addView(GlLineIconView(this, "find", mutedColor), LinearLayout.LayoutParams(dp(20), dp(40)).apply { rightMargin = dp(5) })
        findInput = EditText(this).apply {
            hint = "页内查找"
            textSize = 13f
            setSingleLine(true)
            setTextColor(iconColor)
            setHintTextColor(0xFF9CA3AF.toInt())
            background = null
            includeFontPadding = false
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            inputType = EditorInfo.TYPE_CLASS_TEXT
        }
        findBar.addView(findInput, LinearLayout.LayoutParams(0, dp(40), 1f))
        findResult = TextView(this).apply {
            textSize = 11f
            setTextColor(mutedColor)
            gravity = Gravity.CENTER
            minWidth = dp(44)
        }
        findBar.addView(findResult, LinearLayout.LayoutParams(-2, dp(40)))
        findBar.addView(iconTouch("chevron_up", 16, iconColor, "上一个") { findNext(false) }, LinearLayout.LayoutParams(dp(34), dp(40)))
        findBar.addView(iconTouch("chevron_down", 16, iconColor, "下一个") { findNext(true) }, LinearLayout.LayoutParams(dp(34), dp(40)))
        findBar.addView(iconTouch("close", 16, iconColor, "关闭查找") { hideFindBar() }, LinearLayout.LayoutParams(dp(34), dp(40)))
        contentFrame.addView(findBar, FrameLayout.LayoutParams(-1, dp(46), Gravity.TOP).apply {
            setMargins(dp(10), dp(10), dp(10), 0)
        })
        findInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                findNext(true)
                true
            } else false
        }
        findInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val query = s?.toString().orEmpty()
                if (query.isBlank()) clearFindMatches() else findInPage(query, true)
            }
        })
    }

    private fun buildFullscreenExit() {
        fullscreenExit = FrameLayout(this).apply {
            isClickable = true
            isFocusable = true
            contentDescription = "退出全屏"
            background = rounded(0x99000000.toInt(), 22)
            visibility = View.GONE
            setOnClickListener { exitContentFullscreen() }
            addView(GlLineIconView(this@UnifiedBrowserActivity, "fullscreen_exit", Color.WHITE),
                FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
        }
        contentFrame.addView(fullscreenExit, FrameLayout.LayoutParams(dp(44), dp(44), Gravity.TOP or Gravity.END).apply {
            setMargins(0, dp(12), dp(12), 0)
        })
    }

    private fun activeTab(): BrowserTab = tabs[activeIndex.coerceIn(0, tabs.lastIndex)]

    private fun prettyUrl(url: String): String {
        if (url.isBlank()) return "主页"
        if (url.startsWith("view-source:", true)) return "查看源码"
        val uri = Uri.parse(url)
        return uri.host?.removePrefix("www.")?.ifBlank { url } ?: url
    }

    private fun hostLabel(url: String): String = prettyUrl(url)

    private fun refreshAddressDisplay() {
        if (!::address.isInitialized || address.hasFocus()) return
        val tab = activeTab()
        address.setText(if (tab.url.isBlank()) "主页" else prettyUrl(tab.url))
    }

    private fun refreshTabChrome() {
        if (!::tabCountView.isInitialized || !::quickRow.isInitialized) return
        tabCountView.setTabCount(tabs.size)
        val tab = activeTab()
        val home = tab.url.isBlank()
        rightAction.updateGlyph(if (home) "scan" else "refresh")
        rightAction.contentDescription = if (home) "扫码" else "刷新"
        refreshAddressDisplay()
        refreshQuickTabs()
    }

    private fun refreshQuickTabs() {
        quickRow.removeAllViews()
        tabs.forEachIndexed { index, tab ->
            val active = index == activeIndex
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), 0, dp(1), 0)
                background = if (active) rounded(0xFFEEF2F7.toInt(), 17) else null
                isClickable = true
                isFocusable = true
                contentDescription = tab.title
                setOnClickListener { switchToTab(index) }
            }
            val fav = faviconBox(tab, 18)
            item.addView(fav, LinearLayout.LayoutParams(dp(18), dp(18)).apply { rightMargin = dp(5) })
            val title = TextView(this).apply {
                text = if (tab.url.isBlank()) "主页" else tab.title.ifBlank { prettyUrl(tab.url) }
                textSize = 12f
                setTextColor(if (active) iconColor else 0xFF374151.toInt())
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                maxWidth = dp(96)
                includeFontPadding = false
            }
            item.addView(title, LinearLayout.LayoutParams(-2, -2))
            val close = iconTouch("close", 13, mutedColor, "关闭标签") {
                closeTabAt(index)
                if (overlayKind == "tabs") showTabSheet()
            }
            item.addView(close, LinearLayout.LayoutParams(dp(26), dp(30)).apply { leftMargin = dp(1) })
            item.layoutParams = LinearLayout.LayoutParams(-2, dp(34)).apply { rightMargin = dp(4) }
            quickRow.addView(item)
        }
        quickScroll.post {
            val child = quickRow.getChildAt(activeIndex)
            if (child != null) quickScroll.smoothScrollTo((child.left - dp(8)).coerceAtLeast(0), 0)
        }
    }

    private fun faviconBox(tab: BrowserTab, size: Int, tint: Int = mutedColor): FrameLayout {
        val box = FrameLayout(this)
        if (tab.url.isNotBlank() && tab.favicon != null) {
            val image = ImageView(this).apply {
                setImageBitmap(tab.favicon)
                scaleType = ImageView.ScaleType.CENTER_CROP
            }
            box.addView(image, FrameLayout.LayoutParams(-1, -1))
        } else {
            box.addView(GlLineIconView(this, "globe", tint), FrameLayout.LayoutParams(dp(size - 1), dp(size - 1), Gravity.CENTER))
        }
        return box
    }

    private fun focusAddress() {
        val tab = activeTab()
        address.requestFocus()
        address.setText(if (tab.url.isBlank()) "" else tab.url)
        address.setSelection(address.text.length)
        address.hint = if (tab.url.isBlank()) "搜索或输入网址" else null
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.showSoftInput(address, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun hideKeyboard() {
        try {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.hideSoftInputFromWindow(address.windowToken, 0)
        } catch (_: Exception) {}
    }

    private fun submitAddress() {
        val raw = address.text.toString().trim()
        if (raw.isBlank()) {
            address.clearFocus()
            refreshAddressDisplay()
            return
        }
        address.clearFocus()
        hideKeyboard()
        navigateTo(raw)
    }

    private fun onRightAddressAction() {
        if (activeTab().url.isBlank()) launchScanner() else reloadActive()
    }

    private fun normalizeInput(raw: String): String? {
        val value = raw.trim()
        if (value.isEmpty()) return null
        if (value.startsWith("view-source:", true)) return value
        if (value.startsWith("http://", true) || value.startsWith("https://", true)) {
            return BrowserCore.normalizeHttpUrl(value)
        }
        if (value.startsWith("about:", true)) return value
        if (!value.contains(" ") && value.contains(".")) return BrowserCore.normalizeHttpUrl("https://$value")
        return store.searchPrefix + Uri.encode(value)
    }

    private fun navigateTo(raw: String) {
        val url = normalizeInput(raw) ?: run { toast("网址无效"); return }
        val tab = activeTab()
        tab.url = url
        tab.title = hostLabel(url)
        tab.favicon = null
        tab.loading = true
        if (!store.incognito && url.startsWith("http", true)) store.addHistory(tab.title, url)
        requestFavicon(tab)
        homePanel.visibility = View.GONE
        browserView.visibility = View.VISIBLE
        address.clearFocus()
        hideKeyboard()
        val session = ensureSession(tab)
        attachSession(tab)
        try {
            session.loadUri(url)
        } catch (_: Exception) {
            toast("无法加载该页面")
        }
        refreshTabChrome()
    }

    private fun showHome() {
        if (overlayKind == "tabs") dismissOverlay(false)
        val tab = activeTab()
        closeTabSession(tab)
        tab.url = ""
        tab.title = "主页"
        tab.favicon = null
        tab.loading = false
        tab.canGoBack = false
        tab.canGoForward = false
        detachBrowser()
        homePanel.visibility = View.VISIBLE
        address.clearFocus()
        hideKeyboard()
        refreshTabChrome()
    }

    private fun addNewTab() {
        if (overlayKind == "tabs") dismissOverlay(false)
        if (tabs.size >= 20) {
            toast("最多同时打开 20 个标签页")
            return
        }
        tabs.add(BrowserTab())
        activeIndex = tabs.lastIndex
        address.clearFocus()
        hideKeyboard()
        detachBrowser()
        homePanel.visibility = View.VISIBLE
        refreshTabChrome()
    }

    private fun addNewTab(url: String) {
        addNewTab()
        navigateTo(url)
    }

    private fun switchToTab(index: Int) {
        if (index !in tabs.indices) return
        if (overlayKind == "tabs") dismissOverlay(false)
        val previous = activeTab()
        if (previous !== tabs[index]) {
            try { previous.session?.setActive(false) } catch (_: Exception) {}
        }
        activeIndex = index
        address.clearFocus()
        hideKeyboard()
        restoreCurrentTab()
    }

    private fun restoreCurrentTab() {
        val tab = activeTab()
        if (tab.url.isBlank()) {
            detachBrowser()
            homePanel.visibility = View.VISIBLE
            refreshTabChrome()
            return
        }
        homePanel.visibility = View.GONE
        browserView.visibility = View.VISIBLE
        val session = tab.session
        if (session == null || !session.isOpen) {
            val fresh = ensureSession(tab)
            attachSession(tab)
            try { fresh.loadUri(tab.url) } catch (_: Exception) {}
        } else {
            attachSession(tab)
        }
        refreshTabChrome()
    }

    private fun closeTabAt(index: Int) {
        if (index !in tabs.indices) return
        if (tabs.size == 1) {
            val only = tabs[0]
            closeTabSession(only)
            only.url = ""
            only.title = "主页"
            only.favicon = null
            only.session = null
            only.canGoBack = false
            only.canGoForward = false
            activeIndex = 0
            detachBrowser()
            homePanel.visibility = View.VISIBLE
            refreshTabChrome()
            return
        }
        val wasActive = index == activeIndex
        val removed = tabs.removeAt(index)
        closeTabSession(removed)
        if (activeIndex >= tabs.size) activeIndex = tabs.lastIndex else if (index < activeIndex) activeIndex--
        if (wasActive) restoreCurrentTab() else refreshTabChrome()
    }

    private fun closeTabSession(tab: BrowserTab) {
        val session = tab.session ?: return
        if (browserView.session === session) detachBrowser()
        GeckoBrowserCore.closeSession(session)
        tab.session = null
        tab.loading = false
    }

    private fun detachBrowser() {
        try { browserView.releaseSession() } catch (_: Exception) {}
        browserView.visibility = View.GONE
    }

    private fun attachSession(tab: BrowserTab) {
        val session = tab.session ?: return
        val previous = browserView.session
        if (previous != null && previous !== session) {
            try { previous.setActive(false) } catch (_: Exception) {}
        }
        if (previous !== session) {
            try { browserView.releaseSession() } catch (_: Exception) {}
            try { browserView.setSession(session) } catch (_: Exception) {}
        }
        browserView.visibility = View.VISIBLE
        homePanel.visibility = View.GONE
        try { session.setActive(true) } catch (_: Exception) {}
    }

    private fun ensureSession(tab: BrowserTab): GeckoSession {
        val current = tab.session
        if (current != null && current.isOpen) return current
        val settings = GeckoSessionSettings.Builder()
            .usePrivateMode(store.incognito)
            .suspendMediaWhenInactive(true)
            .userAgentMode(if (store.desktopMode) GeckoSessionSettings.USER_AGENT_MODE_DESKTOP else GeckoSessionSettings.USER_AGENT_MODE_MOBILE)
            .viewportMode(if (store.desktopMode) GeckoSessionSettings.VIEWPORT_MODE_DESKTOP else GeckoSessionSettings.VIEWPORT_MODE_MOBILE)
            .apply { if (store.userAgentOverride.isNotBlank()) userAgentOverride(store.userAgentOverride) }
            .build()
        val session = GeckoBrowserCore.createSession(this, settings)
        tab.session = session
        configureSession(tab, session)
        return session
    }

    private fun configureSession(tab: BrowserTab, session: GeckoSession) {
        session.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onLocationChange(
                session: GeckoSession,
                url: String?,
                perms: List<GeckoSession.PermissionDelegate.ContentPermission?>,
                hasUserGesture: Boolean
            ) {
                if (url.isNullOrBlank() || url == "about:blank") return
                tab.url = url
                if (learningRecording && session === activeTab().session) learningPlugin.record("navigate", url)
                if (tab.title.isBlank() || tab.title == "新标签页" || tab.title == "主页") tab.title = hostLabel(url)
                if (url.startsWith("http", true) && !store.incognito) store.addHistory(tab.title, url)
                requestFavicon(tab)
                if (session === activeTab().session) {
                    homePanel.visibility = View.GONE
                    browserView.visibility = View.VISIBLE
                    refreshTabChrome()
                } else {
                    refreshQuickTabs()
                }
            }

            override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) {
                tab.canGoBack = canGoBack
                if (session === activeTab().session) refreshTabChrome()
            }

            override fun onCanGoForward(session: GeckoSession, canGoForward: Boolean) {
                tab.canGoForward = canGoForward
                if (session === activeTab().session) refreshTabChrome()
            }

            override fun onLoadRequest(
                session: GeckoSession,
                request: GeckoSession.NavigationDelegate.LoadRequest
            ): GeckoResult<AllowOrDeny>? {
                val uri = request.uri
                if (uri.startsWith("http", true) || uri.startsWith("https", true) ||
                    uri.startsWith("about:", true) || uri.startsWith("data:", true) ||
                    uri.startsWith("blob:", true) || uri.startsWith("file:", true) ||
                    uri.startsWith("view-source:", true) || uri.startsWith("moz-extension:", true)) {
                    return null
                }
                if (uri.startsWith("intent:", true) || uri.startsWith("mailto:", true) ||
                    uri.startsWith("tel:", true) || uri.startsWith("sms:", true) ||
                    uri.startsWith("market:", true)) {
                    openExternalUri(uri)
                    return GeckoResult.deny()
                }
                return null
            }

            override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession>? {
                if (tabs.size >= 20) {
                    toast("标签页数量已达上限")
                    return null
                }
                val newTab = BrowserTab(url = uri, title = hostLabel(uri))
                val newSession = ensureSession(newTab)
                tabs.add(newTab)
                activeIndex = tabs.lastIndex
                handler.post {
                    attachSession(newTab)
                    homePanel.visibility = View.GONE
                    browserView.visibility = View.VISIBLE
                    refreshTabChrome()
                }
                return GeckoResult.fromValue(newSession)
            }

            override fun onLoadError(session: GeckoSession, uri: String?, error: WebRequestError): GeckoResult<String>? {
                val url = uri.orEmpty()
                store.addNetworkLog("GET", url, "失败", "错误码 ${error.code}")
                if (session === activeTab().session) toast("页面加载失败：${error.code}")
                return null
            }
        }

        session.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onTitleChange(session: GeckoSession, title: String?) {
                val value = title?.trim().orEmpty()
                if (value.isNotBlank()) {
                    tab.title = value
                    if (!store.incognito && tab.url.startsWith("http", true)) store.updateHistoryTitle(tab.url, value)
                }
                if (session === activeTab().session) refreshTabChrome() else refreshQuickTabs()
            }

            override fun onExternalResponse(session: GeckoSession, response: WebResponse) {
                startDownload(response)
            }

            override fun onFullScreen(session: GeckoSession, fullScreen: Boolean) {
                if (session !== activeTab().session) return
                webFullscreen = fullScreen
                setChromeHidden(fullScreen)
            }

            override fun onCloseRequest(session: GeckoSession) {
                val index = tabs.indexOfFirst { it.session === session }
                if (index >= 0) closeTabAt(index)
            }

            override fun onCrash(session: GeckoSession) {
                val target = tabs.firstOrNull { it.session === session } ?: return
                if (session === activeTab().session) {
                    toast("页面已崩溃，已返回主页")
                    closeTabSession(target)
                    target.url = ""
                    target.title = "主页"
                    target.favicon = null
                    detachBrowser()
                    homePanel.visibility = View.VISIBLE
                    refreshTabChrome()
                }
            }

            override fun onContextMenu(
                session: GeckoSession,
                screenX: Int,
                screenY: Int,
                element: GeckoSession.ContentDelegate.ContextElement
            ) {
                val url = element.srcUri?.takeIf { it.startsWith("http", true) }
                    ?: element.linkUri?.takeIf { it.startsWith("http", true) }
                    ?: return
                val title = element.title?.takeIf { it.isNotBlank() }
                    ?: element.altText?.takeIf { it.isNotBlank() }
                    ?: url
                var addSniffAction = false
                val dialog = AlertDialog.Builder(this@UnifiedBrowserActivity)
                    .setTitle(title)
                    .setMessage(url)
                    .setPositiveButton("打开") { _, _ -> navigateTo(url) }
                    .setNegativeButton("关闭", null)
                if (looksLikeResource(url)) {
                    addSniffAction = true
                    dialog.setNeutralButton("加入嗅探") { _, _ ->
                        addSniffed(url, classifyResource(url), "context")
                        toast("已加入资源嗅探")
                    }
                }
                if (addSniffAction || element.linkUri != null || element.srcUri != null) dialog.show()
            }
        }

        session.progressDelegate = object : GeckoSession.ProgressDelegate {
            override fun onPageStart(session: GeckoSession, url: String) {
                tab.loading = true
                tab.pageStart = System.currentTimeMillis()
                if (session === activeTab().session) refreshTabChrome()
            }

            override fun onPageStop(session: GeckoSession, success: Boolean) {
                tab.loading = false
                val elapsed = if (tab.pageStart > 0L) System.currentTimeMillis() - tab.pageStart else 0L
                val url = tab.url.ifBlank { "" }
                if (url.startsWith("http", true)) {
                    store.addNetworkLog("GET", url, if (success) "完成" else "失败", if (elapsed > 0) "${elapsed}ms" else "")
                }
                if (session === activeTab().session) {
                    refreshTabChrome()
                    if (pendingAutoLearning && success) {
                        pendingAutoLearning = false
                        if (!learningRecording) startLearningFlow(hostLabel(tab.url), tab.url)
                    }
                    if (pendingAutoReplay && success) {
                        pendingAutoReplay = false
                        val learned = learningPlugin.workflowForUrlOrAccount(tab.url, learningAccountId)
                        if (learned == null) toast("该机场尚未学习，请先点击“学习”")
                        else startReplay(learned)
                    }
                    if (learningRecording && success) {
                        sendLearnerCommand(JSONObject().put("cmd", "mode").put("on", true))
                    }
                    if (replayRunning && success) scheduleReplay(650L)
                }
            }
        }
    }

    private fun requestFavicon(tab: BrowserTab) {
        val host = try { Uri.parse(tab.url).host?.lowercase(Locale.US) } catch (_: Exception) { null }
        if (host.isNullOrBlank() || !tab.url.startsWith("http", true)) return
        val cached = faviconCache[host]
        if (cached != null) {
            tab.favicon = cached
            return
        }
        faviconExecutor.execute {
            val bitmap = loadFavicon(host) ?: return@execute
            handler.post {
                faviconCache[host] = bitmap
                val currentHost = try { Uri.parse(tab.url).host?.lowercase(Locale.US) } catch (_: Exception) { null }
                if (currentHost == host) {
                    tab.favicon = bitmap
                    refreshQuickTabs()
                }
            }
        }
    }

    private fun loadFavicon(host: String): Bitmap? {
        val urls = listOf(
            "https://www.google.com/s2/favicons?domain=${Uri.encode(host)}&sz=64",
            "https://icons.duckduckgo.com/ip3/$host.ico"
        )
        for (faviconUrl in urls) {
            var connection: HttpURLConnection? = null
            try {
                connection = (URL(faviconUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 3500
                    readTimeout = 3500
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "Mozilla/5.0 GL-web")
                }
                if (connection.responseCode in 200..299) {
                    connection.inputStream.use { stream -> BitmapFactory.decodeStream(stream) }?.let { return it }
                }
            } catch (_: Exception) {
            } finally {
                try { connection?.disconnect() } catch (_: Exception) {}
            }
        }
        return null
    }

    private fun openExternalUri(raw: String) {
        try {
            val intent = if (raw.startsWith("intent:", true)) Intent.parseUri(raw, Intent.URI_INTENT_SCHEME)
            else Intent(Intent.ACTION_VIEW, Uri.parse(raw))
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
        } catch (_: Exception) {
            toast("无法打开外部应用")
        }
    }

    private fun reloadActive() {
        val tab = activeTab()
        val session = tab.session
        if (session != null && session.isOpen) {
            try { session.reload() } catch (_: Exception) {}
        } else if (tab.url.isNotBlank()) {
            restoreCurrentTab()
        }
    }

    private fun closeAllTabSessions() {
        tabs.forEach { tab ->
            if (tab.session != null) {
                if (browserView.session === tab.session) detachBrowser()
                GeckoBrowserCore.closeSession(tab.session)
                tab.session = null
            }
        }
    }

    private fun showOverlay(sheet: View, kind: String, bottomMarginDp: Int = 0) {
        dismissOverlay(false)
        overlayKind = kind
        overlayLayer.removeAllViews()
        sheet.isClickable = true
        val bottomMargin = dp(bottomMarginDp)
        val scrim = View(this).apply {
            setBackgroundColor(0x73000000)
            isClickable = true
            setOnClickListener { dismissOverlay() }
        }
        overlayScrim = scrim
        overlayLayer.addView(scrim, FrameLayout.LayoutParams(-1, -1).apply {
            gravity = Gravity.TOP
            this.bottomMargin = bottomMargin
        })
        overlayLayer.addView(sheet, FrameLayout.LayoutParams(-1, -2).apply {
            gravity = Gravity.BOTTOM
            this.bottomMargin = bottomMargin
        })
        overlaySheet = sheet
        scrim.alpha = 0f
        sheet.alpha = 0f
        sheet.translationY = dp(80).toFloat()
        scrim.animate().alpha(1f).setDuration(160).start()
        sheet.animate().translationY(0f).alpha(1f).setDuration(210).start()
    }

    private fun dismissOverlay(animated: Boolean = true) {
        val sheet = overlaySheet
        val scrim = overlayScrim
        overlaySheet = null
        overlayScrim = null
        overlayKind = ""
        menuPager = null
        menuDots = emptyList()
        if (sheet == null) {
            overlayLayer.removeAllViews()
            return
        }
        if (!animated) {
            overlayLayer.removeAllViews()
            return
        }
        sheet.animate().translationY(dp(70).toFloat()).alpha(0f).setDuration(150).withEndAction {
            if (overlaySheet == null) overlayLayer.removeAllViews()
        }.start()
        scrim?.animate()?.alpha(0f)?.setDuration(150)?.start()
    }

    private fun showTabSheet() {
        val screenHeight = resources.displayMetrics.heightPixels
        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = topRounded(Color.WHITE, 26)
            elevation = dp(24).toFloat()
            setPadding(dp(14), dp(8), dp(14), dp(8))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, 0, 0)
        }
        val title = label("标签页", 17f, Color.rgb(17, 24, 39), true)
        title.gravity = Gravity.CENTER_VERTICAL
        header.addView(title, LinearLayout.LayoutParams(0, dp(44), 1f))
        val count = label("${tabs.size} 个", 12f, mutedColor)
        count.gravity = Gravity.CENTER_VERTICAL
        header.addView(count, LinearLayout.LayoutParams(-2, dp(44)).apply { rightMargin = dp(8) })
        header.addView(iconTouch("close", 19, mutedColor, "收起标签页") { dismissOverlay() }, LinearLayout.LayoutParams(dp(40), dp(44)))
        sheet.addView(header, LinearLayout.LayoutParams(-1, dp(46)))

        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        tabs.forEachIndexed { index, tab ->
            val active = index == activeIndex
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), 0, dp(2), 0)
                background = rounded(if (active) 0xFFF0F3F7.toInt() else Color.WHITE, 14)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    switchToTab(index)
                    dismissOverlay(false)
                }
            }
            val favBox = FrameLayout(this).apply {
                background = rounded(0xFFE9EDF2.toInt(), 10)
                addView(faviconBox(tab, 23), FrameLayout.LayoutParams(dp(23), dp(23), Gravity.CENTER))
            }
            row.addView(favBox, LinearLayout.LayoutParams(dp(34), dp(34)).apply { rightMargin = dp(10) })
            val info = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val titleText = TextView(this).apply {
                text = if (tab.url.isBlank()) "主页" else tab.title.ifBlank { prettyUrl(tab.url) }
                textSize = 14f
                setTextColor(Color.rgb(17, 24, 39))
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                includeFontPadding = false
            }
            val urlText = TextView(this).apply {
                text = if (tab.url.isBlank()) "新标签页" else tab.url
                textSize = 11f
                setTextColor(mutedColor)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.MIDDLE
                includeFontPadding = false
            }
            info.addView(titleText, LinearLayout.LayoutParams(-1, dp(20)))
            info.addView(urlText, LinearLayout.LayoutParams(-1, dp(17)))
            row.addView(info, LinearLayout.LayoutParams(0, dp(52), 1f))
            val close = iconTouch("close", 18, mutedColor, "关闭标签") {
                closeTabAt(index)
                if (overlayKind == "tabs") showTabSheet()
            }
            row.addView(close, LinearLayout.LayoutParams(dp(38), dp(42)))
            list.addView(row, LinearLayout.LayoutParams(-1, dp(58)).apply { bottomMargin = dp(4) })
        }

        val maxListHeight = (screenHeight * 0.50f).toInt().coerceAtLeast(dp(70))
        val listHeight = if (tabs.isEmpty()) dp(70) else minOf(tabs.size * dp(62) + dp(4), maxListHeight)
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        }
        scroll.addView(list, FrameLayout.LayoutParams(-1, -2))
        sheet.addView(scroll, LinearLayout.LayoutParams(-1, listHeight))

        val plus = iconTouch("plus", 23, iconColor, "新建标签页") {
            dismissOverlay(false)
            addNewTab()
        }
        sheet.addView(plus, LinearLayout.LayoutParams(dp(56), dp(48)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(2)
        })
        showOverlay(sheet, "tabs", barsHeight)
    }

    private fun showMenuSheet() {
        val screenWidth = resources.displayMetrics.widthPixels
        val pageHeight = dp(204)
        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = topRounded(Color.WHITE, 26)
            elevation = dp(26).toFloat()
            setPadding(0, dp(12), 0, dp(3))
        }
        val pager = SnappingPager(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val pages = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val pageOne = buildMenuPage(menuPageOne(), screenWidth, pageHeight)
        val pageTwo = buildMenuPage(menuPageTwo(), screenWidth, pageHeight)
        pages.addView(pageOne, LinearLayout.LayoutParams(screenWidth, pageHeight))
        pages.addView(pageTwo, LinearLayout.LayoutParams(screenWidth, pageHeight))
        pager.addView(pages, FrameLayout.LayoutParams(-2, pageHeight))
        pager.onPageChanged = { page ->
            menuCurrentPage = page
            updateMenuDots()
        }
        menuPager = pager
        sheet.addView(pager, LinearLayout.LayoutParams(-1, pageHeight))

        val controls = FrameLayout(this).apply { }
        val dotsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val dots = mutableListOf<View>()
        for (i in 0..1) {
            val dot = View(this).apply { background = rounded(0xFFD1D5DB.toInt(), 4) }
            val box = FrameLayout(this).apply {
                isClickable = true
                isFocusable = true
                contentDescription = "菜单第 ${i + 1} 页"
                setOnClickListener { menuPager?.goToPage(i) }
            }
            box.addView(dot, FrameLayout.LayoutParams(dp(8), dp(8), Gravity.CENTER))
            dotsRow.addView(box, LinearLayout.LayoutParams(dp(28), dp(34)))
            dots.add(dot)
        }
        menuDots = dots
        controls.addView(dotsRow, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        actions.addView(iconTouch("power", 24, iconColor, "退出应用") {
            dismissOverlay(false)
            finishAffinity()
        }, LinearLayout.LayoutParams(dp(46), dp(46)))
        actions.addView(iconTouch("chevron_down", 26, iconColor, "收起面板") { dismissOverlay() },
            LinearLayout.LayoutParams(dp(46), dp(46)))
        controls.addView(actions, FrameLayout.LayoutParams(-2, dp(50), Gravity.END or Gravity.CENTER_VERTICAL).apply {
            rightMargin = dp(10)
        })
        sheet.addView(controls, LinearLayout.LayoutParams(-1, dp(50)))
        menuCurrentPage = 0
        updateMenuDots()
        showOverlay(sheet, "menu", 0)
        pager.post { pager.scrollTo(0, 0) }
    }

    private fun buildMenuPage(entries: List<MenuEntry>, width: Int, height: Int): LinearLayout {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(4), dp(8), 0)
        }
        for (row in 0..1) {
            val rowLayout = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            for (col in 0..4) {
                val entry = entries.getOrNull(row * 5 + col) ?: continue
                val cell = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    isClickable = true
                    isFocusable = true
                    contentDescription = entry.label
                    setOnClickListener {
                        dismissOverlay(false)
                        entry.action()
                    }
                }
                val icon = GlLineIconView(this, entry.glyph, if (entry.active()) activeColor else iconColor)
                cell.addView(icon, LinearLayout.LayoutParams(dp(29), dp(29)))
                val text = TextView(this).apply {
                    text = entry.label
                    textSize = 11.5f
                    setTextColor(if (entry.active()) activeColor else Color.rgb(31, 41, 55))
                    gravity = Gravity.CENTER
                    maxLines = 1
                    includeFontPadding = false
                }
                cell.addView(text, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(9) })
                rowLayout.addView(cell, LinearLayout.LayoutParams(0, -1, 1f))
            }
            page.addView(rowLayout, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        page.layoutParams = FrameLayout.LayoutParams(width, height)
        return page
    }

    private fun updateMenuDots() {
        menuDots.forEachIndexed { index, dot ->
            dot.background = rounded(if (index == menuCurrentPage) Color.rgb(17, 24, 39) else 0xFFD1D5DB.toInt(), 4)
        }
    }

    private fun menuPageOne(): List<MenuEntry> = listOf(
        MenuEntry("书签", "bookmark") { showBookmarks() },
        MenuEntry("历史", "history") { showHistory() },
        MenuEntry("下载", "download") { showDownloads() },
        MenuEntry("隐身", "incognito", { store.incognito }) { toggleIncognito() },
        MenuEntry("清除数据", "trash") { confirmClearData() },
        MenuEntry("分享", "share") { sharePage() },
        MenuEntry("添加书签", "bookmark_add") { addBookmark() },
        MenuEntry("电脑模式", "desktop", { store.desktopMode }) { toggleDesktopMode() },
        MenuEntry("工具箱", "toolbox") { showToolbox() },
        MenuEntry("设置", "settings") { showSettings() }
    )

    private fun menuPageTwo(): List<MenuEntry> = listOf(
        MenuEntry("页内查找", "find") { showFindBar() },
        MenuEntry("保存", "save") { savePageSnapshot() },
        MenuEntry("离线页面", "offline") { showOfflinePages() },
        MenuEntry("翻译", "translate") { translatePage() },
        MenuEntry("源码", "code") { viewSource() },
        MenuEntry("全屏", "fullscreen") { enterContentFullscreen() },
        MenuEntry("有图模式", "image", { !store.noImages }) { toggleImages() },
        MenuEntry("资源嗅探", "sniffer") { showSnifferResources() },
        MenuEntry("学习", "learn") { showLearningPlugin() },
        MenuEntry("最小化", "fullscreen_exit") { minimizeBrowser() },
        MenuEntry("隔离 Demo", "shield") { startActivity(Intent(this, SessionIsolationDemoActivity::class.java)) },
        MenuEntry("网络日志", "log") { showNetworkLogs() }
    )

    private fun installLearnerExtension() {
        try {
            val controller = GeckoBrowserCore.runtime(this).webExtensionController
            controller.ensureBuiltIn("resource://android/assets/gl_learner/", "gl-learner@cobods.tech").accept({ extension ->
                if (extension == null) return@accept
                handler.post {
                    learnerExtension = extension
                    try { controller.setAllowedInPrivateBrowsing(extension, true) } catch (_: Exception) {}
                    extension.setMessageDelegate(object : WebExtension.MessageDelegate {
                        override fun onMessage(nativeApp: String, message: Any, sender: WebExtension.MessageSender): GeckoResult<Any>? {
                            val json = toLearnerJson(message) ?: return GeckoResult.fromValue<Any>(JSONObject())
                            handleLearnerMessage(json)
                            val cmds = JSONArray()
                            val type = json.optString("type")
                            if (type == "learner_tick" || type == "learner_ready") {
                                synchronized(learnerCommandQueue) {
                                    while (learnerCommandQueue.isNotEmpty() && cmds.length() < 6) {
                                        cmds.put(learnerCommandQueue.removeFirst())
                                    }
                                }
                            }
                            return GeckoResult.fromValue<Any>(JSONObject().put("cmds", cmds))
                        }
                    }, "browser")
                }
            }, { error ->
                handler.post { toast("学习组件初始化失败：" + (error?.message ?: "未知错误")) }
            })
        } catch (e: Exception) {
            toast("学习组件初始化失败：" + (e.message ?: "未知错误"))
        }
    }

    private fun toLearnerJson(message: Any): JSONObject? = try {
        when (message) {
            is JSONObject -> message
            is String -> JSONObject(message)
            is Map<*, *> -> JSONObject(message as Map<*, *>)
            else -> null
        }
    } catch (_: Exception) { null }

    private fun sendLearnerCommand(command: JSONObject): Boolean {
        synchronized(learnerCommandQueue) {
            if (learnerCommandQueue.size > 60) learnerCommandQueue.clear()
            learnerCommandQueue.add(command)
        }
        return true
    }

    private fun clearLearnerCommands() {
        synchronized(learnerCommandQueue) { learnerCommandQueue.clear() }
    }

    private fun handleLearnerMessage(message: Any) {
        val json = toLearnerJson(message) ?: return
        handler.post {
            when (json.optString("type")) {
                "learner_ready" -> {
                    if (learningRecording) {
                        val url = json.optString("url")
                        if (url.startsWith("https://") && url != learningStartUrl) {
                            learningPlugin.record("navigate", url)
                            updateLearningBall()
                        }
                        sendLearnerCommand(JSONObject().put("cmd", "mode").put("on", true))
                    }
                    if (replayRunning) scheduleReplay(500L)
                }
                "learn_step" -> if (learningRecording) {
                    val step = json.optJSONObject("step") ?: JSONObject()
                    val url = json.optString("url").ifBlank { activeTab().url }
                    val kind = step.optString("t").ifBlank { "click" }
                    learningPlugin.record(
                        kind, url,
                        step.optString("s"),
                        step.optString("text"),
                        step.optString("v"),
                        step.optBoolean("sensitive"),
                        step.optBoolean("checked")
                    )
                    updateLearningBall()
                }
                "replay_result", "page_text" -> {
                    learnerCallbacks.remove(json.optString("id"))?.invoke(json)
                    if (json.optString("type") == "replay_result" && json.optString("result").startsWith("missing")) {
                        toast("自动执行未找到页面元素，流程可能已变化，请重新学习")
                        finishReplay(false)
                    }
                }
            }
        }
    }

    private fun startLearningFlow(name: String, startUrlOverride: String = "") {
        if (learningRecording) return
        if (replayRunning) { toast("正在自动执行，请稍候"); return }
        val url = startUrlOverride.ifBlank { activeTab().url }
        if (!url.startsWith("https://") && !url.startsWith("http://")) {
            toast("请先打开要学习的网站")
            return
        }
        val id = learningPlugin.startLearning(name.ifBlank { hostLabel(url) }, url, learningAccountId)
        learningRecording = id.isNotBlank()
        if (!learningRecording) { toast("无法开始学习"); return }
        learningStartUrl = url
        addLearningBall()
        BrowserTaskService.start(this, "正在后台运行学习记录任务")
        if (!sendLearnerCommand(JSONObject().put("cmd", "mode").put("on", true))) {
            toast("学习已开始，等待页面组件就绪…")
        } else {
            toast("学习已开始：请按正常流程操作，点击悬浮球结束并保存")
        }
    }

    private fun addLearningBall() {
        if (learningBall != null) return
        val ball = Button(this).apply {
            isAllCaps = false
            textSize = 11f
            setTextColor(Color.WHITE)
            backgroundTintList = android.content.res.ColorStateList.valueOf(Color.rgb(220, 61, 61))
            setPadding(dp(4), dp(2), dp(4), dp(2))
            setOnClickListener { showLearningDialog() }
        }
        learningBall = ball
        rootFrame.addView(ball, FrameLayout.LayoutParams(dp(88), dp(64), Gravity.TOP or Gravity.START).apply {
            setMargins(dp(10), dp(66), 0, 0)
        })
        updateLearningBall()
    }

    private fun updateLearningBall() {
        learningBall?.text = "学习中\n" + learningPlugin.activeStepCount() + " 步"
    }

    private fun showLearningDialog() {
        if (!learningRecording) return
        AlertDialog.Builder(this)
            .setTitle("正在学习操作")
            .setMessage("已记录 " + learningPlugin.activeStepCount() + " 步。结束学习后会保存操作流程，可在浏览器菜单中自动执行。")
            .setPositiveButton("结束并保存") { _, _ -> finishLearning(true) }
            .setNeutralButton("放弃本次") { _, _ -> finishLearning(false) }
            .setNegativeButton("继续学习", null)
            .show()
    }

    private fun finishLearning(save: Boolean) {
        if (!learningRecording) return
        learningRecording = false
        sendLearnerCommand(JSONObject().put("cmd", "mode").put("on", false))
        learningBall?.let { rootFrame.removeView(it) }
        learningBall = null
        clearLearnerCommands()
        if (!save) {
            learningPlugin.cancelLearning()
            if (!replayRunning) BrowserTaskService.stop(this)
            toast("已放弃本次学习")
            return
        }
        val saved = learningPlugin.stopLearning()
        if (!replayRunning) BrowserTaskService.stop(this)
        if (saved == null) {
            toast("没有记录到操作步骤，请确认页面已加载并重新学习")
        } else {
            toast("学习完成，已保存：${saved.name}（${saved.steps.size} 步）")
            AlertDialog.Builder(this)
                .setTitle("学习完成")
                .setMessage("已保存 ${saved.steps.size} 步操作。是否立即自动执行一次并采集信息？")
                .setPositiveButton("立即自动执行") { _, _ -> startReplay(saved) }
                .setNegativeButton("稍后", null)
                .show()
        }
    }

    private fun minimizeBrowser() {
        try {
            if (learningRecording || replayRunning) {
                BrowserTaskService.start(this, if (replayRunning) "正在后台自动执行采集任务" else "正在后台运行学习记录任务")
            }
            moveTaskToBack(true)
            toast("已最小化，浏览器任务继续在后台运行")
        } catch (e: Exception) {
            toast("最小化失败：" + (e.message ?: "未知错误"))
        }
    }

    private fun showLearningPlugin() {
        val currentUrl = activeTab().url
        if (learningRecording) {
            showLearningDialog()
            return
        }
        val actions = arrayOf("开始学习当前网站", "自动执行已学习流程", "查看已学习流程")
        AlertDialog.Builder(this)
            .setTitle("学习")
            .setMessage("手动操作一遍网站，GL 将记录点击、输入、选择和页面跳转，并可在之后自动执行与采集。密码不会以明文保存。")
            .setItems(actions) { _, which ->
                when (which) {
                    0 -> {
                        if (!currentUrl.startsWith("http", true)) {
                            toast("请先打开要学习的机场网站")
                            return@setItems
                        }
                        val input = EditText(this).apply {
                            hint = "例如：机场流量查询"
                            setSingleLine(true)
                            setText(hostLabel(currentUrl))
                            setSelection(text.length)
                        }
                        AlertDialog.Builder(this)
                            .setTitle("给学习流程命名")
                            .setView(input)
                            .setNegativeButton("取消", null)
                            .setPositiveButton("开始记录") { _, _ ->
                                startLearningFlow(input.text.toString(), currentUrl)
                            }.show()
                    }
                    1 -> {
                        val workflow = learningPlugin.workflowForUrlOrAccount(currentUrl, learningAccountId)
                        if (workflow == null) toast("当前网站尚未学习，请先开始学习") else startReplay(workflow)
                    }
                    else -> showLearnedWorkflows()
                }
            }.show()
    }

    private fun showLearnedWorkflows() {
        val latest = learningPlugin.workflows()
        if (latest.isEmpty()) {
            toast("还没有已学习的流程")
            return
        }
        AlertDialog.Builder(this)
            .setTitle("已学习流程")
            .setItems(latest.map { "${it.name}  ·  ${it.origin}  ·  ${it.steps.size}步" }.toTypedArray()) { _, index ->
                val workflow = latest[index]
                AlertDialog.Builder(this)
                    .setTitle(workflow.name)
                    .setMessage("网站：${workflow.origin}\n记录步骤：${workflow.steps.size}\n起始页面：${workflow.startUrl}\n\n自动执行会按记录顺序重放点击和输入，并在结束后读取页面统计信息。")
                    .setNegativeButton("删除") { _, _ ->
                        learningPlugin.deleteWorkflow(workflow.id)
                        toast("已删除学习流程")
                    }
                    .setNeutralButton("关闭", null)
                    .setPositiveButton("自动执行") { _, _ -> startReplay(workflow) }
                    .show()
            }.show()
    }

    private fun startReplay(workflow: BrowserLearningPlugin.Workflow) {
        if (replayRunning) { toast("正在自动执行"); return }
        if (learningRecording) { toast("请先结束学习"); return }
        if (workflow.steps.isEmpty()) { toast("该流程没有可执行步骤"); return }
        replayWorkflowId = workflow.id
        replayIndex = 0
        replayRunning = true
        replayScheduled = false
        BrowserTaskService.start(this, "正在后台自动执行采集任务")
        if (workflow.startUrl.startsWith("https://") && activeTab().url != workflow.startUrl) {
            navigateTo(workflow.startUrl)
        }
        toast("开始自动执行：${workflow.steps.size} 步")
        scheduleReplay(if (activeTab().loading) 900L else 400L)
    }

    private fun scheduleReplay(delay: Long) {
        if (!replayRunning || replayScheduled) return
        replayScheduled = true
        handler.postDelayed({
            replayScheduled = false
            runReplayStep()
        }, delay)
    }

    private fun runReplayStep() {
        if (!replayRunning) return
        val workflow = learningPlugin.workflows().firstOrNull { it.id == replayWorkflowId }
        if (workflow == null) { finishReplay(false); return }
        if (replayIndex >= workflow.steps.size) {
            val id = java.util.UUID.randomUUID().toString()
            learnerCallbacks[id] = { json -> finishReplay(true, json.optString("text"), json.optJSONObject("quota")) }
            val sent = sendLearnerCommand(JSONObject().put("cmd", "extract_text").put("id", id))
            if (!sent) { toast("学习组件未就绪，无法读取页面"); finishReplay(false) }
            else handler.postDelayed({
                if (learnerCallbacks.remove(id) != null && replayRunning) {
                    toast("读取页面超时"); finishReplay(false)
                }
            }, 15000L)
            return
        }
        val step = workflow.steps[replayIndex]
        if (step.kind == "navigate") {
            replayIndex++
            if (step.url.startsWith("https://") && activeTab().url != step.url) {
                navigateTo(step.url)
                return
            }
            scheduleReplay(250L)
            return
        }
        val id = java.util.UUID.randomUUID().toString()
        learnerCallbacks[id] = { _ ->
            replayIndex++
            scheduleReplay(650L)
        }
        val stepJson = JSONObject()
            .put("t", step.kind)
            .put("s", step.selector)
            .put("v", step.value)
            .put("sensitive", step.sensitive)
            .put("checked", step.checked)
        val credential = if (step.sensitive) airportPassword else ""
        val sent = sendLearnerCommand(JSONObject()
            .put("cmd", "replay").put("id", id)
            .put("step", stepJson).put("credential", credential))
        if (!sent) {
            learnerCallbacks.remove(id)
            toast("学习组件未就绪，无法自动执行")
            finishReplay(false)
            return
        }
        handler.postDelayed({
            if (learnerCallbacks.remove(id) != null && replayRunning) {
                toast("自动执行超时，请重试")
                finishReplay(false)
            }
        }, 15000L)
    }

    private fun finishReplay(success: Boolean, text: String = "", quota: JSONObject? = null) {
        replayRunning = false
        replayScheduled = false
        learnerCallbacks.clear()
        clearLearnerCommands()
        if (!learningRecording) BrowserTaskService.stop(this)
        if (!success) return
        var saved = false
        if (learningAccountId.isNotBlank() && (text.isNotBlank() || quota != null)) {
            saved = saveReplayStats(text, quota)
        }
        toast(if (saved) "自动执行完成，已更新机场采集结果" else "自动执行完成")
    }

    private fun saveReplayStats(text: String, quota: JSONObject? = null): Boolean {
        return try {
            val prefs = getSharedPreferences("gl_data", MODE_PRIVATE)
            val all = try { JSONObject(prefs.getString("airport_stats", "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
            val record = all.optJSONObject(learningAccountId) ?: JSONObject()
            var parsedFromQuota = false
            if (quota != null) {
                val qTotal = quota.optDouble("totalGb", 0.0)
                val qUsed = quota.optDouble("usedGb", 0.0)
                val qRemain = quota.optDouble("remainingGb", 0.0)
                val qExpiry = quota.optString("expiresText")
                if (qTotal > 0.0) { record.put("totalGb", qTotal); parsedFromQuota = true }
                if (qUsed > 0.0) { record.put("lastUsedGb", qUsed); parsedFromQuota = true }
                if (qRemain > 0.0) { record.put("remainingGb", qRemain); parsedFromQuota = true }
                if (qExpiry.isNotBlank()) { record.put("expiresText", qExpiry); parsedFromQuota = true }
            }
            if (!parsedFromQuota) {
            val quota = Regex("到期[：:]\\s*([^\\n]+)[\\s\\S]*?剩余[：:]\\s*([0-9.]+)\\s*GB[\\s\\S]*?已用[：:]\\s*([0-9.]+)\\s*GB\\s*/\\s*总量[：:]\\s*([0-9.]+)\\s*GB").find(text)
            if (quota != null) {
                record.put("expiresText", quota.groupValues[1].trim())
                    .put("remainingGb", quota.groupValues[2].toDoubleOrNull() ?: 0.0)
                    .put("lastUsedGb", quota.groupValues[3].toDoubleOrNull() ?: 0.0)
                    .put("totalGb", quota.groupValues[4].toDoubleOrNull() ?: 0.0)
            } else {
                val remain = Regex("剩余[^0-9]{0,6}([0-9.]+)\\s*GB", RegexOption.IGNORE_CASE).find(text)?.groupValues?.get(1)?.toDoubleOrNull()
                val total = Regex("总量[^0-9]{0,6}([0-9.]+)\\s*GB", RegexOption.IGNORE_CASE).find(text)?.groupValues?.get(1)?.toDoubleOrNull()
                val used = Regex("已用[^0-9]{0,6}([0-9.]+)\\s*GB", RegexOption.IGNORE_CASE).find(text)?.groupValues?.get(1)?.toDoubleOrNull()
                if (remain != null) record.put("remainingGb", remain)
                if (total != null) record.put("totalGb", total)
                if (used != null) record.put("lastUsedGb", used)
                val expiry = Regex("(?:到期时间|到期|有效期)[：:]\\s*([^\\n]{4,30})").find(text)?.groupValues?.get(1)?.trim()
                if (!expiry.isNullOrBlank()) record.put("expiresText", expiry)
            }
            }
            if (!parsedFromQuota) {
                val remain2 = quota?.optDouble("remainingGb", 0.0) ?: 0.0
                if (remain2 > 0.0) record.put("remainingGb", remain2)
            }
            record.put("lastCheck", System.currentTimeMillis()).put("status", "学习自动执行完成")
            all.put(learningAccountId, record)
            prefs.edit().putString("airport_stats", all.toString())
                .putString("airport_learn_result", text).commit()
        } catch (_: Exception) { false }
    }

    private fun showListSheet(
        title: String,
        rows: List<SheetRow>,
        emptyText: String,
        headerAction: Pair<String, () -> Unit>? = null
    ) {
        val screenHeight = resources.displayMetrics.heightPixels
        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = topRounded(Color.WHITE, 26)
            elevation = dp(24).toFloat()
            setPadding(dp(12), dp(8), dp(12), dp(10))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), 0, 0, 0)
        }
        val titleView = label(title, 16f, Color.rgb(17, 24, 39), true)
        titleView.gravity = Gravity.CENTER_VERTICAL
        header.addView(titleView, LinearLayout.LayoutParams(0, dp(48), 1f))
        if (headerAction != null) {
            val action = TextView(this).apply {
                text = headerAction.first
                textSize = 12.5f
                setTextColor(activeColor)
                gravity = Gravity.CENTER
                setPadding(dp(10), 0, dp(10), 0)
                isClickable = true
                setOnClickListener { headerAction.second() }
            }
            header.addView(action, LinearLayout.LayoutParams(-2, dp(40)))
        }
        header.addView(iconTouch("close", 19, mutedColor, "收起面板") { dismissOverlay() }, LinearLayout.LayoutParams(dp(40), dp(44)))
        sheet.addView(header, LinearLayout.LayoutParams(-1, dp(48)))

        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        if (rows.isEmpty()) {
            val empty = TextView(this).apply {
                text = emptyText
                textSize = 13f
                setTextColor(mutedColor)
                gravity = Gravity.CENTER
                setPadding(dp(16), dp(32), dp(16), dp(32))
            }
            list.addView(empty, LinearLayout.LayoutParams(-1, dp(120)))
        } else {
            rows.forEach { item -> list.addView(buildSheetRow(item), LinearLayout.LayoutParams(-1, dp(64)).apply { bottomMargin = dp(4) }) }
        }
        val maxListHeight = (screenHeight * 0.55f).toInt()
        val listHeight = if (rows.isEmpty()) dp(120) else minOf(rows.size * dp(68) + dp(6), maxListHeight)
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        }
        scroll.addView(list, FrameLayout.LayoutParams(-1, -2))
        sheet.addView(scroll, LinearLayout.LayoutParams(-1, listHeight))
        showOverlay(sheet, "list", 0)
    }

    private fun buildSheetRow(item: SheetRow): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(9), 0, dp(3), 0)
            background = rounded(0xFFF8FAFC.toInt(), 14)
            isClickable = true
            isFocusable = true
            setOnClickListener { item.onClick() }
        }
        val iconBox = FrameLayout(this).apply {
            background = rounded(0xFFE9EDF2.toInt(), 11)
            addView(GlLineIconView(this@UnifiedBrowserActivity, item.glyph, mutedColor),
                FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
        }
        row.addView(iconBox, LinearLayout.LayoutParams(dp(36), dp(36)).apply { rightMargin = dp(10) })
        val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val titleView = TextView(this).apply {
            text = item.title
            textSize = 13.5f
            setTextColor(Color.rgb(17, 24, 39))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
        }
        info.addView(titleView, LinearLayout.LayoutParams(-1, dp(20)))
        if (item.subtitle.isNotBlank()) {
            val sub = TextView(this).apply {
                text = item.subtitle
                textSize = 10.5f
                setTextColor(mutedColor)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.MIDDLE
                includeFontPadding = false
            }
            info.addView(sub, LinearLayout.LayoutParams(-1, dp(16)))
        }
        row.addView(info, LinearLayout.LayoutParams(0, -2, 1f))
        if (item.meta.isNotBlank()) {
            val meta = TextView(this).apply {
                text = item.meta
                textSize = 10f
                setTextColor(0xFF9CA3AF.toInt())
                gravity = Gravity.CENTER
                maxLines = 1
                setPadding(dp(5), 0, dp(5), 0)
            }
            row.addView(meta, LinearLayout.LayoutParams(-2, -2))
        }
        if (item.secondaryActions.isNotEmpty()) {
            item.secondaryActions.forEach { (text, action) ->
                val button = TextView(this).apply {
                    this.text = text
                    textSize = 11f
                    setTextColor(activeColor)
                    gravity = Gravity.CENTER
                    setPadding(dp(7), dp(6), dp(7), dp(6))
                    isClickable = true
                    setOnClickListener { action() }
                }
                row.addView(button, LinearLayout.LayoutParams(-2, dp(36)))
            }
        } else if (item.trailingGlyph != null && item.onTrailing != null) {
            val trailing = iconTouch(item.trailingGlyph, 17, mutedColor, "操作") { item.onTrailing.invoke() }
            row.addView(trailing, LinearLayout.LayoutParams(dp(36), dp(40)))
        }
        return row
    }

    private inner class SnappingPager(context: Context) : HorizontalScrollView(context) {
        var onPageChanged: ((Int) -> Unit)? = null
        private val snapRunnable = Runnable { snapToNearest() }

        override fun onTouchEvent(ev: MotionEvent): Boolean {
            val handled = super.onTouchEvent(ev)
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> removeCallbacks(snapRunnable)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> postDelayed(snapRunnable, 380)
            }
            return handled
        }

        override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
            super.onScrollChanged(l, t, oldl, oldt)
            if (width > 0) {
                val page = ((l + width / 2) / width).coerceIn(0, 1)
                onPageChanged?.invoke(page)
            }
        }

        fun snapToNearest() {
            if (width <= 0) return
            val page = ((scrollX + width / 2) / width).coerceIn(0, 1)
            smoothScrollTo(page * width, 0)
            onPageChanged?.invoke(page)
        }

        fun goToPage(page: Int) {
            if (width <= 0) {
                post { goToPage(page) }
                return
            }
            val target = page.coerceIn(0, 1)
            smoothScrollTo(target * width, 0)
            onPageChanged?.invoke(target)
        }
    }

    private fun toggleIncognito() {
        store.incognito = !store.incognito
        closeAllTabSessions()
        if (activeTab().url.isNotBlank()) restoreCurrentTab()
        toast(if (store.incognito) "无痕模式已开启：关闭后不保留本次会话记录" else "无痕模式已关闭")
    }

    private fun toggleDesktopMode() {
        store.desktopMode = !store.desktopMode
        store.clearUserAgentOverride()
        applyUserAgentSettings()
        reloadAllTabs()
        toast(if (store.desktopMode) "电脑模式已开启（桌面版 UA）" else "电脑模式已关闭")
    }

    private fun applyUserAgentSettings() {
        tabs.forEach { tab ->
            val session = tab.session ?: return@forEach
            try {
                val settings = session.settings
                settings.userAgentMode = if (store.desktopMode) GeckoSessionSettings.USER_AGENT_MODE_DESKTOP else GeckoSessionSettings.USER_AGENT_MODE_MOBILE
                settings.viewportMode = if (store.desktopMode) GeckoSessionSettings.VIEWPORT_MODE_DESKTOP else GeckoSessionSettings.VIEWPORT_MODE_MOBILE
                settings.userAgentOverride = store.userAgentOverride.takeIf { it.isNotBlank() }
            } catch (_: Exception) {}
        }
    }

    private fun reloadAllTabs() {
        tabs.forEach { tab -> try { tab.session?.reload() } catch (_: Exception) {} }
        val current = activeTab()
        if (current.url.isNotBlank() && (current.session == null || current.session?.isOpen != true)) restoreCurrentTab()
    }

    private fun sharePage() {
        val tab = activeTab()
        if (tab.url.isBlank()) {
            toast("当前没有网页")
            return
        }
        try {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, tab.title)
                putExtra(Intent.EXTRA_TEXT, tab.url)
            }
            startActivity(Intent.createChooser(send, "分享网页"))
        } catch (_: Exception) {
            toast("无法打开分享面板")
        }
    }

    private fun addBookmark() {
        val tab = activeTab()
        if (tab.url.isBlank()) {
            toast("当前没有可添加书签的网页")
            return
        }
        store.addBookmark(tab.title.ifBlank { hostLabel(tab.url) }, tab.url)
        toast("已添加到书签")
    }

    private fun showBookmarks() {
        val rows = store.bookmarks().map { bookmark ->
            SheetRow(
                glyph = "bookmark",
                title = bookmark.title,
                subtitle = bookmark.url,
                trailingGlyph = "close",
                onClick = {
                    dismissOverlay(false)
                    navigateTo(bookmark.url)
                },
                onTrailing = {
                    store.deleteBookmark(bookmark.url)
                    showBookmarks()
                }
            )
        }
        showListSheet(
            title = "书签",
            rows = rows,
            emptyText = "暂无书签\n在网页中通过菜单“添加书签”保存",
            headerAction = "添加当前页" to {
                addBookmark()
                showBookmarks()
            }
        )
    }

    private fun showHistory() {
        val rows = store.history().map { entry ->
            SheetRow(
                glyph = "history",
                title = entry.title,
                subtitle = entry.url,
                meta = formatTime(entry.time),
                trailingGlyph = null,
                onClick = {
                    dismissOverlay(false)
                    navigateTo(entry.url)
                }
            )
        }
        showListSheet(
            title = "历史",
            rows = rows,
            emptyText = "暂无历史记录",
            headerAction = "清空" to {
                store.clearHistory()
                showHistory()
            }
        )
    }

    private fun showDownloads() {
        val rows = store.downloads().map { entry ->
            SheetRow(
                glyph = "download",
                title = entry.title,
                subtitle = entry.url.ifBlank { entry.path },
                meta = "${entry.status} ${formatSize(entry.size)}".trim(),
                trailingGlyph = "close",
                onClick = {
                    dismissOverlay(false)
                    openLocalFile(File(entry.path), entry.mime)
                },
                onTrailing = {
                    store.removeDownload(entry.id)
                    showDownloads()
                }
            )
        }
        showListSheet(
            title = "下载",
            rows = rows,
            emptyText = "暂无下载文件",
            headerAction = "清空" to {
                store.downloads().forEach { store.removeDownload(it.id) }
                showDownloads()
            }
        )
    }

    private fun showOfflinePages() {
        val rows = store.offline().map { entry ->
            SheetRow(
                glyph = "offline",
                title = entry.title,
                subtitle = entry.url,
                meta = formatTime(entry.time),
                trailingGlyph = "close",
                onClick = { viewSnapshot(entry) },
                onTrailing = {
                    try { File(entry.path).delete() } catch (_: Exception) {}
                    store.deleteOffline(entry.id)
                    showOfflinePages()
                }
            )
        }
        showListSheet("离线页面", rows, "暂无离线页面快照\n在网页中通过菜单“保存”生成快照")
    }

    private fun viewSnapshot(entry: OfflineSnapshot) {
        val bitmap = try { BitmapFactory.decodeFile(entry.path) } catch (_: Exception) { null }
        if (bitmap == null) {
            toast("快照文件已不存在")
            return
        }
        dismissOverlay(false)
        val dialog = Dialog(this)
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        val image = ImageView(this).apply {
            setImageBitmap(bitmap)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        root.addView(image, FrameLayout.LayoutParams(-1, -1))
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), 0, dp(6), 0)
            setBackgroundColor(0x99000000.toInt())
        }
        val title = TextView(this).apply {
            text = entry.title
            textSize = 14f
            setTextColor(Color.WHITE)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
        }
        top.addView(title, LinearLayout.LayoutParams(0, dp(48), 1f))
        top.addView(iconTouch("close", 20, Color.WHITE, "关闭快照") { dialog.dismiss() }, LinearLayout.LayoutParams(dp(44), dp(48)))
        root.addView(top, FrameLayout.LayoutParams(-1, dp(48), Gravity.TOP))
        dialog.setContentView(root)
        dialog.window?.setBackgroundDrawableResource(android.R.color.black)
        dialog.window?.setLayout(-1, -1)
        dialog.show()
    }

    private fun savePageSnapshot() {
        val tab = activeTab()
        if (tab.url.isBlank() || tab.session == null) {
            toast("当前没有网页可保存")
            return
        }
        val id = System.currentTimeMillis()
        val dir = File(filesDir, "offline").apply { mkdirs() }
        val file = File(dir, "snap_$id.png")
        browserView.capturePixels().then({ bitmap ->
            if (bitmap == null) {
                handler.post { toast("快照保存失败") }
                return@then GeckoResult<Void>()
            }
            try {
                FileOutputStream(file).use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }
                store.addOffline(OfflineSnapshot(id, tab.title.ifBlank { prettyUrl(tab.url) }, tab.url, file.absolutePath, id))
                handler.post { toast("网页快照已保存到离线页面") }
            } catch (_: Exception) {
                handler.post { toast("快照保存失败") }
            }
            GeckoResult<Void>()
        }, { _ ->
            handler.post { toast("快照保存失败") }
            GeckoResult<Void>()
        })
    }

    private fun translatePage() {
        val url = activeTab().url
        if (url.isBlank() || !url.startsWith("http", true)) {
            toast("当前没有可翻译的网页")
            return
        }
        val translateUrl = "https://translate.google.com/translate?sl=auto&tl=zh-CN&u=" + Uri.encode(url)
        addNewTab(translateUrl)
        toast("已在新标签打开翻译页面")
    }

    private fun viewSource() {
        val url = activeTab().url
        if (url.isBlank() || !url.startsWith("http", true)) {
            toast("当前没有可查看源码的网页")
            return
        }
        addNewTab("view-source:$url")
    }

    private fun enterContentFullscreen() {
        setChromeHidden(true)
        toast("已进入全屏，点击右上角按钮退出")
    }

    private fun exitContentFullscreen() {
        if (webFullscreen) {
            try { activeTab().session?.exitFullScreen() } catch (_: Exception) {}
            webFullscreen = false
        }
        setChromeHidden(false)
    }

    private fun setChromeHidden(hidden: Boolean) {
        if (chromeHidden == hidden) return
        chromeHidden = hidden
        quickBar.visibility = if (hidden) View.GONE else View.VISIBLE
        bottomBar.visibility = if (hidden) View.GONE else View.VISIBLE
        fullscreenExit.visibility = if (hidden) View.VISIBLE else View.GONE
        if (hidden) hideFindBar()
    }

    private fun showFindBar() {
        val tab = activeTab()
        if (tab.url.isBlank() || tab.session == null) {
            toast("当前没有可查找的网页")
            return
        }
        findBar.visibility = View.VISIBLE
        findResult.text = ""
        findInput.setText("")
        findInput.requestFocus()
        try { tab.session?.finder?.setDisplayFlags(GeckoSession.FINDER_DISPLAY_HIGHLIGHT_ALL) } catch (_: Exception) {}
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        findInput.post { imm.showSoftInput(findInput, InputMethodManager.SHOW_IMPLICIT) }
    }

    private fun hideFindBar() {
        if (!::findBar.isInitialized) return
        clearFindMatches()
        findBar.visibility = View.GONE
        findInput.clearFocus()
        hideKeyboard()
    }

    private fun clearFindMatches() {
        try { activeTab().session?.finder?.clear() } catch (_: Exception) {}
        if (::findResult.isInitialized) findResult.text = ""
    }

    private fun findInPage(query: String, forward: Boolean) {
        val session = activeTab().session ?: return
        if (query.isBlank()) return
        val flags = if (forward) GeckoSession.FINDER_FIND_FORWARD else GeckoSession.FINDER_FIND_BACKWARDS
        try {
            session.finder.find(query, flags).then({ result: GeckoSession.FinderResult? ->
                handler.post { updateFindResult(result) }
                GeckoResult<Void>()
            }, { _ -> GeckoResult<Void>() })
        } catch (_: Exception) {}
    }

    private fun findNext(forward: Boolean) {
        val session = activeTab().session ?: return
        val query = findInput.text.toString()
        if (query.isBlank()) return
        val flags = if (forward) GeckoSession.FINDER_FIND_FORWARD else GeckoSession.FINDER_FIND_BACKWARDS
        try {
            session.finder.find(null, flags).then({ result: GeckoSession.FinderResult? ->
                handler.post { updateFindResult(result) }
                GeckoResult<Void>()
            }, { _ -> GeckoResult<Void>() })
        } catch (_: Exception) {}
    }

    private fun updateFindResult(result: GeckoSession.FinderResult?) {
        if (result == null || !result.found) {
            findResult.text = "0/0"
            return
        }
        val total = result.total
        findResult.text = if (total > 0) "${result.current}/$total" else result.current.toString()
    }

    private fun toggleImages() {
        store.noImages = !store.noImages
        val value = if (store.noImages) 2 else 1
        GeckoPreferenceController.setGeckoPref(
            "permissions.default.image",
            Integer.valueOf(value),
            GeckoPreferenceController.PREF_BRANCH_USER
        ).accept({ _ ->
            handler.post {
                reloadAllTabs()
                toast(if (store.noImages) "省流模式：已阻止网页图片加载" else "有图模式：已恢复图片加载")
            }
        }, { error ->
            handler.post { toast("图片模式切换失败：${error?.message ?: "未知错误"}") }
        })
    }

    private fun showSnifferResources() {
        val resources = sniffedResources.values.toList().asReversed()
        val rows = resources.map { resource ->
            val kindLabel = if (resource.kind == "media") "音视频" else "文件"
            val title = resourceTitle(resource.url)
            SheetRow(
                glyph = if (resource.kind == "media") "sniffer" else "download",
                title = title,
                subtitle = resource.url,
                meta = kindLabel,
                trailingGlyph = null,
                onClick = { copyText(resource.url) },
                secondaryActions = listOf(
                    "复制" to { copyText(resource.url) },
                    "打开" to {
                        dismissOverlay(false)
                        addNewTab(resource.url)
                    }
                )
            )
        }
        showListSheet(
            title = "资源嗅探 (${resources.size})",
            rows = rows,
            emptyText = "暂未捕获到音视频或文件资源\n请先播放页面中的媒体，再回来查看",
            headerAction = "清空" to {
                sniffedResources.clear()
                showSnifferResources()
            }
        )
    }

    private fun showNetworkLogs() {
        val rows = store.networkLogs().map { log ->
            val status = buildString {
                append(log.method)
                append(" · ")
                append(log.status)
                if (log.detail.isNotBlank()) append(" · ").append(log.detail)
            }
            SheetRow(
                glyph = "log",
                title = status,
                subtitle = log.url,
                meta = formatTime(log.time),
                trailingGlyph = "copy",
                onClick = { copyText(log.url) },
                onTrailing = { copyText(log.url) }
            )
        }
        showListSheet(
            title = "网络日志",
            rows = rows,
            emptyText = "暂无网络日志",
            headerAction = "清空" to {
                store.clearNetworkLogs()
                showNetworkLogs()
            }
        )
    }

    private fun showToolbox() {
        val items = arrayOf("页面信息", "复制当前链接", "粘贴并打开", "URL 编解码", "查看当前 UA")
        AlertDialog.Builder(this)
            .setTitle("工具箱")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> AlertDialog.Builder(this).setTitle("页面信息").setMessage(pageInfoText())
                        .setPositiveButton("关闭", null).show()
                    1 -> {
                        val url = activeTab().url
                        if (url.isBlank()) toast("当前没有网页") else copyText(url)
                    }
                    2 -> pasteAndOpen()
                    3 -> showUrlCodecDialog()
                    4 -> AlertDialog.Builder(this).setTitle("当前浏览器标识")
                        .setMessage(currentUserAgent()).setPositiveButton("关闭", null).show()
                }
            }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun pageInfoText(): String {
        val tab = activeTab()
        return buildString {
            append("标题：").append(tab.title.ifBlank { "主页" }).append('\n')
            append("网址：").append(tab.url.ifBlank { "主页" }).append('\n')
            append("标签页：").append(tabs.size).append(" 个\n")
            append("无痕模式：").append(if (store.incognito) "开" else "关").append('\n')
            append("电脑模式：").append(if (store.desktopMode) "开" else "关").append('\n')
            append("有图模式：").append(if (store.noImages) "关（省流）" else "开").append('\n')
            append("自定义 UA：").append(if (store.userAgentOverride.isBlank()) "未设置" else "已设置")
        }
    }

    private fun currentUserAgent(): String {
        val custom = store.userAgentOverride
        if (custom.isNotBlank()) return custom
        if (store.desktopMode) return desktopUa
        return "移动版默认 UA（GeckoView）"
    }

    private fun pasteAndOpen() {
        val clip = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = clip.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()?.trim().orEmpty()
        if (text.isBlank()) {
            toast("剪贴板中没有文本")
            return
        }
        navigateTo(text)
    }

    private fun showUrlCodecDialog() {
        val input = EditText(this).apply {
            hint = "输入文本或 URL"
            textSize = 14f
            setTextColor(iconColor)
            setHintTextColor(0xFF9CA3AF.toInt())
            minLines = 3
            maxLines = 6
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        val wrap = FrameLayout(this).apply {
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(input, FrameLayout.LayoutParams(-1, -2))
        }
        AlertDialog.Builder(this)
            .setTitle("URL 编解码")
            .setView(wrap)
            .setNeutralButton("编码") { _, _ -> copyText(Uri.encode(input.text.toString())) }
            .setPositiveButton("解码") { _, _ -> copyText(Uri.decode(input.text.toString())) }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showSettings() {
        val items = arrayOf(
            "主页地址",
            "搜索引擎（${store.searchName}）",
            "清除历史记录",
            "关于 GL-web ${BuildConfig.VERSION_NAME}"
        )
        AlertDialog.Builder(this)
            .setTitle("设置")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> showHomeUrlDialog()
                    1 -> showSearchEngineDialog()
                    2 -> AlertDialog.Builder(this).setTitle("清除历史记录")
                        .setMessage("确定清空全部浏览历史吗？")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("清空") { _, _ ->
                            store.clearHistory()
                            toast("浏览历史已清空")
                        }.show()
                    3 -> AlertDialog.Builder(this).setTitle("关于 GL-web")
                        .setMessage("GL-web ${BuildConfig.VERSION_NAME}\nGeckoView 内核 · 极简多标签浏览器")
                        .setPositiveButton("关闭", null).show()
                }
            }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun showHomeUrlDialog() {
        val input = EditText(this).apply {
            setText(store.homeUrl)
            setSingleLine(true)
            textSize = 14f
            setTextColor(iconColor)
            setHintTextColor(0xFF9CA3AF.toInt())
            hint = "https://example.com"
        }
        val wrap = FrameLayout(this).apply {
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(input, FrameLayout.LayoutParams(-1, -2))
        }
        AlertDialog.Builder(this)
            .setTitle("主页地址")
            .setView(wrap)
            .setNegativeButton("取消", null)
            .setNeutralButton("恢复默认") { _, _ ->
                store.homeUrl = BrowserStore.DEFAULT_HOME
                toast("已恢复默认主页")
            }
            .setPositiveButton("保存") { _, _ ->
                val raw = input.text.toString().trim()
                val normalized = if (raw.isBlank()) BrowserStore.DEFAULT_HOME else normalizeInput(raw)
                if (normalized == null || !normalized.startsWith("http", true)) {
                    toast("主页地址格式不正确")
                } else {
                    store.homeUrl = normalized
                    toast("主页地址已保存")
                }
            }
            .show()
    }

    private fun showSearchEngineDialog() {
        val names = arrayOf("Google", "Bing", "百度", "DuckDuckGo")
        val prefixes = arrayOf(
            "https://www.google.com/search?q=",
            "https://www.bing.com/search?q=",
            "https://www.baidu.com/s?wd=",
            "https://duckduckgo.com/?q="
        )
        val checked = names.indexOf(store.searchName).coerceAtLeast(0)
        val dialog = AlertDialog.Builder(this)
            .setTitle("搜索引擎")
            .setSingleChoiceItems(names, checked) { d, which ->
                store.searchName = names[which]
                store.searchPrefix = prefixes[which]
                toast("搜索引擎已切换为 ${names[which]}")
                d.dismiss()
            }
            .setNegativeButton("取消", null)
            .create()
        dialog.show()
    }

    private fun showUserAgentDialog() {
        val input = EditText(this).apply {
            setText(store.userAgentOverride.ifBlank { if (store.desktopMode) desktopUa else "" })
            hint = "留空使用默认移动版 UA"
            textSize = 13f
            setTextColor(iconColor)
            setHintTextColor(0xFF9CA3AF.toInt())
            setPadding(dp(8), dp(8), dp(8), dp(8))
            minLines = 2
            maxLines = 5
        }
        val wrap = FrameLayout(this).apply {
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(input, FrameLayout.LayoutParams(-1, -2))
        }
        AlertDialog.Builder(this)
            .setTitle("浏览器标识（自定义 UA）")
            .setMessage("可填写自定义 User-Agent；恢复默认将关闭电脑模式。")
            .setView(wrap)
            .setNegativeButton("取消", null)
            .setNeutralButton("恢复默认") { _, _ ->
                store.clearUserAgentOverride()
                store.desktopMode = false
                applyUserAgentSettings()
                reloadAllTabs()
                toast("已恢复默认浏览器标识")
            }
            .setPositiveButton("应用") { _, _ ->
                val value = input.text.toString().trim()
                if (value.isBlank()) {
                    store.clearUserAgentOverride()
                    store.desktopMode = false
                    toast("已恢复默认浏览器标识")
                } else {
                    store.userAgentOverride = value
                    store.desktopMode = false
                    toast("已应用自定义浏览器标识")
                }
                applyUserAgentSettings()
                reloadAllTabs()
            }
            .show()
    }

    private fun startDownload(response: WebResponse) {
        val url = response.uri
        val disposition = response.headers.entries.firstOrNull { it.key.equals("content-disposition", true) }?.value.orEmpty()
        val headerMime = response.headers.entries.firstOrNull { it.key.equals("content-type", true) }?.value
            ?.substringBefore(';')?.trim().orEmpty()
        val mime = headerMime.ifBlank { mimeFromUrl(url) }
        val title = filenameFromDisposition(disposition) ?: filenameFromUrl(url)
        val dir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: File(filesDir, "downloads")
        dir.mkdirs()
        val file = uniqueFile(dir, sanitizeFilename(title))
        val id = ++downloadSequence
        val pending = DownloadEntry(id, title, url, file.absolutePath, mime, 0L, System.currentTimeMillis(), "下载中")
        store.addDownload(pending)
        store.addNetworkLog("GET", url, "下载中", title)
        toast("开始下载：$title")
        val body = response.body
        if (body == null) {
            store.updateDownload(pending.copy(status = "失败"))
            toast("下载失败：无法读取文件流")
            return
        }
        Thread {
            try {
                response.setReadTimeoutMillis(120000L)
                body.use { input ->
                    FileOutputStream(file).use { output -> input.copyTo(output) }
                }
                val done = pending.copy(path = file.absolutePath, size = file.length(), status = "已完成")
                handler.post {
                    store.updateDownload(done)
                    store.addNetworkLog("GET", url, "下载完成", formatSize(file.length()))
                    toast("下载完成：$title")
                    if (overlayKind == "list") {
                        // Refresh an open list on the next user action; avoid interrupting reading.
                    }
                }
            } catch (e: Exception) {
                handler.post {
                    store.updateDownload(pending.copy(status = "失败"))
                    store.addNetworkLog("GET", url, "下载失败", e.message.orEmpty().take(120))
                    toast("下载失败：${e.message ?: "未知错误"}")
                }
            }
        }.start()
    }

    private fun filenameFromDisposition(disposition: String): String? {
        if (disposition.isBlank()) return null
        val star = Regex("(?i)filename\\*\\s*=\\s*(?:UTF-8)''([^;]+)").find(disposition)?.groupValues?.getOrNull(1)
        if (!star.isNullOrBlank()) return Uri.decode(star.trim().trim('"'))
        val plain = Regex("(?i)filename\\s*=\\s*\"?([^\";]+)\"?").find(disposition)?.groupValues?.getOrNull(1)
        return plain?.let { Uri.decode(it.trim()) }
    }

    private fun filenameFromUrl(url: String): String {
        val path = try { Uri.parse(url).path } catch (_: Exception) { null }
        val raw = path?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "download_${System.currentTimeMillis()}.bin"
        return Uri.decode(raw)
    }

    private fun sanitizeFilename(name: String): String {
        val cleaned = name.replace(Regex("[\\\\/:*?\"<>|\\r\\n]"), "_").trim().trim('.')
        return cleaned.ifBlank { "download_${System.currentTimeMillis()}.bin" }
    }

    private fun uniqueFile(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var index = 1
        while (candidate.exists()) {
            candidate = File(dir, "$base($index)$ext")
            index++
        }
        return candidate
    }

    private fun mimeFromUrl(url: String): String {
        val lower = url.substringBefore('?').substringBefore('#').lowercase(Locale.US)
        return when {
            lower.endsWith(".pdf") -> "application/pdf"
            lower.endsWith(".zip") -> "application/zip"
            lower.endsWith(".apk") -> "application/vnd.android.package-archive"
            lower.endsWith(".png") -> "image/png"
            lower.endsWith(".jpg") || lower.endsWith(".jpeg") -> "image/jpeg"
            lower.endsWith(".gif") -> "image/gif"
            lower.endsWith(".mp4") -> "video/mp4"
            lower.endsWith(".webm") -> "video/webm"
            lower.endsWith(".mp3") -> "audio/mpeg"
            lower.endsWith(".m4a") -> "audio/mp4"
            lower.endsWith(".m3u8") -> "application/vnd.apple.mpegurl"
            lower.endsWith(".txt") -> "text/plain"
            else -> "application/octet-stream"
        }
    }

    private fun openLocalFile(file: File, mime: String) {
        if (!file.exists()) {
            toast("文件不存在或已被移除")
            return
        }
        try {
            val uri = FileProvider.getUriForFile(this, "$packageName.files", file)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime.ifBlank { "application/octet-stream" })
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
        } catch (_: Exception) {
            toast("没有可以打开此文件的应用")
        }
    }

    private fun formatTime(time: Long): String {
        if (time <= 0L) return ""
        return SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(time))
    }

    private fun formatSize(bytes: Long): String {
        if (bytes <= 0L) return ""
        if (bytes < 1024L) return "${bytes} B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
        return String.format(Locale.US, "%.2f GB", mb / 1024.0)
    }

    private fun copyText(text: String) {
        try {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("GL-web", text))
            toast("已复制")
        } catch (_: Exception) {
            toast("复制失败")
        }
    }

    private fun resourceTitle(url: String): String {
        val pathName = try { Uri.parse(url).lastPathSegment } catch (_: Exception) { null }
        if (!pathName.isNullOrBlank()) return Uri.decode(pathName)
        return try { Uri.parse(url).host ?: url } catch (_: Exception) { url }
    }

    private fun classifyResource(url: String): String = when {
        mediaRegex.containsMatchIn(url) -> "media"
        fileRegex.containsMatchIn(url) -> "file"
        else -> "media"
    }

    private fun looksLikeResource(url: String): Boolean = mediaRegex.containsMatchIn(url) || fileRegex.containsMatchIn(url)

    private fun addSniffed(url: String, kind: String, requestType: String) {
        if (!url.startsWith("http", true)) return
        if (sniffedResources.containsKey(url)) return
        if (sniffedResources.size >= 200) {
            sniffedResources.remove(sniffedResources.keys.firstOrNull() ?: return)
        }
        val safeKind = if (kind == "file") "file" else "media"
        sniffedResources[url] = SniffedResource(url, safeKind, requestType, System.currentTimeMillis())
        store.addNetworkLog(if (safeKind == "media") "MEDIA" else "FILE", url, "已嗅探", requestType)
    }

    private fun installSnifferExtension() {
        try {
            val controller = GeckoBrowserCore.runtime(this).webExtensionController
            controller.ensureBuiltIn("resource://android/assets/gl_sniffer/", "gl-sniffer@cobods.tech").accept({ extension ->
                if (extension == null) return@accept
                handler.post {
                    snifferExtension = extension
                    try { controller.setAllowedInPrivateBrowsing(extension, true) } catch (_: Exception) {}
                    extension.setMessageDelegate(object : WebExtension.MessageDelegate {
                        override fun onMessage(nativeApp: String, message: Any, sender: WebExtension.MessageSender): GeckoResult<Any>? {
                            handleSnifferMessage(message)
                            return null
                        }

                        override fun onConnect(port: WebExtension.Port) {}
                    }, "browser")
                }
            }, { error ->
                handler.post {
                    store.addNetworkLog("EXT", "资源嗅探", "初始化失败", error?.message.orEmpty().take(120))
                }
            })
        } catch (e: Exception) {
            store.addNetworkLog("EXT", "资源嗅探", "初始化失败", e.message.orEmpty().take(120))
        }
    }

    private fun handleSnifferMessage(message: Any) {
        val json = try {
            when (message) {
                is JSONObject -> message
                is String -> JSONObject(message)
                is Map<*, *> -> JSONObject(message)
                else -> null
            }
        } catch (_: Exception) {
            null
        } ?: return
        if (json.optString("type") != "resource") return
        val url = json.optString("url")
        if (url.isBlank()) return
        val kind = json.optString("kind").ifBlank { classifyResource(url) }
        val requestType = json.optString("requestType").ifBlank { "resource" }
        handler.post {
            addSniffed(url, kind, requestType)
            if (overlayKind == "list" && overlaySheet != null) {
                // The list refreshes on next open; incoming resources are still recorded immediately.
            }
        }
    }

    private fun confirmClearData() {
        AlertDialog.Builder(this)
            .setTitle("清除数据")
            .setMessage("将清除缓存、Cookie、网站数据与浏览历史；书签、下载文件和设置会保留。")
            .setNegativeButton("取消", null)
            .setPositiveButton("清除") { _, _ -> clearBrowserData() }
            .show()
    }

    private fun clearBrowserData() {
        closeAllTabSessions()
        detachBrowser()
        store.clearHistory()
        store.clearNetworkLogs()
        sniffedResources.clear()
        GeckoBrowserCore.resetAllData(this) { success ->
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                tabs.clear()
                tabs.add(BrowserTab())
                activeIndex = 0
                detachBrowser()
                homePanel.visibility = View.VISIBLE
                refreshTabChrome()
                installSnifferExtension()
                toast(if (success) "缓存、Cookie 与网站数据已清除" else "清理未完全成功，请重试")
            }
        }
    }

    private fun launchScanner() {
        AlertDialog.Builder(this)
            .setTitle("二维码识别")
            .setItems(arrayOf("打开相机扫码", "从本地图片识别")) { _, which ->
                if (which == 0) launchCameraScanner() else launchImagePicker()
            }
            .show()
    }

    private fun launchCameraScanner() {
        try {
            IntentIntegrator(this).setDesiredBarcodeFormats(IntentIntegrator.QR_CODE)
                .setPrompt("扫描二维码").setBeepEnabled(false).setOrientationLocked(true).initiateScan()
        } catch (_: Exception) {
            toast("扫码启动失败")
        }
    }

    private fun launchImagePicker() {
        try {
            val pick = Intent(Intent.ACTION_GET_CONTENT).apply {
                type = "image/*"
                addCategory(Intent.CATEGORY_OPENABLE)
            }
            startActivityForResult(Intent.createChooser(pick, "选择包含二维码的图片"), imagePickerRequest)
        } catch (_: Exception) {
            toast("无法打开本地图片")
        }
    }

    private fun decodeQrFromImage(uri: Uri) {
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            val maxSide = maxOf(bounds.outWidth, bounds.outHeight)
            val sample = if (maxSide > 2048) kotlin.math.ceil(maxSide / 2048.0).toInt().coerceAtLeast(1) else 1
            val bitmap = contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, BitmapFactory.Options().apply { inSampleSize = sample })
            } ?: throw IllegalStateException("无法读取图片")
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            val source = RGBLuminanceSource(bitmap.width, bitmap.height, pixels)
            val result = try {
                MultiFormatReader().decode(BinaryBitmap(HybridBinarizer(source))).text
            } finally {
                bitmap.recycle()
            }
            handleQrContents(result)
        } catch (_: Exception) {
            toast("图片中未识别到清晰的二维码")
        }
    }

    private fun handleQrContents(raw: String) {
        val contents = raw.trim()
        if (contents.isBlank()) return
        val isHttp = contents.startsWith("http://", true) || contents.startsWith("https://", true)
        val url = if (isHttp) BrowserCore.normalizeHttpUrl(contents) else null
        if (url != null) {
            addNewTab(url)
            toast("已在新标签打开扫码链接")
            return
        }
        AlertDialog.Builder(this)
            .setTitle("扫码结果")
            .setMessage(contents)
            .setNegativeButton("关闭", null)
            .setPositiveButton("复制") { _, _ -> copyText(contents) }
            .show()
    }

    @Deprecated("Deprecated in Android")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == imagePickerRequest) {
            if (resultCode == RESULT_OK && data?.data != null) decodeQrFromImage(data.data!!)
            return
        }
        val result = IntentIntegrator.parseActivityResult(requestCode, resultCode, data)
        if (result != null) {
            result.contents?.let { handleQrContents(it) }
        } else super.onActivityResult(requestCode, resultCode, data)
    }

    override fun onStart() {
        super.onStart()
        try { activeTab().session?.setActive(true) } catch (_: Exception) {}
    }

    override fun onStop() {
        if (!learningRecording && !replayRunning) {
            try { activeTab().session?.setActive(false) } catch (_: Exception) {}
        }
        super.onStop()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        clearLearnerCommands()
        BrowserTaskService.stop(this)
        closeAllTabSessions()
        faviconExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    @Deprecated("Deprecated in Android")
    override fun onBackPressed() {
        when {
            overlayKind.isNotEmpty() -> dismissOverlay()
            ::findBar.isInitialized && findBar.visibility == View.VISIBLE -> hideFindBar()
            chromeHidden -> exitContentFullscreen()
            activeTab().canGoBack -> try { activeTab().session?.goBack() } catch (_: Exception) {}
            activeTab().url.isNotBlank() -> showHome()
            else -> super.onBackPressed()
        }
    }

    companion object {
        private val mediaRegex = Regex("(?i)\\.(m3u8|mpd|mp4|m4v|webm|mkv|mov|avi|flv|m4a|mp3|aac|ogg|oga|wav|flac|opus)(?:[?#].*)?$")
        private val fileRegex = Regex("(?i)\\.(pdf|epub|zip|rar|7z|tar|gz|apk|exe|dmg|iso|torrent|docx?|xlsx?|pptx?|csv|txt)(?:[?#].*)?$")
    }
}
