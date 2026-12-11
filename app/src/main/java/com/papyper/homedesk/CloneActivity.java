package com.papyper.homedesk;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * Copies a whole WebView profile folder (cookies, local storage, IndexedDB, service workers ...) into a new
 * profile. Runs in its own process (":clone", never touches WebView): it stops HomeDesk's main process first,
 * because WebView keeps its databases open there, copies, then starts HomeDesk again.
 * The job comes from {@link Profiles#startClone} (files/profile_clone.json); while it exists, every HomeDesk
 * screen hands over to this one.
 */
public class CloneActivity extends Activity {

    /** Not worth copying: caches WebView rebuilds by itself. */
    private static final Set<String> SKIP = new HashSet<>(Arrays.asList(
            "Cache", "Code Cache", "GPUCache", "blob_storage", "DawnCache", "DawnGraphiteCache",
            "DawnWebGPUCache", "GrShaderCache", "ShaderCache"));

    private final Handler ui = new Handler(Looper.getMainLooper());
    private TextView status;
    private ProgressBar spinner;
    private Button done;
    private static volatile boolean running; // per process: one copy at a time, also across a recreated screen
    private static long copied;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setTitle("Copying profile");
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        int p = Icons.dp(this, 32);
        box.setPadding(p, p, p, p);
        spinner = new ProgressBar(this);
        status = new TextView(this);
        status.setTextSize(16);
        status.setGravity(Gravity.CENTER);
        status.setPadding(0, Icons.dp(this, 16), 0, Icons.dp(this, 16));
        done = new Button(this);
        done.setText("Open HomeDesk");
        done.setVisibility(android.view.View.GONE);
        done.setOnClickListener(v -> finishAndRestart());
        box.addView(spinner);
        box.addView(status);
        box.addView(done);
        setContentView(box);
        start();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        start(); // HomeDesk was opened again meanwhile: if nothing runs (e.g. after an error), try again
    }

    @SuppressWarnings("deprecation")
    @Override
    public void onBackPressed() {
        // no leaving half way: the new profile would be half copied
    }

    private void start() {
        if (running)
            return;
        if (!Profiles.clonePending(this)) {
            finishAndRestart();
            return;
        }
        running = true;
        spinner.setVisibility(android.view.View.VISIBLE);
        done.setVisibility(android.view.View.GONE);
        show("Closing HomeDesk's pages…");
        new Thread(this::work, "profile-copy").start();
    }

    private void show(String text) {
        ui.post(() -> status.setText(text));
    }

    private void work() {
        String name = "the new profile";
        try {
            JSONObject job = new JSONObject(Profiles.readCloneJob(this));
            String id = job.getString("id");
            name = "\"" + job.optString("name", "new profile") + "\"";
            File base = Profiles.webviewDir(this);
            File src = new File(base, job.getString("src"));
            File dst = new File(base, job.getString("dst"));
            if (!dst.getName().startsWith("Profile ") || !base.equals(dst.getParentFile())
                    || !base.equals(src.getParentFile()) || src.equals(dst))
                throw new IOException("unexpected folders " + src.getName() + " → " + dst.getName());
            if (!src.isDirectory())
                throw new IOException("the folder of the profile to copy is gone");

            waitForProfileList(base, id);
            stopMainProcess();

            show("Copying " + name + "…");
            deleteContents(dst);
            dst.mkdirs();
            copied = 0;
            copyDir(src, dst, true);
            new File(getFilesDir(), Profiles.CLONE_FILE).delete();
            String doneName = name;
            ui.post(() -> {
                running = false;
                status.setText("Copied " + doneName + " (" + mb(copied) + ").");
                finishAndRestart();
            });
        } catch (Exception e) {
            new File(getFilesDir(), Profiles.CLONE_FILE).delete(); // don't block HomeDesk; the profile stays as it is
            String msg = "Couldn't copy " + name + ": " + e.getMessage()
                    + "\n\nThe profile exists but may be empty or incomplete; delete it in Profiles if it doesn't work.";
            ui.post(() -> {
                running = false;
                spinner.setVisibility(android.view.View.GONE);
                status.setText(msg);
                done.setVisibility(android.view.View.VISIBLE);
            });
        }
    }

    /**
     * WebView writes its profile list (app_webview/pref_store) when HomeDesk goes to the background. Wait for the
     * new profile to be in it, so the next start finds it at the folder we fill. (If it never shows up, WebView
     * gives the same "Profile N" number again on the next start, so going on is still right.)
     */
    private void waitForProfileList(File base, String id) throws InterruptedException {
        File prefs = new File(base, "pref_store");
        long until = System.currentTimeMillis() + 8000;
        while (System.currentTimeMillis() < until) {
            try {
                if (prefs.exists() && new String(Files.readAllBytes(prefs.toPath()), StandardCharsets.UTF_8).contains(id))
                    return;
            } catch (IOException ignored) {
            }
            Thread.sleep(200);
        }
    }

    /** Stops every other HomeDesk process (the main one holds WebView's databases open) and waits until gone. */
    private void stopMainProcess() throws InterruptedException {
        int me = Process.myPid();
        ActivityManager am = getSystemService(ActivityManager.class);
        java.util.List<ActivityManager.RunningAppProcessInfo> procs = am.getRunningAppProcesses();
        if (procs == null)
            return;
        Set<Integer> killed = new HashSet<>();
        for (ActivityManager.RunningAppProcessInfo p : procs) {
            if (p.pid != me && p.uid == Process.myUid()) {
                Process.killProcess(p.pid);
                killed.add(p.pid);
            }
        }
        long until = System.currentTimeMillis() + 5000;
        for (int pid : killed)
            while (new File("/proc/" + pid).exists() && System.currentTimeMillis() < until)
                Thread.sleep(100);
        Thread.sleep(300); // let the file system settle
    }

    private void copyDir(File from, File to, boolean top) throws IOException {
        File[] files = from.listFiles();
        if (files == null)
            return;
        for (File f : files) {
            if (top && SKIP.contains(f.getName()))
                continue;
            File target = new File(to, f.getName());
            if (f.isDirectory()) {
                if (!target.mkdirs() && !target.isDirectory())
                    throw new IOException("can't create " + target.getName());
                copyDir(f, target, false);
            } else if (f.isFile()) {
                copyFile(f, target);
            }
        }
    }

    private void copyFile(File from, File to) throws IOException {
        byte[] buf = new byte[256 * 1024];
        try (InputStream in = new FileInputStream(from); OutputStream out = new FileOutputStream(to)) {
            int n;
            long lastShown = 0;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                copied += n;
                if (copied - lastShown > 4 * 1024 * 1024) {
                    lastShown = copied;
                    show("Copying… " + mb(copied));
                }
            }
        }
        to.setLastModified(from.lastModified());
    }

    private static void deleteContents(File dir) throws IOException {
        File[] files = dir.listFiles();
        if (files == null)
            return;
        for (File f : files) {
            if (f.isDirectory())
                deleteContents(f);
            if (!f.delete() && f.exists())
                throw new IOException("can't clear " + f.getName());
        }
    }

    private static String mb(long bytes) {
        return String.format(java.util.Locale.ROOT, "%.1f MB", bytes / 1048576.0);
    }

    private void finishAndRestart() {
        startActivity(new Intent(this, MainActivity.class)
                .putExtra(MainActivity.EXTRA_SHOW_LIST, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        finishAndRemoveTask();
        ui.postDelayed(() -> Process.killProcess(Process.myPid()), 500); // this process is only for the copy
    }
}
