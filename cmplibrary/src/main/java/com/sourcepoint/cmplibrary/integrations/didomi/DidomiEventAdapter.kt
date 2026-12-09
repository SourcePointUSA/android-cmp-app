package com.sourcepoint.cmplibrary.integrations.didomi

import android.view.View
import com.sourcepoint.cmplibrary.model.exposed.ActionType
import io.didomi.sdk.events.ConsentChangedEvent
import io.didomi.sdk.events.ConsentUIFinishedEvent
import io.didomi.sdk.events.ConsentUIReadyEvent
import io.didomi.sdk.events.ErrorEvent
import io.didomi.sdk.events.ErrorType
import io.didomi.sdk.events.Event
import io.didomi.sdk.events.EventListener
import io.didomi.sdk.events.HideNoticeEvent
import io.didomi.sdk.events.HidePreferencesEvent
import io.didomi.sdk.events.LanguageUpdateFailedEvent
import io.didomi.sdk.events.LanguageUpdatedEvent
import io.didomi.sdk.events.NoticeClickAgreeEvent
import io.didomi.sdk.events.NoticeClickDisagreeEvent
import io.didomi.sdk.events.NoticeClickMoreInfoEvent
import io.didomi.sdk.events.NoticeClickViewVendorsEvent
import io.didomi.sdk.events.PreferencesClickAgreeToAllEvent
import io.didomi.sdk.events.PreferencesClickDisagreeToAllEvent
import io.didomi.sdk.events.PreferencesClickSaveChoicesEvent
import io.didomi.sdk.events.ShowNoticeEvent
import io.didomi.sdk.events.ShowPreferencesEvent

/**
 * Adapter that wraps Didomi's EventListener and maps events to Sourcepoint's SpClient callbacks.
 */
internal class DidomiEventAdapter : EventListener() {

    var onConsentUIReady: ((View) -> Unit)? = null
    var onConsentUIFinished: ((View) -> Unit)? = null
    var onConsentChanged: (() -> Unit)? = null
    var onError: ((ErrorType, String) -> Unit)? = null

    /** Whether the language change succeeded or failed. */
    var onLanguageUpdateDone: (() -> Unit)? = null

    /** Called from whichever thread Didomi emits the event on. */
    var onAction: ((ActionType) -> Unit)? = null

    /** Didomi's own notice or preferences screen was shown or hidden. The only UI signal Didomi gives on Android TV. */
    var onNativeUiShown: (() -> Unit)? = null
    var onNativeUiHidden: (() -> Unit)? = null

    override fun showNotice(event: ShowNoticeEvent) {
        onNativeUiShown?.invoke()
    }

    override fun showPreferences(event: ShowPreferencesEvent) {
        onNativeUiShown?.invoke()
    }

    override fun hideNotice(event: HideNoticeEvent) {
        onNativeUiHidden?.invoke()
    }

    override fun hidePreferences(event: HidePreferencesEvent) {
        onNativeUiHidden?.invoke()
    }

    override fun consentUIReady(event: ConsentUIReadyEvent) {
        event.uiEvent.view?.let { view ->
            onConsentUIReady?.invoke(view)
        }
    }

    override fun consentUIFinished(event: ConsentUIFinishedEvent) {
        event.uiEvent.view?.let { view ->
            onConsentUIFinished?.invoke(view)
        }
    }

    override fun consentChanged(event: ConsentChangedEvent) {
        onConsentChanged?.invoke()
    }

    override fun noticeClickAgree(event: NoticeClickAgreeEvent) = action(event)

    override fun noticeClickDisagree(event: NoticeClickDisagreeEvent) = action(event)

    override fun noticeClickMoreInfo(event: NoticeClickMoreInfoEvent) = action(event)

    override fun noticeClickViewVendors(event: NoticeClickViewVendorsEvent) = action(event)

    override fun preferencesClickAgreeToAll(event: PreferencesClickAgreeToAllEvent) = action(event)

    override fun preferencesClickDisagreeToAll(event: PreferencesClickDisagreeToAllEvent) = action(event)

    override fun preferencesClickSaveChoices(event: PreferencesClickSaveChoicesEvent) = action(event)

    private fun action(event: Event) {
        event.toActionType()?.let { onAction?.invoke(it) }
    }

    override fun languageUpdated(event: LanguageUpdatedEvent) {
        onLanguageUpdateDone?.invoke()
    }

    override fun languageUpdateFailed(event: LanguageUpdateFailedEvent) {
        onLanguageUpdateDone?.invoke()
    }

    override fun error(event: ErrorEvent) {
        onError?.invoke(event.errorType, event.errorMessage ?: "Didomi SDK error")
    }
}
