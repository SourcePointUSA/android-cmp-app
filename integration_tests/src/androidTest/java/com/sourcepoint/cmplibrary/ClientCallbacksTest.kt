package com.sourcepoint.cmplibrary

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.fragment.app.FragmentActivity
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sourcepoint.cmplibrary.creation.config
import com.sourcepoint.cmplibrary.creation.makeConsentLib
import com.sourcepoint.cmplibrary.integrations.didomi.DidomiConfig
import com.sourcepoint.cmplibrary.model.ConsentAction
import com.sourcepoint.cmplibrary.model.exposed.ActionType
import com.sourcepoint.cmplibrary.model.exposed.SPConsents
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class NoticeTestActivity : FragmentActivity()

/**
 * Callbacks that Didomi does not have an event for, against the real notice (local test configuration):
 * [SpClient.onMessageInactivityTimeout] and [SpClient.onNoIntentActivitiesFound].
 */
@RunWith(AndroidJUnit4::class)
class ClientCallbacksTest {
    private val uiReady = CountDownLatch(1)
    private val shownView = AtomicReference<View?>()
    private val inactivity = AtomicInteger()
    private val noIntentUrls = java.util.concurrent.CopyOnWriteArrayList<String>()
    private val noIntent = CountDownLatch(1)
    private val uiFinished = CountDownLatch(1)
    private val actions = java.util.concurrent.CopyOnWriteArrayList<ActionType>()
    private val errors = java.util.concurrent.CopyOnWriteArrayList<Throwable>()

    private val client: SpClient = mockk<SpClient>(relaxed = true).also {
        every { it.onUIReady(any()) } answers {
            val view = firstArg<View>()
            shownView.set(view)
            // Always on the main thread
            (view.context as FragmentActivity).addContentView(view, ViewGroup.LayoutParams(-1, -1))
            uiReady.countDown()
        }
        every { it.onMessageInactivityTimeout() } answers { inactivity.incrementAndGet() }
        every { it.onNoIntentActivitiesFound(any()) } answers {
            noIntentUrls += firstArg<String>()
            noIntent.countDown()
        }
        every { it.onAction(any(), any()) } answers {
            actions += secondArg<ConsentAction>().actionType
            secondArg<ConsentAction>()
        }
        every { it.onUIFinished(any()) } answers {
            (firstArg<View>().parent as? ViewGroup)?.removeView(firstArg<View>())
            uiFinished.countDown()
        }
        every { it.onError(any()) } answers { errors += firstArg<Throwable>() }
        every { it.onSpFinished(any<SPConsents>()) } returns Unit
    }

    private fun showNotice(timeoutMillis: Long, dismissOnBack: Boolean = true, body: (ActivityScenario<NoticeTestActivity>) -> Unit) {
        ActivityScenario.launch(NoticeTestActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val spConfig = config {
                    addDidomiConfig(
                        DidomiConfig(
                            // The sample app's key and a copy of its GDPR notice: Didomi rejects a made-up key
                            apiKey = "eea5ad63-29d4-4552-9dac-2edebe1fe518",
                            noticeId = "BVP3EcHb",
                            localConfigurationPath = "didomi_notice_gdpr.json",
                            disableDidomiRemoteConfig = true,
                            messageInactivityTimeoutMillis = timeoutMillis,
                        )
                    )
                    dismissMessageOnBackPress = dismissOnBack
                }
                makeConsentLib(spConfig, activity, client).loadMessage()
            }
            assertTrue("The notice was not displayed. Errors: $errors", uiReady.await(60, TimeUnit.SECONDS))
            body(scenario)
        }
    }

    private fun touch(scenario: ActivityScenario<NoticeTestActivity>) = scenario.onActivity {
        val now = SystemClock.uptimeMillis()
        val event = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, 5f, 5f, 0)
        shownView.get()!!.dispatchTouchEvent(event)
        event.recycle()
    }

    @Test
    fun inactivityTimeoutIsCalledOnceWhenTheNoticeIsLeftAlone() = showNotice(timeoutMillis = 1500) { _ ->
        Thread.sleep(1000)
        assertEquals("not before the timeout", 0, inactivity.get())
        Thread.sleep(1500)
        assertEquals(1, inactivity.get())
        Thread.sleep(3500)
        assertEquals("once per displayed UI", 1, inactivity.get())
    }

    @Test
    fun touchingTheNoticeRestartsTheInactivityCountdown() = showNotice(timeoutMillis = 1500) { scenario ->
        repeat(6) {
            Thread.sleep(700)
            touch(scenario)
        }
        assertEquals("touches kept the user active for 4 seconds", 0, inactivity.get())
        Thread.sleep(2200)
        assertEquals(1, inactivity.get())
    }

    @Test
    fun inactivityTimeoutIsOffByDefault() = showNotice(timeoutMillis = 0) { _ ->
        Thread.sleep(3000)
        assertEquals(0, inactivity.get())
    }

    @Test
    fun aLinkNoAppCanOpenIsReportedInsteadOfCrashing() = showNotice(timeoutMillis = 0) { scenario ->
        // The notice may have not finished loading: a navigation of the page itself, as Didomi's own links are
        Thread.sleep(3000)
        scenario.onActivity {
            (shownView.get() as WebView).evaluateJavascript("window.location.href = 'sp-test-no-handler://open?x=1'", null)
        }
        assertTrue("onNoIntentActivitiesFound was not called. Errors: $errors", noIntent.await(15, TimeUnit.SECONDS))
        assertEquals(listOf("sp-test-no-handler://open?x=1"), noIntentUrls.toList())
    }

    private fun pressBack(scenario: ActivityScenario<NoticeTestActivity>) = scenario.onActivity {
        it.onBackPressedDispatcher.onBackPressed()
    }

    @Test
    fun backDismissesTheNoticeWithoutConsentByDefault() = showNotice(timeoutMillis = 0) { scenario ->
        Thread.sleep(3000)
        pressBack(scenario)
        assertTrue("onUIFinished was not called. Errors: $errors", uiFinished.await(15, TimeUnit.SECONDS))
        assertEquals(listOf(ActionType.MSG_CANCEL), actions.toList())
        verify(exactly = 0) { client.onConsentReady(any()) }
    }

    @Test
    fun backIsSwallowedWhenTheConfigDoesNotAllowDismissing() = showNotice(timeoutMillis = 0, dismissOnBack = false) { scenario ->
        Thread.sleep(3000)
        pressBack(scenario)
        assertTrue("the notice must stay", !uiFinished.await(3, TimeUnit.SECONDS))
        assertEquals(emptyList<ActionType>(), actions.toList())
        scenario.onActivity { assertTrue("the Activity must not finish", !it.isFinishing) }
    }
}
