package com.dynamiclyrics

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

class LyricsRepository(context: Context) {
    private val cacheDir = File(context.cacheDir, "lrc").apply { mkdirs() }
    private val memory = ConcurrentHashMap<String, Lyrics>()
    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    /** Returns synced lyrics for the track, or null if none are available. */
    suspend fun get(track: Track): Lyrics? = withContext(Dispatchers.IO) {
        val key = "${track.artist.lowercase()}|${track.title.lowercase()}|${track.durationMs / 1000}"
        memory[key]?.let { return@withContext it }

        val file = File(cacheDir, sha1(key) + ".lrc")
        val lrc = if (file.exists()) file.readText() else fetchWithFallback(track)?.also { file.writeText(it) }
        val lyrics = lrc?.let { LrcParser.parse(it) }?.takeIf { it.lines.isNotEmpty() }
        if (lyrics != null) memory[key] = lyrics
        lyrics
    }

    private fun fetch(track: Track): String? {
        val urlBuilder = "https://lrclib.net/api/get".toHttpUrl().newBuilder()
            .addQueryParameter("artist_name", track.artist)
            .addQueryParameter("track_name", track.title)
        if (track.durationMs > 0) {
            urlBuilder.addQueryParameter("duration", (track.durationMs / 1000).toString())
        }
        val request = Request.Builder()
            .url(urlBuilder.build())
            .header("User-Agent", "DynamicLyrics/1.0 (Android)")
            .build()
        return try {
            client.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string() ?: return null
                JSONObject(body).optString("syncedLyrics").takeIf { it.isNotBlank() && it != "null" }
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun fetchWithFallback(track: Track): String? {
        fetch(track)?.let { return it }
        // Players often join multiple artists ("A, B" / "A & B"); retry with the primary one.
        val primary = track.artist.split(",", "&", " feat.", " ft.", ";").first().trim()
        return if (primary.isNotEmpty() && primary != track.artist) fetch(track.copy(artist = primary)) else null
    }

    private fun sha1(s: String) =
        MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
}
