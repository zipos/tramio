// controls — the few shared building blocks of the rider screens.
// Every touch target is at least 48 dp high: the hand is on a moving bus.

import type { ReactElement, ReactNode } from 'react';
import { StyleSheet, Text, TouchableOpacity, View } from 'react-native';
import type { Theme } from '../theme';

export function Button({
  theme,
  label,
  onPress,
  kind = 'primary',
  compact = false,
  disabled = false,
  testID,
}: {
  theme: Theme;
  label: string;
  onPress: () => void;
  kind?: 'primary' | 'secondary';
  compact?: boolean;
  disabled?: boolean;
  testID?: string;
}): ReactElement {
  const primary = kind === 'primary';
  return (
    <TouchableOpacity
      onPress={onPress}
      disabled={disabled}
      style={[
        styles.button,
        compact ? styles.compact : styles.full,
        primary
          ? { backgroundColor: theme.primary, borderColor: theme.primary }
          : { backgroundColor: theme.card, borderColor: theme.line },
        disabled && styles.disabled,
      ]}
      accessibilityRole="button"
      accessibilityLabel={label}
      accessibilityState={{ disabled }}
      {...(testID !== undefined ? { testID } : {})}
    >
      <Text
        style={[
          styles.buttonText,
          compact && styles.compactText,
          { color: primary ? theme.onPrimary : theme.ink },
        ]}
        numberOfLines={2}
        {...(compact ? { maxFontSizeMultiplier: 1.4 } : {})}
      >
        {label}
      </Text>
    </TouchableOpacity>
  );
}

/** Line numbers the way Warsaw vehicles show them. */
export function LineBadge({
  theme,
  lines,
}: {
  theme: Theme;
  lines: readonly string[];
}): ReactElement {
  return (
    <View style={[styles.badge, { backgroundColor: theme.primary }]}>
      <Text style={[styles.badgeText, { color: theme.onPrimary }]}>{lines.join(' · ')}</Text>
    </View>
  );
}

export function Notice({
  theme,
  children,
  action,
}: {
  theme: Theme;
  children: ReactNode;
  action?: ReactElement | null;
}): ReactElement {
  return (
    <View
      style={[styles.notice, { backgroundColor: theme.warningBackground }]}
      accessibilityRole="alert"
      accessibilityLiveRegion="polite"
    >
      <Text style={[styles.noticeText, { color: theme.warningInk }]}>{children}</Text>
      {action ?? null}
    </View>
  );
}

const styles = StyleSheet.create({
  button: {
    minHeight: 52,
    borderRadius: 14,
    borderWidth: 1,
    alignItems: 'center',
    justifyContent: 'center',
    paddingHorizontal: 16,
    paddingVertical: 10,
  },
  full: { alignSelf: 'stretch' },
  compact: { flex: 1, minHeight: 48, paddingHorizontal: 8 },
  disabled: { opacity: 0.45 },
  buttonText: { fontSize: 17, fontWeight: '600', textAlign: 'center' },
  compactText: { fontSize: 15 },
  badge: { borderRadius: 8, paddingHorizontal: 10, paddingVertical: 5, alignSelf: 'flex-start' },
  badgeText: { fontSize: 15, fontWeight: '700', letterSpacing: 0.3 },
  notice: { borderRadius: 12, padding: 12, gap: 10 },
  noticeText: { fontSize: 14, lineHeight: 20 },
});
