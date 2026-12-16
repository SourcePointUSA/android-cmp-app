package com.sourcepoint.cmplibrary.integrations.didomi

import com.sourcepoint.cmplibrary.model.ConsentAction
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

class DidomiReportUserActionTest {
    private val delivered = mutableListOf<Pair<String, ConsentAction>>()
    private val pubData = JSONObject().put("k", "v")

    private fun report(view: String? = "ui", isActive: Boolean = true, pubData: JSONObject? = this.pubData) =
        reportUserAction(ActionType.ACCEPT_ALL, view, pubData, "en", isActive) { v, a -> delivered += v to a }

    @Test
    fun `an action is delivered with the view, the type and a copy of the pubData`() {
        report()
        val (view, action) = delivered.single()
        assertEquals("ui", view)
        assertEquals(ActionType.ACCEPT_ALL, action.actionType)
        assertEquals("v", action.pubData.getString("k"))
        assertNotSame(pubData, action.pubData)
    }

    @Test
    fun `without a delivered UI view nothing is reported`() {
        report(view = null)
        assertTrue(delivered.isEmpty())
    }

    @Test
    fun `when the flow is not active nothing is reported`() {
        report(isActive = false)
        assertTrue(delivered.isEmpty())
    }

    @Test
    fun `a cleared pubData is reported as empty`() {
        report(pubData = null)
        assertEquals(0, delivered.single().second.pubData.length())
    }

    @Test
    fun `back dismisses the notice as MSG_CANCEL and the preferences as PM_DISMISS`() {
        assertEquals(ActionType.MSG_CANCEL, backPressAction(dismissMessageOnBackPress = true, preferencesDisplayed = false))
        assertEquals(ActionType.PM_DISMISS, backPressAction(dismissMessageOnBackPress = true, preferencesDisplayed = true))
    }

    @Test
    fun `back does nothing but get swallowed when the message is not dismissible`() {
        assertNull(backPressAction(dismissMessageOnBackPress = false, preferencesDisplayed = false))
        assertNull(backPressAction(dismissMessageOnBackPress = false, preferencesDisplayed = true))
    }

    @Test
    fun `back dismisses only when both the factory and the config allow it`() {
        assertTrue(backDismissAllowed(fromFactory = true, fromConfig = true))
        assertFalse(backDismissAllowed(fromFactory = false, fromConfig = true))
        assertFalse(backDismissAllowed(fromFactory = true, fromConfig = false))
        assertFalse(backDismissAllowed(fromFactory = false, fromConfig = false))
    }

    @Test
    fun `a choice made without a click event is inferred from the purposes`() {
        assertEquals(ActionType.ACCEPT_ALL, inferredChoiceAction(true, false, listOf(true, true)))
        assertEquals(ActionType.REJECT_ALL, inferredChoiceAction(true, false, listOf(false, false)))
        assertEquals(ActionType.SAVE_AND_EXIT, inferredChoiceAction(true, false, listOf(true, false)))
    }

    @Test
    fun `no action is inferred without a new choice, after an action or without purposes`() {
        assertNull(inferredChoiceAction(false, false, listOf(true)))
        assertNull(inferredChoiceAction(true, true, listOf(true)))
        assertNull(inferredChoiceAction(true, false, emptyList()))
    }
}
