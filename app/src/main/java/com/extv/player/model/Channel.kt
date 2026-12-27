package com.extv.player.model

/**
 * Represents a single TV channel entry in Ex-TV.
 */
data class Channel(
    val id: String,
    val number: Int,
    val name: String,
    val streamUrl: String,
    val category: String = "Umum",
    val logoUrl: String = "",
    val isFavorite: Boolean = false,
    val clearKey: String = "",
    val referer: String = "",
    val userAgent: String = ""
)
