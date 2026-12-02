package app.mangaweave.rule

import app.mangaweave.rule.sched.HostAimdGovernor
import app.mangaweave.rule.sched.PageFetchScheduler
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HostAimdGovernorTest {

    @Test
    fun `连续成功后加一，失败后减半并进入冷却`() = runBlocking {
        val governor = HostAimdGovernor(
            host = "a.test",
            initialLimit = 2,
            maxLimit = 4,
            cooldownMs = 40,
            growAfter = 2,
        )
        repeat(2) {
            governor.acquire()
            governor.release(true)
        }
        assertEquals(3, governor.snapshot().limit)

        governor.acquire()
        governor.release(false)
        val afterFallback = governor.snapshot()
        assertEquals(1, afterFallback.limit)
        assertEquals(1, afterFallback.fallbacks)
        assertTrue(afterFallback.cooldownLeftMs > 0)

        // 冷却结束后可以继续拿额度（不永久卡死）
        delay(60)
        governor.acquire()
        governor.release(true)
        assertEquals(0L, governor.snapshot().cooldownLeftMs)
    }

    @Test
    fun `不同 host 的限流互不影响`() = runBlocking {
        val a = HostAimdGovernor("a.test", initialLimit = 3, maxLimit = 8)
        val b = HostAimdGovernor("b.test", initialLimit = 3, maxLimit = 8)
        a.acquire()
        a.release(false)
        assertEquals(1, a.snapshot().limit)
        assertEquals(3, b.snapshot().limit)
    }

    @Test
    fun `优先级：当前页最高，其后 5 页次之，末页再次，其余按页序`() {
        assertEquals(0, PageFetchScheduler.priorityOf(0, 0, 65))
        assertEquals(2, PageFetchScheduler.priorityOf(1, 0, 65))
        assertEquals(6, PageFetchScheduler.priorityOf(5, 0, 65))
        assertEquals(6, PageFetchScheduler.priorityOf(65, 0, 65))
        assertEquals(26, PageFetchScheduler.priorityOf(6, 0, 65))
        assertEquals(0, PageFetchScheduler.priorityOf(32, 32, 65))
        assertEquals(3, PageFetchScheduler.priorityOf(32, 30, 65))
    }
}
