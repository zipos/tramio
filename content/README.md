# Embedded tours

Each folder in `routes/` is one tour that ships inside the app.

| File         | Written by                         | Holds                                                       |
| ------------ | ---------------------------------- | ----------------------------------------------------------- |
| `route.json` | `tooling/content/extract-gtfs.mjs` | Stops, timings and road or track geometry from the ZTM feed |
| `tour.json`  | author                             | Points of interest, narration in Polish and English, claims |
| `voice.json` | `tooling/voice/render.py`          | Length, voice and text fingerprint of every recording       |

`node tooling/content/check.mjs <routeId>` prints the timeline and every problem. A tour must have zero errors.

From text to app:

1. Edit `tour.json`, then `npm run content:check`.
2. `python3 tooling/voice/render.py` records what changed ([voices and keys](../tooling/voice/README.md)).
3. `npm run content:build` writes `packages/ui/src/routes/generated`, which the app imports.
4. `npx jest --selectProjects @tramio/ui` rides every tour against its timetable.

A new line starts in `tooling/content/routes.config.mjs`; `extract-gtfs.mjs` then pulls its stops and geometry from the ZTM feed.

## tour.json

```jsonc
{
  "id": "warsaw-bus-713-716-west",
  "version": "1.0.0",
  "title": { "pl": "…", "en": "…" }, // line and character of the ride, under 40 characters
  "subtitle": { "pl": "Cm. Wolski → Karolin", "en": "Cm. Wolski → Karolin" },
  "description": { "pl": "…", "en": "…" }, // one or two sentences for the route card
  "notice": { "pl": "…", "en": "…" }, // optional: a diversion and its dates, shown before the ride
  "pois": [
    {
      "id": "poi-reduta-wolska",
      "label": { "pl": "…", "en": "…" }, // short name shown on the map and as "next"
      "category": "landmark", // landmark | architectural-detail | trivia
      "priority": 80, // 0-100
      "tone": "standard", // memorial for mass death, cemeteries, war crimes
      "triggerAlongM": 640, // metres along the route where the voice should start
      "cues": [{ "side": "right", "lat": 52.0, "lon": 21.0, "what": "the church" }],
      "narratives": { "pl": "…", "en": "…" },
      "claims": [
        {
          "id": "…",
          "text": "…",
          "verdict": "confirmed",
          "sourceUrl": "https://…",
          "checkedAt": "2026-12-28",
        },
      ],
    },
  ],
}
```

- **Left and right.** Every "on your left" or "po prawej" needs a matching `cues` entry with the real coordinates of the thing. The checker works out the side from the route geometry and rejects a wrong one. Use `node tooling/content/landmarks.mjs <routeId> --at <lat> <lon>` to look it up. Never use compass directions in the narration.
- **Trigger.** The voice starts about 30 m before `triggerAlongM`. Put it 100-200 m before the thing comes level with the vehicle, so the sentence that points at it is spoken while it is visible. Triggers must be at least 160 m apart.
- **Numbers.** Nothing the voice says may contain digits. Write `{1944|nineteen forty-four}` or `{1944|tysiąc dziewięćset czterdziestym czwartym}`: the first half is shown, the second is spoken. Get the Polish case endings right.
- **Length.** 10-28 seconds spoken. Polish runs about 12 characters a second, English about 15.

## Voice

Write for a person sitting on a city bus or tram with headphones on, who can look out of the window but not at the screen.

- Start with the thing itself. One idea per segment.
- Dry, precise, a little wry. No brochure words ("unique", "must-see", "charming", "vibrant"), no exclamation marks, no rhetorical questions.
- Prefer the detail that explains what the rider is looking at right now over general history.
- No statistics as flavour, no opening hours, no ticket prices, nothing that goes stale within a year.
- Never talk about the app.
- Polish and English are written separately, not translated word for word. English explains what a local already knows and gives the meaning of a Polish name once.
- `memorial` tone: plain statements, names and numbers where sourced, no wit, no adjectives doing emotional work.

## Facts

Every checkable statement in the narration is a claim with a source someone has opened and read. If a fact cannot be confirmed, it leaves the narration. Good sources: city and ZTM pages, Warsaw district pages, museum and institution sites, Polish and English Wikipedia (follow it to the cited source when the claim is surprising), 1944.pl, warszawa.pl, sztuka.net, Dziedzictwo/zabytek.pl. The human sign-off described in `packages/authoring/AUTHORING.md` is separate and still required for a store release.
