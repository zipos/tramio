// audioSession — configures the iOS/Android audio session for background narration.
//
// iOS requires an AVAudioSession with category `.playback` to keep audio
// alive when the screen locks and to honour the silent switch. expo-speech
// inherits the default `soloAmbient` category, which is interrupted on
// lock and muted by the hardware switch. By configuring expo-audio's
// session to `.playback` + background + silent-mode override, ALL audio
// of the app (including expo-speech TTS) inherits that session
// configuration.
//
// @see app.config.ts UIBackgroundModes: ['audio']
// @see BUG 1 — iOS narration dies when screen locks

import type * as ExpoAudio from 'expo-audio';

/**
 * Both calls below are asynchronous, and a rider who switches direction ends one
 * tour and starts the next in the same moment. They run in the order they were
 * made, so the old tour cannot switch the new one's audio off.
 */
let queue: Promise<void> = Promise.resolve();

function inOrder(step: (audio: typeof ExpoAudio) => Promise<void>): Promise<void> {
  queue = queue.then(async () => {
    try {
      await step(await import('expo-audio'));
    } catch {
      // The native module may not be linked (dev builds, Jest). The tour still
      // works, just without background audio on iOS.
    }
  });
  return queue;
}

/**
 * Configure the audio session for tour narration playback:
 *   - playsInSilentMode: true  (honour the product, not the mute switch)
 *   - shouldPlayInBackground: true  (keep the voice alive on lock)
 *   - interruptionMode: 'duckOthers'  (don't kill a user's music permanently)
 *
 * Safe to call multiple times. Swallows errors so a missing native module
 * (e.g. in Jest or a broken prebuild) never crashes the tour.
 */
export function configureTourAudioSession(): Promise<void> {
  return inOrder(async ({ setAudioModeAsync, setIsAudioActiveAsync }) => {
    // Undo releaseTourAudioSession(). While inactive, play() does nothing and
    // reports no error.
    await setIsAudioActiveAsync(true);
    await setAudioModeAsync({
      playsInSilentMode: true,
      shouldPlayInBackground: true,
      interruptionMode: 'duckOthers',
    });
  });
}

/**
 * Release the audio session after the tour ends. Resets to defaults so
 * we don't hold the audio session category permanently.
 *
 * Safe to call multiple times. Swallows errors.
 */
export function releaseTourAudioSession(): Promise<void> {
  return inOrder(async ({ setAudioModeAsync, setIsAudioActiveAsync }) => {
    await setAudioModeAsync({
      playsInSilentMode: false,
      shouldPlayInBackground: false,
      interruptionMode: 'mixWithOthers',
    });
    await setIsAudioActiveAsync(false);
  });
}
