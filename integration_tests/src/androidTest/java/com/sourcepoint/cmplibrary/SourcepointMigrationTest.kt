package com.sourcepoint.cmplibrary

import android.content.Context
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.FragmentActivity
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sourcepoint.cmplibrary.SourcepointStateFixtures.EXPIRED_DATE
import com.sourcepoint.cmplibrary.SourcepointStateFixtures.GDPR_UUID
import com.sourcepoint.cmplibrary.SourcepointStateFixtures.GDPR_VENDORS
import com.sourcepoint.cmplibrary.SourcepointStateFixtures.GLOBAL_CMP_UUID
import com.sourcepoint.cmplibrary.SourcepointStateFixtures.USNAT_UUID
import com.sourcepoint.cmplibrary.SourcepointStateFixtures.US_CATEGORY_IDS
import com.sourcepoint.cmplibrary.SourcepointStateFixtures.US_VENDORS
import com.sourcepoint.cmplibrary.SourcepointStateFixtures.daysAgo
import com.sourcepoint.cmplibrary.creation.config
import com.sourcepoint.cmplibrary.creation.makeConsentLib
import com.sourcepoint.cmplibrary.integrations.didomi.DidomiConfig
import com.sourcepoint.cmplibrary.model.exposed.Consentable
import com.sourcepoint.cmplibrary.model.exposed.SPConsents
import io.mockk.every
import io.mockk.mockk
import kotlinx.datetime.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Migration of the consent of the previous Sourcepoint SDK (the `sp.state` entry of the default SharedPreferences) by
 * Didomi's SDK while it initializes. The state is written by hand before the library is created, nothing here needs the
 * network (Didomi runs from the sample app's local configurations).
 *
 * A consent that has not expired is migrated: no notice, `onConsentReady` and `onSpFinished` right away, the creation date
 * is kept and the user gets a new uuid. An expired one is ignored (`Migrated Sourcepoint consent for regulation ... is not
 * valid, ignoring it` in the Didomi log) so the notice is shown again.
 *
 * Mirrors the iOS `SPDidomiMigrationSpec`. Every test runs in a fresh process with clean app data (test orchestrator).
 */
@RunWith(AndroidJUnit4::class)
class SourcepointMigrationTest {
    private val uiReady = CountDownLatch(1)
    private val consentReady = CountDownLatch(1)
    private val finished = CountDownLatch(1)
    private val consentReadyCalls = AtomicInteger()
    private val finishedCalls = AtomicInteger()
    private val uiReadyCalls = AtomicInteger()
    private val consentReadyValue = AtomicReference<SPConsents?>()
    private val finishedValue = AtomicReference<SPConsents?>()
    private val errors = CopyOnWriteArrayList<Throwable>()

    private val client: SpClient = mockk<SpClient>(relaxed = true).also {
        every { it.onUIReady(any()) } answers {
            uiReadyCalls.incrementAndGet()
            (firstArg<View>().context as FragmentActivity).addContentView(firstArg(), ViewGroup.LayoutParams(-1, -1))
            uiReady.countDown()
        }
        every { it.onConsentReady(any<SPConsents>()) } answers {
            consentReadyValue.set(firstArg())
            consentReadyCalls.incrementAndGet()
            consentReady.countDown()
        }
        every { it.onSpFinished(any<SPConsents>()) } answers {
            finishedValue.set(firstArg())
            finishedCalls.incrementAndGet()
            finished.countDown()
        }
        every { it.onError(any()) } answers { errors += firstArg<Throwable>() }
    }

    /** Seeds [spState] before the library (and so Didomi) exists, then loads the message with the sample app's local [configFile]. */
    private fun load(spState: String, configFile: String) {
        // The default SharedPreferences of the app, where Didomi reads `sp.state`
        val preferences = targetApplication.getSharedPreferences("${targetApplication.packageName}_preferences", Context.MODE_PRIVATE)
        check(preferences.edit().putString("sp.state", spState).commit())
        ActivityScenario.launch(NoticeTestActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val spConfig = config {
                    addDidomiConfig(
                        DidomiConfig(
                            // The sample app's key: Didomi rejects a made-up one
                            apiKey = "eea5ad63-29d4-4552-9dac-2edebe1fe518",
                            localConfigurationPath = configFile,
                            disableDidomiRemoteConfig = true
                        )
                    )
                }
                makeConsentLib(spConfig, activity, client).loadMessage()
            }
            // Either the migrated consent is reported or the notice is shown
            val deadline = System.currentTimeMillis() + 60_000
            while (System.currentTimeMillis() < deadline && uiReady.count > 0 && finished.count > 0) Thread.sleep(100)
            // A grace period to catch a notice that would be shown after the consent
            Thread.sleep(3000)
        }
    }

    private fun assertMigrated() {
        assertEquals("onConsentReady once. Errors: $errors", 1, consentReadyCalls.get())
        assertEquals("onSpFinished once. Errors: $errors", 1, finishedCalls.get())
        assertEquals("no notice for a migrated consent", 0, uiReadyCalls.get())
        assertTrue("no errors: $errors", errors.isEmpty())
        assertEquals("both callbacks report the same consent", consentReadyValue.get(), finishedValue.get())
    }

    private fun assertNoticeShown() {
        assertEquals("the notice is shown again. Errors: $errors", 1, uiReadyCalls.get())
        assertEquals("no consent was reported", 0, consentReadyCalls.get())
        assertEquals(0, finishedCalls.get())
    }

    private fun assertCreatedAround(expectedIso: String, actualIso: String?) {
        assertNotNull("dateCreated", actualIso)
        val delta = Math.abs(Instant.parse(expectedIso).toEpochMilliseconds() - Instant.parse(actualIso!!).toEpochMilliseconds())
        assertTrue("dateCreated $actualIso is not the seeded $expectedIso", delta <= 1000)
    }

    // region GDPR

    @Test
    fun validGdprConsentAcceptAllIsMigratedWithoutNotice() {
        val created = daysAgo(1)
        load(SourcepointStateFixtures.state(SourcepointStateFixtures.gdpr(acceptAll = true, dateCreated = created)), GDPR_CONFIG)
        assertMigrated()

        val consents = finishedValue.get()!!
        assertNull(consents.usNat)
        assertNull(consents.ccpa)
        val gdpr = consents.gdpr!!.consent
        assertTrue(gdpr.applies)
        assertCreatedAround(created, gdpr.dateCreated)
        assertNotNull(gdpr.uuid)
        assertNotEquals("Didomi issues its own user id", GDPR_UUID, gdpr.uuid)
        assertEquals(GDPR_VENDORS, gdpr.grants.keys)
        assertTrue("every vendor is granted", gdpr.grants.values.all { it.granted })
        assertTrue("every purpose is granted", gdpr.grants.values.flatMap { it.purposeGrants.values }.all { it })
        assertEquals(GDPR_VENDORS, gdpr.acceptedVendors.toSet())
        assertTrue(gdpr.consentStatus!!.consentedAll!!)
        assertFalse(gdpr.consentStatus!!.rejectedAny!!)
    }

    @Test
    fun validGdprConsentRejectAllIsMigratedWithoutNotice() {
        val created = daysAgo(2)
        load(SourcepointStateFixtures.state(SourcepointStateFixtures.gdpr(acceptAll = false, dateCreated = created)), GDPR_CONFIG)
        assertMigrated()

        val gdpr = finishedValue.get()!!.gdpr!!.consent
        assertCreatedAround(created, gdpr.dateCreated)
        assertNotEquals(GDPR_UUID, gdpr.uuid)
        assertEquals(GDPR_VENDORS, gdpr.grants.keys)
        assertTrue("every vendor is rejected", gdpr.grants.values.none { it.granted })
        assertTrue("every purpose is rejected", gdpr.grants.values.flatMap { it.purposeGrants.values }.none { it })
        assertTrue(gdpr.acceptedVendors.isEmpty())
        assertTrue(gdpr.acceptedCategories.isNullOrEmpty())
        assertTrue(gdpr.consentStatus!!.rejectedAny!!)
        assertFalse(gdpr.consentStatus!!.consentedAll!!)
    }

    @Test
    fun expiredGdprConsentIsIgnoredAndTheNoticeIsShown() {
        load(SourcepointStateFixtures.state(SourcepointStateFixtures.gdpr(acceptAll = true, dateCreated = EXPIRED_DATE)), GDPR_CONFIG)
        assertNoticeShown()
    }

    // endregion

    // region US state (USNAT)

    @Test
    fun validUsNatConsentAcceptAllIsMigratedWithoutNotice() {
        val created = daysAgo(1)
        load(SourcepointStateFixtures.state(SourcepointStateFixtures.usNat(consented = true, dateCreated = created)), USNAT_CONFIG)
        assertMigrated()

        val consents = finishedValue.get()!!
        assertNull(consents.gdpr?.consent?.takeIf { it.consentStatus?.hasConsentData == true })
        val usNat = consents.usNat!!.consent
        assertTrue(usNat.applies)
        assertCreatedAround(created, usNat.dateCreated)
        assertNotNull(usNat.uuid)
        assertNotEquals(USNAT_UUID, usNat.uuid)
        assertEquals(US_VENDORS, usNat.vendors!!.ids())
        assertEquals(US_CATEGORY_IDS, usNat.categories!!.ids())
        assertTrue((usNat.vendors!! + usNat.categories!!).all { it.consented })
        assertTrue(usNat.statuses.hasConsentData == true)
        assertTrue(usNat.statuses.consentedToAll == true)
        assertFalse(usNat.statuses.rejectedAny == true)
    }

    @Test
    fun validUsNatConsentRejectAllIsMigratedWithoutNotice() {
        val created = daysAgo(3)
        load(SourcepointStateFixtures.state(SourcepointStateFixtures.usNat(consented = false, dateCreated = created)), USNAT_CONFIG)
        assertMigrated()

        val usNat = finishedValue.get()!!.usNat!!.consent
        assertCreatedAround(created, usNat.dateCreated)
        assertNotEquals(USNAT_UUID, usNat.uuid)
        assertEquals(US_VENDORS, usNat.vendors!!.ids())
        assertEquals(US_CATEGORY_IDS, usNat.categories!!.ids())
        assertTrue((usNat.vendors!! + usNat.categories!!).none { it.consented })
        assertTrue(usNat.statuses.rejectedAny == true)
        assertFalse(usNat.statuses.consentedToAll == true)
    }

    @Test
    fun expiredUsNatConsentIsIgnoredAndTheNoticeIsShown() {
        load(SourcepointStateFixtures.state(SourcepointStateFixtures.usNat(consented = true, dateCreated = EXPIRED_DATE)), USNAT_CONFIG)
        assertNoticeShown()
    }

    // endregion

    // region Mixed campaigns: the state of an app that used several regulations

    private fun mixedState(gdprCreated: String, usNatCreated: String) = SourcepointStateFixtures.state(
        SourcepointStateFixtures.gdpr(acceptAll = true, dateCreated = gdprCreated),
        SourcepointStateFixtures.ccpa(rejectedAll = true, dateCreated = gdprCreated),
        SourcepointStateFixtures.usNat(consented = false, dateCreated = usNatCreated)
    )

    @Test
    fun mixedStateWithAGdprConfigMigratesOnlyTheGdprCampaign() {
        val gdprCreated = daysAgo(1)
        load(mixedState(gdprCreated, usNatCreated = daysAgo(5)), GDPR_CONFIG)
        assertMigrated()

        val consents = finishedValue.get()!!
        assertCreatedAround(gdprCreated, consents.gdpr!!.consent.dateCreated)
        assertEquals(GDPR_VENDORS, consents.gdpr!!.consent.acceptedVendors.toSet())
        assertNull("USNAT is not part of a GDPR configuration", consents.usNat)
        assertNull(consents.ccpa)
    }

    @Test
    fun mixedStateWithAUsConfigMigratesOnlyTheUsNatCampaign() {
        val usNatCreated = daysAgo(5)
        load(mixedState(gdprCreated = daysAgo(1), usNatCreated = usNatCreated), USNAT_CONFIG)
        assertMigrated()

        val consents = finishedValue.get()!!
        assertCreatedAround(usNatCreated, consents.usNat!!.consent.dateCreated)
        assertTrue("rejected, as in the state", (consents.usNat!!.consent.vendors!!).none { it.consented })
        assertNull(consents.ccpa)
        assertNull(consents.globalcmp)
    }

    @Test
    fun anExpiredCampaignIsNotRescuedByAValidOneOfAnotherRegulation() {
        // GDPR expired, USNAT valid: a GDPR configuration only looks at the GDPR campaign
        load(mixedState(gdprCreated = EXPIRED_DATE, usNatCreated = daysAgo(1)), GDPR_CONFIG)
        assertNoticeShown()
    }

    @Test
    fun stateWithoutTheCampaignOfTheConfigurationShowsTheNotice() {
        // Only a US consent exists, the configuration is GDPR
        load(SourcepointStateFixtures.state(SourcepointStateFixtures.usNat(consented = true, dateCreated = daysAgo(1))), GDPR_CONFIG)
        assertNoticeShown()
    }

    // endregion

    // region Global CMP

    // Didomi 2.99.1 has no Global CMP fallback in its Sourcepoint migration (the sources of the artifact never read `globalcmp`):
    // the state is not migrated and the notice is shown. The test is the expected behavior once Didomi ships the fallback.
    @Ignore("Needs a Didomi SDK with the Global CMP fallback in SourcepointMigrationServiceImpl (absent in 2.99.1)")
    @Test
    fun validGlobalCmpOnlyStateIsMigratedForAGdprConfigurationWithoutAFramework() {
        val created = daysAgo(1)
        load(SourcepointStateFixtures.state(SourcepointStateFixtures.globalCmp(consented = true, dateCreated = created)), GDPR_CONFIG)
        assertMigrated()

        val globalCmp = finishedValue.get()!!.globalcmp!!.consent
        assertCreatedAround(created, globalCmp.dateCreated)
        assertNotEquals(GLOBAL_CMP_UUID, globalCmp.uuid)
        assertTrue(globalCmp.statuses.consentedToAny == true)
    }

    // endregion

    // region Expiry boundary

    // Didomi's default consent duration is 366 days (`app.consentDuration` is not set in the sample configurations)

    @Test
    fun aConsentJustInsideTheConsentDurationIsMigrated() {
        load(SourcepointStateFixtures.state(SourcepointStateFixtures.gdpr(acceptAll = true, dateCreated = daysAgo(DURATION_DAYS - 1))), GDPR_CONFIG)
        assertMigrated()
    }

    @Test
    fun aConsentJustOutsideTheConsentDurationIsIgnored() {
        load(SourcepointStateFixtures.state(SourcepointStateFixtures.gdpr(acceptAll = true, dateCreated = daysAgo(DURATION_DAYS + 1))), GDPR_CONFIG)
        assertNoticeShown()
    }

    // endregion

    private fun List<Consentable>.ids() = map { it.id }.toSet()

    private companion object {
        const val GDPR_CONFIG = "didomi_config_gdpr.json"
        const val USNAT_CONFIG = "didomi_config_usnat.json"
        const val DURATION_DAYS = 366L
    }
}
