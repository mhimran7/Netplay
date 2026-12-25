# WiStream

Final name **WiStream**, package `com.wistream.app` (decided 2026-12-23).
Earlier test builds used a temporary name/package, so this installs as a
fresh app and old test data does not carry over.

WiStream is a native Android network movie player. It connects to FTP
and HTTP/HTTPS directory-listing file servers, scans their
movie/series libraries into one unified list,
lets you search by name across all servers at once, and streams or
downloads in-app. The app has three tabs: **Home** (Continue
Watching hero, category chips All/Movies/Series/Anime/K-Drama/
Cartoon from server folder names, Recently added grid; search and
watch-later icons on top), **Collection** (downloads grouped into
Series/Movies/Anime folders) and **Settings** (hub with Servers,
Video settings, Download settings and About pages). Search is its
own page with recent searches and category/year/quality/sort chips
plus the advanced filter sheet; there is no rating data. Detail screens show the
release year (or year range for a series, read from the folder
name like "(TV Series 2018–2024)"), quality options and source
count; all season chips are visible without sideways scrolling. When a source fails or is too slow, playback and
downloads fall back to another source of the same title.

## Build (GitHub Actions, source-push model)

The full project source lives at the repository root; there is no
project ZIP anymore (an old `WiStream.zip` in the repo is ignored).
Push to `main` (or run the workflow manually): CI generates the
launcher/splash images (`tools/generate_assets.py`), decodes the
fixed public debug key (`debug.p12.base64.txt` -> `debug.p12`),
builds the minimal FFmpeg legacy engine, runs unit tests, and
uploads `app-debug-apk`, `app-release-apk`, `app-release-aab` and
always a `build-log` artifact. `google-services.json` at the repo
root (not committed from here) enables cloud login/backup.

Toolchain: Gradle 8.9, JDK 17, AGP 8.7.3, Kotlin 2.0.21, Compose,
compileSdk/targetSdk 36, minSdk 26.

## Adding servers

**Import a list (easiest):** open **Settings > Servers**, tap
**Import Server List**, and paste anything that contains server
addresses — a copied list, a message, a checker page — or pick a
`.txt` file. The app extracts the addresses (FTP, HTTP and HTTPS,
bare IPs and domains, `Name | address` lines), checks which ones
work from your connection, shows Working / Not Working counts, and
**Add Working & Scan** saves only the working ones and starts
indexing. Messy text is fine; junk words and duplicates are dropped.

**Add one manually:** Settings > Servers, **+ Add server manually**, pick
FTP, HTTP or HTTPS, enter the host or paste a full URL (pasting a
full URL selects the matching protocol and port by itself), and the
folder to scan (`/` for everything). Leave username/password blank
when the server allows anonymous access. Tap **Test Connection**,
then **Save & Scan**.

Servers that redirect are followed (up to 5 hops, including
http -> https upgrades and root -> real-folder redirects) during
connection test, import checking, scanning, subtitle fetch and
downloads, with download resume kept across the redirect. When a
test, import check or scan lands on a different protocol, host or
folder than the one entered, that final folder/address is adopted
as the saved server and the result message says so, so later scans
go straight to the real address.

Rescans are incremental: unchanged files are verified by path and
size and are not re-added; only new/changed files are inserted,
and the scan status shows verified / new / removed counts.
Auto-rescan on app open is off by default (Settings > Servers > Auto-scan).
**Scan This Wi-Fi** also looks for anonymous FTP servers on the same
router network.

There is no built-in list of servers and no backend: the app only
talks to servers you add/import or that are found on your own Wi-Fi.
Your imported list stays on your phone.

## Features in this MVP

- Multiple FTP and HTTP servers scanned at once (3 indexing in
  parallel, the rest queued), one merged library, duplicate titles
  merged with multiple quality/source choices, fallback across
  protocols when a source fails.
- Advanced fuzzy search over the cached index on the Search page:
  partial words ("hunter" finds "The Hunters"), any word order,
  joined words ("spiderman"), typo tolerance ("avangers") and
  year-in-query boosting, ranked exact-above-fuzzy, with real-title
  suggestions and "Did you mean" while typing. Recent searches,
  category/year/quality/sort chips and detailed filters (type,
  category, specific years/range, quality, server, sort, watch
  later, watched/unwatched) all still apply. Collection search
  uses the same engine.
- Watch later (clock on detail/series, long-press a poster),
  mark watched/unwatched, Recently added grid.
- Thumbnails: poster image from the title/series folder on the
  server only (filled in on rescan); no video frame is fetched.
  Titles without a poster keep the letter placeholder. Loaded
  lazily for on-screen titles and disk-cached. Toggle and cache
  clear in Settings > Servers > Thumbnails.
- Series grouped by season/episode (S01E05, 1x05, and episode-only
  names like `E05` inside `Season 1` folders; the series title is
  read from `Title (TV Series 2011–2019)` folders when needed).
- Fair scanning: categories take turns and Season folders are
  opened first, so a huge movie category cannot starve series.
  Safety limits are 20,000 folders / 200,000 files / 10 levels;
  if a scan is cut short the server card says so with the counts
  indexed so far, and the existing index is kept.
- In-app streaming player: seek (whole-second stepping), speed,
  embedded subtitle/audio track selection, matched external
  .srt/.vtt/.ass subtitles, quality/source switch, auto fallback to
  another source on error or long buffering, resume position.
- Downloads in a foreground service: segmented multi-connection
  download on the current network (HTTP 4 connections, FTP 2,
  single-connection fallback when the server refuses), segment
  state persisted across pause/app kill, queue with max-concurrent
  setting, auto-retry with backoff, Wi-Fi-only option (waits for
  Wi-Fi instead of using mobile data; there is no mobile-data
  combining), live speed/ETA/status, notification progress with
  Pause/Cancel, source fallback preserving bytes when sizes match.
- Watch history and Continue Watching.
- Server passwords encrypted with Android Keystore; `allowBackup`
  is off; passwords never appear in links or logs.

## Player engine note (MHUSIQ reuse path)

Playback sits behind a small `PlayerEngine` interface
(prepare/play/pause/seek/tracks/speed/error state). The MVP
implementation is Media3/ExoPlayer: light, fast, hardware decoding.

MHUSIQ's native FFmpeg engine can implement the same interface later
without rewriting library/search/download. That would add all-format
software decoding (for example DTS/TrueHD audio, Hi10P, VC-1/WMV)
that Media3 + phone hardware cannot always play. The cost is a much
larger app, a heavy native build, and the known Dolby/DTS patent
licence risk. That trade-off is deliberately deferred past the MVP.

## Known limits

- FTP and HTTP/HTTPS directory listings in this version. FTPS,
  SFTP, SMB and WebDAV are later phases; NAS devices that expose
  FTP or a web file listing already work. A normal website address
  (not a directory listing) cannot be indexed; the checker says so.
- Plain HTTP and plain FTP are unencrypted; the add/import screens
  warn about this, and credentials are never put into links.
- Quality selection exists only when the server holds separate files
  (720p/1080p/4K). FTP servers do not transcode on the fly.
- Codec support depends on the phone's hardware decoder through
  Media3. Some MKV audio (DTS/TrueHD) or rare video profiles may not
  play until the FFmpeg engine phase.
- Password-protected LAN servers must be added manually (auto-scan
  only finds anonymous FTP).
- Thumbnail frame grab works best for HTTP sources; FTP titles
  without a folder poster may keep the placeholder for formats
  that cannot be sampled from a bounded head download (for
  example many MKV files).
- Downloads are saved in the app's Movies folder
  (`Android/data/com.wistream.app/files/Movies/WiStream`); the exact
  path is shown on the Collection page.

## Login + cloud backup (v0.5.2)

Fixed debug signing key (`debug.p12`, debug-only) so test builds
install over each other without wiping the library. Login gate
(Google + email/password) and automatic cloud backup/restore of
servers (never passwords), library, history, watch later, saved
streams and settings turn on after the one-time setup in
`FIREBASE-SETUP.md`; before that the app runs offline.
