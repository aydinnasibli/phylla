Phylla is two native mobile apps in one repo: Swift/SwiftUI for iOS (`ios/`) and Kotlin/Jetpack Compose for Android (`android/`). No React Native, Expo or other cross-platform framework. The book page is one HTML page shared by both (`shared/`).

## Layout

- `ios/Phylla.xcodeproj`, `ios/Phylla/`: the iOS app. The project uses synchronized folders, so new files under `ios/Phylla/` are picked up automatically.
- `ios/PhyllaCore/`: Swift package with the converters, library and reader logic, plus tests.
- `android/app/`: the Compose app. `android/core/`: a pure-JVM Kotlin module, the same logic as PhyllaCore.
- `shared/reader-page/src/`: TypeScript source of the book page. `shared/assets/`: the built page, fonts and hyphenation patterns, bundled into both apps.
- `server/`: the friends features' server, a Supabase project: SQL migrations and how to set it up. `shared/assets/server.json` holds its address and publishable key; left empty, the apps hide the friends features.
- Listen mode's own voice ("Man 1", Supertonic 3 at half its size): `NaturalVoice` in both cores, `Voices`, `NaturalSpeaker` and the model in both apps' `reader`. The apps carry ONNX Runtime and fetch the voice's files once, from the address in `shared/assets/voice.json`; left empty, there are only the phone's voices. Keep ONNX Runtime at 1.28.0: later ones report usage to Microsoft.
- `site/i/`: the page an invitation's link opens.

The two cores mirror each other module by module. A behaviour change in one usually belongs in the other too. Keep the shared file formats identical on both: book chunks, library and settings JSON, and backups.

## Commands

```bash
cd android && ./gradlew :core:test :app:compileDebugKotlin :app:lintDebug   # Android checks
cd android && ./gradlew :app:assembleRelease                                # release APK (minified)
cd ios/PhyllaCore && swift test                                              # iOS core tests
ios/fetch-onnxruntime.sh                                                     # once, before building the iOS app
xcodebuild -project ios/Phylla.xcodeproj -scheme Phylla -destination 'generic/platform=iOS Simulator' build
cd shared/reader-page && npm install && npm run typecheck && npm run build  # after changing the page
```

Run the relevant checks before declaring a task done. After changing `shared/reader-page/src`, rebuild `page.html`; CI checks it is up to date.

## Rules

- Native only: Swift/SwiftUI and Kotlin/Compose, with platform frameworks. Ask before adding any dependency (SPM package, Gradle library, npm package).
- The page protocol is `shared/reader-page/src/protocol.ts`. Native code sends `window.__phylla(msg)`. The page posts back through `webkit.messageHandlers.phylla` on iOS and the `PhyllaHost` interface on Android. Offsets are drawn UTF-16 offsets.
- Friends' data is only reached through the `public` functions in `server/supabase/migrations`, which decide what each person may see; the tables are never exposed. Change them with a new migration file. Reading must keep working offline and without an account.
- The reader draws its own text selection. Never let the WebView's native selection or edit menu show on the page.
- Android: app id `com.aydinnasibli.phylla`, signed with `signing/release.keystore`. Never change either, or installed apps stop updating.

## Git workflow (owner's rule)

- Work directly on `main`. **Never create branches.**
- **Don't commit or push.** Leave changes uncommitted; the owner commits and pushes when they choose. Pushing to `main` builds and publishes a new Android APK that installed apps are offered as an update.
