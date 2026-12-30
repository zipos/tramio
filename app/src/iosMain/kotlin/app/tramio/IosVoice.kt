@file:OptIn(ExperimentalForeignApi::class)

package app.tramio

import app.tramio.platform.Card
import app.tramio.platform.Clip
import app.tramio.platform.Playback
import app.tramio.platform.Voice
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.flow.MutableStateFlow
import platform.AVFAudio.AVAudioPlayer
import platform.AVFAudio.AVAudioPlayerDelegateProtocol
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryOptionDuckOthers
import platform.AVFAudio.AVAudioSessionCategoryOptionInterruptSpokenAudioAndMixWithOthers
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.AVAudioSessionInterruptionNotification
import platform.AVFAudio.AVAudioSessionInterruptionReasonKey
import platform.AVFAudio.AVAudioSessionInterruptionReasonRouteDisconnected
import platform.AVFAudio.AVAudioSessionInterruptionTypeBegan
import platform.AVFAudio.AVAudioSessionInterruptionTypeKey
import platform.AVFAudio.AVAudioSessionModeSpokenAudio
import platform.AVFAudio.AVAudioSessionRouteChangeNotification
import platform.AVFAudio.AVAudioSessionRouteChangeReasonKey
import platform.AVFAudio.AVAudioSessionRouteChangeReasonOldDeviceUnavailable
import platform.AVFAudio.AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation
import platform.AVFAudio.otherAudioPlaying
import platform.AVFAudio.setActive
import platform.CallKit.CXCall
import platform.CallKit.CXCallObserver
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSNumber
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSTimer
import platform.Foundation.NSURL
import platform.MediaPlayer.MPMediaItemArtwork
import platform.MediaPlayer.MPMediaItemPropertyArtist
import platform.MediaPlayer.MPMediaItemPropertyArtwork
import platform.MediaPlayer.MPMediaItemPropertyPlaybackDuration
import platform.MediaPlayer.MPMediaItemPropertyTitle
import platform.MediaPlayer.MPNowPlayingInfoCenter
import platform.MediaPlayer.MPNowPlayingInfoPropertyElapsedPlaybackTime
import platform.MediaPlayer.MPNowPlayingInfoPropertyPlaybackRate
import platform.MediaPlayer.MPRemoteCommandCenter
import platform.MediaPlayer.MPRemoteCommandHandlerStatusSuccess
import platform.UIKit.UIImage
import platform.darwin.NSObject

/**
 * Speaks from the pocket. With silence around, the ride owns the sound and the lock screen shows
 * it. If music is on when the ride begins, the stories only lower it, as directions in Maps do.
 */
class IosVoice(private val root: String) : Voice {
    override val playback = MutableStateFlow(Playback())
    override var onEnd: () -> Unit = {}
    override var onHeld: (Boolean) -> Unit = {}
    override var onStopRide: () -> Unit = {}

    private val session = AVAudioSession.sharedInstance()
    private var clips: List<Clip> = emptyList()
    private var index = 0
    private var player: AVAudioPlayer? = null
    private var held = false
    private var card: Card? = null
    private var riding = false
    private var overMusic = false
    /** Set while music that began during the ride has the sound. */
    private var yielded = false
    private var waiting = Wait.NO
    private var ticks = 0
    private var ticker: NSTimer? = null
    private val calls = CXCallObserver()
    private val calling get() = calls.calls.any { it is CXCall && !it.hasEnded }
    private val busy get() = clips.isNotEmpty()

    private val delegate = object : NSObject(), AVAudioPlayerDelegateProtocol {
        override fun audioPlayerDidFinishPlaying(player: AVAudioPlayer, successfully: Boolean) = next()
    }

    init {
        val centre = NSNotificationCenter.defaultCenter
        centre.addObserverForName(AVAudioSessionInterruptionNotification, null, NSOperationQueue.mainQueue) { note ->
            val began = (note?.userInfo?.get(AVAudioSessionInterruptionTypeKey) as? NSNumber)?.unsignedIntegerValue == AVAudioSessionInterruptionTypeBegan
            // Headphones that go away count as an interruption too.
            val unplugged = (note?.userInfo?.get(AVAudioSessionInterruptionReasonKey) as? NSNumber)?.unsignedIntegerValue == AVAudioSessionInterruptionReasonRouteDisconnected
            if (began) {
                // Music that the rider puts on between two stories: from now on speak over it.
                if (riding && !busy && !calling && !unplugged) { yielded = !overMusic; mix() }
                // What the rider has paused stays paused when this is over.
                else {
                    yielded = false
                    hold(true, if (!unplugged && (waiting != Wait.NO || !held)) Wait.FOR_THE_END else Wait.NO)
                }
            } else if (riding) {
                // The one moment when iOS gives the sound back to an app in a pocket.
                if (yielded) { yielded = false; own() } else if (!overMusic) session.setActive(true, null)
                if (waiting != Wait.NO) hold(false)
            }
        }
        centre.addObserverForName(AVAudioSessionRouteChangeNotification, null, NSOperationQueue.mainQueue) { note ->
            val gone = (note?.userInfo?.get(AVAudioSessionRouteChangeReasonKey) as? NSNumber)?.unsignedIntegerValue == AVAudioSessionRouteChangeReasonOldDeviceUnavailable
            if (gone) hold(true)
        }
        val remote = MPRemoteCommandCenter.sharedCommandCenter()
        remote.playCommand.addTargetWithHandler { hold(false); MPRemoteCommandHandlerStatusSuccess }
        remote.pauseCommand.addTargetWithHandler { hold(true); MPRemoteCommandHandlerStatusSuccess }
        remote.togglePlayPauseCommand.addTargetWithHandler { hold(!held); MPRemoteCommandHandlerStatusSuccess }
        remote.nextTrackCommand.addTargetWithHandler { if (busy) finished(); MPRemoteCommandHandlerStatusSuccess }
        remote.skipBackwardCommand.preferredIntervals = listOf(10)
        remote.skipBackwardCommand.addTargetWithHandler { seek((playback.value.seconds - 10).coerceAtLeast(0.0)); MPRemoteCommandHandlerStatusSuccess }
    }

    /** A ride begins or ends, or a story told without one. The session must be taken while the app is on the screen. */
    fun riding(on: Boolean) {
        if (on == riding) return
        riding = on
        if (on) {
            yielded = false
            if (session.otherAudioPlaying) mix() else own()
        } else release()
    }

    /** The sound belongs to the ride, and the lock screen shows it. */
    private fun own() {
        overMusic = false
        session.setCategory(AVAudioSessionCategoryPlayback, AVAudioSessionModeSpokenAudio, 0uL, null)
        session.setActive(true, null)
    }

    /** The sound belongs to something else, and stories only lower it. */
    private fun mix() {
        overMusic = true
        val options = AVAudioSessionCategoryOptionDuckOthers or AVAudioSessionCategoryOptionInterruptSpokenAudioAndMixWithOthers
        session.setCategory(AVAudioSessionCategoryPlayback, AVAudioSessionModeSpokenAudio, options, null)
    }

    /** Starts or goes on. In a pocket iOS may refuse the sound for the app alone, but not together with others. */
    private fun sound(): Boolean {
        // Together with others iOS would let a story talk into a phone call.
        if (calling) return false
        var active = session.setActive(true, null)
        if (!active && !overMusic) { mix(); active = session.setActive(true, null) }
        return active && player?.play() == true
    }

    private fun whole(path: String) = if (path.startsWith('/')) path else root + path

    override fun play(clips: List<Clip>) {
        this.clips = clips
        index = 0
        held = false
        waiting = Wait.NO
        open(0.0)
        ticker?.invalidate()
        ticker = NSTimer.scheduledTimerWithTimeInterval(0.25, true) {
            if (waiting == Wait.FOR_SOUND && !calling && ++ticks % 6 == 0) hold(false)
            publish()
        }
        show()
    }

    private fun open(from: Double) {
        player?.delegate = null
        player?.stop()
        player = AVAudioPlayer(NSURL.fileURLWithPath(whole(clips[index].file)), null).also {
            it.delegate = delegate
            it.currentTime = from
        }
        if (!held && !sound()) hold(true, Wait.FOR_SOUND)
        publish()
    }

    private fun next() {
        if (++index < clips.size) open(0.0) else finished()
    }

    private fun finished() {
        clear()
        onEnd()
    }

    private fun clear() {
        ticker?.invalidate()
        ticker = null
        player?.delegate = null
        player?.stop()
        player = null
        clips = emptyList()
        // Music that was lowered comes back up between stories.
        if (overMusic) release()
        publish()
        // The story waited for the sound, not the rider: the ride goes on without it.
        if (waiting == Wait.FOR_SOUND) {
            waiting = Wait.NO
            held = false
            onHeld(false)
        }
        show()
    }

    private fun release() = session.setActive(false, AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation, null)

    /** Stops or lets go on, whoever asked for it. [wait]: go on by itself, and when. */
    private fun hold(on: Boolean, wait: Wait = Wait.NO) {
        if (!riding) return
        if (on) {
            player?.pause()
            // Paused over music, a story gives the music back meanwhile. Only an active session hears of a call's end.
            if (busy && overMusic && wait != Wait.FOR_THE_END) release()
        } else if (busy) {
            if (!sound()) return hold(true, Wait.FOR_SOUND)
        } else if (!overMusic) session.setActive(true, null)
        waiting = wait
        val changed = held != on
        held = on
        if (changed) onHeld(on)
        publish()
        show()
    }

    private enum class Wait { NO, FOR_THE_END, FOR_SOUND }

    override fun pause() = hold(true)
    override fun resume() = hold(false)
    override fun stop() { if (busy) clear() }

    override fun seek(seconds: Double) {
        if (!busy) return
        var left = seconds
        index = 0
        while (index < clips.size - 1 && left >= clips[index].seconds) left -= clips[index++].seconds
        open(left)
        show()
    }

    private fun publish() {
        val at = clips.take(index).sumOf { it.seconds } + (player?.currentTime ?: 0.0)
        val length = clips.sumOf { it.seconds }
        playback.value = if (busy) Playback(!held, true, at.coerceAtMost(length), length) else Playback()
    }

    override fun show(card: Card?) {
        this.card = card
        if (card == null) held = false
        show()
    }

    private fun show() {
        val c = card
        MPNowPlayingInfoCenter.defaultCenter().nowPlayingInfo = if (c == null) null else buildMap<Any?, Any> {
            put(MPMediaItemPropertyTitle, c.title)
            put(MPMediaItemPropertyArtist, c.subtitle)
            if (busy) {
                put(MPMediaItemPropertyPlaybackDuration, playback.value.length)
                put(MPNowPlayingInfoPropertyElapsedPlaybackTime, playback.value.seconds)
            }
            put(MPNowPlayingInfoPropertyPlaybackRate, if (busy && !held) 1.0 else 0.0)
            c.picture?.let { UIImage.imageWithContentsOfFile(whole(it)) }?.let { put(MPMediaItemPropertyArtwork, MPMediaItemArtwork(it.size) { _ -> it }) }
        }
    }
}
