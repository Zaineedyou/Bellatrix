# Bellatrix Privacy Policy

Last updated: 2026-12-12

Bellatrix is a free, open-source (GPL-3.0) Android launcher. This policy
describes what data Bellatrix itself handles, where it goes, and where it
does not. The short version is in the [README](README.md#privacy); this
file is the full statement, and the Settings → Privacy screen in the app
links here.

## The short version

- There is **no Bellatrix account, no Bellatrix server, and no telemetry
  or analytics SDK** in the app.
- Microphone, screen and system-audio capture for Linux guest apps only
  happen through Android's own consent prompts, stay on the phone in
  local FIFO pipes, and are never stored or uploaded by Bellatrix.
- There is **no advertising and no analytics/telemetry SDK** in the app:
  the former Start Menu ad slot and the Google Mobile Ads / User
  Messaging Platform libraries (and the advertising-ID permissions) were
  removed.
- Crash reports stay on your phone until you choose to share them.

## Microphone, screen and audio capture for guest apps

Linux guest apps (for example the Discord client
[Altair](https://github.com/Zaineedyou/RustCord-arm64), built for
Bellatrix phones) access the microphone and screen only through
Bellatrix:

- **Microphone.** The microphone opens only while something in Linux is
  recording (a voice call, a recorder). Samples travel through a local
  FIFO (`mic.fifo`) in Bellatrix's private runtime directory and go to
  the guest app. Bellatrix keeps no copy and has no network path for
  them. The Linux session service declares the microphone
  foreground-service type while your recording permission is granted, so
  Android keeps delivering audio during a call in the background; the
  recorder itself opens only for an actual recording.
- **Screen sharing.** A guest asks by writing a request file; Bellatrix
  then shows Android's recording prompt. Nothing is captured unless you
  approve it. On approval (Android 9 / API 29 and newer),
  Bellatrix encodes the screen with a hardware H.264 encoder and writes
  the packets to a local FIFO (`screen.fifo`) that the guest reads. The
  same applies to optional system audio (`screen-audio.fifo`, only with
  the microphone permission granted). Capture stops when the guest
  removes its request, when you stop the projection from the system UI
  or the service notification, or when the guest closes the share; an
  ongoing notification is shown whenever capture runs. While a request
  file exists the prompt may be shown again at most once a minute after
  a refusal; a failed start suppresses it for a minute.
- **Limits, stated honestly.** Bellatrix cannot verify *which* guest app
  wrote a request — any app running inside Linux under your user can ask
  the same way — and the capture FIFOs are readable by any Linux process
  in the shared guest runtime directory. Treat guest apps as code you
  trust, as on a desktop Linux. What a guest app does with samples it
  receives (for example Altair sending them to Discord) is that app's
  behaviour, described in its own repository, not Bellatrix sending data
  anywhere.

Widget audio level meters (`android.audio`) keep only computed levels in
memory — nothing is recorded or saved. Widget dictation prefers
Android's on-device speech recognizer and falls back to the system's
regular recognizer, which may use a network service; only the recognized
text reaches the widget.

## Permissions

Android shows Bellatrix's switches under Settings → Permissions, and
Android keeps the final say on each one. Bellatrix declares:

| Permission | Purpose |
|---|---|
| `RECORD_AUDIO` | Guest voice/recording, widget speech and audio levels, share audio |
| `CAMERA` | Torch widget (flashlight only, no pictures) and websites in the Browser that ask for camera (per-site prompt) |
| `ACCESS_COARSE_LOCATION` | Approximate location for widgets and `bellatrix location`, only after a tap/widget asks; coarse only |
| `READ_CALENDAR` | Calendar widgets and `bellatrix calendar`, read-only, only after a tap asks |
| `READ_MEDIA_IMAGES` / `AUDIO` / `VIDEO`, `ACCESS_MEDIA_LOCATION` | MediaStore libraries browsed by the photo picker, file explorer, music/video apps and media widgets |
| `READ/WRITE_EXTERNAL_STORAGE`, `MANAGE_EXTERNAL_STORAGE` | Shared storage; "All files access" is granted by you in Android Settings and binds the phone's storage into Linux |
| `QUERY_ALL_PACKAGES` | Drawer, Start Menu and app lists enumerating installed apps |
| `READ_BASIC_PHONE_STATE` | Basic SIM/network state for the `android.sim` widget; the stronger phone permission is not requested |
| `BLUETOOTH_CONNECT` / `BLUETOOTH` | AirPods battery/status for widgets and `bellatrix airpods` |
| `POST_NOTIFICATIONS`, `VIBRATE`, `MODIFY_AUDIO_SETTINGS`, `WAKE_LOCK` | Service/download notifications, haptics, volume controls, Linux session |
| `ACCESS_LOCAL_NETWORK` | LAN access from Linux guests and widget `http`/`ws` calls where Android gates it |
| `REQUEST_INSTALL_PACKAGES` / `REQUEST_DELETE_PACKAGES` | The built-in Installer and uninstall flows you start |
| `INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_WIFI_STATE` | Browser, updates, widgets, ads, Linux networking, Wi-Fi controls |
| `SET_WALLPAPER` | Settings → Personalize → Background |
| `WRITE_SETTINGS` | The Mouse settings slider writes Android's `pointer_speed` system setting; requested through Android's "Modify system settings" screen only when you move the slider |
| `FOREGROUND_SERVICE_MEDIA_PROJECTION` | Guest `screen-share.request` full-screen sharing and widget audio levels — only after Android's own recording prompt, with its ongoing notification while running |
| `FOREGROUND_SERVICE*` (`SPECIAL_USE`, `MICROPHONE`) | Linux session service and microphone delivery during calls |

Special access you grant yourself in Android Settings is never taken by
default:

- **Notification access** (notification listener): widgets read
  notification dots, now-playing state and Do Not Disturb. Nothing is
  read before you grant it; revoke it there any time.
- **All files access**, **install unknown apps**, and **Shizuku/Sui**
  (a shell used only for "Install with shell" in PC Update; root is
  recognised as UID 0 through that binder, with no direct `su` path).

Bellatrix sets `allowBackup` but declares no backup includes, so app
data is not configured for Android cloud backup. Cleartext HTTP is
allowed app-wide because the Browser, widgets and local services use
plain `http`; do not enter secrets into cleartext pages.

## Advertising and analytics

None. Bellatrix contains no advertising SDK and no analytics/telemetry
SDK. The Start Menu's former native-ad slot, the Google Mobile Ads and
User Messaging Platform libraries, and the `AD_ID` / `ACCESS_ADSERVICES_*`
permissions were removed; nothing in Bellatrix profiles you for ads or
usage measurement. The one Google library still linked is Play In-App
Updates (`app-update-ktx`, listed in [THIRD_PARTY.md](THIRD_PARTY.md));
PC Update itself reads this repository's GitHub releases.

## Network traffic Bellatrix originates

Apart from the ad slot above and the guest apps you run, Bellatrix
itself contacts:

- **GitHub** — the update check and downloads read this repository's
  releases (`github.com/Zaineedyou/Bellatrix`).
- **Websites you open** in the Browser, including `addons.mozilla.org`
  for Firefox add-ons, and whatever URLs your widgets are configured to
  fetch.
- **Package repositories** (Void Linux and others) only when you install
  Linux software.

Nothing goes to a Bellatrix server, because there isn't one.

## Crash reports

On an uncaught exception Bellatrix writes a report (device details,
stack trace, recent logcat) to your clipboard and to
`Download/Bellatrix-crash.txt` (plus a timestamped copy under
`Download/Bellatrix/`), falling back to private storage if Downloads is
unavailable. It is never sent anywhere automatically; sharing it is your
choice.

## Third-party components

Everything bundled or downloaded, with versions and licences, is listed
in [THIRD_PARTY.md](THIRD_PARTY.md) and [`NOTICE`](NOTICE); the main
components also appear in the app under Settings → Licenses. Guest apps
such as Altair are separate programs with their own policies.

## Changes and contact

If this policy changes, the updated text is committed to this repository
with the app release that changes the behaviour. Questions or reports:
open an issue on
[github.com/Zaineedyou/Bellatrix](https://github.com/Zaineedyou/Bellatrix).
