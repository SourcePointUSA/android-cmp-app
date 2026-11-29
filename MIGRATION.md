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
    messLanguage = MessageLanguage.ENGLISH          // optional
    addDidomiConfig(
        DidomiConfig(
            apiKey = "<didomi-api-key>",
            noticeId = "<didomi-notice-id>",        // optional
        )
    )
}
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
    .addDidomiConfig(new DidomiConfig("<didomi-api-key>", "<didomi-notice-id>"))
    .build();
```

- `accountId`, `propertyId`, `propertyName` and `campaigns` are gone. The Didomi notice decides which regulation applies.
- `makeConsentLib` and `spConsentLibLazy` throw an `IllegalArgumentException` when `didomiConfig` is missing.
- `DidomiConfig` takes `apiKey` (required), `noticeId`, `languageCode`, `localConfigurationPath` and `remoteConfigurationUrl` (all optional). Use no local configuration in production: a local config is for development and testing only.
- The initializer is expected to change again in a future release. Treat `DidomiConfig` as provisional.

### Config reference

| Before | Now |
|---|---|
| `accountId`, `addAccountId(...)` | **Removed** |
| `propertyId`, `addPropertyId(...)` | **Removed** |
| `propertyName`, `addPropertyName(...)` | **Removed** |
| `+CampaignType.X`, `addCampaign(...)`, `SpCampaign`, `TargetingParam` | **Removed** |
| `CampaignType`, `ConfigOption` and `CampaignType to setOf(...)` | **Removed** |
| `campaignsEnv`, `addCampaignsEnv(...)`, `CampaignsEnv` | **Removed** |
| `spGppConfig`, `addGppConfig(...)` | **Ignored** |
| `messLanguage`, `addMessageLanguage(...)` | **Ignored.** Use `DidomiConfig.languageCode` (`null` = device language). |
| `messageTimeout`, `addMessageTimeout(...)` | **Works**, see [Timeouts](#timeouts). |
| `dismissMessageOnBackPress` | **Ignored** for Didomi's view. |
| `addDidomiConfig(DidomiConfig(...))` | **New, required** |

`makeConsentLib(...)` still accepts a `connectionManager`, but it is **Ignored**: Sourcepoint's network layer is no longer used.

## 3. Host Activity must be a `FragmentActivity`

Didomi's UI needs a `FragmentActivity` (for example `AppCompatActivity`). This is a **breaking change**: when the Activity you pass to `makeConsentLib` / `spConsentLibLazy` is a plain `Activity`, no consent UI is shown and `SpClient.onError` is called.

## 4. Everything else, method by method

### `SpConsentLib`

| Method | Syntax | Semantics | Status |
|---|---|---|---|
| `loadMessage()` and overloads | Unchanged | Asks Didomi whether consent is needed and shows its notice if so. `authId` is mapped to Didomi's user id and synced first (see below). `pubData` and `cmpViewId` are **Ignored** for now. Calling it again while a consent UI is displayed (e.g. from `onResume`) does nothing. | **Works** |
| `loadPrivacyManager(...)` (6 overloads) | `campaignType` argument **Removed** (see below) | All overloads open Didomi's preferences screen. `pmId`, `pmTab`, `useGroupPmIfAvailable` and `messageType` are **Ignored**. | **Works** |
| `rejectAll(campaignType)` | Now `rejectAll()` | Rejects all purposes and vendors through Didomi (`setUserDisagreeToAll`). `SpClient.onConsentReady` follows from Didomi's consent changed event, or is called right away if everything was already rejected. A displayed consent UI is **not** dismissed (call `dismissMessage()` if you want that). If Didomi is not ready yet, `SpClient.onError` is called and nothing is queued. `onConsentReady` is not called (neither from the consent changed event nor for the already-rejected case) while a `loadMessage` is still deciding whether to show the notice, that load reports the consent itself. `rejectAll()` is also ignored with an error until the SDK reports Didomi as ready. | **Works** |
| `customConsentGDPR(...)`, `deleteCustomConsentTo(...)` | Unchanged | Not implemented yet. The success callback is never called. | **Stub** |
| `clearLocalData()` | Unchanged | Resets Didomi (`Didomi.reset()`): consent and user data are removed. No callback is called. A displayed consent UI is dismissed first (`onUIFinished` is called, `onSpFinished` is not). Consent events still in flight when the clear happens are dropped. Didomi stays initialized, so the next `loadMessage()` shows the notice again. Safe before Didomi is ready: Didomi then applies the reset during its initialization. | **Works** |
| `dismissMessage()` | Unchanged | Hides Didomi's notice and preferences. | **Works** |
| `showView(view)` / `removeView(view)` | Unchanged | Same helpers, used with the view from `onUIReady` / `onUIFinished`. | **Works** |
| `dispose()` | Unchanged | No longer deprecated. **Optional**: the SDK now releases Didomi's listeners by itself when the Activity is destroyed. | **Works** |
| `cleanUserDataOnError` | Unchanged | Calls `clearLocalData()` before `SpClient.onError`, for errors reported by the SDK or Didomi. Not for the "not implemented" errors of the stubs, nor for any error of `rejectAll()` (not ready, or Didomi throwing). | **Works** |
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

These two are still being refactored. Expect their signatures to change again.

### `SpClient`

| Callback | Syntax | Semantics | Status |
|---|---|---|---|
| `onUIReady(view)` | Unchanged | `view` is Didomi's WebView. It is delivered when Didomi creates it, **before the page has finished loading**. Add it with `showView(view)`. | **Works** |
| `onUIFinished(view)` | Unchanged | Remove the view with `removeView(view)`. Didomi may already have destroyed the view, so do not use it for anything else. | **Works** |
| `onConsentReady(consent)` | Unchanged | Called when the user's consent changes, and when no UI is needed (before `onSpFinished`). The `SPConsents` payload is mapped from Didomi, see [Consent data](#consent-data). | **Works** |
| `onSpFinished(consents)` | Unchanged | Called when Didomi's UI is finished, or right after `onConsentReady` when no UI is needed. Same payload. | **Works** |
| `onError(error)` | Unchanged | Didomi errors arrive as `RenderingAppException(description)`. Timeouts and missing-`FragmentActivity` also arrive here. | **Works** |
| `onAction(view, consentAction)` | Unchanged | **Never called** yet. | **Stub** |
| `onNativeMessageReady(...)`, `onMessageReady(...)` | **Removed** | Native messages are no longer supported. | **Removed** |
| `onNoIntentActivitiesFound(url)` | Unchanged | Never called. | **Ignored** |
| `onMessageInactivityTimeout()` | Unchanged | Never called. | **Ignored** |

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
| CCPA (deprecated in Didomi) | `ccpa` |
| CPRA and the other US state laws | `usNat` (never `ccpa`). Also `globalcmp` when the notice is mixed and there is no USNat GPP section. |
| Custom | `globalcmp` only |
| None | nothing |

`preferences` is always `null`.

GDPR:

- `uuid` is Didomi's user id. `dateCreated` is Didomi's creation date (UTC ISO 8601; `null` when Didomi has none, now if it can't be parsed). `euconsent` is Didomi's TC string, which is empty for notices without TCF.
- `tcData` has `IABTCF_TCString`, `IABTCF_AddtlConsent` and `IABTCF_gdprApplies` (always `1`), plus the standard `IABTCF_*` keys that Didomi stores in the default `SharedPreferences`. Numeric keys keep the type stored in `SharedPreferences` (`Int`, `Long` or `Float`), not `Double` as on iOS.
- `grants` has one entry per vendor Didomi reports that has a Sourcepoint id, including rejected ones. The key is the Sourcepoint vendor id (`namespaces.sp`). Vendors without one are not reported, a Didomi id is never used in its place. `purposeGrants` only lists purposes that have a Sourcepoint id. A vendor is granted when Didomi reports it as enabled (same as iOS); its purposes only fill `purposeGrants`.
- `acceptedCategories` are the Sourcepoint ids of the enabled purposes that at least one vendor uses for consent, sorted. Purposes without a Sourcepoint id are not reported.
- `consentStatus` is derived from vendors and purposes (GDPR and CCPA count every vendor and purpose Didomi reports, including those without a Sourcepoint id; US states and `globalcmp` only count the reported ones, so with purposes lacking a Sourcepoint id a purpose-only rejection is not visible there; `granularStatus` has no `previousOptInAll` or `defaultConsent` data, both `false`; `legalBasisChanges` and `vendorListAdditions` are `null`).
- `googleConsentMode` is `null`. Didomi pushes Google Consent Mode to Firebase itself.
- `webConsentPayload` is `null`, so `WebView.preloadConsent` has nothing to inject.

US states and `globalcmp`: `vendors` and `categories` list everything Didomi requires (in Didomi's order), `consented = false` when there is no choice for it. Vendors and categories without a Sourcepoint id are skipped. `consentStrings` and `gppData` come from the IAB GPP keys that Didomi stores in the default `SharedPreferences` (`IABGPP_HDR_Version`, `IABGPP_HDR_Sections`, `IABGPP_HDR_GppString`, `IABGPP_GppSID`, `IABGPP_<id>_String` for the ids listed in `IABGPP_HDR_Sections`). They are read as stored, never parsed or re-encoded. `gppData` (and `consentStrings`, and the CCPA section 6 lookup) is empty when Didomi has no GPP string for the user, when `IABGPP_HDR_Sections` is missing, or when the stored `IABGPP_HDR_GppString` differs from Didomi's own GPP string (the keys are shared storage). A section listed in `IABGPP_HDR_Sections` whose `IABGPP_<id>_String` is not stored yet is left out of `consentStrings`. `statuses` has no `sell`, `share`, `sensitiveData` or `gpc` information.

CCPA: `uspstring` comes from `IABGPP_6_String`, else `IABUSPrivacy_String`, else `1---`. `signedLspa` is the fourth character of it.

New consent fields (additive API change):

These fields exist in Sourcepoint's core model and are now exposed by the Android models. Adding them does not break clients: they are new properties with default values, and the constructors of the `*Internal` classes got the new parameters last, with defaults. Kotlin code that implements the interfaces keeps compiling (the new members have default getters). Java code that implements `GDPRConsent`, `CCPAConsent`, `UsNatConsent` or `GlobalCmpConsent` itself has to implement the new members. The SDK is not built with `-Xjvm-default=all-compatibility`, so the defaults are `DefaultImpls`: a Kotlin implementor compiled against an older SDK version (for example inside a client library) throws `AbstractMethodError` when a new getter is called. Recompile such implementors. Clients normally only consume these interfaces. `PreferencesConsent` has nothing new. The names follow the existing `acceptedCategories` and the iOS models (core calls them `vendors`, `legIntVendors`, `legIntCategories`, `specialFeatures`).

| Model | Field | Type | Didomi source |
| --- | --- | --- | --- |
| `GDPRConsent` | `expirationDate` | `String?` (ISO-8601) | `created` plus one year (same rule as iOS and core), `null` without a creation date |
| `GDPRConsent` | `acceptedVendors` | `List<String>` | Enabled vendors that have consent purposes, as Sourcepoint ids (`namespaces.sp`). Vendors without one are skipped, like on iOS |
| `GDPRConsent` | `acceptedLegIntVendors` | `List<String>` | Enabled vendors that have legitimate-interest purposes, as Sourcepoint ids |
| `GDPRConsent` | `acceptedLegIntCategories` | `List<String>` | Enabled purposes that at least one required vendor claims by legitimate interest, as Sourcepoint ids. Purposes without one are dropped, like on iOS, so the list is empty until Didomi Android exposes `namespaces.sp` for purposes |
| `GDPRConsent` | `acceptedSpecialFeatures` | `List<String>` | Always empty, like on iOS: Didomi's user status has no per-special-feature state |
| `CCPAConsent` | `dateCreated`, `expirationDate` | `String?` | `created`, and `created` plus one year |
| `UsNatConsent` | `expirationDate` | `String?` | `created` plus one year |
| `GlobalCmpConsent` | `expirationDate` | `String?` | `created` plus one year |
| `GlobalCmpConsent` | `acceptedCategories` | `List<String>` | Ids of the categories with `consented = true` |
| `GlobalCmpConsent` | `gpcEnabled` | `Boolean?` | Always `null`, Didomi has no equivalent |

Before a user has made a choice the lists are empty and `expirationDate` is `null`. These fields are not part of the `preloadConsent` web view payload, which still only carries `uuid` and `webConsentPayload`. Not added on purpose: core's `rejectedAll` and `consentedAll` on CCPA (derivable from `status`) and `systemId` on consentables (not exposed by iOS, no Didomi source).

Known gaps:

- **Purposes (categories) are not reported yet.** Items without a Sourcepoint id (`namespaces.sp`) are never reported, and Didomi and Sourcepoint ids are never assumed to match. Didomi Android's public `Purpose` does not expose `namespaces.sp` yet (iOS does), so `acceptedCategories`, `grants[...].purposeGrants`, the US `categories` and CCPA `rejectedCategories` are empty until a Didomi Android release exposes it. Vendors are not affected, they already carry `namespaces.sp`.
- Before a user has made a choice, `ccpa.uspstring` is `1---` (not applicable, no choice recorded) and `dateCreated` is `null`.
- GPP data is read from Didomi's generic `IABGPP_*` keys, which Didomi only re-syncs to the current regulation when it initializes and never clears on reset. Reads are gated on Didomi's `currentUserStatus.gppString` being non-empty, and section strings are read only for ids in `IABGPP_HDR_Sections`, but data can briefly lag right after a consent change while Didomi saves asynchronously.

### Storage

Didomi owns consent storage. `userConsents()` and `clearAllData()` in `SpUtils` still read and clear **Sourcepoint's** old state, not Didomi's, until they are migrated.

### Google Consent Mode

`googleConsentMode` on the consent is `null`. Remove any code that derives Google Consent Mode signals from it. Didomi's own Google Consent Mode support is not covered here yet.

### Messages and platforms

| Area | Now |
|---|---|
| Native messages | **No longer supported.** |
| OTT / Android TV messages (`MessageType.OTT`, `LEGACY_OTT`) | **No longer supported.** `messageType` is ignored. |
| `authId` | **Works.** Set as Didomi's organization user id (`Didomi.setUser`) once Didomi is ready, which syncs the user's consent across devices. The load waits for the sync (`SyncReadyEvent` or `SyncErrorEvent`, bounded by the message timeout) before deciding whether a notice is needed, so consent given on another device means no notice. If the sync fails the load goes on with the local consent, and the next `loadMessage` with that `authId` tries again. The same `authId` is synced only once: `loadMessage` repeated from `onResume`, even while the sync is running, does not sync again. A different `authId` syncs the new user (Didomi resets the local consent when the user changes and sync is enabled in the notice). A `null` or empty `authId` leaves the current user in place, it does **not** log out (iOS behaves the same): to forget the user use `clearLocalData()` once implemented. A different `authId` passed while a consent UI is displayed is ignored, like any `loadMessage` then. Sync must be enabled in the Didomi console, otherwise the user is set but no consent is applied. |
| `pubData` | **Ignored** for now. Planned: sent with `onAction`. |
| Language | Set once from `DidomiConfig.languageCode`. |
| Back press | `dismissMessageOnBackPress` has no effect on Didomi's view. |

### Rotation and lifecycle

Create the library in the Activity and call `loadMessage()` in `onResume()`, as before. Declare `android:configChanges="orientation|screenSize"` as before. Without it, the Activity is recreated and a new library instance takes over.

## 6. Existing users

Didomi can migrate consent stored by the Sourcepoint SDK (`sp.state`) into its own state on first launch, so migrated users keep their choices. This depends on the Didomi build being used and has not been verified from the Android SDK yet.

The migration of consent stored by pre-7.x versions (`migrateLegacyToNewState`) has been **removed**: it needed the `accountId` and `propertyId` that are no longer part of the configuration.

---

## Open items

Features that still have to be implemented on top of Didomi:

- [x] Consent mapping: Didomi to `SPConsents` (GDPR, CCPA, US states, `globalcmp`)
- [ ] Report purposes (categories) in the mapping: needs `namespaces.sp` on Didomi Android's public `Purpose`, then pass `namespaces.sp` of each purpose to `DidomiPurpose.namespaces` in `DidomiConsentSource`
- [x] `rejectAll()`
- [ ] `customConsentGDPR(...)` / `deleteCustomConsentTo(...)` (needs the Sourcepoint IDs of vendors and purposes from Didomi)
- [x] `clearLocalData()` backed by Didomi
- [ ] `clearAllData()` and `userConsents()` in `SpUtils` backed by Didomi (they still read and clear Sourcepoint's old state)
- [x] Add the missing consent fields to the Android models (expiration date, accepted vendors, accepted legitimate-interest vendors and categories, special features) and map them. Legitimate-interest categories stay empty until Didomi exposes purpose Sourcepoint ids, see the category ids item above. `accepted*` lists are distinct and sorted
- [ ] `onAction(...)`
- [x] `authId`
- [ ] `pubData` (belongs to `onAction`)
- [ ] Refactor `rejectAll` and `loadPrivacyManager` signatures
- [ ] Language handling and Android TV
- [ ] Final initializer
