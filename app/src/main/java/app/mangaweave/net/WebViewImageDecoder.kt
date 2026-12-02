package app.mangaweave.net

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.webkit.WebView
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * 平台解码器不支持的图片格式（典型：AVIF/AV1，部分模拟器镜像缺 AV1 软解），
 * 用系统 WebView(Chromium) 自带的解码能力转成 JPEG 再交回 Bitmap。
 */
class WebViewImageDecoder(private val context: Context) {

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun decode(bytes: ByteArray): Bitmap? = withContext(Dispatchers.Main) {
        val web = WebView(context)
        try {
            web.settings.javaScriptEnabled = true
            val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
            val html = """
                <!doctype html><html><body style="margin:0">
                <img id="src" style="display:none">
                <script>
                window.__r = '';
                var img = document.getElementById('src');
                img.onload = function () {
                  try {
                    var c = document.createElement('canvas');
                    c.width = img.naturalWidth; c.height = img.naturalHeight;
                    c.getContext('2d').drawImage(img, 0, 0);
                    window.__r = c.toDataURL('image/jpeg', 0.92);
                  } catch (e) { window.__r = 'ERR:' + e; }
                };
                img.onerror = function () { window.__r = 'ERR:decode'; };
                img.src = 'data:image/avif;base64,$b64';
                </script></body></html>
            """.trimIndent()
            web.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
            val dataUrl = withTimeoutOrNull(20_000) {
                while (true) {
                    val value = eval(web, "window.__r||''")
                    if (value.startsWith("data:image/")) return@withTimeoutOrNull value
                    if (value.startsWith("ERR")) return@withTimeoutOrNull ""
                    delay(300)
                }
                @Suppress("UNREACHABLE_CODE") ""
            }
            if (dataUrl.isNullOrBlank()) return@withContext null
            val jpeg = Base64.decode(dataUrl.substringAfter("base64,", ""), Base64.DEFAULT)
            BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
        } catch (e: Throwable) {
            null
        } finally {
            runCatching { web.stopLoading(); web.destroy() }
        }
    }

    private suspend fun eval(web: WebView, js: String): String =
        suspendCancellableCoroutine { cont ->
            web.evaluateJavascript(js) { result ->
                if (cont.isActive) cont.resume(unescape(result))
            }
        }

    private fun unescape(raw: String?): String {
        if (raw.isNullOrBlank() || raw == "null") return ""
        return runCatching { JsonParser.parseString(raw).asString }.getOrDefault(raw)
    }
}
