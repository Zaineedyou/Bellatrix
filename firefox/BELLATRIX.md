# Firefox for Android in Bellatrix

`firefox/` holds the Firefox for Android sources (Fenix, android-components and the Gradle plugins they use) exactly
as they are in Mozilla's `mozilla-central` under `mobile/android/`, at version `163.0a1`
(see `mobile/android/version.txt`), plus `gradle/libs.versions.toml` from its root. They are under the
**Mozilla Public License 2.0** (<https://www.mozilla.org/MPL/2.0/>), Copyright Mozilla Foundation and contributors;
every file keeps its own header. The rest of Bellatrix is under the GPL 3.0, a separate work.

Left out: `focus-android`, `geckoview` (the engine comes from Maven), `geckoview_example`, `examples`, `docs`,
`test_infra`, `test_runner` and the rest of mozilla-central.

## Changes to Mozilla's files

Section 3.4 of the MPL asks for changes to be said. These are all of them (the list grows with the work; the git history has the rest):

| File | Change |
|---|---|
| `mobile/android/gradle/mozconfig.gradle` | Replaced. The original runs `./mach environment` and reads `config.status.json`; here the same values are written down, so no mach and no object directory are needed |
| `mobile/android/android-components/components/browser/engine-gecko/build.gradle` | `getGeckoViewDependency()` takes GeckoView from `maven.mozilla.org` (the nightly of the source's version, or the build given with `-PgeckoviewVersion=`) instead of from a local build |
| `mobile/android/android-components/components/browser/engine-gecko/src/main/java/mozilla/components/browser/engine/gecko/GeckoEngine.kt` | `runtime` is public instead of private, so the Web Apps of Bellatrix share the one GeckoRuntime |
| `mobile/android/fenix/app/build.gradle` | An Android library instead of an application: no applicationId, versioning, splits, bundle or signing; `TELEMETRY` and `CRASH_REPORTING` are off in every build type |
| `mobile/android/fenix/app/src/main/AndroidManifest.xml` and the manifests of the `debug`, `beta` and `release` source sets | No attributes on `<application>`, no launcher or shortcut aliases, no intent filters on `HomeActivity` and `IntentReceiverActivity`, no `sharedUserId`, no `FenixApplication` name in debug |
| `mobile/android/fenix/app/src/main/java/org/mozilla/fenix/HomeActivity.kt` | Can be the base of Bellatrix's activity: overrides are no longer `final`, `onCreate` is split so Fenix can start in a window later (`startFenixInWindow`), lifecycle, key and touch overrides pass through to the superclass until Fenix has started and while its window has no focus, `recreate()` rebuilds the window, and the theme is added to the activity's instead of replacing it |
| `browser/extensions/webcompat/.gitkeep` | Added, empty: `feature-webcompat` expects this directory of mozilla-central |

## Build

`.github/workflows/build-firefox.yml` builds `:app:assembleDebug` in `firefox/mobile/android/fenix` with JDK 17 and
uploads the APK and `build.log`. Locally: `cd firefox/mobile/android/fenix && ./gradlew :app:assembleDebug`.
GeckoView, application-services and Glean come from Maven, so no Rust or Gecko build is needed.
