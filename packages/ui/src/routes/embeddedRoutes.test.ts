// embeddedRoutes.test.ts — rides every built-in tour against its real timetable.

import { existsSync, readFileSync } from 'node:fs';
import { join } from 'node:path';
import {
  INITIAL_STATE,
  initialPipelineState,
  isRejected,
  reduce,
  step,
  type EngineCommand,
  type EngineEvent,
  type LatLng,
  type TourState,
} from '../../../engine/src';
import { distanceFromRoute } from '../components/rideStatus';
import {
  EMBEDDED_ROUTES,
  TOUR_LANGUAGES,
  embeddedCaptions,
  embeddedSpeech,
  embeddedTourConfig,
  findReverseRoute,
  resolveEmbeddedAudio,
  type EmbeddedRoute,
  type TourLanguage,
} from './embeddedRoutes';

const CONTENT = join(__dirname, '../../../../content/routes');

interface RouteFile {
  readonly polyline: readonly LatLng[];
  readonly stops: readonly { readonly alongRouteM: number; readonly scheduledOffsetSec: number }[];
}
const readJson = <T>(path: string): T => JSON.parse(readFileSync(path, 'utf8')) as T;

/** Small deterministic generator, so a failure can be repeated. */
function noise(seed: number): () => number {
  let a = seed;
  const uniform = (): number => {
    a = (a + 0x6d2b79f5) | 0;
    let t = Math.imul(a ^ (a >>> 15), 1 | a);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
  return () => Math.sqrt(-2 * Math.log(1 - uniform())) * Math.cos(2 * Math.PI * uniform());
}

function pointAt(line: readonly LatLng[], alongM: number): LatLng {
  let left = alongM;
  for (let i = 1; i < line.length; i++) {
    const a = line[i - 1]!;
    const b = line[i]!;
    const dy = (b[0] - a[0]) * 111_320;
    const dx = (b[1] - a[1]) * 111_320 * Math.cos((a[0] * Math.PI) / 180);
    const len = Math.hypot(dx, dy);
    if (left <= len && len > 0) {
      const t = left / len;
      return [a[0] + t * (b[0] - a[0]), a[1] + t * (b[1] - a[1])];
    }
    left -= len;
  }
  return line[line.length - 1]!;
}

/** Position by timetable: 12 s at every stop, the rest of the time in motion. */
function alongAt(file: RouteFile, sec: number): number {
  const { stops } = file;
  for (let i = 1; i < stops.length; i++) {
    const from = stops[i - 1]!;
    const to = stops[i]!;
    if (sec > to.scheduledOffsetSec) continue;
    const dwell = Math.min(12, (to.scheduledOffsetSec - from.scheduledOffsetSec) / 3);
    const moving = to.scheduledOffsetSec - from.scheduledOffsetSec - dwell;
    const t = Math.max(0, Math.min(1, (sec - from.scheduledOffsetSec - dwell) / moving));
    return from.alongRouteM + t * (to.alongRouteM - from.alongRouteM);
  }
  return stops[stops.length - 1]!.alongRouteM;
}

interface Told {
  readonly poiId: string;
  /** How far past the trigger point the vehicle was when the voice started. */
  readonly lateM: number;
}

function rideAlong(route: EmbeddedRoute, language: TourLanguage, seed: number): Told[] {
  const file = readJson<RouteFile>(join(CONTENT, route.id, 'route.json'));
  const voicePath = join(CONTENT, route.id, 'voice.json');
  const voice = existsSync(voicePath)
    ? readJson<Record<string, { seconds: number }>>(voicePath)
    : {};
  const config = embeddedTourConfig(route, language, {});
  const gauss = noise(seed);
  const told: Told[] = [];
  let state: TourState = INITIAL_STATE;
  let pipeline = initialPipelineState(config.route, config.geofences);
  const voiceEnds: { at: { segmentId: string; ms: number } | null } = { at: null };
  let alongM = 0;

  const send = (event: EngineEvent, now: number): void => {
    const result = reduce(state, event, now, config);
    state = result.state;
    for (const command of result.commands as readonly EngineCommand[]) {
      if (command.kind !== 'PlaySegment') continue;
      const poiId = command.segmentId.split(':')[0]!;
      const poi = route.pois.find((p) => p.id === poiId)!;
      told.push({ poiId, lateM: alongM - poi.alongM });
      const seconds = voice[command.segmentId]?.seconds ?? poi.spoken[language].length / 14.5;
      voiceEnds.at = { segmentId: command.segmentId, ms: now + seconds * 1000 };
    }
  };

  const start = 1_800_000_000_000;
  send({ kind: 'UserCommand', cmd: 'start' }, start);
  const last = file.stops[file.stops.length - 1]!;
  for (let sec = 0; sec <= last.scheduledOffsetSec + 60; sec++) {
    const now = start + sec * 1000;
    if (voiceEnds.at && now >= voiceEnds.at.ms) {
      const { segmentId } = voiceEnds.at;
      voiceEnds.at = null;
      send({ kind: 'AudioFinished', segmentId }, now);
    }
    alongM = alongAt(file, sec);
    const [lat, lon] = pointAt(file.polyline, alongM);
    const coord: LatLng = [lat + (gauss() * 6) / 111_320, lon + (gauss() * 6) / 68_000];
    const out = step(pipeline, { ts: now, coord, accuracyM: 12 }, now);
    if (isRejected(out)) continue;
    pipeline = out.nextState;
    send(
      {
        kind: 'LocationAccepted',
        update: {
          ts: now,
          coord,
          accuracyM: 12,
          smoothed: out.accepted.smoothed,
          alongRouteM: out.accepted.alongRouteM,
        },
      },
      now,
    );
    if (out.fire !== undefined) {
      pipeline = { ...pipeline, consumed: new Set([...pipeline.consumed, out.fire]) };
      send({ kind: 'GeofenceDwell', poiId: out.fire }, now);
    }
  }
  return told;
}

describe('built-in tours', () => {
  it('ships at least one tour, each id once', () => {
    expect(EMBEDDED_ROUTES.length).toBeGreaterThan(0);
    expect(new Set(EMBEDDED_ROUTES.map((r) => r.id)).size).toBe(EMBEDDED_ROUTES.length);
  });

  describe.each(EMBEDDED_ROUTES.map((r) => [r.id, r] as const))('%s', (_id, route) => {
    it.each(TOUR_LANGUAGES)('tells every story on time in %s', (language) => {
      for (const seed of [1, 2, 3]) {
        const told = rideAlong(route, language, seed);
        expect(told.map((t) => t.poiId)).toEqual(route.pois.map((p) => p.id));
        for (const { poiId, lateM } of told) {
          // Texts say "on your left": the place must still be in view.
          expect({ poiId, late: lateM > 150 }).toEqual({ poiId, late: false });
        }
      }
    });

    it('keeps the simplified line on the surveyed one', () => {
      const file = readJson<RouteFile>(join(CONTENT, route.id, 'route.json'));
      for (const point of file.polyline) {
        expect(distanceFromRoute(route.route, point)).toBeLessThan(4);
      }
    });

    it('has text on screen and for the voice in both languages', () => {
      const captions = embeddedCaptions(route);
      const speech = embeddedSpeech(route);
      for (const poi of route.pois) {
        for (const lang of TOUR_LANGUAGES) {
          expect(captions[`${poi.id}:${lang}`]).toMatch(/\S/u);
          expect(captions[`${poi.id}:${lang}`]).not.toMatch(/[{}|]/u);
          expect(speech[`${poi.id}:${lang}`]).not.toMatch(/[{}|\d]/u);
        }
      }
    });
  });
});

describe('embedded audio', () => {
  const route = EMBEDDED_ROUTES[0]!;
  const poi = route.pois[0]!;

  it('plays a recording when there is one and falls back to text when not', () => {
    const audio = { [`${route.id}/${poi.id}/pl`]: 7 };
    const entry = embeddedTourConfig(route, 'pl', audio).mediaCatalog!.pois[poi.id]!;
    expect(Object.keys(entry.audio)).toEqual(['pl']);
    expect(resolveEmbeddedAudio(entry.audio.pl!, audio)).toBe(7);
    expect(entry.narratives.en).toBe(`${poi.id}:en`);
  });

  it('leaves files of downloaded packs alone', () => {
    expect(resolveEmbeddedAudio('/data/packs/x/audio.m4a', {})).toBeNull();
  });
});

describe('return rides', () => {
  it('pairs Cm. Wolski to Karolin with the ride back', () => {
    const west = EMBEDDED_ROUTES.find((r) => r.id === 'warsaw-bus-713-716-west')!;
    expect(findReverseRoute(west)?.id).toBe('warsaw-bus-713-716-east');
    expect(findReverseRoute(findReverseRoute(west)!)?.id).toBe(west.id);
  });
});
