# Migrating to the Didomi-backed SDK

Starting with this version, the Sourcepoint Android CMP SDK uses the [Didomi SDK](https://developers.didomi.io/cmp/mobile-sdk/android) as its engine. Didomi collects, presents and stores consent. The Sourcepoint public API (`SpConsentLib`, `SpClient`, `SPConsents`) is kept as close as possible to what you already use, but some changes are required.

This guide lists what you have to change in your code (**syntax**) and what behaves differently even if your code compiles (**semantics**).

> The SDK usage guide is the [README](README.md).

Status used in the tables below:

| Status | Meaning |
|---|---|
| **Works** | Supported on top of Didomi. |
| **Ignored** | The method or argument still compiles, but has no effect. |
| **Removed** | No longer exists. Your code will not compile. |

## Contents

1. [Update the dependency](#1-update-the-dependency)
2. [Swap the initializer](#2-swap-the-initializer)
3. [Host Activity must be a `FragmentActivity`](#3-host-activity-must-be-a-fragmentactivity)
4. [Method by method](#4-method-by-method)
5. [Behaviour changes](#5-behaviour-changes)
6. [Supported regulations and limits](#6-supported-regulations-and-limits)
7. [Existing users](#7-existing-users)

---

## 1. Update the dependency

Update the SDK version. It now pulls in `io.didomi.sdk:android` as a regular (`implementation`) dependency. Nothing else to add, and you must not add or pin Didomi yourself.

Things to expect from the new transitive dependencies (Didomi, `androidx.fragment:fragment-ktx`, and Didomi's own: AppCompat, Material, ConstraintLayout, RecyclerView, Compose, ...):

- A larger APK and possible version conflicts with the AndroidX / Material / Compose versions you already use.
- `INTERNET` and `ACCESS_NETWORK_STATE` permissions are merged into your manifest by Didomi.
- Didomi's minimum SDK is 21, the same as this SDK's.

## 2. Swap the initializer

The Didomi configuration is now required and replaces the Sourcepoint account, property and campaign configuration.

Kotlin:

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

### `DidomiConfig`

| Parameter | Required | Notes |
|---|---|---|
| `apiKey` | Yes | Must not be blank. |
| `noticeId` | No | The Didomi notice to use. |
| `languageCode` | No | Takes precedence over `messLanguage`, see [Language](#language). |
| `localConfigurationPath` | No | For development and testing only. |
| `remoteConfigurationUrl` | No | For development and testing only. |
| `disableDidomiRemoteConfig` | No | `true` stops Didomi from fetching its remote configuration so that only the local file is used. For development and testing only. |
| `tvNoticeId` | No | The Didomi notice to use on an Android TV. It must be a TV notice, `noticeId` is not used on a TV. `null` lets Didomi pick the notice targeted at the app. See [Android TV](#android-tv). |
| `androidTvEnabled` | No | Defaults to `true`. Didomi refuses to initialize on a TV when it is `false`. See [Android TV](#android-tv). |
| `sdkPath` | No | Base URL (https) Didomi loads its static files from, including the remote configuration, instead of its own CDN. For development and testing only. |
| `messageInactivityTimeoutMillis` | No | Default `0`: off. A positive value turns on [`onMessageInactivityTimeout`](#onnointentactivitiesfound-and-onmessageinactivitytimeout). Also a parameter of `addDidomiConfig(apiKey, noticeId, languageCode, messageInactivityTimeoutMillis, tvNoticeId, androidTvEnabled, sdkPath)`. Has no effect on a TV, see [Android TV](#android-tv). |

Use no local configuration and keep the remote one enabled in production. Didomi's other initialization parameters (provider id, country/region override, underage, `apiPath`) are not exposed.

### Config reference

| Before | Now |
|---|---|
| `accountId`, `addAccountId(...)` | **Removed** |
| `propertyId`, `addPropertyId(...)` | **Removed** |
| `propertyName`, `addPropertyName(...)` | **Removed** |
| `+CampaignType.X`, `addCampaign(...)`, `SpCampaign`, `TargetingParam` | **Removed**. The Didomi notice decides which regulation applies. |
| `CampaignType`, `ConfigOption` and `CampaignType to setOf(...)` | **Removed** |
| `campaignsEnv`, `addCampaignsEnv(...)`, `CampaignsEnv` | **Removed** |
| `spGppConfig`, `addGppConfig(...)`, `SpGppConfig`, `SpGppOptionBinary`, `SpGppOptionTernary` | **Removed**. The MSPA options (covered transaction, opt-out option mode, service provider mode) are configured in the Didomi console, the Android SDK has no parameter for them. |
| `messLanguage`, `addMessageLanguage(...)` | **Works**, see [Language](#language). |
| `messageTimeout`, `addMessageTimeout(...)` | **Works**, see [Timeouts](#timeouts). |
| `dismissMessageOnBackPress` (`SpCmpBuilder`, `makeConsentLib(...)`, and the `config { }` builder property / `dismissMessageOnBackPress(...)`) | **Works**, see [Back press](#back-press). Default `true`. The `config { }` option is new: it used to be ignored, it now ends in `SpConfig.dismissMessageOnBackPress` and Back dismisses only when both it and the `makeConsentLib` / `SpCmpBuilder` option are `true`. |
| `connectionManager` | **Works**, see [Offline errors](#offline-errors). |
| `addDidomiConfig(DidomiConfig(...))`, `addDidomiConfig(apiKey, noticeId, languageCode, messageInactivityTimeoutMillis)` | **New, required** |

### Breaking changes of the initializer

- `accountId`, `propertyId`, `propertyName`, campaigns, `campaignsEnv` and `spGppConfig` are removed (see the table above).
- `SpConfig(...)` is now `SpConfig(didomiConfig, messageTimeout, messageLanguage)` (`@JvmOverloads`): `didomiConfig` is first and not nullable, the others have defaults.

  ```kotlin
  // Before
  SpConfig(messageLanguage = MessageLanguage.ENGLISH, messageTimeout = 3000, didomiConfig = null)
  // After
  SpConfig(didomiConfig = DidomiConfig(apiKey = "<didomi-api-key>"), messageTimeout = 3000)
  ```

- A config without `didomiConfig` no longer builds:

  ```kotlin
  // Before: a config without Didomi built, and makeConsentLib threw
  config { messageTimeout = 3000 }
  // After: build() throws IllegalArgumentException("didomiConfig is required: ...")
  config { messageTimeout = 3000; addDidomiConfig(apiKey = "<didomi-api-key>") }
  ```

- A blank `apiKey` is no longer accepted:

  ```kotlin
  // Before: accepted and ignored
  DidomiConfig(apiKey = "")
  // After: IllegalArgumentException("DidomiConfig.apiKey must not be blank")
  ```

- Validation fails fast with an `IllegalArgumentException` whose message names the field: a blank `apiKey`, or a blank (not `null`) optional value, fails when the `DidomiConfig` is created; a missing `didomiConfig` fails when `config { }` / `SpConfigDataBuilder().build()` runs (and `SpConfig.didomiConfig` is no longer nullable). Errors in `spConsentLibLazy` are thrown on first access of the lazy value.
- `MessageLanguage.BROWSER_DEFAULT` (new value: device language) is the new default of `messLanguage`, instead of `ENGLISH`, see [Language](#language).

## 3. Host Activity must be a `FragmentActivity`

Didomi's UI needs a `FragmentActivity` (for example `AppCompatActivity`). This is a **breaking change**: when the Activity you pass to `makeConsentLib` / `spConsentLibLazy` is a plain `Activity`, no consent UI is shown and `SpClient.onError` is called.

## 4. Method by method

### `SpConsentLib`

| Method | Syntax | Behaviour | Status |
|---|---|---|---|
| `loadMessage()` and overloads | Unchanged | Shows Didomi's notice if consent is needed. `authId` is synced first, see [`authId`](#authid). `cmpViewId` is **Ignored**. `pubData` only goes along with `onAction`, see [`pubData`](#pubdata). Calling it again while a consent UI is displayed (e.g. from `onResume`) does nothing. | **Works** |
| `loadPrivacyManager()` | **New**, no arguments | Opens Didomi's preferences screen. Which preferences are shown is up to the Didomi notice configuration. This is the method to use. Didomi hands the preferences over in their own view, like the notice: `onUIReady(view)`, then `onAction`, `onUIFinished(view)` and `onSpFinished`. When the notice is displayed, the preferences open in its view and no new `onUIReady` comes. A `loadMessage` and a `loadPrivacyManager` that replace each other before Didomi shows anything are not both honoured: the newer wins and `SpClient.onError` is called for the lost one. | **Works** |
| `loadPrivacyManager(...)` (6 overloads with `pmId`, `pmTab`, `useGroupPmIfAvailable`, `messageType`) | `campaignType` argument **Removed**. **Deprecated** with `ReplaceWith("loadPrivacyManager()")`, to be removed in 8.0.0 | Still open Didomi's preferences screen by calling `loadPrivacyManager()`. `pmId`, `pmTab`, `useGroupPmIfAvailable` and `messageType` are **Ignored**. | **Works** (deprecated) |
| `rejectAll(campaignType)` | Now `rejectAll()`: `campaignType` is **Removed** together with `CampaignType`, Didomi rejects every regulation at once. This signature is final. | Rejects all purposes and vendors. `SpClient.onConsentReady` is called with the new consent, or right away if everything was already rejected. A displayed consent UI is **not** dismissed (call `dismissMessage()` if you want that). `onConsentReady` is not called while a `loadMessage` is still deciding whether to show the notice: that load reports the consent itself. If the SDK has not reported Didomi as ready yet, `SpClient.onError` is called and the request is not queued. | **Works** |
| `customConsentGDPR(...)`, `deleteCustomConsentTo(...)` | Unchanged | See [Custom consent](#custom-consent). | **Works** |
| `clearLocalData()` | Unchanged | Removes consent and user data. No callback is called. A displayed consent UI is dismissed first (`onUIFinished` is called, `onSpFinished` is not). Consent events still in flight when the clear happens are dropped. The next `loadMessage()` shows the notice again. Safe to call before Didomi is ready: the reset is applied during its initialization. | **Works** |
| `dismissMessage()` | Unchanged | Hides Didomi's notice and preferences. | **Works** |
| `showView(view)` / `removeView(view)` | Unchanged | Same helpers, used with the view from `onUIReady` / `onUIFinished`. | **Works** |
| `dispose()` | Unchanged | No longer deprecated. **Optional**: the SDK releases the library by itself when the Activity is destroyed. It stops the callbacks of that library and dismisses the consent UI it displays; other libraries and Didomi itself are not affected. **Every later call on a disposed library calls `SpClient.onError`** (the message says it was disposed) instead of being silently ignored. | **Works** |
| `cleanUserDataOnError` | Unchanged | Calls `clearLocalData()` before `SpClient.onError`, for errors reported by the SDK or Didomi. Not for any error of `rejectAll()`, `customConsentGDPR(...)` or `deleteCustomConsentTo(...)` (not ready, unknown ids or Didomi failing). **Not for network related errors** (Didomi failing to initialize or to load, the UI timeout, offline): they are transient and must not wipe a consent the user gave. | **Works** |
| `handleOnBackPress(...)` | Unchanged (already deprecated) | No effect. | **Ignored** |

`loadPrivacyManager` and `rejectAll`, before and after:

```kotlin
// Before
loadPrivacyManager(pmId = "123", pmTab = PMTab.PURPOSES, campaignType = CampaignType.GDPR)
rejectAll(CampaignType.GDPR)

// After
loadPrivacyManager()   // the overloads with pmId, pmTab, ... still work but are deprecated and ignore their arguments
rejectAll()
```

### `SpClient`

| Callback | Syntax | Behaviour | Status |
|---|---|---|---|
| `onUIReady(view)` | Unchanged | `view` is Didomi's WebView. It is delivered when Didomi creates it, **before the page has finished loading**. Add it with `showView(view)`. | **Works** |
| `onUIFinished(view)` | Unchanged | Remove the view with `removeView(view)`. Didomi may already have destroyed the view, so do not use it for anything else. | **Works** |
| `onConsentReady(consent)` | Unchanged | Called when the user's consent changes, and when no UI is needed (before `onSpFinished`). The `SPConsents` payload comes from Didomi, see [Consent data](#6-supported-regulations-and-limits). | **Works** |
| `onSpFinished(consents)` | Unchanged | Called when Didomi's UI is finished, or right after `onConsentReady` when no UI is needed. Same payload. When the user made a choice, it waits (at most 2 seconds) until Didomi reported that it saved it, so the payload, IAB strings included, is the saved one; `onConsentReady` then comes first. | **Works** |
| `onError(error)` | Unchanged | Didomi errors arrive as `RenderingAppException(description)`. Timeouts and a host that is not a `FragmentActivity` also arrive here. See [Offline errors](#offline-errors). | **Works** |
| `onAction(view, consentAction)` | Unchanged | See [`onAction`](#onaction). | **Works** (approximate) |
| `onNativeMessageReady(...)`, `onMessageReady(...)` | **Removed** | Native messages are no longer supported. | **Removed** |
| `onNoIntentActivitiesFound(url)` | Optional now (default empty implementation, like `onMessageInactivityTimeout`: Kotlin and Java implementers may omit it, existing overrides keep working). | Called on the main thread when a link in Didomi's UI cannot be opened because no app handles it (Didomi would crash the host app with an `ActivityNotFoundException`); the navigation is dropped. Needs Android 8.0 (API 26) or newer: on older versions Didomi's behavior is unchanged and the callback is never called. See [`onNoIntentActivitiesFound`](#onnointentactivitiesfound-and-onmessageinactivitytimeout). | **Works** (API 26+) |
| `onMessageInactivityTimeout()` | Unchanged | Opt-in: called once per displayed UI when the user leaves it alone for `DidomiConfig.messageInactivityTimeoutMillis`. Never called with the default (`0`, off). | **Works** (opt-in) |

### Removed types and functions

| Removed | Notes |
|---|---|
| `CampaignType`, `CampaignsEnv`, `SpCampaign`, `TargetingParam`, `ConfigOption` | The Didomi notice decides the regulation. |
| `SpGppConfig`, `SpGppOptionBinary`, `SpGppOptionTernary`, `spGppConfig`, `addGppConfig(...)` | Configured in the Didomi console. |
| `NativeMessageController`, `MessageStructure`, `NativeMessageActionType` and the native message model | Native messages are no longer supported. |
| `ConsentAction.campaignType`, `SPConsentAction.campaignType` | No campaigns. |
| `SPConsentAction.toCore()` | Sourcepoint core is no longer used. |
| `SpUtils.campaignApplies(...)` | No campaigns. |
| `migrateLegacyToNewState` (migration of consent stored by pre-7.x versions) | It needed the `accountId` and `propertyId`, which are no longer part of the configuration. See [Existing users](#7-existing-users). |

## 5. Behaviour changes

### `onNoIntentActivitiesFound` and `onMessageInactivityTimeout`

Both are called on the main thread, to the `SpClient` of the library that the displayed UI was delivered to.

- **`onNoIntentActivitiesFound(url)`.** A link in the notice that leaves the page (for example a `mailto:` or a custom scheme) is opened by Didomi with `startActivity`, which fails when no app can handle it. The SDK wraps the `WebViewClient` of the view it hands to `onUIReady` (once per view): such a failure no longer crashes the app, the link is not followed and the callback receives the url. A `SecurityException` from the same call is reported the same way. It relies on `WebView.getWebViewClient()`, which exists from API 26: on Android 7.1 and older nothing is wrapped, Didomi keeps its behavior and the callback is never called. If you replace the view's `WebViewClient` yourself the callback stops.
- **`onMessageInactivityTimeout()`.** Off by default. Set `DidomiConfig.messageInactivityTimeoutMillis` (`> 0`, for example `30_000`) to turn it on: the countdown starts when the view is delivered to `onUIReady` and restarts on every touch, key or scroll (generic motion) on the view and on every `onAction`. When it runs out the callback is called once for that UI, and not again until another UI is displayed. It stops when the UI is finished or dismissed, and when the library is disposed or released. The SDK observes the view with a touch and a generic motion listener that never consume the event; setting your own on the view replaces them, and then only keys and actions restart the countdown. The SDK does not dismiss the UI: that is up to the callback.

### Threading

All `SpClient` callbacks now run on the **main thread**. Before, `onSpFinished` and `onAction` ran on a worker thread.

### Timeouts

`messageTimeout` now covers Didomi's initialization and the creation of its notice. When it is exceeded, `onError(RenderingAppException)` is called. The timeout stops once Didomi reports that its UI is ready. A UI that shows up after the timeout is still delivered through `onUIReady`.

### Offline errors

`connectionManager` works with one difference: it is not checked before the load. Didomi always gets to try first (it may have cached consent or a local configuration). Only when a load or Didomi itself fails while `connectionManager.isConnected` is `false`, the error reported through `SpClient.onError` is a `NoInternetConnectionException` (Didomi's message is its cause) instead of the generic `RenderingAppException`. This applies to initialization errors, the message timeout and errors Didomi reports; it does not apply to a host that is not a `FragmentActivity`. Pass your own `ConnectionManager` with `makeConsentLib(..., connectionManager)` or `SpCmpBuilder.connectionManager`; the default checks the active network of the device. `rejectAll()`, `customConsentGDPR(...)` and `clearLocalData()` report their own errors as before.

### `onAction`

Called on the main thread when the user clicks in Didomi's UI, with the `view` from `onUIReady`.

- `actionType` is `ACCEPT_ALL` (notice agree, preferences agree to all), `REJECT_ALL` (notice disagree, preferences disagree to all), `SAVE_AND_EXIT` (preferences save) or `SHOW_OPTIONS` (notice "learn more" and "view vendors"). `SHOW_OPTIONS` is approximate: Didomi has no event for the options button itself.
- `pubData` is the one given to `loadMessage`, `consentLanguage` is the requested language (see [Language](#language)), `messageId` is empty and the other fields are empty or `null`.
- `MSG_CANCEL` (notice) and `PM_DISMISS` (preferences) are only reported when the user presses Back with `dismissMessageOnBackPress` enabled (Didomi has no event for dismissing without a choice). `CUSTOM` is never reported.
- US notices emit no click event: when the user's choice changes while a US notice is displayed and no action was reported, `onAction` is called right before `onUIFinished` with the type derived from the choice (`ACCEPT_ALL` when every purpose is on, `REJECT_ALL` when none is, `SAVE_AND_EXIT` otherwise).
- Not reported: choices made with `rejectAll()` or `customConsentGDPR(...)`, and anything after `clearLocalData()`. The preferences opened with `loadPrivacyManager` are reported like the notice: Didomi hands their view over too.
- The order against `onConsentReady` is not guaranteed: the action usually arrives first but may come after.
- **The returned action is ignored.** Didomi has already applied the choice, and neither the type nor `pubData` can be changed or sent to a server.

### `pubData`

`pubData` of the last `loadMessage` that was not ignored is copied into every action reported while that UI is displayed. It is not sent to any server. `loadPrivacyManager` does not take it.

### Custom consent

`customConsentGDPR(...)` and `deleteCustomConsentTo(...)` grant or revoke consent on top of the current consent.

- Vendor and purpose ids are matched against the Sourcepoint id of Didomi's required vendors and purposes first, and then against their Didomi id, so clients already using Didomi ids keep working. A Sourcepoint id wins when both match different entities. This applies to the ids you pass in only: consents reported back carry Sourcepoint ids only.
- Ids matching neither are skipped. The known ones are applied and `success` is called; the unknown ones are reported together in one `SpClient.onError` call.
- When none of the ids matches, `SpClient.onError` is called, nothing is changed and `success` is not called. The same happens when Didomi is not ready (nothing is queued).
- `success` is called once, on the main thread, with the resulting consent after it was saved (or right away when nothing changed). `SpClient.onConsentReady` is not called for that change.
- Didomi picks the legal basis: `categories` and `legIntCategories` are not told apart, a purpose in either is changed on every basis it has, and essential purposes are left as they are.
- `clearLocalData()` before the change is reported drops it with an error.

### `authId`

`authId` syncs the user's consent across devices.

- It is set as Didomi's organization user id once Didomi is ready. The load waits for the sync (bounded by the message timeout) before deciding whether a notice is needed, so consent given on another device means no notice.
- If the sync fails the load goes on with the local consent, and the next `loadMessage` with that `authId` tries again.
- The same `authId` is synced only once: `loadMessage` repeated from `onResume`, even while the sync is running, does not sync again.
- A different `authId` syncs the new user (Didomi resets the local consent when the user changes and sync is enabled in the notice).
- A `null` or empty `authId` leaves the current user in place, it does **not** log out. To forget the user use `clearLocalData()`.
- A different `authId` passed while a consent UI is displayed is ignored, like any `loadMessage` then.
- Sync must be enabled in the Didomi console, otherwise the user is set but no consent is applied.

### Language

The language is resolved once: `DidomiConfig.languageCode` if not blank, else `messLanguage` mapped to a Didomi language code (for example `PORTUGUESE_BRAZIL` is `pt-BR`, `CHINESE_TRADITIONAL` is `zh-TW`, `SERBIAN_CYRILLIC` is `sr`), else Didomi decides (device language).

- **Breaking:** the default of `messLanguage` is now `MessageLanguage.BROWSER_DEFAULT` (device language) instead of `ENGLISH`. Set `ENGLISH` to keep forcing English.
- Didomi applies a language only if it is enabled in the notice. Otherwise it keeps its own choice (device language, then the notice's default) without any error.
- The language is fixed by the config: it cannot change afterwards.
- `consentLanguage` on `onAction` is the requested code, which may differ from what Didomi displays when the notice does not enable it.

### Back press

`dismissMessageOnBackPress` works as before. With `true` (default) the Back key on the consent UI reports `onAction` with `MSG_CANCEL` (notice) or `PM_DISMISS` (preferences) and dismisses it without consent (`onUIFinished`, then `onSpFinished`). With `false` Back is swallowed and the message stays. The returned action is ignored.

The option can be set on `makeConsentLib(...)` / `SpCmpBuilder`, and on the `config { }` builder (`dismissMessageOnBackPress = false`, kept in `SpConfig.dismissMessageOnBackPress`). Both default to `true` and Back dismisses only when both are `true`: `false` from either one wins. A dismissed UI records no consent: no `onConsentReady`, the client gets `onAction` (`MSG_CANCEL` / `PM_DISMISS`), `onUIFinished(view)` and then `onSpFinished` with the consent as it was, exactly as `dismissMessage()`. On Android TV the option has no effect: Didomi screens handle Back.

When the Activity is a `ComponentActivity` (any `AppCompatActivity`), the SDK registers a callback on its `OnBackPressedDispatcher` while the consent UI is displayed, which is what the system's predictive back needs. The callback is added last, so it takes Back before callbacks your Activity registered earlier. For other Activities, and as a fallback, there is a key listener on the view handed to `onUIReady`, which only fires while that view has focus (the SDK requests focus after `onUIReady`).

### Rotation and lifecycle

Create the library in the Activity and call `loadMessage()` in `onResume()`, as before. Declare `android:configChanges="orientation|screenSize"` as before. Without it, the Activity is recreated and a new library instance takes over:

- Didomi is a process-wide singleton, and so is the integration behind your libraries. Creating a second `SpConsentLib` (for example in another Activity) does **not** disable the first. Callbacks go to the library that acted last (created, or called any method); an older library takes over again by calling a method, typically `loadMessage()` in `onResume()`.
- A library is released when its Activity is destroyed (see `dispose()`), which frees the Activity: its callbacks stop and the consent UI it displays is dismissed, as Didomi's WebView holds the old Activity. That UI is **not** reported to the old library (`onUIFinished` and `onSpFinished` are not called). The next `loadMessage()` of the new library shows the notice again, or the preferences again when they were displayed, and delivers the new view through `onUIReady`. A consent UI that is not delivered to any library is never reported with `onUIFinished` or `onSpFinished`.
- Didomi's initialization may fail (network). The failure is reported once, and the **next `loadMessage()` or `loadPrivacyManager()` tries to initialize again**.

### Messages and platforms

| Area | Now |
|---|---|
| Native messages | **No longer supported.** |
| OTT / Android TV messages (`MessageType.OTT`, `LEGACY_OTT`) | `messageType` is ignored. Android TV is supported with Didomi's TV notice, see [Android TV](#android-tv). |

### Android TV

The SDK runs on Android TV devices (UI mode television). Before, a TV device made Didomi throw at initialization.

- **Configuration.** Create a TV notice in the Didomi console (Connected TV has to be enabled for your organization) and pass its id as `DidomiConfig.tvNoticeId`, or leave it `null` to let Didomi target the app. Didomi only uses its remote configuration on a TV: `localConfigurationPath`, `remoteConfigurationUrl` and `disableDidomiRemoteConfig` are ignored.
- **The UI is Didomi's own.** Didomi's TV notice and preferences are native screens that Didomi starts in their own activities (`TVNoticeDialogActivity`, `TVPreferencesDialogActivity`), and they do not support the manual UI mode. The SDK therefore lets Didomi present them, and no view is handed to the client.
- **Callbacks on a TV.** `onUIReady`, `onUIFinished` and `onAction` are **not called** (they need a view). `onConsentReady` is called when the user chooses, as on a phone. `onSpFinished` is called when the TV notice or preferences are closed (and right away, with `onConsentReady`, when no notice is needed). `onError` works as before.
- **Several libraries and recreated Activities.** The TV flow belongs to the `SpConsentLib` whose `loadMessage()` / `loadPrivacyManager()` brought the screen up, and `onConsentReady` / `onSpFinished` go to it, not to whichever library acted last. When that library is disposed (or its Activity is destroyed) while Didomi's screen is displayed, the screen is dismissed and nothing more is reported for it; the next `loadMessage()` shows the notice again if it is still needed. A newer `loadMessage()` / `loadPrivacyManager()` replacing an unfinished one reports `onError` to the replaced one, as on a phone, and a failed initialization is retried by the next load.
- **Not on a TV.** `onNoIntentActivitiesFound` and `onMessageInactivityTimeout` are never called: there is no view to wrap or watch.
- **Back press.** The Back key is handled by Didomi's screens. `dismissMessageOnBackPress` has no effect on a TV.
- **`loadMessage()` from `onResume()`.** The TV notice is a separate activity, so the host pauses and resumes around it. The SDK does not start a second load while the notice is displayed, and a `loadMessage()` that runs between the user's choice and the screens closing does not repeat `onConsentReady` or `onSpFinished`: one choice gives one `onConsentReady` and one `onSpFinished`.
- **FragmentActivity.** The host still has to be a `FragmentActivity`.

### Sharing consent with a WebView (zero lift)

Apps that share the consent of the native SDK with web pages keep the `_sp_pass_consent=true` parameter in the URL of the page and call `WebView.preloadConsent()` (the `preloadConsent(consents)` they call today still compiles, deprecated, and does the same). With the Didomi-backed SDK the call shares the consent through Didomi: it runs the script of `Didomi.getJavaScriptForWebView()` in the page, which hides the notice of the Didomi Web SDK and sets the user status before the Web SDK decides to show its notice, and it registers that script to run before the scripts of every later page of the same origin (or of the `allowedOrigins` you pass to `preloadConsent(allowedOrigins)`). Details and an example: [README](README.md#sharing-consent-with-a-webview).

Prerequisites and limits:

- **Web properties migrate before the app.** The page has to run the Didomi Web SDK. The Sourcepoint bridge (`sp.readyForConsent` / `sp.loadConsent`) is gone: it needs the `webConsentPayload` that Didomi does not have, and a page that still runs the Sourcepoint Web SDK gets no consent from the app (it asks the user, or fetches the consent from Sourcepoint as it does without the bridge).
- **Which combinations work.** Web on Didomi (zero lift or not) with the app on this SDK (zero lift): supported, this is what `preloadConsent` does. Web on Didomi with the app migrated cleanly to the Didomi native SDK: supported, the app shares the consent with `getJavaScriptForWebView()` itself ([Didomi documentation](https://developers.didomi.io/cmp/mobile-sdk/share-consent-with-webviews)), so zero lift is not needed on both sides. Web still on Sourcepoint with the app on Didomi (either way): not supported, the app cannot hand its consent to the Sourcepoint Web SDK.
- The vendors of the web property should be the same as, or a subset of, those of the app, otherwise the web notice is shown to collect the others.
- Nothing is shared while the app has no valid consent.
- `WebView.preloadConsent(SPConsents)` and `preloadConsent(SPConsents, allowedOrigins)` are **deprecated**: they ignore the `SPConsents` argument because the consent is read from Didomi. Move to `preloadConsent()` and `preloadConsent(allowedOrigins)` (in Java, `WebViewExtKt.preloadConsent(webView)`); the IDE offers the replacement.
- Not supported: Chrome Custom Tabs and webview-to-native sharing.

### Google Consent Mode

`googleConsentMode` on the consent is `null`. Remove any code that derives Google Consent Mode signals from it. Didomi pushes Google Consent Mode to Firebase itself.

### Storage

Didomi owns consent storage. Sourcepoint's old state is no longer read.

- `SpUtils.userConsents()` returns the consent Didomi holds, mapped like the consent delivered to `onConsentReady`. Every campaign is `null` until Didomi is ready.
- `SpUtils.clearAllData()` resets Didomi (through the live `SpConsentLib`, which also dismisses a displayed consent UI; when Didomi is not ready yet the reset is applied at its initialization), clears Sourcepoint's former local state and removes the `IABTCF_*`, `IABGPP_*` and `IABUSPrivacy_String` keys. It is safe from any thread (a background caller waits at most 3 seconds for the Didomi reset before the other wipes run). Each step runs even if another fails; failures are only logged. If the `SpConsentLib` was disposed, only Didomi is reset. The context overloads stay deprecated.
- Consent is also stored in the standard IAB keys in the default `SharedPreferences`: `IABTCF_*` (GDPR), `IABGPP_*` (US states) and `IABUSPrivacy_String`. See [Supported regulations and limits](#6-supported-regulations-and-limits) for what is written for each regulation.

## 6. Supported regulations and limits

### Which campaign is filled

`SPConsents` is built from Didomi's current user status every time it is read (`onConsentReady`, `onSpFinished`). If Didomi is not ready, every campaign is `null`.

**Only the campaign of the regulation that applies to the user is filled** (Sourcepoint used to return every campaign). Each filled campaign has `applies = true`. Before the user has made a choice it is an empty consent that applies. `preferences` is always `null`.

| Didomi regulation | Filled in `SPConsents` |
|---|---|
| GDPR | `gdpr`. Also `globalcmp` when the notice has no TCF and no GPP string. |
| CPRA and the other US state laws | `usNat` (never `ccpa`). Also `globalcmp` when the notice is mixed and there is no USNat GPP section. |
| Custom | `globalcmp` only |
| None | nothing |

### Legacy CCPA is not supported

The legacy `ccpa` regulation (U.S. Privacy, `IABUSPrivacy_String`) is **not usable** with the Didomi-backed SDK: no consent notice is shown for it, so a user cannot make a choice through the UI. `onUIReady` is reported with a blank WebView and no error, and neither `onConsentReady` nor `onSpFinished` follows. Didomi itself deprecates this regulation in favor of CPRA.

- Use the `cpra` regulation (or another US state law) in the Didomi configuration. It is reported in `SPConsents.usNat`, never in `SPConsents.ccpa`.
- `SPConsents.ccpa` is the empty consent for a legacy `ccpa` configuration.
- An `IABUSPrivacy_String` that exists before launch is not imported as a choice and may be overwritten by Didomi during initialization.
- Do not rely on the migration of CCPA consent stored by the old SDK. Moving to `cpra` / a US state law is the supported path (migration of `usNat` consent is not guaranteed either, see [Existing users](#7-existing-users)).

### GDPR consent

- `uuid` is Didomi's user id. `dateCreated` is Didomi's creation date (UTC ISO 8601; `null` when Didomi has none). `euconsent` is Didomi's TC string, which is empty for notices without TCF.
- `tcData` has `IABTCF_TCString`, `IABTCF_AddtlConsent` and `IABTCF_gdprApplies` (always `1`), plus the standard `IABTCF_*` keys that Didomi stores in the default `SharedPreferences`. Numeric keys keep the type stored in `SharedPreferences` (`Int`, `Long` or `Float`). `IABTCF_EnableAdvertiserConsentMode` is stored as a Boolean.
- `grants` has one entry per vendor that has a Sourcepoint id, including rejected ones. The key is the Sourcepoint vendor id. Vendors without one are not reported, a Didomi id is never used in its place. `purposeGrants` only lists purposes that have a Sourcepoint id. A vendor is granted when Didomi reports it as enabled; its purposes only fill `purposeGrants`.
- `acceptedCategories` are the Sourcepoint ids of the enabled purposes that at least one vendor uses for consent, sorted. Purposes without a Sourcepoint id are not reported.
- `consentStatus` is derived from vendors and purposes. `granularStatus` has no `previousOptInAll` or `defaultConsent` data (both `false`); `legalBasisChanges` and `vendorListAdditions` are `null`. For GDPR it counts every vendor and purpose, including those without a Sourcepoint id.
- `googleConsentMode` and `webConsentPayload` are `null`. `WebView.preloadConsent` does not need them any more: it shares the consent through the Didomi SDK (see [Sharing consent with a WebView](#sharing-consent-with-a-webview-zero-lift)).

### US states and `globalcmp` consent

- `vendors` and `categories` list everything Didomi requires (in Didomi's order), with `consented = false` when there is no choice for it. Vendors and categories without a Sourcepoint id are skipped. `consentStatus` only counts the reported ones, so a rejection of a purpose without a Sourcepoint id is not visible there.
- US notices have no choice per vendor and store the choices as legitimate interest: a purpose is on when it is accepted as consent or legitimate interest (and not refused as legitimate interest), and a vendor is on when all its purposes that have a status are on. A stored choice means nothing is left to collect.
- `consentStrings` and `gppData` come from the IAB GPP keys that Didomi stores in the default `SharedPreferences` (`IABGPP_HDR_Version`, `IABGPP_HDR_Sections`, `IABGPP_HDR_GppString`, `IABGPP_GppSID`, `IABGPP_<id>_String` for the ids listed in `IABGPP_HDR_Sections`). They are read as stored, never parsed or re-encoded. `gppData` and `consentStrings` are empty when Didomi has no GPP string for the user, when `IABGPP_HDR_Sections` is missing, or when the stored `IABGPP_HDR_GppString` differs from Didomi's own GPP string (the keys are shared storage). A section listed in `IABGPP_HDR_Sections` whose `IABGPP_<id>_String` is not stored yet is left out of `consentStrings`.
- `statuses` has no `sell`, `share`, `sensitiveData` or `gpc` information.
- Data can briefly lag right after a consent change, while Didomi saves asynchronously.
- There is no stand-alone replacement for `ccpa.uspstring`.

### CCPA consent (`SPConsents.ccpa`)

Only filled once Didomi holds a choice. `uspstring` comes from `IABGPP_6_String`, else `IABUSPrivacy_String`, else `1---` (not applicable, no choice recorded). `signedLspa` is the fourth character of it. Before a choice, `dateCreated` is `null`.

### Purposes (categories)

Purposes are reported by their Sourcepoint id. Items without one are never reported, and Didomi and Sourcepoint ids are never assumed to match. `acceptedCategories`, `grants[...].purposeGrants`, `acceptedLegIntCategories`, the US and `globalcmp` `categories` and CCPA `rejectedCategories` are filled for purposes that have one.

- This requires a Didomi Android release containing `Purpose.namespaces`.
- Only custom purposes of the notice configuration (including a custom purpose reusing a standard purpose id) carry a Sourcepoint id. Standard IAB purposes and special features are not reported.
- Custom purposes that no required vendor references are still reported. Purposes without a user choice (essential-only) are not listed in `categories`.

### New consent fields

The consent models expose new properties (additive API change):

| Model | Field | Type | Value |
|---|---|---|---|
| `GDPRConsent` | `expirationDate` | `String?` (ISO-8601) | Creation date plus one year, `null` without a creation date |
| `GDPRConsent` | `acceptedVendors` | `List<String>` | Enabled vendors that have consent purposes, as Sourcepoint ids. Vendors without one are skipped |
| `GDPRConsent` | `acceptedLegIntVendors` | `List<String>` | Enabled vendors that have legitimate-interest purposes, as Sourcepoint ids |
| `GDPRConsent` | `acceptedLegIntCategories` | `List<String>` | Enabled purposes that at least one required vendor claims by legitimate interest, as Sourcepoint ids. Purposes without one are dropped |
| `GDPRConsent` | `acceptedSpecialFeatures` | `List<String>` | Always empty: Didomi has no per-special-feature state |
| `CCPAConsent` | `dateCreated`, `expirationDate` | `String?` | Creation date, and creation date plus one year |
| `UsNatConsent` | `expirationDate` | `String?` | Creation date plus one year |
| `GlobalCmpConsent` | `expirationDate` | `String?` | Creation date plus one year |
| `GlobalCmpConsent` | `acceptedCategories` | `List<String>` | Ids of the categories with `consented = true` |
| `GlobalCmpConsent` | `gpcEnabled` | `Boolean?` | Always `null` |

Before a user has made a choice the lists are empty and `expirationDate` is `null`. The `accepted*` lists are distinct and sorted. `PreferencesConsent` has nothing new. Not exposed: `rejectedAll` and `consentedAll` on `CCPAConsent` (derive them from `status`) and `systemId` on consentables (Didomi has no source for it).

**Compatibility.** Adding these fields does not break clients: they are new properties with default values, and the constructors of the `*Internal` classes got the new parameters last, with defaults. Code that implements the consent interfaces itself keeps working, in Kotlin and in Java: the SDK is built with `-Xjvm-default=all-compatibility`, so the new members are real JVM default methods (Java implementors do not have to implement them, and Kotlin implementors compiled against an older SDK version do not throw `AbstractMethodError`), and `DefaultImpls` is kept for Kotlin clients on older compilers.

### TCF keys with a local configuration (testing note)

Didomi enables the TCF only when the Didomi SDK is a debug build or the notice configuration was downloaded from Didomi. With `DidomiConfig.localConfigurationPath` or `remoteConfigurationUrl` on a release Didomi SDK, Didomi stores `IABTCF_gdprApplies = 0` and no `IABTCF_TCString`, `IABTCF_PurposeConsents`, `IABTCF_VendorConsents` or the other consent keys (only `IABTCF_CmpSdkID` is written). Adding an IAB block to a local config does not change this. Production apps use the Didomi-hosted configuration and are not affected.

## 7. Existing users

Didomi can migrate consent stored by the Sourcepoint SDK (`sp.state`) into its own state on first launch, so migrated users may keep their choices. This is not guaranteed: it depends on the Didomi build in use, and consent that is not valid or has expired is not migrated. Those users are asked again: Didomi collects their consent anew and the notice is shown as for a new user. A valid stored consent is carried over without showing a notice (GDPR and US state laws). Migration of legacy `ccpa` consent must not be relied on (see [Legacy CCPA is not supported](#legacy-ccpa-is-not-supported)).

The migration of consent stored by pre-7.x versions (`migrateLegacyToNewState`) has been **removed**: it needed the `accountId` and `propertyId` that are no longer part of the configuration.
