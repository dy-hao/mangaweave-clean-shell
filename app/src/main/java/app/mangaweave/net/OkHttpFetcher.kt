package app.mangaweave.net

import android.content.Context
import app.mangaweave.rule.FetchRequest
import app.mangaweave.rule.FetchResponse
import app.mangaweave.rule.FetchTiming
import app.mangaweave.rule.HttpFetcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Connection
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.EventListener
import okhttp3.Handshake
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.nio.charset.Charset
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

const val DEFAULT_UA =
    "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Mobile Safari/537.36"

/** OkHttp 实现的抓取器，负责编码识别与表单/JSON 提交。 */
class OkHttpFetcher(private val client: OkHttpClient) : HttpFetcher {

    override suspend fun fetch(request: FetchRequest): FetchResponse = withContext(Dispatchers.IO) {
        var lastError: Throwable? = null
        for (attempt in 0 until 2) {
            try {
                return@withContext executeOnce(request)
            } catch (t: java.io.InterruptedIOException) {
                // 模拟器 / 弱网下 TLS 握手和首次读取经常超时，重试一次通常就能命中连接复用。
                // 但读超时也可能是复用了被源站挂死的 keep-alive 连接：清掉空闲连接，
                // 强制重试走新连接，否则第二次仍可能继续卡在同一个半开连接上。
                client.connectionPool.evictAll()
                lastError = t
            }
        }
        throw lastError ?: IllegalStateException("fetch failed")
    }

    private fun executeOnce(request: FetchRequest): FetchResponse {
        val builder = Request.Builder()
            .url(request.url)
            .header("accept", "text/html,application/xhtml+xml,application/xml;q=0.9,application/json;q=0.9,*/*;q=0.8")
        request.headers.forEach { (key, value) -> builder.header(key, value) }
        if (request.headers.keys.none { it.equals("user-agent", true) }) {
            builder.header("user-agent", DEFAULT_UA)
        }
        val body = request.body
        when {
            body != null && request.bodyType == "json" -> {
                builder.post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
            }
            body != null -> {
                builder.post(body.toRequestBody("application/x-www-form-urlencoded; charset=utf-8".toMediaType()))
            }
            else -> builder.get()
        }

        // 每次请求挂一个独立计时监听器；newBuilder 共享连接池/Dispatcher，不会破坏 keep-alive。
        val timing = TimingListener()
        val call = client.newBuilder().eventListener(timing).build().newCall(builder.build())
        call.execute().use { response ->
            val bytes = response.body?.bytes() ?: ByteArray(0)
            val contentType = response.header("content-type")
            val text = decode(bytes, request.charset, contentType)
            return FetchResponse(
                finalUrl = response.request.url.toString(),
                status = response.code,
                body = text,
                contentType = contentType,
                headers = response.headers.names().associateWith { name ->
                    response.header(name).orEmpty()
                },
                timing = timing.snapshot(
                    bytes = bytes.size.toLong(),
                    protocol = response.protocol.toString(),
                    host = response.request.url.host,
                ),
            )
        }
    }

    /** 记录 DNS/建连/TLS/TTFB/总耗时；复用连接时 connect/tls 为 null。 */
    private class TimingListener : EventListener() {
        @Volatile private var callStartAt = 0L
        @Volatile private var dnsStartAt = 0L
        @Volatile private var connectStartAt = 0L
        @Volatile private var tlsStartAt = 0L
        @Volatile private var dnsMs: Long? = null
        @Volatile private var connectMs: Long? = null
        @Volatile private var tlsMs: Long? = null
        @Volatile private var ttfbMs = 0L

        override fun callStart(call: Call) {
            callStartAt = System.nanoTime()
        }

        override fun dnsStart(call: Call, domainName: String) {
            dnsStartAt = System.nanoTime()
        }

        override fun dnsEnd(call: Call, domainName: String, inetAddressList: List<java.net.InetAddress>) {
            dnsMs = msSince(dnsStartAt)
        }

        override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) {
            connectStartAt = System.nanoTime()
        }

        override fun connectEnd(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy, protocol: Protocol?) {
            connectMs = msSince(connectStartAt)
        }

        override fun secureConnectStart(call: Call) {
            tlsStartAt = System.nanoTime()
        }

        override fun secureConnectEnd(call: Call, handshake: Handshake?) {
            tlsMs = msSince(tlsStartAt)
        }

        override fun responseHeadersStart(call: Call) {
            ttfbMs = msSince(callStartAt)
        }

        fun snapshot(bytes: Long, protocol: String, host: String) = FetchTiming(
            dnsMs = dnsMs,
            connectMs = connectMs,
            tlsMs = tlsMs,
            ttfbMs = ttfbMs,
            totalMs = msSince(callStartAt),
            bytes = bytes,
            // connectEnd 没触发 = 直接复用了连接池里的连接
            reused = connectMs == null,
            protocol = protocol,
            host = host,
        )

        private fun msSince(start: Long): Long = (System.nanoTime() - start) / 1_000_000
    }

    private fun decode(bytes: ByteArray, override: String?, contentType: String?): String {
        val charsetName = override
            ?: contentType?.let { Regex("charset=[\"']?([\\w-]+)", RegexOption.IGNORE_CASE).find(it)?.groupValues?.get(1) }
            ?: sniffMeta(bytes)
            ?: "utf-8"
        val normalized = when (charsetName.lowercase()) {
            "gb2312", "gbk", "gb18030" -> "gb18030"
            else -> charsetName
        }
        return try {
            String(bytes, Charset.forName(normalized))
        } catch (t: Throwable) {
            String(bytes, Charsets.UTF_8)
        }
    }

    private fun sniffMeta(bytes: ByteArray): String? {
        val head = String(bytes, 0, minOf(bytes.size, 4096), Charsets.ISO_8859_1)
        return Regex("<meta[^>]+charset=[\"']?([\\w-]+)", RegexOption.IGNORE_CASE).find(head)?.groupValues?.get(1)
    }

    companion object {
        /**
         * 优先 IPv4：部分网络（模拟器、无 IPv6 路由）会解析出 IPv6 地址但不可达，
         * OkHttp 逐个尝试时会在 IPv6 上耗尽连接超时，导致图片/接口整段失败。
         */
        private object Ipv4FirstDns : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                val all = Dns.SYSTEM.lookup(hostname)
                val v4 = all.filterIsInstance<Inet4Address>()
                return if (v4.isNotEmpty()) v4 else all
            }
        }

        fun newClient(cookieJar: CookieJar = CookieJar.NO_COOKIES, http1Only: Boolean = false): OkHttpClient =
            OkHttpClient.Builder()
                .cookieJar(cookieJar)
                .dns(Ipv4FirstDns)
                .connectTimeout(10, TimeUnit.SECONDS)
                // 页面/接口响应通常 < 5s。部分站点偶发「连接建立后不回数据」，
                // 35s 读超时会让列表白等半分钟再重试；收紧到 15s，让坏连接尽快被丢弃重试。
                // readTimeout 按「单次 socket 读」计时，大图只要持续有数据就不会被误杀。
                .readTimeout(15, TimeUnit.SECONDS)
                .writeTimeout(15, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(true)
                .apply { if (http1Only) protocols(listOf(Protocol.HTTP_1_1)) }
                .build()
    }
}

/** 简单的每源 Cookie 持久化（SharedPreferences 存 Cookie.toString()）。 */
class PrefsCookieJar(context: Context, name: String) : CookieJar {
    private val prefs = context.getSharedPreferences("cookies_$name", Context.MODE_PRIVATE)
    private val store = ConcurrentHashMap<String, MutableList<Cookie>>()

    init {
        prefs.all.forEach { (host, value) ->
            val raw = value as? String ?: return@forEach
            if (raw.isBlank()) return@forEach
            val url = "http://$host/".toHttpUrlOrNull() ?: return@forEach
            val cookies = raw.split("\n").mapNotNull { line ->
                runCatching { Cookie.parse(url, line) }.getOrNull()
            }
            if (cookies.isNotEmpty()) store[host] = cookies.toMutableList()
        }
    }

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        val host = url.host
        val current = store.getOrPut(host) { mutableListOf() }
        for (cookie in cookies) {
            current.removeAll { it.name == cookie.name && it.path == cookie.path }
            if (cookie.expiresAt > System.currentTimeMillis()) current.add(cookie)
        }
        persist(host)
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val host = url.host
        val now = System.currentTimeMillis()
        val list = store[host] ?: return emptyList()
        val valid = list.filter { it.expiresAt > now && it.matches(url) }
        if (valid.size != list.size) {
            store[host] = valid.toMutableList()
            persist(host)
        }
        return valid
    }

    fun cookieHeader(url: String): String? {
        val parsed = url.toHttpUrlOrNull() ?: return null
        val list = loadForRequest(parsed)
        if (list.isEmpty()) return null
        return list.joinToString("; ") { "${it.name}=${it.value}" }
    }

    /**
     * 验证失效后移除旧会话 Cookie（如 cf_clearance / sessionid），但保留站点首访所需的其他 Cookie。
     * 否则即使验证状态已标记失效，OkHttp 仍会从 Jar 自动附上过期值，导致每次重试撞同一堵墙。
     */
    fun removeCookieNames(names: Set<String>) {
        if (names.isEmpty()) return
        val wanted = names.map { it.lowercase() }.toSet()
        for ((host, cookies) in store) {
            val kept = cookies.filterNot { it.name.lowercase() in wanted }
            if (kept.size != cookies.size) {
                if (kept.isEmpty()) store.remove(host) else store[host] = kept.toMutableList()
                persist(host)
            }
        }
    }

    /** 把 WebView CookieManager 返回的 "a=b; c=d" 回写进本 Cookie 仓；域名不匹配则忽略。 */
    fun saveCookieHeader(url: String, header: String?) {
        val parsed = url.toHttpUrlOrNull() ?: return
        if (header.isNullOrBlank()) return
        // WebView 的 CookieManager 是全局的，同进程内其他源的 Cookie 也可能返回；
        // Cookie.parse(parsed, ...) 只生成 host=parsed.host 的 Cookie，本仓也只存到这个 host 下。
        val cookies = header.split(';').mapNotNull { part ->
            val pair = part.trim()
            if (pair.isEmpty()) return@mapNotNull null
            runCatching { Cookie.parse(parsed, "$pair; Path=/") }.getOrNull()
        }
        if (cookies.isNotEmpty()) saveFromResponse(parsed, cookies)
    }

    private fun persist(host: String) {
        val value = store[host].orEmpty().joinToString("\n") { it.toString() }
        prefs.edit().putString(host, value).apply()
    }
}
