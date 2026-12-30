<div align="center">

# Tunedrift

**A free, open-source offline music player for Android and Windows, with synced lyrics.**
Plays the songs in your folders, with cover art, synced lyrics, playlists and favorites.
Goes with [MusicFlow](https://github.com/captentv1/musicflow) to download music. No account, no ads.

[![Download for Android](https://img.shields.io/github/v/release/captentv1/tunedrift?label=Download%20APK&style=for-the-badge)](https://github.com/captentv1/tunedrift/releases/latest/download/Tunedrift.apk)
[![Download for Windows](https://img.shields.io/badge/Windows-Download%20installer-0078d4?style=for-the-badge)](https://github.com/captentv1/tunedrift/releases/latest/download/Tunedrift-Setup.exe)
[![License GPL-3.0](https://img.shields.io/badge/license-GPL--3.0-blue?style=for-the-badge)](LICENSE)

[Website](https://captentv1.github.io/tunedrift/) · [Download](https://github.com/captentv1/tunedrift/releases/latest) · [Report a bug](https://github.com/captentv1/tunedrift/issues)

<sub>Formerly “MusicFlow Play” and “Playwave”.</sub>

</div>

<p align="center">
  <img src="docs/captures/1-songs.png" width="38%" alt="Library">
  <img src="docs/captures/2-lyrics.png" width="38%" alt="Synced lyrics">
  <img src="docs/captures/3-phone-album.png" width="10.5%" alt="Album on a phone">
  <img src="docs/captures/4-phone-player.png" width="10.5%" alt="Player on a phone">
</p>

## Features

Tunedrift is a **local music player** (MP3, FLAC, M4A, Opus, OGG, WAV) with **synced lyrics** (LRC), **karaoke mode**, **car mode**, **Android Auto**, home-screen widgets, playlists, favorites and smart mixes. It can also **import Spotify and YouTube playlists** and download them with MusicFlow, with clean tags and album art.


- **Library** by songs, artists and albums, subfolders included; search without accents
- **Player**: play/pause, previous/next, shuffle, repeat, queue (play next, reorder, remove)
- **Background playback** with lock-screen, notification and headphone controls (Android), media keys (PC)
- **AI karaoke**: the voice removed (or kept alone) by a small neural network on the phone, without internet
- **DJ transitions**: the next song comes in on the beat, at the same tempo
- **Synced lyrics** (`.lrc` or tags), tap a line to jump; search online on LRCLIB when a song has none
- **Playlists and favorites**
- **Edit song info** (title, artist, album…), fix albums online from their track list, song details
- **Browse online**: Popular now, every genre and popular playlists, with search inside each one
- **Widgets and notification that work with the app closed**: play, next, previous, shortcuts
- **Search online and download** (MusicFlow inside the app): best version, tags, cover and lyrics
- **Import** playlists from a link, your Spotify or YouTube account, your computer (over Wi-Fi) or a file, into one
  root folder; songs already on the device are linked, never downloaded twice
- Formats: MP3, FLAC, WAV, M4A/AAC, Opus, OGG (whatever the browser can play)

## Install

**Android (8.0 or newer, 64-bit)**
1. Download [`Tunedrift.apk`](https://github.com/captentv1/tunedrift/releases/latest/download/Tunedrift.apk).
2. Open it and allow installing from this source.
3. Allow access to music and notifications. Songs in `Music` and `Download` appear; add other folders in **Settings**.

In **Import**, choose the root folder (e.g. `Music/MusicFlow`) and allow access to all files when asked.

**Windows 10/11**
1. Download [`Tunedrift-Setup.exe`](https://github.com/captentv1/tunedrift/releases/latest/download/Tunedrift-Setup.exe).
2. Double-click it and follow the steps: Tunedrift gets an icon on the desktop and in the Start menu, and opens in its own window (`Tunedrift.exe --browser` opens it in the browser instead). (If Windows shows “Windows protected your PC”: *More info › Run anyway*.)
3. Later versions install by themselves when you close Tunedrift (Settings › Updates to turn it off). To remove it: Windows *Settings › Apps*; your music, playlists and settings stay.

Search, download and **Import** come from MusicFlow's code inside the player. From source they need
MusicFlow's packages: `pip install -r musicflow/desktop/requirements.txt`.

Other systems: run from source, below.

## Run from source

```bash
git clone --recurse-submodules https://github.com/captentv1/tunedrift.git
cd tunedrift
python -m pip install -r requirements.txt
python server/mfp_server.py              # opens http://127.0.0.1:5091
```

On Windows, `run.bat` does the last step. Add your music folders in **Settings** (the default is `Music` in your home folder).

### On your phone, from the computer's library

```bash
python server/mfp_server.py --lan        # or run_lan.bat
```

The server prints a link such as `http://192.168.1.20:5091/?t=…`. Open it on a phone connected to the
same Wi-Fi, then “Add to home screen”. The link contains the key: without it nothing is served.
The music is read from the computer, so the computer stays on.

## How it is built

| Folder | Content |
|---|---|
| `musicflow/` | Git submodule of MusicFlow. Its code is used as is, inside the player's server: `core/`, and its server (`desktop/app.py` on PC, `mobile_app.py` on Android) for search and download. Its page is not used. |
| `server/` | Small Flask server: reads the folders, serves the audio (with seeking), covers, lyrics, playlists and favorites. `downloads.py` is the download queue (songs already on the device are linked), `importer.py` the Import tab (links, Spotify account, YouTube channel, another Tunedrift, files), `mf_bridge.py` calls MusicFlow's code. |
| `web/` | The single page, for PC and phone. |
| `android/` | The Android app, 100 % native since 2.1: Kotlin, Jetpack Compose (Liquid Glass, Glass and Classic styles), Media3/ExoPlayer in a media library service (notification, lock screen, Android Auto, widgets), Room for the library, a DJ mode with two decks, and search, download and playlist import with NewPipe Extractor (GitHub version only). No Python on the phone. |
| `.github/workflows/build-apk.yml` | Builds the APK, starts it on an Android 12 emulator, plays every format, opens every screen and the DJ mode, swipes the app away while it plays (`ci/native_test.py`), publishes it as a release on `main` (a pre-release while `android/PRERELEASE` exists). |
| `tests/` | `python -m pytest tests` (needs `ffmpeg` to make test songs). |

To take a newer MusicFlow: `git submodule update --remote musicflow`, then commit.

Settings, the library index, playlists and favorites are stored in `%APPDATA%\MusicFlowPlay`
(`~/.local/share/musicflow-play` elsewhere). Songs are never changed, except lyrics saved on request.

## Import from Spotify or YouTube

No key and no developer account:

- **Spotify** (phone app): Import › Spotify › **Connect Spotify** opens Spotify's own sign-in page in the app; sign in
  with your usual account (e-mail with password or a code). A hidden page of Spotify's web player then reads your
  playlists and Liked Songs for you. Disconnect removes the session from the app. On the computer, paste a playlist
  link instead.
- **YouTube**: paste your channel link or @name: its public playlists are listed (read with yt-dlp, no sign-in).

A playlist link needs no account.

## Next

- Listen online without downloading (streaming through MusicFlow's search and yt-dlp)

## Build the APK

GitHub Actions builds it on every push. Locally: JDK 17, Android SDK (platform 36), Python 3.13.

```bash
cd android
gradlew assembleRelease           # → app/build/outputs/apk/release/app-release.apk
```

Without `android/keystore.properties` (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`) the APK is
signed with a test key.

## License

GPL-3.0, like MusicFlow.

<sub>Keywords: offline music player, MP3 player, FLAC player, local music player, synced lyrics, LRC lyrics, karaoke, Android Auto music player, Spotify playlist import, YouTube playlist, music downloader, Android APK, Windows, free, open source, no ads.</sub>
