### 7.1.0
* **Breaking:** Rebuilt the integration on Segment `Analytics-Kotlin` (`com.segment.analytics.kotlin:android:1.x`) and AppsFlyer Android SDK `v7.1.0` (`minSdk 21`).
* **Breaking:** Moved AppsFlyer initialization, `start()`, debug log, conversion/deep link listener ownership, and `customerUserId`/`currencyCode` writes to the host app. Removed `AppsflyerIntegration`, manual mode, and static listener hooks.
* **Breaking:** Organic installs now send `Organic Install` (no properties) instead of `Install Attributed`. Update any downstream Segment rules that expect `Install Attributed` for organic installs.
* **Breaking:** Removed the 6.x `Deep Link Opened` event (app-open attribution). The SDK v7 adapter channel has no app-open attribution callback.
* Added bridge-only `AppsFlyerDestination` using AppsFlyer SDK v7 `AdapterListener` and `AdapterReporter` (`reportPluginInfo` and `reportEvent`).
* Added `Organic Install`, `Direct Deep Link`, and `Deferred Deep Link` Segment event forwarding, pending conversion buffering until `trackAttributionData` enables, and loopback filtering for internal Segment events.
* Preserved independent `revenue` -> `af_revenue`, `price` -> `af_price`, and `currency` -> `af_currency` mapping while rejecting invalid/boolean numeric values.

### 6.17.5
* Update Android SDK to v6.17.5

### 6.17.3
* Update Android SDK to v6.17.3
* Update the Documentation for manually sending DMA Consent data to AppsFlyer. For more details, [see] (https://dev.appsflyer.com/hc/docs/android-send-consent-for-dma-compliance).

### 6.17.1
* Update Android SDK to v6.17.1

### 6.15.0
* Update Android SDK to v6.15.0
* Added the logAdRevenue method to send ad revenue data to AppsFlyer. Note: Starting with this version, the AdRevenue Connector should no longer be used. For more details, [see] (https://dev.appsflyer.com/hc/docs/ad-revenue-1)

### 6.14.0
* Update Android SDK to v6.14.0
* Updated Huawei Referrer integration. [Learn more](https://dev.appsflyer.com/hc/docs/install-android-sdk#huawei-install-referrer).

### 6.13.0
* Update Android SDK to v6.13.0
* Added support for Google's new EU consent policy

### 6.12.2
* Update Android SDK to v6.12.2

### 6.10.3
* Update Android SDK to v6.10.1
* Added CI-CD pipeline

### 6.10.2
* Update Android SDK to v6.10.2
* Added Platform Extension v2 call. 

### 6.10.1
* Update Android SDK to v6.10.1
* Added unit tests.
* Added github workflows. 

### 6.8.2
* Update Android SDK to v6.8.2

### 6.8.0
* Update Android SDK to v6.8.0

### 6.5.2
* Update Android SDK to v6.5.2

### 6.4.3
* Update Android SDK to v6.4.3

### 6.4.1
* Update Android SDK to v6.4.1

### 6.4.0
* Update Android SDK to v6.4.0

### 6.3.2
* Update Android SDK to v6.3.2

### 6.3.0
* Update Android SDK to v6.3.0

### 6.2.3
* Update Android SDK to v6.2.3
* fix OnAppOpenAttribution

### 6.1.1
* Update Android SDK to v6.1.4

### 6.1.1
* Update Android SDK to v6.1.1
* Support for Unified deep linking

### 5.4.4
* Update Android SDK to v5.4.4
* Deprecated AppsflyerIntegration.ConversionListenerDisplay()
* Add ExternalAppsFlyerConversionListener to get the callbacks

### 5.2.1
* Updated Android SDK to v5.2.0

### 5.1.1
*  Fixed issue when first launch was not sent when integration was used by @segment/analytics-react-native-appsflyer

### 5.1.0
* Updated Android SDK to v5.1.0
* Updated structure of campaign :     
    @"campaign" : @{
            @"ad_group" : @"",
            @"name" : @"",
            @"source" : @""
        }
