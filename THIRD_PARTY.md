# Third-party notices

Bellatrix is licensed under the **GNU General Public License, version 3** (see [`LICENSE`](LICENSE)).
It builds on, bundles, or downloads the third-party software listed here. Each component keeps its
own license; nothing in Bellatrix's license changes that. The short form of this list is in
[`NOTICE`](NOTICE). The app's own **Settings → Licenses** screen shows the main components
(bundled native code, engines, fonts and the larger libraries) with their license texts; this
file is the complete list, including the Google SDKs and the smaller Gradle dependencies the
in-app screen does not enumerate.

Licenses are those the upstream projects declare for the pinned versions below. Entries marked
*(confirm upstream)* were not re-checked against the upstream repository when this file was
written; check them before redistributing a modified build.

## Mozilla

### GeckoView — Firefox's engine

| | |
|---|---|
| Artifact | `org.mozilla.geckoview:geckoview-arm64-v8a:150.0.20260511200624` |
| License | [Mozilla Public License 2.0](https://www.mozilla.org/MPL/2.0/) (the engine also contains code under other licenses, listed in Firefox's `about:license`) |
| Copyright | Mozilla Foundation and contributors |
| Website | <https://mozilla.github.io/geckoview/> |
| Source | <https://ftp.mozilla.org/pub/firefox/releases/150.0/source/> (the Firefox 150.0 release) |

The Browser renders pages with GeckoView. It is used **unmodified**, as built and published by Mozilla
on <https://maven.mozilla.org/>; Bellatrix contains no changes to Mozilla's source files. Under MPL 2.0
section 3, the source of the engine is available from Mozilla at the address above, and the license
text at <https://www.mozilla.org/MPL/2.0/>. Bellatrix's own files are not covered by the MPL: they are
a separate work under the GPL 3.0, which the MPL 2.0 allows (sections 3.3 and 1.12).

### Firefox for Android (Fenix) — design reference

| | |
|---|---|
| License | [Mozilla Public License 2.0](https://www.mozilla.org/MPL/2.0/) |
| Copyright | Mozilla Foundation and contributors |
| Source | <https://searchfox.org/mozilla-central/source/mobile/android/fenix> |

The Browser's new-tab home and tab tray follow the layout, sizes and colors of Firefox for Android:
the tab card of Fenix's `TabGridItem` (202 dp cards, 1 dp outline, 8 dp corners, a 4 dp violet outline
for the selected tab, 16 dp icon, 24 dp close button) and its dark and light palettes. **No Fenix source
file is included**: Bellatrix's implementation is its own code written with Android's view classes.

### Trademarks

*Mozilla*, *Firefox* and the Firefox logo are trademarks of the Mozilla Foundation. The MPL 2.0 grants
no trademark rights (section 2.3). Bellatrix is not affiliated with, endorsed by or sponsored by
Mozilla, and its Browser is not Mozilla Firefox. Anyone who redistributes a modified Bellatrix should
follow Mozilla's trademark policy: <https://www.mozilla.org/foundation/trademarks/policy/>.

## Linux subsystem (bundled in the APK)

| Component | License | Notes |
|---|---|---|
| [PRoot](https://proot-me.github.io) | GPL-2.0-or-later | Termux's 5.1.107.96 build with the patches in [`patches/proot`](patches/proot). Copyright (C) 2015 STMicroelectronics |
| [talloc](https://talloc.samba.org) | LGPL-3.0-or-later | 2.5.0, Termux build. Copyright (C) Andrew Tridgell, Stefan Metzmacher |
| [libandroid-shmem](https://github.com/termux/libandroid-shmem) | BSD-3-Clause | v0.7. Copyright (c) Sergii Pylypenko, Fredrik Fornwall |
| [Mesa](https://mesa3d.org) (zink) | MIT, and the permissive licenses in Mesa's `licenses/` | 26.2.4, shipped as `assets/mesa-zink/mesa-zink.tar.xz` |
| [wayland-protocols](https://gitlab.freedesktop.org/wayland/wayland-protocols) | MIT | Copyright Kristian Høgsberg, Intel, Collabora, Red Hat and others |
| `patches/proot/fastpath/fastpath.c` | GPL-3.0 | Bellatrix's own code |

## Libraries (Gradle dependencies)

| Library | Version | License |
|---|---|---|
| [Kotlin](https://kotlinlang.org) standard library (from the Kotlin Gradle plugin) | 2.4.21 | Apache-2.0 |
| [kotlinx.coroutines](https://github.com/Kotlin/kotlinx.coroutines) (`kotlinx-coroutines-android`) | 1.9.0 | Apache-2.0 |
| [LuaJ](https://github.com/luaj/luaj) (`luaj-jse`) | 3.0.1 | MIT |
| [Shizuku API and provider](https://github.com/RikkaApps/Shizuku-API) | 12.2.0 | see upstream *(confirm upstream)* |
| [Compose Multiplatform](https://github.com/JetBrains/compose-multiplatform) (runtime, foundation, ui) | 1.11.1 | Apache-2.0 |
| [AndroidX](https://developer.android.com/jetpack/androidx) (core, appcompat, fragment, activity, lifecycle, work, navigation, datastore, constraintlayout, recyclerview, viewpager2, browser, webkit, transition, and the rest listed in `app/build.gradle.kts`) | as pinned | Apache-2.0 |
| [Media3](https://developer.android.com/media/media3) (common, exoplayer, ui, transformer, effect) | 1.5.1 | Apache-2.0 |
| [Material Components for Android](https://github.com/material-components/material-components-android) | 1.12.0 | Apache-2.0 |
| [Gson](https://github.com/google/gson) | 2.11.0 | Apache-2.0 |
| [Glide](https://github.com/bumptech/glide) | 4.16.0 | BSD-2-Clause, with parts under MIT and Apache-2.0 |
| [SubsamplingScaleImageView](https://github.com/davemorrissey/subsampling-scale-image-view) | 3.10.0 | Apache-2.0 |
| [AndroidSVG](https://bigbadaboom.github.io/androidsvg/) | 1.4 | Apache-2.0 |
| [Apache Commons Compress](https://commons.apache.org/proper/commons-compress/) | 1.26.2 | Apache-2.0 |
| [XZ for Java](https://tukaani.org/xz/java.html) | 1.10 | Public domain |
| [JSON-java](https://github.com/stleary/JSON-java) | bundled | Public domain |

### Google SDKs (proprietary)

| Library | Version | Terms |
|---|---|---|
| Google Mobile Ads SDK (`play-services-ads`) | 25.3.0 | Google's terms, not open source |
| User Messaging Platform (`user-messaging-platform`) | 4.0.0 | Google's terms, not open source |
| Play In-App Updates (`app-update-ktx`) | 2.1.0 | Android SDK License / Play terms, not open source |

These are consumed as binaries from Google's Maven repository and are **not** covered by the GPL
licence that covers Bellatrix's own code.

## Fonts, icons and build tools

| Component | License | Where |
|---|---|---|
| [Nerd Fonts](https://www.nerdfonts.com) Symbols Only | MIT. Copyright (c) 2014 Ryan L McIntyre; its glyph sets keep their own licenses | `res/font/nerd_symbols.ttf` |
| [Noto Sans Symbols](https://fonts.google.com/noto) | SIL OFL 1.1 | `res/font/noto_symbols.ttf` |
| [Roboto](https://fonts.google.com/specimen/Roboto) (numbers subset) | Apache-2.0 | `res/font/roboto_medium_numbers.ttf` |
| [Weather Icons](https://erikflowers.github.io/weather-icons/) | SIL OFL 1.1. Copyright (c) Erik Flowers | weather glyphs |
| [Material Design Icons](https://pictogrammers.com/library/mdi/) | Apache-2.0. Copyright (c) Pictogrammers | icons |
| [uber-apk-signer](https://github.com/patrickfav/uber-apk-signer) | Apache-2.0 *(confirm upstream)* | `tools/uber-apk-signer.jar` — a legacy local signing utility kept in the repo; CI does not invoke it (release signing is Gradle's, from repository secrets) |

Full texts of Apache-2.0, BSD-2-Clause, BSD-3-Clause, GPL-2.0, GPL-3.0, LGPL-3.0, MIT and OFL-1.1 are in
`app/src/main/assets/licenses/`.

## Downloaded at run time (not in the APK)

The optional Linux system fetches these on the person's request. Each is under its own license; they
are not part of Bellatrix.

| Component | Source | License |
|---|---|---|
| Void Linux base system and its packages | <https://repo-default.voidlinux.org/live/current> | per package |
| [JetBrains Mono](https://www.jetbrains.com/lp/mono/) | <https://github.com/google/fonts> | SIL OFL 1.1 |
| Nerd Fonts Symbols Only | <https://github.com/ryanoasis/nerd-fonts> | MIT |
| [cliamp](https://github.com/bjarneo/cliamp) | its GitHub releases | see upstream *(confirm upstream)* |
| PanVK build for Android (Mali) | <https://github.com/zenithblue-oss/panvk-kbase-android> | Mesa's MIT license *(confirm upstream)* |
| Turnip build for Android (Adreno) | <https://github.com/lfdevs/mesa-for-android-container> | Mesa's MIT license *(confirm upstream)* |

## Trademarks

Firefox and Mozilla (Mozilla Foundation), Chrome and Google (Google LLC), Windows (Microsoft) and the
names and logos of the coding agents shown in `assets/icons/` belong to their owners. They appear only
to name or identify those products. Bellatrix is not affiliated with, endorsed by or sponsored by any
of them, and is not Microsoft Windows or Windows 365.
