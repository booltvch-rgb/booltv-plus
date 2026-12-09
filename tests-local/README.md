Offline checks for the two pure Kotlin helpers, no Android SDK required:

```
kotlinc app/src/main/java/com/bool/iptv/NewsText.kt app/src/main/java/com/bool/iptv/PlaybackPriority.kt tests-local/NewsPriorityChecks.kt -include-runtime -d /tmp/plus-check.jar
java -jar /tmp/plus-check.jar
```

Result in current environment: PASS: 6 news-text and playback-order assertions. The prior offline stub harness also passed 8 catalog/playlist assertions. These are not Android integration or playback tests.

Progressive Telegram HTTP transport (pure JVM, simulated media):

```
kotlinc app/src/main/java/com/bool/iptv/TelegramStreamServer.kt tests-local/TelegramStreamChecks.kt -include-runtime -d /tmp/tgstream-check.jar
java -jar /tmp/tgstream-check.jar
```

This verifies that the first byte can be consumed while the rest of the file is withheld, range/suffix seeking, HEAD without download, invalid ranges, secret URL and closed endpoint. It does not test TDLib native login, actual download/cache deletion, or Android playback.

### Virtual kids timeline

`kotlinc app/src/main/java/com/bool/iptv/KidsTimeline.kt tests-local/KidsTimelineChecks.kt -include-runtime -d /tmp/kids-check.jar && java -jar /tmp/kids-check.jar` — eight assertions passed. Python fixtures: `cd kids-catalog && python -m unittest -v test_catalog.py` — eight tests passed. These do not replace Android device playback, real API quota, or server deployment verification.

1.4.0: Python synthetic fixture suite expanded to 12 tests (all passed). Android compile and live API acceptance remain untested.

1.5.0: 17 Python tests passed (12 existing + 5 live source tests). The tests use synthetic data and cover live-state validation, owner/region/embedding checks, shared owner queries, budget reservation and HLS-first ordering. They do not validate actual links or the Android player. Gradle wrapper fetch failed; Android SDK not installed.
