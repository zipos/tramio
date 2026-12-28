// embeddedRoutes — the tours that ship inside the app.
//
// Content lives in content/routes and is compiled by tooling/content/build.mjs.
// Nothing here needs a network, an account or an installed pack.

import type { Geofence, LatLng, MediaCatalog, StartTourConfig } from '../../../engine/src';
import { EMBEDDED_ROUTE_DATA } from './generated';

export type TourLanguage = 'pl' | 'en';
export const TOUR_LANGUAGES: readonly TourLanguage[] = ['pl', 'en'];
export type Localized = Readonly<Record<TourLanguage, string>>;

export interface EmbeddedPoi {
  readonly id: string;
  readonly label: Localized;
  readonly category: string;
  readonly priority: number;
  readonly tone: 'standard' | 'memorial';
  /** Distance along the route at which the voice starts. */
  readonly alongM: number;
  readonly center: LatLng;
  readonly captions: Localized;
  readonly spoken: Localized;
}

export interface EmbeddedRoute {
  readonly id: string;
  readonly version: string;
  readonly lines: readonly string[];
  readonly mode: 'bus' | 'tram';
  readonly title: Localized;
  readonly subtitle: Localized;
  readonly description: Localized;
  /** Something to know before boarding, such as a diversion and how long it lasts. */
  readonly notice?: Localized;
  readonly lengthM: number;
  readonly minutes: number;
  /** Speech synthesiser that made the recordings, empty when there are none. */
  readonly voice: string;
  readonly trigger: { readonly radiusM: number; readonly dwellSec: number };
  readonly stops: readonly {
    readonly name: string;
    readonly coord: LatLng;
    readonly alongM: number;
  }[];
  readonly route: readonly LatLng[];
  readonly pois: readonly EmbeddedPoi[];
}

export const EMBEDDED_ROUTES = EMBEDDED_ROUTE_DATA as unknown as readonly EmbeddedRoute[];

export function findEmbeddedRoute(id: string): EmbeddedRoute | undefined {
  return EMBEDDED_ROUTES.find((r) => r.id === id);
}

/** The tour that rides the same line the other way, if there is one. */
export function findReverseRoute(route: EmbeddedRoute): EmbeddedRoute | undefined {
  const first = route.stops[0]?.name;
  const last = route.stops[route.stops.length - 1]?.name;
  return EMBEDDED_ROUTES.find(
    (r) =>
      r.id !== route.id &&
      r.lines.join() === route.lines.join() &&
      r.stops[0]?.name === last &&
      r.stops[r.stops.length - 1]?.name === first,
  );
}

const EMBEDDED_SCHEME = 'embedded:';

/** Locator the audio adapter resolves to a bundled file. */
export function embeddedAudioPath(routeId: string, poiId: string, lang: string): string {
  return `${EMBEDDED_SCHEME}${routeId}/${poiId}/${lang}`;
}

/** Resolve a locator against the bundled audio map. Null for ordinary file paths. */
export function resolveEmbeddedAudio(
  path: string,
  audio: Readonly<Record<string, number>>,
): number | null {
  if (!path.startsWith(EMBEDDED_SCHEME)) return null;
  return audio[path.slice(EMBEDDED_SCHEME.length)] ?? null;
}

/**
 * Engine configuration for a tour. Segments with a recording play it; any
 * without one fall back to the phone's own speech engine.
 */
export function embeddedTourConfig(
  route: EmbeddedRoute,
  language: TourLanguage,
  audio: Readonly<Record<string, number>>,
): StartTourConfig {
  const geofences: Geofence[] = route.pois.map((poi, authorIndex) => ({
    poiId: poi.id,
    geometry: { kind: 'circle', center: poi.center, radiusMeters: route.trigger.radiusM },
    dwellSec: route.trigger.dwellSec,
    priority: poi.priority,
    authorIndex,
  }));

  const pois: Record<string, MediaCatalog['pois'][string]> = {};
  for (const poi of route.pois) {
    const recorded: Record<string, string> = {};
    const narratives: Record<string, string> = {};
    for (const lang of TOUR_LANGUAGES) {
      narratives[lang] = `${poi.id}:${lang}`;
      if (audio[`${route.id}/${poi.id}/${lang}`] !== undefined) {
        recorded[lang] = embeddedAudioPath(route.id, poi.id, lang);
      }
    }
    pois[poi.id] = { narratives, audio: recorded };
  }

  return {
    bundle: { bundleId: route.id, bundleVersion: route.version },
    geofences,
    route: route.route.map((c) => [c[0], c[1]] as [number, number]),
    language,
    mediaCatalog: { defaultLanguage: 'pl', pois },
  };
}

function bySegment(route: EmbeddedRoute, pick: (poi: EmbeddedPoi) => Localized) {
  const out: Record<string, string> = {};
  for (const poi of route.pois) {
    for (const lang of TOUR_LANGUAGES) out[`${poi.id}:${lang}`] = pick(poi)[lang];
  }
  return out;
}

/** Text shown on screen, keyed by segment id. */
export const embeddedCaptions = (route: EmbeddedRoute) => bySegment(route, (p) => p.captions);
/** Text for the device's speech engine: numbers and names written out. */
export const embeddedSpeech = (route: EmbeddedRoute) => bySegment(route, (p) => p.spoken);

export function embeddedTones(
  route: EmbeddedRoute,
): Readonly<Record<string, 'standard' | 'memorial'>> {
  return Object.fromEntries(route.pois.map((p) => [p.id, p.tone]));
}
