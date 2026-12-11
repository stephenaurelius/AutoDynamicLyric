package com.dynamiclyrics

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/** Process-wide state shared between the media service (engine) and the phone UI. */
object AppState {
    private const val PREFS = "settings"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_OFFSET = "offset_ms"
    private const val KEY_SCALE = "text_scale"
    const val OFFSET_STEP_MS = 500L

    val DEFAULT_COLORS = intArrayOf(0xFF6C4DFF.toInt(), 0xFF00B8D4.toInt(), 0xFFFF4081.toInt())

    private val _line = MutableStateFlow("")
    val line: StateFlow<String> = _line

    private val _lines = MutableStateFlow<List<String>>(emptyList())
    val lines: StateFlow<List<String>> = _lines

    private val _index = MutableStateFlow(-1)
    val index: StateFlow<Int> = _index

    private val _trackTitle = MutableStateFlow("")
    val trackTitle: StateFlow<String> = _trackTitle
    private val _trackArtist = MutableStateFlow("")
    val trackArtist: StateFlow<String> = _trackArtist
    fun publishTrackInfo(title: String, artist: String) { _trackTitle.value = title; _trackArtist.value = artist }

    private val _trackLabel = MutableStateFlow("")
    val trackLabel: StateFlow<String> = _trackLabel

    private val _status = MutableStateFlow("")
    val status: StateFlow<String> = _status

    private val _colors = MutableStateFlow(DEFAULT_COLORS)
    val colors: StateFlow<IntArray> = _colors

    private val _offsetMs = MutableStateFlow(0L)
    val offsetMs: StateFlow<Long> = _offsetMs

    private val _resync = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val resync: SharedFlow<Unit> = _resync

    private val _art = MutableStateFlow<android.graphics.Bitmap?>(null)
    val art: StateFlow<android.graphics.Bitmap?> = _art
    fun publishArt(b: android.graphics.Bitmap?) { _art.value = b }

    @Volatile var ownTitle = ""
    @Volatile var ownArtist = ""

    /** Every title/artist pair we have published, so mirrors of our own session (even stale ones) are recognised. */
    private val ownPairs: MutableSet<String> = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap())
    fun rememberOwn(title: String, artist: String) { if (ownPairs.size < 5000) ownPairs.add("$title\u0000$artist") }
    fun isOwn(title: String?, artist: String?) = title != null && "$title\u0000${artist.orEmpty()}" in ownPairs

    fun publishLine(text: String) { _line.value = text }
    fun publishLyrics(lines: List<String>) { _lines.value = lines }
    fun publishIndex(i: Int) { _index.value = i }
    fun publishTrackLabel(s: String) { _trackLabel.value = s }
    fun publishStatus(s: String) { _status.value = s }
    fun publishColors(c: IntArray) { _colors.value = c }

    fun loadOffset(context: Context) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        _offsetMs.value = p.getLong(KEY_OFFSET, 0L)
        _textScale.value = p.getFloat(KEY_SCALE, 1f)
    }

    private val _textScale = MutableStateFlow(1f)
    val textScale: StateFlow<Float> = _textScale

    fun setTextScale(context: Context, s: Float) {
        val v = (Math.round(s.coerceIn(0.8f, 1.6f) * 10) / 10f)
        _textScale.value = v
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putFloat(KEY_SCALE, v).apply()
    }

    fun setOffset(context: Context, ms: Long) {
        val v = ms.coerceIn(-30_000L, 30_000L)
        _offsetMs.value = v
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong(KEY_OFFSET, v).apply()
    }

    fun requestResync() { _resync.tryEmit(Unit) }

    fun isEnabled(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, true)

    fun setEnabled(context: Context, enabled: Boolean) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, enabled).apply()

    fun hasNotificationAccess(context: Context): Boolean {
        val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners") ?: return false
        val mine = ComponentName(context, NowPlayingListenerService::class.java)
        return flat.split(":").any { ComponentName.unflattenFromString(it) == mine }
    }
}
