// tourHelpers — Pure logic for next-POI selection and distance formatting.
//
// These helpers are driven by the engine's along-route projection. We
// precompute each geofence's along-route distance once per tour start,
// then on each GPS tick find the nearest unconsumed POI AHEAD of the
// rider's current position.
//
// @see FIX 1, FIX 7 in the UX fixes spec.

import type { Geofence, LatLng } from '../../../engine/src';
import { haversine, projectOnRoute } from '../../../engine/src';

// ─── Types ────────────────────────────────────────────────────────────────────

export interface PoiAlongRoute {
  poiId: string;
  /** Distance along the route polyline to this POI's geofence centre, in metres. */
  alongRouteM: number;
  /** Geofence centre for straight-line fallback. */
  center: LatLng;
}

export interface NextPoiInfo {
  poiId: string;
  /** Human-readable name. */
  name: string;
  /** Distance to the next POI in metres (along-route or straight-line). */
  distanceM: number;
}

// ─── Precomputation (memoized once per tour) ──────────────────────────────────

/**
 * Project every geofence's centre onto the route polyline.
 * Call once at tour start and memoize the result.
 */
export function precomputePoiAlongRoute(
  geofences: readonly Geofence[],
  route: readonly LatLng[],
): readonly PoiAlongRoute[] {
  if (route.length < 2) return [];

  const result: PoiAlongRoute[] = [];
  for (const gf of geofences) {
    if (gf.geometry.kind !== 'circle') continue;
    const center = gf.geometry.center;
    const projection = projectOnRoute(route, center);
    result.push({
      poiId: gf.poiId,
      alongRouteM: projection.alongRouteM,
      center,
    });
  }

  // Sort by along-route distance so sequential scans work correctly.
  result.sort((a, b) => a.alongRouteM - b.alongRouteM);
  return result;
}

// ─── Per-fix computation ──────────────────────────────────────────────────────

/**
 * Find the nearest unconsumed POI AHEAD of the rider's current position.
 * Returns null if all POIs are behind or consumed.
 */
export function findNextPoi(
  poisAlongRoute: readonly PoiAlongRoute[],
  riderAlongRouteM: number,
  consumed: ReadonlySet<string>,
  poiNames: ReadonlyMap<string, string>,
  riderCoord?: LatLng,
): NextPoiInfo | null {
  if (!poisAlongRoute || poisAlongRoute.length === 0) return null;
  const consumedSet = consumed ?? new Set<string>();
  const namesMap = poiNames ?? new Map<string, string>();
  let bestAhead: PoiAlongRoute | null = null;

  for (const poi of poisAlongRoute) {
    if (!poi || consumedSet.has(poi.poiId)) continue;
    // POI is ahead if its along-route position is greater than the rider's.
    if (poi.alongRouteM > riderAlongRouteM) {
      bestAhead = poi;
      break; // Already sorted: first match is the closest ahead.
    }
  }

  if (bestAhead === null) return null;

  // Distance: prefer along-route (straightforward subtraction).
  let distanceM = bestAhead.alongRouteM - riderAlongRouteM;

  // If rider coord is available, take the minimum of along-route and straight-line.
  if (Array.isArray(riderCoord) && riderCoord.length === 2 && bestAhead.center) {
    const straightLine = haversine(riderCoord, bestAhead.center);
    distanceM = Math.min(distanceM, straightLine);
  }

  const name = namesMap.get(bestAhead.poiId) ?? bestAhead.poiId;
  return { poiId: bestAhead.poiId, name, distanceM };
}

// ─── Formatting ───────────────────────────────────────────────────────────────

/**
 * Format a distance in metres for rider display.
 * - Under 100 m: show to nearest 10 m (e.g. '80 m')
 * - 100–999 m: show rounded to nearest 50 m (e.g. '350 m')
 * - 1000+ m: show as km with one decimal (e.g. '1.2 km')
 */
export function formatDistance(metres: number, decimalMark = '.'): string {
  if (metres < 100) {
    const rounded = Math.round(metres / 10) * 10;
    return `${Math.max(rounded, 10)} m`;
  }
  if (metres < 1000) {
    const rounded = Math.round(metres / 50) * 50;
    return `${rounded} m`;
  }
  const km = metres / 1000;
  return `${km.toFixed(1).replace('.', decimalMark)} km`;
}

// ─── GPS liveness ─────────────────────────────────────────────────────────────

/** How many ms without a fix before we show "Acquiring GPS…" */
export const GPS_STALE_THRESHOLD_MS = 8_000;

export type GpsStatus = 'live' | 'acquiring';

/**
 * Determine GPS liveness from the last fix timestamp.
 */
export function getGpsStatus(lastFixAtMs: number | null, nowMs: number): GpsStatus {
  if (lastFixAtMs === null) return 'acquiring';
  if (nowMs - lastFixAtMs > GPS_STALE_THRESHOLD_MS) return 'acquiring';
  return 'live';
}
