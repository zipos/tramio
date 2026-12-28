// rideLog — one line per ride event in the device log (`adb logcat -s ReactNativeJS`).
//
// Records what the tour did, never where the rider was: no coordinates and no
// along-route distances.

export function rideLog(
  event: string,
  detail: Record<string, string | number | boolean> = {},
): void {
  if (process.env.NODE_ENV === 'test') return;
  // eslint-disable-next-line no-console
  console.log(`[tramio] ${event} ${JSON.stringify(detail)}`);
}
