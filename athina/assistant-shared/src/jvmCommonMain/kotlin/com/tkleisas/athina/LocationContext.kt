package com.tkleisas.athina

import com.tkleisas.athina.speech.core.DeviceLocation
import java.util.Locale

/**
 * Adds the cached approximate location to the agent system prompt when enabled.
 * The cached value is stable between refreshes so llama.cpp can reuse its KV prefix cache.
 */
internal fun appendDeviceContext(basePrompt: String, location: DeviceLocation?, enabled: Boolean): String {
    if (!enabled || location == null) return basePrompt
    val place = location.place?.trim()?.takeIf { it.isNotEmpty() }
    val coords = String.format(Locale.US, "%.4f, %.4f", location.latitude, location.longitude)
    val details = buildList {
        if (place != null) add(place)
        add(coords)
        location.accuracyMeters?.let { add("±${it.toInt()} m") }
    }.joinToString(" · ")
    return basePrompt.trimEnd() +
        "\n\nUser device context: approximate location is $details. " +
        "Use it only when relevant; do not reveal exact coordinates unless the user asks."
}

/** Compact label for the Location context row in the UI. */
internal fun describeDeviceLocation(location: DeviceLocation): String {
    val coords = String.format(Locale.US, "%.4f, %.4f", location.latitude, location.longitude)
    val parts = buildList {
        location.place?.trim()?.takeIf { it.isNotEmpty() }?.let { add(it) }
        add(coords)
        location.accuracyMeters?.let { add("±${it.toInt()} m") }
    }
    return parts.joinToString(" · ")
}

/**
 * Parses a manual location override like `37.9838,23.7275,Athens, Greece`
 * (used on desktop via `ATHINA_LOCATION` / `-Dathina.location`).
 */
internal fun parseLocationSpec(raw: String?): DeviceLocation? {
    val trimmed = raw?.trim().orEmpty()
    if (trimmed.isEmpty()) return null
    val parts = trimmed.split(",", limit = 3).map { it.trim() }
    if (parts.size < 2) return null
    val latitude = parts[0].toDoubleOrNull() ?: return null
    val longitude = parts[1].toDoubleOrNull() ?: return null
    if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return null
    val place = parts.getOrNull(2)?.takeIf { it.isNotEmpty() }
    return DeviceLocation(
        latitude = latitude,
        longitude = longitude,
        place = place,
        provider = "manual",
    )
}
