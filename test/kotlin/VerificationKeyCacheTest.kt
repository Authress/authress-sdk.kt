import io.authress.client.VerificationKeyCache
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

internal class VerificationKeyCacheTest {
    private val hour = TimeUnit.HOURS.toMillis(1)
    private val minute = TimeUnit.MINUTES.toMillis(1)
    private var now = 1_900_000_000_000L
    private val cache = VerificationKeyCache<String> { now }
    private val sourceDown = IllegalStateException("source is down")

    /** Answers each call with the next outcome, the last outcome repeats; a Throwable outcome is thrown. */
    private class Source(vararg outcomes: Any?) {
        private val remaining = outcomes.toMutableList()
        private var last: Any? = null
        val calls = AtomicInteger()
        fun fetch(): String? {
            calls.incrementAndGet()
            if (remaining.isNotEmpty()) last = remaining.removeAt(0)
            if (last is Throwable) throw last as Throwable
            return last as String?
        }
    }

    @Test
    fun `a key that exists is fetched once and served from the cache until an hour has passed`() {
        val source = Source("key1")
        cache.get("url|key1", source::fetch)
        now += hour - 1

        assertEquals("key1", cache.get("url|key1", source::fetch))
        assertEquals(1, source.calls.get())
    }

    @Test
    fun `a key is fetched again once an hour has passed even when it was used every minute and the new answer replaces the old one`() {
        val source = Source("key1-v1", "key1-v2")
        repeat(60) {
            cache.get("url|key1", source::fetch)
            now += minute
        }

        assertEquals("key1-v2", cache.get("url|key1", source::fetch))
        assertEquals(2, source.calls.get())
    }

    @Test
    fun `a key is empty after an hour when the source no longer has it even though it was used until then`() {
        val source = Source("key1", null)
        cache.get("url|key1", source::fetch)
        now += hour

        assertNull(cache.get("url|key1", source::fetch))
    }

    @Test
    fun `a key is served from the cache after the hour when the source cannot be reached`() {
        val source = Source("key1", sourceDown)
        cache.get("url|key1", source::fetch)
        now += hour

        assertEquals("key1", cache.get("url|key1", source::fetch))
    }

    @Test
    fun `the next request after the source could not be reached fetches again and replaces the cache`() {
        val source = Source("key1-v1", sourceDown, "key1-v3")
        cache.get("url|key1", source::fetch)
        now += hour
        cache.get("url|key1", source::fetch)

        assertEquals("key1-v3", cache.get("url|key1", source::fetch))
    }

    @Test
    fun `a key that does not exist is empty and fetched once for a minute however many requests ask for it`() {
        val source = Source(null)
        cache.get("url|unknown", source::fetch)
        now += minute - 1

        assertNull(cache.get("url|unknown", source::fetch))
        assertEquals(1, source.calls.get())
    }

    @Test
    fun `a missing key is fetched again after a minute and is then found when it was created in the meantime`() {
        val source = Source(null, "new-key")
        cache.get("url|new-key", source::fetch)
        now += minute

        assertEquals("new-key", cache.get("url|new-key", source::fetch))
    }

    @Test
    fun `an empty answer is served after the minute when the source cannot be reached`() {
        val source = Source(null, sourceDown)
        cache.get("url|unknown", source::fetch)
        now += minute

        assertNull(cache.get("url|unknown", source::fetch))
    }

    @Test
    fun `the failure is thrown and nothing is cached when the source cannot be reached and nothing was cached`() {
        val source = Source(sourceDown, "key1")

        val error = assertThrows(IllegalStateException::class.java) { cache.get("url|key1", source::fetch) }

        assertSame(sourceDown, error)
        assertEquals("key1", cache.get("url|key1", source::fetch))
    }

    @Test
    fun `every key id has its own answer`() {
        val source = Source("key1", null)

        assertEquals("key1", cache.get("url|key1", source::fetch))
        assertNull(cache.get("url|key2", source::fetch))
        assertEquals("key1", cache.get("url|key1", source::fetch))
    }

    @Test
    fun `the same key id of two different jwks urls has two different answers`() {
        val source = Source("client-a", "client-b")

        val clientA = cache.get("https://auth.example.com/v1/clients/a|key1", source::fetch)
        val clientB = cache.get("https://auth.example.com/v1/clients/b|key1", source::fetch)

        assertEquals(listOf("client-a", "client-b"), listOf(clientA, clientB))
    }

    @Test
    fun `concurrent requests share one fetch of the same key id`() {
        val release = CountDownLatch(1)
        val calls = AtomicInteger()
        val executor = Executors.newFixedThreadPool(3)
        val results = (1..3).map {
            executor.submit<String?> { cache.get("url|key1") { calls.incrementAndGet(); release.await(5, TimeUnit.SECONDS); "key1" } }
        }
        while (calls.get() == 0) Thread.sleep(5)
        release.countDown()

        assertEquals(listOf("key1", "key1", "key1"), results.map { it.get(5, TimeUnit.SECONDS) })
        assertEquals(1, calls.get())
        executor.shutdown()
    }

    @Test
    fun `at most 1000 keys are kept and the one fetched longest ago is removed first`() {
        val source = Source("any")
        for (index in 0..1000) cache.get("url|key$index", source::fetch)
        assertEquals(1001, source.calls.get())

        cache.get("url|key1", source::fetch)
        cache.get("url|key1000", source::fetch)
        assertEquals(1001, source.calls.get())

        cache.get("url|key0", source::fetch)
        assertEquals(1002, source.calls.get())
    }

    @Test
    fun `at most 1000 empty answers are kept separately from the keys`() {
        val keySource = Source("any")
        val emptySource = Source(null)
        cache.get("url|real-key", keySource::fetch)
        for (index in 0..1000) cache.get("url|unknown$index", emptySource::fetch)

        cache.get("url|real-key", keySource::fetch)
        cache.get("url|unknown1000", emptySource::fetch)
        assertEquals(1, keySource.calls.get())
        assertEquals(1001, emptySource.calls.get())

        cache.get("url|unknown0", emptySource::fetch)
        assertEquals(1002, emptySource.calls.get())
    }
}
