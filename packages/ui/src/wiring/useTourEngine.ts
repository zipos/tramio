// useTourEngine — React hook wrapping TourRuntime.

import { useCallback, useEffect, useRef, useState } from 'react';
import { Share } from 'react-native';
import type { StartTourConfig, TourState } from '../../../engine/src';
import { INITIAL_STATE } from '../../../engine/src';
import { resolveEmbeddedAudio } from '../routes/embeddedRoutes';
import { EMBEDDED_AUDIO } from '../routes/generated/audio';
import { ExpoAudioPlaybackAdapter } from './ExpoAudioPlaybackAdapter';
import type { PreviewSpeed } from './ridePreview';
import {
  TourRuntime,
  type BackgroundStatus,
  type EndReason,
  type LocationDeliveryStatus,
  type SpeechStatus,
} from './TourRuntime';

/** Memorial places are read a little slower when the phone itself is speaking. */
const MEMORIAL_SPEECH_RATE = 0.9;

function poiOf(segmentId: string): string {
  const colon = segmentId.lastIndexOf(':');
  return colon === -1 ? segmentId : segmentId.slice(0, colon);
}

function playingSegmentId(state: TourState): string | null {
  return state.phase === 'Idle' || state.phase === 'Ended'
    ? null
    : (state.session.playing?.segmentId ?? null);
}

export interface StartTourOptions {
  /** Text on screen, keyed by segment id (`{poiId}:{lang}`). */
  captions: Readonly<Record<string, string>>;
  /** Text for the phone's own voice, used when a recording is missing or fails. */
  speech: Readonly<Record<string, string>>;
  tones: Readonly<Record<string, 'standard' | 'memorial'>>;
  /** Simulated ride along the route instead of live GPS. */
  preview?: boolean;
}

export interface UseTourEngineResult {
  state: TourState;
  caption: string | null;
  startTour: (config: StartTourConfig, options: StartTourOptions) => void;
  endTour: () => void;
  endReason: () => EndReason;
  replayLastSegment: () => void;
  skipSegment: () => void;
  togglePause: () => void;
  paused: boolean;
  /** Recorded narration can pause. The phone's own voice cannot resume mid-sentence. */
  canPause: boolean;
  setPreviewSpeed: (speed: PreviewSpeed) => void;
  skipToNextPoi: () => void;
  backgroundStatus: BackgroundStatus;
  /** Wall-clock ms of the last accepted fix, null between tours. */
  lastFixAtMs: number | null;
  /** False when narration needs the phone's own voice and there is none. */
  speechStatus: SpeechStatus;
  /** Separates "GPS is silent" from "GPS reports, but too vaguely" (poorAccuracy). */
  locationDeliveryStatus: LocationDeliveryStatus;
  poorAccuracy: boolean;
  /** Opens the share sheet with a ride report. It holds no coordinates. */
  shareFieldDiagnostics: () => Promise<void>;
}

export function useTourEngine(): UseTourEngineResult {
  const runtimeRef = useRef<TourRuntime | null>(null);
  const captionsRef = useRef<Readonly<Record<string, string>>>({});
  const [state, setState] = useState<TourState>(INITIAL_STATE);
  const [backgroundStatus, setBackgroundStatus] = useState<BackgroundStatus>({
    mode: 'foreground-only',
    reason: 'unavailable',
  });
  const [lastFixAtMs, setLastFixAtMs] = useState<number | null>(null);
  const [speechStatus, setSpeechStatus] = useState<SpeechStatus>({ available: true });
  const [locationDeliveryStatus, setLocationDeliveryStatus] =
    useState<LocationDeliveryStatus>('acquiring');
  const [poorAccuracy, setPoorAccuracy] = useState(false);
  const [paused, setPaused] = useState(false);

  if (runtimeRef.current === null) {
    runtimeRef.current = new TourRuntime({
      audioPort: new ExpoAudioPlaybackAdapter(null, (path) =>
        resolveEmbeddedAudio(path, EMBEDDED_AUDIO),
      ),
    });
  }
  const runtime = runtimeRef.current;

  useEffect(() => {
    const unsubscribe = [
      runtime.subscribe(setState),
      runtime.subscribeBackgroundStatus(setBackgroundStatus),
      runtime.subscribeLastFix(setLastFixAtMs),
      runtime.subscribeSpeechStatus(setSpeechStatus),
      runtime.subscribeLocationDeliveryStatus(setLocationDeliveryStatus),
      runtime.subscribePoorAccuracy(setPoorAccuracy),
      runtime.subscribePaused(setPaused),
    ];
    return () => {
      for (const stop of unsubscribe) stop();
      runtime.destroy();
    };
  }, [runtime]);

  const startTour = useCallback(
    (config: StartTourConfig, { captions, speech, tones, preview }: StartTourOptions) => {
      captionsRef.current = captions;
      runtime.setNarrativeResolver((id) => speech[id] ?? null);
      runtime.setSegmentStyleResolver((id) =>
        tones[poiOf(id)] === 'memorial' ? { rateMultiplier: MEMORIAL_SPEECH_RATE } : null,
      );
      runtime.start(config, { preview: preview === true });
    },
    [runtime],
  );

  const shareFieldDiagnostics = useCallback(async () => {
    const report = runtime.getFieldDiagnosticsReport();
    if (!report) return;
    try {
      await Share.share({ message: report });
    } catch {
      // Dismissed, or no share target. Nothing to do.
    }
  }, [runtime]);

  const segmentId = playingSegmentId(state);

  return {
    state,
    caption: segmentId === null ? null : (captionsRef.current[segmentId] ?? null),
    startTour,
    endTour: useCallback(() => runtime.end(), [runtime]),
    endReason: useCallback(() => runtime.getEndReason(), [runtime]),
    replayLastSegment: useCallback(() => runtime.replayLastSegment(), [runtime]),
    skipSegment: useCallback(() => runtime.skipSegment(), [runtime]),
    togglePause: useCallback(() => runtime.togglePause(), [runtime]),
    paused,
    canPause: runtime.getActiveSource() === 'audio',
    setPreviewSpeed: useCallback((speed) => runtime.setPreviewSpeed(speed), [runtime]),
    skipToNextPoi: useCallback(() => runtime.skipToNextPoi(), [runtime]),
    backgroundStatus,
    lastFixAtMs,
    speechStatus,
    locationDeliveryStatus,
    poorAccuracy,
    shareFieldDiagnostics,
  };
}
