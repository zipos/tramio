#!/usr/bin/env node
// Cut the authored corridors out of the public Warsaw GTFS feed.
//
//   curl -LO https://mkuran.pl/gtfs/warsaw.zip
//   node tooling/content/extract-gtfs.mjs warsaw.zip
//
// Writes content/routes/<id>/route.json: real stop ids, platform coordinates,
// scheduled offsets and the road/track geometry between them.

import { spawn } from 'node:child_process';
import { mkdirSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { createInterface } from 'node:readline';
import { fileURLToPath } from 'node:url';
import { cumulative, project, simplify } from './geo.mjs';
import { ROUTES } from './routes.config.mjs';

const root = join(dirname(fileURLToPath(import.meta.url)), '..', '..');
const zip = process.argv[2];
if (!zip) {
  console.error('usage: extract-gtfs.mjs <gtfs.zip>');
  process.exit(2);
}

function splitCsv(line) {
  if (!line.includes('"')) return line.split(',');
  const out = [];
  let cur = '';
  let quoted = false;
  for (let i = 0; i < line.length; i++) {
    const c = line[i];
    if (quoted) {
      if (c === '"' && line[i + 1] === '"') {
        cur += '"';
        i++;
      } else if (c === '"') quoted = false;
      else cur += c;
    } else if (c === '"') quoted = true;
    else if (c === ',') {
      out.push(cur);
      cur = '';
    } else cur += c;
  }
  out.push(cur);
  return out;
}

async function* rows(name) {
  const child = spawn('unzip', ['-p', zip, name], { stdio: ['ignore', 'pipe', 'inherit'] });
  let header = null;
  for await (const raw of createInterface({ input: child.stdout, crlfDelay: Infinity })) {
    const cells = splitCsv(header === null ? raw.replace(/^\uFEFF/u, '') : raw);
    if (header === null) header = cells;
    else yield Object.fromEntries(header.map((h, i) => [h, cells[i] ?? '']));
  }
}

const seconds = (hms) => {
  const [h, m, s] = hms.split(':').map(Number);
  return h * 3600 + m * 60 + s;
};
const round = (n) => Math.round(n * 1e5) / 1e5;

const stops = new Map();
for await (const r of rows('stops.txt')) stops.set(r.stop_id, r);

let feedVersion = '';
for await (const r of rows('feed_info.txt')) feedVersion = r.feed_version ?? '';

const trips = new Map();
for await (const r of rows('trips.txt')) {
  if (ROUTES.some((c) => c.gtfsLine === r.route_id && c.headsign === r.trip_headsign)) {
    trips.set(r.trip_id, { ...r, calls: [] });
  }
}
for await (const r of rows('stop_times.txt')) {
  trips.get(r.trip_id)?.calls.push({
    stopId: r.stop_id,
    seq: Number(r.stop_sequence),
    at: seconds(r.departure_time || r.arrival_time),
  });
}

const picks = new Map();
for (const cfg of ROUTES) {
  // The most frequent stop pattern wins; short workings and depot runs lose.
  const patterns = new Map();
  for (const t of trips.values()) {
    if (t.route_id !== cfg.gtfsLine || t.trip_headsign !== cfg.headsign) continue;
    t.calls.sort((a, b) => a.seq - b.seq);
    const names = t.calls.map((c) => stops.get(c.stopId).stop_name);
    const lo = names.indexOf(cfg.from);
    const hi = names.lastIndexOf(cfg.to);
    if (lo < 0 || hi <= lo) continue;
    const key = t.calls.map((c) => c.stopId).join('>') + t.shape_id;
    const entry = patterns.get(key) ?? { trips: [], lo, hi };
    entry.trips.push(t);
    patterns.set(key, entry);
  }
  const best = [...patterns.values()].sort((a, b) => b.trips.length - a.trips.length)[0];
  if (!best) throw new Error(`${cfg.id}: no matching trip in the feed`);
  // Daytime running times are what a rider will actually experience.
  const day = best.trips.filter((t) => t.calls[0].at >= 9 * 3600 && t.calls[0].at <= 18 * 3600);
  const pool = day.length > 0 ? day : best.trips;
  picks.set(cfg.id, { ...best, trip: pool[Math.floor(pool.length / 2)] });
}

const shapes = new Map([...picks.values()].map((p) => [p.trip.shape_id, []]));
for await (const r of rows('shapes.txt')) {
  shapes
    .get(r.shape_id)
    ?.push([Number(r.shape_pt_sequence), Number(r.shape_pt_lat), Number(r.shape_pt_lon)]);
}

for (const cfg of ROUTES) {
  const { trip, lo, hi } = picks.get(cfg.id);
  const full = shapes
    .get(trip.shape_id)
    .sort((a, b) => a[0] - b[0])
    .map(([, lat, lon]) => [lat, lon]);
  const cum = cumulative(full);

  // Walk the stops along the shape in order, never backwards, so a loop at the
  // terminus cannot match a stop to the wrong pass.
  let cursor = 0;
  const placed = trip.calls.map((c) => {
    const s = stops.get(c.stopId);
    const coord = [Number(s.stop_lat), Number(s.stop_lon)];
    const hit = project(full, cum, coord, { minAlong: cursor, maxAlong: cursor + 4000 });
    cursor = hit.alongM;
    return { ...c, name: s.stop_name, coord, alongM: hit.alongM };
  });
  const kept = placed.slice(lo, hi + 1);
  const startM = kept[0].alongM;
  const endM = kept[kept.length - 1].alongM;
  const cut = [...full.filter((_, i) => cum[i] > startM && cum[i] < endM)];
  const at = (d) => {
    let i = 1;
    while (i < cum.length - 1 && cum[i] < d) i++;
    const t = (d - cum[i - 1]) / (cum[i] - cum[i - 1] || 1);
    return [
      full[i - 1][0] + (full[i][0] - full[i - 1][0]) * t,
      full[i - 1][1] + (full[i][1] - full[i - 1][1]) * t,
    ];
  };
  const polyline = simplify([at(startM), ...cut, at(endM)], 2).map(([a, b]) => [
    round(a),
    round(b),
  ]);
  const cumOut = cumulative(polyline);

  let from = 0;
  const outStops = kept.map((s, i) => {
    const hit = project(polyline, cumOut, s.coord, { minAlong: from, maxAlong: from + 4000 });
    from = hit.alongM;
    return {
      id: `stop-${i}`,
      gtfsStopId: s.stopId,
      name: s.name,
      coord: [round(s.coord[0]), round(s.coord[1])],
      alongRouteM: Math.round(hit.alongM),
      scheduledOffsetSec: s.at - kept[0].at,
    };
  });

  const doc = {
    id: cfg.id,
    lines: cfg.lines,
    mode: cfg.mode,
    provenance: {
      feed: 'https://mkuran.pl/gtfs/warsaw.zip',
      feedVersion,
      gtfsRouteId: cfg.gtfsLine,
      shapeId: trip.shape_id,
      headsign: cfg.headsign,
    },
    lengthM: Math.round(cumOut[cumOut.length - 1]),
    stops: outStops,
    polyline,
  };
  const dir = join(root, 'content/routes', cfg.id);
  mkdirSync(dir, { recursive: true });
  writeFileSync(join(dir, 'route.json'), JSON.stringify(doc, null, 2) + '\n');
  const last = outStops[outStops.length - 1];
  console.log(
    `${cfg.id}: ${outStops.length} stops, ${doc.lengthM} m, ${Math.round(last.scheduledOffsetSec / 60)} min, ${polyline.length} points`,
  );
}
