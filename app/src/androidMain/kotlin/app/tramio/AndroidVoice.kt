package app.tramio

import android.content.Context
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import app.tramio.platform.Card
import app.tramio.platform.Clip
import app.tramio.platform.Playback
import app.tramio.platform.Voice
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Speaks over whatever the rider is listening to: their music pauses for a story and goes on after
 * it, a phone call pauses the story and the story goes on after the call.
 */
@OptIn(UnstableApi::class)
class AndroidVoice(private val context: Context) : Voice {
    override val playback = MutableStateFlow(Playback())
    override var onEnd: () -> Unit = {}
    override var onHeld: (Boolean) -> Unit = {}
    override var onStopRide: () -> Unit = {}
    /** Told when the card on the lock screen changes, so that the service redraws its notification. */
    var onCard: () -> Unit = {}
    var card: Card? = null; private set
    var held = false; private set

    private val main = Handler(Looper.getMainLooper())
    private val audio = context.getSystemService(AudioManager::class.java)
    private var clips: List<Clip> = emptyList()
    /** Set while something else has the loudspeaker and will give it back. */
    private var waiting = false
    /** Set if nobody will tell when it is given back, so that it has to be asked for. */
    private var asking = false
    private var hasFocus = false
    private var jumps = 0

    private val player = ExoPlayer.Builder(context).setHandleAudioBecomingNoisy(true).setSeekBackIncrementMs(10_000).build().apply {
        setAudioAttributes(androidx.media3.common.AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build(), false)
        addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) finished()
            }
            override fun onPlayWhenReadyChanged(on: Boolean, reason: Int) {
                if (!on && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY) hold(true, forNow = false)
            }
            override fun onPlayerError(error: PlaybackException) {
                log("audio-error", error.toString())
                finished()
            }
        })
    }

    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        .setWillPauseWhenDucked(true)
        .setOnAudioFocusChangeListener({ change ->
            when (change) {
                AudioManager.AUDIOFOCUS_GAIN -> { hasFocus = true; if (waiting) hold(false) }
                // Another app plays for good: the rider chose it. A story waits for the play button.
                AudioManager.AUDIOFOCUS_LOSS -> { hasFocus = false; if (busy) hold(true, forNow = calling && (waiting || !held)) }
                // A story the rider has paused stays paused when this is over.
                else -> { hasFocus = false; if (busy && !held) hold(true, forNow = true) }
            }
        }, main)
        .build()

    val session = MediaSession(context, "tramio").apply {
        setCallback(object : MediaSession.Callback() {
            override fun onPlay() = hold(false)
            override fun onPause() = hold(true, forNow = false)
            override fun onSkipToNext() = skip()
            override fun onRewind() = seek((playback.value.seconds - 10).coerceAtLeast(0.0))
            override fun onSeekTo(pos: Long) = seek(pos / 1000.0)
            override fun onStop() = onStopRide()
            override fun onCustomAction(action: String, extras: Bundle?) { if (action == STOP_RIDE) onStopRide() }
        })
    }

    val busy get() = clips.isNotEmpty()
    private val calling get() = audio.mode != AudioManager.MODE_NORMAL

    override fun play(clips: List<Clip>) {
        this.clips = clips
        player.setMediaItems(clips.map { MediaItem.fromUri(if (it.file.startsWith("/")) "file://${it.file}" else "asset:///content/${it.file}") })
        player.prepare()
        waiting = false
        asking = false
        held = false
        if (takeFocus()) player.play() else hold(true, forNow = true)
        follow()
    }

    private fun takeFocus(): Boolean {
        if (hasFocus) return true
        hasFocus = audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        asking = !hasFocus
        return hasFocus
    }

    private fun giveFocus() {
        audio.abandonAudioFocusRequest(focus)
        hasFocus = false
    }

    /** Stops or lets go on, whoever asked for it. [forNow]: go on by itself as soon as possible. */
    private fun hold(on: Boolean, forNow: Boolean = false) {
        // Earphones pulled out after a ride say nothing about the next one.
        if (card == null) return
        waiting = on && forNow
        val changed = held != on
        if (!on && busy && !takeFocus()) { // Still on the phone.
            waiting = true
            onHeld(true)
            return
        }
        held = on
        if (on && busy) player.pause()
        if (changed) onHeld(on)
        if (!on && busy) player.play()
        publish()
    }

    fun skip() { if (busy) finished() }

    private fun finished() {
        clear()
        onEnd()
    }

    private fun clear() {
        clips = emptyList()
        // What the story waited for is no longer its business, and the rider has not paused the ride.
        val lift = waiting
        waiting = false
        player.stop()
        player.clearMediaItems()
        giveFocus()
        if (lift) held = false
        publish()
        if (lift) onHeld(false)
    }

    /** Paused on the screen, a story gives the rider their music back meanwhile. */
    override fun pause() { hold(true); giveFocus() }
    override fun resume() = hold(false)
    override fun stop() { if (busy) clear() }

    override fun seek(seconds: Double) {
        if (!busy) return
        var left = seconds
        var i = 0
        while (i < clips.size - 1 && left >= clips[i].seconds) left -= clips[i++].seconds
        player.seekTo(i, (left * 1000).toLong())
        jumps++
        publish()
    }

    /** Publishes the position while something plays, and asks for the loudspeaker back after a call. */
    private fun follow() {
        main.removeCallbacksAndMessages(TICK)
        publish()
        if (busy) main.postDelayed({
            if (waiting && calling) asking = true
            else if (waiting && asking && takeFocus()) hold(false)
            follow()
        }, TICK, if (waiting) 1500 else 250)
    }

    private var shown: Any? = null
    private var said: Any? = null
    private var drawnButtons: Any? = null

    private fun publish() {
        val length = clips.sumOf { it.seconds }
        val at = clips.take(player.currentMediaItemIndex).sumOf { it.seconds } + player.currentPosition / 1000.0
        playback.value = if (busy) Playback(!held, true, at.coerceAtMost(length), length) else Playback()

        // While nothing is told the ride still "plays": the headphones' button then means "no stories, please".
        val actions = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP or
            if (busy) PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_REWIND or PlaybackState.ACTION_SEEK_TO else 0
        // The system counts the seconds by itself from here: it is told when that begins, ends or jumps.
        val now = listOf(held, clips, card, player.isPlaying, jumps)
        if (now == shown) return
        shown = now
        val buttons = held to busy
        if (buttons != drawnButtons) { drawnButtons = buttons; onCard() }
        val c = card
        session.setPlaybackState(
            PlaybackState.Builder().setActions(actions)
                .setState(if (held) PlaybackState.STATE_PAUSED else PlaybackState.STATE_PLAYING, if (busy) (at * 1000).toLong() else PlaybackState.PLAYBACK_POSITION_UNKNOWN, if (busy && !held) 1f else 0f)
                .apply { if (c != null) addCustomAction(PlaybackState.CustomAction.Builder(STOP_RIDE, c.stopLabel, android.R.drawable.ic_menu_close_clear_cancel).build()) }
                .build(),
        )
        // This carries the photo, and every copy of it goes to the lock screen and to whoever else shows it.
        val what = c to clips
        if (what == said) return
        said = what
        session.setMetadata(
            MediaMetadata.Builder().apply {
                if (c == null) return@apply
                putString(MediaMetadata.METADATA_KEY_TITLE, c.title)
                putString(MediaMetadata.METADATA_KEY_ARTIST, c.subtitle)
                if (busy) putLong(MediaMetadata.METADATA_KEY_DURATION, (length * 1000).toLong())
                picture(c)?.let { putBitmap(MediaMetadata.METADATA_KEY_ART, it) }
            }.build(),
        )
    }

    private var drawn: Pair<String, android.graphics.Bitmap?>? = null

    fun picture(c: Card): android.graphics.Bitmap? {
        val path = c.picture ?: return null
        drawn?.let { if (it.first == path) return it.second }
        val bitmap = try { small((if (path.startsWith("/")) java.io.File(path).inputStream() else context.assets.open("content/$path")).use { it.readBytes() }) } catch (_: java.io.IOException) { null }
        drawn = path to bitmap
        return bitmap
    }

    /** As large as a lock screen shows it, and no larger. */
    private fun small(photo: ByteArray): android.graphics.Bitmap? {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(photo, 0, photo.size, size)
        return BitmapFactory.decodeByteArray(photo, 0, photo.size, BitmapFactory.Options().apply { inSampleSize = (size.outWidth / 600).coerceIn(1, 8) })
    }

    override fun show(card: Card?) {
        this.card = card
        session.isActive = card != null
        if (card == null) held = false
        publish()
        onCard()
    }

    private fun log(event: String, detail: String) = android.util.Log.i("tramio", "$event $detail")

    private companion object {
        const val STOP_RIDE = "stop-ride"
        val TICK = Any()
    }
}
