package com.lastwave.app.data.lossless

import android.util.Base64
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

internal data class JioSaavnTrack(
    val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationSeconds: Int,
    val explicit: Boolean,
    val encryptedMediaUrl: String,
    val supports320: Boolean,
)

internal data class JioSaavnStream(
    val url: String,
    val bitrateKbps: Int?,
)

/**
 * Unauthenticated JioSaavn catalogue/stream adapter.
 *
 * The API's search response uses a results array while song.getDetails
 * usually returns an object keyed by song ID. Both shapes are handled here.
 */
internal object JioSaavnService {
    private const val TAG = "JioSaavn"
    private const val BASE_URL = "https://www.jiosaavn.com/api.php"
    private const val DES_KEY = "38346591"
    private val renditionPattern = Regex(
        "_(48|96|160|320)\\.(mp4|aac|mp3)(?=[?#]|$)",
        RegexOption.IGNORE_CASE,
    )

    private fun request(client: OkHttpClient, call: String, parameters: Map<String, String>): Request {
        val url = BASE_URL.toHttpUrl().newBuilder()
            .addQueryParameter("__call", call)
            .addQueryParameter("_format", "json")
            .addQueryParameter("_marker", "0")
            .addQueryParameter("api_version", "4")
            .addQueryParameter("ctx", "android")
            .apply { parameters.forEach { (key, value) -> addQueryParameter(key, value) } }
            .build()
        return Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header(
                "User-Agent",
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Safari/537.36",
            )
            .header("Accept-Language", "en-IN,en;q=0.9")
            .header("Cookie", "explicit_content=1")
            .build()
    }

    suspend fun searchSongs(client: OkHttpClient, query: String): List<JioSaavnTrack> =
        withContext(Dispatchers.IO) {
            if (query.isBlank()) return@withContext emptyList()
            runCatching {
                val req = request(
                    client,
                    "search.getResults",
                    mapOf("q" to query, "p" to "1", "n" to "10"),
                )
                client.newCall(req).execute().use { response ->
                    if (!response.isSuccessful) {
                        Log.w(TAG, "Search failed: HTTP ${response.code}")
                        return@use emptyList()
                    }
                    val root = JSONObject(response.body?.string().orEmpty())
                    val results = root.optJSONArray("results") ?: return@use emptyList()
                    buildList {
                        for (index in 0 until results.length()) {
                            val item = results.optJSONObject(index) ?: continue
                            parseTrack(item)?.let(::add)
                        }
                    }.sortedByDescending { it.explicit }
                }
            }.getOrElse { error ->
                if (error is CancellationException) throw error
                Log.w(TAG, "Search failed: ${error.message}")
                emptyList()
            }
        }

    suspend fun getStreamUrl(client: OkHttpClient, songId: String): JioSaavnStream? =
        withContext(Dispatchers.IO) {
            if (songId.isBlank()) return@withContext null
            runCatching {
                val req = request(
                    client,
                    "song.getDetails",
                    mapOf("pids" to songId),
                )
                client.newCall(req).execute().use { response ->
                    if (!response.isSuccessful) {
                        Log.w(TAG, "Details failed: HTTP ${response.code}")
                        return@use null
                    }
                    val root = JSONObject(response.body?.string().orEmpty())
                    val song = root.optJSONArray("songs")?.optJSONObject(0)
                        ?: root.optJSONObject(songId)
                        ?: root.keys().asSequence()
                            .mapNotNull { root.optJSONObject(it) }
                            .firstOrNull()
                        ?: return@use null
                    val raw = parseTrack(song) ?: return@use null
                    val decrypted = decryptUrl(raw.encryptedMediaUrl)
                    selectBestStream(decrypted, raw.supports320)
                }
            }.getOrElse { error ->
                if (error is CancellationException) throw error
                Log.w(TAG, "Stream lookup failed: ${error.message}")
                null
            }
        }

    private fun parseTrack(item: JSONObject): JioSaavnTrack? {
        val id = item.optString("id").trim()
        if (id.isBlank()) return null
        val more = item.optJSONObject("more_info") ?: JSONObject()
        val artistMap = more.optJSONObject("artistMap") ?: JSONObject()
        val primaryArtists = artistMap.optJSONArray("primary_artists")
        val artists = if (primaryArtists != null) {
            (0 until primaryArtists.length()).mapNotNull { index ->
                primaryArtists.optJSONObject(index)?.optString("name")?.trim()?.takeIf(String::isNotBlank)
            }
        } else emptyList()
        val artist = artists.joinToString(", ").ifBlank {
            more.optString("artist").ifBlank { item.optString("artist") }
        }
        val encrypted = more.optString("encrypted_media_url")
        return JioSaavnTrack(
            id = id,
            title = item.optString("title").trim(),
            artist = artist,
            album = more.optString("album").trim(),
            durationSeconds = more.optString("duration").toIntOrNull() ?: 0,
            explicit = item.optString("explicit_content") == "1" ||
                item.optString("explicit_content").equals("true", ignoreCase = true),
            encryptedMediaUrl = encrypted,
            supports320 = more.optString("320kbps").equals("true", ignoreCase = true),
        ).takeIf { it.title.isNotBlank() && it.artist.isNotBlank() }
    }

    private fun decryptUrl(encryptedUrl: String): String {
        if (encryptedUrl.isBlank()) return ""
        return runCatching {
            val key = SecretKeySpec(DES_KEY.toByteArray(Charsets.UTF_8), "DES")
            val cipher = Cipher.getInstance("DES/ECB/PKCS5Padding")
            cipher.init(Cipher.DECRYPT_MODE, key)
            val bytes = Base64.decode(encryptedUrl, Base64.DEFAULT)
            String(cipher.doFinal(bytes), Charsets.UTF_8).trim()
        }.onFailure { Log.w(TAG, "URL decryption failed: ${it.message}") }.getOrDefault("")
    }

    internal fun selectBestStream(decryptedUrl: String, supports320: Boolean): JioSaavnStream? {
        if (decryptedUrl.isBlank()) return null
        val match = renditionPattern.find(decryptedUrl)
            ?: return JioSaavnStream(decryptedUrl, null)
        val offered = match.groupValues[1].toInt()
        if (!supports320) return JioSaavnStream(decryptedUrl, offered)
        val extension = match.groupValues[2]
        return JioSaavnStream(
            url = decryptedUrl.replaceRange(match.range, "_320.$extension"),
            bitrateKbps = 320,
        )
    }
}
