package com.sourcepoint.cmplibrary

import com.example.uitestutil.assertEquals
import com.example.uitestutil.assertTrue
import com.example.uitestutil.wr
import com.sourcepoint.cmplibrary.integrations.didomi.DidomiClientBinding
import com.sourcepoint.cmplibrary.integrations.didomi.DidomiIntegration
import com.sourcepoint.cmplibrary.model.exposed.GDPRPurposeGrants
import com.sourcepoint.cmplibrary.model.exposed.SPConsents
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * customConsentGDPR / deleteCustomConsentTo against the vendors and purposes of the local test notice, with a real
 * Application so that Didomi gets ready. Each vendor and purpose has a Didomi id and a Sourcepoint id (namespaces.sp):
 * vendor-1/2 and purpose-1/2 are plain; vendor-3 and purpose-3 have a Didomi id equal to the Sourcepoint id of
 * vendor-1 and purpose-1, so that an id matching both an Sp id and a Didomi id of different entities is covered.
 * Didomi is a process-wide singleton: the orchestrator gives every test a fresh process.
 */
@RunWith(AndroidJUnit4::class)
class CustomConsentTest {
    // Didomi only accepts an API key that is a UUID, the notice itself is the local one
    private val readyDidomiConfig = testDidomiConfig.copy(apiKey = "00000000-0000-4000-8000-000000000000")
    private val recording = RecordingSpClient()
    private lateinit var integration: DidomiIntegration
    private lateinit var binding: DidomiClientBinding

    @Before
    fun setUp() = runBlocking {
        binding = DidomiClientBinding(readyDidomiConfig, recording.client)
        integration = DidomiIntegration.obtain()
        integration.attach(binding, targetApplication)
        // An empty call changes nothing and succeeds only when the integration is ready: it is the readiness probe
        wr(delay = 500, times = 60) {
            recording.errors.clear()
            call(grant = true).first.assertTrue()
        }
        recording.errors.clear()
    }

    @After
    fun tearDown() {
        integration.release(binding)
    }

    /** @return whether [success] was called, and the consent it was called with. */
    private fun call(
        grant: Boolean,
        vendors: List<String> = emptyList(),
        categories: List<String> = emptyList(),
        legInt: List<String> = emptyList(),
    ): Pair<Boolean, SPConsents?> {
        val done = CountDownLatch(1)
        var consent: SPConsents? = null
        var succeeded = false
        val callback = { c: SPConsents? -> consent = c; succeeded = true; done.countDown() }
        if (grant) integration.customConsentGDPR(binding, vendors, categories, legInt, callback)
        else integration.deleteCustomConsentTo(binding, vendors, categories, legInt, callback)
        // Failures are reported to onError only: give them a moment to arrive
        done.await(4, TimeUnit.SECONDS)
        return succeeded to consent
    }

    private fun grants(consent: SPConsents?): Map<String, GDPRPurposeGrants> =
        consent!!.gdpr!!.consent.grants

    private fun granted(consent: SPConsents?, vendor: String) = grants(consent)[vendor]?.granted == true

    private fun errorDescriptions() = recording.errors.map { it.description }

    @Test
    fun aSourcepointIdIsAppliedAndRevoked() {
        val (ok, consent) = call(true, vendors = listOf("sp-vendor-1"), categories = listOf("sp-purpose-1"))
        ok.assertTrue()
        recording.errors.size.assertEquals(0)
        granted(consent, "sp-vendor-1").assertTrue()
        grants(consent)["sp-vendor-1"]!!.purposeGrants["sp-purpose-1"].assertEquals(true)
        granted(consent, "sp-vendor-2").assertEquals(false)
        consent!!.gdpr!!.consent.acceptedCategories.assertEquals(listOf("sp-purpose-1"))
        // Only Sourcepoint ids are reported
        grants(consent).keys.any { it.startsWith("didomi-") }.assertEquals(false)

        val (revoked, after) = call(false, vendors = listOf("sp-vendor-1"), categories = listOf("sp-purpose-1"))
        revoked.assertTrue()
        recording.errors.size.assertEquals(0)
        granted(after, "sp-vendor-1").assertEquals(false)
        after!!.gdpr!!.consent.acceptedCategories.orEmpty().assertEquals(emptyList())
    }

    @Test
    fun aDidomiIdIsAppliedAndRevoked() {
        val (ok, consent) = call(true, vendors = listOf("didomi-vendor-2"), categories = listOf("didomi-purpose-2"))
        ok.assertTrue()
        recording.errors.size.assertEquals(0)
        // Reported under the Sourcepoint ids
        granted(consent, "sp-vendor-2").assertTrue()
        grants(consent)["sp-vendor-2"]!!.purposeGrants["sp-purpose-2"].assertEquals(true)
        granted(consent, "sp-vendor-1").assertEquals(false)

        val (revoked, after) = call(false, vendors = listOf("didomi-vendor-2"), categories = listOf("didomi-purpose-2"))
        revoked.assertTrue()
        granted(after, "sp-vendor-2").assertEquals(false)
    }

    @Test
    fun onlyUnknownIdsChangeNothingAndAreReported() {
        val (ok, _) = call(true, vendors = listOf("nope-vendor"), categories = listOf("nope-purpose"))
        ok.assertEquals(false)
        val errors = errorDescriptions()
        errors.size.assertEquals(1)
        errors.single().contains("nope-vendor").assertTrue()
        errors.single().contains("nope-purpose").assertTrue()
        integration.getUserConsents().gdpr!!.consent.grants.values.any { it.granted }.assertEquals(false)
    }

    @Test
    fun aMixAppliesTheKnownIdsAndReportsOnlyTheUnknownOnes() {
        val (ok, consent) = call(
            true,
            vendors = listOf("sp-vendor-1", "didomi-vendor-2", "nope-vendor"),
            categories = listOf("sp-purpose-1", "didomi-purpose-2", "nope-purpose"),
        )
        ok.assertTrue()
        // Didomi keeps a vendor enabled only when it has an enabled purpose, so the mix names the purposes too
        granted(consent, "sp-vendor-1").assertTrue()
        granted(consent, "sp-vendor-2").assertTrue()
        grants(consent)["sp-vendor-2"]!!.purposeGrants["sp-purpose-2"].assertEquals(true)
        val errors = errorDescriptions()
        errors.size.assertEquals(1)
        errors.single().contains("nope-vendor").assertTrue()
        errors.single().contains("nope-purpose").assertTrue()
        listOf("sp-vendor-1", "didomi-vendor-2", "sp-purpose-1", "didomi-purpose-2").any { errors.single().contains(it) }.assertEquals(false)

        recording.errors.clear()
        val (revoked, after) = call(
            false,
            vendors = listOf("sp-vendor-1", "didomi-vendor-2", "nope-vendor"),
            categories = listOf("sp-purpose-1", "didomi-purpose-2", "nope-purpose"),
        )
        revoked.assertTrue()
        granted(after, "sp-vendor-1").assertEquals(false)
        granted(after, "sp-vendor-2").assertEquals(false)
        errorDescriptions().size.assertEquals(1)
    }

    @Test
    fun aSourcepointIdWinsOverTheDidomiIdOfAnotherEntity() {
        // "sp-vendor-1" is the Sourcepoint id of vendor-1 and the Didomi id of vendor-3: vendor-1 is the one changed
        val (ok, consent) = call(true, vendors = listOf("sp-vendor-1"), categories = listOf("sp-purpose-1"))
        ok.assertTrue()
        recording.errors.size.assertEquals(0)
        granted(consent, "sp-vendor-1").assertTrue()
        granted(consent, "sp-vendor-3").assertEquals(false)
        grants(consent)["sp-vendor-1"]!!.purposeGrants["sp-purpose-1"].assertEquals(true)
        grants(consent)["sp-vendor-3"]?.purposeGrants?.get("sp-purpose-3").assertEquals(false)
    }
}
