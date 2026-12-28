// @tramio/ui — React Native screens and the wiring between engine and device.

export { ErrorBoundary } from './components/ErrorBoundary';
export { EndedScreen } from './screens/EndedScreen';
export { HomeScreen } from './screens/HomeScreen';
export { RideScreen } from './screens/RideScreen';
export { RouteScreen } from './screens/RouteScreen';
export { TourRuntime } from './wiring/TourRuntime';
export type { EndReason, LocationDeliveryStatus, StateListener } from './wiring/TourRuntime';
export { useTourEngine } from './wiring/useTourEngine';
export type { UseTourEngineResult } from './wiring/useTourEngine';
export { FieldDiagnosticsRecorder, bucketAccuracy } from './wiring/fieldDiagnostics';
export type {
  AccuracyBucket,
  RejectionCategory,
  LifecycleTransition,
  DeliveryStatusEvent,
  FieldDiagnosticsReport,
  DiagnosticsCounters,
  DiagnosticsClock,
} from './wiring/fieldDiagnostics';
