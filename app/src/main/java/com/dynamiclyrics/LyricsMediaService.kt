package com.dynamiclyrics

import android.graphics.Bitmap
import android.os.Bundle
import android.support.v4.media.MediaBrowserCompat
import android.support.v4.media.MediaDescriptionCompat
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.media.MediaBrowserServiceCompat
import androidx.palette.graphics.Palette
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Android Auto only renders media apps through MediaSession. This session mirrors the playback
 * of whatever player is active on the phone but swaps in the current lyric line as the title.
 */
class LyricsMediaService : MediaBrowserServiceCompat() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var session: MediaSessionCompat
    private lateinit var monitor: NowPlayingMonitor
    private lateinit var repo: LyricsRepository

    private var lyrics: Lyrics? = null
    private var loading = false
    private var loadJob: Job? = null
    private var lastKey = ""
    private var lastIndex = Int.MIN_VALUE

    override fun onCreate() {
        super.onCreate()
        AppState.loadOffset(this)
        monitor = NowPlayingMonitor(this)
        repo = LyricsRepository(this)

        session = MediaSessionCompat(this, "DynamicLyrics").apply {
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() { monitor.transport?.play() }
                override fun onPlayFromMediaId(mediaId: String?, extras: Bundle?) { monitor.transport?.play() }
                override fun onPause() { monitor.transport?.pause() }
                override fun onSkipToNext() { monitor.transport?.skipToNext() }
                override fun onSkipToPrevious() { monitor.transport?.skipToPrevious() }
                override fun onSeekTo(pos: Long) { monitor.transport?.seekTo(pos) }
            })
            isActive = true
        }
        sessionToken = session.sessionToken
        goForeground()
        mirrorPlayback(Playback())
        publish(Display("Dynamic Lyrics", "Starting…"))

        // Start immediately so the very first display already reflects the player.
        monitor.start()
        refreshDisplay()

        scope.launch { monitor.track.collectLatest { onTrack(it) } }
        scope.launch { monitor.playback.collectLatest { mirrorPlayback(it) } }
        scope.launch { monitor.art.collectLatest { updateColors(it) } }
        scope.launch {
            AppState.resync.collect {
                AppState.setOffset(this@LyricsMediaService, 0)
                monitor.resync()
                onTrack(monitor.track.value)
                lastKey = ""
            }
        }
        scope.launch { tickLoop() }
    }

    private fun onTrack(track: Track?) {
        loadJob?.cancel()
        // Re-assert the session so Android Auto keeps showing this app across song changes.
        if (!session.isActive) session.isActive = true
        mirrorPlayback(monitor.playback.value)
        // When the source app changes song, Android Auto promotes it over this app; a fresh state change makes this session the latest again.
        scope.launch {
            val p = monitor.playback.value
            if (p.playing && track != null) {
                session.setPlaybackState(
                    PlaybackStateCompat.Builder()
                        .setState(PlaybackStateCompat.STATE_BUFFERING, p.positionMs, p.speed)
                        .build()
                )
                delay(250)
                mirrorPlayback(monitor.playback.value)
            }
        }
        lyrics = null
        lastKey = ""
        lastIndex = Int.MIN_VALUE
        AppState.publishLyrics(emptyList())
        AppState.publishIndex(-1)
        AppState.publishTrackInfo(track?.title.orEmpty(), track?.artist.orEmpty())
        AppState.publishTrackLabel(track?.let { "${it.title} — ${it.artist}" }.orEmpty())
        if (track == null) { loading = false; AppState.publishStatus(""); return }
        loading = true
        AppState.publishStatus("Loading lyrics…")
        loadJob = scope.launch {
            val l = repo.get(track)
            lyrics = l
            loading = false
            AppState.publishLyrics(l?.lines?.map { it.text.ifBlank { "♪" } }.orEmpty())
            AppState.publishStatus(if (l == null) "No synced lyrics found" else "")
            lastKey = ""
        }
    }

    private suspend fun updateColors(bitmap: Bitmap?) {
        AppState.publishArt(bitmap)
        lastKey = ""
        if (bitmap == null) { AppState.publishColors(AppState.DEFAULT_COLORS); return }
        val colors = withContext(Dispatchers.Default) {
            val p = Palette.from(bitmap).maximumColorCount(16).generate()
            val fallback = AppState.DEFAULT_COLORS
            intArrayOf(
                p.getVibrantColor(p.getDominantColor(fallback[0])),
                p.getMutedColor(p.getDarkVibrantColor(fallback[1])),
                p.getLightVibrantColor(p.getDarkMutedColor(fallback[2])),
            )
        }
        AppState.publishColors(colors)
    }

    private suspend fun tickLoop() {
        var n = 0
        while (true) {
            if (!monitor.active) monitor.start() else if (n++ % 7 == 0) monitor.poll()
            refreshDisplay()
            delay(if (monitor.active) 150 else 500)
        }
    }

    private data class Display(val title: String, val artist: String, val album: String = "")

    private fun refreshDisplay() {
        val enabled = AppState.isEnabled(this)
        val track = monitor.track.value
        val d: Display
        val key: String
        when {
            !enabled -> { d = Display("Lyrics disabled", "Enable in the Dynamic Lyrics app"); key = "off" }
            !monitor.active -> { d = Display("Notification access needed", "Open Dynamic Lyrics on your phone"); key = "noaccess" }
            track == null -> { d = Display("Nothing playing", "Play music in any app"); key = "none" }
            else -> {
                val l = lyrics
                if (l == null) {
                    val note = if (loading) "Loading lyrics…" else "No synced lyrics found"
                    d = Display(note, "${track.title} — ${track.artist}", track.title)
                    key = "t|${track.title}|$note"
                } else {
                    val pos = monitor.playback.value.currentPosition() + AppState.offsetMs.value
                    val i = l.indexAt(pos)
                    if (i != lastIndex) { lastIndex = i; AppState.publishIndex(i) }
                    // Title is the current line; artist carries the upcoming line.
                    val scale = AppState.textScale.value
                    // The car draws its own font, so size is emulated by how much text shares the screen.
                    val next = when {
                        scale >= 1.3f -> ""
                        scale <= 0.9f -> listOf(l.textAt(i + 1), l.textAt(i + 2)).filter { it.isNotBlank() }.joinToString("  •  ")
                        else -> l.textAt(i + 1)
                    }
                    d = if (i < 0) Display("♪", l.textAt(0).ifBlank { "♪" }, track.title)
                    else Display(l.textAt(i).ifBlank { "♪" }, next, "${track.title} — ${track.artist}")
                    key = "l|${track.title}|$i|$scale"
                }
            }
        }
        if (key == lastKey) return
        lastKey = key
        publish(d)
        AppState.publishLine(d.title)
    }

    private fun publish(d: Display) {
        val t = monitor.track.value
        // Never remember the real track's own pair, or the source player gets filtered out.
        if (t == null || !(d.title == t.title && d.artist == t.artist)) AppState.rememberOwn(d.title, d.artist)
        session.setMetadata(
            MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_MEDIA_ID, "lyrics")
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, d.title)
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, d.artist)
                .putString(MediaMetadataCompat.METADATA_KEY_ALBUM, d.album)
                .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_TITLE, d.title)
                .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_SUBTITLE, d.artist)
                .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, monitor.track.value?.durationMs ?: -1L)
                .apply {
                    AppState.art.value?.let {
                        putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, it)
                        putBitmap(MediaMetadataCompat.METADATA_KEY_DISPLAY_ICON, it)
                    }
                }
                .build()
        )
    }

    private fun mirrorPlayback(p: Playback) {
        val state = if (p.playing) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED
        session.setPlaybackState(
            PlaybackStateCompat.Builder()
                .setActions(
                    PlaybackStateCompat.ACTION_PLAY or PlaybackStateCompat.ACTION_PAUSE or
                        PlaybackStateCompat.ACTION_PLAY_PAUSE or PlaybackStateCompat.ACTION_PLAY_FROM_MEDIA_ID or
                        PlaybackStateCompat.ACTION_SKIP_TO_NEXT or PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
                        PlaybackStateCompat.ACTION_SEEK_TO
                )
                .setState(state, p.positionMs, p.speed, p.updateTimeMs)
                .build()
        )
    }

    /** Keeps the process alive (OEMs freeze background apps) so lyrics keep flowing across song changes. */
    private fun goForeground() {
        try {
            androidx.core.content.ContextCompat.startForegroundService(
                this, android.content.Intent(this, LyricsMediaService::class.java)
            )
            val nm = getSystemService(android.app.NotificationManager::class.java)
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(
                    android.app.NotificationChannel("lyrics", "Live lyrics", android.app.NotificationManager.IMPORTANCE_LOW)
                )
            }
            val n = androidx.core.app.NotificationCompat.Builder(this, "lyrics")
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle("Auto Dynamic Lyric")
                .setContentText("Lyrics are running")
                .setOngoing(true)
                .build()
            androidx.core.app.ServiceCompat.startForeground(
                this, 1, n,
                if (android.os.Build.VERSION.SDK_INT >= 29) android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0,
            )
        } catch (e: Exception) {
            // Starting from the background can be refused; the bound service still works.
        }
    }

    override fun onStartCommand(intent: android.content.Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        return START_STICKY
    }

    override fun onGetRoot(clientPackageName: String, clientUid: Int, rootHints: Bundle?) = BrowserRoot("root", null)

    override fun onLoadChildren(parentId: String, result: Result<MutableList<MediaBrowserCompat.MediaItem>>) {
        val item = MediaBrowserCompat.MediaItem(
            MediaDescriptionCompat.Builder().setMediaId("lyrics").setTitle("Live lyrics").build(),
            MediaBrowserCompat.MediaItem.FLAG_PLAYABLE,
        )
        result.sendResult(mutableListOf(item))
    }

    override fun onDestroy() {
        scope.cancel()
        monitor.stop()
        session.release()
        super.onDestroy()
    }
}
