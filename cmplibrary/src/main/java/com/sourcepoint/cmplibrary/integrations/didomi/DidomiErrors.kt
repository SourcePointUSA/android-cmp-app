package com.sourcepoint.cmplibrary.integrations.didomi

import com.sourcepoint.cmplibrary.exception.ConsentLibExceptionK
import com.sourcepoint.cmplibrary.exception.NoInternetConnectionException
import com.sourcepoint.cmplibrary.exception.RenderingAppException

/**
 * Didomi reports a failed load without saying why. When the device is [offline] that is the most useful thing to tell
 * the client, so it gets [NoInternetConnectionException] with Didomi's message as its cause.
 */
internal fun errorFor(message: String, offline: Boolean): ConsentLibExceptionK =
    if (offline) {
        NoInternetConnectionException(cause = RuntimeException(message))
    } else {
        RenderingAppException(description = message)
    }
