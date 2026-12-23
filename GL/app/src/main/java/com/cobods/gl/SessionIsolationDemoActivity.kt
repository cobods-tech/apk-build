package com.cobods.gl

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView
import java.util.UUID

/**
 * Temporary verification harness for GeckoView context isolation.
 * It deliberately keeps only one demo GeckoSession open at a time.
 */
class SessionIsolationDemoActivity : Activity() {
    private lateinit var geckoView: GeckoView
    private lateinit var status: TextView
    private lateinit var prefs: android.content.SharedPreferences
    private lateinit var server: SessionIsolationTestServer
    private var activeSession: GeckoSession? = null
    private var activeKey = "account_a"
    private var activeContextId = ""
    private var testUrl = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("gl_session_isolation_demo", MODE_PRIVATE)
        server = SessionIsolationTestServer(assets)
        testUrl = server.start()
        ensureContext("account_a")
        ensureContext("account_b")

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
            setPadding(12, 12, 12, 8)
        }
        val heading = TextView(this).apply {
            text = "GeckoView 双账户隔离 Demo"
            textSize = 19f
            setTextColor(Color.BLACK)
            setPadding(4, 4, 4, 8)
        }
        root.addView(heading)
        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row1.addView(makeButton("账户 A") { switchAccount("account_a") }, weightParams())
        row1.addView(makeButton("账户 B") { switchAccount("account_b") }, weightParams())
        row1.addView(makeButton("重建 Session") { recreateSession() }, weightParams())
        root.addView(row1)
        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row2.addView(makeButton("删除当前数据") { deleteCurrentContext() }, weightParams())
        row2.addView(makeButton("验证上次删除") { verifyLastDeletion() }, weightParams())
        root.addView(row2)
        status = TextView(this).apply {
            textSize = 12f
            setTextColor(Color.DKGRAY)
            setPadding(4, 6, 4, 8)
            text = "测试页会检查 Cookie、LocalStorage、IndexedDB、Service Worker。"
        }
        root.addView(status)
        geckoView = GeckoView(this)
        root.addView(geckoView, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)

        switchAccount("account_a")
        if (prefs.getString("last_deleted_context", null) != null) {
            status.text = "发现上次删除记录。请先重启 App，再点“验证上次删除”检查旧 context 是否仍有数据。"
        }
    }

    private fun weightParams() = LinearLayout.LayoutParams(0, dp(44), 1f).apply {
        marginEnd = dp(4)
        bottomMargin = dp(4)
    }

    private fun makeButton(label: String, action: () -> Unit): Button =
        Button(this).apply { text = label; setOnClickListener { action() } }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun ensureContext(key: String): String {
        val existing = prefs.getString(key, null)
        if (!existing.isNullOrBlank()) return existing
        val created = UUID.randomUUID().toString()
        prefs.edit().putString(key, created).apply()
        return created
    }

    private fun switchAccount(key: String) {
        activeKey = key
        activeContextId = ensureContext(key)
        openContext(activeContextId, "当前账户：${key.uppercase()}（独立 context）")
    }

    private fun openContext(contextId: String, message: String) {
        closeActiveSession()
        val settings = GeckoSessionSettings.Builder()
            .contextId(contextId)
            .usePrivateMode(false)
            .build()
        val session = GeckoSession(settings)
        session.open(GeckoBrowserCore.runtime(applicationContext))
        activeSession = session
        geckoView.setSession(session)
        status.text = "$message\ncontextId：${contextId.take(8)}…\n请在网页中写入测试数据，再切换另一个账户检查是否隔离。"
        session.loadUri(testUrl)
    }

    private fun recreateSession() {
        if (activeContextId.isBlank()) return
        openContext(activeContextId, "已关闭并重建当前 Session；contextId 保持不变。")
    }

    private fun deleteCurrentContext() {
        val oldId = activeContextId
        if (oldId.isBlank()) return
        closeActiveSession()
        // GeckoView 146 API is void: this call has no completion callback.
        GeckoBrowserCore.runtime(applicationContext)
            .storageController.clearDataForSessionContext(oldId)
        prefs.edit()
            .putString("last_deleted_context", oldId)
            .putString(activeKey, UUID.randomUUID().toString())
            .apply()
        activeContextId = ensureContext(activeKey)
        openContext(activeContextId, "已发出旧 context 清理请求，并为当前账户分配了全新 UUID。")
        status.append("\n注意：清理 API 没有完成回调；请重启 App 后再验证旧 context。")
    }

    private fun verifyLastDeletion() {
        val oldId = prefs.getString("last_deleted_context", null)
        if (oldId.isNullOrBlank()) {
            status.text = "没有待验证的删除记录。"
            return
        }
        // Diagnostic-only: this does not assign the retired ID to a new account.
        openContext(oldId, "删除验证模式（只读检查旧 context，不作为新账户使用）。")
        status.append("\n如果页面仍读到旧数据，说明清理尚未完成或该类存储未被清理。")
    }

    private fun closeActiveSession() {
        val old = activeSession
        activeSession = null
        try { geckoView.releaseSession() } catch (_: Exception) { }
        try { old?.close() } catch (_: Exception) { }
    }

    override fun onDestroy() {
        closeActiveSession()
        try { server.close() } catch (_: Exception) { }
        super.onDestroy()
    }
}
