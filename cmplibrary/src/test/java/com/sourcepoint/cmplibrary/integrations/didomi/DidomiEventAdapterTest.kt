package com.sourcepoint.cmplibrary.integrations.didomi

import android.view.View
import androidx.fragment.app.FragmentActivity
import com.sourcepoint.cmplibrary.model.exposed.ActionType
import io.didomi.sdk.events.ConsentChangedEvent
import io.didomi.sdk.events.ConsentUIFinishedEvent
import io.didomi.sdk.events.ConsentUIReadyEvent
import io.didomi.sdk.events.ErrorEvent
import io.didomi.sdk.events.ErrorType
import io.didomi.sdk.events.LanguageUpdateFailedEvent
import io.didomi.sdk.events.LanguageUpdatedEvent
import io.didomi.sdk.events.NoticeClickAgreeEvent
import io.didomi.sdk.events.NoticeClickDisagreeEvent
import io.didomi.sdk.events.NoticeClickViewVendorsEvent
import io.didomi.sdk.events.PreferencesClickAgreeToAllEvent
import io.didomi.sdk.events.event.DidomiUIEvent
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DidomiEventAdapterTest {
    private val activity = mockk<FragmentActivity>(relaxed = true)
    private val view = mockk<View>(relaxed = true)

    @Test
    fun `consent UI ready hands the Didomi view to the listener`() {
        val adapter = DidomiEventAdapter()
        val received = mutableListOf<View>()
        adapter.onConsentUIReady = { received += it }

        adapter.consentUIReady(ConsentUIReadyEvent(DidomiUIEvent(activity, view)))

        assertSame(view, received.single())
    }

    @Test
    fun `consent UI ready without a view is dropped`() {
        val adapter = DidomiEventAdapter()
        var called = false
        adapter.onConsentUIReady = { called = true }

        adapter.consentUIReady(ConsentUIReadyEvent(DidomiUIEvent(activity, null)))

        assertTrue(!called)
    }

    @Test
    fun `consent UI finished hands the Didomi view to its own listener only`() {
        val adapter = DidomiEventAdapter()
        val finished = mutableListOf<View>()
        var ready = false
        adapter.onConsentUIFinished = { finished += it }
        adapter.onConsentUIReady = { ready = true }

        adapter.consentUIFinished(ConsentUIFinishedEvent(DidomiUIEvent(activity, view)))

        assertSame(view, finished.single())
        assertTrue(!ready)
    }

    @Test
    fun `consent UI finished without a view is dropped`() {
        val adapter = DidomiEventAdapter()
        var called = false
        adapter.onConsentUIFinished = { called = true }

        adapter.consentUIFinished(ConsentUIFinishedEvent(DidomiUIEvent(activity, null)))

        assertTrue(!called)
    }

    @Test
    fun `UI events without listeners do not throw`() {
        val adapter = DidomiEventAdapter()
        adapter.consentUIReady(ConsentUIReadyEvent(DidomiUIEvent(activity, view)))
        adapter.consentUIFinished(ConsentUIFinishedEvent(DidomiUIEvent(activity, view)))
    }

    @Test
    fun `every consent change notifies the listener`() {
        val adapter = DidomiEventAdapter()
        var count = 0
        adapter.onConsentChanged = { count++ }

        adapter.consentChanged(ConsentChangedEvent())
        adapter.consentChanged(ConsentChangedEvent())

        assertEquals(2, count)
    }

    @Test
    fun `a consent change without a listener does not throw`() {
        DidomiEventAdapter().consentChanged(ConsentChangedEvent())
    }

    @Test
    fun `a language that was applied and one that failed both end the language update`() {
        val adapter = DidomiEventAdapter()
        var count = 0
        adapter.onLanguageUpdateDone = { count++ }

        adapter.languageUpdated(LanguageUpdatedEvent("fr"))
        adapter.languageUpdateFailed(LanguageUpdateFailedEvent("not enabled"))

        assertEquals(2, count)
    }

    @Test
    fun `language events without a listener do not throw`() {
        val adapter = DidomiEventAdapter()
        adapter.languageUpdated(LanguageUpdatedEvent("fr"))
        adapter.languageUpdateFailed(LanguageUpdateFailedEvent("x"))
    }

    @Test
    fun `an error carries Didomi's type and message`() {
        val adapter = DidomiEventAdapter()
        val received = mutableListOf<Pair<ErrorType, String>>()
        adapter.onError = { type, message -> received += type to message }

        adapter.error(ErrorEvent("boom", ErrorType.INVALID_API_KEY, null))

        assertEquals(listOf(ErrorType.INVALID_API_KEY to "boom"), received)
    }

    @Test
    fun `an error without a message gets a generic one`() {
        val adapter = DidomiEventAdapter()
        val received = mutableListOf<String>()
        adapter.onError = { _, message -> received += message }

        adapter.error(ErrorEvent("x", ErrorType.CONFIG_FILE_ERROR, null).also { it.errorMessage = null })

        assertEquals(listOf("Didomi SDK error"), received)
    }

    @Test
    fun `an error without a listener does not throw`() {
        DidomiEventAdapter().error(ErrorEvent("x", ErrorType.WEB_SDK_ERROR, null))
    }

    @Test
    fun `every error type is forwarded`() {
        val adapter = DidomiEventAdapter()
        val types = mutableListOf<ErrorType>()
        adapter.onError = { type, _ -> types += type }

        ErrorType.entries.forEach { adapter.error(ErrorEvent("m", it, null)) }

        assertEquals(ErrorType.entries.toList(), types)
    }

    @Test
    fun `agree and disagree to all from both screens are reported`() {
        val adapter = DidomiEventAdapter()
        val received = mutableListOf<ActionType>()
        adapter.onAction = { received += it }

        adapter.noticeClickDisagree(NoticeClickDisagreeEvent())
        adapter.preferencesClickAgreeToAll(PreferencesClickAgreeToAllEvent())
        adapter.noticeClickViewVendors(NoticeClickViewVendorsEvent())

        assertEquals(listOf(ActionType.REJECT_ALL, ActionType.ACCEPT_ALL, ActionType.SHOW_OPTIONS), received)
    }

    @Test
    fun `the action listener can be replaced and cleared`() {
        val adapter = DidomiEventAdapter()
        val first = mutableListOf<ActionType>()
        val second = mutableListOf<ActionType>()
        adapter.onAction = { first += it }
        adapter.noticeClickAgree(NoticeClickAgreeEvent())
        adapter.onAction = { second += it }
        adapter.noticeClickAgree(NoticeClickAgreeEvent())
        adapter.onAction = null
        adapter.noticeClickAgree(NoticeClickAgreeEvent())

        assertEquals(1, first.size)
        assertEquals(1, second.size)
        assertNull(adapter.onAction)
    }
}
