package com.appsflyer.segment.app

import com.appsflyer.segment.app.SamplePayloadFormatter.CustomTrackValidation
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SamplePayloadFormatterTest {

    @Test
    fun formatMap_sortsKeysRecursivelyAndPrettyPrintsWithTwoSpaces() {
        val out = SamplePayloadFormatter.formatMap(
            mapOf("b" to mapOf("z" to 1, "a" to 2), "a" to "x")
        )
        val expected = """
            {
              "a": "x",
              "b": {
                "a": 2,
                "z": 1
              }
            }
        """.trimIndent()
        assertEquals(expected, out)
    }

    @Test
    fun formatMap_handlesPrimitivesNullsListsAndNonFiniteNumbers() {
        val out = SamplePayloadFormatter.formatMap(
            mapOf(
                "bool" to true,
                "nil" to null,
                "list" to listOf(1, "two", mapOf("k" to 3.5)),
                "nan" to Double.NaN,
                "arr" to arrayOf("a", "b"),
                "obj" to StringBuilder("custom"),
            )
        )
        val expected = """
            {
              "arr": [
                "a",
                "b"
              ],
              "bool": true,
              "list": [
                1,
                "two",
                {
                  "k": 3.5
                }
              ],
              "nan": "NaN",
              "nil": null,
              "obj": "custom"
            }
        """.trimIndent()
        assertEquals(expected, out)
    }

    @Test
    fun formatError_wrapsMessageAndHandlesNull() {
        assertEquals("{\n  \"error\": \"boom\"\n}", SamplePayloadFormatter.formatError("boom"))
        assertEquals("{\n  \"error\": \"Unknown error\"\n}", SamplePayloadFormatter.formatError(null))
    }

    @Test
    fun validate_blankNameIsInvalid() {
        assertEquals(
            CustomTrackValidation.Invalid("Event name is required"),
            SamplePayloadFormatter.validateCustomTrack("   ", "{}")
        )
        assertEquals(
            CustomTrackValidation.Invalid("Event name is required"),
            SamplePayloadFormatter.validateCustomTrack("", "")
        )
    }

    @Test
    fun validate_blankPropertiesYieldEmptyObjectAndTrimmedName() {
        assertEquals(
            CustomTrackValidation.Valid("purchase", JsonObject(emptyMap())),
            SamplePayloadFormatter.validateCustomTrack("  purchase ", "  \n ")
        )
    }

    @Test
    fun validate_objectWithMixedTypesIsValid() {
        val result = SamplePayloadFormatter.validateCustomTrack(
            "evt", SamplePayloadFormatter.DEFAULT_PROPERTIES_JSON
        )
        val expected = JsonObject(mapOf("foo" to JsonPrimitive("bar"), "revenue" to JsonPrimitive(1.5)))
        assertEquals(CustomTrackValidation.Valid("evt", expected), result)
    }

    @Test
    fun validate_malformedOrNonObjectJsonIsInvalid() {
        val invalid = CustomTrackValidation.Invalid("Properties must be a JSON object")
        listOf("{not json", "[1,2]", "\"hello\"", "42").forEach {
            assertEquals(it, invalid, SamplePayloadFormatter.validateCustomTrack("evt", it))
        }
    }

    @Test
    fun deepLink_foundWithLinkPresentsSheetAndIncludesFields() {
        val p = SamplePayloadFormatter.formatDeepLinkFields(
            statusLabel = "FOUND",
            deepLinkValue = "promo",
            clickEvent = mapOf("z" to 1, "a" to "x"),
            isFoundWithLink = true,
        )
        assertTrue(p.shouldPresentSheet)
        val expected = """
            {
              "clickEvent": {
                "a": "x",
                "z": 1
              },
              "deeplinkValue": "promo",
              "status": "FOUND"
            }
        """.trimIndent()
        assertEquals(expected, p.summary)
    }

    @Test
    fun deepLink_notFoundAndErrorDoNotPresentSheet() {
        listOf("NOT_FOUND", "ERROR").forEach { label ->
            val p = SamplePayloadFormatter.formatDeepLinkFields(label, null, null, false)
            assertFalse(label, p.shouldPresentSheet)
            assertEquals("{\n  \"status\": \"$label\"\n}", p.summary)
        }
    }
}
