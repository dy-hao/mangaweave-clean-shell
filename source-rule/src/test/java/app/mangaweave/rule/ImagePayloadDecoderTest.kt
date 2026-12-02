package app.mangaweave.rule

import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ImagePayloadDecoderTest {

    private val alphaSrc = "_-9876543210abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"
    private val alphaDst = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

    /** 模拟 gmh 编码：JSON → base64url → 字符表替换 → 7 字符分组奇数倒序 → 三段乱序。 */
    private fun encodeGmh(json: String, remainderTo: Int): String {
        val raw = Base64.getUrlEncoder().withoutPadding().encodeToString(json.toByteArray())
        val mapped = buildString {
            raw.forEach { ch -> append(alphaSrc[alphaDst.indexOf(ch)]) }
        }
        val transformed = buildString {
            var i = 0
            while (i < mapped.length) {
                val end = minOf(i + 7, mapped.length)
                val chunk = mapped.substring(i, end)
                append(if ((i / 7) % 2 == 1) chunk.reversed() else chunk)
                i = end
            }
        }
        val n = transformed.length
        val base = n / 3
        val sizes = when (n % 3) {
            0 -> intArrayOf(base, base, base)
            1 -> if (remainderTo == 2) intArrayOf(base, base + 1, base) else intArrayOf(base, base, base + 1)
            else -> intArrayOf(base, base + 1, base + 1)
        }
        val p1 = transformed.substring(0, sizes[0])
        val p2 = transformed.substring(sizes[0], sizes[0] + sizes[1])
        val p3 = transformed.substring(sizes[0] + sizes[1])
        // 解码顺序为 C+A+B，即 P1+P2+P3；载荷里的顺序为 A=P2、B=P3、C=P1。
        return "J7r" + p2 + "kD" + p3 + "W4s" + p1 + "nQ"
    }

    private val sampleJson =
        """[{"order":2,"url":"/b/2.webp"},{"order":1,"url":"/b/1.webp"},{"order":3,"url":"/b/3.webp"}]"""

    @Test
    fun `三段等长时可解码`() {
        val payload = encodeGmh(sampleJson, remainderTo = 0)
        assertEquals(listOf("/b/1.webp", "/b/2.webp", "/b/3.webp"), ImagePayloadDecoder.decode("gmh", payload))
    }

    @Test
    fun `三段长度相差1时仍可解码`() {
        // 构造多个不同长度的 JSON，覆盖 n%3 的三种情况
        val variants = listOf(sampleJson, sampleJson.replace("/b/", "/book/"), sampleJson + " ")
        variants.forEachIndexed { index, json ->
            val payload = encodeGmh(json, remainderTo = index % 3)
            val decoded = ImagePayloadDecoder.decode("gmh", payload)
            assertEquals("第 $index 个变体应解出 3 张图", 3, decoded.size)
            assertTrue(decoded.all { it.endsWith(".webp") })
        }
    }

    @Test
    fun `分隔符缺失时报分段错误`() {
        val payload = encodeGmh(sampleJson, remainderTo = 1).replace("W4s", "XXX")
        val message = runCatching { ImagePayloadDecoder.decode("gmh", payload) }
            .exceptionOrNull()
            ?.message
            .orEmpty()
        assertTrue("错误信息应说明分段问题，实际：$message", message.contains("分段"))
    }
}
