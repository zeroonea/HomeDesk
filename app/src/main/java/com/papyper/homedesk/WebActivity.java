package com.papyper.homedesk;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.text.InputType;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.HttpAuthHandler;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.URLUtil;
import android.webkit.WebBackForwardList;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.ServiceWorkerController;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import androidx.webkit.UserAgentMetadata;
import androidx.webkit.WebSettingsCompat;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

/**
 * One app, full screen: just a WebView, no address bar. Back opens a small menu instead of leaving
 * the page, so a stray back swipe can't drop an RDP session.
 * Hold on a link: "Open in new card" starts another window (its own Recents card) of the same app; while
 * that card shows a page outside the app's address it gets a browser bar (back, forward, address, reload).
 * "Open in new tab" adds another WebView inside this card, with no address bar or browser buttons;
 * switch or close tabs from the Back menu. (Code: {@code isTab} = a card opened from a link, {@code tabs} = in-card tabs.)
 */
public class WebActivity extends Activity {

    private static final int REQ_FILE = 1;
    static final String EXTRA_TAB_URL = "tab_url";
    /** homedesk://browser/<n>: a browser card that belongs to no app (a bookmark opened from the Bookmarks screen). */
    static final String BROWSER_HOST = "browser";

    private SiteStore.Site site;
    private FrameLayout root;
    private WebView web;
    private ProgressBar progress;
    private ImageButton fsButton;
    private View errorView;
    private TextView errorText;
    private ValueCallback<Uri[]> fileCallback;
    private boolean imeVisible;
    private SharedPreferences authPrefs;
    private final List<String> authTried = new ArrayList<>(); // host|realm pairs already sent this run

    private ClipboardBridge clipboard;
    private NotificationBridge notifications;
    private MediaPermissions media;
    private SpeechBridge speech;

    // in-card tabs: tabs.get(0) is the app's own page (uses the shared bridges above); `web` = current tab's WebView
    private final class Tab {
        WebView web;
        ClipboardBridge clipboard;
        SpeechBridge speech;
        NotificationBridge notifications;   // main tab only
        String title, error;
        Bitmap icon;                        // the page's favicon, if it sent one
        boolean browser;                    // "Create new tab": a normal browser tab, address bar always shown
        String profile;                     // browser profile (Profiles) id; null = Default (apps always Default)
        String titleUrl;                    // the address `title` belongs to
        String lockBase;                  // path lock: only this URL and everything below it (null = unlocked)
        final DevConsole console = new DevConsole();
        Boolean desktopApplied;            // what the WebView currently has (null = not applied yet)
    }

    private final List<Tab> tabs = new ArrayList<>();
    private Tab current;
    private ClipboardBridge.SiteHolder siteHolder;
    private UserAgentMetadata defaultUaMetadata; // WebView's own client hints

    // tabs + browser bar
    private boolean isTab;
    private boolean browserCard;          // homedesk://browser/...: no app behind it, just a normal browser tab
    private String tabStartUrl, pageTitle;
    private LinearLayout bar;
    private ImageButton barBack, barForward, barStar;
    private LinearLayout suggestBox;      // bookmarks matching what is typed in the address bar
    private android.widget.ScrollView startPage; // new tab page: the bookmarks
    private LinearLayout startList;
    private EditText address;
    private boolean barShown;
    // tab strip on top: shown while the card has more than one tab
    private android.widget.HorizontalScrollView strip;
    private LinearLayout stripRow;
    private boolean stripShown;
    private Tab stripScrolledTo;
    private boolean stripDragging, stripRefreshPending; // a tab is being dragged: rebuild the strip after the drop
    /** Hold on a link: WebView hands an image link's href back through a Message. */
    private final android.os.Handler linkHandler = new android.os.Handler(android.os.Looper.getMainLooper(), m -> {
        String url = m.getData().getString("url");
        if (url != null)
            showLinkMenu(url);
        return true;
    });

    // usage tracking: time counts only while this app is on screen (resumed)
    private UsageStore usage;
    private long onScreenSince;                                // 0 = not on screen
    private final android.os.Handler handler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable saveUsage = new Runnable() {         // save every minute, so a crash loses little
        @Override
        public void run() {
            flushUsage();
            handler.postDelayed(this, 60_000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (Profiles.redirectIfCloning(this)) // a profile copy is waiting/running: no WebView may start now
            return;
        Profiles.startupCleanup(this);
        authPrefs = getSharedPreferences("http_auth", MODE_PRIVATE);
        usage = new UsageStore(this);
        ClipboardBridge.SiteHolder holder = siteHolder = new ClipboardBridge.SiteHolder() {
            @Override
            public SiteStore.Site site() {
                return site;
            }

            @Override
            public void save(SiteStore.Site s) {
                new SiteStore(WebActivity.this).update(s);
            }
        };
        clipboard = new ClipboardBridge(this, holder);
        notifications = new NotificationBridge(this, holder);
        media = new MediaPermissions(this, holder);
        speech = new SpeechBridge(this);
        site = siteFrom(getIntent());
        tabStartUrl = getIntent().getStringExtra(EXTRA_TAB_URL);
        isTab = tabStartUrl != null;
        browserCard = site != null && site.id == BROWSER_SITE_ID;
        if (site == null) {
            Toast.makeText(this, "This app was removed from HomeDesk", Toast.LENGTH_SHORT).show();
            finishAndRemoveTask();
            return;
        }

        getWindow().setDecorFitsSystemWindows(false); // we place everything ourselves (see applyInsets)
        root = new FrameLayout(this);
        root.setBackgroundColor(0xFF000000);
        root.setOnApplyWindowInsetsListener((v, insets) -> applyInsets(insets));
        setContentView(root);

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        root.addView(progress, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                Icons.dp(this, 3), Gravity.TOP));
        buildErrorView();
        buildStartPage();
        buildFullScreenButton();
        buildBrowserBar();
        buildTabStrip();
        fsButton.bringToFront(); // floats over the tab strip and the browser bar too, so it can go anywhere

        WebView.setWebContentsDebuggingEnabled(getSharedPreferences("ui", MODE_PRIVATE).getBoolean(PREF_REMOTE_DEBUG, false));
        Tab main = new Tab();
        main.clipboard = clipboard;
        main.notifications = notifications;
        main.speech = speech;
        main.browser = browserCard;
        String profile = getIntent().getStringExtra(Profiles.EXTRA_PROFILE);
        if (isTab && profile != null && Profiles.supported() && Profiles.find(this, profile) != null) {
            main.profile = profile;   // a card opened from a tab of that profile, or a bookmark opened in it
            main.browser = true;
        }
        tabs.add(main);
        current = main;
        createWebView(main);
        if (savedInstanceState != null)
            web.restoreState(savedInstanceState);
        if (web.getUrl() == null)
            web.loadUrl(isTab ? tabStartUrl : site.url);
        applySiteSettings();
    }

    private static final long BROWSER_SITE_ID = 0;

    private SiteStore.Site siteFrom(Intent intent) {
        Uri data = intent.getData();
        if (data != null && BROWSER_HOST.equals(data.getHost()))
            return browserSite();
        if (data == null || data.getPathSegments().isEmpty())
            return null;
        try {
            return new SiteStore(this).find(Long.parseLong(data.getPathSegments().get(0)));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** Settings of a browser card: no app, so no bridges (empty address), nothing saved, no usage. */
    private static SiteStore.Site browserSite() {
        SiteStore.Site s = new SiteStore.Site();
        s.id = BROWSER_SITE_ID;
        s.name = "Browser";
        s.url = "";
        s.keepScreenOn = false;
        return s;
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (site == null)
            return;
        if (!browserCard)
            usage.countOpen(site.id);
        for (Tab t : tabs)
            t.clipboard.onAppReopened();
        notifications.onAppReopened();
        media.onAppReopened();
        onScreenSince = System.currentTimeMillis();
        handler.postDelayed(saveUsage, 60_000);
        // bookmarks may have changed on the Bookmarks screen or in another card
        if (web != null && barShown)
            updateStar(web.getUrl());
        if (startPage != null && startPage.getVisibility() == View.VISIBLE)
            fillStartPage();
        // pick up edits made in the site list while this page stayed open
        SiteStore.Site fresh = new SiteStore(this).find(site.id);
        if (fresh == null)
            return;
        boolean urlChanged = !fresh.url.equals(site.url);
        site = fresh;
        applySiteSettings();
        if (urlChanged) {
            for (Tab t : tabs)      // the bridges are tied to the app's address
                t.clipboard.install(t.web);
            notifications.install(tabs.get(0).web);
            if (!isTab)
                web.loadUrl(site.url);
        }
    }

    /** A notification of this window was tapped (documentLaunchMode brings this window back). */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        int id = intent.getIntExtra(NotificationBridge.EXTRA_NOTIFICATION, 0);
        if (id != 0 && notifications != null)
            notifications.onNotificationTapped(id);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == NotificationBridge.REQ_PERMISSION && notifications != null)
            notifications.onAndroidAnswer();
        if (requestCode == MediaPermissions.REQ_PERMISSION && media != null)
            media.onAndroidAnswer();
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(saveUsage);
        flushUsage();
        onScreenSince = 0;
        super.onPause();
    }

    private void flushUsage() {
        if (onScreenSince == 0 || site == null || browserCard)
            return;
        long now = System.currentTimeMillis();
        usage.addTime(site.id, onScreenSince, now);
        onScreenSince = now;
    }

    // Deliberately no web.onPause()/pauseTimers(): the page keeps running in the background, so a
    // remote desktop stays connected while you look at another app.

    @Override
    protected void onDestroy() {
        for (Tab t : tabs) {
            t.clipboard.uninstall();
            t.speech.release();
            if (t.web != null) {
                root.removeView(t.web);
                t.web.destroy();
                t.web = null;
            }
        }
        if (notifications != null)
            notifications.uninstall();
        if (media != null)
            media.release();
        tabs.clear();
        web = null;
        super.onDestroy();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (!tabs.isEmpty() && tabs.get(0).web != null)
            tabs.get(0).web.saveState(outState); // only the app's own page; extra tabs don't survive a restart
    }

    private void applySiteSettings() {
        Icons.setTaskDescription(this, site, windowLabel());
        if (site.keepScreenOn)
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.layoutInDisplayCutoutMode = site.fullScreen
                ? WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                : WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT;
        getWindow().setAttributes(lp);
        applySystemBars();
        applyDesktopMode();
        fsButton.setImageResource(site.fullScreen ? R.drawable.ic_fullscreen_exit : R.drawable.ic_fullscreen);
        fsButton.setContentDescription(site.fullScreen ? "Exit full screen" : "Full screen");
        root.requestApplyInsets();
    }

    // ---- floating full-screen button: tap to toggle, drag to move it out of the way ----

    private static final String FS_X = "fs_button_x", FS_Y = "fs_button_y"; // 0..1 of the free space

    private void buildFullScreenButton() {
        int size = Icons.dp(this, 40);
        fsButton = new ImageButton(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(0x99000000);
        bg.setStroke(Icons.dp(this, 1), 0x66FFFFFF);
        fsButton.setBackground(bg);
        fsButton.setScaleType(android.widget.ImageView.ScaleType.CENTER);
        fsButton.setAlpha(0.6f);
        root.addView(fsButton, new FrameLayout.LayoutParams(size, size, Gravity.TOP | Gravity.START));

        SharedPreferences ui = getSharedPreferences("ui", MODE_PRIVATE);
        // keep the button inside the page area whenever its size changes (rotate, fold, keyboard)
        root.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> placeFullScreenButton(
                ui.getFloat(FS_X, 1f), ui.getFloat(FS_Y, 0.12f)));

        int slop = android.view.ViewConfiguration.get(this).getScaledTouchSlop();
        fsButton.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY, startX, startY;
            boolean dragging, menuOpened;
            final Runnable holdMenu = () -> {            // touch and hold: context menu
                menuOpened = true;
                fsButton.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                showFullScreenButtonMenu();
            };

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = e.getRawX();
                        downY = e.getRawY();
                        startX = v.getTranslationX();
                        startY = v.getTranslationY();
                        dragging = false;
                        menuOpened = false;
                        v.setAlpha(1f);
                        if ((e.getButtonState() & MotionEvent.BUTTON_SECONDARY) != 0) { // right click
                            holdMenu.run();
                        } else {
                            v.postDelayed(holdMenu, android.view.ViewConfiguration.getLongPressTimeout());
                        }
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                        if (!dragging && !menuOpened && Math.hypot(dx, dy) > slop) {
                            dragging = true;
                            v.removeCallbacks(holdMenu);
                        }
                        if (dragging) {
                            float[] f = fractions(startX + dx, startY + dy);
                            placeFullScreenButton(f[0], f[1]);
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        v.removeCallbacks(holdMenu);
                        v.setAlpha(0.6f);
                        if (menuOpened) {
                            // the menu was shown: this release is not a tap
                        } else if (dragging) {
                            float[] f = fractions(v.getTranslationX(), v.getTranslationY());
                            ui.edit().putFloat(FS_X, f[0]).putFloat(FS_Y, f[1]).apply();
                        } else {
                            toggleFullScreen();
                        }
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                        v.removeCallbacks(holdMenu);
                        v.setAlpha(0.6f);
                        return true;
                }
                return false;
            }
        });
    }

    // gap to the left/right screen edges: Samsung's Edge panel handle grabs touches right at the edge
    private int edgeGap() {
        return Icons.dp(this, 14);
    }

    // top/bottom: small gap only, so the button can sit on the tab strip / browser bar
    private int edgeGapY() {
        return Icons.dp(this, 2);
    }

    private float freeWidth() {
        return Math.max(1, root.getWidth() - root.getPaddingLeft() - root.getPaddingRight() - fsButton.getWidth() - 2 * edgeGap());
    }

    private float freeHeight() {
        return Math.max(1, root.getHeight() - root.getPaddingTop() - root.getPaddingBottom() - fsButton.getHeight() - 2 * edgeGapY());
    }

    private float[] fractions(float tx, float ty) {
        float fx = (tx - edgeGap()) / freeWidth(), fy = (ty - edgeGapY()) / freeHeight();
        return new float[]{Math.max(0, Math.min(1, fx)), Math.max(0, Math.min(1, fy))};
    }

    private void placeFullScreenButton(float fx, float fy) {
        fsButton.setTranslationX(edgeGap() + fx * freeWidth());
        fsButton.setTranslationY(edgeGapY() + fy * freeHeight());
    }

    private void toggleFullScreen() {
        site.fullScreen = !site.fullScreen;
        new SiteStore(this).update(site);
        applySiteSettings();
    }

    // ---- touch hold / right click on the full-screen button: tools menu ----

    private static final String PREF_REMOTE_DEBUG = "remote_debugging";

    private void showFullScreenButtonMenu() {
        boolean remote = getSharedPreferences("ui", MODE_PRIVATE).getBoolean(PREF_REMOTE_DEBUG, false);
        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        labels.add(site.fullScreen ? "Exit full screen" : "Full screen");
        actions.add(this::toggleFullScreen);
        labels.add("Create new tab");
        actions.add(() -> withProfile("New tab in profile", p -> createBrowserTab(null, p)));
        labels.add("Bookmarks…");
        actions.add(this::showBookmarkPicker);
        labels.add("Open app in new tab…");
        actions.add(this::showAppPicker);
        labels.add("Developer console");
        actions.add(this::showDevConsole);
        labels.add(remote ? "Turn off remote debugging" : "Turn on remote debugging (chrome://inspect)");
        actions.add(() -> setRemoteDebugging(!remote));
        new AlertDialog.Builder(this)
                .setItems(labels.toArray(new String[0]), (d, which) -> actions.get(which).run())
                .show();
    }

    /** The apps of HomeDesk's list; the chosen one opens as a new tab in this card. */
    private void showAppPicker() {
        List<SiteStore.Site> apps = new ArrayList<>();
        for (SiteStore.Site s : new SiteStore(this).load())
            if (s.url != null && !s.url.isEmpty())
                apps.add(s);
        if (apps.isEmpty()) {
            Toast.makeText(this, "No apps in the list", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] names = new String[apps.size()];
        for (int i = 0; i < names.length; i++)
            names[i] = apps.get(i).name.isEmpty() ? apps.get(i).url : apps.get(i).name;
        new AlertDialog.Builder(this)
                .setTitle("Open in new tab")
                .setItems(names, (d, which) -> openInNewTab(apps.get(which).url, null)) // apps: always Default
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showDevConsole() {
        Tab t = current;
        t.console.show(this, () -> t.web, tabLabel(t));
    }

    /**
     * Full developer tools (elements, network, ...) from Chrome on a computer: USB debugging on, open chrome://inspect.
     * Applies to every page of this app process; off by default.
     */
    private void setRemoteDebugging(boolean on) {
        getSharedPreferences("ui", MODE_PRIVATE).edit().putBoolean(PREF_REMOTE_DEBUG, on).apply();
        WebView.setWebContentsDebuggingEnabled(on);
        Toast.makeText(this, on ? "Remote debugging on: connect USB, open chrome://inspect in Chrome"
                : "Remote debugging off", Toast.LENGTH_LONG).show();
    }

    private void toggleDesktop() {
        site.desktop = !site.desktop;
        new SiteStore(this).update(site);
        applySiteSettings(); // reloads the page with the other user agent
    }

    /**
     * Desktop site, like Chrome's: a desktop Chrome user agent (and "not mobile" in the user-agent client hints,
     * when this WebView supports setting them). Reloads the page when it changes on an open page.
     */
    private void applyDesktopMode() {
        for (Tab t : tabs)
            applyDesktopMode(t);
    }

    private void applyDesktopMode(Tab t) {
        WebView web = t.web;
        if (web == null || (t.desktopApplied != null && t.desktopApplied == site.desktop))
            return;
        boolean reload = t.desktopApplied != null && web.getUrl() != null;
        t.desktopApplied = site.desktop;
        WebSettings s = web.getSettings();
        s.setUserAgentString(site.desktop ? desktopUserAgent() : null); // null: WebView's own
        if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) {
            try {
                if (defaultUaMetadata == null)
                    defaultUaMetadata = WebSettingsCompat.getUserAgentMetadata(s);
                WebSettingsCompat.setUserAgentMetadata(s, site.desktop
                        ? new UserAgentMetadata.Builder(defaultUaMetadata)
                                .setMobile(false).setPlatform("Linux").setPlatformVersion("").setModel("").build()
                        : defaultUaMetadata);
            } catch (RuntimeException ignored) {
                // client hints stay as they were; the user agent string alone decides for most sites
            }
        }
        if (reload)
            web.reload();
    }

    /** Desktop Chrome on Linux with this WebView's Chrome version (major only, like Chrome's reduced UA). */
    private String desktopUserAgent() {
        Matcher m = Pattern.compile("Chrome/(\\d+)").matcher(WebSettings.getDefaultUserAgent(this));
        String major = m.find() ? m.group(1) : "130";
        return "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/" + major
                + ".0.0.0 Safari/537.36";
    }

    private void applySystemBars() {
        WindowInsetsController c = getWindow().getInsetsController();
        if (c == null)
            return;
        if (site.fullScreen) {
            // swipe from an edge shows the bars for a moment, on top of the page (no layout change)
            c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            c.hide(WindowInsets.Type.systemBars());
        } else {
            c.show(WindowInsets.Type.systemBars());
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && site != null)
            applySystemBars(); // dialogs and the keyboard can bring the bars back
    }

    /**
     * Full screen: the page uses the whole display (bars hidden; transient bars float over it).
     * Otherwise it sits between the status and navigation bars.
     * Keyboard: "resize" shrinks the page to the area above it; "overlay" leaves the page alone
     * (like Chrome's interactive-widget=overlays-content, which Guacamole's mobile-tweaks expects).
     */
    private WindowInsets applyInsets(WindowInsets insets) {
        Insets bars = site.fullScreen ? Insets.NONE
                : insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
        Insets ime = insets.getInsets(WindowInsets.Type.ime());
        int bottom = keyboardOverlay() ? bars.bottom : Math.max(bars.bottom, ime.bottom);
        root.setPadding(bars.left, bars.top, bars.right, bottom);

        boolean nowVisible = insets.isVisible(WindowInsets.Type.ime());
        if (imeVisible && !nowVisible && keyboardOverlay() && web != null) {
            // The page can't see an overlaid keyboard close, so release its text field for it -
            // otherwise the next tap on the field would not bring the keyboard back.
            web.evaluateJavascript("document.activeElement && document.activeElement.blur && document.activeElement.blur()", null);
        }
        imeVisible = nowVisible;
        return WindowInsets.CONSUMED;
    }

    /** (Re)builds the WebView of tab {@code t} and installs its bridges. Shown only if t is the current tab. */
    private void createWebView(Tab t) {
        WebView web = t.web = new WebView(this);
        if (t.profile != null) {
            try {
                WebViewCompat.setProfile(web, t.profile); // before anything else is done with this WebView
            } catch (RuntimeException e) {
                Toast.makeText(this, "Profile unavailable, using Default: " + e.getMessage(), Toast.LENGTH_LONG).show();
                t.profile = null;
            }
        }
        if (t == current)
            this.web = web;
        t.desktopApplied = null; // new WebView: apply the desktop setting without reloading
        web.setBackgroundColor(0xFF000000);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);  // remote desktop audio
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        s.setTextZoom(100);                             // ignore the phone's font size setting
        s.setSupportZoom(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setSupportMultipleWindows(false);             // target=_blank opens in place
        s.setAllowFileAccess(false);
        s.setOffscreenPreRaster(true);                  // draw the page ahead of time: smoother scrolling

        // Keep this page's renderer as important as the app, even in the background, so Android
        // doesn't kill it first and switching back to a site doesn't reload it.
        web.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false);

        CookieManager cookies = Profiles.cookies(t.profile);
        cookies.setAcceptCookie(true);
        cookies.setAcceptThirdPartyCookies(web, true);  // Cloudflare Access login hops domains

        web.setWebViewClient(new Client(t));
        t.console.net.attach(web, url -> Profiles.cookies(t.profile).getCookie(url));
        web.setWebChromeClient(new Chrome(t));
        web.setDownloadListener((url, ua, disposition, mime, length) -> download(t, url, ua, disposition, mime, length));
        web.setOnLongClickListener(v -> onLongPress((WebView) v));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT);
        lp.topMargin = topOffset();
        root.addView(web, 0, lp);
        web.setVisibility(t == current ? View.VISIBLE : View.GONE);
        t.clipboard.install(web);
        if (t.notifications != null)
            t.notifications.install(web);
        t.speech.install(web);
        applyDesktopMode(t);
    }

    // ---- in-card tabs (hold a link › Open in new tab): no address bar, switch/close from the Back menu ----

    private Tab tabOf(WebView view) {
        for (Tab t : tabs)
            if (t.web == view)
                return t;
        return null;
    }

    /** A link's new tab: same profile as the tab it came from ({@code profile}; null = Default). */
    private void openInNewTab(String url, String profile) {
        Tab t = new Tab();
        t.profile = profile;
        t.browser = profile != null; // a profile tab always shows its address bar (and the profile mark)
        t.clipboard = new ClipboardBridge(this, siteHolder);
        t.speech = new SpeechBridge(this);
        tabs.add(t);
        createWebView(t); // hidden until switched to
        switchTo(t);
        t.web.loadUrl(url);
    }

    private void switchTo(Tab t) {
        if (t == current)
            return;
        current.web.setVisibility(View.GONE);
        current = t;
        web = t.web;
        web.setVisibility(View.VISIBLE);
        web.requestFocus();
        pageTitle = t.title;
        progress.setVisibility(View.GONE);
        if (t.error != null)
            showError(t.error);
        else
            hideError();
        updateBrowserBar(web.getUrl());
        Icons.setTaskDescription(this, site, windowLabel());
        refreshTabStrip();
    }

    private void closeTab(Tab t) {
        int i = tabs.indexOf(t);
        if (i <= 0)
            return; // the app's own page stays; "Close <app>" closes the whole card
        if (t == current)
            switchTo(tabs.get(i - 1));
        tabs.remove(t);
        t.clipboard.uninstall();
        t.speech.release();
        root.removeView(t.web);
        t.web.destroy();
        t.web = null;
        refreshTabStrip();
    }

    private void confirmCloseTab(Tab t) {
        new AlertDialog.Builder(this)
                .setTitle("Close tab?")
                .setMessage(tabLabel(t))
                .setPositiveButton("Close", (d, w) -> closeTab(t))
                .setNegativeButton("Cancel", null)
                .show();
    }

    /** Is {@code url} the address {@code base} or something below it (/, ?, # right after it, so /ai matches /ai/x, not /aws)? */
    private static boolean under(String base, String url) {
        String b = base.replaceAll("/+$", "").toLowerCase(java.util.Locale.ROOT);
        String u = url.toLowerCase(java.util.Locale.ROOT);
        return u.equals(b) || u.startsWith(b + "/") || u.startsWith(b + "?") || u.startsWith(b + "#");
    }

    /** The app of HomeDesk's list whose address {@code url} is under (longest match), or null for any other page. */
    private SiteStore.Site appFor(String url) {
        if (url == null)
            return null;
        SiteStore.Site best = null;
        int bestLen = -1;
        for (SiteStore.Site s : new SiteStore(this).load()) {
            if (s.url == null || s.url.isEmpty())
                continue;
            int len = s.url.replaceAll("/+$", "").length();
            if (under(s.url, url) && len > bestLen) {
                best = s;
                bestLen = len;
            }
        }
        return best;
    }

    // ---- address bar: URL or search, like Chrome's ----

    private static final Pattern LOOKS_LIKE_HOST = Pattern.compile(
            "^(localhost|[\\w-]+(\\.[\\w-]+)+|\\d{1,3}(\\.\\d{1,3}){3})(:\\d+)?([/?#]\\S*)?$", Pattern.CASE_INSENSITIVE);
    private static final Pattern LOCAL_HOST = Pattern.compile(
            "^(localhost|\\d{1,3}(\\.\\d{1,3}){3})(:\\d+)?([/?#]\\S*)?$", Pattern.CASE_INSENSITIVE);

    /** What the address bar's text means: a web address (https:// added if missing) or else a Google search. */
    static String omnibox(String input) {
        String s = input == null ? "" : input.trim();
        if (s.isEmpty())
            return "";
        String lower = s.toLowerCase(java.util.Locale.ROOT);
        if (lower.startsWith("http://") || lower.startsWith("https://") || lower.equals("about:blank"))
            return s.indexOf(' ') < 0 ? s : search(s);
        if (LOOKS_LIKE_HOST.matcher(s).matches())
            return (LOCAL_HOST.matcher(s).matches() ? "http://" : "https://") + s;
        return search(s);
    }

    private static String search(String query) {
        return "https://www.google.com/search?q=" + Uri.encode(query);
    }

    private static String displayUrl(String url) {
        return url == null || url.equals("about:blank") ? "" : url;
    }

    // ---- path lock: a tab may only navigate to the locked URL and below it ----

    /** The URL without query and fragment, no trailing slash: https://host/ai/chat?x=1 -> https://host/ai/chat */
    private static String lockBaseOf(String url) {
        Uri u = Uri.parse(url);
        String path = u.getEncodedPath() == null ? "" : u.getEncodedPath().replaceAll("/+$", "");
        return u.getScheme() + "://" + u.getEncodedAuthority() + path;
    }

    private static boolean allowedByLock(Tab t, String url) {
        return t == null || t.lockBase == null || under(t.lockBase, url);
    }

    private void toastLocked(Tab t) {
        Toast.makeText(this, "Locked to " + t.lockBase + " (tab menu › Unlock path)", Toast.LENGTH_LONG).show();
    }

    private void showTabMenu(Tab t) {
        String url = t.web.getUrl();
        boolean http = url != null && (url.startsWith("http://") || url.startsWith("https://"));
        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        if (url != null && !url.equals("about:blank")) {
            labels.add("Copy current URL");
            actions.add(() -> {
                getSystemService(android.content.ClipboardManager.class)
                        .setPrimaryClip(android.content.ClipData.newPlainText("URL", url));
                if (android.os.Build.VERSION.SDK_INT < 33)
                    Toast.makeText(this, "URL copied", Toast.LENGTH_SHORT).show();
            });
        }
        if (t.lockBase != null) {
            labels.add("Unlock path (" + t.lockBase + ")");
            actions.add(() -> {
                t.lockBase = null;
                refreshTabStrip();
            });
        } else if (http) {
            String base = lockBaseOf(url);
            labels.add("Lock path to " + base);
            actions.add(() -> {
                t.lockBase = base;
                t.web.clearHistory(); // back/forward must not leave the lock either
                Toast.makeText(this, "Tab locked to " + base + "/*", Toast.LENGTH_SHORT).show();
                refreshTabStrip();
            });
        }
        if (canChooseProfile(t)) {
            labels.add("Profile: " + Profiles.name(this, t.profile) + "…");
            actions.add(() -> pickProfile("Profile for this tab", t.profile, p -> setTabProfile(t, p)));
        }
        int i = tabs.indexOf(t);
        if (i > 1) {                       // index 0 is the app's own tab: nothing moves in front of it
            labels.add("Move left");
            actions.add(() -> moveTab(t, i - 1));
        }
        if (i > 0 && i < tabs.size() - 1) {
            labels.add("Move right");
            actions.add(() -> moveTab(t, i + 1));
        }
        if (i > 0 && i < tabs.size() - 2) {
            labels.add("Move to end");
            actions.add(() -> moveTab(t, tabs.size() - 1));
        }
        if (t != tabs.get(0)) {
            labels.add("Close tab");
            actions.add(() -> closeTab(t));
        }
        if (labels.isEmpty())
            return;
        new AlertDialog.Builder(this)
                .setTitle(tabLabel(t))
                .setItems(labels.toArray(new String[0]), (d, which) -> actions.get(which).run())
                .show();
    }

    /**
     * "Create new tab": a normal browser tab (address bar always on). With {@code url} (a bookmark) it opens that;
     * without, it is empty: the bookmarks page shows and the address is focused.
     */
    private void createBrowserTab(String url, String profile) {
        Tab t = new Tab();
        t.browser = true;
        t.profile = profile;
        t.clipboard = new ClipboardBridge(this, siteHolder);
        t.speech = new SpeechBridge(this);
        tabs.add(t);
        createWebView(t);
        switchTo(t);
        if (url != null) {
            t.web.loadUrl(url);
            return;
        }
        t.web.loadUrl("about:blank");
        updateBrowserBar("about:blank");
        address.setText("");
        address.requestFocus();
        address.post(() -> getSystemService(android.view.inputmethod.InputMethodManager.class)
                .showSoftInput(address, 0));
    }

    // ---- bookmarks (normal browser tabs; not the app list): ☆ in the address bar, new tab page, suggestions ----

    private BookmarkStore bookmarkStore;

    private BookmarkStore bookmarks() {
        if (bookmarkStore == null)
            bookmarkStore = new BookmarkStore(this);
        return bookmarkStore;
    }

    private static boolean isWebUrl(String url) {
        return url != null && (url.startsWith("http://") || url.startsWith("https://"));
    }

    /** ☆ shows on web pages only; filled while this page is bookmarked. */
    private void updateStar(String url) {
        if (barStar == null)
            return;
        boolean isWeb = isWebUrl(url);
        barStar.setVisibility(isWeb ? View.VISIBLE : View.GONE);
        if (!isWeb)
            return;
        boolean saved = bookmarks().find(url) != null;
        barStar.setImageResource(saved ? R.drawable.ic_star : R.drawable.ic_star_border);
        barStar.setContentDescription(saved ? "Edit bookmark" : "Bookmark this page");
    }

    /** ☆: bookmark the page (name = its title). ★: edit or delete that bookmark. */
    private void onStarTapped() {
        String url = web == null ? null : web.getUrl();
        if (!isWebUrl(url))
            return;
        Runnable changed = () -> {
            updateStar(web == null ? null : web.getUrl());
            fillStartPage();
        };
        BookmarkStore.Bookmark saved = bookmarks().find(url);
        if (saved != null) {
            BookmarksActivity.edit(this, saved, null, changed);
            return;
        }
        String title = current.title != null && url.equals(current.titleUrl) ? current.title : web.getTitle();
        if (title == null || title.isEmpty() || title.startsWith("http")) {
            String host = Uri.parse(url).getHost();
            title = host != null ? host : url;
        }
        bookmarks().add(title, url, current.icon);
        changed.run();
        Toast.makeText(this, "Bookmarked. Tap ★ to edit", Toast.LENGTH_SHORT).show();
    }

    /** Full-screen button menu / hold ☆: all bookmarks; the chosen one opens in a new browser tab of this card. */
    private void showBookmarkPicker() {
        List<BookmarkStore.Bookmark> list = bookmarks().load();
        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle("Bookmarks")
                .setNegativeButton("Cancel", null)
                .setNeutralButton("Manage", (d, w) -> startActivity(new Intent(this, BookmarksActivity.class)));
        if (list.isEmpty()) {
            b.setMessage("No bookmarks yet. Tap ☆ in a browser tab's address bar to save a page.");
        } else {
            String[] names = new String[list.size()];
            for (int i = 0; i < names.length; i++)
                names[i] = list.get(i).label();
            b.setItems(names, (d, which) -> createBrowserTab(list.get(which).url, current.profile));
        }
        b.show();
    }

    /** One bookmark row (dark, like the browser bar): favicon, name, host. */
    private LinearLayout bookmarkRow(BookmarkStore.Bookmark bm, int iconDp) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(Icons.dp(this, 52));
        row.setPadding(Icons.dp(this, 16), Icons.dp(this, 6), Icons.dp(this, 16), Icons.dp(this, 6));
        android.util.TypedValue tv = new android.util.TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true);
        row.setBackgroundResource(tv.resourceId);

        int px = Icons.dp(this, iconDp);
        android.widget.ImageView icon = new android.widget.ImageView(this);
        icon.setImageBitmap(BookmarkStore.icon(bm, px));
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(px, px);
        iconLp.setMarginEnd(Icons.dp(this, 14));
        row.addView(icon, iconLp);

        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.VERTICAL);
        TextView name = new TextView(this);
        name.setText(bm.label());
        name.setTextSize(15);
        name.setTextColor(0xFFE8EAED);
        name.setSingleLine();
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        TextView host = new TextView(this);
        host.setText(bm.host());
        host.setTextSize(12);
        host.setTextColor(0xFF9AA0A6);
        host.setSingleLine();
        host.setEllipsize(android.text.TextUtils.TruncateAt.END);
        text.addView(name);
        text.addView(host);
        row.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        return row;
    }

    /** New tab page: the bookmarks, shown over an empty browser tab (about:blank). */
    private void buildStartPage() {
        startPage = new android.widget.ScrollView(this);
        startPage.setBackgroundColor(0xFF202124);
        startPage.setFillViewport(true);
        startList = new LinearLayout(this);
        startList.setOrientation(LinearLayout.VERTICAL);
        startList.setPadding(0, Icons.dp(this, 8), 0, Icons.dp(this, 24));
        startPage.addView(startList, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        startPage.setVisibility(View.GONE);
        root.addView(startPage, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void updateStartPage(String url) {
        if (startPage == null)
            return;
        boolean show = current.browser && (url == null || url.equals("about:blank")) && current.error == null;
        if (show && startPage.getVisibility() != View.VISIBLE)
            fillStartPage();
        startPage.setVisibility(show ? View.VISIBLE : View.GONE);
    }

    private void fillStartPage() {
        if (startList == null)
            return;
        startList.removeAllViews();
        TextView heading = new TextView(this);
        heading.setText("Bookmarks");
        heading.setTextSize(13);
        heading.setTextColor(0xFF8AB4F8);
        heading.setPadding(Icons.dp(this, 16), Icons.dp(this, 8), Icons.dp(this, 16), Icons.dp(this, 4));
        startList.addView(heading);
        List<BookmarkStore.Bookmark> list = bookmarks().load();
        if (list.isEmpty()) {
            TextView none = new TextView(this);
            none.setText("No bookmarks yet. Open a page and tap ☆ in the address bar to save it here.");
            none.setTextSize(14);
            none.setTextColor(0xFF9AA0A6);
            none.setPadding(Icons.dp(this, 16), Icons.dp(this, 8), Icons.dp(this, 16), Icons.dp(this, 8));
            startList.addView(none);
        }
        for (BookmarkStore.Bookmark bm : list) {
            LinearLayout row = bookmarkRow(bm, 28);
            row.setOnClickListener(v -> go(bm.url));
            row.setOnLongClickListener(v -> {
                showStartPageMenu(bm);
                return true;
            });
            row.setOnContextClickListener(v -> {
                showStartPageMenu(bm);
                return true;
            });
            startList.addView(row);
        }
        TextView manage = new TextView(this);
        manage.setText("Manage bookmarks");
        manage.setTextSize(14);
        manage.setTextColor(0xFF8AB4F8);
        manage.setPadding(Icons.dp(this, 16), Icons.dp(this, 16), Icons.dp(this, 16), Icons.dp(this, 16));
        manage.setOnClickListener(v -> startActivity(new Intent(this, BookmarksActivity.class)));
        startList.addView(manage);
    }

    /** Hold a bookmark on the new tab page. */
    private void showStartPageMenu(BookmarkStore.Bookmark bm) {
        String[] labels = {"Open in new tab", "Open in new card", "Edit", "Copy address", "Delete"};
        new AlertDialog.Builder(this)
                .setTitle(bm.label())
                .setItems(labels, (d, which) -> {
                    switch (which) {
                        case 0: createBrowserTab(bm.url, current.profile); break;
                        case 1: BookmarksActivity.open(this, bm.url, current.profile); break;
                        case 2: BookmarksActivity.edit(this, bm, null, this::fillStartPage); break;
                        case 3: BookmarksActivity.copy(this, bm.url); break;
                        case 4: BookmarksActivity.confirmDelete(this, bm, this::fillStartPage); break;
                    }
                })
                .show();
    }

    /** Bookmarks matching what was typed, under the address bar (Enter still opens the typed text). */
    private void showSuggestions(String typed) {
        if (suggestBox == null)
            return;
        String q = typed.trim();
        List<BookmarkStore.Bookmark> hits = q.isEmpty() || (web != null && q.equals(displayUrl(web.getUrl())))
                ? new ArrayList<>() : bookmarks().search(q, 6);
        suggestBox.removeAllViews();
        for (BookmarkStore.Bookmark bm : hits) {
            LinearLayout row = bookmarkRow(bm, 20);
            row.setMinimumHeight(Icons.dp(this, 48));
            row.setOnClickListener(v -> go(bm.url));
            suggestBox.addView(row);
        }
        suggestBox.setVisibility(hits.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void hideSuggestions() {
        if (suggestBox != null)
            suggestBox.setVisibility(View.GONE);
    }

    // ---- profiles (Profiles): separate logins / site data per tab; apps of the list always use Default ----

    private TextView profileBadge;        // profile letter at the start of the address bar (not shown for Default)
    private GradientDrawable addressBg;

    /** The app's own page always stays in Default; other tabs (links, browser tabs, cards) can change profile. */
    private boolean canChooseProfile(Tab t) {
        return Profiles.supported() && (isTab || t != tabs.get(0)) && (t.profile != null || Profiles.any(this));
    }

    /** Runs {@code then} with the chosen profile; asks only when there are profiles besides Default. */
    private void withProfile(String title, java.util.function.Consumer<String> then) {
        if (!Profiles.any(this))
            then.accept(null);
        else
            pickProfile(title, current.profile, then);
    }

    private void pickProfile(String title, String selected, java.util.function.Consumer<String> then) {
        List<String> ids = new ArrayList<>();
        List<String> names = new ArrayList<>();
        ids.add(null);
        names.add(Profiles.DEFAULT_NAME);
        for (Profiles.Meta m : Profiles.list(this)) {
            ids.add(m.id);
            names.add(m.name);
        }
        int checked = Math.max(0, ids.indexOf(selected));
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setSingleChoiceItems(names.toArray(new String[0]), checked, (d, which) -> {
                    d.dismiss();
                    then.accept(ids.get(which));
                })
                .setNeutralButton("Manage", (d, w) -> startActivity(new Intent(this, ProfilesActivity.class)))
                .setNegativeButton("Cancel", null)
                .show();
    }

    /**
     * Moves tab {@code t} to another profile: WebView can't change a page's profile, so the tab gets a new
     * WebView and reloads its address there (its back/forward history is lost).
     */
    private void setTabProfile(Tab t, String profile) {
        if (java.util.Objects.equals(t.profile, profile) || t.web == null)
            return;
        String url = t.web.getUrl();
        t.clipboard.uninstall();
        t.speech.uninstall();
        root.removeView(t.web);
        t.web.destroy();
        t.profile = profile;
        t.browser = true;           // the address bar shows which profile the tab is in
        t.title = null;
        t.icon = null;
        t.error = null;
        createWebView(t);
        t.web.loadUrl(url == null ? "about:blank" : url);
        applyBarLayout();
        if (t == current) {
            hideError();
            updateBrowserBar(t.web.getUrl() == null ? url : t.web.getUrl());
        }
        refreshTabStrip();
        Toast.makeText(this, "Tab now uses profile " + Profiles.name(this, profile), Toast.LENGTH_SHORT).show();
    }

    /** Profile marks of the current tab in the address bar: a coloured letter and outline (none for Default). */
    private void updateProfileMarks() {
        if (profileBadge == null || addressBg == null)
            return;
        String p = current.profile;
        if (p == null) {
            profileBadge.setVisibility(View.GONE);
            addressBg.setStroke(0, 0);
            return;
        }
        int colour = Profiles.color(this, p);
        GradientDrawable dot = new GradientDrawable();
        dot.setShape(GradientDrawable.OVAL);
        dot.setColor(colour);
        profileBadge.setBackground(dot);
        profileBadge.setText(Profiles.letter(this, p));
        profileBadge.setContentDescription("Profile " + Profiles.name(this, p));
        profileBadge.setVisibility(View.VISIBLE);
        addressBg.setStroke(Icons.dp(this, 2), colour);
    }

    /** Tab name: the web page's title; until it has one, the app's name (for an app's page) or the host. */
    private String tabLabel(Tab t) {
        if (t.title != null && !t.title.isEmpty() && !t.title.startsWith("http"))
            return t.title;
        String url = t.web.getUrl();
        SiteStore.Site app = appFor(url);
        if (app != null)
            return app.name.isEmpty() ? app.url : app.name;
        String host = url == null ? null : Uri.parse(url).getHost();
        return host != null ? host : (tabs.indexOf(t) == 0 ? site.name : "New tab");
    }

    // ---- tab strip on top (only while the card has more than one tab) ----

    private void buildTabStrip() {
        strip = new android.widget.HorizontalScrollView(this);
        strip.setHorizontalScrollBarEnabled(false);
        strip.setBackgroundColor(0xFF16181B);
        stripRow = new LinearLayout(this);
        stripRow.setOrientation(LinearLayout.HORIZONTAL);
        stripRow.setGravity(Gravity.CENTER_VERTICAL);
        int p = Icons.dp(this, 4);
        stripRow.setPadding(p, p, p, p);
        strip.addView(stripRow, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        strip.setVisibility(View.GONE);
        root.addView(strip, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                Icons.dp(this, STRIP_DP), Gravity.TOP));
    }

    /** Favicon of the tab's page; else the app's letter icon, else a grey circle with the host's first letter. */
    private Bitmap tabIcon(Tab t, int px) {
        if (t.icon != null)
            return Bitmap.createScaledBitmap(t.icon, px, px, true);
        SiteStore.Site app = appFor(t.web.getUrl());
        if (app != null)
            return Icons.bitmap(app, px, true);
        SiteStore.Site grey = new SiteStore.Site();
        String host = Uri.parse(t.web.getUrl() == null ? "" : t.web.getUrl()).getHost();
        grey.id = 7; // Icons.COLORS[7] = grey
        grey.name = host == null ? "?" : host;
        return Icons.bitmap(grey, px, true);
    }

    private void refreshTabStrip() {
        if (strip == null)
            return;
        if (stripDragging) {          // titles/icons can change mid-drag: don't pull the chips away under the finger
            stripRefreshPending = true;
            return;
        }
        boolean show = tabs.size() > 1;
        if (show != stripShown) {
            stripShown = show;
            applyBarLayout();
        }
        if (!show)
            return;
        stripRow.removeAllViews();
        int icon = Icons.dp(this, 16);
        View selected = null;
        for (Tab t : new ArrayList<>(tabs)) {
            boolean isCurrent = t == current;
            LinearLayout chip = new LinearLayout(this);
            chip.setOrientation(LinearLayout.HORIZONTAL);
            chip.setGravity(Gravity.CENTER_VERTICAL);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(isCurrent ? 0xFF3C4043 : 0xFF26282B);
            if (t.profile != null)  // profile tab: outlined in the profile's colour
                bg.setStroke(Icons.dp(this, 2), Profiles.color(this, t.profile));
            bg.setCornerRadius(Icons.dp(this, 14));
            chip.setBackground(bg);
            chip.setPadding(Icons.dp(this, 10), 0, Icons.dp(this, t == tabs.get(0) ? 12 : 4), 0);
            if (t == tabs.get(0)) {                 // the app's own tab always stays first: no dragging
                chip.setOnClickListener(v -> switchTo(t));
                chip.setOnLongClickListener(v -> {  // touch and hold, or right-click: tab menu
                    showTabMenu(t);
                    return true;
                });
                chip.setOnContextClickListener(v -> {
                    showTabMenu(t);
                    return true;
                });
            } else {
                chip.setOnTouchListener(new TabChipTouch(t)); // tap, hold > menu, hold and drag > reorder
            }

            android.widget.ImageView fav = new android.widget.ImageView(this);
            fav.setImageBitmap(tabIcon(t, icon));
            chip.addView(fav, new LinearLayout.LayoutParams(icon, icon));

            TextView name = new TextView(this);
            name.setText((t.lockBase != null ? "🔒 " : "") + tabLabel(t));
            name.setTextSize(13);
            name.setTextColor(isCurrent ? 0xFFFFFFFF : 0xFFBDC1C6);
            name.setSingleLine();
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            name.setMaxWidth(Icons.dp(this, 140));
            name.setPadding(Icons.dp(this, 6), 0, 0, 0);
            chip.addView(name);

            if (t != tabs.get(0)) { // the app's own page can't be closed from here
                TextView close = new TextView(this);
                close.setText("✕");
                close.setTextSize(13);
                close.setTextColor(0xFF9AA0A6);
                close.setGravity(Gravity.CENTER);
                close.setOnClickListener(v -> confirmCloseTab(t)); // easy to hit by accident in the strip
                chip.addView(close, new LinearLayout.LayoutParams(Icons.dp(this, 28), ViewGroup.LayoutParams.MATCH_PARENT));
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.MATCH_PARENT);
            lp.setMargins(Icons.dp(this, 2), 0, Icons.dp(this, 2), 0);
            stripRow.addView(chip, lp);
            if (isCurrent)
                selected = chip;
        }
        View s = selected;
        if (s != null && stripScrolledTo != current) { // bring a newly selected tab into view, but don't fight manual scrolling
            stripScrolledTo = current;
            strip.post(() -> strip.smoothScrollTo(Math.max(0, s.getLeft() - Icons.dp(this, 24)), 0));
        }
    }

    /** Puts tab {@code t} at {@code to} (1..last; the app's own tab stays at 0). */
    private void moveTab(Tab t, int to) {
        int from = tabs.indexOf(t);
        to = Math.max(1, Math.min(tabs.size() - 1, to));
        if (from <= 0 || from == to)
            return;
        tabs.remove(from);
        tabs.add(to, t);
        refreshTabStrip();
    }

    /**
     * Touch on an extra tab's chip in the strip. Tap: switch. Touch and hold: the chip lifts; release without
     * moving for the tab menu, or drag sideways to reorder (the strip scrolls at its ends).
     * Mouse/touchpad: click and drag moves right away; right click: menu.
     */
    private class TabChipTouch implements View.OnTouchListener {
        private final Tab tab;
        private View chip;
        private float downX, downY, lastRawX;
        private int startScroll, from, target;
        private boolean lifted, dragging, mouse, menuShown;
        private final int slop = android.view.ViewConfiguration.get(WebActivity.this).getScaledTouchSlop();
        private final Runnable hold = () -> {
            lift();
            chip.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
        };
        private final Runnable autoScroll = new Runnable() {
            @Override
            public void run() {
                int step = edgeStep(lastRawX);
                if (!dragging || step == 0)
                    return;
                strip.scrollBy(step, 0);
                follow(lastRawX);
                strip.postOnAnimation(this);
            }
        };

        TabChipTouch(Tab tab) {
            this.tab = tab;
        }

        @Override
        public boolean onTouch(View v, MotionEvent e) {
            chip = v;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = lastRawX = e.getRawX();
                    downY = e.getRawY();
                    startScroll = strip.getScrollX();
                    lifted = dragging = menuShown = false;
                    mouse = e.isFromSource(android.view.InputDevice.SOURCE_MOUSE);
                    if ((e.getButtonState() & MotionEvent.BUTTON_SECONDARY) != 0) { // right click
                        menuShown = true;
                        showTabMenu(tab);
                        return true;
                    }
                    v.setPressed(true);
                    if (mouse)
                        strip.requestDisallowInterceptTouchEvent(true); // a mouse drag moves the tab, not the strip
                    v.postDelayed(hold, android.view.ViewConfiguration.getLongPressTimeout());
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (menuShown)
                        return true;
                    lastRawX = e.getRawX();
                    float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                    if (!dragging && Math.hypot(dx, dy) > slop) {
                        if (lifted || mouse) {
                            v.removeCallbacks(hold);
                            if (!lifted)
                                lift();
                            startDrag();
                        } else {
                            v.removeCallbacks(hold); // moved before the hold: a normal swipe (the strip scrolls)
                            v.setPressed(false);
                        }
                    }
                    if (dragging) {
                        follow(lastRawX);
                        strip.removeCallbacks(autoScroll);
                        if (edgeStep(lastRawX) != 0)
                            strip.postOnAnimation(autoScroll);
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    v.removeCallbacks(hold);
                    v.setPressed(false);
                    if (menuShown) {
                        // right click already showed the menu
                    } else if (dragging) {
                        endDrag(true);
                    } else if (lifted) {
                        drop();
                        showTabMenu(tab);    // held without moving: tab menu (on release)
                    } else {
                        switchTo(tab);
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    v.removeCallbacks(hold);
                    v.setPressed(false);
                    if (dragging)
                        endDrag(false);
                    else if (lifted)
                        drop();
                    return true;
            }
            return false;
        }

        private void lift() {
            lifted = true;
            strip.requestDisallowInterceptTouchEvent(true);
            chip.animate().scaleX(1.08f).scaleY(1.08f).translationZ(Icons.dp(WebActivity.this, 8)).setDuration(100).start();
        }

        private void drop() {
            chip.animate().scaleX(1f).scaleY(1f).translationZ(0).setDuration(100).start();
        }

        private void startDrag() {
            dragging = true;
            stripDragging = true;
            from = target = tabs.indexOf(tab);
        }

        /** Scroll speed while the finger is near an end of the strip (0 elsewhere). */
        private int edgeStep(float rawX) {
            int[] loc = new int[2];
            strip.getLocationOnScreen(loc);
            int zone = Icons.dp(WebActivity.this, 40), step = Icons.dp(WebActivity.this, 8);
            if (rawX < loc[0] + zone && strip.canScrollHorizontally(-1))
                return -step;
            if (rawX > loc[0] + strip.getWidth() - zone && strip.canScrollHorizontally(1))
                return step;
            return 0;
        }

        /** Chip follows the finger (sideways only, never in front of the app's own tab); the others make room. */
        private void follow(float rawX) {
            int n = stripRow.getChildCount();
            if (n != tabs.size() || n < 2)
                return;
            View first = stripRow.getChildAt(1), last = stripRow.getChildAt(n - 1);
            float tx = rawX - downX + strip.getScrollX() - startScroll;
            float minLeft = first.getLeft(), maxLeft = last.getRight() - chip.getWidth();
            tx = Math.max(minLeft - chip.getLeft(), Math.min(maxLeft - chip.getLeft(), tx));
            chip.setTranslationX(tx);

            float center = chip.getLeft() + tx + chip.getWidth() / 2f;
            int to = 1;
            for (int i = 1; i < n; i++) {
                View c = stripRow.getChildAt(i);
                if (c != chip && c.getLeft() + c.getWidth() / 2f < center)
                    to++;
            }
            if (to == target)
                return;
            target = to;
            float slot = chip.getWidth() + Icons.dp(WebActivity.this, 4); // chip + its 2dp margins
            for (int i = 1; i < n; i++) {
                View c = stripRow.getChildAt(i);
                if (c == chip)
                    continue;
                float shift = (i < from && i >= to) ? slot : (i > from && i <= to) ? -slot : 0;
                c.animate().translationX(shift).setDuration(120).start();
            }
        }

        private void endDrag(boolean keep) {
            strip.removeCallbacks(autoScroll);
            dragging = false;
            stripDragging = false;
            stripRefreshPending = false;
            if (keep && target != from && tabs.contains(tab)) {
                tabs.remove(tab);
                tabs.add(Math.min(target, tabs.size()), tab);
            }
            refreshTabStrip(); // rebuilds the chips in the new order (and drops all drag offsets)
        }
    }

    private void showTabList() {
        String[] names = new String[tabs.size()];
        for (int i = 0; i < names.length; i++)
            names[i] = (tabs.get(i) == current ? "● " : "") + (tabs.get(i).lockBase != null ? "🔒 " : "") + tabLabel(tabs.get(i))
                    + (tabs.get(i).profile != null ? "  · " + Profiles.name(this, tabs.get(i).profile) : "");
        new AlertDialog.Builder(this)
                .setTitle("Tabs")
                .setItems(names, (d, which) -> switchTo(tabs.get(which)))
                .setNegativeButton("Cancel", null)
                .show();
    }

    // ---- back button: a menu, never a silent exit ----

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        boolean extraTab = current != tabs.get(0);
        if (web != null && web.canGoBack()) {
            labels.add("Go back a page");
            actions.add(web::goBack);
        }
        if (tabs.size() > 1) {
            labels.add("Tabs (" + tabs.size() + ")");
            actions.add(this::showTabList);
        }
        if (extraTab) {
            Tab t = current;
            labels.add("Close this tab");
            actions.add(() -> closeTab(t));
        }
        labels.add(site.fullScreen ? "Exit full screen" : "Full screen");
        actions.add(this::toggleFullScreen);
        labels.add(site.desktop ? "Mobile site" : "Desktop site");
        actions.add(this::toggleDesktop);
        labels.add("Reload");
        actions.add(() -> { hideError(); web.reload(); });
        labels.add("Hard reload (ignore cache)");
        actions.add(this::hardReload);
        labels.add("All apps");
        actions.add(() -> startActivity(new Intent(this, MainActivity.class)
                .putExtra(MainActivity.EXTRA_SHOW_LIST, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)));
        if ((isTab || extraTab) && web != null && web.getUrl() != null) {
            String url = web.getUrl();
            labels.add("Open in default browser");
            actions.add(() -> openInBrowser(url));
        }
        labels.add(isTab ? "Close card" : "Close " + site.name);
        actions.add(this::finishAndRemoveTask);

        new AlertDialog.Builder(this)
                .setTitle(windowLabel())
                .setItems(labels.toArray(new String[0]), (d, which) -> actions.get(which).run())
                .setNegativeButton("Stay here", null)
                .show();
    }

    // ---- hard reload: fetch everything fresh from the server ----

    private static final String CLEAR_PAGE_CACHES =
            "(async () => {"
            + " try { for (const r of await navigator.serviceWorker.getRegistrations()) await r.unregister(); } catch (e) {}"
            + " try { for (const k of await caches.keys()) await caches.delete(k); } catch (e) {}"
            + "})()";
    private boolean noCacheUntilLoaded;

    /**
     * Like Ctrl+Shift+R in a desktop browser: drop this page's service workers and Cache Storage (offline
     * copies a normal reload keeps serving), then reload with the HTTP cache bypassed for the page and
     * everything it loads. Cookies and logins are kept.
     */
    private void hardReload() {
        hideError();
        Toast.makeText(this, "Reloading without cache", Toast.LENGTH_SHORT).show();
        web.evaluateJavascript(CLEAR_PAGE_CACHES, null);
        setCacheMode(WebSettings.LOAD_NO_CACHE);
        noCacheUntilLoaded = true;
        // give the async cleanup a moment before the page (and its scripts) go away
        handler.postDelayed(() -> {
            if (web != null)
                web.reload();
        }, 400);
    }

    private void setCacheMode(int mode) {
        if (web != null)
            web.getSettings().setCacheMode(mode);
        ServiceWorkerController.getInstance().getServiceWorkerWebSettings().setCacheMode(mode);
    }

    // ---- hold on a link: new card / new tab / default browser / copy ----

    private boolean onLongPress(WebView view) {
        WebView.HitTestResult hit = view.getHitTestResult();
        switch (hit.getType()) {
            case WebView.HitTestResult.SRC_ANCHOR_TYPE:
                if (hit.getExtra() == null || hit.getExtra().startsWith("javascript:"))
                    return false;
                showLinkMenu(hit.getExtra());
                return true;
            case WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE: // image inside a link: ask for the link's href
                view.requestFocusNodeHref(linkHandler.obtainMessage());
                return true;
            default:
                return false; // not a link: normal long press (text selection, remote right-click ...)
        }
    }

    private void showLinkMenu(String url) {
        if (url.startsWith("javascript:"))
            return;
        boolean webLink = url.startsWith("http://") || url.startsWith("https://");
        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        if (webLink) {
            String profile = current.profile;
            labels.add("Open in new card");
            actions.add(() -> startActivity(Icons.tabIntent(this, site, url).putExtra(Profiles.EXTRA_PROFILE, profile),
                    android.app.ActivityOptions.makeCustomAnimation(this, 0, 0).toBundle()));
            labels.add("Open in new tab");
            actions.add(() -> openInNewTab(url, profile));
            if (Profiles.any(this)) {
                labels.add("Open in new tab as…");
                actions.add(() -> pickProfile("Open in new tab as", profile, p -> openInNewTab(url, p)));
            }
        }
        labels.add(webLink ? "Open in default browser" : "Open with another app");
        actions.add(() -> openInBrowser(url));
        labels.add("Copy link address");
        actions.add(() -> {
            getSystemService(android.content.ClipboardManager.class)
                    .setPrimaryClip(android.content.ClipData.newPlainText("Link", url));
            if (android.os.Build.VERSION.SDK_INT < 33) // newer Android shows its own "copied" notice
                Toast.makeText(this, "Link copied", Toast.LENGTH_SHORT).show();
        });
        new AlertDialog.Builder(this)
                .setTitle(url.length() > 120 ? url.substring(0, 117) + "..." : url)
                .setItems(labels.toArray(new String[0]), (d, which) -> actions.get(which).run())
                .show();
    }

    private void openInBrowser(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "No app can open this link", Toast.LENGTH_SHORT).show();
        }
    }

    // ---- tabs: browser bar while outside the app's address ----

    /** Is {@code url} under the configured address (same prefix) of any app listed in HomeDesk? */
    private boolean inAnyApp(String url) {
        return url == null || appFor(url) != null;
    }

    /** Pages outside the app (in a tab) are normal web pages: let the keyboard push them up. */
    private boolean keyboardOverlay() {
        return site.keyboardOverlay && !barShown;
    }

    private String windowLabel() {
        if (!isTab)
            return site.name;
        if (pageTitle != null && !pageTitle.isEmpty() && !pageTitle.startsWith("http"))
            return pageTitle;
        String url = web != null && web.getUrl() != null ? web.getUrl() : tabStartUrl;
        String host = url == null ? null : Uri.parse(url).getHost();
        return host != null ? host : site.name;
    }

    private ImageButton barButton(int icon, String description, View.OnClickListener click) {
        ImageButton b = new ImageButton(this);
        b.setImageResource(icon);
        b.setContentDescription(description);
        android.util.TypedValue tv = new android.util.TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true);
        b.setBackgroundResource(tv.resourceId);
        b.setOnClickListener(click);
        int size = Icons.dp(this, 44);
        bar.addView(b, new LinearLayout.LayoutParams(size, size));
        return b;
    }

    private void buildBrowserBar() {
        bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(0xFF202124);
        bar.setPadding(Icons.dp(this, 2), 0, Icons.dp(this, 2), 0);
        barBack = barButton(R.drawable.ic_arrow_back, "Back", v -> { if (web.canGoBack()) web.goBack(); });
        barForward = barButton(R.drawable.ic_arrow_forward, "Forward", v -> { if (web.canGoForward()) web.goForward(); });

        profileBadge = new TextView(this);
        profileBadge.setGravity(Gravity.CENTER);
        profileBadge.setTextColor(0xFFFFFFFF);
        profileBadge.setTextSize(13);
        profileBadge.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        profileBadge.setVisibility(View.GONE);
        profileBadge.setOnClickListener(v -> {
            Tab t = current;
            if (canChooseProfile(t))
                pickProfile("Profile for this tab", t.profile, p -> setTabProfile(t, p));
            else
                Toast.makeText(this, "Profile " + Profiles.name(this, t.profile), Toast.LENGTH_SHORT).show();
        });
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(Icons.dp(this, 26), Icons.dp(this, 26));
        badgeLp.setMargins(Icons.dp(this, 4), 0, 0, 0);
        bar.addView(profileBadge, badgeLp);

        address = new EditText(this);
        address.setSingleLine();
        address.setTextSize(15);
        address.setTextColor(0xFFE8EAED);
        address.setHintTextColor(0xFF9AA0A6);
        address.setHint("Web address");
        address.setSelectAllOnFocus(true);
        address.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        address.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_GO);
        GradientDrawable field = addressBg = new GradientDrawable();
        field.setColor(0xFF303134);
        field.setCornerRadius(Icons.dp(this, 18));
        address.setBackground(field);
        address.setPadding(Icons.dp(this, 14), 0, Icons.dp(this, 14), 0);
        address.setOnEditorActionListener((v, actionId, event) -> {
            go(omnibox(address.getText().toString()));
            return true;
        });
        address.setOnFocusChangeListener((v, focused) -> {
            if (!focused && web != null) {
                address.setText(displayUrl(web.getUrl())); // drop unfinished edits
                hideSuggestions();
            }
        });
        address.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override
            public void afterTextChanged(android.text.Editable s) {
                if (address.hasFocus())
                    showSuggestions(s.toString());
            }
        });
        LinearLayout.LayoutParams fieldLp = new LinearLayout.LayoutParams(0, Icons.dp(this, 36), 1);
        fieldLp.setMargins(Icons.dp(this, 4), 0, Icons.dp(this, 4), 0);
        bar.addView(address, fieldLp);

        barStar = barButton(R.drawable.ic_star_border, "Bookmark this page", v -> onStarTapped());
        barStar.setOnLongClickListener(v -> { // hold the star: all bookmarks
            showBookmarkPicker();
            return true;
        });
        barButton(R.drawable.ic_refresh, "Reload", v -> { hideError(); web.reload(); });

        bar.setVisibility(View.GONE);
        root.addView(bar, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                Icons.dp(this, 48), Gravity.TOP));

        suggestBox = new LinearLayout(this);
        suggestBox.setOrientation(LinearLayout.VERTICAL);
        suggestBox.setBackgroundColor(0xFF292A2D);
        suggestBox.setElevation(Icons.dp(this, 8));
        suggestBox.setVisibility(View.GONE);
        root.addView(suggestBox, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP));
    }

    /** Address bar (typed or a suggestion): open {@code url} in this tab, unless its path lock forbids it. */
    private void go(String url) {
        if (!url.isEmpty()) {
            if (allowedByLock(current, url))
                web.loadUrl(url);
            else
                toastLocked(current);
        }
        address.clearFocus();
        hideSuggestions();
        getSystemService(android.view.inputmethod.InputMethodManager.class)
                .hideSoftInputFromWindow(address.getWindowToken(), 0);
    }

    private void updateBrowserBar(String url) {
        if (bar == null || web == null)
            return;
        // Browser bar: only on a card opened from a link, or on an extra in-card tab, and only while the page is
        // not under any app listed in HomeDesk (those look like the app itself). Other web pages get a normal browser bar.
        boolean show = current.browser || ((isTab || current != tabs.get(0)) && !inAnyApp(url));
        if (show != barShown) {
            barShown = show;
            applyBarLayout();
            root.requestApplyInsets(); // keyboard mode depends on it
        }
        if (isTab)
            Icons.setTaskDescription(this, site, windowLabel());
        updateStartPage(url);
        if (!barShown) {
            hideSuggestions();
            return;
        }
        if (!address.hasFocus())
            address.setText(displayUrl(url));
        updateStar(url);
        updateProfileMarks();
        barBack.setEnabled(web.canGoBack());
        barBack.setAlpha(web.canGoBack() ? 1f : 0.35f);
        barForward.setEnabled(web.canGoForward());
        barForward.setAlpha(web.canGoForward() ? 1f : 0.35f);
    }

    private static final int STRIP_DP = 38;

    /** Space taken at the top by the tab strip and the browser bar. */
    private int topOffset() {
        return (stripShown ? Icons.dp(this, STRIP_DP) : 0) + (barShown ? Icons.dp(this, 48) : 0);
    }

    /** Page, progress line and error box sit below the tab strip and the browser bar while they show. */
    private void applyBarLayout() {
        bar.setVisibility(barShown ? View.VISIBLE : View.GONE);
        strip.setVisibility(stripShown ? View.VISIBLE : View.GONE);
        FrameLayout.LayoutParams barLp = (FrameLayout.LayoutParams) bar.getLayoutParams();
        barLp.topMargin = stripShown ? Icons.dp(this, STRIP_DP) : 0;
        bar.setLayoutParams(barLp);
        int top = topOffset();
        List<View> below = new ArrayList<>();
        for (Tab t : tabs)
            below.add(t.web);
        below.add(progress);
        below.add(errorView);
        below.add(startPage);
        below.add(suggestBox);
        for (View v : below) {
            if (v == null)
                continue;
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) v.getLayoutParams();
            lp.topMargin = top;
            v.setLayoutParams(lp);
        }
    }

    // ---- page errors ----

    private void buildErrorView() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setBackgroundColor(0xFF111111);
        int p = Icons.dp(this, 32);
        box.setPadding(p, p, p, p);
        errorText = new TextView(this);
        errorText.setTextColor(0xFFEEEEEE);
        errorText.setTextSize(16);
        errorText.setGravity(Gravity.CENTER);
        Button retry = new Button(this);
        retry.setText("Try again");
        retry.setOnClickListener(v -> { hideError(); web.reload(); });
        Button sites = new Button(this);
        sites.setText("All apps");
        sites.setOnClickListener(v -> startActivity(new Intent(this, MainActivity.class)
                .putExtra(MainActivity.EXTRA_SHOW_LIST, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)));
        box.addView(errorText);
        box.addView(retry);
        box.addView(sites);
        errorView = box;
        errorView.setVisibility(View.GONE);
        root.addView(errorView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void showError(String message) {
        errorText.setText("Can't open " + (browserCard ? "this page" : site.name) + "\n\n" + message + "\n");
        errorView.setVisibility(View.VISIBLE);
    }

    private void hideError() {
        errorView.setVisibility(View.GONE);
    }

    private final class Client extends WebViewClient {
        private final Tab tab;

        Client(Tab tab) {
            this.tab = tab;
        }

        @Override
        public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
            tab.console.net.onRequest(request); // developer console › Network (only while recording)
            return null;
        }

        @Override
        public void onReceivedHttpError(WebView view, WebResourceRequest request, WebResourceResponse response) {
            tab.console.net.onHttpError(request, response);
        }

        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            Uri uri = request.getUrl();
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase();
            Tab locked = tabOf(view);
            if (request.isForMainFrame() && (scheme.equals("http") || scheme.equals("https"))
                    && !allowedByLock(locked, uri.toString())) {
                toastLocked(locked); // path lock: stay under the locked address (also stops redirects out of it)
                return true;
            }
            if (scheme.equals("http") || scheme.equals("https") || scheme.equals("about")
                    || scheme.equals("data") || scheme.equals("blob") || scheme.equals("javascript"))
                return false;
            try { // mailto:, tel:, intent: ... -> the app that handles it
                Intent i = scheme.equals("intent") ? Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME)
                        : new Intent(Intent.ACTION_VIEW, uri);
                i.addCategory(Intent.CATEGORY_BROWSABLE).setComponent(null).setSelector(null);
                startActivity(i);
            } catch (Exception e) {
                Toast.makeText(WebActivity.this, "No app can open this link", Toast.LENGTH_SHORT).show();
            }
            return true;
        }

        @Override
        public void onPageStarted(WebView view, String url, Bitmap favicon) {
            Tab t = tabOf(view);
            if (t == null)
                return;
            t.error = null;
            if (url != null && !url.equals(t.titleUrl)) { // another page: forget the old title and favicon (a reload keeps them)
                t.icon = null;
                t.title = null;
            }
            t.speech.onPageStarted();
            refreshTabStrip();
            if (view != web)
                return; // a hidden tab loading in the background
            hideError(); // a failed load shows it again in onReceivedError
            progress.setVisibility(View.VISIBLE);
            updateBrowserBar(url);
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            if (noCacheUntilLoaded) {
                noCacheUntilLoaded = false;
                // late, lazily loaded files of the fresh page still skip the cache for a few seconds
                handler.postDelayed(() -> setCacheMode(WebSettings.LOAD_DEFAULT), 5000);
            }
            // Back never returns to a login page: once a sign-in (Cloudflare Access) has led here, forget it.
            WebBackForwardList history = view.copyBackForwardList();
            for (int i = 0; i < history.getCurrentIndex(); i++) {
                String host = Uri.parse(history.getItemAtIndex(i).getUrl()).getHost();
                if (host != null && host.endsWith(".cloudflareaccess.com")) {
                    view.clearHistory();
                    break;
                }
            }
            if (view == web)
                progress.setVisibility(View.GONE);
            Tab done = tabOf(view);
            if (done != null && (done.title == null || done.title.isEmpty()) && view.getTitle() != null
                    && !view.getTitle().isEmpty()) {
                done.title = view.getTitle(); // WebView doesn't always announce the title again (e.g. on reload)
                done.titleUrl = url;
            }
            refreshTabStrip();
            Profiles.cookies(done == null ? null : done.profile).flush(); // keep logins if Android kills the app
        }

        @Override
        public void doUpdateVisitedHistory(WebView view, String url, boolean isReload) {
            if (view == web)
                updateBrowserBar(url); // also catches in-page (pushState) navigation
        }

        @Override
        public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
            tab.console.net.onError(request, error);
            if (!request.isForMainFrame())
                return;
            Tab t = tabOf(view);
            if (t == null)
                return;
            t.error = String.valueOf(error.getDescription());
            if (view == web)
                showError(t.error);
        }

        @Override
        public void onReceivedHttpAuthRequest(WebView view, HttpAuthHandler handler, String host, String realm) {
            String key = host + "|" + realm;
            String saved = authPrefs.getString(key, null);
            if (saved != null && !authTried.contains(key)) {
                authTried.add(key); // first try: the saved login; if it fails we land here again and ask
                int sep = saved.indexOf('\n');
                handler.proceed(saved.substring(0, sep), saved.substring(sep + 1));
                return;
            }
            askLogin(handler, host, key, saved);
        }

        @Override
        public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
            // Android killed the page's renderer (low memory). Start the page again instead of crashing.
            Tab t = tabOf(view);
            if (t != null) {
                boolean main = t == tabs.get(0);
                String last = view.getUrl();
                t.clipboard.uninstall();
                root.removeView(view);
                view.destroy();
                createWebView(t);
                t.web.loadUrl(last != null && (!main || isTab) ? last : browserCard ? "about:blank" : site.url);
                applyBarLayout();
            }
            return true;
        }
    }

    /** Some apps use HTTP basic auth; WebView shows no login prompt of its own. */
    private void askLogin(HttpAuthHandler handler, String host, String key, String saved) {
        int pad = Icons.dp(this, 20);
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(pad, Icons.dp(this, 8), pad, 0);
        EditText user = new EditText(this);
        user.setHint("Username");
        user.setSingleLine();
        user.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        EditText pass = new EditText(this);
        pass.setHint("Password");
        pass.setSingleLine();
        pass.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        CheckBox remember = new CheckBox(this);
        remember.setText("Remember on this phone");
        remember.setChecked(true);
        if (saved != null)
            user.setText(saved.substring(0, saved.indexOf('\n')));
        form.addView(user);
        form.addView(pass);
        form.addView(remember);

        new AlertDialog.Builder(this)
                .setTitle("Sign in to " + host)
                .setMessage(saved != null ? "The saved login was not accepted." : null)
                .setView(form)
                .setCancelable(false)
                .setNegativeButton("Cancel", (d, w) -> handler.cancel())
                .setPositiveButton("Sign in", (d, w) -> {
                    String u = user.getText().toString(), p = pass.getText().toString();
                    if (remember.isChecked()) {
                        authPrefs.edit().putString(key, u + "\n" + p).apply();
                        authTried.add(key);
                    } else {
                        authPrefs.edit().remove(key).apply();
                    }
                    handler.proceed(u, p);
                })
                .show();
    }

    private final class Chrome extends WebChromeClient {
        private final Tab tab;

        Chrome(Tab tab) {
            this.tab = tab;
        }

        @Override
        public boolean onConsoleMessage(android.webkit.ConsoleMessage message) {
            tab.console.add(message);
            return false; // also keep the normal logcat line
        }

        @Override
        public void onProgressChanged(WebView view, int newProgress) {
            if (view == web)
                progress.setProgress(newProgress);
        }

        @Override
        public void onReceivedIcon(WebView view, Bitmap icon) {
            Tab t = tabOf(view);
            if (t != null) {
                t.icon = icon;
                refreshTabStrip();
                bookmarks().rememberIcon(view.getUrl(), icon); // for the bookmark lists, if this page is one
            }
        }

        @Override
        public void onReceivedTitle(WebView view, String title) {
            Tab t = tabOf(view);
            if (t != null) {
                t.title = title;
                t.titleUrl = view.getUrl();
            }
            refreshTabStrip();
            if (view != web)
                return;
            pageTitle = title;
            if (isTab)
                Icons.setTaskDescription(WebActivity.this, site, windowLabel());
        }

        /** getUserMedia: microphone only, per the app's Microphone setting (MediaPermissions). */
        @Override
        public void onPermissionRequest(android.webkit.PermissionRequest request) {
            media.onRequest(request);
        }

        @Override
        public void onPermissionRequestCanceled(android.webkit.PermissionRequest request) {
            media.onCanceled(request);
        }

        @Override
        public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
            if (fileCallback != null)
                fileCallback.onReceiveValue(null);
            fileCallback = callback;
            Intent pick = params.createIntent();
            if (params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE)
                pick.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            try {
                startActivityForResult(pick, REQ_FILE);
            } catch (ActivityNotFoundException e) {
                fileCallback = null;
                return false;
            }
            return true;
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == REQ_FILE && fileCallback != null) {
            Uri[] result = null;
            if (resultCode == RESULT_OK && data != null) {
                if (data.getClipData() != null) {
                    result = new Uri[data.getClipData().getItemCount()];
                    for (int i = 0; i < result.length; i++)
                        result[i] = data.getClipData().getItemAt(i).getUri();
                } else if (data.getData() != null) {
                    result = new Uri[]{data.getData()};
                }
            }
            fileCallback.onReceiveValue(result);
            fileCallback = null;
            return;
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    // ---- downloads go to the phone's Download folder ----

    private void download(Tab t, String url, String userAgent, String contentDisposition, String mimeType, long length) {
        if (!URLUtil.isNetworkUrl(url)) {
            Toast.makeText(this, "This file can't be downloaded from here", Toast.LENGTH_SHORT).show();
            return;
        }
        String fileName = URLUtil.guessFileName(url, contentDisposition, mimeType);
        DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url))
                .setMimeType(mimeType)
                .addRequestHeader("User-Agent", userAgent)
                .setTitle(fileName)
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName);
        String cookie = Profiles.cookies(t.profile).getCookie(url); // the tab's own profile: its login
        if (cookie != null)
            req.addRequestHeader("Cookie", cookie);
        String auth = basicAuthHeader(Uri.parse(url).getHost());
        if (auth != null)
            req.addRequestHeader("Authorization", auth);
        ((DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE)).enqueue(req);
        Toast.makeText(this, "Downloading " + fileName, Toast.LENGTH_SHORT).show();
    }

    private String basicAuthHeader(String host) {
        if (host == null)
            return null;
        for (String key : authPrefs.getAll().keySet()) {
            if (key.startsWith(host + "|")) {
                String saved = authPrefs.getString(key, "");
                String up = saved.replaceFirst("\n", ":");
                return "Basic " + android.util.Base64.encodeToString(up.getBytes(), android.util.Base64.NO_WRAP);
            }
        }
        return null;
    }
}
