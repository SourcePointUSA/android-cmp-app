package com.sourcepoint.app.v6

import android.app.UiModeManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.util.regex.Pattern

/**
 * Android TV end-to-end tests. They need a TV device (UI mode television) and the network: Didomi only accepts its
 * remote configuration on a TV, the notice comes from the Didomi console (see [OnlyGdprOttKotlin.TV_NOTICE_ID]).
 * Each test runs in a fresh process with cleared data (the test orchestrator).
 */
class OttTvE2ETest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)
    private var scenario: ActivityScenario<OnlyGdprOttKotlin>? = null
    private var server: LocalConfigServer? = null

    @Before
    fun onlyOnTelevision() {
        val uiMode = instrumentation.targetContext.getSystemService(Context.UI_MODE_SERVICE) as UiModeManager
        assumeTrue("Needs an Android TV device", uiMode.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION)
    }

    @After
    fun close() {
        scenario?.close()
        server?.close()
    }

    /** Launches the demo with Didomi loading the TV notice of `didomi_config_tv.json` from a local server. */
    private fun launch() {
        val config = instrumentation.context.assets.open("didomi_config_tv.json").bufferedReader().use { it.readText() }
        val vendorList = instrumentation.context.assets.open("tcf_vendor_list.json").bufferedReader().use { it.readText() }
        val localServer = LocalConfigServer(instrumentation.context, config, vendorList).also { server = it }
        val intent = Intent(instrumentation.targetContext, OnlyGdprOttKotlin::class.java)
            .putExtra(OnlyGdprOttKotlin.EXTRA_SDK_PATH, localServer.baseUrl)
        scenario = ActivityScenario.launch(intent)
    }

    private fun status(): String {
        var text = ""
        scenario!!.onActivity { text = it.findViewById<TextView>(R.id.status).text.toString() }
        return text
    }

    /** Polls the status line of the demo, the callbacks the SDK reported so far. */
    private fun waitForStatus(timeoutMillis: Long = TIMEOUT_MILLIS, condition: (String) -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < deadline) {
            if (condition(status())) return true
            Thread.sleep(POLL_MILLIS)
        }
        return false
    }

    private fun noticeButton(name: String) = By.res(Pattern.compile(".*:id/button_ctv_notice_$name"))

    private fun waitForNotice(): Boolean = device.wait(Until.hasObject(noticeButton("agree")), TIMEOUT_MILLIS)

    /** The TV notice is driven by the remote control: focus the "Agree" button and select it. */
    private fun agree() {
        device.pressDPadUp()
        device.pressDPadDown()
        device.pressDPadCenter()
    }

    @Test
    fun launching_on_a_tv_shows_the_didomi_tv_notice_without_an_error() {
        launch()

        assertTrue("Didomi's TV notice was not displayed", waitForNotice())
        assertFalse("Unexpected onError in: ${status()}", status().contains("onError"))
    }

    @Test
    fun the_tv_notice_has_no_view_for_the_client() {
        launch()
        assertTrue(waitForNotice())

        // Didomi's TV UI is native: nothing goes through onUIReady, which needs a view
        assertFalse(status().contains("onUIReady"))
    }

    @Test
    fun agreeing_on_the_tv_notice_reports_the_consent_and_finishes_the_flow() {
        launch()
        assertTrue(waitForNotice())

        agree()

        assertTrue("onConsentReady and onSpFinished expected, got: ${status()}") {
            waitForStatus { it.contains("onConsentReady") && it.contains("onSpFinished") }
        }
        assertFalse(status().contains("onError"))
    }

    @Test
    fun one_choice_reports_one_consent_and_one_finish_when_the_host_reloads_on_resume() {
        launch()
        assertTrue(waitForNotice())

        // The demo calls loadMessage() in onResume(): it runs when the TV notice's activity closes and the demo resumes
        agree()

        assertTrue("onSpFinished expected, got: ${status()}") { waitForStatus { it.contains("onSpFinished") } }
        // Past the settle (500 ms) and any resume reload, nothing more may arrive
        Thread.sleep(SETTLE_WAIT_MILLIS)
        val events = status().split(" ")
        assertEquals("one onConsentReady expected in: ${status()}", 1, events.count { it == "onConsentReady" })
        assertEquals("one onSpFinished expected in: ${status()}", 1, events.count { it == "onSpFinished" })
    }

    @Test
    fun the_notice_is_not_shown_again_once_the_user_chose() {
        launch()
        assertTrue(waitForNotice())
        agree()
        assertTrue(waitForStatus { it.contains("onSpFinished") })

        scenario!!.recreate()

        assertTrue("onSpFinished expected right away, got: ${status()}") { waitForStatus { it.contains("onSpFinished") } }
        assertFalse(device.hasObject(noticeButton("agree")))
    }

    private inline fun assertTrue(message: String, block: () -> Boolean) = assertTrue(message, block())

    private companion object {
        const val TIMEOUT_MILLIS = 30_000L
        const val POLL_MILLIS = 500L
        const val SETTLE_WAIT_MILLIS = 3_000L
    }
}
