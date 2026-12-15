package com.sourcepoint.cmplibrary.legacy

import android.content.SharedPreferences
import com.sourcepoint.cmplibrary.model.exposed.CcpaStatus
import com.sourcepoint.mobile_core.models.consents.CCPAConsent
import com.sourcepoint.mobile_core.models.consents.GDPRConsent
import com.sourcepoint.mobile_core.models.consents.State
import com.sourcepoint.mobile_core.models.consents.USNatConsent
import com.sourcepoint.mobile_core.network.json
import com.sourcepoint.mobile_core.utils.inOneYear
import com.sourcepoint.mobile_core.utils.now
import kotlinx.datetime.Instant
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

typealias CoreConsentStatus = com.sourcepoint.mobile_core.models.consents.ConsentStatus
typealias CoreGranularStatus = com.sourcepoint.mobile_core.models.consents.ConsentStatus.ConsentStatusGranularStatus
typealias CoreUserConsents = com.sourcepoint.mobile_core.models.consents.UserConsents
typealias CoreConsentable = com.sourcepoint.mobile_core.models.consents.UserConsents.Consentable

/*
 * Versions before 7.12 stored every consent field as optional, and their JSON encoder had
 * `explicitNulls = false`, so a field that was null was left out of the stored JSON entirely
 * (e.g. GDPR consent saved from the /messages response had no `consentAllRef`, `consentedToAll`,
 * `categories`, `vendors`, `rejectedAny` or legitimate interest lists). Every field below is therefore
 * optional: a missing field must never make the whole campaign fail to decode, because the
 * legacy data is deleted after this migration and the user would be asked for consent again.
 */

fun migrateLegacyToNewState(
    preferences: SharedPreferences,
    accountId: Int,
    propertyId: Int
): State? {
    if (preferences.contains(LegacyLocalState.PREFS_KEY)) {
        val legacyState = LegacyState(preferences)
        val newState = legacyState.toState(accountId, propertyId)
        removeLegacyData(preferences)
        return newState
    }
    return null
}

fun removeLegacyData(preferences: SharedPreferences) {
    preferences.edit().apply {
        remove(LegacyState.AUTH_ID_PREFS_KEY)
        remove(GDPRLegacyConsent.PREFS_KEY)
        remove(CCPALegacyConsent.PREFS_KEY)
        remove(USNatLegacyConsent.PREFS_KEY)
        remove(LegacyMetaData.PREFS_KEY)
        remove(LegacyGDPRSampled.PREFS_KEY)
        remove(LegacyUSNATSampled.PREFS_KEY)
        remove(LegacyCCPASampled.PREFS_KEY)
        remove(LegacyLocalState.PREFS_KEY)
        remove(LegacyNonKeyedLocalState.PREFS_KEY)
        remove(LegacyGDPRChildPmId.PREFS_KEY)
        remove(LegacyCCPAChildPmId.PREFS_KEY)
        remove(LegacyUSNATChildPmId.PREFS_KEY)
        unusedSPKeys.forEach { remove(it) }
        commit()
    }
}

/** A campaign is incomplete when it has a uuid but lacks data needed to rebuild its consent locally. */
interface LegacyCampaignConsent {
    val uuid: String?
    val isComplete: Boolean
}

@Serializable
data class LegacyState(
    val authId: String? = null,
    val gdpr: GDPRLegacyConsent? = null,
    val usnat: USNatLegacyConsent? = null,
    val ccpa: CCPALegacyConsent? = null,
    val metaData: LegacyMetaData? = null,
    val gdprSampled: Boolean? = null,
    val usnatSampled: Boolean? = null,
    val ccpaSampled: Boolean? = null,
    val gdprChildPmId: String? = null,
    val ccpaChildPmId: String? = null,
    val usnatChildPmId: String? = null,
    val localState: JsonObject? = null,
    val nonKeyedLocalState: JsonObject? = null
) {
    companion object {
        const val AUTH_ID_PREFS_KEY = "sp.gdpr.authId"

        /**
         * Below [State.VERSION]: mobile-core then calls consent-status for every campaign with a
         * uuid, and replaces the local consent with the one stored on the server.
         */
        const val NEEDS_CONSENT_REFRESH_VERSION = 0

        private inline fun <reified T> decodeWithLogging(jsonString: String, name: String): T? = runCatching<T?> {
            json.decodeFromString(jsonString)
        }.onFailure { e ->
            println("Failed to decode $name: ${e.message}")
        }.getOrNull()

        /** Last resort for a campaign that cannot be decoded at all: keep its uuid. */
        private fun uuidOf(jsonString: String): String? = runCatching {
            json.parseToJsonElement(jsonString).jsonObject["uuid"]?.jsonPrimitive?.contentOrNull
        }.getOrNull()

        internal fun decodeGdpr(jsonString: String?): GDPRLegacyConsent? = jsonString?.let {
            decodeWithLogging<GDPRLegacyConsent>(it, "GDPRLegacyConsent")
                ?: uuidOf(it)?.let { uuid -> GDPRLegacyConsent(uuid = uuid) }
        }

        internal fun decodeCcpa(jsonString: String?): CCPALegacyConsent? = jsonString?.let {
            decodeWithLogging<CCPALegacyConsent>(it, "CCPALegacyConsent")
                ?: uuidOf(it)?.let { uuid -> CCPALegacyConsent(uuid = uuid) }
        }

        internal fun decodeUsNat(jsonString: String?): USNatLegacyConsent? = jsonString?.let {
            decodeWithLogging<USNatLegacyConsent>(it, "USNatLegacyConsent")
                ?: uuidOf(it)?.let { uuid -> USNatLegacyConsent(uuid = uuid) }
        }
    }

    constructor(sharedPrefs: SharedPreferences) : this(
        authId = sharedPrefs.getString(AUTH_ID_PREFS_KEY, null),
        gdpr = decodeGdpr(sharedPrefs.getString(GDPRLegacyConsent.PREFS_KEY, null)),
        ccpa = decodeCcpa(sharedPrefs.getString(CCPALegacyConsent.PREFS_KEY, null)),
        usnat = decodeUsNat(sharedPrefs.getString(USNatLegacyConsent.PREFS_KEY, null)),
        metaData = sharedPrefs.getString(LegacyMetaData.PREFS_KEY, null)?.let { decodeWithLogging(it, "LegacyMetaData") },
        gdprSampled = sharedPrefs.getBoolean(LegacyGDPRSampled.PREFS_KEY, false),
        usnatSampled = sharedPrefs.getBoolean(LegacyUSNATSampled.PREFS_KEY, false),
        ccpaSampled = sharedPrefs.getBoolean(LegacyCCPASampled.PREFS_KEY, false),
        gdprChildPmId = sharedPrefs.getString(LegacyGDPRChildPmId.PREFS_KEY, null),
        ccpaChildPmId = sharedPrefs.getString(LegacyCCPAChildPmId.PREFS_KEY, null),
        usnatChildPmId = sharedPrefs.getString(LegacyUSNATChildPmId.PREFS_KEY, null),
        localState = sharedPrefs.getString(LegacyLocalState.PREFS_KEY, null)?.let { decodeWithLogging(it, "LegacyLocalState") },
        nonKeyedLocalState = sharedPrefs.getString(LegacyNonKeyedLocalState.PREFS_KEY, null)?.let { decodeWithLogging(it, "LegacyNonKeyedLocalState") }
    )

    /** True when a campaign kept its uuid but not enough data to rebuild its consent locally. */
    val needsConsentRefresh: Boolean
        get() = listOfNotNull(gdpr, ccpa, usnat).any { it.uuid != null && !it.isComplete }

    fun toState(accountId: Int, propertyId: Int) = State(
        accountId = accountId,
        propertyId = propertyId,
        authId = authId,
        gdpr = State.GDPRState(
            consents = gdpr?.toCore() ?: GDPRConsent(),
            childPmId = gdprChildPmId,
            metaData = metaData?.gdpr?.toCore(gdprSampled) ?: State.GDPRState.GDPRMetaData()
        ),
        usNat = State.USNatState(
            consents = usnat?.toCore() ?: USNatConsent(),
            childPmId = usnatChildPmId,
            metaData = metaData?.usnat?.toCore(usnatSampled) ?: State.USNatState.UsNatMetaData()
        ),
        ccpa = State.CCPAState(
            consents = ccpa?.toCore() ?: CCPAConsent(),
            childPmId = ccpaChildPmId,
            metaData = metaData?.ccpa?.toCore(ccpaSampled) ?: State.CCPAState.CCPAMetaData()
        ),
        localVersion = if (needsConsentRefresh) NEEDS_CONSENT_REFRESH_VERSION else State.VERSION,
        localState = localState?.let { json.encodeToString(it) } ?: "",
        nonKeyedLocalState = nonKeyedLocalState?.let { json.encodeToString(it) } ?: ""
    )
}

private fun parseInstant(value: String?): Instant? = value?.let { runCatching { Instant.parse(it) }.getOrNull() }

/** Same defaults as mobile-core's consent models: created now, expiring a year after creation. */
private fun legacyDates(dateCreated: String?, expirationDate: String?): Pair<Instant, Instant> {
    val created = parseInstant(dateCreated) ?: now()
    return created to (parseInstant(expirationDate) ?: created.inOneYear())
}

private fun Map<String, JsonElement>?.primitives(): Map<String, JsonPrimitive> =
    this?.mapNotNull { (key, value) -> (value as? JsonPrimitive)?.let { key to it } }?.toMap() ?: emptyMap()

@Serializable
data class USNatLegacyConsent(
    val applies: Boolean? = null,
    val consentStatus: ConsentStatus? = null,
    val consentStrings: List<ConsentString?>? = null,
    val dateCreated: String? = null,
    override val uuid: String? = null,
    val webConsentPayload: JsonObject? = null,
    val GPPData: Map<String, JsonElement>? = null,
    val expirationDate: String? = null,
    val userConsents: UserConsents? = null
) : LegacyCampaignConsent {
    companion object {
        const val PREFS_KEY = "sp.usnat.key.consent.status"
    }

    override val isComplete: Boolean
        get() = parseInstant(dateCreated) != null && parseInstant(expirationDate) != null &&
            consentStatus != null && consentStrings != null

    fun toCore(): USNatConsent {
        val (created, expires) = legacyDates(dateCreated, expirationDate)
        return USNatConsent(
            applies = applies ?: false,
            consentStatus = consentStatus?.toCore() ?: CoreConsentStatus(),
            consentStrings = consentStrings.orEmpty().mapNotNull { it?.toCore() },
            dateCreated = created,
            uuid = uuid,
            webConsentPayload = webConsentPayload?.let { json.encodeToString(it) },
            gppData = GPPData.primitives(),
            expirationDate = expires,
            userConsents = userConsents?.toCore() ?: CoreUserConsents()
        )
    }

    @Serializable
    data class ConsentStatus(
        val rejectedAny: Boolean? = null,
        val consentedToAll: Boolean? = null,
        val consentedToAny: Boolean? = null,
        val granularStatus: GranularStatus? = null,
        val hasConsentData: Boolean? = null
    ) {
        fun toCore() = CoreConsentStatus(
            consentedAll = consentedToAll,
            consentedToAny = consentedToAny,
            granularStatus = granularStatus?.toCore(),
            hasConsentData = hasConsentData,
            rejectedAny = rejectedAny
        )
    }

    @Serializable
    data class GranularStatus(
        val sellStatus: Boolean? = null,
        val shareStatus: Boolean? = null,
        val sensitiveDataStatus: Boolean? = null,
        val gpcStatus: Boolean? = null
    ) {
        fun toCore() = CoreGranularStatus(
            sellStatus = sellStatus,
            shareStatus = shareStatus,
            sensitiveDataStatus = sensitiveDataStatus,
            gpcStatus = gpcStatus
        )
    }

    @Serializable
    data class ConsentString(
        val sectionId: Int? = null,
        val sectionName: String? = null,
        val consentString: String? = null
    ) {
        fun toCore() = if (sectionId != null && sectionName != null && consentString != null) {
            USNatConsent.USNatConsentSection(
                sectionId = sectionId,
                sectionName = sectionName,
                consentString = consentString
            )
        } else {
            null
        }
    }

    @Serializable
    data class UserConsents(val vendors: List<Consentable?>? = null, val categories: List<Consentable?>? = null) {
        fun toCore() = CoreUserConsents(
            vendors = vendors.orEmpty().mapNotNull { it?.toCore() },
            categories = categories.orEmpty().mapNotNull { it?.toCore() }
        )
    }

    @Serializable
    data class Consentable(val _id: String? = null, val consented: Boolean? = null) {
        fun toCore() = _id?.let {
            CoreConsentable(
                id = it,
                consented = consented ?: false
            )
        }
    }
}

@Serializable
data class CCPALegacyConsent(
    val applies: Boolean? = null,
    val consentedAll: Boolean? = null,
    val dateCreated: String? = null,
    val rejectedAll: Boolean? = null,
    val rejectedCategories: List<String>? = null,
    val rejectedVendors: List<String>? = null,
    val signedLspa: Boolean? = null,
    val uspstring: String? = null,
    val status: String? = null,
    val GPPData: Map<String, JsonElement>? = null,
    override val uuid: String? = null,
    val webConsentPayload: JsonObject? = null,
    val expirationDate: String? = null
) : LegacyCampaignConsent {
    companion object {
        const val PREFS_KEY = "sp.ccpa.key.consent.status"
    }

    private val coreStatus: CCPAConsent.CCPAConsentStatus?
        get() = CcpaStatus.entries.firstOrNull { it.name.equals(status, ignoreCase = true) }?.toCore()

    override val isComplete: Boolean
        get() = parseInstant(dateCreated) != null && parseInstant(expirationDate) != null && coreStatus != null

    fun toCore(): CCPAConsent {
        val (created, expires) = legacyDates(dateCreated, expirationDate)
        return CCPAConsent(
            applies = applies ?: false,
            consentedAll = consentedAll ?: false,
            dateCreated = created,
            rejectedAll = rejectedAll ?: false,
            rejectedCategories = rejectedCategories.orEmpty(),
            rejectedVendors = rejectedVendors.orEmpty(),
            signedLspa = signedLspa,
            status = coreStatus,
            gppData = GPPData.primitives(),
            uuid = uuid,
            webConsentPayload = webConsentPayload?.let { json.encodeToString(it) },
            expirationDate = expires
        )
    }
}

@Serializable
data class GDPRLegacyConsent(
    val applies: Boolean? = null,
    val categories: List<String>? = null,
    val consentAllRef: String? = null,
    val consentedToAll: Boolean? = null,
    val legIntCategories: List<String>? = null,
    val legIntVendors: List<String>? = null,
    val rejectedAny: Boolean? = null,
    val specialFeatures: List<String>? = null,
    val vendors: List<String>? = null,
    val addtlConsent: String? = null,
    val consentStatus: ConsentStatus? = null,
    val dateCreated: String? = null,
    val euconsent: String? = null,
    val grants: Map<String, VendorGrants>? = null,
    val TCData: Map<String, JsonElement>? = null,
    override val uuid: String? = null,
    val vendorListId: String? = null,
    val webConsentPayload: JsonObject? = null,
    val expirationDate: String? = null,
    val gcmStatus: GDPRConsent.GCMStatus? = null
) : LegacyCampaignConsent {
    companion object {
        const val PREFS_KEY = "sp.gdpr.key.consent.status"
    }

    override val isComplete: Boolean
        get() = parseInstant(dateCreated) != null && parseInstant(expirationDate) != null &&
            consentStatus != null && euconsent != null && grants != null

    fun toCore(): GDPRConsent {
        val (created, expires) = legacyDates(dateCreated, expirationDate)
        return GDPRConsent(
            applies = applies ?: false,
            categories = categories.orEmpty(),
            legIntCategories = legIntCategories.orEmpty(),
            legIntVendors = legIntVendors.orEmpty(),
            specialFeatures = specialFeatures.orEmpty(),
            vendors = vendors.orEmpty(),
            consentStatus = consentStatus?.toCore() ?: CoreConsentStatus(),
            dateCreated = created,
            euconsent = euconsent,
            grants = grants.orEmpty().mapValues { it.value.toCore() },
            tcData = TCData.primitives(),
            uuid = uuid,
            webConsentPayload = webConsentPayload?.let { json.encodeToString(it) },
            expirationDate = expires,
            gcmStatus = gcmStatus
        )
    }

    @Serializable
    data class VendorGrants(
        val vendorGrant: Boolean? = null,
        val purposeGrants: Map<String, Boolean>? = null
    ) {
        fun toCore() = GDPRConsent.VendorGrantsValue(
            vendorGrant = vendorGrant ?: false,
            purposeGrants = purposeGrants.orEmpty()
        )
    }

    @Serializable
    data class GranularStatus(
        val defaultConsent: Boolean? = null,
        val previousOptInAll: Boolean? = null,
        val purposeConsent: String? = null,
        val purposeLegInt: String? = null,
        val vendorConsent: String? = null,
        val vendorLegInt: String? = null
    ) {
        fun toCore() = CoreGranularStatus(
            defaultConsent = defaultConsent,
            previousOptInAll = previousOptInAll,
            purposeConsent = purposeConsent,
            purposeLegInt = purposeLegInt,
            vendorConsent = vendorConsent,
            vendorLegInt = vendorLegInt
        )
    }

    @Serializable
    data class ConsentStatus(
        val consentedAll: Boolean? = null,
        val consentedToAny: Boolean? = null,
        val granularStatus: GranularStatus? = null,
        val hasConsentData: Boolean? = null,
        val rejectedAny: Boolean? = null,
        val rejectedLI: Boolean? = null
    ) {
        fun toCore() = CoreConsentStatus(
            consentedAll = consentedAll,
            consentedToAny = consentedToAny,
            granularStatus = granularStatus?.toCore(),
            hasConsentData = hasConsentData,
            rejectedAny = rejectedAny,
            rejectedLI = rejectedLI
        )
    }
}

@Serializable
data class LegacyMetaData(
    val gdpr: GDPR? = null,
    val usnat: USNAT? = null,
    val ccpa: CCPA? = null
) {
    companion object {
        const val PREFS_KEY = "sp.key.meta.data"
    }

    @Serializable
    data class GDPR(
        val applies: Boolean,
        val sampleRate: Double?,
        val additionsChangeDate: String?,
        val legalBasisChangeDate: String?,
        val _id: String?
    ) {
        fun toCore(sampled: Boolean?) = State.GDPRState.GDPRMetaData(
            sampleRate = sampleRate?.toFloat() ?: 1.0f,
            additionsChangeDate = Instant.parse(additionsChangeDate ?: Instant.DISTANT_PAST.toString()),
            legalBasisChangeDate = Instant.parse(legalBasisChangeDate ?: Instant.DISTANT_PAST.toString()),
            vendorListId = _id,
            wasSampled = sampled,
            wasSampledAt = sampleRate?.toFloat() ?: 1.0f
        )
    }

    @Serializable
    data class USNAT(
        val applies: Boolean,
        val sampleRate: Double?,
        val additionsChangeDate: String?,
        val applicableSections: List<Int>?,
        val _id: String?
    ) {
        fun toCore(sampled: Boolean?) = State.USNatState.UsNatMetaData(
            sampleRate = sampleRate?.toFloat() ?: 1.0f,
            additionsChangeDate = Instant.parse(additionsChangeDate ?: Instant.DISTANT_PAST.toString()),
            vendorListId = _id,
            applicableSections = applicableSections ?: emptyList(),
            wasSampled = sampled,
            wasSampledAt = sampleRate?.toFloat() ?: 1.0f
        )
    }

    @Serializable
    data class CCPA(val applies: Boolean, val sampleRate: Double?) {
        fun toCore(sampled: Boolean?) = State.CCPAState.CCPAMetaData(
            sampleRate = sampleRate?.toFloat() ?: 1.0f,
            wasSampled = sampled,
            wasSampledAt = sampleRate?.toFloat() ?: 1.0f
        )
    }
}

class LegacyGDPRSampled {
    companion object {
        const val PREFS_KEY = "sp.gdpr.key.sampling.result"
    }
}

class LegacyUSNATSampled {
    companion object {
        const val PREFS_KEY = "sp.usnat.key.sampling.result"
    }
}

class LegacyCCPASampled {
    companion object {
        const val PREFS_KEY = "sp.ccpa.key.sampling.result"
    }
}

class LegacyLocalState {
    companion object {
        const val PREFS_KEY = "sp.key.messages.v7.local.state"
    }
}

class LegacyNonKeyedLocalState {
    companion object {
        const val PREFS_KEY = "sp.key.messages.v7.nonKeyedLocalState"
    }
}

class LegacyGDPRChildPmId {
    companion object {
        const val PREFS_KEY = "sp.gdpr.key.childPmId"
    }
}

class LegacyCCPAChildPmId {
    companion object {
        const val PREFS_KEY = "sp.ccpa.key.childPmId"
    }
}

class LegacyUSNATChildPmId {
    companion object {
        const val PREFS_KEY = "sp.usnat.key.childPmId"
    }
}

private val unusedSPKeys = listOf(
    "sp.gdpr.key.expiration.date",
    "sp.ccpa.key.expiration.date",
    "sp.usnat.key.expiration.date",
    "sp.gdpr.consentUUID",
    "sp.ccpa.consentUUID",
    "sp.usnat.consentUUID",
    "sp.key.config.propertyId"
)
