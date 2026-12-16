package com.sourcepoint.cmplibrary.integrations.didomi

import android.content.ActivityNotFoundException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ClientCallbacksTest {

    /** Virtual time: tasks run when the clock is advanced past their due time. */
    private class FakeScheduler : TimerScheduler {
        var now = 0L
        private val tasks = mutableListOf<Pair<Long, Runnable>>()
        val pending: Int get() = tasks.size

        override fun postDelayed(delayMillis: Long, task: Runnable) {
            tasks += now + delayMillis to task
        }

        override fun remove(task: Runnable) {
            tasks.removeAll { it.second === task }
        }

        fun advance(millis: Long) {
            val target = now + millis
            while (true) {
                val next = tasks.filter { it.first <= target }.minByOrNull { it.first } ?: break
                tasks.remove(next)
                now = next.first
                next.second.run()
            }
            now = target
        }
    }

    private val scheduler = FakeScheduler()
    private var fired = 0
    private fun watch(timeout: Long) = InactivityWatch(timeout, scheduler) { fired++ }

    // onMessageInactivityTimeout

    @Test
    fun `fires once after the timeout without interaction and then stays quiet`() {
        val watch = watch(1000)
        watch.start()
        scheduler.advance(999)
        assertEquals(0, fired)
        scheduler.advance(1)
        assertEquals(1, fired)
        scheduler.advance(10_000)
        watch.interaction()
        scheduler.advance(10_000)
        assertEquals("once per displayed UI", 1, fired)
    }

    @Test
    fun `every interaction restarts the countdown`() {
        val watch = watch(1000)
        watch.start()
        scheduler.advance(900)
        watch.interaction()
        scheduler.advance(900)
        watch.interaction()
        scheduler.advance(900)
        assertEquals(0, fired)
        scheduler.advance(100)
        assertEquals(1, fired)
    }

    @Test
    fun `stop cancels it and nothing stays scheduled`() {
        val watch = watch(1000)
        watch.start()
        scheduler.advance(500)
        watch.stop()
        assertEquals(0, scheduler.pending)
        scheduler.advance(5000)
        watch.interaction()
        assertEquals("an interaction does not bring a stopped watch back", 0, scheduler.pending)
        assertEquals(0, fired)
    }

    @Test
    fun `start begins again for the next displayed UI after it fired`() {
        val watch = watch(1000)
        watch.start()
        scheduler.advance(1000)
        watch.start()
        scheduler.advance(1000)
        assertEquals(2, fired)
    }

    @Test
    fun `zero and negative timeouts turn it off`() {
        for (timeout in listOf(0L, -1L, Long.MIN_VALUE)) {
            val watch = watch(timeout)
            assertFalse(watch.enabled)
            watch.start()
            watch.interaction()
            assertEquals(0, scheduler.pending)
        }
        scheduler.advance(100_000)
        assertEquals(0, fired)
    }

    @Test
    fun `the watch is off by default in the config`() {
        assertEquals(0L, DidomiConfig(apiKey = "k").messageInactivityTimeoutMillis)
        assertFalse(InactivityWatch(DidomiConfig(apiKey = "k").messageInactivityTimeoutMillis, scheduler) {}.enabled)
        assertEquals(30_000L, DidomiConfig(apiKey = "k", messageInactivityTimeoutMillis = 30_000).messageInactivityTimeoutMillis)
    }

    // onNoIntentActivitiesFound

    @Test
    fun `an activity that cannot be found consumes the navigation and reports the url`() {
        val urls = mutableListOf<String>()
        val consumed = consumeUnopenableNavigation("foo://bar", { urls += it }) { throw ActivityNotFoundException("none") }
        assertTrue(consumed)
        assertEquals(listOf("foo://bar"), urls)
    }

    @Test
    fun `a security failure is reported like a missing activity`() {
        val urls = mutableListOf<String>()
        assertTrue(consumeUnopenableNavigation("foo://bar", { urls += it }) { throw SecurityException("not exported") })
        assertEquals(listOf("foo://bar"), urls)
    }

    @Test
    fun `a navigation that works is left alone, whatever it answers`() {
        val urls = mutableListOf<String>()
        assertTrue(consumeUnopenableNavigation("https://a", { urls += it }) { true })
        assertFalse(consumeUnopenableNavigation("https://a", { urls += it }) { false })
        assertTrue(urls.isEmpty())
    }

    @Test
    fun `other failures are not swallowed`() {
        try {
            consumeUnopenableNavigation("foo://bar", { }) { throw IllegalStateException("boom") }
            throw AssertionError("expected the failure to reach the caller")
        } catch (e: IllegalStateException) {
            assertEquals("boom", e.message)
        }
    }

    // who is told: the owner of the view

    @Test
    fun `the owner of a displayed or ending view is the one to tell, nobody for another view`() {
        class V
        class O
        val session = ConsentUiSession<V, O>()
        val view = V()
        val owner = O()
        assertNull(session.ownerOf(view))
        session.deliver(view, owner, UiKind.NOTICE)
        assertSame(owner, session.ownerOf(view))
        assertNull(session.ownerOf(V()))
        session.beginEnd()
        assertSame("still told while on its way out", owner, session.ownerOf(view))
        session.finish(view)
        assertNull(session.ownerOf(view))
    }
}
