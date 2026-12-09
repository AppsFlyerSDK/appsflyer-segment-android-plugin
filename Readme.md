<img src="https://massets.appsflyer.com/wp-content/uploads/2018/06/20092440/static-ziv_1TP.png" width="400">

# AppsFlyer integration for Segment Android

[![CI - Tests](https://github.com/AppsFlyerSDK/appsflyer-segment-android-plugin/actions/workflows/unit-tests-workflow.yml/badge.svg)](https://github.com/AppsFlyerSDK/appsflyer-segment-android-plugin/actions/workflows/unit-tests-workflow.yml)
[![Maven Central](https://maven-badges.herokuapp.com/maven-central/com.appsflyer/segment-android-integration/badge.svg)](https://maven-badges.herokuapp.com/maven-central/com.appsflyer/segment-android-integration)

Built with AppsFlyer Android SDK `v7.1.0`

----------
For support, troubleshooting, or product guidance, contact AppsFlyer support through the Customer Assistant Chatbot. Follow [this article](https://support.appsflyer.com/hc/en-us/articles/23583984402193-Using-the-Customer-Assistant-Chatbot) for details.

----------

## Table of contents

- [Breaking changes in 7.x](#breaking-changes)
- [Installation](#installation)
- [Usage](#usage)
  - [Setup rules](#setup-rules)
  - [Optional host setup](#optional-host-setup)
- [What the destination does](#what-it-does)
  - [Tracked events](#tracked-events)
  - [Install Attributed and Organic Install events](#install-attributed)
  - [Deep link events](#deep-link-events)
  - [What the destination never does](#never-does)
  - [Segment dashboard settings](#dashboard)
- [Get conversion data in your app](#conversion-data)
- [Unified deep linking in your app](#deep-linking)
- [Send consent for DMA compliance](#dma-support)
- [Migration from 6.x](#migration)
  - [API replacements](#migration-api)
  - [Behavior changes](#migration-behavior)
- [Known limitations](#known-limitations)
- [Sample app](#sample-app)

## <a id="breaking-changes"></a>Breaking changes in 7.x

Version 7.1.0 rebuilds this integration as a Segment `Analytics-Kotlin` destination. The destination acts as a bridge between Segment and AppsFlyer. Your app owns the AppsFlyer SDK: you initialize it with your dev key, attach your conversion and deep link listeners, and start the SDK.

This release breaks the 6.x `analytics-android` Java integration. Read [Migration from 6.x](#migration) before upgrading.

## <a id="installation"></a>Installation

### Requirements

- Android API level 21 (`minSdk 21`) or higher
- Segment [Analytics-Kotlin](https://github.com/segmentio/analytics-kotlin) `1.x`
- AppsFlyer Android SDK `7.x` (pulled in transitively by this library)
- Java 17 (`jvmTarget = '17'`). Both this library and `af-android-sdk:7.1.0` target Java 17.
- Kotlin 2.0 toolchain. Both this library and `af-android-sdk:7.1.0` are built with Kotlin 2.0.

### Gradle setup

Add `mavenCentral()` (and the AppsFlyer Maven repository when using `7.1.0` prior to Maven Central propagation) to your repositories block:

```groovy
repositories {
    google()
    mavenCentral()
    maven { url 'https://art.af-sdk.io/android/maven/' }
}
```

Add the dependencies to your app `build.gradle`:

```groovy
dependencies {
    implementation 'com.appsflyer:segment-android-integration:7.1.0'
    implementation 'com.segment.analytics.kotlin:android:1.27.0'
    implementation 'com.android.installreferrer:installreferrer:2.2'
}
```

### Permissions

Ensure `AndroidManifest.xml` includes network permissions:

```xml
<uses-permission android:name="android.permission.INTERNET" />
<uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />
```

## <a id="usage"></a>Usage

Your app configures and starts AppsFlyer in `Application.onCreate()`. The destination registers an `AdapterListener` when constructed and never mutates AppsFlyer SDK configuration:

```kotlin
import android.app.Application
import com.appsflyer.AppsFlyerLib
import com.segment.analytics.kotlin.android.Analytics
import com.segment.analytics.kotlin.destinations.appsflyer.AppsFlyerDestination

class MyApplication : Application() {
    override fun onCreate() {
        super.onCreate()

        val appsFlyer = AppsFlyerLib.getInstance()
        appsFlyer.setDebugLog(BuildConfig.DEBUG)
        appsFlyer.init("AF_DEV_KEY", null, this)
        // Set host conversion listener in init(...) and host deep link listener via subscribeForDeepLink(...) before adding the destination.

        val analytics = Analytics("SEGMENT_WRITE_KEY", applicationContext) {
            trackApplicationLifecycleEvents = true
        }
        analytics.add(AppsFlyerDestination(applicationContext))

        appsFlyer.registerSessionReadyListener {
            appsFlyer.start()
        }
    }
}
```

### <a id="setup-rules"></a>Setup rules

- Create and add `AppsFlyerDestination` at app launch, before AppsFlyer starts. The destination registers with AppsFlyer on creation, and SDK v7 does not replay conversion or deep link results to late listeners.
- Register your host `AppsFlyerConversionListener` (in `init`) and `DeepLinkListener` (via `subscribeForDeepLink`) before calling `start()`.
- Start AppsFlyer yourself inside `registerSessionReadyListener`. The destination does not call `start()` and does not hook Android activity lifecycle callbacks.

### <a id="optional-host-setup"></a>Optional host setup

Debug logging, customer user ID, SDK currency code, OneLink settings, and DMA consent stay in your app via `AppsFlyerLib.getInstance()`.

## <a id="what-it-does"></a>What the destination does

### <a id="tracked-events"></a>Tracked events

Segment `track` events forward to AppsFlyer through `AdapterReporter.reportEvent` with the same event name and properties.

The destination filters out these eight event names so they are not echoed back to AppsFlyer:

- `Install Attributed`
- `Organic Install`
- `Deep Link Opened`
- `Direct Deep Link`
- `Deferred Deep Link`
- `Application Backgrounded`
- `Application Opened`
- `Application Foregrounded`

Property mapping:

- `revenue` (finite non-boolean number or finite numeric string) maps to `af_revenue` and removes `revenue`.
- `price` (finite non-boolean number or finite numeric string) maps to `af_price` and removes `price`.
- `currency` (string) maps to `af_currency` and removes `currency`.
- Each key maps independently. Invalid `revenue` or `price` values (booleans, non-numeric strings, `NaN`, or `Infinity`) are left unchanged without adding `af_revenue` or `af_price`.

Example:

```kotlin
analytics.track(
    "Purchase",
    buildJsonObject {
        put("productId", "com.test.id")
        put("revenue", 10.1)
        put("price", 10.1)
        put("currency", "USD")
    }
)
```

### <a id="install-attributed"></a>Install Attributed and Organic Install events

When AppsFlyer delivers conversion data, the destination tracks one Segment event:

- `Install Attributed` when `af_status` equals `Non-organic` (case-insensitive), with the payload below.
- `Organic Install` (no properties) for organic installs.

Rules:

- Sent only when **Track Attribution Data** (`trackAttributionData`) is enabled in Segment destination settings.
- Sent at most once per app install using the 6.x `SharedPreferences` file `appsflyer-segment-data` and key `AF_onConversion_Data`, so upgrading from 6.x does not double-send.
- If conversion data arrives before settings enable attribution, the destination holds the latest result and forwards it when settings turn attribution on.
- Conversion failures write a log line and send no Segment event.

`Install Attributed` payload:

- `provider`: always `AppsFlyer`.
- `campaign`: JSON object with `source` (`media_source`), `name` (`campaign`), and `ad_group` (`adgroup`). Missing values become `""`.
- All other conversion fields copied as JSON values. Top-level `media_source` and `adgroup` are removed, and `campaign` is replaced by the object above.

### <a id="deep-link-events"></a>Deep link events

When AppsFlyer resolves a deep link with status `FOUND`, the destination tracks a Segment event:

- `Deferred Deep Link` when `deepLink.isDeferred` is `true`.
- `Direct Deep Link` otherwise.

Deep link events are not gated by `trackAttributionData` or settings arrival. Deep links arriving before Segment attaches the destination are buffered and flushed on `setup`. Status `NOT_FOUND` or `ERROR` logs the status and sends no Segment event.

Payload:

- `provider`: always `AppsFlyer`.
- `campaign`: `"source=<mediaSource>;name=<campaign>;product=<deepLinkValue>"`. Missing values become `""`.

### <a id="never-does"></a>What the destination never does

- It never calls `init`, `start`, `setDebugLog`, `registerConversionListener`, or `subscribeForDeepLink`.
- It never writes `customerUserId` or SDK `currencyCode` during `identify` or activity lifecycle callbacks.

On successful registration, the destination reports plugin info once: `Plugin.SEGMENT`, the plugin version (`destination.version()`), and additional params `Segment: Analytics-Kotlin` and `Platform: Android`. Calling `destination.shutdown()` (or `analytics.shutdown()`) unregisters from AppsFlyer; note that `analytics.remove(destination)` in Segment Analytics-Kotlin `1.x` does not invoke `shutdown()`, so call `destination.shutdown()` explicitly after removing the destination.

### <a id="dashboard"></a>Segment dashboard settings

The destination reads only `trackAttributionData` from the `AppsFlyer` integration entry on every settings update (initial or refresh). Updates without an `AppsFlyer` entry (such as offline Segment defaults) leave the flag unchanged and keep pending conversion data held. Truthy values (`true`, `1`, `"true"`, `"1"`, `"yes"`) count as enabled; missing or other values count as disabled. Dashboard dev key settings are ignored.

## <a id="conversion-data"></a>Get conversion data in your app

Because the destination uses the SDK v7 adapter channel, your app keeps direct ownership of `AppsFlyerConversionListener`:

```kotlin
import com.appsflyer.share.AppsFlyerConversionListener

val conversionListener = object : AppsFlyerConversionListener {
    override fun onConversionDataSuccess(data: MutableMap<String, Any>?) {
        // Handle conversion data in your app
    }

    override fun onConversionDataFail(errorMessage: String?) {
        // Handle error
    }
}

AppsFlyerLib.getInstance().init("AF_DEV_KEY", conversionListener, this)
```

Both your host listener and `AppsFlyerDestination` receive each conversion callback.

## <a id="deep-linking"></a>Unified deep linking in your app

Register your host `DeepLinkListener` directly on `AppsFlyerLib`:

```kotlin
import com.appsflyer.share.deeplink.DeepLinkListener
import com.appsflyer.share.deeplink.DeepLinkResult

AppsFlyerLib.getInstance().subscribeForDeepLink { result ->
    // Handle deep link result in your app
}
```

Both your host listener and `AppsFlyerDestination` receive each `DeepLinkResult`.

## <a id="dma-support"></a>Send consent for DMA compliance

Because your app owns AppsFlyer startup, collect DMA consent before calling `appsFlyer.start()` inside `registerSessionReadyListener`. For background, see the [AppsFlyer DMA compliance guide](https://dev.appsflyer.com/hc/docs/android-send-consent-for-dma-compliance).

### Use a TCF v2.2 CMP

```kotlin
val appsFlyer = AppsFlyerLib.getInstance()
appsFlyer.enableTCFDataCollection(true)
appsFlyer.init("AF_DEV_KEY", conversionListener, this)

appsFlyer.registerSessionReadyListener {
    // Wait until your CMP stores TCF consent in SharedPreferences, then start:
    appsFlyer.start()
}
```

### Provide consent data manually

```kotlin
import com.appsflyer.share.AppsFlyerConsent

val appsFlyer = AppsFlyerLib.getInstance()
appsFlyer.init("AF_DEV_KEY", conversionListener, this)

appsFlyer.registerSessionReadyListener {
    val consent = AppsFlyerConsent(
        isUserSubjectToGDPR = true,
        hasConsentForDataUsage = true,
        hasConsentForAdsPersonalization = true,
        hasConsentForAdStorage = true
    )
    appsFlyer.setConsentData(consent)
    appsFlyer.start()
}
```

## <a id="migration"></a>Migration from 6.x

Version 7.1.0 removes the 6.x Java `AppsflyerIntegration` API. Replace each removed call with direct `AppsFlyerLib` and `Analytics-Kotlin` APIs in your app.

### <a id="migration-api"></a>API replacements

| 6.x API | 7.1.0 replacement |
| --- | --- |
| `com.segment.analytics.android:analytics:4.+` | `com.segment.analytics.kotlin:android:1.x` |
| `com.segment.analytics.android.integrations.appsflyer.AppsflyerIntegration.FACTORY` | `analytics.add(AppsFlyerDestination(applicationContext))` from `com.segment.analytics.kotlin.destinations.appsflyer` |
| `AppsflyerIntegration.setManualMode(true)` | Removed; your app owns `start()` inside `registerSessionReadyListener` |
| `AppsflyerIntegration.startAppsFlyer(context)` | `AppsFlyerLib.getInstance().start()` inside `registerSessionReadyListener` |
| `AppsflyerIntegration.conversionListener` / `ExternalAppsFlyerConversionListener` | Pass `AppsFlyerConversionListener` directly to `AppsFlyerLib.getInstance().init(...)` |
| `AppsflyerIntegration.deepLinkListener` / `ExternalDeepLinkListener` | Call `AppsFlyerLib.getInstance().subscribeForDeepLink(...)` directly |
| `AppsflyerIntegration.cld` (`ConversionListenerDisplay`) | Pass `AppsFlyerConversionListener` directly to `init(...)` |
| Dashboard `appsFlyerDevKey` | Pass dev key to `AppsFlyerLib.getInstance().init(devKey, ...)` |
| `identify` writing `customerUserId` | Call `AppsFlyerLib.getInstance().setCustomerUserId(...)` in your app |
| `identify` writing `currencyCode` trait | Call `AppsFlyerLib.getInstance().setCurrencyCode(...)` in your app |

### <a id="migration-behavior"></a>Behavior changes

- Minimum Android API level raised from `minSdk 19` to `minSdk 21`.
- `identify` no longer writes `customerUserId` or `currencyCode` to AppsFlyer.
- Manual mode is removed because the host app owns `start()` in all flows.
- Organic installs now send `Organic Install` (no properties) instead of `Install Attributed`.
- Deep link callbacks now send `Direct Deep Link` and `Deferred Deep Link` events.
- The 6.x `Deep Link Opened` event (app-open attribution) is no longer emitted. The SDK v7 adapter channel has no app-open attribution callback, so the destination has nothing to forward.
- SDK v7 moved `AppsFlyerConversionListener` and `AppsFlyerConsent` to `com.appsflyer.share`, and `DeepLinkListener` and `DeepLinkResult` to `com.appsflyer.share.deeplink`. Update your imports.
- SDK v7 removed `onAppOpenAttribution` and `onAttributionFailure` from `AppsFlyerConversionListener`. Remove those overrides from your listener.
- `revenue` and `price` reject non-numeric and boolean values so `NaN` is never sent; `revenue`, `price`, and `currency` map independently to `af_revenue`, `af_price`, and `af_currency`.
- Only `trackAttributionData` is read from Segment dashboard settings.

## <a id="known-limitations"></a>Known limitations

- SDK v7 does not replay conversion data or deep link results to late listeners. Create and add `AppsFlyerDestination` at app launch before calling `start()`.
- If AppsFlyer is stopped when the destination is created, registration retries on subsequent settings updates and `track` calls. Events tracked while unavailable are logged and dropped.
- If your app calls `AppsFlyerLib.getInstance().stop(true, context)` and later `stop(false, context)`, call `analytics.remove(destination)`, then `destination.shutdown()`, and add a new `AppsFlyerDestination(applicationContext)`.

## <a id="sample-app"></a>Sample app

The host-owned Kotlin sample app lives in [`segmenttestapp`](segmenttestapp). Copy `segmenttestapp/.env.example` to `segmenttestapp/.env`, set `AF_DEV_KEY` and `SEGMENT_WRITE_KEY` (`.env` is gitignored), then build and run the `:segmenttestapp` module.
