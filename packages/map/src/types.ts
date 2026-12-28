/**
 * Types for the @tramio/map package.
 *
 * The map layer renders MapLibre GL Native with offline vector tiles
 * served from Storage_Manager's pack store. No outbound tile requests
 * are issued during an active tour (Req 3.2). No dependency on Google
 * Maps Platform, Apple MapKit, or Mapbox commercial tiles (Req 4.4).
 *
 * @see design.md "### Storage_Manager"
 * @see Requirements 3.2, 4.1, 4.4
 */

import type { ViewStyle } from 'react-native';

/**
 * Identifies the offline tile pack to use. Resolves to the tile
 * directory at `${docs}/packs/{bundleId}/{version}/tiles/`.
 */
export interface TilePackRef {
  /** The Content_Bundle identifier (e.g. "wroclaw-tram-7-east"). */
  bundleId: string;
  /** The Content_Bundle version (e.g. "1.4.2"). */
  version: string;
}

/**
 * A POI marker to render on the map. Circle geometry with an optional
 * consumed flag to distinguish already-played POIs.
 */
export interface PoiMarker {
  poiId: string;
  center: readonly [number, number];
  radiusMeters: number;
  consumed?: boolean;
  /** Emphasize the next landmark ahead. */
  highlight?: boolean;
  /** Name drawn next to the marker. Needs a style with bundled fonts. */
  label?: string;
}

/** South-west and north-east corners as [lat, lon]. */
export interface MapBounds {
  sw: readonly [number, number];
  ne: readonly [number, number];
}

export interface MapColors {
  route: string;
  poi: string;
  poiNext: string;
  poiDone: string;
  user: string;
  outline: string;
  label: string;
}

/**
 * Props for the OfflineMap component.
 */
export interface OfflineMapProps {
  /** Screen-reader name of the button that returns to the rider's position. */
  recenterLabel?: string;
  /**
   * Style shipped inside the app, for example `asset://map/style-light.json`.
   * Takes precedence over `tilePack`. Its tiles and fonts must be local too.
   */
  bundledStyleUrl?: string;

  /** Identifies which offline tile pack to serve tiles from. */
  tilePack?: TilePackRef;

  /**
   * Absolute path to the platform documents directory.
   * On React Native this is typically `FileSystem.documentDirectory`.
   * The tile source resolves to `${docsDir}/packs/{bundleId}/{version}/tiles/`.
   */
  docsDir?: string;

  /** Colours for the route, markers and rider. Defaults to the light set. */
  colors?: Partial<MapColors>;

  /** Frame this area instead of following a position. For route overviews. */
  bounds?: MapBounds;

  /** Optional style applied to the map container view. */
  style?: ViewStyle;

  /** Initial center coordinate [latitude, longitude]. */
  initialCenter?: readonly [number, number];

  /** Initial zoom level (0–22). Defaults to 14. */
  initialZoom?: number;

  /**
   * Whether the map is in tour-active mode. When true, the tile source
   * is strictly offline (no network fallback). Defaults to true.
   */
  tourActive?: boolean;

  /** Called when the map finishes loading. */
  onMapReady?: () => void;

  /**
   * Route polyline as [lat, lon] pairs (engine coordinate order).
   * Rendered as a GeoJSON LineString ShapeSource + LineLayer.
   * Coordinate order is converted internally to GeoJSON [lon, lat].
   */
  route?: readonly (readonly [number, number])[];

  /**
   * POI circle markers to display on the map. Each marker includes
   * a center ([lat, lon]), radiusMeters, and an optional consumed flag.
   */
  pois?: readonly PoiMarker[];

  /**
   * Current user position as [lat, lon]. When provided, a user position
   * marker is rendered on the map and the camera follows it (unless the
   * user has panned manually).
   */
  userPosition?: readonly [number, number];
}

/**
 * Result of resolving a tile pack to a local file:// URL for MapLibre.
 */
export interface ResolvedTileSource {
  /** The file:// URL pointing to the tile directory's template path. */
  tileUrl: string;
  /** Whether the source is valid (directory path is well-formed). */
  valid: boolean;
}
