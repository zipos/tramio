import { distanceFromRoute, trackDirection, type DirectionTrack } from './rideStatus';

const ride = (positions: readonly number[]): DirectionTrack | null =>
  positions.reduce<DirectionTrack | null>((track, m) => trackDirection(track, m), null);

describe('trackDirection', () => {
  it('knows nothing before the vehicle moves', () => {
    expect(ride([500])?.direction).toBe('unknown');
    expect(ride([500, 520, 490])?.direction).toBe('unknown');
  });

  it('recognises a ride along the route', () => {
    expect(ride([0, 60, 150, 300])?.direction).toBe('forward');
  });

  it('recognises a ride the other way', () => {
    expect(ride([3000, 2800, 2600])?.direction).toBe('backward');
  });

  it('is not fooled by GPS noise during a forward ride', () => {
    expect(ride([0, 200, 500, 420, 480, 380, 700])?.direction).toBe('forward');
  });

  it('notices when the rider changes to a vehicle going back', () => {
    expect(ride([0, 500, 1500, 1300, 1100])?.direction).toBe('backward');
    expect(ride([0, 500, 1500, 1100, 1200, 1500])?.direction).toBe('forward');
  });
});

describe('distanceFromRoute', () => {
  const route = [
    [52.2, 20.9],
    [52.2, 20.92],
  ] as const;

  it('is near zero on the line and grows sideways', () => {
    expect(distanceFromRoute(route, [52.2, 20.91])).toBeLessThan(1);
    expect(distanceFromRoute(route, [52.201, 20.91])).toBeGreaterThan(105);
    expect(distanceFromRoute(route, [52.201, 20.91])).toBeLessThan(117);
  });
});
