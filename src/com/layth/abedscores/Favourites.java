package com.layth.abedscores;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Favourite teams + alert state, persisted in SharedPreferences.
 * Favourites are stored as a JSON array of {id, name, league, logo}.
 */
final class Favourites {

    private static final String PREFS = "abed_scores";
    private static final String KEY_FAVOURITES = "favourites_json";
    private static final String KEY_ALERT_LEAGUES = "alert_leagues_json";
    private static final String KEY_NOTIFICATIONS = "notifications_enabled";
    private static final String KEY_MATCH_STATE = "match_state_json";
    private static final String KEY_NEXT_INTERVAL = "next_interval_ms";

    static final class Fav {
        String id, name, leagueCode, logo;
    }

    private Favourites() {}

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static List<Fav> getAll(Context ctx) {
        List<Fav> out = new ArrayList<>();
        String json = prefs(ctx).getString(KEY_FAVOURITES, "[]");
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                Fav f = new Fav();
                f.id = o.optString("id", "");
                f.name = o.optString("name", "?");
                f.leagueCode = o.optString("league", "");
                f.logo = o.optString("logo", "");
                if (!f.id.isEmpty()) out.add(f);
            }
        } catch (Exception ignored) {
            // Corrupt prefs: treat as no favourites rather than crash.
        }
        return out;
    }

    static Set<String> getIds(Context ctx) {
        Set<String> ids = new HashSet<>();
        for (Fav f : getAll(ctx)) ids.add(f.id);
        return ids;
    }

    static boolean isFavourite(Context ctx, String teamId) {
        if (teamId == null || teamId.isEmpty()) return false;
        return getIds(ctx).contains(teamId);
    }

    /** Adds the team if absent, removes it if present. Returns true if now a favourite. */
    static boolean toggle(Context ctx, Espn.Team team) {
        List<Fav> favs = getAll(ctx);
        boolean removed = false;
        for (int i = 0; i < favs.size(); i++) {
            if (favs.get(i).id.equals(team.id)) {
                favs.remove(i);
                removed = true;
                break;
            }
        }
        if (!removed) {
            Fav f = new Fav();
            f.id = team.id;
            f.name = team.name;
            f.leagueCode = team.leagueCode;
            f.logo = team.logo;
            favs.add(f);
        }
        save(ctx, favs);
        return !removed;
    }

    private static void save(Context ctx, List<Fav> favs) {
        JSONArray arr = new JSONArray();
        for (Fav f : favs) {
            JSONObject o = new JSONObject();
            try {
                o.put("id", f.id);
                o.put("name", f.name);
                o.put("league", f.leagueCode);
                o.put("logo", f.logo);
            } catch (Exception ignored) {
            }
            arr.put(o);
        }
        prefs(ctx).edit().putString(KEY_FAVOURITES, arr.toString()).apply();
    }

    /** League codes that contain at least one favourite team. */
    static List<String> leagueCodes(Context ctx) {
        List<String> codes = new ArrayList<>();
        for (Fav f : getAll(ctx)) {
            if (!f.leagueCode.isEmpty() && !codes.contains(f.leagueCode)) {
                codes.add(f.leagueCode);
            }
        }
        return codes;
    }

    // ------------------------------------------------- league-wide alerts
    // Leagues where every goal in every match should notify. Default: none
    // (opt-in per league, to avoid notification spam).

    static Set<String> getAlertLeagues(Context ctx) {
        Set<String> out = new HashSet<>();
        String json = prefs(ctx).getString(KEY_ALERT_LEAGUES, "[]");
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                String code = arr.optString(i, "");
                if (!code.isEmpty()) out.add(code);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    static boolean isAlertLeague(Context ctx, String leagueCode) {
        return getAlertLeagues(ctx).contains(leagueCode);
    }

    /** Toggles league-wide goal alerts. Returns true if now enabled. */
    static boolean toggleAlertLeague(Context ctx, String leagueCode) {
        Set<String> leagues = getAlertLeagues(ctx);
        boolean nowOn;
        if (leagues.contains(leagueCode)) {
            leagues.remove(leagueCode);
            nowOn = false;
        } else {
            leagues.add(leagueCode);
            nowOn = true;
        }
        JSONArray arr = new JSONArray();
        for (String code : leagues) arr.put(code);
        prefs(ctx).edit().putString(KEY_ALERT_LEAGUES, arr.toString()).apply();
        return nowOn;
    }

    /**
     * Scoreboard league codes the background poller must fetch: leagues
     * containing favourite teams plus league-wide alert leagues.
     * (Iraq is polled via its team schedule instead — see Alerts.)
     */
    static List<String> watchedLeagueCodes(Context ctx) {
        List<String> codes = new ArrayList<>();
        for (String code : leagueCodes(ctx)) {
            if (!Espn.IRAQ_CODE.equals(code) && !codes.contains(code)) codes.add(code);
        }
        for (String code : getAlertLeagues(ctx)) {
            if (!codes.contains(code)) codes.add(code);
        }
        return codes;
    }

    static boolean hasAnythingToWatch(Context ctx) {
        return !getAll(ctx).isEmpty() || !getAlertLeagues(ctx).isEmpty();
    }

    // ------------------------------------------------------------ seeding

    private static final String KEY_SEEDED_IRAQ = "seeded_iraq_favourite";

    /**
     * Pre-seed Iraq as a favourite team (once), so Iraq alerts work without
     * setup. If Layth unstars Iraq later, this never re-adds it.
     */
    static void ensureSeeded(Context ctx) {
        SharedPreferences p = prefs(ctx);
        if (p.getBoolean(KEY_SEEDED_IRAQ, false)) return;
        List<Fav> favs = getAll(ctx);
        boolean present = false;
        for (Fav f : favs) if (Espn.IRAQ_TEAM_ID.equals(f.id)) present = true;
        if (!present) {
            Fav iraq = new Fav();
            iraq.id = Espn.IRAQ_TEAM_ID;
            iraq.name = "Iraq";
            iraq.leagueCode = Espn.IRAQ_CODE;
            iraq.logo = Espn.IRAQ_LOGO;
            favs.add(iraq);
            save(ctx, favs);
        }
        p.edit().putBoolean(KEY_SEEDED_IRAQ, true).apply();
    }

    // ---------------------------------------------------------- settings

    static boolean notificationsEnabled(Context ctx) {
        return prefs(ctx).getBoolean(KEY_NOTIFICATIONS, true);
    }

    static void setNotificationsEnabled(Context ctx, boolean enabled) {
        prefs(ctx).edit().putBoolean(KEY_NOTIFICATIONS, enabled).apply();
    }

    // ------------------------------------------- last-known match state
    // Map of eventId -> "state|typeName|homeScore|awayScore", used by the
    // background checker to diff and detect goals / kickoff / HT / FT.

    static JSONObject getMatchStates(Context ctx) {
        String json = prefs(ctx).getString(KEY_MATCH_STATE, "{}");
        try {
            return new JSONObject(json);
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    static void saveMatchStates(Context ctx, JSONObject states) {
        // Keep the map bounded; old finished matches are not needed forever.
        if (states.length() > 200) states = new JSONObject();
        prefs(ctx).edit().putString(KEY_MATCH_STATE, states.toString()).apply();
    }

    static long getNextIntervalMs(Context ctx, long fallback) {
        return prefs(ctx).getLong(KEY_NEXT_INTERVAL, fallback);
    }

    static void setNextIntervalMs(Context ctx, long ms) {
        prefs(ctx).edit().putLong(KEY_NEXT_INTERVAL, ms).apply();
    }
}
