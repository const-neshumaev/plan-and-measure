package com.planmeasure.plan3d

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * JSON codec for 3D plan documents.
 *
 * Unknown keys are ignored and defaults fill older fields, the same compatibility rule as other
 * documents. The base drawing is encoded as a nested plan document, so it keeps its own codec.
 */
object Plan3dJson {

    private val format = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    fun encode(document: Plan3dDocument): String = format.encodeToString(document)

    fun decode(text: String): Plan3dDocument = format.decodeFromString(text)
}
