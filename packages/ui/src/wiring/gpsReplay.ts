// gpsReplay — wall-clock GPS injection for preview rides.
//
// Features:
//   - Catch-up batches so high trip speeds (8x) do not stall the timer chain
//   - seekToCoord so "Next POI" advances the rider on the map, not only audio
//   - setHeld freezes the vehicle while narration catches up
//   - Heartbeat after the trace ends so UI does not flip to "Acquiring GPS…"

import type { LatLng } from '../../../engine/src';
import { haversine } from '../../../engine/src';

export interface ReplayFix {
  readonly coord: LatLng;
  /** Relative ms from replay start (monotone non-decreasing). */
  readonly offsetMs: number;
  readonly accuracyM: number;
  readonly speedMps?: number;
  readonly headingDeg?: number;
}

export type ReplayLocationObject = {
  coords: {
    latitude: number;
    longitude: number;
    accuracy: number;
    altitude: null;
    altitudeAccuracy: null;
    heading: number | null;
    speed: number | null;
  };
  timestamp: number;
};

export interface GpsReplayHandle {
  stop(): void;
  getSpeedMultiplier(): number;
  setSpeedMultiplier(mult: number): void;
  /** Jump the cursor to the first fix within radiusM of target; emit it now. */
  seekToCoord(target: LatLng, radiusM?: number): boolean;
  /** Freeze or release the vehicle. No fixes are emitted while held. */
  setHeld(held: boolean): void;
  isComplete(): boolean;
  getLastCoord(): LatLng | null;
}

export interface GpsReplayClock {
  now(): number;
  setTimeout(fn: () => void, ms: number): unknown;
  clearTimeout(handle: unknown): void;
}

export interface StartGpsReplayOptions {
  readonly fixes: readonly ReplayFix[];
  readonly speedMultiplier?: number;
  readonly clock?: GpsReplayClock;
  readonly onFix: (fix: ReplayLocationObject) => void;
  readonly onComplete?: () => void;
  readonly onSpeedChange?: (mult: number) => void;
  /** Keep last fix alive after the trace ends (default 2000 ms). 0 = off. */
  readonly heartbeatIntervalMs?: number;
}

const DEFAULT_SPEED_MULTIPLIER = 4;
const DEFAULT_HEARTBEAT_MS = 2_000;
/** Max overdue fixes emitted in one catch-up turn (keeps the JS thread free). */
const CATCH_UP_BATCH = 40;

export function startGpsReplay(options: StartGpsReplayOptions): GpsReplayHandle {
  const clock: GpsReplayClock = options.clock ?? {
    now: () => Date.now(),
    setTimeout: (fn, ms) => setTimeout(fn, ms),
    clearTimeout: (h) => clearTimeout(h as ReturnType<typeof setTimeout>),
  };
  const heartbeatMs = options.heartbeatIntervalMs ?? DEFAULT_HEARTBEAT_MS;
  const fixes = options.fixes;

  let speed = Math.max(0.25, options.speedMultiplier ?? DEFAULT_SPEED_MULTIPLIER);
  /** Wall-clock origin for the schedule (retuned on speed/seek). */
  let baseWall = clock.now();
  /**
   * Fixed epoch for pipeline timestamps. Must NOT move when speed/seek retunes
   * `baseWall`, or trajectory time jumps and the spike gate misfires.
   */
  const traceEpoch = baseWall;
  let index = 0;
  let timer: unknown = null;
  let heartbeatTimer: unknown = null;
  let stopped = false;
  let complete = false;
  /** Trace position (ms) at which the vehicle is frozen, or null while moving. */
  let heldAtMs: number | null = null;
  let lastFix: ReplayFix | null = fixes[0] ?? null;
  let lastEmittedTs = traceEpoch;

  const clearSchedule = (): void => {
    if (timer !== null) {
      clock.clearTimeout(timer);
      timer = null;
    }
  };

  const clearHeartbeat = (): void => {
    if (heartbeatTimer !== null) {
      clock.clearTimeout(heartbeatTimer);
      heartbeatTimer = null;
    }
  };

  const emitFix = (fix: ReplayFix, opts?: { heartbeat?: boolean }): void => {
    lastFix = fix;
    // Trajectory timestamps stay at vehicle pace (traceEpoch + offsetMs) so
    // wall-clock speed-up does not inflate implied ground speed past the
    // production 120 km/h spike gate. Heartbeats stay monotone.
    const timestamp = opts?.heartbeat
      ? Math.max(clock.now(), lastEmittedTs + 1)
      : traceEpoch + fix.offsetMs;
    lastEmittedTs = timestamp;
    options.onFix({
      coords: {
        latitude: fix.coord[0],
        longitude: fix.coord[1],
        accuracy: fix.accuracyM,
        altitude: null,
        altitudeAccuracy: null,
        heading: fix.headingDeg ?? null,
        speed: fix.speedMps ?? null,
      },
      timestamp,
    });
  };

  const armHeartbeat = (): void => {
    clearHeartbeat();
    if (heartbeatMs <= 0 || lastFix === null || stopped) return;
    const beat = (): void => {
      if (stopped || !complete || lastFix === null) return;
      emitFix(lastFix, { heartbeat: true });
      heartbeatTimer = clock.setTimeout(beat, heartbeatMs);
    };
    heartbeatTimer = clock.setTimeout(beat, heartbeatMs);
  };

  const markComplete = (): void => {
    if (complete) {
      armHeartbeat();
      return;
    }
    complete = true;
    options.onComplete?.();
    armHeartbeat();
  };

  const scheduleNext = (): void => {
    if (stopped || heldAtMs !== null) return;
    clearSchedule();

    if (index >= fixes.length) {
      markComplete();
      return;
    }

    const now = clock.now();
    let batch = 0;
    while (index < fixes.length && batch < CATCH_UP_BATCH) {
      const fix = fixes[index]!;
      const dueWall = baseWall + fix.offsetMs / speed;
      if (dueWall > now) break;
      emitFix(fix);
      index += 1;
      batch += 1;
    }

    if (index >= fixes.length) {
      markComplete();
      return;
    }

    // More overdue fixes remain — yield then continue catch-up.
    if (batch >= CATCH_UP_BATCH) {
      timer = clock.setTimeout(() => {
        timer = null;
        scheduleNext();
      }, 0);
      return;
    }

    const fix = fixes[index]!;
    const dueWall = baseWall + fix.offsetMs / speed;
    timer = clock.setTimeout(
      () => {
        timer = null;
        scheduleNext();
      },
      Math.max(0, dueWall - clock.now()),
    );
  };

  scheduleNext();

  return {
    stop() {
      stopped = true;
      clearSchedule();
      clearHeartbeat();
    },
    getSpeedMultiplier() {
      return speed;
    },
    setSpeedMultiplier(mult: number) {
      if (stopped) return;
      const next = Math.max(0.25, mult);
      if (next === speed) return;
      if (heldAtMs !== null) {
        speed = next;
        options.onSpeedChange?.(speed);
        return;
      }
      const now = clock.now();
      const tracePosMs = (now - baseWall) * speed;
      speed = next;
      baseWall = now - tracePosMs / speed;
      options.onSpeedChange?.(speed);
      if (!complete) {
        scheduleNext();
      }
      // If complete, heartbeat keeps lastFix alive; speed only matters after seek.
    },
    seekToCoord(target: LatLng, radiusM = 50): boolean {
      if (stopped || fixes.length === 0) return false;

      // Forward-only: never seek behind the current cursor.
      let found = -1;
      for (let i = index; i < fixes.length; i++) {
        if (haversine(fixes[i]!.coord, target) <= radiusM) {
          found = i;
          break;
        }
      }
      if (found < 0) {
        // Nearest ahead if nothing sits inside the radius (sparse trace).
        let bestDist = Infinity;
        for (let i = index; i < fixes.length; i++) {
          const d = haversine(fixes[i]!.coord, target);
          if (d < bestDist) {
            bestDist = d;
            found = i;
          }
        }
      }
      if (found < 0) return false;

      clearSchedule();
      clearHeartbeat();
      heldAtMs = null;
      complete = false;
      index = found;
      baseWall = clock.now() - fixes[found]!.offsetMs / speed;

      const atTarget = haversine(fixes[found]!.coord, target) <= radiusM;
      const targetFix: ReplayFix = atTarget
        ? fixes[found]!
        : {
            coord: target,
            offsetMs: fixes[found]!.offsetMs,
            accuracyM: 8,
            speedMps: fixes[found]!.speedMps ?? 0,
          };

      emitFix(targetFix);
      index = Math.min(fixes.length, found + 1);
      scheduleNext();
      return true;
    },
    setHeld(held: boolean) {
      if (stopped || held === (heldAtMs !== null)) return;
      const now = clock.now();
      if (held) {
        heldAtMs = (now - baseWall) * speed;
        clearSchedule();
        return;
      }
      baseWall = now - heldAtMs! / speed;
      heldAtMs = null;
      if (!complete) scheduleNext();
    },
    isComplete() {
      return complete;
    },
    getLastCoord() {
      return lastFix?.coord ?? null;
    },
  };
}

/** Speed at which preview traces are laid out, in km/h. */
export const BASE_TRACE_SPEED_KMH = 28.8;

/**
 * Lay a constant-speed drive along a route polyline, one fix a second. The
 * trace follows the real road or track geometry, so preview rides cross the
 * same trigger circles in the same order as the vehicle does.
 */
export function buildRouteTrace(
  route: readonly LatLng[],
  options: { readonly accuracyM?: number; readonly fixIntervalMs?: number } = {},
): ReplayFix[] {
  const accuracyM = options.accuracyM ?? 8;
  const fixIntervalMs = options.fixIntervalMs ?? 1000;
  const speedMps = BASE_TRACE_SPEED_KMH / 3.6;
  const stepM = speedMps * (fixIntervalMs / 1000);
  const start = route[0];
  if (!start) return [];

  const fixes: ReplayFix[] = [{ coord: start, offsetMs: 0, accuracyM, speedMps }];
  let untilNext = stepM;
  for (let i = 1; i < route.length; i++) {
    const a = route[i - 1]!;
    const b = route[i]!;
    const length = haversine(a, b);
    if (length === 0) continue;
    const headingDeg = bearingDeg(a, b);
    let at = untilNext;
    for (; at <= length; at += stepM) {
      const t = at / length;
      fixes.push({
        coord: [a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t],
        offsetMs: fixes.length * fixIntervalMs,
        accuracyM,
        speedMps,
        headingDeg,
      });
    }
    untilNext = at - length;
  }
  const end = route[route.length - 1]!;
  fixes.push({ coord: end, offsetMs: fixes.length * fixIntervalMs, accuracyM, speedMps: 0 });
  return fixes;
}

function bearingDeg(a: LatLng, b: LatLng): number {
  const toRad = (deg: number) => (deg * Math.PI) / 180;
  const toDeg = (rad: number) => (rad * 180) / Math.PI;
  const φ1 = toRad(a[0]);
  const φ2 = toRad(b[0]);
  const Δλ = toRad(b[1] - a[1]);
  const y = Math.sin(Δλ) * Math.cos(φ2);
  const x = Math.cos(φ1) * Math.sin(φ2) - Math.sin(φ1) * Math.cos(φ2) * Math.cos(Δλ);
  return (toDeg(Math.atan2(y, x)) + 360) % 360;
}
