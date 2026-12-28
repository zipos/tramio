// language — the rider's choice of tour language, remembered between launches.

import Storage from 'expo-sqlite/kv-store';
import type { TourLanguage } from '../routes/embeddedRoutes';

const KEY = 'tour-language';

function deviceLanguage(): TourLanguage {
  try {
    return Intl.DateTimeFormat().resolvedOptions().locale.startsWith('pl') ? 'pl' : 'en';
  } catch {
    return 'en';
  }
}

export function loadLanguage(): TourLanguage {
  try {
    const saved = Storage.getItemSync(KEY);
    if (saved === 'pl' || saved === 'en') return saved;
  } catch {
    // Storage is a convenience here. Fall through to the device language.
  }
  return deviceLanguage();
}

export function saveLanguage(language: TourLanguage): void {
  try {
    Storage.setItemSync(KEY, language);
  } catch {
    // The choice still applies until the app closes.
  }
}
