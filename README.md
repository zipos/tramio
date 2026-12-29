# Tramio 2

An app for riding Warsaw's trams and buses. It works out which one you are on, and tells short stories about what is outside the window, in Polish or English, also with the phone locked in a pocket.

This is a rewrite from first principles in Kotlin, for Android and iOS. It is a private project for its author and friends: there is no release, and before there is one its author has to talk to the people behind the live data (see [Data and licences](#data-and-licences)).

## How it thinks

The old app had a fixed list of rides, each a list of circles on a map that triggered recordings. This one has no rides and no circles.

1. **The city is a list of lines.** `tools` turns the public timetable (GTFS) into one 1.4 MB file: every way every line runs, as a path on a flat plane in metres, with the time a normal run needs to each stop.
2. **Which vehicle are you in?** Two kinds of evidence are weighed as probabilities. Company: the city publishes where every tram and bus is, and only yours keeps being where you are at the same second. The road: without a network, the shape of your way and the timetable leave a few lines that would have taken you there. The app says "You are on" only when nothing else fits; you confirm with one tap.
3. **What can be told, and when?** Stories belong to places, not to lines. A route turns the city into one dimension, the timetable turns metres into seconds, and choosing stories becomes a scheduling problem: each has a span in which it makes sense, a length and a worth, and only one can be told at a time. The best line-up is found exactly, and again when the ride drifts from the plan. The side of the street follows from geometry, so "On your left" is right in both directions.
4. **Where are you now?** One number: metres along the route. Without GPS it goes on by the timetable for a while.

5. **What does this rider want to hear?** Every story has one or two topics, which can be switched off, and a slider sets how much silence there is between stories. Fewer stories are better ones, because the programme then has room only for those worth most. A story also belongs to a strand of the city's past or present, and each further one of the same strand is worth a little less: Warsaw has enough war memorials to fill any ride with nothing else.

All of this is `core`: plain Kotlin without a screen, a clock or a sound. Positions and time go in, "tell this now" comes out, so a ride of an hour is a test of a few milliseconds.

## Where things are

| Folder       | What                                                                                                                                                                  |
| ------------ | --------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `core`       | Geometry, the network, the recogniser, the programme, the ride. Multiplatform, no dependencies on a platform.                                                          |
| `app`        | The model and the whole interface in Compose Multiplatform. `androidMain` and `iosMain` hold what a phone has to do itself: positions, sound, the lock screen.         |
| `androidApp` | The Android package: manifest, icon, content.                                                                                                                         |
| `iosApp`     | The iOS project (made by xcodegen) and its ride in the simulator.                                                                                                     |
| `tools`      | Runs on a laptop: imports the timetable, assembles the content, simulates rides all over the city.                                                                     |
| `content`    | The network, the stories (text with sources, recordings, photos) and the [offline map](content/map/README.md).                                                         |
| `tooling`    | Recording the stories, and a ride on an Android emulator.                                                                                                             |

## Working on it

You need a JDK 25. Android builds need the Android SDK, iOS builds a Mac with Xcode and xcodegen.

```sh
./gradlew :core:jvmTest :tools:test :app:desktopTest   # all tests, half a minute
./gradlew :tools:run --args="ride 716"                 # what line 716 tells, and when
./gradlew :tools:run --args="simulate 300"             # how fast and how well vehicles are recognised
./gradlew :app:preview --args="build/preview"          # every screen as a picture, without a phone
./gradlew :app:preview --args="build/preview riding android"   # some of them, in Android's look

./gradlew :androidApp:assembleRelease -Pabi=arm64-v8a
cd iosApp && xcodegen generate && open Tramio.xcodeproj
```

Every push to `kotlin` runs the tests, builds both apps, rides bus 716 on two Android emulators with the screen off, a phone call and a press on the headphones' button, and rides tram 13 in the iPhone simulator. The APKs and the screenshots are kept with each [run](https://github.com/zipos/tramio/actions).

### A map of the code

[Graphify](https://github.com/Graphify-Labs/graphify) draws which part of the code uses which, and answers questions about it. It is not part of the build and changes nothing here:

```sh
uvx --from graphifyy graphify update .             # writes graphify-out/, with graph.html to look at
uvx --from graphifyy graphify callers Ride.onFix  # who calls it, with file and line
```

This runs on your machine without an AI model. Its Kotlin parser does not know all of today's Kotlin: `Programme`, `AppModel`, `CityMap`, `Pages` and a few more are read only in part, so a missing link there means nothing.

### Two looks

The screens, their order and their words are the same on every phone. How they look, move and answer a finger is behind one interface, [`Look`](app/src/commonMain/kotlin/app/tramio/ui/Look.kt): `AppleLook` on an iPhone, `MaterialLook` (Material 3 Expressive, in the colours of the rider's wallpaper) on Android. Lines keep the city's own colours in both: trams, fast and express buses are red, ordinary buses purple, suburban ones green, local ones blue and night buses black.

### A new timetable

The network file covers about a month and says until when. Rides keep working after that, but offline recognition gets worse and diversions go out of date.

```sh
curl -Lo warsaw.zip https://mkuran.pl/gtfs/warsaw.zip
./gradlew :tools:run --args="network warsaw.zip" && ./gradlew :tools:test
```

### A new story

One folder in `content/stories`: `story.json` with its topics and strand, the Wikipedia article for whoever wants to read on, the place, how far away it can be told (`reachM`), whether a rider can find it by "on your left" (`pointsAt`), both texts and a source for every claim. A text must be true for any line that passes, in either direction. Places worth adding next, checked but not written yet, are in [`docs/next-places.md`](docs/next-places.md). `{1944|nineteen forty-four}` shows the first half and speaks the second. Then:

```sh
uv run --with supertonic --with soundfile tooling/record.py   # records what changed, listens back
./gradlew :tools:test                                         # refuses texts and recordings that differ
```

Photos sit next to it as `photo.webp` and `then.webp` (an old one), described in `photo.json` with author, licence and source. Only free licences.

**The voice is synthetic**, and the app says so. The facts were checked against the sources named in each file by a machine, not by a person.

## Data and licences

Code: [AGPL-3.0-or-later](LICENSE). Everything else is in [NOTICE](NOTICE). Two duties to keep in mind when changing the interface:

- Live positions come from [zbiorkom.live](https://zbiorkom.live). [Its terms](https://api.zbiorkom.live/api6-open/license) ask for "Data: zbiorkom.live" with a link, visible the whole time next to the data, no advertising or paywall beside it, and permission for anything commercial or advertised. The app asks only while it looks for your line, and only for a square of town a few kilometres wide.
- "© OpenStreetMap" stays on the map.
