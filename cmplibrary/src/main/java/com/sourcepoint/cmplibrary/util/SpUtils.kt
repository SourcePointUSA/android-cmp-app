@file:JvmName("SpUtils")
package com.sourcepoint.cmplibrary.util

import android.content.Context
import android.util.Log
import com.sourcepoint.cmplibrary.integrations.didomi.DidomiLocalData
import com.sourcepoint.cmplibrary.model.exposed.SPConsents

@Deprecated("Use userConsents() instead.", ReplaceWith("userConsents()"))
fun userConsents(context: Context) = DidomiLocalData.userConsents(context)

/**
 * The consent Didomi currently holds. Every campaign is `null` until Didomi is ready (initialized by `makeConsentLib`
 * and `loadMessage` or its ready event has run), nothing is read from older Sourcepoint storage.
 */
fun userConsents(): SPConsents = DidomiLocalData.userConsents()

@Deprecated("Use clearAllData() instead.", ReplaceWith("clearAllData()"))
fun clearAllData(context: Context) = clearAll(context)

/**
 * Removes the consent and user data of Didomi, Sourcepoint's former local state and the IAB keys (`IABTCF_*`,
 * `IABGPP_*`, `IABUSPrivacy_String`). Safe from any thread and at any time: when Didomi is not ready yet, it wipes its
 * data during its initialization, and the rest is cleared right away. A displayed consent UI is dismissed.
 */
fun clearAllData() = clearAll(null)

private fun clearAll(context: Context?) {
    DidomiLocalData.clearAll(context).forEach { Log.w("SpUtils", "clearAllData: $it") }
}
