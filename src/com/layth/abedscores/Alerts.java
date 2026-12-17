package com.layth.abedscores;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.SystemClock;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Goal / match notifications for favourite teams.
 *
 * Monitoring uses inexact AlarmManager alarms (setAndAllowWhileIdle) that wake
 * AlertReceiver, which fetches today's scoreboards for the leagues containing
 * favourite teams and diffs them against the last-known state. Polling is
 * ~every 2 minutes while a favourite match is live or about to kick off,
 * every 15 minutes when one is scheduled later today, and hourly when there
 * is nothing on today. Exact timing is subject to Android battery rules.
 */
final class Alerts {

    static final String CHANNEL_ID = "match_alerts";
    private static final int ALARM_REQUEST = 7001;

    static final long INTERVAL_LIVE_MS = 2 * 60 * 1000L;
    static final long INTERVAL_TODAY_MS = 15 * 60 * 1000L;
    static final long INTERVAL_IDLE_MS = 60 * 60 * 1000L;

    private Alerts() {}

    // ------------------------------------------------------------ channel

    static void ensureChannel(Context ctx) {
        NotificationManager nm =
                (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "Match alerts", NotificationManager.IMPORTANCE_HIGH);
            ch.setDescription("Goals, kickoff, half-time and full-time for your favourite teams");
            nm.createNotificationChannel(ch);
        }
    }

    // ----------------------------------------------------------- schedule

    private static PendingIntent alarmIntent(Context ctx) {
        Intent i = new Intent(ctx, AlertReceiver.class);
        return PendingIntent.getBroadcast(ctx, ALARM_REQUEST, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /**
     * (Re)arm the polling alarm, or cancel it when there is nothing to watch.
     * Safe to call from anywhere: app start, boot, favourites change, toggle.
     */
    static void schedule(Context ctx) {
        Favourites.ensureSeeded(ctx);
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        if (!Favourites.notificationsEnabled(ctx)
                || !Favourites.hasAnythingToWatch(ctx)) {
            am.cancel(alarmIntent(ctx));
            return;
        }
        ensureChannel(ctx);
        long interval = Favourites.getNextIntervalMs(ctx, INTERVAL_LIVE_MS);
        long triggerAt = SystemClock.elapsedRealtime() + interval;
        // Inexact on purpose: no SCHEDULE_EXACT_ALARM permission needed, and
        // allow-while-idle still fires (approximately) during Doze.
        am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                triggerAt, alarmIntent(ctx));
    }

    static void cancel(Context ctx) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am != null) am.cancel(alarmIntent(ctx));
    }

    // -------------------------------------------------------------- check

    /**
     * Fetch today's scoreboards for favourite leagues, diff, notify.
     * Must be called off the main thread. Updates the next poll interval.
     */
    static void checkNow(Context ctx) {
        Favourites.ensureSeeded(ctx);
        if (!Favourites.notificationsEnabled(ctx)) return;
        Set<String> favIds = Favourites.getIds(ctx);
        Set<String> alertLeagues = Favourites.getAlertLeagues(ctx);
        List<String> leagues = Favourites.watchedLeagueCodes(ctx);
        boolean watchIraq = favIds.contains(Espn.IRAQ_TEAM_ID);
        if (leagues.isEmpty() && !watchIraq) return;

        ensureChannel(ctx);
        JSONObject states = Favourites.getMatchStates(ctx);
        long now = System.currentTimeMillis();
        boolean anyLiveOrImminent = false;
        boolean anyLaterToday = false;

        for (String dateParam : datesToCheck()) {
            for (String leagueCode : leagues) {
                List<Espn.Match> matches;
                try {
                    JSONObject json = Espn.fetchJson(
                            Espn.scoreboardUrl(leagueCode, dateParam));
                    matches = Espn.parseMatches(json);
                } catch (Exception e) {
                    continue; // network hiccup: try again next poll
                }
                boolean leagueWide = alertLeagues.contains(leagueCode);
                for (Espn.Match m : matches) {
                    boolean homeFav = favIds.contains(m.homeId);
                    boolean awayFav = favIds.contains(m.awayId);
                    if (!homeFav && !awayFav && !leagueWide) continue;

                    if (m.live) {
                        anyLiveOrImminent = true;
                    } else if ("pre".equals(m.state) && m.kickoffMillis > 0) {
                        long until = m.kickoffMillis - now;
                        if (until <= 30 * 60 * 1000L && until > -30 * 60 * 1000L) {
                            anyLiveOrImminent = true;
                        } else if (until > 0 && until < 24 * 60 * 60 * 1000L) {
                            anyLaterToday = true;
                        }
                    }

                    // Favourite teams get kickoff/HT/FT too; league-wide
                    // alerts are goals only, to limit notification volume.
                    diffAndNotify(ctx, states, m, homeFav, awayFav,
                            homeFav || awayFav, Espn.leagueName(leagueCode));
                }
            }
        }

        // Iraq national team: poll its all-competitions schedule.
        if (watchIraq) {
            try {
                JSONObject json = Espn.fetchJson(
                        Espn.teamScheduleUrl(Espn.IRAQ_TEAM_ID));
                for (Espn.Match m : Espn.parseSchedule(json)) {
                    boolean homeFav = Espn.IRAQ_TEAM_ID.equals(m.homeId);
                    boolean awayFav = Espn.IRAQ_TEAM_ID.equals(m.awayId);
                    if (!homeFav && !awayFav) continue;
                    // Only diff matches near now; old results stay silent
                    // baselines and far-future fixtures aren't due yet.
                    long until = m.kickoffMillis - now;
                    if (!m.live && (until < -2 * 24 * 60 * 60 * 1000L
                            || until > 2 * 24 * 60 * 60 * 1000L)) {
                        continue;
                    }
                    if (m.live) {
                        anyLiveOrImminent = true;
                    } else if ("pre".equals(m.state) && m.kickoffMillis > 0) {
                        if (until <= 30 * 60 * 1000L && until > -30 * 60 * 1000L) {
                            anyLiveOrImminent = true;
                        } else if (until > 0 && until < 24 * 60 * 60 * 1000L) {
                            anyLaterToday = true;
                        }
                    }
                    diffAndNotify(ctx, states, m, homeFav, awayFav, true, "Iraq");
                }
            } catch (Exception e) {
                // Network hiccup: try again next poll.
            }
        }

        Favourites.saveMatchStates(ctx, states);
        long next = anyLiveOrImminent ? INTERVAL_LIVE_MS
                : anyLaterToday ? INTERVAL_TODAY_MS
                : INTERVAL_IDLE_MS;
        Favourites.setNextIntervalMs(ctx, next);
    }

    /**
     * ESPN groups matches by its US day boundary, so near local midnight also
     * check the neighbouring date to avoid missing a late/early kickoff.
     */
    private static List<String> datesToCheck() {
        List<String> dates = new ArrayList<>();
        SimpleDateFormat f = new SimpleDateFormat("yyyyMMdd", Locale.US);
        Calendar cal = Calendar.getInstance();
        int hour = cal.get(Calendar.HOUR_OF_DAY);
        if (hour < 3) {
            Calendar y = (Calendar) cal.clone();
            y.add(Calendar.DAY_OF_MONTH, -1);
            dates.add(f.format(y.getTime()));
        }
        dates.add(f.format(cal.getTime()));
        if (hour >= 21) {
            Calendar t = (Calendar) cal.clone();
            t.add(Calendar.DAY_OF_MONTH, 1);
            dates.add(f.format(t.getTime()));
        }
        return dates;
    }

    // --------------------------------------------------------------- diff

    private static void diffAndNotify(Context ctx, JSONObject states, Espn.Match m,
                                      boolean homeFav, boolean awayFav,
                                      boolean fullAlerts, String leagueName) {
        if (m.eventId == null || m.eventId.isEmpty()) return;
        int homeScore = parseScore(m.homeScore);
        int awayScore = parseScore(m.awayScore);
        String current = m.state + "|" + m.typeName + "|" + homeScore + "|" + awayScore;
        String previous = states.optString(m.eventId, null);

        try {
            states.put(m.eventId, current);
        } catch (Exception ignored) {
        }

        if (previous == null) {
            // First time we see this match: record a silent baseline so we
            // don't fire stale alerts for goals scored before the team was
            // favourited. A match first seen already finished stays silent.
            return;
        }
        if (previous.equals(current)) return;

        String[] p = previous.split("\\|", -1);
        if (p.length < 4) return;
        String prevState = p[0];
        String prevType = p[1];
        int prevHome = parseScore(p[2]);
        int prevAway = parseScore(p[3]);

        String scoreLine = m.homeName + " " + homeScore + "–" + awayScore + " " + m.awayName;
        String minute = m.live && m.statusText != null ? " (" + m.statusText + ")" : "";

        // Kickoff (unless a goal already went in before this poll — then the
        // goal branch below is the more important alert)
        if (fullAlerts && "pre".equals(prevState) && "in".equals(m.state)
                && homeScore == 0 && awayScore == 0) {
            notify(ctx, m, "Kickoff", m.homeName + " vs " + m.awayName + " has kicked off");
            return;
        }

        // Goals (check before HT/FT so a goal right on the whistle still alerts)
        if (homeScore > prevHome || awayScore > prevAway) {
            boolean favScored = (homeFav && homeScore > prevHome)
                    || (awayFav && awayScore > prevAway);
            boolean favConceded = (homeFav && awayScore > prevAway)
                    || (awayFav && homeScore > prevHome);
            if (favScored && !favConceded) {
                notify(ctx, m, "⚽ GOAL!", scoreLine + minute);
            } else if (favConceded && !favScored) {
                notify(ctx, m, "Goal conceded", scoreLine + minute);
            } else {
                notify(ctx, m, "⚽ Goal — " + leagueName, scoreLine + minute);
            }
            // Fall through: HT/FT in the same poll would replace this
            // notification (same id), which is the more final state.
            if (!fullAlerts || (!"post".equals(m.state)
                    && !"STATUS_HALFTIME".equals(m.typeName))) {
                return;
            }
        }

        if (!fullAlerts) return; // league-wide alerts are goals only

        // Half-time
        if ("STATUS_HALFTIME".equals(m.typeName)
                && !"STATUS_HALFTIME".equals(prevType)) {
            notify(ctx, m, "Half-time", scoreLine);
            return;
        }

        // Full-time
        if ("post".equals(m.state) && !"post".equals(prevState)) {
            notify(ctx, m, "Full-time", scoreLine);
        }
    }

    private static int parseScore(String s) {
        if (s == null || s.isEmpty()) return 0;
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return 0;
        }
    }

    // ------------------------------------------------------------- notify

    private static void notify(Context ctx, Espn.Match m, String title, String text) {
        NotificationManager nm =
                (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        ensureChannel(ctx);

        Intent open = new Intent(ctx, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent contentIntent = PendingIntent.getActivity(ctx,
                m.eventId.hashCode(), open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder b = new Notification.Builder(ctx, CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(contentIntent)
                .setAutoCancel(true)
                .setCategory(Notification.CATEGORY_EVENT);
        if (Build.VERSION.SDK_INT >= 31) {
            b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        }
        // One notification per match: later updates replace earlier ones.
        int id = m.eventId.hashCode() & 0x7fffffff;
        nm.notify(id, b.build());
    }
}
