package com.sourcepoint.cmplibrary.integrations.didomi

import com.sourcepoint.cmplibrary.model.exposed.ActionType
import io.didomi.sdk.events.HideNoticeEvent
import io.didomi.sdk.events.NoticeClickAgreeEvent
import io.didomi.sdk.events.NoticeClickMoreInfoEvent
import io.didomi.sdk.events.PreferencesClickDisagreeToAllEvent
import io.didomi.sdk.events.PreferencesClickSaveChoicesEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DidomiEventAdapterActionTest {
    private val received = mutableListOf<ActionType>()

    private fun adapter() = DidomiEventAdapter().also {
        it.onAction = { type -> received += type }
    }

    @Test
    fun `click events are reported as actions in the order they come`() {
        val adapter = adapter()
        adapter.noticeClickMoreInfo(NoticeClickMoreInfoEvent())
        adapter.preferencesClickDisagreeToAll(PreferencesClickDisagreeToAllEvent())
        adapter.preferencesClickSaveChoices(PreferencesClickSaveChoicesEvent())
        adapter.noticeClickAgree(NoticeClickAgreeEvent())
        assertEquals(
            listOf(ActionType.SHOW_OPTIONS, ActionType.REJECT_ALL, ActionType.SAVE_AND_EXIT, ActionType.ACCEPT_ALL),
            received,
        )
    }

    @Test
    fun `events that are not actions are not reported`() {
        val adapter = adapter()
        adapter.hideNotice(HideNoticeEvent())
        assertTrue(received.isEmpty())
    }

    @Test
    fun `clicks without a listener are dropped`() {
        val adapter = DidomiEventAdapter()
        adapter.noticeClickAgree(NoticeClickAgreeEvent())
        assertTrue(received.isEmpty())
    }
}
