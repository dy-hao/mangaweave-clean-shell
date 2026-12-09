package app.mangaweave.net

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.util.Log
import android.util.LruCache
import app.mangaweave.rule.sched.HostGovernors
import app.mangaweave.util.Perf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** 图片加载结果；失败时带上可展示/可排查的原因。 */
sealed interface ImageResult {
    data class Success(val bitmap: Bitmap) : ImageResult
    data class Failure(val reason: String) : ImageResult

    fun bitmapOrNull(): Bitmap? = (this as? Success)?.bitmap
}

/**
 * 带 Cookie/Referer 的图片加载器：内存 LRU → 磁盘缓存 → 网络。
 * 网络请求可取消（快速滑动时预取会被取消），并发上限 [MAX_CONCURRENT]。
 */
class ImageLoader(
    private val gateway: SourceGateway,
    context: Context? = null,
    private val disk: ImageDiskCache? = null,
) {
    /** 图片签名/临时 URL 已失效；阅读页按 sourceId+旧 URL 定位并重解析所属章节。 */
    data class ExpiredImage(val sourceId: String?, val url: String, val status: Int)

    private val _expiredImages = MutableSharedFlow<ExpiredImage>(extraBufferCapacity = 16)
    val expiredImages: SharedFlow<ExpiredImage> = _expiredImages.asSharedFlow()

    private val webDecoder = context?.let { WebViewImageDecoder(it) }
    private val cache = object : LruCache<String, Bitmap>(64 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }
    /** 当前页/预解码：独立额度，保证翻页请求不会排在整话后台预取后面。 */
    private val interactivePermits = Semaphore(INTERACTIVE_CONCURRENT)
    /** 整话后台预取：只落磁盘字节，不与可见页抢额度。 */
    private val backgroundPermits = Semaphore(BACKGROUND_CONCURRENT)

    /** 应用级作用域：并发请求合并后由它持有，避免某个页面取消导致共享下载被中断。 */
    private val loaderScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 正在下载的 URL → 共享任务；同一张图快速翻页/预取并发时只下载一次。 */
    private class Inflight(val job: Deferred<ImageResult>) {
        val refs = AtomicInteger(1)
    }

    private val inflight = ConcurrentHashMap<String, Inflight>()

    /** 正在后台预取的 URL，避免同一张图被多个预取循环重复下载。 */
    private val prefetching = ConcurrentHashMap.newKeySet<String>()

    fun cached(url: String): Bitmap? = cache.get(url)

    /**
     * 后台预热：下载 + 解码进内存 LRU，供快速连翻时直接显示。
     * 在应用级 [loaderScope] 执行，调用方（翻页/预取循环）被取消不会中断；
     * 同一张图重复 warm 会合并到同一个 inflight 任务，不会重复下载。
     */
    fun warm(url: String, sourceId: String? = null) {
        if (url.isBlank() || cache.get(url) != null) return
        loaderScope.launch { runCatching { loadResult(url, sourceId) } }
    }

    /**
     * 整话后台预取：只把原始字节落到磁盘，不解码、不进内存 LRU。
     * 目的是「重进直接命中磁盘」，同时不与当前阅读页抢解码/内存。
     */
    suspend fun prefetch(url: String, sourceId: String? = null): Boolean {
        if (url.isBlank()) return false
        // 阅读图已在 WebView 渲染阶段转存为本地文件，无需再联网
        if (url.startsWith("file://")) {
            return Uri.parse(url).path?.let { File(it).isFile } == true
        }
        val diskCache = disk ?: return false
        if (diskCache.contains(url) || cache.get(url) != null) return true
        if (!prefetching.add(url)) return true
        try {
            return withContext(Dispatchers.IO) {
                val headers = LinkedHashMap<String, String>()
                gateway.imageHeaders(sourceId, url).forEach { (k, v) -> headers[k] = v }
                if (headers.keys.none { it.equals("accept", true) }) {
                    headers["accept"] = "image/avif,image/webp,image/apng,image/*,*/*;q=0.8"
                }
                val httpClient = gateway.imageClient(sourceId)
                repeat(2) { attempt ->
                    if (!isActive) return@withContext false
                    val outcome = backgroundPermits.withPermit {
                        fetchBytesOnce(httpClient, url, headers, sourceId)
                    }
                    if (outcome.verificationRequired && sourceId != null) {
                        if (!gateway.awaitVerification(sourceId, url, "图片预取需要重新验证该源")) {
                            return@withContext false
                        }
                        headers.clear()
                        gateway.imageHeaders(sourceId, url).forEach { (k, v) -> headers[k] = v }
                    }
                    if (outcome.staleAddress && sourceId != null) {
                        _expiredImages.tryEmit(ExpiredImage(sourceId, url, outcome.httpStatus))
                        return@withContext false
                    }
                    val bytes = outcome.bytes
                    if (bytes != null && bytes.isNotEmpty()) {
                        diskCache.write(url, bytes)
                        return@withContext true
                    }
                    if (attempt == 0) delay(outcome.retryAfterMs ?: 500)
                }
                false
            }
        } finally {
            prefetching.remove(url)
        }
    }

    /**
     * 离线下载专用：把一张图写到章节目录。已存在的文件直接复用（断点续传不重复下载），
     * 网络请求沿用阅读器同一条源线路（该源 client、Cookie、Referer 与系统代理）。
     */
    suspend fun downloadToFile(url: String, sourceId: String?, dest: File): Boolean {
        if (dest.isFile && dest.length() > 0L) return true
        if (url.startsWith("file://")) {
            val source = Uri.parse(url).path?.let { File(it) } ?: return false
            if (!source.isFile) return false
            return withContext(Dispatchers.IO) {
                writeAtomically(dest) { tmp -> source.copyTo(tmp, overwrite = true) }
            }
        }
        val safeUrl = if (url.startsWith("//")) "https:$url" else url
        if (!safeUrl.startsWith("http://") && !safeUrl.startsWith("https://")) return false
        val headers = LinkedHashMap<String, String>()
        gateway.imageHeaders(sourceId, safeUrl).forEach { (k, v) -> headers[k] = v }
        if (headers.keys.none { it.equals("accept", true) }) {
            headers["accept"] = "image/avif,image/webp,image/apng,image/*,*/*;q=0.8"
        }
        val httpClient = gateway.imageClient(sourceId)
        return withContext(Dispatchers.IO) {
            repeat(MAX_ATTEMPTS.coerceAtMost(3)) { attempt ->
                if (!isActive) return@withContext false
                val outcome = backgroundPermits.withPermit {
                    fetchBytesOnce(httpClient, safeUrl, headers, sourceId)
                }
                if (outcome.verificationRequired && sourceId != null) {
                    if (!gateway.awaitVerification(sourceId, safeUrl, "下载图片需要重新验证该源")) {
                        return@withContext false
                    }
                    headers.clear()
                    gateway.imageHeaders(sourceId, safeUrl).forEach { (k, v) -> headers[k] = v }
                }
                val bytes = outcome.bytes
                if (bytes != null && bytes.isNotEmpty()) {
                    val ok = writeAtomically(dest) { tmp -> tmp.writeBytes(bytes) }
                    if (ok) return@withContext true
                }
                if (attempt < 2) delay(outcome.retryAfterMs ?: RETRY_DELAYS_MS[attempt])
            }
            false
        }
    }

    private fun writeAtomically(dest: File, write: (File) -> Unit): Boolean = runCatching {
        dest.parentFile?.mkdirs()
        val tmp = File(dest.absolutePath + ".tmp")
        write(tmp)
        if (!tmp.renameTo(dest)) {
            dest.delete()
            tmp.renameTo(dest)
        }
        dest.isFile && dest.length() > 0L
    }.getOrDefault(false)

    suspend fun load(
        url: String,
        sourceId: String? = null,
        extraHeaders: Map<String, String> = emptyMap(),
    ): Bitmap? = loadResult(url, sourceId, extraHeaders).bitmapOrNull()

    suspend fun loadResult(
        url: String,
        sourceId: String? = null,
        extraHeaders: Map<String, String> = emptyMap(),
    ): ImageResult {
        if (url.isBlank()) return ImageResult.Failure("图片地址为空")
        cache.get(url)?.let { return ImageResult.Success(it) }

        var retriedSharedCancel = false
        while (true) {
            val entry = synchronized(inflight) {
                val existing = inflight[url]
                if (existing != null) {
                    existing.refs.incrementAndGet()
                    Log.i(Perf.TAG, "[img.join] url=${url.take(100)}")
                    existing
                } else {
                    val job = loaderScope.async(start = CoroutineStart.LAZY) {
                        loadResultUncached(url, sourceId, extraHeaders)
                    }
                    Inflight(job).also { inflight[url] = it }
                }
            }
            try {
                entry.job.start()
                // 兜底超时：个别 CDN 会长时间不返回，避免页面永远转圈（超时后给「重试」按钮）
                val loaded = withTimeoutOrNull(LOAD_TIMEOUT_MS) { entry.job.await() }
                    ?: return ImageResult.Failure("加载超时，点击重试")
                return loaded
            } catch (e: CancellationException) {
                // 只有「调用方自己被取消」才向上抛。共享下载可能刚被最后一个旧引用取消，
                // 而我们在移除 map 之前刚好接了进来——此时重来一次，避免页面永久卡在加载中。
                currentCoroutineContext().ensureActive()
                if (retriedSharedCancel) return ImageResult.Failure("已取消")
                retriedSharedCancel = true
            } finally {
                if (entry.refs.decrementAndGet() <= 0) {
                    if (inflight.remove(url, entry)) entry.job.cancel()
                }
            }
        }
    }

    private suspend fun loadResultUncached(
        url: String,
        sourceId: String?,
        extraHeaders: Map<String, String>,
    ): ImageResult {
        return withContext(Dispatchers.IO) {
            // WebView 渲染阶段把 blob 图片转存的本地文件
            if (url.startsWith("file://")) {
                val path = Uri.parse(url).path
                val bytes = path?.let { p -> runCatching { File(p).readBytes() }.getOrNull() }
                if (bytes == null || bytes.isEmpty()) {
                    return@withContext ImageResult.Failure("本地图片文件不存在")
                }
                val bitmap = decodeBitmap(bytes) ?: webDecoder?.decode(bytes)
                if (bitmap == null) return@withContext ImageResult.Failure("本地图片解码失败")
                cache.put(url, bitmap)
                return@withContext ImageResult.Success(bitmap)
            }

            // 命中磁盘：解码后直接返回，不再联网（断网也能看已缓存章节）
            val diskBytes = disk?.read(url)
            if (diskBytes != null) {
                decodeBitmap(diskBytes)?.let {
                    cache.put(url, it)
                    Log.i(Perf.TAG, "[img.disk] hit bytes=${diskBytes.size} url=${url.take(100)}")
                    return@withContext ImageResult.Success(it)
                }
            }

            val headers = LinkedHashMap<String, String>()
            val safeImageUrl = if (url.startsWith("//")) "https:$url" else url
            gateway.imageHeaders(sourceId, safeImageUrl).forEach { (k, v) -> headers[k] = v }
            extraHeaders.forEach { (k, v) -> headers[k] = v }
            if (headers.keys.none { it.equals("accept", true) }) {
                headers["accept"] = "image/avif,image/webp,image/apng,image/*,*/*;q=0.8"
            }
            val httpClient = gateway.imageClient(sourceId)
            var reason = "未知错误"
            repeat(MAX_ATTEMPTS) { attempt ->
                if (!isActive) return@withContext ImageResult.Failure("已取消")
                val fetchStarted = System.currentTimeMillis()
                val outcome = interactivePermits.withPermit { fetchOnce(httpClient, url, headers, sourceId) }
                if (outcome.verificationRequired && sourceId != null) {
                    val verified = gateway.awaitVerification(
                        sourceId,
                        safeImageUrl,
                        "图片请求被人机验证拦截，请重新验证该源",
                    )
                    if (verified && attempt < MAX_ATTEMPTS - 1) {
                        headers.clear()
                        gateway.imageHeaders(sourceId, safeImageUrl).forEach { (k, v) -> headers[k] = v }
                        extraHeaders.forEach { (k, v) -> headers[k] = v }
                        return@repeat
                    }
                    return@withContext ImageResult.Failure("验证已取消或未通过")
                }
                if (outcome.staleAddress && sourceId != null) {
                    _expiredImages.tryEmit(ExpiredImage(sourceId, safeImageUrl, outcome.httpStatus))
                    return@withContext ImageResult.Failure(outcome.reason)
                }
                val bitmap = outcome.bitmap
                Log.i(
                    Perf.TAG,
                    "[img.download] ${System.currentTimeMillis() - fetchStarted}ms " +
                        "ok=${bitmap != null} bytes=${outcome.bytes?.size ?: 0} attempt=${attempt + 1} url=${url.take(100)}",
                )
                if (bitmap != null) {
                    cache.put(url, bitmap)
                    outcome.bytes?.let { bytes -> disk?.write(url, bytes) }
                    return@withContext ImageResult.Success(bitmap)
                }
                reason = outcome.reason
                Log.w(
                    TAG,
                    "加载失败(${attempt + 1}/$MAX_ATTEMPTS) source=$sourceId url=$url：$reason " +
                        "headerNames=${headers.keys.joinToString()}",
                )
                if (attempt < MAX_ATTEMPTS - 1) {
                    val wait = if (outcome.rateLimited) {
                        // 429：按站点冷却（HostGovernors 已把该 host 并发减半并进入冷却），这里再等 Retry-After
                        val suggested = outcome.retryAfterMs ?: 800L
                        Log.w(
                            TAG,
                            "[img.429] host=${hostOf(url)} wait=${suggested}ms attempt=${attempt + 1} url=${url.take(100)}",
                        )
                        suggested
                    } else {
                        RETRY_DELAYS_MS[attempt.coerceAtMost(RETRY_DELAYS_MS.lastIndex)]
                    }
                    delay(wait)
                }
            }
            ImageResult.Failure(reason)
        }
    }

    /** 一次取图结果；[rateLimited] 用于把 429 交给按 host 的冷却/降并发处理。 */
    private data class FetchOutcome(
        val bitmap: Bitmap? = null,
        val bytes: ByteArray? = null,
        val reason: String = "",
        val retryAfterMs: Long? = null,
        val rateLimited: Boolean = false,
        /** 该 host 侧失败（429 / 超时 / IO）：用于 AIMD 降并发；普通 404、解码失败不算。 */
        val hostFailure: Boolean = false,
        /** 401/403 / cf-mitigated: challenge：需要用户重新登录或做人机验证。 */
        val verificationRequired: Boolean = false,
        /** 404/410：签名图片地址已失效，需要重新解析章节而不是重复请求同 URL。 */
        val staleAddress: Boolean = false,
        val httpStatus: Int = 0,
    )

    /**
     * 按 host 的 AIMD 闸门：成功放行、429/网络异常减半并冷却，
     * 让快速连翻时同一站点的并发自动收敛，而不是一起撞限流。
     */
    private suspend fun runGoverned(url: String, block: suspend () -> FetchOutcome): FetchOutcome {
        val governor = hostOf(url)?.let { HostGovernors.of(it) }
        if (governor == null) return block()
        governor.acquire()
        try {
            val outcome = block()
            // 429/超时/IO 视为该 host 的失败信号；普通 404、解码失败不降并发
            governor.release(!outcome.hostFailure)
            return outcome
        } catch (c: CancellationException) {
            governor.release(true)
            throw c
        } catch (t: Throwable) {
            governor.release(false)
            throw t
        }
    }

    private suspend fun fetchBytesOnce(
        httpClient: OkHttpClient,
        url: String,
        headers: Map<String, String>,
        sourceId: String? = null,
    ): FetchOutcome {
        val safeUrl = if (url.startsWith("//")) "https:$url" else url
        // 个别站点会给出 data:/blob:/相对路径，OkHttp 只接受 http(s)，直接当作不可加载而不是崩溃。
        if (!safeUrl.startsWith("http://") && !safeUrl.startsWith("https://")) {
            return FetchOutcome(reason = "不支持的图片地址", hostFailure = false)
        }
        val builder = Request.Builder().url(safeUrl)
        headers.forEach { (k, v) -> builder.header(k, v) }
        val request = builder.build()
        return runGoverned(safeUrl) {
            try {
                execute(httpClient, request).use { response ->
                    val challenge = app.mangaweave.rule.RequestGuard.isVerificationChallenge(
                        response.code,
                        response.headers.names().associateWith { name -> response.header(name).orEmpty() },
                    )
                    if (!response.isSuccessful) {
                        val code = response.code
                        FetchOutcome(
                            reason = when {
                                challenge -> "需要重新验证该源（HTTP $code）"
                                code == 429 -> "HTTP 429 请求过密"
                                code == 404 || code == 410 -> "图片地址已过期，正在重新解析…"
                                else -> "HTTP $code"
                            },
                            retryAfterMs = if (code == 429) retryAfterMs(response) else null,
                            rateLimited = code == 429,
                            hostFailure = code == 429,
                            verificationRequired = challenge,
                            staleAddress = code == 404 || code == 410,
                            httpStatus = code,
                        )
                    } else {
                        val contentType = response.header("content-type").orEmpty()
                        val bytes = response.body?.bytes()
                        when {
                            bytes == null || bytes.isEmpty() -> FetchOutcome(reason = "响应为空")
                            !looksLikeImage(bytes) -> {
                                Log.w(TAG, "[img.reject] 非图片响应 ct=$contentType bytes=${bytes.size} url=${url.take(100)}")
                                FetchOutcome(
                                    reason = if (challenge) {
                                        "需要重新验证该源"
                                    } else {
                                        "非图片响应：${contentType.ifBlank { "未知类型" }}"
                                    },
                                    verificationRequired = challenge,
                                )
                            }

                            else -> FetchOutcome(bytes = bytes)
                        }
                    }
                }
            } catch (c: CancellationException) {
                throw c
            } catch (e: IOException) {
                FetchOutcome(reason = "${e.javaClass.simpleName}: ${e.message}", hostFailure = true)
            } catch (e: Exception) {
                FetchOutcome(reason = "${e.javaClass.simpleName}: ${e.message}", hostFailure = true)
            }
        }
    }

    private suspend fun fetchOnce(
        httpClient: OkHttpClient,
        url: String,
        headers: Map<String, String>,
        sourceId: String? = null,
    ): FetchOutcome {
        val safeUrl = if (url.startsWith("//")) "https:$url" else url
        // 个别站点会给出 data:/blob:/相对路径，OkHttp 只接受 http(s)，直接当作不可加载而不是崩溃。
        if (!safeUrl.startsWith("http://") && !safeUrl.startsWith("https://")) {
            return FetchOutcome(reason = "不支持的图片地址", hostFailure = false)
        }
        val builder = Request.Builder().url(safeUrl)
        headers.forEach { (k, v) -> builder.header(k, v) }
        val request = builder.build()
        return runGoverned(safeUrl) {
            try {
                execute(httpClient, request).use { response ->
                    val challenge = app.mangaweave.rule.RequestGuard.isVerificationChallenge(
                        response.code,
                        response.headers.names().associateWith { name -> response.header(name).orEmpty() },
                    )
                    if (!response.isSuccessful) {
                        val code = response.code
                        return@use FetchOutcome(
                            reason = when {
                                challenge -> "需要重新验证该源（HTTP $code）"
                                code == 429 -> "HTTP 429 请求过密"
                                code == 404 || code == 410 -> "图片地址已过期，正在重新解析…"
                                else -> "HTTP $code"
                            },
                            retryAfterMs = if (code == 429) retryAfterMs(response) else null,
                            rateLimited = code == 429,
                            verificationRequired = challenge,
                            staleAddress = code == 404 || code == 410,
                            httpStatus = code,
                        )
                    }
                    val contentType = response.header("content-type").orEmpty()
                    val bytes = response.body?.bytes()
                    if (bytes == null || bytes.isEmpty()) return@use FetchOutcome(reason = "响应为空")
                    // 限流页/拦截页/验证码页一律不能当图片画出来，也不能进磁盘缓存
                    if (!looksLikeImage(bytes)) {
                        Log.w(
                            TAG,
                            "[img.reject] 非图片响应 ct=$contentType bytes=${bytes.size} url=${url.take(100)}",
                        )
                        return@use FetchOutcome(
                            reason = if (challenge) "需要重新验证该源"
                            else "非图片响应：${contentType.ifBlank { "未知类型" }}",
                            verificationRequired = challenge,
                        )
                    }
                    var bitmap = decodeBitmap(bytes)
                    if (bitmap == null && webDecoder != null) {
                        // 平台缺对应解码器时，交给 WebView 解一次（AVIF/AV1 等）
                        bitmap = webDecoder.decode(bytes)
                    }
                    if (bitmap == null) {
                        FetchOutcome(reason = "解码失败：${bytes.size}B $contentType", bytes = bytes)
                    } else {
                        FetchOutcome(bitmap = bitmap, bytes = bytes)
                    }
                }
            } catch (c: CancellationException) {
                throw c
            } catch (e: IOException) {
                FetchOutcome(reason = "${e.javaClass.simpleName}: ${e.message}", hostFailure = true)
            } catch (e: Exception) {
                FetchOutcome(reason = "${e.javaClass.simpleName}: ${e.message}", hostFailure = true)
            }
        }
    }

    private fun hostOf(url: String): String? =
        runCatching { java.net.URI(url).host }.getOrNull()?.lowercase()?.takeIf { it.isNotBlank() }

    /** Retry-After 支持秒数与 HTTP 日期两种写法，统一裁到 0.5～20 秒。 */
    private fun retryAfterMs(response: Response): Long? {
        val raw = response.header("Retry-After")?.trim().orEmpty()
        if (raw.isEmpty()) return null
        raw.toLongOrNull()?.let { return (it * 1000L).coerceIn(500L, 20_000L) }
        return runCatching {
            val at = java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME
                .parse(raw, java.time.Instant::from)
                .toEpochMilli()
            (at - System.currentTimeMillis()).coerceIn(500L, 20_000L)
        }.getOrNull()
    }

    /** 只认真实图片容器头；HTML/JSON 错误页没有这些魔数，直接拒绝。 */
    private fun looksLikeImage(bytes: ByteArray): Boolean {
        if (bytes.size < 12) return false
        fun at(i: Int): Int = bytes[i].toInt() and 0xFF
        if (at(0) == 0xFF && at(1) == 0xD8) return true // JPEG
        if (at(0) == 0x89 && at(1) == 0x50 && at(2) == 0x4E && at(3) == 0x47) return true // PNG
        if (at(0) == 0x47 && at(1) == 0x49 && at(2) == 0x46) return true // GIF
        if (at(0) == 0x52 && at(1) == 0x49 && at(2) == 0x46 && at(3) == 0x46 &&
            at(8) == 0x57 && at(9) == 0x45 && at(10) == 0x42 && at(11) == 0x50
        ) {
            return true // WEBP
        }
        if (at(4) == 0x66 && at(5) == 0x74 && at(6) == 0x79 && at(7) == 0x70) {
            // AVIF/HEIF：ftyp + 品牌
            val brand = String(bytes, 8, 4, Charsets.US_ASCII).lowercase()
            return brand in setOf("avif", "avis", "heic", "heix", "mif1", "msf1", "hevc", "hevx")
        }
        if (at(0) == 0x42 && at(1) == 0x4D) return true // BMP
        return false
    }

    /** 可取消的 HTTP 执行：协程取消时直接 cancel 掉 OkHttp Call。 */
    private suspend fun execute(client: OkHttpClient, request: Request): Response =
        suspendCancellableCoroutine { cont ->
            val call: Call = client.newCall(request)
            cont.invokeOnCancellation { runCatching { call.cancel() } }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    if (cont.isActive) cont.resume(response) else response.close()
                }
            })
        }

    /**
     * 多级解码：部分站点返回 AVIF/大图，低色深解码会失败，
     * 依次尝试硬件友好配置 → 默认 ARGB_8888 → ImageDecoder（API 28+，支持 AVIF/HEIF）。
     */
    private fun decodeBitmap(bytes: ByteArray): Bitmap? {
        BitmapFactory.decodeByteArray(
            bytes, 0, bytes.size,
            BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 },
        )?.let { return it }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { return it }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, _, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
            }.getOrNull()?.let { return it }
        }
        return null
    }

    fun diskSizeBytes(): Long = disk?.sizeBytes() ?: 0L

    fun isDiskCached(url: String): Boolean = disk?.contains(url) ?: false

    private companion object {
        const val TAG = "MangaWeave/Img"
        const val MAX_ATTEMPTS = 4
        /** 可见页 + 预解码的并发额度；后台预取另有 [BACKGROUND_CONCURRENT]，两者互不排队。 */
        const val INTERACTIVE_CONCURRENT = 3
        const val BACKGROUND_CONCURRENT = 2
        /** 单页图片整体超时（含联网与解码），超时转为可重试的失败态。 */
        const val LOAD_TIMEOUT_MS = 45_000L
        /** 首进/切网时 CDN 偶发失败，退避重试给足恢复时间（第 4 次前共约 5 秒）。 */
        val RETRY_DELAYS_MS = longArrayOf(500, 1_200, 2_800)
    }
}
