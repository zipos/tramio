// TourRuntime.ride.test.ts — a whole simulated ride through the real pipeline,
// engine and runtime. Only the phone's hardware is faked.

jest.mock('react-native', () => ({
  AppState: { currentState: 'active', addEventListener: () => ({ remove: () => {} }) },
  Platform: { OS: 'android', Version: 35 },
  PermissionsAndroid: { PERMISSIONS: {}, RESULTS: {} },
}));
/** Speaks for SEGMENT_SEC and, like Android, reports a stop only a moment later. */
const mockSpeech = {
  spoken: [] as string[],
  voices: [{ language: 'pl-PL' }] as { language: string }[],
  current: null as null | { timer: ReturnType<typeof setTimeout>; onStopped?: () => void },
};
jest.mock('expo-speech', () => ({
  speak: (text: string, o: { onStart?(): void; onDone?(): void; onStopped?(): void }) => {
    setTimeout(() => {
      mockSpeech.spoken.push(text.split(' ')[0]!);
      o.onStart?.();
      const timer = setTimeout(() => {
        mockSpeech.current = null;
        o.onDone?.();
      }, 40_000);
      mockSpeech.current = { timer, ...(o.onStopped ? { onStopped: o.onStopped } : {}) };
    }, 20);
  },
  stop: () => {
    setTimeout(() => {
      const stopped = mockSpeech.current;
      if (!stopped) return;
      mockSpeech.current = null;
      clearTimeout(stopped.timer);
      setTimeout(() => stopped.onStopped?.(), 30);
    }, 10);
    return Promise.resolve();
  },
  getAvailableVoicesAsync: () => Promise.resolve(mockSpeech.voices),
}));
jest.mock('expo-keep-awake', () => ({
  activateKeepAwakeAsync: () => Promise.resolve(),
  deactivateKeepAwake: () => Promise.resolve(),
}));
jest.mock('./audioSession', () => ({
  configureTourAudioSession: () => Promise.resolve(),
  releaseTourAudioSession: () => Promise.resolve(),
}));
let mockOnFix: ((fix: unknown) => void) | null = null;
jest.mock('expo-location', () => ({
  requestForegroundPermissionsAsync: () => Promise.resolve({ status: 'granted' }),
  watchPositionAsync: (_options: unknown, onFix: (fix: unknown) => void) => {
    mockOnFix = onFix;
    return Promise.resolve({ remove: () => {} });
  },
  startLocationUpdatesAsync: () => Promise.reject(new Error('not in this test')),
  hasStartedLocationUpdatesAsync: () => Promise.resolve(false),
  Accuracy: { Balanced: 3, High: 4, Highest: 5, BestForNavigation: 6 },
  ActivityType: { Other: 1, AutomotiveNavigation: 2, OtherNavigation: 5 },
  PermissionStatus: { GRANTED: 'granted' },
}));
jest.mock('expo-task-manager', () => ({ isTaskDefined: () => true, defineTask: () => {} }));

import type { StartTourConfig, TourState } from '../../../engine/src';
import type { AudioPlaybackCallbacks, AudioPlaybackPort } from './AudioPlaybackPort';
import { AUDIO_STALL_MS, CALL_LIMIT_MS, TourRuntime, type SpeechStatus } from './TourRuntime';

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
    mockSpeech.spoken = [];
    mockSpeech.voices = [{ language: 'pl-PL' }];
    mockSpeech.current = null;
    mockOnFix = null;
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

  it('does not hang when the audio dies while another story waits', async () => {
    runtime.start(CONFIG, { preview: true, previewSpeed: 4 });
    await advanceUntil(() => audio.played.length === 1, 60);
    audio.frozen = true; // and it never comes back
    await advanceUntil(() => audio.played.length === 2, AUDIO_STALL_MS / 1000 + 30);
  });

  // ── Real rides, one fix a second ─────────────────────────────────────────

  /** Long enough for the runtime to expect about 40 s of speech. */
  const narrativeResolver = (id: string): string => `${id} ${'słowo '.repeat(99)}`;
  let alongM = 0;
  /** Move to `toM` along the line, or `offM` north of it. */
  const drive = async (toM: number, speed = 12, offM = 0): Promise<void> => {
    do {
      const step = Math.min(speed, Math.abs(toM - alongM));
      alongM += Math.sign(toM - alongM) * step;
      const [latitude, longitude] = at(alongM);
      mockOnFix?.({
        timestamp: Date.now(),
        coords: { latitude: latitude + offM / 111_320, longitude, accuracy: 6, speed: step },
      });
      await advance(1);
    } while (alongM !== toM);
  };
  /** The engine goes from Ended back to Idle after two seconds. */
  const ended = (): boolean => ['Ended', 'Idle'].includes(runtime.getState().phase);
  const wait = async (seconds: number): Promise<void> => {
    for (let i = 0; i < seconds; i++) await drive(alongM);
  };
  const startRide = async (config: StartTourConfig = CONFIG, fromM = 0): Promise<void> => {
    alongM = fromM;
    runtime.start(config);
    await advance(5);
    expect(mockOnFix).not.toBeNull();
  };

  it('holds everything during a phone call and goes on after it', async () => {
    await startRide();
    await drive(130);
    expect(audio.played).toEqual(ALL.slice(0, 1));
    audio.pause();
    audio.callbacks?.onInterrupted?.('call');
    expect(runtime.isPaused()).toBe(true);
    await drive(1000); // a long call, and a landmark goes by
    expect(playing(runtime.getState())).toBe('p100');
    expect(audio.played).toHaveLength(1);
    audio.resume();
    audio.callbacks?.onResumed?.();
    expect(runtime.isPaused()).toBe(false);
    await drive(1240);
    await wait(SEGMENT_SEC);
    expect(audio.played).toContain(ALL[2]);
  });

  it('drops a story that a call kept from starting until its place was gone', async () => {
    await startRide(CONFIG, 900);
    audio.frozen = true; // the call has the sound
    await drive(1180);
    expect(playing(runtime.getState())).toBe('p1200');
    audio.callbacks?.onInterrupted?.('call');
    await drive(1580);
    expect(playing(runtime.getState())).toBe('p1200');
    await drive(1640);
    expect(playing(runtime.getState())).toBeNull();
    audio.frozen = false;
    await drive(2640);
    expect(playing(runtime.getState())).toBe('p2600');
  });

  it('keeps a story the rider asked to hear again during a call', async () => {
    await startRide(CONFIG, 900);
    await drive(1300);
    expect(playing(runtime.getState())).toBe('p1200');
    audio.frozen = true;
    audio.callbacks?.onInterrupted?.('call');
    runtime.replayLastSegment();
    audio.callbacks?.onInterrupted?.('call');
    await drive(1700);
    expect(audio.positionSec).toBe(0);
    expect(playing(runtime.getState())).toBe('p1200');
  });

  it('tells a place that went by while GPS was silent', async () => {
    await startRide(CONFIG, 900);
    await drive(1100);
    alongM = 1320; // 20 s without a fix
    await advance(20);
    await drive(1370);
    expect(audio.played).toEqual([ALL[2]]);
    await wait(SEGMENT_SEC + 5);
    await drive(1500);
    expect(audio.played).toHaveLength(1);
  });

  it('does not wait for a call for ever', async () => {
    await startRide();
    await drive(130);
    audio.pause();
    audio.callbacks?.onInterrupted?.('call');
    await wait(CALL_LIMIT_MS / 1000 + 5);
    expect(playing(runtime.getState())).toBeNull();
  });

  it('drops a story when another player keeps the sound', async () => {
    await startRide();
    await drive(130);
    audio.pause();
    audio.callbacks?.onInterrupted?.('other-app');
    await wait(AUDIO_STALL_MS / 1000 + 5);
    expect(playing(runtime.getState())).toBeNull();
    expect(runtime.isPaused()).toBe(false);
  });

  it('stays quiet after the headphones are unplugged until the rider resumes', async () => {
    await startRide();
    await drive(130);
    audio.pause();
    audio.callbacks?.onInterrupted?.('headphones');
    await drive(1300);
    expect(audio.played).toHaveLength(1);
    expect(runtime.isPaused()).toBe(true);
    runtime.togglePause();
    await wait(SEGMENT_SEC + 2);
    expect(audio.played).toEqual([ALL[0], ALL[2]]);
  });

  it('goes on by itself when the headphones are back', async () => {
    await startRide();
    await drive(130);
    audio.pause();
    audio.callbacks?.onInterrupted?.('headphones');
    await drive(400);
    audio.resume();
    audio.callbacks?.onResumed?.();
    expect(runtime.isPaused()).toBe(false);
    await drive(1240);
    await wait(SEGMENT_SEC);
    // The second place is far behind by the time the first story ends.
    expect(audio.played).toEqual([ALL[0], ALL[2]]);
  });

  it('waits as long as the rider keeps the headphones on pause', async () => {
    await startRide();
    await drive(130);
    audio.pause();
    audio.callbacks?.onInterrupted?.('button');
    await wait(AUDIO_STALL_MS / 1000 + 60);
    expect(runtime.isPaused()).toBe(true);
    expect(playing(runtime.getState())).toBe('p100');
    audio.resume();
    audio.callbacks?.onResumed?.();
    await wait(SEGMENT_SEC);
    expect(playing(runtime.getState())).toBeNull();
    expect(audio.played).toEqual(ALL.slice(0, 1));
  });

  it('pushes a recording that did not begin', async () => {
    await startRide();
    audio.frozen = true;
    const resume = jest.spyOn(audio, 'resume');
    await drive(130);
    await wait(10);
    expect(resume).toHaveBeenCalledTimes(1);
  });

  it('finishes a repeated story before the ride ends', async () => {
    await startRide(CONFIG, 2300);
    await drive(3300);
    await wait(10);
    expect(runtime.getState().phase).toBe('Active');
    runtime.replayLastSegment();
    await wait(SEGMENT_SEC - 2);
    expect(runtime.getState().phase).toBe('Active');
    expect(audio.getStatus().playing).toBe(true);
    await wait(60);
    expect(ended()).toBe(true);
  });

  it('ends at the terminus even when the last story was left paused', async () => {
    await startRide(CONFIG, 2300);
    await drive(2650);
    runtime.togglePause();
    await drive(3300);
    await wait(120);
    expect(runtime.getState().phase).toBe('Active');
    await wait(200);
    expect(ended()).toBe(true);
  });

  it('ends at the terminus when it was started near it, before the ride', async () => {
    await startRide(CONFIG, 3290);
    await wait(60);
    expect(runtime.getState().phase).toBe('Active');
    await drive(0, 12, 900); // to the first stop, by another street
    await drive(3300);
    await wait(100);
    expect(ended()).toBe(true);
    expect(runtime.getEndReason()).toBe('arrived');
  });

  it('forgets the missing voice of an earlier tour', async () => {
    mockSpeech.voices = [];
    const statuses: SpeechStatus[] = [];
    runtime.subscribeSpeechStatus((status) => statuses.push(status));
    const { mediaCatalog: _none, ...spokenByPhone } = CONFIG;
    await startRide(spokenByPhone);
    expect(statuses[statuses.length - 1]?.available).toBe(false);
    runtime.end();
    await startRide();
    expect(statuses[statuses.length - 1]).toEqual({ available: true });
  });

  it.each(['replay', 'skip'] as const)(
    'keeps talking with the phone voice after %s',
    async (action) => {
      const { mediaCatalog: _none, ...spokenByPhone } = CONFIG;
      runtime = new TourRuntime({ narrativeResolver });
      await startRide(spokenByPhone);
      await drive(270);
      expect(mockSpeech.spoken).toEqual(['p100:pl']);
      if (action === 'replay') runtime.replayLastSegment();
      else runtime.skipSegment();
      await wait(2 * SEGMENT_SEC + 5);
      expect(mockSpeech.spoken).toEqual(
        action === 'replay' ? ['p100:pl', 'p100:pl', 'p250:pl'] : ['p100:pl', 'p250:pl'],
      );
      await drive(1240);
      expect(mockSpeech.spoken).toContain('p1200:pl');
    },
  );

  it('waits when the phone interrupts its own voice', async () => {
    const { mediaCatalog: _none, ...spokenByPhone } = CONFIG;
    runtime = new TourRuntime({ narrativeResolver });
    await startRide(spokenByPhone);
    await drive(130);
    const interrupted = mockSpeech.current;
    if (interrupted) clearTimeout(interrupted.timer);
    interrupted?.onStopped?.();
    await wait(5);
    expect(playing(runtime.getState())).toBe('p100');
  });
});
