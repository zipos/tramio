#!/usr/bin/env node
// Write the offline map styles the app bundles.
//
//   node tooling/map/build-style.mjs
//
// The base is the Protomaps light and dark flavour. Three things change so the
// style works with no network: tiles and fonts come from the APK's assets, no
// layer needs the sprite sheet, and labels use the local name only.
//
// See assets/map/README.md for how the tiles and fonts were made.

import { writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { layers, namedFlavor } from '@protomaps/basemaps';
import prettier from 'prettier';

const out = join(dirname(fileURLToPath(import.meta.url)), '..', '..', 'assets', 'map');

const FONTS = { 'Noto Sans Regular': 'NotoSans-Regular', 'Noto Sans Medium': 'NotoSans-Medium' };
/** Layers that only draw sprite icons, or that mean nothing inside one city. */
const DROP = new Set(['roads_oneway', 'roads_shields', 'places_country', 'places_region']);
/** Places a rider can recognise from the window. */
const LANDMARK_KINDS = [
  'cemetery',
  'park',
  'museum',
  'station',
  'stadium',
  'theatre',
  'university',
  'hospital',
  'memorial',
  'monument',
];

/** The base style colours only some kinds and draws the rest in the colour of the land. */
const landmarkColor = ({ pois }) => [
  'match',
  ['get', 'kind'],
  ['park', 'cemetery'],
  pois.green,
  'station',
  pois.lapis,
  pois.slategray,
];

function offlineLayer(layer, flavor) {
  const { layout, ...rest } = layer;
  if (layer.type !== 'symbol') return layer;
  const { 'icon-image': _icon, ...kept } = layout;
  for (const key of Object.keys(kept)) if (key.startsWith('icon-')) delete kept[key];
  const housenumber = layer.id === 'address_label';
  return {
    ...rest,
    ...(layer.id === 'pois'
      ? {
          minzoom: 14,
          filter: ['in', ['get', 'kind'], ['literal', LANDMARK_KINDS]],
          paint: { ...rest.paint, 'text-color': landmarkColor(flavor) },
        }
      : {}),
    layout: {
      ...kept,
      'text-font': [
        layer.id.startsWith('places') ? FONTS['Noto Sans Medium'] : FONTS['Noto Sans Regular'],
      ],
      'text-field': housenumber ? kept['text-field'] : ['get', 'name'],
      ...(layer.id === 'pois' ? { 'text-offset': [0, 0], 'text-anchor': 'center' } : {}),
    },
  };
}

for (const flavor of ['light', 'dark']) {
  const style = {
    version: 8,
    name: `Tramio offline ${flavor}`,
    sources: {
      protomaps: {
        type: 'vector',
        // Unpacked from warsaw.pmtiles by plugins/withOfflineMap.js.
        tiles: ['asset://map/tiles/{z}/{x}/{y}.pbf'],
        // Zoomed out further, foreign city names need letters the fonts lack,
        // and MapLibre shows nothing of a tile with a missing font range.
        minzoom: 8,
        maxzoom: 15,
        attribution: '© OpenStreetMap',
      },
    },
    glyphs: 'asset://map/fonts/{fontstack}/{range}.pbf',
    layers: layers('protomaps', namedFlavor(flavor), { lang: 'pl' })
      .filter((l) => !DROP.has(l.id))
      .map((l) => offlineLayer(l, namedFlavor(flavor))),
  };
  writeFileSync(
    join(out, `style-${flavor}.json`),
    await prettier.format(JSON.stringify(style), { parser: 'json', printWidth: 100 }),
  );
}
