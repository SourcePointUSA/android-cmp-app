# Didomi integration internals

Notes for maintainers of the Didomi-backed SDK. They describe how the integration is built, the Didomi SDK limitations it works around, how it is tested and what is still open. What clients must change and can rely on is in [MIGRATION.md](../MIGRATION.md); the history of each change is in [.changes/](../.changes/README.md).

All classes below live in `cmplibrary/src/main/java/com/sourcepoint/cmplibrary/integrations/didomi/`.

## Architecture

The SDK is an adapter: Sourcepoint's public API (`SpConsentLib`, `SpClient`, `SPConsents`) is a facade over the Didomi SDK. Didomi presents the UI, collects consent and stores it; the integration translates in both directions.

| Part | Class | Role |
|---|---|---|
| Orchestrator | `DidomiIntegration` | Owns the Didomi lifecycle: initialization with `handleConsentUIAutomatically = false`, `loadMessage`, `loadPrivacyManager`, `rejectAll`, custom consent, `clearLocalData`, language, timeouts, error reporting. One per process (`DidomiIntegration.obtain()`), shared by every `SpConsentLib`; see [Lifecycle](#lifecycle). |
| Client binding | `DidomiClientBinding` | What one `SpConsentLib` brings to the integration: its `SpClient`, config, language, timeout, back press flag, `cleanUserDataOnError` and a `DisposeGuard`. Created by `makeConsentLib` / `spConsentLibLazy`. |
| Lifecycle helpers | `DidomiLifecycle.kt` (`ActiveClient`, `ConsentUiSession`, `RequestArbiter`, `SavedConsentGate`, `DisposeGuard`, `cleansUserDataOnError`) | Pure bookkeeping behind the lifecycle rules below, so they are tested on the JVM without Didomi. |
| Config | `DidomiConfig` | Validated client configuration (`apiKey`, `noticeId`, `languageCode`, `localConfigurationPath`, `remoteConfigurationUrl`, `disableDidomiRemoteConfig`, `tvNoticeId`, `androidTvEnabled`, `sdkPath`, `messageInactivityTimeoutMillis`). |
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

1. `makeConsentLib` creates a `DidomiClientBinding` and attaches it to the process-wide `DidomiIntegration`, which registers `DidomiEventAdapter` on Didomi the first time.
2. `loadMessage` waits for Didomi to be ready (bounded by `messageTimeout`), syncs the `authId` user if any, then asks Didomi whether a notice is needed.
3. Didomi creates its WebView and fires `ConsentUIReadyEvent`; the adapter calls `SpClient.onUIReady(view)`. `loadPrivacyManager` goes the same way: in manual UI mode Didomi creates the preferences in their own WebView and fires `ConsentUIReadyEvent` for it (`WebViewUIProvider.createPreferences`, Didomi source and the 2.99.1 sources jar), and `ConsentUIFinishedEvent` when it ends. With the notice displayed Didomi reuses its WebView and fires nothing new. An older comment here said preferences emit no ready event: it was wrong.
4. User clicks are reported with `onAction`; consent changes with `onConsentReady`.
5. `ConsentUIFinishedEvent` calls `onUIFinished(view)`, then `onSpFinished(consents)` (see [Saved consent](#saved-consent)). When no UI is needed, `onConsentReady` and `onSpFinished` are called right away.

`SPConsents` is built on every read from Didomi's current user status; nothing is cached by the SDK.

### Lifecycle

Didomi is a process-wide singleton, so `DidomiIntegration` is too. Rules:

- **Clients.** The integration reports to the `DidomiClientBinding` that acted last (`ActiveClient`): every public entry point first activates the binding that calls it. An older library therefore does not go dead when a second one is created, it takes over again on its next call. `release(binding)` (library `dispose()`, or the Activity's destruction through `disposeWith`) deactivates it. Nothing holds a destroyed Activity: the active client, the pending load and the displayed view are dropped with their binding. The integration is never disposed, it only lives as long as the process; `isDisposed` is always `false`.
- **After dispose.** A released binding's `DisposeGuard` makes every call report `SpClient.onError("SpConsentLib was disposed: ... was ignored")` to its own client instead of doing nothing.
- **Displayed UI** (`ConsentUiSession`). A view is delivered when `onUIReady` is called with it. `onUIFinished` and `onSpFinished` are only called for a delivered view, to the binding it was delivered to; Didomi's finished event for any other view (never delivered, discarded, already finished) is only cleaned up. A view dismissed by `clearLocalData()` stays "ending": still reported when Didomi says so, but no longer counted as displayed, so a `loadMessage` right after it shows a new notice.
- **Activity destroyed while the UI is displayed** (rotation without `configChanges`). The old view holds the old Activity, so it cannot be moved. The UI is dismissed (`hideNotice`/`hidePreferences`), its view is cleaned up (`DidomiConsentWebView.cleanup()`, called by name, as Didomi's contract hands the view to whoever owns it) and nothing is reported for it. The session remembers what was displayed (`interrupted`); the next `loadMessage` of the new library shows the notice again (consent still needed), or the preferences again when they were displayed and no notice is needed. A ready event with no client to hand the view to also dismisses it.
- **Requests.** `RequestArbiter` tracks the load or privacy manager request in flight until its UI is ready, it fails or its owner is released. A request replaced by one of another kind, or by another client's, is reported with `onError` to its owner; a newer request of the same kind and owner simply replaces it. The privacy manager request keeps the load timeout until `ConsentUIReadyEvent` (a missing one is an error, no longer silently ignored). With a UI already displayed it only asks Didomi to show the preferences in it.
- **Initialization errors.** `initError` is no longer permanent: the next `loadMessage` / `loadPrivacyManager` calls `didomi.initialize` again with the first parameters while Didomi is not ready (Didomi resets its in-progress flag when it fails). Errors that are network related (`networkRelated`: initialization, loading, timeout) never run `cleanUserDataOnError` (`cleansUserDataOnError`), so a transient failure cannot wipe a valid consent.

### Saved consent

Didomi sets the user status in memory and saves it asynchronously (`ConsentRepository.setUserConsentStatus` with `onSaved`); the IAB keys that `SPConsents.gdpr.tcData` and `usNat.gppData` are read from are written by that save, and the consent changed event is fired from `onSaved`. The UI finishes before that, so `onSpFinished` read at the finished event could carry the previous strings. `SavedConsentGate` holds `onSpFinished` back, when the user's choice changed while the UI was displayed, until the consent changed event comes (or 2 seconds pass). The consent is read when it is released. This follows from reading the Didomi source; it was not reproduced as a stale read on a device.

### Inferred actions

- **US notices.** Didomi's US notices emit no click events. When the user's choice changes while a US (or mixed) regulation notice is displayed and no action was reported, `onAction` is called right before `onUIFinished` with `ACCEPT_ALL` (every purpose on), `REJECT_ALL` (none on) or `SAVE_AND_EXIT`. Not inferred for other regulations, for `rejectAll()` or after `clearLocalData()`.
- **`SHOW_OPTIONS`.** Approximated by the notice's "learn more" and "view vendors" clicks.
- **`MSG_CANCEL` / `PM_DISMISS`.** Produced by the Back key listener when `dismissMessageOnBackPress` is `true`. Didomi has no dismissal event. With a `ComponentActivity` the SDK registers an `OnBackPressedCallback` on its `OnBackPressedDispatcher` for as long as the UI is displayed (`registerBackHandler`), the path of predictive back; the key listener on the view handed to `onUIReady` (focused by the SDK after `onUIReady`) stays as the fallback. Both end in the same `onBackPressed`, which does nothing once the UI is no longer displayed. The flag has two sources, `makeConsentLib` / `SpCmpBuilder` and `SpConfig.dismissMessageOnBackPress` (from `config { }`, which used to drop it in `SpConfigDataBuilder.build`); `makeConsentLib` combines them with `backDismissAllowed` (both must be `true`) and hands the result to `DidomiClientBinding` and `SpConsentLibMobileCore`. A dismissal goes through `dismissUi()`, the path of `dismissMessage()`: no consent is recorded. Preferences: Didomi own Back (`DidomiConsentWebView.handleBackNavigation`, `WebViewUIViewModel.goBackInWebView`) goes back a layer (vendors to purposes, preferences to the notice) and hides top-level preferences only when the consent state allows it, but which layer is displayed is not observable from outside, and the SDK intercepts Back before it, so with the flag `true` Back on preferences (opened from the notice or by `loadPrivacyManager()`) dismisses the whole UI with `PM_DISMISS`, as before. Navigating back one layer first is open work: it needs Didomi to expose whether there is a layer to go back to.
- **`CUSTOM`.** Never produced.

### Client callbacks Didomi has no event for

- **`onNoIntentActivitiesFound`.** `WebViewUIHelper.openExternalUrlIfNeeded` (Didomi) runs `startActivity(ACTION_VIEW)` without catching `ActivityNotFoundException`. `consentUiReady` calls `reportUnopenableLinks(view)`, which replaces the view's `WebViewClient` by an `UnopenableLinkClient` that forwards every callback to Didomi's own client and wraps only the two `shouldOverrideUrlLoading` overloads in `consumeUnopenableNavigation` (`ActivityNotFoundException` and `SecurityException`: the navigation is consumed and the url reported). The wrap is done once per view (an `UnopenableLinkClient` is never wrapped again) and uses `WebView.getWebViewClient()`, available from API 26; below that, or when reading the client fails, nothing is changed. The view is treated as a plain `WebView` so it builds with Didomi releases that do not have `DidomiConsentWebView`. The target is `ConsentUiSession.ownerOf(view)` at call time (a rotation or `dispose()` in between means nobody is told). Didomi-side fix: a try/catch in `openExternalUrlIfNeeded`; once Didomi ships it the wrapper is redundant for new Didomi versions but harmless.
- **`onMessageInactivityTimeout`.** `InactivityWatch` (`DidomiLifecycle.kt`) with a `TimerScheduler` seam (the integration passes its main `Handler`), so it is tested on the JVM with a virtual clock. `startInactivityWatch` runs after `onUIReady` for each delivered view with `DidomiConfig.messageInactivityTimeoutMillis` of the owner (`<= 0` means no watch, no listener, nothing scheduled). The view gets an `OnTouchListener` and an `OnGenericMotionListener` that return `false` (Didomi sets neither on its WebView, a client that sets its own replaces ours) and the Back key listener, `onAction` and `onBackPressed` restart the countdown too. It fires once and only for the view still displayed; `dismissUi()` (also used by `release` and `resetLocalData`), the UI finished event of the displayed view and the next `onUIReady` stop or replace it.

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

## Android TV

Source: `DidomiTelevision.kt`, the TV event wiring in `DidomiIntegration` and `DidomiEventAdapter`. Behaviour for clients is in [MIGRATION.md](../MIGRATION.md#android-tv).

### What Didomi does on a TV (read from the Didomi Android sources and checked on a TV emulator, Didomi 2.99.1)

- `ContextHelper` throws `TV device detected, but androidTvEnabled parameter is false` at initialization when the device is in television UI mode and `androidTvEnabled` is `false`. That was the TV behaviour of this SDK before: `DidomiConfig` now carries `androidTvEnabled` (default `true`) and `tvNoticeId`, and `DidomiIntegration.initializeDidomi` passes them (`didomiInitializeParameters`).
- On a TV Didomi uses `TVUIProvider` (or `JsonLayoutUIProvider`): native activities `TVNoticeDialogActivity` and `TVPreferencesDialogActivity` started with `startActivity` from the host `FragmentActivity`. `WebViewUIProvider` and `DidomiConsentWebView` are never used.
- Manual UI mode (`handleConsentUIAutomatically = false`) is only honoured by `WebViewUIProvider`. With another provider (by source reading, `Didomi.checkManualUIModeSupported`; the failure itself was not reproduced) Didomi keeps displaying its native UI automatically, emits an `INITIALIZATION_ERROR` `ErrorEvent` and never emits `ConsentUIReadyEvent` / `ConsentUIFinishedEvent`. The integration therefore initializes Didomi with `handleConsentUIAutomatically = true` on a TV (`isTelevision` = `UiModeManager` television mode, the same check as Didomi's). `didomi.setupUI(activity)` is still what shows the notice.
- A TV only loads the remote configuration (`localConfigurationPath`, `remoteConfigurationUrl`, `disableDidomiRemoteConfig` are reset by `ConfigurationRepository` when the Didomi SDK is a release build or under test), from `<sdkUrl><apiKey>/didomi_config.json?platform=ctv&...&target=<tvNoticeId>`. `noticeId` is not used, `tvNoticeId` is.
- There is no view, so nothing can be handed to `SpClient.onUIReady` / `onUIFinished` / `onAction`. These three are not called on a TV; they cannot be approximated faithfully (an Activity decor view would not be the notice).

### Event mapping on a TV

| Didomi | SDK |
|---|---|
| `ShowNoticeEvent`, `ShowPreferencesEvent` | Marks a native screen as shown and cancels the message timeout (there is no `ConsentUIReadyEvent` to wait for). |
| `HideNoticeEvent`, `HidePreferencesEvent` | After 500 ms (`TV_UI_SETTLE_MILLIS`, the notice hides before the preferences show when the user opens them), if a screen was shown and neither the notice nor the preferences are visible, `onSpFinished(consents)` (`tvConsentUiFinished`). Not called after `clearLocalData()`. |
| `ConsentChangedEvent` | `onConsentReady`, as on a phone. |
| Notice and preferences click events | Not reported: `onAction` needs a view. |

**TV flow and the lifecycle rules.** The process-wide integration keeps the TV flow state in `television`, `tvUiShown` and `tvOwner` (the `DidomiClientBinding` the flow belongs to; there is no `ConsentUiSession` entry, which is view based). Didomi's show event takes the owner from the request in flight (`RequestArbiter.owner`), else from the flow already running (the preferences the user opens from the notice), else from the binding that acted last; with no live binding the screen is dismissed. `ConsentChangedEvent` and the settle report to `tvOwner`, not to the active client, and `tvUiShown` counts as "UI displayed" in `routeConsentChange` so a pending custom consent call cannot swallow the user's choice. `resetTvFlow()` (cancels the settle, clears `tvUiShown` and `tvOwner`) runs when the settle ends the flow, when the owner is released (the screen is dismissed too) and on `resetLocalData`. The arbiter ends when the screen shows (there is no `ConsentUIReadyEvent`) and when a load finds the consent already collected; the load timeout is cancelled on show. Init retry (`retryInitializationIfFailed`) and the replaced-request `onError` are in `startLoad`, so they apply on a TV unchanged. `reportClientCallbacks` and `startInactivityWatch` run from `consentUiReady`, which a TV never reaches: both are no-ops there. Not covered: the preferences that were displayed when the owner's Activity was destroyed are not restored by the next load (only the notice is, if still needed), and a second library that calls `loadMessage()` in the window between the choice and the settle gets no callback of its own (the flow's owner gets them).

**Duplicate callbacks after a choice (fixed).** On the emulator one choice produced two `onConsentReady` and two `onSpFinished`. Cause: the TV notice is a separate activity, so the host pauses and resumes when it closes, and a host that calls `loadMessage()` in `onResume()` (as recommended) reaches the "consent already collected" branch of `checkAndLoadMessage`, which emits `onConsentReady` + `onSpFinished`; then the 500 ms settle emitted `onSpFinished` again. A control run with a single `loadMessage()` gave exactly one of each. Fix: while a TV flow is pending (`tvUiShown`, from the screen showing until the settle ends it) the already-collected branch stays silent (`tvDefersAlreadyCollectedCallbacks`): `ConsentChangedEvent` already delivered `onConsentReady` and the settle delivers `onSpFinished`, once. No pending flag is left to reset or cancel in the branch that does emit (`tvUiShown` is false there, so no `tvFinishCheck` is scheduled), so no extra cancellation is needed. A reload after the settle has ended the flow is indistinguishable from a deliberate `loadMessage()` on a collected consent and behaves as on a phone (both callbacks); it is not suppressed, since the resume reload arrives when the TV activity closes, well inside the 500 ms settle (observed on the emulator), and a time window would also swallow legitimate calls. Phones are unaffected (`television` is false).

`dismissMessageOnBackPress` (either source) and the Back key listener are not used on a TV, Didomi's screens handle Back. Each of these events also fires on a phone; the TV handlers are gated on `television`.

### TV e2e tests (`samples/ott-message-demo`)

- The demo was ported to the Didomi API (`OnlyGdprOttKotlin`: `DidomiConfig` with `tvNoticeId`, a `status` line of the callbacks received). It is a normal application module again (`settings.gradle` already includes it); `metaapp` and `nat-message-demo` are untouched.
- `OttTvE2ETest` skips itself when the device is not in television UI mode. It runs with the test orchestrator (a fresh process per test, Didomi is a process-wide singleton).
- Didomi only loads its remote configuration on a TV, and no TV notice published in the Didomi console is available to the tests (the keys and notices of Didomi's own TV tests return HTTP 404 from `sdk.privacy-center.org`). The tests therefore pass `DidomiConfig.sdkPath` to a local HTTPS server (`LocalConfigServer`, in the instrumentation process, on `127.0.0.1`) that serves `didomi_config_tv.json` (a Didomi TV test configuration with the TCF disabled) and an empty TCF vendor list. `sdkPath` must be an https URL matching `Patterns.WEB_URL`, hence the IP and a self-signed certificate: `local_server.p12` (test asset, password `changeit`) and its public part in the debug-only `res/raw/local_server_cert.pem`, trusted by the debug-only `network_security_config.xml`. The keypair is test-only and has no value.
- The notice buttons are selected with the DPAD (UP, DOWN, CENTER), the way Didomi's own TV tests do; a UiAutomator click on the button did not trigger the choice on the emulator.
- Tests: the TV notice is displayed without an error; no `onUIReady` is reported for it; agreeing reports `onConsentReady` and `onSpFinished`; after a choice the notice is not displayed again on the next load.
- Emulator: AVD `sp_tv` (`tv_1080p`, Android TV, API 34, arm64, `system-images;android-34;android-tv;arm64-v8a`), started with `SP_AVD=sp_tv emu.sh start`.
- Not covered: Google TV image, the preferences screens, the disagree button (this configuration has none), a notice published in the console, `JsonLayoutUIProvider` (TV notices with a JSON layout).

## Sharing consent with WebViews

`WebView.preloadConsent()` and `preloadConsent(allowedOrigins)` (`WebViewExt.kt`; the `SPConsents` overloads are deprecated forwards that ignore their argument, they go with the other deprecated API in 8.0.0) call `DidomiIntegration.shareConsentWithWebView`, which waits for `Didomi.onReady` and hops to the main thread, where `WebViewConsentSharing` (`DidomiWebViewSharing.kt`, JVM tested in `DidomiWebViewSharingTest`) does the work:

- Nothing is shared while `shouldConsentBeCollected()` is true: the script of `getJavaScriptForWebView()` hides the notice and sets the user status, so running it without a choice would leave the web user unasked. A script registered by an earlier call is removed then.
- Otherwise the script runs on the page that is loaded (`evaluateJavascript`) and is registered with `WebViewCompat.addDocumentStartJavaScript` (`WebKitDocumentStartScripts`, one handler per `WebView`, replaced by every call) so it runs before the scripts of the next pages. The script queues on `window.didomiOnReady`, which the Web SDK runs before it decides about its notice. The origin rules are the `allowedOrigins` of the caller, else the origin of `WebView.url`, else none (only the loaded page is served): never `*`, since the script carries the consent token and user id and would reach any site the WebView navigates to.
- A WebView without `DOCUMENT_START_SCRIPT` support gets the script on the loaded page only. The script is a snapshot of the consent token, so the client calls `preloadConsent` again when the consent changes (as the Sourcepoint flow did from `onSpFinished`).
- The Sourcepoint bridge (`sp.readyForConsent` and `sp.loadConsent` with the `webConsentPayload`) was dropped: the payload is `null` with Didomi, and the target web properties run the Didomi Web SDK.

Verified on an emulator (API 36, Didomi 2.99.1) with the sample's `WebConsentTransferTestActivity`, which serves a page that runs the Didomi Web SDK from two origins: before the call the Web SDK reports no purposes or vendors; after it, the pages of the same origin and the page of the second (allowed) origin, which has no web storage of its own, report the purposes and vendors of the app when their `didomiOnReady` callbacks run. The sample's notice id is an app notice, so no web notice is displayed there: that the notice stays hidden relies on the Didomi script (`Didomi.notice.hide()`) and was not observed.

## Known Didomi SDK limitations

### The web SDK has no UI module for legacy `ccpa`

In manual UI mode Didomi only works with its WebView UI. Didomi's web SDK has no UI module for the legacy `ccpa` regulation: its WebView logs `Didomi - No UI module is available for the current configuration. The notice will not be displayed.` and `onUIReady` is reported with a blank WebView and no error. The message does not appear with a GDPR configuration. Didomi deprecates the regulation (`The CCPA regulation is no longer valid. CPRA should be used instead.`, logged at initialization).

Evidence (emulator, sample app with a `ccpa` local configuration containing `"ccpa": {"lspa": true}`, manual UI mode, 6 launches): 5 launches reported `onUIReady` with the `DidomiConsentWebView`; the 6th reported `onError` with `RenderingAppException: Didomi consent UI was not ready within 5000 ms` (cause not investigated). No `onConsentReady` or `onSpFinished` followed since the user cannot choose.

### The native UI ignores manual UI mode

Didomi's native UI does render the CCPA notice, but it ignores manual UI mode: Didomi reports an initialization error, `onError` is called, and `onUIReady` / `onUIFinished` are never called while the notice is on screen. A fix needs Didomi to add a `ccpa` module to its web SDK or to support manual UI mode in its native UI.

### `IABUSPrivacy_String` and migration of CCPA consent

- With `IABUSPrivacy_String = 1YNN` in the default `SharedPreferences` before launch, Didomi overwrote it with `1NNY` during initialization (its CCPA storage writes `1`, opportunity to opt out, user opted out, LSPA from the configuration; no choice was made and the value was still written). `SpUtils.userConsents().ccpa` was `uspstring = 1---`, `status = null`, `uuid = null`, `applies = true`. `DidomiConsentMapper.mapCcpa` reads the key only for an existing choice and never imports it.
- Didomi has a CCPA migrator (`SPCCPAMigrator`: `rejectedAll`, `consentedAll`, or the rejected vendors and categories) that reads the `sp.state` JSON of the old Sourcepoint SDK, key `ccpa.consents`. With a seeded `sp.state` (CCPA `rejectedAll = true`) and a 2024 `dateCreated` it was found and rejected as invalid: `Migrated Sourcepoint consent for regulation CCPA is not valid, ignoring it`. An expired or invalid migrated consent is simply left unmigrated and Didomi collects consent again, so the end result for the user is a fresh notice Verified on an emulator (sample app, local GDPR and USNAT configs, `sp.state` seeded before the first launch): an expired migrated consent (`dateCreated` 2024) logs `Migrated Sourcepoint consent for regulation GDPR|VCDPA is not valid, ignoring it`, `onUIReady` fires and the notice is rendered exactly as for a new user (`No Sourcepoint data found, skipping migration` in the no-seed baseline). A valid migrated consent (`dateCreated` one day old) is kept: no `onUIReady`, `onConsentReady` / `onSpFinished` fire at once with the migrated choices and the original creation date (the `uuid` is a new one). Didomi rejects the token in `ConsentStatusHelper.isConsentExpired` (config `consentDuration` / `ignoreConsentBefore`, measured from the token's `updated` date, which the migrators set from `dateCreated`); the expiry boundary is covered by `SourcepointMigrationTest` (see below). Each case ran once by hand; the automated tests replace those runs. With a recent `dateCreated` no warning was logged, but `SpUtils.userConsents().ccpa` was still the empty consent (`1---`, `status = null`, `uuid = null`) and `onUIReady` was still reported. Whether the migrated token is kept and exposed in `SPConsents.ccpa` is not established. `mapCcpa` fills `ccpa` only once Didomi holds a choice (source reading; a programmatic choice was not tested).
- No mode that migrates and stays silent for `ccpa` exists in the sources. Migration of `usNat` consent is covered by `SourcepointMigrationTest` (see below). Whether the CCPA section (GPP section 6) is exposed in `usNat` was not verified. Other US laws were checked by source reading only: the mapper reports `cpra` and every other US state law of its list (`vcdpa`, `cpra`, `cpa`, `ctdpa`, `ucpa`, `dpdpa`, `fdbr`, `icdpa`, `incdpa`, `kcdpa`, `mcdpa`, `mncdpa`, ...) in `usNat` only.
- Migration of the Sourcepoint `sp.state` for other regulations depends on the Didomi build and has not been verified from the Android SDK, except GDPR and the US state laws (`usNat`), covered by `SourcepointMigrationTest`.

#### Automated migration tests

`integration_tests` `SourcepointMigrationTest` writes a hand made `sp.state` (`SourcepointStateFixtures`, same data as the iOS `SPDidomiMigrationSpec`) into the default SharedPreferences before the library is created and runs Didomi 2.99.1 on the sample app's local configurations (`didomi_config_gdpr.json`, `didomi_config_usnat.json`, shared through an `androidTest` assets directory); no network is used for the migration. Covered: GDPR and `usNat` (`vcdpa` configuration), accept all and reject all, valid (no `onUIReady`, one `onConsentReady` and one `onSpFinished` with the same consent, vendor and purpose grants or consentables mapped, `dateCreated` kept, uuid differs from the seeded one) and expired (`dateCreated` 2024: `onUIReady`, no consent reported); mixed states (GDPR, CCPA and `usNat` in one `sp.state`: a GDPR configuration migrates only GDPR, a US configuration only `usNat`, an expired campaign is not rescued by a valid one of another regulation, a state without the campaign of the configuration shows the notice); the expiry boundary at one day inside and one day outside the default consent duration (366 days). Not covered: the exact boundary instant, a custom `consentDuration` or `ignoreConsentBefore`, CCPA (no UI in manual mode), and Global CMP: Didomi 2.99.1 has no Global CMP fallback in its Sourcepoint migration (the sources of the artifact never read `globalcmp`), so the test for a state with only the Global CMP campaign is `@Ignore`d until Didomi ships it. TCF strings are not asserted (no TCF with a local config on a release Didomi SDK).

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
- `ClientCallbacksTest` (instrumented) shows the local notice in a `FragmentActivity` and checks the inactivity timeout (fires once, restarted by touches, off by default) and that a navigation to a scheme no app handles reaches `onNoIntentActivitiesFound` instead of crashing. Its JVM counterpart covers the timer and the navigation guard.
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
- [ ] Run the TV e2e tests against a TV notice published in the Didomi console (today they serve a local configuration over HTTPS) and on a Google TV image.
- [x] Rewrite the README for the Didomi-backed SDK (done; `NATIVEMESSAGE_GUIDE.md` and `MIGRATION_GUIDE.md`, which described removed APIs, were deleted).
- [ ] Publish the Didomi Android artifact that contains `Purpose.namespaces` (and the manual UI mode), so purposes can be reported by Sourcepoint id.
- [x] Verify migration of Sourcepoint consent (`sp.state`) by Didomi from the Android SDK, including `usNat` (`SourcepointMigrationTest`). Still open: Global CMP only states (needs the Didomi fallback).
- [ ] Add a `ccpa` module to Didomi's web SDK or manual UI mode to its native UI (Didomi side), if legacy CCPA has to be supported.
