package com.sourcepoint.cmplibrary.integrations.didomi

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import com.sourcepoint.cmplibrary.model.exposed.SPConsents
import com.sourcepoint.mobile_core.storage.Repository
import io.didomi.sdk.Didomi
import java.lang.ref.WeakReference
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicReference

/**
 * Entry points for the helpers that have no [DidomiIntegration] at hand, only maybe a [Context] (`SpUtils`).
 */
internal object DidomiLocalData {

    /** Set by the latest integration. Reading it from any thread is fine, the calls made on it hop to the main thread. */
    @Volatile
    var activeIntegration: WeakReference<DidomiIntegration>? = null

    fun release(integration: DidomiIntegration) {
        if (activeIntegration?.get() === integration) activeIntegration = null
    }

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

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

    private const val RESET_TIMEOUT_MILLIS = 3000L

    /** Never throws. Returns the steps that failed, for logging. */
    fun clearAll(context: Context? = null): List<String> {
        val prefs = prefs(context)
        return LocalDataCleaner(
            resetDidomi = {
                // Didomi is used on the main thread only. The caller waits for the reset, so the wipes below cannot be
                // overtaken by it.
                awaitOnMain(
                    isMain = { Looper.myLooper() == Looper.getMainLooper() },
                    post = { mainHandler.post(it) },
                    timeoutMillis = RESET_TIMEOUT_MILLIS,
                ) { resetDidomi(activeIntegration?.get()) { Didomi.getInstance().reset() } }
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

internal interface ResettableConsent {
    val isDisposed: Boolean

    /** Main thread only. */
    fun resetLocalData(): Boolean
}

/**
 * A live integration also dismisses a displayed consent UI. Otherwise (none, or disposed with its Activity) Didomi alone
 * is reset: when it is not ready yet, it applies the reset during its initialization.
 */
internal fun resetDidomi(integration: ResettableConsent?, resetDidomiAlone: () -> Unit) {
    if (integration != null && !integration.isDisposed) {
        check(integration.resetLocalData()) { "Didomi was not reset" }
    } else {
        resetDidomiAlone()
    }
}

/** Runs [block] on the main thread and returns its result; a caller that is not on it waits at most [timeoutMillis]. */
internal fun <T> awaitOnMain(isMain: () -> Boolean, post: (Runnable) -> Unit, timeoutMillis: Long, block: () -> T): T {
    if (isMain()) return block()
    val latch = CountDownLatch(1)
    val result = AtomicReference<Result<T>>()
    post(
        Runnable {
            result.set(runCatching(block))
            latch.countDown()
        }
    )
    if (!latch.await(timeoutMillis, TimeUnit.MILLISECONDS)) throw TimeoutException("Main thread did not run the reset in ${timeoutMillis}ms")
    return result.get().getOrThrow()
}
