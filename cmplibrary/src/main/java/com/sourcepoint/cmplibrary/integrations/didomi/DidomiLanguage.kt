package com.sourcepoint.cmplibrary.integrations.didomi

import com.sourcepoint.cmplibrary.model.MessageLanguage

/**
 * Language requested from Didomi: [DidomiConfig.languageCode] when set, otherwise [messageLanguage] mapped to a
 * Didomi code. `null` leaves the choice to Didomi (device language, then the notice's default language).
 *
 * Didomi only applies a language that is enabled in the notice and silently keeps its own choice otherwise,
 * so the code returned here is a request, not a guarantee.
 */
internal fun resolveDidomiLanguage(configLanguageCode: String?, messageLanguage: MessageLanguage): String? =
    configLanguageCode?.trim()?.takeIf { it.isNotEmpty() } ?: messageLanguage.toDidomiCode()

// Didomi names regional and script variants differently from Sourcepoint
internal fun MessageLanguage.toDidomiCode(): String? = when (this) {
    MessageLanguage.BROWSER_DEFAULT -> null
    MessageLanguage.CHINESE_SIMPLIFIED -> "zh-CN"
    MessageLanguage.CHINESE_TRADITIONAL -> "zh-TW"
    MessageLanguage.PORTUGUESE_BRAZIL -> "pt-BR"
    MessageLanguage.PORTUGUESE_PORTUGAL -> "pt-PT"
    MessageLanguage.SERBIAN_CYRILLIC -> "sr"
    MessageLanguage.SERBIAN_LATIN -> "sr-Latn"
    MessageLanguage.HINDI -> "hi-IN"
    MessageLanguage.MACEDONIAN -> "mk-MK"
    else -> value
}

/**
 * Didomi applies a language change asynchronously and reports the outcome with an event, so a notice shown right after
 * the request could still use the previous language. While a change is [isPending], the integration holds back readiness.
 * Main thread only.
 */
internal class LanguageUpdateGate {
    var isPending = false
        private set

    /** Runs [request]; @return whether the outcome is awaited, false when the request threw synchronously (nothing to wait for). */
    fun begin(request: () -> Unit): Boolean {
        isPending = runCatching(request).isSuccess
        return isPending
    }

    /** @return true if a change was pending, i.e. the caller has to resume what it held back. */
    fun end(): Boolean = isPending.also { isPending = false }
}
