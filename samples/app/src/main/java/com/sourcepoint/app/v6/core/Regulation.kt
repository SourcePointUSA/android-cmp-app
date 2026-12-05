package com.sourcepoint.app.v6.core

import android.content.Intent
import com.sourcepoint.cmplibrary.creation.config
import com.sourcepoint.cmplibrary.integrations.didomi.DidomiConfig
import com.sourcepoint.cmplibrary.model.MessageLanguage
import com.sourcepoint.cmplibrary.model.exposed.SpConfig

/**
 * The regulation the app runs with. Didomi shows one notice per loadMessage and is a process-wide
 * singleton, so a regulation is picked once per process (see [EXTRA]) and changing it needs a new process.
 */
enum class Regulation(val localConfigurationPath: String) {
    GDPR("didomi_config_gdpr.json"),
    CCPA("didomi_config_ccpa.json"),
    USNAT("didomi_config_usnat.json");

    fun didomiConfig() = DidomiConfig(
        apiKey = API_KEY,
        noticeId = NOTICE_ID,
        localConfigurationPath = localConfigurationPath,
        // DidomiConfig cannot disable Didomi's remote configuration, which would win over the local file.
        // A remote URL that never answers makes Didomi fall back to the local file.
        remoteConfigurationUrl = UNREACHABLE_REMOTE_CONFIGURATION_URL
    )

    fun spConfig(): SpConfig = config {
        messLanguage = MessageLanguage.ENGLISH
        addDidomiConfig(didomiConfig())
    }

    companion object {
        const val EXTRA = "regulation"
        const val API_KEY = "eea5ad63-29d4-4552-9dac-2edebe1fe518"
        const val NOTICE_ID = "BVP3EcHb"
        private const val UNREACHABLE_REMOTE_CONFIGURATION_URL = "http://127.0.0.1:9/didomi_config.json"

        fun fromName(name: String?): Regulation? = values().firstOrNull { it.name.equals(name, ignoreCase = true) }

        fun fromIntent(intent: Intent?): Regulation? = fromName(intent?.getStringExtra(EXTRA))
    }
}
