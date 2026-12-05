package com.sourcepoint.cmplibrary

import android.app.Activity
import android.app.Application
import androidx.test.platform.app.InstrumentationRegistry
import com.sourcepoint.cmplibrary.data.network.connection.ConnectionManager
import com.sourcepoint.cmplibrary.exception.ConsentLibExceptionK
import com.sourcepoint.cmplibrary.integrations.didomi.DidomiConfig
import io.mockk.every
import io.mockk.mockk
import java.util.concurrent.CopyOnWriteArrayList

// Test notice in the androidTest assets: lets Didomi start from a file instead of a notice fetched from its backend
const val TEST_NOTICE_CONFIG = "didomi_test_config.json"

// A remote configuration that never answers makes Didomi use the local notice: DidomiConfig cannot disable the remote one
val testDidomiConfig = DidomiConfig(
    apiKey = "test-api-key",
    localConfigurationPath = TEST_NOTICE_CONFIG,
    remoteConfigurationUrl = "http://127.0.0.1:9/didomi_config.json"
)

val targetApplication: Application
    get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as Application

/** A plain [Activity]: not a FragmentActivity, so Didomi cannot show its UI in it. */
fun plainActivity(): Activity = mockk<Activity>(relaxed = true).also {
    every { it.application } returns targetApplication
    every { it.applicationContext } returns targetApplication
}

fun connectionManager(connected: Boolean) = object : ConnectionManager {
    override val isConnected = connected
}

/** A relaxed client that records the errors it is given. */
class RecordingSpClient(val client: SpClient = mockk(relaxed = true)) {
    val errors = CopyOnWriteArrayList<ConsentLibExceptionK>()

    init {
        every { client.onError(any()) } answers { errors += firstArg<ConsentLibExceptionK>() }
    }
}
