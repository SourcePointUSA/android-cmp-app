# Didomi integration internals

Notes for maintainers of the Didomi-backed SDK. They describe how the integration is built, the Didomi SDK limitations it works around, how it is tested and what is still open. What clients must change and can rely on is in [MIGRATION.md](../MIGRATION.md); the history of each change is in [.changes/](../.changes/README.md).

All classes below live in `cmplibrary/src/main/java/com/sourcepoint/cmplibrary/integrations/didomi/`.

## Architecture

The SDK is an adapter: Sourcepoint's public API (`SpConsentLib`, `SpClient`, `SPConsents`) is a facade over the Didomi SDK. Didomi presents the UI, collects consent and stores it; the integration translates in both directions.

| Part | Class | Role |
|---|---|---|
| Orchestrator | `DidomiIntegration` | Owns the Didomi lifecycle: initialization with `handleConsentUIAutomatically = false`, `loadMessage`, `loadPrivacyManager`, `rejectAll`, custom consent, `clearLocalData`, language, timeouts, error reporting. Created by `makeConsentLib` / `spConsentLibLazy`. |
| Config | `DidomiConfig` | Validated client configuration (`apiKey`, `noticeId`, `languageCode`, `localConfigurationPath`, `remoteConfigurationUrl`, `disableDidomiRemoteConfig`). |
| Source | `DidomiConsentSource` | The only class of the mapping that touches Didomi. Reads Didomi's state into a snapshot. Implements `DidomiSnapshotProvider`. |
| Snapshot | `DidomiConsentSnapshot` (`DidomiVendor`, `DidomiPurpose`, `DidomiNamespaces`) | Plain data copy of Didomi's state, so the mapper is testable on the JVM. |
| Mapper | `DidomiConsentMapper` | Builds `SPConsents` (GDPR, CCPA, US states, `globalcmp`) from a snapshot. Reads the `IABTCF_*`, `IABGPP_*` and `IABUSPrivacy_String` keys as stored. |
| Event adapter | `DidomiEventAdapter` | Maps Didomi events to `SpClient` callbacks: `ConsentUIReadyEvent` to `onUIReady`, `ConsentUIFinishedEvent` to `onUIFinished` and `onSpFinished`, consent changed to `onConsentReady`, notice and preferences click events to `onAction`, errors to `onError`. |
| Actions / gateway | `DidomiActions`, `DidomiConsentActions`, `DidomiGateway` / `RealDidomiGateway` | Wrap the Didomi calls the integration makes (`setUserDisagreeToAll`, user status transactions, `reset`, language update, user sync) behind an interface so they can be faked. `DidomiConsentActions` also holds the `rejectAll` guards (not ready, loading, disposed). |
| Custom consent | `DidomiCustomConsent` | Resolves ids (`IdResolution`: Sourcepoint id first, then Didomi id, with unknown ids listed), builds the `CustomConsentChanges` and tracks `PendingCallbacks` so a consent change from a user action is never attributed to a pending custom consent call. |
| User sync | `DidomiUserSync` | Sets the user for `authId` and waits for `SyncReadyEvent` / `SyncErrorEvent`; remembers the last synced `authId`. |
| Language | `DidomiLanguage`, `LanguageUpdateGate` | Maps `MessageLanguage` to a Didomi code; holds readiness while `updateSelectedLanguage` is confirmed or rejected (at most 2 seconds). |
| Local data | `DidomiLocalData`, `LocalDataCleaner` | Entry points for `SpUtils.userConsents()` / `clearAllData()`, which have no `DidomiIntegration` at hand. Keeps a weak reference to the active integration. |
| Errors | `DidomiErrors` (`errorFor`) | `NoInternetConnectionException` with Didomi's message as cause when the `ConnectionManager` reports offline, else `RenderingAppException`. |

### Flow

1. `makeConsentLib` builds `DidomiIntegration` and registers `DidomiEventAdapter` on Didomi.
2. `loadMessage` waits for Didomi to be ready (bounded by `messageTimeout`), syncs the `authId` user if any, then asks Didomi whether a notice is needed.
3. Didomi creates its WebView and fires `ConsentUIReadyEvent`; the adapter calls `SpClient.onUIReady(view)`.
4. User clicks are reported with `onAction`; consent changes with `onConsentReady`.
5. `ConsentUIFinishedEvent` calls `onUIFinished(view)`, then `onSpFinished(consents)`. When no UI is needed, `onConsentReady` and `onSpFinished` are called right away.

`SPConsents` is built on every read from Didomi's current user status; nothing is cached by the SDK.

### Inferred actions

- **US notices.** Didomi's US notices emit no click events. When the user's choice changes while a US (or mixed) regulation notice is displayed and no action was reported, `onAction` is called right before `onUIFinished` with `ACCEPT_ALL` (every purpose on), `REJECT_ALL` (none on) or `SAVE_AND_EXIT`. Not inferred for other regulations, for `rejectAll()`, when no UI view was delivered (preferences from `loadPrivacyManager`) or after `clearLocalData()`.
- **`SHOW_OPTIONS`.** Approximated by the notice's "learn more" and "view vendors" clicks.
- **`MSG_CANCEL` / `PM_DISMISS`.** Produced by the Back key listener when `dismissMessageOnBackPress` is `true`. Didomi has no dismissal event. The listener sits on the view handed to `onUIReady`, which the SDK focuses after `onUIReady`.
- **`CUSTOM`.** Never produced.

### US legitimate interest

US notices store choices as legitimate interest, which Didomi's `currentUserStatus` does not look at. The mapper therefore reads the deprecated `userStatus` legitimate-interest lists for US regulations: a purpose is on when accepted as consent or legitimate interest and not refused as legitimate interest, and a vendor is on when all its purposes that have a status are on. After the choice `shouldUserStatusBeCollected()` stays `true` (the consent half of the status stays incomplete), so the integration treats a stored US choice as "nothing left to collect". This use of a deprecated Didomi API is intentional and has to be revisited when Didomi exposes legitimate interest in `currentUserStatus`.

### GPP data

`consentStrings` and `gppData` are read from the generic `IABGPP_*` keys Didomi stores, never parsed. Didomi re-syncs those keys to the current regulation only when it initializes and never clears them on reset, so reads are gated: `currentUserStatus.gppString` must be non-empty, `IABGPP_HDR_Sections` must exist, the stored `IABGPP_HDR_GppString` must equal Didomi's own GPP string, and section strings are read only for the ids in `IABGPP_HDR_Sections`. Data can briefly lag after a consent change because Didomi saves asynchronously. `SpUtils.clearAllData()` removes the `IABGPP_*` keys itself.

### Purposes and namespaces

Vendors and purposes are keyed by `namespaces.sp`. Only custom purposes of the notice configuration (`app.customPurposes`, including a custom purpose reusing a standard purpose id) carry it; standard IAB purposes and special features come from the SDK configuration without namespaces. `Purpose.namespaces` requires a Didomi Android release that contains it. Custom purposes no required vendor references are resolved from the purposes Didomi keeps a status for.

### Mapper details

- `consentStatus` for GDPR counts every vendor and purpose Didomi reports, including those without a Sourcepoint id; for US states and `globalcmp` it counts only the reported ones, so a rejection of a purpose without a Sourcepoint id is not visible there.
- `dateCreated` is Didomi's creation date (UTC ISO 8601), `null` when Didomi has none and "now" when it cannot be parsed. `expirationDate` is the creation date plus one year, like core.
- CCPA: `uspstring` from `IABGPP_6_String`, else `IABUSPrivacy_String`, else `1---`; `signedLspa` is its fourth character.
- `IABTCF_*` numeric keys keep the type stored in `SharedPreferences`; `IABTCF_EnableAdvertiserConsentMode` is a Boolean.

### Threading

- Didomi calls and all `SpClient` callbacks run on the main thread (`onSpFinished` and `onAction` used to run on a worker thread).
- `SpUtils.clearAllData()` is callable from any thread: Didomi is reset on the main thread and a background caller waits at most 3 seconds for it before the other wipes run. A disposed `SpConsentLib` is not used; Didomi alone is reset. Each step runs even if another fails and failures are only logged.
- `rejectAll` is ignored with an error until Didomi is ready and is suppressed while a `loadMessage` is deciding whether to show the notice (that load reports the consent itself).
- A consent change that follows a user action is never attributed to a pending custom consent call.

## Known Didomi SDK limitations

### The web SDK has no UI module for legacy `ccpa`

In manual UI mode Didomi only works with its WebView UI. Didomi's web SDK has no UI module for the legacy `ccpa` regulation: its WebView logs `Didomi - No UI module is available for the current configuration. The notice will not be displayed.` and `onUIReady` is reported with a blank WebView and no error. The message does not appear with a GDPR configuration. Didomi deprecates the regulation (`The CCPA regulation is no longer valid. CPRA should be used instead.`, logged at initialization).

Evidence (emulator, sample app with a `ccpa` local configuration containing `"ccpa": {"lspa": true}`, manual UI mode, 6 launches): 5 launches reported `onUIReady` with the `DidomiConsentWebView`; the 6th reported `onError` with `RenderingAppException: Didomi consent UI was not ready within 5000 ms` (cause not investigated). No `onConsentReady` or `onSpFinished` followed since the user cannot choose.

### The native UI ignores manual UI mode

Didomi's native UI does render the CCPA notice, but it ignores manual UI mode: Didomi reports an initialization error, `onError` is called, and `onUIReady` / `onUIFinished` are never called while the notice is on screen. A fix needs Didomi to add a `ccpa` module to its web SDK or to support manual UI mode in its native UI.

### `IABUSPrivacy_String` and migration of CCPA consent

- With `IABUSPrivacy_String = 1YNN` in the default `SharedPreferences` before launch, Didomi overwrote it with `1NNY` during initialization (its CCPA storage writes `1`, opportunity to opt out, user opted out, LSPA from the configuration; no choice was made and the value was still written). `SpUtils.userConsents().ccpa` was `uspstring = 1---`, `status = null`, `uuid = null`, `applies = true`. `DidomiConsentMapper.mapCcpa` reads the key only for an existing choice and never imports it.
- Didomi has a CCPA migrator (`SPCCPAMigrator`: `rejectedAll`, `consentedAll`, or the rejected vendors and categories) that reads the `sp.state` JSON of the old Sourcepoint SDK, key `ccpa.consents`. With a seeded `sp.state` (CCPA `rejectedAll = true`) and a 2024 `dateCreated` it was found and rejected as invalid: `Migrated Sourcepoint consent for regulation CCPA is not valid, ignoring it`. An expired or invalid migrated consent is simply left unmigrated and Didomi collects consent again, so the end result for the user is a fresh notice Verified on an emulator (sample app, local GDPR and USNAT configs, `sp.state` seeded before the first launch): an expired migrated consent (`dateCreated` 2024) logs `Migrated Sourcepoint consent for regulation GDPR|VCDPA is not valid, ignoring it`, `onUIReady` fires and the notice is rendered exactly as for a new user (`No Sourcepoint data found, skipping migration` in the no-seed baseline). A valid migrated consent (`dateCreated` one day old) is kept: no `onUIReady`, `onConsentReady` / `onSpFinished` fire at once with the migrated choices and the original creation date (the `uuid` is a new one). Didomi rejects the token in `ConsentStatusHelper.isConsentExpired` (config `consentDuration` / `ignoreConsentBefore`, measured from the token's `updated` date, which the migrators set from `dateCreated`); the expiry boundary was not tested. Each case ran once. With a recent `dateCreated` no warning was logged, but `SpUtils.userConsents().ccpa` was still the empty consent (`1---`, `status = null`, `uuid = null`) and `onUIReady` was still reported. Whether the migrated token is kept and exposed in `SPConsents.ccpa` is not established. `mapCcpa` fills `ccpa` only once Didomi holds a choice (source reading; a programmatic choice was not tested).
- No mode that migrates and stays silent for `ccpa` exists in the sources. Migration of `usNat` consent was not tested, and whether the CCPA section (GPP section 6) is exposed in `usNat` was not verified. Other US laws were checked by source reading only: the mapper reports `cpra` and every other US state law of its list (`vcdpa`, `cpra`, `cpa`, `ctdpa`, `ucpa`, `dpdpa`, `fdbr`, `icdpa`, `incdpa`, `kcdpa`, `mcdpa`, `mncdpa`, ...) in `usNat` only.
- Migration of the Sourcepoint `sp.state` for other regulations depends on the Didomi build and has not been verified from the Android SDK.

### TCF is disabled for local configs on release builds

Didomi enables the TCF (`app.vendors.iab`) only when the Didomi SDK is a debug build or the notice configuration was downloaded from Didomi (the `canBeEnabled` guard, `ConfigurationRepository.handleCanBeEnabledFlag`). With `DidomiConfig.localConfigurationPath` or `remoteConfigurationUrl` on a release Didomi SDK, Didomi stores `IABTCF_gdprApplies = 0` and no `IABTCF_TCString`, `IABTCF_PurposeConsents`, `IABTCF_VendorConsents` or the other consent keys; only `IABTCF_CmpSdkID` is written. Adding an IAB block to a local config does not change this, so the sample `didomi_config_gdpr.json` is not at fault. The full IABTCF end-to-end test (`MainActivityKotlinTest.given_a_gdpr_consent_VERIFY_the_IABTCF_keys_are_saved`) stays ignored for that reason.

## Testing notes

### Sample app

- The sample app (`samples/app`) runs one regulation per launch, chosen on demand (`Regulation.kt`), with local Didomi configurations in `samples/app/src/main/assets/` (`didomi_config_gdpr.json`, `didomi_config_usnat.json`). There is no CCPA regulation any more (see the `ccpa` limitation above).
- It renders Didomi's notices in the WebView and enables WebView debugging in debug builds.
- Local configurations use `DidomiConfig.disableDidomiRemoteConfig = true` instead of an unreachable remote URL, so only the local file is used.
- A custom category that is missing from the GDPR configuration was dropped from the sample.

### Instrumented tests

- `integration_tests` run each test in a fresh process, against the local notice with the WebView enabled, and cover Didomi not ready, offline and plain Activity errors.
- `ui-test-util` has helpers for Didomi's WebView notice and preferences, and asserts the disagree choice when a purpose is expected off.
- A real-Didomi custom consent test covers the id resolution against real Didomi vendors and purposes.

### JVM unit tests of `DidomiIntegration` (no Robolectric)

`DidomiIntegrationTest` drives the real `DidomiIntegration` (initialization, loads, UI and click events, errors, reject all, custom consent, reset, dispose) on the plain JVM. The project does not use Robolectric and it was not added, because the obstacles that keep the class from running on the JVM have lighter answers:

| Obstacle | Answer |
|---|---|
| `Didomi` is a final class and a process-wide singleton (`Didomi.getInstance()` is a non-static companion method, so no static mocking). It has no interface to fake and about 60 members. | `mockito-core` 5 (its inline mock maker is the default, no `mockito-inline` artifact) mocks the final class. The test installs the mock in the private static `Didomi.currentInstance` by reflection and `Didomi.clearInstance()` resets it. The final `CurrentUserStatusTransaction` and `Vendor` are mocked the same way; `CurrentUserStatus`, `Purpose`, `DidomiUIEvent` and the events are real objects. |
| `Handler`, `Looper`, `View`, `Log` are android.jar stubs that throw. | `testOptions.unitTests.isReturnDefaultValues = true`. `Looper.myLooper()` and `Looper.getMainLooper()` both return null, so `onMain` runs inline and the tests are synchronous. `View` and `Activity` are Mockito mocks. |
| `CurrentUserStatus` has an internal main constructor. | The deprecated public constructor (the one that takes a regulation) is enough. |

Everything else was already a seam: the consent mapping goes through `DidomiConsentSnapshot`, the programmatic changes through `DidomiGateway`, the user sync through `DidomiUserSync.Gateway`, and the pure decisions (`toActionType`, `inferredChoiceAction`, `errorFor`, `resolveCustomConsentIds`, `LanguageUpdateGate`) are plain functions with their own tests. `DidomiIntegration` itself was not changed.

Known limits of this setup:

- `Handler.postDelayed` does nothing, so the load timeout, the language update timeout and the custom consent timeout cannot fire. They need a seam (an injectable scheduler) and are untested.
- A mocked `Didomi` returns defaults for what is not stubbed, so these tests check the integration's logic against the contract it assumes, not Didomi's real behavior (that stays with the instrumented tests).
- The Back key handling (`View.setOnKeyListener` is a no-op stub), `disposeWith` (needs a real `LifecycleOwner`), the singleton takeover, rotation, `pendingLoad` and the initialization error retry are not covered: they are being changed and belong to a follow-up.
- The Didomi dependency is not published yet, so CI cannot compile these tests until it is.

### Removed rather than ignored

These end-to-end tests cannot run against Didomi and were removed:

- Native message, OTT (new and legacy) and web consent transfer: Didomi renders its own notice, there is no native message or OTT layout API and no Sourcepoint web consent transfer.
- `given_a_campaignList_ACCEPT_all_legislation`, `acceptAll_works_even_if_legislation_applies_false`, `..._popup_appear_1_time`, `..._from_option_button`, `given_a_campaignList_VERIFY_back_btn`: they need several legislation notices in one `loadMessage`, and one regulation is now shown per launch.
- `given_a_deeplink_OPEN_an_activity`, `given_a_groupId_VERIFY_that_the_right_pm_is_displayed`, `tapping_on_aVENDORS_link_SHOW_the_PM_VENDORS_tab`: they depend on Sourcepoint message and PM content (deeplink link, group PM resolution, vendors tab) that Didomi notices do not provide.

### Ignored tests

| Test | Why |
|---|---|
| `MainActivityKotlinTest.given_a_gdpr_consent_VERIFY_the_IABTCF_keys_are_saved` | Didomi SDK limitation: no TCF keys for a local configuration on a release Didomi SDK, see [above](#tcf-is-disabled-for-local-configs-on-release-builds). |
| `FactoryKtTest.loadMessageWithAPlainActivityCallsOnError` | Needs a real Application and a ready Didomi to reach the `FragmentActivity` check: with the mocked Application of these tests Didomi never gets ready, so no error is reported. Needs a real Activity. |

## Dead code cleanup

The legacy Sourcepoint flow left code that nothing reaches. It was found with a grep-based reachability analysis (every top-level symbol, resource and fixture searched across `cmplibrary`, `integration_tests`, `samples`, `ui-test-util` and the docs) and removed:

- `util/WebViewUtils.kt` (internal link-opening helpers, no caller) and `model/JsonToMapExt.kt` (internal JSON-to-map helpers, only used by their own test, `JsonToMapExtKtTest`, removed with it).
- `cmplibrary/src/main/res` (`sample_native_message_v6.xml` and its strings, not referenced by any code or sample) and `assets/js_receiver.js` (not loaded by anything).
- The `com.squareup.okhttp3:okhttp` dependency: no source of `cmplibrary` or its tests imports it any more (the only use was a test helper nobody called). `com.sourcepoint:core` stays, `SPConsents`, the exceptions, the actions and `DidomiLocalData` build on its models and `Repository`. `kotlinx-datetime` stays, the mapper uses it. The ProGuard consumer rules were left as they are: they keep `com.sourcepoint.**` and the serialization classes, and the `-dontwarn` lines for the OkHttp TLS providers still apply because `core` brings OkHttp at runtime.
- `ui-test-util/jsonFiles` (all 50 fixtures; no test loads them) with the `sharedRes` source sets of `cmplibrary` and `metaapp`, the `fileToString.kt` test helper that read them, the unused `files` resource directory entry, and the unused Espresso helpers `checkConsentStateCCPA`, `checkConsentStateVendor`, `performClickPMTabSelected` and `tapOnToggle2`.

`TransferFromNativeSDK` and `LegacyStateTest` were already gone. Deliberately kept although nothing in the repository uses them: the public API (`SpCmpBuilder.authId`, `dismissMessageOnBackPress`, `UnitySpClient` and `UnityUtils`, `setAuthId`, `preloadConsent`, `JSONObject.toJsonObject`, the exception classes, the deprecated `loadPrivacyManager` overloads, `SpBackPressOttDelegate`), the `ConnectionManager` interface (the e2e tests and `:app` inject it), the `<queries>` entry for `http` in the library manifest, and the `@Ignore`d `FactoryKtTest.loadMessageWithAPlainActivityCallsOnError`, which still describes real behaviour (the `FragmentActivity` check) and is not covered elsewhere.

## Open items

- [ ] Remove the deprecated `loadPrivacyManager` overloads in 8.0.0 (`loadPrivacyManager()` is the replacement; the overloads delegate to it in `SpConsentLibMobileCore` and ignore their arguments).
- [ ] Android TV (OTT) support.
- [ ] Rewrite the README for the Didomi-backed SDK: it still documents the Sourcepoint campaign configuration and message types.
- [ ] Publish the Didomi Android artifact that contains `Purpose.namespaces` (and the manual UI mode), so purposes can be reported by Sourcepoint id.
- [ ] Verify migration of Sourcepoint consent (`sp.state`) by Didomi from the Android SDK, including `usNat`.
- [ ] Add a `ccpa` module to Didomi's web SDK or manual UI mode to its native UI (Didomi side), if legacy CCPA has to be supported.
