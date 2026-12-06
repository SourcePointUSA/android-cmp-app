## Integrate Didomi SDK

This change swaps Sourcepoint's consent UI, business and data layers for the [Didomi SDK](https://developers.didomi.io/cmp/mobile-sdk/android) under the hood. Consent is collected, presented and stored by Didomi. The Sourcepoint public API is kept as close as possible, however some changes are to be expected.

This file tracks what changes for clients and what stays the same, both **syntactically** (what you have to change in your code) and **semantically** (what behaves differently even if your code compiles). It is a living document: every feature that gets implemented on top of Didomi updates its status here.

> This is not the version-to-version guide. For migrations between regular SDK versions see [MIGRATION_GUIDE.md](MIGRATION_GUIDE.md).

### Status legend

| Status | Meaning |
|---|---|
| **Works** | Implemented on top of Didomi. |
| **Stub** | The method exists but is not implemented yet. It reports `SpClient.onError` and does nothing else. |
| **Ignored** | The method or argument still compiles, but has no effect. |
| **Placeholder** | Works, but returns placeholder data until the feature is implemented. |
| **Removed** | No longer exists. Your code will not compile. |

---

## 1. Update the dependency

Update the SDK version. It now pulls in `io.didomi.sdk:android` as a regular (`implementation`) dependency. Nothing else to add, and you must not add or pin Didomi yourself.

Things to expect from the new transitive dependencies (Didomi, `androidx.fragment:fragment-ktx`, and Didomi's own: AppCompat, Material, ConstraintLayout, RecyclerView, Compose, ...):

- A larger APK and possible version conflicts with the AndroidX / Material / Compose versions you already use.
- `INTERNET` and `ACCESS_NETWORK_STATE` permissions are merged into your manifest by Didomi.
- Didomi's minimum SDK is 21, the same as this SDK's.

## 2. Swap the initializer

```kotlin
// Before
val spConfig = config {
    accountId = 22
    propertyId = 16893
    propertyName = "mobile.demo"
    messLanguage = MessageLanguage.ENGLISH
    campaignsEnv = CampaignsEnv.PUBLIC
    +CampaignType.GDPR
    +(CampaignType.USNAT to setOf(ConfigOption.SUPPORT_LEGACY_USPSTRING))
}

// After
val spConfig = config {
    addDidomiConfig(
        DidomiConfig(
            apiKey = "<didomi-api-key>",
            noticeId = "<didomi-notice-id>",        // optional
        )
    )
}

// Shorthand for the common case
val spConfig = config { addDidomiConfig(apiKey = "<didomi-api-key>", noticeId = "<didomi-notice-id>") }
```

Java:

```java
// Before
SpConfig spConfig = new SpConfigDataBuilder()
    .addAccountId(22).addPropertyId(16893).addPropertyName("mobile.demo")
    .addCampaign(CampaignType.GDPR)
    .build();

// After
SpConfig spConfig = new SpConfigDataBuilder()
    .addDidomiConfig(new DidomiConfig("<didomi-api-key>", "<didomi-notice-id>"))   // or .addDidomiConfig("<didomi-api-key>", "<didomi-notice-id>")
    .build();
```

`spConsentLibLazy { ... }` takes the same `config { ... }` block, or `spConfig = ...`:

```kotlin
val consentLib by spConsentLibLazy {
    activity = this@MyActivity
    spClient = mySpClient
    config { addDidomiConfig(apiKey = "<didomi-api-key>") }
}
```

- `accountId`, `propertyId`, `propertyName` and `campaigns` are gone. The Didomi notice decides which regulation applies.
- `DidomiConfig` takes `apiKey` (required), `noticeId`, `languageCode`, `localConfigurationPath`, `remoteConfigurationUrl` and `disableDidomiRemoteConfig` (all optional). `disableDidomiRemoteConfig = true` stops Didomi from fetching its remote configuration so that only the local file is used. Use no local configuration and keep the remote one enabled in production: those options are for development and testing only.
- Validation fails fast with an `IllegalArgumentException` whose message names the field: a blank `apiKey`, or a blank (not `null`) optional value, fails when the `DidomiConfig` is created; a missing `didomiConfig` fails when `config { }` / `SpConfigDataBuilder().build()` runs (and `SpConfig.didomiConfig` is no longer nullable). Errors in `spConsentLibLazy` are thrown on first access of the lazy value.
- Didomi's other initialization parameters (provider id, country/region override, underage, `sdkPath`/`apiPath`, TV options) are not exposed.

### Config reference

| Before | Now |
|---|---|
| `accountId`, `addAccountId(...)` | **Removed** |
| `propertyId`, `addPropertyId(...)` | **Removed** |
| `propertyName`, `addPropertyName(...)` | **Removed** |
| `+CampaignType.X`, `addCampaign(...)`, `SpCampaign`, `TargetingParam` | **Removed** |
| `CampaignType`, `ConfigOption` and `CampaignType to setOf(...)` | **Removed** |
| `campaignsEnv`, `addCampaignsEnv(...)`, `CampaignsEnv` | **Removed** |
| `spGppConfig`, `addGppConfig(...)`, `SpGppConfig`, `SpGppOptionBinary`, `SpGppOptionTernary` | **Removed**. The MSPA options (covered transaction, opt-out option mode, service provider mode) are configured in the Didomi console, the Android SDK has no parameter for them. |
| `messLanguage`, `addMessageLanguage(...)` | **Works.** Mapped to a Didomi language code (e.g. `PORTUGUESE_BRAZIL` -> `pt-BR`, `CHINESE_TRADITIONAL` -> `zh-TW`, `SERBIAN_CYRILLIC` -> `sr`) and requested when Didomi initializes. `DidomiConfig.languageCode` takes precedence when set. **Breaking:** the default is now `MessageLanguage.BROWSER_DEFAULT` (new value: device language) instead of `ENGLISH`; set `ENGLISH` to keep forcing English. Didomi applies a language only if it is enabled in the notice: otherwise it keeps its own choice (device language, then the notice's default) without any error. |
| `messageTimeout`, `addMessageTimeout(...)` | **Works**, see [Timeouts](#timeouts). |
| `dismissMessageOnBackPress` (`SpCmpBuilder`, `makeConsentLib(...)`) | **Works** as before, see [Back press](#5-semantic-changes-to-be-aware-of). On the `config { }` builder the property and `dismissMessageOnBackPress(...)` stay as they were: they were never read there. |
| `addDidomiConfig(DidomiConfig(...))`, `addDidomiConfig(apiKey, noticeId, languageCode)` | **New, required** |

`connectionManager` **Works**, with one difference: it is not checked before the load. Didomi always gets to try first (it may have cached consent or a local configuration), and only when a load or Didomi itself fails while `connectionManager.isConnected` is `false`, the error reported through `SpClient.onError` is a `NoInternetConnectionException` (Didomi's message is its cause) instead of the generic `RenderingAppException`. This applies to initialization errors, the message timeout and errors Didomi reports; it does not apply to a host that is not a `FragmentActivity`. Pass your own `ConnectionManager` with `makeConsentLib(..., connectionManager)` or `SpCmpBuilder.connectionManager`; the default checks the active network of the device. `rejectAll()`, `customConsentGDPR(...)` and `clearLocalData()` report their own errors as before.

#### Breaking changes of the initializer

`SpConfig(...)` is now `SpConfig(didomiConfig, messageTimeout, messageLanguage)` (`@JvmOverloads`): `didomiConfig` is first and not nullable, the others have defaults.

```kotlin
// Before
SpConfig(messageLanguage = MessageLanguage.ENGLISH, messageTimeout = 3000, didomiConfig = null)
// After
SpConfig(didomiConfig = DidomiConfig(apiKey = "<didomi-api-key>"), messageTimeout = 3000)
```

```kotlin
// Before: a config without Didomi built, and makeConsentLib threw
config { messageTimeout = 3000 }
// After: build() throws IllegalArgumentException("didomiConfig is required: ...")
config { messageTimeout = 3000; addDidomiConfig(apiKey = "<didomi-api-key>") }
```

```kotlin
// Before: accepted and ignored
DidomiConfig(apiKey = "")
// After: IllegalArgumentException("DidomiConfig.apiKey must not be blank")
```

Together with the removals above (`accountId`, `propertyId`, `propertyName`, campaigns, `campaignsEnv`), these are all the breaking changes of the initializer. `spGppConfig`, `addGppConfig(...)` and the `SpGpp*` types are removed (see the table above).

## 3. Host Activity must be a `FragmentActivity`

Didomi's UI needs a `FragmentActivity` (for example `AppCompatActivity`). This is a **breaking change**: when the Activity you pass to `makeConsentLib` / `spConsentLibLazy` is a plain `Activity`, no consent UI is shown and `SpClient.onError` is called.

## 4. Everything else, method by method

### `SpConsentLib`

| Method | Syntax | Semantics | Status |
|---|---|---|---|
| `loadMessage()` and overloads | Unchanged | Asks Didomi whether consent is needed and shows its notice if so. `authId` is mapped to Didomi's user id and synced first (see below). `cmpViewId` is **Ignored**. `pubData` only goes along with `onAction`. Calling it again while a consent UI is displayed (e.g. from `onResume`) does nothing. | **Works** |
| `loadPrivacyManager(...)` (6 overloads) | `campaignType` argument **Removed** (see below) | All overloads open Didomi's preferences screen. `pmId`, `pmTab`, `useGroupPmIfAvailable` and `messageType` are **Ignored**. | **Works** |
| `rejectAll(campaignType)` | Now `rejectAll()` (`campaignType` **Removed** together with `CampaignType`: Didomi rejects every regulation at once). | Rejects all purposes and vendors through Didomi (`setUserDisagreeToAll`). `SpClient.onConsentReady` follows from Didomi's consent changed event, or is called right away if everything was already rejected. A displayed consent UI is **not** dismissed (call `dismissMessage()` if you want that). If Didomi is not ready yet, `SpClient.onError` is called and nothing is queued. `onConsentReady` is not called (neither from the consent changed event nor for the already-rejected case) while a `loadMessage` is still deciding whether to show the notice, that load reports the consent itself. `rejectAll()` is also ignored with an error until the SDK reports Didomi as ready. | **Works** |
| `customConsentGDPR(...)`, `deleteCustomConsentTo(...)` | Unchanged | Grants (or revokes) consent on top of the current consent through a Didomi user status transaction. Vendor and purpose ids are matched against `namespaces.sp` of Didomi's required vendors and purposes first, and then against their Didomi id, so clients already using Didomi ids keep working (a Sourcepoint id wins when both match different entities). This applies to the ids you pass in only: consents reported back carry Sourcepoint ids only. Ids matching neither are skipped: the known ones are applied and `success` is called, and the unknown ones are reported together in one `SpClient.onError` call. When none of the ids matches, `SpClient.onError` is called, nothing is changed and `success` is not called; the same when Didomi is not ready (nothing is queued). `success` is called once, on the main thread, with the resulting consent after Didomi saved it (or right away when nothing changed), and `SpClient.onConsentReady` is not called for that change. Didomi picks the legal basis: `categories` and `legIntCategories` are not told apart, a purpose in either is changed on every basis it has, and essential purposes are left as they are. `clearLocalData()` before the change is reported drops it with an error. | **Works** |
| `clearLocalData()` | Unchanged | Resets Didomi (`Didomi.reset()`): consent and user data are removed. No callback is called. A displayed consent UI is dismissed first (`onUIFinished` is called, `onSpFinished` is not). Consent events still in flight when the clear happens are dropped. Didomi stays initialized, so the next `loadMessage()` shows the notice again. Safe before Didomi is ready: Didomi then applies the reset during its initialization. | **Works** |
| `dismissMessage()` | Unchanged | Hides Didomi's notice and preferences. | **Works** |
| `showView(view)` / `removeView(view)` | Unchanged | Same helpers, used with the view from `onUIReady` / `onUIFinished`. | **Works** |
| `dispose()` | Unchanged | No longer deprecated. **Optional**: the SDK now releases Didomi's listeners by itself when the Activity is destroyed. | **Works** |
| `cleanUserDataOnError` | Unchanged | Calls `clearLocalData()` before `SpClient.onError`, for errors reported by the SDK or Didomi. Not for any error of `rejectAll()`, `customConsentGDPR(...)` or `deleteCustomConsentTo(...)` (not ready, unknown ids or Didomi throwing). | **Works** |
| `handleOnBackPress(...)` | Unchanged (already deprecated) | No effect. | **Ignored** |

`loadPrivacyManager` overloads, before and after:

```kotlin
// Before
loadPrivacyManager(pmId = "123", pmTab = PMTab.PURPOSES, campaignType = CampaignType.GDPR)
rejectAll(CampaignType.GDPR)

// After
loadPrivacyManager(pmId = "123", pmTab = PMTab.PURPOSES)   // pmId and pmTab are ignored
rejectAll()
```

`rejectAll()` is final. `loadPrivacyManager` is still being refactored: expect its signatures to change again.

### `SpClient`

| Callback | Syntax | Semantics | Status |
|---|---|---|---|
| `onUIReady(view)` | Unchanged | `view` is Didomi's WebView. It is delivered when Didomi creates it, **before the page has finished loading**. Add it with `showView(view)`. | **Works** |
| `onUIFinished(view)` | Unchanged | Remove the view with `removeView(view)`. Didomi may already have destroyed the view, so do not use it for anything else. | **Works** |
| `onConsentReady(consent)` | Unchanged | Called when the user's consent changes, and when no UI is needed (before `onSpFinished`). The `SPConsents` payload is mapped from Didomi, see [Consent data](#consent-data). | **Works** |
| `onSpFinished(consents)` | Unchanged | Called when Didomi's UI is finished, or right after `onConsentReady` when no UI is needed. Same payload. | **Works** |
| `onError(error)` | Unchanged | Didomi errors arrive as `RenderingAppException(description)`. Timeouts and missing-`FragmentActivity` also arrive here. | **Works** |
| `onAction(view, consentAction)` | Unchanged | Called on the main thread when the user clicks in Didomi's UI, with the `view` from `onUIReady`. `actionType` is `ACCEPT_ALL` (notice agree, preferences agree to all), `REJECT_ALL` (notice disagree, preferences disagree to all), `SAVE_AND_EXIT` (preferences save) or `SHOW_OPTIONS` (notice "learn more" and "view vendors", approximate: Didomi has no event for the options button itself). `pubData` is the one given to `loadMessage`, `consentLanguage` is the requested language (see the Language row), `messageId` is empty and the other fields are empty or `null`. **The returned action is ignored**: Didomi has already applied the choice, and neither the type nor `pubData` can be changed or sent to a server. `MSG_CANCEL` (notice) and `PM_DISMISS` (preferences) are only produced by the Back key when `dismissMessageOnBackPress` is `true`, `CUSTOM` never (Didomi has no event for dismissing without a choice, or for custom actions). **US notices emit no click event**: when the user's choice changes while a US notice is displayed and no action was reported, `onAction` is called right before `onUIFinished` with the type inferred from the choice (`ACCEPT_ALL` when every purpose is on, `REJECT_ALL` when none is, `SAVE_AND_EXIT` otherwise). Not called for choices made with `rejectAll()`, nor when no UI view was delivered (e.g. the preferences opened with `loadPrivacyManager`) or after `clearLocalData()`. The order against `onConsentReady` is not guaranteed: Didomi saves asynchronously, the action usually arrives first but may come after. | **Works** (approximate) |
| `onNativeMessageReady(...)`, `onMessageReady(...)` | **Removed** | Native messages are no longer supported. | **Removed** |
| `onNoIntentActivitiesFound(url)` | Unchanged | Never called. | **Ignored** |
| `onMessageInactivityTimeout()` | Unchanged | Never called. | **Ignored** |

**`onAction` limits**

- It runs on the main thread, like every `SpClient` callback.
- `MSG_CANCEL` and `PM_DISMISS` are only reported when the user presses Back with `dismissMessageOnBackPress` enabled (Didomi has no event for dismissing without a choice); `CUSTOM` is never reported.
- `SHOW_OPTIONS` is approximate: Didomi has no event for the options button itself, so the notice's "learn more" and "view vendors" clicks stand in for it.
- Actions from the preferences opened with `loadPrivacyManager` are not reported, because no view is delivered for them.
- Choices made with `rejectAll()` or `customConsentGDPR(...)` are not reported as actions.
- The order against `onConsentReady` is not guaranteed.
- The returned action is ignored and `pubData` is never sent to a server.

### Removed types and functions

| Removed | Notes |
|---|---|
| `CampaignType`, `CampaignsEnv`, `SpCampaign`, `TargetingParam`, `ConfigOption` | The Didomi notice decides the regulation. |
| `NativeMessageController`, `MessageStructure` and the native message model | Native messages are no longer supported. |
| `NativeMessageActionType` | Same. |
| `ConsentAction.campaignType`, `SPConsentAction.campaignType` | No campaigns. |
| `SPConsentAction.toCore()` | Sourcepoint core is no longer used. |
| `SpUtils.campaignApplies(...)` | No campaigns. |

## 5. Semantic changes to be aware of

### Threading

All `SpClient` callbacks now run on the **main thread**. Before, `onSpFinished` and `onAction` ran on a worker thread.

### Timeouts

`messageTimeout` now covers Didomi's initialization and the creation of its notice. When it is exceeded, `onError(RenderingAppException)` is called. The timeout stops once Didomi reports that its UI is ready. A UI that shows up after the timeout is still delivered through `onUIReady`.

### Consent data

`SPConsents` is built from Didomi's current user status every time it is read (`onConsentReady`, `onSpFinished`). If Didomi is not ready, every campaign is `null`.

**Only the campaign of the regulation that applies to the user is filled** (Sourcepoint used to return every campaign). Each filled campaign has `applies = true`. Before the user has made a choice (Didomi's `shouldUserStatusBeCollected()`), it is an empty consent that applies.

| Didomi regulation | Filled in `SPConsents` |
|---|---|
| GDPR | `gdpr`. Also `globalcmp` when the notice has no TCF and no GPP string. |
| CCPA (legacy `ccpa`, deprecated in Didomi) | `ccpa`, no notice can be shown (see below) |
| CPRA and the other US state laws | `usNat` (never `ccpa`). Also `globalcmp` when the notice is mixed and there is no USNat GPP section. |
| Custom | `globalcmp` only |
| None | nothing |

`preferences` is always `null`.

**Legacy CCPA (`ccpa` regulation).** The legacy `ccpa` regulation is **not usable**: no consent notice is shown for it, so a user cannot make a choice through the UI. Didomi deprecated it (`The CCPA regulation is no longer valid. CPRA should be used instead.`, logged on initialization). Cause (verified on an emulator): in manual UI mode Didomi only works with its WebView UI, and Didomi's web SDK has no UI module for the legacy `ccpa` regulation (its WebView logs `No UI module is available for the current configuration. The notice will not be displayed.`), so `onUIReady` is reported with a blank WebView and no error. Didomi's native UI does render the CCPA notice, but it ignores manual UI mode: Didomi reports an initialization error, `onError` is called, and `onUIReady` / `onUIFinished` are never called while the notice is on screen. A fix needs Didomi to add a `ccpa` module to its web SDK or to support manual UI mode in its native UI. `SPConsents.ccpa` was the empty consent in every experiment below (source reading: `mapCcpa` fills it only once Didomi holds a choice, e.g. one made programmatically, which was not tested). Use the `cpra` regulation (or another US state law) in the Didomi configuration: it is reported in `SPConsents.usNat`, never in `SPConsents.ccpa`.

Verified on an emulator (sample app with a `ccpa` local configuration that has `"ccpa": {"lspa": true}`, Didomi manual UI mode, 6 launches), unless marked otherwise:

- **No notice (verified).** `loadMessage` reports `onUIReady` with the `DidomiConsentWebView` (5 of 6 launches; the 6th reported `onError` with `RenderingAppException: Didomi consent UI was not ready within 5000 ms`, cause not investigated). The WebView stays blank because the Didomi Web SDK it hosts logs `Didomi - No UI module is available for the current configuration. The notice will not be displayed.` That message does not appear with a GDPR configuration. No `onConsentReady` or `onSpFinished` follows since the user cannot choose anything. An app that adds the view in `onUIReady` shows a blank full-screen view.
- **Consent already in `IABUSPrivacy_String` is not picked up (verified).** With `IABUSPrivacy_String = 1YNN` in the default `SharedPreferences` before launch, Didomi overwrote it with `1NNY` during initialization (its CCPA storage writes `1`, opportunity to opt out, user opted out, LSPA from the configuration; here no choice was made and the value was still written). `SpUtils.userConsents().ccpa` was `uspstring = 1---`, `status = null`, `uuid = null`, `applies = true`. The SDK only reads the key for an existing choice (source reading: `DidomiConsentMapper.mapCcpa`, used when Didomi holds a choice), it never imports it.
- **Migration of Sourcepoint's stored CCPA consent (partially verified).** Didomi's source has a CCPA migrator (`SPCCPAMigrator`, `rejectedAll`, `consentedAll`, or the rejected vendors and categories) that reads the `sp.state` JSON of the old Sourcepoint SDK, key `ccpa.consents`. With a seeded `sp.state` (CCPA `rejectedAll = true`) it was found and, with a 2024 `dateCreated`, rejected as invalid (the Didomi source says expired or invalid): `Migrated Sourcepoint consent for regulation CCPA is not valid, ignoring it`. With a recent `dateCreated` no such warning was logged, but `SpUtils.userConsents().ccpa` was still the empty consent (`1---`, `status = null`, `uuid = null`) and `onUIReady` was still reported. Whether the migrated token is kept and exposed in `SPConsents.ccpa` is **not established**. A client must not rely on the migration of CCPA consent.
- **Answer to "can CCPA consent be migrated without showing a Didomi CCPA notice?"** Not in a way that is verified to work: no mode that migrates and stays silent for `ccpa` exists in the sources, the migration result did not reach `SPConsents.ccpa` in the experiment, and `loadMessage` still reports `onUIReady` with a blank WebView (and no error) for this regulation. Clients that have CCPA consent from the old SDK should move to `cpra` / a US state law (migration of `usNat` consent was not tested).

`SPConsents` for other US laws (source reading only): `DidomiConsentMapper` reports `cpra` and every other US state law in the mapper's list (`vcdpa`, `cpra`, `cpa`, `ctdpa`, `ucpa`, `dpdpa`, `fdbr`, `icdpa`, `incdpa`, `kcdpa`, `mcdpa`, `mncdpa`, ...) in `usNat` only. There is no stand-alone replacement for `ccpa.uspstring`; whether the CCPA section (GPP section 6) is exposed in `usNat` was not verified.

GDPR:

- `uuid` is Didomi's user id. `dateCreated` is Didomi's creation date (UTC ISO 8601; `null` when Didomi has none, now if it can't be parsed). `euconsent` is Didomi's TC string, which is empty for notices without TCF.
- `tcData` has `IABTCF_TCString`, `IABTCF_AddtlConsent` and `IABTCF_gdprApplies` (always `1`), plus the standard `IABTCF_*` keys that Didomi stores in the default `SharedPreferences`. Numeric keys keep the type stored in `SharedPreferences` (`Int`, `Long` or `Float`).
- `grants` has one entry per vendor Didomi reports that has a Sourcepoint id, including rejected ones. The key is the Sourcepoint vendor id (`namespaces.sp`). Vendors without one are not reported, a Didomi id is never used in its place. `purposeGrants` only lists purposes that have a Sourcepoint id. A vendor is granted when Didomi reports it as enabled; its purposes only fill `purposeGrants`.
- `acceptedCategories` are the Sourcepoint ids of the enabled purposes that at least one vendor uses for consent, sorted. Purposes without a Sourcepoint id are not reported.
- `consentStatus` is derived from vendors and purposes (GDPR and CCPA count every vendor and purpose Didomi reports, including those without a Sourcepoint id; US states and `globalcmp` only count the reported ones, so a rejection of a purpose without a Sourcepoint id is not visible there; `granularStatus` has no `previousOptInAll` or `defaultConsent` data, both `false`; `legalBasisChanges` and `vendorListAdditions` are `null`).
- `googleConsentMode` is `null`. Didomi pushes Google Consent Mode to Firebase itself.
- `webConsentPayload` is `null`, so `WebView.preloadConsent` has nothing to inject.

US notices store the choices as legitimate interest, which Didomi's `currentUserStatus` does not look at, so for US regulations a purpose is on when it is accepted as consent or legitimate interest (and not refused as legitimate interest), a vendor is on when all its purposes that have a status are on (US notices have no choice per vendor), and a stored choice means nothing is left to collect (Didomi's `shouldUserStatusBeCollected()` stays `true` after the choice because the consent half of its status stays incomplete). This uses Didomi's deprecated `userStatus` for the legitimate interest lists.

US states and `globalcmp`: `vendors` and `categories` list everything Didomi requires (in Didomi's order), `consented = false` when there is no choice for it. Vendors and categories without a Sourcepoint id are skipped. `consentStrings` and `gppData` come from the IAB GPP keys that Didomi stores in the default `SharedPreferences` (`IABGPP_HDR_Version`, `IABGPP_HDR_Sections`, `IABGPP_HDR_GppString`, `IABGPP_GppSID`, `IABGPP_<id>_String` for the ids listed in `IABGPP_HDR_Sections`). They are read as stored, never parsed or re-encoded. `gppData` (and `consentStrings`, and the CCPA section 6 lookup) is empty when Didomi has no GPP string for the user, when `IABGPP_HDR_Sections` is missing, or when the stored `IABGPP_HDR_GppString` differs from Didomi's own GPP string (the keys are shared storage). A section listed in `IABGPP_HDR_Sections` whose `IABGPP_<id>_String` is not stored yet is left out of `consentStrings`. `statuses` has no `sell`, `share`, `sensitiveData` or `gpc` information.

CCPA: `uspstring` comes from `IABGPP_6_String`, else `IABUSPrivacy_String`, else `1---`. `signedLspa` is the fourth character of it.

New consent fields (additive API change):

These fields exist in Sourcepoint's core model and are now exposed by the Android models. Adding them does not break clients: they are new properties with default values, and the constructors of the `*Internal` classes got the new parameters last, with defaults. Code that implements the interfaces itself keeps working, in Kotlin and in Java: the SDK is built with `-Xjvm-default=all-compatibility`, so the new members are real JVM default methods (Java implementors do not have to implement them, and Kotlin implementors compiled against an older SDK version do not throw `AbstractMethodError`), and `DefaultImpls` is kept for Kotlin clients on older compilers. Clients normally only consume these interfaces. `PreferencesConsent` has nothing new. The names follow the existing `acceptedCategories` (core calls them `vendors`, `legIntVendors`, `legIntCategories`, `specialFeatures`).

| Model | Field | Type | Didomi source |
| --- | --- | --- | --- |
| `GDPRConsent` | `expirationDate` | `String?` (ISO-8601) | `created` plus one year (same rule as core), `null` without a creation date |
| `GDPRConsent` | `acceptedVendors` | `List<String>` | Enabled vendors that have consent purposes, as Sourcepoint ids (`namespaces.sp`). Vendors without one are skipped |
| `GDPRConsent` | `acceptedLegIntVendors` | `List<String>` | Enabled vendors that have legitimate-interest purposes, as Sourcepoint ids |
| `GDPRConsent` | `acceptedLegIntCategories` | `List<String>` | Enabled purposes that at least one required vendor claims by legitimate interest, as Sourcepoint ids. Purposes without one are dropped |
| `GDPRConsent` | `acceptedSpecialFeatures` | `List<String>` | Always empty: Didomi's user status has no per-special-feature state |
| `CCPAConsent` | `dateCreated`, `expirationDate` | `String?` | `created`, and `created` plus one year |
| `UsNatConsent` | `expirationDate` | `String?` | `created` plus one year |
| `GlobalCmpConsent` | `expirationDate` | `String?` | `created` plus one year |
| `GlobalCmpConsent` | `acceptedCategories` | `List<String>` | Ids of the categories with `consented = true` |
| `GlobalCmpConsent` | `gpcEnabled` | `Boolean?` | Always `null`, Didomi has no equivalent |

Before a user has made a choice the lists are empty and `expirationDate` is `null`. These fields are not part of the `preloadConsent` web view payload, which still only carries `uuid` and `webConsentPayload`. Not added on purpose: core's `rejectedAll` and `consentedAll` on CCPA (derivable from `status`) and `systemId` on consentables (no Didomi source).

Known gaps:

- **Purposes (categories) need a Didomi Android release with `Purpose.namespaces`.** Purposes are reported by their Sourcepoint id (`namespaces.sp`), items without one are never reported and Didomi and Sourcepoint ids are never assumed to match. `acceptedCategories`, `grants[...].purposeGrants`, `acceptedLegIntCategories`, the US and `globalcmp` `categories` and CCPA `rejectedCategories` are filled for purposes that have one, which requires a Didomi Android release containing `Purpose.namespaces` (not published yet). Only custom purposes of the notice configuration (`app.customPurposes`, including a custom purpose reusing a standard purpose id) carry `namespaces.sp`; standard IAB purposes and special features come from the SDK configuration without namespaces, so they are not reported. Custom purposes that no required vendor references are still reported, they are resolved from the purposes Didomi keeps a status for. Purposes without a user choice (essential-only) are not listed in `categories`.
- **TCF keys need a notice config downloaded from Didomi.** Didomi enables the TCF (`app.vendors.iab`) only when the Didomi SDK is a debug build or the notice configuration was downloaded from Didomi (its `canBeEnabled` guard). With `DidomiConfig.localConfigurationPath` or `remoteConfigurationUrl` on a release Didomi SDK, Didomi stores `IABTCF_gdprApplies = 0` and no `IABTCF_TCString`, `IABTCF_PurposeConsents`, `IABTCF_VendorConsents` or the other consent keys (only the CMP id key `IABTCF_CmpSdkID` is written). Adding an IAB block to a local config does not change this, so the sample `didomi_config_gdpr.json` is not at fault and the full IABTCF end-to-end test stays ignored in the sample app. Production apps use the Didomi-hosted config and are not affected. `IABTCF_EnableAdvertiserConsentMode` is stored by Didomi as a Boolean.
- Before a user has made a choice, `ccpa.uspstring` is `1---` (not applicable, no choice recorded) and `dateCreated` is `null`.
- GPP data is read from Didomi's generic `IABGPP_*` keys, which Didomi only re-syncs to the current regulation when it initializes and never clears on reset. Reads are gated on Didomi's `currentUserStatus.gppString` being non-empty, and section strings are read only for ids in `IABGPP_HDR_Sections`, but data can briefly lag right after a consent change while Didomi saves asynchronously.

### Storage

Didomi owns consent storage. `SpUtils.userConsents()` returns the consent Didomi holds, mapped like `SpConsentLib.getUserConsents()` (every campaign is `null` until Didomi is ready; Sourcepoint's old state is no longer read). `SpUtils.clearAllData()` resets Didomi (through the live `SpConsentLib`, which also dismisses a displayed consent UI; when Didomi is not ready yet the reset is applied at its initialization), clears Sourcepoint's former local state and removes the `IABTCF_*`, `IABGPP_*` and `IABUSPrivacy_String` keys (Didomi never clears the GPP ones). It is safe from any thread (Didomi is reset on the main thread and a background caller waits for it, at most 3 seconds, before the other wipes run; a `SpConsentLib` that was disposed is not used, Didomi alone is reset); each step runs even if another fails, and failures, including a refused Didomi reset, are only logged. The context overloads stay deprecated.

### Google Consent Mode

`googleConsentMode` on the consent is `null`. Remove any code that derives Google Consent Mode signals from it. Didomi's own Google Consent Mode support is not covered here yet.

### Messages and platforms

| Area | Now |
|---|---|
| Native messages | **No longer supported.** |
| OTT / Android TV messages (`MessageType.OTT`, `LEGACY_OTT`) | **No longer supported.** `messageType` is ignored. |
| `authId` | **Works.** Set as Didomi's organization user id (`Didomi.setUser`) once Didomi is ready, which syncs the user's consent across devices. The load waits for the sync (`SyncReadyEvent` or `SyncErrorEvent`, bounded by the message timeout) before deciding whether a notice is needed, so consent given on another device means no notice. If the sync fails the load goes on with the local consent, and the next `loadMessage` with that `authId` tries again. The same `authId` is synced only once: `loadMessage` repeated from `onResume`, even while the sync is running, does not sync again. A different `authId` syncs the new user (Didomi resets the local consent when the user changes and sync is enabled in the notice). A `null` or empty `authId` leaves the current user in place, it does **not** log out: to forget the user use `clearLocalData()` once implemented. A different `authId` passed while a consent UI is displayed is ignored, like any `loadMessage` then. Sync must be enabled in the Didomi console, otherwise the user is set but no consent is applied. |
| `pubData` | **Works** as data on `onAction`: the `pubData` of the last `loadMessage` that was not ignored is copied into every action reported while that UI is displayed (it is not sent to any server). `loadPrivacyManager` does not take it. |
| Language | Resolved once: `DidomiConfig.languageCode` if not blank, else `messLanguage` mapped to a Didomi code, else Didomi decides (device language). Passed to Didomi at initialization, or applied with `updateSelectedLanguage` if Didomi was already ready (readiness is held back until Didomi confirms or rejects the change, at most 2 s, so a notice is not shown in the previous language). The language is fixed by the config: it cannot change afterwards. `consentLanguage` on `onAction` is the requested code, which may differ from what Didomi displays when the notice does not enable it. |
| Back press | As before. With `dismissMessageOnBackPress = true` (default) the Back key on the consent UI reports `onAction` with `MSG_CANCEL` (notice) or `PM_DISMISS` (preferences) and dismisses it without consent (`onUIFinished`, then `onSpFinished`). With `false` Back is swallowed and the message stays. The returned action is ignored. It is a key listener on the view handed to `onUIReady`, so it only fires while that view has focus (the SDK requests focus after `onUIReady`); if your Activity handles Back before the view does, call `dismissMessage()` yourself. |

### Rotation and lifecycle

Create the library in the Activity and call `loadMessage()` in `onResume()`, as before. Declare `android:configChanges="orientation|screenSize"` as before. Without it, the Activity is recreated and a new library instance takes over.

## 6. Existing users

Didomi can migrate consent stored by the Sourcepoint SDK (`sp.state`) into its own state on first launch, so migrated users keep their choices. This depends on the Didomi build being used and has not been verified from the Android SDK yet.

The migration of consent stored by pre-7.x versions (`migrateLegacyToNewState`) has been **removed**: it needed the `accountId` and `propertyId` that are no longer part of the configuration.

---

## Open items

Features that still have to be implemented on top of Didomi:

- [x] Consent mapping: Didomi to `SPConsents` (GDPR, CCPA, US states, `globalcmp`)
- [x] Report purposes (categories) in the mapping by `namespaces.sp` (requires a Didomi Android release containing `Purpose.namespaces`)
- [x] `rejectAll()`
- [x] `customConsentGDPR(...)` / `deleteCustomConsentTo(...)`
- [x] `clearLocalData()` backed by Didomi
- [x] `clearAllData()` and `userConsents()` in `SpUtils` backed by Didomi (the Didomi singleton wiring is compile-checked only, not run on a device)
- [x] Add the missing consent fields to the Android models (expiration date, accepted vendors, accepted legitimate-interest vendors and categories, special features) and map them. `accepted*` lists are distinct and sorted
- [x] `onAction(...)`: click events mapped to `ACCEPT_ALL`, `REJECT_ALL`, `SAVE_AND_EXIT`, `SHOW_OPTIONS` (approximate). Dismissal and custom actions have no Didomi signal
- [x] `authId`
- [x] `pubData` (delivered with `onAction`)
- [x] Refactor `rejectAll` signature: `rejectAll()` without arguments
- [ ] Refactor `loadPrivacyManager` signatures
- [x] Language handling (`messLanguage` mapped, `DidomiConfig.languageCode` takes precedence)
- [ ] Android TV
- [x] Final initializer: `DidomiConfig` validated, `didomiConfig` required and non-null, Sourcepoint-only leftovers deprecated
