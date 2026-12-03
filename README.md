# ZipBuilder (`com.herabarman.zipbuilder`)

Android app for packaging, aligning, and cryptographically signing `.apk` files from `.zip` archives on-device, with an integrated Workspace File Manager and RSA-2048 Keystore manager.

---

## GitHub Pull & Push Setup

Run these commands inside the project root folder:

```bash
# 1. Initialize git (if not already initialized)
git init
git branch -M main

# 2. Stage and commit all files
git add .
git commit -m "Initial commit: ZipBuilder Android app with GitHub Actions APK workflow"

# 3. Connect your GitHub repository and push
git remote add origin https://github.com/<YOUR_USERNAME>/<YOUR_REPO>.git
git push -u origin main
```

To pull future updates or push new changes:

```bash
git pull origin main
git add .
git commit -m "Update ZipBuilder"
git push origin main
```

---

## Automated APK Build (GitHub Actions)

Every push or pull request to `main` / `master` (or manual trigger via **Actions → Build ZipBuilder APK → Run workflow**) automatically:

1. Runs unit tests (`./gradlew testDebugUnitTest`)
2. Builds `ZipBuilder-debug.apk` (`assembleDebug`)
3. Builds `ZipBuilder-release.apk` (`assembleRelease`)
4. Uploads both APKs under the **Artifacts** section (`ZipBuilder-APK`)

### Tag Release (Optional)

Push a version tag to automatically publish a GitHub Release with attached APKs:

```bash
git tag v1.0.0
git push origin v1.0.0
```

### Custom Release Signing Key (Optional)

If you want `ZipBuilder-release.apk` signed with your own upload keystore instead of the automatic CI keystore, add these GitHub Repository Secrets (**Settings → Secrets and variables → Actions**):

- `UPLOAD_KEYSTORE_BASE64`: Base64-encoded `.jks` keystore (`base64 -w 0 my-upload-key.jks`)
- `STORE_PASSWORD`: Keystore password
- `KEY_PASSWORD`: Key password (for alias `upload`)
