# Offline map of the tour corridors

Bundled into the app by `plugins/withOfflineMap.js` and drawn by `packages/map`.

| File                             | Source                                                                                                                                                         | Licence                      |
| -------------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------- | ---------------------------- |
| `warsaw.pmtiles`                 | [Protomaps](https://protomaps.com) daily build of 2026-12-28, zoom 0-15, cut to about 1.2 km around every route in `content/routes`                            | OpenStreetMap data, ODbL 1.0 |
| `style-light.json`, `style-dark.json` | `node tooling/map/build-style.mjs`, based on [@protomaps/basemaps](https://github.com/protomaps/basemaps)                                                  | BSD-3-Clause                 |
| `fonts/`                         | Noto Sans glyphs from [protomaps/basemaps-assets](https://github.com/protomaps/basemaps-assets), Latin and punctuation ranges only                             | OFL 1.1 (`fonts/OFL.txt`)    |

The app shows "© OpenStreetMap" on every map, as the ODbL requires.

## Refreshing the tiles

Install [go-pmtiles](https://github.com/protomaps/go-pmtiles), then:

```sh
node tooling/map/corridor.mjs /tmp/corridor.geojson
pmtiles extract https://build.protomaps.com/<yyyymmdd>.pmtiles assets/map/warsaw.pmtiles \
  --region=/tmp/corridor.geojson --maxzoom=15
```

Do this after adding a route outside the current corridor.
