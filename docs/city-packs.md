# City packs: an app with no city in it (29 December 2026)

**In short:** the app that ships will hold nothing about Warsaw. A city becomes a pack that the app downloads from a server. The code is close to that already: all content comes through one function, `Phone.content(path)`, and what the code assumes about Warsaw fits in one small table. Nothing below is built yet.

## 1. What is in the app today

| Part | MB | Belongs in |
|---|---|---|
| Photos of the stories | 32.2 | pack |
| Map tiles | 22.7 | pack |
| Polish recordings | 18.5 | pack |
| English recordings | 16.5 | pack |
| Lines, stops and timetable | 1.5 | pack |
| Texts and sources of the stories | 0.2 | pack |
| Map letters and styles, "on the left", "on the right" | 1.7 | app |
| The app itself | 53 | app |

36 of those last 53 MB are code that R8 has never shrunk.

## 2. What a pack holds

The files that exist now (`network.bin`, `library.json`, `stories/`, the map tiles) and a new `city.json`. It says what the code takes for granted today:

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

- **Plain files on a web server.** A signed list names every file with its size and hash. The app checks both, resumes a broken download and fetches only what has changed.
- **First start:** the app offers the nearest city and downloads its base: map, lines and texts, 24 MB.
- **Start of a ride:** the recordings and photos of that ride, about 4 MB in one language. They have to be on the phone early, because a ride goes on in a pocket and through dead spots.
- **Whole city for offline use:** another 51 MB in one language.

## 4. What it gives besides a smaller app

- **A new timetable without a new app.** `content/network.bin` ends on 7 January 2027. Today the only cure is another build.
- **New and corrected stories the same day.**
- **A second city** without touching the code, where its live data can be read in the same way.

## 5. Order of work

1. `city.json`, and code that reads it, with the content still inside the app. No test should change its result.
2. `Phone.content` looks in a folder on the phone first. On Android the map no longer has to be copied out of the app.
3. Download, check, resume, remove, and the screen for the first start.
4. The content leaves the package. CI builds the app and the pack separately and tests the app with a small made-up city.
5. R8.

## 6. Open

- **Where the content lives.** It sits in this public repository, next to the code. A pack could be built from a repository of its own.
- **Live positions.** Every phone asks zbiorkom.live by itself, under [terms](https://api.zbiorkom.live/api6-open/license) for small projects among friends. A wider release needs its author's yes, or [the city's own data](https://api.um.warszawa.pl/), which needs a key and must not be overloaded, so it would have to go through our server.
