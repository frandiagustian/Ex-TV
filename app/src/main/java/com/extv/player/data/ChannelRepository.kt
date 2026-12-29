package com.extv.player.data

import android.content.Context
import com.extv.player.model.Channel
import com.extv.player.security.CryptoVault
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Encrypted local repository for Ex-TV channels and preferences.
 */
class ChannelRepository(private val context: Context) {

    private val encryptedFile: File
        get() = File(context.filesDir, "channels.dat")

    private val legacyFile: File
        get() = File(context.filesDir, "channels.json")

    private val prefs
        get() = context.getSharedPreferences("extv_prefs", Context.MODE_PRIVATE)

    @Synchronized
    fun getAll(): List<Channel> {
        val text = when {
            encryptedFile.exists() -> try {
                CryptoVault.decryptString(context, encryptedFile.readBytes())
            } catch (_: Exception) {
                ""
            }
            legacyFile.exists() -> try {
                val plain = legacyFile.readText(Charsets.UTF_8)
                if (plain.isNotBlank()) {
                    encryptedFile.writeBytes(CryptoVault.encryptString(context, plain))
                    legacyFile.delete()
                }
                plain
            } catch (_: Exception) {
                ""
            }
            else -> ""
        }
        if (text.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(text)
            val list = ArrayList<Channel>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                list.add(
                    Channel(
                        id = obj.optString("id", UUID.randomUUID().toString()),
                        number = obj.optInt("number", i + 1),
                        name = obj.optString("name", "Saluran ${i + 1}"),
                        streamUrl = obj.optString("streamUrl", ""),
                        category = obj.optString("category", "Umum").ifBlank { "Umum" },
                        logoUrl = obj.optString("logoUrl", ""),
                        isFavorite = obj.optBoolean("isFavorite", false),
                        clearKey = obj.optString("clearKey", ""),
                        referer = obj.optString("referer", ""),
                        userAgent = obj.optString("userAgent", "")
                    )
                )
            }
            list.sortedBy { it.number }
        } catch (_: Exception) {
            emptyList()
        }
    }

    @Synchronized
    fun saveAll(channels: List<Channel>) {
        val renumbered = channels.mapIndexed { index, channel ->
            channel.copy(number = index + 1)
        }
        val arr = JSONArray()
        for (ch in renumbered) {
            val obj = JSONObject().apply {
                put("id", ch.id)
                put("number", ch.number)
                put("name", ch.name)
                put("streamUrl", ch.streamUrl)
                put("category", ch.category)
                put("logoUrl", ch.logoUrl)
                put("isFavorite", ch.isFavorite)
                put("clearKey", ch.clearKey)
                put("referer", ch.referer)
                put("userAgent", ch.userAgent)
            }
            arr.put(obj)
        }
        encryptedFile.writeBytes(CryptoVault.encryptString(context, arr.toString()))
        if (legacyFile.exists()) legacyFile.delete()
    }

    @Synchronized
    fun addChannel(name: String, streamUrl: String, category: String, logoUrl: String = ""): Channel {
        val current = getAll().toMutableList()
        val channel = Channel(
            id = UUID.randomUUID().toString(),
            number = current.size + 1,
            name = name.trim(),
            streamUrl = streamUrl.trim(),
            category = category.trim().ifBlank { "Umum" },
            logoUrl = logoUrl.trim()
        )
        current.add(channel)
        saveAll(current)
        return channel
    }

    @Synchronized
    fun updateChannel(updated: Channel) {
        val current = getAll().map { if (it.id == updated.id) updated else it }
        saveAll(current)
    }

    @Synchronized
    fun deleteChannel(id: String) {
        val current = getAll().filterNot { it.id == id }
        saveAll(current)
    }

    @Synchronized
    fun toggleFavorite(id: String): Channel? {
        var result: Channel? = null
        val current = getAll().map {
            if (it.id == id) {
                val toggled = it.copy(isFavorite = !it.isFavorite)
                result = toggled
                toggled
            } else {
                it
            }
        }
        saveAll(current)
        return result
    }

    /**
     * Imports channels, deduplicating by streamUrl when merging.
     * Returns the number of newly added channels.
     */
    @Synchronized
    fun importChannels(incoming: List<Channel>, replaceAll: Boolean = false): Int {
        if (replaceAll) {
            val seen = HashSet<String>()
            val deduped = incoming.filter { ch ->
                val url = ch.streamUrl.trim()
                url.isNotBlank() && seen.add(url)
            }
            saveAll(deduped)
            return deduped.size
        }
        val current = getAll().toMutableList()
        val existingUrls = current.map { it.streamUrl.trim() }.toHashSet()
        var added = 0
        for (ch in incoming) {
            if (ch.streamUrl.isNotBlank() && existingUrls.add(ch.streamUrl.trim())) {
                current.add(ch)
                added++
            }
        }
        saveAll(current)
        return added
    }

    @Synchronized
    fun clearAll() {
        saveAll(emptyList())
    }

    fun getLastChannelId(): String? = prefs.getString("last_channel_id", null)

    fun setLastChannelId(id: String) {
        prefs.edit().putString("last_channel_id", id).apply()
    }

    fun getSavedPlaylistUrl(): String = prefs.getString("saved_playlist_url", "") ?: ""

    fun setSavedPlaylistUrl(url: String) {
        prefs.edit().putString("saved_playlist_url", url.trim()).apply()
    }

    fun getUpdateUrl(): String = prefs.getString("update_manifest_url", "") ?: ""

    fun setUpdateUrl(url: String) {
        prefs.edit().putString("update_manifest_url", url.trim()).apply()
    }

    fun getLastChannelVersionCode(): Long = prefs.getLong("last_channel_version_code", 0L)

    fun setLastChannelVersionCode(versionCode: Long) {
        prefs.edit().putLong("last_channel_version_code", versionCode).apply()
    }

    fun getOrCreateDeviceId(): String {
        val existing = prefs.getString("device_uuid", null)
        if (!existing.isNullOrBlank()) return existing
        val created = UUID.randomUUID().toString()
        prefs.edit().putString("device_uuid", created).apply()
        return created
    }

    fun sendHeartbeat(channelName: String) {
        val deviceId = getOrCreateDeviceId()
        val model = android.os.Build.MODEL ?: "Android TV"
        val ver = try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: ""
        } catch (_: Exception) {
            ""
        }
        Thread {
            var conn: java.net.HttpURLConnection? = null
            try {
                val url = "https://extv.kantai.web.id/ping.php?id=${java.net.URLEncoder.encode(deviceId, "UTF-8")}" +
                    "&model=${java.net.URLEncoder.encode(model, "UTF-8")}" +
                    "&v=${java.net.URLEncoder.encode(ver, "UTF-8")}" +
                    "&ch=${java.net.URLEncoder.encode(channelName, "UTF-8")}"
                conn = (java.net.URL(url).openConnection() as java.net.HttpURLConnection).apply {
                    connectTimeout = 4000
                    readTimeout = 4000
                    useCaches = false
                }
                conn.responseCode
            } catch (_: Exception) {
            } finally {
                conn?.disconnect()
            }
        }.start()
    }

    fun sendOffline() {
        val deviceId = getOrCreateDeviceId()
        Thread {
            var conn: java.net.HttpURLConnection? = null
            try {
                val url = "https://extv.kantai.web.id/ping.php?action=leave&id=${java.net.URLEncoder.encode(deviceId, "UTF-8")}"
                conn = (java.net.URL(url).openConnection() as java.net.HttpURLConnection).apply {
                    connectTimeout = 3000
                    readTimeout = 3000
                    useCaches = false
                }
                conn.responseCode
            } catch (_: Exception) {
            } finally {
                conn?.disconnect()
            }
        }.start()
    }
}
