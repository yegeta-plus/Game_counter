# Installation & GitHub Actions APK Build Guide

You do not need Android Studio installed locally. The repository includes a complete GitHub Actions workflow at `.github/workflows/android-build.yml`.

## 1. Build the Debug APK on GitHub
1. Push this repository to GitHub (`main` or `master` branch).
2. Open your repository on GitHub (even from your Android phone browser) -> **Actions** tab.
3. Select **Build PlusZone Game Counter Android APK** (or click **Run workflow** manually).
4. Wait for the `Test & Build Native Android APK` job to finish.
5. Scroll down to **Artifacts** and download `pluszone-game-counter-debug-apk`.
6. Unzip and tap `app-debug.apk` on your Android phone (enable **Install unknown apps** when prompted).

## 2. Build a Signed Release APK (Optional)
Add these four GitHub Repository Secrets under **Settings -> Secrets and variables -> Actions**:
- `SIGNING_KEYSTORE_BASE64`: Base64-encoded `.jks` keystore file
- `KEYSTORE_PASSWORD`: Keystore password
- `KEY_ALIAS`: Key alias
- `KEY_PASSWORD`: Key password

When those secrets are present, the workflow automatically compiles and uploads `pluszone-game-counter-release-apk`.
