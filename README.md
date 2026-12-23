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

![Live screen](assets/live.png)

## Install

Download the APK from the [latest release](https://github.com/andreaseger/rowing-bridge-android/releases/latest).

## Requirements

- Android 13 or newer, with Bluetooth LE and USB host (OTG) support
- An ANT+ USB stick (Dynastream/Garmin ANTUSB2 or ANTUSB-m, or a compatible one)
- The ANT+ network key. It isn't part of the published APKs: enter it once under _ANT+ settings_ on the setup screen, or
  set `ANT_NETWORK_KEY` when building your own.
  [Where to get it](https://github.com/andreaseger/rowing-bridge/blob/main/docs/network-key.md).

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

| Package   | Contents                                                        |
| --------- | --------------------------------------------------------------- |
| `rower`   | Bluetooth scan and connection, SmartRow and FTMS parsers        |
| `ant`     | ANT+ messages, fitness equipment pages, USB stick               |
| `session` | Turns telemetry into distance, splits, highlights and recording |
| `ui`      | Compose screens                                                 |

`Bridge` ties them together and `BridgeService` keeps it alive in the background.

## Builds and releases

Development happens on a private Forgejo instance, which pushes `main` and the tags to GitHub. Pull requests on GitHub
are welcome; they get merged on Forgejo and arrive on GitHub from there.

Both run `check` and `build` on every pull request and on `main`:

|                      | [GitHub Actions](.github/workflows/ci.yaml) | [Tekton](.tekton/ci.yaml) on Forgejo |
| -------------------- | ------------------------------------------- | ------------------------------------ |
| ANT+ network key     | Entered in the app                          | Built in                             |
| Newest APK of `main` | Artifact of the workflow run                | `dev` prerelease                     |

`mise run release` tags the next version (`YYYY.MM.PATCH`, such as `v2026.12.0`), for which both publish a release with
their APK.

GitHub, Forgejo and local builds are signed with different keys, so they can't update each other: uninstall one before
installing the other.
