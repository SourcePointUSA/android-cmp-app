package com.sourcepoint.cmplibrary.integrations.didomi

import com.sourcepoint.cmplibrary.assertEquals
import com.sourcepoint.cmplibrary.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class DidomiTelevisionTest {

    @Test
    fun `GIVEN a DidomiConfig without TV options VERIFY Android TV is enabled without a TV notice`() {
        val config = DidomiConfig(apiKey = "key")

        config.androidTvEnabled.assertEquals(true)
        config.tvNoticeId.assertNull()
    }

    @Test
    fun `GIVEN a blank tvNoticeId VERIFY the config is rejected`() {
        assertThrows(IllegalArgumentException::class.java) { DidomiConfig(apiKey = "key", tvNoticeId = " ") }
    }

    @Test
    fun `GIVEN a mobile device VERIFY Didomi is initialized in manual UI mode with the TV options`() {
        val config = DidomiConfig(apiKey = "key", noticeId = "mobile", tvNoticeId = "tv", androidTvEnabled = true)

        val params = didomiInitializeParameters(config, languageCode = "fr", television = false)

        params.apiKey.assertEquals("key")
        params.noticeId.assertEquals("mobile")
        params.tvNoticeId.assertEquals("tv")
        params.androidTvEnabled.assertEquals(true)
        params.languageCode.assertEquals("fr")
        params.handleConsentUIAutomatically.assertEquals(false)
    }

    @Test
    fun `GIVEN an sdkPath VERIFY it is passed to Didomi`() {
        val config = DidomiConfig(apiKey = "key", sdkPath = "http://127.0.0.1:8080/")

        didomiInitializeParameters(config, null, television = true).sdkPath.assertEquals("http://127.0.0.1:8080/")
        didomiInitializeParameters(DidomiConfig(apiKey = "key"), null, television = true).sdkPath.assertNull()
    }

    @Test
    fun `GIVEN a television VERIFY Didomi presents its own UI`() {
        val params = didomiInitializeParameters(DidomiConfig(apiKey = "key"), languageCode = null, television = true)

        params.handleConsentUIAutomatically.assertEquals(true)
    }

    @Test
    fun `GIVEN androidTvEnabled false VERIFY it is passed to Didomi`() {
        val config = DidomiConfig(apiKey = "key", androidTvEnabled = false)

        didomiInitializeParameters(config, null, television = false).androidTvEnabled.assertEquals(false)
    }

    @Test
    fun `GIVEN a TV screen was shown and nothing is visible VERIFY the flow is finished`() {
        tvConsentUiFinished(uiShown = true, noticeVisible = false, preferencesVisible = false).assertEquals(true)
    }

    @Test
    fun `GIVEN a TV screen is still visible VERIFY the flow is not finished`() {
        tvConsentUiFinished(uiShown = true, noticeVisible = false, preferencesVisible = true).assertEquals(false)
        tvConsentUiFinished(uiShown = true, noticeVisible = true, preferencesVisible = false).assertEquals(false)
    }

    @Test
    fun `GIVEN no TV screen was shown VERIFY the flow is not finished`() {
        tvConsentUiFinished(uiShown = false, noticeVisible = false, preferencesVisible = false).assertEquals(false)
    }

    @Test
    fun `GIVEN a TV flow pending VERIFY the already collected callbacks are deferred to the settle`() {
        // agree, then the host resumes and reloads before the 500 ms settle: one onConsentReady (consent change), one onSpFinished (settle)
        tvDefersAlreadyCollectedCallbacks(television = true, uiShown = true).assertEquals(true)
    }

    @Test
    fun `GIVEN nothing pending on a TV VERIFY a reload reports the collected consent as on a phone`() {
        tvDefersAlreadyCollectedCallbacks(television = true, uiShown = false).assertEquals(false)
    }

    @Test
    fun `GIVEN a phone VERIFY the already collected callbacks are never deferred`() {
        tvDefersAlreadyCollectedCallbacks(television = false, uiShown = false).assertEquals(false)
        tvDefersAlreadyCollectedCallbacks(television = false, uiShown = true).assertEquals(false)
    }

    @Test
    fun `GIVEN no reload VERIFY the settle still finishes the flow once`() {
        tvConsentUiFinished(uiShown = true, noticeVisible = false, preferencesVisible = false).assertEquals(true)
        // the settle resets uiShown, so a second check does not finish again
        tvConsentUiFinished(uiShown = false, noticeVisible = false, preferencesVisible = false).assertEquals(false)
    }
}
