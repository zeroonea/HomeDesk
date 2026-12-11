package com.papyper.homedesk;

import android.app.Activity;
import android.app.ActivityOptions;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Collections;
import java.util.List;

/**
 * Bookmarks for normal browser tabs (not the app list): add, edit, reorder, delete, export / import a JSON file.
 * Tapping one opens it in a browser card (its own window with the address bar).
 */
public class BookmarksActivity extends Activity {

    private static final int MENU_ADD = 1, MENU_EXPORT = 2, MENU_IMPORT = 3;
    private static final int REQ_EXPORT = 1, REQ_IMPORT = 2;

    private BookmarkStore store;
    private List<BookmarkStore.Bookmark> items;
    private final Adapter adapter = new Adapter();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setTitle("Bookmarks");
        store = new BookmarkStore(this);

        ListView list = new ListView(this);
        list.setAdapter(adapter);
        list.setDivider(null);
        list.setClipToPadding(false);
        list.setOnItemClickListener((p, v, pos, id) -> open(this, items.get(pos).url));
        list.setOnItemLongClickListener((p, v, pos, id) -> {
            showMenu(v, items.get(pos));
            return true;
        });
        TextView empty = new TextView(this);
        empty.setText("No bookmarks yet.\nTap ☆ in a browser tab's address bar, or + here.");
        empty.setGravity(Gravity.CENTER);
        empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        list.setEmptyView(empty);

        FrameLayout root = new FrameLayout(this);
        root.addView(list);
        root.addView(empty);
        list.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
            v.setPadding(bars.left, 0, bars.right, bars.bottom + Icons.dp(this, 8));
            return insets;
        });
        setContentView(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        reload();
    }

    private void reload() {
        items = store.load();
        adapter.notifyDataSetChanged();
    }

    /** Opens {@code url} in a new browser card: its own window and Recents entry, address bar always shown. */
    static void open(Activity from, String url) {
        open(from, url, null);
    }

    /** Same, in browser profile {@code profile} (null = Default). */
    static void open(Activity from, String url, String profile) {
        ActivityOptions opts = ActivityOptions.makeCustomAnimation(from, 0, 0);
        if (Build.VERSION.SDK_INT >= 33)
            opts.setSplashScreenStyle(android.window.SplashScreen.SPLASH_SCREEN_STYLE_SOLID_COLOR);
        from.startActivity(Icons.browserIntent(from, url).putExtra(Profiles.EXTRA_PROFILE, profile), opts.toBundle());
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        menu.add(0, MENU_ADD, 0, "Add bookmark")
                .setIcon(android.R.drawable.ic_input_add)
                .setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
        menu.add(0, MENU_EXPORT, 1, "Export to file…").setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        menu.add(0, MENU_IMPORT, 2, "Import from file…").setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        switch (item.getItemId()) {
            case MENU_ADD:
                edit(this, null, null, this::reload);
                return true;
            case MENU_EXPORT:
                startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("application/json")
                        .putExtra(Intent.EXTRA_TITLE, "homedesk-bookmarks-" + LocalDate.now() + ".json"), REQ_EXPORT);
                return true;
            case MENU_IMPORT:
                startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("*/*")
                        .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/json", "text/plain", "application/octet-stream"}),
                        REQ_IMPORT);
                return true;
        }
        return super.onOptionsItemSelected(item);
    }

    @Override
    @SuppressWarnings("deprecation")
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null)
            return;
        Uri uri = data.getData();
        if (requestCode == REQ_EXPORT) {
            try (OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
                out.write(store.exportJson().getBytes(StandardCharsets.UTF_8));
                Toast.makeText(this, "Exported " + items.size() + " bookmarks", Toast.LENGTH_SHORT).show();
            } catch (Exception e) {
                Toast.makeText(this, "Export failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        } else if (requestCode == REQ_IMPORT) {
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                ByteArrayOutputStream buf = new ByteArrayOutputStream();
                byte[] chunk = new byte[8192];
                int n;
                while ((n = in.read(chunk)) > 0) {
                    buf.write(chunk, 0, n);
                    if (buf.size() > 20 * 1024 * 1024)
                        throw new java.io.IOException("file too big");
                }
                int[] r = store.importJson(buf.toString(StandardCharsets.UTF_8.name()));
                reload();
                Toast.makeText(this, "Imported " + r[0] + (r[1] > 0 ? " (" + r[1] + " already saved)" : ""),
                        Toast.LENGTH_LONG).show();
            } catch (Exception e) {
                Toast.makeText(this, "Not a HomeDesk bookmarks file (" + e.getMessage() + ")", Toast.LENGTH_LONG).show();
            }
        }
    }

    private void showMenu(View anchor, BookmarkStore.Bookmark b) {
        PopupMenu menu = new PopupMenu(this, anchor, Gravity.END);
        Menu m = menu.getMenu();
        m.add(0, 1, 0, "Open");
        if (Profiles.any(this))
            m.add(0, 7, 0, "Open in profile…");
        m.add(0, 2, 1, "Edit");
        m.add(0, 3, 2, "Copy address");
        m.add(0, 4, 3, "Move up");
        m.add(0, 5, 4, "Move down");
        m.add(0, 6, 5, "Delete");
        menu.setOnMenuItemClickListener(item -> {
            int i = items.indexOf(b);
            switch (item.getItemId()) {
                case 1: open(this, b.url); break;
                case 7: openInProfile(b.url); break;
                case 2: edit(this, b, null, this::reload); break;
                case 3: copy(this, b.url); break;
                case 4: if (i > 0) { Collections.swap(items, i, i - 1); store.save(items); adapter.notifyDataSetChanged(); } break;
                case 5: if (i >= 0 && i < items.size() - 1) { Collections.swap(items, i, i + 1); store.save(items); adapter.notifyDataSetChanged(); } break;
                case 6: confirmDelete(this, b, this::reload); break;
            }
            return true;
        });
        menu.show();
    }

    private void openInProfile(String url) {
        List<Profiles.Meta> list = Profiles.list(this);
        String[] names = new String[list.size() + 1];
        names[0] = Profiles.DEFAULT_NAME;
        for (int i = 0; i < list.size(); i++)
            names[i + 1] = list.get(i).name;
        new AlertDialog.Builder(this)
                .setTitle("Open in profile")
                .setItems(names, (d, which) -> open(this, url, which == 0 ? null : list.get(which - 1).id))
                .setNegativeButton("Cancel", null)
                .show();
    }

    static void copy(Context c, String url) {
        c.getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("URL", url));
        if (Build.VERSION.SDK_INT < 33)
            Toast.makeText(c, "Address copied", Toast.LENGTH_SHORT).show();
    }

    static void confirmDelete(Activity a, BookmarkStore.Bookmark b, Runnable done) {
        new AlertDialog.Builder(a)
                .setTitle("Delete bookmark?")
                .setMessage(b.label())
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Delete", (d, w) -> {
                    new BookmarkStore(a).remove(b.id);
                    if (done != null)
                        done.run();
                })
                .show();
    }

    /**
     * Add (b == null; {@code presetUrl} fills the address) or edit a bookmark. Edit has Delete too.
     * {@code done} runs after any change.
     */
    static void edit(Activity a, BookmarkStore.Bookmark b, String presetUrl, Runnable done) {
        boolean isNew = b == null;
        int pad = Icons.dp(a, 20);
        LinearLayout form = new LinearLayout(a);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(pad, Icons.dp(a, 8), pad, 0);
        EditText name = new EditText(a);
        name.setHint("Name");
        name.setSingleLine();
        name.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        EditText url = new EditText(a);
        url.setHint("Web address (e.g. example.com)");
        url.setSingleLine();
        url.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        if (!isNew) {
            name.setText(b.name);
            url.setText(b.url);
        } else if (presetUrl != null) {
            url.setText(presetUrl);
        }
        form.addView(name);
        form.addView(url);

        AlertDialog.Builder builder = new AlertDialog.Builder(a)
                .setTitle(isNew ? "Add bookmark" : "Edit bookmark")
                .setView(form)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save", null);
        if (!isNew)
            builder.setNeutralButton("Delete", (d, w) -> confirmDelete(a, b, done));
        AlertDialog dialog = builder.create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String u = SiteStore.normalizeUrl(url.getText().toString());
            if (u.isEmpty()) {
                url.setError("Enter the web address");
                return;
            }
            BookmarkStore store = new BookmarkStore(a);
            BookmarkStore.Bookmark same = store.find(u);
            if (same != null && (isNew || same.id != b.id)) {
                url.setError("Already bookmarked as \"" + same.label() + "\"");
                return;
            }
            if (isNew) {
                store.add(name.getText().toString(), u, null);
            } else {
                if (!BookmarkStore.key(u).equals(BookmarkStore.key(b.url)))
                    b.icon = null; // another page: its favicon is picked up next time it is shown
                b.name = name.getText().toString().trim();
                b.url = u;
                store.update(b);
            }
            dialog.dismiss();
            if (done != null)
                done.run();
        }));
        dialog.show();
    }

    private final class Adapter extends BaseAdapter {
        @Override public int getCount() { return items == null ? 0 : items.size(); }
        @Override public Object getItem(int position) { return items.get(position); }
        @Override public long getItemId(int position) { return items.get(position).id; }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            Row row = convertView instanceof Row ? (Row) convertView : new Row();
            row.bind(items.get(position));
            return row;
        }
    }

    private final class Row extends LinearLayout {
        final ImageView icon = new ImageView(BookmarksActivity.this);
        final TextView title = new TextView(BookmarksActivity.this);
        final TextView subtitle = new TextView(BookmarksActivity.this);
        final ImageButton more = new ImageButton(BookmarksActivity.this);
        BookmarkStore.Bookmark bookmark;

        Row() {
            super(BookmarksActivity.this);
            int p = Icons.dp(getContext(), 16);
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            setPadding(p, Icons.dp(getContext(), 10), Icons.dp(getContext(), 4), Icons.dp(getContext(), 10));
            setMinimumHeight(Icons.dp(getContext(), 64));

            int size = Icons.dp(getContext(), 32);
            LayoutParams iconLp = new LayoutParams(size, size);
            iconLp.setMarginEnd(p);
            addView(icon, iconLp);

            LinearLayout text = new LinearLayout(getContext());
            text.setOrientation(VERTICAL);
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
            title.setSingleLine();
            title.setEllipsize(TextUtils.TruncateAt.END);
            subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            subtitle.setSingleLine();
            subtitle.setEllipsize(TextUtils.TruncateAt.END);
            subtitle.setAlpha(0.65f);
            text.addView(title);
            text.addView(subtitle);
            addView(text, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1));

            TypedValue tv = new TypedValue();
            getContext().getTheme().resolveAttribute(android.R.attr.textColorPrimary, tv, true);
            more.setImageResource(android.R.drawable.ic_menu_more);
            more.setColorFilter(getContext().getColor(tv.resourceId != 0 ? tv.resourceId : android.R.color.darker_gray));
            more.setContentDescription("Options");
            getContext().getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true);
            more.setBackgroundResource(tv.resourceId);
            more.setFocusable(false);
            more.setOnClickListener(v -> showMenu(more, bookmark));
            int b = Icons.dp(getContext(), 48);
            addView(more, new LayoutParams(b, b));
        }

        void bind(BookmarkStore.Bookmark b) {
            bookmark = b;
            icon.setImageBitmap(BookmarkStore.icon(b, Icons.dp(getContext(), 32)));
            title.setText(b.label());
            subtitle.setText(b.host());
        }
    }
}
