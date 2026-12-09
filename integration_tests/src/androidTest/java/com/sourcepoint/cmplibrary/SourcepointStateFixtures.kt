package com.sourcepoint.cmplibrary

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Hand written `sp.state` documents: the state the previous (Sourcepoint) SDK saved in the default SharedPreferences.
 * They use the ids of the sample app's local Didomi configurations (`didomi_config_gdpr.json`, `didomi_config_usnat.json`),
 * the same data as the iOS `SPDidomiMigrationSpec`. Dates are relative to now since Didomi only migrates a consent that
 * has not expired.
 */
object SourcepointStateFixtures {
    const val GDPR_UUID = "sp-seeded-gdpr-uuid"
    const val USNAT_UUID = "sp-seeded-usnat-uuid"
    const val GLOBAL_CMP_UUID = "sp-seeded-globalcmp-uuid"

    val GDPR_VENDORS = setOf("5e7ced57b8e05c485246cce0", "5e7e1298b8e05c4854221be9", "5f1b2fbeb8e05c306f2a1eb9", "5ff4d000a228633ac048be41")
    val US_VENDORS = setOf("5e37fc3e56a5e60e003a7120", "602f88b0a228631ff1133d19", "5e71706f69966540e4554efd")
    private val US_CATEGORIES = listOf(
        "65a6a785cc78fac48ab34e65" to 5, "65a6a785cc78fac48ab34e6a" to 4, "65a6a785cc78fac48ab34e6f" to 6,
        "65a6a785cc78fac48ab34e74" to 7, "65a6a785cc78fac48ab34e79" to 8, "65a6a785cc78fac48ab34e7e" to 9,
        "65a6a785cc78fac48ab34e83" to 10, "65a6a785cc78fac48ab34e88" to 11, "65a6a785cc78fac48ab34e8d" to 12,
        "65a6a785cc78fac48ab34e92" to 13, "65a6a785cc78fac48ab34e97" to 15, "65a6a785cc78fac48ab34e9c" to 14,
        "648c9c48e17a3c7a82360c54" to 3
    )
    val US_CATEGORY_IDS = US_CATEGORIES.map { it.first }.toSet()

    const val DAY_MILLIS = 24L * 60 * 60 * 1000

    /** Well in the past: expired for any consent duration. */
    const val EXPIRED_DATE = "2024-03-15T10:00:00.000Z"

    /** `dateCreated` as Sourcepoint stores it: ISO-8601, UTC, milliseconds. */
    fun isoDate(millis: Long): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.ENGLISH)
        .apply { timeZone = TimeZone.getTimeZone("UTC") }
        .format(Date(millis))

    fun daysAgo(days: Long): String = isoDate(System.currentTimeMillis() - days * DAY_MILLIS)

    fun gdpr(acceptAll: Boolean, dateCreated: String): String = """
        "gdpr": {
          "consents": {
            "uuid": "$GDPR_UUID",
            "applies": true,
            "vendors": ${if (acceptAll) GDPR_VENDORS.json() else "[]"},
            "categories": ${if (acceptAll) """["608bad95d08d3112188e0e29","608bad95d08d3112188e0e36","608bad96d08d3112188e0e59","60b65857619abe242bed971e","65c4a19739cd2b04ba0cb49c","65c4a19739cd2b04ba0cb4a6","65c4a19739cd2b04ba0cb4b0","65c4a19739cd2b04ba0cb4ba","608bad95d08d3112188e0e2f"]""" else "[]"},
            "legIntVendors": ${if (acceptAll) """["5f1b2fbeb8e05c306f2a1eb9"]""" else "[]"},
            "legIntCategories": ${if (acceptAll) """["608bad95d08d3112188e0e2f"]""" else "[]"},
            "grants": {
              "5e7ced57b8e05c485246cce0": {"vendorGrant": $acceptAll, "purposeGrants": {"60b65857619abe242bed971e": $acceptAll, "608bad95d08d3112188e0e29": $acceptAll, "608bad95d08d3112188e0e36": $acceptAll, "608bad96d08d3112188e0e59": $acceptAll}},
              "5e7e1298b8e05c4854221be9": {"vendorGrant": $acceptAll, "purposeGrants": {"65c4a19739cd2b04ba0cb4a6": $acceptAll, "65c4a19739cd2b04ba0cb4b0": $acceptAll, "65c4a19739cd2b04ba0cb4ba": $acceptAll, "65c4a19739cd2b04ba0cb49c": $acceptAll}},
              "5f1b2fbeb8e05c306f2a1eb9": {"vendorGrant": $acceptAll, "purposeGrants": {"608bad95d08d3112188e0e2f": $acceptAll, "608bad95d08d3112188e0e29": $acceptAll}},
              "5ff4d000a228633ac048be41": {"vendorGrant": $acceptAll, "purposeGrants": {"608bad95d08d3112188e0e2f": $acceptAll, "608bad95d08d3112188e0e3d": $acceptAll, "608bad95d08d3112188e0e36": $acceptAll}}
            },
            "dateCreated": "$dateCreated"
          }
        }
    """.trimIndent()

    private fun usConsents(uuid: String, consented: Boolean, dateCreated: String): String = """
        "consents": {
          "uuid": "$uuid",
          "applies": true,
          "dateCreated": "$dateCreated",
          "userConsents": {
            "categories": [${US_CATEGORIES.joinToString(",") { (id, systemId) -> """{"_id": "$id", "consented": $consented, "systemId": $systemId}""" }}],
            "vendors": [${US_VENDORS.joinToString(",") { """{"_id": "$it", "consented": $consented}""" }}]
          }
        }
    """.trimIndent()

    fun usNat(consented: Boolean, dateCreated: String): String = """"usNat": {${usConsents(USNAT_UUID, consented, dateCreated)}}"""

    /** Sourcepoint's Global CMP campaign: same shape as USNat. */
    fun globalCmp(consented: Boolean, dateCreated: String): String = """"globalcmp": {${usConsents(GLOBAL_CMP_UUID, consented, dateCreated)}}"""

    /** Legacy CCPA, which the sample configurations do not resolve to: a campaign the config has no use for. */
    fun ccpa(rejectedAll: Boolean, dateCreated: String): String = """
        "ccpa": {
          "consents": {
            "uuid": "sp-seeded-ccpa-uuid",
            "applies": true,
            "consentedAll": ${!rejectedAll},
            "rejectedAll": $rejectedAll,
            "rejectedVendors": [],
            "rejectedCategories": [],
            "dateCreated": "$dateCreated",
            "status": "${if (rejectedAll) "rejectedAll" else "consentedAll"}"
          }
        }
    """.trimIndent()

    /** An `sp.state` with the given campaign entries, plus the empty Global CMP entry Sourcepoint always writes. */
    fun state(vararg campaigns: String): String {
        val hasGlobalCmp = campaigns.any { it.trimStart().startsWith("\"globalcmp\"") }
        val entries = if (hasGlobalCmp) {
            campaigns.toList()
        } else {
            campaigns.toList() + """"globalcmp": {"consents": {"applies": false, "dateCreated": "", "userConsents": {"vendors": [], "categories": []}}}"""
        }
        return "{${entries.joinToString(",")}}"
    }

    private fun Set<String>.json() = joinToString(prefix = "[", postfix = "]") { "\"$it\"" }
}
