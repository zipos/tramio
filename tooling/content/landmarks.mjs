#!/usr/bin/env node
// List what a rider can actually see along a route, from OpenStreetMap, with
// the side of the vehicle worked out from the route geometry.
//
//   node tooling/content/landmarks.mjs <routeId> [corridorM=180] > candidates.json
//   node tooling/content/landmarks.mjs <routeId> --at <lat> <lon>
//
// Left/right used to be written from memory and was wrong more than once, so
// authors take it from here and `build.mjs` re-checks it.

import { readFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { cumulative, project, sideOf } from './geo.mjs';

const root = join(dirname(fileURLToPath(import.meta.url)), '..', '..');
const [routeId, ...rest] = process.argv.slice(2);
if (!routeId) {
  console.error('usage: landmarks.mjs <routeId> [corridorM] | <routeId> --at <lat> <lon>');
  process.exit(2);
}
const route = JSON.parse(readFileSync(join(root, 'content/routes', routeId, 'route.json'), 'utf8'));
const line = route.polyline;
const cum = cumulative(line);

function describe(point) {
  const hit = project(line, cum, point);
  const { side, offsetM } = sideOf(line, cum, point, hit.alongM);
  const next = route.stops.find((s) => s.alongRouteM >= hit.alongM - 15);
  const prev = [...route.stops].reverse().find((s) => s.alongRouteM <= hit.alongM + 15);
  return {
    alongRouteM: Math.round(hit.alongM),
    side: offsetM < 8 ? 'on-route' : side,
    distanceM: Math.round(hit.distM),
    between: `${prev?.name ?? '-'} → ${next?.name ?? '-'}`,
  };
}

if (rest[0] === '--at') {
  console.log(JSON.stringify(describe([Number(rest[1]), Number(rest[2])]), null, 2));
  process.exit(0);
}

const corridor = Number(rest[0] ?? 180);
const around = `around:${corridor},${line.map(([a, b]) => `${a},${b}`).join(',')}`;
const filters = [
  '["historic"]["historic"!~"^(yes|no)$"]',
  '["tourism"~"^(museum|artwork|attraction|gallery|theme_park|zoo|viewpoint)$"]',
  '["amenity"~"^(place_of_worship|university|theatre|arts_centre|townhall|library|courthouse|marketplace|hospital|cinema|fire_station)$"]["name"]',
  '["office"="diplomatic"]["name"]',
  '["diplomatic"]["name"]',
  '["landuse"="cemetery"]["name"]',
  '["leisure"~"^(park|garden|stadium|nature_reserve)$"]["name"]',
  '["building"]["name"]',
  '["man_made"~"^(tower|water_tower|chimney|works|bridge)$"]["name"]',
  '["railway"~"^(station|halt|depot)$"]["name"]',
  '["railway"="station"]["station"="subway"]["name"]',
  '["shop"~"^(mall|department_store)$"]["name"]',
  '["landuse"~"^(military|industrial|railway|depot)$"]["name"]',
  '["place"="square"]["name"]',
  '["waterway"~"^(river|canal|stream)$"]["name"]',
  '["natural"="water"]["name"]',
];
const query = `[out:json][timeout:120];(${filters.map((f) => `nwr${f}(${around});`).join('')});out tags geom;`;

const res = await fetch('https://overpass-api.de/api/interpreter', {
  method: 'POST',
  headers: {
    'User-Agent': 'transit-content-tooling/1.0',
    'Content-Type': 'application/x-www-form-urlencoded',
  },
  body: new URLSearchParams({ data: query }),
});
if (!res.ok) throw new Error(`Overpass ${res.status}: ${(await res.text()).slice(0, 300)}`);
const { elements } = await res.json();

const KEEP =
  /^(name(:en|:pl)?|old_name|alt_name|historic|memorial|tourism|artwork_type|artist_name|amenity|religion|denomination|office|diplomatic|country|landuse|leisure|building|man_made|railway|shop|place|waterway|start_date|architect|heritage|inscription|wikipedia|wikidata|description|height|building:levels)$/u;

const seen = new Set();
const out = [];
for (const el of elements) {
  const pts = [];
  if (el.type === 'node') pts.push([el.lat, el.lon]);
  for (const g of el.geometry ?? []) if (g) pts.push([g.lat, g.lon]);
  for (const m of el.members ?? [])
    for (const g of m.geometry ?? []) if (g) pts.push([g.lat, g.lon]);
  if (pts.length === 0) continue;
  let near = null;
  for (const p of pts) {
    const h = project(line, cum, p);
    if (near === null || h.distM < near.h.distM) near = { p, h };
  }
  const tags = Object.fromEntries(Object.entries(el.tags ?? {}).filter(([k]) => KEEP.test(k)));
  const key = `${tags.name ?? el.id}|${Math.round(near.h.alongM / 60)}`;
  if (seen.has(key)) continue;
  seen.add(key);
  out.push({
    osm: `${el.type}/${el.id}`,
    ...describe(near.p),
    point: near.p,
    tags,
  });
}
out.sort((a, b) => a.alongRouteM - b.alongRouteM);
console.log(JSON.stringify(out, null, 1));
