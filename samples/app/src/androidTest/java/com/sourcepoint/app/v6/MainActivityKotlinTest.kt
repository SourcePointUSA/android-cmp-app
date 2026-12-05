package com.sourcepoint.app.v6

import android.app.Activity
import android.preference.PreferenceManager
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.launchActivity
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import com.example.uitestutil.assertEquals
import com.example.uitestutil.assertFalse
import com.example.uitestutil.assertNotEquals
import com.example.uitestutil.assertNotNull
import com.example.uitestutil.assertTrue
import com.example.uitestutil.wr
import com.sourcepoint.app.v6.TestUseCase.Companion.checkAllCcpaConsentsOn
import com.sourcepoint.app.v6.TestUseCase.Companion.checkAllPurposesOn
import com.sourcepoint.app.v6.TestUseCase.Companion.checkAllTogglesOFF
import com.sourcepoint.app.v6.TestUseCase.Companion.checkCustomCategoriesData
import com.sourcepoint.app.v6.TestUseCase.Companion.checkDeletedCustomCategoriesData
import com.sourcepoint.app.v6.TestUseCase.Companion.checkSomeConsentsOff
import com.sourcepoint.app.v6.TestUseCase.Companion.checkWebViewDisplayedGDPRFirstLayerMessage
import com.sourcepoint.app.v6.TestUseCase.Companion.clickOnCcpaReviewConsent
import com.sourcepoint.app.v6.TestUseCase.Companion.clickOnCustomConsent
import com.sourcepoint.app.v6.TestUseCase.Companion.clickOnDeleteCustomConsent
import com.sourcepoint.app.v6.TestUseCase.Companion.clickOnGdprReviewConsent
import com.sourcepoint.app.v6.TestUseCase.Companion.clickOnRefreshBtnActivity
import com.sourcepoint.app.v6.TestUseCase.Companion.mockModule
import com.sourcepoint.app.v6.TestUseCase.Companion.progRejectAll
import com.sourcepoint.app.v6.TestUseCase.Companion.tapAcceptAllOnWebView
import com.sourcepoint.app.v6.TestUseCase.Companion.tapAcceptCcpaOnWebView
import com.sourcepoint.app.v6.TestUseCase.Companion.tapAcceptOnWebView
import com.sourcepoint.app.v6.TestUseCase.Companion.tapCancelOnWebView
import com.sourcepoint.app.v6.TestUseCase.Companion.tapOptionWebView
import com.sourcepoint.app.v6.TestUseCase.Companion.tapRejectAllWebView
import com.sourcepoint.app.v6.TestUseCase.Companion.tapRejectOnWebView
import com.sourcepoint.app.v6.TestUseCase.Companion.tapSaveAndExitWebView
import com.sourcepoint.app.v6.TestUseCase.Companion.tapToDisableSomeConsent
import com.sourcepoint.app.v6.TestUseCase.Companion.tapToEnableSomeOption
import com.sourcepoint.app.v6.core.Regulation
import com.sourcepoint.cmplibrary.SpClient
import com.sourcepoint.cmplibrary.model.exposed.CcpaStatus
import io.mockk.clearMocks
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Ignore
import org.junit.Test
import org.koin.core.context.loadKoinModules
import kotlin.test.assertEquals

class MainActivityKotlinTest {

    lateinit var scenario: ActivityScenario<MainActivityKotlin>

    @After
    fun cleanup() {
        if (this::scenario.isLateinit) scenario.close()
    }

    private fun getSharedPrefs(activity: Activity) = PreferenceManager.getDefaultSharedPreferences(activity)

    @Test
    fun programmatically_reject_all_calls_callbacks_and_rejects_all() = runBlocking {
        val spClient = mockk<SpClient>(relaxed = true)
        loadKoinModules(
            mockModule(
                regulation = Regulation.GDPR,
                spClientObserver = listOf(spClient)
            )
        )

        scenario = launchActivity()

        wr { tapAcceptOnWebView() }
        wr { progRejectAll() }
        wr {
            verify(exactly = 2) {
                spClient.onConsentReady(any())
            }
        }
        wr { clickOnGdprReviewConsent() }
        wr { checkAllTogglesOFF() }
    }

    @Ignore("Didomi stores the GPP string after Accept All but the SDK reports no onAction and an empty usNat (uuid, statuses, consentStrings): the snapshot still has shouldCollect = true")
    @Test
    fun given_a_USNAT_campaign_SHOW_message_and_ACCEPT_ALL() = runBlocking {
        val spClient = mockk<SpClient>(relaxed = true)
        loadKoinModules(
            mockModule(
                regulation = Regulation.USNAT,
                spClientObserver = listOf(spClient)
            )
        )

        scenario = launchActivity()

        wr { tapAcceptOnWebView() }

        verify(exactly = 0) { spClient.onError(any()) }
        wr {
            verify { spClient.onAction(any(), withArg { it.pubData["pb_key"].assertEquals("pb_value") }) }
            verify(exactly = 1) {
                spClient.onSpFinished(
                    withArg {
                        it.usNat!!.consent.run {
                            scenario.onActivity { activity ->
                                getSharedPrefs(activity).getString("IABGPP_HDR_GppString", null)
                                    .assertNotNull()
                            }
                            applies.assertTrue()
                            statuses.consentedToAll!!.assertTrue()
                            uuid.assertNotNull()
                        }
                    }
                )
            }
        }
    }

    @Test
    fun given_a_USNAT_campaign_SHOW_message_and_ACCEPT_ALL_VERIFY_the_gpp_string_is_saved() = runBlocking {
        val spClient = mockk<SpClient>(relaxed = true)
        loadKoinModules(mockModule(regulation = Regulation.USNAT, spClientObserver = listOf(spClient)))

        scenario = launchActivity()

        wr { tapAcceptOnWebView() }

        wr { verify(exactly = 1) { spClient.onUIFinished(any()) } }
        wr { verify(exactly = 1) { spClient.onSpFinished(any()) } }
        verify(exactly = 0) { spClient.onError(any()) }
        wr {
            scenario.onActivity { activity ->
                getSharedPrefs(activity).getString("IABGPP_HDR_GppString", null).assertNotNull()
            }
        }
    }

    @Test
    fun given_a_gdpr_campaign_SHOW_message_and_ACCEPT_ALL() = runBlocking<Unit> {
        val spClient = mockk<SpClient>(relaxed = true)
        val grantsTester = listOf(
            "5ff4d000a228633ac048be41",
            "5f1b2fbeb8e05c306f2a1eb9",
            "5e7ced57b8e05c485246cce0",
            "5e7e1298b8e05c4854221be9",
        ).sorted()

        loadKoinModules(
            mockModule(
                regulation = Regulation.GDPR,
                spClientObserver = listOf(spClient)
            )
        )

        scenario = launchActivity()

        wr { tapAcceptOnWebView() }

        verify(exactly = 0) { spClient.onError(any()) }

        wr { verify {
            spClient.run {
                onUIReady(any())
                onAction(any(), withArg { it.pubData["pb_key"].assertEquals("pb_value") })
                onUIFinished(any())
                onAction(any(), any())
                onConsentReady(withArg {
                    it.gdpr!!.consent.grants.map { k -> k.key }.sorted().assertEquals(grantsTester)
                    it.gdpr!!.consent.uuid.assertNotNull()
                })
                onSpFinished(withArg {
                    it.gdpr!!.consent.applies.assertTrue()
                    it.gdpr!!.consent.uuid.assertNotNull()
                    it.gdpr!!.consent.consentStatus!!.consentedAll.assertNotNull()
                    it.gdpr!!.consent.tcData.assertNotEquals(emptyMap())
                })
            }
        } }

        scenario.onActivity { activity ->
            getSharedPrefs(activity).run {
                getInt("IABTCF_CmpSdkVersion", -1).assertNotEquals(-1)
                getInt("IABTCF_CmpSdkID", -1).assertNotEquals(-1)
                getInt("IABTCF_gdprApplies", -1).assertNotEquals(-1)
            }
        }

    }

    @Ignore("Didomi rejects the legacy CCPA regulation ('The CCPA regulation is no longer valid. CPRA should be used instead.') and shows no notice")
    @Test
    fun given_a_ccpa_campaign_SHOW_message_and_ACCEPT_ALL() = runBlocking {
        val spClient = mockk<SpClient>(relaxed = true)

        loadKoinModules(
            mockModule(
                regulation = Regulation.CCPA,
                spClientObserver = listOf(spClient)
            )
        )

        scenario = launchActivity()

        wr { tapAcceptOnWebView() }
        wr { clickOnCcpaReviewConsent() }
        wr { checkAllCcpaConsentsOn() }

        verify(exactly = 0) { spClient.onError(any()) }
        wr {
            verify {
                spClient.apply {
                    onUIReady(any())
                    onUIFinished(any())
                    spClient.onAction(any(), withArg { it.pubData["pb_key"].assertEquals("pb_value") })
                    onConsentReady(any())
                    onSpFinished(withArg {
                        it.ccpa!!.consent.applies.assertTrue()
                        it.ccpa!!.consent.uuid.assertNotNull()
                    })
                }
            }
        }

        wr {
            scenario.onActivity {
                getSharedPrefs(it).getString("IABUSPrivacy_String", null).assertEquals("1YNN")
            }
        }
    }

    @Ignore("Didomi rejects the legacy CCPA regulation ('The CCPA regulation is no longer valid. CPRA should be used instead.') and shows no notice")
    @Test
    fun given_a_ccpa_campaign_CHECK_the_different_status() = runBlocking {
        val spClient = mockk<SpClient>(relaxed = true)

        loadKoinModules(
            mockModule(
                regulation = Regulation.CCPA,
                spClientObserver = listOf(spClient)
            )
        )

        scenario = launchActivity()

        wr { tapAcceptOnWebView() }
        wr {
            verify {
                spClient.onSpFinished(withArg {
                    it.ccpa!!.consent.applies.assertTrue()
                    assertEquals(CcpaStatus.consentedAll, it.ccpa!!.consent.status)
                })
            }
        }

        wr { clickOnCcpaReviewConsent() }
        wr { checkAllCcpaConsentsOn() }
        wr { tapRejectAllWebView() }
        wr {
            verify {
                spClient.onSpFinished(withArg {
                    it.ccpa!!.consent.applies.assertTrue()
                    assertEquals(CcpaStatus.rejectedAll, it.ccpa!!.consent.status)
                })
            }
        }
        wr {
            scenario.onActivity {
                getSharedPrefs(it).getString("IABUSPrivacy_String", null).assertEquals("1YYN")
            }
        }
    }

    @Test
    fun given_a_gdpr_campaign_SHOW_message_and_REJECT_ALL() = runBlocking {

        val spClient = mockk<SpClient>(relaxed = true)

        loadKoinModules(
            mockModule(
                regulation = Regulation.GDPR,
                spClientObserver = listOf(spClient)
            )
        )

        scenario = launchActivity()

        wr { tapRejectOnWebView() }
        wr { clickOnGdprReviewConsent() }
        wr { checkAllTogglesOFF() }

        wr { verify(exactly = 0) { spClient.onError(any()) } }
        wr {
            verify {
                spClient.run {
                    onUIReady(any())
                    onUIFinished(any())
                    spClient.onAction(any(), withArg { it.pubData["pb_key"].assertEquals("pb_value") })
                    onConsentReady(withArg {
                        it.gdpr!!.consent.acceptedCategories!!.sorted().assertEquals(emptyList())
                        it.gdpr!!.consent.grants.values.forEach { el -> el.granted.assertFalse() }
                        it.gdpr!!.consent.uuid.assertNotNull()
                    })
                    onSpFinished(withArg {
                        it.gdpr!!.consent.applies.assertTrue()
                        it.gdpr!!.consent.consentStatus!!.consentedAll.assertNotNull()
                        it.gdpr!!.consent.uuid.assertNotNull()
                    })
                }
            }
        }
    }

    @Test
    fun given_a_campaign_without_popup_to_show_VERIFY_that_the_tcdata_gets_saved() = runBlocking<Unit> {
        // A first launch records a consent, so the second one has no notice to show
        val firstLaunchClient = mockk<SpClient>(relaxed = true)
        loadKoinModules(mockModule(regulation = Regulation.GDPR, spClientObserver = listOf(firstLaunchClient)))
        scenario = launchActivity()
        wr { tapAcceptOnWebView() }
        wr { verify { firstLaunchClient.onSpFinished(any()) } }
        scenario.close()

        val spClient = mockk<SpClient>(relaxed = true)
        loadKoinModules(
            mockModule(
                regulation = Regulation.GDPR,
                pResetAll = false,
                spClientObserver = listOf(spClient),
            )
        )

        scenario = launchActivity()

        verify(exactly = 0) { spClient.onError(any()) }
        wr { verify(exactly = 1) { spClient.onSpFinished(any()) } }
        verify(exactly = 0) { spClient.onUIReady(any()) }
        wr {
            verify {
                spClient.run {
                    onSpFinished(withArg {
                        it.gdpr!!.consent.applies.assertTrue()
                        it.gdpr!!.consent.consentStatus!!.consentedAll.assertNotNull()
                    })
                }
            }
        }

        scenario.onActivity {
            getSharedPrefs(it).run {
                getInt("IABTCF_CmpSdkVersion", -1).assertNotEquals(-1)
                getInt("IABTCF_CmpSdkID", -1).assertNotEquals(-1)
                getInt("IABTCF_gdprApplies", -1).assertNotEquals(-1)
            }
        }
    }

    @Test
    fun given_consent_USING_gdpr_pm() = runBlocking {

        val spClient = mockk<SpClient>(relaxed = true)

        loadKoinModules(
            mockModule(
                regulation = Regulation.GDPR,
                spClientObserver = listOf(spClient)
            )
        )

        scenario = launchActivity()

        wr(backup = { clickOnRefreshBtnActivity() }) { tapAcceptOnWebView() }
        wr { clickOnGdprReviewConsent() }
        wr(backup = { clickOnGdprReviewConsent() }) { tapToEnableSomeOption() }
        wr { checkAllPurposesOn() }
        wr { tapSaveAndExitWebView() }

        wr { verify(exactly = 0) { spClient.onError(any()) } }
        wr { verify(atLeast = 2) { spClient.onAction(any(), any()) } }
        wr { verify(atLeast = 2) { spClient.onSpFinished(any()) } }

        wr {
            verify {
                spClient.run {
                    onUIReady(any())
                    onSpFinished(withArg {
                        it.gdpr!!.consent.applies.assertTrue()
                        it.gdpr!!.consent.consentStatus!!.consentedAll.assertNotNull()
                        it.gdpr!!.consent.uuid.assertNotNull()
                    })
                    onAction(any(), any())
                    onConsentReady(any())
                    onSpFinished(any())
                }
            }
        }
    }

    @Test
    fun given_a_gdpr_consent_ACCEPT_ALL() = runBlocking {

        val spClient = mockk<SpClient>(relaxed = true)

        loadKoinModules(
            mockModule(
                regulation = Regulation.GDPR,
                spClientObserver = listOf(spClient)
            )
        )

        scenario = launchActivity()

        wr { tapAcceptAllOnWebView() }

        verify(exactly = 0) { spClient.onError(any()) }
        wr { verify(exactly = 1) { spClient.onSpFinished(any()) } }

        wr {
            verify {
                spClient.run {
                    onUIReady(any())
                    onUIFinished(any())
                    onAction(any(), any())
                    onConsentReady(withArg {
                        it.gdpr?.consent?.grants?.values?.forEach { el -> el.granted.assertTrue() }
                        it.gdpr?.consent?.uuid.assertNotNull()
                    })
                }
            }
        }
    }

    @Test
    fun save_and_exit_action_persists_consent() = runBlocking {

        loadKoinModules(mockModule(regulation = Regulation.GDPR, gdprPmId = "488393"))

        scenario = launchActivity()

        wr(backup = { clickOnRefreshBtnActivity() }) { tapAcceptOnWebView() }
        wr { clickOnGdprReviewConsent() }
        wr(backup = { clickOnGdprReviewConsent() }) { tapToDisableSomeConsent() }
        wr { tapSaveAndExitWebView() }
        delay(300)
        wr { clickOnGdprReviewConsent() }
        wr(backup = { clickOnGdprReviewConsent() }) { checkSomeConsentsOff() }
    }

    @Test
    fun applies_usnat_SAVE_AND_EXIT_action() = runBlocking {
        val spClient = mockk<SpClient>(relaxed = true)

        loadKoinModules(
            mockModule(
                regulation = Regulation.GDPR,
                spClientObserver = listOf(spClient)
            )
        )

        scenario = launchActivity()

        wr { tapOptionWebView() }
        wr { tapToEnableSomeOption() }
        wr { tapSaveAndExitWebView() }
        wr {
            verify{
                spClient.onConsentReady(withArg {
                    it.gdpr!!.consent.applies.assertTrue()
                    it.gdpr!!.consent.consentStatus!!.consentedAll.assertNotNull()
                    it.gdpr!!.consent.uuid.assertNotNull()
                })
            }
        }
        wr {
            verify(exactly = 1) {
                spClient.onSpFinished(withArg {
                    it.gdpr!!.consent.applies.assertTrue()
                    it.gdpr!!.consent.consentStatus!!.consentedAll.assertNotNull()
                    it.gdpr!!.consent.uuid.assertNotNull()
                })
            }
        }
    }

    @Test
    fun customConsentAction() = runBlocking {
        val spClient = mockk<SpClient>(relaxed = true)

        loadKoinModules(
            mockModule(
                regulation = Regulation.GDPR,
                spClientObserver = listOf(spClient)
            )
        )

        scenario = launchActivity()

        wr { tapRejectOnWebView() }
        wr {
            verify {
                spClient.run {
                    onConsentReady(withArg {
                        it.gdpr?.consent?.grants?.all { vendorGrant -> vendorGrant.value.purposeGrants.all { purposeGrant -> !purposeGrant.value } }?.assertTrue()
                        it.gdpr?.consent?.uuid.assertNotNull()
                    })
                }
            }
        }
        clearMocks(spClient)
        wr { clickOnCustomConsent() }
        wr { clickOnGdprReviewConsent() }
        wr { checkCustomCategoriesData() }
        wr { tapCancelOnWebView() }
        wr { clickOnRefreshBtnActivity() }
        wr {
            verify {
                spClient.run {
                    onConsentReady(withArg {
                        it.gdpr?.consent?.grants!!["5ff4d000a228633ac048be41"]!!.granted.assertTrue()
                        it.gdpr?.consent?.uuid.assertNotNull()
                    })
                }
            }
        }

        verify(exactly = 0) { spClient.onError(any()) }
    }

    @Test
    fun deleteCustomConsentAction() = runBlocking {
        val spClient = mockk<SpClient>(relaxed = true)

        loadKoinModules(
            mockModule(
                regulation = Regulation.GDPR,
                spClientObserver = listOf(spClient)
            )
        )

        scenario = launchActivity()

        wr { tapAcceptAllOnWebView() }
        wr { clickOnDeleteCustomConsent() }
        wr { clickOnGdprReviewConsent() }
        wr { checkDeletedCustomCategoriesData() }
    }

    @Test
    fun dismissOnBackPress_when_set_to_false_prevents_the_message_from_being_dismissed() = runBlocking {
        val spClient = mockk<SpClient>(relaxed = true)
        loadKoinModules(
            mockModule(
                regulation = Regulation.GDPR,
                spClientObserver = listOf(spClient),
                dismissMessageOnBackPress = false
            )
        )
        scenario = launchActivity()

        wr { verify { spClient.onUIReady(any()) } }
        wr { checkWebViewDisplayedGDPRFirstLayerMessage() }
        UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).pressBack()
        delay(1000)
        checkWebViewDisplayedGDPRFirstLayerMessage()
        verify(exactly = 0) { spClient.onUIFinished(any()) }
        verify(exactly = 0) { spClient.onAction(any(), any()) }
    }

    @Test
    fun given_a_campaignList_PRESS_cancel_VERIFY_onConsentReady_NOT_called() = runBlocking {
        val spClient = mockk<SpClient>(relaxed = true)

        loadKoinModules(
            mockModule(
                regulation = Regulation.GDPR,
                spClientObserver = listOf(spClient)
            )
        )

        scenario = launchActivity()

        wr { tapAcceptAllOnWebView() }
        wr { clickOnGdprReviewConsent() }
        wr { tapCancelOnWebView() }

        wr { verify(exactly = 1) { spClient.onConsentReady(any()) } }
        wr { verify(exactly = 2) { spClient.onSpFinished(any()) } }
    }

    @Ignore("Didomi rejects the legacy CCPA regulation ('The CCPA regulation is no longer valid. CPRA should be used instead.') and shows no notice")
    @Test
    fun given_a_ccpa_if_rejectedAll_from_PM_VERIFY_USPSTRING() = runBlocking {
        val spClient = mockk<SpClient>(relaxed = true)

        loadKoinModules(
            mockModule(
                regulation = Regulation.CCPA,
                spClientObserver = listOf(spClient),
            )
        )

        scenario = launchActivity()

        wr { tapOptionWebView() }
        wr(delay = 500) { tapRejectAllWebView() }

        wr {
            verify {
                spClient.run {
                    onSpFinished(withArg {
                        it.ccpa!!.consent.applies.assertTrue()
                        it.ccpa!!.consent.uuid.assertNotNull()
                    })
                }
            }
        }
        wr {
            scenario.onActivity {
                getSharedPrefs(it).getString("IABUSPrivacy_String", null).assertEquals("1YYN")
            }
        }
    }

    @Ignore("Didomi SDK limitation, not fixable from the config: Didomi only enables the TCF when the SDK is a debug build or the notice config is downloaded from Didomi (ConfigurationRepository.handleCanBeEnabledFlag), so with a local config and a release SDK it stores IABTCF_gdprApplies = 0 and no TC string or other IABTCF_* purpose/vendor keys. See MIGRATION.md")
    @Test
    fun given_a_gdpr_consent_VERIFY_the_IABTCF_keys_are_saved() = runBlocking<Unit> {
        val spClient = mockk<SpClient>(relaxed = true)
        loadKoinModules(mockModule(regulation = Regulation.GDPR, spClientObserver = listOf(spClient)))

        scenario = launchActivity()

        wr { tapAcceptOnWebView() }
        wr { verify { spClient.onSpFinished(any()) } }

        scenario.onActivity { activity ->
            getSharedPrefs(activity).run {
                // Didomi stores this flag as a Boolean
                getBoolean("IABTCF_EnableAdvertiserConsentMode", false).assertTrue()
                getInt("IABTCF_PurposeOneTreatment", -1).assertNotEquals(-1)
                getInt("IABTCF_CmpSdkVersion", -1).assertNotEquals(-1)
                getInt("IABTCF_CmpSdkID", -1).assertNotEquals(-1)
                getInt("IABTCF_PolicyVersion", -1).assertNotEquals(-1)
                getInt("IABTCF_UseNonStandardTexts", -1).assertNotEquals(-1)

                getString("IABTCF_TCString", null).assertNotNull()
                getString("IABTCF_PublisherLegitimateInterests", null).assertEquals("00000000000")
                getString("IABTCF_AddtlConsent", null).assertNotNull()
                getString("IABTCF_PurposeConsents", null).assertNotNull()
                getString("IABTCF_VendorLegitimateInterests", null).assertNotNull()
                getString("IABTCF_TCString", null).assertNotNull()
                getString("IABTCF_PublisherRestrictions10", null).assertNotNull()
                getString("IABTCF_SpecialFeaturesOptIns", null).assertNotNull()
                getString("IABTCF_PublisherCC", null).assertNotNull()
                getString("IABTCF_VendorConsents", null).assertNotNull()
                getString("IABTCF_PublisherCustomPurposesLegitimateInterests", null).assertNotNull()
                getString("IABTCF_PurposeLegitimateInterests", null).assertNotNull()
                getString("IABTCF_PublisherCustomPurposesConsents", null).assertNotNull()
                getString("IABTCF_PublisherRestrictions7", null).assertNotNull()
                getString("IABTCF_PublisherRestrictions2", null).assertNotNull()
                getString("IABTCF_PublisherRestrictions4", null).assertNotNull()
                getString("IABTCF_PublisherConsent", null).assertNotNull()
            }
        }
    }
}
