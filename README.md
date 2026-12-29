<div align="center">

# 🚋 Tramio

### Your bus is the tour bus.

**A few-złoty transit ticket. A 150 PLN sightseeing bus. Same streets.**<br>
Tramio turns ordinary city buses and trams into GPS-narrated audio tours, fully offline.

[![License: AGPL-3.0](https://img.shields.io/badge/license-AGPL--3.0-blue.svg)](LICENSE)
![Expo SDK 57](https://img.shields.io/badge/Expo-SDK%2057-000020?logo=expo)
![React Native 0.86](https://img.shields.io/badge/React%20Native-0.86-61dafb?logo=react)
![TypeScript](https://img.shields.io/badge/TypeScript-strict-3178c6?logo=typescript&logoColor=white)
![Offline first](https://img.shields.io/badge/offline-first-2ea44f)

[Architecture wiki](docs/wiki/Home.md) · [Engineering handoff](HANDOFF.md) · [Authoring guide](packages/authoring/AUTHORING.md)

</div>

---

> **This is the first version of Tramio**, in Expo and React Native, finished on 29 December 2026 and kept as it was. The app lives on in Kotlin, for Android and iPhone, on [`main`](https://github.com/zipos/tramio).

You board a real city route, start a tour, lock the phone, and narration plays as you pass landmarks. Seven Warsaw rides ship inside the app in Polish and English, with recordings, map and timetable geometry, so nothing needs a network.

> Spec-driven portfolio MVP (Expo bare / React Native). Strong copyleft: **[AGPL-3.0-or-later](LICENSE)** — not for closed-source products. Engineering depth lives in [HANDOFF.md](HANDOFF.md).

## Why this is interesting

Most “tour apps” are map pins plus a media player. Tramio is a **ride-time control system**:

- **Pure Tour Engine** — geofence pipeline, priority, dwell, focus loss/regain, and audio commands as a testable reducer (no React Native in the core).
- **Offline-first** — MapLibre GL Native with local vector tiles; no Google Maps / Mapbox commercial tile dependency for the tour map.
- **Signed content** — route bundles verified with Ed25519 before load; authoring validator with review gates and `--strict` fact-check rules.
- **Sourced narration** — every claim in the built-in tours carries a source, and a checker rejects a "left" that is really on the right ([content/](content/README.md)).
- **Rides without a bus** — every tour is simulated against its real timetable in the tests, and an emulator rides a whole line with the screen off after each APK build.
- **Monorepo boundaries** — engine, storage, clients, map, UI, backend, and authoring are separate packages with clear ownership.

## How it fits together

```text
  Signed Content Packs          Catalog / Entitlement API (Fastify)
           │                              │
           ▼                              ▼
     Storage Manager  ◄──────────  HTTP clients (signature verify)
     (SQLite, packs, LRU)
           │
           ▼
  GPS · timers · focus · audio done
           │
           ▼
     ┌─────────────────┐
     │   Tour Engine   │  pure reducer → commands
     └────────┬────────┘
              │
              ▼
     UI · TTS / audio · OfflineMap (MapLibre)
```

**Content** is authored as route bundles (`manifest`, route geometry, POIs, narratives, optional audio/tiles), validated, signed, and installed as offline packs. **Runtime** feeds location and lifecycle events into the engine; the engine emits play/stop/location-mode commands. **Native turbo modules** for location/audio/TTS exist under `packages/native/` but are not the default wired path yet — the Expo modules + UI wiring layer drive the current demo.

## Repo topology

Root = Expo bare app (`App.tsx`, `app.config.ts`). `ios/` and `android/` are **generated** by `expo prebuild` (not committed).

| Package                   | Role                                                                         |
| ------------------------- | ---------------------------------------------------------------------------- |
| `packages/engine`         | Pure tour state machine, geofence pipeline, priority, audio source selection |
| `packages/storage`        | Pack download, integrity, SQLite, GTFS helpers, LRU budget                   |
| `packages/clients`        | Catalog + entitlement HTTP clients, public-key pin                           |
| `packages/crypto-service` | Ed25519 helpers for catalog verification                                     |
| `packages/backend`        | Self-hosted Fastify catalog / entitlement / moderation stubs                 |
| `packages/authoring`      | Content_Bundle schema validator + `bundle-validate` CLI                      |
| `packages/map`            | Offline MapLibre map (`OfflineMap`)                                          |
| `packages/ui`             | Screens + tour runtime wiring                                                |
| `packages/capability`     | OS capability matrix, probes, translators                                    |
| `packages/native`         | Custom turbo modules (Location / Audio / TTS) — built, not default-linked    |
| `packages/simulator`      | Deterministic ride simulator + readiness reports                             |
| `packages/branding`       | Display name, scheme, bundle IDs                                             |

Specs and design notes: [`.kiro/specs/urban-narrative-mvp/`](.kiro/specs/urban-narrative-mvp/). Day-to-day engineering context: [HANDOFF.md](HANDOFF.md).

## Built-in rides

| Line          | Ride                                     |
| ------------- | ---------------------------------------- |
| Bus 713 · 716 | Cm. Wolski ↔ Karolin (both directions)  |
| Tram 13       | Cm. Wolski → Kawęczyńska-Bazylika        |
| Tram 11       | Cm. Wolski → Sielce                      |
| Bus 180       | Wilanów ↔ PKP Powązki (both directions) |
| Bus 175       | Lotnisko Chopina → Pl. Piłsudskiego      |

## Status (honest)

Android works end to end: pick a ride, lock the phone, listen. That has been tested in emulators with Android 16 and 17, not yet on a real bus. iOS builds from the same code but has not been tested, and shows a sketch instead of the map.

The recordings use an open-source synthetic voice; [switching to ElevenLabs](tooling/voice/README.md) is one command. The texts are checked against sources but not yet signed off by a person. Some engine modes (dead reckoning, deviation, standby scheduling) are stubs, and the custom turbo modules are not the live path.

## Quick start

```sh
npm install
npx expo prebuild              # generate ios/ + android/
npm run ios                    # or: npm run android
```

**Needs:** Node 20+, Expo SDK 57 (RN 0.86), Xcode / Android Studio as usual for device builds.

Useful:

```sh
npm test
npm run simulate:180
npm run validate:packs
npm run backend:dev
```

Content authoring, permissions, and EAS profiles: see [HANDOFF.md](HANDOFF.md) and [`packages/authoring/AUTHORING.md`](packages/authoring/AUTHORING.md).

## License

**GNU Affero General Public License v3.0 or later** — [LICENSE](LICENSE), [NOTICE](NOTICE).

**Plain language:**

- You may use, study, modify, and redistribute this code under AGPL.
- If you **distribute** a binary or fork, or run a **modified network service** users interact with, you must make the corresponding source available under AGPL-compatible terms.
- **Proprietary / closed-source products cannot incorporate this codebase** without a separate license from the copyright holder.
- Private local experimentation without redistribution is generally fine; read the full license for your case.

This is **not** MIT/Apache. Not legal advice. For commercial closed-source licensing, contact the copyright holder.
