package com.mk.touchfix;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import rikka.shizuku.Shizuku;
import rikka.shizuku.ShizukuRemoteProcess;

/**
 * On-device controller for the TouchFix relay.
 *
 * The relay must run with shell privileges, so this app uses Shizuku to
 * launch it: app_process runs com.mk.touchfix.Main straight out of this APK.
 * The relay keeps running after the app is closed, until it's stopped or
 * the device reboots.
 */
public class MainActivity extends Activity {

    private static final String SHIZUKU_PKG = "moe.shizuku.privileged.api";
    private static final String LOG = "/data/local/tmp/touchfix.log";
    private static final String MAIN_CLASS = "com.mk.touchfix.Main";
    // Bracket pattern so pgrep/pkill don't match the shell running the command itself.
    private static final String MAIN_PATTERN = "'com[.]mk[.]touchfix[.]Main'";
    private static final int REQ = 7;

    private enum State { CHECKING, NO_SHIZUKU_APP, SHIZUKU_NOT_RUNNING, NEED_PERMISSION, STOPPED, RUNNING }

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService bg = Executors.newSingleThreadExecutor();

    private TextView statusView;
    private TextView hintView;
    private TextView logView;
    private Button mainButton;
    private State state = State.CHECKING;

    private final Shizuku.OnBinderReceivedListener binderReceived = this::refresh;
    private final Shizuku.OnBinderDeadListener binderDead = this::refresh;
    private final Shizuku.OnRequestPermissionResultListener permResult = (code, result) -> refresh();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        buildUi();
        Shizuku.addBinderReceivedListenerSticky(binderReceived);
        Shizuku.addBinderDeadListener(binderDead);
        Shizuku.addRequestPermissionResultListener(permResult);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    @Override
    protected void onDestroy() {
        Shizuku.removeBinderReceivedListener(binderReceived);
        Shizuku.removeBinderDeadListener(binderDead);
        Shizuku.removeRequestPermissionResultListener(permResult);
        bg.shutdown();
        super.onDestroy();
    }

    // ------------------------------------------------------------------ UI

    private void buildUi() {
        int pad = dp(16);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("TouchFix");
        title.setTextSize(24);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText("Makes the touchscreen work in Unity games like MTG Arena.");
        sub.setTextSize(13);
        root.addView(sub);

        statusView = new TextView(this);
        statusView.setTextSize(18);
        statusView.setTypeface(Typeface.DEFAULT_BOLD);
        statusView.setPadding(0, dp(14), 0, dp(4));
        root.addView(statusView);

        hintView = new TextView(this);
        hintView.setTextSize(14);
        root.addView(hintView);

        mainButton = new Button(this);
        mainButton.setTextSize(18);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(64));
        lp.topMargin = dp(12);
        mainButton.setLayoutParams(lp);
        mainButton.setOnClickListener(v -> onMainButton());
        root.addView(mainButton);

        Button refresh = new Button(this);
        refresh.setText("Refresh");
        refresh.setOnClickListener(v -> refresh());
        root.addView(refresh);

        TextView logTitle = new TextView(this);
        logTitle.setText("Log");
        logTitle.setTypeface(Typeface.DEFAULT_BOLD);
        logTitle.setPadding(0, dp(12), 0, dp(4));
        root.addView(logTitle);

        logView = new TextView(this);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextSize(11);
        logView.setTextIsSelectable(true);
        root.addView(logView);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        setContentView(scroll);
        mainButton.requestFocus(); // so the D-pad / A button works right away
        render();
    }

    private void render() {
        switch (state) {
            case CHECKING:
                statusView.setText("Checking…");
                hintView.setText("");
                mainButton.setText("…");
                mainButton.setEnabled(false);
                break;
            case NO_SHIZUKU_APP:
                statusView.setText("Shizuku is not installed");
                hintView.setText("TouchFix needs the free Shizuku app to run with the right permission (no root needed). Install it, start it with Wireless debugging, then come back.");
                mainButton.setText("Get Shizuku");
                mainButton.setEnabled(true);
                break;
            case SHIZUKU_NOT_RUNNING:
                statusView.setText("Shizuku is not running");
                hintView.setText("Open Shizuku and start it (\"Start via Wireless debugging\"). You need to do this again after every reboot.");
                mainButton.setText("Open Shizuku");
                mainButton.setEnabled(true);
                break;
            case NEED_PERMISSION:
                statusView.setText("Permission needed");
                hintView.setText("Allow TouchFix to use Shizuku.");
                mainButton.setText("Grant permission");
                mainButton.setEnabled(true);
                break;
            case STOPPED:
                statusView.setText("● Off");
                statusView.setTextColor(0xFFE57373);
                hintView.setText("Touch works normally in most apps, but Unity games like MTG Arena ignore it.");
                mainButton.setText("Start TouchFix");
                mainButton.setEnabled(true);
                break;
            case RUNNING:
                statusView.setText("● On");
                statusView.setTextColor(0xFF81C784);
                hintView.setText("Your touches are being relayed as a plain touchscreen. It keeps running after you close this app, until you stop it or reboot.");
                mainButton.setText("Stop TouchFix");
                mainButton.setEnabled(true);
                break;
        }
        if (state != State.STOPPED && state != State.RUNNING) {
            statusView.setTextColor(0xFFFFB74D);
        }
    }

    private void setState(State s, String log) {
        ui.post(() -> {
            state = s;
            if (log != null) logView.setText(log);
            render();
        });
    }

    // -------------------------------------------------------------- actions

    private void onMainButton() {
        switch (state) {
            case NO_SHIZUKU_APP:
                openUrl("https://shizuku.rikka.app/download/");
                break;
            case SHIZUKU_NOT_RUNNING:
                Intent i = getPackageManager().getLaunchIntentForPackage(SHIZUKU_PKG);
                if (i != null) startActivity(i);
                break;
            case NEED_PERMISSION:
                try {
                    Shizuku.requestPermission(REQ);
                } catch (Throwable t) {
                    logView.setText("Permission request failed: " + t);
                }
                break;
            case STOPPED:
                runAndRefresh(startCommand());
                break;
            case RUNNING:
                runAndRefresh("pkill -f " + MAIN_PATTERN + "; sleep 0.5; echo stopped >> " + LOG);
                break;
            default:
                break;
        }
    }

    private String startCommand() {
        String apk = getApplicationInfo().sourceDir;
        // No pkill here: its pattern would match this very command line and kill it.
        return ""
                + "( setsid env CLASSPATH='" + apk + "' app_process /system/bin " + MAIN_CLASS
                + " > " + LOG + " 2>&1 & ); sleep 1.5";
    }

    private void runAndRefresh(String cmd) {
        mainButton.setEnabled(false);
        bg.execute(() -> {
            try {
                exec(cmd);
            } catch (Throwable t) {
                setState(state, "Error: " + t);
            }
            refreshNow();
        });
    }

    private void refresh() {
        bg.execute(this::refreshNow);
    }

    /** Runs on the background thread. */
    private void refreshNow() {
        if (!isInstalled(SHIZUKU_PKG) && !Shizuku.pingBinder()) {
            setState(State.NO_SHIZUKU_APP, null);
            return;
        }
        if (!Shizuku.pingBinder()) {
            setState(State.SHIZUKU_NOT_RUNNING, null);
            return;
        }
        if (Shizuku.isPreV11() || Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            setState(State.NEED_PERMISSION, null);
            return;
        }
        try {
            String pids = exec("pgrep -f " + MAIN_PATTERN).trim();
            String log = exec("tail -n 40 " + LOG + " 2>/dev/null");
            setState(pids.isEmpty() ? State.STOPPED : State.RUNNING, log);
        } catch (Throwable t) {
            setState(State.STOPPED, "Error talking to Shizuku: " + t);
        }
    }

    // --------------------------------------------------------------- helpers

    /** Run a shell command through Shizuku (as shell) and return its output. */
    private static String exec(String cmd) throws Exception {
        Method m = Shizuku.class.getDeclaredMethod("newProcess",
                String[].class, String[].class, String.class);
        m.setAccessible(true);
        ShizukuRemoteProcess p = (ShizukuRemoteProcess) m.invoke(null,
                new Object[]{new String[]{"sh", "-c", cmd + " 2>&1"}, null, null});
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
            String line;
            while ((line = r.readLine()) != null) sb.append(line).append('\n');
        }
        p.waitFor();
        return sb.toString();
    }

    private boolean isInstalled(String pkg) {
        try {
            getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Throwable ignored) {
        }
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
