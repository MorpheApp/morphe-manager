/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-manager
 */

package app.morphe.manager.patcher.patch

import app.morphe.manager.patcher.logger.Logger
import app.morphe.patcher.patch.Patch
import app.morphe.patcher.patch.coerceOptionValue
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

/**
 * [value] as a [JsonElement], the form a run is handed its option values in. Numbers keep only
 * their value, which is all [coerceOptionValue] needs to give them the type the option declares.
 */
fun optionValueToJson(value: Any?): JsonElement = when (value) {
    null           -> JsonNull
    is String      -> JsonPrimitive(value)
    is Boolean     -> JsonPrimitive(value)
    is Number      -> JsonPrimitive(value)
    is Iterable<*> -> JsonArray(value.map(::optionValueToJson))
    is Array<*>    -> JsonArray(value.map(::optionValueToJson))
    else           -> JsonPrimitive(value.toString())
}

/** The value [optionValueToJson] turned into [element]. */
fun optionValueFromJson(element: JsonElement): Any? = when (element) {
    is JsonNull      -> null
    is JsonPrimitive -> when {
        element.isString -> element.content
        else             -> element.booleanOrNull ?: element.longOrNull ?: element.doubleOrNull ?: element.content
    }
    is JsonArray     -> element.map(::optionValueFromJson)
    is JsonObject    -> element.toString()
}

/**
 * Applies [options] to the patches of one bundle, each value converted to the type its option
 * declares. Which patches [options] covers is decided before the run, not here.
 */
fun Map<String, Patch>.applyPatchOptions(
    options: Map<String, Map<String, Any?>>,
    logger: Logger
) = options.forEach { (patchName, patchOptions) ->
    val patch = this[patchName] ?: return@forEach

    patchOptions.forEach setOption@{ (key, value) ->
        // Writing null would erase the default the patch falls back to
        if (value == null) return@setOption

        if (key !in patch.options) {
            return@setOption logger.warn("Patch \"$patchName\" does not have the option \"$key\"")
        }

        val option = patch.options[key]
        val coerced = coerceOptionValue(option.type, value) ?: return@setOption logger.warn(
            "Option \"$key\" of the \"$patchName\" patch does not accept \"$value\" as ${option.type}"
        )

        patch.options[key] = coerced
    }
}
