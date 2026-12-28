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
- The service holds a partial wake lock for the length of the ride, three hours
  at most, so the CPU does not sleep between a fix and the narration it starts.

The package also ships prebuilt. `expo.autolinking.android.buildFromSource` in
`package.json` makes Gradle compile the patched source instead. When upgrading,
recreate the patch: edit the files, then `npx patch-package expo-location`.
