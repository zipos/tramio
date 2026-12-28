// RideScreen — the map, what is being told now, and what comes next.
//
// Made to be glanced at. The ride works just as well with the screen off.

import { useEffect, useMemo, useState } from 'react';
import type { ReactElement } from 'react';
import {
  Alert,
  BackHandler,
  Linking,
  Platform,
  ScrollView,
  StyleSheet,
  Text,
  View,
} from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import type { LatLng, TourSession } from '../../../engine/src';
import { OfflineMap, type TilePackRef } from '../../../map/src';
import { Button, LineBadge, Notice } from '../components/controls';
import { RoutePolylinePreview } from '../components/RoutePolylinePreview';
import {
  OFF_ROUTE_M,
  distanceFromRoute,
  trackDirection,
  type DirectionTrack,
} from '../components/rideStatus';
import {
  findNextPoi,
  formatDistance,
  getGpsStatus,
  precomputePoiAlongRoute,
} from '../components/tourHelpers';
import type { Strings } from '../i18n/strings';
import type { EmbeddedRoute, TourLanguage } from '../routes/embeddedRoutes';
import type { Theme } from '../theme';
import type { BackgroundStatus, LocationDeliveryStatus } from '../wiring/TourRuntime';
import { DEFAULT_PREVIEW_SPEED, PREVIEW_SPEEDS, type PreviewSpeed } from '../wiring/ridePreview';

export interface RideScreenProps {
  readonly theme: Theme;
  readonly strings: Strings;
  readonly language: TourLanguage;
  readonly session: TourSession;
  readonly route: readonly LatLng[];
  readonly title: string;
  readonly lines: readonly string[];
  readonly labels: ReadonlyMap<string, string>;
  readonly caption: string | null;
  /** Tiles of a downloaded pack. Built-in tours use the bundled map. */
  readonly tilePack: { readonly docsDir: string; readonly pack: TilePackRef } | null;
  readonly preview: boolean;
  readonly paused: boolean;
  readonly canPause: boolean;
  /** The phone cannot speak and there is no recording to play. */
  readonly voiceMissing: boolean;
  readonly lastFixAtMs: number | null;
  readonly deliveryStatus: LocationDeliveryStatus;
  readonly poorAccuracy: boolean;
  readonly backgroundStatus: BackgroundStatus;
  readonly reverse: EmbeddedRoute | undefined;
  readonly onSwitchToReverse: () => void;
  readonly onTogglePause: () => void;
  readonly onSkip: () => void;
  readonly onReplay: () => void;
  readonly onEnd: () => void;
  readonly onPreviewSpeed: (speed: PreviewSpeed) => void;
  readonly onPreviewNext: () => void;
}

export function RideScreen(props: RideScreenProps): ReactElement {
  const { theme, strings, language, session, route, labels, preview, onEnd } = props;
  const insets = useSafeAreaInsets();
  const { consumed, playing, lastAccepted, geofences } = session;
  const rider = lastAccepted?.smoothed;
  const alongM = lastAccepted?.alongRouteM ?? 0;

  const pois = useMemo(() => precomputePoiAlongRoute(geofences, route), [geofences, route]);
  const upcoming = useMemo(
    () => (playing ? new Set([...consumed, playing.poiId]) : consumed),
    [consumed, playing],
  );
  const next = findNextPoi(pois, alongM, upcoming, labels, rider);

  const markers = useMemo(
    () =>
      pois.map((poi) => {
        const highlight = playing ? playing.poiId === poi.poiId : next?.poiId === poi.poiId;
        return {
          poiId: poi.poiId,
          center: poi.center,
          radiusMeters: 80,
          consumed: consumed.has(poi.poiId),
          highlight,
          ...(highlight ? { label: labels.get(poi.poiId) ?? '' } : {}),
        };
      }),
    [pois, playing, next?.poiId, consumed, labels],
  );

  const [nowMs, setNowMs] = useState(Date.now);
  useEffect(() => {
    const interval = setInterval(() => setNowMs(Date.now()), 1000);
    return () => clearInterval(interval);
  }, []);

  const offRouteM = useMemo(() => (rider ? distanceFromRoute(route, rider) : 0), [route, rider]);
  const [track, setTrack] = useState<DirectionTrack | null>(null);
  useEffect(() => {
    if (rider && offRouteM < OFF_ROUTE_M) setTrack((prev) => trackDirection(prev, alongM));
  }, [rider, offRouteM, alongM]);

  const confirmEnd = (): void => {
    Alert.alert(strings.endTitle, strings.endBody, [
      { text: strings.keepRiding, style: 'cancel' },
      { text: strings.end, style: 'destructive', onPress: onEnd },
    ]);
  };
  useEffect(() => {
    const subscription = BackHandler.addEventListener('hardwareBackPress', () => {
      confirmEnd();
      return true;
    });
    return () => subscription.remove();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [strings, onEnd]);

  const [speed, setSpeed] = useState<PreviewSpeed>(DEFAULT_PREVIEW_SPEED);
  const distance = (m: number): string => formatDistance(m, language === 'pl' ? ',' : '.');

  const gpsLive = getGpsStatus(props.lastFixAtMs, nowMs) === 'live';
  const offRoute = rider !== undefined && offRouteM >= OFF_ROUTE_M;

  // One notice at a time, the most useful first.
  let notice: ReactElement | null = null;
  if (props.voiceMissing) {
    notice = <Notice theme={theme}>{strings.recordingMissing}</Notice>;
  } else if (!preview) {
    if (props.deliveryStatus === 'off') {
      notice = (
        <Notice
          theme={theme}
          action={
            Platform.OS === 'android' ? (
              <Button
                theme={theme}
                kind="secondary"
                label={strings.turnOnLocation}
                onPress={() =>
                  void Linking.sendIntent('android.settings.LOCATION_SOURCE_SETTINGS').catch(
                    () => undefined,
                  )
                }
              />
            ) : null
          }
        >
          {strings.locationOff}
        </Notice>
      );
    } else if (props.deliveryStatus === 'stalled' || props.deliveryStatus === 'recovering') {
      notice = <Notice theme={theme}>{strings.gpsStalled}</Notice>;
    } else if (props.poorAccuracy) {
      notice = <Notice theme={theme}>{strings.gpsPoor}</Notice>;
    } else if (offRoute) {
      notice = <Notice theme={theme}>{strings.offRoute(distance(offRouteM))}</Notice>;
    } else if (track?.direction === 'backward') {
      notice = (
        <Notice
          theme={theme}
          action={
            props.reverse ? (
              <Button
                theme={theme}
                kind="secondary"
                label={strings.switchTo(props.reverse.subtitle[language])}
                onPress={props.onSwitchToReverse}
              />
            ) : null
          }
        >
          {strings.wrongWay}
        </Notice>
      );
    } else if (
      props.backgroundStatus.mode === 'foreground-only' &&
      props.backgroundStatus.reason !== undefined &&
      props.deliveryStatus === 'live'
    ) {
      notice = <Notice theme={theme}>{strings.backgroundOff}</Notice>;
    }
  }

  return (
    <View style={[styles.root, { backgroundColor: theme.background }]} testID="ride-screen">
      <View style={styles.map}>
        {props.tilePack || theme.mapStyleUrl !== null ? (
          <OfflineMap
            {...(props.tilePack
              ? { docsDir: props.tilePack.docsDir, tilePack: props.tilePack.pack }
              : { bundledStyleUrl: theme.mapStyleUrl ?? '' })}
            colors={theme.map}
            {...(route[0] ? { initialCenter: route[0] } : {})}
            {...(rider ? { userPosition: rider } : {})}
            route={route}
            pois={markers}
            initialZoom={15.5}
            recenterLabel={strings.recenter}
          />
        ) : (
          <RoutePolylinePreview
            route={route}
            pois={markers.map((m) => ({ poiId: m.poiId, label: labels.get(m.poiId) ?? '' }))}
            poiCenters={new Map(markers.map((m) => [m.poiId, m.center]))}
          />
        )}
        <View
          style={[
            styles.header,
            { top: insets.top + 8, backgroundColor: theme.card, borderColor: theme.line },
          ]}
        >
          {props.lines.length > 0 ? <LineBadge theme={theme} lines={props.lines} /> : null}
          <Text style={[styles.headerTitle, { color: theme.ink }]} numberOfLines={1}>
            {preview ? `${strings.previewBadge} · ${props.title}` : props.title}
          </Text>
          <View style={styles.headerEnd}>
            <Button
              theme={theme}
              kind="secondary"
              compact
              label={strings.end}
              onPress={confirmEnd}
              testID="end-ride"
            />
          </View>
        </View>
      </View>

      <View
        style={[
          styles.panel,
          {
            backgroundColor: theme.card,
            borderTopColor: theme.line,
            paddingBottom: insets.bottom + 14,
          },
        ]}
      >
        <ScrollView
          style={styles.info}
          contentContainerStyle={styles.infoContent}
          alwaysBounceVertical={false}
        >
          {notice}

          {playing ? (
            <View style={styles.block}>
              <Text style={[styles.kicker, { color: theme.accent }]}>{strings.nowPlaying}</Text>
              <Text style={[styles.place, { color: theme.ink }]} accessibilityRole="header">
                {labels.get(playing.poiId) ?? ''}
              </Text>
              <ScrollView
                // A new story starts at its first line.
                key={playing.segmentId}
                style={styles.captionBox}
                nestedScrollEnabled
                testID="caption"
              >
                <Text style={[styles.caption, { color: theme.ink }]}>{props.caption ?? ''}</Text>
              </ScrollView>
            </View>
          ) : null}

          <View style={styles.block}>
            {next && (preview || rider !== undefined) ? (
              <>
                <Text style={[styles.kicker, { color: theme.muted }]}>{strings.next}</Text>
                <View style={styles.nextRow}>
                  <Text
                    style={[
                      styles.nextName,
                      playing ? styles.nextSmall : styles.place,
                      { color: theme.ink },
                    ]}
                    numberOfLines={2}
                  >
                    {next.name}
                  </Text>
                  {!offRoute ? (
                    <Text style={[styles.distance, { color: theme.muted }]}>
                      {distance(next.distanceM)}
                    </Text>
                  ) : null}
                </View>
              </>
            ) : null}
            {!next && !playing && consumed.size > 0 && !offRoute ? (
              <Text style={[styles.status, { color: theme.muted }]}>{strings.allPlayed}</Text>
            ) : null}
            {!preview && !gpsLive && notice === null ? (
              <Text style={[styles.status, { color: theme.muted }]}>{strings.waitingForGps}</Text>
            ) : null}
          </View>
        </ScrollView>

        <View style={styles.controls}>
          {playing ? (
            <>
              {props.canPause ? (
                <Button
                  theme={theme}
                  compact
                  label={props.paused ? strings.resume : strings.pause}
                  onPress={props.onTogglePause}
                  testID="pause"
                />
              ) : null}
              <Button
                theme={theme}
                kind="secondary"
                compact
                label={strings.skip}
                onPress={props.onSkip}
                testID="skip"
              />
            </>
          ) : null}
          {playing || consumed.size > 0 ? (
            <Button
              theme={theme}
              kind="secondary"
              compact
              label={strings.replay}
              onPress={props.onReplay}
              testID="replay"
            />
          ) : null}
        </View>

        {preview ? (
          <View style={styles.controls}>
            {PREVIEW_SPEEDS.map((s) => (
              <Button
                key={s}
                theme={theme}
                compact
                kind={s === speed ? 'primary' : 'secondary'}
                label={`${s}×`}
                onPress={() => {
                  setSpeed(s);
                  props.onPreviewSpeed(s);
                }}
                testID={`preview-speed-${s}`}
              />
            ))}
            <View style={styles.previewNext}>
              <Button
                theme={theme}
                kind="secondary"
                compact
                label={strings.previewNext}
                onPress={props.onPreviewNext}
                testID="preview-next"
              />
            </View>
          </View>
        ) : null}
      </View>
    </View>
  );
}

const styles = StyleSheet.create({
  root: { flex: 1 },
  map: { flexGrow: 1, flexShrink: 1, flexBasis: 0, minHeight: 140 },
  header: {
    position: 'absolute',
    left: 12,
    right: 12,
    flexDirection: 'row',
    alignItems: 'center',
    gap: 10,
    borderRadius: 16,
    borderWidth: 1,
    padding: 8,
    elevation: 3,
  },
  headerTitle: { flex: 1, fontSize: 15, fontWeight: '600' },
  headerEnd: { minWidth: 104, flexDirection: 'row' },
  panel: {
    flexShrink: 1,
    borderTopWidth: 1,
    borderTopLeftRadius: 22,
    borderTopRightRadius: 22,
    paddingHorizontal: 18,
    paddingTop: 16,
    gap: 12,
  },
  info: { flexGrow: 0, flexShrink: 1 },
  infoContent: { gap: 12 },
  block: { gap: 2 },
  kicker: { fontSize: 13, fontWeight: '700', letterSpacing: 0.4 },
  place: { fontSize: 23, lineHeight: 28, fontWeight: '800', letterSpacing: -0.4 },
  captionBox: { maxHeight: 156, marginTop: 6 },
  caption: { fontSize: 17, lineHeight: 25 },
  nextRow: { flexDirection: 'row', alignItems: 'baseline', gap: 12 },
  nextName: { flex: 1 },
  nextSmall: { fontSize: 17, lineHeight: 22, fontWeight: '600' },
  distance: { fontSize: 17, fontWeight: '600', fontVariant: ['tabular-nums'] },
  status: { fontSize: 15, lineHeight: 21 },
  controls: { flexDirection: 'row', gap: 8 },
  previewNext: { flex: 2.4, flexDirection: 'row' },
});
