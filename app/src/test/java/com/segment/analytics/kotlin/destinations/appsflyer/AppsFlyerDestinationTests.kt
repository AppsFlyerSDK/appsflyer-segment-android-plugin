package com.segment.analytics.kotlin.destinations.appsflyer

import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import com.appsflyer.AppsFlyerLib
import com.appsflyer.share.adapter.AdapterListener
import com.appsflyer.share.adapter.AdapterReporter
import com.appsflyer.share.deeplink.DeepLink
import com.appsflyer.share.deeplink.DeepLinkResult
import com.appsflyer.share.platform_extension.Plugin
import com.appsflyer.share.platform_extension.PluginInfo
import com.segment.analytics.kotlin.core.Analytics
import com.segment.analytics.kotlin.core.IdentifyEvent
import com.segment.analytics.kotlin.core.Settings
import com.segment.analytics.kotlin.core.TrackEvent
import com.segment.analytics.kotlin.core.emptyJsonObject
import com.segment.analytics.kotlin.core.platform.Plugin.UpdateType
import com.segment.analytics.kotlin.core.platform.plugins.logger.LogMessage
import com.segment.analytics.kotlin.core.platform.plugins.logger.Logger
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.clearInvocations
import org.mockito.Mockito.mock
import org.mockito.Mockito.mockStatic
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.verifyNoMoreInteractions
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
class AppsFlyerDestinationTests {

    private lateinit var context: Context
    private lateinit var prefs: SharedPreferences
    private lateinit var reporter: FakeReporter
    private var registerCount = 0
    private var unregisterCount = 0
    private var registeredListener: AdapterListener? = null
    private var unregisteredListener: AdapterListener? = null
    private lateinit var tracked: MutableList<Pair<String, JsonObject?>>

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        prefs = context.getSharedPreferences(
            AppsFlyerDestination.AF_SEGMENT_SHARED_PREF,
            Context.MODE_PRIVATE
        )
        prefs.edit().clear().commit()
        reporter = FakeReporter()
        registerCount = 0
        unregisterCount = 0
        registeredListener = null
        unregisteredListener = null
        tracked = Collections.synchronizedList(mutableListOf())
    }

    private fun makeDestination(
        reporters: List<FakeReporter?> = listOf(reporter),
        withTrackOverride: Boolean = true,
    ): AppsFlyerDestination {
        return AppsFlyerDestination.create(
            register = { listener ->
                val idx = registerCount
                registerCount += 1
                registeredListener = listener
                if (idx < reporters.size) reporters[idx] else null
            },
            unregister = { listener ->
                unregisterCount += 1
                unregisteredListener = listener
            },
            sharedPreferences = prefs,
            trackOverride = if (withTrackOverride) {
                { name, props -> tracked.add(name to props) }
            } else {
                null
            },
        )
    }

    private fun settings(trackAttributionData: Any?): Settings {
        val afEntry = buildJsonObject {
            put("appsFlyerDevKey", "ignored")
            when (trackAttributionData) {
                null -> Unit
                is Boolean -> put("trackAttributionData", trackAttributionData)
                is Number -> put("trackAttributionData", trackAttributionData)
                is String -> put("trackAttributionData", trackAttributionData)
                is JsonNull -> put("trackAttributionData", JsonNull)
                else -> error("Unsupported test value: $trackAttributionData")
            }
        }
        return Settings(
            integrations = buildJsonObject {
                put(AppsFlyerDestination.KEY, afEntry)
            }
        )
    }

    private fun defaultSegmentSettings(): Settings {
        return Settings(
            integrations = buildJsonObject {
                put("Segment.io", buildJsonObject { put("apiKey", "write-key") })
            }
        )
    }

    private fun deliverInitial(
        destination: AppsFlyerDestination,
        trackAttributionData: Any? = true,
    ) {
        destination.update(settings(trackAttributionData), UpdateType.Initial)
    }

    private fun nonOrganicConversion(): Map<String, Any?> = mapOf(
        "media_source" to "facebook",
        "campaign" to "summer",
        "adgroup" to "group-1",
        "af_status" to "Non-organic",
        "is_first_launch" to true,
    )

    private fun makeDeepLinkResult(
        found: Boolean = true,
        isDeferred: Boolean = false,
        mediaSource: String? = null,
        campaign: String? = null,
        deepLinkValue: String? = null,
        error: DeepLinkResult.Error? = null,
    ): DeepLinkResult {
        if (!found) {
            return DeepLinkResult(null, error)
        }
        val json = JSONObject().apply {
            mediaSource?.let { put("media_source", it) }
            campaign?.let { put("campaign", it) }
            deepLinkValue?.let { put("deep_link_value", it) }
        }
        val deepLink = DeepLink.parse(json).setDeferred(isDeferred)
        return DeepLinkResult(deepLink, null)
    }

    /**
     * Segment's logger is a process-wide static whose getter is internal, so the previous one is read
     * reflectively and restored in `finally`. Destination logs use `LogKind.DEBUG`, which only reaches
     * the logger when `debugLogsEnabled` is true.
     */
    private fun <T> captureSegmentLogs(block: (List<String>) -> T): T {
        val loggerField = Analytics::class.java.getDeclaredField("logger").apply { isAccessible = true }
        val previousLogger = loggerField.get(null) as Logger
        val previousDebugLogs = Analytics.debugLogsEnabled
        val messages: MutableList<String> = Collections.synchronizedList(mutableListOf())
        Analytics.setLogger(object : Logger {
            override fun parseLog(log: LogMessage) {
                messages.add(log.message)
            }
        })
        Analytics.debugLogsEnabled = true
        try {
            return block(messages)
        } finally {
            Analytics.setLogger(previousLogger)
            Analytics.debugLogsEnabled = previousDebugLogs
        }
    }

    // --- Registration and lifecycle ---

    @Test
    fun noSdkOwnership() {
        val mockSdk = mock(AppsFlyerLib::class.java)
        `when`(mockSdk.registerAdapterListener(org.mockito.ArgumentMatchers.any())).thenReturn(reporter)

        mockStatic(AppsFlyerLib::class.java).use { staticSdk ->
            staticSdk.`when`<AppsFlyerLib>(AppsFlyerLib::getInstance).thenReturn(mockSdk)

            val destination = AppsFlyerDestination(context)
            deliverInitial(destination)
            destination.identify(
                IdentifyEvent(
                    userId = "u1",
                    traits = buildJsonObject {
                        put("email", "a@b.com")
                        put("currencyCode", "EUR")
                    }
                )
            )
            destination.track(
                TrackEvent(
                    event = "Purchase",
                    properties = buildJsonObject { put("revenue", 1.0) }
                )
            )
            destination.shutdown()

            verify(mockSdk).registerAdapterListener(destination)
            verify(mockSdk).unregisterAdapterListener(destination)
            verifyNoMoreInteractions(mockSdk)
        }
    }

    @Test
    fun pluginInfoOnceAtCreation() {
        val destination = makeDestination()
        assertEquals(1, registerCount)
        assertSame(destination, registeredListener)

        deliverInitial(destination)
        deliverInitial(destination)

        assertEquals(1, reporter.pluginInfos.size)
        val info = reporter.pluginInfos[0]
        assertEquals(Plugin.SEGMENT, info.plugin)
        assertEquals(AppsFlyerDestination.PLUGIN_VERSION, destination.version())
        assertTrue(destination.version().matches(Regex("\\d+\\.\\d+\\.\\d+")))
        assertEquals(destination.version(), info.version)
        assertEquals(
            mapOf("Segment" to "Analytics-Kotlin", "Platform" to "Android"),
            info.additionalParams
        )
    }

    @Test
    fun registerRetryAtFirstSettings() {
        val destination = makeDestination(reporters = listOf(null, reporter))
        assertEquals(1, registerCount)
        assertEquals(0, reporter.pluginInfos.size)

        deliverInitial(destination)
        deliverInitial(destination)

        assertEquals(2, registerCount)
        assertEquals(1, reporter.pluginInfos.size)
    }

    @Test
    fun stoppedSdkDropsEvents() {
        val destination = makeDestination(reporters = listOf(null, null, null))
        destination.setup(mock(Analytics::class.java))
        deliverInitial(destination)

        captureSegmentLogs { logs ->
            val result = destination.track(
                TrackEvent(event = "Purchase", properties = buildJsonObject { put("revenue", 5) })
            )

            assertNotNull(result)
            assertEquals(listOf("AppsFlyer SDK unavailable; dropped event 'Purchase'"), logs)
        }

        assertEquals(3, registerCount)
        assertTrue(reporter.events.isEmpty())
    }

    @Test
    fun shutdownDuringRegisterAbortsRegistration() {
        val destination = AppsFlyerDestination.create(
            register = { listener ->
                registerCount += 1
                registeredListener = listener
                (listener as AppsFlyerDestination).shutdown()
                reporter
            },
            unregister = { listener ->
                unregisterCount += 1
                unregisteredListener = listener
            },
            sharedPreferences = prefs,
            trackOverride = null,
        )

        val result = destination.track(
            TrackEvent(event = "Purchase", properties = buildJsonObject { put("revenue", 5) })
        )

        assertNotNull(result)
        assertEquals(1, registerCount)
        assertEquals(2, unregisterCount)
        assertSame(destination, unregisteredListener)
        assertTrue(reporter.pluginInfos.isEmpty())
        assertTrue(reporter.events.isEmpty())
    }

    @Test
    fun registerRetriesOnTrack() {
        val destination = makeDestination(reporters = listOf(null, null, reporter))
        deliverInitial(destination)
        assertEquals(2, registerCount)

        val result = destination.track(
            TrackEvent(event = "Purchase", properties = buildJsonObject { put("revenue", 5) })
        )

        assertNotNull(result)
        assertEquals(3, registerCount)
        assertEquals(1, reporter.pluginInfos.size)
        assertEquals(listOf("Purchase"), reporter.events.map { it.first })
    }

    @Test
    fun registerRetriesOnRefresh() {
        val destination = makeDestination(reporters = listOf(null, null, reporter))
        deliverInitial(destination)
        destination.update(settings(true), UpdateType.Refresh)

        assertEquals(3, registerCount)
        assertEquals(1, reporter.pluginInfos.size)
    }

    @Test
    fun concurrentRegisterRetriesOnlyRegisterOnce() {
        val attempts = AtomicInteger(0)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)

        val destination = AppsFlyerDestination.create(
            register = {
                val n = attempts.incrementAndGet()
                if (n == 1) {
                    null
                } else {
                    if (n == 2) {
                        entered.countDown()
                        assertTrue(release.await(5, TimeUnit.SECONDS))
                    }
                    reporter
                }
            },
            unregister = {},
            sharedPreferences = prefs,
            trackOverride = null,
        )
        val event = TrackEvent(event = "Purchase", properties = buildJsonObject { put("revenue", 5) })

        val pool = Executors.newFixedThreadPool(2)
        try {
            val f1 = pool.submit { deliverInitial(destination) }
            assertTrue(entered.await(2, TimeUnit.SECONDS))

            val t2Started = CountDownLatch(1)
            val t2Thread = AtomicReference<Thread>()
            val f2 = pool.submit {
                t2Thread.set(Thread.currentThread())
                t2Started.countDown()
                destination.track(event)
            }
            assertTrue(t2Started.await(2, TimeUnit.SECONDS))
            val t2 = t2Thread.get()
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
            while (t2.state != Thread.State.BLOCKED && System.nanoTime() < deadline) {
                Thread.yield()
            }
            assertEquals(Thread.State.BLOCKED, t2.state)

            release.countDown()
            f1.get(5, TimeUnit.SECONDS)
            f2.get(5, TimeUnit.SECONDS)
        } finally {
            release.countDown()
            pool.shutdownNow()
        }

        assertEquals(2, attempts.get())
        assertEquals(1, reporter.pluginInfos.size)
        assertEquals(listOf("Purchase"), reporter.events.map { it.first })
    }

    @Test
    fun shutdownUnregisters() {
        val second = FakeReporter()
        val destination = makeDestination(reporters = listOf(reporter, second), withTrackOverride = false)
        val analytics = mock(Analytics::class.java)
        destination.setup(analytics)
        deliverInitial(destination)
        clearInvocations(analytics)

        destination.shutdown()
        destination.track(
            TrackEvent(event = "Purchase", properties = buildJsonObject { put("revenue", 5) })
        )
        destination.onDeepLinkResolved(
            makeDeepLinkResult(found = true, isDeferred = false, mediaSource = "sms")
        )
        destination.onConversionDataReady(nonOrganicConversion())

        assertEquals(1, registerCount)
        assertEquals(1, unregisterCount)
        assertSame(destination, unregisteredListener)
        assertTrue(reporter.events.isEmpty())
        assertTrue(second.events.isEmpty())
        verifyNoMoreInteractions(analytics)

        destination.setup(analytics)

        assertEquals(2, registerCount)
        verifyNoMoreInteractions(analytics)
    }

    @Test
    fun readdAfterShutdownRegistersAgain() {
        val second = FakeReporter()
        val destination = makeDestination(reporters = listOf(reporter, second))
        val analytics = mock(Analytics::class.java)

        destination.setup(analytics)
        assertEquals(1, registerCount)

        destination.shutdown()
        destination.setup(analytics)
        destination.track(
            TrackEvent(event = "Purchase", properties = buildJsonObject { put("revenue", 5) })
        )

        assertEquals(2, registerCount)
        assertEquals(1, second.pluginInfos.size)
        assertEquals(listOf("Purchase"), second.events.map { it.first })
    }

    // --- Conversion data ---

    @Test
    fun installAttributedWhenEnabled() {
        val destination = makeDestination()
        deliverInitial(destination)

        destination.onConversionDataReady(nonOrganicConversion() + ("provider" to "OtherProvider"))

        assertEquals(listOf("Install Attributed"), tracked.map { it.first })
        val props = tracked[0].second!!
        assertEquals("AppsFlyer", props["provider"]?.jsonPrimitive?.content)
        val campaign = props["campaign"]!!.jsonObject
        assertEquals("facebook", campaign["source"]?.jsonPrimitive?.content)
        assertEquals("summer", campaign["name"]?.jsonPrimitive?.content)
        assertEquals("group-1", campaign["ad_group"]?.jsonPrimitive?.content)
        assertEquals("Non-organic", props["af_status"]?.jsonPrimitive?.content)
        assertEquals(JsonPrimitive(true), props["is_first_launch"])
        assertNull(props["media_source"])
        assertNull(props["adgroup"])
        assertTrue(prefs.getBoolean(AppsFlyerDestination.CONV_KEY, false))
    }

    @Test
    fun installAttributedConvertsValuesAndDefaultsMissingCampaignKeys() {
        val destination = makeDestination()
        deliverInitial(destination)

        destination.onConversionDataReady(
            mapOf(
                "af_status" to "non-organic",
                "null_val" to null,
                "int_val" to 3,
                "double_val" to 1.5,
                "float_val" to 2.5f,
                "nan_val" to Double.NaN,
                "inf_val" to Float.POSITIVE_INFINITY,
                "map_val" to mapOf("k" to 1, "nested" to null),
                "list_val" to listOf("a", 2),
                "array_val" to arrayOf("x", true),
                "object_val" to StringBuilder("custom"),
            )
        )

        val expected = buildJsonObject {
            put("af_status", "non-organic")
            put("null_val", JsonNull)
            put("int_val", 3)
            put("double_val", 1.5)
            put("float_val", 2.5f)
            put("nan_val", JsonNull)
            put("inf_val", JsonNull)
            put("map_val", buildJsonObject {
                put("k", 1)
                put("nested", JsonNull)
            })
            put("list_val", JsonArray(listOf(JsonPrimitive("a"), JsonPrimitive(2))))
            put("array_val", JsonArray(listOf(JsonPrimitive("x"), JsonPrimitive(true))))
            put("object_val", "custom")
            put("provider", "AppsFlyer")
            put("campaign", buildJsonObject {
                put("source", "")
                put("name", "")
                put("ad_group", "")
            })
        }
        assertEquals(listOf("Install Attributed"), tracked.map { it.first })
        assertEquals(expected, tracked[0].second)
        assertTrue(prefs.getBoolean(AppsFlyerDestination.CONV_KEY, false))
    }

    @Test
    fun installAttributedSentOnce() {
        val destination = makeDestination()
        deliverInitial(destination)

        destination.onConversionDataReady(nonOrganicConversion())
        destination.onConversionDataReady(nonOrganicConversion())

        assertEquals(listOf("Install Attributed"), tracked.map { it.first })
    }

    @Test
    fun installAttributedSkippedAfter6x() {
        prefs.edit().putBoolean(AppsFlyerDestination.CONV_KEY, true).commit()
        val destination = makeDestination()
        deliverInitial(destination)

        destination.onConversionDataReady(nonOrganicConversion())

        assertTrue(tracked.isEmpty())
    }

    @Test
    fun organicSendsOrganicInstall() {
        val destination = makeDestination()
        deliverInitial(destination)

        val organic = mapOf("af_status" to "Organic", "is_first_launch" to true)
        destination.onConversionDataReady(organic)
        destination.onConversionDataReady(organic)

        assertEquals(listOf("Organic Install"), tracked.map { it.first })
        assertNull(tracked[0].second)
        assertTrue(prefs.getBoolean(AppsFlyerDestination.CONV_KEY, false))
    }

    @Test
    fun organicInstallUsesAnalyticsTrackWithoutOverride() {
        val destination = makeDestination(withTrackOverride = false)
        val analytics = mock(Analytics::class.java)
        destination.setup(analytics)
        deliverInitial(destination)

        destination.onConversionDataReady(mapOf("af_status" to "Organic", "is_first_launch" to true))

        verify(analytics).track("Organic Install")
        assertTrue(prefs.getBoolean(AppsFlyerDestination.CONV_KEY, false))
    }

    @Test
    fun attributionOffNoEvent() {
        val destination = makeDestination()
        deliverInitial(destination, trackAttributionData = false)

        destination.onConversionDataReady(nonOrganicConversion())

        assertTrue(tracked.isEmpty())
        assertFalse(prefs.getBoolean(AppsFlyerDestination.CONV_KEY, false))
    }

    @Test
    fun pendingFlushWhenEnabled() {
        val destination = makeDestination()
        destination.onConversionDataReady(nonOrganicConversion())
        assertTrue(tracked.isEmpty())

        deliverInitial(destination)

        assertEquals(listOf("Install Attributed"), tracked.map { it.first })
    }

    @Test
    fun pendingFlushedWhenRefreshEnablesAttribution() {
        val destination = makeDestination()
        destination.onConversionDataReady(nonOrganicConversion())

        deliverInitial(destination, trackAttributionData = false)
        assertTrue(tracked.isEmpty())
        assertFalse(prefs.getBoolean(AppsFlyerDestination.CONV_KEY, false))

        destination.update(settings(true), UpdateType.Refresh)

        assertEquals(listOf("Install Attributed"), tracked.map { it.first })
        assertTrue(prefs.getBoolean(AppsFlyerDestination.CONV_KEY, false))
    }

    @Test
    fun pendingLatestWins() {
        val destination = makeDestination()
        val analytics = mock(Analytics::class.java)
        destination.setup(analytics)
        destination.onConversionDataReady(nonOrganicConversion())
        destination.onConversionDataFailed(RuntimeException("gcd error"))

        captureSegmentLogs { logs ->
            deliverInitial(destination)

            assertEquals(1, logs.size)
            assertTrue(logs[0], logs[0].contains("conversion data failed"))
            assertTrue(logs[0], logs[0].contains("gcd error"))
        }

        assertTrue(tracked.isEmpty())
        assertFalse(prefs.getBoolean(AppsFlyerDestination.CONV_KEY, false))
    }

    @Test
    fun pendingFailureThenSuccessEmitsInstallAttributed() {
        val destination = makeDestination()
        destination.onConversionDataFailed(RuntimeException("gcd error"))
        destination.onConversionDataReady(nonOrganicConversion())

        deliverInitial(destination)

        assertEquals(listOf("Install Attributed"), tracked.map { it.first })
        assertTrue(prefs.getBoolean(AppsFlyerDestination.CONV_KEY, false))
    }

    @Test
    fun pendingSuccessThenSuccessSecondCampaignWins() {
        val destination = makeDestination()
        destination.onConversionDataReady(nonOrganicConversion())
        destination.onConversionDataReady(nonOrganicConversion() + ("campaign" to "winter"))

        deliverInitial(destination)

        assertEquals(listOf("Install Attributed"), tracked.map { it.first })
        val campaign = tracked[0].second!!["campaign"]!!.jsonObject
        assertEquals("winter", campaign["name"]?.jsonPrimitive?.content)
        assertTrue(prefs.getBoolean(AppsFlyerDestination.CONV_KEY, false))
    }

    @Test
    fun defaultSettingsKeepHolding() {
        val destination = makeDestination(reporters = listOf(null, reporter))
        destination.onConversionDataReady(nonOrganicConversion())

        destination.update(defaultSegmentSettings(), UpdateType.Initial)
        assertTrue(tracked.isEmpty())
        assertEquals(2, registerCount)

        destination.update(settings(true), UpdateType.Refresh)
        assertEquals(listOf("Install Attributed"), tracked.map { it.first })
        assertEquals(2, registerCount)
    }

    @Test
    fun refreshUpdatesFlag() {
        val destination = makeDestination()
        deliverInitial(destination, trackAttributionData = false)
        destination.update(settings(true), UpdateType.Refresh)

        destination.onConversionDataReady(nonOrganicConversion())
        assertEquals(listOf("Install Attributed"), tracked.map { it.first })

        tracked.clear()
        prefs.edit().remove(AppsFlyerDestination.CONV_KEY).commit()
        destination.update(settings(false), UpdateType.Refresh)
        destination.onConversionDataReady(nonOrganicConversion())

        assertTrue(tracked.isEmpty())

        destination.update(settings(true), UpdateType.Refresh)

        assertEquals(listOf("Install Attributed"), tracked.map { it.first })
        assertTrue(prefs.getBoolean(AppsFlyerDestination.CONV_KEY, false))
    }

    @Test
    fun truthyFlagValuesEnableAttribution() {
        for (value in listOf<Any>(true, 1, "true", "TRUE", "1", "yes")) {
            tracked.clear()
            prefs.edit().remove(AppsFlyerDestination.CONV_KEY).commit()
            val destination = makeDestination()
            deliverInitial(destination, trackAttributionData = value)

            destination.onConversionDataReady(nonOrganicConversion())

            assertEquals("value: $value", listOf("Install Attributed"), tracked.map { it.first })
        }
    }

    @Test
    fun falsyFlagValuesDisableAttribution() {
        for (value in listOf<Any?>(null, false, 0, 2, -1, "false", "0", "2", "abc", JsonNull)) {
            tracked.clear()
            val destination = makeDestination()
            deliverInitial(destination, trackAttributionData = value)

            destination.onConversionDataReady(nonOrganicConversion())

            assertTrue("value: $value", tracked.isEmpty())
        }
    }

    @Test
    fun installFlagNotSetWithoutAnalytics() {
        val destination = makeDestination(withTrackOverride = false)
        deliverInitial(destination)

        destination.onConversionDataReady(nonOrganicConversion())

        assertFalse(prefs.getBoolean(AppsFlyerDestination.CONV_KEY, false))
    }

    @Test
    fun conversionFailureNoEvent() {
        val destination = makeDestination()
        destination.setup(mock(Analytics::class.java))
        deliverInitial(destination)

        captureSegmentLogs { logs ->
            destination.onConversionDataFailed(RuntimeException("network error"))

            assertEquals(1, logs.size)
            assertTrue(logs[0], logs[0].contains("conversion data failed"))
            assertTrue(logs[0], logs[0].contains("network error"))
        }

        assertTrue(tracked.isEmpty())
        assertFalse(prefs.getBoolean(AppsFlyerDestination.CONV_KEY, false))
    }

    // --- Deep links ---

    @Test
    fun deferredDeepLinkEvent() {
        val destination = makeDestination()
        val result = makeDeepLinkResult(
            found = true,
            isDeferred = true,
            mediaSource = "email",
            campaign = "winter",
            deepLinkValue = "shoes"
        )
        destination.onDeepLinkResolved(result)
        deliverInitial(destination, trackAttributionData = false)
        destination.onDeepLinkResolved(result)

        assertEquals(listOf("Deferred Deep Link", "Deferred Deep Link"), tracked.map { it.first })
        for ((_, props) in tracked) {
            assertEquals("AppsFlyer", props!!["provider"]?.jsonPrimitive?.content)
            assertEquals(
                "source=email;name=winter;product=shoes",
                props["campaign"]?.jsonPrimitive?.content
            )
        }
    }

    @Test
    fun directDeepLinkEvent() {
        val destination = makeDestination()
        deliverInitial(destination)

        destination.onDeepLinkResolved(
            makeDeepLinkResult(
                found = true,
                isDeferred = false,
                mediaSource = "sms",
                campaign = "spring",
                deepLinkValue = "hats"
            )
        )

        assertEquals(listOf("Direct Deep Link"), tracked.map { it.first })
        val props = tracked[0].second!!
        assertEquals("AppsFlyer", props["provider"]?.jsonPrimitive?.content)
        assertEquals(
            "source=sms;name=spring;product=hats",
            props["campaign"]?.jsonPrimitive?.content
        )
    }

    @Test
    fun deepLinkNotFoundOrErrorNoEvent() {
        val destination = makeDestination()
        deliverInitial(destination)

        destination.onDeepLinkResolved(makeDeepLinkResult(found = false, error = null))
        destination.onDeepLinkResolved(
            makeDeepLinkResult(found = false, error = DeepLinkResult.Error.NETWORK)
        )

        assertTrue(tracked.isEmpty())
    }

    @Test
    fun deepLinkMissingFields() {
        val destination = makeDestination()

        destination.onDeepLinkResolved(
            makeDeepLinkResult(
                found = true,
                isDeferred = false,
                mediaSource = null,
                campaign = null,
                deepLinkValue = null
            )
        )

        assertEquals(listOf("Direct Deep Link"), tracked.map { it.first })
        assertEquals(
            "source=;name=;product=",
            tracked[0].second!!["campaign"]?.jsonPrimitive?.content
        )
    }

    @Test
    fun deepLinkBeforeSetupIsFlushed() {
        val destination = makeDestination(withTrackOverride = false)
        destination.onDeepLinkResolved(
            makeDeepLinkResult(
                found = true,
                isDeferred = true,
                mediaSource = "email",
                campaign = "winter",
                deepLinkValue = "shoes"
            )
        )

        val analytics = mock(Analytics::class.java)
        destination.setup(analytics)

        val expectedProps = buildJsonObject {
            put("provider", "AppsFlyer")
            put("campaign", "source=email;name=winter;product=shoes")
        }
        verify(analytics).track("Deferred Deep Link", expectedProps)

        destination.setup(analytics)
        verifyNoMoreInteractions(analytics)
    }

    // --- Track ---

    @Test
    fun trackMapsRevenuePriceCurrency() {
        val destination = makeDestination()

        destination.track(
            TrackEvent(
                event = "Purchase",
                properties = buildJsonObject {
                    put("revenue", 10.1)
                    put("price", "4.5")
                    put("currency", "ILS")
                    put("sku", "A1")
                }
            )
        )

        assertEquals(1, reporter.events.size)
        val (name, values) = reporter.events[0]
        assertEquals("Purchase", name)
        assertEquals(10.1, (values["af_revenue"] as Number).toDouble(), 0.0001)
        assertEquals(4.5, (values["af_price"] as Number).toDouble(), 0.0001)
        assertEquals("ILS", values["af_currency"])
        assertNull(values["revenue"])
        assertNull(values["price"])
        assertNull(values["currency"])
        assertEquals("A1", values["sku"])
    }

    @Test
    fun trackMapsKeysIndependently() {
        val destination = makeDestination()

        destination.track(
            TrackEvent(event = "RevOnly", properties = buildJsonObject { put("revenue", "12.5") })
        )
        destination.track(
            TrackEvent(event = "PriceOnly", properties = buildJsonObject { put("price", 3) })
        )
        destination.track(
            TrackEvent(event = "CurrOnly", properties = buildJsonObject { put("currency", "USD") })
        )

        assertEquals(3, reporter.events.size)
        assertEquals(12.5, (reporter.events[0].second["af_revenue"] as Number).toDouble(), 0.0001)
        assertNull(reporter.events[0].second["revenue"])

        assertEquals(3.0, (reporter.events[1].second["af_price"] as Number).toDouble(), 0.0001)
        assertNull(reporter.events[1].second["price"])

        assertEquals("USD", reporter.events[2].second["af_currency"])
        assertNull(reporter.events[2].second["currency"])
    }

    @Test
    fun trackRejectsInvalidRevenueAndPrice() {
        val destination = makeDestination()

        val cases: List<Pair<JsonPrimitive, Any>> = listOf(
            JsonPrimitive("abc") to "abc",
            JsonPrimitive("NaN") to "NaN",
            JsonPrimitive("Infinity") to "Infinity",
            JsonPrimitive(Double.NaN) to Double.NaN,
            JsonPrimitive(Double.POSITIVE_INFINITY) to Double.POSITIVE_INFINITY,
            JsonPrimitive(true) to true,
        )
        for ((bad, _) in cases) {
            destination.track(
                TrackEvent(
                    event = "Purchase",
                    properties = buildJsonObject {
                        put("revenue", bad)
                        put("price", bad)
                        put("currency", 5)
                    }
                )
            )
        }

        assertEquals(cases.size, reporter.events.size)
        for ((index, event) in reporter.events.withIndex()) {
            val values = event.second
            val expected = cases[index].second
            assertNull(values["af_revenue"])
            assertNull(values["af_price"])
            assertNull(values["af_currency"])
            assertEquals(expected, values["revenue"])
            assertEquals(expected, values["price"])
            assertEquals(5L, values["currency"])
        }
    }

    @Test
    fun trackArrayNullAndNonPrimitiveSpecialKeys() {
        val destination = makeDestination()

        destination.track(
            TrackEvent(
                event = "Complex",
                properties = buildJsonObject {
                    put("tags", JsonArray(listOf(JsonPrimitive("a"), JsonPrimitive(1), JsonNull, JsonPrimitive(true))))
                    put("nothing", JsonNull)
                    put("nested", buildJsonObject {
                        put("keep", "x")
                        put("gone", JsonNull)
                    })
                    put("revenue", buildJsonObject { put("amount", 5) })
                    put("price", JsonArray(listOf(JsonPrimitive(1), JsonNull)))
                    put("currency", buildJsonObject { put("code", "USD") })
                }
            )
        )
        destination.track(
            TrackEvent(
                event = "NullSpecials",
                properties = buildJsonObject {
                    put("revenue", JsonNull)
                    put("price", JsonNull)
                    put("currency", JsonNull)
                }
            )
        )
        destination.track(
            TrackEvent(
                event = "ArrayCurrency",
                properties = buildJsonObject { put("currency", JsonArray(listOf(JsonPrimitive("USD")))) }
            )
        )

        assertEquals(3, reporter.events.size)

        val complex = reporter.events[0].second
        assertEquals(listOf("a", 1L, true), complex["tags"])
        assertFalse(complex.containsKey("nothing"))
        assertEquals(mapOf("keep" to "x"), complex["nested"])
        assertEquals(mapOf("amount" to 5L), complex["revenue"])
        assertEquals(listOf(1L), complex["price"])
        assertEquals(mapOf("code" to "USD"), complex["currency"])
        assertFalse(complex.containsKey("af_revenue"))
        assertFalse(complex.containsKey("af_price"))
        assertFalse(complex.containsKey("af_currency"))

        assertTrue(reporter.events[1].second.isEmpty())

        val arrayCurrency = reporter.events[2].second
        assertEquals(listOf("USD"), arrayCurrency["currency"])
        assertFalse(arrayCurrency.containsKey("af_currency"))
    }

    @Test
    fun trackWithoutSpecialKeysOrProperties() {
        val destination = makeDestination()

        destination.track(
            TrackEvent(
                event = "Viewed",
                properties = buildJsonObject {
                    put("sku", "A1")
                    put("nested", buildJsonObject { put("tier", "gold") })
                }
            )
        )
        destination.track(TrackEvent(event = "Empty", properties = emptyJsonObject))

        assertEquals(2, reporter.events.size)
        assertEquals("Viewed", reporter.events[0].first)
        assertEquals("A1", reporter.events[0].second["sku"])
        assertEquals(mapOf("tier" to "gold"), reporter.events[0].second["nested"])
        assertEquals("Empty", reporter.events[1].first)
        assertTrue(reporter.events[1].second.isEmpty())
    }

    @Test
    fun trackFilteredNames() {
        val destination = makeDestination()
        val filtered = listOf(
            "Install Attributed",
            "Organic Install",
            "Deep Link Opened",
            "Direct Deep Link",
            "Deferred Deep Link",
            "Application Backgrounded",
            "Application Opened",
            "Application Foregrounded",
        )

        for (name in filtered) {
            val result = destination.track(
                TrackEvent(event = name, properties = buildJsonObject { put("revenue", 1) })
            )
            assertNull("Expected filtered event to return null: $name", result)
        }

        assertTrue(reporter.events.isEmpty())
    }

    // --- Identify ---

    @Test
    fun identifyWritesNothing() {
        val mockSdk = mock(AppsFlyerLib::class.java)
        mockStatic(AppsFlyerLib::class.java).use { staticSdk ->
            staticSdk.`when`<AppsFlyerLib>(AppsFlyerLib::getInstance).thenReturn(mockSdk)

            val destination = makeDestination()
            val event = IdentifyEvent(
                userId = "user-1",
                traits = buildJsonObject {
                    put("email", "a@b.com")
                    put("currencyCode", "EUR")
                }
            )
            val result = destination.identify(event) as? IdentifyEvent

            assertEquals("user-1", result?.userId)
            assertTrue(reporter.events.isEmpty())
            verifyNoInteractions(mockSdk)
        }
    }
}

private class FakeReporter : AdapterReporter {
    val events: MutableList<Pair<String, Map<String, Any>>> =
        Collections.synchronizedList(mutableListOf())
    val pluginInfos: MutableList<PluginInfo> =
        Collections.synchronizedList(mutableListOf())

    override fun reportEvent(name: String?, values: Map<String, Any>?) {
        events.add((name ?: "") to (values ?: emptyMap()))
    }

    override fun reportPluginInfo(pluginInfo: PluginInfo) {
        pluginInfos.add(pluginInfo)
    }
}
