# Patches

Applied to `node_modules` by `patch-package` after every install.

## expo-location 57.0.1 (Android)

With the screen locked, the library hands every GPS fix to Android's
JobScheduler. Android 16 and later charge such jobs to a daily quota even while
the app's foreground service is running
([behaviour change](https://developer.android.com/about/versions/16/behavior-changes-all#job-scheduler)).
At one fix a second a long ride can use the quota up, and then the tour goes
silent in the rider's pocket.

- While the foreground service runs, fixes go straight to JS.
- The task subscribes to GPS even when location is switched off at the start.
  The library gave up for good, so switching it on later changed nothing.
- When location is switched on during a ride, the task asks for positions again.
  Google's location service otherwise left the GPS off until the screen went off.
- The service holds a partial wake lock for the length of the ride, three hours
  at most, so the CPU does not sleep between a fix and the narration it starts.

## expo-audio 57.0.3 (Android)

- A story that starts during a phone call waits for the call to end. The library
  noticed that Android had delayed the audio focus and played anyway.
- Unplugged or switched-off headphones pause playback, also when they go away
  during a call. Without this the story goes on from the phone's loudspeaker.
  Once headphones are connected again, the story goes on by itself.
- Pause and play on the headphones reach the player without passing through the
  library. The tour now hears about them, and play asks for the audio focus, so
  a later call can put the story on hold.
- `playbackStatusUpdate` has an `interruption` field when something other than
  the app stops or starts playback: `transient`, `lost`, `noisy`, `button` or
  `resumed`.

## Building

Both packages also ship prebuilt. `expo.autolinking.android.buildFromSource` in
`package.json` makes Gradle compile the patched source instead. When upgrading,
recreate the patch: edit the files, then `npx patch-package <package>`.
