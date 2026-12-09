package app.mangaweave.rule

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VerificationCoordinatorTest {

    @Test
    fun `concurrent waiters for same session share one prompt and success result`() = runBlocking {
        var prompts = 0
        val coordinator = VerificationCoordinator { _, _, _ -> prompts += 1 }

        val requests = List(8) {
            async { coordinator.await("source:test|m.example.test", "https://m.example.test/list/", "403") }
        }
        delay(50)

        assertEquals("only the leader may launch verification", 1, prompts)
        assertTrue(coordinator.hasActive("source:test|m.example.test"))

        assertTrue(coordinator.complete("source:test|m.example.test", success = true))
        val results = requests.map { it.await() }
        assertEquals(List(8) { true }, results)
        assertFalse(coordinator.hasActive("source:test|m.example.test"))
    }

    @Test
    fun `cancel releases every waiter as failure without another prompt`() = runBlocking {
        var prompts = 0
        val coordinator = VerificationCoordinator { _, _, _ -> prompts += 1 }

        val requests = List(6) {
            async { coordinator.await("source|m.example.test", "https://m.example.test/a.jpg", "403") }
        }
        delay(50)
        assertEquals(1, prompts)

        coordinator.cancel("source|m.example.test")

        assertEquals(List(6) { false }, requests.map { it.await() })
        assertEquals(1, prompts)
    }

    @Test
    fun `failed verification releases all waiters and a later request can start a new session`() = runBlocking {
        var prompts = 0
        val coordinator = VerificationCoordinator { _, _, _ -> prompts += 1 }
        val first = async { coordinator.await("s|host", "u", "403") }
        delay(30)

        coordinator.complete("s|host", success = false)
        assertFalse(first.await())

        val second = async { coordinator.await("s|host", "u", "403") }
        delay(30)
        assertEquals(2, prompts)
        coordinator.complete("s|host", success = true)
        assertTrue(second.await())
    }

    @Test
    fun `different source or host has independent verification session`() = runBlocking {
        val prompted = mutableListOf<String>()
        val coordinator = VerificationCoordinator { key, _, _ -> prompted += key }

        val a = async { coordinator.await("s|a.test", "u", "403") }
        val b = async { coordinator.await("s|b.test", "u", "403") }
        delay(50)

        assertEquals(listOf("s|a.test", "s|b.test"), prompted.sorted())
        coordinator.complete("s|a.test", true)
        coordinator.cancel("s|b.test")
        assertTrue(a.await())
        assertFalse(b.await())
    }
}
