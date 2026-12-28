// locationAdapter.android.test.ts — what must hold for a phone locked in a pocket.
//
// Android lets an app start its location service only while it is visible. The
// service therefore starts once, early, and is never restarted from behind a
// locked screen.

const mockPlatform = { OS: 'android', Version: 35 };
jest.mock('react-native', () => ({
  AppState: { currentState: 'active', addEventListener: () => ({ remove: () => {} }) },
  Platform: mockPlatform,
  PermissionsAndroid: { PERMISSIONS: {}, RESULTS: {} },
}));

const mockLocation = {
  starts: 0,
  stops: 0,
  running: false,
  failuresLeft: 0,
  backgroundRequests: 0,
};
jest.mock('expo-location', () => ({
  requestForegroundPermissionsAsync: () => Promise.resolve({ status: 'granted' }),
  requestBackgroundPermissionsAsync: () => {
    mockLocation.backgroundRequests++;
    return Promise.resolve({ status: 'denied' });
  },
  getBackgroundPermissionsAsync: () => Promise.resolve({ status: 'denied' }),
  watchPositionAsync: () => Promise.resolve({ remove: () => {} }),
  hasStartedLocationUpdatesAsync: () => Promise.resolve(mockLocation.running),
  startLocationUpdatesAsync: () => {
    mockLocation.starts++;
    if (mockLocation.failuresLeft > 0) {
      mockLocation.failuresLeft--;
      return Promise.reject(new Error('Foreground service cannot be started'));
    }
    mockLocation.running = true;
    return Promise.resolve();
  },
  stopLocationUpdatesAsync: () => {
    mockLocation.stops++;
    mockLocation.running = false;
    return Promise.resolve();
  },
  Accuracy: { Balanced: 3, High: 4, Highest: 5, BestForNavigation: 6 },
  ActivityType: { Other: 1, AutomotiveNavigation: 2, OtherNavigation: 5 },
  PermissionStatus: { GRANTED: 'granted' },
}));
jest.mock('expo-task-manager', () => ({ isTaskDefined: () => true, defineTask: () => {} }));
jest.mock('./androidPermissions', () => ({
  ensureAndroidPostNotificationsPermission: () => Promise.resolve(false),
}));

import type { LocationObject } from 'expo-location';
import type { BackgroundStatus } from './TourRuntime';
import { LocationAdapter } from './locationAdapter';

const ROUTE: Array<[number, number]> = [
  [52.23, 20.9],
  [52.23, 20.96],
];
const FENCE = {
  poiId: 'poi',
  geometry: {
    kind: 'circle' as const,
    center: [52.23, 20.93] as [number, number],
    radiusMeters: 80,
  },
  dwellSec: 2,
  priority: 50,
  authorIndex: 0,
};

describe('LocationAdapter on Android', () => {
  let adapter: LocationAdapter;
  let statuses: BackgroundStatus[];
  let fired: string[];

  beforeEach(() => {
    jest.useFakeTimers();
    Object.assign(mockLocation, {
      starts: 0,
      stops: 0,
      running: false,
      failuresLeft: 0,
      backgroundRequests: 0,
    });
    statuses = [];
    fired = [];
    adapter = new LocationAdapter(ROUTE, [FENCE], {
      onAccepted: () => {},
      onGeofenceDwell: (id) => fired.push(id),
      onPermissionDenied: () => {},
    });
    adapter.onBackgroundStatusChange = (s) => statuses.push(s);
  });

  afterEach(() => {
    adapter.stop();
    jest.useRealTimers();
  });

  const start = async (): Promise<void> => {
    const started = adapter.start();
    await jest.advanceTimersByTimeAsync(5000);
    await started;
  };

  it('tracks in the background without the "always" permission or a notification grant', async () => {
    await start();
    expect(mockLocation.running).toBe(true);
    expect(mockLocation.backgroundRequests).toBe(0);
    expect(statuses[statuses.length - 1]).toEqual({ mode: 'background' });
  });

  it('starts the service once and leaves it alone for the whole ride', async () => {
    await start();
    const t0 = Date.now();
    for (let i = 0; i < 400; i++) {
      adapter.handleRawDelivery({
        timestamp: t0 + i * 1000,
        coords: {
          latitude: 52.23,
          longitude: 20.9 + (i * 10) / 68_190,
          accuracy: 8,
          speed: 10,
          heading: 90,
          altitude: null,
          altitudeAccuracy: null,
        },
      } as LocationObject);
      await jest.advanceTimersByTimeAsync(1000);
    }
    expect(fired).toEqual(['poi']);
    expect(mockLocation.starts).toBe(1);
    expect(mockLocation.stops).toBe(0);
  });

  it('retries while the permission dialog is still closing', async () => {
    mockLocation.failuresLeft = 3;
    await start();
    expect(mockLocation.running).toBe(true);
    expect(statuses[statuses.length - 1]).toEqual({ mode: 'background' });
  });

  it('tries again when the rider opens the app', async () => {
    mockLocation.failuresLeft = 100;
    await start();
    expect(statuses[statuses.length - 1]?.mode).toBe('foreground-only');
    mockLocation.failuresLeft = 0;
    adapter.requestImmediateRecovery();
    await jest.advanceTimersByTimeAsync(1000);
    expect(mockLocation.running).toBe(true);
    expect(statuses[statuses.length - 1]).toEqual({ mode: 'background' });
  });
});
