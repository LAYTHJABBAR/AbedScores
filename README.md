# Abed Scores

A free, ad-free live soccer scores app for Android, built for Layth.
No ads, no tracking, no account.

**Version 1.1 (versionCode 2)** adds favourite teams, goal notifications,
league-wide goal alerts, and an Iraq national-team tab.

## What it does

- Live scores, fixtures and results. League tabs are ordered with Layth's
  leagues first: **Premier League, La Liga, Champions League, Europa
  League, Ligue 1, Iraq**, then Serie A, Bundesliga, Eredivisie, Primeira
  Liga, and the Saudi Pro League.
- **Iraq tab**: Iraq national-team fixtures and results across all
  competitions (World Cup qualifiers, Asian Cup, Gulf Cup, friendlies…),
  upcoming first, then recent results, each labelled with date and
  competition. No table for this tab.
- Date navigation (previous day / Today / next day) for league tabs.
  Kickoff times are shown in your phone's local timezone. Live matches show
  the current minute in green; finished matches show FT; the winner is bold.
- League table (standings) for every club league: position, played, W/D/L,
  goal difference, points.
- Team logos, dark theme.
- Auto-refreshes every 30 seconds when you're viewing today's matches (or
  the Iraq tab), plus a manual Refresh button. Clear loading, empty, and
  error-with-retry states.

## Favourites & notifications

Tap **★ Favourites** (top right) to star teams. The picker lists Iraq
(national team) first, then teams from your five leagues, then the rest,
with search. **Iraq is pre-starred** so Iraq alerts work without setup —
unstar it there if you don't want them (it won't be re-added).

Favourite teams get notifications for **goals scored, goals conceded,
kickoff, half-time, and full-time** (with the score). A gold ★ marks
favourite teams in match lists, and the **★ Only** toggle filters a league's
matches to your teams.

**League goal alerts**: in the Favourites screen you can also switch on
goal alerts for a whole league (every goal in every match). These are
**off by default** for all leagues to avoid notification spam — tap a
league chip to enable. League-wide alerts are goals only (no kickoff/HT/FT).

How it works under the hood:

- Android 13+ asks once for notification permission; tap **Allow**. There's
  also an on/off switch for notifications in the Favourites screen.
- A background alarm checks for updates roughly **every 2 minutes** while a
  favourite match is live or about to kick off, every 15 minutes when one
  is scheduled later today, and hourly when nothing is on. It only fetches
  leagues containing your teams (plus any league-alert leagues), and Iraq's
  schedule if Iraq is starred. It works while the app is closed and
  re-arms itself after a phone restart.
- Timing caveat: alarms are intentionally inexact (no special permission
  needed), so Android battery rules (Doze, app standby, OEM battery savers)
  can delay a check — a goal alert may arrive a few minutes after the goal
  rather than instantly. If alerts seem late, set Abed Scores to
  "Unrestricted" battery usage in Android Settings.
- The first time a match is seen, its score is recorded silently, so you
  won't get alerts for goals scored before you starred the team.

Permissions: INTERNET, POST_NOTIFICATIONS (alerts), RECEIVE_BOOT_COMPLETED
(re-arm alerts after restart). Nothing else.

## Data source

Scores and tables come from ESPN's public endpoints, e.g.

- `https://site.api.espn.com/apis/site/v2/sports/soccer/eng.1/scoreboard?dates=YYYYMMDD`
- `https://site.api.espn.com/apis/v2/sports/soccer/eng.1/standings`
- Iraq: `https://site.api.espn.com/apis/site/v2/sports/soccer/all/teams/4375/schedule`
  (Iraq's ESPN team id is 4375; verified live, as were the competition
  codes `fifa.worldq.afc`, `afc.asian.cup`, `fifa.friendly`, `fifa.world`)

These are **unofficial** endpoints: free and no API key required, but ESPN
does not guarantee them and could change or block them at any time. If that
happens the app will show its error/retry screen rather than wrong data.
Note: ESPN groups matches by its own (US) day boundary, so a late-night
kickoff may occasionally appear under the neighbouring date — use the
previous/next day arrows if a match seems missing.

## Install

The APK is signed with a debug key and installed by sideloading:

1. Copy `AbedScores.apk` to your phone (or download it there).
2. Tap the file. Android will ask to allow installs from that app
   (e.g. your browser or Files app) — enable **"Install unknown apps"**
   for it when prompted, then tap Install. It installs as an update over
   v1.0 (same signing key).
3. Requires Android 8.0 (API 26) or newer. On first launch, tap **Allow**
   when asked about notifications so goal alerts can appear.

Because it's debug-signed, future updates must be signed with the same
keystore (`debug.keystore` in this folder) to install over the top;
otherwise uninstall first.

## Rebuild

Toolchain lives in `~/workspace/android-build/` (Temurin JDK 17 + Android
build-tools 34.0.0 + platform android-34, downloaded as plain zips — no
Gradle). The app is pure Java using only Android framework APIs and the
built-in `org.json`; no AndroidX, no external dependencies.

```bash
cd ~/workspace/soccer-scores-app
./build.sh
```

That runs: aapt2 compile/link → javac (Java 8 target, against android.jar)
→ d8 → zipalign → apksigner (debug key) → verify. Output: `AbedScores.apk`
in this folder.

## Source layout

- `src/com/layth/abedscores/MainActivity.java` — scores UI, league tabs,
  Iraq tab, date navigation, ★ Only filter, auto-refresh.
- `src/com/layth/abedscores/FavouritesActivity.java` — favourite-team
  picker, league-alert toggles, notification switch/permission.
- `src/com/layth/abedscores/Favourites.java` — favourites, alert leagues,
  settings and last-known match state (SharedPreferences); Iraq seeding.
- `src/com/layth/abedscores/Alerts.java` — alarm scheduling, background
  score diffing, notification posting.
- `src/com/layth/abedscores/AlertReceiver.java` / `BootReceiver.java` —
  alarm and boot entry points.
- `src/com/layth/abedscores/Espn.java` — ESPN endpoints + JSON parsing
  (scoreboards, standings, team schedule).
- `src/com/layth/abedscores/ImageCache.java` — async team-logo loader with
  in-memory cache.
- `AndroidManifest.xml`, `res/` — manifest, dark theme, launcher icons.
