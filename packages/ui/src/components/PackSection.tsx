// PackSection — tours offered by a catalogue server, below the built-in ones.
//
// Renders nothing while no catalogue answers, which is the normal case for a
// rider: the built-in tours need no server.

import { useState } from 'react';
import type { ReactElement } from 'react';
import { StyleSheet, Text, View } from 'react-native';
import type { StartTourConfig } from '../../../engine/src';
import type { PackRef } from '../../../storage/src/paths';
import type { Strings } from '../i18n/strings';
import type { TourLanguage } from '../routes/embeddedRoutes';
import type { Theme } from '../theme';
import { usePackManager } from '../wiring/usePackManager';
import { Button, Notice } from './controls';

export interface PackStart {
  readonly config: StartTourConfig;
  readonly title: string;
  readonly docsDir: string;
  readonly pack: PackRef;
  readonly narratives: Readonly<Record<string, string>>;
  readonly tones: Readonly<Record<string, 'standard' | 'memorial'>>;
}

export function PackSection({
  theme,
  strings,
  language,
  onStart,
}: {
  theme: Theme;
  strings: Strings;
  language: TourLanguage;
  onStart: (start: PackStart) => void;
}): ReactElement | null {
  const { routes, installState, error, downloadPack, loadInstalledTour } = usePackManager();
  const [failed, setFailed] = useState<string | null>(null);
  if (routes.length === 0) return null;

  const start = async (bundleId: string, version: string): Promise<void> => {
    setFailed(null);
    try {
      const tour = await loadInstalledTour(bundleId, version);
      onStart({
        config: { ...tour.config, language },
        title: tour.title,
        docsDir: tour.docsDir,
        pack: tour.ref,
        narratives: tour.narratives,
        tones: tour.tones,
      });
    } catch {
      setFailed(bundleId);
    }
  };

  return (
    <View style={styles.section}>
      <Text style={[styles.heading, { color: theme.ink }]} accessibilityRole="header">
        {strings.packsTitle}
      </Text>
      {error ? <Notice theme={theme}>{error}</Notice> : null}
      {routes.map((route) => {
        const state = installState[`${route.bundleId}@${route.version}`] ?? 'missing';
        const ready = state === 'ready';
        const busy = state === 'downloading';
        return (
          <View
            key={`${route.bundleId}@${route.version}`}
            style={[styles.card, { backgroundColor: theme.card, borderColor: theme.line }]}
          >
            <Text style={[styles.title, { color: theme.ink }]}>{route.title}</Text>
            <Text style={[styles.body, { color: theme.muted }]}>{route.description}</Text>
            {failed === route.bundleId ? <Notice theme={theme}>{strings.packFailed}</Notice> : null}
            <Button
              theme={theme}
              kind="secondary"
              disabled={busy}
              label={
                busy
                  ? strings.packDownloading
                  : ready
                    ? strings.packStart
                    : `${strings.packDownload} (${(route.sizeBytes / 1_048_576).toFixed(1)} MB)`
              }
              onPress={() =>
                void (ready
                  ? start(route.bundleId, route.version)
                  : downloadPack(route.bundleId, route.version))
              }
            />
          </View>
        );
      })}
    </View>
  );
}

const styles = StyleSheet.create({
  section: { gap: 12, marginTop: 20 },
  heading: { fontSize: 20, fontWeight: '700' },
  card: { borderRadius: 18, borderWidth: 1, padding: 16, gap: 10 },
  title: { fontSize: 18, fontWeight: '700' },
  body: { fontSize: 14, lineHeight: 20 },
});
