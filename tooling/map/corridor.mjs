#!/usr/bin/env node
// Write a GeoJSON corridor around every route in content/routes, for `pmtiles extract --region`.
//
//   node tooling/map/corridor.mjs <out.geojson> [bufferKm]

import { readFileSync, readdirSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const [out, buffer = '1.2'] = process.argv.slice(2);
if (!out) {
  console.error('usage: corridor.mjs <out.geojson> [bufferKm]');
  process.exit(2);
}
const routes = join(dirname(fileURLToPath(import.meta.url)), '..', '..', 'content', 'routes');
const seen = new Set();
const features = [];

for (const id of readdirSync(routes)) {
  const { polyline } = JSON.parse(readFileSync(join(routes, id, 'route.json'), 'utf8'));
  for (const [lat, lon] of polyline) {
    // One box per cell of a grid of roughly 550 m is enough to cover the buffer.
    const cell = `${Math.round(lat * 200)}:${Math.round(lon * 120)}`;
    if (seen.has(cell)) continue;
    seen.add(cell);
    const dLat = Number(buffer) / 111.2;
    const dLon = dLat / Math.cos((lat * Math.PI) / 180);
    const [w, e, s, n] = [lon - dLon, lon + dLon, lat - dLat, lat + dLat];
    features.push({
      type: 'Feature',
      properties: {},
      geometry: {
        type: 'Polygon',
        coordinates: [
          [
            [w, s],
            [e, s],
            [e, n],
            [w, n],
            [w, s],
          ],
        ],
      },
    });
  }
}
writeFileSync(out, JSON.stringify({ type: 'FeatureCollection', features }));
console.error(`${features.length} cells around ${readdirSync(routes).length} routes`);
