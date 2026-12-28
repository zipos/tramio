# App Runtime

Four screens and no navigator: `App.tsx` keeps the current one in state.

## Wiring

All side effects live in `packages/ui/src/wiring/`.

| File                          | Job                                                                                                                 |
| ----------------------------- | ------------------------------------------------------------------------------------------------------------------- |
| `useTourEngine.ts`            | React hook that owns engine state and exposes it to `App.tsx`                                                       |
| `TourRuntime.ts`              | Executes engine commands: plays audio, speaks TTS, schedules timers, changes location mode                          |
| `locationAdapter.ts`          | `expo-location` foreground watch, plus background updates through `backgroundLocationTask.ts` (`expo-task-manager`) |
| `locationPowerPolicy.ts`      | GPS accuracy and interval: bands near landmarks on iOS, one steady rate on Android                                  |
| `ExpoAudioPlaybackAdapter.ts` | Plays recordings bundled in the app or in a pack with `expo-audio`                                                  |
| `audioSession.ts`             | Audio session category, interruptions, focus events                                                                 |
| `usePackManager.ts`           | Lists, downloads, verifies and loads packs from a catalogue server                                                  |
| `ridePreview.ts`              | Simulated ride along a built-in route, only on request                                                              |
| `rideLog.ts`                  | One log line per ride event, without coordinates                                                                    |

```mermaid
sequenceDiagram
    participant GPS as expo-location
    participant RT as TourRuntime
    participant ENG as Engine (pure)
    participant AU as expo-audio / expo-speech
    participant UI as RideScreen
    GPS->>RT: raw fix
    RT->>ENG: step() then reduce(LocationAccepted / GeofenceDwell)
    ENG-->>RT: commands [PlaySegment]
    RT->>AU: play recording or speak text
    AU-->>RT: finished
    RT->>ENG: reduce(AudioFinished)
    RT-->>UI: new state
```

## Background operation

- iOS: `UIBackgroundModes` `audio`, `location`, `fetch` in `app.config.ts`.
- Android: expo-location's foreground service, patched (`patches/README.md`) and declared `location|mediaPlayback` by `plugins/withTramioForegroundService.js`. It starts once while the app is visible. The full list of rules is in `HANDOFF.md`, "Background rides on Android".
- `expo-keep-awake` while the app is in the foreground.

## Screens

- `HomeScreen`: built-in rides, language, packs from a catalogue.
- `RouteScreen`: map of the route, its stories, Start, Preview, return route.
- `RideScreen`: map, current story and its text, next place, notices about GPS, direction and distance from the route.
- `EndedScreen`: return route and a ride report to share.

## Map

- `packages/map/src/OfflineMap.tsx` uses `@maplibre/maplibre-react-native`.
- Built-in rides use the map in `assets/map`, copied into the APK by `plugins/withOfflineMap.js`: a Protomaps extract (`warsaw.pmtiles`, unpacked into plain tiles during the build because MapLibre on Android cannot read the archive from app assets), light and dark styles, fonts.
- Packs use their own tiles: `tileSource.ts` points at `file://.../packs/{bundleId}/{version}/tiles/{z}/{x}/{y}.pbf`.
- OpenStreetMap attribution is always visible.
