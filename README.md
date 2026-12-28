# Domo for Android

The phone's side of Domo, an app for the Mac, by [@Genxster1998](https://github.com/Genxster1998).
It's built on [KDE Connect](https://invent.kde.org/network/kdeconnect-android) 1.37.0, and on the
fork with Shizuku by Shoukaku39 and [Batestinha](https://github.com/Batestinha/kdeconnect-android-shizuku).

It's a full KDE Connect too: every plugin is still there, and it works with KDE Connect,
GSConnect and others. What only Domo understands has packets of its own, `kdeconnect.domo.…`,
which other computers never get.

The app has an id of its own, `com.genx.domo`. So it installs next to KDE Connect, and has to be
paired and allowed things once. Remove the other one afterwards, or computers see the phone twice.

## What it adds to KDE Connect

- The list of installed apps, with names and icons, kept up to date (`AppListPlugin`).
- Instant hotspot (`HotspotPlugin`): the computer turns on the hotspot and joins it, through Shizuku.
  Without a common network it calls over Bluetooth with numbers that both agreed on before and that
  count once, and the phone listens only while the computer is away. The idea is from Gossip, the
  code isn't.
- Photos and videos to look through on the computer (`PhotosPlugin`): the list, small pictures of
  what's on its screen, one as large as the screen when it's opened, and pieces of a video while it
  plays. A whole file only goes out to be saved.
- Notifications come with a contact's photo or the app's own icon, instead of its white symbol
  for the status bar. All lines of a summary are sent, and the picture for computers that take it.
- Automatic background clipboard sync on Android 10+ through Shizuku. When Android
  denies the app a background clipboard read, a privileged Shizuku user service
  reads the clipboard and sends it back to KDE Connect.
- AIDL interfaces connecting the clipboard monitor service to the app, plus the
  Shizuku dependencies, provider, permission handling, and startup initialization.
- Integration with upstream's Kotlin clipboard listener, including propagation of
  Android's sensitive-clipboard flag so the existing privacy preference still applies.
- Image clipboard sync. Copying an image (for example a screenshot or a picture in
  Chrome) sends the image bytes with the `kdeconnect.clipboard.file` packet, the
  same protocol used by KDE Connect for the desktop. Received images are stored in
  the app cache and placed on the Android clipboard as a `content://` URI, so
  pasting works in any app. Device-local `content://` URIs are never synced as
  clipboard text, which also removes the clipboard echo loop where a desktop
  client sent the URI back to the phone. The remote client must advertise the
  `kdeconnect.clipboard.file` capability; otherwise images are skipped.

- Call control. A computer can answer, decline and end calls, and place new ones, with
  the `kdeconnect.callcontrol` packets described in `CallControlPlugin`. It needs the
  permission to manage phone calls, and no Shizuku.
- Locking the device from a computer, with the `kdeconnect.lock` packets of KDE Connect's
  desktop app. It works through Shizuku, or through the accessibility service for remote
  input if that's on.
- A notification when Shizuku has stopped, since copied text isn't sent until it runs
  again. The clipboard monitor then comes back by itself.

The normal KDE Connect features are retained. The existing READ_LOGS clipboard
path remains available as a fallback when Shizuku is unavailable or unauthorized;
the app does not need READ_LOGS permission when the Shizuku service is used.

Compared with the earlier Shizuku fork, this implementation uses a dedicated
Shizuku user service and AIDL callbacks for privileged clipboard reads. The
privileged service streams image clips to the app as file descriptors, so
background image sync does not depend on the app holding clipboard focus.

## Merging from KDE Connect

The code keeps its packages and names. Take KDE Connect's version of the texts, then run
`python3 domo/rename.py`, which calls the app Domo in all languages.

## Licence

Like KDE Connect: GPL-2.0-only, GPL-3.0-only or LicenseRef-KDE-Accepted-GPL. See `LICENSES`, and the
notices in each file. KDE Connect is a trademark of KDE e.V., which has nothing to do with this app.
