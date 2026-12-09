# Bool IPTV account sync

Enable Email/Password in Firebase Authentication and create the default Firestore database. Publish `firestore.rules` for a dedicated project. If the project hosts other apps, add just the `/boolSettings/{uid}` match to its existing rules. Set the build environment values `BOOL_FIREBASE_PROJECT` and `BOOL_FIREBASE_WEB_API_KEY` to the Firebase project ID and its Web API key. These identify a client project. No service-account key belongs in the Android build.

Each account has one versioned, encrypted settings snapshot. A first login on a new device restores the account snapshot. Local changes upload after a short delay. The app checks the cloud again when returning to the foreground. A conditional Firestore write protects concurrent changes. If Firestore has a newer snapshot and the device also has unsynced changes, the device keeps the local changes and offers an explicit restore. The login password derives the encryption key. A manually reset Firebase password cannot decrypt a snapshot encrypted with the old password.

Before enabling distribution, register a test account, make a change on one device, and sign in on another. Verify that credentials are encrypted in Firestore and that a different UID cannot read the document.


# BoolTV Plus

Account sync is optional and requires the Firebase project and client API key to be configured at build time. The default build has no Firebase project credentials. The former APK updater is not exposed or scheduled. Public catalogs are fetched as data on startup.
