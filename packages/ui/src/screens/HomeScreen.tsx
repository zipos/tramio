// HomeScreen — pick a ride.

import type { ReactElement } from 'react';
import { ScrollView, StyleSheet, Text, TouchableOpacity, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { LineBadge } from '../components/controls';
import { PackSection, type PackStart } from '../components/PackSection';
import type { Strings } from '../i18n/strings';
import {
  EMBEDDED_ROUTES,
  TOUR_LANGUAGES,
  type EmbeddedRoute,
  type TourLanguage,
} from '../routes/embeddedRoutes';
import type { Theme } from '../theme';

const LANGUAGE_NAMES: Readonly<Record<TourLanguage, string>> = { pl: 'Polski', en: 'English' };

export function HomeScreen({
  theme,
  strings,
  language,
  onChangeLanguage,
  onOpenRoute,
  onStartPack,
}: {
  theme: Theme;
  strings: Strings;
  language: TourLanguage;
  onChangeLanguage: (language: TourLanguage) => void;
  onOpenRoute: (route: EmbeddedRoute) => void;
  onStartPack: (start: PackStart) => void;
}): ReactElement {
  const insets = useSafeAreaInsets();
  return (
    <ScrollView
      style={{ backgroundColor: theme.background }}
      contentContainerStyle={[
        styles.content,
        { paddingTop: insets.top + 20, paddingBottom: insets.bottom + 32 },
      ]}
      testID="home"
    >
      <View style={styles.header}>
        <Text style={[styles.brand, { color: theme.ink }]} accessibilityRole="header">
          Tramio
        </Text>
        <View style={[styles.languages, { borderColor: theme.line, backgroundColor: theme.card }]}>
          {TOUR_LANGUAGES.map((lang) => {
            const selected = lang === language;
            return (
              <TouchableOpacity
                key={lang}
                onPress={() => onChangeLanguage(lang)}
                style={[styles.language, selected && { backgroundColor: theme.primary }]}
                accessibilityRole="button"
                accessibilityState={{ selected }}
                accessibilityLabel={LANGUAGE_NAMES[lang]}
                testID={`language-${lang}`}
              >
                <Text
                  style={[styles.languageText, { color: selected ? theme.onPrimary : theme.muted }]}
                >
                  {lang.toUpperCase()}
                </Text>
              </TouchableOpacity>
            );
          })}
        </View>
      </View>
      <Text style={[styles.tagline, { color: theme.muted }]}>{strings.tagline}</Text>

      {EMBEDDED_ROUTES.map((route) => (
        <TouchableOpacity
          key={route.id}
          onPress={() => onOpenRoute(route)}
          style={[styles.card, { backgroundColor: theme.card, borderColor: theme.line }]}
          accessibilityRole="button"
          accessibilityLabel={`${strings[route.mode]} ${route.lines.join(', ')}. ${route.title[language]}. ${route.subtitle[language]}`}
          testID={`route-${route.id}`}
        >
          <View style={styles.cardTop}>
            <LineBadge theme={theme} lines={route.lines} />
            <Text style={[styles.meta, { color: theme.muted }]}>
              {`${strings[route.mode]} · ${strings.minutes(route.minutes)} · ${strings.stories(route.pois.length)}`}
            </Text>
          </View>
          <Text style={[styles.title, { color: theme.ink }]}>{route.title[language]}</Text>
          <Text style={[styles.subtitle, { color: theme.accent }]}>{route.subtitle[language]}</Text>
          <Text style={[styles.description, { color: theme.muted }]} numberOfLines={3}>
            {route.description[language]}
          </Text>
        </TouchableOpacity>
      ))}

      <PackSection theme={theme} strings={strings} language={language} onStart={onStartPack} />
    </ScrollView>
  );
}

const styles = StyleSheet.create({
  content: { paddingHorizontal: 18, gap: 14 },
  header: { flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between' },
  brand: { fontSize: 34, fontWeight: '800', letterSpacing: -0.8 },
  languages: { flexDirection: 'row', borderWidth: 1, borderRadius: 14, overflow: 'hidden' },
  language: { minWidth: 52, minHeight: 48, alignItems: 'center', justifyContent: 'center' },
  languageText: { fontSize: 15, fontWeight: '700' },
  tagline: { fontSize: 16, lineHeight: 23, marginTop: -6, marginBottom: 6 },
  card: { borderRadius: 18, borderWidth: 1, padding: 16 },
  cardTop: { flexDirection: 'row', alignItems: 'center', gap: 10, flexWrap: 'wrap' },
  meta: { fontSize: 13 },
  title: { fontSize: 21, fontWeight: '700', marginTop: 12, letterSpacing: -0.3 },
  subtitle: { fontSize: 15, fontWeight: '600', marginTop: 3 },
  description: { fontSize: 15, lineHeight: 21, marginTop: 8 },
});
