# Media Studio for Android

An Android client for **Media Studio**, the image, video and audio generation console of the Palette AI Launchpad test
node (`MooseOnTehLoose/launchpad`, `image-ui/server.py`; normally at https://media.ai.471ah.com).

It talks to the same HTTP API as the web UI and uses the same accounts, so everything the server enforces (roles, per-model
limits, queue sizes, the Settings tab) applies unchanged.

## What it does

- **Sign in** with a Media Studio account (cookie session from `POST /api/login`; the password is never stored). The
  session is kept alive while the app is open (`POST /api/session/touch`); when the server ends it, the app returns to
  the sign-in screen.
- **Create** (`POST /api/generate`): pick image, video or audio, then one of the models that are deployed and ready. The
  form is built from the model's recipe in `/api/catalogue`, with the web UI's rules:
  - image: prompt, size (capped by `image_ui_max_side`, the model's `max_side` and, when editing, `edit_max_side`),
    steps, seed, guidance, negative prompt;
  - editing models (`image_input`): choose a picture, share one to the app from the gallery, or use "Edit this picture"
    on a result. Photos are scaled to a 2048 px long side before upload, like the browser; "Match input picture" keeps
    its shape;
  - video: size and frame count from the recipe (up to `video_max_frames`), steps, seed, guidance, sound where offered;
  - audio: voices (custom), voice description (design), reference clips with transcript (clone, `/api/refs`),
    length / steps / lyrics (music).
- **Results** (`/api/jobs`): the server's job history with thumbnails. A result follows its job until it finishes (you
  can leave the app meanwhile), then shows the picture or plays the clip. **Save** copies it to
  Pictures / Movies / Music › Media Studio, **Share** hands it to another app, **Add audio…** puts a finished speech or
  music result on a video (`kind: combine`).
- **Models** (`/api/catalogue`, `/api/deployments`): every model with its live state and download progress, and which
  card holds what. Administrators can deploy on a card or in a two-GPU mode, remove, read the engine log and clear a
  download-integrity block. As on the web, the LLMs must be off the card first (`CARD-SWITCHING.md`).

- **Updates**: once a day (switch off under ⋮) the app asks GitHub's public releases API whether a newer release of
  this repository exists, pre-releases included, and offers to download its APK. Nothing about the phone, the user or
  the Media Studio server is sent. "Check for updates" under ⋮ checks at once.

Not in the app (use the web UI): user accounts, Settings, Hugging Face tokens, security alerts.

## Build

Plain Java and the Android framework, no third-party libraries (same setup as LabelMaker).

```
./gradlew assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
./gradlew assembleRelease      # signed if ~/Android/keys/mediastudio-release.properties exists
```

Android 11 (API 30) or newer. Release signing reads `storeFile`, `storePassword`, `keyAlias` and `keyPassword` from
`~/Android/keys/mediastudio-release.properties` (or `-Pmediastudio.signing=<file>`); without it the release APK is unsigned.

## Network

The default server is `https://media.ai.471ah.com`. Plain `http://` is allowed too (a LAN address or a
`kubectl port-forward`), and user-installed CA certificates are trusted, for a private ACME CA.

## Trying it without the GPU node

`tools/dev_server.py <launchpad checkout>` runs the real `image-ui/server.py` with a fake Kubernetes API and fake engines
on port 8099 (admin / admin-pass-1; `http://10.0.2.2:8099` from the emulator). It is how this app was tested: sign-in and
session expiry, image, edit, video, audio (speech and voice cloning), combine, deploy / remove / logs, and a non-admin account.

## Releases

CI (`.github/workflows/ci.yml`) builds and lints every push and uploads a debug APK; it uses no secrets.

Pushing a version tag publishes a signed APK as a GitHub release (`.github/workflows/release.yml`):

```
git tag -a v0.1.0-alpha.1 -m "notes for the release"   # must match versionName in app/build.gradle.kts
git push origin v0.1.0-alpha.1                          # a tag with "-" becomes a pre-release
```

The signing key is stored as secrets of the repository's `release` environment, which only `v*` tags may use
(`MEDIASTUDIO_KEYSTORE_BASE64`, `MEDIASTUDIO_STORE_PASSWORD`, `MEDIASTUDIO_KEY_ALIAS`, `MEDIASTUDIO_KEY_PASSWORD`).
The workflow refuses to publish an APK whose certificate is not the release key
(SHA-256 `77a043881484569b79de972f4b481db2a80e8d920d5ad61614716ca14d6218e7`).
