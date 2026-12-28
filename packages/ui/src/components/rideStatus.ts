// rideStatus — works out what the ride screen should tell the rider.

import type { LatLng } from '../../../engine/src';
import { projectOnRoute } from '../../../engine/src';

/** Beyond this the rider is not on the vehicle's route, whatever GPS noise says. */
export const OFF_ROUTE_M = 250;
/** Backwards progress that rules out GPS noise and a turning loop. */
const REVERSAL_M = 350;

export interface DirectionTrack {
  readonly direction: 'unknown' | 'forward' | 'backward';
  /** Furthest point reached in the current direction, in metres along the route. */
  readonly anchorM: number;
}

/** Follow the rider's progress along the route and notice when it runs backwards. */
export function trackDirection(prev: DirectionTrack | null, alongRouteM: number): DirectionTrack {
  if (prev === null) return { direction: 'unknown', anchorM: alongRouteM };
  const moved = alongRouteM - prev.anchorM;
  switch (prev.direction) {
    case 'unknown':
      if (moved > 100) return { direction: 'forward', anchorM: alongRouteM };
      if (moved < -REVERSAL_M) return { direction: 'backward', anchorM: alongRouteM };
      return prev;
    case 'forward':
      if (moved > 0) return { direction: 'forward', anchorM: alongRouteM };
      return moved < -REVERSAL_M ? { direction: 'backward', anchorM: alongRouteM } : prev;
    case 'backward':
      if (moved < 0) return { direction: 'backward', anchorM: alongRouteM };
      return moved > REVERSAL_M ? { direction: 'forward', anchorM: alongRouteM } : prev;
  }
}

/** Metres between the rider and the route line. */
export function distanceFromRoute(route: readonly LatLng[], coord: LatLng): number {
  return route.length < 2 ? 0 : projectOnRoute(route, coord).offsetM;
}
