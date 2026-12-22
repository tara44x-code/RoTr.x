package com.rottr.android;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.input.InputManager;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.InputDevice;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Start screen for Rise of the Tomb Raider Android: locates or imports PC game data
 * (including removable SD cards via getExternalFilesDirs), manages Vulkan drivers
 * (Auto / Bundled Turnip / System / Custom .zip/.so), saves, presets, and launches the game.
 */
public class Launcher extends Activity {
    private static final int PICK_FOLDER = 1, PICK_PACK = 2, PICK_DRIVER = 3, EXPORT_LOG = 4, PICK_CT = 5,
            BACKUP_SAVE = 6, RESTORE_SAVE = 7;   // backup-v1
    private boolean updateMode;                  // update-v1: re-import compares same-size files too

    /** ct-v1: the imported Cheat Engine table the game reads at boot. */
    static java.io.File ctFile(android.content.Context c) { return new java.io.File(new java.io.File(c.getFilesDir(), "ct"), "active.ct"); }
    static final String PREFS = "rottrrecomp";
    static final boolean LOG = "1".equals(System.getenv("W64_LOG")); // loggers-off-v1
    static final String PREF_RES = "res_mode";     // RenderRes modes; saved 900/1080 migrate
    static final String PREF_AA = "aa_mode";       // gfx-clarity-v1 off | fxaa | smaa, default smaa
    static final String PREF_MOTION_BLUR = "motion_blur"; // gfx-clarity-v1, default off
    static final String PREF_DOF = "depth_of_field";      // gfx-clarity-v1, default off
    static final String PREF_PRESET = "gfx_preset"; // low | balanced | high
    static final String PREF_FPS = "fps_cap";      // 30 | 60 | 90 | 120
    static final String PREF_TOUCH = "touch_mode"; // legacy only, deleted: touch is always on
    static final String PREF_HUD = "hud_on";       // boolean, default on
    static final String PREF_PAD_POPUP = "pad_popup"; // gamepad connected popup, default on
    static final String PREF_WINFG = "winfg_x2";   // winfg-v1 Win-FG x2 frame generation, default off
    static final String PREF_UPSCALE = "upscale_mode"; // upscale-v1 off | sgsr1 | fsr1, default off
    static final String PREF_SHARPEN = "upscale_sharpen"; // low | default | high
    static final String PREF_LANG = "game_lang";   // re2-wiring-v1 Steam spelling, default english
    // ROTTR's Steam languages, exact Steam API spellings. The files must
    // be in the user's own copy; this only tells the game which to use.
    static final String[] GAME_LANGS = {"english", "french", "italian", "german",
            "spanish", "dutch", "polish", "brazilian", "russian", "japanese",
            "schinese", "tchinese", "koreana", "arabic"};
    static final String[] GAME_LANG_NAMES = {"English", "French", "Italian", "German",
            "Spanish", "Dutch", "Polish", "Portuguese (Brazil)", "Russian", "Japanese",
            "Chinese (Simplified)", "Chinese (Traditional)", "Korean", "Arabic"};
    static String upscaleMode(SharedPreferences p) {
        String m = p.getString(PREF_UPSCALE, "off");
        return "sgsr1".equals(m) || "fsr1".equals(m) || "fsr1c".equals(m) || "fsr1m".equals(m) ? m : "off";
    }
    static String sharpenMode(SharedPreferences p) {
        String m = p.getString(PREF_SHARPEN, "default");
        return "low".equals(m) || "high".equals(m) ? m : "default";
    }
    static String gameLang(SharedPreferences p) {
        String m = p.getString(PREF_LANG, "english");
        for (String l : GAME_LANGS) if (l.equals(m)) return m;
        return "english";
    }
    // core-only-v1: ZeroFG, graphics-compression and perf switches removed (2026-12-14).
    private TextView status, helpView, locationView, panelTitle, menuHint;
    private View footerHints, menuPanel;
    private Typeface fontMedium, fontSemi, fontLauncher;
    private float uiScale = 1f;
    private boolean enSprites = true;
    private final java.util.Map<String, android.graphics.Bitmap> iceCache = new java.util.HashMap<>();
    private ImageView headerImg, headerStrip;
    private FrameLayout headerHost;
    private LinearLayout contentPanel;
    private LinearLayout progressPanel;
    private View[] catPages;
    private int openCat = -1;
    private ProgressBar bar;
    private IceRow play, graphicsBtn, controlsBtn, exitBtn, optionsBtn, repoBtn, licBtn, autoTuneBtn, ctBtn, discoverBtn, ctOnlyBtn, turboBtn, trModeBtn, backupBtn, restoreBtn, updateGameBtn;
    private IceRow importBtn, packBtn;
    private Button cancelBtn;
    // ice-launcher-v1 (was modern-launcher-v1): this screen is both the
    // Android launcher and the main menu -- one Start, ice-glass panel
    // from the approved concepts, full pad navigation.
    private final List<Button> menuButtons = new ArrayList<>();
    private final List<List<Button>> pageButtons = new ArrayList<>();
    private final java.util.Map<Button, java.util.function.IntConsumer> cyclers =
            new java.util.IdentityHashMap<>();
    private final Button[] rememberedPageFocus = new Button[3];
    private Button focusedButton;
    private boolean focusInPanel;
    private View padEditorRoot;
    private int confirmKeyDown, stickDir, lastNavDir;
    private long lastNavTime;
    private IceRow presetBtn, resBtn, aaBtn, motionBlurBtn, dofBtn, fpsBtn, winfgBtn, upscaleBtn, sharpenBtn, langBtn, hudBtn, touchBtn, gyroBtn, gyroSensBtn, gyroInvXBtn, gyroInvYBtn, drvBtn, importDrvBtn, removeDrvBtn, clearJitBtn, copyLogBtn, exportLogBtn;
    private IceRow gamepadBtn, padCustomizeBtn, padPopupBtn, resetPadBtn;
    private InputManager inputManager;
    private final InputManager.InputDeviceListener gamepadListener = new InputManager.InputDeviceListener() {
        @Override public void onInputDeviceAdded(int deviceId) { updateGamepadButton(); }
        @Override public void onInputDeviceRemoved(int deviceId) { updateGamepadButton(); }
        @Override public void onInputDeviceChanged(int deviceId) { updateGamepadButton(); }
    };
    private android.os.ParcelFileDescriptor packFd;
    private GameImporter importer;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private android.media.SoundPool tapPool;
    private int iceTapId;
    private boolean iceTapLoaded;
    private long lastIceTapMs;

    /** All mounted app-specific game directories (internal + removable SD cards). */
    static List<File> allImportDirs(Activity a) {
        List<File> out = new ArrayList<>();
        File[] ext = a.getExternalFilesDirs(null);
        if (ext != null) {
            for (File f : ext) {
                if (f != null && Environment.MEDIA_MOUNTED.equals(Environment.getExternalStorageState(f))) {
                    out.add(new File(f, "game"));
                }
            }
        }
        if (out.isEmpty()) {
            File def = a.getExternalFilesDir(null);
            if (def != null) out.add(new File(def, "game"));
        }
        return out;
    }

    /** All mounted OBB directories (internal + removable SD cards). */
    static List<File> allObbDirs(Activity a) {
        List<File> out = new ArrayList<>();
        File[] obbs = a.getObbDirs();
        if (obbs != null) {
            for (File f : obbs) {
                if (f != null && Environment.MEDIA_MOUNTED.equals(Environment.getExternalStorageState(f))) {
                    out.add(f);
                }
            }
        }
        return out;
    }

    /** Preferred import destination: mounted volume with the most free space (prefers SD card for 23.5 GB PAK). */
    static File bestImportDir(Activity a) {
        List<File> dirs = allImportDirs(a);
        File best = dirs.get(0);
        long bestFree = GameImporter.freeBytes(best);
        for (int i = 1; i < dirs.size(); i++) {
            File cand = dirs.get(i);
            long free = GameImporter.freeBytes(cand);
            if (free > bestFree) { best = cand; bestFree = free; }
        }
        return best;
    }

    static boolean isSdCard(Activity a, File dir) {
        File[] ext = a.getExternalFilesDirs(null);
        if (ext != null && ext.length > 1) {
            String p = dir.getAbsolutePath();
            for (int i = 1; i < ext.length; i++) {
                if (ext[i] != null && p.startsWith(ext[i].getAbsolutePath())) return true;
            }
        }
        return false;
    }

    /** Locates installed game data across internal storage, removable SD card, and OBB dirs. */
    static File gameDir(Activity a) {
        for (File d : allImportDirs(a)) {
            if (GameImporter.installed(d)) return d;
        }
        for (File o : allObbDirs(a)) {
            if (GameImporter.installed(o)) return o;
        }
        return bestImportDir(a);
    }

    /** saves=private-v1: real app-private internal storage (data/data),
     *  NOT Android/media FUSE. Device log 2026-12-14: the main thread froze
     *  ~5 s in Steam RemoteStorage #19 doing directory work on the media
     *  saves folder at Continue/New Game click. The user does not need to
     *  pull saves out, so saves/profile/RemoteStorage all live here now;
     *  existing saves are migrated once (migrateSavesToPrivate) and the
     *  originals stay untouched as backup. In-place updates keep this
     *  directory; uninstalling the app deletes it. Clear AOT Cache only
     *  touches userDir caches, never this. */
    static File saveDir(Activity a) {
        File s = new File(a.getFilesDir(), "saves");
        s.mkdirs();
        return s;
    }

    /** Every place a previous build may have written saves. */
    @SuppressWarnings("deprecation")
    private static List<File> legacySaveDirs(Activity a) {
        List<File> out = new ArrayList<>();
        File[] media = a.getExternalMediaDirs();
        if (media != null) for (File m : media) if (m != null) out.add(new File(m, "saves"));
        out.add(new File(userDir(a), "steam_saves"));
        out.add(new File(userDir(a), "C/Users/Player/Documents/Rise of the Tomb Raider"));
        return out;
    }

    static File userDir(Activity a) { return new File(a.getExternalFilesDir(null), "user"); }
    static File jitCacheDir(Activity a) { return new File(userDir(a), "jit_cache"); }
    /** The runtime's actual AOT code cache (w64_jit.c). jit_cache is the
     *  seeded-bundle directory; size and clear must cover both. */
    static File aotCacheDir(Activity a) { return new File(userDir(a), "aot_cache"); }

    private int dp(int v) { return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()); }

    private static long dirSize(File f) {
        if (f == null || !f.exists()) return 0L;
        if (f.isFile()) return f.length();
        File[] list = f.listFiles();
        if (list == null) return 0L;
        long s = 0L;
        for (File c : list) s += dirSize(c);
        return s;
    }

    private static void deleteRecursive(File f) {
        if (f == null || !f.exists()) return;
        File[] list = f.listFiles();
        if (list != null) for (File c : list) deleteRecursive(c);
        f.delete();
    }

    private String driverLabel(SharedPreferences p) {
        String mode = p.getString(VulkanDriverManager.PREF_DRIVER_MODE, "auto");
        if ("turnip".equals(mode)) return getString(R.string.drv_turnip);
        if ("system".equals(mode)) return getString(R.string.drv_system);
        VulkanDriverManager.CustomDriver cd = VulkanDriverManager.findSelected(this, p);
        if (cd != null) return getString(R.string.drv_custom, cd.name);
        return getString(R.string.drv_auto);
    }

    private boolean isLowRamDevice() {
        android.app.ActivityManager am = (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
        if (am == null) return false;
        android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
        am.getMemoryInfo(mi);
        return mi.totalMem > 0L && mi.totalMem <= (9L << 30);
    }

    private String defaultPreset() { return "balanced"; }

    // ---- RoTr.x autotune-v1: settings picked from the device's SoC + RAM ----
    static final String PREF_AUTOTUNED = "rotrx_autotuned_v1";
    static final String PREF_DISCOVER = "rotrx_discover_v1";
    static final String PREF_CT_ONLY = "rotrx_ct_only_v1";  // ct-only-v1: default ON (owner's choice)
    static final String PREF_TRAINER_NEW = "rotrx_trainer_ctengine_v1";  // ctv-v1: default OFF (old trainer)
    static final String PREF_TURBO = "rotrx_turbo_v1";      // turbo-v1: ADPF hints, default ON // discover-v1: watch health stores (one-time, slower)
    static final String PREF_AUTOTUNED2 = "rotrx_autotuned_v3"; // perf-v1: re-tune once after the 11-22 FPS report
    /** {tier name, res mode, preset, fps, aa, upscale} */
    String[] recommendedGfx() {
        String soc = android.os.Build.VERSION.SDK_INT >= 31 && android.os.Build.SOC_MODEL != null
                ? android.os.Build.SOC_MODEL.toUpperCase(Locale.ROOT) : "";
        String tier;
        if (soc.startsWith("SM8750") || soc.startsWith("SM8850") || soc.startsWith("SM8845")) tier = "elite";
        else if (soc.startsWith("SM8735") || soc.startsWith("SM8650") || soc.startsWith("SM8635")) tier = "high";
        else if (soc.startsWith("SM8550") || soc.startsWith("SM8475") || soc.startsWith("SM8450")) tier = "mid";
        else tier = "low";
        // perf-v2: upscaler OFF like upstream v0.2.0 defaults (the owner's 54-60 FPS
        // run); the compositor scales the 720p frame for free.
        String res, preset, aa = "fxaa", up = "off";
        int fps;
        switch (tier) {
            // perf-v1: gameplay (not the menu) decides; "balanced" kept TressFX,
            // SSR, tessellation and soft shadows on and fell to 11-22 FPS on 8 Elite.
            case "elite": res = "h720"; preset = "perf"; fps = 60; break;
            case "high":  res = "h720"; preset = "perf"; fps = 60; break;
            case "mid":   res = "h640"; preset = "perf"; fps = 30; break;
            default:      res = "540";  preset = "perf"; fps = 30; break;
        }
        return new String[]{tier + (soc.isEmpty() ? "" : " " + soc), res, preset, String.valueOf(fps), aa, up};
    }

    void applyRecommendedGfx(boolean announce) {
        String[] r = recommendedGfx();
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putString(PREF_RES, r[1]).putString(PREF_PRESET, r[2])
                .putInt(PREF_FPS, Integer.parseInt(r[3])).putString(PREF_AA, r[4])
                .putString(PREF_UPSCALE, r[5]).putBoolean(PREF_WINFG, false)
                .putBoolean(PREF_MOTION_BLUR, false).putBoolean(PREF_DOF, false)
                .putBoolean(PREF_AUTOTUNED, true).putBoolean(PREF_AUTOTUNED2, true).apply();
        android.util.Log.i("ROTTR", "rotrx autotune-v1 tier=" + r[0] + " res=" + r[1] + " preset=" + r[2] + " fps=" + r[3]);
        if (autoTuneBtn != null) { updateSettingButtons(); }
        if (announce) {
            int[] panel = panelSize(this);
            int[] px = RenderRes.renderSize(r[1], panel[0], panel[1]);
            showStatus(getString(R.string.autotune_done, px[0] + "×" + px[1], r[2], r[3]));
        }
    }
    private int defaultFps() { return 30; } // stable pacing default: GPU-bound, 60 fluctuates + heats
    private String defaultRes() {
        // gfx-clarity-v1: the old default was inverted (non-low-RAM got
        // the 960-wide mode, low-RAM big panels got 1920-wide).
        // Conservative and proven now; saved prefs are unaffected.
        return isLowRamDevice() ? "540" : "720";
    }

    /** Real landscape panel pixels {w, h}, shared by label and game. */
    static int[] panelSize(android.app.Activity a) {
        android.util.DisplayMetrics dm = new android.util.DisplayMetrics();
        a.getWindowManager().getDefaultDisplay().getRealMetrics(dm);
        return new int[]{Math.max(dm.widthPixels, dm.heightPixels),
                Math.min(dm.widthPixels, dm.heightPixels)};
    }

    /** Saved/default mode mapped onto this panel (RenderRes). */
    private String currentResMode(SharedPreferences p) {
        int[] panel = panelSize(this);
        return RenderRes.effectiveMode(p.getString(PREF_RES, defaultRes()), panel[0], panel[1]);
    }

    static String aaMode(SharedPreferences p) {
        String aa = p.getString(PREF_AA, "smaa");
        return "off".equals(aa) || "fxaa".equals(aa) ? aa : "smaa";
    }

    private void updateSettingButtons() {
        SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);

        String preset = p.getString(PREF_PRESET, defaultPreset());
        int pStr = R.string.preset_low;
        if ("perf".equals(preset)) pStr = R.string.preset_perf;
        else if ("balanced".equals(preset)) pStr = R.string.preset_balanced;
        else if ("high".equals(preset)) pStr = R.string.preset_high;
        presetBtn.setText(getString(R.string.setting_preset, getString(pStr)));
        presetBtn.valueText = getString(pStr);
        // gfx-clarity-v1: preset labels carry no AA claim any more (the
        // Anti-Aliasing row owns it), so the old value sprites are wrong
        // and the value is live text.
        presetBtn.valueSprite = null;
        presetBtn.liveValue = true;

        // Actual render pixels for this panel, from the same RenderRes
        // the game launches with. No fictional "720p" for 1280x592.
        int[] panel = panelSize(this);
        String res = currentResMode(p);
        int[] rs = RenderRes.renderSize(res, panel[0], panel[1]);
        String resLabel = ("native".equals(res) ? getString(R.string.res_native) + " " : "")
                + rs[0] + "\u00d7" + rs[1];
        resBtn.setText(getString(R.string.setting_res, resLabel));
        resBtn.valueText = resLabel;
        resBtn.valueSprite = null;
        resBtn.liveValue = true;

        if (aaBtn != null) {
            String aa = aaMode(p);
            String aaLabel = getString("off".equals(aa) ? R.string.hud_off
                    : "fxaa".equals(aa) ? R.string.aa_fxaa : R.string.aa_smaa);
            aaBtn.setText(getString(R.string.setting_aa, aaLabel));
            aaBtn.valueText = aaLabel;
            aaBtn.valueSprite = null;
            aaBtn.liveValue = true;
        }
        if (motionBlurBtn != null) {
            boolean mb = p.getBoolean(PREF_MOTION_BLUR, false);
            motionBlurBtn.setText(getString(R.string.setting_motion_blur,
                    getString(mb ? R.string.hud_on : R.string.hud_off)));
            motionBlurBtn.valueText = getString(mb ? R.string.hud_on : R.string.hud_off);
            motionBlurBtn.valueSprite = mb ? "val_on" : "val_off";
        }
        if (dofBtn != null) {
            boolean dof = p.getBoolean(PREF_DOF, false);
            dofBtn.setText(getString(R.string.setting_dof,
                    getString(dof ? R.string.hud_on : R.string.hud_off)));
            dofBtn.valueText = getString(dof ? R.string.hud_on : R.string.hud_off);
            dofBtn.valueSprite = dof ? "val_on" : "val_off";
        }

        int fps = p.getInt(PREF_FPS, defaultFps());
        fpsBtn.setText(getString(R.string.setting_fps, getString(
                fps == 30 ? R.string.fps_30 : fps == 90 ? R.string.fps_90
                        : fps == 120 ? R.string.fps_120 : R.string.fps_60)));
        fpsBtn.valueText = getString(fps == 30 ? R.string.fps_30 : fps == 90 ? R.string.fps_90
                : fps == 120 ? R.string.fps_120 : R.string.fps_60);
        fpsBtn.valueSprite = "val_fps_" + (fps == 30 || fps == 90 || fps == 120 ? fps : 60);
        if (fps == 40 || fps == 45) {   // pace-v2: steady caps, live text (no sprite)
            String t = getString(fps == 40 ? R.string.fps_40 : R.string.fps_45);
            fpsBtn.setText(getString(R.string.setting_fps, t));
            fpsBtn.valueText = t; fpsBtn.valueSprite = null;
        }
        if (winfgBtn != null) {
            boolean fg = p.getBoolean(PREF_WINFG, false);
            winfgBtn.setText(getString(R.string.setting_winfg, getString(fg ? R.string.hud_on : R.string.hud_off)));
            winfgBtn.valueText = getString(fg ? R.string.hud_on : R.string.hud_off);
            winfgBtn.valueSprite = fg ? "val_on" : "val_off";
        }
        if (upscaleBtn != null) {
            // upscale-v1: spatial FSR1/SGSR1 only. No FSR2/FSR3 row: this
            // runtime has no motion vectors, identified depth, camera
            // jitter or near/far/FOV, so a temporal label would be fake.
            String up = upscaleMode(p);
            String upLabel = getString("sgsr1".equals(up) ? R.string.upscale_sgsr1
                    : "fsr1".equals(up) ? R.string.upscale_fsr1
                    : "fsr1c".equals(up) ? R.string.upscale_fsr1c
                    : "fsr1m".equals(up) ? R.string.upscale_fsr1m : R.string.hud_off);
            upscaleBtn.setText(getString(R.string.setting_upscale, upLabel));
            upscaleBtn.valueText = upLabel;
            upscaleBtn.valueSprite = null;
            upscaleBtn.liveValue = true;
        }
        if (sharpenBtn != null) {
            String sh = sharpenMode(p);
            String shLabel = getString("low".equals(sh) ? R.string.sharpen_low
                    : "high".equals(sh) ? R.string.sharpen_high : R.string.sharpen_default);
            sharpenBtn.setText(getString(R.string.setting_sharpen, shLabel));
            sharpenBtn.valueText = shLabel;
            sharpenBtn.valueSprite = null;
            sharpenBtn.liveValue = true;
        }
        if (langBtn != null) {
            String name = GAME_LANG_NAMES[java.util.Arrays.asList(GAME_LANGS).indexOf(gameLang(p))];
            langBtn.setText(getString(R.string.setting_language, name));
            langBtn.valueText = name;
            langBtn.valueSprite = null;
            langBtn.liveValue = true;
        }
        if (hudBtn != null) {
            boolean hud = p.getBoolean(PREF_HUD, true);
            hudBtn.setText(getString(R.string.setting_hud, getString(hud ? R.string.hud_on : R.string.hud_off)));
            hudBtn.valueText = getString(hud ? R.string.hud_on : R.string.hud_off);
            hudBtn.valueSprite = hud ? "val_on" : "val_off";
        }

        // Same row/design, honest fixed value: no Auto/Off exists anymore.
        touchBtn.setText(getString(R.string.setting_touch, getString(R.string.touch_on)));
        touchBtn.valueText = getString(R.string.touch_on);
        touchBtn.valueSprite = "val_always_on";
        if (gyroBtn != null) { // RoTr.x gyro-v1
            boolean on = p.getBoolean(PadView.PREF_GYRO, false);
            gyroBtn.valueText = getString(on ? R.string.hud_on : R.string.hud_off);
            gyroBtn.valueSprite = on ? "toggle_on" : "toggle_off";
            int sens = p.getInt(PadView.PREF_GYRO_SENS, 100);
            gyroSensBtn.valueText = String.format(Locale.ROOT, "%.1fx", sens / 100f);
            gyroSensBtn.valueSprite = null;
            boolean ix = p.getBoolean(PadView.PREF_GYRO_INV_X, false), iy = p.getBoolean(PadView.PREF_GYRO_INV_Y, false);
            gyroInvXBtn.valueSprite = ix ? "toggle_on" : "toggle_off";
            gyroInvYBtn.valueSprite = iy ? "toggle_on" : "toggle_off";
            for (IceRow r : new IceRow[]{gyroBtn, gyroSensBtn, gyroInvXBtn, gyroInvYBtn}) r.invalidate();
        }

        if (padPopupBtn != null) {
            boolean popup = p.getBoolean(PREF_PAD_POPUP, true);
            padPopupBtn.setText(getString(R.string.setting_pad_popup, getString(popup ? R.string.hud_on : R.string.hud_off)));
            padPopupBtn.valueText = getString(popup ? R.string.hud_on : R.string.hud_off);
            padPopupBtn.valueSprite = popup ? "toggle_on" : "toggle_off";
        }
        updateGamepadButton();

        drvBtn.setText(getString(R.string.setting_driver, driverLabel(p)));
        drvBtn.valueText = driverLabel(p);
        VulkanDriverManager.CustomDriver selCustom = VulkanDriverManager.findSelected(this, p);
        String drvMode = p.getString(VulkanDriverManager.PREF_DRIVER_MODE, "auto");
        // Custom driver names are unknown dynamic text: live Noto, no sprite.
        drvBtn.valueSprite = selCustom != null ? null
                : "turnip".equals(drvMode) ? "val_drv_turnip"
                : "system".equals(drvMode) ? "val_drv_system" : "val_auto";
        for (IceRow r : new IceRow[]{presetBtn, resBtn, aaBtn, motionBlurBtn, dofBtn, fpsBtn, winfgBtn, upscaleBtn, sharpenBtn, langBtn, hudBtn, touchBtn, padPopupBtn, drvBtn}) {
            if (r != null) r.invalidate();
        }
        removeDrvBtn.setVisibility(selCustom != null ? View.VISIBLE : View.GONE);
        ensureValidFocus();
    }

    /** Gamepad management status: connected hardware pad name(s), live-updated. */
    private void updateGamepadButton() {
        List<InputDevice> pads = PadView.realGamepads();
        if (gamepadBtn == null) return;
        if (pads.isEmpty()) {
            gamepadBtn.setText(getString(R.string.setting_gamepad, getString(R.string.gamepad_none)));
            gamepadBtn.valueText = getString(R.string.gamepad_none);
        } else {
            String name = PadView.gamepadName(pads.get(0));
            if (name == null) name = getString(R.string.gamepad_generic);
            if (pads.size() > 1) name = getString(R.string.gamepad_plus_more, name, pads.size() - 1);
            gamepadBtn.setText(getString(R.string.setting_gamepad, name));
            gamepadBtn.valueText = name;
        }
        gamepadBtn.invalidate();
    }

    // Settings cyclers. dir is +1 (tap / A / Right) or -1 (Left); values
    // and wrap-around are the old tap cycles, so touch is unchanged.
    private void cycleStringPref(String key, String def, String[] values, int dir) {
        SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
        int i = java.util.Arrays.asList(values).indexOf(p.getString(key, def));
        String next = values[i < 0 ? 0 : Math.floorMod(i + dir, values.length)];
        p.edit().putString(key, next).apply();
        updateSettingButtons();
    }

    private void cyclePreset(int dir) {
        cycleStringPref(PREF_PRESET, defaultPreset(), new String[]{"perf", "low", "balanced", "high"}, dir);
    }

    private void cycleRes(int dir) {
        SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
        int[] panel = panelSize(this);
        String[] modes = RenderRes.resModes(panel[0], panel[1]);
        int i = java.util.Arrays.asList(modes).indexOf(currentResMode(p));
        p.edit().putString(PREF_RES,
                modes[i < 0 ? 0 : Math.floorMod(i + dir, modes.length)]).apply();
        updateSettingButtons();
    }

    private void cycleAa(int dir) {
        // Authoritative AA: Off/FXAA/SMAA only. ROTTR has no TAA and the
        // SSAAQuality enum is unproven, so SSAA is not offered or guessed
        // (direct higher render resolution beats it here anyway).
        cycleStringPref(PREF_AA, "smaa", new String[]{"off", "fxaa", "smaa"}, dir);
    }

    private void cycleUpscale(int dir) {
        cycleStringPref(PREF_UPSCALE, "off", new String[]{"off", "sgsr1", "fsr1m", "fsr1", "fsr1c"}, dir);   // fsr-compute-v1
    }

    private void cycleSharpen(int dir) {
        cycleStringPref(PREF_SHARPEN, "default", new String[]{"low", "default", "high"}, dir);
    }

    private void cycleLang(int dir) {
        cycleStringPref(PREF_LANG, "english", GAME_LANGS, dir);
    }

    private void cycleFps(int dir) {
        SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
        int[] values = {30, 40, 45, 60, 90, 120};   // pace-v2
        int cur = p.getInt(PREF_FPS, defaultFps());
        int i = -1;
        for (int k = 0; k < values.length; k++) if (values[k] == cur) i = k;
        p.edit().putInt(PREF_FPS, values[i < 0 ? 0 : Math.floorMod(i + dir, values.length)]).apply();
        updateSettingButtons();
    }

    private static final int[] GYRO_SENS = {20, 50, 75, 100, 125, 150, 200, 250, 300};
    private void cycleGyroSens(int dir) {
        SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
        int cur = p.getInt(PadView.PREF_GYRO_SENS, 100), idx = 3;
        for (int i = 0; i < GYRO_SENS.length; i++) if (GYRO_SENS[i] == cur) idx = i;
        idx = (idx + (dir < 0 ? -1 : 1) + GYRO_SENS.length) % GYRO_SENS.length;
        p.edit().putInt(PadView.PREF_GYRO_SENS, GYRO_SENS[idx]).apply();
        updateSettingButtons();
    }

    private void togglePref(String key, boolean def) {
        SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
        p.edit().putBoolean(key, !p.getBoolean(key, def)).apply();
        updateSettingButtons();
    }

    private void cycleDriver(int dir) {
        SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
        List<String> modes = new ArrayList<>();
        modes.add("auto");
        modes.add("turnip");
        modes.add("system");
        for (VulkanDriverManager.CustomDriver d : VulkanDriverManager.list(this)) {
            modes.add("custom:" + d.id);
        }
        int idx = modes.indexOf(p.getString(VulkanDriverManager.PREF_DRIVER_MODE, "auto"));
        String next = modes.get(idx < 0 ? 0 : Math.floorMod(idx + dir, modes.size()));
        p.edit().putString(VulkanDriverManager.PREF_DRIVER_MODE, next).apply();
        updateSettingButtons();
    }

    private void updateJitCacheButton() {
        if (clearJitBtn == null) return;
        File u = userDir(this);
        long bytes = dirSize(aotCacheDir(this))
                + dirSize(jitCacheDir(this))
                + dirSize(new File(u, "dxvk_cache"))
                + dirSize(new File(u, "mesa_cache"))
                + dirSize(new File(getCacheDir(), "mesa_cache"))
                + dirSize(new File(u, "app_process64.dxvk-cache"))
                + dirSize(new File(u, "vk_pipeline.cache"));
        String sz = bytes <= 0L
                ? getString(R.string.status_jit_cache_empty)
                : String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0));
        clearJitBtn.setText(getString(R.string.btn_clear_jit_cache, sz));
        clearJitBtn.valueText = sz;
        clearJitBtn.invalidate();
        clearJitBtn.setEnabled(bytes > 0L);
        ensureValidFocus();
    }

    private String readSmallFile(File f) {
        if (!f.isFile()) return "";
        try (FileInputStream fis = new FileInputStream(f)) {
            byte[] b = new byte[(int) Math.min(f.length(), 4096)];
            int n = fis.read(b);
            return n > 0 ? new String(b, 0, n, StandardCharsets.UTF_8).trim() : "";
        } catch (Exception e) {
            return "";
        }
    }

    private void appendDiagnosticHeader(StringBuilder sb) {
        SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
        sb.append("=== Rise of the Tomb Raider Android Diagnostic Header ===\n");
        boolean hasAot = RottrActivity.hasBundledAot(this);
        sb.append("App: v").append(BuildConfig.VERSION_NAME)
          .append(" (code ").append(BuildConfig.VERSION_CODE)
          .append(hasAot ? ", ARM64 AOT-only rottrjit-v6" : ", AOT-only rottrjit-v6").append(")\n");
        sb.append("Device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
          .append(" (Android ").append(Build.VERSION.RELEASE).append(" / API ").append(Build.VERSION.SDK_INT);
        if (Build.VERSION.SDK_INT >= 31 && Build.SOC_MODEL != null && !Build.SOC_MODEL.isEmpty()) {
            sb.append(" / SoC ").append(Build.SOC_MODEL);
        }
        sb.append(")\n");
        int[] diagPanel = panelSize(this);
        String diagRes = currentResMode(p);
        int[] diagRs = RenderRes.renderSize(diagRes, diagPanel[0], diagPanel[1]);
        sb.append("Launcher Settings: res=").append(diagRes)
          .append(" render=").append(diagRs[0]).append('x').append(diagRs[1])
          .append(" panel=").append(diagPanel[0]).append('x').append(diagPanel[1])
          .append(" gfx-clarity-v1 aa=").append(aaMode(p))
          .append(" motionblur=").append(p.getBoolean(PREF_MOTION_BLUR, false) ? 1 : 0)
          .append(" dof=").append(p.getBoolean(PREF_DOF, false) ? 1 : 0)
          .append(" preset=").append(p.getString(PREF_PRESET, defaultPreset()))
          .append(" fps=").append(p.getInt(PREF_FPS, defaultFps()))
          .append(" winfg-v1=").append(p.getBoolean(PREF_WINFG, false) ? "x2" : "off")
          .append(" upscale-v1=").append(upscaleMode(p))
          .append(" sharpen=").append(sharpenMode(p))
          .append(" re2-wiring-v1 lang=").append(gameLang(p))
          .append(" driver=").append(p.getString(VulkanDriverManager.PREF_DRIVER_MODE, "auto"))
          .append(" touch=always-on")
          .append(" pad_popup=").append(p.getBoolean(PREF_PAD_POPUP, true))
          .append(" core=core-only-v1 load=load-v1 hang=hang-v2\n");
        VulkanDriverManager.CustomDriver cd = VulkanDriverManager.findSelected(this, p);
        if (cd != null) {
            sb.append("Custom Vulkan Driver: ").append(cd.name).append(" (").append(cd.dirPath).append('/').append(cd.libName).append(")\n");
        }
        String lastDiag = readSmallFile(new File(userDir(this), "last_diag.txt"));
        if (!lastDiag.isEmpty()) {
            sb.append(lastDiag).append('\n');
        } else {
            String gpuModel = readSmallFile(new File("/sys/class/kgsl/kgsl-3d0/gpu_model"));
            if (!gpuModel.isEmpty()) sb.append("GPU: ").append(gpuModel).append('\n');
        }
        sb.append("Menu: ice-launcher-v2 pad-nav=1 aot-cache-clear=1 launcher-font=teko-600 loaded=")
          .append(fontLauncher != null ? "1" : "0-fallback-sprites").append('\n');
        sb.append("Touch: native-touch-v2 always-on=1 ice-hud=1 ice-popup=1 ice-tap=1 states=nav,game,weapon,aim prompt-badges=1 touch-gamepad-hide-v1 external-pad-hides-touch=1 uinput-xiaomi-kept=1 skip-v2 movie-only=1 corner-hold-back=1 stretch=off-deliberate\n");
        sb.append("TouchEditor: ").append(PadView.touchEditorDiagnostic(p)).append('\n');
        sb.append("GameDir: ").append(gameDir(this).getAbsolutePath()).append('\n');
        sb.append("Saves: saves=private-v1 ").append(saveDir(this).getAbsolutePath()).append('\n');
        String mig = readSmallFile(new File(getFilesDir(), ".saves_private_v1_report"));
        sb.append("SaveMigration: ").append(mig.isEmpty() ? "(not run yet)" : mig).append('\n');
        sb.append("=================================================\n");
    }

    private void appendTailFiltered(StringBuilder sb, File f, long maxBytes, String tag) {
        if (!f.isFile()) { sb.append("(not present)\n"); return; }
        long len = f.length();
        if (len <= 0L) { sb.append("(empty)\n"); return; }
        try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(f, "r")) {
            int cap = (int) Math.min(len, maxBytes);
            if (len > cap) {
                raf.seek(len - cap);
                sb.append("[").append(tag).append("] truncated first ").append((len - cap) / 1024L).append(" KB of ").append(f.getName()).append('\n');
            }
            byte[] buf = new byte[cap];
            raf.readFully(buf);
            String text = new String(buf, StandardCharsets.UTF_8);
            String[] lines = text.split("\n");
            int start = len > cap && lines.length > 1 ? 1 : 0;
            int suppressed = 0;
            for (int i = start; i < lines.length; i++) {
                String line = lines[i];
                /* Collapse repetitive teardown/DXGI query spam so real errors stay visible */
                if (line.contains("Unknown interface query") || line.contains("DeleteCriticalSection")
                        || line.contains("VirtualFree") || line.startsWith("warn:  hp: fence sync")) {
                    suppressed++;
                    continue;
                }
                sb.append(line).append('\n');
            }
            if (suppressed > 0) sb.append("[").append(tag).append("] filtered ").append(suppressed).append(" noisy lines\n");
        } catch (Exception e) {
            sb.append("[").append(tag).append("] read error (").append(f.getName()).append("): ").append(e.getMessage()).append('\n');
        }
    }

    private void copyRuntimeLog() {
        StringBuilder sb = new StringBuilder();
        appendDiagnosticHeader(sb);
        File logFile = new File(userDir(this), "runtime.log");
        boolean hasLog = logFile.isFile() && logFile.length() > 0L;
        if (hasLog) {
            appendTailFiltered(sb, logFile, 256L * 1024L, "copy-log");
        }
        File errFile = new File(userDir(this), "stderr.log");
        if (errFile.isFile() && errFile.length() > 0L) {
            // Tail, not the first 4 KB: the failure is at the end.
            sb.append("\n--- stderr (tail) ---\n");
            appendTailFiltered(sb, errFile, 64L * 1024L, "copy-log");
        }
        String out = sb.toString();
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("rottr-runtime.log", out));
            if (hasLog) showStatus(getString(R.string.status_log_copied, Math.max(1, out.length() / 1024)));
            else showStatus(R.string.status_log_empty);
        }
    }

    private String buildExportLog() {
        StringBuilder sb = new StringBuilder(65536);
        appendDiagnosticHeader(sb);
        File u = userDir(this);
        sb.append("\n=== runtime.log ===\n");
        appendTailFiltered(sb, new File(u, "runtime.log"), 2L * 1024L * 1024L, "export-log");

        File errFile = new File(u, "stderr.log");
        if (errFile.isFile() && errFile.length() > 0L) {
            sb.append("\n=== stderr.log ===\n");
            appendTailFiltered(sb, errFile, 512L * 1024L, "export-log");
        }

        File[] extras = u.listFiles((dir, name) -> {
            String lo = name.toLowerCase(Locale.US);
            return lo.startsWith("crash") || lo.startsWith("stopdump") || lo.startsWith("port-last-trap")
                    || lo.endsWith("_d3d11.log") || lo.endsWith(".dmp.txt");
        });
        if (extras != null && extras.length > 0) {
            java.util.Arrays.sort(extras, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
            int count = Math.min(extras.length, 4);
            for (int i = 0; i < count; i++) {
                if (!extras[i].isFile() || extras[i].length() <= 0L) continue;
                sb.append("\n=== ").append(extras[i].getName()).append(" ===\n");
                appendTailFiltered(sb, extras[i], 256L * 1024L, "export-log");
            }
        }

        sb.append("\n=== logcat (recent process lines) ===\n");
        try {
            Process proc = new ProcessBuilder("logcat", "-d", "-t", "200", "--pid=" + android.os.Process.myPid())
                    .redirectErrorStream(true).start();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                int totalChars = 0;
                while ((line = br.readLine()) != null && totalChars < 65536) {
                    sb.append(line).append('\n');
                    totalChars += line.length() + 1;
                }
            }
            proc.destroy();
        } catch (Exception e) {
            sb.append("(logcat unavailable: ").append(e.getMessage()).append(")\n");
        }
        return sb.toString();
    }

    /** Export straight to Download via MediaStore (no permission, and the
     *  one folder the user can always reach); if that insert/write fails
     *  for any reason, fall back to the system file picker. */
    private void exportRuntimeLog() {
        String ts = new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new java.util.Date());
        String name = "rottr-log-" + ts + ".txt";
        new Thread(() -> {
            byte[] payload = buildExportLog().getBytes(StandardCharsets.UTF_8);
            Uri uri = null;
            try {
                android.content.ContentValues values = new android.content.ContentValues();
                values.put(android.provider.MediaStore.Downloads.DISPLAY_NAME, name);
                values.put(android.provider.MediaStore.Downloads.MIME_TYPE, "text/plain");
                values.put(android.provider.MediaStore.Downloads.RELATIVE_PATH,
                        Environment.DIRECTORY_DOWNLOADS);
                values.put(android.provider.MediaStore.Downloads.IS_PENDING, 1);
                uri = getContentResolver().insert(
                        android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                if (uri == null) throw new java.io.IOException("MediaStore insert returned null");
                try (java.io.OutputStream os = getContentResolver().openOutputStream(uri, "wt")) {
                    if (os == null) throw new java.io.IOException("openOutputStream returned null");
                    os.write(payload);
                    os.flush();
                }
                android.content.ContentValues done = new android.content.ContentValues();
                done.put(android.provider.MediaStore.Downloads.IS_PENDING, 0);
                getContentResolver().update(uri, done, null, null);
                int kb = Math.max(1, (payload.length + 1023) / 1024);
                ui.post(() -> showStatus(getString(R.string.status_log_downloaded, name, kb)));
            } catch (Exception e) {
                if (uri != null) {
                    try { getContentResolver().delete(uri, null, null); } catch (Exception ignored) { }
                }
                ui.post(() -> exportRuntimeLogViaPicker(name));
            }
        }, "log-export").start();
    }

    private void exportRuntimeLogViaPicker(String name) {
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_TITLE, name);
        try {
            startActivityForResult(i, EXPORT_LOG);
        } catch (Exception e) {
            showStatus(getString(R.string.status_log_export_failed, String.valueOf(e.getMessage())));
        }
    }

    // ---- ice-launcher-v2: the approved concepts themselves ----
    // v1 redrew the concepts with flat Canvas shapes and Rajdhani, and the
    // font visibly changed. v2 uses the concept images directly (see
    // tools/make_ice_launcher_assets.py): the real ice-glass panel and
    // frosted focus row, perspective-straightened and 9-sliced; the exact
    // label, header, icon, chevron, toggle and hint sprites keyed out of
    // the four approved concepts; matched lettering sprites only for
    // finite values the concepts never show (Low, 540p, 120 FPS, ...).
    // Only unknown dynamic text (gamepad name, custom driver, cache size,
    // paths, log status) is live text, in bundled Noto Sans -- the
    // humanist sans the concepts are actually lettered in, never the
    // Android default. No [ < value > ] brackets: values sit right with
    // the concept chevrons. Non-English locales draw the same rows with
    // translated live text instead of the English sprites.
    // Geometry is design px at the 2772x1280 phone (the concepts are
    // 1280 tall too), scaled by uiScale, so the mocks and the device use
    // one set of numbers. Every row is a real Button: nothing is baked.
    private static final int CYAN = Color.rgb(232, 52, 72); // RoTr.x crimson accent
    private static final int ICE = Color.rgb(238, 245, 250);
    private static final int ICE_DIM = Color.rgb(178, 194, 208);
    private static final int CREAM = ICE;
    private static final int CREAM_DIM = ICE_DIM;
    private static final int CAT_GRAPHICS = 0, CAT_CONTROLS = 1, CAT_OPTIONS = 2;
    private static final int NAV_NONE = 0, NAV_UP = 1, NAV_DOWN = 2, NAV_LEFT = 3, NAV_RIGHT = 4;
    private static final int MODE_NONE = 0, MODE_CHEV = 1, MODE_ARROW = 2, MODE_TOGGLE = 3, MODE_RIGHT = 4;

    private int px(float design) { return Math.round(design * uiScale); }

    private android.graphics.Bitmap ice(String name) {
        if (name == null) return null;
        android.graphics.Bitmap b = iceCache.get(name);
        if (b == null && !iceCache.containsKey(name)) {
            try (java.io.InputStream in = getAssets().open("ice/" + name + ".png")) {
                b = android.graphics.BitmapFactory.decodeStream(in);
            } catch (Exception e) {
                android.util.Log.w("ROTTR", "ice asset missing: " + name);
            }
            iceCache.put(name, b);
        }
        return b;
    }

    /** 9-slice a concept texture: cut corners and frosted edges keep their
     *  design size, only the glass between them stretches. */
    private void drawNine(Canvas cv, android.graphics.Bitmap b, int x, int y,
                          int w, int h, int insetX, int insetY, Paint p) {
        if (b == null || w <= 0 || h <= 0) return;
        int ix = Math.min(px(insetX), w / 2), iy = Math.min(px(insetY), h / 2);
        int sx = Math.min(insetX, b.getWidth() / 2), sy = Math.min(insetY, b.getHeight() / 2);
        int[] sxs = {0, sx, b.getWidth() - sx, b.getWidth()};
        int[] sys = {0, sy, b.getHeight() - sy, b.getHeight()};
        int[] dxs = {x, x + ix, x + w - ix, x + w};
        int[] dys = {y, y + iy, y + h - iy, y + h};
        for (int i = 0; i < 3; i++) for (int j = 0; j < 3; j++) {
            if (dxs[i + 1] <= dxs[i] || dys[j + 1] <= dys[j]) continue;
            cv.drawBitmap(b, new Rect(sxs[i], sys[j], sxs[i + 1], sys[j + 1]),
                    new Rect(dxs[i], dys[j], dxs[i + 1], dys[j + 1]), p);
        }
    }

    private class IceDrawable extends android.graphics.drawable.Drawable {
        private final String name;
        private final int insetX, insetY;
        IceDrawable(String name, int insetX, int insetY) {
            this.name = name; this.insetX = insetX; this.insetY = insetY;
        }
        @Override public void draw(Canvas cv) {
            Rect b = getBounds();
            if ("panel".equals(name)) { drawGothicPanel(cv, b.left, b.top, b.width(), b.height()); return; }
            if (name.startsWith("row_")) {
                drawGothicRow(cv, b.left, b.top, b.width(), b.height(), "row_focused".equals(name), true);
                return;
            }
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            drawNine(cv, ice(name), b.left, b.top, b.width(), b.height(), insetX, insetY, p);
        }
        @Override public void setAlpha(int a) { }
        @Override public void setColorFilter(android.graphics.ColorFilter f) { }
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }

    private GradientDrawable rounded(int fill, int stroke, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(radiusDp));
        if (stroke != 0) d.setStroke(Math.max(1, dp(1)), stroke);
        return d;
    }

    private IceDrawable panelDrawable() { return new IceDrawable("panel", 56, 56); }

    // ---- RoTr.x gothic-ui-v1: dark glass + crimson neon, matched to the
    // owner's moonlit cathedral key art (no ice textures). ----
    private static final int GOTH_RED = Color.rgb(214, 38, 58);
    private static final int GOTH_RED_HOT = Color.rgb(255, 84, 104);
    private static final int GOTH_SILVER = Color.rgb(206, 196, 206);

    private void drawGothicPanel(Canvas cv, int x, int y, int w, int h) {
        if (w <= 0 || h <= 0) return;
        float r = px(26), in = px(3);
        android.graphics.RectF o = new android.graphics.RectF(x + in, y + in, x + w - in, y + h - in);
        Paint f = new Paint(Paint.ANTI_ALIAS_FLAG);
        f.setShader(new android.graphics.LinearGradient(0, y, 0, y + h,
                Color.argb(205, 16, 9, 16), Color.argb(225, 6, 4, 9), android.graphics.Shader.TileMode.CLAMP));
        cv.drawRoundRect(o, r, r, f);
        Paint s = new Paint(Paint.ANTI_ALIAS_FLAG);
        s.setStyle(Paint.Style.STROKE);
        s.setStrokeWidth(Math.max(2, px(3)));
        s.setColor(Color.argb(200, 190, 30, 50));
        s.setShadowLayer(px(14), 0, 0, Color.argb(150, 220, 25, 50));
        cv.drawRoundRect(o, r, r, s);
        s.clearShadowLayer();
        s.setStrokeWidth(Math.max(1, px(1.5f)));
        s.setColor(Color.argb(70, 230, 220, 230));
        float i2 = px(12);
        cv.drawRoundRect(new android.graphics.RectF(o.left + i2, o.top + i2, o.right - i2, o.bottom - i2),
                r * 0.6f, r * 0.6f, s);
        // gothic corner diamonds
        Paint d = new Paint(Paint.ANTI_ALIAS_FLAG);
        d.setColor(GOTH_RED_HOT);
        d.setShadowLayer(px(8), 0, 0, Color.argb(200, 255, 40, 70));
        float ds = px(9);
        for (float[] c : new float[][]{{o.left + px(30), o.top}, {o.right - px(30), o.top},
                {o.left + px(30), o.bottom}, {o.right - px(30), o.bottom}}) {
            android.graphics.Path pth = new android.graphics.Path();
            pth.moveTo(c[0], c[1] - ds); pth.lineTo(c[0] + ds, c[1]);
            pth.lineTo(c[0], c[1] + ds); pth.lineTo(c[0] - ds, c[1]); pth.close();
            cv.drawPath(pth, d);
        }
    }

    private void drawGothicRow(Canvas cv, int x, int y, int w, int h, boolean focused, boolean enabled) {
        if (w <= 0 || h <= 0) return;
        float in = px(5);
        float r = Math.min(px(16), h / 3f);
        android.graphics.RectF o = new android.graphics.RectF(x + in, y + in, x + w - in, y + h - in);
        Paint f = new Paint(Paint.ANTI_ALIAS_FLAG);
        if (focused) {
            f.setShader(new android.graphics.LinearGradient(o.left, 0, o.right, 0,
                    new int[]{Color.argb(235, 120, 14, 32), Color.argb(200, 58, 8, 20), Color.argb(150, 18, 6, 12)},
                    new float[]{0f, 0.55f, 1f}, android.graphics.Shader.TileMode.CLAMP));
        } else {
            f.setColor(Color.argb(enabled ? 150 : 90, 20, 12, 20));
        }
        cv.drawRoundRect(o, r, r, f);
        Paint s = new Paint(Paint.ANTI_ALIAS_FLAG);
        s.setStyle(Paint.Style.STROKE);
        s.setStrokeWidth(Math.max(2, px(focused ? 3.5f : 2f)));
        s.setColor(focused ? GOTH_RED_HOT : Color.argb(enabled ? 150 : 70, 170, 40, 58));
        if (focused) s.setShadowLayer(px(16), 0, 0, Color.argb(220, 255, 30, 60));
        cv.drawRoundRect(o, r, r, s);
        if (focused) {
            // left blade accent
            Paint a = new Paint(Paint.ANTI_ALIAS_FLAG);
            a.setColor(GOTH_RED_HOT);
            a.setShadowLayer(px(10), 0, 0, Color.argb(230, 255, 40, 70));
            float cy = (o.top + o.bottom) / 2f, bh = (o.bottom - o.top) * 0.30f;
            android.graphics.Path blade = new android.graphics.Path();
            blade.moveTo(o.left + px(10), cy - bh); blade.lineTo(o.left + px(20), cy);
            blade.lineTo(o.left + px(10), cy + bh); blade.lineTo(o.left + px(4), cy); blade.close();
            cv.drawPath(blade, a);
        }
    }

    private static android.graphics.ColorFilter tint(int c) {
        return new android.graphics.PorterDuffColorFilter(c, android.graphics.PorterDuff.Mode.SRC_IN);
    }


    /** Draw a design-px sprite left-aligned at x, centred on cy. Returns its width. */
    private int drawSprite(Canvas cv, android.graphics.Bitmap b, int x, float cy, Paint p) {
        if (b == null) return 0;
        int w = px(b.getWidth()), h = px(b.getHeight());
        cv.drawBitmap(b, null, new Rect(x, Math.round(cy - h / 2f), x + w, Math.round(cy + h / 2f)), p);
        return w;
    }

    private void drawCentredText(Canvas cv, String s, float x, float cy, Paint p) {
        Paint.FontMetrics fm = p.getFontMetrics();
        cv.drawText(s, x, cy - (fm.ascent + fm.descent) / 2f, p);
    }

    // Similar open launcher font (2026-12-14): Teko at wght 600, chosen by
    // matched-cap-height comparison for the condensed industrial look the
    // user asked for (GRAPHICS/CONTROLS widths nearest of the OFL
    // candidates; Saira/Barlow/Khand/Oswald narrower and rounder, Chakra
    // Petch/Michroma far wider). Official google/fonts Teko[wght] v2.000,
    // SIL OFL 1.1 (assets/fonts/Teko-OFL.txt). Live text only: the panel,
    // rows, icons, focus and every position stay the approved CI #28
    // design, and the concept label sprites remain solely as the loud
    // fallback if the font asset ever fails to load. Teko cap height is
    // 0.622 em, so a fixed baseline keeps every row on one optical centre
    // (its large ascent/descent would drift with FontMetrics centring).
    private Paint launcherPaint(float designPx, int color) {
        Paint t = new Paint(Paint.ANTI_ALIAS_FLAG);
        t.setTypeface(fontLauncher);
        t.setTextSize(px(designPx));
        t.setLetterSpacing(0.015f);
        t.setColor(color);
        return t;
    }

    private void drawLauncherText(Canvas cv, String s, float x, float cy, Paint p) {
        cv.drawText(s, x, cy + p.getTextSize() * 0.31f, p);
    }

    /** Row label as printed; the driver row keeps its short concept label
     *  (the full "(.zip / .so)" text stays the accessibility text). */
    private String displayLabel(IceRow r) {
        return "lbl_importdrv".equals(r.labelSprite) && enSprites
                ? "Import Vulkan Driver" : r.labelText;
    }

    /** One real menu/setting row, painted from the concept assets. The
     *  Button text is kept for accessibility but never drawn flat. */
    private class IceRow extends Button {
        String icon, labelSprite, labelText = "", valueSprite, valueText = "";
        int mode = MODE_NONE;
        boolean menuRow;
        // gfx-clarity-v1: a value with no sprite (actual pixels, AA)
        // still draws in the launcher font instead of falling back to
        // Noto or reusing a wrong concept sprite.
        boolean liveValue;
        IceRow() { super(Launcher.this); }

        @Override public boolean performClick() {
            if (!isEnabled()) return false;
            playIceTap(); // real row tap and gamepad confirm; scroll drags never click
            return super.performClick();
        }

        @Override protected void onDraw(Canvas cv) {
            boolean focused = this == focusedButton;
            int w = getWidth(), h = getHeight();
            float cy = h / 2f;
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            if (!isEnabled()) p.setAlpha(140);
            drawGothicRow(cv, 0, 0, w, h, focused, isEnabled());
            Paint ip = new Paint(p);
            ip.setColorFilter(tint(focused ? Color.WHITE : GOTH_SILVER));
            // Icon fitted into the concept's icon column, never touching the label.
            android.graphics.Bitmap ic = ice(icon);
            if (ic != null) {
                float boxW = px(92), boxH = px(menuRow ? 76 : 66);
                float s = Math.min(boxW / ic.getWidth(), boxH / ic.getHeight());
                int iw = Math.round(ic.getWidth() * s), ih = Math.round(ic.getHeight() * s);
                int x = px(38) + Math.round((boxW - iw) / 2f);
                cv.drawBitmap(ic, null, new Rect(x, Math.round(cy - ih / 2f), x + iw, Math.round(cy + ih / 2f)), ip);
            }
            int labelX = px(142);
            int labelEnd = labelX;
            android.graphics.Bitmap lbl = fontLauncher == null && enSprites ? ice(labelSprite) : null;
            if (fontLauncher != null && !displayLabel(this).isEmpty()) {
                String label = displayLabel(this);
                Paint t = launcherPaint(menuRow ? 80 : 70, focused ? Color.WHITE : ICE);
                if (!isEnabled()) t.setAlpha(140);
                t.setShadowLayer(px(6), 0, 0, Color.argb(focused ? 210 : 90, 225, 40, 62));
                drawLauncherText(cv, label, labelX, cy, t);
                labelEnd += (int) t.measureText(label);
            } else if (lbl != null) {
                labelEnd += drawSprite(cv, lbl, labelX, cy, p);
            } else if (!labelText.isEmpty()) {
                Paint t = new Paint(Paint.ANTI_ALIAS_FLAG);
                t.setTypeface(font(true));
                t.setTextSize(px(menuRow ? 52 : 46));
                t.setColor(focused ? Color.WHITE : ICE);
                if (!isEnabled()) t.setAlpha(140);
                t.setShadowLayer(px(6), 0, 0, Color.argb(focused ? 210 : 90, 225, 40, 62));
                drawCentredText(cv, labelText, labelX, cy, t);
                labelEnd += (int) t.measureText(labelText);
            }
            if (mode == MODE_ARROW) {
                android.graphics.Bitmap a = ice("arrow_r");
                Paint ap = new Paint(p); ap.setColorFilter(tint(focused ? GOTH_RED_HOT : GOTH_RED));
                if (a != null) drawSprite(cv, a, w - px(70), cy, ap);
            } else if (mode == MODE_TOGGLE) {
                android.graphics.Bitmap t = ice(valueSprite);
                Paint tp = new Paint(p);
                tp.setColorFilter(tint("toggle_on".equals(valueSprite) ? GOTH_RED_HOT : Color.rgb(110, 100, 110)));
                if (t != null) drawSprite(cv, t, w - px(38) - px(t.getWidth()), cy, tp);
            } else if (mode == MODE_RIGHT && !valueText.isEmpty()) {
                // Unknown dynamic text (pad/driver name, cache size): bundled
                // Noto Medium in the concept's dim cyan, shrunk/ellipsised to
                // the space the label leaves.
                Paint t = new Paint(Paint.ANTI_ALIAS_FLAG);
                t.setTypeface(font(false));
                t.setTextSize(px(38));
                t.setColor(Color.rgb(222, 178, 188));
                if (!isEnabled()) t.setAlpha(140);
                float avail = w - px(42) - labelEnd - px(30);
                CharSequence s = android.text.TextUtils.ellipsize(valueText, new android.text.TextPaint(t),
                        Math.max(avail, px(60)), android.text.TextUtils.TruncateAt.END);
                drawCentredText(cv, s.toString(), w - px(42) - t.measureText(s.toString()), cy, t);
            } else if (mode == MODE_CHEV) {
                boolean tekoValue = fontLauncher != null && (valueSprite != null || liveValue) && !valueText.isEmpty();
                android.graphics.Bitmap v = !tekoValue && !liveValue && enSprites ? ice(valueSprite) : null;
                Paint t = tekoValue ? launcherPaint(62, Color.rgb(246, 214, 222))
                        : new Paint(Paint.ANTI_ALIAS_FLAG);
                if (!tekoValue) {
                    t.setTypeface(font(true));
                    t.setTextSize(px(41));
                    t.setColor(Color.rgb(246, 214, 222));
                }
                if (!isEnabled()) t.setAlpha(140);
                int valueW;
                if (v != null) {
                    valueW = px(v.getWidth());
                } else {
                    // Live value (custom driver, translated): shrink to fit.
                    float avail = w - labelEnd - px(190);
                    while (t.getTextSize() > px(24) && t.measureText(valueText) > avail) {
                        t.setTextSize(t.getTextSize() - px(2));
                    }
                    valueW = (int) t.measureText(valueText);
                }
                android.graphics.Bitmap cl = ice("chev_l"), cr = ice("chev_r");
                int chevW = px(30);
                int x = w - px(38) - (chevW + px(18) + valueW + px(18) + chevW);
                Paint cp = new Paint(p);
                cp.setColorFilter(tint(focused ? GOTH_RED_HOT : GOTH_RED));
                if (!focused && isEnabled()) cp.setAlpha(175);
                drawChevron(cv, cl, x, cy, cp);
                if (v != null) drawSprite(cv, v, x + chevW + px(18), cy, p);
                else if (tekoValue) drawLauncherText(cv, valueText, x + chevW + px(18), cy, t);
                else drawCentredText(cv, valueText, x + chevW + px(18), cy, t);
                drawChevron(cv, cr, x + chevW + px(18) + valueW + px(18), cy, cp);
            }
        }

        private void drawChevron(Canvas cv, android.graphics.Bitmap b, int x, float cy, Paint p) {
            if (b == null) return;
            int h = px(42), w = Math.round(b.getWidth() * (float) h / b.getHeight());
            cv.drawBitmap(b, null, new Rect(x, Math.round(cy - h / 2f), x + w, Math.round(cy + h / 2f)), p);
        }
    }

    private void styleRow(Button b) { if (b != null) b.invalidate(); }

    /** Footer hints exactly as the concepts print them (A/B/LB/RB sprites on
     *  a thin glass strip); translated text in other locales. */
    private class IceHints extends View {
        private final boolean inPanel;
        IceHints(boolean inPanel) { super(Launcher.this); this.inPanel = inPanel; }
        @Override protected void onDraw(Canvas cv) {
            int w = getWidth(), h = getHeight();
            float cy = h / 2f;
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            drawGothicRow(cv, 0, 0, w, h, false, true);
            if (!enSprites) {
                Paint t = new Paint(Paint.ANTI_ALIAS_FLAG);
                t.setTypeface(font(false));
                t.setTextSize(px(30));
                t.setColor(ICE_DIM);
                String s = "A  " + getString(inPanel ? R.string.hint_select : R.string.hint_confirm)
                        + (inPanel ? "      LB / RB  " + getString(R.string.hint_section) : "")
                        + "      B  " + getString(R.string.hint_back);
                drawCentredText(cv, s, (w - t.measureText(s)) / 2f, cy, t);
                return;
            }
            drawSprite(cv, ice(inPanel ? "hint_select" : "hint_confirm"), px(30), cy, p);
            if (inPanel) {
                android.graphics.Bitmap s = ice("hint_section");
                if (s != null) drawSprite(cv, s, (w - px(s.getWidth())) / 2, cy, p);
            }
            android.graphics.Bitmap b = ice(inPanel ? "hint_back" : "hint_back_home");
            if (b != null) drawSprite(cv, b, w - px(30) - px(b.getWidth()), cy, p);
        }
    }

    /** native-touch-v2 preview: move stick, weapon chip, camera stick
     *  and the curved action arc, as the real layout draws them. */
    private View touchPreview() {
        ImageView v = new ImageView(this);
        v.setImageBitmap(ice("touch_preview"));
        v.setScaleType(ImageView.ScaleType.FIT_XY);
        v.setContentDescription(getString(R.string.preview_caption));
        return v;
    }

    /** Bundled Noto Sans (OFL, assets/fonts) -- never the default font. */
    private Typeface font(boolean semi) {
        Typeface t = semi ? fontSemi : fontMedium;
        return t != null ? t : Typeface.SANS_SERIF;
    }

    /** One short original synthesized ice/glass tap (assets/audio/
     *  ice_tap.wav, made for this launcher; no game audio). SoundPool
     *  keeps it low-latency, device volume owns loudness, and every
     *  failure is silent so sound can never break the launcher. */
    private void initIceTap() {
        try {
            android.media.AudioAttributes attrs = new android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_GAME)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build();
            tapPool = new android.media.SoundPool.Builder()
                    .setMaxStreams(2).setAudioAttributes(attrs).build();
            tapPool.setOnLoadCompleteListener((pool, id, status) -> iceTapLoaded = status == 0 && id == iceTapId);
            try (android.content.res.AssetFileDescriptor fd = getAssets().openFd("audio/ice_tap.wav")) {
                iceTapId = tapPool.load(fd, 1);
            }
        } catch (Throwable t) {
            android.util.Log.w("ROTTR", "ice-tap unavailable: " + t);
            tapPool = null; iceTapLoaded = false;
        }
    }

    private void playIceTap() {
        long now = android.os.SystemClock.uptimeMillis();
        if (tapPool == null || !iceTapLoaded || now - lastIceTapMs < 60) return;
        lastIceTapMs = now;
        try { tapPool.play(iceTapId, 0.65f, 0.65f, 1, 0, 1f); } catch (Throwable ignored) { }
    }

    private IceRow featureButton(int textRes, View.OnClickListener l) {
        IceRow b = new IceRow();
        if (textRes != 0) { b.setText(textRes); b.labelText = getString(textRes); }
        b.setAllCaps(false);
        b.setFocusable(false); // custom focus below owns pad/keyboard nav
        b.setBackgroundColor(Color.TRANSPARENT);
        b.setStateListAnimator(null);
        b.setPadding(0, 0, 0, 0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        if (l != null) b.setOnClickListener(l);
        return b;
    }

    private void setupRow(IceRow b, String icon, String labelSprite, int labelRes, int mode) {
        b.icon = icon;
        b.labelSprite = labelSprite;
        if (labelRes != 0) b.labelText = getString(labelRes);
        b.mode = mode;
    }

    private LinearLayout categoryPage() {
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        return page;
    }

    private void addFeature(LinearLayout page, Button b, int rowDesignPx, int gapDesignPx) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, px(rowDesignPx));
        lp.bottomMargin = px(gapDesignPx);
        page.addView(b, lp);
    }

    // ---- Focus system (shared by touch, D-pad, stick and keyboard) ----

    private boolean usable(Button b) {
        return b != null && b.isEnabled() && b.getVisibility() == View.VISIBLE;
    }

    /** Rows the pad can land on right now. A visible import Cancel is
     *  prepended so Up from the first row reaches it during an import. */
    private List<Button> activeRows() {
        List<Button> out = new ArrayList<>();
        if (usable(cancelBtn)) out.add(cancelBtn);
        List<Button> base = focusInPanel && openCat >= 0 && openCat < pageButtons.size()
                ? pageButtons.get(openCat) : menuButtons;
        for (Button b : base) if (usable(b)) out.add(b);
        return out;
    }

    private void applyFocus() {
        for (Button b : menuButtons) styleRow(b);
        for (List<Button> page : pageButtons) for (Button b : page) styleRow(b);
        if (cancelBtn != null && cancelBtn != focusedButton) {
            cancelBtn.setBackground(rounded(Color.argb(200, 120, 32, 28), Color.argb(200, 220, 90, 80), 10));
            cancelBtn.setTextColor(Color.rgb(255, 210, 200));
        } else if (cancelBtn != null) {
            cancelBtn.setBackground(rounded(Color.argb(235, 150, 42, 36), CYAN, 10));
            cancelBtn.setTextColor(Color.WHITE);
        }
        final Button f = focusedButton;
        if (f != null && focusInPanel) {
            // Keep the pad cursor on screen in the scrolling settings panel.
            f.post(() -> f.requestRectangleOnScreen(
                    new android.graphics.Rect(0, 0, f.getWidth(), f.getHeight()), false));
        }
    }

    private void setFocused(Button b, boolean inPanel) {
        if (b == null) return;
        focusInPanel = inPanel;
        focusedButton = b;
        if (inPanel && openCat >= 0 && b != cancelBtn) rememberedPageFocus[openCat] = b;
        applyFocus();
    }

    /** After a row is hidden/disabled (driver removed, cache cleared,
     *  import started) move the cursor to the nearest usable row. */
    private void ensureValidFocus() {
        if (menuButtons.isEmpty()) return;
        if (focusedButton != null && activeRows().contains(focusedButton)) { applyFocus(); return; }
        if (usable(cancelBtn)) { focusedButton = cancelBtn; applyFocus(); return; }
        List<Button> base = focusInPanel && openCat >= 0 && openCat < pageButtons.size()
                ? pageButtons.get(openCat) : menuButtons;
        int at = Math.max(0, base.indexOf(focusedButton));
        Button target = null;
        for (int i = at; i < base.size() && target == null; i++) if (usable(base.get(i))) target = base.get(i);
        for (int i = Math.min(at, base.size() - 1); i >= 0 && target == null; i--) if (usable(base.get(i))) target = base.get(i);
        if (target == null) { focusInPanel = false; target = play; }
        focusedButton = target;
        applyFocus();
    }

    private Button menuButtonForCat(int cat) {
        return cat == CAT_GRAPHICS ? graphicsBtn : cat == CAT_CONTROLS ? controlsBtn : optionsBtn;
    }

    private void openCategory(int idx) {
        openCat = idx;
        if (contentPanel != null) contentPanel.setVisibility(View.VISIBLE);
        if (menuPanel != null) menuPanel.setVisibility(View.GONE);
        if (catPages != null) {
            for (int i = 0; i < catPages.length; i++) {
                if (catPages[i] != null) catPages[i].setVisibility(i == idx ? View.VISIBLE : View.GONE);
            }
        }
        if (headerHost != null) {
            // Exact concept headers; Options is centred over its real
            // LB/RB section strip, so its header is taller.
            boolean opt = idx == CAT_OPTIONS;
            headerHost.getLayoutParams().height = px(opt && enSprites ? 176 : 118);
            headerHost.requestLayout();
            // Teko heading in the concept header's exact slot (same icon
            // column, Options still centred over its LB/RB strip); the
            // concept header sprite is only the font-failure fallback.
            android.graphics.Bitmap hdr = fontLauncher == null && enSprites ? ice(idx == CAT_GRAPHICS ? "hdr_graphics"
                    : idx == CAT_CONTROLS ? "hdr_controls" : "hdr_options") : null;
            android.graphics.Bitmap hdrIcon = fontLauncher != null && !opt
                    ? ice(idx == CAT_GRAPHICS ? "ic_gear" : "ic_pad") : null;
            headerImg.setImageBitmap(hdr != null ? hdr : hdrIcon);
            headerImg.setVisibility(hdr != null || hdrIcon != null ? View.VISIBLE : View.GONE);
            if (hdr != null) {
                FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(px(hdr.getWidth()), px(hdr.getHeight()));
                lp.topMargin = px(26);
                if (opt) lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
                else lp.leftMargin = px(8);
                headerImg.setLayoutParams(lp);
            } else if (hdrIcon != null) {
                FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(px(68), px(68));
                lp.topMargin = px(28);
                lp.leftMargin = px(8);
                headerImg.setLayoutParams(lp);
            }
            headerStrip.setVisibility(opt && enSprites ? View.VISIBLE : View.GONE);
            panelTitle.setText(idx == CAT_GRAPHICS ? R.string.menu_graphics
                    : idx == CAT_CONTROLS ? R.string.menu_controls : R.string.menu_options);
            if (fontLauncher != null) {
                FrameLayout.LayoutParams tp = new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, px(96));
                tp.topMargin = px(opt ? 8 : 14);
                if (opt) tp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
                else tp.leftMargin = px(94);
                panelTitle.setLayoutParams(tp);
            }
            panelTitle.setVisibility(hdr == null ? View.VISIBLE : View.GONE);
        }
        focusInPanel = true;
        Button target = usable(rememberedPageFocus[idx]) ? rememberedPageFocus[idx] : null;
        if (target == null) {
            for (Button b : pageButtons.get(idx)) if (usable(b)) { target = b; break; }
        }
        if (target != null) setFocused(target, true); else ensureValidFocus();
    }

    private void closeCategory() {
        int was = openCat;
        openCat = -1;
        if (contentPanel != null) contentPanel.setVisibility(View.GONE);
        if (menuPanel != null) menuPanel.setVisibility(View.VISIBLE);
        Button back = was >= 0 ? menuButtonForCat(was) : play;
        setFocused(usable(back) ? back : play, false);
    }

    /** Menu tap / A: open the section, or close it if it is already open. */
    private void selectCategory(int idx) {
        if (openCat == idx && contentPanel != null
                && contentPanel.getVisibility() == View.VISIBLE && !focusInPanel) {
            closeCategory();
        } else {
            openCategory(idx);
        }
    }

    private void switchSection(int dir) {
        int next = openCat < 0 ? (dir > 0 ? CAT_GRAPHICS : CAT_OPTIONS)
                : (openCat + dir + 3) % 3;
        openCategory(next);
    }

    private void moveFocus(int delta) {
        List<Button> rows = activeRows();
        if (rows.isEmpty()) return;
        int i = rows.indexOf(focusedButton);
        if (i < 0) { setFocused(rows.get(0), focusInPanel); return; }
        int next = Math.max(0, Math.min(rows.size() - 1, i + delta)); // clamp, no wrap
        setFocused(rows.get(next), focusInPanel);
    }

    private void navigate(int dir) {
        if (dir == NAV_NONE || padEditorRoot != null) return;
        long now = android.os.SystemClock.uptimeMillis();
        // One step per press even on pads that report the D-pad as both
        // key events and a hat axis, and a sane floor under key repeats.
        if (dir == lastNavDir && now - lastNavTime < 110) return;
        lastNavDir = dir;
        lastNavTime = now;
        ensureValidFocus();
        if (dir == NAV_UP) { moveFocus(-1); return; }
        if (dir == NAV_DOWN) { moveFocus(1); return; }
        if (focusInPanel) {
            java.util.function.IntConsumer cycler = cyclers.get(focusedButton);
            if (cycler != null) {
                cycler.accept(dir == NAV_RIGHT ? 1 : -1);
                playIceTap();
                applyFocus();
            } else if (dir == NAV_LEFT && focusedButton != cancelBtn) {
                // Left on an action row goes back: the settings panel
                // replaced the menu in its slot, so this is B.
                closeCategory();
            }
        } else if (dir == NAV_RIGHT) {
            if (focusedButton == graphicsBtn) openCategory(CAT_GRAPHICS);
            else if (focusedButton == controlsBtn) openCategory(CAT_CONTROLS);
            else if (focusedButton == optionsBtn) openCategory(CAT_OPTIONS);
            else if (openCat >= 0) openCategory(openCat);
        }
    }

    private void confirmFocused() {
        ensureValidFocus();
        if (usable(focusedButton)) focusedButton.performClick();
    }

    /** B: panel -> menu. At the root menu B does nothing (Exit is explicit);
     *  the system Back button still leaves the app. */
    private void backFromPad() {
        if (openCat >= 0) closeCategory();
    }

    private void closePadEditor() {
        if (padEditorRoot == null) return;
        ViewGroup content = findViewById(android.R.id.content);
        if (content != null) content.removeView(padEditorRoot);
        padEditorRoot = null;
        ensureValidFocus();
    }

    private static boolean isPadKey(int code) {
        return code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN
                || code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT
                || code == KeyEvent.KEYCODE_DPAD_CENTER
                || (code >= KeyEvent.KEYCODE_BUTTON_A && code <= KeyEvent.KEYCODE_BUTTON_MODE)
                || code == KeyEvent.KEYCODE_BUTTON_THUMBL || code == KeyEvent.KEYCODE_BUTTON_THUMBR;
    }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        int code = e.getKeyCode();
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        boolean up = e.getAction() == KeyEvent.ACTION_UP;
        if (padEditorRoot != null) {
            // Touch editor: B / Back closes without saving, every other pad
            // key is swallowed here so nothing reaches the menu underneath.
            if ((code == KeyEvent.KEYCODE_BUTTON_B || code == KeyEvent.KEYCODE_BACK
                    || code == KeyEvent.KEYCODE_ESCAPE) && down) closePadEditor();
            return isPadKey(code) || code == KeyEvent.KEYCODE_BACK
                    || code == KeyEvent.KEYCODE_ESCAPE || super.dispatchKeyEvent(e);
        }
        if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE) {
            // On down, not up: the up that follows closing the pad editor
            // must not land here and close the panel or the app too.
            if (down && e.getRepeatCount() == 0) { if (openCat >= 0) closeCategory(); else finish(); }
            return true;
        }
        if (!isPadKey(code) && code != KeyEvent.KEYCODE_ENTER
                && code != KeyEvent.KEYCODE_NUMPAD_ENTER && code != KeyEvent.KEYCODE_SPACE) {
            return super.dispatchKeyEvent(e);
        }
        // From here the launcher owns the pad: nothing is left unhandled
        // to beep, move Android focus, or leak into the game activity.
        if (down) {
            switch (code) {
                case KeyEvent.KEYCODE_DPAD_UP: navigate(NAV_UP); break;
                case KeyEvent.KEYCODE_DPAD_DOWN: navigate(NAV_DOWN); break;
                case KeyEvent.KEYCODE_DPAD_LEFT: navigate(NAV_LEFT); break;
                case KeyEvent.KEYCODE_DPAD_RIGHT: navigate(NAV_RIGHT); break;
                case KeyEvent.KEYCODE_BUTTON_B: if (e.getRepeatCount() == 0) backFromPad(); break;
                case KeyEvent.KEYCODE_BUTTON_L1: if (e.getRepeatCount() == 0) switchSection(-1); break;
                case KeyEvent.KEYCODE_BUTTON_R1: if (e.getRepeatCount() == 0) switchSection(1); break;
                case KeyEvent.KEYCODE_BUTTON_A:
                case KeyEvent.KEYCODE_DPAD_CENTER:
                case KeyEvent.KEYCODE_ENTER:
                case KeyEvent.KEYCODE_NUMPAD_ENTER:
                case KeyEvent.KEYCODE_SPACE:
                    if (e.getRepeatCount() == 0) confirmKeyDown = code;
                    break;
                default: break; // X/Y/triggers/start/stick clicks: consumed, unused
            }
        } else if (up && code == confirmKeyDown) {
            // Confirm on release: a held A can never be the first input the
            // game (separate :game process) sees when Start launches it.
            confirmKeyDown = 0;
            confirmFocused();
        }
        return true;
    }

    private final Runnable stickRepeat = new Runnable() {
        @Override public void run() {
            if (stickDir == NAV_NONE) return;
            navigate(stickDir);
            ui.postDelayed(this, 165);
        }
    };

    private void stopStickRepeat() {
        stickDir = NAV_NONE;
        ui.removeCallbacks(stickRepeat);
    }

    @Override public boolean dispatchGenericMotionEvent(MotionEvent e) {
        int source = e.getSource();
        if ((source & InputDevice.SOURCE_JOYSTICK) != InputDevice.SOURCE_JOYSTICK
                && (source & InputDevice.SOURCE_GAMEPAD) != InputDevice.SOURCE_GAMEPAD) {
            return super.dispatchGenericMotionEvent(e);
        }
        if (e.getAction() != MotionEvent.ACTION_MOVE) return true;
        if (padEditorRoot != null) { stopStickRepeat(); return true; }
        float hatX = e.getAxisValue(MotionEvent.AXIS_HAT_X);
        float hatY = e.getAxisValue(MotionEvent.AXIS_HAT_Y);
        float x = Math.abs(hatX) > 0.5f ? hatX : e.getAxisValue(MotionEvent.AXIS_X);
        float y = Math.abs(hatY) > 0.5f ? hatY : e.getAxisValue(MotionEvent.AXIS_Y);
        // Engage past 0.55, release under 0.35 (hysteresis, so a resting
        // or drifting stick cannot walk the cursor). Dominant axis only.
        int dir = NAV_NONE;
        float mag = Math.max(Math.abs(x), Math.abs(y));
        if (mag > (stickDir == NAV_NONE ? 0.55f : 0.35f)) {
            dir = Math.abs(y) >= Math.abs(x) ? (y < 0 ? NAV_UP : NAV_DOWN)
                    : (x < 0 ? NAV_LEFT : NAV_RIGHT);
        }
        if (dir != stickDir) {
            ui.removeCallbacks(stickRepeat);
            stickDir = dir;
            if (dir != NAV_NONE) {
                navigate(dir);
                // Held stick: pause, then repeat. A handler, not motion
                // events, because a still stick may stop reporting.
                ui.postDelayed(stickRepeat, 420);
            }
        }
        return true; // launcher owns pad motion; right stick/triggers unused
    }

    /** One-time migration of existing saves into private storage.
     *  Kicked on a worker thread from refresh() so a slow FUSE listing
     *  cannot hang the launcher; startGame()/RottrActivity call the
     *  synchronized migration directly, which waits for that worker, so
     *  the game never starts before migration finished. Newest mtime
     *  wins, an empty file never replaces a real one, a newer private
     *  save is never overwritten by an older media copy, originals are
     *  left untouched, and the marker is only written when nothing
     *  failed (otherwise the next launch retries). */
    private static volatile boolean saveMigrationKicked;

    private void migrateLegacySaves() {
        if (saveMigrationKicked || new File(getFilesDir(), ".saves_private_v1").exists()) return;
        saveMigrationKicked = true;
        new Thread(() -> migrateSavesToPrivate(this), "save-migration").start();
    }

    static synchronized void migrateSavesToPrivate(Activity a) {
        File marker = new File(a.getFilesDir(), ".saves_private_v1");
        if (marker.exists()) return;
        long t0 = System.currentTimeMillis();
        int[] counts = new int[3]; // copied, kept-newer, failed
        File dst = saveDir(a);
        for (File src : legacySaveDirs(a)) {
            if (src.getAbsolutePath().equals(dst.getAbsolutePath())) continue;
            migrateTree(src, dst, 0, counts);
        }
        String report = "saves=private-v1 copied=" + counts[0] + " kept-newer=" + counts[1]
                + " failed=" + counts[2] + " took=" + (System.currentTimeMillis() - t0)
                + "ms dst=" + dst.getAbsolutePath() + " (originals untouched)";
        if (LOG) android.util.Log.i("ROTTRRecomp", "[saves] " + report);
        try {
            java.nio.file.Files.write(new File(a.getFilesDir(), ".saves_private_v1_report").toPath(),
                    report.getBytes(StandardCharsets.UTF_8));
            if (counts[2] == 0) {
                java.nio.file.Files.write(marker.toPath(), report.getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception e) {
            android.util.Log.w("ROTTRRecomp", "[saves] migration marker write failed: " + e);
        }
    }

    private static void migrateTree(File src, File dst, int depth, int[] counts) {
        if (src == null || depth > 4) return;
        File[] kids = src.listFiles();
        if (kids == null) return;
        for (File k : kids) {
            if (k.isDirectory()) { migrateTree(k, new File(dst, k.getName()), depth + 1, counts); continue; }
            if (!k.isFile() || k.length() <= 0 || ".nomedia".equals(k.getName())) continue;
            File d = new File(dst, k.getName());
            if (!d.exists()) { // FUSE is case-insensitive, private storage is not
                File[] have = dst.listFiles();
                if (have != null) for (File h : have)
                    if (h.getName().equalsIgnoreCase(k.getName())) { d = h; break; }
            }
            if (d.isFile() && d.length() > 0 && d.lastModified() >= k.lastModified()) {
                counts[1]++;
                continue;
            }
            try {
                dst.mkdirs();
                File tmp = new File(dst, k.getName() + ".migrating");
                java.nio.file.Files.copy(k.toPath(), tmp.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                if (tmp.length() != k.length()) { tmp.delete(); counts[2]++; continue; }
                tmp.setLastModified(k.lastModified());
                java.nio.file.Files.move(tmp.toPath(), d.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                d.setLastModified(k.lastModified());
                counts[0]++;
            } catch (Exception e) {
                counts[2]++;
                android.util.Log.w("ROTTRRecomp", "[saves] migrate failed " + k + " -> " + d + ": " + e);
            }
        }
    }

    private void applyImmersive() {
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS);
        View decor = getWindow().getDecorView();
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = decor.getWindowInsetsController();
            if (c != null) {
                c.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                c.setSystemBarsBehavior(
                        WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        }
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) applyImmersive();
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (!isTaskRoot() && Intent.ACTION_MAIN.equals(getIntent().getAction())
                && getIntent().hasCategory(Intent.CATEGORY_LAUNCHER)) {
            finish();
            return;
        }
        applyImmersive();
        try {
            // RoTr.x arabic-ui-v1: system sans (has Arabic glyphs) instead of the
            // Latin-only bundled Noto, which stays in the APK unused.
            fontMedium = Typeface.create("sans-serif-medium", Typeface.NORMAL);
            fontSemi = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD);
        } catch (Exception e) {
            android.util.Log.w("ROTTR", "ice-launcher-v2 bundled font failed: " + e);
        }
        try {
            fontLauncher = new Typeface.Builder(getAssets(), "fonts/Teko-wght.ttf")
                    .setFontVariationSettings("'wght' 600").build();
            if (fontLauncher == null) throw new IllegalStateException("Builder returned null");
            if (LOG) android.util.Log.i("ROTTR", "launcher-font=teko-600 loaded=1");
        } catch (Throwable t) {
            // Loud, safe fallback: concept label/header sprites, same layout.
            fontLauncher = null;
            android.util.Log.e("ROTTR", "launcher-font=teko-600 FAILED, concept sprites fallback: " + t);
        }
        // RoTr.x arabic-ui-v1: Teko and the English concept sprites have no
        // Arabic, so every label is live text in the system font.
        fontLauncher = null;
        enSprites = false;
        android.util.Log.i("ROTTR", "rotrx arabic-ui-v1 gothic-ui-v1");
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().remove(PREF_TOUCH).apply();
        initIceTap();
        inputManager = (InputManager) getSystemService(INPUT_SERVICE);
        if (inputManager != null) inputManager.registerInputDeviceListener(gamepadListener, ui);
        for (File d : allImportDirs(this)) d.mkdirs();
        userDir(this).mkdirs();

        // Design space is the 2772x1280 phone (concepts are 1280 tall).
        // Narrower screens scale the whole column down instead of
        // reflowing it into a different-looking menu.
        android.util.DisplayMetrics realDm = new android.util.DisplayMetrics();
        getWindowManager().getDefaultDisplay().getRealMetrics(realDm);
        int screenW = Math.max(realDm.widthPixels, realDm.heightPixels);
        int screenH = Math.min(realDm.widthPixels, realDm.heightPixels);
        uiScale = Math.min(screenH / 1280f, screenW / 2200f);

        // Root: full-bleed concept key art (Lara + ice, clean of baked UI).
        // No top bar, no cloud-save, battery or version chrome.
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.rgb(8, 6, 12));
        ImageView bg = new ImageView(this);
        bg.setImageResource(R.drawable.launcher_bg);
        bg.setScaleType(ImageView.ScaleType.CENTER_CROP);
        root.addView(bg, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        // RoTr.x ambient-v1: slow looping push-in on the key art + snow/embers/moon glow.
        bgZoom = android.animation.ObjectAnimator.ofPropertyValuesHolder(bg,
                android.animation.PropertyValuesHolder.ofFloat(View.SCALE_X, 1.0f, 1.08f),
                android.animation.PropertyValuesHolder.ofFloat(View.SCALE_Y, 1.0f, 1.08f),
                android.animation.PropertyValuesHolder.ofFloat(View.TRANSLATION_X, 0f, -dp(14)));
        bgZoom.setDuration(16000);
        bgZoom.setRepeatCount(android.animation.ValueAnimator.INFINITE);
        bgZoom.setRepeatMode(android.animation.ValueAnimator.REVERSE);
        bgZoom.setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator());
        ambient = new AmbientView(this);
        root.addView(ambient, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        android.util.Log.i("ROTTR", "rotrx ambient-v1 armed");

        // Exact metallic title sprite above one panel slot: the ice-glass
        // main menu, replaced in place by Graphics / Controls / Options
        // exactly as the approved inner concepts show.
        // RoTr.x: the owner's animated logo (GIF keyed to transparent,
        // shipped as animated WebP in assets/title) replaces the game title.
        ImageView title = new ImageView(this);
        title.setScaleType(ImageView.ScaleType.FIT_CENTER);
        title.setContentDescription(getString(R.string.title_tomb_raider));
        try {
            android.graphics.drawable.Drawable logo = android.graphics.ImageDecoder.decodeDrawable(
                    android.graphics.ImageDecoder.createSource(getAssets(), "title/rotrx_title.webp"));
            title.setImageDrawable(logo);
            if (logo instanceof android.graphics.drawable.AnimatedImageDrawable) {
                ((android.graphics.drawable.AnimatedImageDrawable) logo).setRepeatCount(
                        android.graphics.drawable.AnimatedImageDrawable.REPEAT_INFINITE);
                ((android.graphics.drawable.AnimatedImageDrawable) logo).start();
            }
            android.util.Log.i("ROTTR", "rotrx title-anim-v1 loaded");
        } catch (Throwable t) {
            android.util.Log.e("ROTTR", "rotrx title-anim-v1 failed: " + t);
        }
        FrameLayout.LayoutParams titleLp = new FrameLayout.LayoutParams(px(800), px(340));
        titleLp.leftMargin = px(201);
        titleLp.topMargin = px(-14);
        root.addView(title, titleLp);
        FrameLayout panelSlot = new FrameLayout(this);
        FrameLayout.LayoutParams slotLp = new FrameLayout.LayoutParams(px(1090), px(936));
        slotLp.leftMargin = px(56);
        slotLp.topMargin = px(316);
        root.addView(panelSlot, slotLp);
        // No-game-data note lives in the empty sky, not squeezed into the panel.
        menuHint = new TextView(this);
        menuHint.setText(R.string.not_ready);
        menuHint.setTextColor(Color.rgb(246, 214, 222));
        menuHint.setTypeface(font(false));
        menuHint.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(34));
        menuHint.setBackground(new IceDrawable("row_normal", 42, 26));
        menuHint.setPadding(px(36), px(22), px(36), px(22));
        menuHint.setVisibility(View.GONE);
        FrameLayout.LayoutParams hintLp = new FrameLayout.LayoutParams(px(760),
                ViewGroup.LayoutParams.WRAP_CONTENT);
        hintLp.leftMargin = px(1190);
        hintLp.topMargin = px(36);
        root.addView(menuHint, hintLp);

        LinearLayout menuPanelLayout = new LinearLayout(this);
        menuPanelLayout.setOrientation(LinearLayout.VERTICAL);
        menuPanelLayout.setBackground(panelDrawable());
        menuPanelLayout.setPadding(px(46), px(34), px(46), px(24));
        menuPanel = menuPanelLayout;
        panelSlot.addView(menuPanelLayout, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        java.util.function.Function<Integer, IceRow> menuButton = textRes -> {
            IceRow btn = featureButton(textRes, null);
            btn.menuRow = true;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, px(146));
            lp.bottomMargin = px(13);
            menuPanelLayout.addView(btn, lp);
            menuButtons.add(btn);
            return btn;
        };
        // One Start: a normal boot, always. The game has no proven direct
        // Continue/Load entry, so there are no dead rows pretending to be
        // one; with no game data Start opens Options at the import rows.
        // Order is the approved concept: Start Graphics Controls Options Exit.
        play = menuButton.apply(R.string.menu_start);
        setupRow(play, "ic_play", "lbl_start", 0, MODE_NONE);
        play.setOnClickListener(v -> {
            if (GameImporter.installed(gameDir(this))) startGame();
            else { openCategory(CAT_OPTIONS); setFocused(importBtn, true); showStatus(R.string.status_no_data); }
        });
        graphicsBtn = menuButton.apply(R.string.menu_graphics);
        setupRow(graphicsBtn, "ic_gear", "lbl_graphics", 0, MODE_NONE);
        graphicsBtn.setOnClickListener(v -> selectCategory(CAT_GRAPHICS));
        controlsBtn = menuButton.apply(R.string.menu_controls);
        setupRow(controlsBtn, "ic_pad", "lbl_controls", 0, MODE_NONE);
        controlsBtn.setOnClickListener(v -> selectCategory(CAT_CONTROLS));
        optionsBtn = menuButton.apply(R.string.menu_options);
        setupRow(optionsBtn, "ic_sliders", "lbl_options", 0, MODE_NONE);
        optionsBtn.setOnClickListener(v -> selectCategory(CAT_OPTIONS));
        exitBtn = menuButton.apply(R.string.menu_exit);
        setupRow(exitBtn, "ic_gear", "lbl_exit", 0, MODE_NONE);
        exitBtn.setOnClickListener(v -> finish());
        footerHints = new IceHints(false);
        menuPanelLayout.addView(footerHints, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, px(68)));

        // Setting/action rows (same prefs and actions as before).
        importBtn = featureButton(R.string.btn_import_folder, v -> pickFolder());
        packBtn = featureButton(R.string.btn_import_pack, v -> pickPack());
        presetBtn = featureButton(0, v -> cyclePreset(1));
        resBtn = featureButton(0, v -> cycleRes(1));
        aaBtn = featureButton(0, v -> cycleAa(1));
        motionBlurBtn = featureButton(0, v -> togglePref(PREF_MOTION_BLUR, false));
        dofBtn = featureButton(0, v -> togglePref(PREF_DOF, false));
        fpsBtn = featureButton(0, v -> cycleFps(1));
        winfgBtn = featureButton(0, v -> togglePref(PREF_WINFG, false));
        upscaleBtn = featureButton(0, v -> cycleUpscale(1));
        sharpenBtn = featureButton(0, v -> cycleSharpen(1));
        langBtn = featureButton(0, v -> cycleLang(1));
        hudBtn = featureButton(0, v -> togglePref(PREF_HUD, true));
        drvBtn = featureButton(0, v -> cycleDriver(1));
        importDrvBtn = featureButton(R.string.btn_import_driver, v -> pickDriver());
        removeDrvBtn = featureButton(R.string.btn_remove_driver, v -> {
            SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
            VulkanDriverManager.CustomDriver cd = VulkanDriverManager.findSelected(this, p);
            if (cd != null) {
                VulkanDriverManager.remove(this, cd.id);
                p.edit().putString(VulkanDriverManager.PREF_DRIVER_MODE, "auto").apply();
                updateSettingButtons();
                showStatus(R.string.drv_removed);
            }
        });
        touchBtn = featureButton(0, v -> showStatus(getString(R.string.setting_touch, getString(R.string.touch_on))));
        gyroBtn = featureButton(0, v -> togglePref(PadView.PREF_GYRO, false));
        gyroSensBtn = featureButton(0, v -> cycleGyroSens(1));
        gyroInvXBtn = featureButton(0, v -> togglePref(PadView.PREF_GYRO_INV_X, false));
        gyroInvYBtn = featureButton(0, v -> togglePref(PadView.PREF_GYRO_INV_Y, false));
        gamepadBtn = featureButton(0, v -> {
            updateGamepadButton();
            List<InputDevice> pads = PadView.realGamepads();
            if (pads.isEmpty()) {
                showStatus(R.string.gamepad_none_hint);
            } else {
                StringBuilder sb = new StringBuilder();
                for (InputDevice d : pads) {
                    if (sb.length() > 0) sb.append(", ");
                    String n = PadView.gamepadName(d);
                    sb.append(n != null ? n : getString(R.string.gamepad_generic));
                }
                showStatus(getString(R.string.gamepad_connected, sb.toString()));
            }
        });
        padCustomizeBtn = featureButton(R.string.btn_customize_pad, v -> openPadEditor());
        padPopupBtn = featureButton(0, v -> togglePref(PREF_PAD_POPUP, true));
        resetPadBtn = featureButton(R.string.btn_reset_pad, v -> {
            SharedPreferences.Editor e = getSharedPreferences(PREFS, MODE_PRIVATE).edit();
            PadView.clearSavedPositions(e); // touch-editor-v1 dragged positions too
            e.remove(PREF_TOUCH)
                    .remove(PadView.PREF_PAD_CUSTOM)
                    .remove(PadView.PREF_NATIVE_SCALE)
                    .remove(PadView.PREF_PAD_OPACITY)
                    .putBoolean(PREF_PAD_POPUP, true)
                    .apply();
            updateSettingButtons();
            showStatus(R.string.pad_reset_done);
        });
        // Always present: the AOT cache exists in every build flavour.
        clearJitBtn = featureButton(0, v -> {
            File u = userDir(this);
            deleteRecursive(aotCacheDir(this));
            deleteRecursive(jitCacheDir(this));
            deleteRecursive(new File(u, "dxvk_cache"));
            deleteRecursive(new File(u, "mesa_cache"));
            deleteRecursive(new File(getCacheDir(), "mesa_cache"));
            new File(u, "app_process64.dxvk-cache").delete();
            new File(u, "vk_pipeline.cache").delete();
            updateJitCacheButton();
            showStatus(R.string.status_jit_cache_cleared);
        });
        copyLogBtn = featureButton(R.string.btn_copy_log, v -> copyRuntimeLog());
        exportLogBtn = featureButton(R.string.btn_export_log, v -> exportRuntimeLog());

        setupRow(presetBtn, "ic_gear", "lbl_preset", R.string.label_preset, MODE_CHEV);
        setupRow(resBtn, "ic_monitor", "lbl_resolution", R.string.label_resolution, MODE_CHEV);
        // gfx-clarity-v1: no new sprites (CI pins 78); existing icons,
        // live launcher-font labels.
        setupRow(aaBtn, "ic_monitor", null, R.string.label_aa, MODE_CHEV);
        setupRow(motionBlurBtn, "ic_sliders", null, R.string.label_motion_blur, MODE_CHEV);
        setupRow(dofBtn, "ic_sliders", null, R.string.label_dof, MODE_CHEV);
        setupRow(fpsBtn, "ic_gauge", "lbl_framerate", R.string.label_framerate, MODE_CHEV);
        // winfg-v1: no new sprites (CI pins 78); gauge icon reused, label
        // is live launcher-font text, value reuses val_on/val_off.
        setupRow(winfgBtn, "ic_gauge", null, R.string.label_winfg, MODE_CHEV);
        // upscale-v1 / re2-wiring-v1: no new sprites (CI pins 78).
        setupRow(upscaleBtn, "ic_monitor", null, R.string.label_upscale, MODE_CHEV);
        setupRow(sharpenBtn, "ic_sliders", null, R.string.label_sharpen, MODE_CHEV);
        setupRow(langBtn, "ic_info", null, R.string.label_language, MODE_CHEV);
        setupRow(drvBtn, "ic_chip", "lbl_vulkan", R.string.label_vulkan, MODE_CHEV);
        setupRow(hudBtn, "ic_hud", "lbl_hud", R.string.label_hud, MODE_CHEV);
        setupRow(touchBtn, "ic_touch", "lbl_touch", R.string.label_touch, MODE_CHEV);
        setupRow(gyroBtn, "ic_gauge", null, R.string.label_gyro, MODE_TOGGLE);
        setupRow(gyroSensBtn, "ic_sliders", null, R.string.label_gyro_sens, MODE_CHEV);
        setupRow(gyroInvXBtn, "ic_sliders", null, R.string.label_gyro_inv_x, MODE_TOGGLE);
        setupRow(gyroInvYBtn, "ic_sliders", null, R.string.label_gyro_inv_y, MODE_TOGGLE);
        setupRow(gamepadBtn, "ic_pad2", "lbl_gamepad", R.string.label_gamepad, MODE_RIGHT);
        setupRow(padCustomizeBtn, "ic_wrench", "lbl_customize", 0, MODE_ARROW);
        setupRow(padPopupBtn, "ic_popup", "lbl_popup", R.string.label_popup, MODE_TOGGLE);
        setupRow(resetPadBtn, "ic_reset", "lbl_reset", 0, MODE_ARROW);
        setupRow(importBtn, "ic_folder", "lbl_folder", 0, MODE_NONE);
        setupRow(packBtn, "ic_archive", "lbl_pack", 0, MODE_NONE);
        setupRow(importDrvBtn, "ic_chip", "lbl_importdrv", 0, MODE_NONE);
        setupRow(removeDrvBtn, "ic_trash", "lbl_removedrv", 0, MODE_NONE);
        setupRow(clearJitBtn, "ic_trash", "lbl_clearcache", R.string.label_clear_cache, MODE_RIGHT);
        setupRow(copyLogBtn, "ic_archive", "lbl_copylog", 0, MODE_NONE);
        setupRow(exportLogBtn, "ic_download", "lbl_exportlog", 0, MODE_NONE);

        locationView = new TextView(this);
        locationView.setTextColor(CREAM);
        locationView.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(34));
        locationView.setTypeface(font(true));
        locationView.setPadding(px(8), px(14), px(8), px(8));

        helpView = new TextView(this);
        helpView.setTextColor(CREAM_DIM);
        helpView.setTypeface(font(false));
        helpView.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(32));
        helpView.setPadding(px(8), px(12), px(8), px(8));

        // Graphics, approved concept: preset / resolution / frame rate /
        // Vulkan driver / HUD, all Left-Right cyclers. Driver selection
        // and HUD moved here from Options (same prefs, reachable once);
        // importing or removing a custom driver stays in Options.
        LinearLayout pageGfx = categoryPage();
        // turbo-v2: ADPF CPU hints only. v1 also switched Win-FG x2 on at a 120
        // cap: with the GPU already at 100 % the generated frames took GPU time
        // from real ones and the owner saw FPS drop. Turning turbo on now also
        // turns Win-FG off and puts the cap back to 60.
        turboBtn = featureButton(R.string.label_turbo, v -> {
            SharedPreferences tp2 = getSharedPreferences(PREFS, MODE_PRIVATE);
            boolean on = !tp2.getBoolean(PREF_TURBO, true);
            SharedPreferences.Editor te = tp2.edit().putBoolean(PREF_TURBO, on);
            if (on) te.putBoolean(PREF_WINFG, false).putInt(PREF_FPS, 60);
            te.apply();
            turboBtn.valueSprite = on ? "toggle_on" : "toggle_off";
            turboBtn.invalidate();
            updateSettingButtons();
            showStatus(getString(on ? R.string.turbo_on : R.string.turbo_off));
            android.util.Log.i("ROTTR", "rotrx turbo-v1 pref=" + on);
        });
        setupRow(turboBtn, "ic_gauge", null, R.string.label_turbo, MODE_TOGGLE);
        {
            SharedPreferences tp3 = getSharedPreferences(PREFS, MODE_PRIVATE);
            turboBtn.valueSprite = tp3.getBoolean(PREF_TURBO, true) ? "toggle_on" : "toggle_off";
        }
        addFeature(pageGfx, turboBtn, 96, 10);
        autoTuneBtn = featureButton(R.string.label_autotune, v -> applyRecommendedGfx(true));
        setupRow(autoTuneBtn, "ic_gauge", null, R.string.label_autotune, MODE_ARROW);
        addFeature(pageGfx, autoTuneBtn, 96, 10);
        // gfx-clarity-v1 rows in the same scrolling panel (pad focus
        // scrolls the cursor on screen); 96 px rows like Controls.
        addFeature(pageGfx, presetBtn, 96, 10);
        addFeature(pageGfx, resBtn, 96, 10);
        addFeature(pageGfx, aaBtn, 96, 10);
        addFeature(pageGfx, motionBlurBtn, 96, 10);
        addFeature(pageGfx, dofBtn, 96, 10);
        addFeature(pageGfx, fpsBtn, 96, 10);
        addFeature(pageGfx, winfgBtn, 96, 10);
        addFeature(pageGfx, upscaleBtn, 96, 10);
        addFeature(pageGfx, sharpenBtn, 96, 10);
        addFeature(pageGfx, drvBtn, 96, 10);
        addFeature(pageGfx, hudBtn, 96, 10);

        // Controls: existing real gamepad/touch layout customization.
        LinearLayout pageControls = categoryPage();
        addFeature(pageControls, touchBtn, 96, 10);
        addFeature(pageControls, gyroBtn, 96, 10);
        addFeature(pageControls, gyroSensBtn, 96, 10);
        addFeature(pageControls, gyroInvXBtn, 96, 10);
        addFeature(pageControls, gyroInvYBtn, 96, 10);
        // Dynamic only: real connected pad name(s) or none, never a fake pad.
        addFeature(pageControls, gamepadBtn, 96, 10);
        addFeature(pageControls, padCustomizeBtn, 96, 10);
        addFeature(pageControls, padPopupBtn, 96, 10);
        addFeature(pageControls, resetPadBtn, 96, 10);
        LinearLayout.LayoutParams prevLp = new LinearLayout.LayoutParams(px(800), px(192));
        prevLp.gravity = Gravity.CENTER_HORIZONTAL;
        prevLp.topMargin = px(2);
        pageControls.addView(touchPreview(), prevLp);

        // Options, approved concept order first (scrollable): folder /
        // data pack / import driver / clear cache / logs, then the game
        // location, help and About text below the rows.
        LinearLayout pageOptions = categoryPage();
        addFeature(pageOptions, langBtn, 100, 10);
        addFeature(pageOptions, importBtn, 100, 10);
        addFeature(pageOptions, packBtn, 100, 10);
        addFeature(pageOptions, importDrvBtn, 100, 10);
        addFeature(pageOptions, removeDrvBtn, 100, 10);
        if (clearJitBtn != null) addFeature(pageOptions, clearJitBtn, 100, 10);
        // backup-v1 / update-v1
        backupBtn = featureButton(R.string.label_backup, v -> {
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("application/zip");
            i.putExtra(Intent.EXTRA_TITLE, "RoTrx_backup_" + new java.text.SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(new java.util.Date()) + ".zip");
            startActivityForResult(i, BACKUP_SAVE);
        });
        setupRow(backupBtn, "ic_download", null, R.string.label_backup, MODE_NONE);
        addFeature(pageOptions, backupBtn, 100, 10);
        restoreBtn = featureButton(R.string.label_restore, v -> {
            if (gameProcessRunning()) { showStatus(getString(R.string.backup_game_running)); return; }
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            startActivityForResult(i, RESTORE_SAVE);
        });
        setupRow(restoreBtn, "ic_folder", null, R.string.label_restore, MODE_NONE);
        addFeature(pageOptions, restoreBtn, 100, 10);
        updateGameBtn = featureButton(R.string.label_update_game, v -> {
            if (gameProcessRunning()) { showStatus(getString(R.string.backup_game_running)); return; }
            updateMode = true;
            showStatus(getString(R.string.update_game_pick));
            pickFolder();
        });
        setupRow(updateGameBtn, "ic_folder", null, R.string.label_update_game, MODE_NONE);
        addFeature(pageOptions, updateGameBtn, 100, 10);
        addFeature(pageOptions, exportLogBtn, 100, 10);
        addFeature(pageOptions, copyLogBtn, 100, 10);
        if (fontLauncher == null && enSprites && ice("lbl_about") != null) {
            ImageView aboutHdr = new ImageView(this);
            aboutHdr.setImageBitmap(ice("lbl_about"));
            aboutHdr.setScaleType(ImageView.ScaleType.FIT_XY);
            aboutHdr.setContentDescription(getString(R.string.sec_about));
            LinearLayout.LayoutParams ahLp = new LinearLayout.LayoutParams(
                    px(ice("lbl_about").getWidth()), px(ice("lbl_about").getHeight()));
            ahLp.topMargin = px(26); ahLp.leftMargin = px(8); ahLp.bottomMargin = px(6);
            pageOptions.addView(aboutHdr, ahLp);
        } else {
            TextView aboutHdr = new TextView(this);
            aboutHdr.setText(R.string.sec_about);
            aboutHdr.setTextColor(ICE);
            aboutHdr.setTypeface(fontLauncher != null ? fontLauncher : font(true));
            aboutHdr.setIncludeFontPadding(false);
            aboutHdr.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(fontLauncher != null ? 72 : 46));
            aboutHdr.setPadding(px(8), px(26), 0, px(6));
            pageOptions.addView(aboutHdr);
        }
        // RoTr.x about-v1: owner asked for only updates + developer here.
        // locationView/helpView still exist (refresh() fills them) but are not shown.
        TextView devView = new TextView(this);
        devView.setText("المطور: مهند سات لنك 🤔");
        devView.setTextColor(Color.rgb(246, 214, 222));
        devView.setTypeface(font(true));
        devView.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(40));
        devView.setShadowLayer(px(8), 0, 0, Color.argb(180, 225, 30, 55));
        devView.setPadding(px(8), px(10), px(8), px(12));
        pageOptions.addView(devView);
        repoBtn = featureButton(R.string.btn_repo, v -> Updater.check(this, true));
        setupRow(repoBtn, "ic_download", "lbl_repo", R.string.label_repo, MODE_RIGHT);
        repoBtn.valueText = "v" + BuildConfig.VERSION_NAME;
        addFeature(pageOptions, repoBtn, 100, 10);
        ctBtn = featureButton(R.string.label_ct_import, v -> {
            Intent ci = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            ci.addCategory(Intent.CATEGORY_OPENABLE);
            ci.setType("*/*");
            startActivityForResult(ci, PICK_CT);
        });
        setupRow(ctBtn, "ic_download", null, R.string.label_ct_import, MODE_RIGHT);
        ctBtn.valueText = ctFile(this).exists() ? "✓" : "";
        addFeature(pageOptions, ctBtn, 100, 10);
        discoverBtn = featureButton(R.string.label_discover, v -> {
            SharedPreferences dp = getSharedPreferences(PREFS, MODE_PRIVATE);
            boolean on = !dp.getBoolean(PREF_DISCOVER, false);
            dp.edit().putBoolean(PREF_DISCOVER, on).apply();
            discoverBtn.valueSprite = on ? "toggle_on" : "toggle_off";
            discoverBtn.invalidate();
            showStatus(getString(on ? R.string.discover_on : R.string.discover_off));
            android.util.Log.i("ROTTR", "rotrx discover-v1 pref=" + on);
        });
        setupRow(discoverBtn, "ic_gauge", null, R.string.label_discover, MODE_TOGGLE);
        discoverBtn.valueSprite = getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(PREF_DISCOVER, false) ? "toggle_on" : "toggle_off";
        addFeature(pageOptions, discoverBtn, 100, 10);
        ctOnlyBtn = featureButton(R.string.label_ct_only, v -> {
            SharedPreferences cp = getSharedPreferences(PREFS, MODE_PRIVATE);
            boolean on = !cp.getBoolean(PREF_CT_ONLY, true);
            cp.edit().putBoolean(PREF_CT_ONLY, on).apply();
            ctOnlyBtn.valueSprite = on ? "toggle_on" : "toggle_off";
            ctOnlyBtn.invalidate();
            showStatus(getString(on ? R.string.ct_only_on : R.string.ct_only_off));
        });
        setupRow(ctOnlyBtn, "ic_sliders", null, R.string.label_ct_only, MODE_TOGGLE);
        ctOnlyBtn.valueSprite = getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(PREF_CT_ONLY, true) ? "toggle_on" : "toggle_off";
        addFeature(pageOptions, ctOnlyBtn, 100, 10);
        // ctv-v1: old trainer (unchanged) or the new CT.ENGINE trainer on top of it
        trModeBtn = featureButton(R.string.label_trainer_new, v -> {
            SharedPreferences cp = getSharedPreferences(PREFS, MODE_PRIVATE);
            boolean on = !cp.getBoolean(PREF_TRAINER_NEW, false);
            cp.edit().putBoolean(PREF_TRAINER_NEW, on).apply();
            trModeBtn.valueSprite = on ? "toggle_on" : "toggle_off";
            trModeBtn.invalidate();
            showStatus(getString(on ? R.string.trainer_new_on : R.string.trainer_new_off));
        });
        setupRow(trModeBtn, "ic_sliders", null, R.string.label_trainer_new, MODE_TOGGLE);
        trModeBtn.valueSprite = getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(PREF_TRAINER_NEW, false) ? "toggle_on" : "toggle_off";
        addFeature(pageOptions, trModeBtn, 100, 10);
        licBtn = featureButton(R.string.label_licenses, v -> showLicenses());
        setupRow(licBtn, "ic_info", "lbl_about", R.string.label_licenses, MODE_ARROW);
        addFeature(pageOptions, licBtn, 100, 10);

        // Left/right on the pad steps these rows; a tap/A is one step
        // forward, exactly as the old buttons behaved.
        cyclers.put(presetBtn, this::cyclePreset);
        cyclers.put(resBtn, this::cycleRes);
        cyclers.put(aaBtn, this::cycleAa);
        cyclers.put(motionBlurBtn, d -> togglePref(PREF_MOTION_BLUR, false));
        cyclers.put(dofBtn, d -> togglePref(PREF_DOF, false));
        cyclers.put(fpsBtn, this::cycleFps);
        cyclers.put(winfgBtn, d -> togglePref(PREF_WINFG, false));
        cyclers.put(upscaleBtn, this::cycleUpscale);
        cyclers.put(sharpenBtn, this::cycleSharpen);
        cyclers.put(langBtn, this::cycleLang);
        cyclers.put(hudBtn, d -> togglePref(PREF_HUD, true));
        cyclers.put(drvBtn, this::cycleDriver);
        cyclers.put(padPopupBtn, d -> togglePref(PREF_PAD_POPUP, true));
        cyclers.put(gyroBtn, d -> togglePref(PadView.PREF_GYRO, false));
        cyclers.put(gyroSensBtn, this::cycleGyroSens);
        cyclers.put(gyroInvXBtn, d -> togglePref(PadView.PREF_GYRO_INV_X, false));
        cyclers.put(gyroInvYBtn, d -> togglePref(PadView.PREF_GYRO_INV_Y, false));

        // Focus order, exactly the rows above. Disabled/hidden rows
        // (empty cache, no custom driver) are skipped live.
        pageButtons.add(new ArrayList<>(java.util.Arrays.asList(turboBtn, autoTuneBtn, presetBtn, resBtn, aaBtn, motionBlurBtn, dofBtn, fpsBtn, winfgBtn, upscaleBtn, sharpenBtn, drvBtn, hudBtn)));
        pageButtons.add(new ArrayList<>(java.util.Arrays.asList(
                touchBtn, gyroBtn, gyroSensBtn, gyroInvXBtn, gyroInvYBtn, gamepadBtn, padCustomizeBtn, padPopupBtn, resetPadBtn)));
        List<Button> optionRows = new ArrayList<>(java.util.Arrays.asList(
                langBtn, importBtn, packBtn, importDrvBtn, removeDrvBtn));
        if (clearJitBtn != null) optionRows.add(clearJitBtn);
        optionRows.add(exportLogBtn);
        optionRows.add(copyLogBtn);
        optionRows.add(ctBtn);
        optionRows.add(discoverBtn);
        optionRows.add(ctOnlyBtn);
        optionRows.add(repoBtn);
        optionRows.add(licBtn);
        pageButtons.add(optionRows);

        // Settings panel: same ice-glass slot as the menu, cyan header +
        // touch close (the pad uses B). Hidden until a section is opened.
        contentPanel = new LinearLayout(this);
        contentPanel.setOrientation(LinearLayout.VERTICAL);
        contentPanel.setVisibility(View.GONE);
        contentPanel.setBackground(panelDrawable());
        contentPanel.setPadding(px(46), 0, px(46), px(24));
        headerHost = new FrameLayout(this);
        headerImg = new ImageView(this);
        headerImg.setScaleType(ImageView.ScaleType.FIT_XY);
        headerHost.addView(headerImg);
        headerStrip = new ImageView(this);
        headerStrip.setImageBitmap(ice("opt_strip"));
        headerStrip.setScaleType(ImageView.ScaleType.FIT_XY);
        headerStrip.setVisibility(View.GONE);
        FrameLayout.LayoutParams stripLp = new FrameLayout.LayoutParams(px(958), px(40));
        stripLp.leftMargin = px(20);
        stripLp.topMargin = px(102);
        headerHost.addView(headerStrip, stripLp);
        panelTitle = new TextView(this);
        panelTitle.setTextColor(Color.rgb(255, 214, 222));
        panelTitle.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(fontLauncher != null ? 86 : 52));
        panelTitle.setTypeface(fontLauncher != null ? fontLauncher : font(true));
        panelTitle.setIncludeFontPadding(false);
        panelTitle.setGravity(Gravity.CENTER_VERTICAL);
        if (fontLauncher != null) panelTitle.setLetterSpacing(0.03f);
        panelTitle.setAllCaps(true);
        panelTitle.setShadowLayer(px(12), 0, 0, Color.argb(200, 225, 30, 55));
        panelTitle.setVisibility(View.GONE);
        FrameLayout.LayoutParams ptLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ptLp.leftMargin = px(8);
        ptLp.topMargin = px(30);
        headerHost.addView(panelTitle, ptLp);
        // Touch close only (the pad uses B); small and dim, as the concepts
        // have no chrome here.
        Button closeBtn = new Button(this);
        closeBtn.setText("\u00d7");
        closeBtn.setTypeface(font(false));
        closeBtn.setFocusable(false);
        closeBtn.setTextColor(Color.argb(170, 178, 205, 225));
        closeBtn.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(48));
        closeBtn.setMinWidth(0);
        closeBtn.setMinimumWidth(0);
        closeBtn.setMinHeight(0);
        closeBtn.setMinimumHeight(0);
        closeBtn.setPadding(0, 0, 0, 0);
        closeBtn.setStateListAnimator(null);
        closeBtn.setBackgroundColor(Color.TRANSPARENT);
        closeBtn.setContentDescription(getString(R.string.btn_close));
        closeBtn.setOnClickListener(v -> { playIceTap(); closeCategory(); });
        FrameLayout.LayoutParams closeLp = new FrameLayout.LayoutParams(px(76), px(76));
        closeLp.gravity = Gravity.TOP | Gravity.END;
        closeLp.topMargin = px(14);
        headerHost.addView(closeBtn, closeLp);
        contentPanel.addView(headerHost, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, px(118)));
        catPages = new View[]{pageGfx, pageControls, pageOptions};
        FrameLayout pageHost = new FrameLayout(this);
        for (View page : catPages) {
            ScrollView pageScroll = new ScrollView(this);
            pageScroll.setFillViewport(true);
            pageScroll.setFocusable(false);
            pageScroll.setVerticalScrollBarEnabled(true);
            pageScroll.setScrollBarStyle(View.SCROLLBARS_INSIDE_OVERLAY);
            pageScroll.addView(page);
            pageHost.addView(pageScroll, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        View[] wrappers = new View[catPages.length];
        for (int i = 0; i < wrappers.length; i++) wrappers[i] = pageHost.getChildAt(i);
        catPages = wrappers;
        contentPanel.addView(pageHost, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        contentPanel.addView(new IceHints(true), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, px(68)));
        panelSlot.addView(contentPanel, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Progress / status sheet, added LAST so import progress and
        // results always draw in front of the settings panel (the old
        // panel sat behind it and hid the bar). showStatus/setBusy also
        // bring it to front.
        progressPanel = new LinearLayout(this);
        progressPanel.setVisibility(View.GONE);
        progressPanel.setOrientation(LinearLayout.VERTICAL);
        progressPanel.setPadding(px(46), px(30), px(40), px(32));
        progressPanel.setBackground(panelDrawable());
        LinearLayout statusRow = new LinearLayout(this);
        statusRow.setOrientation(LinearLayout.HORIZONTAL);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);
        status = new TextView(this);
        status.setTextColor(ICE);
        status.setTypeface(font(false));
        status.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(36));
        status.setMaxLines(3);
        status.setEllipsize(android.text.TextUtils.TruncateAt.END);
        statusRow.addView(status, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        cancelBtn = new Button(this);
        cancelBtn.setText(R.string.btn_cancel);
        cancelBtn.setAllCaps(true);
        cancelBtn.setTypeface(font(true));
        cancelBtn.setFocusable(false);
        cancelBtn.setStateListAnimator(null);
        cancelBtn.setVisibility(View.GONE);
        cancelBtn.setOnClickListener(v -> { playIceTap(); if (importer != null) importer.cancel(); });
        LinearLayout.LayoutParams cancelLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, px(84));
        cancelLp.leftMargin = dp(12);
        statusRow.addView(cancelBtn, cancelLp);
        progressPanel.addView(statusRow);
        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        bar.setProgressTintList(android.content.res.ColorStateList.valueOf(CYAN));
        bar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(Color.argb(70, 220, 235, 246)));
        bar.setVisibility(View.GONE);
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(6));
        barLp.topMargin = dp(10);
        progressPanel.addView(bar, barLp);
        FrameLayout.LayoutParams ppLp = new FrameLayout.LayoutParams(
                Math.min(px(1250), screenW - px(160)), ViewGroup.LayoutParams.WRAP_CONTENT);
        ppLp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        ppLp.bottomMargin = px(36);
        root.addView(progressPanel, ppLp);

        // Touch and pad share one cursor: touching a row moves it there,
        // so picking the pad up mid-settings continues from the same row.
        for (Button row : menuButtons) {
            row.setOnTouchListener((v, e) -> {
                if (e.getAction() == MotionEvent.ACTION_DOWN && usable(row)) setFocused(row, false);
                return false;
            });
        }
        for (List<Button> page : pageButtons) {
            for (Button row : page) {
                row.setOnTouchListener((v, e) -> {
                    if (e.getAction() == MotionEvent.ACTION_DOWN && usable(row)) setFocused(row, true);
                    return false;
                });
            }
        }
        focusedButton = play;

        updateSettingButtons();
        updateJitCacheButton();
        setContentView(root);
        refresh();
        if (getIntent().getBooleanExtra("autostart", false) && GameImporter.installed(gameDir(this))) {
            startGame();
        }
    }

    @Override protected void onResume() {
        super.onResume();
        updateJitCacheButton();
        updateSettingButtons();
        if (play != null && importer == null) refresh();
        if (!updateChecked) { updateChecked = true; Updater.check(this, false); }
        if (bgZoom != null) { if (bgZoom.isPaused()) bgZoom.resume(); else if (!bgZoom.isStarted()) bgZoom.start(); }
        if (ambient != null) ambient.start();
        checkFsrGuard();
        checkAutoRes();
        SharedPreferences tp = getSharedPreferences(PREFS, MODE_PRIVATE);
        if (!tp.getBoolean(PREF_AUTOTUNED2, false)) applyRecommendedGfx(true);
        if (!tp.getBoolean("rotrx_turbo_v2_reset", false)) {
            tp.edit().putBoolean("rotrx_turbo_v2_reset", true).putBoolean(PREF_WINFG, false).putInt(PREF_FPS, 60).apply();
            updateSettingButtons();
        }
    }
    /* fsr-guard-v1: the game process died before FSR1's first frame → SGSR1 */
    private void checkFsrGuard() {
        java.io.File pend = new java.io.File(getFilesDir(), "fsr_pending");
        if (!pend.exists()) return;
        java.io.File ok = new java.io.File(getFilesDir(), "fsr_ok");
        if (ok.exists()) { pend.delete(); return; }
        android.app.ActivityManager am = (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
        java.util.List<android.app.ActivityManager.RunningAppProcessInfo> ps = am == null ? null : am.getRunningAppProcesses();
        if (ps != null) for (android.app.ActivityManager.RunningAppProcessInfo pi : ps)
            if (pi.processName != null && pi.processName.endsWith(":game")) return;   /* still running */
        pend.delete();
        /* fsr-guard-v2 (owner): never change the chosen upscaler; only say
         * that the last launch died before FSR's first frame. */
        android.util.Log.i("ROTTRRecomp", "rotrx fsr-guard-v2 crash noted, upscaler kept");
        android.widget.Toast.makeText(this, getString(R.string.status_fsr_fallback), android.widget.Toast.LENGTH_LONG).show();
    }
    /* auto-res-v1: with an upscaler on, step the render height down one
     * mode when the last session was GPU-bound under 52 FPS, and back up
     * (never above h720) when it held 58+ FPS with the GPU under 70%. Only
     * when the user has not changed the resolution since that launch. */
    private void checkAutoRes() {
        java.io.File f = new java.io.File(getFilesDir(), "perf_last");
        if (!f.exists()) return;
        String line = readSmallFile(f).trim();
        f.delete();
        SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
        if ("off".equals(upscaleMode(p))) return;
        String launched = p.getString("autores_launch_res", "");
        String cur = currentResMode(p);
        if (!cur.equals(launched)) return;
        String[] t = line.split(" ");
        if (t.length < 4) return;
        try {
            int n = Integer.parseInt(t[0]), bound = Integer.parseInt(t[3]);
            double fps = Double.parseDouble(t[1]), gpu = Double.parseDouble(t[2]);
            int[] panel = panelSize(this);
            String to = RenderRes.autoResDecide(cur, RenderRes.resModes(panel[0], panel[1]), n, fps, gpu, bound);
            android.util.Log.i("ROTTRRecomp", "rotrx auto-res-v1 n=" + n + " fps=" + fps + " gpu=" + gpu + " bound=" + bound + " " + cur + " -> " + to);
            if (to == null) return;
            p.edit().putString(PREF_RES, to).putString("autores_launch_res", "").commit();
            int[] s = RenderRes.renderSize(to, panel[0], panel[1]);
            android.widget.Toast.makeText(this, getString(R.string.status_autores, (int) Math.round(fps), s[1]), android.widget.Toast.LENGTH_LONG).show();
            updateSettingButtons();
        } catch (Throwable ignored) { }
    }
    private static boolean updateChecked;
    private android.animation.ObjectAnimator bgZoom;
    private AmbientView ambient;

    @Override protected void onPause() {
        if (bgZoom != null && bgZoom.isRunning()) bgZoom.pause();
        if (ambient != null) ambient.stop();
        // No held stick repeat or half-pressed A survives into the game.
        stopStickRepeat();
        confirmKeyDown = 0;
        super.onPause();
    }

    @Override protected void onDestroy() {
        if (inputManager != null) inputManager.unregisterInputDeviceListener(gamepadListener);
        if (tapPool != null) { tapPool.release(); tapPool = null; }
        super.onDestroy();
    }

    /** Transient message in the bottom status sheet (import progress,
     *  log/driver results). Game location is NOT shown there anymore;
     *  it lives in Options (locationView). Auto-hides when idle. */
    private void showStatus(CharSequence msg) {
        if (status == null) return;
        status.setText(msg);
        if (progressPanel != null) {
            progressPanel.setVisibility(View.VISIBLE);
            progressPanel.bringToFront();
        }
        ui.removeCallbacks(hideStatus);
        if (importer == null) ui.postDelayed(hideStatus, 4000);
    }
    private void showStatus(int res) { showStatus(getString(res)); }
    void showStatusPublic(CharSequence msg) { showStatus(msg); }

    /** MIT and third-party licence texts (required by the licences), kept
     *  out of the menus and branding. */
    private void showLicenses() {
        StringBuilder sb = new StringBuilder();
        for (String f : new String[]{"licenses/LICENSE.txt", "licenses/THIRD_PARTY_NOTICES.txt",
                "licenses/FSR1-MIT.txt", "licenses/SGSR1-BSD-3-Clause.txt"}) {
            try (java.io.InputStream in = getAssets().open(f)) {
                sb.append(new String(Updater.readAll(in), java.nio.charset.StandardCharsets.UTF_8)).append("\n\n");
            } catch (Exception ignored) { }
        }
        TextView tv = new TextView(this);
        tv.setText(sb.toString());
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tv.setTextIsSelectable(true);
        tv.setPadding(dp(16), dp(12), dp(16), dp(12));
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.addView(tv);
        new android.app.AlertDialog.Builder(this)
                .setTitle(R.string.label_licenses)
                .setView(sv)
                .setPositiveButton(R.string.btn_close, null)
                .show();
    }
    private final Runnable hideStatus = () -> {
        if (importer == null && progressPanel != null) progressPanel.setVisibility(View.GONE);
    };

    private void refresh() {
        migrateLegacySaves();
        File target = bestImportDir(this);
        String targetKind = getString(isSdCard(this, target) ? R.string.status_source_sdcard : R.string.status_source_internal);
        File obb = getObbDir();
        helpView.setText(getString(R.string.help_text,
                targetKind,
                GameImporter.freeBytes(target) / 1e9,
                target.getAbsolutePath(),
                obb != null ? obb.getAbsolutePath() : "Android/obb/com.rottr.android",
                saveDir(this).getAbsolutePath(),
                userDir(this).getAbsolutePath()));

        File found = gameDir(this);
        boolean ok = GameImporter.installed(found);
        List<File> packSearch = new ArrayList<>(allObbDirs(this));
        packSearch.add(GameImporter.HUB_FALLBACK);
        File pack = ok ? null : GameImporter.findPack(packSearch);
        if (pack != null && importer == null) { unpack(pack, pack::delete); return; }
        play.setEnabled(true);
        play.setAlpha(1f);
        play.setText(R.string.menu_start);
        if (menuHint != null) menuHint.setVisibility(ok ? View.GONE : View.VISIBLE);
        ensureValidFocus();
        if (ok) {
            String src;
            if (isSdCard(this, found)) src = getString(R.string.status_source_sdcard);
            else if (obb != null && found.getAbsolutePath().startsWith(obb.getAbsolutePath())) src = getString(R.string.status_source_hub);
            else src = getString(R.string.status_source_internal);
            locationView.setText(getString(R.string.status_data_found, src, found.getAbsolutePath()));
        } else {
            locationView.setText(R.string.status_no_data);
        }
        if (importer == null && progressPanel != null) progressPanel.setVisibility(View.GONE);
    }

    private void setBusy(boolean busy) {
        play.setEnabled(!busy);
        play.setAlpha(busy ? 0.45f : 1f);
        importBtn.setEnabled(!busy);
        packBtn.setEnabled(!busy);
        if (progressPanel != null) {
            progressPanel.setVisibility(busy ? View.VISIBLE : View.GONE);
            if (busy) progressPanel.bringToFront();
        }
        cancelBtn.setVisibility(busy ? View.VISIBLE : View.GONE);
        bar.setVisibility(busy ? View.VISIBLE : View.GONE);
        ensureValidFocus();
    }

    private void unpack(File pack, Runnable afterwards) {
        setBusy(true);
        File dest = bestImportDir(this);
        importer = new GameImporter(this, dest, (file, done, total, bps) -> ui.post(() -> {
            bar.setProgress(total > 0 ? (int) (done * 1000 / total) : 0);
            String rate = bps > 0 ? String.format(Locale.ROOT, " (%.0f MB/s)", bps / 1e6) : "";
            showStatus(getString(R.string.progress_extracting, file, done / 1e9, total / 1e9, rate));
        }));
        final GameImporter imp = importer;
        final android.os.ParcelFileDescriptor pfd = packFd;
        new Thread(() -> {
            GameImporter.Result r;
            if (pfd != null) {
                try (java.io.FileInputStream fis = new java.io.FileInputStream(pfd.getFileDescriptor())) {
                    r = imp.extractPack(fis.getChannel(), afterwards);
                } catch (Exception e) {
                    r = new GameImporter.Result(false, getString(R.string.imp_extract_failed, String.valueOf(e.getMessage())));
                }
            } else {
                r = imp.extractPack(pack, afterwards);
            }
            final GameImporter.Result res = r;
            ui.post(() -> {
                importer = null;
                if (packFd != null) { try { packFd.close(); } catch (Exception ignored) { } packFd = null; }
                setBusy(false);
                refresh();
                boolean ok = GameImporter.installed(gameDir(this));
                play.setEnabled(true);
                showStatus(ok ? getString(R.string.status_ready_to_play, res.message) : res.message);
            });
        }, "unpack").start();
    }

    private void startGame() {
        migrateSavesToPrivate(this); // waits for the refresh() worker if running
        stopStickRepeat();
        confirmKeyDown = 0;
        SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
        p.edit().putString("autores_launch_res", currentResMode(p)).apply();   // auto-res-v1
        new java.io.File(getFilesDir(), "perf_last").delete();
        Intent i = new Intent(this, RottrActivity.class);
        i.putExtra("game_dir", gameDir(this).getAbsolutePath());
        i.putExtra("user_dir", userDir(this).getAbsolutePath());
        i.putExtra("save_dir", saveDir(this).getAbsolutePath());
        i.putExtra("res_mode", currentResMode(p));
        i.putExtra("aa_mode", aaMode(p));
        i.putExtra("motion_blur", p.getBoolean(PREF_MOTION_BLUR, false));
        i.putExtra("depth_of_field", p.getBoolean(PREF_DOF, false));
        i.putExtra("gfx_preset", p.getString(PREF_PRESET, defaultPreset()));
        i.putExtra("fps_cap", p.getInt(PREF_FPS, defaultFps()));
        i.putExtra("winfg_x2", p.getBoolean(PREF_WINFG, false));
        i.putExtra("upscale_mode", upscaleMode(p));
        i.putExtra("upscale_sharpen", sharpenMode(p));
        i.putExtra("game_lang", gameLang(p));
        i.putExtra("pad_popup", p.getBoolean(PREF_PAD_POPUP, true));
        i.putExtra("hud_on", p.getBoolean(PREF_HUD, true));
        VulkanDriverManager.CustomDriver cd = VulkanDriverManager.findSelected(this, p);
        if (cd != null) {
            i.putExtra("vk_driver", "custom");
            i.putExtra("vk_dir", cd.dirPath);
            i.putExtra("vk_lib", cd.libName);
            i.putExtra("vk_name", cd.name);
        } else {
            i.putExtra("vk_driver", p.getString(VulkanDriverManager.PREF_DRIVER_MODE, "auto"));
        }
        startActivity(i);
    }

    private void pickPack() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[] { "application/zip", "application/x-zip-compressed", "application/octet-stream" });
        startActivityForResult(i, PICK_PACK);
    }

    private void pickDriver() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        startActivityForResult(i, PICK_DRIVER);
    }


    /** touch-editor-v1: real per-button positioning. GAME / AIM /
     *  WEAPON / NAV tabs show the controls that state shows in the
     *  game and every one drags with a finger (shared controls have
     *  one position); +/- still resize all touch controls together
     *  and the slider sets opacity. Reset only resets the working
     *  copy, Save is the only writer, and Cancel / Back / B close
     *  without touching the saved layout. */
    private void openPadEditor() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.argb(255, 6, 13, 22));
        PadView editor = new PadView(this, 1f);
        editor.setEditMode(true);
        root.addView(editor, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(8), dp(2), dp(8), dp(2));
        bar.setBackground(panelDrawable());
        // State tabs, in PadView EDIT_* order. The old "+/- size"
        // title moved into the editor canvas hint, so the single
        // compact bar still clears the top control row.
        Button[] tabs = new Button[4];
        String[] tabNames = {"GAME", "AIM", "WEAPON", "NAV"};
        for (int i = 0; i < tabs.length; i++) {
            final int tab = i;
            Button b = new Button(this);
            b.setText(tabNames[i]);
            b.setMinWidth(0); b.setMinimumWidth(0);
            b.setPadding(dp(7), 0, dp(7), 0);
            b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            b.setTypeface(font(true));
            b.setTextColor(i == PadView.EDIT_GAME ? CYAN : ICE_DIM);
            b.setBackground(new IceDrawable("row_normal", 42, 26));
            b.setStateListAnimator(null);
            b.setOnClickListener(v -> {
                editor.setEditTab(tab);
                for (int j = 0; j < tabs.length; j++)
                    tabs[j].setTextColor(j == tab ? CYAN : ICE_DIM);
            });
            tabs[i] = b;
            bar.addView(b);
        }
        android.widget.SeekBar opacity = new android.widget.SeekBar(this);
        opacity.setMax(80); // 20..100%
        opacity.setProgress(Math.round(editor.getOpacity() * 100) - 20);
        opacity.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar sb, int v, boolean u) {
                editor.setOpacity((v + 20) / 100f);
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar sb) { }
            @Override public void onStopTrackingTouch(android.widget.SeekBar sb) { }
        });
        bar.addView(opacity, new LinearLayout.LayoutParams(dp(90), ViewGroup.LayoutParams.WRAP_CONTENT));
        Button smaller = new Button(this); smaller.setText("−");
        smaller.setMinWidth(0); smaller.setMinimumWidth(0); smaller.setPadding(dp(10), 0, dp(10), 0);
        smaller.setOnClickListener(v -> editor.adjustScale(0.9f));
        bar.addView(smaller);
        Button bigger = new Button(this); bigger.setText("+");
        bigger.setMinWidth(0); bigger.setMinimumWidth(0); bigger.setPadding(dp(10), 0, dp(10), 0);
        bigger.setOnClickListener(v -> editor.adjustScale(1.1f));
        bar.addView(bigger);
        Button reset = new Button(this); reset.setText(R.string.btn_pad_editor_reset);
        reset.setMinWidth(0); reset.setMinimumWidth(0); reset.setPadding(dp(8), 0, dp(8), 0); reset.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        reset.setOnClickListener(v -> { editor.resetCustom(); opacity.setProgress(80); });
        bar.addView(reset);
        Button cancel = new Button(this); cancel.setText(R.string.btn_pad_editor_cancel);
        cancel.setMinWidth(0); cancel.setMinimumWidth(0); cancel.setPadding(dp(8), 0, dp(8), 0); cancel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        bar.addView(cancel);
        Button done = new Button(this); done.setText(R.string.btn_pad_editor_done);
        done.setMinWidth(0); done.setMinimumWidth(0); done.setPadding(dp(8), 0, dp(8), 0); done.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        bar.addView(done);
        for (Button e : new Button[]{smaller, bigger, reset, cancel, done}) {
            e.setTypeface(font(true));
            e.setTextColor(ICE);
            e.setBackground(new IceDrawable("row_normal", 42, 26));
            e.setStateListAnimator(null);
        }
        // Compact bar centred at the top, clear of the arc and sticks.
        FrameLayout.LayoutParams barLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        barLp.topMargin = dp(4);
        root.addView(bar, barLp);
        ViewGroup content = findViewById(android.R.id.content);
        content.addView(root, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        padEditorRoot = root;
        stopStickRepeat();
        cancel.setOnClickListener(v -> closePadEditor());
        done.setOnClickListener(v -> {
            editor.saveCustom();
            closePadEditor();
            showStatus(R.string.pad_editor_saved);
        });
    }

    private void pickFolder() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        startActivityForResult(i, PICK_FOLDER);
    }

    // ---- backup-v1 ------------------------------------------------------
    private boolean gameProcessRunning() {
        android.app.ActivityManager am = (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
        java.util.List<android.app.ActivityManager.RunningAppProcessInfo> ps = am == null ? null : am.getRunningAppProcesses();
        if (ps != null) for (android.app.ActivityManager.RunningAppProcessInfo pi : ps)
            if (pi.processName != null && pi.processName.endsWith(":game")) return true;
        return false;
    }
    private String prefsToJson() {
        org.json.JSONObject o = new org.json.JSONObject();
        try {
            for (java.util.Map.Entry<String, ?> e : getSharedPreferences(PREFS, MODE_PRIVATE).getAll().entrySet()) {
                Object v = e.getValue();
                org.json.JSONObject x = new org.json.JSONObject();
                if (v instanceof Boolean) x.put("t", "b"); else if (v instanceof Integer) x.put("t", "i");
                else if (v instanceof Long) x.put("t", "l"); else if (v instanceof Float) x.put("t", "f");
                else if (v instanceof java.util.Set) { x.put("t", "set"); v = new org.json.JSONArray((java.util.Set<?>) v); }
                else if (v instanceof String) x.put("t", "s"); else continue;
                x.put("v", v);
                o.put(e.getKey(), x);
            }
        } catch (org.json.JSONException ignored) { }
        return o.toString();
    }
    /** Settings come back as saved, except anything pointing at a driver file
     *  (that file may not exist on this install). */
    private int prefsFromJson(String json) {
        int n = 0;
        try {
            org.json.JSONObject o = new org.json.JSONObject(json);
            SharedPreferences.Editor ed = getSharedPreferences(PREFS, MODE_PRIVATE).edit();
            for (java.util.Iterator<String> it = o.keys(); it.hasNext(); ) {
                String k = it.next();
                String kl = k.toLowerCase(Locale.ROOT);
                if (kl.contains("driver") || kl.startsWith("drv")) continue;
                org.json.JSONObject x = o.getJSONObject(k);
                String t = x.getString("t");
                if ("b".equals(t)) ed.putBoolean(k, x.getBoolean("v"));
                else if ("i".equals(t)) ed.putInt(k, x.getInt("v"));
                else if ("l".equals(t)) ed.putLong(k, x.getLong("v"));
                else if ("f".equals(t)) ed.putFloat(k, (float) x.getDouble("v"));
                else if ("s".equals(t)) ed.putString(k, x.getString("v"));
                else if ("set".equals(t)) {
                    org.json.JSONArray a = x.getJSONArray("v");
                    java.util.Set<String> s = new java.util.HashSet<>();
                    for (int j = 0; j < a.length(); j++) s.add(a.getString(j));
                    ed.putStringSet(k, s);
                } else continue;
                n++;
            }
            ed.commit();
        } catch (org.json.JSONException e) { android.util.Log.w("ROTTRRecomp", "rotrx backup-v1 prefs " + e); }
        return n;
    }
    private void doBackup(Uri uri) {
        new Thread(() -> {
            String msg;
            try (java.io.OutputStream os = getContentResolver().openOutputStream(uri, "wt")) {
                if (os == null) throw new java.io.IOException("no stream");
                int n = SaveBackup.write(os, saveDir(this), ctFile(this), prefsToJson(), BuildConfig.VERSION_NAME);
                android.util.Log.i("ROTTRRecomp", "rotrx backup-v1 wrote " + n + " file(s)");
                msg = getString(R.string.backup_done, n);
            } catch (Exception e) { msg = getString(R.string.backup_failed, String.valueOf(e.getMessage())); }
            final String m = msg;
            ui.post(() -> showStatus(m));
        }, "backup").start();
    }
    private void doRestore(Uri uri) {
        new Thread(() -> {
            String msg;
            try {
                /* safety copy of what is here now, in Downloads, before anything changes */
                String name = "RoTrx_auto_before_restore_" + new java.text.SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new java.util.Date()) + ".zip";
                android.content.ContentValues cv = new android.content.ContentValues();
                cv.put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name);
                cv.put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "application/zip");
                cv.put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS);
                Uri safe = getContentResolver().insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                if (safe == null) throw new java.io.IOException("no Downloads for the safety copy");
                try (java.io.OutputStream os = getContentResolver().openOutputStream(safe)) {
                    if (os == null) throw new java.io.IOException("no stream for the safety copy");
                    SaveBackup.write(os, saveDir(this), ctFile(this), prefsToJson(), BuildConfig.VERSION_NAME);
                }
                SaveBackup.Restored r;
                try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
                    if (in == null) throw new java.io.IOException("no stream");
                    r = SaveBackup.read(in, saveDir(this), ctFile(this), getFilesDir());
                }
                int np = r.prefsJson != null ? prefsFromJson(r.prefsJson) : 0;
                android.util.Log.i("ROTTRRecomp", "rotrx backup-v1 restored saves=" + r.saves + " ct=" + r.ct + " prefs=" + np);
                msg = getString(R.string.restore_done, r.saves, name);
            } catch (Exception e) { msg = getString(R.string.restore_failed, String.valueOf(e.getMessage())); }
            final String m = msg;
            ui.post(() -> { showStatus(m); refresh(); updateSettingButtons(); });
        }, "restore").start();
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == BACKUP_SAVE || req == RESTORE_SAVE) {
            if (res == RESULT_OK && data != null && data.getData() != null) {
                if (req == BACKUP_SAVE) doBackup(data.getData()); else doRestore(data.getData());
            }
            return;
        }
        if (req == PICK_FOLDER && res != RESULT_OK) updateMode = false;

        if (req == EXPORT_LOG && res == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            new Thread(() -> {
                try {
                    byte[] payload = buildExportLog().getBytes(StandardCharsets.UTF_8);
                    try (java.io.OutputStream os = getContentResolver().openOutputStream(uri, "wt")) {
                        if (os == null) throw new java.io.IOException("openOutputStream returned null");
                        os.write(payload);
                        os.flush();
                    }
                    int kb = Math.max(1, (payload.length + 1023) / 1024);
                    ui.post(() -> showStatus(getString(R.string.status_log_exported, kb)));
                } catch (Exception e) {
                    ui.post(() -> showStatus(getString(R.string.status_log_export_failed, String.valueOf(e.getMessage()))));
                }
            }, "log-export").start();
            return;
        }
        if (req == PICK_CT && res == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            new Thread(() -> {
                try {
                    byte[] b;
                    try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
                        if (in == null) throw new java.io.IOException("no stream");
                        b = Updater.readAll(in);
                    }
                    String t = new String(b, StandardCharsets.UTF_8);
                    if (!t.contains("<CheatTable") || b.length > (8 << 20)) throw new java.io.IOException("not a .CT table");
                    int n = t.split("<AssemblerScript>", -1).length - 1;
                    java.io.File f = ctFile(this);
                    f.getParentFile().mkdirs();
                    try (java.io.FileOutputStream os = new java.io.FileOutputStream(f)) { os.write(b); }
                    android.util.Log.i("ROTTR", "rotrx ct-v1 imported scripts=" + n + " bytes=" + b.length);
                    ui.post(() -> showStatus(getString(R.string.ct_imported, n)));
                } catch (Exception e) {
                    ui.post(() -> showStatus(getString(R.string.ct_import_failed, String.valueOf(e.getMessage()))));
                }
            }, "ct-import").start();
            return;
        }
        if (req == PICK_DRIVER && res == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            new Thread(() -> {
                try {
                    VulkanDriverManager.CustomDriver drv = VulkanDriverManager.importUri(this, uri);
                    getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                            .putString(VulkanDriverManager.PREF_DRIVER_MODE, "custom:" + drv.id).apply();
                    ui.post(() -> {
                        updateSettingButtons();
                        showStatus(getString(R.string.drv_imported, drv.name));
                    });
                } catch (Exception e) {
                    ui.post(() -> showStatus(getString(R.string.drv_import_failed, String.valueOf(e.getMessage()))));
                }
            }, "drv-import").start();
            return;
        }
        if (req == PICK_PACK && res == RESULT_OK && data != null && data.getData() != null) {
            Uri doc = data.getData();
            try {
                packFd = getContentResolver().openFileDescriptor(doc, "r");
                if (packFd == null) { showStatus(R.string.status_pack_unreadable); return; }
                unpack(null, () -> {
                    try { android.provider.DocumentsContract.deleteDocument(getContentResolver(), doc); } catch (Exception ignored) { }
                });
            } catch (Exception e) {
                showStatus(getString(R.string.status_pack_unreadable_err, String.valueOf(e.getMessage())));
            }
            return;
        }
        if (req != PICK_FOLDER || res != RESULT_OK || data == null || data.getData() == null) return;
        Uri tree = data.getData();
        setBusy(true);
        File dest = bestImportDir(this);
        final boolean upd = updateMode;
        updateMode = false;
        importer = new GameImporter(this, dest, (file, done, total, bps) -> ui.post(() -> {
            bar.setProgress(total > 0 ? (int) (done * 1000 / total) : 0);
            String rate = bps > 0 ? String.format(Locale.ROOT, " (%.0f MB/s)", bps / 1e6) : "";
            showStatus(getString(R.string.progress_copying, file, done / 1e9, total / 1e9, rate));
        }));
        new Thread(() -> {
            importer.verifySame = upd;   // update-v1
            GameImporter.Result r = importer.importTree(tree);
            ui.post(() -> {
                importer = null;
                setBusy(false);
                refresh();
                if (!r.ok || !GameImporter.installed(gameDir(this))) showStatus(r.message);
                else showStatus(getString(R.string.status_ready_to_play, r.message));
            });
        }, "import").start();
    }
}
