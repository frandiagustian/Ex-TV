package com.extv.player.data

import com.extv.player.model.Channel
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/**
 * Parses M3U / M3U8 IPTV playlists from text, streams, or HTTP(S) URLs.
 */
object M3uParser {

    private val GROUP_REGEX = Regex("""group-title="([^"]*)"""", RegexOption.IGNORE_CASE)
    private val LOGO_REGEX = Regex("""tvg-logo="([^"]*)"""", RegexOption.IGNORE_CASE)

    /**
     * Downloads and parses an M3U playlist from the given URL.
     */
    fun parseFromUrl(playlistUrl: String, startNumber: Int = 1): List<Channel> {
        val url = URL(playlistUrl.trim())
        val conn = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 20000
            setRequestProperty("User-Agent", "Ex-TV/1.0")
            instanceFollowRedirects = true
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("HTTP $code dari server playlist")
            }
            conn.inputStream.use { stream ->
                return parseStream(stream, startNumber)
            }
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Parses an M3U playlist from an InputStream.
     */
    fun parseStream(inputStream: InputStream, startNumber: Int = 1): List<Channel> {
        val content = BufferedReader(InputStreamReader(inputStream, Charsets.UTF_8)).readText()
        return parseText(content, startNumber)
    }

    /**
     * Parses M3U text content into a list of [Channel] objects.
     */
    fun parseText(content: String, startNumber: Int = 1): List<Channel> {
        val channels = mutableListOf<Channel>()
        var currentName: String? = null
        var currentCategory = "Umum"
        var currentLogo = ""
        var nextNumber = startNumber

        for (rawLine in content.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue

            if (line.startsWith("#EXTINF:", ignoreCase = true)) {
                currentCategory = GROUP_REGEX.find(line)?.groupValues?.getOrNull(1)?.trim()
                    ?.takeIf { it.isNotEmpty() } ?: "Umum"
                currentLogo = LOGO_REGEX.find(line)?.groupValues?.getOrNull(1)?.trim().orEmpty()
                val commaIdx = line.lastIndexOf(',')
                currentName = if (commaIdx >= 0 && commaIdx < line.length - 1) {
                    line.substring(commaIdx + 1).trim()
                } else {
                    "Saluran $nextNumber"
                }
                continue
            }

            if (line.startsWith("#")) {
                // Skip #EXTM3U, #EXTVLCOPT, #KODIPROP, or comments
                continue
            }

            if (isSupportedStreamUrl(line)) {
                val name = currentName?.takeIf { it.isNotEmpty() } ?: "Saluran $nextNumber"
                channels.add(
                    Channel(
                        id = UUID.randomUUID().toString(),
                        number = nextNumber++,
                        name = name,
                        streamUrl = line,
                        category = currentCategory,
                        logoUrl = currentLogo
                    )
                )
                currentName = null
                currentCategory = "Umum"
                currentLogo = ""
            }
        }

        return channels
    }

    private fun isSupportedStreamUrl(line: String): Boolean {
        val lower = line.lowercase()
        return lower.startsWith("http://") ||
            lower.startsWith("https://") ||
            lower.startsWith("rtsp://") ||
            lower.startsWith("rtmp://") ||
            lower.startsWith("udp://")
    }
}
