package app.ninetail.browser;

import androidx.activity.ComponentActivity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.BroadcastReceiver;
import android.content.IntentFilter;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;
import org.mozilla.geckoview.GeckoRuntime;
import org.mozilla.geckoview.GeckoSession;
import org.mozilla.geckoview.GeckoView;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class BrowserActivity extends ComponentActivity {
    private static final int BG = Color.rgb(13, 17, 27);
    private static final int PANEL = Color.rgb(25, 32, 46);
    private static final int PANEL_ALT = Color.rgb(35, 46, 65);
    private static final int TEXT = Color.rgb(244, 247, 252);
    private static final int MUTED = Color.rgb(157, 173, 196);
    private static final int BLUE = Color.rgb(116, 169, 235);
    private static final String PREFS = "nine_tail_catalogue";
    private static final String CACHE_KEY = "csv_sheet2_v2";
    private static final String BOOKMARKS_KEY = "bookmarks_v1";
    private static final String HISTORY_KEY = "history_v1";
    private static final String SHEET_CSV =
        "https://docs.google.com/spreadsheets/d/1VLCJE_YxSQlPbjQojaFTy1ZzrmpitetsAXDgTUpbHzs/gviz/tq?tqx=out:csv&sheet=Sheet2";

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final List<Site> mangaSites = new ArrayList<>();
    private final List<Site> animeSites = new ArrayList<>();
    private final List<BrowserTab> tabs = new ArrayList<>();

    private static final class BrowserTab {
        final GeckoSession session;
        String url = "about:blank";
        BrowserTab(GeckoSession session) { this.session = session; }
    }
    private BrowserTab activeTab;

    private GeckoRuntime runtime;
    private GeckoSession session;
    private GeckoView browser;
    private EditText address;
    private FrameLayout content;
    private LinearLayout root;
    private TextView catalogueStatus;
    private String activeCategory = "Manga";
    private String currentScreen = "home";
    private boolean canGoBack;
    private boolean canGoForward;
    private boolean webContentFullscreen;
    private int previousRequestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
    private boolean fullscreenOrientationSaved;
    private boolean musicPanelExpanded;
    private VeluneMusicPanelView musicPanel;
    private final BroadcastReceiver musicStateReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (musicPanel == null || intent == null) return;
            String title = intent.getStringExtra(app.ninetail.browser.music.NineTailMusicService.EXTRA_TITLE);
            if (title != null && !title.isEmpty()) {
                musicPanel.updateCurrentTrack(new VeluneTrack(
                    intent.getStringExtra(app.ninetail.browser.music.NineTailMusicService.EXTRA_TRACK_ID),
                    title,
                    intent.getStringExtra(app.ninetail.browser.music.NineTailMusicService.EXTRA_ARTIST),
                    intent.getStringExtra(app.ninetail.browser.music.NineTailMusicService.EXTRA_ARTWORK),
                    "SONG"
                ));
            }
            musicPanel.updatePlaying(intent.getBooleanExtra(app.ninetail.browser.music.NineTailMusicService.EXTRA_IS_PLAYING, false));
            musicPanel.updatePlaybackPending(intent.getBooleanExtra(app.ninetail.browser.music.NineTailMusicService.EXTRA_PENDING, false));
            String error = intent.getStringExtra(app.ninetail.browser.music.NineTailMusicService.EXTRA_ERROR);
            if (error != null && !error.isEmpty()) musicPanel.updatePlaybackError(error);
        }
    };
    private List<VeluneMusicSearch.Item> lastMusicResults = new ArrayList<>();
    private static final String MUSIC_PREFS = "nine_tail_music";
    private static final String LIKED_KEY = "liked_tracks_v1";
    private static final String PLAYLISTS_KEY = "playlists_v1";
    private float musicDownX, musicDownY, musicStartX, musicStartY;
    private boolean musicDragging;
    private static final int LEGACY_FULLSCREEN_FLAGS =
        View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION |
        View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN |
        View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE;

    private static final class Site {
        final String name;
        final String url;
        Site(String name, String url) {
            this.name = name;
            this.url = url;
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        IntentFilter filter = new IntentFilter(app.ninetail.browser.music.NineTailMusicService.ACTION_STATE_CHANGED);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(musicStateReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(musicStateReceiver, filter);
    }

    @Override
    protected void onStop() {
        try { unregisterReceiver(musicStateReceiver); } catch (IllegalArgumentException ignored) { }
        super.onStop();
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        if (Build.VERSION.SDK_INT >= 29) {
            getWindow().setNavigationBarContrastEnforced(false);
        }
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
        }

        runtime = GeckoRuntime.create(this);
        activeTab = createTab();
        tabs.add(activeTab);
        session = activeTab.session;
        browser = new GeckoView(this);
        browser.setSession(session);

        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        content = new FrameLayout(this);
        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
        applySafeInsets();

        Intent intent = getIntent();
        Uri incoming = intent == null ? null : intent.getData();
        if (incoming != null && ("http".equals(incoming.getScheme()) || "https".equals(incoming.getScheme()))) {
            showBrowser(incoming.toString());
        } else {
            showHome();
        }
        loadCatalogue();
    }

    private void applyVideoFullscreen(boolean enabled) {
        if (enabled) {
            if (!fullscreenOrientationSaved) {
                previousRequestedOrientation = getRequestedOrientation();
                fullscreenOrientationSaved = true;
            }
            setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
            if (Build.VERSION.SDK_INT >= 30) {
                android.view.WindowInsetsController controller = getWindow().getInsetsController();
                if (controller != null) {
                    controller.setSystemBarsBehavior(android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                    controller.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                }
            } else {
                getWindow().getDecorView().setSystemUiVisibility(LEGACY_FULLSCREEN_FLAGS);
            }
        } else {
            if (fullscreenOrientationSaved) {
                setRequestedOrientation(previousRequestedOrientation);
                fullscreenOrientationSaved = false;
            }
            if (Build.VERSION.SDK_INT >= 30) {
                android.view.WindowInsetsController controller = getWindow().getInsetsController();
                if (controller != null) controller.show(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
            } else {
                getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
            }
            getWindow().getDecorView().requestApplyInsets();
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && webContentFullscreen) applyVideoFullscreen(true);
    }

    // Apply system insets once at the root: content never sits underneath the status or nav bars.
    private void applySafeInsets() {
        if (Build.VERSION.SDK_INT < 30) return;
        getWindow().getDecorView().setOnApplyWindowInsetsListener((view, insets) -> {
            android.graphics.Insets bars = insets.getInsets(
                WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars() | WindowInsets.Type.displayCutout()
            );
            android.graphics.Insets ime = insets.getInsets(WindowInsets.Type.ime());
            int bottom = Math.max(bars.bottom, ime.bottom);
            root.setPadding(bars.left, bars.top, bars.right, bottom);
            return insets;
        });
        getWindow().getDecorView().requestApplyInsets();
    }

    private void showHome() {
        currentScreen = "home";
        content.removeAllViews();
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout page = column();
        page.setPadding(dp(20), dp(14), dp(20), dp(24));

        LinearLayout header = row();
        LinearLayout brandGroup = row();
        TextView mark = text("狐", 21, BLUE, true);
        mark.setGravity(Gravity.CENTER);
        mark.setBackground(round(PANEL_ALT, 14));
        LinearLayout.LayoutParams markParams = new LinearLayout.LayoutParams(dp(42), dp(42));
        brandGroup.addView(mark, markParams);
        TextView brand = text("9tail", 23, TEXT, true);
        LinearLayout.LayoutParams brandParams = new LinearLayout.LayoutParams(-2, dp(42));
        brandParams.leftMargin = dp(11);
        brandGroup.addView(brand, brandParams);
        header.addView(brandGroup, new LinearLayout.LayoutParams(0, -2, 1));
        Button refresh = smallButton("Refresh");
        refresh.setOnClickListener(v -> loadCatalogue());
        header.addView(refresh);
        page.addView(header);

        LinearLayout quickActions = row();
        LinearLayout.LayoutParams quickParams = new LinearLayout.LayoutParams(-1, dp(44));
        quickParams.topMargin = dp(18);
        Button bookmarksButton = smallButton("☆  Bookmarks");
        bookmarksButton.setOnClickListener(v -> showSavedItems("Bookmarks"));
        quickActions.addView(bookmarksButton, new LinearLayout.LayoutParams(0, -1, 1));
        View quickGap = new View(this);
        quickActions.addView(quickGap, new LinearLayout.LayoutParams(dp(9), 1));
        Button historyButton = smallButton("◷  History");
        historyButton.setOnClickListener(v -> showSavedItems("History"));
        quickActions.addView(historyButton, new LinearLayout.LayoutParams(0, -1, 1));
        page.addView(quickActions, quickParams);

        TextView eyebrow = text("YOUR ANIME & MANGA DESTINATION", 10, BLUE, true);
        eyebrow.setLetterSpacing(0.12f);
        LinearLayout.LayoutParams eyeParams = new LinearLayout.LayoutParams(-1, -2);
        eyeParams.topMargin = dp(34);
        page.addView(eyebrow, eyeParams);

        TextView headline = text("Explore your world.", 29, TEXT, true);
        LinearLayout.LayoutParams headParams = new LinearLayout.LayoutParams(-1, -2);
        headParams.topMargin = dp(7);
        page.addView(headline, headParams);
        TextView subtitle = text("Pick a collection and visit your favourite sites.", 14, MUTED, false);
        LinearLayout.LayoutParams subParams = new LinearLayout.LayoutParams(-1, -2);
        subParams.topMargin = dp(7);
        page.addView(subtitle, subParams);

        EditText homeSearch = new EditText(this);
        homeSearch.setSingleLine(true);
        homeSearch.setTextSize(14);
        homeSearch.setTextColor(TEXT);
        homeSearch.setHintTextColor(MUTED);
        homeSearch.setHint("Search the web or enter an address");
        homeSearch.setPadding(dp(15), 0, dp(15), 0);
        homeSearch.setBackground(round(PANEL, 16));
        homeSearch.setImeOptions(EditorInfo.IME_ACTION_GO);
        LinearLayout.LayoutParams homeSearchParams = new LinearLayout.LayoutParams(-1, dp(50));
        homeSearchParams.topMargin = dp(20);
        page.addView(homeSearch, homeSearchParams);
        homeSearch.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) {
                showBrowser(normalizeUrl(homeSearch.getText().toString()));
                return true;
            }
            return false;
        });

        LinearLayout categories = row();
        LinearLayout.LayoutParams catParams = new LinearLayout.LayoutParams(-1, dp(154));
        catParams.topMargin = dp(25);
        categories.addView(categoryCard("MANGA", "Read manga, manhwa\nand manhua", "冊", BLUE, true),
            new LinearLayout.LayoutParams(0, -1, 1));
        View spacer = new View(this);
        categories.addView(spacer, new LinearLayout.LayoutParams(dp(12), 1));
        categories.addView(categoryCard("ANIME", "Explore anime\nwebsites", "▶", Color.rgb(205, 157, 238), false),
            new LinearLayout.LayoutParams(0, -1, 1));
        page.addView(categories, catParams);

        LinearLayout section = row();
        LinearLayout.LayoutParams sectionParams = new LinearLayout.LayoutParams(-1, -2);
        sectionParams.topMargin = dp(30);
        section.addView(text("Your websites", 18, TEXT, true), new LinearLayout.LayoutParams(0, -2, 1));
        section.addView(text("FROM YOUR SHEET", 9, MUTED, true));
        page.addView(section, sectionParams);

        catalogueStatus = text("Loading catalogue…", 12, MUTED, false);
        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(-1, -2);
        statusParams.topMargin = dp(10);
        page.addView(catalogueStatus, statusParams);

        page.addView(previewSection("Manga", mangaSites));
        page.addView(previewSection("Anime", animeSites));
        TextView footer = text("9TAIL  ·  BROWSE YOUR WAY", 10, MUTED, true);
        footer.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams footerParams = new LinearLayout.LayoutParams(-1, -2);
        footerParams.topMargin = dp(28);
        page.addView(footer, footerParams);

        scroll.addView(page);
        content.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        attachMusicBall();
    }

    private View categoryCard(String title, String description, String symbol, int accent, boolean manga) {
        LinearLayout card = column();
        card.setPadding(dp(15), dp(15), dp(13), dp(13));
        card.setBackground(round(manga ? Color.rgb(31, 49, 73) : Color.rgb(54, 39, 68), 22));
        TextView icon = text(symbol, 25, accent, true);
        card.addView(icon);
        TextView name = text(title, 14, TEXT, true);
        LinearLayout.LayoutParams nameParams = new LinearLayout.LayoutParams(-1, -2);
        nameParams.topMargin = dp(12);
        card.addView(name, nameParams);
        TextView desc = text(description, 11, MUTED, false);
        LinearLayout.LayoutParams descParams = new LinearLayout.LayoutParams(-1, -2);
        descParams.topMargin = dp(5);
        card.addView(desc, descParams);
        card.setOnClickListener(v -> showCategory(manga ? "Manga" : "Anime"));
        return card;
    }

    private View previewSection(String category, List<Site> sites) {
        LinearLayout block = column();
        LinearLayout.LayoutParams blockParams = new LinearLayout.LayoutParams(-1, -2);
        blockParams.topMargin = dp(17);
        TextView title = text(category, 14, TEXT, true);
        block.addView(title);
        if (sites.isEmpty()) {
            TextView empty = text("Open " + category + " to view its website list.", 12, MUTED, false);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
            p.topMargin = dp(7);
            block.addView(empty, p);
        } else {
            int count = Math.min(2, sites.size());
            for (int i = 0; i < count; i++) block.addView(siteRow(sites.get(i)));
        }
        return block;
    }

    private void showCategory(String category) {
        currentScreen = "category";
        activeCategory = category;
        content.removeAllViews();
        ScrollView scroll = new ScrollView(this);
        LinearLayout page = column();
        page.setPadding(dp(18), dp(14), dp(18), dp(24));

        LinearLayout header = row();
        Button back = smallButton("‹  Home");
        back.setOnClickListener(v -> showHome());
        header.addView(back);
        TextView title = text(category, 21, TEXT, true);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(0, dp(42), 1);
        titleParams.leftMargin = dp(12);
        title.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(title, titleParams);
        page.addView(header);

        TextView intro = text(category.equals("Manga")
            ? "Choose a place to read manga, manhwa or manhua."
            : "Choose a website to explore anime.", 13, MUTED, false);
        LinearLayout.LayoutParams introParams = new LinearLayout.LayoutParams(-1, -2);
        introParams.topMargin = dp(12);
        page.addView(intro, introParams);

        EditText search = new EditText(this);
        search.setSingleLine(true);
        search.setTextSize(14);
        search.setTextColor(TEXT);
        search.setHintTextColor(MUTED);
        search.setHint("Search websites");
        search.setPadding(dp(15), 0, dp(15), 0);
        search.setBackground(round(PANEL, 15));
        search.setCompoundDrawablePadding(dp(8));
        LinearLayout.LayoutParams searchParams = new LinearLayout.LayoutParams(-1, dp(48));
        searchParams.topMargin = dp(20);
        page.addView(search, searchParams);

        LinearLayout results = column();
        LinearLayout.LayoutParams resultsParams = new LinearLayout.LayoutParams(-1, -2);
        resultsParams.topMargin = dp(15);
        page.addView(results, resultsParams);
        List<Site> source = category.equals("Manga") ? mangaSites : animeSites;
        renderSites(results, source, "");
        search.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                renderSites(results, source, s.toString());
            }
            @Override public void afterTextChanged(android.text.Editable e) { }
        });
        scroll.addView(page);
        content.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        attachMusicBall();
    }

    private void renderSites(LinearLayout target, List<Site> sites, String query) {
        target.removeAllViews();
        String needle = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        int shown = 0;
        for (Site site : new ArrayList<>(sites)) {
            if (!site.name.toLowerCase(Locale.ROOT).contains(needle) &&
                !site.url.toLowerCase(Locale.ROOT).contains(needle)) continue;
            target.addView(siteRow(site));
            shown++;
        }
        if (shown == 0) {
            TextView empty = text(sites.isEmpty()
                ? "No websites found in this column yet. Check that the sheet is shared for viewing."
                : "No matching websites.", 13, MUTED, false);
            empty.setPadding(dp(4), dp(14), dp(4), dp(14));
            target.addView(empty);
        }
    }

    private View siteRow(Site site) {
        LinearLayout card = row();
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(14), dp(12), dp(13), dp(12));
        card.setBackground(round(PANEL, 17));
        TextView favicon = text(site.name.isEmpty() ? "W" : site.name.substring(0, 1).toUpperCase(Locale.ROOT),
            16, BLUE, true);
        favicon.setGravity(Gravity.CENTER);
        favicon.setBackground(round(PANEL_ALT, 12));
        card.addView(favicon, new LinearLayout.LayoutParams(dp(42), dp(42)));
        LinearLayout info = column();
        LinearLayout.LayoutParams infoParams = new LinearLayout.LayoutParams(0, -2, 1);
        infoParams.leftMargin = dp(12);
        TextView name = text(site.name, 14, TEXT, true);
        TextView url = text(site.url, 10, MUTED, false);
        url.setSingleLine(true);
        url.setEllipsize(android.text.TextUtils.TruncateAt.END);
        info.addView(name);
        LinearLayout.LayoutParams urlParams = new LinearLayout.LayoutParams(-1, -2);
        urlParams.topMargin = dp(3);
        info.addView(url, urlParams);
        card.addView(info, infoParams);
        card.addView(text("↗", 19, BLUE, true));
        LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(-1, -2);
        cardParams.bottomMargin = dp(9);
        card.setOnClickListener(v -> showBrowser(site.url));
        card.setLayoutParams(cardParams);
        return card;
    }

    private void showBrowser(String initialUrl) {
        showBrowser(initialUrl, true);
    }

    private void showBrowser(String initialUrl, boolean loadTarget) {
        currentScreen = "browser";
        content.removeAllViews();
        LinearLayout page = column();
        LinearLayout bar = row();
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(10), dp(8), dp(10), dp(8));
        bar.setBackgroundColor(BG);
        Button home = smallButton("⌂");
        home.setOnClickListener(v -> showHome());
        bar.addView(home, new LinearLayout.LayoutParams(dp(45), dp(44)));
        address = new EditText(this);
        address.setSingleLine(true);
        address.setTextSize(13);
        address.setTextColor(TEXT);
        address.setHintTextColor(MUTED);
        address.setHint("Search or enter address");
        address.setPadding(dp(12), 0, dp(12), 0);
        address.setBackground(round(PANEL, 15));
        address.setImeOptions(EditorInfo.IME_ACTION_GO);
        LinearLayout.LayoutParams addressParams = new LinearLayout.LayoutParams(0, dp(44), 1);
        addressParams.leftMargin = dp(8);
        bar.addView(address, addressParams);
        Button go = smallButton("Go");
        LinearLayout.LayoutParams goParams = new LinearLayout.LayoutParams(dp(48), dp(44));
        goParams.leftMargin = dp(7);
        bar.addView(go, goParams);
        go.setOnClickListener(v -> loadAddress());
        address.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) {
                loadAddress();
                return true;
            }
            return false;
        });
        page.addView(bar);
        browser.setSession(session);
        page.addView(browser, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout controls = row();
        controls.setGravity(Gravity.CENTER);
        controls.setPadding(dp(8), dp(7), dp(8), dp(7));
        controls.setBackgroundColor(PANEL);
        addControl(controls, "Back", () -> { if (canGoBack) session.goBack(); });
        addControl(controls, "Forward", () -> { if (canGoForward) session.goForward(); });
        addControl(controls, "Home", this::showHome);
        addControl(controls, "Reload", () -> session.reload());
        addControl(controls, "Save", this::saveCurrentBookmark);
        addControl(controls, "Tabs " + tabs.size(), this::showTabsDialog);
        page.addView(controls);
        content.addView(page, new FrameLayout.LayoutParams(-1, -1));

        String target = normalizeUrl(initialUrl);
        address.setText(target);
        if (loadTarget) {
            if (activeTab != null) activeTab.url = target;
            rememberHistory(target);
            session.loadUri(target);
        }
        attachMusicBall();
    }


    // Floating launcher opens the original Velune app experience inside 9tail.
    private void attachMusicBall() {
        if (content == null) return;
        View oldBall = content.findViewWithTag("nine_tail_music_ball");
        if (oldBall != null) content.removeView(oldBall);
        View oldPanel = content.findViewWithTag("nine_tail_music_panel");
        if (oldPanel != null) content.removeView(oldPanel);

        TextView ball = text("♫", 25, TEXT, true);
        ball.setTag("nine_tail_music_ball");
        ball.setGravity(Gravity.CENTER);
        ball.setElevation(dp(12));
        ball.setBackground(round(Color.rgb(48, 91, 145), 30));
        FrameLayout.LayoutParams ballParams = new FrameLayout.LayoutParams(dp(58), dp(58),
            Gravity.BOTTOM | Gravity.END);
        ballParams.setMargins(0, 0, dp(18), dp(24));
        content.addView(ball, ballParams);

        ball.setOnTouchListener((view, event) -> {
            switch (event.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    musicDownX = event.getRawX();
                    musicDownY = event.getRawY();
                    musicStartX = ballParams.rightMargin;
                    musicStartY = ballParams.bottomMargin;
                    musicDragging = false;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    float dx = musicDownX - event.getRawX();
                    float dy = musicDownY - event.getRawY();
                    if (Math.abs(dx) > dp(5) || Math.abs(dy) > dp(5)) musicDragging = true;
                    if (musicDragging) {
                        ballParams.rightMargin = Math.max(dp(4), (int) (musicStartX + dx));
                        ballParams.bottomMargin = Math.max(dp(4), (int) (musicStartY + dy));
                        ball.setLayoutParams(ballParams);
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    if (!musicDragging) {
                        toggleMusicPanel();
                    }
                    return true;
            }
            return true;
        });
    }

    private void toggleMusicPanel() {
        View existing = content.findViewWithTag("nine_tail_music_panel");
        if (existing != null) {
            content.removeView(existing);
            musicPanel = null;
            musicPanelExpanded = false;
            return;
        }

        VeluneMusicPanelView panel = new VeluneMusicPanelView(this);
        musicPanel = panel;
        panel.setTag("nine_tail_music_panel");
        panel.updateLiked(readLikedTracks());
        panel.updatePlaylists(readPlaylistNames());
        panel.setCloseListener( () -> {
            content.removeView(panel);
            if (musicPanel == panel) musicPanel = null;
            musicPanelExpanded = false;
        });
        panel.setSearchListener( term -> {
            panel.updateLoading(true);
            executor.execute(() -> {
                try {
                    List<VeluneMusicSearch.Item> found = VeluneMusicSearch.search(term);
                    List<VeluneMusicSearch.Item> playable = new ArrayList<>();
                    for (VeluneMusicSearch.Item item : found) {
                        if ("SONG".equalsIgnoreCase(item.kind) && item.id != null && !item.id.trim().isEmpty()) playable.add(item);
                    }
                    lastMusicResults = playable;
                    List<VeluneTrack> display = new ArrayList<>();
                    for (VeluneMusicSearch.Item item : playable) display.add(toVeluneTrack(item));
                    mainHandler.post(() -> {
                        if (!isFinishing() && panel.getParent() != null) panel.updateResults(display);
                    });
                } catch (Exception error) {
                    String message = error.getMessage();
                    if (message == null || message.trim().isEmpty()) message = error.getClass().getSimpleName();
                    final String detail = message;
                    mainHandler.post(() -> {
                        if (!isFinishing() && panel.getParent() != null) {
                            panel.setError("Search failed: " + detail);
                        }
                    });
                }
            });
        });
        panel.setPlayListener( track -> {
            int index = -1;
            for (int i = 0; i < lastMusicResults.size(); i++) {
                if (lastMusicResults.get(i).id.equals(track.getId())) { index = i; break; }
            }
            if (index >= 0) {
                startMusicPlayback(lastMusicResults, index);
            } else {
                VeluneMusicSearch.Item item = new VeluneMusicSearch.Item(
                    track.getId(), track.getTitle(), track.getSubtitle(), track.getThumbnail(), track.getKind()
                );
                List<VeluneMusicSearch.Item> one = new ArrayList<>();
                one.add(item);
                startMusicPlayback(one, 0);
            }
            panel.updateCurrentTrack(track);
        });
        panel.setLikeListener( track -> {
            VeluneMusicSearch.Item item = new VeluneMusicSearch.Item(
                track.getId(), track.getTitle(), track.getSubtitle(), track.getThumbnail(), track.getKind()
            );
            toggleLiked(item);
            panel.updateLiked(readLikedTracks());
        });
        panel.setAddListener( track -> {
            VeluneMusicSearch.Item item = new VeluneMusicSearch.Item(
                track.getId(), track.getTitle(), track.getSubtitle(), track.getThumbnail(), track.getKind()
            );
            addToPlaylist(item);
            panel.updatePlaylists(readPlaylistNames());
        });
        panel.setPlaylistListener(name -> showPlaylistTracks(name));
        panel.setCreatePlaylistListener(() -> createPlaylistForPanel(panel));
        panel.setPlayPauseListener( () -> {
            Intent intent = new Intent(this, app.ninetail.browser.music.NineTailMusicService.class);
            intent.setAction(app.ninetail.browser.music.NineTailMusicService.ACTION_TOGGLE);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent); else startService(intent);
        });
        panel.setShuffleListener(() -> sendMusicAction(app.ninetail.browser.music.NineTailMusicService.ACTION_SHUFFLE));
        panel.setRepeatListener(() -> sendMusicAction(app.ninetail.browser.music.NineTailMusicService.ACTION_REPEAT));
        panel.setNextListener(() -> sendMusicAction(app.ninetail.browser.music.NineTailMusicService.ACTION_NEXT));
        panel.setPreviousListener(() -> sendMusicAction(app.ninetail.browser.music.NineTailMusicService.ACTION_PREVIOUS));

        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(-1, -1,
            Gravity.CENTER);
        params.setMargins(dp(8), dp(8), dp(8), dp(8));
        content.addView(panel, params);
        musicPanelExpanded = true;
        SharedPreferences playbackState = getSharedPreferences(app.ninetail.browser.music.NineTailMusicService.STATE_PREFS, MODE_PRIVATE);
        String savedTitle = playbackState.getString(app.ninetail.browser.music.NineTailMusicService.EXTRA_TITLE, "");
        if (savedTitle != null && !savedTitle.isEmpty()) {
            panel.updateCurrentTrack(new VeluneTrack(
                playbackState.getString(app.ninetail.browser.music.NineTailMusicService.EXTRA_TRACK_ID, ""),
                savedTitle,
                playbackState.getString(app.ninetail.browser.music.NineTailMusicService.EXTRA_ARTIST, ""),
                playbackState.getString(app.ninetail.browser.music.NineTailMusicService.EXTRA_ARTWORK, ""),
                "SONG"
            ));
            panel.updatePlaying(playbackState.getBoolean(app.ninetail.browser.music.NineTailMusicService.EXTRA_IS_PLAYING, false));
            panel.updatePlaybackPending(playbackState.getBoolean(app.ninetail.browser.music.NineTailMusicService.EXTRA_PENDING, false));
            String savedError = playbackState.getString(app.ninetail.browser.music.NineTailMusicService.EXTRA_ERROR, "");
            if (savedError != null && !savedError.isEmpty()) panel.updatePlaybackError(savedError);
        }
    }

    private void sendMusicAction(String action) {
        Intent intent = new Intent(this, app.ninetail.browser.music.NineTailMusicService.class);
        intent.setAction(action);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent); else startService(intent);
    }

    private VeluneTrack toVeluneTrack(VeluneMusicSearch.Item item) {
        return new VeluneTrack(item.id, item.title, item.subtitle, item.thumbnail, item.kind);
    }

    private List<VeluneTrack> readLikedTracks() {
        List<VeluneTrack> result = new ArrayList<>();
        JSONArray items = readMusicArray(LIKED_KEY);
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item != null) result.add(new VeluneTrack(
                item.optString("id"), item.optString("title"), item.optString("artist"),
                item.optString("thumbnail"), "SONG"
            ));
        }
        return result;
    }

    private List<String> readPlaylistNames() {
        List<String> result = new ArrayList<>();
        JSONArray names = readMusicArray(PLAYLISTS_KEY);
        for (int i = 0; i < names.length(); i++) result.add(names.optString(i));
        return result;
    }

    private JSONObject musicItemJson(VeluneMusicSearch.Item item) {
        JSONObject json = new JSONObject();
        try { json.put("id", item.id); json.put("title", item.title); json.put("artist", item.subtitle); json.put("thumbnail", item.thumbnail); } catch (Exception ignored) { }
        return json;
    }

    private void startMusicPlayback(List<VeluneMusicSearch.Item> items, int selectedIndex) {
        JSONArray queue = new JSONArray();
        int target = 0;
        for (int i = 0; i < items.size(); i++) {
            VeluneMusicSearch.Item item = items.get(i);
            if (!"SONG".equals(item.kind)) continue;
            if (i == selectedIndex) target = queue.length();
            queue.put(musicItemJson(item));
        }
        if (queue.length() == 0) return;
        Intent intent = new Intent(this, app.ninetail.browser.music.NineTailMusicService.class);
        intent.setAction(app.ninetail.browser.music.NineTailMusicService.ACTION_PLAY_QUEUE);
        intent.putExtra(app.ninetail.browser.music.NineTailMusicService.EXTRA_QUEUE, queue.toString());
        intent.putExtra(app.ninetail.browser.music.NineTailMusicService.EXTRA_INDEX, target);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent); else startService(intent);
        Toast.makeText(this, "Starting online playback…", Toast.LENGTH_SHORT).show();
    }

    private JSONArray readMusicArray(String key) {
        try {
            return new JSONArray(getSharedPreferences(MUSIC_PREFS, MODE_PRIVATE).getString(key, "[]"));
        } catch (Exception error) {
            return new JSONArray();
        }
    }

    private boolean isLiked(String id) {
        JSONArray items = readMusicArray(LIKED_KEY);
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item != null && id.equals(item.optString("id"))) return true;
        }
        return false;
    }

    private boolean toggleLiked(VeluneMusicSearch.Item item) {
        JSONArray old = readMusicArray(LIKED_KEY);
        JSONArray updated = new JSONArray();
        boolean removed = false;
        for (int i = 0; i < old.length(); i++) {
            JSONObject entry = old.optJSONObject(i);
            if (entry == null) continue;
            if (item.id.equals(entry.optString("id"))) removed = true;
            else updated.put(entry);
        }
        if (!removed) updated.put(musicItemJson(item));
        getSharedPreferences(MUSIC_PREFS, MODE_PRIVATE).edit().putString(LIKED_KEY, updated.toString()).apply();
        return !removed;
    }

    private void showLikedSongs() {
        JSONArray items = readMusicArray(LIKED_KEY);
        if (items.length() == 0) {
            new AlertDialog.Builder(this).setTitle("Liked Songs").setMessage("Your liked tracks will appear here.")
                .setPositiveButton("OK", null).show();
            return;
        }
        String[] labels = new String[items.length()];
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            labels[i] = item == null ? "Unknown track" : item.optString("title", "Unknown track");
        }
        new AlertDialog.Builder(this).setTitle("Liked Songs").setItems(labels, (d, which) -> startSavedQueue(items, which))
            .setNegativeButton("Close", null).show();
    }

    private void startSavedQueue(JSONArray items, int index) {
        Intent intent = new Intent(this, app.ninetail.browser.music.NineTailMusicService.class);
        intent.setAction(app.ninetail.browser.music.NineTailMusicService.ACTION_PLAY_QUEUE);
        intent.putExtra(app.ninetail.browser.music.NineTailMusicService.EXTRA_QUEUE, items.toString());
        intent.putExtra(app.ninetail.browser.music.NineTailMusicService.EXTRA_INDEX, index);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent); else startService(intent);
    }

    private void showPlaylistManager() {
        JSONArray names = readMusicArray(PLAYLISTS_KEY);
        String[] labels = new String[names.length()];
        for (int i = 0; i < names.length(); i++) labels[i] = names.optString(i);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Playlists")
            .setItems(labels, (d, which) -> showPlaylistTracks(names.optString(which)))
            .setNegativeButton("Close", null).setNeutralButton("New playlist", null).create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> createPlaylist()));
        dialog.show();
    }

    private void createPlaylistForPanel(VeluneMusicPanelView panel) {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint("Playlist name");
        new AlertDialog.Builder(this).setTitle("Create playlist").setView(input)
            .setNegativeButton("Cancel", null).setPositiveButton("Create", (d, which) -> {
                String name = input.getText().toString().trim();
                if (name.isEmpty()) return;
                JSONArray names = readMusicArray(PLAYLISTS_KEY);
                for (int i = 0; i < names.length(); i++) {
                    if (name.equalsIgnoreCase(names.optString(i))) {
                        Toast.makeText(this, "Playlist already exists.", Toast.LENGTH_SHORT).show();
                        return;
                    }
                }
                names.put(name);
                getSharedPreferences(MUSIC_PREFS, MODE_PRIVATE).edit()
                    .putString(PLAYLISTS_KEY, names.toString()).putString("playlist_" + name, "[]").apply();
                panel.updatePlaylists(readPlaylistNames());
            }).show();
    }

    private void createPlaylist() {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint("Playlist name");
        new AlertDialog.Builder(this).setTitle("Create playlist").setView(input)
            .setNegativeButton("Cancel", null).setPositiveButton("Create", (d, which) -> {
                String name = input.getText().toString().trim();
                if (name.isEmpty()) return;
                JSONArray names = readMusicArray(PLAYLISTS_KEY);
                for (int i = 0; i < names.length(); i++) {
                    if (name.equalsIgnoreCase(names.optString(i))) {
                        Toast.makeText(this, "Playlist already exists.", Toast.LENGTH_SHORT).show();
                        return;
                    }
                }
                names.put(name);
                getSharedPreferences(MUSIC_PREFS, MODE_PRIVATE).edit()
                    .putString(PLAYLISTS_KEY, names.toString()).putString("playlist_" + name, "[]").apply();
            }).show();
    }

    private void addToPlaylist(VeluneMusicSearch.Item item) {
        JSONArray names = readMusicArray(PLAYLISTS_KEY);
        if (names.length() == 0) {
            new AlertDialog.Builder(this).setMessage("Create a playlist first?")
                .setNegativeButton("Cancel", null).setPositiveButton("Create", (d, w) -> createPlaylist()).show();
            return;
        }
        String[] labels = new String[names.length()];
        for (int i = 0; i < names.length(); i++) labels[i] = names.optString(i);
        new AlertDialog.Builder(this).setTitle("Add to playlist").setItems(labels, (d, which) -> {
            String name = names.optString(which);
            JSONArray tracks = readMusicArray("playlist_" + name);
            boolean exists = false;
            for (int i = 0; i < tracks.length(); i++) {
                JSONObject track = tracks.optJSONObject(i);
                if (track != null && item.id.equals(track.optString("id"))) exists = true;
            }
            if (!exists) tracks.put(musicItemJson(item));
            getSharedPreferences(MUSIC_PREFS, MODE_PRIVATE).edit().putString("playlist_" + name, tracks.toString()).apply();
            Toast.makeText(this, exists ? "Already in playlist." : "Added to " + name, Toast.LENGTH_SHORT).show();
        }).show();
    }

    private void showPlaylistTracks(String name) {
        JSONArray tracks = readMusicArray("playlist_" + name);
        String[] labels = new String[tracks.length()];
        for (int i = 0; i < tracks.length(); i++) {
            JSONObject track = tracks.optJSONObject(i);
            labels[i] = track == null ? "Unknown track" : track.optString("title", "Unknown track");
        }
        new AlertDialog.Builder(this).setTitle(name).setItems(labels, (d, which) -> startSavedQueue(tracks, which))
            .setNegativeButton("Close", null).setNeutralButton("Delete playlist", (d, w) -> {
                JSONArray names = readMusicArray(PLAYLISTS_KEY);
                JSONArray keep = new JSONArray();
                for (int i = 0; i < names.length(); i++) {
                    String existing = names.optString(i);
                    if (!existing.equals(name)) keep.put(existing);
                }
                getSharedPreferences(MUSIC_PREFS, MODE_PRIVATE).edit()
                    .putString(PLAYLISTS_KEY, keep.toString()).remove("playlist_" + name).apply();
            }).show();
    }

    private void loadAddress() {
        if (address == null) return;
        String target = normalizeUrl(address.getText().toString());
        if (target.isEmpty()) return;
        address.setText(target);
        hideKeyboard();
        rememberHistory(target);
        session.loadUri(target);
    }

    private String normalizeUrl(String value) {
        String input = value == null ? "" : value.trim();
        if (input.isEmpty()) return "";
        if (input.matches("(?i)^https?://.*")) return input;
        if (input.matches("(?i)^[a-z0-9.-]+\\.[a-z]{2,}([/:?#].*)?$")) return "https://" + input;
        try {
            return "https://www.google.com/search?q=" +
                URLEncoder.encode(input, StandardCharsets.UTF_8.name());
        } catch (Exception e) {
            return "https://www.google.com/";
        }
    }

    private void loadCatalogue() {
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        String cached = prefs.getString(CACHE_KEY, "");
        if (!cached.isEmpty()) {
            parseCatalogue(cached);
            refreshVisibleCatalogue();
        }
        executor.execute(() -> {
            HttpURLConnection connection = null;
            try {
                connection = (HttpURLConnection) new URL(SHEET_CSV).openConnection();
                connection.setConnectTimeout(12000);
                connection.setReadTimeout(12000);
                connection.setRequestMethod("GET");
                connection.setRequestProperty("User-Agent", "9tail-Android");
                int code = connection.getResponseCode();
                if (code < 200 || code >= 300) throw new Exception("HTTP " + code);
                StringBuilder csv = new StringBuilder();
                try (InputStream stream = connection.getInputStream();
                     BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) csv.append(line).append('\n');
                }
                String data = csv.toString();
                if (data.trim().isEmpty() || data.toLowerCase(Locale.ROOT).contains("<!doctype html")) {
                    throw new Exception("The sheet did not return CSV data.");
                }
                prefs.edit().putString(CACHE_KEY, data).apply();
                mainHandler.post(() -> {
                    parseCatalogue(data);
                    refreshVisibleCatalogue();
                });
            } catch (Exception error) {
                mainHandler.post(() -> {
                    if (catalogueStatus != null && mangaSites.isEmpty() && animeSites.isEmpty()) {
                        catalogueStatus.setText("Catalogue unavailable. Make the Google Sheet viewable by link, then tap Refresh.");
                    }
                    if (content.getChildCount() == 0) showHome();
                });
            } finally {
                if (connection != null) connection.disconnect();
            }
        });
    }

    private void parseCatalogue(String csv) {
        mangaSites.clear();
        animeSites.clear();
        List<List<String>> rows = parseCsv(csv);
        if (rows.isEmpty()) return;

        // Resolve columns from the actual Sheet2 header instead of assuming
        // that Manga is always column A and Anime is always column B.
        int mangaColumn = 0;
        int animeColumn = 1;
        int firstDataRow = 0;
        List<String> header = rows.get(0);
        int detectedManga = -1;
        int detectedAnime = -1;
        for (int column = 0; column < header.size(); column++) {
            String label = header.get(column) == null ? "" :
                header.get(column).replace("\uFEFF", "").trim().toLowerCase(Locale.ROOT);
            if (label.equals("manga") || label.startsWith("manga ") ||
                label.equals("manga sites") || label.equals("manga websites")) {
                detectedManga = column;
            } else if (label.equals("anime") || label.startsWith("anime ") ||
                label.equals("anime sites") || label.equals("anime websites")) {
                detectedAnime = column;
            }
        }
        if (detectedManga >= 0 && detectedAnime >= 0) {
            mangaColumn = detectedManga;
            animeColumn = detectedAnime;
            firstDataRow = 1;
        }

        for (int i = firstDataRow; i < rows.size(); i++) {
            List<String> row = rows.get(i);
            String manga = mangaColumn < row.size() ? row.get(mangaColumn).trim() : "";
            String anime = animeColumn < row.size() ? row.get(animeColumn).trim() : "";
            Site mangaSite = parseSite(manga);
            Site animeSite = parseSite(anime);
            if (mangaSite != null) mangaSites.add(mangaSite);
            if (animeSite != null) animeSites.add(animeSite);
        }
    }

    private Site parseSite(String cell) {
        if (cell == null || cell.trim().isEmpty()) return null;
        String value = cell.trim();
        String name = "";
        String url = "";
        int separator = value.indexOf('|');
        if (separator < 0) separator = value.indexOf(" - ");
        if (separator > 0) {
            int width = value.startsWith("|", separator) ? 1 : (value.startsWith(" - ", separator) ? 3 : 1);
            name = value.substring(0, separator).trim();
            url = value.substring(separator + width).trim();
        } else {
            url = value;
        }
        if (!url.matches("(?i)^https?://\\S+")) return null;
        if (name.isEmpty()) {
            try {
                String host = Uri.parse(url).getHost();
                name = host == null ? url : host.replaceFirst("^www\\.", "");
            } catch (Exception ignored) { name = url; }
        }
        return new Site(name, url);
    }

    private List<List<String>> parseCsv(String csv) {
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < csv.length(); i++) {
            char c = csv.charAt(i);
            if (c == '"') {
                if (quoted && i + 1 < csv.length() && csv.charAt(i + 1) == '"') {
                    cell.append('"'); i++;
                } else quoted = !quoted;
            } else if (c == ',' && !quoted) {
                row.add(cell.toString()); cell.setLength(0);
            } else if ((c == '\n' || c == '\r') && !quoted) {
                if (c == '\r' && i + 1 < csv.length() && csv.charAt(i + 1) == '\n') i++;
                row.add(cell.toString()); cell.setLength(0);
                if (!(row.size() == 1 && row.get(0).isEmpty())) rows.add(row);
                row = new ArrayList<>();
            } else cell.append(c);
        }
        if (cell.length() > 0 || !row.isEmpty()) {
            row.add(cell.toString());
            rows.add(row);
        }
        return rows;
    }

    private void refreshVisibleCatalogue() {
        if (catalogueStatus != null) {
            int total = mangaSites.size() + animeSites.size();
            catalogueStatus.setText(total == 0
                ? "No valid website links found. Use cells formatted as Site name | https://example.com."
                : total + " websites available · Synced from Google Sheets");
        }
        if ("home".equals(currentScreen)) {
            showHome();
        } else if ("category".equals(currentScreen)) {
            showCategory(activeCategory);
        }
    }



    private BrowserTab createTab() {
        GeckoSession newSession = new GeckoSession();
        newSession.setNavigationDelegate(new GeckoSession.NavigationDelegate() {
            @Override
            public void onLocationChange(GeckoSession currentSession, String url,
                    List<GeckoSession.PermissionDelegate.ContentPermission> permissions,
                    Boolean hasUserGesture) {
                if (url == null || !(url.startsWith("http://") || url.startsWith("https://"))) return;
                for (BrowserTab tab : tabs) {
                    if (tab.session == currentSession) {
                        tab.url = url;
                        break;
                    }
                }
                if (currentSession == session) {
                    if (address != null) address.setText(url);
                    rememberHistory(url);
                }
            }

            @Override
            public void onCanGoBack(GeckoSession currentSession, boolean value) {
                if (currentSession == session) canGoBack = value;
            }
            @Override
            public void onCanGoForward(GeckoSession currentSession, boolean value) {
                if (currentSession == session) canGoForward = value;
            }
        });
        newSession.setContentDelegate(new GeckoSession.ContentDelegate() {
            @Override
            public void onFullScreen(GeckoSession currentSession, boolean fullScreen) {
                if (currentSession == session) {
                    webContentFullscreen = fullScreen;
                    runOnUiThread(() -> applyVideoFullscreen(fullScreen));
                }
            }
        });
        newSession.open(runtime);
        return new BrowserTab(newSession);
    }

    private void showTabsDialog() {
        if (tabs.isEmpty()) {
            activeTab = createTab();
            tabs.add(activeTab);
            session = activeTab.session;
        }
        String[] labels = new String[tabs.size()];
        for (int i = 0; i < tabs.size(); i++) {
            BrowserTab tab = tabs.get(i);
            String host = Uri.parse(tab.url).getHost();
            labels[i] = (i + 1) + ". " + (host == null ? "New tab" : host);
        }
        new AlertDialog.Builder(this)
            .setTitle("Open tabs (" + tabs.size() + ")")
            .setItems(labels, (dialog, which) -> switchToTab(tabs.get(which)))
            .setNeutralButton("Close current", (dialog, which) -> closeCurrentTab())
            .setPositiveButton("New tab", (dialog, which) -> {
                activeTab = createTab();
                tabs.add(activeTab);
                session = activeTab.session;
                canGoBack = false;
                canGoForward = false;
                showHome();
            })
            .setNegativeButton("Done", null)
            .show();
    }

    private void switchToTab(BrowserTab tab) {
        if (tab == null) return;
        activeTab = tab;
        session = tab.session;
        canGoBack = false;
        canGoForward = false;
        boolean isBlank = "about:blank".equals(tab.url);
        String target = isBlank ? "https://www.google.com/" : tab.url;
        if (isBlank) tab.url = target;
        showBrowser(target, isBlank);
    }

    private void closeCurrentTab() {
        if (activeTab == null) return;
        BrowserTab closing = activeTab;
        tabs.remove(closing);
        closing.session.close();
        if (tabs.isEmpty()) {
            activeTab = createTab();
            tabs.add(activeTab);
        } else {
            activeTab = tabs.get(tabs.size() - 1);
        }
        session = activeTab.session;
        canGoBack = false;
        canGoForward = false;
        showHome();
    }

    private JSONArray readSaved(String key) {
        try {
            String raw = getSharedPreferences(PREFS, MODE_PRIVATE).getString(key, "[]");
            return new JSONArray(raw);
        } catch (Exception ignored) {
            return new JSONArray();
        }
    }

    private void writeSaved(String key, JSONArray data) {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(key, data.toString()).apply();
    }

    private void rememberHistory(String url) {
        if (url == null || !(url.startsWith("http://") || url.startsWith("https://"))) return;
        JSONArray old = readSaved(HISTORY_KEY);
        JSONArray next = new JSONArray();
        try {
            for (int i = 0; i < old.length() && i < 49; i++) {
                JSONObject item = old.getJSONObject(i);
                if (!url.equals(item.optString("url"))) next.put(item);
            }
            JSONObject current = new JSONObject();
            current.put("name", Uri.parse(url).getHost() == null ? url : Uri.parse(url).getHost());
            current.put("url", url);
            next.put(0, current);
            writeSaved(HISTORY_KEY, next);
        } catch (Exception ignored) { }
    }

    private void saveCurrentBookmark() {
        String url = address == null ? "" : address.getText().toString().trim();
        if (url.isEmpty()) return;
        JSONArray old = readSaved(BOOKMARKS_KEY);
        try {
            for (int i = 0; i < old.length(); i++) {
                if (url.equals(old.getJSONObject(i).optString("url"))) {
                    Toast.makeText(this, "Already bookmarked", Toast.LENGTH_SHORT).show();
                    return;
                }
            }
            JSONObject item = new JSONObject();
            item.put("name", Uri.parse(url).getHost() == null ? url : Uri.parse(url).getHost());
            item.put("url", url);
            old.put(item);
            writeSaved(BOOKMARKS_KEY, old);
            Toast.makeText(this, "Bookmark saved", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "Couldn't save bookmark", Toast.LENGTH_SHORT).show();
        }
    }

    private void showSavedItems(String type) {
        boolean bookmarks = "Bookmarks".equals(type);
        JSONArray items = readSaved(bookmarks ? BOOKMARKS_KEY : HISTORY_KEY);
        content.removeAllViews();
        currentScreen = bookmarks ? "bookmarks" : "history";
        LinearLayout page = column();
        page.setPadding(dp(18), dp(14), dp(18), dp(24));
        LinearLayout header = row();
        Button back = smallButton("‹  Home");
        back.setOnClickListener(v -> showHome());
        header.addView(back);
        TextView title = text(type, 21, TEXT, true);
        title.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(0, dp(42), 1);
        titleParams.leftMargin = dp(12);
        header.addView(title, titleParams);
        page.addView(header);
        if (items.length() == 0) {
            TextView empty = text(bookmarks ? "Pages you save will appear here." : "Pages you visit will appear here.", 13, MUTED, false);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
            p.topMargin = dp(22);
            page.addView(empty, p);
        } else {
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.optJSONObject(i);
                if (item == null) continue;
                String name = item.optString("name", "Website");
                String url = item.optString("url", "");
                if (url.isEmpty()) continue;
                Site site = new Site(name, url);
                page.addView(siteRow(site));
            }
        }
        if (bookmarks && items.length() > 0) {
            Button clear = smallButton("Clear bookmarks");
            clear.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle("Clear bookmarks?")
                .setMessage("This removes all saved bookmarks from this device.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Clear", (dialog, which) -> {
                    writeSaved(BOOKMARKS_KEY, new JSONArray());
                    showSavedItems("Bookmarks");
                }).show());
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, dp(44));
            p.topMargin = dp(12);
            page.addView(clear, p);
        }
        ScrollView scroll = new ScrollView(this);
        scroll.addView(page);
        content.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
    }

    private void hideKeyboard() {
        try {
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null && address != null) imm.hideSoftInputFromWindow(address.getWindowToken(), 0);
            if (address != null) address.clearFocus();
        } catch (Exception ignored) { }
    }

    private void addControl(LinearLayout parent, String label, Runnable action) {
        Button button = smallButton(label);
        button.setTextSize(11);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(42), 1);
        params.setMargins(dp(3), 0, dp(3), 0);
        parent.addView(button, params);
        button.setOnClickListener(v -> action.run());
    }

    private Button smallButton(String label) {
        Button button = new Button(this);
        button.setText(label);
        button.setTextColor(TEXT);
        button.setTextSize(12);
        button.setAllCaps(false);
        button.setPadding(dp(5), 0, dp(5), 0);
        button.setBackground(round(PANEL_ALT, 14));
        return button;
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout row() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.HORIZONTAL);
        return layout;
    }

    private TextView text(String value, int size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
    }

    private GradientDrawable round(int color, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radius));
        return drawable;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override
    public void onBackPressed() {
        if (webContentFullscreen) {
            applyVideoFullscreen(false);
            webContentFullscreen = false;
            return;
        }
        if (content != null && browser != null && browser.getParent() != null) {
            if (canGoBack) session.goBack();
            else showHome();
            return;
        }
        if ("bookmarks".equals(currentScreen) || "history".equals(currentScreen)) {
            showHome();
            return;
        }
        if ("category".equals(currentScreen) && activeCategory != null && (activeCategory.equals("Manga") || activeCategory.equals("Anime"))) {
            showHome();
            activeCategory = "";
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        executor.shutdownNow();
        for (BrowserTab tab : new ArrayList<>(tabs)) tab.session.close();
        tabs.clear();
        session = null;
        activeTab = null;
        runtime = null;
        super.onDestroy();
    }
}
