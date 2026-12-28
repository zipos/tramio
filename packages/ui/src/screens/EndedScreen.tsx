// EndedScreen — the ride is over and nothing is running any more.

import { useEffect } from 'react';
import type { ReactElement } from 'react';
import { BackHandler, Linking, StyleSheet, Text, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { Button } from '../components/controls';
import type { Strings } from '../i18n/strings';
import type { EmbeddedRoute, TourLanguage } from '../routes/embeddedRoutes';
import type { Theme } from '../theme';
import type { EndReason } from '../wiring/TourRuntime';

export function EndedScreen({
  theme,
  strings,
  language,
  reason,
  reverse,
  onHome,
  onOpenRoute,
  onShare,
}: {
  theme: Theme;
  strings: Strings;
  language: TourLanguage;
  reason: EndReason;
  reverse: EmbeddedRoute | undefined;
  onHome: () => void;
  onOpenRoute: (route: EmbeddedRoute) => void;
  onShare: () => void;
}): ReactElement {
  const insets = useSafeAreaInsets();
  const noLocation = reason === 'no-location';

  useEffect(() => {
    const subscription = BackHandler.addEventListener('hardwareBackPress', () => {
      onHome();
      return true;
    });
    return () => subscription.remove();
  }, [onHome]);

  return (
    <View
      style={[
        styles.root,
        { backgroundColor: theme.background, paddingBottom: insets.bottom + 24 },
      ]}
      testID="ended"
    >
      <View style={styles.message}>
        <Text style={[styles.title, { color: theme.ink }]} accessibilityRole="header">
          {noLocation ? strings.noLocationTitle : strings.endedTitle}
        </Text>
        <Text style={[styles.body, { color: theme.muted }]}>
          {noLocation ? strings.noLocationBody : strings.endedBody}
        </Text>
      </View>
      {noLocation ? (
        <Button
          theme={theme}
          label={strings.openSettings}
          onPress={() => void Linking.openSettings()}
        />
      ) : (
        <>
          {reverse ? (
            <Button
              theme={theme}
              kind="secondary"
              label={`${strings.otherWay}: ${reverse.subtitle[language]}`}
              onPress={() => onOpenRoute(reverse)}
            />
          ) : null}
          <Button
            theme={theme}
            kind="secondary"
            label={strings.shareDiagnostics}
            onPress={onShare}
          />
        </>
      )}
      <Button
        theme={theme}
        kind={noLocation ? 'secondary' : 'primary'}
        label={strings.home}
        onPress={onHome}
        testID="ended-home"
      />
    </View>
  );
}

const styles = StyleSheet.create({
  root: { flex: 1, justifyContent: 'flex-end', padding: 24, gap: 12 },
  message: { flex: 1, justifyContent: 'center', gap: 10 },
  title: { fontSize: 30, lineHeight: 36, fontWeight: '800', letterSpacing: -0.6 },
  body: { fontSize: 17, lineHeight: 25 },
});
