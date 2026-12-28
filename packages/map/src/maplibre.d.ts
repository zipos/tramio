/**
 * Type declarations for @maplibre/maplibre-react-native.
 *
 * Minimal surface used by @tramio/map. Full types ship with the package
 * when installed as a peer dependency in the app.
 */

declare module '@maplibre/maplibre-react-native' {
  import type { ComponentType } from 'react';
  import type { ViewStyle } from 'react-native';

  interface RegionPayload {
    zoomLevel: number;
    heading: number;
    animated: boolean;
    isUserInteraction: boolean;
    pitch: number;
  }

  interface MapViewProps {
    style?: ViewStyle;
    mapStyle?: string | Record<string, unknown>;
    logoEnabled?: boolean;
    attributionEnabled?: boolean;
    compassEnabled?: boolean;
    rotateEnabled?: boolean;
    pitchEnabled?: boolean;
    scrollEnabled?: boolean;
    zoomEnabled?: boolean;
    onDidFinishLoadingMap?: () => void;
    onDidFailLoadingMap?: () => void;
    onRegionWillChange?: (feature: GeoJSON.Feature<GeoJSON.Point, RegionPayload>) => void;
    onRegionDidChange?: (feature: GeoJSON.Feature<GeoJSON.Point, RegionPayload>) => void;
    children?: React.ReactNode;
  }

  interface CameraBounds {
    ne: [number, number];
    sw: [number, number];
    paddingLeft?: number;
    paddingRight?: number;
    paddingTop?: number;
    paddingBottom?: number;
  }

  interface CameraDefaultSettings {
    bounds?: CameraBounds;
    centerCoordinate?: [number, number];
    zoomLevel?: number;
    heading?: number;
    pitch?: number;
  }

  interface CameraProps {
    bounds?: CameraBounds;
    defaultSettings?: CameraDefaultSettings;
    centerCoordinate?: [number, number];
    zoomLevel?: number;
    minZoomLevel?: number;
    heading?: number;
    pitch?: number;
    animationDuration?: number;
    animationMode?: string;
    followUserLocation?: boolean;
    children?: React.ReactNode;
  }

  interface ShapeSourceProps {
    id: string;
    shape?: GeoJSON.Feature | GeoJSON.FeatureCollection | GeoJSON.Geometry;
    children?: React.ReactNode;
  }

  interface LineLayerProps {
    id: string;
    style?: Record<string, unknown>;
  }

  interface CircleLayerProps {
    id: string;
    style?: Record<string, unknown>;
    filter?: unknown[];
  }

  interface SymbolLayerProps {
    id: string;
    style?: Record<string, unknown>;
    filter?: unknown[];
    minZoomLevel?: number;
  }

  interface MapLibreGL {
    MapView: ComponentType<MapViewProps>;
    Camera: ComponentType<CameraProps>;
    ShapeSource: ComponentType<ShapeSourceProps>;
    LineLayer: ComponentType<LineLayerProps>;
    CircleLayer: ComponentType<CircleLayerProps>;
    SymbolLayer: ComponentType<SymbolLayerProps>;
    setAccessToken(token: string | null): void;
  }

  const MapLibreGL: MapLibreGL;
  export default MapLibreGL;
}
