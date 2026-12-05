package com.lastwave.app.data.scrobbler

import com.lastwave.app.data.repository.HomeAlbum
import com.lastwave.app.data.repository.HomeArtistItem
import com.lastwave.app.data.repository.HomeStats
import com.lastwave.app.data.repository.HomeTrack
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/** Authenticated read-only client for Resonance statistics. It never submits listens. */
@Singleton
class ResonanceStatsClient @Inject constructor() {
    private val http = OkHttpClient.Builder()
        .connectTimeout(7, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .callTimeout(18, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    suspend fun login(username: String, password: String, server: String): ResonanceAccount =
        withContext(Dispatchers.IO) {
            val base = normalizeServer(server, OFFICIAL_SERVER)
            val payload = JSONObject().put("username", username.trim()).put("password", password)
            val request = Request.Builder().url("$base/api/v1/session/login")
                .post(payload.toString().toRequestBody(JSON)).build()
            http.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) throw IOException(problemMessage(body, response.code))
                val root = JSONObject(body)
                val user = root.getJSONObject("user")
                ResonanceAccount(
                    credential = root.getString("token"),
                    user = user.getString("username"),
                    server = base,
                    displayName = user.optString("display_name").cleanNullable(),
                )
            }
        }

    suspend fun fetch(account: ResonanceAccount): Result<ResonanceStats> = withContext(Dispatchers.IO) {
        runCatching {
            require(account.connected) { "Connect Resonance to load statistics." }
            val pathUser = account.user.pathSegment()
            val wrapped = getJson(account, "/api/v1/users/$pathUser/wrapped?period=all")
            val recent = getJson(account, "/api/v1/users/$pathUser/listens?limit=200")
            val profile = runCatching { getJson(account, "/api/v1/users/$pathUser/profile") }.getOrNull()
            val topArtists = runCatching { getJson(account, "/api/v1/users/$pathUser/stats/artists") }.getOrNull()
            val topTracks = runCatching { getJson(account, "/api/v1/users/$pathUser/stats/tracks") }.getOrNull()
            val topAlbums = runCatching { getJson(account, "/api/v1/users/$pathUser/stats/albums") }.getOrNull()
            mapResponse(account.user, wrapped, recent, profile, topArtists, topTracks, topAlbums)
        }
    }

    private fun mapResponse(
        username: String,
        wrapped: JSONObject,
        recentRoot: JSONObject,
        profile: JSONObject?,
        artistsRoot: JSONObject?,
        tracksRoot: JSONObject?,
        albumsRoot: JSONObject?,
    ): ResonanceStats {
        val data = wrapped.optJSONObject("data") ?: wrapped.optJSONObject("wrapped") ?: wrapped
        val listens = recentRoot.optJSONArray("listens")
            ?: recentRoot.optJSONArray("items")
            ?: recentRoot.optJSONArray("data")
            ?: recentRoot.optJSONObject("data")?.optJSONArray("listens")
            ?: JSONArray()
        val recent = buildList {
            for (i in 0 until listens.length()) {
                val row = listens.optJSONObject(i) ?: continue
                val meta = row.optJSONObject("track_metadata") ?: row.optJSONObject("metadata") ?: row
                val additionalInfo = meta.optJSONObject("additional_info")
                val track = meta.optString("track_name", meta.optString("track", meta.optString("name")))
                    .takeIf { it.isNotBlank() && it != "null" } ?: continue
                val artist = meta.optString("artist_name", meta.optString("artist")).cleanOrEmpty()
                val album = meta.optString("release_name", meta.optString("album")).cleanOrEmpty()
                val timestamp = sequenceOf("listened_at", "timestamp", "played_at").mapNotNull { key ->
                    when (val value = row.opt(key)) {
                        is Number -> value.toLong()
                        is String -> value.toLongOrNull()
                        else -> null
                    }
                }.firstOrNull() ?: 0L
                val timestampMs = when {
                    timestamp > 10_000_000_000L -> timestamp
                    timestamp > 0L -> timestamp * 1000L
                    else -> 0L
                }
                val info = additionalInfo
                add(HomeTrack(
                    name = track,
                    artist = artist,
                    artworkUrl = sequenceOf(
                        meta.optString("artwork_url"),
                        meta.optString("cover_url"),
                        meta.optString("cover_art_url"),
                        meta.optString("image"),
                        additionalInfo?.optString("artwork_url"),
                        additionalInfo?.optString("cover_url"),
                    ).firstNotNullOfOrNull { it?.takeIf { url -> url.startsWith("http") } },
                    timestampMillis = timestampMs.takeIf { it > 0L },
                    playCount = 0,
                    album = album,
                    durationMs = info?.optLong("duration_ms", 0L)?.coerceAtLeast(0L)
                        ?: additionalInfo?.optLong("duration_ms", 0L)?.coerceAtLeast(0L)
                        ?: 0L,
                ))
            }
        }

        val topTracks = statsArray(tracksRoot, "tracks", "items", "data")?.toHomeTracks() ?: wrapped.optJSONArray("top_tracks")?.toHomeTracks() ?: rankTracks(recent)
        val topArtists = statsArray(artistsRoot, "artists", "items", "data")?.toHomeArtists() ?: wrapped.optJSONArray("top_artists")?.toHomeArtists() ?: rankArtists(recent)
        val topAlbums = statsArray(albumsRoot, "albums", "items", "data")?.toHomeAlbums() ?: wrapped.optJSONArray("top_albums")?.toHomeAlbums() ?: rankAlbums(recent)
        val plays = data.optLong(
            "total_plays",
            data.optLong("total_listens", profile?.optLong("scrobble_count", recent.size.toLong()) ?: recent.size.toLong())
        )
        val minutes = data.optLong("minutes", 0L)
        val stats = HomeStats(
            scrobbles = plays.coerceAtLeast(0L),
            trackCount = data.optLong("total_tracks", topTracks.size.toLong()).coerceAtLeast(0L),
            artistCount = data.optLong("total_artists", topArtists.size.toLong()).coerceAtLeast(0L),
            albumCount = data.optLong("total_albums", topAlbums.size.toLong()).coerceAtLeast(0L),
            avatarUrl = sequenceOf(profile?.optString("avatar"), profile?.optString("avatar_url"))
                .firstNotNullOfOrNull { it?.takeIf { url -> url.startsWith("http") } },
            knownListeningSeconds = (minutes * 60L).takeIf { it > 0L },
        )
        return ResonanceStats(stats, recent, topTracks, topArtists, topAlbums, username)
    }

    private fun statsArray(root: JSONObject?, vararg keys: String): JSONArray? {
        if (root == null) return null
        for (key in keys) {
            root.optJSONArray(key)?.let { return it }
            root.optJSONObject(key)?.optJSONArray("items")?.let { return it }
            root.optJSONObject(key)?.optJSONArray("data")?.let { return it }
        }
        return null
    }

    private fun JSONArray.toHomeTracks(): List<HomeTrack> = buildList {
        for (i in 0 until length()) {
            val row = optJSONObject(i) ?: continue
            val name = row.optString("track_name", row.optString("name", row.optString("title")))
                .takeIf { it.isNotBlank() && it != "null" } ?: continue
            add(HomeTrack(
                name = name,
                artist = row.optString("artist_name", row.optString("artist")),
                artworkUrl = sequenceOf(row.optString("artwork_url"), row.optString("cover_url"), row.optString("image"))
                    .firstNotNullOfOrNull { it.takeIf { url -> url.startsWith("http") } },
                timestampMillis = null,
                playCount = row.optInt("listen_count", row.optInt("play_count")),
                album = row.optString("release_name", row.optString("album")),
            ))
        }
    }

    private fun JSONArray.toHomeArtists(): List<HomeArtistItem> = buildList {
        for (i in 0 until length()) {
            val row = optJSONObject(i) ?: continue
            val name = row.optString("artist_name", row.optString("name")).cleanNullable() ?: continue
            add(HomeArtistItem(name, row.optLong("listen_count", row.optLong("play_count")),
                row.optString("artwork_url").takeIf { it.startsWith("http") }))
        }
    }

    private fun JSONArray.toHomeAlbums(): List<HomeAlbum> = buildList {
        for (i in 0 until length()) {
            val row = optJSONObject(i) ?: continue
            val name = row.optString("release_name", row.optString("album_name", row.optString("name"))).cleanNullable() ?: continue
            add(HomeAlbum(name, row.optString("artist_name", row.optString("artist")),
                row.optString("artwork_url").takeIf { it.startsWith("http") },
                row.optLong("listen_count", row.optLong("play_count"))))
        }
    }

    private fun rankTracks(items: List<HomeTrack>): List<HomeTrack> = items.groupBy { it.key }.values
        .map { group -> group.first().copy(playCount = group.size, timestampMillis = null) }
        .sortedByDescending { it.playCount }

    private fun rankArtists(items: List<HomeTrack>): List<HomeArtistItem> = items.filter { it.artist.isNotBlank() }
        .groupBy { it.artist }.map { (name, tracks) -> HomeArtistItem(name, tracks.size.toLong()) }
        .sortedByDescending { it.playCount }

    private fun rankAlbums(items: List<HomeTrack>): List<HomeAlbum> = items.filter { it.album.isNotBlank() }
        .groupBy { it.album to it.artist }.map { (key, tracks) ->
            HomeAlbum(key.first, key.second, tracks.first().artworkUrl, tracks.size.toLong())
        }.sortedByDescending { it.playCount }

    private fun getJson(account: ResonanceAccount, path: String): JSONObject {
        val request = Request.Builder().url(account.server.trimEnd('/') + path)
            .header("Authorization", "Bearer ${account.credential}").get().build()
        http.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw IOException(problemMessage(body, response.code))
            return JSONObject(body)
        }
    }

    private fun problemMessage(body: String, code: Int): String = runCatching {
        val json = JSONObject(body)
        json.optString("detail").ifBlank { json.optString("title") }.ifBlank { "Resonance request failed ($code)." }
    }.getOrDefault("Resonance request failed ($code).").take(220)

    private fun String.pathSegment(): String = URLEncoder.encode(this, Charsets.UTF_8.name()).replace("+", "%20")
    private fun String.cleanNullable(): String? = takeIf { it.isNotBlank() && it != "null" }
    private fun String.cleanOrEmpty(): String = takeIf { it.isNotBlank() && it != "null" }.orEmpty()

    companion object {
        const val OFFICIAL_SERVER = "https://resonance.env.pm"
        private val JSON = "application/json; charset=utf-8".toMediaType()
    }
}

data class ResonanceAccount(
    val credential: String = "",
    val user: String = "",
    val server: String = "",
    val displayName: String? = null,
) {
    val connected: Boolean get() = credential.isNotBlank() && user.isNotBlank()
}

data class ResonanceStats(
    val stats: HomeStats,
    val recent: List<HomeTrack>,
    val topTracks: List<HomeTrack>,
    val topArtists: List<HomeArtistItem>,
    val topAlbums: List<HomeAlbum>,
    val username: String,
)
