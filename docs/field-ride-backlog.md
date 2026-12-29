# Field ride backlog (Warsaw Bus 180)

Captured from the first physical ride notes (embassy corridor / Plac na Rozdrożu) and the 2026-08-02 product synthesis. This file is the durable parking lot so later work is not lost when context is spent on the current focus.

## Current focus (do now)

Ride the built-in tours with the phone locked and note what is not visible from the window. Everything below that was done on 2026-12-28 is marked.

Done on 2026-12-28: recorded voices in both languages (synthetic, ElevenLabs is one command away), real offline map, ZTM shapes and timetables, texts between stops on Aleje Ujazdowskie, southbound 180, map-first ride screen, preview at home.

## Deferred — preserve entirely

### Voice / TTS quality

- Shipping voice is OS `expo-speech` (AVSpeech / Android TTS), **not** on-device foundation models.
- Dry robotic English; Polish names sound like gibberish on English TTS.
- Pre-rendered pack audio path already exists (`selectAudioSource` → `ExpoAudioPlaybackAdapter`); bake cloud voices into packs at authoring time (offline-first — do **not** stream TTS during rides).
- ElevenLabs ballpark (2026): Multilingual ≈ $0.10/1k chars, Flash/Turbo ≈ $0.05/1k; Creator ~$22/mo, Pro ~$99/mo. Full EN+PL 180 re-render is a few dollars if baked infrequently.
- Near-term: voice bake-off (3–5 voices × hard Polish name samples) → pick default → LUFS-normalise (~−16) AAC/Opus into pack.
- Add pronunciation glossary / phonetic rewrites for Polish toponyms when using EN narration.

### Playback edge cases (2026-12-28)

- Unplugging headphones pauses the story that is playing until they are back. If they come out between two stories, the next one still plays on the phone speaker.
- Swiping Tramio away from recents, or "Clear all", ends the ride without a word: the runtime lives in the React tree (`useTourEngine.ts`). Locking the phone and the Home button are fine. Fix: keep the runtime at module scope and restore the ride screen on mount.
- A ride ends by itself only at the last stop. A rider who gets off early, stays on past the end or goes straight down into the metro has to press End. Later: end it after about 5 quiet minutes more than 250 m from the route, and only once the rider has travelled along it. Ending too early on a diversion would be worse than ending late.
- The location service starts once the notification permission dialog is answered. A rider who ignores that dialog and locks the phone hears nothing.
- Positions come from Google Play services only. A phone without them gets no fixes.
- Only one story waits in the queue. If a third place comes up before the first story ends, the middle one is skipped. The built-in tours are spaced so this needs about 58 km/h. A story caught up after a GPS gap starts late, so it can push out the next but one: on 713/716 east the goods station can cost Terpentyna.
- Both 180 tours follow the diversion of 4 December 2026 to 6 January 2027. What to change back is in `content/routes/warsaw-bus-180-north/regular-alignment.json`.

### Trigger model / content density

- Engine is geofence POIs, not stop-only — but Aleje Ujazdowskie felt like ~400 m of embassy silence between stop-tied cues.
- Author **corridor POIs** with look-ahead (trigger slightly before landmark enters view; budget from speed × speak duration — see `packages/authoring/AUTHORING.md`).
- Stops = interchange / alight activity; mid-block architecture = first-class POIs.
- GTFS `shapes.txt` + `scheduledOffsetSec` still TODO (`packages/storage/src/gtfs/` parser exists). GTFS helps dead-reckoning / desync, not as the sole “interesting building” trigger.
- Enable `directionFilter` on 180 only after field/sim data shows safe tolerance.
- Author southbound 180 as separate bundle (opposite kerb flips L/R cues).

### Map / UI

- Map **is already in the plan**: MapLibre offline (`packages/map`), task 10.1 done; 10.2–10.3 attribution open.
- HANDOFF: real corridor `.pbf` tiles; render typed but unused `route` / `pois` / `userPosition` overlays; OSM attribution.
- Playback UI still thin (captions, speed, next-POI chip, banners). Make active ride map-first and glanceable.
- Deeper topic drill-down: prefer offline second narrative layer / existing `token_unlock` tier before live LLM chat mid-tour (conflicts with offline + heat + cost). Wi‑Fi “explore later” LLM is fine later.
- Live Activities: capability flag only; implement after playback UI is informative; Android → rich notification fallback.

### Heat / battery / storage (beyond current location work)

- Diagnose **database error after closing app** — user mentioned a screenshot; still needed. Suspects: SQLite open/close, pack integrity, `documentDirectory`, background task teardown.
- After adaptive location lands: profile remaining drain (map render while backgrounded, FGS notification, keep-awake policy).

### Naming / modality

- Spec already = buses + trams; shipped content = bus 180; name “Tramio” is the brand constraint.
- Rename via `packages/branding` when shortlist ready: transit-spirited, mode-agnostic (lines / rides / city past the window), not rails-only.
- Engine is GPS-agnostic — Uber/car corridor packs are a later catalog framing, not the lead story. Lead with public transit.

### Interests / verbosity / onboarding

- Schema categories today: `landmark` | `architectural-detail` | `trivia`. No onboarding.
- Extend interest tags (e.g. history, politics/embassies, infrastructure) + density knob (`sparse` / `standard` / `dense`) filtered at tour start.
- Onboarding = one anonymous screen (Device_Id model); no account required.

### Quality POI generation at city scale

- Six-stage authoring + fact-check gate exists because early AI drafts shipped factual errors (ghetto wall, palm leaves, unbuilt metro).
- Free 24/7 Hermes / NVIDIA NIM agents: **Stage 2 draft only** (`verdict: unchecked`). Stages 3–4 independent fact-check + human `approved` remain the ship gate (`bundle-validate --strict`).
- First unknown-city dogfood after Warsaw feels right: London or Stockholm.

### Already in engineering HANDOFF (keep aligned)

See [HANDOFF.md](../HANDOFF.md) “Suggested Next Steps”: full-route field calibration, directionFilter, GTFS ingest, southbound bundle, tiles, map overlays, attribution, pre-rendered audio bake, high-accuracy indicator UI, deviation prompt UI, remaining property tests, entitlement-aware filtering.

## Sequencing reminder (after current focus)

1. DB-on-close fix from screenshot
2. Interest tags + density + onboarding
3. Rename when shortlist ready
4. Draft agent behind fact-check gate → London/Stockholm
5. Live Activities
6. LLM drill-down / car corridor mode

## Source notes (essence)

> Audio dry/robotic; PL names gibberish — need alternative voices / ElevenLabs pricing.  
> 400 m embassy road silence → stop-triggered audio only makes sense for interchanges; interesting mid-route things should fire just before they happen; mind GTFS delay.  
> UI must be useful: free map + deeper LLM drill-down later; Live Activities on both platforms.  
> Device heats, drains battery; DB error after close (screenshot).  
> “Tramio” too tram-narrow — buses dominate interesting routes; narration should work in a car too; rename keeping public-transit spirit.  
> Verbosity/POI density tweakable via interests (history, politics, infrastructure) as onboarding.  
> Quality POI pipeline now — Hermes on free models 24/7 as draft strategy; build cities without knowing them; first unknown city London or Stockholm.
