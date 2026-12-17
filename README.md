# Auto Dynamic Lyric for Android Auto

<p align="center"><img src="docs/preview.jpg" alt="
AutoDynamicLyric
 preview" width="100%"></p>

<sub>Concept preview illustration of the app.</sub>

Shows time-synced lyrics (like Apple's Dynamic Lyrics) on the Android Auto screen.

Android Auto does not allow third-party custom UI, so this app is a **companion**: it watches whatever
music app is playing on the phone (Spotify, YouTube Music, …), fetches synced lyrics from
[LRCLIB](https://lrclib.net) (no API key), and exposes its own Android Auto media session whose **title is the
current lyric line**, **artist is the next line** and **album is the previous line**. Play/pause/skip/seek
from the car are forwarded to the real player.

## Build
Requires JDK 17 and the Android SDK (`local.properties` with `sdk.dir`, or `ANDROID_HOME`).

```
./gradlew assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest
```

## Use
1. Install the APK, open **Auto Dynamic Lyric**, tap the ⚙ icon (top right), choose *Open notification access* and enable it. The car display toggle is in the same panel.
   (This is what lets the app read other apps' now-playing info.)
2. Play music in your normal player.
3. In Android Auto open the media/app launcher and pick **Auto Dynamic Lyric**.

## Limits
- Sideloaded apps only show in Android Auto when **Developer mode** is on (tap *Version* in Android Auto
  settings 10 times) and **Settings → Developer settings → Unknown sources** is enabled.
- The car display decides how often it redraws metadata; lines can lag by a fraction of a second or be
  skipped when lyrics change quickly. Some head units truncate long lines.
- Lyrics come from LRCLIB; tracks not in its database show "No synced lyrics found". Track title, artist and
  duration are sent to lrclib.net. Results are cached in the app cache directory.
- Position sync relies on the source player reporting accurate playback state.
- Behavior on a real head unit/Desktop Head Unit has not been tested in this repository's build environment.
