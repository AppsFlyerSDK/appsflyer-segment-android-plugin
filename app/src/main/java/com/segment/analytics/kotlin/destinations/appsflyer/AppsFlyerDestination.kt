package com.segment.analytics.kotlin.destinations.appsflyer

import android.content.Context
import android.content.SharedPreferences
import com.appsflyer.AppsFlyerLib
import com.appsflyer.share.AFInAppEventParameterName
import com.appsflyer.share.adapter.AdapterListener
import com.appsflyer.share.adapter.AdapterReporter
import com.appsflyer.share.deeplink.DeepLinkResult
import com.appsflyer.share.platform_extension.Plugin
import com.appsflyer.share.platform_extension.PluginInfo
import com.segment.analytics.kotlin.core.Analytics
import com.segment.analytics.kotlin.core.BaseEvent
import com.segment.analytics.kotlin.core.IdentifyEvent
import com.segment.analytics.kotlin.core.Settings
import com.segment.analytics.kotlin.core.TrackEvent
import com.segment.analytics.kotlin.core.platform.DestinationPlugin
import com.segment.analytics.kotlin.core.platform.Plugin as SegmentPlugin
import com.segment.analytics.kotlin.core.platform.VersionedPlugin
import com.segment.analytics.kotlin.core.platform.plugins.logger.log
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.util.Locale

class AppsFlyerDestination private constructor(
    private val register: (AdapterListener) -> AdapterReporter?,
    private val unregister: (AdapterListener) -> Unit,
    private val sharedPreferences: SharedPreferences,
    private val trackOverride: ((String, JsonObject?) -> Unit)? = null,
) : DestinationPlugin(), VersionedPlugin, AdapterListener {

    constructor(applicationContext: Context) : this(
        register = { AppsFlyerLib.getInstance().registerAdapterListener(it) },
        unregister = { AppsFlyerLib.getInstance().unregisterAdapterListener(it) },
        sharedPreferences = (applicationContext.applicationContext ?: applicationContext)
            .getSharedPreferences(AF_SEGMENT_SHARED_PREF, Context.MODE_PRIVATE),
        trackOverride = null,
    )

    private sealed interface ConversionResult {
        data class Success(val data: Map<String, Any?>) : ConversionResult
        data class Failure(val error: Throwable) : ConversionResult
    }

    override val key: String = KEY

    private val stateLock = Any()
    private val installLock = Any()
    private val registerLock = Any()

    private var reporter: AdapterReporter? = null
    private var isShutDown = false
    private var attributionEnabled = false
    private var pending: ConversionResult? = null
    private var attachedAnalytics: Analytics? = null
    private val pendingDeepLinks = mutableListOf<Pair<String, JsonObject>>()

    init {
        registerAndReportPluginInfo()
    }

    override fun version(): String = PLUGIN_VERSION

    override fun setup(analytics: Analytics) {
        super.setup(analytics)
        val deepLinks: List<Pair<String, JsonObject>>
        val wasShutDown: Boolean
        var held: ConversionResult? = null
        synchronized(stateLock) {
            attachedAnalytics = analytics
            deepLinks = pendingDeepLinks.toList()
            pendingDeepLinks.clear()
            wasShutDown = isShutDown
            isShutDown = false
            if (attributionEnabled) {
                held = pending
                pending = null
            }
        }
        for ((name, props) in deepLinks) {
            emit(name, props)
        }
        held?.let { forward(it) }
        if (wasShutDown) {
            registerAndReportPluginInfo()
        }
    }

    override fun update(settings: Settings, type: SegmentPlugin.UpdateType) {
        super.update(settings, type)
        val integration = settings.integrations[key] as? JsonObject

        val needsRetry: Boolean
        var held: ConversionResult? = null
        synchronized(stateLock) {
            // al: spec override, tech design/Jira registers on initial update only vs conversation instruction to keep retrying while reporter == null. Leave until the artifact catches up.
            needsRetry = !isShutDown && reporter == null
            // al: spec override, tech design/Jira resolves trackAttributionData once on initial update and clears pending when false vs conversation instruction to re-read on every update and keep pending until enabled. Leave until the artifact catches up.
            if (!isShutDown && integration != null) {
                attributionEnabled = isTrue(integration[TRACK_ATTRIBUTION_DATA_KEY])
                if (attributionEnabled && (attachedAnalytics != null || trackOverride != null)) {
                    held = pending
                    pending = null
                }
            }
        }

        if (needsRetry) {
            registerAndReportPluginInfo()
        }
        held?.let { forward(it) }
    }

    override fun shutdown() {
        synchronized(registerLock) {
            synchronized(stateLock) {
                reporter = null
                isShutDown = true
                attachedAnalytics = null
                pending = null
                pendingDeepLinks.clear()
            }
            unregister(this)
        }
    }

    override fun identify(payload: IdentifyEvent): BaseEvent? = payload

    override fun track(payload: TrackEvent): BaseEvent? {
        if (payload.event in FILTERED_EVENTS) {
            return null
        }

        val values = transformProperties(payload.properties)

        var currentReporter: AdapterReporter?
        val shouldRetry: Boolean
        synchronized(stateLock) {
            currentReporter = reporter
            shouldRetry = !isShutDown && currentReporter == null
        }

        // al: spec override, tech design/Jira registers on initial update only vs conversation instruction to retry on track while reporter == null and log drops. Leave until the artifact catches up.
        if (shouldRetry) {
            currentReporter = registerAndReportPluginInfo()
        }

        val activeReporter = currentReporter
        if (activeReporter == null) {
            safeLog("AppsFlyer SDK unavailable; dropped event '${payload.event}'")
            return payload
        }

        activeReporter.reportEvent(payload.event, values)
        return payload
    }

    override fun onConversionDataReady(data: Map<String, Any?>) {
        handle(ConversionResult.Success(data))
    }

    override fun onConversionDataFailed(error: Throwable) {
        handle(ConversionResult.Failure(error))
    }

    override fun onDeepLinkResolved(result: DeepLinkResult) {
        if (result.status != DeepLinkResult.Status.FOUND) {
            safeLog("AppsFlyer deep link not resolved (status: ${result.status})")
            return
        }
        val link = result.deepLink
        val name = if (link?.isDeferred == true) "Deferred Deep Link" else "Direct Deep Link"
        val properties = buildJsonObject {
            put("provider", KEY)
            put(
                "campaign",
                "source=${link?.mediaSource.orEmpty()};name=${link?.campaign.orEmpty()};product=${link?.deepLinkValue.orEmpty()}"
            )
        }
        synchronized(stateLock) {
            if (isShutDown) return
            if (trackOverride == null && attachedAnalytics == null) {
                pendingDeepLinks.add(name to properties)
                return
            }
        }
        emit(name, properties)
    }

    private fun registerAndReportPluginInfo(): AdapterReporter? {
        synchronized(registerLock) {
            synchronized(stateLock) {
                if (isShutDown) return null
                reporter?.let { return it }
            }

            val newReporter = register(this) ?: return null

            val aborted = synchronized(stateLock) { isShutDown }
            if (aborted) {
                unregister(this)
                return null
            }

            newReporter.reportPluginInfo(
                PluginInfo(
                    Plugin.SEGMENT,
                    PLUGIN_VERSION,
                    mapOf("Segment" to "Analytics-Kotlin", "Platform" to "Android")
                )
            )
            synchronized(stateLock) { reporter = newReporter }
            return newReporter
        }
    }

    private fun handle(result: ConversionResult) {
        val forwardNow = synchronized(stateLock) {
            if (isShutDown) return
            if (!attributionEnabled || (attachedAnalytics == null && trackOverride == null)) {
                pending = result
                false
            } else {
                true
            }
        }
        if (forwardNow) {
            forward(result)
        }
    }

    private fun forward(result: ConversionResult) {
        when (result) {
            is ConversionResult.Success -> forwardInstallAttributed(result.data)
            is ConversionResult.Failure -> safeLog("AppsFlyer conversion data failed: ${result.error}")
        }
    }

    private fun forwardInstallAttributed(data: Map<String, Any?>) = synchronized(installLock) {
        if (sharedPreferences.getBoolean(CONV_KEY, false)) return@synchronized

        val status = data["af_status"] as? String
        val sent = if (status.equals("Non-organic", ignoreCase = true)) {
            emit("Install Attributed", buildInstallAttributedProperties(data))
        } else {
            emit("Organic Install", null)
        }

        if (sent) {
            sharedPreferences.edit().putBoolean(CONV_KEY, true).apply()
        }
    }

    private fun emit(name: String, properties: JsonObject?): Boolean {
        trackOverride?.let {
            it(name, properties)
            return true
        }
        val currentAnalytics = synchronized(stateLock) { attachedAnalytics } ?: return false
        if (properties != null) {
            currentAnalytics.track(name, properties)
        } else {
            currentAnalytics.track(name)
        }
        return true
    }

    private fun safeLog(message: String) {
        val currentAnalytics = synchronized(stateLock) { attachedAnalytics } ?: return
        runCatching { currentAnalytics.log(message) }
    }

    companion object {
        const val KEY = "AppsFlyer"
        internal const val AF_SEGMENT_SHARED_PREF = "appsflyer-segment-data"
        internal const val CONV_KEY = "AF_onConversion_Data"
        internal const val PLUGIN_VERSION = "7.1.0"
        private const val TRACK_ATTRIBUTION_DATA_KEY = "trackAttributionData"

        private val FILTERED_EVENTS = setOf(
            "Install Attributed",
            "Organic Install",
            "Deep Link Opened",
            "Direct Deep Link",
            "Deferred Deep Link",
            "Application Backgrounded",
            "Application Opened",
            "Application Foregrounded",
        )

        @JvmSynthetic
        internal fun create(
            register: (AdapterListener) -> AdapterReporter?,
            unregister: (AdapterListener) -> Unit,
            sharedPreferences: SharedPreferences,
            trackOverride: ((String, JsonObject?) -> Unit)? = null,
        ): AppsFlyerDestination = AppsFlyerDestination(
            register = register,
            unregister = unregister,
            sharedPreferences = sharedPreferences,
            trackOverride = trackOverride,
        )

        // al: spec override, original spec required JSON Bool only vs conversation instruction to accept 6.x truthy strings and numbers. Leave until the artifact catches up.
        private fun isTrue(element: JsonElement?): Boolean {
            if (element !is JsonPrimitive || element is JsonNull) return false
            if (!element.isString) {
                element.booleanOrNull?.let { return it }
                element.doubleOrNull?.let { return it == 1.0 }
                return false
            }
            return when (element.content.trim().lowercase(Locale.ROOT)) {
                "true", "1", "yes" -> true
                else -> false
            }
        }

        private fun parseFiniteNumber(element: JsonElement): Double? {
            if (element !is JsonPrimitive || element is JsonNull) return null
            if (!element.isString) {
                if (element.booleanOrNull != null) return null
                val num = element.doubleOrNull ?: return null
                return if (num.isFinite()) num else null
            }
            val parsed = element.content.trim().toDoubleOrNull() ?: return null
            return if (parsed.isFinite()) parsed else null
        }

        private fun toPlainValue(element: JsonElement): Any? = when (element) {
            is JsonNull -> null
            is JsonPrimitive -> {
                if (element.isString) {
                    element.content
                } else {
                    element.booleanOrNull
                        ?: element.longOrNull
                        ?: element.doubleOrNull
                        ?: element.content
                }
            }
            is JsonObject -> buildMap {
                for ((k, v) in element) {
                    toPlainValue(v)?.let { put(k, it) }
                }
            }
            is JsonArray -> element.mapNotNull { toPlainValue(it) }
        }

        private fun transformProperties(properties: JsonObject): Map<String, Any> {
            val result = LinkedHashMap<String, Any>(properties.size)
            for ((k, v) in properties) {
                if (k == "revenue" || k == "price" || k == "currency") continue
                toPlainValue(v)?.let { result[k] = it }
            }
            properties["revenue"]?.let { elem ->
                val num = parseFiniteNumber(elem)
                if (num != null) {
                    result[AFInAppEventParameterName.REVENUE] = num
                } else {
                    toPlainValue(elem)?.let { result["revenue"] = it }
                }
            }
            properties["price"]?.let { elem ->
                val num = parseFiniteNumber(elem)
                if (num != null) {
                    result[AFInAppEventParameterName.PRICE] = num
                } else {
                    toPlainValue(elem)?.let { result["price"] = it }
                }
            }
            properties["currency"]?.let { elem ->
                if (elem is JsonPrimitive && elem.isString) {
                    result[AFInAppEventParameterName.CURRENCY] = elem.content
                } else {
                    toPlainValue(elem)?.let { result["currency"] = it }
                }
            }
            return result
        }

        private fun buildInstallAttributedProperties(data: Map<String, Any?>): JsonObject =
            buildJsonObject {
                for ((k, v) in data) {
                    if (k != "media_source" && k != "adgroup" && k != "campaign" && k != "provider") {
                        put(k, toJsonElement(v))
                    }
                }
                put("provider", KEY)
                put("campaign", buildJsonObject {
                    put("source", data["media_source"]?.toString() ?: "")
                    put("name", data["campaign"]?.toString() ?: "")
                    put("ad_group", data["adgroup"]?.toString() ?: "")
                })
            }

        private fun toJsonElement(value: Any?): JsonElement = when (value) {
            null -> JsonNull
            is JsonElement -> value
            is Boolean -> JsonPrimitive(value)
            is Double -> if (value.isFinite()) JsonPrimitive(value) else JsonNull
            is Float -> if (value.isFinite()) JsonPrimitive(value) else JsonNull
            is Number -> JsonPrimitive(value)
            is String -> JsonPrimitive(value)
            is Map<*, *> -> buildJsonObject {
                for ((k, v) in value) {
                    put(k.toString(), toJsonElement(v))
                }
            }
            is Iterable<*> -> buildJsonArray {
                for (item in value) {
                    add(toJsonElement(item))
                }
            }
            is Array<*> -> buildJsonArray {
                for (item in value) {
                    add(toJsonElement(item))
                }
            }
            else -> JsonPrimitive(value.toString())
        }
    }
}
