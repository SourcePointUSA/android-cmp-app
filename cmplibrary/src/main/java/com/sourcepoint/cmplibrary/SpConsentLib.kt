package com.sourcepoint.cmplibrary

import android.view.View
import com.sourcepoint.cmplibrary.consent.CustomConsentClient
import com.sourcepoint.cmplibrary.model.PMTab
import com.sourcepoint.cmplibrary.model.exposed.MessageType
import com.sourcepoint.cmplibrary.model.exposed.SPConsents
import com.sourcepoint.cmplibrary.util.SpBackPressOttDelegate
import org.json.JSONObject

interface SpConsentLib {
    /**
     * Instructs the SDK to dismiss the message when it intercepts a back press event from
     * within the message view. It's true by default.
     */
    val dismissMessageOnBackPress: Boolean

    /**
     * Instructs the SDK to hide the host app's views from accessibility services
     * (e.g., screen readers) while the message is displayed. It's false by default.
     */
    val hideAppsViewsFromAccessibilityWhileMessageIsDisplayed: Boolean

    var cleanUserDataOnError: Boolean

    /**
     * Load the First Layer Message (FLM)
     */
    fun loadMessage()

    /**
     * Load the First Layer Message (FLM) using a custom ViewId
     */
    fun loadMessage(cmpViewId: Int)

    // TODO: remove authId from loadMessages and move it to SpConfig in the next major release
    /**
     * Load the First Layer Message (FLM)
     * @param authId is used to get an already saved consent
     * @param pubData is used to save some data in the BE using a JSON object
     */
    fun loadMessage(authId: String? = null, pubData: JSONObject? = null, cmpViewId: Int? = null)

    /**
     * Load the First Layer Message (FLM)
     * @param pubData is used to save some data in the BE using a JSON object
     */
    fun loadMessage(pubData: JSONObject? = null)

    /**
     * Load the First Layer Message (FLM)
     * @param authId is used to get an already saved consent
     */
    fun loadMessage(authId: String? = null)

    fun customConsentGDPR(
        vendors: List<String>,
        categories: List<String>,
        legIntCategories: List<String>,
        success: (SPConsents?) -> Unit,
    )

    fun deleteCustomConsentTo(
        vendors: List<String>,
        categories: List<String>,
        legIntCategories: List<String>,
        success: (SPConsents?) -> Unit,
    )

    fun customConsentGDPR(
        vendors: Array<String>,
        categories: Array<String>,
        legIntCategories: Array<String>,
        successCallback: CustomConsentClient
    )

    fun deleteCustomConsentTo(
        vendors: Array<String>,
        categories: Array<String>,
        legIntCategories: Array<String>,
        successCallback: CustomConsentClient
    )

    fun rejectAll()

    /**
     * Opens Didomi's preferences. Which preferences are shown is up to the Didomi notice configuration.
     */
    fun loadPrivacyManager()

    @Deprecated(
        message = "pmId, pmTab, useGroupPmIfAvailable and messageType are ignored, Didomi decides what the preferences show.",
        replaceWith = ReplaceWith("loadPrivacyManager()")
    )
    fun loadPrivacyManager(pmId: String)
    @Deprecated(
        message = "pmId, pmTab, useGroupPmIfAvailable and messageType are ignored, Didomi decides what the preferences show.",
        replaceWith = ReplaceWith("loadPrivacyManager()")
    )
    fun loadPrivacyManager(pmId: String, pmTab: PMTab)
    @Deprecated(
        message = "pmId, pmTab, useGroupPmIfAvailable and messageType are ignored, Didomi decides what the preferences show.",
        replaceWith = ReplaceWith("loadPrivacyManager()")
    )
    fun loadPrivacyManager(pmId: String, pmTab: PMTab, useGroupPmIfAvailable: Boolean)
    @Deprecated(
        message = "pmId, pmTab, useGroupPmIfAvailable and messageType are ignored, Didomi decides what the preferences show.",
        replaceWith = ReplaceWith("loadPrivacyManager()")
    )
    fun loadPrivacyManager(pmId: String, messageType: MessageType)
    @Deprecated(
        message = "pmId, pmTab, useGroupPmIfAvailable and messageType are ignored, Didomi decides what the preferences show.",
        replaceWith = ReplaceWith("loadPrivacyManager()")
    )
    fun loadPrivacyManager(pmId: String, pmTab: PMTab, messageType: MessageType)
    @Deprecated(
        message = "pmId, pmTab, useGroupPmIfAvailable and messageType are ignored, Didomi decides what the preferences show.",
        replaceWith = ReplaceWith("loadPrivacyManager()")
    )
    fun loadPrivacyManager(pmId: String, pmTab: PMTab, useGroupPmIfAvailable: Boolean, messageType: MessageType)

    fun showView(view: View)
    fun removeView(view: View)

    fun dismissMessage()

    /**
     * Releases this library: its callbacks stop and the consent UI it displays is dismissed. Optional, the SDK does it
     * by itself when the Activity is destroyed. Every call on a disposed library reports `SpClient.onError`. Other
     * libraries, and Didomi itself, are not affected.
     */
    fun dispose()

    @Deprecated(
        message = "This method is deprecated and has no effect.",
        replaceWith = ReplaceWith(
            """
            Set dismissMessageOnBackPress = false if you wish to prevent the user from dismissing the message
            when the back button is pressed.
        """"
        )
    )
    fun handleOnBackPress(isMessageDismissible: Boolean = true, ottDelegate: SpBackPressOttDelegate)

    @Deprecated(
        message = "This method is deprecated and has no effect.",
        replaceWith = ReplaceWith(
            """
            Set dismissMessageOnBackPress = false if you wish to prevent the user from dismissing the message
            when the back button is pressed.
        """"
        )
    )
    fun handleOnBackPress(isMessageDismissible: Boolean = true, onHomePage: () -> Unit)

    fun clearLocalData()
}
