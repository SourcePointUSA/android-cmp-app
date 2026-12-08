[![Test](https://github.com/SourcePointUSA/android-cmp-app/actions/workflows/test.yml/badge.svg)](https://github.com/SourcePointUSA/android-cmp-app/actions/workflows/test.yml)
[![Maven Central](https://img.shields.io/maven-central/v/com.sourcepoint.cmplibrary/cmplibrary)](https://search.maven.org/search?q=g:com.sourcepoint.cmplibrary)

# Sourcepoint Android CMP SDK

The Sourcepoint Android CMP SDK is a consent management library for Android apps. It is powered by the [Didomi SDK](https://developers.didomi.io/cmp/mobile-sdk/android): Didomi collects, presents and stores the user's consent, and this SDK keeps the Sourcepoint public API (`SpConsentLib`, `SpClient`, `SPConsents`) on top of it. Consent is also written to the standard IAB keys (`IABTCF_*`, `IABGPP_*`, `IABUSPrivacy_String`) in the default `SharedPreferences`, where other SDKs read it.

Coming from a previous version of this SDK? Read [MIGRATION.md](MIGRATION.md) first.

# Table of Contents

- [Installation](#installation)
- [Requirements](#requirements)
- [Quick start](#quick-start)
- [SpClient callbacks](#spclient-callbacks)
- [Reading consent](#reading-consent)
- [Showing the preferences](#showing-the-preferences)
- [Rejecting all and custom consent](#rejecting-all-and-custom-consent)
- [Authenticated consent](#authenticated-consent)
- [Clearing local data](#clearing-local-data)
- [Supported regulations and known limitations](#supported-regulations-and-known-limitations)
- [ProGuard](#proguard)
- [License](#license)

# Installation

Add the SDK to your module's `build.gradle`. It brings in `io.didomi.sdk:android` as a regular dependency: do not add or pin Didomi yourself.

```groovy
dependencies {
    implementation 'com.sourcepoint.cmplibrary:cmplibrary:7.15.14'
}
```

# Requirements

- `minSdk` 21.
- The Activity you pass to the SDK must be a `FragmentActivity`, for example `AppCompatActivity`. Didomi's UI needs it. With a plain `Activity` no consent UI is shown and `SpClient.onError` is called.
- A Didomi API key, and optionally the id of the Didomi notice to use.

# Quick start

Create the library in your Activity, show the views it hands you and call `loadMessage()` in `onResume()`. Didomi decides whether a notice is needed: if the user already gave consent, no UI is shown and `onConsentReady` and `onSpFinished` are called right away.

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
            override fun onNoIntentActivitiesFound(url: String) {}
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

Java:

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
        @Override public void onNoIntentActivitiesFound(@NotNull String url) { }
    }
}
```

`SpConfig` is built with `config { ... }` (Kotlin) or `SpConfigDataBuilder` (Java). `addDidomiConfig` is required; without it `build()` throws an `IllegalArgumentException`. Optional settings:

| Setting | Default | Notes |
|---|---|---|
| `messLanguage` / `addMessageLanguage(...)` | `MessageLanguage.BROWSER_DEFAULT` | Device language. `DidomiConfig.languageCode` takes precedence. |
| `messageTimeout` / `addMessageTimeout(...)` | 5000 ms | Covers Didomi's initialization and the creation of its notice. |
| `dismissMessageOnBackPress` | `true` | Set on the `spConsentLibLazy { }` block, or as an argument of `makeConsentLib(...)`. |
| `connectionManager` | Device network check | Used to report offline errors as `NoInternetConnectionException`. |

`DidomiConfig` takes `apiKey` (required, not blank), `noticeId` and `languageCode`. Its `localConfigurationPath`, `remoteConfigurationUrl` and `disableDidomiRemoteConfig` parameters are for development and testing only.

Create the library in the Activity (not a Fragment) and declare `android:configChanges="orientation|screenSize"` for it, so that rotation does not recreate the Activity while a notice is displayed. The SDK releases Didomi's listeners when the Activity is destroyed; `dispose()` is optional.

# SpClient callbacks

All callbacks run on the main thread.

| Callback | When |
|---|---|
| `onUIReady(view)` | Didomi created its consent UI. Add it to your view hierarchy with `showView(view)`. The page may still be loading. |
| `onUIFinished(view)` | The UI is done. Remove it with `removeView(view)`. |
| `onAction(view, consentAction)` | The user clicked in the UI (`ACCEPT_ALL`, `REJECT_ALL`, `SAVE_AND_EXIT`, `SHOW_OPTIONS`, and `MSG_CANCEL` / `PM_DISMISS` on Back). Informational: the returned action is ignored. |
| `onConsentReady(consent)` | The user's consent changed, or no UI was needed. |
| `onSpFinished(consents)` | The flow finished. |
| `onError(error)` | Didomi or the SDK failed: timeout, offline, host Activity not a `FragmentActivity`. |
| `onNoIntentActivitiesFound(url)`, `onMessageInactivityTimeout()` | Kept for compatibility, never called. |

Details and edge cases of each callback are in [MIGRATION.md](MIGRATION.md#4-method-by-method).

# Reading consent

`onConsentReady` and `onSpFinished` deliver an `SPConsents`. Only the campaign of the regulation that applies to the user is filled, the others are `null`: `gdpr`, `usNat` (US state laws), `globalcmp` (custom regulation). You can also read it at any time:

```kotlin
import com.sourcepoint.cmplibrary.util.userConsents

val consents: SPConsents = userConsents()          // every campaign is null until Didomi is ready
val gdpr = consents.gdpr?.consent
val vendorGranted = gdpr?.grants?.get("<vendorId>")?.granted
val purposeGranted = gdpr?.grants?.get("<vendorId>")?.purposeGrants?.get("<purposeId>")
val tcString = gdpr?.euconsent
```

Java: `SpUtils.userConsents()` (class `com.sourcepoint.cmplibrary.util.SpUtils`).

Vendors and purposes are reported by their Sourcepoint id. The field-by-field description of each campaign is in [MIGRATION.md](MIGRATION.md#6-supported-regulations-and-limits). Other SDKs and WebViews can read the consent from the standard IAB keys in the default `SharedPreferences`:

- [GDPR Transparency and Consent Framework](https://github.com/InteractiveAdvertisingBureau/GDPR-Transparency-and-Consent-Framework/blob/master/Mobile%20In-App%20Consent%20APIs%20v1.0%20Final.md#cmp-internal-structure-defined-api-) (`IABTCF_*`)
- [Global Privacy Platform](https://github.com/InteractiveAdvertisingBureau/Global-Privacy-Platform/blob/main/Core/CMP%20API%20Specification.md#in-app-key-names) (`IABGPP_*`)
- [US Privacy](https://github.com/InteractiveAdvertisingBureau/USPrivacy/blob/master/CCPA/USP%20API.md#in-app-support) (`IABUSPrivacy_String`)

# Showing the preferences

Let users review their choices, for example from a settings screen:

```kotlin
spConsentLib.loadPrivacyManager()
```

`loadPrivacyManager()` opens Didomi's preferences screen; which preferences are shown is up to the Didomi notice configuration. The overloads with `pmId`, `pmTab`, `useGroupPmIfAvailable` and `messageType` are deprecated (to be removed in 8.0.0): they call `loadPrivacyManager()` and ignore those arguments. The result arrives through the same callbacks. `dismissMessage()` hides Didomi's notice and preferences.

# Rejecting all and custom consent

```kotlin
spConsentLib.rejectAll()   // rejects every purpose and vendor, reported through onConsentReady
```

`customConsentGDPR` and `deleteCustomConsentTo` grant or revoke consent for specific vendors and purposes on top of the current consent. Ids are matched against the Sourcepoint id first, then the Didomi id.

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
    success = { consents: SPConsents? -> }
)
```

Unknown ids are reported through `onError`. Java callers without Kotlin lambdas can use the overloads that take `String[]` arrays and a `CustomConsentClient`. See [Custom consent](MIGRATION.md#custom-consent).

# Authenticated consent

Pass an `authId` to `loadMessage` to share one consent profile between the devices of a user. Sync must be enabled in the Didomi console.

```kotlin
spConsentLib.loadMessage(authId = "<user id>")
```

# Clearing local data

```kotlin
spConsentLib.clearLocalData()      // Didomi consent and user data; the next loadMessage() shows the notice again
clearAllData()                     // com.sourcepoint.cmplibrary.util.clearAllData: also removes the IABTCF_*, IABGPP_* and IABUSPrivacy_String keys
```

In Java: `SpUtils.clearAllData()`.

# Supported regulations and known limitations

The Didomi notice decides which regulation applies; there is no campaign configuration in the app.

- GDPR (TCF) is reported in `SPConsents.gdpr`.
- US state laws (`cpra`, `vcdpa`, ...) are reported in `SPConsents.usNat`.
- Custom regulations are reported in `SPConsents.globalcmp`.

Known limitations:

- The legacy `ccpa` regulation is not supported. Use `cpra` or another US state law.
- Native messages and Android TV (OTT) messages are not supported: Didomi renders its own notice.
- `googleConsentMode` and `webConsentPayload` are `null`.
- With a local Didomi configuration on a release Didomi SDK no `IABTCF_*` consent keys are written. Production apps use the Didomi-hosted configuration and are not affected.

The full list, with the status of every public method, is in [MIGRATION.md](MIGRATION.md).

# ProGuard

The SDK ships its own consumer ProGuard rules in the AAR. You do not have to add anything.

# License

Released under the [Apache License, Version 2.0](http://www.apache.org/licenses/LICENSE-2.0.txt).
