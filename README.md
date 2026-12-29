# Domo for Android

The phone's side of [Domo](https://github.com/Genxster1998/D0M0), an app for the Mac, by
[@Genxster1998](https://github.com/Genxster1998).

It's a full KDE Connect too: every plugin is still there, and it works with KDE Connect, GSConnect
and others. What only Domo understands has packets of its own, `kdeconnect.domo.…`, which other
computers never get.

The app has an id of its own, `com.genx.domo`. So it installs next to KDE Connect, and has to be
paired and allowed things once. Remove the other one afterwards, or computers see the phone twice.

## What it adds to KDE Connect

- **Apps:** the list of installed apps, with names and icons (`AppListPlugin`).
- **Photos and videos** to look through on the computer (`PhotosPlugin`). A whole file only goes out
  to be saved.
- **Instant hotspot** (`HotspotPlugin`): the computer turns it on and joins it. Without a common
  network it calls over Bluetooth, with numbers that both agreed on before and that count once.
- **Clipboard** in the background on Android 10 and later, with pictures too.
- **Quick tiles** (`QuickTilesPlugin`): the switches from the phone's quick settings.
- **Calls:** answer, decline, end and place them (`CallControlPlugin`).
- **Lock** the phone from the computer (`LockDevicePlugin`).
- **Full control** (`ControlPlugin`): the phone's screen and apps on the Mac without adb. Off until
  the phone's owner allows it for a computer.
- **Notifications** with a contact's photo or the app's own icon, and all lines of a summary.

The hotspot, the clipboard in the background, quick tiles and full control need
[Shizuku](https://shizuku.rikka.app). A notification tells when it has stopped.

## Build

`./gradlew assembleRelease` with JDK 21. After taking KDE Connect's texts, run
`python3 domo/rename.py`, which calls the app Domo in all languages.

## Credits

Built on [KDE Connect](https://invent.kde.org/network/kdeconnect-android) 1.37.0 by its many
authors, who are named in the app and in each file, and on the fork with Shizuku by Shoukaku39 and
[Batestinha](https://github.com/Batestinha/kdeconnect-android-shizuku). The idea of the instant
hotspot is from [Gossip](https://github.com/vmd1/gossip), the code isn't.

## Licence

Like KDE Connect: GPL-2.0-only, GPL-3.0-only or LicenseRef-KDE-Accepted-GPL. See `LICENSES`, and the
notices in each file. KDE Connect is a trademark of KDE e.V., which has nothing to do with this app.
