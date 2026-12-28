// ridePreview — a simulated ride along a route's real geometry.
//
// Lets a rider hear a tour from the sofa and lets us test the whole chain
// (pipeline, engine, audio) without a bus. It only ever starts when asked for.

import type { LatLng, StartTourConfig, TourSession } from '../../../engine/src';
import { projectOnRoute } from '../../../engine/src';
import {
  BASE_TRACE_SPEED_KMH,
  buildRouteTrace,
  startGpsReplay,
  type ReplayLocationObject,
} from './gpsReplay';

/** Preview pace, as multiples of a typical Warsaw bus (about 29 km/h). */
export const PREVIEW_SPEEDS = [1, 2, 4, 8] as const;
export type PreviewSpeed = (typeof PREVIEW_SPEEDS)[number];
export const DEFAULT_PREVIEW_SPEED: PreviewSpeed = 4;

export interface RidePreview {
  stop(): void;
  setSpeed(speed: PreviewSpeed): void;
  /**
   * Hold the vehicle while a trigger waits for the current narration. A fast
   * preview would otherwise drive past landmarks before the voice reaches them.
   */
  setHeld(held: boolean): void;
  /** Drive up to the next unplayed POI. Returns false when none is left. */
  jumpToNextPoi(session: TourSession): boolean;
  isComplete(): boolean;
}

export function startRidePreview(options: {
  readonly config: StartTourConfig;
  readonly speed: PreviewSpeed;
  readonly onFix: (fix: ReplayLocationObject) => void;
}): RidePreview {
  const { config } = options;
  const replay = startGpsReplay({
    fixes: buildRouteTrace(config.route),
    speedMultiplier: options.speed,
    onFix: options.onFix,
  });

  return {
    stop: () => replay.stop(),
    setSpeed: (speed) => replay.setSpeedMultiplier(speed),
    setHeld: (held) => replay.setHeld(held),
    isComplete: () => replay.isComplete(),
    jumpToNextPoi(session) {
      const here = session.lastAccepted?.alongRouteM ?? -1;
      let next: { center: LatLng; radiusM: number; alongRouteM: number } | null = null;
      for (const fence of config.geofences) {
        if (fence.geometry.kind !== 'circle') continue;
        if (session.consumed.has(fence.poiId) || session.playing?.poiId === fence.poiId) continue;
        const { center, radiusMeters } = fence.geometry;
        const { alongRouteM } = projectOnRoute(config.route, center);
        if (alongRouteM <= here) continue;
        if (next === null || alongRouteM < next.alongRouteM) {
          next = { center, radiusM: radiusMeters, alongRouteM };
        }
      }
      return next !== null && replay.seekToCoord(next.center, next.radiusM);
    },
  };
}

export { BASE_TRACE_SPEED_KMH };
