// App.tsx — Tramio entry point: pick a route, ride it, done.

import { useCallback, useEffect, useMemo, useState } from 'react';
import type { ReactElement } from 'react';
import { BackHandler, StyleSheet, View } from 'react-native';
import { StatusBar } from 'expo-status-bar';
import { SafeAreaProvider } from 'react-native-safe-area-context';
import type { LatLng } from './packages/engine/src';
import type { PackRef } from './packages/storage/src/paths';
import { ErrorBoundary } from './packages/ui/src/components/ErrorBoundary';
import type { PackStart } from './packages/ui/src/components/PackSection';
import { loadLanguage, saveLanguage } from './packages/ui/src/i18n/language';
import { stringsFor } from './packages/ui/src/i18n/strings';
import {
  embeddedCaptions,
  embeddedSpeech,
  embeddedTones,
  embeddedTourConfig,
  findReverseRoute,
  type EmbeddedRoute,
  type TourLanguage,
} from './packages/ui/src/routes/embeddedRoutes';
import { EMBEDDED_AUDIO } from './packages/ui/src/routes/generated/audio';
import { EndedScreen } from './packages/ui/src/screens/EndedScreen';
import { HomeScreen } from './packages/ui/src/screens/HomeScreen';
import { RideScreen } from './packages/ui/src/screens/RideScreen';
import { RouteScreen } from './packages/ui/src/screens/RouteScreen';
import { statusBarStyle, useTheme } from './packages/ui/src/theme';
import { useTourEngine } from './packages/ui/src/wiring/useTourEngine';

/** What the ride screen needs besides the engine state. */
interface Ride {
  readonly title: string;
  readonly route: readonly LatLng[];
  readonly labels: ReadonlyMap<string, string>;
  /** Null for a downloaded pack. */
  readonly embedded: EmbeddedRoute | null;
  readonly tilePack: { readonly docsDir: string; readonly pack: PackRef } | null;
  readonly preview: boolean;
}

type Screen =
  | { readonly name: 'home' }
  | { readonly name: 'route'; readonly route: EmbeddedRoute }
  | { readonly name: 'ride'; readonly ride: Ride };

const HOME: Screen = { name: 'home' };

export default function App(): ReactElement {
  const theme = useTheme();
  const engine = useTourEngine();
  const { state, startTour, endTour } = engine;
  const [language, setLanguage] = useState<TourLanguage>(loadLanguage);
  const [screen, setScreen] = useState<Screen>(HOME);
  const strings = useMemo(() => stringsFor(language), [language]);

  const goHome = useCallback(() => setScreen(HOME), []);

  const changeLanguage = (next: TourLanguage): void => {
    setLanguage(next);
    saveLanguage(next);
  };

  const startEmbedded = (route: EmbeddedRoute, preview: boolean): void => {
    startTour(embeddedTourConfig(route, language, EMBEDDED_AUDIO), {
      captions: embeddedCaptions(route),
      speech: embeddedSpeech(route),
      tones: embeddedTones(route),
      preview,
    });
    setScreen({
      name: 'ride',
      ride: {
        title: route.subtitle[language],
        route: route.route,
        labels: new Map(route.pois.map((p) => [p.id, p.label[language]])),
        embedded: route,
        tilePack: null,
        preview,
      },
    });
  };

  const startPack = (start: PackStart): void => {
    startTour(start.config, {
      captions: start.narratives,
      speech: start.narratives,
      tones: start.tones,
    });
    setScreen({
      name: 'ride',
      ride: {
        title: start.title,
        route: start.config.route,
        labels: new Map(),
        embedded: null,
        tilePack: { docsDir: start.docsDir, pack: start.pack },
        preview: false,
      },
    });
  };

  useEffect(() => {
    if (screen.name !== 'route') return undefined;
    const subscription = BackHandler.addEventListener('hardwareBackPress', () => {
      goHome();
      return true;
    });
    return () => subscription.remove();
  }, [screen.name, goHome]);

  const content = ((): ReactElement => {
    if (screen.name === 'home') {
      return (
        <HomeScreen
          theme={theme}
          strings={strings}
          language={language}
          onChangeLanguage={changeLanguage}
          onOpenRoute={(route) => setScreen({ name: 'route', route })}
          onStartPack={startPack}
        />
      );
    }
    if (screen.name === 'route') {
      return (
        <RouteScreen
          key={screen.route.id}
          theme={theme}
          strings={strings}
          language={language}
          route={screen.route}
          onBack={goHome}
          onOpenRoute={(route) => setScreen({ name: 'route', route })}
          onStart={({ preview }) => startEmbedded(screen.route, preview)}
        />
      );
    }

    const { ride } = screen;
    const reverse = ride.embedded ? findReverseRoute(ride.embedded) : undefined;
    if (state.phase === 'Idle' || state.phase === 'Ended') {
      return (
        <EndedScreen
          theme={theme}
          strings={strings}
          language={language}
          reason={engine.endReason()}
          reverse={reverse}
          onHome={goHome}
          onOpenRoute={(route) => setScreen({ name: 'route', route })}
          onShare={() => void engine.shareFieldDiagnostics()}
        />
      );
    }
    return (
      <RideScreen
        key={ride.embedded?.id ?? ride.title}
        theme={theme}
        strings={strings}
        language={language}
        session={state.session}
        route={ride.route}
        title={ride.title}
        lines={ride.embedded?.lines ?? []}
        labels={ride.labels}
        caption={engine.caption}
        tilePack={ride.tilePack}
        preview={ride.preview}
        paused={engine.paused}
        canPause={engine.canPause}
        voiceMissing={!engine.speechStatus.available}
        lastFixAtMs={engine.lastFixAtMs}
        deliveryStatus={engine.locationDeliveryStatus}
        poorAccuracy={engine.poorAccuracy}
        backgroundStatus={engine.backgroundStatus}
        reverse={reverse}
        onSwitchToReverse={() => {
          if (!reverse) return;
          endTour();
          startEmbedded(reverse, false);
        }}
        onTogglePause={engine.togglePause}
        onSkip={engine.skipSegment}
        onReplay={engine.replayLastSegment}
        onEnd={endTour}
        onPreviewSpeed={engine.setPreviewSpeed}
        onPreviewNext={engine.skipToNextPoi}
      />
    );
  })();

  return (
    <SafeAreaProvider>
      <StatusBar style={statusBarStyle(theme)} />
      <View style={[styles.root, { backgroundColor: theme.background }]}>
        <ErrorBoundary
          strings={strings}
          onTourCleanup={() => {
            endTour();
            goHome();
          }}
        >
          {content}
        </ErrorBoundary>
      </View>
    </SafeAreaProvider>
  );
}

const styles = StyleSheet.create({ root: { flex: 1 } });
