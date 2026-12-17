package com.layth.abedscores;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Data layer for ESPN's free public scoreboard endpoints (no API key needed).
 * Unofficial endpoints; structure verified against live responses.
 */
final class Espn {

    static final class League {
        final String name;
        final String code;
        final String teamId; // non-null => national-team schedule tab (Iraq)
        League(String name, String code) { this(name, code, null); }
        League(String name, String code, String teamId) {
            this.name = name; this.code = code; this.teamId = teamId;
        }
    }

    // Iraq national team (ESPN team id verified against live endpoints).
    static final String IRAQ_TEAM_ID = "4375";
    static final String IRAQ_CODE = "iraq";
    static final String IRAQ_LOGO =
            "https://a.espncdn.com/i/teamlogos/countries/500/irq.png";

    // Layth's five leagues first, then Iraq, then the rest.
    static final League[] LEAGUES = {
            new League("Premier League", "eng.1"),
            new League("La Liga", "esp.1"),
            new League("Champions League", "uefa.champions"),
            new League("Europa League", "uefa.europa"),
            new League("Ligue 1", "fra.1"),
            new League("Iraq", IRAQ_CODE, IRAQ_TEAM_ID),
            new League("Serie A", "ita.1"),
            new League("Bundesliga", "ger.1"),
            new League("Eredivisie", "ned.1"),
            new League("Primeira Liga", "por.1"),
            new League("Saudi Pro League", "ksa.1"),
    };

    static final class Match {
        String eventId;
        String homeId, awayId;         // ESPN team ids
        String homeName, awayName;
        String homeLogo, awayLogo;
        String homeScore, awayScore;   // null before kickoff
        String state;                  // "pre", "in", "post"
        String typeName;               // STATUS_SCHEDULED, STATUS_FIRST_HALF, ...
        String statusText;             // "67'", "HT", "FT", kickoff time, ...
        boolean live;
        boolean homeWinner, awayWinner;
        long kickoffMillis;
        String competition;            // e.g. "17 Nov 2026 • International Friendly" (Iraq tab)
    }

    static final class StandingRow {
        String group;                  // non-null => section header row
        String teamId;
        String rank, team, logo;
        String played, wins, draws, losses, goalDiff, points;
    }

    /** A team as listed in a league's standings (for the favourites picker). */
    static final class Team {
        String id, name, logo;
        String leagueCode, leagueName;
    }

    static String leagueName(String code) {
        for (League l : LEAGUES) if (l.code.equals(code)) return l.name;
        return code;
    }

    private Espn() {}

    static String scoreboardUrl(String leagueCode, String yyyymmdd) {
        return "https://site.api.espn.com/apis/site/v2/sports/soccer/"
                + leagueCode + "/scoreboard?dates=" + yyyymmdd;
    }

    static String standingsUrl(String leagueCode) {
        return "https://site.api.espn.com/apis/v2/sports/soccer/"
                + leagueCode + "/standings";
    }

    /** All-competitions schedule for one team (used for Iraq). */
    static String teamScheduleUrl(String teamId) {
        return "https://site.api.espn.com/apis/site/v2/sports/soccer/all/teams/"
                + teamId + "/schedule";
    }

    static JSONObject fetchJson(String urlStr) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(15000);
        conn.setRequestProperty("User-Agent", "AbedScores/1.0 (Android)");
        conn.setRequestProperty("Accept", "application/json");
        try {
            int code = conn.getResponseCode();
            if (code != 200) throw new Exception("Server returned HTTP " + code);
            StringBuilder sb = new StringBuilder();
            try (InputStream in = conn.getInputStream();
                 BufferedReader r = new BufferedReader(new InputStreamReader(in, "UTF-8"))) {
                char[] buf = new char[8192];
                int n;
                while ((n = r.read(buf)) != -1) sb.append(buf, 0, n);
            }
            return new JSONObject(sb.toString());
        } finally {
            conn.disconnect();
        }
    }

    static List<Match> parseMatches(JSONObject root) {
        List<Match> out = new ArrayList<>();
        JSONArray events = root.optJSONArray("events");
        if (events == null) return out;
        for (int i = 0; i < events.length(); i++) {
            JSONObject ev = events.optJSONObject(i);
            if (ev == null) continue;
            JSONArray comps = ev.optJSONArray("competitions");
            if (comps == null || comps.length() == 0) continue;
            JSONObject comp = comps.optJSONObject(0);
            if (comp == null) continue;
            JSONArray competitors = comp.optJSONArray("competitors");
            if (competitors == null || competitors.length() < 2) continue;

            Match m = new Match();
            m.eventId = ev.optString("id", "");
            m.kickoffMillis = parseDateMillis(ev.optString("date", ""));

            JSONObject status = ev.optJSONObject("status");
            JSONObject type = status != null ? status.optJSONObject("type") : null;
            m.state = type != null ? type.optString("state", "pre") : "pre";
            String typeName = type != null ? type.optString("name", "") : "";
            m.typeName = typeName;
            String shortDetail = type != null ? type.optString("shortDetail", "") : "";
            String displayClock = status != null ? status.optString("displayClock", "") : "";

            m.live = "in".equals(m.state);
            m.statusText = statusTextFor(m.state, typeName, shortDetail,
                    displayClock, m.kickoffMillis);

            for (int j = 0; j < competitors.length(); j++) {
                JSONObject c = competitors.optJSONObject(j);
                if (c == null) continue;
                JSONObject team = c.optJSONObject("team");
                String name = team != null ? team.optString("displayName", "?") : "?";
                String logo = team != null ? team.optString("logo", "") : "";
                String teamId = team != null ? team.optString("id", "") : "";
                if (teamId.isEmpty()) teamId = c.optString("id", "");
                String score = c.optString("score", "");
                boolean winner = c.optBoolean("winner", false);
                if ("home".equals(c.optString("homeAway"))) {
                    m.homeName = name; m.homeLogo = logo; m.homeId = teamId;
                    m.homeScore = score; m.homeWinner = winner;
                } else {
                    m.awayName = name; m.awayLogo = logo; m.awayId = teamId;
                    m.awayScore = score; m.awayWinner = winner;
                }
            }
            if (m.homeName == null || m.awayName == null) continue;
            if ("pre".equals(m.state)) { m.homeScore = null; m.awayScore = null; }
            out.add(m);
        }
        // Live first, then upcoming by kickoff, then finished by kickoff.
        Collections.sort(out, new Comparator<Match>() {
            @Override public int compare(Match a, Match b) {
                int ra = rank(a), rb = rank(b);
                if (ra != rb) return ra - rb;
                return Long.compare(a.kickoffMillis, b.kickoffMillis);
            }
            private int rank(Match m) {
                if (m.live) return 0;
                if ("pre".equals(m.state)) return 1;
                return 2;
            }
        });
        return out;
    }

    private static String statusTextFor(String state, String typeName,
                                        String shortDetail, String displayClock,
                                        long kickoffMillis) {
        if ("pre".equals(state)) {
            if (typeName.contains("POSTPONED")) return "Postp.";
            if (typeName.contains("CANCELED") || typeName.contains("CANCELLED")) return "Canc.";
            if (kickoffMillis > 0) {
                return new SimpleDateFormat("HH:mm", Locale.getDefault())
                        .format(kickoffMillis);
            }
            return "TBD";
        } else if ("in".equals(state)) {
            if ("STATUS_HALFTIME".equals(typeName)) return "HT";
            if (!displayClock.isEmpty() && !"0'".equals(displayClock)) return displayClock;
            return !shortDetail.isEmpty() ? shortDetail : "LIVE";
        } else {
            return !shortDetail.isEmpty() ? shortDetail : "FT";
        }
    }

    /**
     * Parse a team schedule response (Iraq tab + Iraq alerts). Structure
     * differs slightly from scoreboards: status lives under the competition,
     * score is an object with displayValue, logos under team.logos[].
     * Returned in chronological order.
     */
    static List<Match> parseSchedule(JSONObject root) {
        List<Match> out = new ArrayList<>();
        JSONArray events = root.optJSONArray("events");
        if (events == null) return out;
        SimpleDateFormat dateFmt = new SimpleDateFormat("d MMM yyyy", Locale.getDefault());
        for (int i = 0; i < events.length(); i++) {
            JSONObject ev = events.optJSONObject(i);
            if (ev == null) continue;
            JSONArray comps = ev.optJSONArray("competitions");
            if (comps == null || comps.length() == 0) continue;
            JSONObject comp = comps.optJSONObject(0);
            if (comp == null) continue;
            JSONArray competitors = comp.optJSONArray("competitors");
            if (competitors == null || competitors.length() < 2) continue;

            Match m = new Match();
            m.eventId = ev.optString("id", "");
            m.kickoffMillis = parseDateMillis(ev.optString("date", ""));

            JSONObject status = comp.optJSONObject("status");
            if (status == null) status = ev.optJSONObject("status");
            JSONObject type = status != null ? status.optJSONObject("type") : null;
            m.state = type != null ? type.optString("state", "pre") : "pre";
            m.typeName = type != null ? type.optString("name", "") : "";
            String shortDetail = type != null ? type.optString("shortDetail", "") : "";
            String displayClock = status != null ? status.optString("displayClock", "") : "";
            m.live = "in".equals(m.state);
            m.statusText = statusTextFor(m.state, m.typeName, shortDetail,
                    displayClock, m.kickoffMillis);

            JSONObject league = ev.optJSONObject("league");
            String leagueName = league != null ? league.optString("name", "") : "";
            String dateStr = m.kickoffMillis > 0 ? dateFmt.format(m.kickoffMillis) : "";
            m.competition = leagueName.isEmpty() ? dateStr
                    : (dateStr.isEmpty() ? leagueName : dateStr + " • " + leagueName);

            for (int j = 0; j < competitors.length(); j++) {
                JSONObject c = competitors.optJSONObject(j);
                if (c == null) continue;
                JSONObject team = c.optJSONObject("team");
                String name = team != null ? team.optString("displayName", "?") : "?";
                String teamId = team != null ? team.optString("id", "") : "";
                String logo = team != null ? team.optString("logo", "") : "";
                if (logo.isEmpty() && team != null) {
                    JSONArray logos = team.optJSONArray("logos");
                    if (logos != null && logos.length() > 0) {
                        JSONObject l0 = logos.optJSONObject(0);
                        if (l0 != null) logo = l0.optString("href", "");
                    }
                }
                String score = "";
                boolean winner = c.optBoolean("winner", false);
                JSONObject scoreObj = c.optJSONObject("score");
                if (scoreObj != null) {
                    score = scoreObj.optString("displayValue", "");
                    if (scoreObj.has("winner")) winner = scoreObj.optBoolean("winner", winner);
                } else {
                    score = c.optString("score", "");
                }
                if ("home".equals(c.optString("homeAway"))) {
                    m.homeName = name; m.homeLogo = logo; m.homeId = teamId;
                    m.homeScore = score; m.homeWinner = winner;
                } else {
                    m.awayName = name; m.awayLogo = logo; m.awayId = teamId;
                    m.awayScore = score; m.awayWinner = winner;
                }
            }
            if (m.homeName == null || m.awayName == null) continue;
            if ("pre".equals(m.state)) { m.homeScore = null; m.awayScore = null; }
            out.add(m);
        }
        Collections.sort(out, new Comparator<Match>() {
            @Override public int compare(Match a, Match b) {
                return Long.compare(a.kickoffMillis, b.kickoffMillis);
            }
        });
        return out;
    }

    static List<StandingRow> parseStandings(JSONObject root) {
        List<StandingRow> out = new ArrayList<>();
        JSONArray children = root.optJSONArray("children");
        if (children == null) return out;
        boolean multiGroup = children.length() > 1;
        for (int i = 0; i < children.length(); i++) {
            JSONObject child = children.optJSONObject(i);
            if (child == null) continue;
            JSONObject standings = child.optJSONObject("standings");
            if (standings == null) continue;
            JSONArray entries = standings.optJSONArray("entries");
            if (entries == null || entries.length() == 0) continue;
            if (multiGroup) {
                StandingRow header = new StandingRow();
                header.group = child.optString("name", "");
                out.add(header);
            }
            for (int j = 0; j < entries.length(); j++) {
                JSONObject e = entries.optJSONObject(j);
                if (e == null) continue;
                StandingRow row = new StandingRow();
                JSONObject team = e.optJSONObject("team");
                row.teamId = team != null ? team.optString("id", "") : "";
                row.team = team != null ? team.optString("displayName", "?") : "?";
                row.logo = "";
                if (team != null) {
                    JSONArray logos = team.optJSONArray("logos");
                    if (logos != null && logos.length() > 0) {
                        JSONObject l0 = logos.optJSONObject(0);
                        if (l0 != null) row.logo = l0.optString("href", "");
                    }
                }
                JSONArray stats = e.optJSONArray("stats");
                if (stats != null) {
                    for (int k = 0; k < stats.length(); k++) {
                        JSONObject s = stats.optJSONObject(k);
                        if (s == null) continue;
                        String name = s.optString("name", "");
                        String val = s.optString("displayValue", "");
                        switch (name) {
                            case "rank": row.rank = val; break;
                            case "gamesPlayed": row.played = val; break;
                            case "wins": row.wins = val; break;
                            case "ties": row.draws = val; break;
                            case "losses": row.losses = val; break;
                            case "pointDifferential": row.goalDiff = val; break;
                            case "points": row.points = val; break;
                            default: break;
                        }
                    }
                }
                if (row.rank == null || row.rank.isEmpty()) row.rank = String.valueOf(j + 1);
                out.add(row);
            }
        }
        return out;
    }

    /** Extract the team list from a standings response (favourites picker). */
    static List<Team> parseTeams(JSONObject root, String leagueCode) {
        List<Team> out = new ArrayList<>();
        JSONArray children = root.optJSONArray("children");
        if (children == null) return out;
        for (int i = 0; i < children.length(); i++) {
            JSONObject child = children.optJSONObject(i);
            if (child == null) continue;
            JSONObject standings = child.optJSONObject("standings");
            if (standings == null) continue;
            JSONArray entries = standings.optJSONArray("entries");
            if (entries == null) continue;
            for (int j = 0; j < entries.length(); j++) {
                JSONObject e = entries.optJSONObject(j);
                if (e == null) continue;
                JSONObject team = e.optJSONObject("team");
                if (team == null) continue;
                Team t = new Team();
                t.id = team.optString("id", "");
                t.name = team.optString("displayName", "?");
                t.logo = "";
                JSONArray logos = team.optJSONArray("logos");
                if (logos != null && logos.length() > 0) {
                    JSONObject l0 = logos.optJSONObject(0);
                    if (l0 != null) t.logo = l0.optString("href", "");
                }
                t.leagueCode = leagueCode;
                t.leagueName = leagueName(leagueCode);
                if (!t.id.isEmpty()) out.add(t);
            }
        }
        Collections.sort(out, new Comparator<Team>() {
            @Override public int compare(Team a, Team b) {
                return a.name.compareToIgnoreCase(b.name);
            }
        });
        return out;
    }

    private static long parseDateMillis(String iso) {
        if (iso == null || iso.isEmpty()) return 0;
        String[] patterns = {"yyyy-MM-dd'T'HH:mm'Z'", "yyyy-MM-dd'T'HH:mm:ss'Z'"};
        for (String p : patterns) {
            try {
                SimpleDateFormat f = new SimpleDateFormat(p, Locale.US);
                f.setTimeZone(TimeZone.getTimeZone("UTC"));
                return f.parse(iso).getTime();
            } catch (Exception ignored) {
                // try next pattern
            }
        }
        return 0;
    }
}
