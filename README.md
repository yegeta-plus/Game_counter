# PlusZone Game Counter

This repository contains **two** Android-ready implementations of **PlusZone Game Counter** (offline-first gaming lounge POS, match counter, prepaid timer, alarms, checkout, reports, history audit log, and SHA-256 JSON backup/restore):

1. **Native Android App (`/android/`)** — Kotlin, Jetpack Compose, Material 3, Room v4, foreground alarm service, and system-level floating bubble overlay.
2. **React + Vite Web App (`/src/`)** — Offline-first browser app persisted in `localStorage`, which can also be packaged into a native Android APK with **Capacitor** and **Android Studio** (into a separate `/android-capacitor/` folder so `/android/` stays untouched).

---

## Option A: Build the React Web App as an Android APK with Capacitor

### Prerequisites
- **Node.js 20+** and `npm`
- **JDK 17** (`JAVA_HOME` configured)
- **Android Studio** (with Android SDK & Build-Tools installed, `ANDROID_HOME` configured)
- *(Optional)* An Android device with USB debugging enabled, or an Android Emulator created in Android Studio's **Device Manager**

### Quick Start (Automated Script)

Run the included script from the project root:

```bash
chmod +x scripts/build-capacitor-apk.sh
./scripts/build-capacitor-apk.sh
```

To open the generated project directly in Android Studio instead of building from the terminal:

```bash
./scripts/build-capacitor-apk.sh --open
```

---

### Manual Step-by-Step Instructions

#### 1. Install dependencies & build the React app
```bash
npm install
npm run build
```
This outputs the production bundle to `dist/`.

#### 2. Install Capacitor
```bash
npm install @capacitor/core @capacitor/android
npm install -D @capacitor/cli
```

The repo already includes `capacitor.config.json`:
```json
{
  "appId": "com.pluszone.gamecounter.web",
  "appName": "PlusZone Game Counter",
  "webDir": "dist",
  "android": {
    "path": "android-capacitor"
  }
}
```
> Using `"path": "android-capacitor"` ensures Capacitor does **not** overwrite the existing native Kotlin/Compose project in `/android/`.

#### 3. Add the Android platform (first time only)
```bash
npx cap add android
```

#### 4. Sync web changes into Android
Run this after every future `npm run build`:
```bash
npm run build
npx cap sync android
```

#### 5. Open, preview in an emulator, or build the APK in Android Studio
```bash
npx cap open android
```
Inside Android Studio:
1. Wait for **Gradle Sync** to finish.
2. To test in the **Android Emulator** (or on a USB-connected phone), pick a device in the top toolbar and click **Run ▶**.
3. To build an installable **Debug APK**, go to **Build → Build Bundle(s) / APK(s) → Build APK(s)**.
   - Output: `android-capacitor/app/build/outputs/apk/debug/app-debug.apk`
4. To build a **Signed Release APK / AAB** for distribution or Play Store, go to **Build → Generate Signed Bundle / APK...** and follow the keystore wizard.

#### Alternative: Build Debug APK from the command line
```bash
cd android-capacitor
./gradlew assembleDebug
```
Output: `android-capacitor/app/build/outputs/apk/debug/app-debug.apk`

For a Release APK (unsigned until configured in `app/build.gradle`):
```bash
cd android-capacitor
./gradlew assembleRelease
```

---

## Option B: Build the Existing Native Kotlin/Compose Android App (`/android/`)

If you want the full native features — **exact background alarms when the app is killed**, **lock-screen full-screen alarm**, **boot recovery**, **SQLite Room v4 database**, and **system-wide floating bubble over other apps** — build `/android/` directly:

### Using Android Studio
1. Open the `/android` folder in Android Studio (**File → Open → `<repo>/android`**).
2. Wait for Gradle Sync (JDK 17, Gradle 8.9, compileSdk 35).
3. Select an emulator or physical phone and click **Run ▶**, or use **Build → Build APK(s)**.

### Using GitHub Actions (no local Android Studio required)
1. Push the repository to GitHub (`main` or `master` branch).
2. Open the **Actions** tab → **Build PlusZone Game Counter Android APK** → **Run workflow**.
3. Download the `pluszone-game-counter-debug-apk` artifact and install `app-debug.apk`.
4. See `android/docs/INSTALLATION_AND_GITHUB_BUILD.md` for optional signed release secrets.

---

## Notes & Troubleshooting

- **Web vs Native behavior**: In the Capacitor web wrapper, data stays in WebView `localStorage` and alarms/floating panel work while the app is open in the foreground. For background/locked-screen alarms and overlays over other apps, use **Option B (`/android/`)**.
- **Gradle / SDK errors**: Run `npx cap doctor` and verify `JAVA_HOME` points to JDK 17 and `ANDROID_HOME` points to your Android SDK directory.
- **After changing React code**: Always run `npm run build && npx cap sync android` before rebuilding or re-running in Android Studio.
- **Local web dev server**:
  ```bash
  npm run dev      # http://localhost:3000
  npm run lint     # TypeScript check (tsc --noEmit)
  ```
