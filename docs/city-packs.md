# City packs: an app with no city in it (30 December 2026)

**In short:** built with `-Pserver=<address>`, the Android app holds none of Warsaw's content and downloads it from a server. That works since 0.4.0. What is left is in the code: it still takes some things about Warsaw for granted, listed in section 2. Without `-Pserver`, and on the iPhone, the city is still inside the app.

```sh
./gradlew :tools:assemblePack        # build/pack/warsaw: the list and the files
./gradlew :androidApp:assembleRelease -Pabi=arm64-v8a -Pserver=https://example.org/warsaw
```

Any web server that can hand out parts of a file will do. [`tooling/nginx.conf`](../tooling/nginx.conf) is the one CI rides against.

It must not stand in the phone's own network, though. From Android 17 on, apps do not reach their neighbours there without a permission of its own (`ACCESS_LOCAL_NETWORK`), and a blocked connection simply gets no answer. A server behind a VPN is fine: there Android counts only the phone's own address as local (`getEffectiveLocalPrefixes` in its `ConnectivityService`).

## 1. What belongs where

| Part | MB | Belongs in |
|---|---|---|
| Photos of the stories | 35.1 | pack |
| Map tiles | 22.7 | pack |
| Recordings in both languages | 42.3 | pack |
| Lines, stops and timetable | 1.5 | pack |
| Texts and sources of the stories | 0.2 | pack |
| Map letters and styles, "on the left", "on the right" | 1.7 | app |

The app itself was another 53 MB until R8 threw out the code that is never called, and the map engine went into the APK compressed.

## 2. What a pack holds

The network (`network.bin`), the stories (`library.json`, `stories/`) and the map tiles. Still missing is a `city.json` with what the code takes for granted today:

| In `city.json` | Today in |
|---|---|
| The clock: offset and summer time | `WarsawTime.kt` |
| The middle of the flat plane that all distances are measured on | `LAT0`, `LON0` in `Geo.kt` |
| The edges of the map and the name of its file | `CityMap.kt` |
| Which numbers are which sort of line, and their colours | `Service.of` in `Network.kt`, the colours in `Theme.kt` |
| Where live positions come from, and the credit beside them | `Zbiorkom` in `Vehicle.kt`, `AppModel.kt`, `Root.kt`; `Strings.kt` |
| Headsigns of vehicles on their way to the depot | "Zjazd" in `Pages.kt` |
| Credits for the timetable | `Sources` in `Pages.kt` |
| Which strands of stories crowd each other out | `family` in `Programme.kt` |

The twelve topics are not Warsaw's. They stay in the app.

## 3. How it gets onto the phone

- **Plain files on a web server.** `pack-1.json` lists every file with its size and a name made of its SHA-256. The app checks what it gets against the name, and never fetches a file twice. A changed file has a new name, so a server or a cache in between can keep everything for ever but the list. The 1 is the format: it rises when an older app could not read the files.
- **First start:** the lines and the list of stories, 0.6 MB. Without a network the app says so and goes on by itself when there is one.
- **Start of a ride:** all recordings of that route in the rider's language, those that come first at first. They have to be on the phone early, because a ride goes on in a pocket and through dead spots. A story whose recording has not come yet is not told, and another one takes its turn.
- **The map** comes tile by tile from the server until the whole of it is on the phone. Photos come when they are first seen.
- **The whole city:** 85 MB in one language. Over Wi-Fi it comes by itself, over mobile data only if the rider presses the button in the settings. There it can also be switched off and removed.
- **A newer pack** is noticed when the app is opened, at most every three hours. Its lines and texts are fetched beside the old ones, and the app changes over without a restart, as soon as it is back at looking for a line and tells no story; never during a ride.

All of this is one class, [`Store`](../app/src/commonMain/kotlin/app/tramio/platform/Store.kt), with [its tests](../app/src/desktopTest/kotlin/app/tramio/StoreTest.kt). The list is not signed: https and the hashes say that a file is the server's, not that the server is honest.

## 4. What it gives besides a smaller app

- **A new timetable without a new app.** `content/network.bin` ends on 28 January 2027, and the diversions in it end on the 7th.
- **New and corrected stories the same day.**
- **A second city** without touching the code, where its live data can be read in the same way.

## 5. Order of work

1. ~~Download, check, remove, and the screen for the first start.~~ Done.
2. ~~The content leaves the Android package, and R8 shrinks the rest.~~ Done.
3. `city.json`, and code that reads it. No test should change its result.
4. The same for the iPhone. `IosPhone` lacks only `download` and `net`.
5. Taking up a broken download where it stopped. Only the map is large enough to be worth it.

## 6. Open

- **Where the content lives.** It sits in this public repository, next to the code. A pack could be built from a repository of its own.
- **Live positions.** Every phone asks zbiorkom.live by itself, under [terms](https://api.zbiorkom.live/api6-open/license) for small projects among friends. A wider release needs its author's yes, or [the city's own data](https://api.um.warszawa.pl/), which needs a key and must not be overloaded, so it would have to go through our server.
