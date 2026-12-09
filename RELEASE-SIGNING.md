# BOOLTV PLUS distribution and update signing

Application ID: com.bool.tvplus. This never replaces the original Bool IPTV.

The updater accepts only newer BOOLTV PLUS APKs from booltvch-rgb/booltv-plus,
including test prereleases. It verifies package identity, version, downloaded size,
the published SHA-256 when provided, and the installed signing certificate. It asks
Android for permission to install and the user's confirmation. It never bypasses
Android's certificate checks.

**Persistent signing is required for reliable in-place upgrades.** GitHub-hosted
runners can create different default debug certificates on each build. The existing
1.5.0 and 1.5.1 debug APKs are not guaranteed to share a signing key with later
versions. If the certificate is different, back up settings before a one-time
reinstallation. Do not uninstall unless a verified backup exists.

Provision a private keystore kept outside the public repository. Configure these
GitHub Actions repository secrets (never put the key/password in a commit or log):
- BOOL_PLUS_SIGNING_KEYSTORE_BASE64
- BOOL_PLUS_SIGNING_STORE_PASSWORD
- BOOL_PLUS_SIGNING_ALIAS
- BOOL_PLUS_SIGNING_KEY_PASSWORD

The workflow uses that same key for all subsequent builds. Without these secrets,
the workflow explicitly publishes a debug test APK, not a stable signed update.
Keep a secure offline backup of the keystore and passwords. Store no private
signing key in GitHub artifacts or caches.
