package com.sourcepoint.app.v6.web

import android.content.Intent
import android.graphics.Color
import android.webkit.CookieManager
import android.webkit.WebStorage
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Shares the consent of the app with a WebView that runs the Didomi Web SDK (`preloadConsent()`).
 *
 * Needs network (the Didomi Web SDK and the config of the property are loaded from the Didomi CDN) and an empty consent for the
 * app. The page logs what the Web SDK sees in a `<pre>`, that is what the test reads.
 */
@RunWith(AndroidJUnit4::class)
class WebConsentTransferTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)
    private var scenario: ActivityScenario<WebConsentTransferTestActivity>? = null

    @Before
    fun setUp() {
        // Web storage is not cleared with the data of the app, a consent of an earlier run would hide the first page
        instrumentation.runOnMainSync {
            WebStorage.getInstance().deleteAllData()
            CookieManager.getInstance().removeAllCookies(null)
        }
        scenario = ActivityScenario.launch(
            Intent(ApplicationProvider.getApplicationContext(), WebConsentTransferTestActivity::class.java),
        )
        // Starts from no consent in the app (and in the SDK)
        tapButton("CLEAR")
    }

    @After
    fun tearDown() {
        scenario?.close()
    }

    @Test
    fun the_consent_of_the_app_reaches_the_pages_of_the_WebView_through_didomi() {
        // The page runs the Web SDK as a web property: it knows nothing about the app
        waitForPageText("didomi ready")
        assertPageText("purposes=[]")
        assertPageText("vendors=0")

        // The user gives consent in the app
        tapButton("REFRESH")
        tapAgree()
        waitForEnabled("TRANSFER")
        tapButton("TRANSFER")

        // A page of the same origin loaded after the call gets the consent before its scripts run
        tapLink("Next page")
        waitForPageText("/page2")
        waitForPageText("vendors=")
        assertNoPageText("vendors=0")
        assertNoPageText("purposes=[]")
        assertNoPageText("notice.shown")

        // So does a page of another origin that was listed (fresh web storage, nothing of page 1 or 2 to read)
        tapLink("Other origin")
        waitForPageText("/page3")
        waitForPageText("vendors=")
        assertNoPageText("vendors=0")
        assertNoPageText("notice.shown")
    }

    private fun tapButton(text: String) {
        val button = device.wait(Until.findObject(By.text(text)), TIMEOUT)
        assertNotNull("Button $text not found", button)
        button.click()
    }

    /**
     * The notice of the app is a WebView whose content is not in the accessibility tree, so the "Agree and close" button (the
     * last of the notice, teal) is found by its colour and tapped by position.
     */
    private fun tapAgree() {
        val deadline = System.currentTimeMillis() + TIMEOUT
        while (System.currentTimeMillis() < deadline) {
            val screenshot = instrumentation.uiAutomation.takeScreenshot()
            val x = (screenshot.width * 0.5).toInt()
            val y = (screenshot.height * 0.77).toInt()
            val pixel = screenshot.getPixel(x, y)
            screenshot.recycle()
            if (isTeal(pixel)) {
                device.click(x, y)
                return
            }
            Thread.sleep(500)
        }
        throw AssertionError("The agree button of the notice of the app was not displayed")
    }

    private fun isTeal(color: Int): Boolean {
        val r = Color.red(color)
        val g = Color.green(color)
        val b = Color.blue(color)
        return r < 40 && g in 80..130 && b in 100..150
    }

    private fun tapLink(text: String) {
        val link = device.wait(Until.findObject(By.text(text)), TIMEOUT)
        assertNotNull("Link $text not found", link)
        link.click()
    }

    private fun waitForEnabled(text: String) {
        val enabled = device.wait(Until.hasObject(By.text(text).enabled(true)), TIMEOUT)
        assert(enabled) { "$text did not get enabled" }
    }

    private fun waitForPageText(text: String) {
        val found = device.wait(Until.hasObject(By.textContains(text)), TIMEOUT)
        assert(found) { "The page never showed '$text'" }
    }

    private fun assertPageText(text: String) = waitForPageText(text)

    private fun assertNoPageText(text: String) {
        assert(!device.hasObject(By.textContains(text))) { "The page shows '$text'" }
    }

    private companion object {
        const val TIMEOUT = 30_000L
    }
}
