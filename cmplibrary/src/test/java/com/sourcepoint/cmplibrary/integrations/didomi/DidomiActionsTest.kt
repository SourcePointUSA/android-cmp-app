package com.sourcepoint.cmplibrary.integrations.didomi

import com.sourcepoint.cmplibrary.model.exposed.ActionType
import io.didomi.sdk.events.ConsentChangedEvent
import io.didomi.sdk.events.HideNoticeEvent
import io.didomi.sdk.events.HidePreferencesEvent
import io.didomi.sdk.events.NoticeClickAgreeEvent
import io.didomi.sdk.events.NoticeClickDisagreeEvent
import io.didomi.sdk.events.NoticeClickMoreInfoEvent
import io.didomi.sdk.events.NoticeClickPrivacyPolicyEvent
import io.didomi.sdk.events.NoticeClickViewVendorsEvent
import io.didomi.sdk.events.PreferencesClickAgreeToAllEvent
import io.didomi.sdk.events.PreferencesClickDisagreeToAllEvent
import io.didomi.sdk.events.PreferencesClickPurposeAgreeEvent
import io.didomi.sdk.events.PreferencesClickSaveChoicesEvent
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Test

class DidomiActionsTest {
    @Test
    fun `agree clicks are ACCEPT_ALL from the notice and from the preferences`() {
        assertEquals(ActionType.ACCEPT_ALL, NoticeClickAgreeEvent().toActionType())
        assertEquals(ActionType.ACCEPT_ALL, PreferencesClickAgreeToAllEvent().toActionType())
    }

    @Test
    fun `disagree clicks are REJECT_ALL from the notice and from the preferences`() {
        assertEquals(ActionType.REJECT_ALL, NoticeClickDisagreeEvent().toActionType())
        assertEquals(ActionType.REJECT_ALL, PreferencesClickDisagreeToAllEvent().toActionType())
    }

    @Test
    fun `saving the preferences is SAVE_AND_EXIT`() {
        assertEquals(ActionType.SAVE_AND_EXIT, PreferencesClickSaveChoicesEvent().toActionType())
    }

    @Test
    fun `opening the options from the notice is SHOW_OPTIONS`() {
        assertEquals(ActionType.SHOW_OPTIONS, NoticeClickMoreInfoEvent().toActionType())
        assertEquals(ActionType.SHOW_OPTIONS, NoticeClickViewVendorsEvent().toActionType())
    }

    @Test
    fun `events that are not user actions of the Sourcepoint model have no action type`() {
        assertNull(ConsentChangedEvent().toActionType())
        assertNull(HideNoticeEvent().toActionType())
        assertNull(HidePreferencesEvent().toActionType())
        assertNull(NoticeClickPrivacyPolicyEvent().toActionType())
        assertNull(PreferencesClickPurposeAgreeEvent("p").toActionType())
    }

    @Test
    fun `the consent action carries the type, the language and the pubData`() {
        val action = makeConsentAction(ActionType.ACCEPT_ALL, JSONObject().put("k", "v"), "fr")
        assertEquals(ActionType.ACCEPT_ALL, action.actionType)
        assertEquals("fr", action.consentLanguage)
        assertEquals("v", action.pubData.getString("k"))
        assertEquals("", action.messageId)
        assertNull(action.customActionId)
    }

    @Test
    fun `the consent action has empty pubData when none was given`() {
        val action = makeConsentAction(ActionType.REJECT_ALL, null, null)
        assertEquals(0, action.pubData.length())
        assertNull(action.consentLanguage)
    }

    @Test
    fun `changes the client makes to the pubData of an action do not reach the next one`() {
        val given = JSONObject().put("k", "v")
        val first = makeConsentAction(ActionType.ACCEPT_ALL, given, null)
        first.pubData.put("k", "changed").put("extra", 1)
        val second = makeConsentAction(ActionType.ACCEPT_ALL, given, null)
        assertNotSame(given, second.pubData)
        assertEquals("v", second.pubData.getString("k"))
        assertEquals(1, second.pubData.length())
    }
}
