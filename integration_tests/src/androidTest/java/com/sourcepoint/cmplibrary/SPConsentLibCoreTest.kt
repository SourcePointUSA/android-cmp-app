package com.sourcepoint.cmplibrary

import android.app.Activity
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.uitestutil.assertEquals
import com.example.uitestutil.assertNull
import com.example.uitestutil.assertTrue
import com.example.uitestutil.wr
import com.sourcepoint.cmplibrary.exception.RenderingAppException
import com.sourcepoint.cmplibrary.integrations.didomi.DidomiConfig
import com.sourcepoint.cmplibrary.integrations.didomi.DidomiClientBinding
import com.sourcepoint.cmplibrary.integrations.didomi.DidomiIntegration
import com.sourcepoint.cmplibrary.model.PMTab
import com.sourcepoint.cmplibrary.model.exposed.MessageType
import com.sourcepoint.cmplibrary.model.exposed.SPConsents
import com.sourcepoint.cmplibrary.util.clearAllData
import com.sourcepoint.cmplibrary.util.userConsents
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import java.lang.ref.WeakReference
import kotlin.concurrent.thread

// Consent collection and UI are handled by Didomi, so what's covered here is what SpConsentLibMobileCore does on its own.
// The integration is never initialized, so Didomi is not ready and nothing here depends on the network.
// Flows that need Didomi's UI belong in the sample app's UI tests.
@RunWith(AndroidJUnit4::class)
class SPConsentLibCoreTest {
    private val recording = RecordingSpClient()
    private val spClient = recording.client
    private val context = InstrumentationRegistry.getInstrumentation().context
    private var consentLib: SpConsentLib? = null

    private fun getConsentLib(client: SpClient = spClient): SpConsentLib = SpConsentLibMobileCore(
        activity = null,
        context = context,
        spClient = client,
        didomiIntegration = DidomiIntegration.obtain(),
        binding = DidomiClientBinding(DidomiConfig(apiKey = "test-api-key"), client),
    ).also { consentLib = it }

    @After
    fun tearDown() {
        consentLib?.dispose()
    }

    @Test
    fun loadMessageCallsOnErrorIfThereIsNoActivity() = runBlocking<Unit> {
        getConsentLib().loadMessage()
        wr {
            verify(exactly = 0) { spClient.onUIReady(any()) }
            recording.errors.size.assertEquals(1)
            (recording.errors.single() is RenderingAppException).assertTrue()
            recording.errors.single().description.assertEquals("Activity not available for Didomi integration")
        }
    }

    @Test
    fun loadPrivacyManagerCallsOnErrorIfThereIsNoActivity() = runBlocking<Unit> {
        getConsentLib().loadPrivacyManager()
        wr {
            verify(exactly = 0) { spClient.onUIReady(any()) }
            recording.errors.size.assertEquals(1)
            (recording.errors.single() is RenderingAppException).assertTrue()
            recording.errors.single().description.assertEquals("Activity not available for Didomi integration")
        }
    }

    @Test
    fun loadPrivacyManagerOpensDidomiPreferencesInTheActivity() {
        val (lib, didomi, activity) = consentLibWithMockedDidomi()
        lib.loadPrivacyManager()
        verify(exactly = 1) { didomi.showPrivacyManager(any(), activity) }
        recording.errors.isEmpty().assertTrue()
    }

    // Every deprecated overload keeps working and ends up in the no-argument one
    @Suppress("DEPRECATION")
    @Test
    fun deprecatedLoadPrivacyManagerOverloadsOpenDidomiPreferences() {
        val (lib, didomi, activity) = consentLibWithMockedDidomi()
        lib.loadPrivacyManager("123")
        lib.loadPrivacyManager("123", PMTab.PURPOSES)
        lib.loadPrivacyManager("123", PMTab.PURPOSES, true)
        lib.loadPrivacyManager("123", MessageType.OTT)
        lib.loadPrivacyManager("123", PMTab.FEATURES, MessageType.MOBILE)
        lib.loadPrivacyManager("123", PMTab.PURPOSES, false, MessageType.OTT)
        verify(exactly = 6) { didomi.showPrivacyManager(any(), activity) }
    }

    @Suppress("DEPRECATION")
    @Test
    fun deprecatedLoadPrivacyManagerOverloadsCallOnErrorIfThereIsNoActivity() = runBlocking<Unit> {
        getConsentLib().loadPrivacyManager("123", PMTab.PURPOSES)
        wr {
            recording.errors.size.assertEquals(1)
            recording.errors.single().description.assertEquals("Activity not available for Didomi integration")
        }
    }

    private fun consentLibWithMockedDidomi(): Triple<SpConsentLib, DidomiIntegration, Activity> {
        val didomi = mockk<DidomiIntegration>(relaxed = true)
        val activity = plainActivity()
        val lib = SpConsentLibMobileCore(
            activity = WeakReference(activity),
            context = context,
            spClient = spClient,
            didomiIntegration = didomi,
            binding = DidomiClientBinding(DidomiConfig(apiKey = "test-api-key"), spClient),
        )
        return Triple(lib, didomi, activity)
    }

    @Test
    fun rejectAllCallsOnErrorWhenDidomiIsNotReady() = runBlocking<Unit> {
        getConsentLib().rejectAll()
        wr {
            recording.errors.size.assertEquals(1)
            (recording.errors.single() is RenderingAppException).assertTrue()
            recording.errors.single().description.contains("not ready").assertTrue()
        }
        verify(exactly = 0) { spClient.onConsentReady(any()) }
    }

    @Test
    fun customConsentGDPRCallsOnErrorWhenDidomiIsNotReady() = runBlocking<Unit> {
        var succeeded = false
        getConsentLib().customConsentGDPR(listOf("vendor"), listOf("purpose"), emptyList()) { succeeded = true }
        wr {
            recording.errors.size.assertEquals(1)
            recording.errors.single().description.contains("customConsentGDPR").assertTrue()
            recording.errors.single().description.contains("not ready").assertTrue()
        }
        succeeded.assertEquals(false)
    }

    @Test
    fun deleteCustomConsentToCallsOnErrorWhenDidomiIsNotReady() = runBlocking<Unit> {
        var succeeded = false
        getConsentLib().deleteCustomConsentTo(listOf("vendor"), emptyList(), emptyList()) { succeeded = true }
        wr {
            recording.errors.size.assertEquals(1)
            recording.errors.single().description.contains("deleteCustomConsentTo").assertTrue()
        }
        succeeded.assertEquals(false)
    }

    @Test
    fun callsAfterDisposeCallOnErrorInsteadOfBeingSilent() = runBlocking<Unit> {
        val lib = getConsentLib()
        lib.dispose()
        lib.rejectAll()
        lib.dismissMessage()
        wr {
            recording.errors.size.assertEquals(2)
            recording.errors.all { it.description.contains("disposed") }.assertTrue()
        }
    }

    @Test
    fun aSecondLibraryDoesNotDisableTheFirstOne() = runBlocking<Unit> {
        val first = getConsentLib()
        val secondRecording = RecordingSpClient()
        val second = SpConsentLibMobileCore(
            activity = null,
            context = context,
            spClient = secondRecording.client,
            didomiIntegration = DidomiIntegration.obtain(),
            binding = DidomiClientBinding(DidomiConfig(apiKey = "test-api-key"), secondRecording.client),
        )
        second.rejectAll()
        wr { secondRecording.errors.size.assertEquals(1) }
        recording.errors.size.assertEquals(0)

        // The older library still works, and its answers go to its own client
        first.rejectAll()
        wr { recording.errors.size.assertEquals(1) }
        secondRecording.errors.size.assertEquals(1)

        // Disposing one does not touch the other
        second.dispose()
        first.rejectAll()
        wr { recording.errors.size.assertEquals(2) }
        recording.errors.all { it.description.contains("not ready") }.assertTrue()
        second.rejectAll()
        wr { secondRecording.errors.size.assertEquals(2) }
        secondRecording.errors.last().description.contains("disposed").assertTrue()
    }

    @Test
    fun clearLocalDataBeforeDidomiIsReadyReportsNothing() = runBlocking<Unit> {
        getConsentLib().clearLocalData()
        // Nothing is reported for it, give an error that would come late a chance to show up
        delay(1000)
        recording.errors.isEmpty().assertTrue()
    }

    @Test
    fun userConsentsHasNoCampaignsBeforeDidomiIsReady() {
        userConsents().assertEquals(SPConsents())
        userConsents().gdpr.assertNull()
    }

    @Test
    fun clearAllDataRemovesIabKeysFromAnyThread() {
        val application = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val prefs = application.getSharedPreferences("${application.packageName}_preferences", android.content.Context.MODE_PRIVATE)
        prefs.edit()
            .putString("IABTCF_TCString", "tc")
            .putString("IABGPP_HDR_GppString", "gpp")
            .putString("IABUSPrivacy_String", "1---")
            .putString("unrelated", "kept")
            .commit()

        var failure: Throwable? = null
        thread { runCatching { @Suppress("DEPRECATION") clearAllData(application) }.onFailure { failure = it } }.join()

        failure.assertNull()
        prefs.contains("IABTCF_TCString").assertEquals(false)
        prefs.contains("IABGPP_HDR_GppString").assertEquals(false)
        prefs.contains("IABUSPrivacy_String").assertEquals(false)
        prefs.getString("unrelated", null).assertEquals("kept")
        prefs.edit().remove("unrelated").commit()
    }
}
