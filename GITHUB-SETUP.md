# BOOLTV PLUS 1.5.0 - standalone GitHub setup

This repository includes the Android app, Telegram integration, IPTV/VOD/radio and kids catalog generation, source registry, tests, and both GitHub Actions workflows. It is independent of Bool IPTV and the old ofek-catalog repository.

## First push

Create an empty repository under `booltvch-rgb` named `booltv-plus`, with default branch `main`. Public visibility makes the data-only release accessible to the app without GitHub credentials; it also makes all source code public. If the app source must remain private, deploy the data catalog separately in a public repository and set `BOOL_KIDS_CATALOG_REPOSITORY` to that repository in the build configuration instead. No credentials belong in the source tree. Do not publish private signing keys or Telegram sessions.

With Git installed, open a terminal in this extracted directory. Authenticate GitHub using GitHub CLI or another supported Git credential helper; do not place a personal access token in the remote URL.

```sh
git init -b main
git add .
git commit -m "Initial BOOLTV PLUS 1.5.0"
git remote add origin https://github.com/booltvch-rgb/booltv-plus.git
git push -u origin main
```

Alternatively, if GitHub CLI is installed and authenticated, after the initial commit create the repository and push in one command (only if you intend to make the code public):

```sh
gh repo create booltvch-rgb/booltv-plus --public --source=. --remote=origin --push
```

Use only one of the above methods. If a repository exists already, check its contents first; do not force-push or overwrite someone else's repository.

## Configure and run

1. In repository Settings > Secrets and variables > Actions, create a repository secret `YT_API_KEY` containing your own YouTube Data API v3 key. The old repository's secrets do not transfer. Restrict the key to YouTube Data API v3, and account for shared quotas if using the same Google Cloud project.
2. In Actions, enable workflows if required. Run **BOOLTV PLUS kids catalog** manually once. A successful job publishes the static data release `kids-catalog-current`. Daily updates are scheduled at 03:00 UTC. The catalog workflow does not release an APK, and the data release does not modify the app.
3. Inspect the catalog report and confirm that `kids-catalog.json` is downloadable without GitHub authentication. The app's default endpoint is `https://github.com/booltvch-rgb/booltv-plus/releases/download/kids-catalog-current/kids-catalog.json`. The first scan may take multiple daily runs because of quotas; source candidates are not a guaranteed channel count.
4. **Build BoolTV Plus** runs when `main` is pushed and can also be started manually. After a successful build and selected unit tests, download the `booltv-plus-1.5.0-debug` artifact, unzip it and install its APK. If CI fails, inspect the actual log; this package is not a previously compiled APK. Debug signing is not stable across clean CI runners. For ongoing upgrades, use a persistent, separately protected release signing key. See RELEASE-SIGNING.md.
5. Telegram API ID/hash are entered locally in the app settings; no account data or Telegram API hash is baked into this default CI build. Optional Firebase client settings may be configured as repository variables `BOOL_FIREBASE_PROJECT` and `BOOL_FIREBASE_WEB_API_KEY`; see firebase/README.md. Never upload service-account credentials.

## Verify before public distribution

Review source permissions, third-party licenses, YouTube terms and privacy requirements for child-directed content, and test APK installation, Android TV remote navigation, live playback, fallback, and Telegram cache cleanup. Public channel directory links are not proof of permission to redistribute or embed. Existing playback and API limitations are documented in README.md and kids-catalog/README.md.

This unified package has been prepared locally; it has not been pushed to GitHub, run against YouTube, compiled into an APK, or tested on an Android device.
