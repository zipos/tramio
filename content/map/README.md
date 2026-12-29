# The offline map of Warsaw

| File                                   | What                                                    | Size    |
| -------------------------------------- | ------------------------------------------------------- | ------- |
| `warsaw.pmtiles`                       | Vector tiles, zoom 9-14, box 20.80,52.08,21.30,52.38    | 22.7 MB |
| `style-light.json`, `style-dark.json`  | MapLibre styles, the same layers in two sets of colours | 17 kB   |
| `fonts/Inter-Medium`, `Inter-SemiBold` | Letters as MapLibre wants them, 8 ranges each           | 1.6 MB  |
| `build-map.mjs`                        | Makes all of the above                                  |         |

## Using it in the app

1. Copy `warsaw.pmtiles` out of the app package to a normal file. MapLibre on Android aborts on
   `pmtiles://asset://`.
2. Read the style and replace two placeholders:
   - `{{tiles}}` with `pmtiles://file://` and the absolute path, so three slashes in a row:
     `pmtiles://file:///data/.../warsaw.pmtiles`
   - `{{glyphs}}` with the address of `fonts/` without a slash at the end, for example
     `file:///data/.../fonts`. The style asks for `Inter-Medium/0-255.pbf` and so on below it.
3. Put the route line, vehicles and pins **below the layer `labels-start`**
   (`addLayerBelow(layer, "labels-start")`, on iOS `insertLayer(_:below:)`). It draws nothing. Street names
   stay readable above the route. To let a pin push names out of its way instead, add it as a symbol
   layer on top of everything with `icon-allow-overlap: true`.
4. Limit the camera to zoom 10-18 and to the box above. Below zoom 9 there are no tiles. Above 14 the
   tiles are enlarged and stay sharp. Outside the box the map is empty land.
5. Show "© OpenStreetMap" on the map, linked to <https://www.openstreetmap.org/copyright>.

The app's own map labels must use `Inter-Medium` or `Inter-SemiBold` as `text-font`, and only letters
from the ranges in `fonts/` (Latin with Polish, Greek, Cyrillic, punctuation, arrows). One missing range
leaves a whole tile blank.

What appears when: districts 10.5-13.5, main street names from 13, park names from 13, stations and
quarters from 13.5, side street names from 14.5, buildings fading in from 14.4 to 14.9, tram tracks
from 11.

## Rebuilding

You need Node 26 and [go-pmtiles](https://github.com/protomaps/go-pmtiles) 1.31. The newest daily build
is listed on <https://maps.protomaps.com/builds/>. This one is `20261228`.

```sh
pmtiles extract https://build.protomaps.com/20261228.pmtiles /var/tmp/extract.pmtiles \
  --bbox=20.80,52.08,21.30,52.38 --minzoom=8 --maxzoom=15      # 68 MB
node build-map.mjs tiles /var/tmp/extract.pmtiles               # about a minute

# Inter-Medium.ttf and Inter-SemiBold.ttf from extras/ttf in Inter-4.1.zip,
# https://github.com/rsms/inter/releases/tag/v4.1
node build-map.mjs fonts <folder with the two files>

node build-map.mjs styles
node build-map.mjs check
npx -p @maplibre/maplibre-gl-style-spec gl-style-validate style-light.json   # and style-dark.json
```

`check` fails if a label uses a letter that `fonts/` lacks, or if a layer finds nothing in the tiles.
Run it after every rebuild. Colours are in `PALETTES`, road widths in `WIDTHS`; after a change there only
`styles` has to run again.

## How the tiles differ from Protomaps

The plain extract is 68 MB to zoom 15, or 31 MB to zoom 14 without many of the footpaths,
service roads and small buildings. `build-map.mjs tiles`

- redraws zoom 15 as zoom 14, so all the detail is there in a quarter of the tiles,
- drops what the styles never draw: foreign names, trees, shops, addresses, pavements, parking aisles,
- borrows side streets, tram tracks and stations from deeper tiles for zoom 11-13, where Protomaps leaves
  the centre almost empty,
- marks the 18 districts (`places`, `kind: district`) and tells metro from railway stations
  (`pois`, `kind: metro` or `train`). The metro list is in the script: add a station when one opens.

## Looking at it without a phone

`@maplibre/maplibre-gl-native` 6.5.0-pre.1 renders these files to a picture on the laptop, and opens
`pmtiles://file://` itself. It is built for Ubuntu 24.04: on Arch, unpack `libicu74` and `libpng16-16t64`
from there and point `LD_LIBRARY_PATH` at them.

## Licences

- Map data © OpenStreetMap contributors, [ODbL 1.0](https://opendatacommons.org/licenses/odbl/1-0/),
  by way of the [Protomaps](https://protomaps.com) basemap. `warsaw.pmtiles` is a database made from it
  and is under the ODbL too.
- Inter © The Inter Project Authors, SIL Open Font License 1.1, text in `fonts/OFL.txt`. The `.pbf` files
  are a conversion of the font and are under the same licence.
- The styles and the script are part of Tramio.
