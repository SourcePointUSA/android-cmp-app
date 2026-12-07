package com.sourcepoint.app.v6

import android.os.Bundle
import android.util.Log
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import com.sourcepoint.app.v6.databinding.OnlyGdprBinding
import com.sourcepoint.cmplibrary.SpClient
import com.sourcepoint.cmplibrary.creation.delegate.spConsentLibLazy
import com.sourcepoint.cmplibrary.integrations.didomi.DidomiConfig
import com.sourcepoint.cmplibrary.model.ConsentAction
import com.sourcepoint.cmplibrary.model.exposed.SPConsents
import com.sourcepoint.cmplibrary.util.clearAllData

/**
 * Android TV demo of the Didomi-backed SDK. On a TV Didomi shows its own TV notice, in its own activity: the client
 * gets no view in [SpClient.onUIReady] and no [SpClient.onUIFinished] / [SpClient.onAction] (see MIGRATION.md).
 * The Didomi configuration comes from the console, the TV does not accept a local one. Intent extras `api_key`, `tv_notice_id`
 * and `sdk_path` (where Didomi loads its configuration from, used by the tests) override the defaults. The text of `status` records the callbacks received, for the instrumented tests.
 */
class OnlyGdprOttKotlin : AppCompatActivity() {

    private val spConsentLib by spConsentLibLazy {
        activity = this@OnlyGdprOttKotlin
        spClient = LocalClient()
        config {
            addDidomiConfig(
                DidomiConfig(
                    apiKey = intent.getStringExtra(EXTRA_API_KEY) ?: API_KEY,
                    tvNoticeId = intent.getStringExtra(EXTRA_TV_NOTICE_ID) ?: TV_NOTICE_ID,
                    sdkPath = intent.getStringExtra(EXTRA_SDK_PATH),
                )
            )
        }
    }

    private lateinit var binding: OnlyGdprBinding
    private val events = mutableListOf<String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = OnlyGdprBinding.inflate(layoutInflater)
        setContentView(binding.root)
        supportActionBar?.hide()

        binding.reviewConsentsGdpr.setOnClickListener { spConsentLib.loadPrivacyManager(PM_ID) }
        binding.reload.setOnClickListener { spConsentLib.loadMessage() }
        binding.clearAll.setOnClickListener {
            spConsentLib.clearLocalData()
            clearAllData(this)
        }
        binding.reload.requestFocus()
    }

    override fun onResume() {
        super.onResume()
        spConsentLib.loadMessage()
    }

    override fun onDestroy() {
        super.onDestroy()
        spConsentLib.dispose()
    }

    private fun record(event: String) {
        Log.i(TAG, event)
        events += event
        binding.status.text = events.joinToString(" ")
    }

    internal inner class LocalClient : SpClient {

        override fun onUIReady(view: View) {
            spConsentLib.showView(view)
            record("onUIReady")
        }

        override fun onAction(view: View, consentAction: ConsentAction): ConsentAction {
            record("onAction:${consentAction.actionType}")
            return consentAction
        }

        override fun onUIFinished(view: View) {
            spConsentLib.removeView(view)
            record("onUIFinished")
        }

        override fun onNoIntentActivitiesFound(url: String) {
            Log.i(TAG, "onNoIntentActivitiesFound")
        }

        override fun onError(error: Throwable) {
            Log.e(TAG, "onError", error)
            record("onError")
        }

        override fun onSpFinished(sPConsents: SPConsents) {
            record("onSpFinished")
        }

        override fun onConsentReady(consent: SPConsents) {
            record("onConsentReady")
        }
    }

    companion object {
        private const val TAG = "OttDemo"
        // The privacy manager id is ignored by the Didomi-backed SDK
        private const val PM_ID = "didomi"
        const val EXTRA_API_KEY = "api_key"
        const val EXTRA_TV_NOTICE_ID = "tv_notice_id"
        const val EXTRA_SDK_PATH = "sdk_path"

        // Didomi's TV notice used by Didomi's own Android TV tests
        const val API_KEY = "7685b6f7-3062-491b-ba50-207f440951dc"
        const val TV_NOTICE_ID = "6HU8fFqr"
    }
}
