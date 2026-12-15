# Signing: keys, secrets and Play App Signing

You (Ahmed) do all of this yourself. No agent creates a key, a keystore, an account or a secret. Decision: `docs/decisions/0037-release-channels-and-signing.md`.

Rules:

- Never commit a keystore or a password. Keep the files outside the repo.
- Lose the release keystore and you can never update the APK channel again. Keep two backups.
- Do not paste a password into a chat, an issue or a commit message.

## 1. How the keys fit together

| Key | Used for | Who holds it |
| --- | --- | --- |
| **Release keystore** | Signs the GitHub APKs. Also signs the AAB that CI builds. | You, and the four GitHub secrets |
| **Play upload key** | Proves to Play that an upload comes from you. For v1 it is the same keystore. | You |
| **Play app signing key** | Signs what Play delivers to users. | Google (Play App Signing) |
| **F-Droid key** | Signs the F-Droid build. | F-Droid |

Consequence: three update lines (GitHub, Play, F-Droid) have three different signatures. A user cannot update across them. They must uninstall first. Say so in the README.

For v1 one keystore does both jobs (release and upload). Section 6 shows how to keep them apart if you prefer.

## 2. Create the release keystore

Run on your own machine. Use JDK 17's `keytool`.

```bash
export KEYSTORE_DIR="$HOME/ghadd-keys"
mkdir -p "$KEYSTORE_DIR"
chmod 700 "$KEYSTORE_DIR"
```

```bash
keytool -genkeypair \
  -v \
  -keystore "$KEYSTORE_DIR/ghadd-release.jks" \
  -alias ghadd \
  -keyalg RSA \
  -keysize 4096 \
  -validity 10000 \
  -dname "CN=Ghadd, O=Ghadd, C=EG"
```

`keytool` asks for a store password and a key password. Use a long random password from your password manager. The alias in this example is `ghadd`.

Check the result:

```bash
keytool -list -v -keystore "$KEYSTORE_DIR/ghadd-release.jks" -alias ghadd
```

Write down the SHA-256 fingerprint. You need it to verify releases.

A validity of 10,000 days (about 27 years) is above Play's rule that a key must be valid beyond 22 October 2033.

## 3. Store it safely

1. Put `ghadd-release.jks` in your password manager as a file attachment, or in an encrypted disk image.
2. Keep a second copy on offline storage (an encrypted USB stick).
3. Store the passwords and the alias in the password manager, in the same entry.
4. Do not keep the keystore in the repo, in `~/Downloads`, or in an unencrypted cloud sync folder.

## 4. Add the four GitHub secrets

The release workflow reads these repository secrets (Settings, Secrets and variables, Actions):

| Secret | Value |
| --- | --- |
| `GHADD_KEYSTORE_BASE64` | The keystore file, base64 on one line |
| `GHADD_KEYSTORE_PASSWORD` | The store password |
| `GHADD_KEY_ALIAS` | `ghadd` (the alias you chose) |
| `GHADD_KEY_PASSWORD` | The key password |

With the GitHub CLI, set the secrets without showing them on screen. The last three commands ask for the value on the terminal:

```bash
base64 -i "$KEYSTORE_DIR/ghadd-release.jks" | tr -d '\n' | gh secret set GHADD_KEYSTORE_BASE64 --repo ahmedshakshak/ghadd
gh secret set GHADD_KEYSTORE_PASSWORD --repo ahmedshakshak/ghadd
gh secret set GHADD_KEY_ALIAS --repo ahmedshakshak/ghadd
gh secret set GHADD_KEY_PASSWORD --repo ahmedshakshak/ghadd
```

If a secret is missing, the workflow still builds, warns, and does not publish a GitHub release. Nothing is signed with a default key.

Optional: put the secrets in an Actions environment named `release` with a required reviewer, so a tag push waits for your click. That needs `environment: release` in the workflow. Not needed for v1.

## 5. Enroll in Play App Signing

Play App Signing is required for new apps that use the AAB format.

1. Create the app in Play Console (see the release checklist).
2. Open the App signing page (Release, Setup; the menu name can change).
3. Choose the Play-generated app signing key (the default). Google holds the app signing key. You hold the upload key.
4. Register the upload key. Export the certificate from your keystore:

```bash
keytool -export -rfc \
  -keystore "$KEYSTORE_DIR/ghadd-release.jks" \
  -alias ghadd \
  -file "$KEYSTORE_DIR/ghadd-upload-cert.pem"
```

   Play may instead take the upload key from the first AAB you upload. Follow what the console shows.
5. Upload the first AAB (`ghadd-vX.Y.Z-play.aab` from the workflow artifacts).
6. Write down the app signing key SHA-256 fingerprint that Play shows. Anyone who wants to check the Play build needs it.

If you lose the upload key, Play lets you request an upload-key reset. Google holds the app signing key, so that one cannot be lost.

## 6. Keeping the upload key separate (optional, not the v1 default)

Google recommends different keys for upload and for sideloaded releases. To do so:

1. Create a second keystore with the `keytool` command in section 2 (`ghadd-upload.jks`, alias `ghadd-upload`).
2. Register it in Play as the upload key.
3. Keep the four GitHub secrets for the APK release keystore.
4. Build the AAB on your machine. The Gradle config reads the same environment variables. Type the passwords in your shell session, not into a file:

```bash
export GHADD_KEYSTORE_FILE="$KEYSTORE_DIR/ghadd-upload.jks"
export GHADD_KEYSTORE_PASSWORD
export GHADD_KEY_ALIAS="ghadd-upload"
export GHADD_KEY_PASSWORD
cd android
./gradlew bundlePlayRelease
```

   Set the two password variables first with `read -rs GHADD_KEYSTORE_PASSWORD` and `read -rs GHADD_KEY_PASSWORD`.
5. Upload `android/app/build/outputs/bundle/playRelease/app-play-release.aab` to Play. Ignore the AAB from CI.

## 7. Check a signed release

Verify one APK with the Android SDK tool:

```bash
$ANDROID_HOME/build-tools/37.0.0/apksigner verify --print-certs ghadd-v1.0.0-universal-release.apk
```

The certificate SHA-256 must equal the fingerprint you wrote down in section 2. Check the files against the sums:

```bash
shasum -a 256 -c SHA256SUMS.txt --ignore-missing
```
