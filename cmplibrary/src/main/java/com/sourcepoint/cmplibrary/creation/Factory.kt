package com.sourcepoint.cmplibrary.creation

import android.app.Activity
import com.sourcepoint.cmplibrary.SpClient
import com.sourcepoint.cmplibrary.SpConsentLib
import com.sourcepoint.cmplibrary.SpConsentLibMobileCore
import com.sourcepoint.cmplibrary.data.network.connection.ConnectionManager
import com.sourcepoint.cmplibrary.data.network.connection.ConnectionManagerImpl
import com.sourcepoint.cmplibrary.integrations.didomi.DidomiIntegration
import com.sourcepoint.cmplibrary.model.exposed.SpConfig
import java.lang.ref.WeakReference

fun makeConsentLib(spConfig: SpConfig, activity: Activity, spClient: SpClient) = makeConsentLib(
    spConfig = spConfig,
    activity = activity,
    spClient = spClient,
    connectionManager = ConnectionManagerImpl(activity.applicationContext),
    dismissMessageOnBackPress = true
)

fun makeConsentLib(
    spConfig: SpConfig,
    activity: Activity,
    spClient: SpClient,
    dismissMessageOnBackPress: Boolean = true,
    hideAppsViewsFromAccessibilityWhileMessageIsDisplayed: Boolean = false,
    connectionManager: ConnectionManager = ConnectionManagerImpl(activity.applicationContext),
): SpConsentLib {
    val didomiIntegration = DidomiIntegration(
        config = spConfig.didomiConfig,
        spClient = spClient,
        messageTimeoutMillis = spConfig.messageTimeout,
        messageLanguage = spConfig.messageLanguage,
        isOffline = { !connectionManager.isConnected },
        dismissMessageOnBackPress = dismissMessageOnBackPress,
    ).also { integration ->
        integration.initialize(activity.application)
        integration.disposeWith(activity)
    }

    return SpConsentLibMobileCore(
        spClient = spClient,
        context = activity.applicationContext,
        activity = WeakReference(activity),
        dismissMessageOnBackPress = dismissMessageOnBackPress,
        hideAppsViewsFromAccessibilityWhileMessageIsDisplayed = hideAppsViewsFromAccessibilityWhileMessageIsDisplayed,
        didomiIntegration = didomiIntegration
    )
}
