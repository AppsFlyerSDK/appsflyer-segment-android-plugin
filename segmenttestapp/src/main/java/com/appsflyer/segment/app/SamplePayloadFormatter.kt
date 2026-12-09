package com.appsflyer.segment.app

import com.appsflyer.share.deeplink.DeepLinkResult
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.json.JSONArray
import org.json.JSONObject

object SamplePayloadFormatter {
    const val DEFAULT_CONVERSION_TEXT = "Waiting for conversion data…"
    const val DEFAULT_DEEPLINK_TEXT = "No deeplink yet"
    const val DEFAULT_PROPERTIES_JSON = "{\"foo\":\"bar\",\"revenue\":1.5}"

    private const val INVALID_PROPERTIES = "Properties must be a JSON object"

    @OptIn(ExperimentalSerializationApi::class)
    private val prettyJson = Json {
        prettyPrint = true
        prettyPrintIndent = "  "
    }

    data class DeepLinkPresentation(
        val summary: String,
        val shouldPresentSheet: Boolean,
    )

    sealed interface CustomTrackValidation {
        data class Valid(val eventName: String, val properties: JsonObject) : CustomTrackValidation
        data class Invalid(val message: String) : CustomTrackValidation
    }

    fun formatMap(map: Map<*, *>): String = prettyJson.encodeToString(JsonElement.serializer(), toJsonObject(map))

    fun formatError(message: String?): String = formatMap(mapOf("error" to (message ?: "Unknown error")))

    fun formatDeepLink(result: DeepLinkResult): DeepLinkPresentation {
        val label = when (result.status) {
            DeepLinkResult.Status.FOUND -> "FOUND"
            DeepLinkResult.Status.NOT_FOUND -> "NOT_FOUND"
            DeepLinkResult.Status.ERROR -> "ERROR"
        }
        val link = result.deepLink
        return formatDeepLinkFields(
            statusLabel = label,
            deepLinkValue = link?.deepLinkValue,
            clickEvent = link?.clickEvent?.let { toJsonObject(it) },
            isFoundWithLink = result.status == DeepLinkResult.Status.FOUND && link != null,
        )
    }

    fun formatDeepLinkFields(
        statusLabel: String,
        deepLinkValue: String?,
        clickEvent: Map<*, *>?,
        isFoundWithLink: Boolean,
    ): DeepLinkPresentation {
        val fields = HashMap<String, Any?>()
        fields["status"] = statusLabel
        deepLinkValue?.let { fields["deeplinkValue"] = it }
        clickEvent?.let { fields["clickEvent"] = it }
        val summary = formatMap(fields).ifEmpty { DEFAULT_DEEPLINK_TEXT }
        return DeepLinkPresentation(summary, isFoundWithLink && summary.isNotEmpty())
    }

    fun validateCustomTrack(rawName: String, rawPropertiesJson: String): CustomTrackValidation {
        val name = rawName.trim()
        if (name.isEmpty()) return CustomTrackValidation.Invalid("Event name is required")
        val raw = rawPropertiesJson.trim()
        if (raw.isEmpty()) return CustomTrackValidation.Valid(name, buildJsonObject {})
        val element = try {
            Json.parseToJsonElement(raw)
        } catch (e: Exception) {
            return CustomTrackValidation.Invalid(INVALID_PROPERTIES)
        }
        return if (element is JsonObject) {
            CustomTrackValidation.Valid(name, element)
        } else {
            CustomTrackValidation.Invalid(INVALID_PROPERTIES)
        }
    }

    private fun toJsonObject(map: Map<*, *>): JsonObject =
        JsonObject(
            map.entries
                .map { it.key.toString() to toJsonElement(it.value) }
                .sortedBy { it.first }
                .toMap(LinkedHashMap())
        )

    private fun toJsonObject(json: JSONObject): JsonObject {
        val entries = ArrayList<Pair<String, JsonElement>>()
        val keys = json.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            entries.add(key to toJsonElement(json.opt(key)))
        }
        return JsonObject(entries.sortedBy { it.first }.toMap(LinkedHashMap()))
    }

    private fun toJsonElement(value: Any?): JsonElement = when (value) {
        null -> JsonNull
        is JsonElement -> value
        else -> nonNullElement(value)
    }

    // org.json.JSONObject.NULL is a private sentinel class; match by name to stay stub-safe.
    private fun nonNullElement(value: Any): JsonElement =
        if (value.javaClass.name == "org.json.JSONObject\$Null") JsonNull else convert(value)

    private fun convert(value: Any): JsonElement = when (value) {
        is Map<*, *> -> toJsonObject(value)
        is JSONObject -> toJsonObject(value)
        is JSONArray -> JsonArray((0 until value.length()).map { toJsonElement(value.opt(it)) })
        is Iterable<*> -> JsonArray(value.map { toJsonElement(it) })
        is Array<*> -> JsonArray(value.map { toJsonElement(it) })
        is Boolean -> JsonPrimitive(value)
        is Number -> numberElement(value)
        is String -> JsonPrimitive(value)
        else -> JsonPrimitive(value.toString())
    }

    private fun numberElement(n: Number): JsonElement {
        val d = n.toDouble()
        return if ((n is Double || n is Float) && !d.isFinite()) JsonPrimitive(n.toString()) else JsonPrimitive(n)
    }
}
