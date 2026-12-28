// @ts-check
const fs = require('fs');
const path = require('path');
const { withAppBuildGradle, withDangerousMod } = require('@expo/config-plugins');

/**
 * Copies `assets/map` into the Android app's assets, where MapLibre reads it
 * through `asset://map/...` URLs. The tile archive is stored uncompressed
 * because it is read by byte range.
 *
 * @type {import('@expo/config-plugins').ConfigPlugin}
 */
const withOfflineMap = (config) => {
  config = withDangerousMod(config, [
    'android',
    (modConfig) => {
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
      fs.cpSync(from, to, { recursive: true });
      return modConfig;
    },
  ]);
  return withAppBuildGradle(config, (modConfig) => {
    const marker = '// tramio: offline map tiles are read by byte range';
    if (!modConfig.modResults.contents.includes(marker)) {
      modConfig.modResults.contents += `\n${marker}\nandroid { androidResources { noCompress 'pmtiles' } }\n`;
    }
    return modConfig;
  });
};

module.exports = withOfflineMap;
module.exports.default = withOfflineMap;
