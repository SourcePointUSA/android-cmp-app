package com.sourcepoint.cmplibrary.creation

import android.app.Activity
import com.example.uitestutil.assertEquals
import com.example.uitestutil.assertNotNull
import com.example.uitestutil.assertTrue
import com.sourcepoint.cmplibrary.SpClient
import com.sourcepoint.cmplibrary.SpConsentLib
import com.sourcepoint.cmplibrary.creation.delegate.spConsentLibLazy
import com.sourcepoint.cmplibrary.plainActivity
import com.sourcepoint.cmplibrary.testDidomiConfig
import io.mockk.mockk
import org.junit.After
import org.junit.Test

class SpCmpBuilderTest {
    private val activityMock: Activity = plainActivity()
    private val spClientMock = mockk<SpClient>(relaxed = true)
    private var consentLib: SpConsentLib? = null

    @After
    fun tearDown() {
        consentLib?.dispose()
    }

    private inline fun <reified T : Throwable> failureOf(block: () -> Unit): T {
        val error = runCatching(block).exceptionOrNull()
        (error is T).assertTrue()
        return error as T
    }

    @Test
    fun throwsExceptionIfConfigHasNoDidomiConfig() {
        val sut by spConsentLibLazy {
            activity = activityMock
            spClient = spClientMock
            config { }
        }
        val error = failureOf<IllegalArgumentException> { sut.assertNotNull() }
        error.message.orEmpty().contains("didomiConfig is required").assertTrue()
    }

    @Test
    fun makeSureConfigIsCreated() {
        val sut by spConsentLibLazy {
            activity = activityMock
            spClient = spClientMock
            config {
                addDidomiConfig(testDidomiConfig)
            }
        }
        consentLib = sut.assertNotNull()
    }

    @Test
    fun throwsExceptionIfConfigIsMissing() {
        val sut by spConsentLibLazy {
            activity = activityMock
            spClient = spClientMock
        }
        val error = failureOf<RuntimeException> { sut.assertNotNull() }
        error.message.orEmpty().contains("spConfig param must be initialised").assertTrue()
    }

    @Test
    fun throwsExceptionIfActivityIsMissing() {
        val sut by spConsentLibLazy {
            spClient = spClientMock
            config {
                addDidomiConfig(testDidomiConfig)
            }
        }
        val error = failureOf<RuntimeException> { sut.assertNotNull() }
        error.message.orEmpty().contains("activity param must be initialised").assertTrue()
    }

    @Test
    fun throwsExceptionIfSpClientIsMissing() {
        val sut by spConsentLibLazy {
            activity = activityMock
            config {
                addDidomiConfig(testDidomiConfig)
            }
        }
        val error = failureOf<UninitializedPropertyAccessException> { sut.assertNotNull() }
        error.message.orEmpty().contains("spClient").assertTrue()
    }

    @Test
    fun theLibIsNotCreatedUntilItIsFirstUsed() {
        var created = false
        val sut by spConsentLibLazy {
            activity = activityMock.also { created = true }
            spClient = spClientMock
            config { addDidomiConfig(testDidomiConfig) }
        }
        created.assertEquals(false)
        consentLib = sut
        created.assertEquals(true)
    }
}
