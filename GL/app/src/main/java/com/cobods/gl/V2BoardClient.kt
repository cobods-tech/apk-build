package com.cobods.gl

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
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
        const val DEFAULT_BASE_URL = "https://rancho.mcwy.net"
        // Preserve a valid HTTPS API origin from account data; reject credentials and URL decorations.
        fun normalizeApiBase(value: String?): String {
            val candidate = value?.trim().orEmpty().ifBlank { DEFAULT_BASE_URL }
            return try {
                val uri = URI(candidate)
                require(uri.scheme.equals("https", true) && !uri.host.isNullOrBlank())
                require(uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null)
                URI("https", null, uri.host, uri.port, uri.path?.trimEnd('/').orEmpty(), null, null)
                    .toASCIIString().trimEnd('/')
            } catch (_: Exception) { DEFAULT_BASE_URL }
        }
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 20_000
        private const val MAX_RESPONSE_CHARS = 2_000_000
    }

    private val baseUrl = baseUrl.trim().trimEnd('/')
    @Volatile private var authData: String = ""
    private val requestDiagnostic = object : ThreadLocal<JSONObject>() {
        override fun initialValue(): JSONObject = JSONObject()
    }

    fun getLastDiagnostic(): JSONObject = JSONObject(requestDiagnostic.get().toString())

    private fun markDiagnosticFailure(stage: String, error: Throwable) {
        val current = requestDiagnostic.get()
        current.put("result", "failed")
            .put("failureStage", stage)
            .put("exceptionClass", error.javaClass.simpleName)
            .put("errorMessage", (error.message ?: "未知错误").take(240))
            .put("finishedAt", System.currentTimeMillis())
        if (!current.has("elapsedMs")) {
            val started = current.optLong("startedAt", System.currentTimeMillis())
            current.put("elapsedMs", (System.currentTimeMillis() - started).coerceAtLeast(0L))
        }
    }

    init {
        require(this.baseUrl.startsWith("https://")) { "接口地址必须使用 HTTPS" }
        require(email.isNotBlank()) { "请填写机场登录邮箱" }
        require(password.isNotBlank()) { "请填写机场登录密码" }
    }

    @Synchronized
    fun login(): String {
        val payload = JSONObject().put("email", email).put("password", password)
        val result = requestRaw("/api/v1/passport/auth/login", "POST", null, payload)
        return try {
            val root = parseJson(result.first)
            ensureBusinessSuccess(root, "登录失败")
            val token = root.optJSONObject("data")?.optString("auth_data").orEmpty()
            if (token.isBlank() || token == "null") {
                throw V2BoardException("登录失败：接口未返回 data.auth_data")
            }
            authData = token
            onAuthData(token)
            token
        } catch (error: Exception) {
            markDiagnosticFailure("login_response", error)
            throw error
        }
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

    data class SubscribeCredentialResult(val subscribeUrl: String, val serverMarkedUsed: Boolean, val expiresAtMillis: Long)

    private fun credentialResult(credential: JSONObject, requireActive: Boolean = false): SubscribeCredentialResult {
        val url = credential.optString("subscribe_url").takeIf { it.startsWith("https://") }
            ?: throw V2BoardException("订阅凭证已存在，但服务器没有返回有效的 HTTPS 订阅链接")
        val status = credential.optString("status").lowercase(Locale.US)
        val explicitlyUsed = status == "used" || status == "consumed" || status == "one_time_used" ||
            credential.optBoolean("is_used", false) || credential.optLong("used_at", 0L) > 0L
        val active = status in setOf("active", "enabled", "activated", "valid", "used", "consumed") ||
            credential.optBoolean("is_active", false) || credential.optBoolean("enabled", false) ||
            credential.optBoolean("activated", false) || credential.optLong("activated_at", 0L) > 0L
        if (requireActive && !active) throw V2BoardException("凭证尚未确认启用")
        val rawExpiry = credential.optLong("expires_at", 0L)
        val expiresAt = when {
            rawExpiry <= 0L -> 0L
            rawExpiry > 10_000_000_000L -> rawExpiry
            else -> rawExpiry * 1000L
        }
        if (expiresAt > 0L && expiresAt <= System.currentTimeMillis()) {
            throw V2BoardException("订阅凭证已过期，不能返回该订阅链接")
        }
        return SubscribeCredentialResult(url, explicitlyUsed, expiresAt)
    }

    private fun isAlreadyActivatedError(message: String?): Boolean {
        val value = message.orEmpty().lowercase(Locale.ROOT)
        return (value.contains("已启用") && (value.contains("不能重复") || value.contains("重复启用") || value.contains("已经"))) ||
            value.contains("already enabled") || value.contains("already activated") ||
            value.contains("already active")
    }

    @Synchronized
    fun activateSubscribeCredential(forceNew: Boolean = false): SubscribeCredentialResult {
        return try {
            activateSubscribeCredentialInternal(forceNew)
        } catch (error: Exception) {
            markDiagnosticFailure("credential_activation", error)
            throw error
        }
    }

    private fun activateSubscribeCredentialInternal(forceNew: Boolean): SubscribeCredentialResult {
        var credentials = getSubscribeCredentials()
        var first = credentials.optJSONObject(0)

        // Issue once when no credential exists, or when the locally tracked
        // 10-minute subscription window has expired. Always verify using a fresh
        // authoritative read; an issued URL alone is never proof of activation.
        if (first == null || forceNew) {
            authenticatedPost("/api/v1/user/issueSubscribeCredential", JSONObject())
            credentials = getSubscribeCredentials()
            first = if (forceNew) {
                credentials.optJSONObject(credentials.length() - 1)
            } else credentials.optJSONObject(0)
            first = first ?: throw V2BoardException("凭证签发请求已完成，但服务器仍未返回凭证")
        }

        val id = first.optString("credential_id")
        if (id.isBlank()) throw V2BoardException("订阅凭证缺少 credential_id")

        val currentStatus = first.optString("status").lowercase(Locale.US)
        val alreadyActive = currentStatus in setOf("active", "enabled", "activated", "valid", "used", "consumed") ||
            first.optBoolean("is_active", false) || first.optBoolean("enabled", false) ||
            first.optBoolean("activated", false) || first.optLong("activated_at", 0L) > 0L

        if (!alreadyActive) {
            try {
                authenticatedPost("/api/v1/user/activateSubscribeCredential",
                    JSONObject().put("credential_id", id))
            } catch (error: Exception) {
                if (!isAlreadyActivatedError(error.message)) throw error
                // Some servers return HTTP 500 for an already-enabled credential.
                // Do not trust that message; the fresh status check below decides.
            }
        }

        // Re-read after activation and require an explicit active/enabled state.
        // This prevents copying a valid-looking URL while the credential is idle.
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
            ?: throw V2BoardException("服务器最新凭证列表中找不到本次激活的凭证，已停止返回其他凭证")
        return credentialResult(authoritative, requireActive = true)
    }

    private fun authenticatedPost(path: String, body: JSONObject): JSONObject {
        var tokenUsed = synchronized(this) {
            if (authData.isBlank()) login()
            authData
        }
        var response = requestRaw(path, "POST", tokenUsed, body)
        if (response.second == HttpURLConnection.HTTP_UNAUTHORIZED) {
            synchronized(this) {
                if (authData == tokenUsed) login()
                tokenUsed = authData
            }
            response = requestRaw(path, "POST", tokenUsed, body)
        }
        if (response.second !in 200..299) {
            val error = V2BoardException("接口请求失败（HTTP " + response.second + "）：" + safeError(response.first))
            markDiagnosticFailure("http", error); throw error
        }
        return try {
            parseJson(response.first).also { ensureBusinessSuccess(it, "接口请求失败") }
        } catch (error: Exception) {
            markDiagnosticFailure("response_parse_or_business", error); throw error
        }
    }

    private fun authenticatedGet(path: String): JSONObject {
        var tokenUsed = synchronized(this) {
            if (authData.isBlank()) login()
            authData
        }
        var response = requestRaw(path, "GET", tokenUsed, null)
        if (response.second == HttpURLConnection.HTTP_UNAUTHORIZED) {
            synchronized(this) {
                if (authData == tokenUsed) login()
                tokenUsed = authData
            }
            response = requestRaw(path, "GET", tokenUsed, null)
        }
        if (response.second !in 200..299) {
            val error = V2BoardException("接口请求失败（HTTP ${response.second}）：" + safeError(response.first))
            markDiagnosticFailure("http", error); throw error
        }
        return try {
            parseJson(response.first).also { ensureBusinessSuccess(it, "接口请求失败") }
        } catch (error: Exception) {
            markDiagnosticFailure("response_parse_or_business", error); throw error
        }
    }

    private fun requestRaw(path: String, method: String, token: String?, body: JSONObject?): Pair<String, Int> {
        val startedAt = System.currentTimeMillis()
        var phase = "connect"
        requestDiagnostic.set(JSONObject().put("httpStatus", "").put("endpoint", path)
            .put("method", method).put("responsePreview", "").put("phase", phase).put("startedAt", startedAt))
        var connection: HttpURLConnection? = null
        try {
            connection = (URL(baseUrl + path).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                useCaches = false
                instanceFollowRedirects = false
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                token?.takeIf { it.isNotBlank() }?.let { setRequestProperty("Authorization", it) }
                if (body != null) {
                    phase = "write"
                    doOutput = true
                    outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                }
            }
            phase = "response_headers"
            val code = connection.responseCode
            val contentType = connection.contentType.orEmpty()
            phase = "read_body"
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
            val finishedAt = System.currentTimeMillis()
            requestDiagnostic.set(JSONObject().put("httpStatus", code).put("endpoint", path)
                .put("method", method).put("contentType", contentType.ifBlank { "未提供" })
                .put("responseType", when {
                    text.isBlank() -> "EMPTY"
                    contentType.contains("json", true) -> "JSON"
                    contentType.contains("html", true) || text.trimStart().startsWith("<!doctype html", true) || text.trimStart().startsWith("<html", true) -> "HTML"
                    else -> "TEXT"
                })
                .put("responsePreview", redactResponse(text).take(1200))
                .put("phase", "complete").put("startedAt", startedAt).put("finishedAt", finishedAt)
                .put("elapsedMs", finishedAt - startedAt)
                .put("result", if (code in 200..299) "http_success" else "http_failure"))
            return text to code
        } catch (e: java.net.SocketTimeoutException) {
            val error = V2BoardException("网络请求超时（阶段：${phase}），请检查网络或机场服务器状态", e)
            markDiagnosticFailure(phase, error); throw error
        } catch (e: java.net.UnknownHostException) {
            val error = V2BoardException("无法连接机场 API 域名，请检查 BASE_URL 和网络", e)
            markDiagnosticFailure(phase, error); throw error
        } catch (e: Exception) {
            val error = if (e is V2BoardException) e else V2BoardException("网络请求异常（阶段：${phase}）：${e.message ?: "未知错误"}", e)
            markDiagnosticFailure(phase, error); throw error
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
        val pattern = Regex("""(?i)(["']?(?:auth_data|authorization|password|passwd|email|subscribe_url|token|access_token|refresh_token|cookie|set-cookie)["']?\s*[:=]\s*)(?:"[^"]*"|'[^']*'|[^,\s}&]+)""")
        safe = pattern.replace(safe) { it.groupValues[1] + "\"[已隐藏]\"" }
        safe = safe.replace(Regex("""(?i)\bBearer\s+[A-Za-z0-9._~+/=-]+"""), "Bearer [已隐藏]")
        safe = safe.replace(Regex("""https?://[^\s"'<>]+"""), "[链接已隐藏]")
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
            val rateIndex = when (rate) { 1.0 -> 3; 2.0 -> 5; 3.0 -> 7; else -> -1 }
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
