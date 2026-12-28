// TourRuntime.ride.test.ts — a whole simulated ride through the real pipeline,
// engine and runtime. Only the phone's hardware is faked.

jest.mock('react-native', () => ({
  AppState: { currentState: 'active', addEventListener: () => ({ remove: () => {} }) },
  Platform: { OS: 'android', Version: 35 },
  PermissionsAndroid: { PERMISSIONS: {}, RESULTS: {} },
}));
jest.mock('expo-speech', () => ({
  speak: () => {},
  stop: () => Promise.resolve(),
  getAvailableVoicesAsync: () => Promise.resolve([]),
}));
jest.mock('expo-keep-awake', () => ({
  activateKeepAwakeAsync: () => Promise.resolve(),
  deactivateKeepAwake: () => Promise.resolve(),
}));
jest.mock('./audioSession', () => ({
  configureTourAudioSession: () => Promise.resolve(),
  releaseTourAudioSession: () => Promise.resolve(),
}));
jest.mock('expo-location', () => ({
  hasStartedLocationUpdatesAsync: () => Promise.resolve(false),
  Accuracy: { Balanced: 3, High: 4, Highest: 5, BestForNavigation: 6 },
  ActivityType: { Other: 1, AutomotiveNavigation: 2, OtherNavigation: 5 },
  PermissionStatus: { GRANTED: 'granted' },
}));
jest.mock('expo-task-manager', () => ({ isTaskDefined: () => true, defineTask: () => {} }));

import type { StartTourConfig, TourState } from '../../../engine/src';
import type { AudioPlaybackCallbacks, AudioPlaybackPort } from './AudioPlaybackPort';
import { AUDIO_STALL_MS, TourRuntime } from './TourRuntime';

const SEGMENT_SEC = 40;

/** Plays "recordings" of a fixed length against the fake clock. */
class FakeAudio implements AudioPlaybackPort {
  readonly played: string[] = [];
  callbacks: AudioPlaybackCallbacks | null = null;
  positionSec = 0;
  frozen = false;
  private ticker: ReturnType<typeof setInterval> | null = null;

  play(path: string, callbacks: AudioPlaybackCallbacks): void {
    this.stop();
    this.played.push(path);
    this.callbacks = callbacks;
    this.positionSec = 0;
    this.run();
  }
  private run(): void {
    this.ticker = setInterval(() => {
      if (this.frozen) return;
      this.positionSec += 1;
      if (this.positionSec >= SEGMENT_SEC) {
        const done = this.callbacks;
        this.stop();
        done?.onComplete?.();
      }
    }, 1000);
  }
  pause(): void {
    if (this.ticker) clearInterval(this.ticker);
    this.ticker = null;
  }
  resume(): void {
    this.pause();
    this.run();
  }
  stop(): void {
    this.pause();
    this.callbacks = null;
  }
  getStatus() {
    return {
      playing: this.ticker !== null,
      positionSec: this.positionSec,
      durationSec: SEGMENT_SEC,
    };
  }
  release(): void {
    this.stop();
  }
}

/** 3.3 km due east, with places 150 m to 1.4 km apart. */
const at = (m: number): [number, number] => [52.23, 20.9 + m / 68_190];
const PLACES = [100, 250, 1200, 2600];
const CONFIG: StartTourConfig = {
  bundle: { bundleId: 'test-line', bundleVersion: '1.0.0' },
  route: [at(0), at(1500), at(3300)],
  geofences: PLACES.map((m, authorIndex) => ({
    poiId: `p${m}`,
    geometry: { kind: 'circle' as const, center: at(m), radiusMeters: 80 },
    dwellSec: 2,
    priority: 50,
    authorIndex,
  })),
  language: 'pl',
  mediaCatalog: {
    defaultLanguage: 'pl',
    pois: Object.fromEntries(
      PLACES.map((m) => [
        `p${m}`,
        { narratives: { pl: `p${m}:pl` }, audio: { pl: `embedded:test-line/p${m}/pl` } },
      ]),
    ),
  },
};
const ALL = PLACES.map((m) => `embedded:test-line/p${m}/pl`);

const playing = (state: TourState): string | null =>
  state.phase === 'Idle' || state.phase === 'Ended' ? null : (state.session.playing?.poiId ?? null);

describe('TourRuntime — a simulated ride', () => {
  let audio: FakeAudio;
  let runtime: TourRuntime;

  const advance = async (seconds: number): Promise<void> => {
    for (let i = 0; i < seconds; i++) await jest.advanceTimersByTimeAsync(1000);
  };
  const advanceUntil = async (done: () => boolean, limitSec: number): Promise<void> => {
    for (let i = 0; i < limitSec && !done(); i++) await advance(1);
    expect(done()).toBe(true);
  };

  beforeEach(() => {
    jest.useFakeTimers();
    audio = new FakeAudio();
    runtime = new TourRuntime({ audioPort: audio });
  });

  afterEach(() => {
    runtime.destroy();
    jest.useRealTimers();
  });

  it.each([1, 2, 4, 8] as const)(
    'tells every story in order at %ix and ends at the terminus',
    async (previewSpeed) => {
      runtime.start(CONFIG, { preview: true, previewSpeed });
      await advanceUntil(() => runtime.getState().phase === 'Ended', 900);
      expect(audio.played).toEqual(ALL);
      expect(runtime.getEndReason()).toBe('arrived');
      expect(runtime.isPreview()).toBe(false);
    },
  );

  it('goes straight to the next place on request', async () => {
    runtime.start(CONFIG, { preview: true, previewSpeed: 1 });
    await advanceUntil(() => audio.played.length === 1, 60);
    for (let n = 2; n <= PLACES.length; n++) {
      runtime.skipToNextPoi();
      await advanceUntil(() => audio.played.length === n, 20);
    }
    expect(audio.played).toEqual(ALL);
  });

  it('keeps the story paused until the rider resumes it', async () => {
    runtime.start(CONFIG, { preview: true, previewSpeed: 1 });
    await advanceUntil(() => audio.played.length === 1, 60);
    runtime.togglePause();
    expect(runtime.isPaused()).toBe(true);
    // Longer than the stall limit: a pause the rider asked for is not a stall.
    await advance(AUDIO_STALL_MS / 1000 + 20);
    expect(playing(runtime.getState())).toBe('p100');
    runtime.togglePause();
    expect(runtime.isPaused()).toBe(false);
    await advanceUntil(() => audio.played.length === 2, SEGMENT_SEC + 5);
  });

  it('gives up on a recording that stopped advancing and carries on', async () => {
    runtime.start(CONFIG, { preview: true, previewSpeed: 1 });
    await advanceUntil(() => audio.played.length === 1, 60);
    audio.frozen = true; // a phone call took the audio output for good
    await advance(AUDIO_STALL_MS / 1000 + 5);
    audio.frozen = false;
    await advanceUntil(() => audio.played.length === PLACES.length, 600);
    expect(audio.played).toEqual(ALL);
  });

  it('can start the return ride right after the first one ends', async () => {
    runtime.start(CONFIG, { preview: true, previewSpeed: 8 });
    await advance(5);
    runtime.end();
    expect(runtime.getState().phase).toBe('Ended');
    runtime.start(CONFIG, { preview: true, previewSpeed: 8 });
    expect(runtime.getState().phase).toBe('Active');
    await advance(5);
    expect(runtime.getState().phase).not.toBe('Idle');
    expect(runtime.getState().phase).not.toBe('Ended');
  });
});
