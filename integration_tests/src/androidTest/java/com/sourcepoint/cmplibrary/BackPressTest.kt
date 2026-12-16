package com.sourcepoint.cmplibrary

import androidx.activity.ComponentActivity
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.uitestutil.assertEquals
import com.sourcepoint.cmplibrary.integrations.didomi.registerBackHandler
import org.junit.Test
import org.junit.runner.RunWith

class BackTestActivity : ComponentActivity()

/**
 * Back on the consent UI must reach the SDK through the Activity's OnBackPressedDispatcher, the only path of the
 * system's predictive back. The real predictive back gesture itself is not exercised here.
 */
@RunWith(AndroidJUnit4::class)
class BackPressTest {

    @Test
    fun backGoesThroughTheDispatcherWhileTheHandlerIsRegistered() {
        ActivityScenario.launch(BackTestActivity::class.java).use { scenario ->
            var backs = 0
            var unregister: () -> Unit = {}
            scenario.onActivity { activity ->
                unregister = registerBackHandler(activity) { backs++ }
                activity.onBackPressedDispatcher.onBackPressed()
                activity.onBackPressedDispatcher.onBackPressed()
            }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            backs.assertEquals(2)

            scenario.onActivity { activity ->
                unregister()
                // Not registered any more: back is the Activity's again, which finishes it
                activity.onBackPressedDispatcher.onBackPressed()
            }
            backs.assertEquals(2)
        }
    }
}
