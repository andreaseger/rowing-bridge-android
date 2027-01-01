# Rowing Bridge for Android

Shows a Bluetooth rowing machine's live data and broadcasts it as an ANT+ rower through a USB ANT stick, so a Garmin
watch can record the session. Native Android version of [rowing-bridge](https://github.com/andreaseger/rowing-bridge).

- Works with SmartRow and with rowers that speak the Bluetooth fitness standard (FTMS). The app detects which one it is.
- Pick the rower once; after that the app finds it by itself. It reconnects if the rower drops out mid-session.
- Plugging in the ANT stick opens the app and grants it access; tick _Always open_ to be asked only once. The stick can
  be replugged at any time, and a session works without one too.
- The session keeps running with the screen off or while another app is open.
- Live gauge, power, force curve, timeline and 500 m splits, with target bands for stroke rate and pace. A summary at
  the end. The layout adapts to phones and tablets in both orientations.
- Sessions can be recorded to a JSON file.
- Finished sessions stay in the app, also without recording, and the summary asks how hard each was. Only when they take
  more than 5 MB, the oldest are deleted.
- Guided workouts take a distance or time goal that includes warm-up and cooldown, and fill it with a steady piece, rate
  ladder, 500 m repeats, pyramid, sprints or a surprise mix. Beside the gauge, lanes to keep each stroke in or a race against a
  pace boat guide through each interval. Targets adapt to the last sessions, the last workout of each type and how hard it
  felt, and can be changed before starting or, if wanted, adjust while rowing. With a heart rate signal, rests between
  500 m repeats and pyramid pieces end once recovered and stretch while heart rate stays high; the cooldown makes up the
  difference to the goal. When no effort was given for a held workout, heart rate also tunes the next targets.
- Two fitness tests, the 12 minute Cooper test and a step test, keep all their results to compare over time.
- Shows and saves heart rate from a Garmin watch or an ANT+ heart rate strap while rowing.

For heart rate, turn on _Broadcast Heart Rate_ in the watch's indoor rowing activity settings. Any ANT+ heart rate
strap works too. The app uses the first ANT+ sensor it finds.

![Live screen](assets/live.png)

## Install

Download the APK from the [latest release](https://github.com/andreaseger/rowing-bridge-android/releases/latest).

> [!NOTE]
> This is a personal project that works for me, with my rower and devices. It may not work with yours, and there is no
> support. The app and the prebuilt APK come without any warranty; use them at your own risk.

## Requirements

- Android 13 or newer, with Bluetooth LE and USB host (OTG) support
- An ANT+ USB stick (Dynastream/Garmin ANTUSB2 or ANTUSB-m, or a compatible one)
- The ANT+ network key. It isn't part of the app: tap _Fetch key from Garmin_ once in the ANT+ settings on the setup
  screen. This loads it from
  [Garmin's developer site](https://developer.garmin.com/ant-program/ant-ant-plus/network-keys/), where it is subject to
  the [ANT+ Adopter Agreement](https://developer.garmin.com/ant-program/licensing/adopter-agreement/), and keeps it on
  the device. It can also be typed in.

## Development

[mise](https://mise.jdx.dev) installs the JDK and ktlint. Gradle downloads the Android SDK, for which the tasks accept
the [Android SDK license](https://developer.android.com/studio/terms).

```bash
mise install
mise run check     # ktlint, Android lint, unit tests
mise run format
mise run build     # release APK in app/build/outputs/apk/release
mise run install   # debug build on a connected device
```

Debug builds install next to the release and list a _Simulated SmartRow_ that replays a real recording, so the app can
be tried without a rower.

| Package   | Contents                                                                                  |
| --------- | ----------------------------------------------------------------------------------------- |
| `rower`   | Bluetooth scan and connection, SmartRow and FTMS parsers                                  |
| `ant`     | ANT+ messages, fitness equipment pages, USB stick                                         |
| `session` | Turns telemetry into distance, splits, highlights and recording; stores finished sessions |
| `workout` | Guided workouts: what past sessions say about the rower, the plans, and following them    |
| `ui`      | Compose screens                                                                           |

`Bridge` ties them together and `BridgeService` keeps it alive in the background.

## Builds and releases

Development happens on a private Forgejo instance, which pushes `main` and the tags to GitHub. Pull requests on GitHub
are welcome; they get merged on Forgejo and arrive on GitHub from there.

[Tekton](.tekton/ci.yaml) on Forgejo is the CI: it runs `check` and `build` on every pull request and on `main`, whose
newest APK is the `dev` prerelease. Pull requests on GitHub get no checks there.

`mise run release` tags the next version (`YYYY.MM.PATCH`, such as `v2026.12.0`), for which the CI publishes a release
with the same APK on Forgejo and GitHub.

Local builds are signed with a different key than releases, so they can't update each other: uninstall one before
installing the other. The same goes for APKs from GitHub up to 2027.01.1, which had their own key.
