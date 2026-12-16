package com.sourcepoint.cmplibrary.integrations.didomi

import com.sourcepoint.cmplibrary.exception.NoInternetConnectionException
import com.sourcepoint.cmplibrary.exception.RenderingAppException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DidomiErrorsTest {
    @Test
    fun `an online failure keeps Didomi's message`() {
        val error = errorFor("Didomi failed", offline = false)

        assertTrue(error is RenderingAppException)
        assertEquals("Didomi failed", error.description)
    }

    @Test
    fun `an offline failure is a NoInternetConnectionException that keeps Didomi's message as its cause`() {
        val error = errorFor("Didomi failed", offline = true)

        assertTrue(error is NoInternetConnectionException)
        assertEquals("Didomi failed", error.cause?.message)
    }
}
