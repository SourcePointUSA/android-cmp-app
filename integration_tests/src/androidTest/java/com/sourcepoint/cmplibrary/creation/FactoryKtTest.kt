package com.sourcepoint.cmplibrary.creation

import android.app.Activity
import com.example.uitestutil.assertEquals
import com.example.uitestutil.assertNotNull
import com.example.uitestutil.assertTrue
import com.example.uitestutil.wr
import com.sourcepoint.cmplibrary.RecordingSpClient
import com.sourcepoint.cmplibrary.SpConsentLib
import com.sourcepoint.cmplibrary.connectionManager
import com.sourcepoint.cmplibrary.exception.NoInternetConnectionException
import com.sourcepoint.cmplibrary.exception.RenderingAppException
import com.sourcepoint.cmplibrary.integrations.didomi.DidomiConfig
import com.sourcepoint.cmplibrary.model.MessageLanguage
import com.sourcepoint.cmplibrary.model.exposed.SpConfig
import com.sourcepoint.cmplibrary.plainActivity
import com.sourcepoint.cmplibrary.testDidomiConfig
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Ignore
import org.junit.Test

// Didomi starts from a notice in the androidTest assets. It is still a real initialization, but it does not
// depend on a notice fetched from its backend, and what is asserted does not depend on its outcome.
class FactoryKtTest {
    private val recording = RecordingSpClient()
    private var consentLib: SpConsentLib? = null

    private fun spConfig(didomiConfig: DidomiConfig = testDidomiConfig, messageTimeout: Long = 3000) = SpConfig(
        messageLanguage = MessageLanguage.ENGLISH,
        messageTimeout = messageTimeout,
        didomiConfig = didomiConfig,
    )

    private fun make(
        activity: Activity = plainActivity(),
        spConfig: SpConfig = spConfig(),
        connected: Boolean = true,
    ) = makeConsentLib(
        spConfig = spConfig,
        activity = activity,
        spClient = recording.client,
        connectionManager = connectionManager(connected),
    ).also { consentLib = it }

    @After
    fun tearDown() {
        consentLib?.dispose()
    }

    @Test
    fun makeConsentLibWorks() {
        make().assertNotNull()
    }

    @Ignore(
        "Needs a real Application and a ready Didomi to reach the FragmentActivity check: with the mocked Application of " +
            "these tests Didomi never gets ready, so no error is reported. Needs a real Activity to be tested."
    )
    @Test
    fun loadMessageWithAPlainActivityCallsOnError() = runBlocking {
        // Didomi has to be ready first, then the Activity is rejected: give a slow network time to get there
        make(spConfig = spConfig(messageTimeout = 60_000)).loadMessage()
        wr(delay = 500, times = 60) {
            recording.errors.size.assertEquals(1)
            recording.errors.single().description.contains("requires a FragmentActivity").assertTrue()
        }
        (recording.errors.single() is RenderingAppException).assertTrue()
    }

    @Test
    fun aFailedLoadWhileOfflineCallsOnErrorWithNoInternetConnection() = runBlocking {
        // The notice does not exist, so Didomi cannot get ready (or the load times out): the load fails either way
        val missingNotice = testDidomiConfig.copy(localConfigurationPath = "missing_notice.json")
        make(spConfig = spConfig(missingNotice, messageTimeout = 1000), connected = false).loadMessage()
        wr {
            recording.errors.isNotEmpty().assertTrue()
        }
        (recording.errors.first() is NoInternetConnectionException).assertTrue()
    }

    @Test
    fun aFailedLoadWhileOnlineCallsOnErrorWithRenderingApp() = runBlocking {
        val missingNotice = testDidomiConfig.copy(localConfigurationPath = "missing_notice.json")
        make(spConfig = spConfig(missingNotice, messageTimeout = 1000), connected = true).loadMessage()
        wr {
            recording.errors.isNotEmpty().assertTrue()
        }
        (recording.errors.first() is RenderingAppException).assertTrue()
    }
}
