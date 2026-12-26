# Phylla

An e-reader for iPhone and Android that opens very large EPUB, FB2, MOBI/AZW3
and TXT files without freezing. Two native apps: **Swift / SwiftUI** on iOS,
**Kotlin / Jetpack Compose** on Android. The book page itself is a small
HTML page shared by both, drawn in WKWebView / Android WebView.

## Using it

Tapping the middle of a page shows the menu (contents, search, bookmarks,
display settings, progress slider). Tap the left or right edge, or swipe, to
turn pages. Long-press a word to select it (drag the handles to select more),
then copy, look it up, translate or share it. The menu's Highlight tool marks
text like a highlighter: tap or drag over it, and add a note to what you
marked. Long-press a book in the library for its options.

The menu's speaker reads the book aloud, also with the screen locked. The first
time on Wi-Fi it fetches Phylla's own voice, Man 1 (201 MB, once), and until
it's there one of the phone's voices reads. The bar's voice button switches
between them or deletes Man 1.

Searching (in a book, in the library and in Notes) ignores
capitals, accents and the Turkish dotted and dotless i: "istanbul" finds
"İstanbul" and "kirmizi" finds "Kırmızı". Page numbers are fixed for a given
look (text size, font, spacing, margins, page or scroll).

A book's language decides how words are hyphenated, which dictionary Look Up
uses and what translations start from. It comes from the book, or is guessed
from its text; set it by hand on the book's own page,
under About this file.

Books open from other apps too ("Open with" on Android, "Open in" / Share on
iPhone). Settings, in the You tab, backs up highlights, notes and reading places
to a file and restores them on any phone (the same file works on both apps),
and shows the crash log if the app ever hit an error.

## Project layout

```
ios/
  Phylla.xcodeproj        the iPhone/iPad app (scheme "Phylla")
  Phylla/                 SwiftUI screens, the WebView host, platform glue
  PhyllaCore/             Swift package: converters, library, reader logic (+ tests)
  fetch-onnxruntime.sh    fetches the library that runs Listen mode's own voice
android/
  app/                   the Compose app, the WebView host, the updater
  core/                  pure-Kotlin module: converters, library, reader logic (+ tests)
shared/
  reader-page/           TypeScript source of the book page (built into assets/reader/page.html)
  assets/                bundled into both apps: reader/page.html, fonts/, hyphenation/,
                         voice.json (where Listen mode's own voice is fetched from)
  brand/                 icon artwork
signing/                 the Android release keystore (keep it: see below)
```

`ios/PhyllaCore` and `android/core` are the same design in two languages and
keep the same file formats: book chunks (engine version 3), library and
settings JSON, and the backup file.

## Android app (APK) and updates

Every push to `main` builds a signed APK on GitHub Actions and publishes it as
a release (`build-<n>`, asset `phylla.apk`). Install it once from the latest
release; after that the app shows **Update** whenever a newer build is
published, downloads it and opens Android's installer.

The update number (`versionCode`) is the workflow's run number
(`.github/workflows/android-apk.yml`). If that workflow is recreated or the
repository moved, numbering restarts and Android refuses the "older" version,
so keep the workflow file in place.

The app id is `com.aydinnasibli.phylla` and every APK is signed with
`signing/release.keystore` (alias and password in `android/app/build.gradle.kts`).
Android only installs an update with the same id and the same key: changing
either makes the next build a separate, empty app.

Build locally (JDK 17+, Android SDK with platform 37):

```sh
cd android
./gradlew :core:test            # core unit tests
./gradlew :app:installDebug     # build and install on a phone or emulator
./gradlew :app:lintRelease :app:assembleRelease
```

## iPhone app

Built on this Mac with Xcode and a free Apple ID (team set in the project).

Once: install Xcode, sign in under Xcode → Settings → Accounts, connect the
iPhone, tap **Trust**, and turn on Developer Mode (Settings → Privacy &
Security).

Run `ios/fetch-onnxruntime.sh` once too: it fetches ONNX Runtime (139 MB, not
kept in git), which runs Listen mode's own voice.

Then open `ios/Phylla.xcodeproj`, pick the iPhone and press ▶ (or use the
Release configuration for a build that starts faster). The first time, trust
the developer on the phone: Settings → General → VPN & Device Management.

A free Apple ID's permission runs out every 7 days: build and install again.
Installing over the app keeps its books, highlights and settings.

```sh
cd ios/PhyllaCore && swift test   # core unit tests
```

## Listen mode's own voice

Man 1 is [Supertonic 3](https://huggingface.co/supertone-oss-archive/supertonic-3)
(voice M1) with its weights stored as 16-bit numbers, which halves its size. It
runs on the phone with ONNX Runtime, two threads, no network. Phones that are
too slow or have too little memory, 32-bit Android ones, and books in a language
it doesn't speak keep the phone's voices.

`shared/assets/voice.json` lists its files and where they are; with an empty
`url` the apps offer only the phone's voices. The voice's license (OpenRAIL-M)
has to go with it wherever it's shared: it's among the files, and in the apps
under Settings → Voice license.

ONNX Runtime stays at 1.28.0 in both apps: from 1.29 on it reports usage to
Microsoft unless told not to.

## The book page

`shared/reader-page/src` is the page inside the WebView: page mode (CSS
columns one screen wide) and scroll mode, its own text selection, highlights,
footnotes. After changing it:

```sh
cd shared/reader-page
npm install
npm run typecheck
npm run build        # writes shared/assets/reader/page.html (commit it)
```

CI fails if `page.html` is out of date.

## How big books stay fast

1. **Each book is converted once, as a stream.** The file is read 64 KB at a
   time, decoded, parsed and written out as small chunk files (~30,000
   characters each). A file is never loaded into memory whole, and pictures
   inside books are only taken out when shown.
2. **Reading starts immediately.** The first chunk is ready within a moment;
   the rest is converted in the background while you read.
3. **Only what's near is laid out.** The page holds the current chunk and its
   neighbours, adding and dropping chunks as you read. Page 30,000 costs the
   same as page 3.
