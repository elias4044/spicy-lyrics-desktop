# Spicy Lyrics Desktop

Spicy Lyrics Desktop brings synced lyrics to Windows. It follows the music already playing in Spotify, a browser, or another Windows media app. You can also play local audio and import TTML, LRC, or plain-text lyrics.

Unlike the Spicetify extentsion Spicy Lyrics, this runs nearly natively which means a lot better performance and supports almost all music platforms — while supporting more sources for grabbing lyrics, which means, from my testing, almost every song being word synced or at least synced. 

The app adapts the lyrics engine and renderer from [Spicy Lyrics Mobile](https://github.com/spicylyrics/mobile) at revision [f005aaa](https://github.com/spicylyrics/mobile/tree/f005aaa33a51d1fedfab8af15fce9f929dc41407).

<img src="./readme/preview.png" alt="Preview of the app" width="500">

## Install on Windows

Download `SpicyLyrics-<version>.msi` from [GitHub Releases](https://github.com/elias4044/spicy-lyrics-desktop/releases), then run it and open **SpicyLyrics** from Start. The per-user installer includes Java and the Windows media bridge. It supports x64 Windows 10 (1809 or later) and Windows 11. You can uninstall it from Windows Settings under **Apps**. Release installers are unsigned and come with a SHA-256 checksum.

You can also run the portable build by opening `SpicyLyrics.exe` inside the `SpicyLyrics` folder. Keep the `app` and `runtime` folders beside it. Choose **Connect → Try the lyrics demo** to preview the app without a music service.

## Connect a music source

| Connection | How to use it |
| --- | --- |
| Windows media | Start a song in an app that publishes Windows media metadata. Use **Connect → Choose a Windows media session** to pin a specific player. Timing and controls depend on the selected app. |
| Spotify desktop | Choose **Connect → Follow Spotify desktop** to stay with Spotify when another app starts playing. You can play, pause, skip or seek when Spotify exposes those controls to Windows. |
| Local files | Open or drop audio files. Multiple files play as a queue. Matching TTML, LRC, and TXT sidecar files load automatically. |
| Browser tab | Load the included `browser-companion` folder as an unpacked extension in Chrome or Edge. Choose **Connect → Connect a browser tab**, then enter the pairing code in the extension on the music tab. Spotify Web Player can also report its track ID and accept play, pause and skip commands through the companion. |
| Manual timing | Enter a title and artist, then play alongside your music source. Adjust the clock with the timeline or arrow keys. |

Click a timed lyric to seek to it. Plain lyrics scroll with playback when the track duration is available. **Up Next** previews the next local queue track. The **Sync** menu adjusts the current song's offset, and **Settings → Lyrics & sync** sets a global offset.

| Shortcut | Action |
| --- | --- |
| Space | Play or pause |
| Left / Right | Seek five seconds |
| F11 / Esc | Enter or leave fullscreen |
| Ctrl+M | Toggle mini lyrics |
| Ctrl+O | Open audio files |
| Ctrl+L | Toggle the cover view |
| Ctrl+, | Open Settings |

## Lyrics and privacy

### How the current song is identified

1. The Windows media bridge asks Windows which player is active and reads its title, artist, album and playback timeline. Auto mode follows the Windows active session if it is playing, then looks for another playing session. The Spotify desktop option limits that search to Spotify. The browser companion reads the paired tab and uses the track ID from Spotify Web Player’s now-playing link when available.
2. The app looks for imported or local lyrics first. Enabled online providers then use cleaned song metadata or a Spotify track ID. Spotify-backed sources can match by title, artist, album and duration, and Spicy Lyrics checks alternate releases when it can identify the same recording. LRCLIB can retry without guest credits and search when the player has yet to report a duration. **Lyrics → Set Spotify track ID** lets you choose a specific recording. **Lyrics → Open track in Spotify** appears when a Spotify ID is available.
3. Playback artwork comes from the Windows thumbnail, local file or paired browser tab. If none is available, the app tries Spotify artwork, then DownloadCover.art for tracks with a known Spotify ID. If those sources miss, the app looks up the recording on MusicBrainz for a front cover from the Cover Art Archive. Artwork and lyrics are fetched independently of the playback clock.

The app supports the mobile port's 14 playback provider adapters, including Spicy Lyrics, AMLL TTML DB, Unison, lrc.red, LRCLIB, LRCMux, RMM Revival, Kugou, QQ Music, Kuwo, NetEase, Genius, and YouTube transcripts. Spicy Lyrics uses a built-in public publishable key for lyrics and track search. Use **Settings > Sources** to choose providers or supply your own key; clearing it restores the built-in key. Advanced lookup diagnostics show source outcomes for the current track.

Spicy Lyrics credits appear under the lyrics. Community syncs link to their uploader and maker profiles when supplied. Catalogue syncs show their source name. Lyrics from lrc.red link back to the service, including when its lyrics are used in a blend.

The desktop app currently uses Spicy Lyrics' legacy client-key endpoint. Its [SDK migration guide](https://developers.spicylyrics.org/docs/moving-to-the-sdk) describes a browser-only SDK and asks native integrations to contact Spicy Lyrics before the migration completes.

## Performance options

**Settings > Performance** offers Quality (60 FPS, all effects), Balanced (30 FPS, still cover background, no lyric glow or distance blur), and Low power (24 FPS, solid background, reduced motion, 75% rendering resolution). Animation limits range from 15 to 360 FPS. Actual frame rates depend on the display refresh rate and rendering workload. The 100% setting matches the display's pixel density. The 125% and 150% settings render lyrics with extra detail, while 75% and 50% reduce rendering work. Presets preserve your lyric size, fonts, and cover visibility.

**Settings > Appearance > Show cover art**, also available in the Lyrics menu, hides artwork and gives the lyrics more space. Cover-derived background colors remain available. Ctrl+L still switches between the cover view and lyrics, showing the cover when requested.

Fullscreen uses a borderless window on the current monitor and restores the original window with F11 or Escape. It avoids exclusive display-mode changes. The app respects Java2D options supplied at launch, including `-Dsun.java2d.d3d=false` when diagnosing a graphics-driver issue.

Enabled providers can receive song metadata during lookups. Artwork fallbacks can send song metadata or a Spotify track ID to Spotify, a Spotify track ID to DownloadCover.art, or the title and artist to MusicBrainz. Optional translation sends the text to the selected translation provider. Local lyrics, settings, and caches are stored under `%LOCALAPPDATA%\Spicy Lyrics for Windows`. Settings exports omit API keys and custom header values.

Successful cover art is cached in memory and on disk, shared between Windows media and browser playback, and reused after restarting the app. The disk artwork cache holds up to 256 images within 64 MiB; local file changes invalidate their cached artwork. Failed covers get an initial attempt and up to three retries, five seconds after each failure. Browser image loads also have an eight-second timeout and check the desktop cache before downloading.

Lyrics and translations keep their existing disk caches. Online lookups also use a 64 MiB HTTP cache that follows each service's cache headers. Reloading lyrics bypasses stored lookup responses; **Settings > Advanced > Online lyrics cache** clears the lyric and HTTP caches.

## Build and test

Install JDK 17 and Visual Studio 2022 or Build Tools with **Desktop development with C++** and a Windows SDK with C++/WinRT headers. For the MSI, add [WiX Toolset 3.14.1](https://github.com/wixtoolset/wix3/releases/tag/wix3141rtm) to `PATH` or pass `-WixBin` with the directory containing `candle.exe` and `light.exe`.

```powershell
.\scripts\build-native.ps1
.\gradlew.bat :desktop:run
.\gradlew.bat :core:test
.\gradlew.bat :desktop:test
.\scripts\package-windows.ps1
```

Windows builds with JetBrains Runtime integrate the system caption controls into the app header, with edge and corner resizing and Windows Snap. The player remembers its last regular size and position when enabled in Settings. It can also run with JDK 17 and newer using its themed window controls. Pass `-PackagingJavaHome` to select a packaging SDK, or `-RuntimeImage` to bundle an existing runtime.

```powershell
.\scripts\package-windows.ps1 -Version 0.1.2 -WixBin 'C:\Tools\WiX\bin' -RuntimeImage 'C:\Tools\jbr-25' -OutputDirectory .\desktop\build\package-0.1.2
```

Packaging reports each build step and writes the portable app, MSI, and checksum to `desktop/build/package`. The MSI shows installation progress and adds a **Spicy Lyrics Desktop** group to the Windows Start menu. Pass `-Verbose` for detailed packaging output, `-SkipTests` to skip the core and desktop tests, `-PortableOnly` to skip the MSI, or `-Version 1.2.3` to set the package version. Use a fresh `-OutputDirectory` for repeat builds. GitHub Actions tests Windows builds and prepares a draft release with the installer for version tags such as `v0.1.0`.

- `desktop` contains the Kotlin player, settings, and Java2D renderer.
- `core` contains the Kotlin lyrics engine, provider adapters, parsers, and tests.
- `native` contains the C++/WinRT media bridge.
- `browser-companion` contains the optional browser extension.

The desktop build requires no Android SDK or separate Android checkout. Spring is the default renderer. Bloom, lyric sizing, and local font files are available under **Settings → Lyrics**.

## Contribute

See [Contributing](CONTRIBUTING.md) for development and pull requests. Report regular bugs in [Issues](https://github.com/elias4044/spicy-lyrics-desktop/issues) and security issues through the [security policy](SECURITY.md).

The application is licensed under the [GNU Affero General Public License v3](LICENSE). See [Third-party notices](THIRD_PARTY_NOTICES.md) for upstream credits and bundled dependencies.
