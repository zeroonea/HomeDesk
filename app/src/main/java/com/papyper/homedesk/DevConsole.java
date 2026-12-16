package com.papyper.homedesk;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.webkit.ConsoleMessage;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * A small developer console for one page (tab). Console: the page's console.log/warn/error output (kept since the
 * page opened) and a prompt that runs JavaScript in it. Network: the page's requests ({@link NetLog}), recorded
 * while that tab has been opened in the window. Android's WebView has no developer tools of its own;
 * for the full thing (elements, ...) use remote debugging + chrome://inspect.
 */
final class DevConsole {

    private static final int MAX_LINES = 500;
    private static final int LOG = 0, WARN = 1, ERROR = 2, DEBUG = 3, INPUT = 4, RESULT = 5;
    private static final int[] COLORS = {0xFFE8EAED, 0xFFFDD663, 0xFFF28B82, 0xFF9AA0A6, 0xFF8AB4F8, 0xFF81C995};

    private static final class Line {
        final int level;
        final String text;

        Line(int level, String text) {
            this.level = level;
            this.text = text;
        }
    }

    private final List<Line> lines = new ArrayList<>();
    final NetLog net = new NetLog();
    private boolean networkShown; // the window opens on the tab it was last closed on
    private Runnable listener; // the open console window, to show new lines as they arrive

    /** From WebChromeClient.onConsoleMessage (main thread). */
    void add(ConsoleMessage m) {
        int level;
        switch (m.messageLevel()) {
            case ERROR:
                level = ERROR;
                break;
            case WARNING:
                level = WARN;
                break;
            case DEBUG:
            case TIP:
                level = DEBUG;
                break;
            default:
                level = LOG;
        }
        String source = m.sourceId() == null ? "" : m.sourceId();
        source = source.substring(source.lastIndexOf('/') + 1);
        add(level, m.message() + (source.isEmpty() ? "" : "   " + source + ":" + m.lineNumber()));
    }

    private void add(int level, String text) {
        lines.add(new Line(level, text));
        while (lines.size() > MAX_LINES)
            lines.remove(0);
        if (listener != null)
            listener.run();
    }

    /** JavaScript for the prompt: global-scope eval, the result (or error) comes back as one string. */
    private static String evalScript(String code) {
        return "(function(){try{var r=(0,eval)(" + JSONObject.quote(code) + ");"
                + "if(typeof r==='undefined')return 'undefined';"
                + "var s;try{s=JSON.stringify(r)}catch(e){}"
                + "return s===undefined?String(r):s}"
                + "catch(e){return 'Error: '+(e&&e.message||e)}})()";
    }

    private static TextView tabLabel(Activity activity, String text) {
        TextView t = new TextView(activity);
        t.setText(text);
        t.setTextSize(14);
        int p = Icons.dp(activity, 8);
        t.setPadding(p * 2, p, p * 2, p);
        return t;
    }

    private static void styleTab(TextView t, boolean on) {
        t.setTextColor(on ? 0xFF8AB4F8 : 0xFF9AA0A6);
        t.setTypeface(null, on ? Typeface.BOLD : Typeface.NORMAL);
    }

    void show(Activity activity, Supplier<WebView> page, String title) {
        Dialog dialog = new Dialog(activity, android.R.style.Theme_Material_NoActionBar);
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF111213);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            android.graphics.Insets b = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.ime()
                    | WindowInsets.Type.displayCutout());
            v.setPadding(b.left, b.top, b.right, b.bottom);
            return WindowInsets.CONSUMED;
        });

        int p = Icons.dp(activity, 8);
        LinearLayout header = new LinearLayout(activity);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(p * 2, 0, p, 0);
        TextView name = new TextView(activity);
        name.setText(title);
        name.setTextColor(0xFFFFFFFF);
        name.setTextSize(15);
        name.setSingleLine();
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        header.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Button clear = new Button(activity);
        clear.setText("Clear");
        Button close = new Button(activity);
        close.setText("Close");
        header.addView(clear);
        header.addView(close);
        root.addView(header);

        LinearLayout tabRow = new LinearLayout(activity);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        tabRow.setPadding(p, 0, p, 0);
        TextView consoleTab = tabLabel(activity, "Console"), networkTab = tabLabel(activity, "Network");
        tabRow.addView(consoleTab);
        tabRow.addView(networkTab);
        root.addView(tabRow);
        View line = new View(activity);
        line.setBackgroundColor(0xFF2A2B2E);
        root.addView(line, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));

        android.widget.FrameLayout panes = new android.widget.FrameLayout(activity);
        root.addView(panes, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        LinearLayout consolePane = new LinearLayout(activity);
        consolePane.setOrientation(LinearLayout.VERTICAL);
        panes.addView(consolePane);
        View[] networkPane = {null}; // built when first shown

        ScrollView scroll = new ScrollView(activity);
        TextView output = new TextView(activity);
        output.setTypeface(Typeface.MONOSPACE);
        output.setTextSize(12);
        output.setTextIsSelectable(true);
        output.setPadding(p * 2, p, p * 2, p);
        scroll.addView(output, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        consolePane.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        LinearLayout prompt = new LinearLayout(activity);
        prompt.setOrientation(LinearLayout.HORIZONTAL);
        prompt.setGravity(Gravity.CENTER_VERTICAL);
        prompt.setPadding(p, 0, p, 0);
        EditText input = new EditText(activity);
        input.setHint("> JavaScript");
        input.setHintTextColor(0xFF9AA0A6);
        input.setTextColor(0xFFFFFFFF);
        input.setTypeface(Typeface.MONOSPACE);
        input.setTextSize(13);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setMaxLines(4);
        Button run = new Button(activity);
        run.setText("Run");
        prompt.addView(input, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        prompt.addView(run);
        consolePane.addView(prompt);

        Runnable redraw = () -> {
            SpannableStringBuilder sb = new SpannableStringBuilder();
            for (Line l : lines) {
                int start = sb.length();
                sb.append(l.level == INPUT ? "> " : l.level == RESULT ? "< " : "").append(l.text).append('\n');
                sb.setSpan(new ForegroundColorSpan(COLORS[l.level]), start, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            if (lines.isEmpty())
                sb.append("No console output yet.\nRun JavaScript below; output of console.log etc. appears here.");
            output.setText(sb);
            scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
        };
        listener = redraw;
        redraw.run();

        java.util.function.Consumer<Boolean> select = network -> {
            networkShown = network;
            styleTab(consoleTab, !network);
            styleTab(networkTab, network);
            consolePane.setVisibility(network ? View.GONE : View.VISIBLE);
            if (network) {
                if (networkPane[0] == null) {
                    net.start(page); // record from now until the window closes
                    networkPane[0] = net.view(activity, page);
                    panes.addView(networkPane[0]);
                }
                networkPane[0].setVisibility(View.VISIBLE);
            } else if (networkPane[0] != null) {
                networkPane[0].setVisibility(View.GONE);
            }
        };
        consoleTab.setOnClickListener(v -> select.accept(false));
        networkTab.setOnClickListener(v -> select.accept(true));
        select.accept(networkShown);

        clear.setOnClickListener(v -> {
            if (networkShown) {
                net.clear();
                return;
            }
            lines.clear();
            redraw.run();
        });
        close.setOnClickListener(v -> dialog.dismiss());
        run.setOnClickListener(v -> {
            String code = input.getText().toString().trim();
            WebView web = page.get();
            if (code.isEmpty() || web == null)
                return;
            input.setText("");
            add(INPUT, code);
            web.evaluateJavascript(evalScript(code), raw -> {
                String result;
                try {
                    Object v2 = new JSONTokener(raw == null ? "null" : raw).nextValue();
                    result = v2 == null || v2 == JSONObject.NULL ? "undefined" : String.valueOf(v2);
                } catch (JSONException e) {
                    result = String.valueOf(raw);
                }
                add(result.startsWith("Error: ") ? ERROR : RESULT, result);
            });
        });

        dialog.setContentView(root);
        dialog.setOnDismissListener(d -> {
            if (listener == redraw)
                listener = null;
            net.stop();
        });
        dialog.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        dialog.getWindow().setDecorFitsSystemWindows(false);
        dialog.show();
    }
}
