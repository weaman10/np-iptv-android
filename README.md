# NP IPTV

A free, open source IPTV player for Android TV, tablets and phones. Built for the remote control.

**The app contains no channels, movies or subscriptions.** You sign in with your own Xtream Codes account or M3U playlist, and you are responsible for having the right to watch what it contains.

[**Download the latest APK**](https://github.com/weaman10/np-iptv-releases/releases/latest) · Android 5.0 or later

![Home](docs/home.png)

| Movies | Settings |
|---|---|
| ![Movies](docs/movies.png) | ![Settings](docs/settings.png) |

## Features

- **Live TV** with a timeline guide (EPG), groups folded by country, favourites, channel numbers and catch-up
- **Movies and series** in folders by country, with sorting by rating or release date, resume, next episode, other versions of the same film
- **Sports guide**: today's matches, and which of *your* channels show them
- **Player**: audio and subtitle choice, OpenSubtitles (with your own key), Auto Frame Rate, even volume, timeshift, several channels at once, sleep timer, picture in picture
- **Channel test** that finds broken and slow channels
- **Backup hosts** and your own HTTP or SOCKS5 proxy
- Parental lock, seven themes, backup and restore over the home network
- English, Swedish and Polish
- Your own channel order, and your own numbers for favourite channels

## Install

Download the APK, open it on the device and allow installation from that source. On a TV, an app such as *Downloader* or `adb install np-iptv.apk` works well. The app tells you when there is a new version and can install it itself.

## Privacy

Logins, favourites and settings stay on the device. There is no account, no analytics and no ads. The app talks to your provider and, for the features that need them, to:

| Service | For |
|---|---|
| tvmatchen.nu, tvprogramidag.se, ESPN | match schedules and scores in the sports guide |
| epgshare01.online | guide data when your provider has none |
| api.opensubtitles.com | subtitles, only if you enter a key |
| YouTube | trailers, when you open one |
| GitHub, jsDelivr | update check |

The match and guide sources are public but **unofficial**. They can change or stop working at any time, and their data belongs to them. This project is not affiliated with or endorsed by any of them.

## Build

You need JDK 17 or later and the Android SDK (platform 34).

```bash
export ANDROID_HOME=/path/to/android-sdk
./gradlew assembleDebug            # app/build/outputs/apk/debug/
bash scripts/selfcheck.sh          # tests for matching, folders, proxy, languages ... no device needed
```

`assembleRelease` signs when `NP_KEYSTORE`, `NP_STORE_PASSWORD`, `NP_KEY_ALIAS` and `NP_KEY_PASSWORD` are set. An APK you sign yourself cannot be installed over the official one. If you publish your own version, change `applicationId` and the update address in `UpdateChecker.java`.

The app is plain Java with views built in code: `data/` holds sources, database and logic, `ui/` the screens.

## Add a language

1. Copy `app/src/main/assets/lang/sv.txt` to for example `de.txt` and translate the right side of each `English => translation` line. Keep `\n`, and leave out anything after `##` in the translation. Words after a number can have three forms, `one|few|many` (see `pl.txt`).
2. Add `{"de", "Deutsch"}` to `ALL` in [`Lang.java`](app/src/main/java/com/npiptv/app/Lang.java).
3. Run `bash scripts/selfcheck.sh`. It lists every text that is missing.

Then open a pull request.

## Report a problem

Open an issue and describe what you did and what happened. *Settings → About and updates → Show the latest error report* helps. **Remove server addresses, usernames and passwords before you post.**

## License

[GPL-3.0](LICENSE). You may use, change and share the app, but versions you distribute must also be open source under the same license.
