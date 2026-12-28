// A trigger that lands during narration must not be lost: the pipeline fires
// each POI once per ride, so the reducer is the only place that can keep it.

import type { EngineEvent } from './events';
import { INITIAL_STATE, MAX_QUEUED_TRIGGER_DISTANCE_M, reduce } from './reducer';
import type { StartTourConfig } from './reducer';
import type { ActiveState, TourState } from './state';

const T0 = 1_700_000_000_000;

const fence = (poiId: string, authorIndex: number) => ({
  poiId,
  geometry: {
    kind: 'circle' as const,
    center: [52.2 + authorIndex * 0.01, 20.9] as const,
    radiusMeters: 80,
  },
  dwellSec: 3,
  priority: 50,
  authorIndex,
});

const config: StartTourConfig = {
  bundle: { bundleId: 'test', bundleVersion: '1.0.0' },
  geofences: [fence('poi-a', 0), fence('poi-b', 1), fence('poi-c', 2)],
  route: [
    [52.2, 20.9],
    [52.23, 20.9],
  ],
  language: 'pl',
};

function fixAt(alongRouteM: number): EngineEvent {
  const coord = [52.5, 20.9] as const; // outside every fence, so priority never interferes
  return {
    kind: 'LocationAccepted',
    update: { ts: T0, coord, accuracyM: 5, smoothed: coord, alongRouteM },
  };
}

const dwell = (poiId: string): EngineEvent => ({ kind: 'GeofenceDwell', poiId });
const finished = (segmentId: string): EngineEvent => ({ kind: 'AudioFinished', segmentId });

function run(events: readonly (EngineEvent | [EngineEvent, number])[]) {
  let state: TourState = INITIAL_STATE;
  const played: string[] = [];
  for (const item of [{ kind: 'UserCommand', cmd: 'start' } as EngineEvent, ...events]) {
    const [event, now] = Array.isArray(item) ? item : [item, T0];
    const result = reduce(state, event, now, config);
    state = result.state;
    for (const c of result.commands) if (c.kind === 'PlaySegment') played.push(c.segmentId);
  }
  return { session: (state as ActiveState).session, played };
}

describe('triggers that arrive during narration', () => {
  it('plays the queued POI as soon as the current segment ends', () => {
    const { played, session } = run([
      fixAt(1000),
      dwell('poi-a'),
      dwell('poi-b'),
      fixAt(1150),
      finished('poi-a:pl'),
    ]);
    expect(played).toEqual(['poi-a:pl', 'poi-b:pl']);
    expect(session.playing?.poiId).toBe('poi-b');
    expect(session.queued).toBeUndefined();
  });

  it('never interrupts the segment that is playing', () => {
    const { played, session } = run([dwell('poi-a'), dwell('poi-b')]);
    expect(played).toEqual(['poi-a:pl']);
    expect(session.queued?.poiId).toBe('poi-b');
  });

  it('keeps only the latest trigger and consumes the one it replaces', () => {
    const { played, session } = run([
      dwell('poi-a'),
      dwell('poi-b'),
      dwell('poi-c'),
      finished('poi-a:pl'),
    ]);
    expect(played).toEqual(['poi-a:pl', 'poi-c:pl']);
    expect([...session.consumed].sort()).toEqual(['poi-a', 'poi-b']);
  });

  it('drops a queued POI the vehicle has left far behind', () => {
    const { played, session } = run([
      fixAt(1000),
      dwell('poi-a'),
      dwell('poi-b'),
      fixAt(1000 + MAX_QUEUED_TRIGGER_DISTANCE_M + 1),
      finished('poi-a:pl'),
    ]);
    expect(played).toEqual(['poi-a:pl']);
    expect(session.consumed.has('poi-b')).toBe(true);
    expect(session.queued).toBeUndefined();
  });

  it('still plays after a long wait at a red light', () => {
    const { played } = run([
      fixAt(1000),
      dwell('poi-a'),
      dwell('poi-b'),
      [fixAt(1010), T0 + 120_000],
      [finished('poi-a:pl'), T0 + 120_000],
    ]);
    expect(played).toEqual(['poi-a:pl', 'poi-b:pl']);
  });

  it('uses age when no position is known', () => {
    const { played } = run([dwell('poi-a'), dwell('poi-b'), [finished('poi-a:pl'), T0 + 60_000]]);
    expect(played).toEqual(['poi-a:pl']);
  });
});
