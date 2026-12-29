# Installing Tramio

These are test builds for the author and a few friends. The [releases page](https://github.com/zipos/tramio/releases) has one file for Android (`.apk`) and one for the iPhone (`.ipa`), about 110 MB each. Neither is in a store, so each phone needs a helper app that installs Tramio and looks for new versions.

- [Android, with Obtainium](#android-with-obtainium): five minutes, updates by itself.
- [iPhone, with AltStore](#iphone-with-altstore): needs a computer, and again every week. **AltStore's sign-in has been broken since 25 December 2026**, so use [iloader](#iphone-with-iloader-while-altstore-is-broken) until it is repaired.

## Android, with Obtainium

Needs Android 10 or later and a 64-bit phone, which nearly every phone since 2017 is.

**Remove a Tramio from before 29 December 2026 first** (it was called "Tramio 2"). It was signed with another key, so Android refuses to put the new one over it. Its settings and the list of stories you have heard go with it.

1. On the phone, download `app-arm64-v8a-release.apk` from [Obtainium's latest release](https://github.com/ImranR98/Obtainium/releases/latest) and open it. Android asks whether the browser may install apps: allow it.
2. Open **[this link](https://apps.obtainium.imranr.dev/redirect?r=obtainium://app/%7B%22id%22%3A%22app.tramio%22%2C%22url%22%3A%22https%3A%2F%2Fgithub.com%2Fzipos%2Ftramio%22%2C%22author%22%3A%22zipos%22%2C%22name%22%3A%22Tramio%22%2C%22additionalSettings%22%3A%22%7B%5C%22includePrereleases%5C%22%3Atrue%7D%22%7D)** on the phone. It hands Tramio to Obtainium. Confirm with **Continue** (*Kontynuuj*).
3. In Obtainium tap **Tramio**, then **Install** (*Zainstaluj*). Allow Obtainium to install apps when Android asks. Play Protect may offer to scan the app first: let it.

If the link does nothing: in Obtainium choose **Add** (*Dodaj*), enter `https://github.com/zipos/tramio`, switch on **Include prereleases** (*Uwzględniaj wersje wstępne*) and tap **Add**. Without that switch it answers "Could not find a suitable release", because every build so far is a pre-release.

Obtainium looks for a new version every few hours and tells you, or installs it by itself on Android 12 and later.

Without Obtainium: download the `.apk` from the [releases page](https://github.com/zipos/tramio/releases) and open it. You then have to look for updates yourself. The fingerprint of the certificate is in [SECURITY.md](../SECURITY.md).

## iPhone, with AltStore

> [!WARNING]
> **Checked on 29 December 2026:** Apple has refused the sign-in of AltServer 1.8.7 since 25 December, with "Your account information was entered incorrectly (-20970)", even when the password is right. That stops both the installation and the weekly renewal. Follow [the report](https://github.com/altstoreio/AltStore/issues/1922). Until there is a newer AltServer, use [iloader](#iphone-with-iloader-while-altstore-is-broken).

Apple lets anyone put an app on their own iPhone with a free Apple ID, for seven days at a time. AltStore does this, and renews it from a computer on the same Wi-Fi. What that means:

- a Mac (macOS 11 or later) or a Windows PC, switched on now and then at home;
- an iPhone with iOS 17.4 or later (Tramio itself runs from iOS 15.5);
- three such apps at most on one phone, and AltStore is one of them.

Take **AltStore Classic**, not AltStore PAL: PAL is only for apps that went through Apple.

**Once, at the computer**

1. Install AltServer from [altstore.io](https://altstore.io) and start it. Its icon sits in the menu bar (Mac) or next to the clock (Windows).
2. Connect the iPhone with a cable, unlock it and tap **Trust**. In Finder (or iTunes) switch on **Show this iPhone when on Wi-Fi**.
3. In the AltServer menu choose **Install AltStore…**, then the iPhone, and sign in with an Apple ID.
4. On the iPhone open **Settings › General › VPN & Device Management**, tap the Apple ID and **Trust**.
5. Switch on **Settings › Privacy & Security › Developer Mode**. The iPhone restarts. The switch appears only after step 3.

**Then, on the iPhone**

6. In AltStore open **Sources**, tap **+** and paste this address:

   ```text
   https://raw.githubusercontent.com/zipos/tramio/main/altstore.json
   ```

7. Tap **Add Source**, open Tramio and tap **Free**. New versions appear in AltStore too.

**Every week:** switch on "Launch at Login" in AltServer, and open AltStore every few days on the same Wi-Fi and tap **Refresh All**. If the seven days run out, Tramio stops opening but keeps its data. Do not delete it: refresh it, and it opens again.

## iPhone, with iloader while AltStore is broken

[iloader](https://iloader.app) does the same from a Mac, a Windows PC or Linux. Its version 2.4.8 of 26 December 2026 repaired this sign-in. It does not look for updates and does not renew anything by itself, so the steps below are repeated every week.

1. Install iloader from [iloader.app](https://iloader.app), version 2.4.8 or later. Windows also needs [iTunes](https://apple.co/ms), Linux needs `usbmuxd`.
2. Download `Tramio-….ipa` from the [releases page](https://github.com/zipos/tramio/releases) to the computer.
3. Connect the iPhone with a cable, unlock it and tap **Trust**.
4. In iloader sign in with an Apple ID, choose **Import IPA** and pick the file.
5. On the iPhone do steps 4 and 5 [from above](#iphone-with-altstore): trust the Apple ID, switch on Developer Mode.

Within seven days repeat steps 3 and 4 with the same or a newer file and the same Apple ID. Do not delete Tramio in between: installed over itself it keeps its settings.

iloader can also install SideStore. Leave that out for now: its own sign-in has the same fault.

Both programs send the Apple ID and password to Apple, and both are made by volunteers, not by Apple or by this project. A second, free Apple ID made only for this is the careful choice.

## The first ride

Allow **precise location while using the app**, and notifications on Android: that is where the ride is shown while the screen is off. Board, wait until Tramio names your line, tap once, and lock the phone. Headphones help.

Something wrong? [Open an issue](https://github.com/zipos/tramio/issues) with the line, the time and what you heard. A location is not needed.
