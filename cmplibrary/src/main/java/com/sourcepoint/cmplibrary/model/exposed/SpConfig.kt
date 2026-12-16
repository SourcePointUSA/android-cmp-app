package com.sourcepoint.cmplibrary.model.exposed

import com.sourcepoint.cmplibrary.integrations.didomi.DidomiConfig
import com.sourcepoint.cmplibrary.model.MessageLanguage
import com.sourcepoint.mobile_core.network.responses.MessagesResponse.MessageMetaData.MessageSubCategory
import com.sourcepoint.mobile_core.network.responses.MessagesResponse.MessageMetaData.MessageSubCategory.CCPAOTT
import com.sourcepoint.mobile_core.network.responses.MessagesResponse.MessageMetaData.MessageSubCategory.NativeOTT
import com.sourcepoint.mobile_core.network.responses.MessagesResponse.MessageMetaData.MessageSubCategory.PrivacyManagerOTT

const val DEFAULT_TIMEOUT = 10000L // in ms

data class SpConfig @JvmOverloads constructor(
    @JvmField val didomiConfig: DidomiConfig,
    @JvmField val messageTimeout: Long = DEFAULT_TIMEOUT,
    @JvmField val messageLanguage: MessageLanguage = MessageLanguage.BROWSER_DEFAULT,
    /**
     * Whether Back may dismiss the displayed consent UI (default `true`). Set from `config { dismissMessageOnBackPress = ... }`.
     * Combined with the `dismissMessageOnBackPress` of `makeConsentLib` / `SpCmpBuilder`: Back dismisses only when
     * both allow it. Has no effect on Android TV, where Didomi's screens handle Back.
     */
    @JvmField val dismissMessageOnBackPress: Boolean = true,
)

enum class MessageType {
    MOBILE,
    OTT,
    LEGACY_OTT;

    internal companion object {
        internal fun fromMessageSubCategory(subCategory: MessageSubCategory) = when (subCategory) {
            PrivacyManagerOTT, CCPAOTT -> LEGACY_OTT
            NativeOTT -> OTT
            else -> MOBILE
        }
    }
}
