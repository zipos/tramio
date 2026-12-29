# Android 18, iOS 27.4 and live surfaces: the plan (29 December 2026)

**In short:** Android 18 and iOS 27.4 bring nothing new for a ride so far. What you want already exists: Live Updates since Android 16, Live Activities since iOS 16. Build one shared trip state first, then the Android Live Update, then the iPhone Live Activity. Nothing below has been built or run yet.

## 1. Which Android phones

| Android and newer | Google, devices | StatCounter, page views |
|---|---|---|
| 17 (API 37) | 0.9% | 4.0% |
| 16 (36) | 26.3% | 41.6% |
| 15 (35) | 41.0% | 57.9% |
| 14 (34) | 56.3% | 69.4% |
| 13 (33) | 68.1% | **80.3%** |
| 12 (31) | 77.7% | 87.4% |
| 11 (30) | **88.2%** | 93.5% |
| 10 (29) | 93.9% | 96.6% |

Worldwide, October 2026: [Google](https://dl.google.com/android/studio/metadata/distributions.json) (summed from its shares) and [StatCounter through apilevels.com](https://apilevels.com). Android 11 covers 80% by both.

- **Android 11 and newer get the full ride:** recognition, stories in the pocket, and a lock screen card with next stop, minutes, pause, skip and end. Anything needing a newer version is an extra on top.
- **Android 16 and newer also get the Live Update:** at most 26%, in practice less.
- **Android 10 is best effort:** same app, no promises.
- **minSdk 29 stays.** Raising it to 30 loses 5.7% and removes no version check.

Two gaps today: Android 10 and 11 use satellite positions only, and CI rides only on Android 16 and 17.

## 2. Where Android 18 and iOS 27.4 stand today

**Android 18 (API 38)**
- [Beta 2 is from 17 December](https://developer.android.com/about/versions/18/release-notes). Final APIs are [targeted for February 2027, the release for Q2](https://developer.android.com/blog/posts/the-first-beta-of-android-18).
- Its [API changes](https://developer.android.com/sdk/api_diff/d-beta2/classes.md.txt) add nothing for notifications, services or media sessions.
- One change matters: [soft memory limits](https://developer.android.com/about/versions/18/features-and-changes) for location and media services with no visible screen, whatever the app targets. Google names audio glitches and late positions as symptoms.
- Look again in February. Until then keep targetSdk 37 and do not compile against the preview.

**iOS 27.4**
- [Beta 1 is from 15 December, a second build from 22 December](https://developer.apple.com/news/releases/rss/releases.rss). There is no Xcode 27.4 yet.
- The [notes](https://developer.apple.com/documentation/ios-ipados-release-notes/ios-ipados-27_4-release-notes) list one change: servers must send their full certificate chain. The live positions server does.
- Apple gives no release date; the press expects [late January](https://www.apfelpatient.com/generally/ios-27-4-release-date), perhaps as late as March. Look again when Xcode 27.4 appears.

## 3. What to build

Small = a few files. Medium = several files and new tests.

| # | Feature | What the rider sees | From | Effort | Test without an iPhone |
|---|---|---|---|---|---|
| 1 | Next stop on today's lock screen card | "Next stop X, 12 min to the terminus" between stories | Android 10, iOS 15.5 | small | desktop test, CI rides |
| 2 | [Live Update](https://developer.android.com/develop/ui/views/notifications/live-update) | Lock screen: next stop, progress bar, dots for up to 4 coming stories. In other apps: a "12 min" chip | Android 16 | medium | emulator 37.0: `dumpsys notification` shows `PROMOTED_ONGOING`; your phone |
| 3 | Better positions on old phones | Line probably found sooner | Android 10 | small | CI ride on API 30; the gain needs an old phone |
| 4 | Pocket check: memory, sound | No stutter, no silence | all Android | small to measure | emulators 37.0 and 38.0-beta2, your phone |
| 5 | [Live Activity](https://developer.apple.com/documentation/activitykit/displaying-live-data-with-live-activities) | Lock Screen and Dynamic Island: line, next stop, countdown to the terminus, story title | iOS 16.2 | medium | XCUITest in the simulator, but not updates while locked |
| 6 | "End ride" button in it | Ends the ride, but [only after unlocking](https://developer.apple.com/forums/thread/864907) | iOS 17 | small | simulator |
| 7 | Signal before the terminus (a setting) | Buzz on Android, Live Activity alert on iPhone | Android 10, iOS 16.2 | small | log and simulator; the feel needs a phone |
| 8 | [Control Center and Action button](https://developer.apple.com/documentation/widgetkit/creating-controls-to-perform-actions-across-the-system) | Opens the app already looking for the line | iOS 18 | small | simulator, except the Action button |
| 9 | [Narrow Dynamic Island](https://developer.apple.com/documentation/swiftui/environmentvalues/isdynamicislandlimitedinwidth) | Short, clean view in landscape | iOS 27 | small | simulator on GitHub's `xcode-27` runner |

- **Step 2:** the first Android 16 release does not promote such notifications; [the rule changed in QPR1](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android16-qpr1-release/core/java/android/app/Notification.java). Samsung reportedly [shows only apps on its own list](https://github.com/sayed0am/unstrap/issues/103). Always ask for promotion and let the system decide; otherwise it stays an ordinary notification.
- **Step 3:** use the `Criteria` overload below Android 12. In [AOSP](https://raw.githubusercontent.com/aosp-mirror/platform_frameworks_base/android11-release/location/java/android/location/LocationRequest.java) it goes to the fused provider. Keep GPS as the fallback.
- **Step 4:** our code never releases the map or photos in the background, and R8 is off. Measure a locked ride first. Also log `AUDIOFOCUS_REQUEST_FAILED`, which is now retried without a trace. The 38.0-beta2 image needs the target `google_apis_ps16k`. Bus 716 has been ridden on it since 29 December, by every CI run: the line is found, stories go on with the screen off, a call and the headphones pause them. Its memory is still not measured.
- **Step 5:** today's CI runner (Xcode 26.6) is enough, and no server is needed.

## 4. How it fits the code

**Common**, in `platform/Phone.kt`:

```kotlin
data class Trip(
    val line: String, val headsign: String,
    val nextStop: String?, val nextStopAt: Long?, val terminusAt: Long?,
    val progress: Float, val story: String?,
    val held: Boolean, val guessing: Boolean, val offRoute: Boolean,
)
// in interface Phone: null ends it
fun show(trip: Trip?)
```

`AppModel` builds it from `RideState` in one function, called from `begin`, `step`, `spoken`, `tell`, `onHeld` and `finish`. Times are rounded to a minute and only changes are sent. `Card` stays for the media session and gets its next stop from the same place. `LaptopPhone` records trips for `AppModelTest`.

**Android.** `RideService` keeps the media notification, because MediaStyle cannot be promoted. On Android 16+ it adds a second one:

- `NotificationCompat.ProgressStyle` with `setRequestPromotedOngoing(true)`; `POST_PROMOTED_NOTIFICATIONS` in the manifest.
- Its own channel, `IMPORTANCE_DEFAULT` without sound. AOSP [hides quieter ones on the lock screen by default](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android17-qpr2-release/packages/SystemUI/src/com/android/systemui/statusbar/notification/interruption/KeyguardNotificationVisibilityProvider.kt), and code cannot raise the level later.
- Re-posted when the minute changes, never after the rider dismissed it, with a timeout in case the app dies.
- First run lint's `NewApi` check in CI; nothing does today.

**iPhone.** Kotlin [cannot call ActivityKit](https://kotlinlang.org/docs/native-objc-interop.html), so Swift implements a Kotlin interface:

- `iosMain/.../Main.kt`: `interface LiveRide { fun show(trip: Trip); fun end() }`, given to `IosPhone` before the model starts.
- New `iosApp/Sources/LiveRideActivity.swift`: start, update, end, remove leftovers at launch.
- New `iosApp/Shared/TripAttributes.swift`: compiled into both targets.
- New `iosApp/Live/`: SwiftUI views, without TramioKit.
- `iosApp/project.yml`: an `app-extension` target and `NSSupportsLiveActivities`.
- `iosApp/UITests/`: a new test that taps Allow; sign the CI build ad hoc.

Set a `staleDate` on every update: the countdown runs by itself, the next stop does not.

## 5. Not worth it

- **MetricStyle (Android 17):** no progress bar, hides the text.
- **Widgets:** nothing to show between rides.
- **Own watch apps:** Live Activities reach Apple Watch by themselves; Live Updates may reach Wear OS 7.
- **Live Activity push:** needs a server and a paid account.
- **Siri AI:** [not in the EU](https://www.apple.com/ios/feature-availability/).
- **Apple's on-device model:** [no Polish](https://support.apple.com/en-us/121115).
- **Gemini App Functions:** [need a Google Play app](https://developer.android.com/ai/appfunctions/create-manage-connected-apps).
- **NowPlaying framework (iOS 27):** second code path, no visible gain.
- **Detecting boarding:** needs Google Play services, also fires in cars.
- **Background location, geofences:** a ride starts with a tap.
- **Native Liquid Glass sheet:** large work, looks only.

## 6. Decisions for you

1. **Paid Apple account ($99 a year)?** Not yet; nothing above needs it. Buy it when you can borrow an iPhone: a [free account](https://developer.apple.com/support/compare-memberships/) means a reinstall every 7 days. Do not call step 5 finished before a real ride in a pocket.
2. **Raise the iPhone minimum from iOS 15.5 to 17?** Yes, with step 5. It costs [roughly 4%](https://capgo.app/ios-distribution-chart/), and Xcode 27 has [no older simulators](https://developer.apple.com/support/xcode/).
3. **A private Android signing key?** Yes, before more friends install. The current debug key is in the public repository, so anyone can sign as this app.
4. **A Google limited distribution account?** Yes, with the new key. It is [free for up to 50 devices](https://developer.android.com/developer-verification/guides/limited-distribution) but needs your legal name and address. [Verification starts in January 2027](https://developer.android.com/blog/posts/android-developer-verification-2027) with seven stores, later for every install source.
5. **Samsung's undocumented Live Update flag?** Only if a friend with a Galaxy can test it. It is [one extra field](https://github.com/tigerduck-app/tigerduck-app-android/pull/126) and may stop working.

## 7. Not confirmed

- **Live Activity updates on a locked iPhone.** One [15-minute test](https://github.com/omegajani/tc-cue-system/pull/42) worked with location plus audio. An Apple engineer calls such updates ["not explicitly supported"](https://developer.apple.com/forums/thread/748569). Audio alone is refused, and the simulator does not show that.
- **Live Activities on a free account:** projects say yes, Apple's table is silent.
- **Looks:** media card beside Live Update, your ROM's chip, and a Dynamic Island shared with the player.
- **Other makers' phones:** only reports from small projects.
- **Step 3's gain:** read in source, not tried.
- **Memory in the pocket:** never measured; Android 18's limits are unpublished.
- **Shares:** no reliable figures for Poland; iOS 27 ranges from 36% to 61%.
- **Xcode 27.1 and newer:** Kotlin 2.5.0 is [listed for 27.0 only](https://kotlinlang.org/docs/multiplatform/multiplatform-compatibility-guide.html).
- **Verification in Poland:** no date found.
