package com.appsonar.thellmadventure.data

/**
 * Tolerant enum parser (pattern from Kap-Krakenzahn): unknown names – for
 * example from older/newer saves or invalid AI answers – yield null
 * instead of an exception.
 */
inline fun <reified T : Enum<T>> enumOrNull(name: String?): T? =
    name?.let { n -> runCatching { enumValueOf<T>(n.trim().uppercase()) }.getOrNull() }
