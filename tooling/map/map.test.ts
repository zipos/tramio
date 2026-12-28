/** The offline map as the app gets it: every URL is local, every label has its letters. */
import { mkdtempSync, readFileSync, readdirSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

// eslint-disable-next-line @typescript-eslint/no-var-requires
const { unpackTiles } = require('../../plugins/withOfflineMap.js') as {
  unpackTiles(archive: string, to: string): Promise<number>;
};

const MAP = join(__dirname, '..', '..', 'assets', 'map');

/** Fields of a protobuf message, as [number, value]. */
function* fields(buf: Uint8Array): Generator<[number, number | Uint8Array]> {
  let at = 0;
  const varint = (): number => {
    let value = 0;
    let scale = 1;
    for (;;) {
      const byte = buf[at++]!;
      value += (byte & 127) * scale;
      if (byte < 128) return value;
      scale *= 128;
    }
  };
  while (at < buf.length) {
    const tag = varint();
    const wire = tag & 7;
    if (wire === 0) yield [tag >> 3, varint()];
    else {
      const length = wire === 2 ? varint() : wire === 1 ? 8 : 4;
      yield [tag >> 3, buf.subarray(at, at + length)];
      at += length;
    }
  }
}

function packed(buf: Uint8Array): number[] {
  const out: number[] = [];
  let value = 0;
  let scale = 1;
  for (const byte of buf) {
    value += (byte & 127) * scale;
    scale *= 128;
    if (byte < 128) {
      out.push(value);
      value = 0;
      scale = 1;
    }
  }
  return out;
}

/** Every text a map label could show: names and house numbers. */
function labels(tile: Uint8Array): string[] {
  const text = (bytes: number | Uint8Array): string => Buffer.from(bytes as Uint8Array).toString();
  const found: string[] = [];
  for (const [kind, layer] of fields(tile)) {
    if (kind !== 3) continue;
    const keys: string[] = [];
    const values: (string | null)[] = [];
    const features: Uint8Array[] = [];
    for (const [field, value] of fields(layer as Uint8Array)) {
      if (field === 2) features.push(value as Uint8Array);
      if (field === 3) keys.push(text(value));
      if (field === 4) {
        const string = [...fields(value as Uint8Array)].find(([type]) => type === 1);
        values.push(string ? text(string[1]) : null);
      }
    }
    for (const feature of features) {
      const tags = [...fields(feature)].find(([field]) => field === 2);
      const pairs = tags ? packed(tags[1] as Uint8Array) : [];
      for (let i = 0; i < pairs.length; i += 2) {
        const value = values[pairs[i + 1]!];
        if (['name', 'addr_housenumber'].includes(keys[pairs[i]!]!) && value) found.push(value);
      }
    }
  }
  return found;
}

describe('the bundled offline map', () => {
  let folder: string;
  beforeAll(async () => {
    folder = mkdtempSync(join(tmpdir(), 'tramio-tiles-'));
    await unpackTiles(join(MAP, 'warsaw.pmtiles'), folder);
  });
  afterAll(() => rmSync(folder, { recursive: true, force: true }));

  const styles = ['light', 'dark'].map((flavor) => ({
    flavor,
    style: JSON.parse(readFileSync(join(MAP, `style-${flavor}.json`), 'utf8')) as {
      glyphs: string;
      sources: { protomaps: { tiles: string[]; minzoom: number; maxzoom: number; url?: string } };
      layers: { layout?: { 'text-font'?: string[] } }[];
    },
  }));

  it.each(styles)('$flavor style reads unpacked tiles and fonts from the app', ({ style }) => {
    const { tiles, url } = style.sources.protomaps;
    expect(url).toBeUndefined();
    expect(tiles).toEqual(['asset://map/tiles/{z}/{x}/{y}.pbf']);
    expect(style.glyphs).toBe('asset://map/fonts/{fontstack}/{range}.pbf');
    expect(JSON.stringify(style)).not.toMatch(/https?:|pmtiles:/);
  });

  it('has a font range for every letter on the map', () => {
    const { minzoom, maxzoom } = styles[0]!.style.sources.protomaps;
    const missing = new Map<string, string>();
    const fonts = new Set(
      styles.flatMap(({ style }) => style.layers.flatMap((l) => l.layout?.['text-font'] ?? [])),
    );
    expect(fonts.size).toBeGreaterThan(0);
    const ranges = [...fonts].map((font) => new Set(readdirSync(join(MAP, 'fonts', font))));
    let seen = 0;
    for (let z = minzoom; z <= maxzoom; z++) {
      for (const x of readdirSync(join(folder, String(z)))) {
        for (const y of readdirSync(join(folder, String(z), x))) {
          for (const label of labels(readFileSync(join(folder, String(z), x, y)))) {
            seen++;
            for (const letter of label) {
              const start = Math.floor(letter.codePointAt(0)! / 256) * 256;
              const range = `${start}-${start + 255}.pbf`;
              if (!ranges.every((have) => have.has(range))) missing.set(range, label);
            }
          }
        }
      }
    }
    expect(seen).toBeGreaterThan(1000);
    expect([...missing]).toEqual([]);
  });
});
