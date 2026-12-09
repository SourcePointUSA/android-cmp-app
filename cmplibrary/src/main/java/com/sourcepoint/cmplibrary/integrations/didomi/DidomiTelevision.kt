package com.sourcepoint.cmplibrary.integrations.didomi

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import io.didomi.sdk.DidomiInitializeParameters

/**
 * Android TV support. Didomi's TV notice and preferences are native activities (`TVNoticeDialogActivity`,
 * `TVPreferencesDialogActivity`) that Didomi starts itself: they are not a WebView and never go through manual UI mode,
 * so there is no `View` to hand to `SpClient.onUIReady` / `onUIFinished` / `onAction` on a TV.
 */

/** Same check as Didomi's own: the device is in the television UI mode. */
internal fun isTelevision(context: Context): Boolean =
    (context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager)?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION

/**
 * The parameters Didomi is initialized with. On a [television] Didomi presents its own UI, because its TV UI ignores the
 * manual UI mode (it would report an initialization error and still display the notice).
 */
internal fun didomiInitializeParameters(config: DidomiConfig, languageCode: String?, television: Boolean) =
    DidomiInitializeParameters(
        apiKey = config.apiKey,
        noticeId = config.noticeId,
        tvNoticeId = config.tvNoticeId,
        androidTvEnabled = config.androidTvEnabled,
        sdkPath = config.sdkPath,
        languageCode = languageCode,
        localConfigurationPath = config.localConfigurationPath,
        remoteConfigurationUrl = config.remoteConfigurationUrl,
        disableDidomiRemoteConfig = config.disableDidomiRemoteConfig,
        handleConsentUIAutomatically = television,
    )

/**
 * Whether the TV consent flow is over: a Didomi TV screen was shown and neither the notice nor the preferences are
 * visible any more.
 */
internal fun tvConsentUiFinished(uiShown: Boolean, noticeVisible: Boolean, preferencesVisible: Boolean): Boolean =
    uiShown && !noticeVisible && !preferencesVisible

/**
 * Whether a load that finds the consent already collected must stay silent. Didomi's TV notice is a separate activity, so
 * the host activity resumes when it closes and a host that loads the message in `onResume` reloads right then, before the
 * settle ([uiShown] is true from the screen showing until the settle ends the flow). The consent change already reached
 * `onConsentReady` and the settle reaches `onSpFinished`, so the reload must not repeat them. Once the settle has ended
 * the flow a reload is an ordinary `loadMessage` on a collected consent and behaves as on a phone.
 */
internal fun tvDefersAlreadyCollectedCallbacks(television: Boolean, uiShown: Boolean): Boolean = television && uiShown
