package com.layth.abedscores;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Abed Scores — free, ad-free live soccer scores.
 * Data: ESPN public scoreboard endpoints (unofficial, no API key).
 */
public class MainActivity extends Activity {

    static final int BG = Color.parseColor("#101418");
    static final int PANEL = Color.parseColor("#171E26");
    static final int CHIP = Color.parseColor("#1C2530");
    static final int DIVIDER = Color.parseColor("#232D38");
    static final int TEXT = Color.WHITE;
    static final int MUTED = Color.parseColor("#9AA7B4");
    static final int ACCENT = Color.parseColor("#00C853");
    static final int LIVE = Color.parseColor("#00E676");
    static final int STAR = Color.parseColor("#FFC107");

    private static final int REQ_NOTIFICATIONS = 41;

    private final ExecutorService io = Executors.newFixedThreadPool(2);
    private final Handler main = new Handler(Looper.getMainLooper());

    private int leagueIndex = 0;
    private final Calendar selectedDate = Calendar.getInstance();
    private boolean showTable = false;
    private boolean favouritesOnly = false;
    private Set<String> favIds = new HashSet<>();
    private int requestSeq = 0;
    private boolean resumed = false;

    private final List<Button> tabButtons = new ArrayList<>();
    private Button btnMatches, btnTable, btnFavsOnly;
    private LinearLayout dateRow;
    private LinearLayout toggleRow;
    private TextView dateLabel;
    private ListView listView;
    private ProgressBar progress;
    private LinearLayout messageLayout;
    private TextView messageText;
    private ScoresAdapter adapter;

    private final Runnable autoRefresh = new Runnable() {
        @Override public void run() {
            if (resumed && !showTable && (isToday() || isIraqTab())) {
                load(false);
                main.postDelayed(this, 30000);
            }
        }
    };

    private boolean isIraqTab() {
        return Espn.LEAGUES[leagueIndex].teamId != null;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Favourites.ensureSeeded(this);
        favIds = Favourites.getIds(this);
        buildUi();
        styleTabs();
        styleToggle();
        updateDateLabel();
        load(true);
        // Match alerts: make sure the channel exists and polling is armed.
        Alerts.ensureChannel(this);
        Alerts.schedule(this);
        requestNotificationPermissionIfNeeded();
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        // Favourites may have changed on the favourites screen.
        Set<String> fresh = Favourites.getIds(this);
        if (!fresh.equals(favIds)) {
            favIds = fresh;
            if (favouritesOnly && !showTable) load(false);
            else adapter.notifyDataSetChanged();
        }
        Alerts.schedule(this);
        scheduleAutoRefresh();
    }

    private void requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED
                && Favourites.notificationsEnabled(this)
                && !favIds.isEmpty()) {
            requestPermissions(
                    new String[]{Manifest.permission.POST_NOTIFICATIONS},
                    REQ_NOTIFICATIONS);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_NOTIFICATIONS
                && grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            Alerts.schedule(this);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
        main.removeCallbacks(autoRefresh);
    }

    // ------------------------------------------------------------------ UI

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);

        // Header
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(16), dp(14), dp(12), dp(6));
        TextView dot = text("● ", 18, ACCENT, true);
        TextView title = text("Abed Scores", 21, TEXT, true);
        header.addView(dot);
        header.addView(title);
        View spacer = new View(this);
        header.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
        Button favourites = chipButton("★ Favourites");
        favourites.setTextColor(STAR);
        favourites.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, FavouritesActivity.class));
            }
        });
        header.addView(favourites);
        Button refresh = chipButton("↻");
        refresh.setTextSize(18);
        LinearLayout.LayoutParams refreshLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        refreshLp.setMargins(dp(8), 0, 0, 0);
        refresh.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { load(true); }
        });
        header.addView(refresh, refreshLp);
        root.addView(header);

        // League tabs
        HorizontalScrollView tabScroll = new HorizontalScrollView(this);
        tabScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setPadding(dp(10), dp(6), dp(10), dp(6));
        for (int i = 0; i < Espn.LEAGUES.length; i++) {
            final int idx = i;
            Button b = chipButton(Espn.LEAGUES[i].name);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(dp(3), 0, dp(3), 0);
            b.setLayoutParams(lp);
            b.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (leagueIndex != idx) {
                        leagueIndex = idx;
                        styleTabs();
                        updateChromeVisibility();
                        load(true);
                        scheduleAutoRefresh();
                    }
                }
            });
            tabButtons.add(b);
            tabs.addView(b);
        }
        tabScroll.addView(tabs);
        root.addView(tabScroll);

        // Date navigation
        dateRow = new LinearLayout(this);
        dateRow.setOrientation(LinearLayout.HORIZONTAL);
        dateRow.setGravity(Gravity.CENTER_VERTICAL);
        dateRow.setPadding(dp(12), dp(4), dp(12), dp(4));
        Button prev = chipButton("‹");
        prev.setTextSize(20);
        prev.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { shiftDate(-1); }
        });
        dateLabel = text("", 16, TEXT, true);
        dateLabel.setGravity(Gravity.CENTER);
        Button next = chipButton("›");
        next.setTextSize(20);
        next.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { shiftDate(1); }
        });
        Button today = chipButton("Today");
        today.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                selectedDate.setTimeInMillis(System.currentTimeMillis());
                updateDateLabel();
                load(true);
                scheduleAutoRefresh();
            }
        });
        dateRow.addView(prev);
        dateRow.addView(dateLabel, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        dateRow.addView(next);
        LinearLayout.LayoutParams todayLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        todayLp.setMargins(dp(8), 0, 0, 0);
        dateRow.addView(today, todayLp);
        root.addView(dateRow);

        // Matches / Table toggle
        LinearLayout toggle = new LinearLayout(this);
        toggleRow = toggle;
        toggle.setOrientation(LinearLayout.HORIZONTAL);
        toggle.setPadding(dp(16), dp(6), dp(16), dp(8));
        btnMatches = chipButton("Matches");
        btnTable = chipButton("Table");
        btnFavsOnly = chipButton("★ Only");
        btnMatches.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { setMode(false); }
        });
        btnTable.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { setMode(true); }
        });
        btnFavsOnly.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                favouritesOnly = !favouritesOnly;
                styleToggle();
                if (!showTable) load(true);
            }
        });
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        LinearLayout.LayoutParams halfR = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        halfR.setMargins(dp(8), 0, 0, 0);
        LinearLayout.LayoutParams favLp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 0.8f);
        favLp.setMargins(dp(8), 0, 0, 0);
        toggle.addView(btnMatches, half);
        toggle.addView(btnTable, halfR);
        toggle.addView(btnFavsOnly, favLp);
        root.addView(toggle);

        // Content
        FrameLayout content = new FrameLayout(this);
        adapter = new ScoresAdapter();
        listView = new ListView(this);
        listView.setAdapter(adapter);
        listView.setDivider(new android.graphics.drawable.ColorDrawable(DIVIDER));
        listView.setDividerHeight(1);
        listView.setBackgroundColor(BG);
        content.addView(listView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        progress = new ProgressBar(this);
        FrameLayout.LayoutParams progLp = new FrameLayout.LayoutParams(dp(48), dp(48));
        progLp.gravity = Gravity.CENTER;
        content.addView(progress, progLp);

        messageLayout = new LinearLayout(this);
        messageLayout.setOrientation(LinearLayout.VERTICAL);
        messageLayout.setGravity(Gravity.CENTER);
        messageLayout.setPadding(dp(32), dp(32), dp(32), dp(32));
        messageLayout.setVisibility(View.GONE);
        messageText = text("", 16, MUTED, false);
        messageText.setGravity(Gravity.CENTER);
        messageLayout.addView(messageText);
        Button retry = chipButton("Retry");
        LinearLayout.LayoutParams retryLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        retryLp.setMargins(0, dp(16), 0, 0);
        retry.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { load(true); }
        });
        messageLayout.addView(retry, retryLp);
        FrameLayout.LayoutParams msgLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        content.addView(messageLayout, msgLp);

        root.addView(content, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        TextView footer = text("Live data: ESPN (unofficial)  •  No ads  •  No tracking",
                11, MUTED, false);
        footer.setGravity(Gravity.CENTER);
        footer.setPadding(dp(8), dp(6), dp(8), dp(10));
        root.addView(footer);

        setContentView(root);
    }

    private void setMode(boolean table) {
        if (showTable == table) return;
        showTable = table;
        styleToggle();
        updateChromeVisibility();
        load(true);
        scheduleAutoRefresh();
    }

    /** Iraq tab is a fixtures/results list: no date nav, no table toggle. */
    private void updateChromeVisibility() {
        boolean iraq = isIraqTab();
        dateRow.setVisibility(iraq || showTable ? View.GONE : View.VISIBLE);
        toggleRow.setVisibility(iraq ? View.GONE : View.VISIBLE);
    }

    private void shiftDate(int days) {
        selectedDate.add(Calendar.DAY_OF_MONTH, days);
        updateDateLabel();
        load(true);
        scheduleAutoRefresh();
    }

    private boolean isToday() {
        Calendar now = Calendar.getInstance();
        return now.get(Calendar.YEAR) == selectedDate.get(Calendar.YEAR)
                && now.get(Calendar.DAY_OF_YEAR) == selectedDate.get(Calendar.DAY_OF_YEAR);
    }

    private void updateDateLabel() {
        SimpleDateFormat f = new SimpleDateFormat("EEE d MMM yyyy", Locale.getDefault());
        String label = f.format(selectedDate.getTime());
        if (isToday()) label = "Today • " + label;
        dateLabel.setText(label);
    }

    private void scheduleAutoRefresh() {
        main.removeCallbacks(autoRefresh);
        if (resumed && !showTable && (isToday() || isIraqTab())) {
            main.postDelayed(autoRefresh, 30000);
        }
    }

    // -------------------------------------------------------------- loading

    private void load(final boolean showSpinner) {
        final int seq = ++requestSeq;
        final String leagueCode = Espn.LEAGUES[leagueIndex].code;
        final String teamId = Espn.LEAGUES[leagueIndex].teamId;
        final boolean iraq = teamId != null;
        final boolean table = showTable && !iraq;
        final String dateParam = new SimpleDateFormat("yyyyMMdd", Locale.US)
                .format(selectedDate.getTime());
        if (showSpinner) {
            progress.setVisibility(View.VISIBLE);
            messageLayout.setVisibility(View.GONE);
        }
        io.execute(new Runnable() {
            @Override public void run() {
                try {
                    JSONObject json = Espn.fetchJson(iraq
                            ? Espn.teamScheduleUrl(teamId)
                            : table
                                    ? Espn.standingsUrl(leagueCode)
                                    : Espn.scoreboardUrl(leagueCode, dateParam));
                    final List<Object> items = new ArrayList<>();
                    if (iraq) {
                        List<Espn.Match> all = Espn.parseSchedule(json);
                        List<Espn.Match> upcoming = new ArrayList<>();
                        List<Espn.Match> results = new ArrayList<>();
                        for (Espn.Match m : all) {
                            if ("post".equals(m.state)) results.add(m);
                            else upcoming.add(m);
                        }
                        // Upcoming soonest-first (already chronological);
                        // results most-recent-first.
                        java.util.Collections.reverse(results);
                        if (!upcoming.isEmpty()) {
                            items.add("Upcoming");
                            items.addAll(upcoming);
                        }
                        if (!results.isEmpty()) {
                            items.add("Results");
                            items.addAll(results);
                        }
                    } else if (table) {
                        List<Espn.StandingRow> rows = Espn.parseStandings(json);
                        boolean headerAdded = false;
                        for (Espn.StandingRow row : rows) {
                            if (row.group != null) {
                                items.add(row);
                                items.add(ScoresAdapter.HEADER);
                                headerAdded = true;
                            } else {
                                if (!headerAdded) {
                                    items.add(ScoresAdapter.HEADER);
                                    headerAdded = true;
                                }
                                items.add(row);
                            }
                        }
                    } else {
                        List<Espn.Match> matches = Espn.parseMatches(json);
                        if (favouritesOnly) {
                            List<Espn.Match> filtered = new ArrayList<>();
                            for (Espn.Match m : matches) {
                                if (favIds.contains(m.homeId)
                                        || favIds.contains(m.awayId)) {
                                    filtered.add(m);
                                }
                            }
                            matches = filtered;
                        }
                        items.addAll(matches);
                    }
                    main.post(new Runnable() {
                        @Override public void run() {
                            if (seq != requestSeq) return;
                            progress.setVisibility(View.GONE);
                            if (items.isEmpty()) {
                                adapter.setItems(items);
                                showMessage(iraq
                                        ? "No Iraq matches found."
                                        : table
                                        ? "No table available for this league."
                                        : favouritesOnly
                                                ? (favIds.isEmpty()
                                                        ? "No favourite teams yet.\nTap ★ Favourites above to star your teams."
                                                        : "No matches for your favourite teams\nin this league on this date.")
                                                : "No matches on this date.");
                            } else {
                                messageLayout.setVisibility(View.GONE);
                                listView.setVisibility(View.VISIBLE);
                                adapter.setItems(items);
                            }
                        }
                    });
                } catch (final Exception e) {
                    main.post(new Runnable() {
                        @Override public void run() {
                            if (seq != requestSeq) return;
                            progress.setVisibility(View.GONE);
                            if (showSpinner || adapter.getCount() == 0) {
                                showMessage("Couldn't load "
                                        + (table ? "the table" : "scores")
                                        + ".\nCheck your connection and try again.");
                            }
                            // Silent failure on background auto-refresh: keep old data.
                        }
                    });
                }
            }
        });
    }

    private void showMessage(String msg) {
        messageText.setText(msg);
        messageLayout.setVisibility(View.VISIBLE);
        listView.setVisibility(View.GONE);
    }

    // -------------------------------------------------------------- styling

    private void styleTabs() {
        for (int i = 0; i < tabButtons.size(); i++) {
            styleChip(tabButtons.get(i), i == leagueIndex);
        }
    }

    private void styleToggle() {
        styleChip(btnMatches, !showTable);
        styleChip(btnTable, showTable);
        styleChip(btnFavsOnly, favouritesOnly);
        if (!favouritesOnly) btnFavsOnly.setTextColor(STAR);
    }

    private void styleChip(Button b, boolean selected) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(20));
        bg.setColor(selected ? ACCENT : CHIP);
        b.setBackground(bg);
        b.setTextColor(selected ? Color.BLACK : TEXT);
        b.setTypeface(Typeface.DEFAULT, selected ? Typeface.BOLD : Typeface.NORMAL);
    }

    private Button chipButton(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(14);
        b.setAllCaps(false);
        b.setPadding(dp(16), dp(8), dp(16), dp(8));
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        styleChip(b, false);
        return b;
    }

    TextView text(String s, float sizeSp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sizeSp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return t;
    }

    int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    // -------------------------------------------------------------- adapter

    class ScoresAdapter extends BaseAdapter {
        static final String HEADER = "__header__";
        private static final int TYPE_MATCH = 0;
        private static final int TYPE_STANDING = 1;
        private static final int TYPE_GROUP = 2;
        private static final int TYPE_HEADER = 3;
        private static final int TYPE_SECTION = 4;

        private List<Object> items = new ArrayList<>();

        void setItems(List<Object> newItems) {
            items = newItems;
            notifyDataSetChanged();
        }

        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int pos) { return items.get(pos); }
        @Override public long getItemId(int pos) { return pos; }
        @Override public int getViewTypeCount() { return 5; }

        @Override public int getItemViewType(int pos) {
            Object o = items.get(pos);
            if (o instanceof Espn.Match) return TYPE_MATCH;
            if (HEADER.equals(o)) return TYPE_HEADER;
            if (o instanceof String) return TYPE_SECTION;
            Espn.StandingRow row = (Espn.StandingRow) o;
            return row.group != null ? TYPE_GROUP : TYPE_STANDING;
        }

        @Override public boolean isEnabled(int pos) {
            return items.get(pos) instanceof Espn.Match
                    || items.get(pos) instanceof Espn.StandingRow;
        }

        @Override
        public View getView(int pos, View convertView, ViewGroup parent) {
            int type = getItemViewType(pos);
            Object item = items.get(pos);
            switch (type) {
                case TYPE_MATCH:
                    return matchRow((Espn.Match) item, convertView);
                case TYPE_GROUP:
                    return groupRow((Espn.StandingRow) item, convertView);
                case TYPE_HEADER:
                    return headerRow(convertView);
                case TYPE_SECTION: {
                    TextView t;
                    if (convertView == null) {
                        t = text("", 14, ACCENT, true);
                        t.setBackgroundColor(PANEL);
                        t.setPadding(dp(16), dp(10), dp(16), dp(10));
                    } else {
                        t = (TextView) convertView;
                    }
                    t.setText((String) item);
                    return t;
                }
                default:
                    return standingRow((Espn.StandingRow) item, convertView);
            }
        }

        // ---- match row ----
        private class MatchHolder {
            TextView status, competition, homeName, awayName, homeScore, awayScore;
            ImageView homeLogo, awayLogo;
        }

        private View matchRow(Espn.Match m, View convertView) {
            MatchHolder h;
            if (convertView == null) {
                LinearLayout row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(12), dp(10), dp(12), dp(10));

                h = new MatchHolder();
                h.status = text("", 14, MUTED, true);
                h.status.setGravity(Gravity.CENTER);
                row.addView(h.status, new LinearLayout.LayoutParams(dp(56),
                        ViewGroup.LayoutParams.WRAP_CONTENT));

                LinearLayout teams = new LinearLayout(MainActivity.this);
                teams.setOrientation(LinearLayout.VERTICAL);
                teams.setPadding(dp(8), 0, 0, 0);

                h.competition = text("", 11, MUTED, false);
                h.competition.setSingleLine(true);
                h.competition.setEllipsize(android.text.TextUtils.TruncateAt.END);
                h.competition.setPadding(0, 0, 0, dp(4));
                teams.addView(h.competition);

                LinearLayout homeLine = teamLine();
                h.homeLogo = (ImageView) homeLine.getChildAt(0);
                h.homeName = (TextView) homeLine.getChildAt(1);
                h.homeScore = (TextView) homeLine.getChildAt(2);
                LinearLayout awayLine = teamLine();
                h.awayLogo = (ImageView) awayLine.getChildAt(0);
                h.awayName = (TextView) awayLine.getChildAt(1);
                h.awayScore = (TextView) awayLine.getChildAt(2);

                teams.addView(homeLine);
                View gap = new View(MainActivity.this);
                teams.addView(gap, new LinearLayout.LayoutParams(1, dp(7)));
                teams.addView(awayLine);
                row.addView(teams, new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                row.setTag(h);
                convertView = row;
            } else {
                h = (MatchHolder) convertView.getTag();
            }

            h.status.setText(m.statusText);
            h.status.setTextColor(m.live ? LIVE : MUTED);
            if (m.competition != null && !m.competition.isEmpty()) {
                h.competition.setText(m.competition);
                h.competition.setVisibility(View.VISIBLE);
            } else {
                h.competition.setVisibility(View.GONE);
            }
            boolean finished = "post".equals(m.state);
            styleTeam(h.homeName, h.homeScore, m.homeName, m.homeScore,
                    m.homeWinner, finished && !m.homeWinner,
                    favIds.contains(m.homeId));
            styleTeam(h.awayName, h.awayScore, m.awayName, m.awayScore,
                    m.awayWinner, finished && !m.awayWinner,
                    favIds.contains(m.awayId));
            ImageCache.load(m.homeLogo, h.homeLogo);
            ImageCache.load(m.awayLogo, h.awayLogo);
            return convertView;
        }

        private LinearLayout teamLine() {
            LinearLayout line = new LinearLayout(MainActivity.this);
            line.setOrientation(LinearLayout.HORIZONTAL);
            line.setGravity(Gravity.CENTER_VERTICAL);
            ImageView logo = new ImageView(MainActivity.this);
            logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
            line.addView(logo, new LinearLayout.LayoutParams(dp(24), dp(24)));
            TextView name = text("", 16, TEXT, false);
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            name.setPadding(dp(10), 0, dp(8), 0);
            line.addView(name, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView score = text("", 17, TEXT, true);
            score.setGravity(Gravity.CENTER);
            line.addView(score, new LinearLayout.LayoutParams(dp(40),
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            return line;
        }

        private void styleTeam(TextView name, TextView score, String teamName,
                               String scoreVal, boolean winner, boolean dimmed,
                               boolean favourite) {
            if (favourite) {
                SpannableString s = new SpannableString("★ " + teamName);
                s.setSpan(new ForegroundColorSpan(STAR), 0, 1,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                name.setText(s);
            } else {
                name.setText(teamName);
            }
            name.setTypeface(Typeface.DEFAULT,
                    (winner || favourite) ? Typeface.BOLD : Typeface.NORMAL);
            name.setTextColor(dimmed && !favourite ? MUTED : TEXT);
            if (scoreVal == null || scoreVal.isEmpty()) {
                score.setText("–");
                score.setTextColor(MUTED);
            } else {
                score.setText(scoreVal);
                score.setTextColor(dimmed ? MUTED : TEXT);
            }
        }

        // ---- standings rows ----
        private class StandingHolder {
            TextView rank, team, played, wins, draws, losses, goalDiff, points;
            ImageView logo;
        }

        private LinearLayout standingLayout(boolean header) {
            LinearLayout row = new LinearLayout(MainActivity.this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), dp(header ? 8 : 9), dp(12), dp(header ? 8 : 9));
            if (header) row.setBackgroundColor(PANEL);
            return row;
        }

        private TextView cell(String s, int widthDp, boolean bold, int color, float size) {
            TextView t = text(s, size, color, bold);
            t.setGravity(Gravity.CENTER);
            t.setLayoutParams(new LinearLayout.LayoutParams(dp(widthDp),
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            return t;
        }

        private View headerRow(View convertView) {
            if (convertView != null) return convertView;
            LinearLayout row = standingLayout(true);
            row.addView(cell("#", 30, true, MUTED, 12));
            View logoSpace = new View(MainActivity.this);
            logoSpace.setLayoutParams(new LinearLayout.LayoutParams(dp(22), 1));
            row.addView(logoSpace);
            TextView team = text("Team", 12, MUTED, true);
            team.setPadding(dp(8), 0, 0, 0);
            row.addView(team, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(cell("P", 32, true, MUTED, 12));
            row.addView(cell("W", 32, true, MUTED, 12));
            row.addView(cell("D", 32, true, MUTED, 12));
            row.addView(cell("L", 32, true, MUTED, 12));
            row.addView(cell("GD", 42, true, MUTED, 12));
            row.addView(cell("Pts", 40, true, MUTED, 12));
            return row;
        }

        private View groupRow(Espn.StandingRow row, View convertView) {
            TextView t;
            if (convertView == null) {
                t = text("", 14, ACCENT, true);
                t.setBackgroundColor(PANEL);
                t.setPadding(dp(16), dp(10), dp(16), dp(10));
            } else {
                t = (TextView) convertView;
            }
            t.setText(row.group);
            return t;
        }

        private View standingRow(Espn.StandingRow r, View convertView) {
            StandingHolder h;
            if (convertView == null) {
                LinearLayout row = standingLayout(false);
                h = new StandingHolder();
                h.rank = cell("", 30, true, MUTED, 14);
                row.addView(h.rank);
                h.logo = new ImageView(MainActivity.this);
                h.logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
                row.addView(h.logo, new LinearLayout.LayoutParams(dp(22), dp(22)));
                h.team = text("", 15, TEXT, false);
                h.team.setSingleLine(true);
                h.team.setEllipsize(android.text.TextUtils.TruncateAt.END);
                h.team.setPadding(dp(8), 0, dp(4), 0);
                row.addView(h.team, new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                h.played = cell("", 32, false, MUTED, 14);
                h.wins = cell("", 32, false, MUTED, 14);
                h.draws = cell("", 32, false, MUTED, 14);
                h.losses = cell("", 32, false, MUTED, 14);
                h.goalDiff = cell("", 42, false, MUTED, 14);
                h.points = cell("", 40, true, TEXT, 15);
                row.addView(h.played);
                row.addView(h.wins);
                row.addView(h.draws);
                row.addView(h.losses);
                row.addView(h.goalDiff);
                row.addView(h.points);
                row.setTag(h);
                convertView = row;
            } else {
                h = (StandingHolder) convertView.getTag();
            }
            h.rank.setText(nz(r.rank));
            h.team.setText(nz(r.team));
            h.played.setText(nz(r.played));
            h.wins.setText(nz(r.wins));
            h.draws.setText(nz(r.draws));
            h.losses.setText(nz(r.losses));
            h.goalDiff.setText(nz(r.goalDiff));
            h.points.setText(nz(r.points));
            ImageCache.load(r.logo, h.logo);
            return convertView;
        }

        private String nz(String s) { return s == null ? "" : s; }
    }
}
