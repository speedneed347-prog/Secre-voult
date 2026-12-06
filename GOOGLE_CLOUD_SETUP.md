# Google Cloud & OAuth Configuration Guide — PhotoVault

PhotoVault uses Google's native OAuth architecture (`Identity.getAuthorizationClient`) directly from Android with **no custom backend** and **no hardcoded credentials**. Because Android OAuth Client IDs are cryptographically bound to your application ID and signing certificate SHA-1, you must register your own Google Cloud project before connecting live Google Drive and Google Photos accounts.

---

## 1. Create a Google Cloud Project

1. Go to [Google Cloud Console](https://console.cloud.google.com/).
2. Create a new project (e.g., `PhotoVault-MultiDrive`) and select it.

## 2. Enable Required Google APIs

Navigate to **APIs & Services -> Library** and enable:

1. **Google Drive API** (`drive.googleapis.com`)
2. **Photos Library API** (`photoslibrary.googleapis.com`)
3. **Google Photos Picker API** (`photospicker.googleapis.com`)

## 3. Configure the OAuth Consent Screen

Navigate to **Google Auth Platform / OAuth consent screen**:

1. Choose **External** (or **Internal** if restricted to a Google Workspace organization).
2. Enter:
   - **App name**: `PhotoVault`
   - **User support email** and **Developer contact email**
3. Under **Data Access / Scopes**, add **only the minimum required scopes**:
   - `https://www.googleapis.com/auth/drive.file` *(App-created Drive files & folders only)*
   - `https://www.googleapis.com/auth/photoslibrary.appendonly` *(App-created Photos uploads only)*
   - `https://www.googleapis.com/auth/photospicker.mediaitems.readonly` *(Optional: official Photos Picker session items)*
   - `https://www.googleapis.com/auth/userinfo.email`
   - `https://www.googleapis.com/auth/userinfo.profile`
   > **Important:** Do **NOT** add removed or obsolete broad Google Photos scopes (`photoslibrary.readonly` or full `photoslibrary`).
4. While the consent screen is in **Testing** publishing status, add every Google account email you want to test with under **Audience -> Test users** (supports up to 100 test users before verification).

## 4. Obtain Your Signing Certificate SHA-1 Fingerprint

### Debug Keystore
```bash
keytool -list -v -keystore debug.keystore -alias androiddebugkey -storepass android -keypass android
```

### Release Keystore
```bash
keytool -list -v -keystore my-upload-key.jks -alias upload
```

Copy the `SHA1:` value (format: `AA:BB:CC:...`).

## 5. Create Android OAuth 2.0 Client ID(s)

Navigate to **APIs & Services -> Credentials -> + Create Credentials -> OAuth client ID**:

1. **Application type**: `Android`
2. **Name**: `PhotoVault Android Debug` (and create a second one for `PhotoVault Android Release`)
3. **Package name**: `com.photovault.multidrive` *(must match `applicationId` in `app/build.gradle.kts` exactly)*
4. **SHA-1 certificate fingerprint**: Paste your SHA-1 from Step 4.
5. Click **Create**.

> Note: For Google Play App Signing, also register the **App signing key certificate SHA-1** from Play Console -> Release -> Setup -> App signing as an additional Android OAuth Client ID for `com.photovault.multidrive`.

### Optional Web Client ID (`.env` / AI Studio Secrets)
If you additionally enable Credential Manager ID-token discovery, create a **Web application** OAuth Client ID and set `GOOGLE_OAUTH_WEB_CLIENT_ID` in the **Secrets panel in AI Studio** (or in your local gitignored `.env` file). Never commit `.env` or real secrets to source control.

## 6. Google Verification Requirements (Before Public Release)

External OAuth verification is **not** completed automatically. Before publishing PhotoVault publicly outside Testing mode:

1. Verify your domain ownership and publish a Privacy Policy explaining:
   - Zero custom backend servers
   - Minimum `drive.file` and `photoslibrary.appendonly` scopes
   - No automatic deletion of local originals
2. Submit the OAuth consent screen for Google verification (note that `drive.file` is non-sensitive/recommended, while `photoslibrary.appendonly` requires Google's restricted/sensitive scope review and demo video showing exact usage).

## 7. Release Signing & GitHub Actions Secrets

To build signed release APKs in GitHub Actions (`.github/workflows/android-apk.yml`), configure these repository secrets:

- `KEYSTORE_BASE64`: Base64-encoded `.jks` release keystore
- `STORE_PASSWORD`: Keystore password
- `KEY_PASSWORD`: Key password for alias `upload`
