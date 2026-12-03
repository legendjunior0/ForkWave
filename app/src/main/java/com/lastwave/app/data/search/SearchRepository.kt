package com.lastwave.app.data.search

import com.lastwave.app.data.artwork.awaitSuccessfulBodyOrNull
import androidx.compose.runtime.Immutable
import com.lastwave.app.data.generate.GenerateJson
import com.lastwave.app.data.generate.GeneratedTrack
import com.lastwave.app.data.generate.LocalAudioFormats
import com.lastwave.app.data.localmusic.LocalOfflineRepository
import com.lastwave.app.data.playlist.PlaylistRepository
import com.lastwave.app.data.local.SessionPreferences
import com.lastwave.app.data.local.SettingsPreferences
import com.lastwave.app.data.addon.AddonClient
import com.lastwave.app.data.addon.AddonProtocol
import com.lastwave.app.data.lossless.NativeSecrets
import com.lastwave.app.playback.PlayableTrack
import kotlinx.coroutines.flow.first
import com.lastwave.app.data.local.awaitLoadedSession
import com.lastwave.app.data.music.InnerTubeMusicApi
import com.lastwave.app.data.music.YouTubeMusicTrack
import com.lastwave.app.data.network.LastFmApiService
import com.lastwave.app.data.repository.RelatedGraphRepository
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import com.lastwave.app.data.music.YOUTUBE_WEB_USER_AGENT
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton

enum class SearchTab { TRACKS, LOCAL, PODCASTS, ARTISTS, ALBUMS, PLAYLISTS, USERS }

enum class SearchSource { TRACKS, LOCAL, MODULES }

@Immutable
data class SearchResultItem(
    val name: String,
    val artist: String? = null,
    val url: String = "",
    val listeners: String? = null,
    val artworkUrl: String? = null,
    val subtitle: String? = null,
    val videoId: String? = null,
    val entityId: String? = null,
    val durationMs: Long? = null,
    val showId: String? = null,
    val trackNumber: Int? = null,
)

/**
 * Account-free YouTube Music search for songs, artists, albums and playlists,
 * plus instant offline search across indexed device audio and offline playlists.
 */
@Singleton
class SearchRepository @Inject constructor(
    private val api: LastFmApiService,
    private val sessionPreferences: SessionPreferences,
    private val innerTube: InnerTubeMusicApi,
    private val relatedGraph: RelatedGraphRepository,
    private val http: OkHttpClient,
    private val playlistRepository: PlaylistRepository,
    private val localOfflineRepository: LocalOfflineRepository,
    private val settingsPreferences: SettingsPreferences,
    private val nativeSecrets: NativeSecrets,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val searchCache = object : LinkedHashMap<String, List<SearchResultItem>>(80, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<SearchResultItem>>?): Boolean {
            return size > 80
        }
    }
    private val cacheLock = Any()

    @Volatile
    private var addonSearchStatus: String = "Addon search has not run"

    fun addonSearchStatus(): String = addonSearchStatus

    suspend fun getSuggestions(query: String): List<String> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return@withContext emptyList()
        val urls = listOf(
            "https://suggestqueries.google.com/complete/search?client=firefox&ds=yt&q=${URLEncoder.encode(trimmed, "UTF-8")}",
            "https://suggestqueries-clients6.youtube.com/complete/search?client=firefox&ds=yt&q=${URLEncoder.encode(trimmed, "UTF-8")}",
        )
        for (url in urls) {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", YOUTUBE_WEB_USER_AGENT)
                .build()
            // Cancellable: each keystroke cancels the previous lookup, and a blocking
            // execute() kept that request running (and then tried the next endpoint).
            val body = http.newCall(request).awaitSuccessfulBodyOrNull() ?: continue
            val parsed = runCatching {
                ((json.parseToJsonElement(body) as? JsonArray)?.getOrNull(1) as? JsonArray)
                    ?.mapNotNull { (it as? JsonPrimitive)?.content }
            }.getOrNull()
            if (!parsed.isNullOrEmpty()) return@withContext parsed
        }
        emptyList()
    }

    suspend fun search(tab: SearchTab, query: String, source: SearchSource = SearchSource.TRACKS): List<SearchResultItem> {
        val trimmed = query.trim()
        if (source == SearchSource.LOCAL) return searchLocal(trimmed)
        if (source == SearchSource.MODULES) return searchAddonCatalog(trimmed)
        if (trimmed.isBlank()) return emptyList()
        val cacheKey = "${tab.name}:${trimmed.lowercase()}"
        if (tab != SearchTab.LOCAL) {
            synchronized(cacheLock) {
                searchCache[cacheKey]?.let { return it }
            }
        }

        val results = when (tab) {
            SearchTab.TRACKS -> innerTube.searchSongs(trimmed).map { track ->
                SearchResultItem(
                    name = track.title,
                    artist = track.artist,
                    artworkUrl = track.artworkUrl,
                    subtitle = track.album,
                    videoId = track.videoId,
                    entityId = track.videoId,
                    durationMs = track.durationSeconds?.takeIf { it > 0 }?.times(1_000L),
                )
            }
            SearchTab.LOCAL -> searchLocal(trimmed)
            SearchTab.ARTISTS -> innerTube.searchArtists(trimmed).map { artist ->
                SearchResultItem(
                    name = artist.name,
                    artworkUrl = artist.artworkUrl,
                    subtitle = artist.subtitle,
                    entityId = artist.browseId,
                )
            }
            SearchTab.ALBUMS -> {
                val albums = innerTube.searchAlbums(trimmed)
                val finalAlbums = if (albums.isEmpty() && !trimmed.lowercase().contains("album")) {
                    innerTube.searchAlbums("$trimmed album")
                } else albums
                finalAlbums.map { album ->
                    SearchResultItem(
                        name = album.name,
                        artist = album.artist,
                        artworkUrl = album.artworkUrl,
                        subtitle = album.subtitle,
                        entityId = album.browseId,
                    )
                }
            }
            SearchTab.PLAYLISTS -> innerTube.searchPlaylists(trimmed).map { playlist ->
                SearchResultItem(
                    name = playlist.title,
                    artist = playlist.author,
                    artworkUrl = playlist.artworkUrl,
                    subtitle = playlist.author?.takeIf(String::isNotBlank) ?: "YouTube Music playlist",
                    entityId = playlist.id,
                )
            }
            SearchTab.PODCASTS -> innerTube.searchPodcasts(trimmed).map { episode ->
                SearchResultItem(
                    name = episode.title,
                    artist = episode.showTitle ?: "Podcast",
                    artworkUrl = episode.artworkUrl,
                    subtitle = listOfNotNull(episode.showTitle, episode.publishedLabel)
                        .filter(String::isNotBlank)
                        .joinToString(" • ")
                        .ifBlank { "Podcast" },
                    videoId = episode.videoId,
                    entityId = episode.videoId,
                    durationMs = episode.durationMs,
                    showId = episode.showId,
                )
            }
            // No shared key: user search needs a personal key, otherwise empty.
            SearchTab.USERS -> {
                val key = sessionPreferences.awaitLoadedSession().apiKey
                if (key.isBlank()) emptyList() else lookupUser(key, trimmed)
            }
        }.filter { it.name.isNotBlank() }

        if (tab != SearchTab.LOCAL && results.isNotEmpty()) {
            synchronized(cacheLock) {
                searchCache[cacheKey] = results
            }
        }
        return results
    }

    /**
     * Search each enabled addon catalogue directly. Results retain their addon and
     * track IDs so tapping one can request that exact provider's /stream endpoint.
     */
    private suspend fun searchAddonCatalog(query: String): List<SearchResultItem> {
        if (query.isBlank()) return emptyList()
        val prefs = settingsPreferences.settings.first()
        // Keep addon catalogues searchable even when an addon is disabled for playback.
        // The Modules search tab is discovery/indexing, not the playback enable switch.
        val configs = prefs.httpAddons
        val all = configs.toMutableList()
        if (prefs.addonEnabled && prefs.addonUrl.isNotBlank() &&
            all.none { AddonClient.normalizeBase(it.url) == AddonClient.normalizeBase(prefs.addonUrl) }
        ) {
            all += com.lastwave.app.data.local.HttpAddonConfig(
                id = "legacy-addon",
                url = prefs.addonUrl,
                name = prefs.addonName ?: "Legacy addon",
                enabled = true,
            )
        }
        if (all.isEmpty()) {
            addonSearchStatus = "No enabled addons. Enable a provider in Provider Modules."
            return emptyList()
        }
        var connected = 0
        var totalHits = 0
        val details = mutableListOf<String>()
        val mapped = all.flatMap { config ->
            val label = config.name.ifBlank { "Addon" }
            if (config.requiresBitChordAuth) {
                details += "$label: blocked — official BitChord authentication required"
                return@flatMap emptyList()
            }
            if (config.requiresLosslessOutput && !config.assumeLosslessOutput) {
                details += "$label: blocked — addon requires a lossless-capable output; device override is off"
                return@flatMap emptyList()
            }
            val client = AddonClient(
                config.url,
                nativeSecrets = nativeSecrets,
                protocol = config.protocol,
                addonSettings = config.addonSettings,
                pickedQuality = config.pickedQuality,
            )
            val outcome = client.search(query, "lossless", atmos = false)
            val response = outcome.getOrElse {
                details += "$label: search failed — ${it.message ?: "request error"}"
                return@flatMap emptyList()
            }
            connected++
            totalHits += response.size
            details += "$label: connected · ${response.size} search hits"
            response.filter { it.id.isNotBlank() && it.title.isNotBlank() }.map { track ->
                val quality = listOf(track.audioQuality, track.quality, track.format)
                    .firstOrNull { it.isNotBlank() } ?: "Quality not reported"
                val lossless = (track.bitDepth != null && track.bitDepth!! >= 16) ||
                    quality.contains("flac", true) || quality.contains("lossless", true) ||
                    quality.contains("24-bit", true) || quality.contains("24bit", true)
                val qualityLabel = if (lossless) {
                    val depth = track.bitDepth?.let { "$it-bit" } ?: "Lossless"
                    val rate = track.sampleRate?.let { "${it.toInt()}kHz" }
                    listOfNotNull(depth, rate).joinToString(" / ")
                } else quality
                val outputLabel = if (config.requiresLosslessOutput) {
                    " · requires lossless output (addon gate override ${if (config.assumeLosslessOutput) "on" else "off"}; this toggle does not verify the active output codec)"
                } else " · no lossless-output gate"
                SearchResultItem(
                    name = track.title,
                    artist = track.artist,
                    url = track.directStreamUrl.orEmpty(),
                    artworkUrl = track.artworkURL,
                    subtitle = "$label • $qualityLabel$outputLabel",
                    entityId = "addonsearch:${config.id}:${track.id}",
                    durationMs = (track.duration.takeIf { it > 0.0 }?.times(1000.0))?.toLong(),
                )
            }
        }.take(100)
        addonSearchStatus = "Addon search: $connected/${all.size} endpoints responded · $totalHits tracks\n" + details.joinToString("  |  ") + "\nPlayback: search confirms endpoint response only; /stream is tested on tap, so a result is not marked playable until its stream resolves."
        return mapped
    }

    /** Resolve a Modules-tab row through its originating addon, never YouTube. */
    suspend fun resolveAddonSearchResult(item: SearchResultItem): PlayableTrack? {
        val parts = item.entityId?.split(":", limit = 3) ?: return null
        if (parts.size != 3 || parts[0] != "addonsearch") return null
        val prefs = settingsPreferences.settings.first()
        val config = prefs.httpAddons.firstOrNull { it.id == parts[1] }
            ?: if (prefs.addonEnabled && prefs.addonUrl.isNotBlank() &&
                parts[1] == "legacy-addon"
            ) com.lastwave.app.data.local.HttpAddonConfig(
                id = "legacy-addon", url = prefs.addonUrl, name = prefs.addonName ?: "Addon",
                protocol = AddonProtocol.LASTWAVE,
            ) else null
        if (config == null || !config.enabled) return null
        if (config.requiresBitChordAuth) throw IllegalStateException("This addon requires official BitChord authentication; this app cannot impersonate it.")
        if (config.requiresLosslessOutput && !config.assumeLosslessOutput) {
            throw IllegalStateException("This addon requires a lossless output, but the output check is not satisfied.")
        }
        val client = AddonClient(
            config.url,
            nativeSecrets = nativeSecrets,
            protocol = config.protocol,
            addonSettings = config.addonSettings,
            pickedQuality = config.pickedQuality,
        )
        val stream = client.stream(parts[2], "lossless").getOrElse {
            throw IllegalStateException("Addon stream request failed: ${it.message ?: "unknown error"}")
        }
        val url = stream.directUrls.firstOrNull() ?: stream.dataUrl
            ?: throw IllegalStateException("Addon returned no direct playable URL (format: ${stream.format}).")
        val mime = when (stream.format.lowercase()) {
            "flac" -> "audio/flac"
            "mp3" -> "audio/mpeg"
            "m4a", "mp4", "aac" -> "audio/mp4"
            "opus", "ogg" -> "audio/ogg"
            "hls", "m3u8" -> "application/vnd.apple.mpegurl"
            "dash", "mpd" -> "application/dash+xml"
            else -> null
        }
        return PlayableTrack(
            title = item.name,
            artist = item.artist.orEmpty(),
            album = item.subtitle,
            artworkUrl = item.artworkUrl,
            playbackUrl = url,
            playbackMimeType = mime,
            sourceName = config.name.ifBlank { if (config.protocol == AddonProtocol.BITCHORD) "BitChord addon" else "LastWave addon" },
            durationMs = item.durationMs,
        )
    }

    private suspend fun searchLocal(query: String): List<SearchResultItem> {
        val localTracks = playlistRepository.getLocalSongs()?.tracks.orEmpty()
        val offlinePlaylists = localOfflineRepository.playlists.value
        val artByUrl = localTracks.associateBy({ it.url }, { it.artworkUrl })

        val matchingTracks = localTracks
            .filter { track ->
                track.name.contains(query, ignoreCase = true) ||
                    track.artist.contains(query, ignoreCase = true) ||
                    track.album.orEmpty().contains(query, ignoreCase = true) ||
                    track.albumArtist.orEmpty().contains(query, ignoreCase = true)
            }
            .sortedBy { track ->
                when {
                    track.name.startsWith(query, ignoreCase = true) -> 0
                    track.name.contains(query, ignoreCase = true) -> 1
                    track.artist.startsWith(query, ignoreCase = true) -> 2
                    else -> 3
                }
            }
            .take(60)
            .map { track ->
                val ext = LocalAudioFormats.extensionOf(track.url).uppercase().takeIf { it.isNotBlank() }
                SearchResultItem(
                    name = track.name,
                    artist = track.artist,
                    url = track.url,
                    artworkUrl = track.artworkUrl,
                    subtitle = listOfNotNull(track.album?.takeIf { it.isNotBlank() }, ext).joinToString(" • "),
                    entityId = track.url,
                    durationMs = track.durationMs,
                    trackNumber = track.trackNumber,
                )
            }

        val matchingPlaylists = offlinePlaylists
            .filter { pl -> pl.name.contains(query, ignoreCase = true) }
            .take(15)
            .map { pl ->
                val art = pl.trackUrls.firstNotNullOfOrNull { artByUrl[it] }
                SearchResultItem(
                    name = pl.name,
                    artist = "Offline playlist",
                    artworkUrl = art,
                    subtitle = "${pl.trackUrls.size} tracks",
                    entityId = "offline_playlist:${pl.id}",
                )
            }

        return matchingTracks + matchingPlaylists
    }

    suspend fun localTracksForOfflinePlaylist(playlistId: String): List<GeneratedTrack> {
        val pl = localOfflineRepository.playlists.value.firstOrNull { it.id == playlistId } ?: return emptyList()
        val tracksByUrl = playlistRepository.getLocalSongs()?.tracks.orEmpty().associateBy { it.url }
        return pl.trackUrls.mapNotNull { url -> tracksByUrl[url] }
    }

    /** Returns the native-playable tracks behind a YT Music artist/album result. */
    suspend fun songsFor(item: SearchResultItem): List<YouTubeMusicTrack> =
        item.entityId?.takeIf(String::isNotBlank)?.let { innerTube.browseSongs(it) }.orEmpty()

    /**
     * Builds playback continuation for a selected search result without
     * changing the visible search results. Similar tracks come from Last.fm;
     * an artist search is only a fallback when that graph is unavailable.
     * Titles are deliberately unique so covers/remakes of the searched song
     * cannot fill the queue.
     */
    suspend fun similarSongsFor(item: SearchResultItem, limit: Int = 25): List<GeneratedTrack> =
        withContext(Dispatchers.IO) {
            val seedTitle = item.name.trim()
            val seedArtist = item.artist.orEmpty().trim()
            val videoId = item.videoId
            if (seedTitle.isBlank()) return@withContext emptyList()

            val related = if (!videoId.isNullOrBlank()) {
                try {
                    relatedGraph.relatedFor(videoId, limit = limit * 2, prefetchStreams = false, forceNetwork = true)
                } catch (_: Exception) {
                    emptyList()
                }
            } else {
                emptyList()
            }

            val candidates = if (related.isNotEmpty()) {
                related.map { track ->
                    GeneratedTrack(
                        name = track.title,
                        artist = track.artist,
                        artworkUrl = track.artworkUrl,
                        album = track.album,
                        url = "https://music.youtube.com/watch?v=${track.videoId}",
                    )
                }
            } else {
                // No shared key: without a personal key there is no Last.fm
                // fallback — the YT radio above (empty here) is the result.
                val apiKey = sessionPreferences.awaitLoadedSession().apiKey
                if (apiKey.isBlank()) {
                    emptyList()
                } else try {
                    val response = api.get(
                        mapOf(
                            "method" to "track.getsimilar",
                            "track" to seedTitle,
                            "artist" to seedArtist,
                            "limit" to (limit * 3).coerceAtMost(100).toString(),
                            "api_key" to apiKey,
                            "format" to "json",
                            "autocorrect" to "1",
                        ),
                    )
                    val body = response.body()?.string()
                    if (!response.isSuccessful || body.isNullOrBlank()) {
                        emptyList()
                    } else {
                        val root = json.parseToJsonElement(body).jsonObject
                        GenerateJson.normalise(root["similartracks"]?.jsonObject?.get("track"))
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    emptyList()
                }
            }

            val seedTitleKey = queueTitleKey(seedTitle)
            val seedTitleLower = seedTitle.lowercase()
            val seenTitles = mutableSetOf(seedTitleKey)
            val artistCounts = mutableMapOf<String, Int>()

            candidates.filter { candidate ->
                val title = candidate.name.trim()
                val titleLower = title.lowercase()
                val titleKey = queueTitleKey(title)
                val artistKey = candidate.artist.trim().lowercase()
                val artistCount = artistCounts[artistKey] ?: 0

                val isDisallowed = titleLower.contains("mashup") || titleLower.contains("jukebox") ||
                    titleLower.contains("megamix") || titleLower.contains("all songs") ||
                    titleLower.contains("nonstop") || titleLower.contains("slowed") ||
                    titleLower.contains("compilation")
                val isSameSong = titleKey == seedTitleKey || titleLower == seedTitleLower

                val keep = !isDisallowed && !isSameSong &&
                    titleKey.isNotBlank() &&
                    candidate.artist.isNotBlank() &&
                    artistCount < 3 &&
                    seenTitles.add(titleKey)

                if (keep) artistCounts[artistKey] = artistCount + 1
                keep
            }.take(limit)
        }

    private suspend fun lookupUser(key: String, username: String): List<SearchResultItem> {
        val response = api.get(
            mapOf(
                "method" to "user.getinfo",
                "user" to username.trim(),
                "api_key" to key,
                "format" to "json",
            ),
        )
        val body = response.body()?.string() ?: return emptyList()
        if (!response.isSuccessful) return emptyList()
        val user = json.parseToJsonElement(body).jsonObject["user"]?.jsonObject ?: return emptyList()
        val name = (user["name"] as? JsonPrimitive)?.content.orEmpty()
        if (name.isBlank()) return emptyList()
        val images = user["image"]?.let { GenerateJson.asObjectList(it) }.orEmpty()
        val avatarUrl = images.lastOrNull {
            (it["#text"] as? JsonPrimitive)?.content?.isNotBlank() == true
        }?.get("#text")?.let { (it as? JsonPrimitive)?.content }
        val realName = (user["realname"] as? JsonPrimitive)?.content
        val playcount = (user["playcount"] as? JsonPrimitive)?.content
        return listOf(
            SearchResultItem(
                name = name,
                artist = realName?.takeIf(String::isNotBlank),
                url = (user["url"] as? JsonPrimitive)?.content.orEmpty(),
                listeners = playcount,
                artworkUrl = avatarUrl,
            ),
        )
    }

    private fun queueTitleKey(title: String): String = title
        .lowercase()
        .replace(TITLE_VARIANT, " ")
        .replace(NON_TITLE_CHARACTER, "")

    private companion object {
        val TITLE_VARIANT = Regex(
            """\s*[\[(][^)\]]*\b(?:official|video|audio|lyrics?|cover|karaoke|remaster(?:ed)?|live|version|edit|mix|slowed|reverb)[^)\]]*[])]""",
            RegexOption.IGNORE_CASE,
        )
        val NON_TITLE_CHARACTER = Regex("[^\\p{L}\\p{N}]+")
    }
}
