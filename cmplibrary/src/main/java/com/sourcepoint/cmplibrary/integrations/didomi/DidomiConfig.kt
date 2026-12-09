package com.sourcepoint.cmplibrary.integrations.didomi

/**
 * What Didomi needs to run the consent flow. Invalid values throw an [IllegalArgumentException] right away.
 *
 * @param apiKey Didomi API key. Must not be blank.
 * @param noticeId Id of the notice to show. `null` lets Didomi pick the notice targeted at the app.
 * @param languageCode Language of the consent UI, e.g. `"fr"`. `null` uses the device language.
 * @param localConfigurationPath Path of a Didomi configuration file in the app assets. For development and testing only.
 * @param remoteConfigurationUrl URL of a Didomi configuration file. For development and testing only.
 * @param tvNoticeId Id of the notice to show on Android TV devices. `null` lets Didomi pick the notice targeted at the app.
 * The notice must be a TV notice, [noticeId] is not used on a TV.
 * @param androidTvEnabled Whether the SDK may run on an Android TV device. Didomi refuses to initialize on a TV when it is
 * `false`. Connected TV has to be enabled for the Didomi organization. On a TV, Didomi only uses its remote configuration:
 * [localConfigurationPath], [remoteConfigurationUrl] and [disableDidomiRemoteConfig] are ignored.
 * @param sdkPath Base URL Didomi loads its static files from, including the remote configuration, instead of its own CDN.
 * For development and testing only, e.g. to serve a TV notice from a local server.
 * @param disableDidomiRemoteConfig `true` stops Didomi from fetching its remote configuration, so only [localConfigurationPath]
 * is used. For development and testing only.
 * @param messageInactivityTimeoutMillis How long the user may leave the displayed consent UI untouched before
 * [com.sourcepoint.cmplibrary.SpClient.onMessageInactivityTimeout] is called (once per displayed UI). Every touch, key or
 * scroll on the view and every action restarts the countdown. `0` (the default) or a negative value turns it off.
 */
data class DidomiConfig @JvmOverloads constructor(
    val apiKey: String,
    val noticeId: String? = null,
    val languageCode: String? = null,
    val localConfigurationPath: String? = null,
    val remoteConfigurationUrl: String? = null,
    val disableDidomiRemoteConfig: Boolean = false,
    // Appended after what didomi_integration already has, so that positional callers keep working
    val messageInactivityTimeoutMillis: Long = 0L,
    val tvNoticeId: String? = null,
    val androidTvEnabled: Boolean = true,
    val sdkPath: String? = null,
) {
    init {
        require(apiKey.isNotBlank()) { "DidomiConfig.apiKey must not be blank" }
        requireNullOrNotBlank("noticeId", noticeId)
        requireNullOrNotBlank("tvNoticeId", tvNoticeId)
        requireNullOrNotBlank("sdkPath", sdkPath)
        requireNullOrNotBlank("languageCode", languageCode)
        requireNullOrNotBlank("localConfigurationPath", localConfigurationPath)
        requireNullOrNotBlank("remoteConfigurationUrl", remoteConfigurationUrl)
    }

    private fun requireNullOrNotBlank(name: String, value: String?) {
        require(value == null || value.isNotBlank()) { "DidomiConfig.$name must be null or not blank" }
    }
}
