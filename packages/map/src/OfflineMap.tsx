/**
 * OfflineMap — React Native component wrapping MapLibre GL Native with
 * offline vector tiles, either bundled in the app or served from
 * Storage_Manager.
 *
 * Overlays (route polyline, POI markers, user position) are rendered as
 * GeoJSON ShapeSources so the ride UI stays useful even when corridor tiles
 * are sparse. OSM attribution is a static in-app label (no network).
 *
 * @see Requirements 3.2, 4.1, 4.4
 */

import React, { useCallback, useEffect, useMemo, useState } from 'react';
import { StyleSheet, Text, TouchableOpacity, View } from 'react-native';
import MapLibreGL from '@maplibre/maplibre-react-native';

import type { MapColors, OfflineMapProps } from './types';
import { resolveOfflineTileSource, buildOfflineStyle } from './tileSource';
import { poisToFeatureCollection, positionToPointFeature, routeToLineStringFeature } from './geo';

MapLibreGL.setAccessToken(null);

const DEFAULT_COLORS: MapColors = {
  route: '#1e3a5f',
  poi: '#2563eb',
  poiNext: '#c2410c',
  poiDone: '#9ca3af',
  user: '#b91c1c',
  outline: '#ffffff',
  label: '#1f2937',
};

const EMPTY_STYLE = { version: 8, sources: {}, layers: [] };
/** The bundled tiles start one zoom level below this. */
const BUNDLED_MIN_ZOOM = 9;
/** Longer than the 500 ms MapLibre waits before it reports the end of a drag. */
const RECENTER_GRACE_MS = 1000;
/** Must match a folder in assets/map/fonts. */
const LABEL_FONT = ['NotoSans-Medium'];

function overlayStyles(c: MapColors) {
  return {
    routeCasing: {
      lineColor: c.outline,
      lineWidth: 9,
      lineOpacity: 0.9,
      lineCap: 'round',
      lineJoin: 'round',
    },
    routeLine: {
      lineColor: c.route,
      lineWidth: 5,
      lineCap: 'round',
      lineJoin: 'round',
    },
    poiDone: {
      circleRadius: 5,
      circleColor: c.poiDone,
      circleStrokeWidth: 1.5,
      circleStrokeColor: c.outline,
    },
    poiAhead: {
      circleRadius: 7,
      circleColor: c.poi,
      circleStrokeWidth: 2,
      circleStrokeColor: c.outline,
    },
    poiNext: {
      circleRadius: 10,
      circleColor: c.poiNext,
      circleStrokeWidth: 3,
      circleStrokeColor: c.outline,
    },
    poiLabel: {
      textField: ['get', 'label'],
      textFont: LABEL_FONT,
      textSize: 13,
      textColor: c.label,
      textHaloColor: c.outline,
      textHaloWidth: 1.5,
      textOffset: [0, 1.1],
      textAnchor: 'top',
      textMaxWidth: 9,
      textOptional: true,
    },
    userHalo: { circleRadius: 18, circleColor: c.user, circleOpacity: 0.2 },
    userDot: {
      circleRadius: 8,
      circleColor: c.user,
      circleStrokeWidth: 3,
      circleStrokeColor: c.outline,
    },
  };
}

/**
 * OfflineMap renders a MapLibre GL Native map view configured to serve
 * vector tiles exclusively from the local Offline_Pack store, plus tour
 * overlays for route / POIs / rider position.
 */
export function OfflineMap({
  bundledStyleUrl,
  tilePack,
  docsDir,
  colors,
  bounds,
  style,
  initialCenter,
  initialZoom = 14,
  tourActive = true,
  onMapReady,
  route,
  pois,
  userPosition,
  recenterLabel = 'Recenter map on your position',
}: OfflineMapProps): React.JSX.Element {
  const overlay = useMemo(() => overlayStyles({ ...DEFAULT_COLORS, ...colors }), [colors]);
  const [followUser, setFollowUser] = useState(true);
  const hadUserPosition = React.useRef(false);
  const recenteredAtMs = React.useRef(0);

  const bundleId = tilePack?.bundleId;
  const version = tilePack?.version;
  const mapStyle = useMemo(() => {
    if (bundledStyleUrl !== undefined) return bundledStyleUrl;
    if (docsDir === undefined || bundleId === undefined || version === undefined) {
      return EMPTY_STYLE;
    }
    const tileSource = resolveOfflineTileSource(docsDir, { bundleId, version });
    return tileSource.valid ? buildOfflineStyle(tileSource.tileUrl) : EMPTY_STYLE;
  }, [bundledStyleUrl, docsDir, bundleId, version]);

  const handleMapReady = useCallback(() => {
    onMapReady?.();
  }, [onMapReady]);

  const centerCoordinate = useMemo((): [number, number] | null => {
    if (followUser && userPosition) {
      return [userPosition[1], userPosition[0]];
    }
    if (initialCenter) {
      return [initialCenter[1], initialCenter[0]];
    }
    if (userPosition) {
      return [userPosition[1], userPosition[0]];
    }
    return null;
  }, [followUser, userPosition, initialCenter]);

  // Re-enable follow when a tour first gains a fix.
  useEffect(() => {
    if (userPosition && !hadUserPosition.current) {
      hadUserPosition.current = true;
      setFollowUser(true);
    }
    if (!userPosition) {
      hadUserPosition.current = false;
    }
  }, [userPosition]);

  const cameraBounds = useMemo(() => {
    if (!bounds) return null;
    const pad = 28;
    return {
      ne: [bounds.ne[1], bounds.ne[0]] as [number, number],
      sw: [bounds.sw[1], bounds.sw[0]] as [number, number],
      paddingLeft: pad,
      paddingRight: pad,
      paddingTop: pad,
      paddingBottom: pad,
    };
  }, [bounds]);

  // The camera reads its defaults once, when the map mounts.
  const [cameraDefaults] = useState(() =>
    cameraBounds
      ? { bounds: cameraBounds }
      : { zoomLevel: initialZoom, ...(centerCoordinate ? { centerCoordinate } : {}) },
  );

  const routeShape = useMemo(() => {
    if (!route || route.length < 2) return null;
    return routeToLineStringFeature(route);
  }, [route]);

  const poisShape = useMemo(() => {
    if (!pois || pois.length === 0) return null;
    return poisToFeatureCollection(pois);
  }, [pois]);

  const userShape = useMemo(() => {
    if (!userPosition) return null;
    return positionToPointFeature(userPosition);
  }, [userPosition]);

  // Heard at the start of a gesture too, or the next fix pulls the map back
  // from under the rider's finger.
  const handleRegionChange = useCallback(
    (feature: GeoJSON.Feature<GeoJSON.Point, { isUserInteraction?: boolean }>) => {
      // The end of a drag is reported late, possibly after a tap on recenter.
      const late = Date.now() - recenteredAtMs.current < RECENTER_GRACE_MS;
      if (feature.properties?.isUserInteraction === true && !late) {
        setFollowUser(false);
      }
    },
    [],
  );

  const showRecenter = !bounds && userPosition != null && !followUser;

  return (
    <View
      style={[styles.container, style]}
      accessibilityRole="image"
      accessibilityLabel={tourActive ? 'Offline map view' : 'Map view'}
    >
      <MapLibreGL.MapView
        // A new style on a live map puts the overlays back in the wrong order.
        key={bundledStyleUrl ?? 'pack'}
        style={styles.map}
        mapStyle={mapStyle}
        logoEnabled={false}
        // Built-in attribution can open network links; use static overlay instead.
        attributionEnabled={false}
        compassEnabled={false}
        rotateEnabled={false}
        pitchEnabled={false}
        onDidFinishLoadingMap={handleMapReady}
        onRegionWillChange={handleRegionChange}
        onRegionDidChange={handleRegionChange}
      >
        <MapLibreGL.Camera
          defaultSettings={cameraDefaults}
          {...(bundledStyleUrl !== undefined ? { minZoomLevel: BUNDLED_MIN_ZOOM } : {})}
          {...(!cameraBounds && followUser && centerCoordinate
            ? {
                centerCoordinate,
                zoomLevel: initialZoom,
                animationDuration: 900,
                animationMode: 'easeTo',
              }
            : {})}
        />

        {routeShape ? (
          <MapLibreGL.ShapeSource id="tramio-route" shape={routeShape}>
            <MapLibreGL.LineLayer id="tramio-route-casing" style={overlay.routeCasing} />
            <MapLibreGL.LineLayer id="tramio-route-line" style={overlay.routeLine} />
          </MapLibreGL.ShapeSource>
        ) : null}

        {poisShape ? (
          <MapLibreGL.ShapeSource id="tramio-pois" shape={poisShape}>
            <MapLibreGL.CircleLayer
              id="tramio-pois-done"
              filter={['==', ['get', 'consumed'], 1]}
              style={overlay.poiDone}
            />
            <MapLibreGL.CircleLayer
              id="tramio-pois-ahead"
              filter={['all', ['!=', ['get', 'consumed'], 1], ['!=', ['get', 'highlight'], 1]]}
              style={overlay.poiAhead}
            />
            <MapLibreGL.CircleLayer
              id="tramio-pois-next"
              filter={['==', ['get', 'highlight'], 1]}
              style={overlay.poiNext}
            />
            {bundledStyleUrl !== undefined ? (
              <MapLibreGL.SymbolLayer id="tramio-pois-label" style={overlay.poiLabel} />
            ) : null}
          </MapLibreGL.ShapeSource>
        ) : null}

        {userShape ? (
          <MapLibreGL.ShapeSource id="tramio-user" shape={userShape}>
            <MapLibreGL.CircleLayer id="tramio-user-halo" style={overlay.userHalo} />
            <MapLibreGL.CircleLayer id="tramio-user-dot" style={overlay.userDot} />
          </MapLibreGL.ShapeSource>
        ) : null}
      </MapLibreGL.MapView>

      {showRecenter ? (
        <TouchableOpacity
          style={styles.recenterButton}
          onPress={() => {
            recenteredAtMs.current = Date.now();
            setFollowUser(true);
          }}
          accessibilityRole="button"
          accessibilityLabel={recenterLabel}
        >
          <Text style={styles.recenterText}>◎</Text>
        </TouchableOpacity>
      ) : null}

      {/* Static OSM attribution — no outbound requests (Req 3.2 / 4.x). */}
      <View
        style={styles.attribution}
        pointerEvents="none"
        accessibilityLabel="Map data from OpenStreetMap contributors"
      >
        <Text style={styles.attributionText}>© OpenStreetMap</Text>
      </View>
    </View>
  );
}

const styles = StyleSheet.create({
  container: {
    flex: 1,
    overflow: 'hidden',
    backgroundColor: '#e8e6e1',
  },
  map: {
    flex: 1,
  },
  recenterButton: {
    position: 'absolute',
    bottom: 16,
    right: 14,
    width: 48,
    height: 48,
    borderRadius: 24,
    backgroundColor: '#ffffff',
    alignItems: 'center',
    justifyContent: 'center',
    elevation: 4,
  },
  recenterText: {
    color: '#0f3d3e',
    fontSize: 26,
    lineHeight: 30,
  },
  attribution: {
    position: 'absolute',
    left: 8,
    bottom: 6,
    backgroundColor: 'rgba(255,255,255,0.82)',
    paddingHorizontal: 6,
    paddingVertical: 2,
    borderRadius: 3,
  },
  attributionText: {
    fontSize: 10,
    color: '#4b5563',
  },
});
