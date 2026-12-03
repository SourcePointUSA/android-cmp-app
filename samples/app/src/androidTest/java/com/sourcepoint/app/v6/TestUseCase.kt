package com.sourcepoint.app.v6

import com.example.uitestutil.*
import com.sourcepoint.app.v6.TestData.ACCEPT
import com.sourcepoint.app.v6.TestData.ACCEPT_ALL
import com.sourcepoint.app.v6.TestData.CLOSE_PREFERENCES_XPATH
import com.sourcepoint.app.v6.TestData.CCPA_CONSENT_LIST
import com.sourcepoint.app.v6.TestData.CONSENT_LIST_2
import com.sourcepoint.app.v6.TestData.GDPR_CONSENT_LIST_2
import com.sourcepoint.app.v6.TestData.OPTIONS
import com.sourcepoint.app.v6.TestData.PM_ALL_PURPOSES
import com.sourcepoint.app.v6.TestData.PM_CONSENT_LIST
import com.sourcepoint.app.v6.TestData.REJECT
import com.sourcepoint.app.v6.TestData.REJECT_ALL
import com.sourcepoint.app.v6.TestData.SAVE_AND_EXIT
import com.sourcepoint.app.v6.TestData.TITLE_GDPR
import com.sourcepoint.app.v6.core.DataProvider
import com.sourcepoint.app.v6.core.Regulation
import com.sourcepoint.app.v6.di.customCategoriesDataProd
import com.sourcepoint.app.v6.di.customVendorDataListProd
import com.sourcepoint.cmplibrary.SpClient
import com.sourcepoint.cmplibrary.data.network.connection.ConnectionManager
import com.sourcepoint.cmplibrary.model.exposed.MessageType
import com.sourcepoint.cmplibrary.model.exposed.SpConfig
import org.koin.core.qualifier.named
import org.koin.dsl.module

class TestUseCase {

    companion object {
        fun progRejectAll() {
            performClickById(R.id.reject_all_gdpr_button)
        }

        fun tapToDisableSomeConsent() {
            PM_ALL_PURPOSES.forEach { consent ->
                tapOnDidomiPurpose(purpose = consent, enable = false)
            }
        }

        fun tapToEnableSomeOption() {
            PM_ALL_PURPOSES.forEach { consent ->
                tapOnDidomiPurpose(purpose = consent, enable = true)
            }
        }

        fun checkAllPurposesOn() {
            PM_ALL_PURPOSES.forEach { consent ->
                checkDidomiPurposeState(consent, true)
            }
        }

        fun checkSomeConsentsOff() {
            CONSENT_LIST_2.forEach { consent ->
                checkDidomiPurposeState(consent, false)
            }
        }

        fun checkAllCcpaConsentsOn() {
            CCPA_CONSENT_LIST.forEach { consent ->
                checkDidomiPurposeState(consent, true)
            }
        }

        fun checkCustomCategoriesData() {
            // the customCategoriesData elements are enabled
            customCategoriesDataProd.map { it.second }.forEach { consent ->
                checkDidomiPurposeState(consent, true)
            }
            // all CONSENT_LIST_2 elements are disabled except the customCategoriesData
            CONSENT_LIST_2.subtract(customCategoriesDataProd.map { it.second }
                .toSet()).forEach { consent ->
                checkDidomiPurposeState(consent, false)
            }
        }

        fun checkDeletedCustomCategoriesData() {
            // the customCategoriesData elements are disabled
            customCategoriesDataProd.map { it.second }.forEach { consent ->
                checkDidomiPurposeState(consent, false)
            }
            // all CONSENT_LIST_2 elements are enabled except the customCategoriesData
            CONSENT_LIST_2.subtract(customCategoriesDataProd.map { it.second }
                .toSet()).forEach { consent ->
                checkDidomiPurposeState(consent, true)
            }
        }

        fun clickOnGdprReviewConsent() {
            performClickById(resId = R.id.review_consents_gdpr)
        }

        fun checkAllGdprConsentsOn() {
            GDPR_CONSENT_LIST_2.forEach { consent ->
                checkDidomiPurposeState(consent, true)
            }
        }

        fun checkAllTogglesOFF() {
            PM_CONSENT_LIST.forEach { consent ->
                checkDidomiPurposeState(consent, false)
            }
        }

        fun clickOnCustomConsent() {
            performClickById(resId = R.id.custom_consent)
        }

        fun clickOnDeleteCustomConsent() {
            performClickById(resId = R.id.delete_custom_consent)
        }

        fun clickOnCcpaReviewConsent() {
            performClickById(resId = R.id.review_consents_ccpa)
        }

        fun clickOnUsnatReviewConsent() {
            performClickById(resId = R.id.review_consents_usnat)
        }

        fun clickOnRefreshBtnActivity() {
            performClickById(resId = R.id.refresh_btn)
        }

        fun tapOptionWebView() {
            performClickOnDidomiButton(OPTIONS)
        }

        fun tapCancelOnWebView() {
            performClickOnWebViewByXPath(CLOSE_PREFERENCES_XPATH)
        }

        fun checkWebViewDisplayedGDPRFirstLayerMessage() {
            checkTextInWebView(TITLE_GDPR)
        }

        fun tapAcceptAllOnWebView() {
            performClickOnDidomiButton(ACCEPT_ALL)
        }

        fun tapRejectOnWebView() {
            performClickOnDidomiButton(REJECT)
        }

        fun tapSaveAndExitWebView() {
            performClickOnDidomiButton(SAVE_AND_EXIT)
        }

        fun tapRejectAllWebView() {
            performClickOnDidomiButton(REJECT_ALL)
        }

        fun tapAcceptOnWebView() {
            performClickOnDidomiButton(ACCEPT)
        }

        fun tapAcceptCcpaOnWebView() {
            performClickOnDidomiButton(ACCEPT_ALL)
        }

        fun mockModule(
            spConfig: SpConfig? = null,
            regulation: Regulation = Regulation.GDPR,
            gdprPmId: String = "",
            ccpaPmId: String = "",
            usnatPmId: String = "",
            globalCmpPmId: String = "",
            preferencescenterId: String = "",
            pAuthId: String? = null,
            url: String = "",
            useGdprGroupPmIfAvailable: Boolean = false,
            pResetAll: Boolean = true,
            messageType: MessageType = MessageType.MOBILE,
            spClientObserver: List<SpClient> = emptyList(),
            diagnostic: List<Pair<String, Any?>> = emptyList(),
            connectionManager: ConnectionManager = object : ConnectionManager {
                override val isConnected = true
            },
            dismissMessageOnBackPress: Boolean = true,
        ) = module {
            single<List<SpClient?>> { spClientObserver }
            single<DataProvider> {
                object : DataProvider {
                    override val authId = pAuthId
                    override val resetAll = pResetAll
                    override val useGdprGroupPmIfAvailable: Boolean = useGdprGroupPmIfAvailable
                    override val url = url
                    override val regulation: Regulation = regulation
                    override val spConfig: SpConfig = spConfig ?: regulation.spConfig()
                    override val gdprPmId: String = gdprPmId
                    override val ccpaPmId: String = ccpaPmId
                    override val usnatPmId: String = usnatPmId
                    override val globalcmpPmId: String = globalCmpPmId
                    override val preferencesCenterId: String = preferencescenterId
                    override val messageType: MessageType = messageType
                    override val customVendorList: List<String> = customVendorDataListProd.map { it.first }
                    override val customCategories: List<String> = customCategoriesDataProd.map { it.first }
                    override val diagnostic: List<Pair<String, Any?>> = diagnostic
                }
            }
            single { connectionManager }
            single(named("dismissMessageOnBackPress")) { dismissMessageOnBackPress }
        }
    }
}
