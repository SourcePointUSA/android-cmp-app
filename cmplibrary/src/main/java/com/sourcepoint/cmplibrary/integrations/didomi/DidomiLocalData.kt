package com.sourcepoint.cmplibrary.integrations.didomi

import android.content.Context
import android.content.SharedPreferences
import com.sourcepoint.cmplibrary.model.exposed.SPConsents
import com.sourcepoint.mobile_core.storage.Repository
import io.didomi.sdk.Didomi
import java.lang.ref.WeakReference

/**
 * Entry points for the helpers that have no [DidomiIntegration] at hand, only maybe a [Context] (`SpUtils`).
 */
internal object DidomiLocalData {

    /** Set by the latest integration. Reading it from any thread is fine, the calls made on it hop to the main thread. */
    @Volatile
    var activeIntegration: WeakReference<DidomiIntegration>? = null

    @Volatile
    private var appContext: Context? = null

    fun rememberContext(context: Context) {
        appContext = context.applicationContext ?: context
    }

    private fun prefs(context: Context?): SharedPreferences? {
        val ctx = (context?.applicationContext ?: context) ?: appContext ?: return null
        return runCatching { ctx.getSharedPreferences("${ctx.packageName}_preferences", Context.MODE_PRIVATE) }.getOrNull()
    }

    /** Empty when Didomi is not ready (or not initialized yet), like [DidomiIntegration.getUserConsents]. */
    fun userConsents(context: Context? = null): SPConsents {
        val source = runCatching { DidomiConsentSource() }.getOrNull() ?: return SPConsents()
        prefs(context)?.let { source.attach(it) }
        return DidomiConsentMapper(source).mapToSourcepoint()
    }

    /** Never throws. Returns the steps that failed, for logging. */
    fun clearAll(context: Context? = null): List<String> {
        val prefs = prefs(context)
        return LocalDataCleaner(
            resetDidomi = {
                // Dismisses a displayed consent UI too. Without an integration Didomi alone is reset: when it is not
                // ready yet, it applies the reset during its initialization.
                val integration = activeIntegration?.get()
                if (integration != null) integration.clearLocalData() else Didomi.getInstance().reset()
            },
            clearSourcepointState = { Repository().clear() },
            removeIabKeys = {
                prefs?.let { p ->
                    val editor = p.edit()
                    iabKeysToRemove(p.all.keys).forEach { editor.remove(it) }
                    editor.commit()
                }
            },
        ).clear()
    }
}

/**
 * Wipes everything the SDK keeps locally. Each step runs even when another failed, as a half cleared state is worse
 * than a reported error.
 */
internal class LocalDataCleaner(
    private val resetDidomi: () -> Unit,
    private val clearSourcepointState: () -> Unit,
    private val removeIabKeys: () -> Unit,
) {
    fun clear(): List<String> {
        val failures = mutableListOf<String>()
        fun step(name: String, block: () -> Unit) {
            try {
                block()
            } catch (e: Throwable) {
                failures += "$name: ${e.message}"
            }
        }
        step("Didomi reset", resetDidomi)
        step("Sourcepoint state", clearSourcepointState)
        // Didomi never clears the GPP keys on reset and a reset before it is ready only happens at its next initialization
        step("IAB keys", removeIabKeys)
        return failures
    }
}

/** Keys of the IAB specs (TCF, US Privacy, GPP) plus Didomi's bookkeeping of the GPP keys it wrote. */
internal fun iabKeysToRemove(keys: Collection<String>): List<String> = keys.filter {
    it.startsWith("IABTCF_") || it.startsWith("IABGPP_") || it == "IABUSPrivacy_String" || it == "Didomi_IABGPP_StorageKeys"
}
