# Hikmah Store (Android)

Official Android App Store for **Hikma Foundation** and the **Hikmah OS** ecosystem — built natively in Kotlin by **Cobra Golem Tech**.

- **App Name (Launcher):** `Hikmah Store`
- **About Name:** `Hikmah Store (Android)`
- **Package ID:** `com.cobragolem.hikmahstore.android`
- **100% Free • Zero Ads • Zero Trackers • Open Source**

---

## Download Hikmah Store

Install **Hikmah Store** once on your Android phone — all other Hikma Foundation & Hikmah OS apps (**Paint**, and upcoming **Hikmah Waqt**, **Hikmah Connect**, **Hikmah Scan**, **Hikma Hub**) are downloaded, installed, and updated directly from **inside Hikmah Store**.

- **Direct APK Download (Latest Release):**
  [Download `hikmahstore-android.apk`](https://github.com/cobragolem-tech/hikmahstore-android/releases/latest/download/hikmahstore-android.apk)

---

## How to Manage Store Content (Zero App Rebuild Needed)

### 1. Update Fresh Drop Banner or Apps (`catalog.json`)
Edit `catalog.json` directly on GitHub:
- Change `"freshDrop"` (`appId`, `badge`, `title`, `subtitle`, `gradientStart`, `gradientEnd`) to highlight any new release on the Home screen automatically.
- Bump an app's `"versionCode"` & `"versionName"` after uploading a new APK to Releases — Hikmah Store automatically moves updated apps to the **top** of Home & Updates.

### 2. Add App Screenshots (Any Filename!)
Drop any `.png`, `.jpg`, `.jpeg`, or `.webp` image into the app's folder:
- `screenshots/hikmah-paint/`
- `screenshots/hikmah-waqt/`
- `screenshots/hikmah-connect/`
- `screenshots/hikmah-scan/`
- `screenshots/hikma-hub/`

GitHub Actions automatically updates `screenshots/index.json` in ~5 seconds. If a folder has no images, Hikmah Store automatically hides the Preview section cleanly.

---

**Built by Mohammed Salim Ahmed — Cobra Golem Tech & Hikma Foundation**

