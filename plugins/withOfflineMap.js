// @ts-check
const fs = require('fs');
const path = require('path');
const { withDangerousMod } = require('@expo/config-plugins');

/**
 * Unpacks a PMTiles archive into `<to>/{z}/{x}/{y}.pbf`.
 *
 * @param {string} archive
 * @param {string} to
 */
async function unpackTiles(archive, to) {
  const { PMTiles } = require('pmtiles');
  const file = await fs.promises.open(archive);
  try {
    const tiles = new PMTiles({
      getKey: () => archive,
      getBytes: async (offset, length) => {
        const bytes = new Uint8Array(length);
        const { bytesRead } = await file.read(bytes, 0, length, offset);
        return { data: bytes.buffer.slice(0, bytesRead) };
      },
    });
    const header = await tiles.getHeader();
    const columnOf = (lon, z) => Math.floor(((lon + 180) / 360) * 2 ** z);
    const rowOf = (lat, z) => {
      const y = Math.asinh(Math.tan((lat * Math.PI) / 180)) / Math.PI;
      return Math.floor(((1 - y) / 2) * 2 ** z);
    };
    let written = 0;
    for (let z = header.minZoom; z <= header.maxZoom; z++) {
      const last = 2 ** z - 1;
      // One tile of margin, because the header rounds the bounds.
      const x1 = Math.min(last, columnOf(header.maxLon, z) + 1);
      const y1 = Math.min(last, rowOf(header.minLat, z) + 1);
      for (let x = Math.max(0, columnOf(header.minLon, z) - 1); x <= x1; x++) {
        for (let y = Math.max(0, rowOf(header.maxLat, z) - 1); y <= y1; y++) {
          const tile = await tiles.getZxy(z, x, y);
          if (!tile) continue;
          const folder = path.join(to, String(z), String(x));
          fs.mkdirSync(folder, { recursive: true });
          fs.writeFileSync(path.join(folder, `${y}.pbf`), new Uint8Array(tile.data));
          written++;
        }
      }
    }
    if (written !== header.numAddressedTiles) {
      throw new Error(`${archive}: unpacked ${written} of ${header.numAddressedTiles} tiles`);
    }
    return written;
  } finally {
    await file.close();
  }
}

/**
 * Copies `assets/map` into the Android app's assets, where MapLibre reads it
 * through `asset://map/...` URLs.
 *
 * The tiles go in one by one. MapLibre Android 11 ignores byte ranges for
 * assets, so `pmtiles://asset://` hands it the whole archive and it aborts.
 *
 * @type {import('@expo/config-plugins').ConfigPlugin}
 */
const withOfflineMap = (config) =>
  withDangerousMod(config, [
    'android',
    async (modConfig) => {
      const from = path.join(modConfig.modRequest.projectRoot, 'assets', 'map');
      const to = path.join(
        modConfig.modRequest.platformProjectRoot,
        'app',
        'src',
        'main',
        'assets',
        'map',
      );
      fs.rmSync(to, { recursive: true, force: true });
      fs.cpSync(from, to, { recursive: true, filter: (file) => !file.endsWith('.pmtiles') });
      await unpackTiles(path.join(from, 'warsaw.pmtiles'), path.join(to, 'tiles'));
      return modConfig;
    },
  ]);

module.exports = withOfflineMap;
module.exports.default = withOfflineMap;
module.exports.unpackTiles = unpackTiles;
