[![Test](https://github.com/SourcePointUSA/android-cmp-app/actions/workflows/test.yml/badge.svg)](https://github.com/SourcePointUSA/android-cmp-app/actions/workflows/test.yml)
[![Maven Central](https://img.shields.io/maven-central/v/com.sourcepoint.cmplibrary/cmplibrary)](https://search.maven.org/search?q=g:com.sourcepoint.cmplibrary)

# Sourcepoint Android CMP SDK

The Sourcepoint Android CMP SDK is a consent management library for Android apps. It is powered by the [Didomi SDK](https://developers.didomi.io/cmp/mobile-sdk/android): Didomi collects, presents and stores the user's consent, and this SDK keeps the Sourcepoint public API (`SpConsentLib`, `SpClient`, `SPConsents`) on top of it. Consent is also written to the standard IAB keys (`IABTCF_*`, `IABGPP_*`, `IABUSPrivacy_String`) in the default `SharedPreferences`, where other SDKs read it.

Coming from a previous version of this SDK? Read [MIGRATION.md](MIGRATION.md) first: it lists what you have to change and the status of every public method.

# Table of Contents

- [Installation and requirements](#installation-and-requirements)
- [Quick start](#quick-start)
- [How the consent flow works](#how-the-consent-flow-works)
  - [Sequence](#sequence)
  - [SpClient callbacks](#spclient-callbacks)
  - [Threading](#threading)
  - [Lifecycle, rotation and the Back button](#lifecycle-rotation-and-the-back-button)
- [Configuration](#configuration)
- [Getting the user's consent](#getting-the-users-consent)
- [Showing the privacy manager](#showing-the-privacy-manager)
- [Other features](#other-features)
  - [Reject all](#reject-all)
  - [Custom consent](#custom-consent)
  - [Authenticated consent (authId)](#authenticated-consent-authid)
  - [Clearing local data](#clearing-local-data)
  - [Language](#language)
  - [Timeouts](#timeouts)
  - [Dismissing the message](#dismissing-the-message)
  - [Accessibility](#accessibility)
  - [Sharing consent with a WebView](#sharing-consent-with-a-webview)
- [Android TV](#android-tv)
- [Error handling](#error-handling)
- [Public API status](#public-api-status)
- [Supported regulations and known limitations](#supported-regulations-and-known-limitations)
- [Java](#java)
- [ProGuard](#proguard)
- [License](#license)

# Installation and requirements

Add the SDK to your module's `build.gradle`. It brings in `io.didomi.sdk:android` as a regular dependency: do not add or pin Didomi yourself.

```groovy
dependencies {
    implementation 'com.sourcepoint.cmplibrary:cmplibrary:7.15.14'
}
```

Gradle Kotlin DSL: `implementation("com.sourcepoint.cmplibrary:cmplibrary:7.15.14")`.

Requirements:

- `minSdk` 21. The SDK itself is built with compile SDK 35, Java 11 and Kotlin 2.1.
- The Activity you give to the SDK must be a `FragmentActivity`, for example `AppCompatActivity`. Didomi's UI needs it. With a plain `Activity` no consent UI is shown and `SpClient.onError` is called.
- A Didomi API key, and optionally the id of the Didomi notice to use.
- Didomi adds the `INTERNET` and `ACCESS_NETWORK_STATE` permissions to your manifest and brings AndroidX, Material and Compose dependencies that may conflict with your versions. See [MIGRATION.md](MIGRATION.md#1-update-the-dependency).

# Quick start

Create the library in your Activity, add the views it hands you to the screen and call `loadMessage()` in `onResume()`. Didomi decides whether a notice is needed: if the user already gave consent, no UI is shown and `onConsentReady` and `onSpFinished` are called right away.

Kotlin:

```kotlin
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import com.sourcepoint.cmplibrary.SpClient
import com.sourcepoint.cmplibrary.SpConsentLib
import com.sourcepoint.cmplibrary.creation.config
import com.sourcepoint.cmplibrary.creation.delegate.spConsentLibLazy
import com.sourcepoint.cmplibrary.model.ConsentAction
import com.sourcepoint.cmplibrary.model.exposed.SPConsents

class MainActivity : AppCompatActivity() {

    private val spConsentLib: SpConsentLib by spConsentLibLazy {
        activity = this@MainActivity
        spClient = object : SpClient {
            override fun onUIReady(view: View) = spConsentLib.showView(view)
            override fun onUIFinished(view: View) = spConsentLib.removeView(view)
            override fun onAction(view: View, consentAction: ConsentAction) = consentAction
            override fun onConsentReady(consent: SPConsents) { /* consent changed */ }
            override fun onSpFinished(sPConsents: SPConsents) { /* flow finished */ }
            override fun onError(error: Throwable) { error.printStackTrace() }
        }
        config {
            addDidomiConfig(apiKey = "<didomi-api-key>", noticeId = "<didomi-notice-id>") // noticeId is optional
        }
    }

    override fun onResume() {
        super.onResume()
        spConsentLib.loadMessage()
    }
}
```

Without the delegate: `makeConsentLib(spConfig, activity, spClient)` (`com.sourcepoint.cmplibrary.creation.makeConsentLib`) with `val spConfig = config { addDidomiConfig(apiKey = "<didomi-api-key>") }`.

The same flow in Java is in [Java](#java).

# How the consent flow works

1. Your Activity creates the library (`spConsentLibLazy { }` or `makeConsentLib(...)`). Nothing is loaded yet.
2. `loadMessage()` (usually in `onResume()`) makes the SDK initialize Didomi, once per process, and ask whether the user must be asked.
3. If consent is needed, Didomi creates its consent UI and the SDK calls `onUIReady(view)`. You add the view to your screen with `showView(view)`.
4. The user clicks in the UI: `onAction` is called for each click.
5. Didomi saves the choice: `onConsentReady(consent)` is called with the new consent.
6. The UI is done: `onUIFinished(view)` is called and you remove the view with `removeView(view)`. Then `onSpFinished(consent)` closes the flow.
7. If no consent was needed, steps 3 to 6 are skipped: `onConsentReady` and then `onSpFinished` are called right away.
8. If anything fails (timeout, offline, host Activity not a `FragmentActivity`), `onError(error)` is called.

## Sequence

```mermaid
sequenceDiagram
    participant App as Your Activity
    participant SDK as SpConsentLib
    participant D as Didomi
    App->>SDK: loadMessage()
    SDK->>D: initialize (once), check consent
    alt consent needed
        D-->>SDK: consent UI ready
        SDK-->>App: onUIReady(view)
        App->>SDK: showView(view)
        D-->>SDK: user clicks
        SDK-->>App: onAction(view, action)
        D-->>SDK: choice saved
        SDK-->>App: onConsentReady(consent)
        D-->>SDK: UI finished
        SDK-->>App: onUIFinished(view)
        App->>SDK: removeView(view)
        SDK-->>App: onSpFinished(consent)
    else consent already given
        SDK-->>App: onConsentReady(consent)
        SDK-->>App: onSpFinished(consent)
    end
    Note over SDK,App: any failure: onError(error)
```

## SpClient callbacks

| Callback | When |
|---|---|
| `onUIReady(view)` | Didomi created its consent UI. Add it with `showView(view)`. The page may still be loading. |
| `onAction(view, consentAction)` | The user clicked in the UI. `consentAction.actionType` is `ACCEPT_ALL`, `REJECT_ALL`, `SAVE_AND_EXIT` or `SHOW_OPTIONS` (approximate), and `MSG_CANCEL` / `PM_DISMISS` on Back. Informational: the action you return is ignored. Not called for `rejectAll()` and custom consent. |
| `onConsentReady(consent)` | The user's consent changed, or no UI was needed. Not called for custom consent, which reports through its own `success` callback. |
| `onUIFinished(view)` | The UI is done. Remove the view with `removeView(view)` and do not use it for anything else. |
| `onSpFinished(consents)` | The flow finished. After a user choice it waits (at most 2 seconds) until Didomi saved it, so the consent and the IAB strings are the saved ones. |
| `onError(error)` | The SDK or Didomi failed. See [Error handling](#error-handling). |
| `onNoIntentActivitiesFound(url)` | Optional. A link in the notice could not be opened because no app handles it; the SDK drops the navigation instead of crashing. Android 8.0 (API 26) or newer, never called below or on a TV. Has a default empty implementation. |
| `onMessageInactivityTimeout()` | Optional. Opt-in, see [Timeouts](#timeouts). Never called on a TV. Has a default empty implementation. |

`onNoIntentActivitiesFound` and `onMessageInactivityTimeout` have default empty implementations, in Kotlin and in Java: implement them only if you need them. The order of `onAction` against `onConsentReady` is not guaranteed. Edge cases of each callback are in [MIGRATION.md](MIGRATION.md#spclient).

## Threading

Every `SpClient` callback (on a TV, `onConsentReady`, `onSpFinished` and `onError`), and the `success` callback of custom consent, runs on the main thread. You can touch views from them.

## Lifecycle, rotation and the Back button

- Create the library in the Activity (not in a Fragment) and call `loadMessage()` in `onResume()`. Calling it again while a consent UI is displayed does nothing.
- Declare `android:configChanges="orientation|screenSize"` for the Activity so that rotation does not recreate it while a consent UI is displayed. Without it the Activity is recreated: the old library is released, the UI it displayed is dismissed without `onUIFinished` or `onSpFinished`, and the `loadMessage()` of the new library shows it again.
- `dispose()` is optional: the SDK releases the library when its Activity is destroyed. It stops the callbacks of that library and dismisses the UI it displays. It is terminal: every later call on a disposed library calls `SpClient.onError`.
- Didomi is a process-wide singleton and so is the integration behind your libraries. Callbacks go to the library that acted last (created, or called any method). An older library takes over again by calling a method, typically `loadMessage()` in `onResume()`.
- If Didomi's initialization fails (for example offline), the error is reported once, and the next `loadMessage()` or `loadPrivacyManager()` initializes again.
- Back button: with `dismissMessageOnBackPress = true` (default) Back dismisses the consent UI without a choice (`onAction` with `MSG_CANCEL` or `PM_DISMISS`, then `onUIFinished` and `onSpFinished`). With `false` Back is swallowed and the UI stays. On a `ComponentActivity` (any `AppCompatActivity`) the SDK uses the Activity's `OnBackPressedDispatcher` while the UI is displayed, which supports predictive back. The callback is added last, so it takes Back before callbacks your Activity registered earlier.

Details: [Rotation and lifecycle](MIGRATION.md#rotation-and-lifecycle) and [Back press](MIGRATION.md#back-press) in MIGRATION.md.

# Configuration

`SpConfig` is built with `config { ... }` (Kotlin) or `SpConfigDataBuilder` (Java). `addDidomiConfig` is required: without it `build()` throws an `IllegalArgumentException`.

| `SpConfigDataBuilder` | Default | Notes |
|---|---|---|
| `addDidomiConfig(DidomiConfig)` or `addDidomiConfig(apiKey, noticeId, languageCode, messageInactivityTimeoutMillis, tvNoticeId, androidTvEnabled, sdkPath)` | none, required | Everything the SDK needs comes from here. |
| `messLanguage` / `addMessageLanguage(...)` | `MessageLanguage.BROWSER_DEFAULT` | See [Language](#language). |
| `messageTimeout` / `addMessageTimeout(...)` | 5000 ms | See [Timeouts](#timeouts). |
| `dismissMessageOnBackPress` / `dismissMessageOnBackPress(...)` | `true` | Back dismisses the consent UI only when this and the `spConsentLibLazy { }` / `makeConsentLib(...)` option below are both `true`: `false` from either one keeps the UI on screen. Stored in `SpConfig.dismissMessageOnBackPress`. |

`DidomiConfig`:

| Parameter | Required | Notes |
|---|---|---|
| `apiKey` | yes | Must not be blank. |
| `noticeId` | no | The Didomi notice to use. `null` lets Didomi pick the one targeted at the app. |
| `languageCode` | no | For example `"fr"`. Takes precedence over `messLanguage`. |
| `messageInactivityTimeoutMillis` | no | `0` (default) turns `onMessageInactivityTimeout` off. Not used on a TV. |
| `tvNoticeId` | no | The Didomi notice to use on an Android TV. It must be a TV notice. See [Android TV](#android-tv). |
| `androidTvEnabled` | no | Default `true`. Didomi refuses to initialize on a TV when it is `false`. |
| `sdkPath` | no | Base URL Didomi loads its static files and remote configuration from. Development and testing only. |
| `localConfigurationPath`, `remoteConfigurationUrl`, `disableDidomiRemoteConfig` | no | Development and testing only. Use the Didomi-hosted configuration in production. |

Invalid values throw an `IllegalArgumentException` when the object is created, or on the first access of a `spConsentLibLazy` value.

`spConsentLibLazy { }` (`SpCmpBuilder`) and `makeConsentLib(...)` take:

| Option | Default | Notes |
|---|---|---|
| `activity` | required | A `FragmentActivity`. |
| `spClient` | required | Your `SpClient`. |
| `spConfig` or `config { }` | required | |
| `dismissMessageOnBackPress` | `true` | See [the Back button](#lifecycle-rotation-and-the-back-button). Combined with the `SpConfig` option of the same name: Back dismisses only when both are `true`. |
| `hideAppsViewsFromAccessibilityWhileMessageIsDisplayed` | `false` | See [Accessibility](#accessibility). |
| `connectionManager` | checks the device network | Used to report offline failures as `NoInternetConnectionException`. |
| `authId` (`SpCmpBuilder` property) | `null` | Has no effect. Pass `authId` to `loadMessage` instead. |

`SpConfig(didomiConfig, messageTimeout, messageLanguage)` can also be created directly; its `messageTimeout` default is 10000 ms.

# Getting the user's consent

`onConsentReady` and `onSpFinished` deliver an `SPConsents`. Only the campaign of the regulation that applies to the user is filled, the others are `null`:

| Field | Filled for |
|---|---|
| `gdpr` | GDPR (TCF) |
| `usNat` | US state laws (`cpra`, `vcdpa`, ...) |
| `globalcmp` | Custom regulations |

`ccpa` and `preferences` are not filled by regular flows. Each campaign has a `consent` with the details (`grants`, `acceptedCategories`, `euconsent`, `consentStatus`, GPP strings for `usNat`, ...). Vendors and purposes are reported by their Sourcepoint id. The field-by-field description is in [MIGRATION.md](MIGRATION.md#6-supported-regulations-and-limits).

You can read the current consent at any time, without waiting for a callback:

```kotlin
import com.sourcepoint.cmplibrary.model.exposed.SPConsents
import com.sourcepoint.cmplibrary.util.userConsents

val consents: SPConsents = userConsents() // every campaign is null until Didomi is ready
val gdpr = consents.gdpr?.consent
val vendorGranted = gdpr?.grants?.get("<vendorId>")?.granted
val purposeGranted = gdpr?.grants?.get("<vendorId>")?.purposeGrants?.get("<purposeId>")
val tcString = gdpr?.euconsent
```

In Java: `SpUtils.userConsents()`.

There is no `shouldCollectConsent` or `getUserConsents()` on `SpConsentLib`. To know whether the user must be asked, rely on the flow: `onUIReady` is only called when a notice is needed.

## IAB keys

Other SDKs and WebViews read the consent from the standard keys in the default `SharedPreferences`:

- [GDPR Transparency and Consent Framework](https://github.com/InteractiveAdvertisingBureau/GDPR-Transparency-and-Consent-Framework/blob/master/Mobile%20In-App%20Consent%20APIs%20v1.0%20Final.md#cmp-internal-structure-defined-api-) (`IABTCF_*`)
- [Global Privacy Platform](https://github.com/InteractiveAdvertisingBureau/Global-Privacy-Platform/blob/main/Core/CMP%20API%20Specification.md#in-app-key-names) (`IABGPP_*`)
- [US Privacy](https://github.com/InteractiveAdvertisingBureau/USPrivacy/blob/master/CCPA/USP%20API.md#in-app-support) (`IABUSPrivacy_String`)

Testing note: with a local Didomi configuration (`localConfigurationPath` or `remoteConfigurationUrl`) on a release Didomi SDK no `IABTCF_*` consent keys are written. Production apps use the Didomi-hosted configuration and are not affected. See [MIGRATION.md](MIGRATION.md#tcf-keys-with-a-local-configuration-testing-note).

# Showing the privacy manager

Let users review their choices again, for example from a settings screen. Didomi calls this screen the preferences.

```kotlin
settingsButton.setOnClickListener { spConsentLib.loadPrivacyManager() }
```

- `loadPrivacyManager()` opens Didomi's preferences. Which preferences are shown is up to the Didomi notice configuration.
- Didomi hands the preferences over in their own view, like the notice: `onUIReady(view)` (add the view), `onAction`, `onConsentReady` when the choice changes, `onUIFinished(view)` (remove the view) and `onSpFinished`. When a notice is displayed, the preferences open inside its view and no new `onUIReady` comes.
- A `loadMessage` and a `loadPrivacyManager` that replace each other before Didomi shows anything are not both honoured: the newer wins and `onError` is called for the lost one.
- The overloads with `pmId`, `pmTab`, `useGroupPmIfAvailable` and `messageType` are deprecated, to be removed in 8.0.0. They open the same preferences and ignore those arguments. Replace them with `loadPrivacyManager()`.

# Other features

## Reject all

```kotlin
spConsentLib.rejectAll()
```

Rejects every purpose and vendor. `onConsentReady` is called with the new consent, or right away if everything was already rejected. A displayed consent UI is not dismissed: call `dismissMessage()` if you want that. If Didomi is not ready yet, `onError` is called and the request is not queued. `onAction` is not called.

## Custom consent

`customConsentGDPR` and `deleteCustomConsentTo` grant or revoke consent for specific vendors and purposes on top of the current consent.

```kotlin
spConsentLib.customConsentGDPR(
    vendors = listOf("<vendorId>"),
    categories = listOf("<purposeId>"),
    legIntCategories = emptyList(),
    success = { consents: SPConsents? -> /* the saved consent */ }
)
spConsentLib.deleteCustomConsentTo(
    vendors = listOf("<vendorId>"),
    categories = listOf("<purposeId>"),
    legIntCategories = emptyList(),
    success = { consents: SPConsents? -> /* the saved consent */ }
)
```

- Ids are matched against the Sourcepoint id of Didomi's required vendors and purposes first, then against their Didomi id. A Sourcepoint id wins when both match different entities.
- Unknown ids are skipped: the known ones are applied, `success` is called, and all unknown ids are reported together in one `onError` call. When none matches, nothing changes, `success` is not called and `onError` is called.
- `success` is called once, on the main thread, with the consent after it was saved. `onConsentReady` is not called for these changes.
- Didomi picks the legal basis: `categories` and `legIntCategories` are not told apart, and essential purposes are left as they are.
- The overloads taking `Array<String>` and a `CustomConsentClient` are for Java and Unity: the client receives the consent as a JSON string in `transferCustomConsentToUnity`.

## Authenticated consent (authId)

Pass an `authId` to `loadMessage` to share one consent profile between the devices of a user:

```kotlin
spConsentLib.loadMessage(authId = "<user id>")
```

Sync must be enabled in the Didomi console. The load waits for the sync (bounded by `messageTimeout`) before deciding whether a notice is needed, so consent given on another device means no notice. The same `authId` is synced only once. A `null` or empty `authId` does not log the user out: use `clearLocalData()` for that. Details: [authId](MIGRATION.md#authid).

`loadMessage` also takes `pubData` (a `JSONObject`), which is only copied into the `ConsentAction`s reported while the UI is displayed; it is not sent to any server.

## Clearing local data

```kotlin
import com.sourcepoint.cmplibrary.util.clearAllData

spConsentLib.clearLocalData() // Didomi consent and user data; the next loadMessage() shows the notice again
clearAllData()                // same, plus Sourcepoint's former local state and the IABTCF_*, IABGPP_*, IABUSPrivacy_String keys
```

`clearLocalData()` calls no callback. A displayed UI is dismissed first (`onUIFinished` is called, `onSpFinished` is not). It is safe before Didomi is ready: the reset is applied during initialization. `clearAllData()` works from any thread. In Java: `SpUtils.clearAllData()`. The overloads taking a `Context` are deprecated.

`spConsentLib.cleanUserDataOnError = true` calls `clearLocalData()` before `onError` for errors reported by the SDK or Didomi, except network-related ones (initialization, timeout, offline), which never wipe consent, and errors of `rejectAll()` and custom consent.

## Language

The language of the consent UI is resolved once: `DidomiConfig.languageCode` if set, else `messLanguage` mapped to a Didomi language code, else the device language (`MessageLanguage.BROWSER_DEFAULT`, the default; it used to be `ENGLISH`).

```kotlin
config {
    messLanguage = MessageLanguage.FRENCH                          // or
    addDidomiConfig(apiKey = "<didomi-api-key>", languageCode = "fr") // wins over messLanguage
}
```

Didomi applies a language only if it is enabled in the notice; otherwise it keeps its own choice without an error. The language is fixed by the config: it cannot be changed at runtime.

## Timeouts

- `messageTimeout` (default 5000 ms from the builder) covers Didomi's initialization and the creation of its notice. When it is exceeded, `onError` is called. A UI that shows up afterwards is still delivered through `onUIReady`.
- `DidomiConfig.messageInactivityTimeoutMillis` (default `0`, off) turns on `SpClient.onMessageInactivityTimeout()`: the countdown starts when the view is delivered to `onUIReady`, restarts on every touch, key, scroll and `onAction`, and the callback is called once per displayed UI. The SDK does not dismiss the UI: do it from the callback, for example with `dismissMessage()`. Setting your own touch or generic motion listener on the view replaces the SDK's.

```kotlin
config { addDidomiConfig(apiKey = "<didomi-api-key>", messageInactivityTimeoutMillis = 30_000L) }
```

## Dismissing the message

`spConsentLib.dismissMessage()` hides Didomi's notice and preferences without a choice.

## Accessibility

`hideAppsViewsFromAccessibilityWhileMessageIsDisplayed = true` (on `spConsentLibLazy { }` or `makeConsentLib(...)`) hides the children of your content view from screen readers while the consent UI added with `showView` is displayed, and restores them in `removeView`.

## Sharing consent with a WebView

`WebView.preloadConsent()` (`com.sourcepoint.cmplibrary.util.extensions.preloadConsent`; `WebViewExtKt.preloadConsent(webView)` in Java) shares the consent of the app with a web page, so the page does not ask the user again. The page has to run the **Didomi Web SDK** (a web property migrated to Didomi); a page that still runs the Sourcepoint Web SDK does not get the consent. The `_sp_pass_consent=true` query parameter you add to the URL can stay: the Didomi Web SDK ignores it. `preloadConsent(SPConsents)` still compiles but is **deprecated**: the consent is read from Didomi, so the argument is not used. Replace `preloadConsent(sPConsents)` with `preloadConsent()`.

```kotlin
webView.settings.javaScriptEnabled = true
webView.settings.domStorageEnabled = true // some setups need it, for example a custom domain
webView.loadUrl("https://www.example.com/login?_sp_pass_consent=true")
// ...
override fun onSpFinished(sPConsents: SPConsents) {
    yourWebView.preloadConsent()
}
```

- The consent that is shared is the one Didomi holds in the app. Nothing is shared while the app has no valid consent, so the page asks the user.
- The page that is loaded gets the consent, and so does every page this WebView loads later from the same origin, before the scripts of the page run, so the notice is not decided without it. For pages of other origins, or when no page is loaded yet, use `preloadConsent(allowedOrigins = setOf("https://www.example.com", "https://account.example.com"))`. Origins are scheme and host with an optional port, no path. The consent is never handed to origins you did not list.
- Call it again when the consent of the app changes, and for every `WebView` you create. It can be called from any thread.
- The vendors and purposes of the web property should be the same as, or a subset of, those of the app. When the web property has vendors the app does not have, its notice is shown to collect them.
- Requires `androidx.webkit` (added by the SDK) and a WebView that supports document start scripts (a current Android System WebView). On other WebViews only the page that is loaded when you call it gets the consent.
- Chrome Custom Tabs and the other direction (WebView to native) are not supported.

# Android TV

The SDK runs on Android TV devices (UI mode television). The flow is different because Didomi's TV notice and preferences are native screens that Didomi starts in their own activities, and they do not support the manual UI mode: no view is handed to you.

- Create a TV notice in the Didomi console (Connected TV has to be enabled for your organization) and pass its id as `DidomiConfig.tvNoticeId`, or leave it `null` to let Didomi target the app. `noticeId` is not used on a TV. On a TV Didomi only uses its remote configuration: `localConfigurationPath`, `remoteConfigurationUrl` and `disableDidomiRemoteConfig` are ignored.
- `loadMessage()` and `loadPrivacyManager()` work as on a phone, Didomi presents the screen itself.
- `onUIReady`, `onUIFinished` and `onAction` are not called (they need a view); do not rely on them to track the flow on a TV. `onConsentReady` is called when the user chooses. `onSpFinished` is called when the screen closes, or right away with `onConsentReady` when no notice is needed. `onError` works as before.
- `onNoIntentActivitiesFound` and `onMessageInactivityTimeout` are never called on a TV.
- Back is handled by Didomi's screens; `dismissMessageOnBackPress` has no effect.
- The TV notice is a separate activity, so your Activity pauses and resumes around it. Calling `loadMessage()` from `onResume()` is safe: one choice gives one `onConsentReady` and one `onSpFinished`.

```kotlin
config {
    addDidomiConfig(apiKey = "<didomi-api-key>", noticeId = "<phone-notice-id>", tvNoticeId = "<tv-notice-id>")
}
```

`sdkPath` is for development only (for example to serve a TV notice from a local server). Details: [Android TV](MIGRATION.md#android-tv) in MIGRATION.md. The TV flow has not been run on a TV notice published in the Didomi console yet (open item in the maintainers' notes).

# Error handling

Failures of the flow arrive in `SpClient.onError(error: Throwable)`. Only invalid configuration throws (`IllegalArgumentException`, see [Configuration](#configuration)).

| Error | When |
|---|---|
| `RenderingAppException` | Didomi failed to initialize or to show the UI, the message timeout was exceeded, the Activity is not a `FragmentActivity`, a request was replaced by a newer one, a custom consent id is unknown, the library was disposed. Read `description`. |
| `NoInternetConnectionException` | Same failures as above, when `connectionManager.isConnected` is `false`. Didomi's message is its `cause`. |

Both extend `ConsentLibExceptionK` (`com.sourcepoint.cmplibrary.exception`). The connection is not checked before the load: Didomi always gets to try first, because it may have cached consent. Initialization is retried by the next `loadMessage()`.

# Public API status

"No effect" members are kept so existing code builds; the full per-method behaviour is in [MIGRATION.md](MIGRATION.md#4-method-by-method).

| Member | Status |
|---|---|
| `loadMessage()`, `loadMessage(authId)`, `loadMessage(pubData)`, `loadMessage(authId, pubData, cmpViewId)` | Works. `cmpViewId` is ignored. |
| `loadMessage(cmpViewId)` | Works; `cmpViewId` is ignored. |
| `loadPrivacyManager()` | Works. |
| `loadPrivacyManager(pmId, ...)` (6 overloads) | Deprecated, arguments ignored. |
| `rejectAll()`, `customConsentGDPR(...)`, `deleteCustomConsentTo(...)`, `clearLocalData()`, `dismissMessage()`, `showView`, `removeView`, `dispose()` | Works. |
| `dismissMessageOnBackPress` (`SpCmpBuilder`, `makeConsentLib`, `config { }`), `hideAppsViewsFromAccessibilityWhileMessageIsDisplayed` | Works. |
| `cleanUserDataOnError` | Works. |
| `handleOnBackPress(...)` (2 overloads) | Deprecated, no effect. |
| `SpClient.onUIReady`, `onUIFinished`, `onConsentReady`, `onSpFinished`, `onError` | Works. |
| `SpClient.onAction` | Works, approximate; the returned action is ignored. |
| `SpClient.onNoIntentActivitiesFound` | Works on API 26+. Optional (default empty implementation). |
| `SpClient.onMessageInactivityTimeout` | Works, opt-in. |
| `UnitySpClient` | Kept for Unity bindings; the SDK does not call its extra `String` callbacks. |
| `SpCmpBuilder.authId` | No effect (see [Configuration](#configuration)). |
| `userConsents()`, `clearAllData()` (`SpUtils` in Java), `WebView.preloadConsent()`, `setAuthId(authId, webView)` | `userConsents` and `clearAllData` work. `preloadConsent` shares the consent with a page that runs the Didomi Web SDK (see [Sharing consent with a WebView](#sharing-consent-with-a-webview)). `setAuthId` only sets a cookie in a WebView you own. |
| `userConsents(context)`, `clearAllData(context)` | Deprecated. |

# Supported regulations and known limitations

The Didomi notice decides which regulation applies; there is no campaign configuration in the app.

- GDPR (TCF) is reported in `SPConsents.gdpr`.
- US state laws (`cpra`, `vcdpa`, ...) are reported in `SPConsents.usNat`.
- Custom regulations are reported in `SPConsents.globalcmp`.

Known limitations:

- The legacy `ccpa` regulation is not supported. Use `cpra` or another US state law. See [MIGRATION.md](MIGRATION.md#legacy-ccpa-is-not-supported).
- Native messages are not supported: Didomi renders its own notice. Android TV is supported with Didomi's own TV screens and a different callback set, see [Android TV](#android-tv).
- `googleConsentMode` and `webConsentPayload` are `null`.
- Consent given with the previous SDK is migrated by Didomi on a best-effort basis. See [MIGRATION.md](MIGRATION.md#7-existing-users).

The full list is in [MIGRATION.md](MIGRATION.md).

# Java

The Kotlin quick start in Java. `FactoryKt.makeConsentLib(spConfig, activity, spClient)` creates the library; `onMessageInactivityTimeout` has a default implementation, so you do not have to implement it.

```java
import android.os.Bundle;
import android.view.View;
import androidx.appcompat.app.AppCompatActivity;
import com.sourcepoint.cmplibrary.SpClient;
import com.sourcepoint.cmplibrary.SpConsentLib;
import com.sourcepoint.cmplibrary.creation.FactoryKt;
import com.sourcepoint.cmplibrary.creation.SpConfigDataBuilder;
import com.sourcepoint.cmplibrary.integrations.didomi.DidomiConfig;
import com.sourcepoint.cmplibrary.model.ConsentAction;
import com.sourcepoint.cmplibrary.model.exposed.SPConsents;
import com.sourcepoint.cmplibrary.model.exposed.SpConfig;
import org.jetbrains.annotations.NotNull;

public class MainActivity extends AppCompatActivity {

    private final SpConfig spConfig = new SpConfigDataBuilder()
            .addDidomiConfig(new DidomiConfig("<didomi-api-key>", "<didomi-notice-id>"))
            .build();

    private SpConsentLib spConsentLib;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        spConsentLib = FactoryKt.makeConsentLib(spConfig, this, new LocalClient());
    }

    @Override
    protected void onResume() {
        super.onResume();
        spConsentLib.loadMessage();
    }

    class LocalClient implements SpClient {
        @Override public void onUIReady(@NotNull View view) { spConsentLib.showView(view); }
        @Override public void onUIFinished(@NotNull View view) { spConsentLib.removeView(view); }
        @NotNull @Override public ConsentAction onAction(@NotNull View view, @NotNull ConsentAction consentAction) { return consentAction; }
        @Override public void onConsentReady(@NotNull SPConsents consent) { }
        @Override public void onSpFinished(@NotNull SPConsents sPConsents) { }
        @Override public void onError(@NotNull Throwable error) { error.printStackTrace(); }
    }
}
```

Other calls from Java:

```java
import com.sourcepoint.cmplibrary.consent.CustomConsentClient;
import com.sourcepoint.cmplibrary.util.SpUtils;

SPConsents consents = SpUtils.userConsents();
SpUtils.clearAllData();

spConsentLib.loadPrivacyManager();
spConsentLib.loadMessage("<user id>");          // authId
spConsentLib.loadMessage(null, null, null);     // authId, pubData, cmpViewId
spConsentLib.rejectAll();

CustomConsentClient customConsentClient = json -> { /* the saved consent as JSON */ };
spConsentLib.customConsentGDPR(
        new String[]{"<vendorId>"}, new String[]{"<purposeId>"}, new String[]{}, customConsentClient);
```

`makeConsentLib` with all options (`dismissMessageOnBackPress`, `hideAppsViewsFromAccessibilityWhileMessageIsDisplayed`, `connectionManager`) has no Java overloads: pass every argument. `SpConfig` and `DidomiConfig` have `@JvmOverloads` constructors.

# ProGuard

The SDK ships its own consumer ProGuard rules in the AAR. You do not have to add anything.

# License

Released under the [Apache License, Version 2.0](http://www.apache.org/licenses/LICENSE-2.0.txt).
