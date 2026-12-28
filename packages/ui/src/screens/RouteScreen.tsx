// RouteScreen — what a ride is about, where it goes, and the start button.

import { useMemo } from 'react';
import type { ReactElement } from 'react';
import { Linking, Platform, ScrollView, StyleSheet, Text, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { OfflineMap, boundsOf } from '../../../map/src';
import { Button, LineBadge, Notice } from '../components/controls';
import { RoutePolylinePreview } from '../components/RoutePolylinePreview';
import type { Strings } from '../i18n/strings';
import { findReverseRoute, type EmbeddedRoute, type TourLanguage } from '../routes/embeddedRoutes';
import type { Theme } from '../theme';

/** Phones whose battery manager kills background apps unless told not to. */
function needsBatteryHint(): boolean {
  if (Platform.OS !== 'android') return false;
  const { Manufacturer, Brand } = Platform.constants as { Manufacturer?: string; Brand?: string };
  return /xiaomi|redmi|poco/iu.test(`${Manufacturer ?? ''} ${Brand ?? ''}`);
}

export function RouteScreen({
  theme,
  strings,
  language,
  route,
  onBack,
  onOpenRoute,
  onStart,
}: {
  theme: Theme;
  strings: Strings;
  language: TourLanguage;
  route: EmbeddedRoute;
  onBack: () => void;
  onOpenRoute: (route: EmbeddedRoute) => void;
  onStart: (options: { preview: boolean }) => void;
}): ReactElement {
  const insets = useSafeAreaInsets();
  const reverse = findReverseRoute(route);
  const bounds = useMemo(() => boundsOf(route.route), [route]);
  const markers = useMemo(
    () =>
      route.pois.map((poi) => ({
        poiId: poi.id,
        center: poi.center,
        radiusMeters: route.trigger.radiusM,
      })),
    [route],
  );

  return (
    <View style={[styles.root, { backgroundColor: theme.background }]}>
      <View style={styles.mapBox}>
        {theme.mapStyleUrl !== null && bounds ? (
          <OfflineMap
            key={route.id}
            bundledStyleUrl={theme.mapStyleUrl}
            colors={theme.map}
            bounds={bounds}
            route={route.route}
            pois={markers}
          />
        ) : (
          <RoutePolylinePreview
            route={route.route}
            pois={route.pois.map((p) => ({ poiId: p.id, label: p.label[language] }))}
            poiCenters={new Map(route.pois.map((p) => [p.id, p.center]))}
          />
        )}
      </View>

      <ScrollView contentContainerStyle={styles.content} testID="route-screen">
        <View style={styles.row}>
          <LineBadge theme={theme} lines={route.lines} />
          <Text style={[styles.meta, { color: theme.muted }]}>
            {`${strings[route.mode]} · ${strings.minutes(route.minutes)} · ${(route.lengthM / 1000).toFixed(1).replace('.', language === 'pl' ? ',' : '.')} km`}
          </Text>
        </View>
        <Text style={[styles.title, { color: theme.ink }]} accessibilityRole="header">
          {route.title[language]}
        </Text>
        <Text style={[styles.subtitle, { color: theme.accent }]}>{route.subtitle[language]}</Text>
        <Text style={[styles.body, { color: theme.ink }]}>{route.description[language]}</Text>
        {route.notice ? <Notice theme={theme}>{route.notice[language]}</Notice> : null}
        <Text style={[styles.body, { color: theme.muted }]}>{strings.startHint}</Text>

        {needsBatteryHint() ? (
          <View style={[styles.hint, { backgroundColor: theme.card, borderColor: theme.line }]}>
            <Text style={[styles.hintTitle, { color: theme.ink }]}>{strings.batteryTitle}</Text>
            <Text style={[styles.hintBody, { color: theme.muted }]}>{strings.batteryBody}</Text>
            <Button
              theme={theme}
              kind="secondary"
              label={strings.openSettings}
              onPress={() => void Linking.openSettings()}
            />
          </View>
        ) : null}

        <Text style={[styles.heading, { color: theme.ink }]} accessibilityRole="header">
          {strings.onThisRide}
        </Text>
        <View style={[styles.list, { backgroundColor: theme.card, borderColor: theme.line }]}>
          {route.pois.map((poi, i) => (
            <View
              key={poi.id}
              style={[styles.item, i > 0 && [styles.itemDivider, { borderTopColor: theme.line }]]}
            >
              <Text style={[styles.itemNumber, { color: theme.muted }]}>{i + 1}</Text>
              <Text style={[styles.itemLabel, { color: theme.ink }]}>{poi.label[language]}</Text>
            </View>
          ))}
        </View>

        <Text style={[styles.body, { color: theme.muted }]}>{strings.previewHint}</Text>
        <Button
          theme={theme}
          kind="secondary"
          label={strings.preview}
          onPress={() => onStart({ preview: true })}
          testID="preview-ride"
        />
        {reverse ? (
          <Button
            theme={theme}
            kind="secondary"
            label={`${strings.otherWay}: ${reverse.subtitle[language]}`}
            onPress={() => onOpenRoute(reverse)}
            testID="reverse-route"
          />
        ) : null}
        <Text style={[styles.credits, { color: theme.muted }]}>{strings.credits(route.voice)}</Text>
      </ScrollView>

      <View
        style={[
          styles.footer,
          {
            backgroundColor: theme.background,
            borderTopColor: theme.line,
            paddingBottom: insets.bottom + 12,
          },
        ]}
      >
        <View style={styles.footerBack}>
          <Button theme={theme} kind="secondary" label={strings.back} onPress={onBack} />
        </View>
        <View style={styles.footerStart}>
          <Button
            theme={theme}
            label={strings.startRide}
            onPress={() => onStart({ preview: false })}
            testID="start-ride"
          />
        </View>
      </View>
    </View>
  );
}

const styles = StyleSheet.create({
  root: { flex: 1 },
  mapBox: { height: 250 },
  content: { padding: 18, paddingBottom: 24, gap: 12 },
  row: { flexDirection: 'row', alignItems: 'center', gap: 10 },
  meta: { fontSize: 14 },
  title: { fontSize: 28, fontWeight: '800', letterSpacing: -0.6, lineHeight: 33 },
  subtitle: { fontSize: 17, fontWeight: '600', marginTop: -6 },
  body: { fontSize: 16, lineHeight: 23 },
  hint: { borderRadius: 16, borderWidth: 1, padding: 14, gap: 8 },
  hintTitle: { fontSize: 15, fontWeight: '700' },
  hintBody: { fontSize: 14, lineHeight: 20 },
  heading: { fontSize: 20, fontWeight: '700', marginTop: 10 },
  list: { borderRadius: 16, borderWidth: 1, paddingHorizontal: 14 },
  item: { flexDirection: 'row', gap: 12, paddingVertical: 12, alignItems: 'baseline' },
  itemDivider: { borderTopWidth: 1 },
  itemNumber: { width: 22, fontSize: 14, textAlign: 'right', fontVariant: ['tabular-nums'] },
  itemLabel: { flex: 1, fontSize: 16, lineHeight: 22 },
  credits: { fontSize: 12, lineHeight: 18, marginTop: 8 },
  footer: {
    flexDirection: 'row',
    gap: 10,
    paddingHorizontal: 18,
    paddingTop: 12,
    borderTopWidth: 1,
  },
  footerBack: { flex: 1 },
  footerStart: { flex: 2 },
});
