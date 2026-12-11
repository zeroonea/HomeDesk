package com.papyper.homedesk;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Insets;
import android.graphics.drawable.GradientDrawable;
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
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * Browser profiles for normal browser tabs (apps of the list always use Default): add (empty or a full copy of
 * another profile), rename / colour, delete. Pick a tab's profile on the page (tab menu › Profile).
 */
public class ProfilesActivity extends Activity {

    private static final int MENU_ADD = 1;

    /** Rows: null = Default, then HomeDesk's profiles. */
    private final List<Profiles.Meta> rows = new ArrayList<>();
    private final Adapter adapter = new Adapter();
    private boolean supported;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (Profiles.redirectIfCloning(this))
            return;
        setTitle("Profiles");
        supported = Profiles.supported();

        FrameLayout root = new FrameLayout(this);
        if (!supported) {
            TextView t = new TextView(this);
            t.setText("This device's Android System WebView is too old for profiles.\n\n"
                    + "Update \"Android System WebView\" (or Chrome) from the Play Store, then open this again.");
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            int p = Icons.dp(this, 24);
            t.setPadding(p, p, p, p);
            root.addView(t);
            setContentView(root);
            return;
        }
        ListView list = new ListView(this);
        list.setAdapter(adapter);
        list.setDivider(null);
        list.setClipToPadding(false);
        // positions count the help text on top: ask the list for the row's profile
        list.setOnItemClickListener((p, v, pos, id) -> showMenu(v, (Profiles.Meta) p.getItemAtPosition(pos)));
        list.setOnItemLongClickListener((p, v, pos, id) -> {
            showMenu(v, (Profiles.Meta) p.getItemAtPosition(pos));
            return true;
        });
        TextView help = new TextView(this);
        help.setText("Each profile has its own logins, cookies and site data, so the same website can be open "
                + "with different accounts. Apps in HomeDesk's list always use Default. Choose a tab's profile "
                + "on the page: hold the tab › Profile, or the profile letter in the address bar.");
        help.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        help.setAlpha(0.7f);
        int p = Icons.dp(this, 16);
        help.setPadding(p, p, p, Icons.dp(this, 8));
        list.addHeaderView(help, null, false);
        root.addView(list);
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
        rows.clear();
        rows.add(null);
        rows.addAll(Profiles.list(this));
        adapter.notifyDataSetChanged();
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        if (supported)
            menu.add(0, MENU_ADD, 0, "Add profile")
                    .setIcon(android.R.drawable.ic_input_add)
                    .setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == MENU_ADD) {
            add(null, false);
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void showMenu(View anchor, Profiles.Meta m) {
        PopupMenu menu = new PopupMenu(this, anchor, Gravity.END);
        Menu items = menu.getMenu();
        if (m != null)
            items.add(0, 1, 0, "Rename / colour");
        items.add(0, 2, 1, "Copy to a new profile…");
        if (m != null)
            items.add(0, 3, 2, "Delete");
        menu.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 1: edit(m); break;
                case 2: add(m == null ? null : m.id, true); break;
                case 3: confirmDelete(m); break;
            }
            return true;
        });
        menu.show();
    }

    /** Name field + colour circles; returns the form and fills {@code chosen[0]} with the picked colour. */
    private LinearLayout nameAndColour(EditText name, int[] chosen) {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        int pad = Icons.dp(this, 20);
        form.setPadding(pad, Icons.dp(this, 8), pad, 0);
        name.setHint("Name (e.g. Work)");
        name.setSingleLine();
        name.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        form.addView(name);

        LinearLayout colours = new LinearLayout(this);
        colours.setOrientation(LinearLayout.HORIZONTAL);
        colours.setPadding(0, Icons.dp(this, 12), 0, Icons.dp(this, 4));
        List<View> dots = new ArrayList<>();
        int size = Icons.dp(this, 32);
        for (int i = 0; i < Icons.paletteSize(); i++) {
            int colour = Icons.paletteColor(i);
            View dot = new View(this);
            dot.setContentDescription("Colour " + (i + 1));
            dots.add(dot);
            dot.setOnClickListener(v -> {
                chosen[0] = colour;
                paintDots(dots, chosen[0]);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
            lp.setMarginEnd(Icons.dp(this, 8));
            colours.addView(dot, lp);
        }
        paintDots(dots, chosen[0]);
        android.widget.HorizontalScrollView scroll = new android.widget.HorizontalScrollView(this);
        scroll.addView(colours);
        form.addView(scroll);
        return form;
    }

    private void paintDots(List<View> dots, int chosen) {
        for (int i = 0; i < dots.size(); i++) {
            GradientDrawable d = new GradientDrawable();
            d.setShape(GradientDrawable.OVAL);
            int colour = Icons.paletteColor(i);
            d.setColor(colour);
            if (colour == chosen)
                d.setStroke(Icons.dp(this, 3), 0xFFFFFFFF);
            dots.get(i).setBackground(d);
            dots.get(i).setScaleX(colour == chosen ? 1.15f : 1f);
            dots.get(i).setScaleY(colour == chosen ? 1.15f : 1f);
        }
    }

    /** New profile: empty or a full copy of another one ({@code copyFrom}, preset when {@code copy}). */
    private void add(String copyFrom, boolean copy) {
        List<Profiles.Meta> existing = Profiles.list(this);
        EditText name = new EditText(this);
        int[] colour = {Icons.paletteColor(existing.size() + 1)};
        LinearLayout form = nameAndColour(name, colour);

        TextView startLabel = new TextView(this);
        startLabel.setText("Start with");
        startLabel.setPadding(Icons.dp(this, 4), Icons.dp(this, 12), 0, 0);
        form.addView(startLabel);
        RadioGroup start = new RadioGroup(this);
        // each radio's tag: "" = empty, "default", or a profile id
        RadioButton empty = radio(start, "Empty (signed out everywhere)", "");
        RadioButton preset = empty;
        RadioButton def = radio(start, "Copy of " + Profiles.DEFAULT_NAME + " (all logins and site data)", "default");
        if (copy && copyFrom == null)
            preset = def;
        for (Profiles.Meta m : existing) {
            RadioButton r = radio(start, "Copy of " + m.name, m.id);
            if (copy && m.id.equals(copyFrom))
                preset = r;
        }
        preset.setChecked(true);
        form.addView(start);
        TextView note = new TextView(this);
        note.setText("A copy closes every HomeDesk window first (remote desktop sessions disconnect), copies, "
                + "then opens HomeDesk again.");
        note.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        note.setAlpha(0.7f);
        note.setPadding(Icons.dp(this, 4), Icons.dp(this, 8), 0, 0);
        form.addView(note);
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.addView(form);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Add profile")
                .setView(scroll)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Create", null)
                .create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String n = name.getText().toString().trim();
            if (n.isEmpty()) {
                name.setError("Enter a name");
                return;
            }
            View checked = start.findViewById(start.getCheckedRadioButtonId());
            String source = checked == null ? "" : (String) checked.getTag();
            dialog.dismiss();
            if (source.isEmpty()) {
                Profiles.Meta m = Profiles.createEmpty(this, n, colour[0]);
                reload();
                Toast.makeText(this, "Profile \"" + m.name + "\" created", Toast.LENGTH_SHORT).show();
            } else {
                confirmCopy(n, colour[0], source.equals("default") ? null : source);
            }
        }));
        dialog.show();
    }

    private RadioButton radio(RadioGroup group, String label, String tag) {
        RadioButton b = new RadioButton(this);
        b.setId(View.generateViewId());
        b.setText(label);
        b.setTag(tag);
        group.addView(b);
        return b;
    }

    private void confirmCopy(String name, int colour, String fromId) {
        new AlertDialog.Builder(this)
                .setTitle("Copy " + Profiles.name(this, fromId) + " to \"" + name + "\"?")
                .setMessage("HomeDesk closes all its windows now (remote desktop and other open pages disconnect), "
                        + "copies the profile's logins and site data, then opens again. Pages aren't reopened.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Close windows and copy", (d, w) -> {
                    String error = Profiles.startClone(this, name, colour, fromId);
                    if (error != null) {
                        reload();
                        new AlertDialog.Builder(this).setMessage(error).setPositiveButton("OK", null).show();
                    }
                })
                .show();
    }

    private void edit(Profiles.Meta m) {
        EditText name = new EditText(this);
        name.setText(m.name);
        int[] colour = {m.color};
        LinearLayout form = nameAndColour(name, colour);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Rename / colour")
                .setView(form)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save", null)
                .create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String n = name.getText().toString().trim();
            if (n.isEmpty()) {
                name.setError("Enter a name");
                return;
            }
            m.name = n;
            m.color = colour[0];
            Profiles.update(this, m);
            dialog.dismiss();
            reload();
        }));
        dialog.show();
    }

    private void confirmDelete(Profiles.Meta m) {
        new AlertDialog.Builder(this)
                .setTitle("Delete profile \"" + m.name + "\"?")
                .setMessage("Its logins, cookies and site data are deleted. Tabs using it now keep working; if any "
                        + "page used it since HomeDesk started, its data is removed the next time HomeDesk starts.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Delete", (d, w) -> {
                    Profiles.delete(this, m.id);
                    reload();
                })
                .show();
    }

    private final class Adapter extends BaseAdapter {
        @Override public int getCount() { return rows.size(); }
        @Override public Object getItem(int position) { return rows.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            Row row = convertView instanceof Row ? (Row) convertView : new Row();
            row.bind(rows.get(position));
            return row;
        }
    }

    private final class Row extends LinearLayout {
        final ImageView icon = new ImageView(ProfilesActivity.this);
        final TextView title = new TextView(ProfilesActivity.this);
        final TextView subtitle = new TextView(ProfilesActivity.this);
        final ImageButton more = new ImageButton(ProfilesActivity.this);
        Profiles.Meta meta;

        Row() {
            super(ProfilesActivity.this);
            int p = Icons.dp(getContext(), 16);
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            setPadding(p, Icons.dp(getContext(), 10), Icons.dp(getContext(), 4), Icons.dp(getContext(), 10));
            setMinimumHeight(Icons.dp(getContext(), 64));
            int size = Icons.dp(getContext(), 36);
            LayoutParams iconLp = new LayoutParams(size, size);
            iconLp.setMarginEnd(p);
            addView(icon, iconLp);
            LinearLayout text = new LinearLayout(getContext());
            text.setOrientation(VERTICAL);
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
            title.setSingleLine();
            title.setEllipsize(TextUtils.TruncateAt.END);
            subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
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
            more.setOnClickListener(v -> showMenu(more, meta));
            int b = Icons.dp(getContext(), 48);
            addView(more, new LayoutParams(b, b));
        }

        void bind(Profiles.Meta m) {
            meta = m;
            int px = Icons.dp(getContext(), 36);
            if (m == null) {
                icon.setImageBitmap(Icons.letterBitmap("D", 0xFF5F6368, px, true));
                title.setText(Profiles.DEFAULT_NAME);
                subtitle.setText("Apps in the list always use this one");
            } else {
                icon.setImageBitmap(Icons.letterBitmap(m.letter(), m.color, px, true));
                title.setText(m.name);
                subtitle.setText(m.copiedFrom != null ? "Copied from " + m.copiedFrom : "Started empty");
            }
        }
    }
}
