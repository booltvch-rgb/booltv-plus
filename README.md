# BoolTV Plus 1.5.0

Derived from the saved Bool IPTV 1.4.10 Android source archive. Separate application ID `com.bool.tvplus`, same Kotlin/Compose interface, Media3 and VLC players, original remote navigation, search, preferences, EPG, translation, subtitles and user playlists. Account and Xtream setup are optional. Startup APK update checks and the install-package permission have been removed. Settings includes Refresh sources.

## Catalogs

| Category | Source |
|---|---|
| Israeli television and radio | Israel TV Plus published M3U (`dor2500.github.io/israel-tv-plus`), mirror `eladme2/israel-tv-plus`, [Fishenzon](https://github.com/Fishenzon/repo) direct channels, [iptv-org](https://github.com/iptv-org/iptv) Israel, Radio Browser |
| Israeli VOD | [Israel TV Stremio](https://github.com/israeltv2/israel-tv) (manifest `https://israel-tv.israeltv2.workers.dev/manifest.json`), Fishenzon `series.json.zip` program metadata and broadcaster-page links |
| International TV | [iptv-org](https://github.com/iptv-org/iptv), [World IPTV Checker](https://github.com/Romaxa55/world_ip_tv) |
| Visual and music | Plex playlist from Israel TV Plus, selected public international streams matched by title/genre (silent comedy, animals, music, scenery, etc.) |
| International radio | Radio Browser directory |
| International movies and series | [Stremio Cinemeta](https://v3-cinemeta.strem.io/manifest.json): recent years, popular and top-rated catalog plus remote search. Direct playback when an exact IMDb match is available in Internet Archive. Otherwise [WatchHub](https://watchhub.strem.io/manifest.json) provides only explicitly free external links; no subscription, purchase, rental or unknown-price options. |
| Classic cinema and nostalgia | Internet Archive Stremio catalog (`https://archive-addon.onrender.com/manifest.json`, [source](https://github.com/powerboxizm/Archive_addon)) |
| Private Telegram video library | Direct on-device TDLib integration (selected, authorized chats); the legacy local HTTPS bridge remains optional. |
| Hebrew news flashes | [ynet breaking news RSS](https://www.ynet.co.il/Integration/StoryRss1854.xml), with [Walla breaking news RSS](https://www.walla.co.il/rss/feed/news/breaking-news) as backup. Other languages retain Google News. |

Sources refresh independently/concurrently on app initialization and manually from settings. Parsed catalogs are cached on disk as fallback where applicable. The app uses stable IDs, known Israeli channel aliases, unique matching names/EPG IDs, and per-stream headers. Grouped channels now play automatically instead of showing a source picker. Direct sources are ranked by their most recent locally observed playback result and known quality markers. Alternatives are retained; the next source is tried on player error or 15 seconds of buffering. The last result is stored locally by URL hash; changed/signed URLs are considered new. Direct VOD stream addresses are retrieved on demand; matching available episode metadata is merged and stream alternatives are tried. For VOD, failover attempts resume at the previous position when supported by the stream. Modern Cinemeta metadata does not guarantee a playable source. A single explicitly free external viewing link can be offered if no direct source exists, but the app cannot monitor or switch playback inside other providers' web pages. No provider login is required for public sources. Do not assume that every public URL is authorized for redistribution; use sources where you have permission. No DRM, region restriction or subscription bypass is implemented.

## Hebrew news ticker

The Hebrew ticker now fetches directly from the publishers' breaking-news feeds every five minutes. It includes the publisher-provided description when informative, removes duplicate headline/summary text, filters common click-through teasers, shows the publisher and timestamp, and drops entries over 24 hours old. If ynet is empty, stale or unavailable, Walla is tried. No text is invented or scraped from full articles. The source is verified against publisher RSS documentation, but live fetching from the Android runtime could not be tested here. The filtering is heuristic and may omit some useful short items.

## Native Telegram: on-device playback and cleanup

In Settings > Telegram, configure the app's Telegram API ID and API hash (from https://my.telegram.org, unless supplied at build time). Sign in by phone/code, QR or two-step verification when required. Choose the chats you are entitled to access and refresh the library. The selected chats, session key and credentials are local and encrypted; the catalog excludes protected, secret and self-destructing messages. The pinned `io.github.tdlib-android:core:0.1.4` dependency wraps TDLib 1.8.71 (https://github.com/AkashPriyadarshii/tdlib-android/releases/tag/v0.1.4).

Playback starts as bytes arrive rather than waiting for the complete video. A random-token endpoint bound only to 127.0.0.1 supports HTTP byte ranges, enabling Media3 and VLC to request parts of a video or seek. TDLib downloads on demand in windows up to 16 MiB; the first small chunk can be served as soon as it is available. Video data remains in the application's private TDLib cache. Some container formats require extra buffering or tail/index reads, and low speed or insufficient disk space can delay startup. No remote proxy is involved.

At natural playback completion, leaving the player, switching titles/channels, or putting the app into the background, the endpoint closes and TDLib receives cancel/delete requests for the current file. A pause while the player remains open retains its temporary cache for resuming. If immediate deletion fails or the process is killed, the next native-session startup purges the abandoned media directory (not the session database). Telegram chat messages and original cloud files are never deleted by the app. This is cache deletion, not guaranteed secure erasure of storage blocks.

## Limitations / testing status

- Android SDK and the Gradle distribution were unavailable in the execution environment. Gradle wrapper failed with `UnknownHostException: services.gradle.org`. No APK was built or tested on Android devices. Offline Kotlin stub harness passed 8 catalog/playlist assertions, and the actual pure Kotlin news-text and priority-order helpers passed 6 assertions. Python syntax compilation of the Telegram bridge succeeded. These checks did not test real Android, live RSS, authentication, JSON network responses or media playback. Android/Robolectric test cases are included for the RSS parser and explicitly free WatchHub filtering; they have not run here.
- Fishenzon VOD data is a directory of program pages, not direct episode streams. Its matching catalog metadata and links are merged, but an unavailable native Stremio episode cannot automatically fall back to playback of the same episode from Fishenzon. A broadcaster website can be opened instead. Some Stremio Keshet content requires a separate home helper, which is not integrated. Native playback depends on availability of direct HTTP(S) streams. Internet Archive addon availability and complete catalog enumeration not tested. Catalog pagination is bounded to 40 pages per catalog.
- Native Telegram login and incremental byte-range streaming are implemented in source. The loopback HTTP transport passed standalone JVM tests; TDLib authentication, real video downloads, playback, and actual cache deletion have not been verified on Android. Login needs your own Telegram API ID and API hash (or credentials provided at build time). The optional legacy bridge remains available, but does not use the new native cache cleanup.
- No current source can guarantee that Mr. Bean, Just for Laughs Gags, Plex/Pluto streams or other exact channels will be available in all countries. The visual selection is dynamic and title-based. No separate Pluto adapter. The suggested Mahad project uses a third-party iframe and is not included. Many contemporary films and series have no verified free direct playback source. A metadata entry is not a promise of availability.
- Source endpoints are configured in code; changing catalog contents requires no APK update, but moving endpoints or changing API formats may require a new build. The global radio startup list is capped at 500 stations, with existing country/genre browsing retained. EPG matching depends on available XMLTV feeds; provider-only catch-up and account sync still depend on configured providers. Firebase credentials are not included; configure optional account sync at build time.
- The old updater helper classes remain for legacy source compatibility/tests, but no UI, periodic check or startup invocation is wired to them. The Android install permission/provider have been removed.

## Build

The self-contained GitHub repository package includes both `.github/workflows/build-plus.yml` and `.github/workflows/kids-catalog.yml`. See [GITHUB-SETUP.md](GITHUB-SETUP.md) for deployment.

Open this directory in Android Studio, with JDK 17 and SDK 36, or run `./gradlew :app:assembleDebug`. Alternatively put the extracted source in a new GitHub repository and run Actions > Build BoolTV Plus; download its APK artifact after a successful run. The original repository was not modified. See `RELEASE-SIGNING.md` for signing and `firebase/README.md` for optional account configuration.

## 1.3.0 — Virtual kids channels

New `KidsCatalog`, `KidsTimeline`, `KidsPlayer` and catalog generator under `kids-catalog/`. This release adds a dedicated virtual YouTube schedule, EPG, logo tiles, TV remote navigation and recording guard while retaining the 1.2.0 functionality. See [kids-catalog/README.md](kids-catalog/README.md) for the deployment bundle, source approvals, synchronization caveats, and actual test status. The live catalog must be deployed before the channels populate. No APK has been compiled in this environment.

## 1.4.0 — Expanded kids catalogue

Separate categories for Hebrew and non-verbal kids channels, with TuTiTu first in the Hebrew group. Registry contains 92 candidates (23 previous, 35 additional silent, 34 Hebrew). New records have a minimum of 20 eligible videos and two hours of deduplicated material before publication. Shared-source scans and checkpointing reduce repeated quota use. Existing playback and EPG behavior is preserved. See `kids-catalog/README.md`. This source release is not a compiled APK and the catalogue has not been deployed.

## 1.5.0 — Live-first kids channels

The previous 1.4.0 catalog, Hebrew and silent channels, and all other app modules are retained. The 11 live-first logical entries are DuckTV, Grizzy & the Lemmings, Mr Bean Animated, Pingu, Shaun the Sheep, Shaun the Sheep & Friends, Tom and Jerry, Booba, Oddbods, WB Kids Classic Cartoons and Moonbug No Dialogue. Shaun & Friends and WB Kids are separated into a mixed-programming category, not mislabeled as silent. One tile per logical channel; the official source is tried before the existing virtual schedule.

* Source order: reviewed direct provider-CDN HLS candidate, currently verified public embeddable YouTube Live, then the synchronized virtual schedule. Native HLS playback errors, ended streams and 15-second startup/buffering stalls switch automatically. YouTube live errors/ENDED trigger fallback; no ad-blocking, extraction or downloading. A user can also request backup if necessary.
* HLS sources are from public directories, are not proof of an official embedding license or availability in Israel, and are not validated by playback in this environment. No VPN, geo spoofing, paid account bypass, or ad manipulation. A US-only Xumo listing is reference-only. Rakuten Pingu and Roku Grizzy are documented provider pages; no verified Israeli HLS endpoint was found. Use official YouTube fallback. The actual live programme guide is not supplied by the providers; the virtual guide is explicitly labeled as the backup schedule. No imaginary live programme times are generated.
* Each day the server validates active YouTube live IDs, ownership, region, embedding, public status, and exact show title restrictions. Live lookups share an owner query and have a separate maximum of 1,000 units inside the existing overall 2,900-unit cap. If the live sub-budget is insufficient, owners with older checks have priority on the next run. Full catalog scanning remains resumable.
* Source registry: `kids-catalog/sources.json`, `live_channels` and `curated_channels`. Native candidates can be maintained on the server without new APK releases. All previous seed entries are retained.
* Local verification: 17 Python tests (including 5 new live-source checks), 8 existing timeline assertions. Direct HLS fetches timed out at DNS. Gradle wrapper cannot fetch the distribution, and no Android SDK is available. No APK, real streaming test or GitHub deployment has been completed.

**Repository import status:** Documentation initialized. Application source and workflows must still be imported from the prepared archive before any build can run.
