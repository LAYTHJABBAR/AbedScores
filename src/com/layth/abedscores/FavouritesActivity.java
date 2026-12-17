package com.layth.abedscores;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Pick favourite teams from all 10 leagues. Tap a team to star/unstar it.
 * Favourites get goal/kickoff/half-time/full-time notifications (see Alerts).
 */
public class FavouritesActivity extends Activity {

    private static final int REQ_NOTIFICATIONS = 42;

    private final ExecutorService io = Executors.newFixedThreadPool(5);
    private final Handler main = new Handler(Looper.getMainLooper());

    private List<Espn.Team> allTeams = new ArrayList<>();
    private Set<String> favIds;
    private TeamsAdapter adapter;
    private ListView listView;
    private ProgressBar progress;
    private TextView messageText;
    private Button retryButton;
    private TextView countLabel;
    private Switch notifSwitch;
    private TextView permissionNote;
    private Button permissionButton;
    private EditText searchBox;
    private String filter = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Favourites.ensureSeeded(this);
        favIds = Favourites.getIds(this);
        buildUi();
        loadTeams();
    }

    @Override
    protected void onResume() {
        super.onResume();
        favIds = Favourites.getIds(this);
        updateCount();
        updatePermissionUi();
        if (adapter != null) adapter.notifyDataSetChanged();
    }

    // ------------------------------------------------------------------ UI

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(MainActivity.BG);

        // Header
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(12), dp(14), dp(16), dp(6));
        Button back = chipButton("‹ Back");
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        header.addView(back);
        TextView title = text("Favourite teams", 20, MainActivity.TEXT, true);
        title.setPadding(dp(14), 0, 0, 0);
        header.addView(title);
        root.addView(header);

        countLabel = text("", 13, MainActivity.MUTED, false);
        countLabel.setPadding(dp(16), dp(2), dp(16), dp(8));
        root.addView(countLabel);

        // Notifications toggle
        LinearLayout notifRow = new LinearLayout(this);
        notifRow.setOrientation(LinearLayout.HORIZONTAL);
        notifRow.setGravity(Gravity.CENTER_VERTICAL);
        notifRow.setBackgroundColor(MainActivity.PANEL);
        notifRow.setPadding(dp(16), dp(10), dp(16), dp(10));
        LinearLayout notifTexts = new LinearLayout(this);
        notifTexts.setOrientation(LinearLayout.VERTICAL);
        notifTexts.addView(text("Goal notifications", 16, MainActivity.TEXT, true));
        notifTexts.addView(text("Goals, kickoff, half-time & full-time for your teams",
                12, MainActivity.MUTED, false));
        notifRow.addView(notifTexts, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        notifSwitch = new Switch(this);
        notifSwitch.setChecked(Favourites.notificationsEnabled(this));
        notifSwitch.setOnCheckedChangeListener(
                new android.widget.CompoundButton.OnCheckedChangeListener() {
                    @Override public void onCheckedChanged(
                            android.widget.CompoundButton b, boolean checked) {
                        Favourites.setNotificationsEnabled(FavouritesActivity.this, checked);
                        if (checked) {
                            Alerts.schedule(FavouritesActivity.this);
                            requestNotificationPermissionIfNeeded();
                        } else {
                            Alerts.cancel(FavouritesActivity.this);
                        }
                        updatePermissionUi();
                    }
                });
        notifRow.addView(notifSwitch);
        root.addView(notifRow);

        // Permission note (Android 13+)
        LinearLayout permRow = new LinearLayout(this);
        permRow.setOrientation(LinearLayout.HORIZONTAL);
        permRow.setGravity(Gravity.CENTER_VERTICAL);
        permRow.setPadding(dp(16), dp(8), dp(16), dp(4));
        permissionNote = text("", 13, Color.parseColor("#FFB300"), false);
        permRow.addView(permissionNote, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        permissionButton = chipButton("Allow");
        permissionButton.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { requestNotificationPermission(); }
        });
        permRow.addView(permissionButton);
        root.addView(permRow);

        // League-wide goal alerts (opt-in per league, default off)
        TextView leagueLabel = text("League goal alerts", 15, MainActivity.TEXT, true);
        leagueLabel.setPadding(dp(16), dp(10), dp(16), 0);
        root.addView(leagueLabel);
        TextView leagueNote = text(
                "Notify on every goal in the league, not just your teams. Off by default.",
                12, MainActivity.MUTED, false);
        leagueNote.setPadding(dp(16), dp(2), dp(16), dp(6));
        root.addView(leagueNote);
        HorizontalScrollView leagueScroll = new HorizontalScrollView(this);
        leagueScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout leagueChips = new LinearLayout(this);
        leagueChips.setOrientation(LinearLayout.HORIZONTAL);
        leagueChips.setPadding(dp(13), dp(2), dp(13), dp(6));
        for (final Espn.League league : Espn.LEAGUES) {
            if (league.teamId != null) continue; // Iraq is a team, below
            final Button chip = chipButton(league.name);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(dp(3), 0, dp(3), 0);
            chip.setLayoutParams(lp);
            styleLeagueChip(chip, Favourites.isAlertLeague(this, league.code));
            chip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    boolean nowOn = Favourites.toggleAlertLeague(
                            FavouritesActivity.this, league.code);
                    styleLeagueChip(chip, nowOn);
                    Toast.makeText(FavouritesActivity.this, nowOn
                                    ? "Goal alerts on for all " + league.name + " matches"
                                    : "Goal alerts off for " + league.name,
                            Toast.LENGTH_SHORT).show();
                    Alerts.schedule(FavouritesActivity.this);
                    if (nowOn) requestNotificationPermissionIfNeeded();
                    updatePermissionUi();
                }
            });
            leagueChips.addView(chip);
        }
        leagueScroll.addView(leagueChips);
        root.addView(leagueScroll);

        // Search
        searchBox = new EditText(this);
        searchBox.setHint("Search teams…");
        searchBox.setHintTextColor(MainActivity.MUTED);
        searchBox.setTextColor(MainActivity.TEXT);
        searchBox.setSingleLine(true);
        GradientDrawable searchBg = new GradientDrawable();
        searchBg.setCornerRadius(dp(12));
        searchBg.setColor(MainActivity.CHIP);
        searchBox.setBackground(searchBg);
        searchBox.setPadding(dp(16), dp(12), dp(16), dp(12));
        LinearLayout.LayoutParams searchLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        searchLp.setMargins(dp(16), dp(8), dp(16), dp(8));
        searchBox.setLayoutParams(searchLp);
        searchBox.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                filter = s.toString().trim().toLowerCase();
                refreshList();
            }
        });
        root.addView(searchBox);

        // List + states
        FrameLayout content = new FrameLayout(this);
        adapter = new TeamsAdapter();
        listView = new ListView(this);
        listView.setAdapter(adapter);
        listView.setDivider(new ColorDrawable(MainActivity.DIVIDER));
        listView.setDividerHeight(1);
        listView.setBackgroundColor(MainActivity.BG);
        content.addView(listView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        progress = new ProgressBar(this);
        FrameLayout.LayoutParams progLp = new FrameLayout.LayoutParams(dp(48), dp(48));
        progLp.gravity = Gravity.CENTER;
        content.addView(progress, progLp);

        LinearLayout messageLayout = new LinearLayout(this);
        messageLayout.setOrientation(LinearLayout.VERTICAL);
        messageLayout.setGravity(Gravity.CENTER);
        messageLayout.setPadding(dp(32), dp(32), dp(32), dp(32));
        messageText = text("", 15, MainActivity.MUTED, false);
        messageText.setGravity(Gravity.CENTER);
        messageLayout.addView(messageText);
        retryButton = chipButton("Retry");
        LinearLayout.LayoutParams retryLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        retryLp.setMargins(0, dp(16), 0, 0);
        retryButton.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { loadTeams(); }
        });
        messageLayout.addView(retryButton, retryLp);
        content.addView(messageLayout, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        messageLayout.setTag("message");
        this.messageLayout = messageLayout;

        root.addView(content, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);
        updateCount();
        updatePermissionUi();
    }

    private LinearLayout messageLayout;

    private void updateCount() {
        int n = favIds == null ? 0 : favIds.size();
        countLabel.setText(n == 0
                ? "No favourites yet — tap a team below to star it and get goal alerts."
                : n + (n == 1 ? " favourite team" : " favourite teams")
                        + " — tap a team to star or unstar it.");
    }

    // ----------------------------------------------------------- permission

    private boolean hasNotificationPermission() {
        if (Build.VERSION.SDK_INT < 33) return true;
        return checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(
                    new String[]{Manifest.permission.POST_NOTIFICATIONS},
                    REQ_NOTIFICATIONS);
        }
    }

    private void requestNotificationPermissionIfNeeded() {
        if (!hasNotificationPermission()
                && Favourites.notificationsEnabled(this)
                && Favourites.hasAnythingToWatch(this)) {
            requestNotificationPermission();
        }
    }

    private void styleLeagueChip(Button chip, boolean on) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(20));
        bg.setColor(on ? MainActivity.ACCENT : MainActivity.CHIP);
        chip.setBackground(bg);
        chip.setTextColor(on ? Color.BLACK : MainActivity.TEXT);
        chip.setTypeface(Typeface.DEFAULT, on ? Typeface.BOLD : Typeface.NORMAL);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_NOTIFICATIONS) {
            updatePermissionUi();
            if (hasNotificationPermission()) {
                Alerts.schedule(this);
                Toast.makeText(this, "Goal notifications on", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this,
                        "Notifications are off — enable them in Android Settings > Apps > Abed Scores",
                        Toast.LENGTH_LONG).show();
            }
        }
    }

    private void updatePermissionUi() {
        boolean show = Favourites.notificationsEnabled(this)
                && !hasNotificationPermission();
        permissionNote.setText(show
                ? "Android needs your permission to show goal alerts."
                : "");
        permissionNote.setVisibility(show ? View.VISIBLE : View.GONE);
        permissionButton.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    // -------------------------------------------------------------- loading

    private void loadTeams() {
        progress.setVisibility(View.VISIBLE);
        messageLayout.setVisibility(View.GONE);
        io.execute(new Runnable() {
            @Override public void run() {
                // Club leagues only (Iraq is pinned separately in the list).
                final List<Espn.League> clubLeagues = new ArrayList<>();
                for (Espn.League l : Espn.LEAGUES) {
                    if (l.teamId == null) clubLeagues.add(l);
                }
                final List<List<Espn.Team>> perLeague = new ArrayList<>();
                for (int i = 0; i < clubLeagues.size(); i++) perLeague.add(null);
                final CountDownLatch latch = new CountDownLatch(clubLeagues.size());
                for (int i = 0; i < clubLeagues.size(); i++) {
                    final int idx = i;
                    final Espn.League league = clubLeagues.get(i);
                    io.execute(new Runnable() {
                        @Override public void run() {
                            try {
                                JSONObject json = Espn.fetchJson(
                                        Espn.standingsUrl(league.code));
                                perLeague.set(idx, Espn.parseTeams(json, league.code));
                            } catch (Exception e) {
                                perLeague.set(idx, new ArrayList<Espn.Team>());
                            } finally {
                                latch.countDown();
                            }
                        }
                    });
                }
                try {
                    latch.await();
                } catch (InterruptedException ignored) {
                }
                final List<Espn.Team> teams = new ArrayList<>();
                for (List<Espn.Team> l : perLeague) {
                    if (l != null) teams.addAll(l);
                }
                main.post(new Runnable() {
                    @Override public void run() {
                        progress.setVisibility(View.GONE);
                        allTeams = teams;
                        if (teams.isEmpty()) {
                            messageText.setText(
                                    "Couldn't load teams.\nCheck your connection and try again.");
                            retryButton.setVisibility(View.VISIBLE);
                            messageLayout.setVisibility(View.VISIBLE);
                            listView.setVisibility(View.GONE);
                        } else {
                            refreshList();
                        }
                    }
                });
            }
        });
    }

    private Espn.Team iraqTeam() {
        Espn.Team t = new Espn.Team();
        t.id = Espn.IRAQ_TEAM_ID;
        t.name = "Iraq";
        t.logo = Espn.IRAQ_LOGO;
        t.leagueCode = Espn.IRAQ_CODE;
        t.leagueName = "Iraq national team";
        return t;
    }

    private void refreshList() {
        List<Object> items = new ArrayList<>();
        // Iraq national team pinned at the top.
        if (filter.isEmpty() || "iraq".contains(filter)
                || "iraq national team".contains(filter)) {
            items.add("National team");
            items.add(iraqTeam());
        }
        String currentLeague = null;
        for (Espn.Team t : allTeams) {
            if (!filter.isEmpty()
                    && !t.name.toLowerCase().contains(filter)
                    && !t.leagueName.toLowerCase().contains(filter)) {
                continue;
            }
            if (!t.leagueCode.equals(currentLeague)) {
                currentLeague = t.leagueCode;
                items.add(t.leagueName);
            }
            items.add(t);
        }
        adapter.setItems(items);
        if (items.isEmpty() && !allTeams.isEmpty()) {
            messageText.setText("No teams match \"" + filter + "\".");
            retryButton.setVisibility(View.GONE);
            messageLayout.setVisibility(View.VISIBLE);
            listView.setVisibility(View.GONE);
        } else {
            messageLayout.setVisibility(View.GONE);
            listView.setVisibility(View.VISIBLE);
        }
    }

    private void onTeamTapped(Espn.Team team) {
        boolean nowFav = Favourites.toggle(this, team);
        favIds = Favourites.getIds(this);
        updateCount();
        adapter.notifyDataSetChanged();
        Toast.makeText(this, nowFav
                        ? "★ " + team.name + " added to favourites"
                        : team.name + " removed from favourites",
                Toast.LENGTH_SHORT).show();
        // (Re)arm or cancel background polling to match the new favourites.
        Alerts.schedule(this);
        if (nowFav) requestNotificationPermissionIfNeeded();
        updatePermissionUi();
    }

    // -------------------------------------------------------------- helpers

    private Button chipButton(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(14);
        b.setAllCaps(false);
        b.setPadding(dp(16), dp(8), dp(16), dp(8));
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(20));
        bg.setColor(MainActivity.CHIP);
        b.setBackground(bg);
        b.setTextColor(MainActivity.TEXT);
        return b;
    }

    private TextView text(String s, float sizeSp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sizeSp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return t;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    // -------------------------------------------------------------- adapter

    class TeamsAdapter extends BaseAdapter {
        private List<Object> items = new ArrayList<>();

        void setItems(List<Object> newItems) {
            items = newItems;
            notifyDataSetChanged();
        }

        @Override public int getCount() { return items.size(); }
        @Override public Object getItem(int pos) { return items.get(pos); }
        @Override public long getItemId(int pos) { return pos; }
        @Override public int getViewTypeCount() { return 2; }
        @Override public int getItemViewType(int pos) {
            return items.get(pos) instanceof String ? 0 : 1;
        }
        @Override public boolean isEnabled(int pos) {
            return items.get(pos) instanceof Espn.Team;
        }

        private class Holder {
            ImageView logo;
            TextView name, league, star;
        }

        @Override
        public View getView(int pos, View convertView, ViewGroup parent) {
            Object item = items.get(pos);
            if (item instanceof String) {
                TextView t;
                if (convertView == null) {
                    t = text("", 14, MainActivity.ACCENT, true);
                    t.setBackgroundColor(MainActivity.PANEL);
                    t.setPadding(dp(16), dp(10), dp(16), dp(10));
                } else {
                    t = (TextView) convertView;
                }
                t.setText((String) item);
                return t;
            }
            final Espn.Team team = (Espn.Team) item;
            Holder h;
            if (convertView == null) {
                LinearLayout row = new LinearLayout(FavouritesActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(16), dp(10), dp(16), dp(10));
                h = new Holder();
                h.logo = new ImageView(FavouritesActivity.this);
                h.logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
                row.addView(h.logo, new LinearLayout.LayoutParams(dp(30), dp(30)));
                LinearLayout texts = new LinearLayout(FavouritesActivity.this);
                texts.setOrientation(LinearLayout.VERTICAL);
                texts.setPadding(dp(12), 0, dp(8), 0);
                h.name = text("", 16, MainActivity.TEXT, false);
                h.name.setSingleLine(true);
                h.name.setEllipsize(android.text.TextUtils.TruncateAt.END);
                h.league = text("", 12, MainActivity.MUTED, false);
                texts.addView(h.name);
                texts.addView(h.league);
                row.addView(texts, new LinearLayout.LayoutParams(0,
                        ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                h.star = text("", 24, MainActivity.MUTED, false);
                h.star.setGravity(Gravity.CENTER);
                row.addView(h.star, new LinearLayout.LayoutParams(dp(44),
                        ViewGroup.LayoutParams.WRAP_CONTENT));
                row.setTag(h);
                convertView = row;
            } else {
                h = (Holder) convertView.getTag();
            }
            boolean fav = favIds.contains(team.id);
            h.name.setText(team.name);
            h.name.setTypeface(Typeface.DEFAULT, fav ? Typeface.BOLD : Typeface.NORMAL);
            h.league.setText(team.leagueName);
            h.star.setText(fav ? "★" : "☆");
            h.star.setTextColor(fav ? Color.parseColor("#FFC107") : MainActivity.MUTED);
            ImageCache.load(team.logo, h.logo);
            convertView.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { onTeamTapped(team); }
            });
            return convertView;
        }
    }
}
