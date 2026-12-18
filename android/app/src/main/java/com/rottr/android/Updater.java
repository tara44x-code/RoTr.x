package com.rottr.android;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;

/**
 * RoTr.x online updates: only our own GitHub release (tag "latest").
 * version.json -> compare versionCode -> download RoTr.x.apk -> verify SHA-256
 * -> install in place with PackageInstaller (same signing key keeps game data).
 */
final class Updater {
    static final String BASE = "https://github.com/tara44x-code/RoTr.x/releases/download/latest/";
    private static final String TAG = "ROTTR";
    private static volatile boolean busy;

    private Updater() { }

    static void check(Launcher a, boolean manual) {
        if (busy) return;
        busy = true;
        Handler ui = new Handler(Looper.getMainLooper());
        if (manual) a.showStatusPublic(a.getString(R.string.upd_checking));
        new Thread(() -> {
            try {
                JSONObject j = new JSONObject(new String(get(BASE + "version.json?t=" + System.currentTimeMillis()),
                        java.nio.charset.StandardCharsets.UTF_8));
                int code = j.getInt("versionCode");
                String name = j.optString("versionName", "?");
                String sha = j.optString("sha256", "");
                Log.i(TAG, "rotrx updater-v1 remote=" + code + " " + name + " local=" + BuildConfig.VERSION_CODE);
                ui.post(() -> {
                    busy = false;
                    if (a.isFinishing()) return;
                    if (code > BuildConfig.VERSION_CODE) {
                        new AlertDialog.Builder(a)
                                .setTitle(R.string.upd_available_title)
                                .setMessage(a.getString(R.string.upd_available_msg, name, BuildConfig.VERSION_NAME))
                                .setPositiveButton(R.string.upd_download, (d, w) -> download(a, sha))
                                .setNegativeButton(R.string.upd_later, null)
                                .show();
                    } else if (manual) {
                        a.showStatusPublic(a.getString(R.string.upd_none, BuildConfig.VERSION_NAME));
                    }
                });
            } catch (Throwable t) {
                Log.w(TAG, "rotrx updater-v1 check failed: " + t);
                ui.post(() -> {
                    busy = false;
                    if (manual) a.showStatusPublic(a.getString(R.string.upd_failed, String.valueOf(t.getMessage())));
                });
            }
        }, "rotrx-update-check").start();
    }

    private static void download(Launcher a, String sha) {
        if (!a.getPackageManager().canRequestPackageInstalls()) {
            Toast.makeText(a, R.string.upd_need_permission, Toast.LENGTH_LONG).show();
            try {
                a.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + a.getPackageName())));
            } catch (Exception ignored) { }
            return;
        }
        if (busy) return;
        busy = true;
        Handler ui = new Handler(Looper.getMainLooper());
        File dir = new File(a.getCacheDir(), "update");
        dir.mkdirs();
        File apk = new File(dir, "RoTr.x.apk");
        new Thread(() -> {
            try {
                HttpURLConnection c = open(BASE + "RoTr.x.apk");
                long total = c.getContentLengthLong();
                MessageDigest md = MessageDigest.getInstance("SHA-256");
                try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(apk)) {
                    byte[] buf = new byte[1 << 16];
                    long done = 0; int n, lastPct = -1;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                        md.update(buf, 0, n);
                        done += n;
                        int pct = total > 0 ? (int) (done * 100 / total) : 0;
                        if (pct != lastPct) {
                            lastPct = pct;
                            ui.post(() -> a.showStatusPublic(a.getString(R.string.upd_downloading, pct)));
                        }
                    }
                } finally { c.disconnect(); }
                String got = hex(md.digest());
                if (!sha.isEmpty() && !sha.equalsIgnoreCase(got)) {
                    Log.e(TAG, "rotrx updater-v1 sha mismatch want=" + sha + " got=" + got);
                    apk.delete();
                    ui.post(() -> { busy = false; a.showStatusPublic(a.getString(R.string.upd_bad_hash)); });
                    return;
                }
                ui.post(() -> a.showStatusPublic(a.getString(R.string.upd_installing)));
                install(a, apk);
                ui.post(() -> busy = false);
            } catch (Throwable t) {
                Log.e(TAG, "rotrx updater-v1 download failed: " + t);
                ui.post(() -> {
                    busy = false;
                    a.showStatusPublic(a.getString(R.string.upd_install_failed, String.valueOf(t.getMessage())));
                });
            }
        }, "rotrx-update-download").start();
    }

    private static void install(Context ctx, File apk) throws Exception {
        PackageInstaller pi = ctx.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams sp =
                new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        sp.setAppPackageName(ctx.getPackageName());
        sp.setSize(apk.length());
        int id = pi.createSession(sp);
        try (PackageInstaller.Session s = pi.openSession(id)) {
            try (InputStream in = new FileInputStream(apk);
                 OutputStream out = s.openWrite("RoTr.x.apk", 0, apk.length())) {
                byte[] buf = new byte[1 << 16];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                s.fsync(out);
            }
            Intent i = new Intent(ctx, InstallReceiver.class);
            PendingIntent piIntent = PendingIntent.getBroadcast(ctx, id, i,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
            s.commit(piIntent.getIntentSender());
        }
    }

    /** Receives the installer status; asks the user to confirm when needed. */
    public static final class InstallReceiver extends BroadcastReceiver {
        @Override public void onReceive(Context ctx, Intent intent) {
            int st = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
            Log.i(TAG, "rotrx updater-v1 install status=" + st + " "
                    + intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE));
            if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent confirm = (Intent) intent.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    ctx.startActivity(confirm);
                }
            } else if (st != PackageInstaller.STATUS_SUCCESS) {
                Toast.makeText(ctx, ctx.getString(R.string.upd_install_failed,
                        String.valueOf(intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))),
                        Toast.LENGTH_LONG).show();
            }
        }
    }

    private static HttpURLConnection open(String url) throws Exception {
        // GitHub release downloads redirect (https -> https), followed here by hand.
        for (int hop = 0; hop < 6; hop++) {
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(15000);
            c.setReadTimeout(30000);
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("User-Agent", "RoTr.x/" + BuildConfig.VERSION_NAME);
            c.setUseCaches(false);
            int rc = c.getResponseCode();
            if (rc >= 300 && rc < 400) {
                String loc = c.getHeaderField("Location");
                c.disconnect();
                if (loc == null || !loc.startsWith("https://")) throw new java.io.IOException("bad redirect");
                url = loc;
                continue;
            }
            if (rc != 200) { c.disconnect(); throw new java.io.IOException("HTTP " + rc); }
            return c;
        }
        throw new java.io.IOException("too many redirects");
    }

    private static byte[] get(String url) throws Exception {
        HttpURLConnection c = open(url);
        try (InputStream in = c.getInputStream()) { return readAll(in); }
        finally { c.disconnect(); }
    }

    static byte[] readAll(InputStream in) throws java.io.IOException {
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        return bo.toByteArray();
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x));
        return sb.toString();
    }
}
