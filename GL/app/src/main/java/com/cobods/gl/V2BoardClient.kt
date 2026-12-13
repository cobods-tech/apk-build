package com.cobods.gl

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Native V2Board v1.7.5 API client.
 *
 * Important:
 * - Never uses subscription URLs or subscription-link parsing.
 * - Login is email/password -> data.auth_data.
 * - Subsequent API calls send the raw auth_data in Authorization (no Bearer prefix).
 * - Caller is responsible for storing credentials/auth_data with Android Keystore encryption.
 * - Run on a background thread (e.g. WorkManager); methods are synchronous by design.
 */
class V2BoardClient(
    baseUrl: String,
    private val email: String,
    private val password: String,
    private val onAuthData: (String) -> Unit = {}
) {
    companion object {
        // Default Rancho API origin. Prefer per-account configuration in production UI.
        const val DEFAULT_BASE_URL = "https://rancho.mcwy.net"
        // GL uses the confirmed Rancho website/API origin; never silently switch to another host.
        fun normalizeApiBase(value: String?): String = DEFAULT_BASE_URL
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 20_000
        private const val MAX_RESPONSE_CHARS = 2_000_000
    }

    private val baseUrl = baseUrl.trim().trimEnd('/')
    @Volatile private var authData: String = ""
    @Volatile private var lastDiagnostic: JSONObject = JSONObject()

    fun getLastDiagnostic(): JSONObject = JSONObject(lastDiagnostic.toString())

    init {
        require(this.baseUrl.startsWith("https://")) { "接口地址必须使用 HTTPS" }
        require(email.isNotBlank()) { "请填写机场登录邮箱" }
        require(password.isNotBlank()) { "请填写机场登录密码" }
    }

    @Synchronized
    fun login(): String {
        val payload = JSONObject().put("email", email).put("password", password)
        val result = requestRaw("/api/v1/passport/auth/login", "POST", null, payload)
        val root = parseJson(result.first)
        ensureBusinessSuccess(root, "登录失败")
        val token = root.optJSONObject("data")?.optString("auth_data").orEmpty()
        if (token.isBlank() || token == "null") {
            throw V2BoardException("登录失败：接口未返回 data.auth_data")
        }
        authData = token
        onAuthData(token)
        return token
    }

    fun getSubscribe(): JSONObject = authenticatedGet("/api/v1/user/getSubscribe")
    private fun extractRows(root: JSONObject, label: String): JSONArray {
        val data = root.opt("data")
        if (data is JSONArray) return data
        if (data is JSONObject) {
            for (key in listOf("data", "list", "records", "orders", "items")) {
                val rows = data.optJSONArray(key)
                if (rows != null) return rows
            }
        }
        for (key in listOf("data", "list", "records", "orders", "items")) {
            val rows = root.optJSONArray(key)
            if (rows != null) return rows
        }
        throw V2BoardException("${label}接口返回格式错误：未找到记录数组")
    }

    fun getTrafficLog(): JSONArray = extractRows(authenticatedGet("/api/v1/user/stat/getTrafficLog"), "每日流量")
    fun getOrders(): JSONArray = extractRows(authenticatedGet("/api/v1/user/order/fetch"), "账单")

    fun getSubscribeCredentials(): JSONArray {
        val data = authenticatedGet("/api/v1/user/getSubscribeCredentials").optJSONObject("data")
            ?: throw V2BoardException("订阅凭证接口缺少 data")
        return data.optJSONArray("credentials")
            ?: throw V2BoardException("订阅凭证接口缺少 credentials 数组")
    }

    data class SubscribeCredentialResult(
        val subscribeUrl: String,
        val serverMarkedUsed: Boolean,
        val expiresAtMillis: Long,
        val credentialId: String,
        val credentialStatus: String
    )

    private fun statusOf(row: JSONObject): String = row.optString("status").trim().lowercase(Locale.US)

    private fun isCredentialUsed(row: JSONObject): Boolean {
        val status = statusOf(row)
        return status in setOf("used", "consumed", "one_time_used") ||
            row.optBoolean("is_used", false) || row.optLong("used_at", 0L) > 0L
    }

    private fun credentialExpiryMillis(row: JSONObject): Long {
        val raw = when {
            row.has("expires_at") -> row.optLong("expires_at", 0L)
            row.has("expire_at") -> row.optLong("expire_at", 0L)
            row.has("expired_at") -> row.optLong("expired_at", 0L)
            else -> 0L
        }
        return if (raw <= 0L) 0L else if (raw > 10_000_000_000L) raw else raw * 1000L
    }

    private fun isCredentialExpired(row: JSONObject, now: Long = System.currentTimeMillis()): Boolean {
        val status = statusOf(row)
        if (status in setOf("expired", "revoked", "disabled", "invalid", "cancelled", "canceled")) return true
        val expiry = credentialExpiryMillis(row)
        return expiry > 0L && expiry <= now
    }

    private fun isCredentialActive(row: JSONObject): Boolean {
        val status = statusOf(row)
        return status in setOf("active", "enabled", "activated", "valid", "used", "consumed", "one_time_used") ||
            row.optBoolean("is_active", false) || row.optBoolean("enabled", false) ||
            row.optBoolean("activated", false) || row.optLong("activated_at", 0L) > 0L ||
            isCredentialUsed(row)
    }

    private fun credentialSortTime(row: JSONObject): Long {
        for (key in listOf("activated_at", "created_at", "issued_at", "updated_at")) {
            val value = row.optLong(key, 0L)
            if (value > 0L) return if (value > 10_000_000_000L) value else value * 1000L
        }
        return 0L
    }

    private fun chooseCredential(rows: JSONArray): JSONObject? {
        val candidates = ArrayList<JSONObject>()
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            if (row.optString("credential_id").isBlank() || isCredentialExpired(row)) continue
            candidates.add(row)
        }
        // Prefer a currently active credential; otherwise choose the newest usable
        // unactivated credential. Never blindly assume element zero is the right one.
        return candidates.filter { isCredentialActive(it) }.maxByOrNull { credentialSortTime(it) }
            ?: candidates.filter { !isCredentialUsed(it) }.maxByOrNull { credentialSortTime(it) }
    }

    private fun credentialResult(credential: JSONObject, requireActive: Boolean = false): SubscribeCredentialResult {
        val url = credential.optString("subscribe_url").takeIf { it.startsWith("https://") }
            ?: throw V2BoardException("凭证状态已读取，但服务器没有返回有效的 HTTPS 订阅链接")
        val id = credential.optString("credential_id")
        if (id.isBlank()) throw V2BoardException("服务器返回的订阅凭证缺少 credential_id")
        val active = isCredentialActive(credential)
        if (requireActive && !active) {
            throw V2BoardException("服务器尚未确认凭证启用（当前状态：" + statusOf(credential).ifBlank { "未提供" } + "）")
        }
        return SubscribeCredentialResult(
            url, isCredentialUsed(credential), credentialExpiryMillis(credential), id, statusOf(credential)
        )
    }

    private fun isAlreadyActivatedError(message: String?): Boolean {
        val value = message.orEmpty().lowercase(Locale.ROOT)
        return (value.contains("已启用") && (value.contains("不能重复") || value.contains("重复启用") || value.contains("已经"))) ||
            value.contains("already enabled") || value.contains("already activated") ||
            value.contains("already active")
    }

    @Synchronized
    fun activateSubscribeCredential(): SubscribeCredentialResult {
        var credentials = getSubscribeCredentials()
        var selected = chooseCredential(credentials)

        // Issue only when the server has no usable credential at all.
        if (selected == null) {
            authenticatedPost("/api/v1/user/issueSubscribeCredential", JSONObject())
            credentials = getSubscribeCredentials()
            selected = chooseCredential(credentials)
                ?: throw V2BoardException("凭证签发请求已完成，但服务器没有返回可用凭证")
        }

        val id = selected.optString("credential_id")
        if (!isCredentialActive(selected)) {
            try {
                authenticatedPost(
                    "/api/v1/user/activateSubscribeCredential",
                    JSONObject().put("credential_id", id)
                )
            } catch (error: Exception) {
                // An "already active" response is not success by itself. The fresh
                // server read below remains the only authority.
                if (!isAlreadyActivatedError(error.message)) throw error
            }
        }

        // Re-read and match the exact credential ID. Do not fall back to another
        // row, since that could copy a URL whose activation was never verified.
        val latest = getSubscribeCredentials()
        var verified: JSONObject? = null
        for (index in 0 until latest.length()) {
            val row = latest.optJSONObject(index) ?: continue
            if (row.optString("credential_id") == id) {
                verified = row
                break
            }
        }
        val authoritative = verified
            ?: throw V2BoardException("服务器最新凭证列表中找不到本次凭证，已阻止复制")
        return credentialResult(authoritative, requireActive = true)
    }

    private fun authenticatedPost(path: String, body: JSONObject): JSONObject {
        if (authData.isBlank()) login()
        var response = requestRaw(path, "POST", authData, body)
        if (response.second == HttpURLConnection.HTTP_UNAUTHORIZED ||
            response.second == HttpURLConnection.HTTP_FORBIDDEN) {
            synchronized(this) { login() }
            response = requestRaw(path, "POST", authData, body)
        }
        if (response.second !in 200..299) {
            throw V2BoardException("接口请求失败（HTTP " + response.second + "）：" + safeError(response.first))
        }
        val root = parseJson(response.first)
        ensureBusinessSuccess(root, "接口请求失败")
        return root
    }

    private fun authenticatedGet(path: String): JSONObject {
        if (authData.isBlank()) login()
        var response = requestRaw(path, "GET", authData, null)
        if (response.second == HttpURLConnection.HTTP_UNAUTHORIZED ||
            response.second == HttpURLConnection.HTTP_FORBIDDEN) {
            synchronized(this) { login() }
            response = requestRaw(path, "GET", authData, null)
        }
        if (response.second !in 200..299) {
            throw V2BoardException("接口请求失败（HTTP ${response.second}）：${safeError(response.first)}")
        }
        val root = parseJson(response.first)
        ensureBusinessSuccess(root, "接口请求失败")
        return root
    }

    private fun requestRaw(path: String, method: String, token: String?, body: JSONObject?): Pair<String, Int> {
        var connection: HttpURLConnection? = null
        try {
            connection = (URL(baseUrl + path).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                useCaches = false
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                token?.takeIf { it.isNotBlank() }?.let { setRequestProperty("Authorization", it) }
                if (body != null) {
                    doOutput = true
                    outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                }
            }
            val code = connection.responseCode
            val contentType = connection.contentType.orEmpty()
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.use { input ->
                BufferedReader(InputStreamReader(input, Charsets.UTF_8)).use { reader ->
                    val out = StringBuilder()
                    val buffer = CharArray(8192)
                    var count: Int
                    while (reader.read(buffer).also { count = it } >= 0) {
                        if (out.length + count > MAX_RESPONSE_CHARS) throw V2BoardException("接口返回内容过大")
                        out.append(buffer, 0, count)
                    }
                    out.toString()
                }
            }.orEmpty()
            lastDiagnostic = JSONObject()
                .put("httpStatus", code)
                .put("endpoint", path)
                .put("method", method)
                .put("contentType", contentType.ifBlank { "未提供" })
                .put("responseType", when {
                    text.isBlank() -> "EMPTY"
                    contentType.contains("json", true) -> "JSON"
                    contentType.contains("html", true) || text.trimStart().startsWith("<!doctype html", true) || text.trimStart().startsWith("<html", true) -> "HTML"
                    else -> "TEXT"
                })
                .put("responsePreview", redactResponse(text).take(1200))
                .put("checkedAt", System.currentTimeMillis())
            return text to code
        } catch (e: java.net.SocketTimeoutException) {
            throw V2BoardException("网络请求超时，请检查网络或机场服务器状态", e)
        } catch (e: java.net.UnknownHostException) {
            throw V2BoardException("无法连接机场 API 域名，请检查 BASE_URL 和网络", e)
        } catch (e: V2BoardException) {
            throw e
        } catch (e: Exception) {
            throw V2BoardException("网络请求异常：${e.message ?: "未知错误"}", e)
        } finally {
            connection?.disconnect()
        }
    }

    private fun parseJson(text: String): JSONObject = try {
        JSONObject(text)
    } catch (e: Exception) {
        throw V2BoardException("服务器返回的不是有效 JSON", e)
    }

    private fun ensureBusinessSuccess(root: JSONObject, fallback: String) {
        // V2Board deployments vary in whether they include a success/code field.
        // An explicit non-zero code or success=false is treated as a business error.
        if (root.has("success") && !root.optBoolean("success", true)) {
            throw V2BoardException(root.optString("message").ifBlank { fallback })
        }
        if (root.has("code") && root.optInt("code", 0) != 0 && root.optInt("code", 0) != 200) {
            throw V2BoardException(root.optString("message").ifBlank { fallback })
        }
        if (root.opt("data") == null || root.isNull("data")) {
            throw V2BoardException(root.optString("message").ifBlank { "${fallback}：缺少 data 字段" })
        }
    }

    private fun redactResponse(body: String): String {
        var safe = body
        val keys = listOf("auth_data", "authorization", "password", "subscribe_url", "token", "access_token", "refresh_token", "cookie")
        for (key in keys) {
            val pattern = Regex("(?i)([\\\"']?" + Regex.escape(key) + "[\\\"']?\\s*[:=]\\s*[\\\"'])(.*?)([\\\"'])")
            safe = pattern.replace(safe) { m -> m.groupValues[1] + "[已隐藏]" + m.groupValues[3] }
        }
        return safe
    }

    private fun safeError(body: String): String = try {
        JSONObject(body).optString("message").ifBlank { "服务器未提供错误详情" }
    } catch (_: Exception) { "服务器未提供错误详情" }

    data class SubscribeSummary(
        val totalBytes: Long,
        val usedBytes: Long,
        val uploadBytes: Long,
        val downloadBytes: Long,
        val remainingBytes: Long,
        val totalGb: String,
        val usedGb: String,
        val remainingGb: String,
        val usedPercent: String,
        val expiresText: String
    )

    fun parseSubscribe(root: JSONObject): SubscribeSummary {
        val data = root.optJSONObject("data") ?: throw V2BoardException("套餐信息缺少 data")
        val total = data.optLong("transfer_enable", -1L)
        val upload = data.optLong("u", -1L)
        val download = data.optLong("d", -1L)
        if (total < 0 || upload < 0 || download < 0) {
            throw V2BoardException("套餐信息缺少 transfer_enable、u 或 d 字段")
        }
        val used = upload + download
        val remaining = (total - used).coerceAtLeast(0L)
        val expires = if (data.isNull("expired_at") || !data.has("expired_at")) {
            "长期有效"
        } else {
            val seconds = data.optLong("expired_at", 0L)
            if (seconds <= 0L) "长期有效" else formatBeijing(seconds)
        }
        val totalGb = total / 1_073_741_824.0
        val usedGb = used / 1_073_741_824.0
        val remainingGb = remaining / 1_073_741_824.0
        val percent = if (total == 0L) 0.0 else used.toDouble() / total.toDouble() * 100.0
        return SubscribeSummary(total, used, upload, download, remaining,
            String.format(Locale.US, "%.2f", totalGb),
            String.format(Locale.US, "%.2f", usedGb),
            String.format(Locale.US, "%.2f", remainingGb),
            String.format(Locale.US, "%.2f%%", percent),
            expires)
    }

    data class DailyTraffic(val date: String, val uploadBytes: Long, val downloadBytes: Long,
                            val chargedBytes: Long, val rate1UploadBytes: Long, val rate1DownloadBytes: Long,
                            val rate2UploadBytes: Long, val rate2DownloadBytes: Long,
                            val rate3UploadBytes: Long, val rate3DownloadBytes: Long,
                            val displayUsage: String, val unit: String)

    fun parseDailyTraffic(rows: JSONArray): List<DailyTraffic> {
        // Rancho's displayed/billed traffic is (u + d) * server_rate.
        // Keep raw upload/download for the chart, and aggregate billed bytes separately.
        val grouped = LinkedHashMap<String, LongArray>()
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            val rawTimestamp = row.optLong("record_at", 0L)
            val timestamp = if (rawTimestamp > 10_000_000_000L) rawTimestamp / 1000L else rawTimestamp
            val date = formatDate(timestamp)
            if (date == "未知日期") continue
            val upload = row.optLong("u", 0L).coerceAtLeast(0L)
            val download = row.optLong("d", 0L).coerceAtLeast(0L)
            val rate = row.optDouble("server_rate", 1.0).takeIf { it.isFinite() && it >= 0.0 } ?: 1.0
            val totals = grouped.getOrPut(date) { LongArray(9) }
            totals[0] += upload
            totals[1] += download
            totals[2] += ((upload.toDouble() + download.toDouble()) * rate).toLong()
            val rateIndex = when (rate.toInt()) { 1 -> 3; 2 -> 5; 3 -> 7; else -> -1 }
            if (rateIndex >= 0) {
                totals[rateIndex] += upload
                totals[rateIndex + 1] += download
            }
        }
        return grouped.entries.sortedBy { it.key }.map { entry ->
            val totals = entry.value
            val total = totals[2]
            val gb = total / 1_073_741_824.0
            val mb = total / 1_048_576.0
            DailyTraffic(entry.key, totals[0], totals[1], total,
                totals[3], totals[4], totals[5], totals[6], totals[7], totals[8],
                if (gb >= 1.0) String.format(Locale.US, "%.2f", gb) else String.format(Locale.US, "%.2f", mb),
                if (gb >= 1.0) "GB" else "MB")
        }
    }

    data class PaidOrder(val amountYuan: String, val paidAt: String, val raw: JSONObject)

    data class OrderSummary(val totalYuan: String, val paidCount: Int, val orders: List<PaidOrder>)

    fun parsePaidOrders(rows: JSONArray): OrderSummary {
        var totalFen = 0L
        val paid = ArrayList<PaidOrder>()
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            if (row.optInt("status", -1) != 3) continue
            val fen = row.optLong("total_amount", 0L).coerceAtLeast(0L)
            totalFen += fen
            val timestamp = if (!row.isNull("paid_at") && row.optLong("paid_at", 0L) > 0L)
                row.optLong("paid_at") else row.optLong("created_at", 0L)
            paid.add(PaidOrder(String.format(Locale.US, "%.2f", fen / 100.0),
                formatBeijing(timestamp), JSONObject(row.toString())))
        }
        return OrderSummary(String.format(Locale.US, "%.2f", totalFen / 100.0), paid.size, paid)
    }

    private fun formatDate(seconds: Long): String {
        if (seconds <= 0L) return "未知日期"
        val formatter = SimpleDateFormat("yyyy-MM-dd", Locale.SIMPLIFIED_CHINESE)
        formatter.timeZone = TimeZone.getTimeZone("Asia/Shanghai")
        return formatter.format(Date(seconds * 1000L))
    }

    private fun formatBeijing(seconds: Long): String {
        val formatter = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.SIMPLIFIED_CHINESE)
        formatter.timeZone = TimeZone.getTimeZone("Asia/Shanghai")
        return formatter.format(Date(seconds * 1000L))
    }
}

class V2BoardException(message: String, cause: Throwable? = null) : Exception(message, cause)
