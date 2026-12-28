# Simulator and Testing

## Simulator (`packages/simulator`)

`runSimulation(trace, config)` in `src/runner.ts` replays a GPS trace through the same `step()` and `reduce()` the app uses. It turns pipeline fires into `GeofenceDwell` events, fakes audio completion and timers, and returns a `SimulationReport`.

- Trace events (`src/trace.ts`): `GpsFix`, `AppBackground`, `AppForeground`, `UserCommand`, `TtsUnavailable`, `TtsAvailable`, `AudioInterrupted`.
- `src/generators.ts` builds synthetic traces. `src/readiness.ts` reports narrative coverage per POI.
- CLI: `npm run simulate:180` replays the Warsaw 180 route and exits non-zero on failed assertions.
- The app can preview any built-in ride at 1× to 8× without GPS, through the live runtime.
- `packages/ui/src/routes/embeddedRoutes.test.ts` rides every built-in tour against its ZTM timetable in both languages.
- `tooling/e2e/ride.py` rides bus 713/716 on an emulator with the screen off. It runs after every APK build (`.github/workflows/android-ride.yml`) and leaves screenshots and logs as artifacts.

## Tests

- Jest with `ts-jest`, one project per package (`jest.config.cjs`, `jest.shared.js`).
- Property tests with `fast-check` through `tooling/property.ts` (shared run counts and a CI seed). Property suites cover the prefilter, pipeline, reducer and audio source selection.
- Type-level tests in `packages/engine/src/__tests__/types.spec-d.ts`.
- Storage tests run real SQLite through `better-sqlite3`.

```bash
npm test
```

```bash
npm run test:coverage
```
