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
import platform.AVFAudio.AVAudioSessionInterruptionTypeBegan
import platform.AVFAudio.AVAudioSessionInterruptionTypeKey
import platform.AVFAudio.AVAudioSessionModeSpokenAudio
import platform.AVFAudio.AVAudioSessionRouteChangeNotification
import platform.AVFAudio.AVAudioSessionRouteChangeReasonKey
import platform.AVFAudio.AVAudioSessionRouteChangeReasonOldDeviceUnavailable
import platform.AVFAudio.AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation
import platform.AVFAudio.otherAudioPlaying
import platform.AVFAudio.setActive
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
    private var ticker: NSTimer? = null
    private val busy get() = clips.isNotEmpty()

    private val delegate = object : NSObject(), AVAudioPlayerDelegateProtocol {
        override fun audioPlayerDidFinishPlaying(player: AVAudioPlayer, successfully: Boolean) = next()
    }

    init {
        val centre = NSNotificationCenter.defaultCenter
        centre.addObserverForName(AVAudioSessionInterruptionNotification, null, NSOperationQueue.mainQueue) { note ->
            val began = (note?.userInfo?.get(AVAudioSessionInterruptionTypeKey) as? NSNumber)?.unsignedIntegerValue == AVAudioSessionInterruptionTypeBegan
            if (began) hold(true) else if (riding) hold(false)
        }
        centre.addObserverForName(AVAudioSessionRouteChangeNotification, null, NSOperationQueue.mainQueue) { note ->
            val gone = (note?.userInfo?.get(AVAudioSessionRouteChangeReasonKey) as? NSNumber)?.unsignedIntegerValue == AVAudioSessionRouteChangeReasonOldDeviceUnavailable
            if (gone && busy) hold(true)
        }
        val remote = MPRemoteCommandCenter.sharedCommandCenter()
        remote.playCommand.addTargetWithHandler { hold(false); MPRemoteCommandHandlerStatusSuccess }
        remote.pauseCommand.addTargetWithHandler { hold(true); MPRemoteCommandHandlerStatusSuccess }
        remote.togglePlayPauseCommand.addTargetWithHandler { hold(!held); MPRemoteCommandHandlerStatusSuccess }
        remote.nextTrackCommand.addTargetWithHandler { if (busy) finished(); MPRemoteCommandHandlerStatusSuccess }
        remote.skipBackwardCommand.preferredIntervals = listOf(10)
        remote.skipBackwardCommand.addTargetWithHandler { seek((playback.value.seconds - 10).coerceAtLeast(0.0)); MPRemoteCommandHandlerStatusSuccess }
    }

    /** A ride begins or ends. The session must be taken while the app is on the screen. */
    fun riding(on: Boolean) {
        if (on == riding) return
        riding = on
        if (on) {
            overMusic = session.otherAudioPlaying
            val options = if (overMusic) AVAudioSessionCategoryOptionDuckOthers or AVAudioSessionCategoryOptionInterruptSpokenAudioAndMixWithOthers else 0uL
            session.setCategory(AVAudioSessionCategoryPlayback, AVAudioSessionModeSpokenAudio, options, null)
            if (!overMusic) session.setActive(true, null)
        } else session.setActive(false, AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation, null)
    }

    override fun play(clips: List<Clip>) {
        this.clips = clips
        index = 0
        held = false
        session.setActive(true, null)
        open(0.0)
        ticker?.invalidate()
        ticker = NSTimer.scheduledTimerWithTimeInterval(0.25, true) { publish() }
        show()
    }

    private fun open(from: Double) {
        player?.delegate = null
        player?.stop()
        player = AVAudioPlayer(NSURL.fileURLWithPath(root + clips[index].file), null).also {
            it.delegate = delegate
            it.currentTime = from
            if (!held) it.play()
        }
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
        if (overMusic) session.setActive(false, AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation, null)
        publish()
        show()
    }

    private fun hold(on: Boolean) {
        val changed = held != on
        held = on
        if (on) player?.pause()
        if (changed) onHeld(on)
        if (!on && busy) { session.setActive(true, null); player?.play() }
        publish()
        show()
    }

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
            c.picture?.let { UIImage.imageWithContentsOfFile(root + it) }?.let { put(MPMediaItemPropertyArtwork, MPMediaItemArtwork(it.size) { _ -> it }) }
        }
    }
}
