<div align="center">

<img src="docs/images/icon.svg" width="112" alt="">

# Better Frame

**Your own albums on any Android picture frame, tablet, phone or TV.**<br>
No account. No subscription. No cloud in between.

[![Latest release](https://img.shields.io/github/v/release/tavca/better-frame?label=release&color=284777)](https://github.com/tavca/better-frame/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/tavca/better-frame/total?color=284777)](https://github.com/tavca/better-frame/releases)
[![CI](https://img.shields.io/github/actions/workflow/status/tavca/better-frame/ci.yml?branch=main&label=tests)](https://github.com/tavca/better-frame/actions/workflows/ci.yml)
![Android 5.0+](https://img.shields.io/badge/Android-5.0%2B-3ddc84?logo=android&logoColor=white)
[![License: GPL v3](https://img.shields.io/badge/license-GPL--3.0-blue)](LICENSE)
![Created with Claude](https://img.shields.io/badge/Created%20with%20Claude-black?logo=claudecode)

<a href="https://github.com/tavca/better-frame/releases/latest"><img src="docs/images/download-apk.svg" height="54" align="middle" alt="Download the APK from GitHub"></a>
<a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/tavca/better-frame"><img src="https://raw.githubusercontent.com/ImranR98/Obtainium/main/assets/graphics/badge_obtainium.png" height="80" align="middle" alt="Get it on Obtainium"></a>

<img src="docs/images/hero.webp" width="820" alt="A picture frame playing a Better Frame slideshow with clock and photo info">

[Install](#install) · [Features](#features) · [Screenshots](#screenshots) · [Album sources](#album-sources) · [Set up a frame](#set-up-a-picture-frame) · [Build](docs/building.md)

</div>

## Why Better Frame?

Many digital frames only show photos sent through the maker's own app and cloud. Better Frame plays the
albums you already have: a Google Photos or iCloud link, your Nextcloud or NAS, or a folder on the device.

- 📴 **Offline first.** Photos are downloaded once at screen size. The slideshow never waits for the network.
- 🪶 **Made for weak hardware.** About 3 MB, Android 5.0 and up, sparing with memory and processor.
- 🔒 **Private.** No account, ads or tracking. The app only contacts the albums and websites you add, and GitHub for updates.
- 📺 **Works everywhere.** Touch, TV remote or keyboard, in portrait and landscape.

## Screenshots

<div align="center">

| Albums | Album page | Single photo | Appearance |
|:---:|:---:|:---:|:---:|
| <img src="docs/images/overview.webp" width="200" alt="Album overview"> | <img src="docs/images/album.webp" width="200" alt="Album page with cover, play button and photo grid"> | <img src="docs/images/viewer.webp" width="200" alt="Photo viewer"> | <img src="docs/images/appearance.webp" width="200" alt="Theme and accent colors"> |
| <img src="docs/images/overview-dark.webp" width="200" alt="Album overview in dark mode"> | <img src="docs/images/album-dark.webp" width="200" alt="Album page in dark mode"> | <img src="docs/images/settings.webp" width="200" alt="Settings"> | <img src="docs/images/display.webp" width="200" alt="Display settings"> |

| Blurred background for portraits | On-screen controls |
|:---:|:---:|
| <img src="docs/images/slideshow-blur.webp" width="410" alt="A portrait photo with a blurred background"> | <img src="docs/images/slideshow-controls.webp" width="410" alt="Slideshow with controls"> |
| **On a TV: albums** | **On a TV: album page** |
| <img src="docs/images/overview-tv.webp" width="410" alt="Album overview on a TV"> | <img src="docs/images/album-tv.webp" width="410" alt="Album page on a TV"> |

</div>

## Install

1. On the device, open the [**latest release**](https://github.com/tavca/better-frame/releases/latest) and download the file for it:
   - `better-frame-<version>.apk` for phones, tablets and TVs
   - `better-frame-<version>-backbutton.apk` for picture frames without Back and Home buttons
2. Open the file. Allow your browser or file manager to install apps if Android asks.
3. Start Better Frame, tap **Add album**, choose a source, and press **Play album**.

> [!IMPORTANT]
> **Google Play Protect may block the back button version** on newer phones and tablets, without an
> "Install anyway" option. Its [floating Back/Home button](#controls) needs an accessibility service, and Play
> Protect can refuse downloaded apps that have one. Use the normal `better-frame-<version>.apk` there: it does
> not contain that service, and is otherwise the same app.
>
> To switch versions, install the other file over the first. Your albums and settings stay.

**No browser on the frame?** Turn on USB or network debugging and install from a computer with
[ADB](https://developer.android.com/tools/adb):

```sh
adb install better-frame-<version>-backbutton.apk
```

**Updates** come from this page. The app checks once a day and tells you, or installs them by itself at
night (**Settings → Updates**). It checks every download's size, checksum and signing key first.

<details>
<summary>Verify the APK</summary>

Each release includes a `.sha256` file. Releases are signed with the certificate below
(`apksigner verify --print-certs better-frame-<version>.apk`):

```
SHA-256: a2a6967bd4ac2f5481b57bf72d6226cb95bed41ca272c975560b9ab3296d7b76
```

</details>

## Features

| | |
|---|---|
| 🖼️ **Smart crop** | Fills the screen when only a little of the photo would be lost, otherwise shows all of it on a **blurred background**. |
| 🔀 **Smart shuffle** | Every photo once per round, or prefer new photos, rarely shown ones, or **on this day**. |
| 🧩 **Meta albums** | Combine albums, and let some come up more often than others. |
| 🎬 **Videos** | Include or leave out, for all albums or one by one. Muted or with sound. |
| ✨ **Transitions** | Crossfade, slide, zoom, Ken Burns or random. |
| 🕐 **Overlays** | Clock and date, plus the photo's date, title and album. |
| 🌙 **Night schedule** | Dim, black, or screen off with wake-up in the morning. |
| ⏲️ **Sleep timer** | Black or screen off after 15 minutes to 4 hours without a touch or key press. |
| 🌐 **Websites** | Calendars, dashboards or local HTML in fullscreen, with optional [functions](docs/websites.md) for the page. |
| 🔐 **Lock** | A PIN or password for the overview and the settings. |
| 🏠 **Frame mode** | Start on boot, or use Better Frame as the home screen, with a searchable list of your other apps. |
| 📌 **Pin a photo** | Keep one photo on screen until you go back to the slideshow. |
| 🎨 **Material 3** | Light and dark mode, six accent colors, or your wallpaper's colors (Android 12+). |
| 🌍 **11 languages** | English, German, Spanish, French, Italian, Dutch, Polish, Brazilian Portuguese, Russian, Japanese, Simplified Chinese. |

## Album sources

| Source | What you need |
|---|---|
| **Device folder** | Pick a folder on the device or its SD card. |
| **Google Photos** | A shared album link (`photos.app.goo.gl/…`). No sign-in. |
| **iCloud** | A shared album with "Public Website" turned on, or a newer one (`photos.icloud.com/shared/album/…`) open to anyone with the link. No sign-in. |
| **WebDAV** | Address, user name and password: Nextcloud, ownCloud, most NAS systems. |
| **JSON feed** | A list of image addresses. [Format](docs/json-feed.md) |
| **RSS / Atom** | Any feed with pictures. |

> [!NOTE]
> Google Photos and iCloud albums are read the way their public share pages do it. These are not
> official interfaces, so they can change or stop working.

## Websites

Add a website with **Add → Website** on the overview to show it in fullscreen. To leave it, use the corner button, hold
the screen or OK for 2 seconds, or press Back. If all else fails, restart the app or device 4 times within 30
minutes. [More about websites](docs/websites.md).

## Set up a picture frame

1. **Settings → Start-up**: turn on **Start when the device turns on**, or **Use as home screen** for a dedicated frame.
2. **Settings → Night and sleep timer**: choose when the screen goes dark.
3. **Settings → Updates**: choose **Install automatically**. On Android 12+ this needs no tap.

To leave the app on a frame without Back or Home buttons, use **Settings → Exit Better Frame**.

### Launch with ADB

If the frame has no app launcher, or you can't reach it, start Better Frame from a computer:

```sh
adb shell monkey -p io.github.tavca.betterframe -c android.intent.category.LAUNCHER 1
```

### Controls

| Remote or keyboard | Touch | Action |
|---|---|---|
| ← / →, media prev/next | swipe | previous / next photo |
| OK, play/pause | tap for the controls | pause / continue |
| hold OK, ↑ / ↓, MENU | long press | open the albums |
| any key at night | tap | wake for 30 minutes |
| any key after the sleep timer | tap | continue (with "Screen off", most devices need the power button) |

<details>
<summary><b>Floating Back/Home button</b> (experimental)</summary>

<br>

Only in the back button version (`…-backbutton.apk`). For frames without navigation buttons, **Settings → Start-up → Floating navigation button** puts a small
draggable dot over other apps, with Back and Home. Android then asks you to allow "Better Frame
navigation button" on its accessibility page.

It is an accessibility service because Android lets no other kind of app press Back in another app. It
receives no events and no window content, so it cannot see what other apps show.

> [!WARNING]
> On some frames the permission does not stay on, and the button never appears. If that happens on
> yours, please [open an issue](https://github.com/tavca/better-frame/issues) with the model and Android version.

- On Android 13+ you may first have to choose "Allow restricted settings" in the menu of Better Frame's app info page.
- If the frame hides the accessibility page, try ADB. The second command replaces the whole list: if the
  first one shows other services, include them, separated by `:`.

```sh
adb shell settings get secure enabled_accessibility_services
adb shell settings put secure enabled_accessibility_services io.github.tavca.betterframe/io.github.tavca.betterframe.nav.NavButtonService
adb shell settings put secure accessibility_enabled 1
```

</details>

## Good to know

- On Android 10+, start on boot and the morning wake-up need the "Display over other apps" permission. If the device has no such setting, use Better Frame as the home screen.
- WebDAV passwords are encrypted with the Android Keystore on Android 6+. On Android 5 only the app sandbox protects them.

## Contributing

Bug reports, ideas and pull requests are welcome in the [issues](https://github.com/tavca/better-frame/issues).
For a bug, please add the device, its Android version and the app version.

The translations have not been checked by native speakers. Corrections are especially welcome; the
texts are in `app/src/main/res/values-<language>/strings.xml`.

[docs/building.md](docs/building.md) explains how to build, test and release the app.

## License and credits

Better Frame is free software under the [GNU General Public License v3.0](LICENSE).

- Icons: [Material Symbols](https://github.com/google/material-design-icons) by Google, Apache License 2.0
- Photos in the screenshots: [Pexels](https://www.pexels.com), [Pexels License](https://www.pexels.com/license/)

Google Photos, iCloud, Nextcloud and other names belong to their owners. Better Frame is not affiliated with them.
