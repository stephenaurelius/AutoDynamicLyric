package com.dynamiclyrics

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class Track(val title: String, val artist: String, val durationMs: Long, val packageName: String)

data class Playback(
    val playing: Boolean = false,
    val positionMs: Long = 0,
    val updateTimeMs: Long = 0,
    val speed: Float = 1f,
) {
    /** Current position, extrapolated from the last playback-state update. */
    fun currentPosition(now: Long = SystemClock.elapsedRealtime()): Long =
        if (playing) positionMs + ((now - updateTimeMs) * speed).toLong() else positionMs
}

/** Watches the active media sessions of other apps (needs notification access). */
class NowPlayingMonitor(private val context: Context) {
    private val _track = MutableStateFlow<Track?>(null)
    private val _playback = MutableStateFlow(Playback())
    val track: StateFlow<Track?> = _track
    val playback: StateFlow<Playback> = _playback
    private val _art = MutableStateFlow<android.graphics.Bitmap?>(null)
    val art: StateFlow<android.graphics.Bitmap?> = _art

    var active = false
        private set

    private val manager = context.getSystemService(MediaSessionManager::class.java)
    private val listenerComponent = ComponentName(context, NowPlayingListenerService::class.java)
    private var controller: MediaController? = null

    val transport: MediaController.TransportControls? get() = controller?.transportControls

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { refresh(it) }

    private val callback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = publishTrack()
        override fun onPlaybackStateChanged(state: PlaybackState?) = publishPlayback()
        override fun onSessionDestroyed() = refresh(runCatching { manager.getActiveSessions(listenerComponent) }.getOrNull())
    }

    /** Returns false when notification access has not been granted. */
    fun start(): Boolean {
        if (active) return true
        return try {
            manager.addOnActiveSessionsChangedListener(sessionsListener, listenerComponent)
            active = true
            refresh(manager.getActiveSessions(listenerComponent))
            true
        } catch (e: SecurityException) {
            false
        }
    }

    fun stop() {
        if (active) manager.removeOnActiveSessionsChangedListener(sessionsListener)
        active = false
        controller?.unregisterCallback(callback)
        controller = null
    }

    private var lastSeenAt = 0L

    /** Our own session, or another app (e.g. Android Auto) that mirrors it, must never be treated as the source. */
    private fun isOwnOrMirror(c: MediaController): Boolean {
        if (c.packageName == context.packageName || c.packageName in MIRROR_PACKAGES) return true
        val m = c.metadata ?: return false
        if (m.getString(MediaMetadata.METADATA_KEY_MEDIA_ID) == "lyrics") return true
        return AppState.isOwn(m.getString(MediaMetadata.METADATA_KEY_TITLE), m.getString(MediaMetadata.METADATA_KEY_ARTIST))
    }

    private companion object {
        val MIRROR_PACKAGES = setOf("com.google.android.projection.gearhead", "com.google.android.gms")
    }

    private fun refresh(sessions: List<MediaController>?) {
        // A null list means the query failed; keep the current state rather than dropping the track.
        if (sessions == null) return
        val candidates = sessions.filter { !isOwnOrMirror(it) }
        val current = controller
        val playing = candidates.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
        val chosen = playing
            ?: candidates.firstOrNull { current != null && it.sessionToken == current.sessionToken }
            ?: candidates.firstOrNull { it.metadata != null }
        if (chosen == null) {
            // Players briefly drop their session while the app is being switched; wait before giving up.
            if (current != null && SystemClock.elapsedRealtime() - lastSeenAt < 5_000) return
        } else {
            lastSeenAt = SystemClock.elapsedRealtime()
        }
        if (chosen?.sessionToken != current?.sessionToken) {
            current?.unregisterCallback(callback)
            controller = chosen
            chosen?.registerCallback(callback)
        }
        publishTrack()
        publishPlayback()
    }

    /** Cheap reconciliation in case a session callback was missed. */
    fun poll() {
        if (!active) return
        refresh(runCatching { manager.getActiveSessions(listenerComponent) }.getOrNull())
    }

    /** Re-reads sessions, metadata and playback position from the player. */
    fun resync() {
        if (!active) { start(); return }
        poll()
    }

    private fun publishTrack() {
        val c = controller
        if (c != null && isOwnOrMirror(c)) {
            refresh(runCatching { manager.getActiveSessions(listenerComponent) }.getOrNull())
            return
        }
        val m = c?.metadata
        val title = m?.getString(MediaMetadata.METADATA_KEY_TITLE)
        // Some players emit empty metadata between tracks; keep the last known track meanwhile.
        if (c != null && title.isNullOrBlank()) return
        _art.value = m?.let {
            it.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: it.getBitmap(MediaMetadata.METADATA_KEY_ART)
                ?: it.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        }
        _track.value = if (c == null || title.isNullOrBlank()) null else Track(
            title = title,
            artist = m.getString(MediaMetadata.METADATA_KEY_ARTIST)
                ?: m.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST).orEmpty(),
            durationMs = m.getLong(MediaMetadata.METADATA_KEY_DURATION),
            packageName = c.packageName,
        )
    }

    private fun publishPlayback() {
        val s = controller?.playbackState
        val st = s?.state
        // Between songs players report buffering/skipping; treat that as still playing so the car view isn't dropped.
        val transitional = st == PlaybackState.STATE_BUFFERING || st == PlaybackState.STATE_CONNECTING ||
            st == PlaybackState.STATE_SKIPPING_TO_NEXT || st == PlaybackState.STATE_SKIPPING_TO_PREVIOUS ||
            st == PlaybackState.STATE_SKIPPING_TO_QUEUE_ITEM
        _playback.value = if (s == null) Playback() else Playback(
            playing = st == PlaybackState.STATE_PLAYING || transitional,
            positionMs = s.position.coerceAtLeast(0),
            updateTimeMs = s.lastPositionUpdateTime,
            speed = if (s.playbackSpeed == 0f) 1f else s.playbackSpeed,
        )
    }
}
