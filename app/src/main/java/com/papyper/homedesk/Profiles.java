package com.papyper.homedesk;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.webkit.CookieManager;

import androidx.webkit.Profile;
import androidx.webkit.ProfileStore;
import androidx.webkit.WebViewFeature;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Browser profiles: separate cookies / logins / site data, for normal browser tabs (apps of the list always use
 * WebView's Default profile). Each profile is a WebView profile (androidx.webkit ProfileStore); HomeDesk keeps
 * its display name, colour and its folder under app_webview/ ("Default", "Profile N") so a profile can be
 * copied as a whole (CloneActivity, with HomeDesk's main process stopped).
 * Profile ids (WebView names) are "hd<time>"; null = Default.
 */
final class Profiles {

    static final class Meta {
        String id;      // WebView profile name; never shown
        String name;    // shown
        int color;
        String dir;     // folder under app_webview/, or null if unknown
        String copiedFrom;

        JSONObject toJson() throws JSONException {
            return new JSONObject().put("id", id).put("name", name).put("color", color)
                    .put("dir", dir == null ? JSONObject.NULL : dir)
                    .put("copiedFrom", copiedFrom == null ? JSONObject.NULL : copiedFrom);
        }

        static Meta fromJson(JSONObject o) {
            Meta m = new Meta();
            m.id = o.optString("id");
            m.name = o.optString("name");
            m.color = o.optInt("color", Icons.paletteColor(0));
            m.dir = o.isNull("dir") ? null : o.optString("dir", null);
            m.copiedFrom = o.isNull("copiedFrom") ? null : o.optString("copiedFrom", null);
            return m;
        }

        String letter() {
            String n = name.trim();
            return n.isEmpty() ? "?" : n.substring(0, 1).toUpperCase();
        }
    }

    static final String DEFAULT_NAME = "Default";
    static final String DEFAULT_DIR = "Default";
    static final String EXTRA_PROFILE = "profile";

    private static final String PREFS = "profiles";
    private static final String KEY_LIST = "list";
    private static final String KEY_PENDING_DELETE = "pendingDelete";
    static final String CLONE_FILE = "profile_clone.json";

    private Profiles() {
    }

    /** This phone's WebView can keep several profiles (WebView ~ 120 or newer). */
    static boolean supported() {
        try {
            return WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE);
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static List<Meta> list(Context c) {
        List<Meta> list = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs(c).getString(KEY_LIST, "[]"));
            for (int i = 0; i < arr.length(); i++)
                list.add(Meta.fromJson(arr.getJSONObject(i)));
        } catch (JSONException ignored) {
        }
        return list;
    }

    /** commit(), not apply(): a profile copy stops this process right after saving. */
    static void save(Context c, List<Meta> list) {
        JSONArray arr = new JSONArray();
        try {
            for (Meta m : list)
                arr.put(m.toJson());
        } catch (JSONException ignored) {
        }
        prefs(c).edit().putString(KEY_LIST, arr.toString()).commit();
    }

    static Meta find(Context c, String id) {
        if (id == null)
            return null;
        for (Meta m : list(c))
            if (m.id.equals(id))
                return m;
        return null;
    }

    static boolean any(Context c) {
        return supported() && !list(c).isEmpty();
    }

    static String name(Context c, String id) {
        if (id == null)
            return DEFAULT_NAME;
        Meta m = find(c, id);
        return m != null ? m.name : "Deleted profile";
    }

    /** Colour of a profile's marks (tab chip, address bar badge); Default has none (0). */
    static int color(Context c, String id) {
        if (id == null)
            return 0;
        Meta m = find(c, id);
        return m != null ? m.color : 0xFF9AA0A6;
    }

    static String letter(Context c, String id) {
        Meta m = find(c, id);
        return m != null ? m.letter() : "?";
    }

    /** The cookie jar of a profile (downloads send the tab's own login). */
    static CookieManager cookies(String id) {
        if (id == null || !supported())
            return CookieManager.getInstance();
        try {
            Profile p = ProfileStore.getInstance().getOrCreateProfile(id);
            return p.getCookieManager();
        } catch (RuntimeException e) {
            return CookieManager.getInstance();
        }
    }

    // ---- create / delete ----

    static File webviewDir(Context c) {
        return c.getDir("webview", Context.MODE_PRIVATE); // WebView's own data folder (no data directory suffix)
    }

    private static Set<String> profileDirs(Context c) {
        Set<String> names = new HashSet<>();
        File[] files = webviewDir(c).listFiles();
        if (files != null)
            for (File f : files)
                if (f.isDirectory() && f.getName().startsWith("Profile "))
                    names.add(f.getName());
        return names;
    }

    /**
     * Creates the WebView profile {@code id} and returns its new folder under app_webview/ (WebView makes it at
     * once, named "Profile N"), or null if none appeared.
     */
    private static String createInWebView(Context c, String id) {
        Set<String> before = profileDirs(c);
        ProfileStore.getInstance().getOrCreateProfile(id);
        Set<String> after = profileDirs(c);
        after.removeAll(before);
        return after.size() == 1 ? after.iterator().next() : null;
    }

    static Meta createEmpty(Context c, String name, int color) {
        Meta m = new Meta();
        m.id = "hd" + System.currentTimeMillis();
        m.name = name;
        m.color = color;
        m.dir = createInWebView(c, m.id);
        List<Meta> list = list(c);
        list.add(m);
        save(c, list);
        return m;
    }

    static void update(Context c, Meta changed) {
        List<Meta> list = list(c);
        for (int i = 0; i < list.size(); i++)
            if (list.get(i).id.equals(changed.id))
                list.set(i, changed);
        save(c, list);
    }

    /**
     * Removes the profile from HomeDesk now; WebView deletes its data only while no page of this run has used
     * it, else on the next start of HomeDesk ({@link #startupCleanup}). Returns true if the data is gone now.
     */
    static boolean delete(Context c, String id) {
        List<Meta> list = list(c);
        list.removeIf(m -> m.id.equals(id));
        save(c, list);
        Set<String> pending = new HashSet<>(prefs(c).getStringSet(KEY_PENDING_DELETE, new HashSet<>()));
        pending.add(id);
        prefs(c).edit().putStringSet(KEY_PENDING_DELETE, pending).commit();
        return deletePending(c);
    }

    private static boolean cleanedUp;

    /** First page or list of this run: delete the data of profiles deleted earlier (before any WebView uses them). */
    static void startupCleanup(Context c) {
        if (cleanedUp)
            return;
        cleanedUp = true;
        if (!prefs(c).getStringSet(KEY_PENDING_DELETE, new HashSet<>()).isEmpty())
            deletePending(c);
    }

    private static boolean deletePending(Context c) {
        if (!supported())
            return false;
        Set<String> pending = new HashSet<>(prefs(c).getStringSet(KEY_PENDING_DELETE, new HashSet<>()));
        Set<String> left = new HashSet<>();
        ProfileStore store = ProfileStore.getInstance();
        for (String id : pending) {
            try {
                store.deleteProfile(id); // false: WebView never had it; either way it's gone
            } catch (IllegalStateException e) {
                left.add(id);            // used in this run: next start
            } catch (RuntimeException e) {
                // unknown problem: drop it rather than retry forever
            }
        }
        prefs(c).edit().putStringSet(KEY_PENDING_DELETE, left).commit();
        return left.isEmpty();
    }

    // ---- full copy of a profile (needs HomeDesk's main process stopped; see CloneActivity) ----

    static boolean clonePending(Context c) {
        return new File(c.getFilesDir(), CLONE_FILE).exists();
    }

    /** A copy is waiting or running: hand over to CloneActivity instead of starting any WebView. */
    static boolean redirectIfCloning(Activity a) {
        if (!clonePending(a))
            return false;
        a.startActivity(new Intent(a, CloneActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        a.finishAndRemoveTask();
        return true;
    }

    /**
     * New profile as a full copy of {@code fromId} (null = Default): creates it in WebView, notes the copy job,
     * closes every HomeDesk window and starts CloneActivity (own process), which stops this process and copies.
     * Returns an error message, or null when the copy was started.
     */
    static String startClone(Activity a, String name, int color, String fromId) {
        String srcDir;
        if (fromId == null) {
            srcDir = DEFAULT_DIR;
        } else {
            Meta src = find(a, fromId);
            srcDir = src == null ? null : src.dir;
        }
        if (srcDir == null || !new File(webviewDir(a), srcDir).isDirectory())
            return "Can't find the data folder of " + name(a, fromId) + ".";
        CookieManager.getInstance().flush();
        Profiles.cookies(fromId).flush();

        Meta m = createEmpty(a, name, color);
        if (m.dir == null)
            return "WebView didn't make a folder for the new profile, so it can't be copied. \""
                    + name + "\" was created empty.";
        m.copiedFrom = name(a, fromId);
        update(a, m);
        try (FileOutputStream out = new FileOutputStream(new File(a.getFilesDir(), CLONE_FILE))) {
            out.write(new JSONObject().put("id", m.id).put("name", m.name).put("src", srcDir).put("dst", m.dir)
                    .toString().getBytes(StandardCharsets.UTF_8));
            out.getFD().sync();
        } catch (Exception e) {
            return "Couldn't start the copy: " + e.getMessage() + ". \"" + name + "\" was created empty.";
        }

        a.startActivity(new Intent(a, CloneActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        ComponentName clone = new ComponentName(a, CloneActivity.class);
        for (ActivityManager.AppTask task : a.getSystemService(ActivityManager.class).getAppTasks()) {
            try {
                ComponentName base = task.getTaskInfo().baseIntent.getComponent();
                if (!clone.equals(base))
                    task.finishAndRemoveTask(); // every window: pages stop, WebView saves its profile list
            } catch (RuntimeException ignored) {
                // task already gone
            }
        }
        return null;
    }

    static String readCloneJob(Context c) throws Exception {
        return new String(Files.readAllBytes(new File(c.getFilesDir(), CLONE_FILE).toPath()), StandardCharsets.UTF_8);
    }
}
