@file:Suppress("unused")
package com.sourcepoint.cmplibrary.creation

import com.sourcepoint.cmplibrary.integrations.didomi.DidomiConfig
import com.sourcepoint.cmplibrary.model.MessageLanguage
import com.sourcepoint.cmplibrary.model.exposed.SpConfig

@SpDSL
class SpConfigDataBuilder {
    var messLanguage: MessageLanguage = MessageLanguage.BROWSER_DEFAULT
    var messageTimeout: Long = 5000
    var didomiConfig: DidomiConfig? = null

    var dismissMessageOnBackPress: Boolean = true

    fun addMessageLanguage(messLanguage: MessageLanguage) = apply {
        this.messLanguage = messLanguage
    }

    fun addMessageTimeout(messageTimeout: Long) = apply {
        this.messageTimeout = messageTimeout
    }

    fun addDidomiConfig(didomiConfig: DidomiConfig) = apply {
        this.didomiConfig = didomiConfig
    }

    @JvmOverloads
    fun addDidomiConfig(
        apiKey: String,
        noticeId: String? = null,
        languageCode: String? = null,
        messageInactivityTimeoutMillis: Long = 0L,
        tvNoticeId: String? = null,
        androidTvEnabled: Boolean = true,
        sdkPath: String? = null,
    ) = addDidomiConfig(
        DidomiConfig(
            apiKey = apiKey,
            noticeId = noticeId,
            languageCode = languageCode,
            messageInactivityTimeoutMillis = messageInactivityTimeoutMillis,
            tvNoticeId = tvNoticeId,
            androidTvEnabled = androidTvEnabled,
            sdkPath = sdkPath,
        )
    )

    fun dismissMessageOnBackPress(dismiss: Boolean) = apply {
        this.dismissMessageOnBackPress = dismiss
    }

    /** @throws IllegalArgumentException when no [DidomiConfig] was added. */
    fun build(): SpConfig {
        val didomiConfig = requireNotNull(didomiConfig) {
            "didomiConfig is required: add it with `addDidomiConfig(DidomiConfig(apiKey = ...))`"
        }
        return SpConfig(
            didomiConfig = didomiConfig,
            messageTimeout = messageTimeout,
            messageLanguage = messLanguage,
        )
    }
}

fun config(dsl: SpConfigDataBuilder.() -> Unit) = SpConfigDataBuilder().apply(dsl).build()
