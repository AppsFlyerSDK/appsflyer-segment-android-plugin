package com.appsflyer.segment.app

import android.app.Application
import android.util.Log
import com.appsflyer.AppsFlyerLib
import com.appsflyer.share.AppsFlyerConversionListener
import com.appsflyer.share.deeplink.DeepLinkListener
import com.appsflyer.share.deeplink.DeepLinkResult
import com.segment.analytics.kotlin.android.Analytics
import com.segment.analytics.kotlin.core.Analytics as CoreAnalytics
import com.segment.analytics.kotlin.destinations.appsflyer.AppsFlyerDestination
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class SampleApplication : Application() {

    private val autoRunLock = Any()
    private var didRunPostStartAutoAPIs = false
    private var didFinishAutoAPIs = false
    private var didReceiveConversionData = false
    private var didLogAutoRunComplete = false

    override fun onCreate() {
        super.onCreate()
        AfQALogger.reset(this)

        val appsFlyer = AppsFlyerLib.getInstance()
        appsFlyer.setDebugLog(true)

        val hasKeys = AF_DEV_KEY.isNotBlank() && SEGMENT_WRITE_KEY.isNotBlank()
        if (!hasKeys) {
            AfQALogger.log("[AF_QA][CONFIG] DEV_KEY missing")
            Log.e(TAG, "AF_DEV_KEY or SEGMENT_WRITE_KEY is missing. Set them in segmenttestapp/.env and rebuild.")
        }

        if (AF_DEV_KEY.isNotBlank()) {
            appsFlyer.init(AF_DEV_KEY, conversionListener, this)
            appsFlyer.subscribeForDeepLink(deepLinkListener)
        }

        val writeKey = SEGMENT_WRITE_KEY.ifBlank { "<SEGMENT_WRITE_KEY>" }
        analytics = Analytics(writeKey, applicationContext) {
            trackApplicationLifecycleEvents = true
            flushAt = 1
        }
        analytics.add(AppsFlyerDestination(applicationContext))

        if (hasKeys) {
            AfQALogger.log("[AF_QA][getSDKVersion] result: ${appsFlyer.sdkVersion}")
            AfQALogger.log("[AF_QA][AUTO_APIS] --- Pre-start auto APIs complete ---")
        }

        if (AF_DEV_KEY.isNotBlank()) {
            appsFlyer.registerSessionReadyListener {
                appsFlyer.start()
                AfQALogger.log("[AF_QA][startSDK] result: SUCCESS")
                val shouldRun = synchronized(autoRunLock) {
                    if (didRunPostStartAutoAPIs) {
                        false
                    } else {
                        didRunPostStartAutoAPIs = true
                        true
                    }
                }
                if (shouldRun) {
                    runPostStartAutoAPIs(appsFlyer)
                }
            }
        }

        analytics.identify(
            "a user's id",
            buildJsonObject {
                put("name", "a user's name")
                put("email", "user@example.com")
            }
        )
    }

    private fun runPostStartAutoAPIs(appsFlyer: AppsFlyerLib) {
        AfQALogger.log("[AF_QA][getSDKVersion] result: ${appsFlyer.sdkVersion}")
        AfQALogger.log("[AF_QA][getAppsFlyerUID] result: ${appsFlyer.getAppsFlyerUID(this)}")
        AfQALogger.log("[AF_QA][AUTO_APIS] --- Post-start auto APIs complete ---")

        analytics.track("af_demo_launch", buildJsonObject { put("platform", "android") })
        AfQALogger.log("[AF_QA][logEvent(af_demo_launch)] result: true")

        analytics.track(
            "af_purchase",
            buildJsonObject {
                put("revenue", 9.99)
                put("currency", "USD")
            }
        )
        AfQALogger.log("[AF_QA][logEvent: af_purchase sent] result: success")

        analytics.track("af_content_view", buildJsonObject { put("af_content_id", "sku_1") })
        AfQALogger.log("[AF_QA][logEvent: af_content_view sent] result: success")

        analytics.track(
            "af_qa_custom_purchase",
            buildJsonObject {
                put("af_revenue", 19.99)
                put("af_currency", "USD")
                put("af_content_id", "sku_42")
                put("is_promo", true)
                put(
                    "metadata",
                    buildJsonObject {
                        put("campaign", "rc_e2e")
                        put("tier", "gold")
                    }
                )
            }
        )
        AfQALogger.log(
            "[AF_QA][logEvent] name=af_qa_custom_purchase params={af_revenue:19.99,af_currency:USD,af_content_id:sku_42,is_promo:true,metadata:{campaign:rc_e2e,tier:gold}}"
        )

        synchronized(autoRunLock) {
            didFinishAutoAPIs = true
        }
        logAutoRunCompleteIfReady()
    }

    private fun logAutoRunCompleteIfReady() {
        val shouldLog = synchronized(autoRunLock) {
            if (didFinishAutoAPIs && didReceiveConversionData && !didLogAutoRunComplete) {
                didLogAutoRunComplete = true
                true
            } else {
                false
            }
        }
        if (shouldLog) {
            AfQALogger.log("[AF_QA][AUTO_APIS] --- Auto run complete ---")
        }
    }

    private val conversionListener = object : AppsFlyerConversionListener {
        override fun onConversionDataSuccess(data: MutableMap<String, Any>?) {
            val map = data ?: return
            Log.d(TAG, "onConversionDataSuccess: status=${map["af_status"]}")
            val firstLaunch = when (val v = map["is_first_launch"]) {
                is Boolean -> v
                else -> v?.toString()?.equals("true", ignoreCase = true) == true
            }
            AfQALogger.log("[AF_QA][CALLBACK][onInstallConversionData] received: {is_first_launch=$firstLaunch, $map}")
            val formatted = SamplePayloadFormatter.formatMap(map)
            latestConversionData = formatted
            onConversionDataUpdated?.invoke(formatted)
            synchronized(autoRunLock) {
                didReceiveConversionData = true
            }
            logAutoRunCompleteIfReady()
        }

        override fun onConversionDataFail(errorMessage: String?) {
            Log.e(TAG, "onConversionDataFail: $errorMessage")
            AfQALogger.log("[AF_QA][CALLBACK][onInstallConversionData] error: $errorMessage")
            val formatted = SamplePayloadFormatter.formatError(errorMessage)
            latestConversionData = formatted
            onConversionDataUpdated?.invoke(formatted)
            synchronized(autoRunLock) {
                didReceiveConversionData = true
            }
            logAutoRunCompleteIfReady()
        }
    }

    private val deepLinkListener = DeepLinkListener { result: DeepLinkResult ->
        val value = result.deepLink?.deepLinkValue
            ?: result.deepLink?.clickEvent?.optString("deep_link_value")
            ?: ""
        Log.d(TAG, "onDeepLinking: status=${result.status}, value=$value")
        AfQALogger.log("[AF_QA][CALLBACK][onDeepLinking] received: status=Status.${result.status}, deepLinkValue=$value")
        val presentation = SamplePayloadFormatter.formatDeepLink(result)
        latestDeeplinkData = presentation.summary
        if (presentation.shouldPresentSheet) {
            pendingDeeplinkSheet = presentation.summary
        }
        onDeeplinkUpdated?.invoke(presentation)
    }

    companion object {
        val SEGMENT_WRITE_KEY: String = BuildConfig.SEGMENT_WRITE_KEY
        val AF_DEV_KEY: String = BuildConfig.AF_DEV_KEY
        const val TAG = "SEG_AF"

        lateinit var analytics: CoreAnalytics
            private set

        @Volatile
        var latestConversionData: String? = null
            private set

        @Volatile
        var onConversionDataUpdated: ((String) -> Unit)? = null

        @Volatile
        var latestDeeplinkData: String? = null
            private set

        @Volatile
        var pendingDeeplinkSheet: String? = null
            private set

        @Volatile
        var onDeeplinkUpdated: ((SamplePayloadFormatter.DeepLinkPresentation) -> Unit)? = null

        @Synchronized
        fun consumePendingDeeplinkSheet(): String? {
            val pending = pendingDeeplinkSheet
            pendingDeeplinkSheet = null
            return pending
        }
    }
}
