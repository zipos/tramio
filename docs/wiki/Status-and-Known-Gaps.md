# Status and Known Gaps

As of December 2026.

## Works end to end

- Pick one of the built-in Warsaw rides, lock the phone, ride with real GPS, or preview it at home.
- Narration plays from recordings in Polish or English, or from the phone's own voice when a recording is missing.
- Offline map with route, landmarks and rider position (Android).
- Pack signature and hash verification before load.
- A 3-stop physical field ride passed. The full northbound ride is pending.

## Built but not wired

| Item                                      | Where                            | Note                                                       |
| ----------------------------------------- | -------------------------------- | ---------------------------------------------------------- |
| Custom turbo modules                      | `packages/native`                | Not autolinked. Expo modules are used instead              |
| Capability layer                          | `packages/capability`            | Imported only by its own tests                             |
| Standby, Deviation, Dead Reckoning states | `packages/engine/src/reducer.ts` | No production event enters them                            |
| Deviation prompt                          | `packages/engine`                | Nothing emits `ShowDeviationPrompt`                        |
| Entitlement-gated playback                | clients, backend, storage        | Receipt verification for Apple/Google is not implemented   |
| Crypto service                            | `packages/crypto-service`        | Empty module. Only Ed25519 verification exists, in storage |

## Known field issues

From `docs/field-ride-backlog.md`:

- Device heat and battery drain on long rides.
- Direction filter is off.
- The signed demo pack still uses stop-to-stop lines, so `--release` validation cannot pass for it. The built-in rides use ZTM shapes.
- An unexplained database error after closing the app.
