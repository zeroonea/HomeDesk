package com.papyper.homedesk;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Bookmarks for normal browser tabs: separate from the app list (SiteStore), one JSON array in private prefs.
 * A flat list in the user's order; each has a name, an address and (once seen) the page's favicon.
 */
final class BookmarkStore {

    static final class Bookmark {
        long id;
        String name = "";
        String url = "";
        String icon;            // favicon as base64 PNG (small), or null

        JSONObject toJson(boolean withIcon) throws JSONException {
            JSONObject o = new JSONObject().put("id", id).put("name", name).put("url", url);
            if (withIcon && icon != null)
                o.put("icon", icon);
            return o;
        }

        static Bookmark fromJson(JSONObject o) {
            Bookmark b = new Bookmark();
            b.id = o.optLong("id");
            b.name = o.optString("name");
            b.url = o.optString("url");
            b.icon = o.has("icon") ? o.optString("icon", null) : null;
            return b;
        }

        /** Name to show: the saved name, else the host, else the address. */
        String label() {
            if (!name.isEmpty())
                return name;
            String host = Uri.parse(url).getHost();
            return host != null ? host : url;
        }

        /** Host without "www." for the second line. */
        String host() {
            String host = Uri.parse(url).getHost();
            if (host == null)
                return url;
            return host.startsWith("www.") ? host.substring(4) : host;
        }

        Bitmap iconBitmap() {
            if (icon == null)
                return null;
            try {
                byte[] png = Base64.decode(icon, Base64.DEFAULT);
                return BitmapFactory.decodeByteArray(png, 0, png.length);
            } catch (IllegalArgumentException e) {
                return null;
            }
        }
    }

    private static final String PREFS = "bookmarks";
    private static final String KEY = "bookmarks";
    private static final int ICON_PX = 48;

    private final SharedPreferences prefs;

    BookmarkStore(Context context) {
        prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    List<Bookmark> load() {
        List<Bookmark> list = new ArrayList<>();
        String raw = prefs.getString(KEY, null);
        if (raw == null)
            return list;
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++)
                list.add(Bookmark.fromJson(arr.getJSONObject(i)));
        } catch (JSONException ignored) {
        }
        return list;
    }

    void save(List<Bookmark> list) {
        prefs.edit().putString(KEY, toJson(list, true).toString()).apply();
    }

    static JSONArray toJson(List<Bookmark> list, boolean withIcons) {
        JSONArray arr = new JSONArray();
        try {
            for (Bookmark b : list)
                arr.put(b.toJson(withIcons));
        } catch (JSONException ignored) {
        }
        return arr;
    }

    /** The bookmark for this address (a trailing slash doesn't matter), or null. */
    Bookmark find(String url) {
        if (url == null)
            return null;
        String key = key(url);
        for (Bookmark b : load())
            if (key(b.url).equals(key))
                return b;
        return null;
    }

    static String key(String url) {
        return url.trim().replaceAll("/+$", "").toLowerCase(Locale.ROOT);
    }

    Bookmark add(String name, String url, Bitmap icon) {
        List<Bookmark> list = load();
        Bookmark b = new Bookmark();
        b.id = newId(list);
        b.name = name == null ? "" : name.trim();
        b.url = url;
        b.icon = encodeIcon(icon);
        list.add(b);
        save(list);
        return b;
    }

    void update(Bookmark changed) {
        List<Bookmark> list = load();
        for (int i = 0; i < list.size(); i++)
            if (list.get(i).id == changed.id)
                list.set(i, changed);
        save(list);
    }

    void remove(long id) {
        List<Bookmark> list = load();
        list.removeIf(b -> b.id == id);
        save(list);
    }

    /** A page was shown with this favicon: keep it on its bookmark (if any) for the bookmark lists. */
    void rememberIcon(String url, Bitmap icon) {
        if (url == null || icon == null)
            return;
        String key = key(url);
        List<Bookmark> list = load();
        boolean changed = false;
        for (Bookmark b : list) {
            if (b.icon == null && key(b.url).equals(key)) {
                b.icon = encodeIcon(icon);
                changed = true;
            }
        }
        if (changed)
            save(list);
    }

    /** Bookmarks whose name or address contains every word of {@code query}; name matches first. */
    List<Bookmark> search(String query, int max) {
        List<Bookmark> byName = new ArrayList<>(), byUrl = new ArrayList<>();
        String[] words = query.trim().toLowerCase(Locale.ROOT).split("\\s+");
        if (words.length == 0 || words[0].isEmpty())
            return byName;
        for (Bookmark b : load()) {
            String name = b.name.toLowerCase(Locale.ROOT), url = b.url.toLowerCase(Locale.ROOT);
            boolean inName = true, inEither = true;
            for (String w : words) {
                if (!name.contains(w))
                    inName = false;
                if (!name.contains(w) && !url.contains(w))
                    inEither = false;
            }
            if (inName)
                byName.add(b);
            else if (inEither)
                byUrl.add(b);
        }
        byName.addAll(byUrl);
        return byName.size() > max ? byName.subList(0, max) : byName;
    }

    /**
     * Adds bookmarks from an exported JSON array (or {"bookmarks": [...]}) to the end of the list; addresses that
     * are already saved are skipped. Returns {added, skipped}.
     */
    int[] importJson(String json) throws JSONException {
        String s = json.trim();
        JSONArray arr = s.startsWith("{") ? new JSONObject(s).getJSONArray("bookmarks") : new JSONArray(s);
        List<Bookmark> list = load();
        List<String> have = new ArrayList<>();
        for (Bookmark b : list)
            have.add(key(b.url));
        int added = 0, skipped = 0;
        for (int i = 0; i < arr.length(); i++) {
            Bookmark b = Bookmark.fromJson(arr.getJSONObject(i));
            String url = SiteStore.normalizeUrl(b.url);
            if (url.isEmpty() || have.contains(key(url))) {
                skipped++;
                continue;
            }
            b.url = url;
            b.id = newId(list);
            list.add(b);
            have.add(key(url));
            added++;
        }
        save(list);
        return new int[]{added, skipped};
    }

    String exportJson() throws JSONException {
        return new JSONObject().put("homedesk", "bookmarks").put("version", 1)
                .put("bookmarks", toJson(load(), true)).toString(2);
    }

    private static long newId(List<Bookmark> list) {
        long id = System.currentTimeMillis();
        for (Bookmark b : list)
            if (b.id >= id)
                id = b.id + 1;
        return id;
    }

    static String encodeIcon(Bitmap icon) {
        if (icon == null)
            return null;
        Bitmap small = Bitmap.createScaledBitmap(icon, ICON_PX, ICON_PX, true);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        small.compress(Bitmap.CompressFormat.PNG, 100, out);
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
    }

    /** Favicon of the bookmark, or a grey round letter icon like a tab without one. */
    static Bitmap icon(Bookmark b, int px) {
        Bitmap fav = b.iconBitmap();
        if (fav != null)
            return Bitmap.createScaledBitmap(fav, px, px, true);
        SiteStore.Site grey = new SiteStore.Site();
        grey.id = 7; // Icons.COLORS[7] = grey
        grey.name = b.label();
        return Icons.bitmap(grey, px, true);
    }
}
