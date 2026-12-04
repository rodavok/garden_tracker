# Turning a web service into an Android APK (no Gradle)

A reusable recipe, worked out on Recipe Book (`android/`). The result is a ~25 KB APK that opens a live web
service full-screen in a WebView, with its own icon and no browser bars. The app contains no site content: it
loads the server, so server updates show up without reinstalling.

Use this when: the service is yours, it already works well on a phone browser, and you want an app icon,
full-screen display, and a few native features (keep-screen-on, print, camera upload). Not for Play Store
distribution (see "Limits").

## 1. Decide the shape

| Question | Recipe Book's answer |
|---|---|
| Thin WebView shell or bundle the site into the APK? | Thin shell. The server is the source of truth, and the app never goes stale. |
| Which native features does the web app actually need? | Screen-wake, print, file/camera upload, a "can't reach server" screen. Everything else stays web. |
| Where does the server live? | LAN / VPN, plain `http://`. Baked in at build time, changeable in the app. |
| Distribution? | Sideload the APK (Taildrop, USB). No Play Store. |

Keep the app to one Activity. Anything that can be done in the web page should stay in the web page.

## 2. Toolchain (one-time per machine)

No Android Studio and no Gradle. Install once, share across projects in `~/.local/opt`:

- `jdk21/`: any JDK 17+.
- `android-sdk/` with `build-tools/35.0.1` (provides `aapt2`, `d8`, `zipalign`, `apksigner`) and
  `platforms/android-35` (provides `android.jar`).

Only the Python standard library is needed for the build script.

## 3. Project layout

```
android/
  AndroidManifest.xml
  build_apk.py                  # the whole build, ~130 lines
  res/                          # icon (adaptive vector), colors, styles (+ values-night/)
  src/<package path>/
    MainActivity.java           # WebView, link policy, error screen, file chooser, JS bridge
    ServerAddress.java          # pure-Java helper: normalize a typed URL, "is this link ours?"
    CaptureProvider.java        # only if you need camera capture
  test/<package path>/ServerAddressTest.java   # plain-JVM test, run at the start of every build
  keystore/                     # gitignored, created on first build
  dist/                         # gitignored, output APKs
```

Gitignore `keystore/`, `dist/` and `build/`. Never commit the signing key.

## 4. The manifest

- `INTERNET` permission.
- `usesCleartextTraffic="true"` only if the server is plain `http://` (LAN/VPN). Drop it for https.
- One `MainActivity`, `exported="true"`, `launchMode="singleTask"`, `windowSoftInputMode="adjustResize"`.
- `configChanges` for orientation, screenSize, keyboard etc., so rotating doesn't recreate the Activity,
  which would reload the page and lose unsaved edits. Deliberately leave `uiMode` out, so a light/dark switch
  recreates the Activity and picks up the other theme.
- A non-exported `<provider>` only if the camera needs somewhere to write a photo.

## 5. MainActivity: the parts that matter

1. **WebView setup**: enable JavaScript and DOM storage; load the saved server address (SharedPreferences)
   or the build-time default.
2. **Link policy** (`shouldOverrideUrlLoading`): URLs on the server's own origin stay in the WebView;
   everything else is handed to the phone's browser via an `ACTION_VIEW` intent. Put the "is this ours?"
   logic in a plain-Java class so it can be unit tested.
3. **Error screen** (`onReceivedError` for the main frame): show a native "Can't reach your server" view
   with **Try again** and **Change server address**, instead of Chrome's blank error page. Essential for
   LAN/VPN services.
4. **Back button**: walk back through WebView history, then exit.
5. **File chooser** (`onShowFileChooser`): returning a chooser intent that includes the camera
   (`MediaStore.ACTION_IMAGE_CAPTURE` writing through the `CaptureProvider`) makes `<input type=file>` offer
   "Take photo" as well as the gallery.
6. **JS bridge**: `addJavascriptInterface(new Bridge(), "RecipeBookApp")` exposing a few methods:
   - `keepScreenOn(boolean)` sets or clears `FLAG_KEEP_SCREEN_ON`. Far more reliable than web wake-lock hacks.
   - `print(title)` uses `PrintManager` with `webView.createPrintDocumentAdapter(...)`. A WebView ignores
     `window.print()`.
7. **Theme**: `values/` and `values-night/` styles and colors, so the splash/background match the app in
   both modes (avoids a white flash in dark mode).

## 6. Make the web page cooperate (progressive enhancement)

The page must keep working in a normal browser. Feature-detect the bridge:

```js
function appBridge(method) {
  const a = window.RecipeBookApp;
  return a && typeof a[method] === "function" ? a : null;
}
// usage
const app = appBridge("keepScreenOn");
if (app) app.keepScreenOn(true); else useWebFallback();
```

In a browser nothing changes; in the app the native path is used. Keep the bridge surface tiny: it is
callable by any JavaScript the WebView loads, so only load your own origin (the link policy in 5.2 is what
enforces that).

## 7. The build script (`build_apk.py`)

Runs the Android build tools directly, in this order:

0. **Test**: compile `ServerAddress.java` + the test with `javac`, run it on the desktop JVM. Build fails if
   it fails.
1. **Generate `BuildConfig.java`** containing `DEFAULT_SERVER`. `json.dumps(str)` is a valid Java string
   literal. Server comes from `--server`, normalized (add `http://`, trailing slash).
2. **Resources + manifest**: `aapt2 compile --dir res -o res.zip`, then `aapt2 link -I android.jar
   --manifest ... --min-sdk-version 26 --target-sdk-version 34 --version-code N --version-name YYYY.MM.DD`.
   Version code = minutes since a fixed epoch, so it always increases, which is all Android needs to accept
   an update.
3. **Code**: `javac --release 11 -classpath android.jar` then `d8 --release --min-api 26 --lib android.jar`,
   then add `classes.dex` into the unsigned APK (a zip) with Python's `zipfile`.
4. **Align and sign**: `zipalign -p -f 4`, create the keystore on first run if missing (`keytool -genkeypair`,
   RSA 3072, 100-year validity, random password in `keystore/password.txt` with mode 600), `apksigner sign`,
   then `apksigner verify`. Delete the `.idsig` file and the build dir.

Run it:

```bash
python3 android/build_apk.py                       # opens the default server
python3 android/build_apk.py --server http://host:8000/
```

Output: `android/dist/<Name>-<date>.apk`.

## 8. Signing key: the one thing you can't recover

Android only installs an update over an existing app if it's signed with the same key. Lose the keystore and
users must uninstall first, which wipes the app's local settings (server address, theme). **Back up
`android/keystore/` somewhere outside the repo** right after the first build.

## 9. Install

Copy the APK to the phone (Tailscale Taildrop `tailscale file cp ... <phone>:`, USB, any file share), open
it, allow "install unknown apps" for that app once. A newer build with the same key replaces the old one and
keeps its data.

## 10. Choices worth remembering

- **Target SDK 34, not 35.** At 35, Android 15 forces edge-to-edge drawing, which needs inset handling work.
  Play Store requires a newer target, so this is a sideload-only choice.
- **Min SDK 26** gives adaptive icons without compat libraries.
- **No AndroidX.** A tiny stand-in `CaptureProvider` replaces `FileProvider`; this keeps the APK ~25 KB and
  the build dependency-free.
- **Server address is mutable at runtime** (SharedPreferences) so a hostname/IP change doesn't need a rebuild
  or a reinstall.
- **No reload button**: the app has no chrome. Swipe it away and reopen (or add pull-to-refresh if you need it).

## 11. Checklist for the next project

1. Copy `android/` and rename the package (`io.github.<you>.<app>`), app label, keystore alias, APK name.
2. Replace the icon (`res/drawable/ic_launcher_foreground.xml`) and colors (`values/` and `values-night/`).
3. Set the default server in `build_apk.py`; drop `usesCleartextTraffic` if it's https.
4. Edit `ServerAddress` tests if your address rules differ.
5. Decide which native bridge methods you really need; delete the rest (and the camera provider if unused).
6. Add the `appBridge()` feature-detect to the web page, with a browser fallback for each call.
7. Build, back up the keystore, install, and test on a real phone (rotation, back button, offline screen,
   file upload, dark mode).

## Limits and gotchas

- WebView is not Chrome: no `window.print()`, no install prompts, file inputs need a chooser handler, some
  newer web APIs may be missing. Test on a phone.
- Cleartext http is fine on a trusted LAN/VPN but not over the open internet.
- Not Play-Store-ready (target SDK, signing via Play App Signing, cleartext, icons/listing). For that, move to
  Gradle (or Bubblewrap/TWA for an https PWA).
- Recipe Book's own caveat: the camera option and light/dark following were the least-verified parts when
  first built; verify them first on a new project.
