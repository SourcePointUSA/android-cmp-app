package com.sourcepoint.cmplibrary.integrations.didomi

import com.sourcepoint.cmplibrary.mobile_core.SPConsentAction
import com.sourcepoint.cmplibrary.model.ConsentAction
import com.sourcepoint.cmplibrary.model.exposed.ActionType
import io.didomi.sdk.events.Event
import io.didomi.sdk.events.NoticeClickAgreeEvent
import io.didomi.sdk.events.NoticeClickDisagreeEvent
import io.didomi.sdk.events.NoticeClickMoreInfoEvent
import io.didomi.sdk.events.NoticeClickViewVendorsEvent
import io.didomi.sdk.events.PreferencesClickAgreeToAllEvent
import io.didomi.sdk.events.PreferencesClickDisagreeToAllEvent
import io.didomi.sdk.events.PreferencesClickSaveChoicesEvent
import org.json.JSONObject

/**
 * The [ActionType] that a Didomi UI event stands for, `null` for the events that are not user actions of the
 * Sourcepoint model. Didomi has no event for dismissing the notice or the preferences without a choice, so
 * [ActionType.CUSTOM] is never produced, and [ActionType.MSG_CANCEL] and [ActionType.PM_DISMISS] only come from the Back key, see [backPressAction].
 */
internal fun Event.toActionType(): ActionType? = when (this) {
    is NoticeClickAgreeEvent, is PreferencesClickAgreeToAllEvent -> ActionType.ACCEPT_ALL
    is NoticeClickDisagreeEvent, is PreferencesClickDisagreeToAllEvent -> ActionType.REJECT_ALL
    is PreferencesClickSaveChoicesEvent -> ActionType.SAVE_AND_EXIT
    is NoticeClickMoreInfoEvent, is NoticeClickViewVendorsEvent -> ActionType.SHOW_OPTIONS
    else -> null
}

/**
 * What pressing Back on the displayed UI means: the [ActionType] to report and dismiss the UI with, or `null` when the
 * client asked for the message not to be dismissible (Back is then swallowed).
 */
internal fun backPressAction(dismissMessageOnBackPress: Boolean, preferencesDisplayed: Boolean): ActionType? = when {
    !dismissMessageOnBackPress -> null
    preferencesDisplayed -> ActionType.PM_DISMISS
    else -> ActionType.MSG_CANCEL
}

/**
 * Builds the action handed to `SpClient.onAction`. Didomi has no Sourcepoint message, so [ConsentAction.messageId] is
 * empty. [pubData] is copied, so that what the client does to the action never leaks into the next one.
 */
internal fun makeConsentAction(type: ActionType, pubData: JSONObject?, languageCode: String?): ConsentAction =
    SPConsentAction(
        actionType = type,
        pubData = pubData?.let { JSONObject(it.toString()) } ?: JSONObject(),
        consentLanguage = languageCode,
        messageId = "",
    )

/**
 * Hands the action to [deliver], only for the UI that was handed to the client ([view]) and while the flow
 * [isActive]. Generic over the view so that the gating can be tested without Android classes.
 */
internal fun <V : Any> reportUserAction(
    type: ActionType,
    view: V?,
    pubData: JSONObject?,
    languageCode: String?,
    isActive: Boolean,
    deliver: (V, ConsentAction) -> Unit,
) {
    if (!isActive || view == null) return
    deliver(view, makeConsentAction(type, pubData, languageCode))
}
