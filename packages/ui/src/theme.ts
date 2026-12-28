// theme — one small palette for light and dark, tuned for reading on a moving
// bus in daylight. Text pairs meet WCAG AA.

import { Platform, useColorScheme } from 'react-native';
import type { MapColors } from '../../map/src';

export interface Theme {
  readonly dark: boolean;
  readonly background: string;
  readonly card: string;
  readonly line: string;
  readonly ink: string;
  readonly muted: string;
  readonly primary: string;
  readonly onPrimary: string;
  readonly accent: string;
  readonly warningBackground: string;
  readonly warningInk: string;
  readonly map: MapColors;
  /** Style bundled by plugins/withOfflineMap.js. iOS falls back to a plain sketch. */
  readonly mapStyleUrl: string | null;
}

const LIGHT: Omit<Theme, 'mapStyleUrl'> = {
  dark: false,
  background: '#f5f3ee',
  card: '#ffffff',
  line: '#dedad1',
  ink: '#14201f',
  muted: '#56635f',
  primary: '#0f3d3e',
  onPrimary: '#ffffff',
  accent: '#c2410c',
  warningBackground: '#fdf0d5',
  warningInk: '#7a4304',
  map: {
    route: '#0f6b6d',
    poi: '#0f3d3e',
    poiNext: '#d9480f',
    poiDone: '#94a3a0',
    user: '#1d6fe0',
    outline: '#ffffff',
    label: '#14201f',
  },
};

const DARK: Omit<Theme, 'mapStyleUrl'> = {
  dark: true,
  background: '#0e1413',
  card: '#182120',
  line: '#2c3836',
  ink: '#eef3f1',
  muted: '#a3b1ad',
  primary: '#84d2ca',
  onPrimary: '#06201f',
  accent: '#ff9d5c',
  warningBackground: '#3a2a10',
  warningInk: '#ffd591',
  map: {
    route: '#4fb3ab',
    poi: '#bfe6e1',
    poiNext: '#ff8a3d',
    poiDone: '#6b7a76',
    user: '#6aa9ff',
    outline: '#0e1413',
    label: '#eef3f1',
  },
};

export function useTheme(): Theme {
  const dark = useColorScheme() === 'dark';
  const base = dark ? DARK : LIGHT;
  return {
    ...base,
    mapStyleUrl:
      Platform.OS === 'android' ? `asset://map/style-${dark ? 'dark' : 'light'}.json` : null,
  };
}

export const statusBarStyle = (theme: Theme) =>
  theme.dark ? ('light' as const) : ('dark' as const);
