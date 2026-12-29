#!/usr/bin/env node
// Builds the offline map: tiles, glyphs and the two styles. No npm packages; made with Node 26.
//
//   node build-map.mjs tiles <extract.pmtiles>   trim and enrich a Protomaps extract -> warsaw.pmtiles
//   node build-map.mjs fonts <folder with ttf>   Inter outlines -> fonts/<name>/<range>.pbf
//   node build-map.mjs styles                    style-light.json, style-dark.json
//   node build-map.mjs check                     every label has its letters, every layer its data
//
// README.md says where the inputs come from.

import { execFileSync } from 'node:child_process';
import {
  existsSync,
  mkdirSync,
  openSync,
  readFileSync,
  readSync,
  readdirSync,
  rmSync,
  writeFileSync,
} from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { gunzipSync, gzipSync } from 'node:zlib';

const HERE = dirname(fileURLToPath(import.meta.url));
const ARCHIVE = join(HERE, 'warsaw.pmtiles');
const FONTS = { medium: 'Inter-Medium', semibold: 'Inter-SemiBold' };
/** Blocks of 256 letters shipped per font. `check` fails if a label needs another one. */
const RANGES = [0, 256, 512, 768, 1024, 7680, 8192, 8448];

// ------------------------------------------------------------------ protobuf

function reader(buf) {
  let at = 0;
  return {
    get done() {
      return at >= buf.length;
    },
    varint() {
      let value = 0,
        scale = 1,
        byte;
      do {
        byte = buf[at++];
        value += (byte & 127) * scale;
        scale *= 128;
      } while (byte > 127);
      return value;
    },
    bytes(n) {
      return buf.subarray(at, (at += n));
    },
  };
}

function* fields(buf) {
  const r = reader(buf);
  while (!r.done) {
    const tag = r.varint(),
      wire = tag & 7;
    yield [
      tag >>> 3,
      wire === 0 ? r.varint() : r.bytes(wire === 2 ? r.varint() : wire === 1 ? 8 : 4),
      wire,
    ];
  }
}

function unpack(buf) {
  const r = reader(buf),
    out = [];
  while (!r.done) out.push(r.varint());
  return out;
}

function varint(value) {
  const out = [];
  while (value > 127) {
    out.push(value % 128 | 128);
    value = Math.floor(value / 128);
  }
  out.push(value);
  return out;
}
const pack = (numbers) => Buffer.from(numbers.flatMap(varint));
const number = (field, value) => Buffer.from([...varint(field * 8), ...varint(value)]);
const blob = (field, data) => {
  const body = typeof data === 'string' ? Buffer.from(data) : data;
  return Buffer.concat([Buffer.from([...varint(field * 8 + 2), ...varint(body.length)]), body]);
};
const zigzag = (n) => (n < 0 ? -n * 2 - 1 : n * 2);
const unzigzag = (n) => (n % 2 ? -(n + 1) / 2 : n / 2);

// -------------------------------------------------------------- vector tiles

/** A tile as { layer: [{ type, props, lines }] }; a line is a flat [x, y, x, y, ...]. */
function decodeTile(buf) {
  const tile = {};
  for (const [field, layer] of fields(buf)) {
    if (field !== 3) continue;
    let name = '';
    const keys = [],
      values = [],
      raw = [];
    for (const [f, data, wire] of fields(layer)) {
      if (f === 1) name = data.toString();
      if (f === 2) raw.push(data);
      if (f === 3) keys.push(data.toString());
      if (f === 4) {
        for (const [type, v] of fields(data)) {
          values.push(
            type === 1
              ? v.toString()
              : type === 2
                ? v.readFloatLE()
                : type === 3
                  ? v.readDoubleLE()
                  : type === 6
                    ? unzigzag(v)
                    : type === 7
                      ? v === 1
                      : v,
          );
        }
      }
      if (f === 5 && data !== 4096) throw new Error(`extent ${data}, expected 4096 (wire ${wire})`);
    }
    tile[name] = raw.map((feature) => {
      const out = { type: 0, props: {}, lines: [] };
      for (const [f, data] of fields(feature)) {
        if (f === 2) {
          const tags = unpack(data);
          for (let i = 0; i < tags.length; i += 2) out.props[keys[tags[i]]] = values[tags[i + 1]];
        }
        if (f === 3) out.type = data;
        if (f === 4) out.lines = decodeGeometry(unpack(data));
      }
      return out;
    });
  }
  return tile;
}

function decodeGeometry(codes) {
  const lines = [];
  let x = 0,
    y = 0;
  for (let i = 0; i < codes.length; ) {
    const command = codes[i] & 7;
    let count = codes[i++] >> 3;
    if (command === 7) continue;
    while (count--) {
      x += unzigzag(codes[i++]);
      y += unzigzag(codes[i++]);
      if (command === 1) lines.push([]);
      lines.at(-1).push(x, y);
    }
  }
  return lines;
}

function encodeGeometry(type, lines) {
  const out = [];
  let x = 0,
    y = 0;
  const step = (line, i) => {
    out.push(zigzag(line[i] - x), zigzag(line[i + 1] - y));
    x = line[i];
    y = line[i + 1];
  };
  if (type === 1) {
    out.push((lines.length << 3) | 1);
    for (const point of lines) step(point, 0);
    return out;
  }
  for (const line of lines) {
    out.push((1 << 3) | 1);
    step(line, 0);
    out.push(((line.length / 2 - 1) << 3) | 2);
    for (let i = 2; i < line.length; i += 2) step(line, i);
    if (type === 3) out.push((1 << 3) | 7);
  }
  return out;
}

function encodeTile(tile) {
  const layers = [];
  for (const [name, features] of Object.entries(tile)) {
    if (!features.length) continue;
    const keys = new Map(),
      values = new Map();
    const index = (map, item) => map.get(item) ?? (map.set(item, map.size), map.size - 1);
    const body = features.map(({ type, props, lines }) => {
      const tags = Object.entries(props).flatMap(([k, v]) => [index(keys, k), index(values, v)]);
      return blob(
        2,
        Buffer.concat([
          blob(2, pack(tags)),
          number(3, type),
          blob(4, pack(encodeGeometry(type, lines))),
        ]),
      );
    });
    layers.push(
      blob(
        3,
        Buffer.concat([
          number(15, 2),
          blob(1, name),
          ...body,
          ...[...keys.keys()].map((k) => blob(3, k)),
          ...[...values.keys()].map((v) =>
            blob(
              4,
              typeof v === 'string'
                ? blob(1, v)
                : typeof v === 'boolean'
                  ? number(7, +v)
                  : number(5, v),
            ),
          ),
          number(5, 4096),
        ]),
      ),
    );
  }
  return Buffer.concat(layers);
}

// ------------------------------------------------------------------ PMTiles 3

function tileToId(z, x, y) {
  let id = (4 ** z - 1) / 3;
  for (let s = 2 ** (z - 1); s >= 1; s /= 2) {
    const rx = x & s ? 1 : 0,
      ry = y & s ? 1 : 0;
    id += s * s * ((3 * rx) ^ ry);
    if (!ry) {
      if (rx) {
        x = s - 1 - (x & (s - 1));
        y = s - 1 - (y & (s - 1));
      }
      [x, y] = [y, x];
    }
    x &= s - 1;
    y &= s - 1;
  }
  return id;
}

function idToTile(id) {
  let z = 0;
  while (id >= (4 ** (z + 1) - 1) / 3) z++;
  let t = id - (4 ** z - 1) / 3,
    x = 0,
    y = 0;
  for (let s = 1; s < 2 ** z; s *= 2) {
    const rx = 1 & Math.floor(t / 2),
      ry = 1 & (t ^ rx);
    if (!ry) {
      if (rx) {
        x = s - 1 - x;
        y = s - 1 - y;
      }
      [x, y] = [y, x];
    }
    x += s * rx;
    y += s * ry;
    t = Math.floor(t / 4);
  }
  return [z, x, y];
}

function openArchive(path) {
  const file = openSync(path, 'r');
  const read = (offset, length) => {
    const buf = Buffer.alloc(length);
    readSync(file, buf, 0, length, offset);
    return buf;
  };
  const head = read(0, 127);
  if (head.toString('latin1', 0, 7) !== 'PMTiles') throw new Error(`${path} is not a PMTiles file`);
  const at = (offset) => Number(head.readBigUInt64LE(offset));
  const index = new Map();
  const walk = (offset, length) => {
    const r = reader(gunzipSync(read(offset, length)));
    const entries = Array.from({ length: r.varint() }, () => ({}));
    let id = 0;
    for (const e of entries) e.id = id += r.varint();
    for (const e of entries) e.run = r.varint();
    for (const e of entries) e.length = r.varint();
    entries.forEach((e, i) => {
      const o = r.varint();
      e.offset = o ? o - 1 : entries[i - 1].offset + entries[i - 1].length;
    });
    for (const e of entries) {
      if (!e.run) walk(at(40) + e.offset, e.length);
      for (let i = 0; i < e.run; i++) index.set(e.id + i, e);
    }
  };
  walk(at(8), at(16));
  return {
    bounds: [102, 106, 110, 114].map((o) => head.readInt32LE(o) / 1e7),
    ids: [...index.keys()].sort((a, b) => a - b),
    get(z, x, y) {
      const e = index.get(tileToId(z, x, y));
      return e ? decodeTile(gunzipSync(read(at(56) + e.offset, e.length))) : null;
    },
  };
}

/** `tiles` is [[id, gzipped tile], ...] in the order of id. */
function writeArchive(path, tiles, { bounds, minzoom, maxzoom, metadata }) {
  const directory = gzipSync(
    Buffer.concat([
      pack([tiles.length]),
      pack(tiles.map(([id], i) => id - (i ? tiles[i - 1][0] : 0))),
      pack(tiles.map(() => 1)),
      pack(tiles.map(([, data]) => data.length)),
      pack(tiles.map((_, i) => (i ? 0 : 1))),
    ]),
    { level: 9 },
  );
  if (directory.length > 16384 - 127) throw new Error('too many tiles for a root directory alone');
  const meta = gzipSync(JSON.stringify(metadata), { level: 9 });
  const head = Buffer.alloc(127);
  head.write('PMTiles', 'latin1');
  head[7] = 3;
  const data = 127 + directory.length + meta.length;
  const size = tiles.reduce((sum, [, tile]) => sum + tile.length, 0);
  [
    127,
    directory.length,
    127 + directory.length,
    meta.length,
    data,
    0,
    data,
    size,
    tiles.length,
    tiles.length,
    tiles.length,
  ].forEach((n, i) => head.writeBigUInt64LE(BigInt(n), 8 + i * 8));
  // Clustered, gzip directories, gzip tiles, vector tiles.
  head.set([1, 2, 2, 1, minzoom, maxzoom], 96);
  bounds.forEach((v, i) => head.writeInt32LE(Math.round(v * 1e7), 102 + i * 4));
  head[118] = 12;
  head.writeInt32LE(Math.round(((bounds[0] + bounds[2]) / 2) * 1e7), 119);
  head.writeInt32LE(Math.round(((bounds[1] + bounds[3]) / 2) * 1e7), 123);
  writeFileSync(path, Buffer.concat([head, directory, meta, ...tiles.map(([, tile]) => tile)]));
}

// -------------------------------------------------------------------- tiles

const MIN_ZOOM = 9;
/** Tiles of this zoom carry everything the source has at SOURCE_ZOOM, and are enlarged from there. */
const MAX_ZOOM = 14;
const SOURCE_ZOOM = 15;

/** The eighteen districts. The source has them from zoom 12 only, and does not tell them apart. */
const DISTRICTS = new Set([
  'Bemowo',
  'Białołęka',
  'Bielany',
  'Mokotów',
  'Ochota',
  'Praga-Południe',
  'Praga-Północ',
  'Rembertów',
  'Śródmieście',
  'Targówek',
  'Ursus',
  'Ursynów',
  'Wawer',
  'Wesoła',
  'Wilanów',
  'Włochy',
  'Wola',
  'Żoliborz',
]);

/** The source calls metro and railway stations the same. The last three are due to open in 2027. */
const METRO = new Set([
  'Kabaty',
  'Natolin',
  'Imielin',
  'Stokłosy',
  'Ursynów',
  'Służew',
  'Wilanowska',
  'Wierzbno',
  'Racławicka',
  'Pole Mokotowskie',
  'Politechnika',
  'Centrum',
  'Świętokrzyska',
  'Ratusz-Arsenał',
  'Dworzec Gdański',
  'Plac Wilsona',
  'Marymont',
  'Słodowiec',
  'Stare Bielany',
  'Wawrzyszew',
  'Młociny',
  'Bemowo',
  'Ulrychów',
  'Księcia Janusza',
  'Młynów',
  'Płocka',
  'Rondo Daszyńskiego',
  'Rondo ONZ',
  'Nowy Świat-Uniwersytet',
  'Centrum Nauki Kopernik',
  'Stadion Narodowy',
  'Dworzec Wileński',
  'Szwedzka',
  'Targówek Mieszkaniowy',
  'Trocka',
  'Zacisze',
  'Kondratowicza',
  'Bródno',
  'Lazurowa',
  'Chrzanów',
  'Karolin',
]);

const LANDUSE = new Set([
  'farmland',
  'allotments',
  'industrial',
  'railway',
  'school',
  'university',
  'college',
  'hospital',
  'aerodrome',
  'airfield',
  'runway',
  'taxiway',
  'park',
  'garden',
  'zoo',
  'golf_course',
  'village_green',
  'recreation_ground',
  'dog_park',
  'grass',
  'grassland',
  'meadow',
  'scrub',
  'wetland',
  'wood',
  'forest',
  'cemetery',
  'pitch',
  'playground',
  'sand',
  'beach',
  'pedestrian',
  'platform',
  'pier',
]);

const SIDE_STREETS = new Set([
  'residential',
  'unclassified',
  'living_street',
  'pedestrian',
  'road',
]);
const NOISE = new Set(['platform', 'corridor', 'parking_aisle', 'crossing', 'sidewalk', 'planned']);

/** What the styles need from one feature, or null when they do not need it at all. */
function trim(layer, { type, props: p, lines }, z) {
  const keep = (props) => ({
    type,
    lines,
    props: Object.fromEntries(
      Object.entries(props).filter(([, v]) => v !== undefined && v !== false),
    ),
  });
  if (layer === 'landuse') {
    if (!LANDUSE.has(p.kind)) return null;
    // Back gardens by the thousand: keep the ones a rider would call a garden (about 3000 m2).
    if (p.kind === 'garden' && area(lines) * 4 ** (14 - z) < 22000) return null;
    return keep({ kind: p.kind });
  }
  if (layer === 'water') {
    // Points only carry lake names. Pools, ditches and drains are noise.
    if (type === 1 || ['swimming_pool', 'ditch', 'drain'].includes(p.kind)) return null;
    // Garden fountains are blue dots; from about 200 m2 they are a landmark.
    if (type === 3 && area(lines) * 4 ** (14 - z) < 1500) return null;
    return type === 3 ? keep({}) : keep({ kind: p.kind, name: p.name, tunnel: p.is_tunnel });
  }
  if (layer === 'buildings') return p.kind === 'building' ? keep({}) : null;
  if (layer === 'roads') {
    if (p.kind === 'ferry' || p.kind === 'aeroway') return null;
    if (p.kind === 'rail' && !['rail', 'tram', 'narrow_gauge'].includes(p.kind_detail)) return null;
    if (NOISE.has(p.kind_detail) || p.service === 'parking_aisle') return null;
    return keep({
      kind: p.kind === 'other' ? 'minor_road' : p.kind,
      kind_detail: p.kind_detail,
      name: p.kind === 'path' || p.kind === 'rail' ? undefined : p.name,
      tunnel: p.is_tunnel ? true : undefined,
      bridge: p.kind === 'rail' && p.is_bridge ? true : undefined,
      siding: p.kind === 'rail' && p.service ? true : undefined,
    });
  }
  if (layer === 'places') {
    const kind = DISTRICTS.has(p.name) && p.kind_detail === 'suburb' ? 'district' : p.kind_detail;
    return ['city', 'town', 'village', 'district', 'quarter'].includes(kind)
      ? keep({ kind, name: p.name })
      : null;
  }
  if (layer === 'pois') {
    if (!p.name) return null;
    if (p.kind === 'station' || p.kind === 'halt')
      return keep({ kind: METRO.has(p.name) ? 'metro' : 'train', name: p.name });
    // A "skwer" is a pocket park: a green patch is enough until the map is close.
    if (p.kind === 'park')
      return keep({ kind: /^(Skwer|Zieleniec)/.test(p.name) ? 'square' : 'park', name: p.name });
    return p.kind === 'cemetery' ? keep({ kind: 'cemetery', name: p.name }) : null;
  }
  return null;
}

function area(rings) {
  let sum = 0;
  for (const r of rings) {
    for (let i = 0, j = r.length - 2; i < r.length; j = i, i += 2)
      sum += r[j] * r[i + 1] - r[i] * r[j + 1];
  }
  return Math.abs(sum / 2);
}

/** Length of a line. */
function reach(line) {
  let sum = 0;
  for (let i = 2; i < line.length; i += 2)
    sum += Math.hypot(line[i] - line[i - 2], line[i + 1] - line[i - 1]);
  return sum;
}

/** One layer of the tiles at zoom `from`, trimmed and redrawn as one tile at zoom z. */
function lift(archive, z, x, y, from, layer, wanted = () => true) {
  const by = 2 ** (from - z),
    out = [];
  for (let dx = 0; dx < by; dx++) {
    for (let dy = 0; dy < by; dy++) {
      const child = archive.get(from, x * by + dx, y * by + dy);
      // Cut at the seams between the deeper tiles, keep their overlap at the outer edge.
      const box = [
        dx ? 0 : -1e6,
        dy ? 0 : -1e6,
        dx < by - 1 ? 4096 : 1e6,
        dy < by - 1 ? 4096 : 1e6,
      ];
      const move = (line) => line.map((v, i) => (v + (i % 2 ? dy : dx) * 4096) / by);
      for (const feature of child?.[layer] ?? []) {
        const kept = trim(layer, feature, from);
        if (!kept || !wanted(kept.props)) continue;
        let lines;
        if (kept.type === 1) {
          lines = kept.lines
            .filter(([px, py]) => px >= 0 && py >= 0 && px < 4096 && py < 4096)
            .map((p) => move(p).map(Math.round));
        } else if (kept.type === 2) {
          // Without pavements and crossings, scraps of footway are left at the kerbs: under 25 m they
          // go, and so do drives to a door, under 40 m.
          const least =
            kept.props.kind === 'path' ? 68 : feature.props.service === 'driveway' ? 110 : 0;
          lines = kept.lines
            .filter((l) => reach(move(l)) >= least)
            .flatMap((l) => clip(l, box))
            .map((l) => simplify(move(l), z < 14 ? 3 : 1))
            .filter((l) => l.length > 2);
        } else {
          lines = kept.lines
            .map((r) => simplify(move(clipRing(r, box)), 1))
            .filter((r) => r.length > 4 && area([r]) > 2);
        }
        if (lines.length) out.push({ ...kept, lines });
      }
    }
  }
  return out;
}

/** Nameless shapes that look the same become one feature. Named ones stay apart, for their labels. */
function merge(features) {
  const groups = new Map(),
    out = [],
    seen = new Set();
  for (const f of features) {
    if (f.props.name) {
      // Some stations and places are on the source map twice.
      const key = f.type === 1 && JSON.stringify(f.props);
      if (!seen.has(key)) out.push(f);
      if (key) seen.add(key);
      continue;
    }
    const key = f.type + JSON.stringify(f.props);
    if (groups.has(key)) groups.get(key).lines.push(...f.lines);
    else {
      const group = { ...f, lines: [...f.lines] };
      groups.set(key, group);
      out.push(group);
    }
  }
  return out;
}

/** The parts of a line inside a box. */
function clip(line, [x0, y0, x1, y1]) {
  const out = [];
  let open = null;
  for (let i = 2; i < line.length; i += 2) {
    const [ax, ay, bx, by] = [line[i - 2], line[i - 1], line[i], line[i + 1]];
    const dx = bx - ax,
      dy = by - ay;
    let from = 0,
      to = 1;
    for (const [d, gap] of [
      [-dx, ax - x0],
      [dx, x1 - ax],
      [-dy, ay - y0],
      [dy, y1 - ay],
    ]) {
      if (d === 0) {
        if (gap < 0) from = 2;
      } else if (d < 0) from = Math.max(from, gap / d);
      else to = Math.min(to, gap / d);
    }
    if (from > to) {
      open = null;
      continue;
    }
    if (!open || from > 0) out.push((open = [ax + from * dx, ay + from * dy]));
    open.push(ax + to * dx, ay + to * dy);
    if (to < 1) open = null;
  }
  return out;
}

/** Douglas-Peucker, then whole tile units without repeats. */
function simplify(line, tolerance) {
  const keep = new Set([0, line.length - 2]);
  const split = (a, b) => {
    const dx = line[b] - line[a],
      dy = line[b + 1] - line[a + 1],
      length = Math.hypot(dx, dy) || 1;
    let worst = 0,
      at = 0;
    for (let i = a + 2; i < b; i += 2) {
      const px = line[i] - line[a],
        py = line[i + 1] - line[a + 1];
      const off = length === 1 ? Math.hypot(px, py) : Math.abs(dx * py - dy * px) / length;
      if (off > worst) {
        worst = off;
        at = i;
      }
    }
    if (worst > tolerance) {
      keep.add(at);
      split(a, at);
      split(at, b);
    }
  };
  split(0, line.length - 2);
  const out = [];
  for (const i of [...keep].sort((a, b) => a - b)) {
    const px = Math.round(line[i]),
      py = Math.round(line[i + 1]);
    if (px !== out.at(-2) || py !== out.at(-1)) out.push(px, py);
  }
  return out;
}

/** The part of a ring inside a box (Sutherland-Hodgman). */
function clipRing(ring, [x0, y0, x1, y1]) {
  let points = ring;
  for (const [axis, sign, limit] of [
    [0, 1, x0],
    [0, -1, x1],
    [1, 1, y0],
    [1, -1, y1],
  ]) {
    const out = [],
      within = (i) => sign * (points[i + axis] - limit) >= 0;
    for (let i = 0; i < points.length; i += 2) {
      const from = (i || points.length) - 2;
      if (within(i) !== within(from)) {
        const t = (limit - points[from + axis]) / (points[i + axis] - points[from + axis]);
        const cut = [0, 1].map((k) => points[from + k] + t * (points[i + k] - points[from + k]));
        cut[axis] = limit;
        out.push(...cut);
      }
      if (within(i)) out.push(points[i], points[i + 1]);
    }
    points = out;
  }
  return points;
}

const isTram = (p) => p.kind_detail === 'tram' && !p.siding;
const isSide = (p) => SIDE_STREETS.has(p.kind_detail) && !p.tunnel;
const isStation = (p) => p.kind === 'metro' || p.kind === 'train';
/**
 * What each zoom borrows from a deeper one: [zoom, layer, which]. The source draws side streets
 * and tram tracks from zoom 14 only, which leaves the centre bare at 12 and 13.
 */
const LIFTS = {
  13: [
    [14, 'roads', isTram],
    [14, 'roads', isSide],
    [15, 'pois', isStation],
  ],
  12: [
    [14, 'roads', isTram],
    [14, 'roads', isSide],
    [13, 'roads', (p) => p.kind_detail === 'tertiary'],
  ],
  11: [
    [14, 'roads', isTram],
    [12, 'roads', (p) => p.kind_detail === 'secondary'],
    [12, 'places', (p) => p.kind === 'district'],
  ],
  10: [[12, 'places', (p) => p.kind === 'district']],
};

function buildTiles(input) {
  const archive = openArchive(input);
  const tiles = [];
  const layers = {};
  for (const id of archive.ids) {
    const [z, x, y] = idToTile(id);
    if (z < MIN_ZOOM || z > MAX_ZOOM) continue;
    const tile = {};
    for (const name of ['landuse', 'water', 'buildings', 'roads', 'places', 'pois']) {
      // Buildings show from zoom 14.
      if (name === 'buildings' && z < MAX_ZOOM) continue;
      let features;
      if (z === MAX_ZOOM) features = lift(archive, z, x, y, SOURCE_ZOOM, name);
      else {
        features = (archive.get(z, x, y)[name] ?? []).map((f) => trim(name, f, z)).filter(Boolean);
        for (const [from, layer, wanted] of LIFTS[z] ?? []) {
          if (layer !== name) continue;
          const borrowed = lift(archive, z, x, y, from, layer, wanted).map((f) => {
            const { name: label, ...props } = f.props;
            return f.type === 2 ? { ...f, props } : f;
          });
          // The tile's own lines stay when they have a name, for the label.
          features = [
            ...borrowed,
            ...features.filter((f) => !wanted(f.props) || (f.type === 2 && f.props.name)),
          ];
        }
      }
      tile[name] = merge(features);
      for (const f of tile[name])
        for (const k in f.props) (layers[name] ??= {})[k] = typeof f.props[k];
      layers[name] ??= {};
    }
    tiles.push([id, gzipSync(encodeTile(tile), { level: 9 })]);
  }
  const types = { string: 'String', number: 'Number', boolean: 'Boolean' };
  writeArchive(ARCHIVE, tiles, {
    bounds: archive.bounds,
    minzoom: MIN_ZOOM,
    maxzoom: MAX_ZOOM,
    metadata: {
      name: 'Tramio Warsaw',
      type: 'baselayer',
      attribution: '© OpenStreetMap',
      description: 'Protomaps basemap, trimmed and enriched by build-map.mjs',
      vector_layers: Object.entries(layers).map(([id, props]) => ({
        id,
        minzoom: MIN_ZOOM,
        maxzoom: MAX_ZOOM,
        fields: Object.fromEntries(Object.entries(props).map(([k, t]) => [k, types[t]])),
      })),
    },
  });
  console.log(`${tiles.length} tiles, ${(readFileSync(ARCHIVE).length / 1e6).toFixed(1)} MB`);
}

// ------------------------------------------------------------------- glyphs

/** The parts of a TrueType file a map needs: which letter, its outline, its width. */
function openFont(path) {
  const b = readFileSync(path);
  const table = {};
  for (let i = 0; i < b.readUInt16BE(4); i++) {
    const at = 12 + i * 16;
    table[b.toString('latin1', at, at + 4)] = b.readUInt32BE(at + 8);
  }
  const unitsPerEm = b.readUInt16BE(table.head + 18);
  const longOffsets = b.readInt16BE(table.head + 50) === 1;
  const metrics = b.readUInt16BE(table.hhea + 34);
  const offset = (g) =>
    table.glyf +
    (longOffsets ? b.readUInt32BE(table.loca + g * 4) : b.readUInt16BE(table.loca + g * 2) * 2);

  const letters = new Map();
  for (let i = 0; i < b.readUInt16BE(table.cmap + 2); i++) {
    const at = table.cmap + b.readUInt32BE(table.cmap + 4 + i * 8 + 4);
    if (b.readUInt16BE(at) !== 12) continue;
    for (let g = 0; g < b.readUInt32BE(at + 12); g++) {
      const group = at + 16 + g * 12;
      const [first, last, glyph] = [0, 4, 8].map((o) => b.readUInt32BE(group + o));
      for (let c = first; c <= last; c++) letters.set(c, glyph + c - first);
    }
  }
  if (!letters.size) throw new Error(`${path}: no format 12 character map`);

  /** Contours of [x, y, onCurve] in font units. */
  function contours(glyph) {
    let at = offset(glyph);
    if (at === offset(glyph + 1)) return [];
    const count = b.readInt16BE(at);
    at += 10;
    if (count < 0) {
      const out = [];
      for (let flags = 32; flags & 32; ) {
        flags = b.readUInt16BE(at);
        const part = b.readUInt16BE(at + 2);
        const words = flags & 1;
        if (!(flags & 2)) throw new Error('composite glyph anchored to points');
        const [dx, dy] = words
          ? [b.readInt16BE(at + 4), b.readInt16BE(at + 6)]
          : [b.readInt8(at + 4), b.readInt8(at + 5)];
        at += words ? 8 : 6;
        const f = () => b.readInt16BE((at += 2) - 2) / 16384;
        let m = [1, 0, 0, 1];
        if (flags & 8) {
          const s = f();
          m = [s, 0, 0, s];
        } else if (flags & 64) m = [f(), 0, 0, f()];
        else if (flags & 128) m = [f(), f(), f(), f()];
        out.push(
          ...contours(part).map((c) =>
            c.map(([x, y, on]) => [m[0] * x + m[2] * y + dx, m[1] * x + m[3] * y + dy, on]),
          ),
        );
      }
      return out;
    }
    const ends = Array.from({ length: count }, (_, i) => b.readUInt16BE(at + i * 2));
    at += count * 2;
    at += 2 + b.readUInt16BE(at);
    const total = ends.at(-1) + 1,
      flags = [];
    while (flags.length < total) {
      const flag = b[at++];
      flags.push(flag);
      if (flag & 8) for (let n = b[at++]; n--; ) flags.push(flag);
    }
    const axis = (short, same) => {
      let v = 0;
      return flags.map((flag) => {
        if (flag & short) v += flag & same ? b[at++] : -b[at++];
        else if (!(flag & same)) {
          v += b.readInt16BE(at);
          at += 2;
        }
        return v;
      });
    };
    const xs = axis(2, 16),
      ys = axis(4, 32);
    return ends.map((end, i) => {
      const from = i ? ends[i - 1] + 1 : 0;
      return xs.slice(from, end + 1).map((x, k) => [x, ys[from + k], flags[from + k] & 1]);
    });
  }

  return {
    letters,
    unitsPerEm,
    contours,
    advance: (glyph) => b.readUInt16BE(table.hmtx + Math.min(glyph, metrics - 1) * 4),
  };
}

const EM = 24,
  BUFFER = 3,
  RADIUS = 8,
  CUTOFF = 0.25;
/**
 * MapLibre sets a line of text as if capitals started 9 units under its top. With this ascender
 * the middle of an Inter label sits on the middle of its street.
 */
const ASCENDER = 25;

/** Straight pieces no longer than half a unit, which is finer than the field they are measured on. */
function flatten(contour, scale) {
  const points = contour.map(([x, y, on]) => [x * scale, y * scale, on]);
  const middle = (a, b) => [(a[0] + b[0]) / 2, (a[1] + b[1]) / 2, 1];
  const full = points.flatMap((p, i) => {
    const next = points[(i + 1) % points.length];
    return !p[2] && !next[2] ? [p, middle(p, next)] : [p];
  });
  const start = full.findIndex((p) => p[2]);
  const ring = [...full.slice(start), ...full.slice(0, start + 1)];
  const out = [[ring[0][0], ring[0][1]]];
  for (let i = 1; i < ring.length; i++) {
    const a = out.at(-1);
    const curve = ring[i][2] ? null : ring[i++];
    const b = ring[i];
    const length = curve
      ? Math.hypot(curve[0] - a[0], curve[1] - a[1]) + Math.hypot(b[0] - curve[0], b[1] - curve[1])
      : Math.hypot(b[0] - a[0], b[1] - a[1]);
    const steps = Math.max(1, Math.ceil(length * 2));
    for (let s = 1; s <= steps; s++) {
      const t = s / steps,
        u = 1 - t;
      out.push(
        [0, 1].map((k) =>
          curve ? u * u * a[k] + 2 * u * t * curve[k] + t * t * b[k] : u * a[k] + t * b[k],
        ),
      );
    }
  }
  return out;
}

function winding(segments, x, y) {
  let n = 0;
  for (const [ax, ay, bx, by] of segments) {
    if (ay <= y === by <= y) continue;
    if (ax + ((y - ay) / (by - ay)) * (bx - ax) > x) n += by > ay ? 1 : -1;
  }
  return n;
}

function glyphMessage(font, code, glyph) {
  const scale = EM / font.unitsPerEm;
  const all = font
    .contours(glyph)
    .flatMap((contour) => {
      const points = flatten(contour, scale);
      return points.slice(1).map((p, i) => [...points[i], ...p]);
    })
    .filter(([ax, ay, bx, by]) => ax !== bx || ay !== by);
  // Parts of a letter may overlap (the tail of an "ą"). An edge inside another part is no edge.
  const edges = all.filter(([ax, ay, bx, by]) => {
    const length = Math.hypot(bx - ax, by - ay) * 100;
    const [mx, my, nx, ny] = [(ax + bx) / 2, (ay + by) / 2, (ay - by) / length, (bx - ax) / length];
    return !winding(all, mx + nx, my + ny) !== !winding(all, mx - nx, my - ny);
  });
  const advance = Math.round(font.advance(glyph) * scale);
  if (!edges.length) {
    return Buffer.concat([
      number(1, code),
      number(3, 0),
      number(4, 0),
      number(5, 0),
      number(6, 0),
      number(7, advance),
    ]);
  }
  const xs = edges.flatMap((e) => [e[0], e[2]]),
    ys = edges.flatMap((e) => [e[1], e[3]]);
  const left = Math.floor(Math.min(...xs)),
    top = Math.ceil(Math.max(...ys));
  const width = Math.ceil(Math.max(...xs)) - left,
    height = top - Math.floor(Math.min(...ys));
  const field = Buffer.alloc((width + 2 * BUFFER) * (height + 2 * BUFFER));
  for (let i = 0; i < field.length; i++) {
    const x = left - BUFFER + (i % (width + 2 * BUFFER)) + 0.5;
    const y = top + BUFFER - Math.floor(i / (width + 2 * BUFFER)) - 0.5;
    let near = Infinity;
    for (const [ax, ay, bx, by] of edges) {
      const dx = bx - ax,
        dy = by - ay;
      const t = Math.max(0, Math.min(1, ((x - ax) * dx + (y - ay) * dy) / (dx * dx + dy * dy)));
      near = Math.min(near, (ax + t * dx - x) ** 2 + (ay + t * dy - y) ** 2);
    }
    const distance = Math.sqrt(near) * (winding(all, x, y) ? -1 : 1);
    field[i] = Math.max(0, Math.min(255, Math.round(255 - 255 * (distance / RADIUS + CUTOFF))));
  }
  return Buffer.concat([
    number(1, code),
    blob(2, field),
    number(3, width),
    number(4, height),
    number(5, zigzag(left)),
    number(6, zigzag(top - ASCENDER)),
    number(7, advance),
  ]);
}

function buildFonts(folder) {
  for (const name of Object.values(FONTS)) {
    const font = openFont(join(folder, `${name}.ttf`));
    const out = join(HERE, 'fonts', name);
    rmSync(out, { recursive: true, force: true });
    mkdirSync(out, { recursive: true });
    for (const start of RANGES) {
      const range = `${start}-${start + 255}`;
      const glyphs = [];
      for (let code = start; code < start + 256; code++) {
        if (font.letters.has(code))
          glyphs.push(blob(3, glyphMessage(font, code, font.letters.get(code))));
      }
      writeFileSync(
        join(out, `${range}.pbf`),
        blob(1, Buffer.concat([blob(1, name), blob(2, range), ...glyphs])),
      );
      console.log(name, range, `${glyphs.length} letters`);
    }
  }
}

// ------------------------------------------------------------------- styles

const PALETTES = {
  light: {
    land: '#f6f3eb',
    farm: '#f2f2e4',
    built: '#efede6',
    school: '#f2eddf',
    hospital: '#f6eae5',
    airport: '#ebebee',
    runway: '#dedfe4',
    grass: '#dfeed1',
    park: '#cfeabd',
    wood: '#c4e4b2',
    allotment: '#dde9cc',
    pitch: '#bfe2b9',
    cemetery: '#d2ddc8',
    sand: '#f1e8cf',
    plaza: '#faf8f4',
    water: '#a6d8f1',
    building: '#ebe5d9',
    street: '#ffffff',
    streetEdge: '#e2dbce',
    main: '#fff4d6',
    mainEdge: '#ebdeba',
    motorway: '#fde9b3',
    motorwayEdge: '#e7d092',
    tunnel: '#f2eee4',
    tunnelEdge: '#d9d1c3',
    path: '#ffffff',
    rail: '#cac4bb',
    tram: '#b3aca0',
    tramFar: '#cdc3ac',
    streetText: '#6b655c',
    mainText: '#544f47',
    districtText: '#8a8378',
    townText: '#4a463f',
    parkText: '#4c8740',
    cemeteryText: '#6a7d60',
    waterText: '#2f7ea9',
    stationText: '#4a5a8c',
  },
  dark: {
    land: '#161a21',
    farm: '#171c21',
    built: '#1a1e26',
    school: '#1b1f27',
    hospital: '#1e1d27',
    airport: '#1a1f28',
    runway: '#262b35',
    grass: '#172623',
    park: '#153029',
    wood: '#132b24',
    allotment: '#18282a',
    pitch: '#1a3a30',
    cemetery: '#1c2a29',
    sand: '#1f272b',
    plaza: '#1f242d',
    water: '#0d2c47',
    building: '#1f242d',
    street: '#2c323d',
    streetEdge: '#13171d',
    main: '#3a414f',
    mainEdge: '#13171d',
    motorway: '#495060',
    motorwayEdge: '#13171d',
    tunnel: '#1d222b',
    tunnelEdge: '#2c323d',
    path: '#29303a',
    rail: '#343a45',
    tram: '#5a6271',
    tramFar: '#4a515f',
    streetText: '#949ca8',
    mainText: '#aeb5c0',
    districtText: '#7b8492',
    townText: '#bbc2cc',
    parkText: '#6ba181',
    cemeteryText: '#7b9084',
    waterText: '#5b9ac8',
    stationText: '#93a5d6',
  },
};

const get = (key) => ['get', key];
const kind = (...kinds) => ['in', get('kind'), ['literal', kinds]];
const detail = (...kinds) => ['in', get('kind_detail'), ['literal', kinds]];
const not = (key) => ['!', ['has', key]];
const zooms = (...stops) => ['interpolate', ['exponential', 1.6], ['zoom'], ...stops];
const fade = (from, to, max = 1) => ['interpolate', ['linear'], ['zoom'], from, 0, to, max];

/** Width of each road class, in points at a zoom level. */
const WIDTHS = {
  motorway: [9, 1, 11, 2, 13, 4.2, 15, 9, 17, 22, 19, 60],
  primary: [9, 0.6, 11, 1.5, 13, 3.8, 15, 9, 17, 22, 19, 60],
  secondary: [10, 0.5, 11, 1, 13, 3, 15, 8, 17, 20, 19, 56],
  tertiary: [11, 0.4, 12, 0.9, 13, 2, 15, 6.5, 17, 17, 19, 48],
  side: [12, 0.35, 13, 0.9, 14, 2.2, 15, 4.8, 17, 14, 19, 40],
  service: [14, 0.6, 15, 1.6, 17, 7, 19, 22],
};
const wider = (stops, by) => stops.map((v, i) => (i % 2 ? +(v + by(stops[i - 1])).toFixed(2) : v));
const edge = (zoom) => (zoom < 12 ? 0.6 : zoom < 14 ? 0.9 : 1.2);

function buildStyle(flavour) {
  const c = PALETTES[flavour];
  const fill = (id, kinds, color, more = {}) => ({
    id,
    type: 'fill',
    source: 'warsaw',
    'source-layer': 'landuse',
    filter: kind(...kinds),
    paint: { 'fill-color': color, ...more },
  });
  const line = (id, filter, paint, more = {}) => ({
    id,
    type: 'line',
    source: 'warsaw',
    'source-layer': 'roads',
    filter: ['all', ...filter],
    layout: { 'line-join': 'round', 'line-cap': 'round' },
    paint,
    ...more,
  });

  // From the least road to the greatest: a greater one is drawn over the ends of a lesser one.
  const classes = [
    ['service', 14.8, detail('service', 'driveway', 'alley', 'raceway'), c.street, c.streetEdge],
    ['side', 12, detail(...SIDE_STREETS), c.street, c.streetEdge],
    ['tertiary', 11, detail('tertiary', 'tertiary_link'), c.street, c.streetEdge],
    ['secondary', 10, detail('secondary', 'secondary_link'), c.main, c.mainEdge],
    [
      'primary',
      9,
      detail('primary', 'primary_link', 'trunk_link', 'motorway_link'),
      c.main,
      c.mainEdge,
    ],
    ['motorway', 9, detail('motorway', 'trunk'), c.motorway, c.motorwayEdge],
  ];
  const soft = (name) => (name === 'service' ? { 'line-opacity': fade(14.8, 15.3) } : {});
  const edges = classes.map(([name, minzoom, filter, , color]) =>
    line(
      `road-${name}-edge`,
      [filter, not('tunnel')],
      { 'line-color': color, 'line-width': zooms(...wider(WIDTHS[name], edge)), ...soft(name) },
      { minzoom: name === 'side' ? 12.5 : Math.max(minzoom, 11) },
    ),
  );
  const roads = classes.map(([name, minzoom, filter, color]) =>
    line(
      `road-${name}`,
      [filter, not('tunnel')],
      { 'line-color': color, 'line-width': zooms(...WIDTHS[name]), ...soft(name) },
      { minzoom },
    ),
  );

  const text = (id, layer, filter, layout, paint, more = {}) => ({
    id,
    type: 'symbol',
    source: 'warsaw',
    'source-layer': layer,
    filter,
    layout: { 'text-field': get('name'), 'text-font': [FONTS.medium], ...layout },
    paint: { 'text-halo-color': c.land, 'text-halo-width': 1.4, 'text-halo-blur': 0.4, ...paint },
    ...more,
  });
  const along = {
    'symbol-placement': 'line',
    'text-max-angle': 30,
    'symbol-spacing': 380,
    'text-padding': 6,
  };
  const ramp = (...stops) => ['interpolate', ['linear'], ['zoom'], ...stops];
  const patch = { 'text-size': ramp(13, 10.5, 17, 13), 'text-max-width': 7, 'text-padding': 12 };
  const caps = {
    'text-letter-spacing': 0.14,
    'text-transform': 'uppercase',
    'text-max-width': 8,
    'text-padding': 8,
  };

  return {
    version: 8,
    name: `Tramio ${flavour}`,
    center: [21.01, 52.231],
    zoom: 13,
    sources: { warsaw: { type: 'vector', url: '{{tiles}}', attribution: '© OpenStreetMap' } },
    glyphs: '{{glyphs}}/{fontstack}/{range}.pbf',
    layers: [
      { id: 'land', type: 'background', paint: { 'background-color': c.land } },
      fill('land-farm', ['farmland'], c.farm),
      fill('land-built', ['industrial', 'railway'], c.built),
      fill('land-school', ['school', 'university', 'college'], c.school),
      fill('land-hospital', ['hospital'], c.hospital),
      fill('land-airport', ['aerodrome', 'airfield'], c.airport),
      fill('land-allotments', ['allotments'], c.allotment),
      fill('land-grass', ['grass', 'grassland', 'meadow', 'scrub', 'wetland'], c.grass),
      fill(
        'land-park',
        ['park', 'garden', 'zoo', 'golf_course', 'village_green', 'recreation_ground', 'dog_park'],
        c.park,
      ),
      fill('land-cemetery', ['cemetery'], c.cemetery),
      fill('land-wood', ['wood', 'forest'], c.wood),
      fill('land-sand', ['sand', 'beach'], c.sand),
      fill('land-pitch', ['pitch', 'playground'], c.pitch, { 'fill-opacity': fade(13, 14.5) }),
      fill('land-plaza', ['pedestrian', 'platform', 'pier'], c.plaza),
      fill('land-runway', ['runway', 'taxiway'], c.runway),
      {
        id: 'water-line',
        type: 'line',
        source: 'warsaw',
        'source-layer': 'water',
        minzoom: 12,
        filter: [
          'all',
          ['==', ['geometry-type'], 'LineString'],
          not('tunnel'),
          kind('stream', 'canal', 'river'),
        ],
        layout: { 'line-join': 'round', 'line-cap': 'round' },
        paint: { 'line-color': c.water, 'line-width': zooms(12, 0.6, 14, 1.4, 17, 5) },
      },
      {
        id: 'water',
        type: 'fill',
        source: 'warsaw',
        'source-layer': 'water',
        filter: ['==', ['geometry-type'], 'Polygon'],
        paint: { 'fill-color': c.water },
      },
      {
        id: 'buildings',
        type: 'fill',
        source: 'warsaw',
        'source-layer': 'buildings',
        minzoom: 14.4,
        paint: { 'fill-color': c.building, 'fill-opacity': fade(14.4, 14.9) },
      },
      line(
        'path',
        [kind('path'), not('tunnel')],
        {
          'line-color': c.path,
          'line-width': zooms(14, 0.6, 16, 1.6, 18, 4),
          'line-opacity': fade(14, 15),
        },
        { minzoom: 14 },
      ),
      line(
        'tunnel-edge',
        [kind('highway', 'major_road'), ['has', 'tunnel']],
        {
          'line-color': c.tunnelEdge,
          'line-width': zooms(...wider(WIDTHS.secondary, edge)),
          'line-dasharray': [1.2, 1],
        },
        { minzoom: 13, layout: { 'line-join': 'round', 'line-cap': 'butt' } },
      ),
      line(
        'tunnel',
        [kind('highway', 'major_road'), ['has', 'tunnel']],
        {
          'line-color': c.tunnel,
          'line-width': zooms(...WIDTHS.secondary),
        },
        { minzoom: 13 },
      ),
      line(
        'rail',
        [detail('rail', 'narrow_gauge'), not('tunnel'), not('bridge')],
        {
          'line-color': c.rail,
          'line-width': zooms(11, 0.6, 14, 1, 17, 1.8),
          'line-opacity': ['case', ['has', 'siding'], 0.5, 1],
        },
        { minzoom: 11 },
      ),
      ...edges,
      ...roads,
      line(
        'rail-bridge',
        [detail('rail', 'narrow_gauge'), ['has', 'bridge']],
        {
          'line-color': c.rail,
          'line-width': zooms(11, 0.6, 14, 1, 17, 1.8),
        },
        { minzoom: 11 },
      ),
      line(
        'tram',
        [detail('tram'), not('tunnel')],
        {
          'line-color': ramp(11, c.tramFar, 14, c.tram),
          'line-width': zooms(11, 0.5, 13, 0.8, 15, 1, 17, 1.6),
        },
        { minzoom: 11 },
      ),

      {
        id: 'station',
        type: 'circle',
        source: 'warsaw',
        'source-layer': 'pois',
        minzoom: 13.5,
        filter: kind('metro', 'train'),
        paint: {
          'circle-color': c.land,
          'circle-stroke-color': c.stationText,
          'circle-radius': zooms(13.5, 2, 15, 3, 17, 4),
          'circle-stroke-width': zooms(13.5, 1.3, 16, 2),
        },
      },

      // The app puts its route line and pins right before this layer, which draws nothing.
      {
        id: 'labels-start',
        type: 'background',
        layout: { visibility: 'none' },
        paint: { 'background-color': c.land },
      },

      text(
        'label-street',
        'roads',
        kind('minor_road'),
        { ...along, 'text-size': ramp(14.5, 10.5, 17, 13) },
        { 'text-color': c.streetText },
        { minzoom: 14.5 },
      ),
      text(
        'label-main-street',
        'roads',
        kind('major_road', 'highway'),
        { ...along, 'text-size': ramp(13, 10.5, 15, 12, 17, 14) },
        { 'text-color': c.mainText },
        { minzoom: 13 },
      ),
      text(
        'label-river',
        'water',
        kind('river'),
        {
          ...along,
          'symbol-spacing': 360,
          'text-letter-spacing': 0.18,
          'text-size': ramp(11, 11.5, 15, 15),
        },
        { 'text-color': c.waterText, 'text-halo-color': c.water },
        { minzoom: 10.5 },
      ),
      text(
        'label-square',
        'pois',
        kind('square'),
        patch,
        { 'text-color': c.parkText },
        { minzoom: 16 },
      ),
      text(
        'label-cemetery',
        'pois',
        kind('cemetery'),
        patch,
        { 'text-color': c.cemeteryText },
        { minzoom: 14 },
      ),
      text(
        'label-park',
        'pois',
        kind('park'),
        patch,
        { 'text-color': c.parkText },
        { minzoom: 13 },
      ),
      text(
        'label-quarter',
        'places',
        kind('quarter'),
        { ...caps, 'text-size': 10 },
        { 'text-color': c.districtText },
        { minzoom: 13.5, maxzoom: 16 },
      ),
      text(
        'label-station',
        'pois',
        kind('metro', 'train'),
        {
          // As the stops above them are called: "Metro Centrum".
          'text-field': ['case', kind('metro'), ['concat', 'Metro ', get('name')], get('name')],
          'text-size': ramp(13, 10.5, 17, 13),
          'text-max-width': 8,
          'text-anchor': 'top',
          'text-offset': [0, 0.55],
          'text-padding': 4,
        },
        { 'text-color': c.stationText },
        { minzoom: 13.5 },
      ),
      text(
        'label-village',
        'places',
        kind('village'),
        { 'text-size': 11, 'text-padding': 12 },
        { 'text-color': c.districtText },
        { minzoom: 12.5, maxzoom: 15 },
      ),
      text(
        'label-district',
        'places',
        kind('district'),
        { ...caps, 'text-size': ramp(10, 9.5, 13, 11.5), 'text-font': [FONTS.semibold] },
        { 'text-color': c.districtText },
        // The whole city fits a phone just above zoom 10: there these say which part is which.
        { minzoom: 10, maxzoom: 13.5 },
      ),
      text(
        'label-town',
        'places',
        kind('town'),
        { 'text-size': ramp(9, 11, 13, 14) },
        { 'text-color': c.townText },
        { maxzoom: 14 },
      ),
      text(
        'label-city',
        'places',
        kind('city'),
        { 'text-size': 17, 'text-font': [FONTS.semibold] },
        { 'text-color': c.townText },
        { maxzoom: 10 },
      ),
    ],
  };
}

function buildStyles() {
  for (const flavour of Object.keys(PALETTES)) {
    const { layers, ...head } = buildStyle(flavour);
    const top = JSON.stringify(head, null, 2).slice(0, -2);
    const body = layers.map((l) => `    ${JSON.stringify(l)}`).join(',\n');
    writeFileSync(join(HERE, `style-${flavour}.json`), `${top},\n  "layers": [\n${body}\n  ]\n}\n`);
  }
}

// -------------------------------------------------------------------- check

/** Enough of the MapLibre expressions to run the filters and labels written above. */
function evaluate(e, f) {
  if (!Array.isArray(e)) return e;
  const [op, ...args] = e,
    of = (x) => evaluate(x, f);
  switch (op) {
    case 'all':
      return args.every(of);
    case '!':
      return !of(args[0]);
    case '==':
      return of(args[0]) === of(args[1]);
    case 'in':
      return of(args[1]).includes(of(args[0]));
    case 'has':
      return args[0] in f.props;
    case 'get':
      return f.props[args[0]];
    case 'literal':
      return args[0];
    case 'concat':
      return args.map(of).join('');
    case 'case':
      return of(args[0]) ? of(args[1]) : of(args[2]);
    case 'geometry-type':
      return [, 'Point', 'LineString', 'Polygon'][f.type];
    default:
      throw new Error(`check cannot read "${op}"`);
  }
}

function check() {
  const archive = openArchive(ARCHIVE);
  const styles = Object.keys(PALETTES).map((name) =>
    JSON.parse(readFileSync(join(HERE, `style-${name}.json`), 'utf8')),
  );
  const [{ layers }] = styles,
    problems = new Set(),
    letters = new Map();
  const shape = (l) => JSON.stringify([l.id, l.type, l.filter, l.layout, l.minzoom, l.maxzoom]);
  if (layers.some((l, i) => shape(l) !== shape(styles[1].layers[i])))
    problems.add('light and dark differ in more than colour');
  if (!layers.some((l) => l.id === 'labels-start')) problems.add('no layer labels-start');

  const drawn = new Map(layers.filter((l) => l.source).map((l) => [l, 0]));
  for (const id of archive.ids) {
    const [z, x, y] = idToTile(id);
    const tile = archive.get(z, x, y);
    for (const layer of drawn.keys()) {
      if (z < Math.min(MAX_ZOOM, Math.floor(layer.minzoom ?? 0)) || z >= (layer.maxzoom ?? 99))
        continue;
      for (const feature of tile[layer['source-layer']] ?? []) {
        if (layer.filter && !evaluate(layer.filter, feature)) continue;
        // The deepest tiles are enlarged, so they serve every zoom from there on.
        drawn.set(layer, drawn.get(layer) + 1);
        if (layer.type !== 'symbol') continue;
        const text = evaluate(layer.layout['text-field'], feature);
        const cased = layer.layout['text-transform'] === 'uppercase' ? text?.toUpperCase() : text;
        for (const letter of cased ?? '') {
          for (const font of layer.layout['text-font'])
            letters.set(`${font} ${letter.codePointAt(0)}`, cased);
        }
      }
    }
  }
  for (const [layer, count] of drawn)
    if (!count) problems.add(`layer ${layer.id} finds nothing in the tiles`);

  const have = new Map();
  for (const font of readdirSync(join(HERE, 'fonts')).filter((f) => !f.includes('.'))) {
    for (const file of readdirSync(join(HERE, 'fonts', font))) {
      for (const [, stack] of fields(readFileSync(join(HERE, 'fonts', font, file)))) {
        for (const [f, glyph] of fields(stack))
          if (f === 3) have.set(`${font} ${[...fields(glyph)][0][1]}`, true);
      }
    }
  }
  const codes = new Set();
  for (const [letter, label] of letters) {
    const [font, code] = letter.split(' '),
      start = Math.floor(code / 256) * 256;
    codes.add(+code);
    if (!existsSync(join(HERE, 'fonts', font, `${start}-${start + 255}.pbf`)))
      problems.add(`${font} has no range ${start}-${start + 255}, "${label}" blanks its tile`);
    else if (!have.has(letter))
      problems.add(
        `${font} has no letter U+${(+code).toString(16).padStart(4, '0')}, in "${label}"`,
      );
  }
  const ranges = [...new Set([...codes].map((c) => Math.floor(c / 256) * 256))].sort(
    (a, b) => a - b,
  );
  console.log(
    `${archive.ids.length} tiles, ${drawn.size} layers, ${codes.size} letters from ranges ${ranges.join(', ')}`,
  );
  for (const problem of problems) console.error(problem);
  process.exitCode = problems.size ? 1 : 0;
}

const [, , step, input] = process.argv;
if (step === 'tiles' && input) buildTiles(input);
else if (step === 'fonts' && input) buildFonts(input);
else if (step === 'styles') buildStyles();
else if (step === 'check') check();
else {
  console.error('usage: build-map.mjs tiles <extract.pmtiles> | fonts <folder> | styles | check');
  process.exitCode = 2;
}
