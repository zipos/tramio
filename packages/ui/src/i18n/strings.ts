// strings — everything the app says on screen, in the two tour languages.
// The interface follows the narration language, so there is one switch.

import type { TourLanguage } from '../routes/embeddedRoutes';

/** Polish has three plural forms: 1 opowieść, 2-4 opowieści, 5+ opowieści. */
function plural(n: number, one: string, few: string, many: string): string {
  if (n === 1) return one;
  const tens = n % 100;
  const units = n % 10;
  return units >= 2 && units <= 4 && (tens < 12 || tens > 14) ? few : many;
}

const pl = {
  tagline: 'Miasto opowiedziane zza szyby. Bez internetu.',
  stories: (n: number) => `${n} ${plural(n, 'opowieść', 'opowieści', 'opowieści')}`,
  minutes: (n: number) => `ok. ${n} min`,
  bus: 'Autobus',
  tram: 'Tramwaj',
  back: 'Wróć',
  startRide: 'Zaczynam jazdę',
  startHint:
    'Naciśnij na przystanku albo już w środku. Głos odzywa się sam, gdy mijasz kolejne miejsca. Możesz zablokować ekran i schować telefon.',
  preview: 'Podgląd bez wychodzenia z domu',
  previewHint: 'Symulowany przejazd po prawdziwej trasie, bez GPS.',
  otherWay: 'W drugą stronę',
  onThisRide: 'Co usłyszysz',
  batteryTitle: 'Telefon Xiaomi, Redmi lub Poco',
  batteryBody:
    'System potrafi uśpić aplikację w kieszeni. W ustawieniach aplikacji wejdź w sekcję o baterii i wybierz opcję bez ograniczeń.',
  openSettings: 'Otwórz ustawienia',
  credits: (voice: string) =>
    `Głos: synteza mowy (${voice || 'telefon'}), nie lektor. Mapa: © OpenStreetMap. Trasa i rozkład: ZTM Warszawa.`,
  nowPlaying: 'Teraz',
  next: 'Dalej',
  allPlayed: 'To już wszystkie opowieści na tej trasie.',
  waitingForGps: 'Szukam sygnału GPS…',
  gpsPoor: 'Słaby sygnał GPS. Usiądź bliżej okna.',
  gpsStalled: 'Telefon przestał podawać pozycję. Próbuję ponownie.',
  locationOff: 'Lokalizacja w telefonie jest wyłączona. Włącz ją, a opowieść ruszy sama.',
  turnOnLocation: 'Włącz lokalizację',
  offRoute: (distance: string) =>
    `Jesteś ${distance} od trasy. Opowieść ruszy, gdy znajdziesz się na niej.`,
  wrongWay: 'Wygląda na to, że jedziesz w przeciwną stronę.',
  switchTo: (name: string) => `Przełącz na: ${name}`,
  backgroundOff: 'Po zablokowaniu ekranu opowieść może zamilknąć. Zostaw aplikację na wierzchu.',
  pause: 'Pauza',
  resume: 'Wznów',
  skip: 'Pomiń',
  replay: 'Powtórz',
  end: 'Zakończ',
  endTitle: 'Zakończyć trasę?',
  endBody: 'Opowieść ucichnie, a GPS się wyłączy.',
  keepRiding: 'Jadę dalej',
  previewBadge: 'Podgląd',
  previewNext: 'Następne miejsce',
  endedTitle: 'Koniec trasy',
  endedBody: 'Dziękuję za wspólną jazdę. GPS jest już wyłączony.',
  noLocationTitle: 'Brak dostępu do lokalizacji',
  noLocationBody:
    'Bez GPS aplikacja nie wie, co mijasz. W ustawieniach zezwól na dokładną lokalizację podczas używania aplikacji.',
  home: 'Wszystkie trasy',
  recordingMissing: 'Ten telefon nie ma polskiego głosu, a nagrania brakuje. Czytaj tekst poniżej.',
  shareDiagnostics: 'Wyślij raport z przejazdu',
  packsTitle: 'Trasy do pobrania',
  packDownload: 'Pobierz',
  packDownloading: 'Pobieranie…',
  packStart: 'Zaczynam jazdę',
  packFailed: 'Nie udało się otworzyć trasy. Pobierz ją ponownie.',
  recenter: 'Wróć do mojej pozycji',
  crashTitle: 'Coś poszło nie tak',
  crashBody: 'Aplikacja natrafiła na błąd. Trasa została zatrzymana, a GPS wyłączony.',
  crashRetry: 'Spróbuj ponownie',
};

export type Strings = typeof pl;

const en: Strings = {
  tagline: 'The city, told through the window. No internet needed.',
  stories: (n) => `${n} ${n === 1 ? 'story' : 'stories'}`,
  minutes: (n) => `about ${n} min`,
  bus: 'Bus',
  tram: 'Tram',
  back: 'Back',
  startRide: 'Start the ride',
  startHint:
    'Tap at the stop or once you are on board. The voice starts by itself as you pass each place. You can lock the screen and put the phone away.',
  preview: 'Preview from home',
  previewHint: 'A simulated ride along the real route, without GPS.',
  otherWay: 'Other direction',
  onThisRide: 'What you will hear',
  batteryTitle: 'Xiaomi, Redmi or Poco phone',
  batteryBody:
    'The system may put the app to sleep in your pocket. In the app settings, open the battery section and choose the unrestricted option.',
  openSettings: 'Open settings',
  credits: (voice) =>
    `Voice: synthetic speech (${voice || 'your phone'}), not a human narrator. Map: © OpenStreetMap. Route and timetable: ZTM Warszawa.`,
  nowPlaying: 'Now',
  next: 'Next',
  allPlayed: 'That was the last story on this route.',
  waitingForGps: 'Looking for a GPS signal…',
  gpsPoor: 'Weak GPS signal. Try sitting closer to a window.',
  gpsStalled: 'The phone stopped reporting its position. Trying again.',
  locationOff: 'Location is off on this phone. Turn it on and the narration starts by itself.',
  turnOnLocation: 'Turn on location',
  offRoute: (distance) =>
    `You are ${distance} from the route. The story starts once you are on it.`,
  wrongWay: 'It looks like you are riding the other way.',
  switchTo: (name) => `Switch to: ${name}`,
  backgroundOff: 'Narration may stop when the screen locks. Keep the app open.',
  pause: 'Pause',
  resume: 'Resume',
  skip: 'Skip',
  replay: 'Replay',
  end: 'End',
  endTitle: 'End this ride?',
  endBody: 'Narration stops and GPS turns off.',
  keepRiding: 'Keep riding',
  previewBadge: 'Preview',
  previewNext: 'Next place',
  endedTitle: 'End of the route',
  endedBody: 'Thanks for riding along. GPS is off now.',
  noLocationTitle: 'No access to location',
  noLocationBody:
    'Without GPS the app cannot tell what you are passing. In the settings, allow precise location while using the app.',
  home: 'All routes',
  recordingMissing:
    'This phone has no English voice and the recording is missing. Read the text below.',
  shareDiagnostics: 'Share a ride report',
  packsTitle: 'Tours to download',
  packDownload: 'Download',
  packDownloading: 'Downloading…',
  packStart: 'Start the ride',
  packFailed: 'Could not open this tour. Download it again.',
  recenter: 'Back to my position',
  crashTitle: 'Something went wrong',
  crashBody: 'The app ran into an error. The tour was stopped and GPS turned off.',
  crashRetry: 'Try again',
};

const STRINGS: Readonly<Record<TourLanguage, Strings>> = { pl, en };

export const stringsFor = (language: TourLanguage): Strings => STRINGS[language];
