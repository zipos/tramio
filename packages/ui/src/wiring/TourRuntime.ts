// TourRuntime — Command translator bridging the pure engine reducer
// with autolinked Expo native modules.
//
// The custom turbo modules under packages/native/ are NOT autolinked into
// the Expo prebuild, so this runtime drives:
//   - expo-location (via LocationAdapter + the engine JS geofence pipeline)
//   - expo-speech   (for TTS narration)
//   - expo-keep-awake (to keep the screen/CPU alive during a tour)
//   - expo-audio    (audio session configuration for background playback)
//
// It holds the current TourState, dispatches EngineEvents through the
// reducer, and executes resulting EngineCommands against those modules.
// Narrative text for each POI is supplied via a `narrativeResolver` so
// the runtime stays decoupled from bundle storage.
//
// BUG 2 FIX: Every utterance has a number, and every stop or new utterance
// moves the counter on. A callback with an old number belongs to speech we
// ended ourselves and is ignored. An onStopped with the current number is an
// OS-level interruption (phone call, Siri, audio focus loss) and dispatches
// FocusLoss instead of AudioFinished, leaving the POI unconsumed so it can
// replay. Android reports a stop late, after the next utterance was queued,
// so a plain flag is not enough.
//
// BUG 5 FIX: After a pipeline fire, we advance the stored pipeline state's
// consumed set so the pipeline short-circuits that POI on subsequent fixes.

import * as Speech from 'expo-speech';
import { activateKeepAwakeAsync, deactivateKeepAwake } from 'expo-keep-awake';
import { AppState, type NativeEventSubscription } from 'react-native';

import type {
  AcceptedUpdate,
  EngineCommand,
  EngineEvent,
  StartTourConfig,
  TourSession,
  TourState,
} from '../../../engine/src';
import {
  INITIAL_STATE,
  MAX_QUEUED_TRIGGER_DISTANCE_M,
  reduce,
  projectOnRoute,
} from '../../../engine/src';
import { LocationAdapter, type LocationDeliveryStatus } from './locationAdapter';
import { DEFAULT_PLAYBACK_SPEED, type PlaybackSpeed } from './playbackSpeed';
import { configureTourAudioSession, releaseTourAudioSession } from './audioSession';
import type {
  AudioInterruption,
  AudioPlaybackCallbacks,
  AudioPlaybackPort,
} from './AudioPlaybackPort';
import { FieldDiagnosticsRecorder } from './fieldDiagnostics';
import { rideLog } from './rideLog';
import {
  DEFAULT_PREVIEW_SPEED,
  startRidePreview,
  type PreviewSpeed,
  type RidePreview,
} from './ridePreview';

export type StateListener = (state: TourState) => void;

/**
 * Resolves the narrative text to speak for a given segment id.
 * Segment ids follow the reducer convention `{poiId}:{lang}`.
 * Returns `null` if no narrative is available (runtime falls back to a
 * generic line so playback still completes and the tour advances).
 */
export type NarrativeResolver = (segmentId: string) => string | null;

/**
 * Delivery style for a segment, applied on top of the user's chosen
 * playback speed.
 *
 * This exists so that content of different weight is not all delivered
 * in the same register. Memorial material (Holocaust sites, cemeteries)
 * is authored with a sub-1 multiplier so it is spoken more slowly than
 * a note about a shopping centre. Returning `null` means "no
 * adjustment".
 */
export type SegmentStyleResolver = (
  segmentId: string,
) => { readonly rateMultiplier: number } | null;

export interface TourRuntimeOptions {
  /** Maps a segmentId to the narrative text to speak. */
  narrativeResolver?: NarrativeResolver;
  /** Maps a segmentId to a delivery-rate adjustment. */
  segmentStyleResolver?: SegmentStyleResolver;
  /** Speech language override; defaults to the tour config language. */
  speechLanguage?: string;
  /**
   * Injectable audio playback port for pre-rendered audio files.
   * When absent, pre-rendered audio commands trigger a TTS fallback.
   */
  audioPort?: AudioPlaybackPort;
}

/** Background status exposed to the UI for a "no background" warning. */
export interface BackgroundStatus {
  mode: 'background' | 'foreground-only';
  reason?: string;
}

export type BackgroundStatusListener = (status: BackgroundStatus) => void;
export type LastFixListener = (ms: number | null) => void;
export type LocationDeliveryStatusListener = (status: LocationDeliveryStatus) => void;

export type { LocationDeliveryStatus };

/**
 * Whether narration can actually be spoken on this device.
 *
 * expo-speech is a thin wrapper over the platform TTS engine. An Android
 * device may have NO engine installed, or none set as default, in which case
 * `Speech.speak()` silently no-ops: no onStart, no onDone, no onError, no
 * onStopped. Because the reducer only clears `session.playing` on
 * AudioFinished, that silence strands the engine mid-segment and the
 * single-segment invariant then suppresses EVERY remaining POI for the rest
 * of the ride. So a missing TTS engine is not merely "narration is quiet" —
 * it hangs the tour on POI #1.
 *
 * Two defences: probe for voices at tour start, and watchdog every utterance.
 */
export interface SpeechStatus {
  available: boolean;
  reason?: 'no-engine' | 'no-voice-for-language' | 'failed';
}

export type SpeechStatusListener = (status: SpeechStatus) => void;

/** Why the last tour ended, so the closing screen can say so. */
export type EndReason = 'rider' | 'arrived' | 'no-location';

export interface StartTourRuntimeOptions {
  /** Drive a simulated vehicle along the route instead of using the phone's GPS. */
  readonly preview?: boolean;
  readonly previewSpeed?: PreviewSpeed;
}

/**
 * Pre-rendered audio that has not advanced for this long is treated as over.
 * A phone call or another app can take the audio output and never give it back.
 * Without this the engine would wait for a segment that cannot finish and stay
 * silent for the rest of the ride.
 */
export const AUDIO_STALL_MS = 30_000;
/** A story waits this long for a phone call to end. */
export const CALL_LIMIT_MS = 10 * 60_000;
/** A recording that has not begun after this long gets a second push. */
const AUDIO_RETRY_MS = 5_000;
/** How often a preview looks for stalled audio. A live ride does so on every fix. */
const PREVIEW_STALL_CHECK_MS = 5_000;

/** Within this distance of the end of the route the ride counts as arrived. */
const ARRIVAL_ZONE_M = 80;
/** The rider must have covered this much before arrival can end the tour. */
const MIN_RIDE_M = 300;
/** Quiet time at the terminus before the tour ends and stops using GPS. */
const ARRIVAL_WAIT_MS = 45_000;
const PREVIEW_ARRIVAL_WAIT_MS = 4_000;
/** The same, when the rider left a story paused. */
const PAUSED_ARRIVAL_WAIT_MS = 5 * 60_000;
/** A fix this far from the line says nothing about arriving. */
const ARRIVAL_MAX_OFFSET_M = 250;

/** No onStart inside this window ⇒ no usable TTS engine on this device. */
const SPEECH_START_TIMEOUT_MS = 4_000;
/** Approximate spoken words per second at rate 1.0, for watchdog sizing. */
const WORDS_PER_SECOND = 2.5;
/** Slack added on top of the estimated utterance duration. */
const SPEECH_DONE_GRACE_MS = 10_000;

export class TourRuntime {
  private state: TourState = INITIAL_STATE;
  private config: StartTourConfig | undefined;
  private listeners = new Set<StateListener>();
  private timers = new Map<string, ReturnType<typeof setTimeout>>();
  private locationAdapter: LocationAdapter | null = null;
  private narrativeResolver: NarrativeResolver;
  private segmentStyleResolver: SegmentStyleResolver;
  private playbackSpeed: PlaybackSpeed = DEFAULT_PLAYBACK_SPEED;
  private playbackSpeedListeners = new Set<(speed: PlaybackSpeed) => void>();

  // BUG 2: the number of the current utterance. See the note at the top.
  private speechGeneration = 0;
  // The segmentId currently being spoken (needed for onStopped/onDone routing).
  private currentSegmentId: string | null = null;
  // Track focus-loss state so we know when to dispatch FocusRegain.
  private focusLost = false;
  // AppState subscription for FocusRegain + keep-awake policy.
  private appStateSubscription: NativeEventSubscription | null = null;
  private preview: RidePreview | null = null;
  private previewSpeed: PreviewSpeed = DEFAULT_PREVIEW_SPEED;
  private previewStallCheck: ReturnType<typeof setInterval> | null = null;
  /** The voice is on hold, by the rider or by the phone. Triggers keep queueing. */
  private paused = false;
  /** Set while a call or another player holds the audio output. */
  private interruption: { kind: AudioInterruption; atMs: number } | null = null;
  /** A story already told is being repeated. The engine does not know about it. */
  private replaying = false;
  /** The rider wants the current story from the start, wherever the vehicle is. */
  private askedAgain = false;
  private pausedListeners = new Set<(paused: boolean) => void>();
  /** Last observed playback position, for the stalled-audio check. */
  private audioProgress = { positionSec: -1, atMs: 0, retried: false };
  private routeLengthM = 0;
  private lowestAlongRouteM: number | null = null;
  private arrivedAtMs: number | null = null;
  private endReason: EndReason = 'rider';
  private tourKeepAwakeActive = false;
  /** Consecutive accuracy rejects since last accept — drives poorAccuracy banner. */
  private accuracyRejectStreak = 0;
  private poorAccuracy = false;
  private poorAccuracyListeners = new Set<(poor: boolean) => void>();

  // ─── PUBLIC CONTRACT: replay, background status, last fix ─────────
  private lastSpokenText: string | null = null;
  private lastSpokenLanguage = 'en';
  private lastSpokenRate = 1.0;
  /**
   * The source type of the last/current playback. 'audio' = pre-rendered,
   * 'tts' = device speech. Used for replay dispatch and UI exposure.
   */
  private lastSource: 'audio' | 'tts' = 'tts';
  private lastAudioAssetPath: string | null = null;
  /**
   * The actual language used for the current/last playback. May differ from
   * config.language when the audio source selection chain falls back to the
   * default language or another available language.
   */
  private lastPlaybackLanguage = 'en';

  /** Injectable audio port for pre-rendered file playback. */
  private audioPort: AudioPlaybackPort | null = null;
  /** Whether the currently-active playback source is pre-rendered audio. */
  private activeSourceIsAudio = false;
  /**
   * Monotonically increasing generation counter for audio port callbacks.
   * Incremented on every new play/stop/replay so that stale callbacks from
   * a previous play session are suppressed even when the segmentId matches.
   */
  private audioPlayGeneration = 0;

  private backgroundStatus: BackgroundStatus = { mode: 'foreground-only', reason: 'unavailable' };
  private backgroundStatusListeners = new Set<BackgroundStatusListener>();

  private lastFixAtMs: number | null = null;
  private lastFixListeners = new Set<LastFixListener>();

  // ─── Wave 4: Delivery status + diagnostics ─────────────────────────
  private locationDeliveryStatus: LocationDeliveryStatus = 'acquiring';
  private locationDeliveryStatusListeners = new Set<LocationDeliveryStatusListener>();
  private diagnosticsRecorder: FieldDiagnosticsRecorder | null = null;
  private finalDiagnosticsReport: string | null = null;

  // ─── Speech watchdog (missing-TTS-engine detection) ────────────────
  private speechStartTimer: ReturnType<typeof setTimeout> | null = null;
  private speechDoneTimer: ReturnType<typeof setTimeout> | null = null;
  private speechStatus: SpeechStatus = { available: true };
  private speechStatusListeners = new Set<SpeechStatusListener>();

  constructor(opts?: TourRuntimeOptions) {
    this.narrativeResolver = opts?.narrativeResolver ?? (() => null);
    this.segmentStyleResolver = opts?.segmentStyleResolver ?? (() => null);
    this.audioPort = opts?.audioPort ?? null;
  }

  // ─── Public API ─────────────────────────────────────────────────────

  /** Start a tour. Begins watching location and dispatches start. */
  start(config: StartTourConfig, options?: StartTourRuntimeOptions): void {
    // The engine returns to Idle two seconds after a tour ends. Starting the
    // return ride sooner than that must work too.
    if (this.state.phase === 'Ended') {
      this.cancelAllTimers();
      this.state = INITIAL_STATE;
    }
    this.config = config;
    this.endReason = 'rider';

    // BUG 1 FIX: activate the audio session for background + silent-mode playback.
    void configureTourAudioSession().catch(() => undefined);

    this.syncKeepAwake(AppState.currentState === 'active');

    // Reset per-tour state.
    this.lastFixAtMs = null;
    this.notifyLastFix();
    this.focusLost = false;
    this.clearSpeechWatchdogs();
    this.setSpeechStatus({ available: true });
    this.stopPreview();
    this.setPaused(false);
    this.previewSpeed = options?.previewSpeed ?? DEFAULT_PREVIEW_SPEED;
    this.lowestAlongRouteM = null;
    this.arrivedAtMs = null;
    const terminus = config.route[config.route.length - 1];
    this.routeLengthM =
      terminus && config.route.length > 1 ? projectOnRoute(config.route, terminus).alongRouteM : 0;
    this.accuracyRejectStreak = 0;
    this.setPoorAccuracy(false);

    // Wave 4: Initialize diagnostics recorder for this tour.
    this.diagnosticsRecorder = new FieldDiagnosticsRecorder();
    this.finalDiagnosticsReport = null;
    this.locationDeliveryStatus = 'acquiring';
    for (const listener of this.locationDeliveryStatusListeners) listener('acquiring');

    // Probe for a usable TTS voice up front. A device with no TTS engine
    // installed would otherwise fail silently on the first POI. Tours whose
    // narration is fully recorded do not need one.
    const catalog = config.mediaCatalog;
    const fullyRecorded =
      this.audioPort !== null &&
      catalog !== undefined &&
      config.geofences.every((g) => catalog.pois[g.poiId]?.audio[config.language] !== undefined);
    if (!fullyRecorded) void this.probeSpeechAvailability(config.language);
    this.audioPort?.setRate?.(this.playbackSpeed);

    // Subscribe to AppState for FocusRegain + keep-awake (screen on only).
    this.appStateSubscription?.remove();
    this.appStateSubscription = AppState.addEventListener('change', (nextState) => {
      if (nextState === 'active' && this.focusLost) {
        this.focusLost = false;
        this.dispatch({ kind: 'FocusRegain' });
      }
      // Keep-awake only while foregrounded — pocket rides must not pin the CPU.
      this.syncKeepAwake(nextState === 'active');
      if (nextState === 'active') {
        this.locationAdapter?.requestImmediateRecovery();
      }
    });

    const preview = options?.preview === true;
    rideLog('start', {
      route: config.bundle.bundleId,
      language: config.language,
      preview,
      recorded: fullyRecorded,
    });

    this.locationAdapter = new LocationAdapter(config.route, config.geofences, {
      onAccepted: (update) => {
        this.lastFixAtMs = Date.now();
        this.notifyLastFix();
        this.diagnosticsRecorder?.recordAccepted();
        this.setPoorAccuracy(false);
        this.accuracyRejectStreak = 0;
        this.dispatch({ kind: 'LocationAccepted', update });
        this.checkArrival(update);
      },
      onGeofenceDwell: (poiId) => {
        this.diagnosticsRecorder?.recordGeofenceFire();
        rideLog('trigger', { poi: poiId, appState: AppState.currentState ?? 'unknown' });
        this.dispatch({ kind: 'GeofenceDwell', poiId });
      },
      onPermissionDenied: () => {
        // Without location we cannot run a tour; end it cleanly.
        this.endReason = 'no-location';
        this.dispatch({ kind: 'UserCommand', cmd: 'end' });
      },
      onDelivered: (meta) => {
        this.diagnosticsRecorder?.recordDelivery(meta.accuracyM);
        // Location callbacks keep arriving with the screen off, timers do not.
        this.checkAudioStall();
      },
      onRejected: (meta) => {
        this.diagnosticsRecorder?.recordRejected(meta.reason);
        if (meta.reason === 'accuracy') {
          this.accuracyRejectStreak += 1;
          if (this.accuracyRejectStreak >= 3) this.setPoorAccuracy(true);
        }
      },
    });

    // Wire background status reporting from the adapter.
    this.locationAdapter.onBackgroundStatusChange = (status) => {
      this.backgroundStatus = status;
      rideLog('background', { mode: status.mode, reason: status.reason ?? '' });
      if (status.mode === 'foreground-only' && status.reason !== undefined) {
        this.diagnosticsRecorder?.recordChannelTransition('foreground_only_degraded');
      }
      this.notifyBackgroundStatus();
    };

    // Wave 4: Wire delivery status.
    this.locationAdapter.subscribeDeliveryStatus((status) => {
      this.locationDeliveryStatus = status;
      rideLog('gps', { status });
      if (status === 'recovering') this.diagnosticsRecorder?.recordStallDetected();
      this.diagnosticsRecorder?.recordDeliveryStatus(status);
      for (const listener of this.locationDeliveryStatusListeners) listener(status);
    });

    // Wave 4: Wire diagnostics callbacks.
    this.locationAdapter.onRecoveryAttempt = () => {
      this.diagnosticsRecorder?.recordRecoveryAttempt();
    };
    this.locationAdapter.onRecoverySuccess = () => {
      this.diagnosticsRecorder?.recordRecoverySuccess();
    };
    this.locationAdapter.onRecoveryFailure = () => {
      this.diagnosticsRecorder?.recordRecoveryFailure();
    };
    this.locationAdapter.onChannelChange = (channel) => {
      if (channel === 'foreground' || channel === 'replay') {
        this.diagnosticsRecorder?.recordChannelTransition('foreground');
      } else {
        this.diagnosticsRecorder?.recordChannelTransition('background');
      }
    };

    void this.locationAdapter
      .start({ source: preview ? 'replay' : 'live' })
      .then(() => {
        if (preview) this.beginPreview(config);
      })
      .catch(() => {
        this.endReason = 'no-location';
        this.dispatch({ kind: 'UserCommand', cmd: 'end' });
      });

    this.dispatch({ kind: 'UserCommand', cmd: 'start' });
  }

  /** End the current tour. */
  end(): void {
    this.dispatch({ kind: 'UserCommand', cmd: 'end' });
  }

  getEndReason(): EndReason {
    return this.endReason;
  }

  getState(): TourState {
    return this.state;
  }

  getPlaybackSpeed(): PlaybackSpeed {
    return this.playbackSpeed;
  }

  setPlaybackSpeed(speed: PlaybackSpeed): void {
    this.playbackSpeed = speed;
    this.audioPort?.setRate?.(speed);
    for (const listener of this.playbackSpeedListeners) listener(speed);
  }

  /** Replace the narrative resolver (e.g. when starting a pack-backed tour). */
  setNarrativeResolver(resolver: NarrativeResolver): void {
    this.narrativeResolver = resolver;
  }

  /** Replace the segment style resolver (e.g. when starting a pack-backed tour). */
  setSegmentStyleResolver(resolver: SegmentStyleResolver): void {
    this.segmentStyleResolver = resolver;
  }

  subscribePlaybackSpeed(listener: (speed: PlaybackSpeed) => void): () => void {
    this.playbackSpeedListeners.add(listener);
    return () => {
      this.playbackSpeedListeners.delete(listener);
    };
  }

  subscribe(listener: StateListener): () => void {
    this.listeners.add(listener);
    return () => {
      this.listeners.delete(listener);
    };
  }

  subscribeBackgroundStatus(listener: BackgroundStatusListener): () => void {
    this.backgroundStatusListeners.add(listener);
    return () => {
      this.backgroundStatusListeners.delete(listener);
    };
  }

  subscribeLastFix(listener: LastFixListener): () => void {
    this.lastFixListeners.add(listener);
    return () => {
      this.lastFixListeners.delete(listener);
    };
  }

  getPoorAccuracy(): boolean {
    return this.poorAccuracy;
  }

  subscribePoorAccuracy(listener: (poor: boolean) => void): () => void {
    this.poorAccuracyListeners.add(listener);
    return () => {
      this.poorAccuracyListeners.delete(listener);
    };
  }

  isPreview(): boolean {
    return this.preview !== null;
  }

  setPreviewSpeed(speed: PreviewSpeed): void {
    this.previewSpeed = speed;
    this.preview?.setSpeed(speed);
  }

  /** Preview only: drop the current narration and drive up to the next POI. */
  skipToNextPoi(): void {
    if (this.preview === null) return;
    this.skipSegment();
    const session = this.getSession();
    // Skipping may have started a queued segment. That one is the next POI.
    if (session && !session.playing) this.preview.jumpToNextPoi(session);
  }

  /** Stop the current narration. A queued one starts right away. */
  skipSegment(): void {
    const playing = this.getPlayingSegment();
    if (playing) this.finishSegment(playing.segmentId, 'skipped');
  }

  isPaused(): boolean {
    return this.paused;
  }

  subscribePaused(listener: (paused: boolean) => void): () => void {
    this.pausedListeners.add(listener);
    return () => {
      this.pausedListeners.delete(listener);
    };
  }

  /** Pause or resume recorded narration. Device speech cannot resume mid-sentence. */
  togglePause(): void {
    if (!this.activeSourceIsAudio || !this.audioPort || !this.getPlayingSegment()) return;
    this.interruption = null;
    if (this.paused) {
      this.audioProgress = { positionSec: -1, atMs: Date.now(), retried: false };
      this.setPaused(false);
      this.audioPort.resume();
    } else {
      this.audioPort.pause();
      this.setPaused(true);
    }
  }

  getBackgroundStatus(): BackgroundStatus {
    return this.backgroundStatus;
  }

  getLastFixAtMs(): number | null {
    return this.lastFixAtMs;
  }

  // ─── Wave 4: Delivery status & diagnostics public API ───────────────

  getLocationDeliveryStatus(): LocationDeliveryStatus {
    return this.locationDeliveryStatus;
  }

  subscribeLocationDeliveryStatus(listener: LocationDeliveryStatusListener): () => void {
    this.locationDeliveryStatusListeners.add(listener);
    return () => {
      this.locationDeliveryStatusListeners.delete(listener);
    };
  }

  /**
   * Get the field diagnostics report. Available during and after the tour.
   * After tour end, the finalized report remains accessible.
   */
  getFieldDiagnosticsReport(): string | null {
    if (this.finalDiagnosticsReport) return this.finalDiagnosticsReport;
    return this.diagnosticsRecorder?.exportReport() ?? null;
  }

  /**
   * Re-speak the most recently played segment.
   *
   * TOUR-KILLER FIX: the previous implementation always spoke without
   * callbacks. If Replay was tapped while the engine still owned a playing
   * segment, the pre-emptive stop was swallowed as deliberate and the
   * callback-free utterance never dispatched AudioFinished — so
   * `session.playing` stayed set forever and the single-segment invariant
   * suppressed every remaining POI for the rest of the ride.
   *
   * So: if the engine still owns a segment, replay IS that segment and must
   * carry its engine callbacks. Only once the segment has been consumed
   * (playing cleared) is a pure-UI, callback-free replay safe.
   */
  replayLastSegment(): void {
    if (this.lastSpokenText === null && this.lastAudioAssetPath === null) return;

    const playing = this.getPlayingSegment();
    const engineSegmentId = playing ? playing.segmentId : null;

    if (engineSegmentId !== null) {
      this.currentSegmentId = engineSegmentId;
    }

    this.stopAllPlayback();
    this.replaying = engineSegmentId === null;
    this.askedAgain = true;

    this.setPaused(false);
    this.audioProgress = { positionSec: -1, atMs: Date.now(), retried: false };

    if (this.lastSource === 'audio' && this.audioPort && this.lastAudioAssetPath) {
      // Replay pre-rendered audio.
      this.activeSourceIsAudio = true;
      const assetPath = this.lastAudioAssetPath;
      const gen = this.audioPlayGeneration;
      const callbacks: AudioPlaybackCallbacks = {
        ...this.interruptionCallbacks(gen),
        onComplete: () => {
          if (this.audioPlayGeneration !== gen) return;
          this.replaying = false;
          if (engineSegmentId === null) return;
          if (this.currentSegmentId !== engineSegmentId) return;
          this.currentSegmentId = null;
          this.activeSourceIsAudio = false;
          this.dispatch({ kind: 'AudioFinished', segmentId: engineSegmentId });
        },
        onError: () => {
          if (this.audioPlayGeneration !== gen) return;
          // Release the failed player before starting a second source.
          this.audioPort!.stop();
          this.activeSourceIsAudio = false;
          // On replay error, fall back to TTS replay if possible.
          if (this.lastSpokenText) {
            this.lastSource = 'tts';
            this.speakWithWatchdog(
              this.lastSpokenText,
              this.lastSpokenLanguage,
              this.lastSpokenRate,
              engineSegmentId,
            );
          } else {
            this.replaying = false;
            if (engineSegmentId === null || this.currentSegmentId !== engineSegmentId) return;
            this.currentSegmentId = null;
            this.dispatch({ kind: 'AudioFinished', segmentId: engineSegmentId });
          }
        },
      };
      this.audioPort.play(assetPath, callbacks);
    } else if (this.lastSpokenText !== null) {
      // Replay via TTS.
      this.activeSourceIsAudio = false;
      this.speakWithWatchdog(
        this.lastSpokenText,
        this.lastSpokenLanguage,
        this.lastSpokenRate,
        engineSegmentId,
      );
    }
  }

  dispatch(event: EngineEvent): void {
    const result = reduce(this.state, event, Date.now(), this.config);
    this.state = result.state;
    this.notifyListeners();
    this.executeCommands(result.commands);
    this.preview?.setHeld(this.getSession()?.queued !== undefined);
  }

  destroy(): void {
    this.appStateSubscription?.remove();
    this.appStateSubscription = null;
    this.clearSpeechWatchdogs();
    this.stopPreview();
    this.locationAdapter?.stop();
    this.locationAdapter = null;
    // Stop all playback and release audio port.
    this.stopAllPlayback();
    if (this.audioPort) {
      this.audioPort.release();
    }
    this.syncKeepAwake(false);
    void releaseTourAudioSession().catch(() => undefined);
    this.cancelAllTimers();
    this.listeners.clear();
    this.backgroundStatusListeners.clear();
    this.lastFixListeners.clear();
    this.pausedListeners.clear();
  }

  // ─── Command execution ──────────────────────────────────────────────

  private executeCommands(commands: readonly EngineCommand[]): void {
    for (const cmd of commands) this.executeCommand(cmd);
  }

  private executeCommand(cmd: EngineCommand): void {
    switch (cmd.kind) {
      case 'PlaySegment':
        this.handlePlaySegment(cmd);
        break;
      case 'StopAudio':
        this.stopAllPlayback();
        break;
      case 'PauseAudio':
        if (this.activeSourceIsAudio && this.audioPort) this.audioPort.pause();
        else this.stopSpeech();
        break;
      case 'ResumeAudio':
        // BUG 2 FIX: Re-speak the currently-playing segment from the start.
        // The engine cannot offer mid-utterance offset for TTS.
        // For pre-rendered audio: resume from paused offset.
        this.handleResumeAudio();
        break;
      case 'RequestLocationMode':
        this.locationAdapter?.setEngineMode(cmd.mode);
        break;
      case 'ScheduleTimer':
        this.scheduleTimer(cmd.id, cmd.afterMs);
        break;
      case 'CancelTimer':
        this.cancelTimer(cmd.id);
        break;
      case 'ReleaseAll':
        this.handleReleaseAll();
        break;
      case 'ShowDeviationPrompt':
      case 'HideDeviationPrompt':
      case 'RequestDecryptedSegment':
        break;
    }
  }

  private handlePlaySegment(cmd: Extract<EngineCommand, { kind: 'PlaySegment' }>): void {
    const { segmentId, source, language, assetPath } = cmd;
    rideLog('play', { segment: segmentId, source });
    this.askedAgain = false;
    this.setPaused(false);
    this.audioProgress = { positionSec: -1, atMs: Date.now(), retried: false };

    // Stop any in-flight source to preserve the single-segment invariant.
    this.stopAllPlayback();

    this.currentSegmentId = segmentId;

    if (source === 'audio' && this.audioPort) {
      // ─── Pre-rendered audio path ────────────────────────────────────
      this.activeSourceIsAudio = true;
      this.lastSource = 'audio';
      this.lastAudioAssetPath = assetPath;
      this.lastPlaybackLanguage = language;
      // Preserve TTS replay data in case audio fails and we fallback.
      const text = this.narrativeResolver(segmentId);
      if (text) {
        this.lastSpokenText = text;
        this.lastSpokenLanguage = language;
        const multiplier = this.segmentStyleResolver(segmentId)?.rateMultiplier ?? 1;
        this.lastSpokenRate = (this.playbackSpeed as number) * multiplier;
      }

      const gen = this.audioPlayGeneration;
      const callbacks: AudioPlaybackCallbacks = {
        ...this.interruptionCallbacks(gen),
        onComplete: () => {
          if (this.audioPlayGeneration !== gen) return;
          if (this.currentSegmentId !== segmentId) return;
          this.currentSegmentId = null;
          this.activeSourceIsAudio = false;
          rideLog('done', { segment: segmentId });
          this.dispatch({ kind: 'AudioFinished', segmentId });
        },
        onError: (msg: string) => {
          if (this.audioPlayGeneration !== gen) return;
          if (this.currentSegmentId !== segmentId) return;
          rideLog('audio-error', { segment: segmentId, message: msg });
          // Stop the port to release native resources/listeners before fallback.
          this.audioPort!.stop();
          this.activeSourceIsAudio = false;
          // Fallback: try TTS for the same segment if narrative is available.
          const fallbackText = this.narrativeResolver(segmentId);
          if (fallbackText) {
            this.lastSource = 'tts';
            this.lastPlaybackLanguage = language;
            const multiplier = this.segmentStyleResolver(segmentId)?.rateMultiplier ?? 1;
            const rate = (this.playbackSpeed as number) * multiplier;
            this.lastSpokenText = fallbackText;
            this.lastSpokenLanguage = language;
            this.lastSpokenRate = rate;
            this.speakWithWatchdog(fallbackText, language, rate, segmentId);
          } else {
            // No TTS fallback available — advance the engine safely.
            this.currentSegmentId = null;
            this.setSpeechStatus({ available: false, reason: 'failed' });
            this.dispatch({ kind: 'AudioFinished', segmentId });
          }
        },
      };

      this.audioPort.play(assetPath, callbacks);
    } else if (source === 'audio' && !this.audioPort) {
      // ─── Audio source requested but no port available ───────────────
      // Fallback to matching narrative via TTS if available. Do NOT use
      // generic text — only speak verified narrative content for packs.
      this.activeSourceIsAudio = false;
      const text = this.narrativeResolver(segmentId);
      if (text) {
        this.lastSource = 'tts';
        this.lastAudioAssetPath = null;
        this.lastPlaybackLanguage = language;
        const multiplier = this.segmentStyleResolver(segmentId)?.rateMultiplier ?? 1;
        const baseRate: number = this.playbackSpeed;
        const rate = baseRate * multiplier;
        this.lastSpokenText = text;
        this.lastSpokenLanguage = language;
        this.lastSpokenRate = rate;
        this.speakWithWatchdog(text, language, rate, segmentId);
      } else {
        // No narrative available either — safely advance.
        this.currentSegmentId = null;
        this.setSpeechStatus({ available: false, reason: 'failed' });
        this.dispatch({ kind: 'AudioFinished', segmentId });
      }
    } else {
      // ─── TTS path (legacy/demo embedded tours) ──────────────────────
      this.activeSourceIsAudio = false;
      this.lastSource = 'tts';
      this.lastAudioAssetPath = null;
      this.lastPlaybackLanguage = language;

      const text =
        this.narrativeResolver(segmentId) ?? 'Approaching a point of interest along your route.';
      const multiplier = this.segmentStyleResolver(segmentId)?.rateMultiplier ?? 1;
      const baseRate: number = this.playbackSpeed;
      const rate = baseRate * multiplier;

      // Track for replay (public contract).
      this.lastSpokenText = text;
      this.lastSpokenLanguage = language;
      this.lastSpokenRate = rate;

      this.speakWithWatchdog(text, language, rate, segmentId);
    }
  }

  /**
   * Stop all active playback sources (both audio port and TTS).
   * Used to enforce single-segment invariant and for clean teardown.
   */
  private stopAllPlayback(): void {
    // Increment generation to invalidate any pending audio callbacks.
    this.audioPlayGeneration++;
    this.interruption = null;
    this.replaying = false;
    // Stop pre-rendered audio player if active.
    if (this.activeSourceIsAudio && this.audioPort) {
      this.audioPort.stop();
      this.activeSourceIsAudio = false;
    }
    this.stopSpeech();
  }

  /** Stop device speech. Late callbacks of the stopped utterance are ignored. */
  private stopSpeech(): void {
    this.speechGeneration++;
    this.clearSpeechWatchdogs();
    void Speech.stop().catch(() => undefined);
  }

  /**
   * What to do when the phone takes the audio output away from a recording.
   *
   * After a call the player goes on by itself. When another app keeps the
   * output, checkAudioStall drops the story after a while so that the ride goes
   * on. Unplugged headphones hold everything until they are back or the rider
   * presses resume, so nothing plays aloud on the bus. A pause pressed on the
   * headphones holds everything too, like the one in the app.
   */
  private interruptionCallbacks(gen: number): AudioPlaybackCallbacks {
    return {
      onInterrupted: (kind) => {
        if (this.audioPlayGeneration !== gen) return;
        rideLog('interrupted', { by: kind });
        if (this.replaying) {
          this.stopAllPlayback();
          return;
        }
        this.interruption =
          kind === 'headphones' || kind === 'button' ? null : { kind, atMs: Date.now() };
        this.setPaused(true);
      },
      onResumed: () => {
        if (this.audioPlayGeneration !== gen) return;
        rideLog('resumed');
        this.interruption = null;
        this.audioProgress = { positionSec: -1, atMs: Date.now(), retried: false };
        this.setPaused(false);
      },
    };
  }

  /**
   * Estimate how long an utterance should take, for watchdog sizing only.
   * Deliberately crude — it just needs an order-of-magnitude ceiling.
   */
  private estimateSpeechMs(text: string, rate: number): number {
    const words = text
      .trim()
      .split(/\s+/u)
      .filter((w) => w.length > 0).length;
    const safeRate = rate > 0 ? rate : 1;
    return Math.ceil((words / (WORDS_PER_SECOND * safeRate)) * 1000);
  }

  private clearSpeechWatchdogs(): void {
    if (this.speechStartTimer !== null) {
      clearTimeout(this.speechStartTimer);
      this.speechStartTimer = null;
    }
    if (this.speechDoneTimer !== null) {
      clearTimeout(this.speechDoneTimer);
      this.speechDoneTimer = null;
    }
  }

  /**
   * Speak `text`, watchdogged so the engine can never be stranded.
   *
   * `engineSegmentId` is the segment the ENGINE believes is playing. When it
   * is non-null, completion (or watchdog expiry) dispatches AudioFinished so
   * `session.playing` clears and the next POI can fire. When it is null the
   * utterance is a pure-UI replay of an already-consumed segment and must
   * not touch engine state at all.
   *
   * Watchdogs:
   *   - no onStart within SPEECH_START_TIMEOUT_MS ⇒ no TTS engine installed.
   *   - onStart but no terminal callback within ~2x the estimated duration
   *     ⇒ the engine died mid-utterance.
   * Both cases mark the POI consumed rather than leaving it to re-fire in a
   * loop while the rider is still inside the geofence, and surface a
   * SpeechStatus so the UI can tell the rider narration is broken.
   */
  private speakWithWatchdog(
    text: string,
    language: string,
    rate: number,
    engineSegmentId: string | null,
  ): void {
    this.clearSpeechWatchdogs();
    const gen = ++this.speechGeneration;

    const settle = (reason: 'done' | 'error' | 'no-engine' | 'failed'): void => {
      if (this.speechGeneration !== gen) return;
      this.speechGeneration++;
      this.clearSpeechWatchdogs();
      this.replaying = false;
      if (reason === 'no-engine' || reason === 'failed') {
        this.setSpeechStatus({ available: false, reason });
      }
      if (engineSegmentId === null) return;
      if (this.currentSegmentId !== engineSegmentId) return;
      this.currentSegmentId = null;
      this.dispatch({ kind: 'AudioFinished', segmentId: engineSegmentId });
    };

    this.speechStartTimer = setTimeout(() => {
      this.speechStartTimer = null;
      settle('no-engine');
    }, SPEECH_START_TIMEOUT_MS);

    Speech.speak(text, {
      language,
      rate,
      onStart: () => {
        if (this.speechGeneration !== gen) return;
        if (this.speechStartTimer !== null) {
          clearTimeout(this.speechStartTimer);
          this.speechStartTimer = null;
        }
        this.setSpeechStatus({ available: true });
        this.speechDoneTimer = setTimeout(
          () => {
            this.speechDoneTimer = null;
            settle('failed');
          },
          this.estimateSpeechMs(text, rate) * 2 + SPEECH_DONE_GRACE_MS,
        );
      },
      onDone: () => settle('done'),
      onStopped: () => {
        if (this.speechGeneration !== gen) return; // we stopped it ourselves
        this.clearSpeechWatchdogs();
        this.replaying = false;
        // OS-level interruption (phone call, Siri, another app taking audio).
        // Dispatch FocusLoss — the reducer pauses and leaves the POI
        // UNCONSUMED so it can be resumed or replayed.
        this.focusLost = true;
        this.dispatch({ kind: 'FocusLoss' });
      },
      onError: () => settle('error'),
    });
  }

  private setSpeechStatus(next: SpeechStatus): void {
    if (
      this.speechStatus.available === next.available &&
      this.speechStatus.reason === next.reason
    ) {
      return;
    }
    this.speechStatus = next;
    for (const listener of this.speechStatusListeners) listener(next);
  }

  getSpeechStatus(): SpeechStatus {
    return this.speechStatus;
  }

  /**
   * Whether the current or last segment used pre-rendered audio or TTS.
   * Returns 'audio' when playing a verified pack file, 'tts' when using
   * device speech synthesis.
   */
  getActiveSource(): 'audio' | 'tts' {
    return this.lastSource;
  }

  subscribeSpeechStatus(listener: SpeechStatusListener): () => void {
    this.speechStatusListeners.add(listener);
    return () => {
      this.speechStatusListeners.delete(listener);
    };
  }

  /**
   * Probe for a usable TTS voice before the first POI fires, so the rider
   * learns narration is unavailable at the route screen rather than by
   * hearing nothing for twenty minutes.
   */
  private async probeSpeechAvailability(language: string): Promise<void> {
    try {
      const voices = await Speech.getAvailableVoicesAsync();
      if (voices.length === 0) {
        this.setSpeechStatus({ available: false, reason: 'no-engine' });
        return;
      }
      const base = language.toLowerCase().split(/[-_]/u)[0] ?? language.toLowerCase();
      const match = voices.some((v) => v.language.toLowerCase().startsWith(base));
      this.setSpeechStatus(
        match ? { available: true } : { available: false, reason: 'no-voice-for-language' },
      );
    } catch {
      // A throwing voice query is itself evidence of a broken engine, but we
      // do not block the tour on it — the per-utterance watchdog still covers us.
      this.setSpeechStatus({ available: false, reason: 'no-engine' });
    }
  }

  private handleResumeAudio(): void {
    // For pre-rendered audio: resume from paused offset (no restart needed).
    if (this.activeSourceIsAudio && this.audioPort) {
      this.audioPort.resume();
      return;
    }
    // For TTS: Re-speak the currently-playing segment from the start.
    // expo-speech has no seek/resume, so restarting the segment is the
    // only option.
    const playing = this.getPlayingSegment();
    if (!playing) return;

    const segmentId = playing.segmentId;
    const text =
      this.narrativeResolver(segmentId) ?? 'Approaching a point of interest along your route.';
    // Use the actual language selected by source resolution/fallback, not
    // blindly config.language, so resumed TTS matches the original segment.
    const language = this.lastPlaybackLanguage;
    const multiplier = this.segmentStyleResolver(segmentId)?.rateMultiplier ?? 1;
    const rate = (this.playbackSpeed as number) * multiplier;

    this.currentSegmentId = segmentId;
    this.speakWithWatchdog(text, language, rate, segmentId);
  }

  private getSession(): TourSession | null {
    return this.state.phase === 'Idle' || this.state.phase === 'Ended' ? null : this.state.session;
  }

  private getPlayingSegment(): { segmentId: string; poiId: string } | null {
    return this.getSession()?.playing ?? null;
  }

  private finishSegment(segmentId: string, reason: 'skipped' | 'stalled'): void {
    rideLog(reason, { segment: segmentId });
    this.setPaused(false);
    this.stopAllPlayback();
    this.currentSegmentId = null;
    this.dispatch({ kind: 'AudioFinished', segmentId });
  }

  /** A story the call has not let begin, whose place is out of sight by now. */
  private leftBehind(): boolean {
    if (this.askedAgain) return false;
    const session = this.getSession();
    const poiId = session?.playing?.poiId;
    const hereM = session?.lastAccepted?.alongRouteM;
    const place = this.config?.geofences.find((g) => g.poiId === poiId)?.geometry;
    if (!this.config || hereM === undefined || place?.kind !== 'circle') return false;
    if ((this.audioPort?.getStatus().positionSec ?? 0) > 0) return false;
    const placeM = projectOnRoute(this.config.route, place.center).alongRouteM;
    return hereM - placeM > MAX_QUEUED_TRIGGER_DISTANCE_M;
  }

  private checkAudioStall(): void {
    const playing = this.getPlayingSegment();
    if ((!playing && !this.replaying) || !this.activeSourceIsAudio || !this.audioPort) return;
    const giveUp = (): void => {
      if (playing) this.finishSegment(playing.segmentId, 'stalled');
      else this.stopAllPlayback();
    };
    const now = Date.now();
    if (this.interruption) {
      const call = this.interruption.kind === 'call';
      const limitMs = call ? CALL_LIMIT_MS : AUDIO_STALL_MS;
      if (now - this.interruption.atMs >= limitMs || (call && this.leftBehind())) giveUp();
      return;
    }
    if (this.paused) return;
    const { positionSec } = this.audioPort.getStatus();
    const { audioProgress } = this;
    const stillMs = now - audioProgress.atMs;
    if (positionSec !== audioProgress.positionSec) {
      this.audioProgress = { ...audioProgress, positionSec, atMs: now };
    } else if (stillMs >= AUDIO_STALL_MS) {
      giveUp();
    } else if (positionSec === 0 && stillMs >= AUDIO_RETRY_MS && !audioProgress.retried) {
      this.audioProgress = { ...audioProgress, retried: true };
      rideLog('audio-retry');
      this.audioPort.resume();
    }
  }

  /** End the tour once the vehicle has reached the terminus and the voice is done. */
  private checkArrival({ smoothed, alongRouteM }: AcceptedUpdate): void {
    const session = this.getSession();
    if (!session || !this.config) return;
    const nearRoute = projectOnRoute(this.config.route, smoothed).offsetM <= ARRIVAL_MAX_OFFSET_M;
    // The lowest point, not the first: a tour can be started on the way to the
    // first stop, anywhere along the line.
    if (nearRoute) {
      this.lowestAlongRouteM = Math.min(this.lowestAlongRouteM ?? alongRouteM, alongRouteM);
    }
    const arrived =
      nearRoute &&
      this.lowestAlongRouteM !== null &&
      alongRouteM - this.lowestAlongRouteM >= MIN_RIDE_M &&
      alongRouteM >= this.routeLengthM - ARRIVAL_ZONE_M;
    const talking = session.playing !== undefined || session.queued !== undefined || this.replaying;
    if (!arrived || (talking && !this.paused)) {
      this.arrivedAtMs = null;
      return;
    }
    const now = Date.now();
    this.arrivedAtMs ??= now;
    let waitMs = this.preview ? PREVIEW_ARRIVAL_WAIT_MS : ARRIVAL_WAIT_MS;
    if (talking) waitMs = PAUSED_ARRIVAL_WAIT_MS;
    if (now - this.arrivedAtMs >= waitMs) {
      rideLog('arrived');
      this.endReason = 'arrived';
      this.end();
    }
  }

  private setPaused(paused: boolean): void {
    if (this.paused === paused) return;
    this.paused = paused;
    for (const listener of this.pausedListeners) listener(paused);
  }

  private handleReleaseAll(): void {
    rideLog('end');
    this.setPaused(false);
    this.appStateSubscription?.remove();
    this.appStateSubscription = null;
    this.stopPreview();
    this.locationAdapter?.stop();
    this.locationAdapter = null;
    // Stop all playback sources.
    this.stopAllPlayback();
    this.syncKeepAwake(false);
    void releaseTourAudioSession().catch(() => undefined);
    // Wave 4: Finalize diagnostics — report remains available after Ended.
    if (this.diagnosticsRecorder) {
      this.diagnosticsRecorder.finalize();
      this.finalDiagnosticsReport = this.diagnosticsRecorder.exportReport();
    }
    // Reset per-tour state.
    this.lastFixAtMs = null;
    this.notifyLastFix();
    this.backgroundStatus = { mode: 'foreground-only', reason: 'unavailable' };
    this.notifyBackgroundStatus();
  }

  private syncKeepAwake(wantActive: boolean): void {
    if (wantActive) {
      if (this.tourKeepAwakeActive) return;
      this.tourKeepAwakeActive = true;
      void activateKeepAwakeAsync('tramio-tour').catch(() => {
        this.tourKeepAwakeActive = false;
      });
      return;
    }
    if (!this.tourKeepAwakeActive) {
      deactivateKeepAwake('tramio-tour').catch(() => undefined);
      return;
    }
    this.tourKeepAwakeActive = false;
    deactivateKeepAwake('tramio-tour').catch(() => undefined);
  }

  private stopPreview(): void {
    this.preview?.stop();
    this.preview = null;
    if (this.previewStallCheck !== null) clearInterval(this.previewStallCheck);
    this.previewStallCheck = null;
  }

  private beginPreview(config: StartTourConfig): void {
    const adapter = this.locationAdapter;
    if (!adapter || adapter.getLocationSource() !== 'replay') return;
    this.preview = startRidePreview({
      config,
      speed: this.previewSpeed,
      onFix: (fix) => adapter.feedReplayFix(fix as never),
    });
    // The vehicle waits while a story is queued, and then no fixes arrive.
    this.previewStallCheck = setInterval(() => this.checkAudioStall(), PREVIEW_STALL_CHECK_MS);
  }

  private setPoorAccuracy(poor: boolean): void {
    if (this.poorAccuracy === poor) return;
    this.poorAccuracy = poor;
    for (const listener of this.poorAccuracyListeners) listener(poor);
  }

  // ─── Timer management ───────────────────────────────────────────────

  private scheduleTimer(id: string, afterMs: number): void {
    this.cancelTimer(id);
    const handle = setTimeout(() => {
      this.timers.delete(id);
      this.dispatch({ kind: 'Timer', id, firedAt: Date.now() });
    }, afterMs);
    this.timers.set(id, handle);
  }

  private cancelTimer(id: string): void {
    const handle = this.timers.get(id);
    if (handle !== undefined) {
      clearTimeout(handle);
      this.timers.delete(id);
    }
  }

  private cancelAllTimers(): void {
    for (const handle of this.timers.values()) clearTimeout(handle);
    this.timers.clear();
  }

  // ─── Listener notification ──────────────────────────────────────────

  private notifyListeners(): void {
    for (const listener of this.listeners) listener(this.state);
  }

  private notifyBackgroundStatus(): void {
    for (const listener of this.backgroundStatusListeners) listener(this.backgroundStatus);
  }

  private notifyLastFix(): void {
    for (const listener of this.lastFixListeners) listener(this.lastFixAtMs);
  }
}
