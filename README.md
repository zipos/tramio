<div align="center">

# 🚋 Tramio

### Your bus is the tour bus.

**A few-złoty transit ticket. A 150 PLN sightseeing bus. Same streets.**<br>
Tramio turns ordinary city buses and trams into GPS-narrated audio tours, offline too.

[![License: AGPL-3.0](https://img.shields.io/badge/license-AGPL--3.0-blue.svg)](LICENSE)
![Kotlin 2.5](https://img.shields.io/badge/Kotlin-2.5-7F52FF?logo=kotlin&logoColor=white)
![Compose Multiplatform 1.13](https://img.shields.io/badge/Compose-Multiplatform%201.13-4285F4?logo=jetpackcompose&logoColor=white)
![Android 10 and later](https://img.shields.io/badge/Android-10%2B-3DDC84?logo=android&logoColor=white)
![iOS 15.5 and later](https://img.shields.io/badge/iOS-15.5%2B-000000?logo=apple&logoColor=white)
![Offline first](https://img.shields.io/badge/offline-first-2ea44f)

[Install](#install) · [How it thinks](#how-it-thinks) · [How a story sounds](docs/stories.md) · [Platform plan](docs/platform-plan.md) · [The first version](https://github.com/zipos/tramio/tree/mvp)

</div>

---

You board a real tram or bus in Warsaw. The app works out which one it is, you confirm with one tap and put the phone away. When something worth knowing comes up outside the window, a voice tells you about it in a few sentences, in Polish or English, also with the screen locked. Then it is quiet again.

> Test builds for its author and friends, numbered 0.x. Before there is more than that, its author has to talk to the people behind the live data (see [Data and licences](#data-and-licences)). The code is open under strong copyleft, **[AGPL-3.0-or-later](LICENSE)**.

## Install

Both apps are on the [releases page](https://github.com/zipos/tramio/releases), marked as pre-releases. Neither is in a store.

| Phone                      | With                                                                                                                                                | Updates                               |
| -------------------------- | --------------------------------------------------------------------------------------------------------------------------------------------------- | ------------------------------------- |
| Android 10 and later       | **[Obtainium](docs/install.md#android-with-obtainium)**: add `https://github.com/zipos/tramio` and switch on “Include prereleases”                   | By itself                             |
| iPhone, iOS 15.5 and later | **[AltStore](docs/install.md#iphone-with-altstore)**, or [iloader](docs/install.md#iphone-with-iloader-while-altstore-is-broken) while its sign-in is broken | From a computer, renewed every 7 days |

[The guide](docs/install.md) has every step, and what to remove first if you had an older build.

## Why this is interesting

Most “tour apps” are map pins plus a media player. Tramio has no list of tours and no circles on a map that trigger recordings:

- **It knows what you are riding.** Every line in the city, recognised from your way through it and from where the city's vehicles are right now. Without a network the timetable has to do.
- **Stories belong to places, not to lines.** Whatever passes a place can tell about it, in either direction, and “on your left” follows from geometry.
- **Choosing what to tell is a scheduling problem, and it is solved exactly.** Each story has a span in which it makes sense, a length and a worth. The best line-up is found for the whole ride, and again whenever the ride drifts from the plan.
- **The voice is on time.** It begins by the real seconds left to the place at the speed you are going, waits at a red light, and drops a story once its place is out of view. `timing` measures that on pretended daytime rides all over the city, and on recorded positions of real buses.
- **An hour's ride is a test of a few milliseconds.** The core has no screen, clock or sound: positions and time go in, “tell this now” comes out.

## How it fits together

```text
   City timetable (GTFS)            Stories: place, texts, sources, voice, photos
            │  tools                              │  tools
            ▼                                     ▼
       network.bin                      library.json, recordings
            └──────────────────┬──────────────────┘
                               ▼
   GPS ──────────►  Recogniser: which line?  ◄────── live vehicles (zbiorkom.live)
                               │  one tap
                               ▼
                    Programme: what, and when?  ◄─── your topics, how much silence
                               │
                               ▼
   GPS ──────────►  Ride: metres along the route ──► "tell this now"
                               │
                               ▼
            App (Compose Multiplatform): Apple look · Material look
              voice · lock screen · headphones · offline map (MapLibre)
```

## How it thinks

1. **The city is a list of lines.** `tools` turns the public timetable into one 1.4 MB file: every way every line runs, as a path on a flat plane in metres, with the time a normal run needs to each stop.
2. **Which vehicle are you in?** Two kinds of evidence are weighed as probabilities. Company: the city publishes where every tram and bus is, and only yours keeps being where you are at the same second. The road: without a network, the shape of your way and the timetable leave a few lines that would have taken you there. The app says “You are on” only when nothing else fits.
3. **What can be told, and when?** A route turns the city into one dimension, the timetable turns metres into seconds, minding that buses stand at stops and are twice as fast in between. Only one story can be told at a time, and there must be silence after it. Where places crowd, some are left out and the others are told where they stand.
4. **Where are you now?** One number: metres along the route. Without GPS it goes on by the timetable for a while.
5. **What does this rider want to hear?** Every story has one or two topics, which can be switched off, and a slider sets how much silence there is between stories. Fewer stories are better ones, because the plan then has room only for those worth most.

## Repo topology

| Folder       | Role                                                                                                                                                          |
| ------------ | ------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `core`       | Geometry, the network, the recogniser, the programme, the ride. Plain multiplatform Kotlin.                                                                   |
| `app`        | The model and the whole interface in Compose Multiplatform. `androidMain` and `iosMain` hold what a phone has to do itself: positions, sound, the lock screen. |
| `androidApp` | The Android package: manifest, icon, content.                                                                                                                 |
| `iosApp`     | The iOS project (made by xcodegen) and its ride in the simulator.                                                                                             |
| `tools`      | Runs on a laptop: imports the timetable, assembles the content, simulates rides all over the city.                                                            |
| `content`    | The network, the stories (texts with sources, recordings, photos) and the [offline map](content/map/README.md).                                               |
| `tooling`    | Recording the stories and the positions of real buses, small pictures for the map, a ride on an Android emulator, and the entry for AltStore.                  |
| `docs`       | [Installing](docs/install.md), [How a story sounds](docs/stories.md), [places to add](docs/next-places.md), the [platform plan](docs/platform-plan.md), [city packs](docs/city-packs.md), licences. |
| `design`     | Logo prototypes.                                                                                                                                              |

**Two looks.** The screens, their order and their words are the same on every phone. How they look, move and answer a finger is behind one interface, [`Look`](app/src/commonMain/kotlin/app/tramio/ui/Look.kt): `AppleLook` on an iPhone, `MaterialLook` (Material 3, in the colours of the rider's wallpaper) on Android. Lines keep the city's own colours in both: trams, fast and express buses are red, ordinary buses purple, suburban ones green, local ones blue and night buses black.

## Status (honest)

**Works:** recognising your line, a whole ride with the screen off, calls and headphone buttons, a map of every place with its story to read and hear without a ride, topics and the slider, both looks, offline map. The Android app can carry its city or [download it](docs/city-packs.md). Every push to `main` runs the tests, builds both apps, rides bus 716 on two Android emulators and tram 13 in the iPhone simulator.

**Does not, or not yet:** the iPhone app has only ever run in the simulator, and its builds are not signed: AltStore or iloader does that. The voice is synthetic, and the app says so. The facts were checked against the sources named in each file by a machine, not by a person. More than half of the stories are in the centre, so on every second ride of 25 minutes across the city there is nothing to hear yet. It is one city, and its timetable covers about a month: rides keep working after that, but offline recognition gets worse and diversions go out of date. The released Android app gets the city from one small server at the author's home.

## Quick start

**Needs:** JDK 25. Android builds need the Android SDK, iOS builds a Mac with Xcode and xcodegen.

```sh
./gradlew :core:jvmTest :tools:test :app:desktopTest   # all tests, half a minute
./gradlew :tools:run --args="ride 716"                 # what line 716 tells, and when
./gradlew :tools:run --args="timing"                   # how early or late the voice is, all over the city
./gradlew :tools:run --args="timing needed"            # the same for a phone in a pocket, asked for a position only when a story needs one
./gradlew :tools:run --args="mix 25"                   # what a ride of 25 minutes tells, topic by topic
./gradlew :tools:run --args="silence 25"               # how many such rides pass nothing to tell, and where a story is missed most
./gradlew :tools:run --args="simulate 300"             # how fast and how well vehicles are recognised
./gradlew :app:preview --args="build/preview"          # every screen as a picture, without a phone
./gradlew :app:preview --args="build/preview riding android"   # some of them, in Android's look

./gradlew :androidApp:assembleRelease -Pabi=arm64-v8a  # with the city inside; -Pserver=<address> leaves it out
cd iosApp && xcodegen generate && open Tramio.xcodeproj
```

### A new story

[How a story sounds](docs/stories.md) comes first. Then one folder in `content/stories`: `story.json` with topics, the place, how far away it can be told (`reachM`), whether a rider can find it by “on your left” (`pointsAt`), what to read or watch next, both texts, and a source for every claim. A text must be true for any line that passes, in either direction. `{2018|twenty eighteen}` shows the first half and speaks the second.

```sh
uv run --with supertonic --with soundfile tooling/record.py   # records what changed, listens back
./gradlew :tools:test                                         # refuses texts and recordings that differ
```

Photos sit next to it as `photo.webp` and `then.webp` (an old one), described in `photo.json` with author, licence and source. Only free licences. `uv run --with pillow tooling/thumbs.py` makes the small square one for the map and the lists.

### A new timetable

```sh
curl -Lo warsaw.zip https://mkuran.pl/gtfs/warsaw.zip
./gradlew :tools:run --args="network warsaw.zip" && ./gradlew :tools:test
```

### A map of the code

[Graphify](https://github.com/Graphify-Labs/graphify) draws which part of the code uses which, and answers questions about it, on your machine and without an AI model. It is not part of the build and changes nothing here:

```sh
uvx --from graphifyy graphify update .             # writes graphify-out/, with graph.html to look at
uvx --from graphifyy graphify callers Ride.onFix   # who calls it, with file and line
```

Its Kotlin parser does not know all of today's Kotlin: `Programme`, `AppModel`, `CityMap`, `Pages` and a few more are read only in part, so a missing link there means nothing.

### A release

Set the version in [`version.xcconfig`](version.xcconfig), write `docs/releases/<version>.md`, and push a tag:

```sh
git tag v0.1.0 && git push origin v0.1.0
```

The tag goes through the same tests and rides as every push. When all of them are green, both apps are published as a pre-release, and [`altstore.json`](altstore.json) tells AltStore. That file must stay where it is: phones ask for it by its address.

## Data and licences

Everything that is not code is listed in [NOTICE](NOTICE). Two duties to keep in mind when changing the interface:

- Live positions come from [zbiorkom.live](https://zbiorkom.live). [Its terms](https://api.zbiorkom.live/api6-open/license) ask for “Data: zbiorkom.live” with a link, visible the whole time next to the data, no advertising or paywall beside it, and permission for anything commercial or advertised. The app asks while it looks for your line, and a few times during a ride: to find your vehicle among the others, and to see whether it has driven on without you. It asks only for a square of town a few kilometres wide.
- “© OpenStreetMap” stays on the map.

## License

**GNU Affero General Public License v3.0 or later** — [LICENSE](LICENSE), [NOTICE](NOTICE).

**Plain language:**

- You may use, study, modify, and redistribute this code under AGPL.
- If you **distribute** a binary or fork, or run a **modified network service** users interact with, you must make the corresponding source available under AGPL-compatible terms.
- **Proprietary / closed-source products cannot incorporate this codebase** without a separate license from the copyright holder.
- Private local experimentation without redistribution is generally fine; read the full license for your case.

This is **not** MIT/Apache. Not legal advice. For commercial closed-source licensing, contact the copyright holder.
