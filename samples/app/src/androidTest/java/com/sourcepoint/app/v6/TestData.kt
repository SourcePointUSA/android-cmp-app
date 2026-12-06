package com.sourcepoint.app.v6

object TestData {

    val CONSENT_LIST_2 = listOf(
        "Store and/or access information on a device",
        "Use limited data to select advertising",
        "Create profiles for personalised advertising",
    )

    val GDPR_CONSENT_LIST_2 = listOf(
        "Store and/or access information on a device",
        "Use limited data to select advertising",
        "Create profiles for personalised advertising",
    )

    val PM_CONSENT_LIST = listOf(
        "Store and/or access information on a device",
        "Use limited data to select advertising",
        "Create profiles for personalised advertising",
        "Understand audiences through statistics or combinations of data from different sources",
        "Our Custom Purpose",
    )

    // Didomi keeps Save disabled until every purpose of the preferences (the 9 in
    // didomi_config_gdpr.json) has an answer, so the helpers answer all of them
    val PM_ALL_PURPOSES = (PM_CONSENT_LIST + listOf(
        "GCM Analytics Storage",
        "GCM Ad Storage",
        "GCM Ad User Data",
        "GCM Ad Personalization",
    )).distinct()

    val VENDORS_LIST = listOf(
        "Unruly Group LLC",
        "QuarticON",
        "Game Accounts"
    )

    val CCPA_CONSENT_LIST = listOf(
        "Category 1",
        "Category 2",
        "Category 3",
    )

    val VENDORS_LIST_2 = listOf(
        "Deutsche Post AG",
        "Jivox Corporation",
        "Rockabox Media Ltd",
        "brand eins Medien AG",
        "Insticator"
    )

    var CONSENT_LIST = arrayOf(
        "Store and/or access information on a device",
        "Create a personalised ads profile",
        "Select personalised ads",
        "Create a personalised content profile",
        "Select personalised content",
        "Measure content performance",
        "Apply market research to generate audience insights",
        "Develop and improve products"
    )
    var PARTIAL_CONSENT_LIST =
        arrayOf("Create a personalised content profile", "Select personalised content", "Measure content performance")
    var MESSAGE = "message"
    var ACCEPT = "Accept"
    var ACCEPT_DE = "Akzeptieren"
    var SETTINGS_DE = "EINSTELLUNGEN"
    var ZUSTIMMEN = "Zustimmen"
    var REJECT = "Reject"
    var OPTIONS = "Options"
    const val CLOSE_PREFERENCES_XPATH = "//a[contains(@class, 'didomi-popup-close')]"
    var TITLE_GDPR = "GDPR Message"
    var SETTINGS_OTT_EN = "Manage Preferences"
    var ACCEPT_ALL = "Accept"
    var NETWORK = "Network"
    var REJECT_ALL = "Reject All"
    var SAVE_AND_EXIT = "Save"
    var PRIVACY_MANAGER = "privacy-manager"
    var SITE_VENDORS = "Site Vendors"
    var FEATURES = "Features"
    var PURPOSES = "Purposes"
}
