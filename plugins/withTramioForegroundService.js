// @ts-check
const { AndroidConfig, withAndroidManifest } = require('@expo/config-plugins');

/**
 * Tours run inside expo-location's foreground service. That service only
 * declares the `location` type, but it also keeps narration playing while the
 * phone is locked, so declare `mediaPlayback` as well. Android 15 and later
 * check for a suitable foreground service before they let an app in the
 * background take audio focus.
 *
 * The entry is merged into the library's own <service> declaration.
 *
 * Validates: Requirements 12.1, 12.2, 12.4
 *
 * @type {import('@expo/config-plugins').ConfigPlugin}
 */
const withTramioForegroundService = (config) => {
  return withAndroidManifest(config, (modConfig) => {
    const manifest = AndroidConfig.Manifest.ensureToolsAvailable(modConfig.modResults);
    const application = AndroidConfig.Manifest.getMainApplicationOrThrow(manifest);

    const SERVICE_NAME = 'expo.modules.location.services.LocationTaskService';
    const attributes = {
      'android:name': SERVICE_NAME,
      'android:exported': 'false',
      'android:foregroundServiceType': 'location|mediaPlayback',
      'tools:replace': 'android:foregroundServiceType',
    };

    const services = (application.service ?? []).filter(
      (service) => service.$ && service.$['android:name'] !== SERVICE_NAME,
    );
    application.service = [...services, { $: /** @type {any} */ (attributes) }];

    modConfig.modResults = manifest;
    return modConfig;
  });
};

module.exports = withTramioForegroundService;
module.exports.default = withTramioForegroundService;
