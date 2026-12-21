package com.rottr.android;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * RoTr.x trainer-v1: the in-game ⚡ panel. Every cheat is a guided memory scan
 * (native rotrx_trainer.c) followed by a freeze; the status line under each
 * cheat shows whether the freeze is really writing. "🧪 فحص المحرك" builds the
 * report (addresses, bytes around them, pointers in the exe) that turns a found
 * cheat into an automatic one in a later build.
 */
final class TrainerPanel extends FrameLayout {
    static final int T_INT = 0, T_FLOAT = 1, T_WORD = 2;
    static final int CMP_EXACT = 0, CMP_DEC = 1, CMP_INC = 2, CMP_SAME = 3;
    static final int LOCK_VALUE = 0, LOCK_CURRENT = 2;

    /** One cheat card. kind: 0 = unknown float, 1 = exact number, 2 = auto god, 3 = auto damage. */
    private static final class Cheat {
        final int slot, kind; final String title, help; final double lockValue; final int lockMode;
        int type = T_INT; boolean walkItems;
        int hookId = -1; float param = 0f;
        TextView status; boolean busy, locked;
        Cheat(int slot, int kind, String title, String help, int lockMode, double lockValue) {
            this.slot = slot; this.kind = kind; this.title = title; this.help = help;
            this.lockMode = lockMode; this.lockValue = lockValue;
        }
        Cheat word() { type = T_WORD; return this; }
        Cheat hook(int id, float p) { hookId = id; param = p; return this; }
        Cheat items() { walkItems = true; return this; }
    }

    private final Activity act;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final float dens;
    private final Cheat[] cheats;
    private final StringBuilder number = new StringBuilder();
    private TextView numberView;
    private final Runnable statusPoll = new Runnable() {
        @Override public void run() {
            syncCt();
            if (getVisibility() == VISIBLE) { for (Cheat c : cheats) refreshStatus(c); refreshCt(); refreshCtv(); }
            ui.postDelayed(this, 1000);
        }
    };

    TrainerPanel(Activity a) {
        super(a);
        act = a;
        dens = a.getResources().getDisplayMetrics().density;
        // trainer-v3: data layout from the owner's CE table (health component,
        // 16-bit item counts). Auto cheats first, guided searches after.
        // hooks-v1: FLiNG-style toggles. The AOT compiler calls our code at the
        // same instructions the owner's CE table hooks (found by byte pattern).
        // Kinds: 4 = hook toggle, 5 = game speed. Coins stay a manual search.
        cheats = new Cheat[]{
            new Cheat(-1, 4, "❤️ دم لا نهائي", "تشغيل وإطفاء بس. يشتغل أول ما اللعبة تفحص دم لارا.", LOCK_VALUE, 0).hook(0, 0f),
            new Cheat(-1, 4, "💥 دمج عالي x5", "كل ضربة على العدو تنقّص دمه 5 أضعاف.", LOCK_VALUE, 0).hook(5, 5f),
            new Cheat(-1, 4, "🔫 ذخيرة لا نهائية (999)", "عدد الأسهم والطلقات يبقى 999.", LOCK_VALUE, 0).hook(1, 0f),
            new Cheat(-1, 4, "🔁 بدون تعبئة", "مخزن السلاح ما يخلص.", LOCK_VALUE, 0).hook(4, 0f),
            new Cheat(-1, 4, "🪵 موارد لا نهائية (999)", "يشتغل لما اللعبة تقرا الموارد، مثلاً لما تفتح الحقيبة أو تصنع شي.", LOCK_VALUE, 0).hook(2, 0f),
            new Cheat(-1, 4, "⭐ نقاط مهارات (99)", "يشتغل لما تفتح شاشة المهارات.", LOCK_VALUE, 0).hook(3, 0f),
            new Cheat(-1, 5, "⚡ سرعة اللعب x2", "اللعبة كلها تمشي أسرع.", LOCK_VALUE, 0).hook(-1, 2.0f),
            new Cheat(-1, 5, "🐢 إبطاء اللعب x0.5", "اللعبة كلها تمشي أبطأ.", LOCK_VALUE, 0).hook(-1, 0.5f),
            new Cheat(5, 1, "💰 عملات (9999) · بحث يدوي",
                "اكتب عدد العملات ودوس «بحث». صرف أو اجمع، اكتب الجديد ودوس «تالي». «تفعيل» يخليها 9999.",
                LOCK_VALUE, 9999).word(),
        };
        build();
        setVisibility(GONE);
        ui.postDelayed(statusPoll, 1000);
    }

    private int dp(float v) { return Math.round(v * dens); }

    private GradientDrawable box(int fill, int stroke, float r) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(r));
        if (stroke != 0) d.setStroke(dp(1.5f), stroke);
        return d;
    }

    private Button btn(String t, View.OnClickListener l) {
        Button b = new Button(act);
        b.setText(t);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTextSize(13f);
        b.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        b.setBackground(box(Color.argb(230, 90, 14, 30), Color.rgb(255, 84, 104), 10));
        b.setPadding(dp(10), dp(4), dp(10), dp(4));
        b.setMinHeight(dp(36)); b.setMinimumHeight(dp(36));
        b.setMinWidth(0); b.setMinimumWidth(0);
        b.setOnClickListener(l);
        return b;
    }

    private TextView text(String t, float sp, int color, boolean bold) {
        TextView v = new TextView(act);
        v.setText(t);
        v.setTextSize(sp);
        v.setTextColor(color);
        if (bold) v.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        return v;
    }

    private void build() {
        setBackgroundColor(Color.argb(120, 0, 0, 0));
        setClickable(true); // the game behind does not get these touches
        LinearLayout panel = new LinearLayout(act);
        panel.setOrientation(LinearLayout.HORIZONTAL);
        panel.setBackground(box(Color.argb(235, 14, 8, 14), Color.rgb(214, 38, 58), 18));
        panel.setPadding(dp(12), dp(10), dp(12), dp(10));
        LayoutParams plp = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        plp.setMargins(dp(40), dp(16), dp(40), dp(16));
        addView(panel, plp);

        // left: title, number pad, engine report, close
        LinearLayout left = new LinearLayout(act);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setGravity(Gravity.CENTER_HORIZONTAL);
        panel.addView(left, new LinearLayout.LayoutParams(dp(230), ViewGroup.LayoutParams.MATCH_PARENT));
        TextView title = text("⚡ الترينر", 20f, Color.rgb(255, 214, 222), true);
        title.setShadowLayer(dp(6), 0, 0, Color.argb(200, 225, 30, 55));
        left.addView(title);
        numberView = text("الرقم: —", 18f, Color.WHITE, true);
        numberView.setGravity(Gravity.CENTER);
        numberView.setBackground(box(Color.argb(200, 30, 18, 26), Color.argb(160, 170, 40, 58), 8));
        numberView.setPadding(dp(8), dp(6), dp(8), dp(6));
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nlp.topMargin = dp(6); nlp.bottomMargin = dp(6);
        left.addView(numberView, nlp);
        String[][] keys = {{"1", "2", "3"}, {"4", "5", "6"}, {"7", "8", "9"}, {"⌫", "0", "مسح"}};
        for (String[] row : keys) {
            LinearLayout r = new LinearLayout(act);
            for (String k : row) {
                Button b = btn(k, v -> onKey(k));
                b.setBackground(box(Color.argb(220, 36, 22, 32), Color.argb(150, 170, 40, 58), 8));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(40), 1f);
                lp.setMargins(dp(2), dp(2), dp(2), dp(2));
                r.addView(b, lp);
            }
            left.addView(r, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        LinearLayout.LayoutParams wide = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42));
        wide.topMargin = dp(8);
        left.addView(btn("🧪 فحص المحرك", v -> runReport()), wide);
        LinearLayout.LayoutParams wide2 = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42));
        wide2.topMargin = dp(6);
        left.addView(btn("✕ إغلاق", v -> hide()), wide2);
        TextView soon = text("الغشّات تشتغل من داخل كود اللعبة مثل FLiNG.",
                11f, Color.rgb(200, 180, 190), false);
        soon.setPadding(0, dp(8), 0, 0);
        left.addView(soon);

        // right: cheat cards
        ScrollView sv = new ScrollView(act);
        LinearLayout.LayoutParams svlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        svlp.leftMargin = dp(12);
        panel.addView(sv, svlp);
        LinearLayout list = new LinearLayout(act);
        list.setOrientation(LinearLayout.VERTICAL);
        sv.addView(list);
        boolean ctOnly = act.getSharedPreferences(Launcher.PREFS, Context.MODE_PRIVATE).getBoolean(Launcher.PREF_CT_ONLY, true);
        // ctv-v2 (owner): with the new trainer on, only what the imported CT
        // holds is shown; the old fixed cards (speed, coins, built-in hooks) hide.
        boolean newTr = ctvMode();
        if (!newTr) for (Cheat c : cheats) if (!ctOnly || c.kind == 5) list.addView(card(c));   // ct-only-v1: table + speed only
        ctList = list;
        addCtSection(list);
        addCtvSection(list);
    }

    // ---- ct-ingame-v1 + ctv-v1: CT.ENGINE trainer ------------------------
    // The old trainer above is untouched. This section only appears when
    // «الترينر الجديد» is on; the in-game CT import button is always shown.
    private LinearLayout ctvBox;
    private TextView[] ctvVal = new TextView[0];
    private int[] ctvIdx = new int[0];
    private TextView scanStatus;
    private LinearLayout scanResults;
    private int scanType = 3;                 // ctv type: 3 = 4 Bytes, 2 = 2 Bytes, 5 = Float
    private static final int SCAN_SLOT = 7;
    private boolean ctvLoadedOnce;

    private boolean ctvMode() {
        return act.getSharedPreferences(Launcher.PREFS, Context.MODE_PRIVATE).getBoolean(Launcher.PREF_TRAINER_NEW, false);
    }
    private static int trTypeOf(int ctvType) { return ctvType == 5 ? T_FLOAT : ctvType == 2 ? T_WORD : T_INT; }

    private void addCtvSection(LinearLayout list) {
        LinearLayout imp = new LinearLayout(act);
        imp.setOrientation(LinearLayout.HORIZONTAL);
        addBtn(imp, "📂 استدعاء CT من هنا", v -> {
            if (act instanceof RottrActivity) ((RottrActivity) act).pickCtFromGame();
        });
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ilp.topMargin = dp(4); ilp.bottomMargin = dp(8);
        list.addView(imp, ilp);
        ctvBox = new LinearLayout(act);
        ctvBox.setOrientation(LinearLayout.VERTICAL);
        list.addView(ctvBox);
        rebuildCtv();
    }

    void reloadCtv() {
        if (!ctvMode()) { rebuildCtv(); return; }
        java.io.File f = Launcher.ctFile(act);
        if (f.exists()) {
            try { RottrActivity.nativeCtvLoad(f.getAbsolutePath()); } catch (Throwable t) { Log.e("ROTTRRecomp", "rotrx ctv-v1 load " + t); }
        }
        ctvLoadedOnce = true;
        rebuildCtv();
    }

    private void rebuildCtv() {
        if (ctvBox == null) return;
        ctvBox.removeAllViews();
        if (!ctvMode()) return;
        if (!ctvLoadedOnce) { reloadCtv(); return; }
        TextView hdr = text("🛠 الترينر الجديد (CT.ENGINE)", 17f, Color.rgb(255, 214, 222), true);
        hdr.setPadding(dp(4), dp(10), dp(4), dp(4));
        ctvBox.addView(hdr);
        LinearLayout tools = new LinearLayout(act);
        tools.setOrientation(LinearLayout.HORIZONTAL);
        addBtn(tools, "↩ استرجاع الكل", v -> {
            int n = RottrActivity.nativeCtvRestore();
            Toast.makeText(act, "انطفت كل التثبيتات ورجعت " + n + " قيمة لأصلها", Toast.LENGTH_SHORT).show();
            rebuildCtv();
        });
        addBtn(tools, "💾 تصدير CT", v -> exportCtv());
        ctvBox.addView(tools, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        int n;
        try { n = RottrActivity.nativeCtvCount(); } catch (Throwable t) { n = 0; }
        java.util.List<TextView> vals = new java.util.ArrayList<>();
        java.util.List<Integer> idx = new java.util.ArrayList<>();
        int values = 0;
        for (int i = 0; i < n; i++) {
            int type = RottrActivity.nativeCtvType(i);
            if (type == 8 || type == 9) continue;            // scripts live in the section above
            String name = RottrActivity.nativeCtvDesc(i);
            int depth = RottrActivity.nativeCtvDepth(i);
            if (type == 7) {
                TextView g = text("📁 " + name, 14f, Color.rgb(255, 190, 200), true);
                g.setPadding(dp(6 + 14 * depth), dp(6), dp(4), dp(2));
                g.setTextDirection(View.TEXT_DIRECTION_LTR);
                ctvBox.addView(g);
                continue;
            }
            values++;
            final int ix = i;
            LinearLayout card = new LinearLayout(act);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(box(Color.argb(170, 20, 16, 30), Color.argb(150, 120, 60, 170), 12));
            card.setPadding(dp(10), dp(6), dp(10), dp(6));
            String tname = type == 1 ? "Byte" : type == 2 ? "2 Bytes" : type == 3 ? "4 Bytes" : type == 4 ? "8 Bytes" : type == 5 ? "Float" : "Double";
            TextView t = text((RottrActivity.nativeCtvCustom(i) == 1 ? "🔎 " : "") + name + "  ·  " + tname, 14.5f, Color.WHITE, true);
            t.setTextDirection(View.TEXT_DIRECTION_LTR);
            card.addView(t);
            TextView val = text("القيمة: …", 13f, Color.rgb(200, 200, 220), true);
            card.addView(val);
            LinearLayout row = new LinearLayout(act);
            row.setOrientation(LinearLayout.HORIZONTAL);
            addBtn(row, "✏ اكتب", v -> {
                Double d = typed(); if (d == null) return;
                boolean ok = RottrActivity.nativeCtvWrite(ix, d);
                Toast.makeText(act, ok ? "✓ انكتبت " + fmt(d) : "ما انكتبت: العنوان مو جاهز", Toast.LENGTH_SHORT).show();
                refreshCtv();
            });
            addBtn(row, "📌 ثبّت", v -> {
                Double d = number.length() == 0 ? currentValue(ix) : typed();
                if (d == null) { Toast.makeText(act, "العنوان مو جاهز بعد", Toast.LENGTH_SHORT).show(); return; }
                boolean ok = RottrActivity.nativeCtvFreeze(ix, true, d);
                Log.i("ROTTRRecomp", "rotrx ctv-v1 freeze " + ix + " ok=" + ok);
                refreshCtv();
            });
            addBtn(row, "⏹", v -> { RottrActivity.nativeCtvFreeze(ix, false, 0); refreshCtv(); });
            card.addView(row);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(6);
            lp.leftMargin = dp(14 * depth);
            ctvBox.addView(card, lp);
            vals.add(val); idx.add(i);
        }
        if (values == 0) {
            TextView e = text("الجدول ما بيه عناوين أو مؤشرات (بس سكربتات). استخدم البحث تحت حتى تلكى قيمة وتضيفها.", 12f, Color.rgb(200, 180, 190), false);
            e.setPadding(dp(4), dp(4), dp(4), dp(6));
            ctvBox.addView(e);
        }
        ctvVal = vals.toArray(new TextView[0]);
        ctvIdx = new int[idx.size()];
        for (int k = 0; k < ctvIdx.length; k++) ctvIdx[k] = idx.get(k);
        addScanner();
        refreshCtv();
    }

    private static String fmt(double d) {
        return d == Math.rint(d) && Math.abs(d) < 1e15 ? String.valueOf((long) d) : String.valueOf((float) d);
    }
    private Double currentValue(int i) {
        String r = RottrActivity.nativeCtvRead(i);
        if (r == null || !r.startsWith("1 ")) return null;
        try { return Double.parseDouble(r.split(" ")[1]); } catch (Exception e) { return null; }
    }

    private void refreshCtv() {
        for (int k = 0; k < ctvVal.length; k++) {
            int i = ctvIdx[k];
            String r;
            try { r = RottrActivity.nativeCtvRead(i); } catch (Throwable t) { return; }
            double[] fz = RottrActivity.nativeCtvFrozen(i);
            String s;
            if (r != null && r.startsWith("1 ")) {
                String[] p = r.split(" ");
                double d = Double.parseDouble(p[1]);
                s = "القيمة: " + fmt(d) + "   @" + p[2];
                ctvVal[k].setTextColor(fz[0] == 1 ? Color.rgb(120, 235, 150) : Color.rgb(200, 200, 220));
            } else {
                s = "⏳ " + (r == null ? "" : r.substring(Math.min(2, r.length())));
                ctvVal[k].setTextColor(Color.rgb(255, 200, 120));
            }
            if (fz[0] == 1) s += "  📌 " + fmt(fz[1]);
            ctvVal[k].setText(s);
        }
    }

    private void addScanner() {
        TextView h = text("🔎 بحث الذاكرة", 15f, Color.rgb(255, 214, 222), true);
        h.setPadding(dp(4), dp(10), dp(4), dp(2));
        ctvBox.addView(h);
        LinearLayout types = new LinearLayout(act);
        types.setOrientation(LinearLayout.HORIZONTAL);
        final Button[] tb = new Button[3];
        int[] tv = {3, 2, 5};
        String[] tn = {"4 Bytes", "2 Bytes", "Float"};
        for (int k = 0; k < 3; k++) {
            final int kk = k;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(36), 1f);
            lp.setMargins(dp(2), 0, dp(2), 0);
            tb[k] = btn(tn[k], v -> { scanType = tv[kk]; for (int j = 0; j < 3; j++) tb[j].setAlpha(tv[j] == scanType ? 1f : 0.45f); });
            tb[k].setAlpha(tv[k] == scanType ? 1f : 0.45f);
            types.addView(tb[k], lp);
        }
        ctvBox.addView(types);
        LinearLayout r1 = new LinearLayout(act);
        r1.setOrientation(LinearLayout.HORIZONTAL);
        addBtn(r1, "بحث جديد", v -> scan(-1));
        addBtn(r1, "= الرقم", v -> scan(CMP_EXACT));
        ctvBox.addView(r1);
        LinearLayout r2 = new LinearLayout(act);
        r2.setOrientation(LinearLayout.HORIZONTAL);
        addBtn(r2, "زادت", v -> scan(CMP_INC));
        addBtn(r2, "نقصت", v -> scan(CMP_DEC));
        addBtn(r2, "تغيّرت", v -> scan(4));
        addBtn(r2, "نفسها", v -> scan(CMP_SAME));
        LinearLayout.LayoutParams r2lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        r2lp.topMargin = dp(4);
        ctvBox.addView(r2, r2lp);
        scanStatus = text("اكتب الرقم بالأزرار ودوس «بحث جديد». بعدين غيّره باللعبة ودوس تالي.", 12f, Color.rgb(200, 180, 190), false);
        scanStatus.setPadding(dp(4), dp(4), dp(4), dp(4));
        ctvBox.addView(scanStatus);
        scanResults = new LinearLayout(act);
        scanResults.setOrientation(LinearLayout.VERTICAL);
        ctvBox.addView(scanResults);
    }

    private boolean scanBusy;
    private void scan(int cmp) {
        if (scanBusy) return;
        Double v = (cmp == -1 || cmp == CMP_EXACT) ? typed() : Double.valueOf(0);
        if (v == null) return;
        scanBusy = true;
        scanStatus.setText("⏳ دا أدور…");
        final int type = trTypeOf(scanType);
        new Thread(() -> {
            long n;
            try {
                n = cmp == -1 ? RottrActivity.nativeTrFirstExact(SCAN_SLOT, type, v) : RottrActivity.nativeTrNext(SCAN_SLOT, cmp, v);
            } catch (Throwable t) { n = -99; }
            final long res = n;
            final double[] rs = res > 0 && res <= 200 ? RottrActivity.nativeTrResults(SCAN_SLOT, 40) : new double[0];
            ui.post(() -> { scanBusy = false; showScan(res, rs); });
        }, "rotrx-ctv-scan").start();
    }

    private void showScan(long n, double[] rs) {
        scanResults.removeAllViews();
        if (n < 0) { scanStatus.setText("صار خطأ (" + n + ")، سوّ «بحث جديد»"); return; }
        scanStatus.setText(n + " نتيجة" + (n > 200 ? "، كمّل تالي حتى تقل عن 200" : ""));
        for (int k = 0; k + 1 < rs.length; k += 2) {
            final long addr = (long) rs[k];
            final double val = rs[k + 1];
            LinearLayout row = new LinearLayout(act);
            row.setOrientation(LinearLayout.HORIZONTAL);
            TextView t = text(String.format(java.util.Locale.US, "%X  =  %s", addr, fmt(val)), 12.5f, Color.WHITE, false);
            t.setTextDirection(View.TEXT_DIRECTION_LTR);
            row.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            Button add = btn("+", v -> {
                int i = RottrActivity.nativeCtvAdd(addr, scanType, String.format(java.util.Locale.US, "بحث %X", addr));
                Toast.makeText(act, i >= 0 ? "✓ انضاف للقائمة" : "ما انضاف", Toast.LENGTH_SHORT).show();
                rebuildCtv();
            });
            row.addView(add, new LinearLayout.LayoutParams(dp(48), dp(34)));
            scanResults.addView(row);
        }
    }

    private void exportCtv() {
        new Thread(() -> {
            String msg;
            try {
                java.io.File tmp = new java.io.File(act.getCacheDir(), "rotrx_export.CT");
                int n = RottrActivity.nativeCtvExport(tmp.getAbsolutePath());
                if (n < 0) throw new java.io.IOException("write failed");
                String name = "RoTrx_" + new java.text.SimpleDateFormat("yyyyMMdd_HHmm", java.util.Locale.US).format(new java.util.Date()) + ".CT";
                android.content.ContentValues cv = new android.content.ContentValues();
                cv.put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name);
                cv.put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream");
                cv.put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS);
                android.net.Uri uri = act.getContentResolver().insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                if (uri == null) throw new java.io.IOException("no Downloads");
                try (java.io.OutputStream os = act.getContentResolver().openOutputStream(uri);
                     java.io.InputStream in = new java.io.FileInputStream(tmp)) {
                    byte[] b = new byte[16384]; int r;
                    while ((r = in.read(b)) > 0) os.write(b, 0, r);
                }
                msg = "✓ انحفظ " + n + " عنصر بالتنزيلات: " + name;
            } catch (Exception e) { msg = "ما انحفظ: " + e.getMessage(); }
            final String m = msg;
            ui.post(() -> Toast.makeText(act, m, Toast.LENGTH_LONG).show());
        }, "rotrx-ctv-export").start();
    }

    private View card(Cheat c) {
        LinearLayout card = new LinearLayout(act);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(box(Color.argb(170, 24, 14, 22), Color.argb(150, 170, 40, 58), 12));
        card.setPadding(dp(10), dp(8), dp(10), dp(8));
        card.addView(text(c.title, 16f, Color.WHITE, true));
        TextView help = text(c.help, 11.5f, Color.rgb(215, 195, 205), false);
        help.setPadding(0, dp(2), 0, dp(4));
        card.addView(help);
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        if (c.kind == 4 || c.kind == 5) {
            addBtn(row, "▶ تشغيل", v -> hookOn(c));
            addBtn(row, "⏹ إيقاف", v -> hookOff(c));
            card.addView(row);
            c.status = text(c.kind == 5 || hookFound(c) ? "الحالة: مو مفعّل" : "الحالة: ⚠ هالغشّة ما انلكت بنسختك من اللعبة",
                    12.5f, Color.rgb(170, 160, 170), true);
            c.status.setPadding(0, dp(4), 0, 0);
            card.addView(c.status);
            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            hlp.bottomMargin = dp(8);
            card.setLayoutParams(hlp);
            return card;
        }
        if (c.kind == 2 || c.kind == 3) {
            addBtn(row, "▶ تشغيل", v -> autoOn(c));
            addBtn(row, "⏹ إيقاف", v -> autoOff(c));
            card.addView(row);
            c.status = text("الحالة: مو مفعّل", 12.5f, Color.rgb(170, 160, 170), true);
            c.status.setPadding(0, dp(4), 0, 0);
            card.addView(c.status);
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            alp.bottomMargin = dp(8);
            card.setLayoutParams(alp);
            return card;
        }
        if (c.kind == 0) {
            addBtn(row, "بدء", v -> startUnknown(c));
            addBtn(row, "نقص", v -> next(c, CMP_DEC));
            addBtn(row, "ما تغير", v -> next(c, CMP_SAME));
            addBtn(row, "زاد", v -> next(c, CMP_INC));
        } else {
            addBtn(row, "بحث", v -> firstExact(c));
            addBtn(row, "تالي", v -> next(c, CMP_EXACT));
        }
        addBtn(row, "✅ تفعيل", v -> lock(c));
        addBtn(row, "⏹ إيقاف", v -> unlock(c));
        card.addView(row);
        c.status = text("الحالة: مو مفعّل", 12.5f, Color.rgb(170, 160, 170), true);
        c.status.setPadding(0, dp(4), 0, 0);
        card.addView(c.status);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        card.setLayoutParams(lp);
        return card;
    }

    // ---- ct-v1: one toggle per script of the imported .CT table ----
    private TextView[] ctStatus = new TextView[0];
    private boolean[] ctOn = new boolean[0];
    private LinearLayout ctList;
    private final java.util.List<View> ctViews = new java.util.ArrayList<>();
    private boolean ctRestored;
    private static final String PREF_CT_ENABLED = "rotrx_ct_enabled_v1";

    /** ct-v2: the table is read while the game boots, which can be after the
     *  panel was built; rebuild the section when the script count changes and
     *  turn back on the scripts the owner left on last time. */
    private void syncCt() {
        int n;
        try { n = RottrActivity.nativeCtCount(); } catch (Throwable t) { return; }
        if (ctList != null && n != ctStatus.length) {
            for (View v : ctViews) ctList.removeView(v);
            ctViews.clear();
            addCtSection(ctList);
        }
        if (!ctRestored && n > 0) {
            ctRestored = true;
            java.util.Set<String> on = act.getSharedPreferences(Launcher.PREFS, Context.MODE_PRIVATE)
                    .getStringSet(PREF_CT_ENABLED, java.util.Collections.emptySet());
            for (int i = 0; i < n; i++) {
                String name = RottrActivity.nativeCtName(i);
                if (on.contains(name)) { RottrActivity.nativeCtEnable(i, 1); ctOn[i] = true; }
            }
            Log.i("ROTTRRecomp", "rotrx ct-v2 restored " + on.size() + " script(s)");
        }
    }

    private void rememberCt(int i, boolean on) {
        android.content.SharedPreferences p = act.getSharedPreferences(Launcher.PREFS, Context.MODE_PRIVATE);
        java.util.Set<String> set = new java.util.HashSet<>(p.getStringSet(PREF_CT_ENABLED, java.util.Collections.emptySet()));
        String name = RottrActivity.nativeCtName(i);
        if (on) set.add(name); else set.remove(name);
        p.edit().putStringSet(PREF_CT_ENABLED, set).apply();
    }

    private void addCtSection(LinearLayout list) {
        int n;
        try { n = RottrActivity.nativeCtCount(); } catch (Throwable t) { n = 0; }
        TextView hdr = text(n > 0 ? "📜 من جدول CT (" + n + ")" : "📜 جدول CT: ما مستورد. دوس «📂 استدعاء CT من هنا» تحت.",
                n > 0 ? 17f : 12f, Color.rgb(255, 214, 222), true);
        hdr.setPadding(dp(4), dp(10), dp(4), dp(6));
        list.addView(hdr);
        ctViews.add(hdr);
        ctStatus = new TextView[n];
        ctOn = new boolean[n];
        for (int i = 0; i < n; i++) {
            final int idx = i;
            String name, why;
            try { name = RottrActivity.nativeCtName(i); why = RottrActivity.nativeCtWhy(i); } catch (Throwable t) { continue; }
            LinearLayout card = new LinearLayout(act);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(box(Color.argb(170, 24, 14, 22), Color.argb(150, 170, 40, 58), 12));
            card.setPadding(dp(10), dp(8), dp(10), dp(8));
            TextView t = text(name, 15f, Color.WHITE, true);
            t.setTextDirection(View.TEXT_DIRECTION_LTR);
            card.addView(t);
            LinearLayout row = new LinearLayout(act);
            row.setOrientation(LinearLayout.HORIZONTAL);
            boolean usable = why == null || why.isEmpty();
            addBtn(row, "▶ تشغيل", v -> {
                RottrActivity.nativeCtEnable(idx, 1); ctOn[idx] = true; rememberCt(idx, true);
                Log.i("ROTTRRecomp", "rotrx ct-v1 on " + idx);
                refreshCt();
            });
            addBtn(row, "⏹ إيقاف", v -> {
                RottrActivity.nativeCtEnable(idx, 0); ctOn[idx] = false; rememberCt(idx, false);
                refreshCt();
            });
            if (usable) card.addView(row);
            // ct-lock-v1 / ct-dmg-v1: godmode-like scripts (an object register,
            // "god" in the name) get "Lara only" and the damage multiplier
            long[] ext;
            try { ext = RottrActivity.nativeCtExtra(i); } catch (Throwable ignoredExt) { ext = null; }
            if (usable && !ctvMode() && ext != null && ext[0] == 1 && (name.toLowerCase(java.util.Locale.ROOT).contains("god") || name.toLowerCase(java.util.Locale.ROOT).contains("health"))) {
                LinearLayout row2 = new LinearLayout(act);
                row2.setOrientation(LinearLayout.HORIZONTAL);
                addBtn(row2, "🎯 للارا بس", v -> {
                    RottrActivity.nativeCtLock(idx, 1);
                    Log.i("ROTTRRecomp", "rotrx ct-lock-v1 learn " + idx);
                    Toast.makeText(act, "اختياري: لارا تتعرف تلقائي. هذا بس إذا تريد تقفل يدوي وانت بعيد عن الأعداء", Toast.LENGTH_LONG).show();
                    refreshCt();
                });
                addBtn(row2, "💥 دمج x5", v -> {
                    RottrActivity.nativeCtDamage(idx, 1, 5f);
                    Log.i("ROTTRRecomp", "rotrx ct-dmg-v1 on " + idx);
                    refreshCt();
                });
                addBtn(row2, "⏹ الدمج", v -> { RottrActivity.nativeCtDamage(idx, 0, 5f); refreshCt(); });
                LinearLayout.LayoutParams r2 = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                r2.topMargin = dp(6);
                card.addView(row2, r2);
            }
            ctStatus[i] = text(usable ? "الحالة: مو مفعّل" : "⚠ ما ينفع هنا: " + why, 12.5f,
                    usable ? Color.rgb(170, 160, 170) : Color.rgb(255, 160, 120), true);
            ctStatus[i].setPadding(0, dp(4), 0, 0);
            card.addView(ctStatus[i]);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(8);
            list.addView(card, lp);
            ctViews.add(card);
        }
    }

    private void refreshCt() {
        for (int i = 0; i < ctStatus.length; i++) {
            if (ctStatus[i] == null) continue;
            long[] st;
            try { st = RottrActivity.nativeCtStatus(i); } catch (Throwable t) { return; }
            if (st == null || st[0] == 0) continue;
            if (st[1] == 0) {
                long[] ex0 = null;
                try { ex0 = RottrActivity.nativeCtExtra(i); } catch (Throwable ignored) { }
                String t0 = "الحالة: مو مفعّل";
                if (ex0 != null && ex0[3] == 1) t0 += " · 💥 x5: " + ex0[4] + " ضربة";
                ctStatus[i].setText(t0); ctStatus[i].setTextColor(Color.rgb(170, 160, 170)); continue;
            }
            String s = st[2] == 0 ? "⏳ شغّال، ينتظر اللعبة توصل لهالجزء"
                    : "✅ شغّال · اللعبة مرّت " + st[2] + " مرة · كتب " + st[3];
            if (st[4] > 0) s += " · ⚠ توقف " + st[4];
            long[] ex = null;
            try { ex = RottrActivity.nativeCtExtra(i); } catch (Throwable ignored) { }
            if (ex != null && ex[0] == 1) {
                if (ex[1] == 1) s += "\n🎯 دا يتعرف على لارا…";
                else if (ex[1] == 2) s += "\n🎯 للارا بس ✓";
                else if (ex.length > 5 && ex[5] == 1) s += "\n🎯 لارا تلقائي ✓ (" + ex[6] + " شخصية شافها)";
                else if (ex[1] == 3) s += "\n🎯 شاف أكثر من شخصية (" + ex[2] + ")، ابتعد عن الأعداء وأعد";
                if (ex[3] == 1) s += " · 💥 x5: " + ex[4] + " ضربة";
            }
            ctStatus[i].setText(s);
            ctStatus[i].setTextColor(st[2] == 0 ? Color.rgb(255, 210, 120) : Color.rgb(120, 235, 150));
        }
    }

    private void addBtn(LinearLayout row, String t, View.OnClickListener l) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(38), 1f);
        lp.setMargins(dp(2), 0, dp(2), 0);
        row.addView(btn(t, l), lp);
    }

    private void onKey(String k) {
        if ("⌫".equals(k)) { if (number.length() > 0) number.setLength(number.length() - 1); }
        else if ("مسح".equals(k)) number.setLength(0);
        else if (number.length() < 9) number.append(k);
        numberView.setText(number.length() == 0 ? "الرقم: —" : "الرقم: " + number);
    }

    private Double typed() {
        if (number.length() == 0) {
            Toast.makeText(act, "اكتب الرقم أول بالأزرار", Toast.LENGTH_SHORT).show();
            return null;
        }
        return Double.parseDouble(number.toString());
    }

    private void setStatus(Cheat c, String s, int color) {
        c.status.setText("الحالة: " + s);
        c.status.setTextColor(color);
    }

    private void work(Cheat c, String busyText, java.util.function.LongSupplier job, java.util.function.LongConsumer done) {
        if (c.busy) return;
        c.busy = true;
        setStatus(c, "⏳ " + busyText, Color.rgb(255, 210, 120));
        new Thread(() -> {
            long r;
            try { r = job.getAsLong(); } catch (Throwable t) { Log.e("ROTTRRecomp", "rotrx trainer-v1 " + t); r = -99; }
            final long res = r;
            ui.post(() -> { c.busy = false; done.accept(res); });
        }, "rotrx-trainer").start();
    }

    private void showCount(Cheat c, long n) {
        if (n < 0) { setStatus(c, "صار خطأ (" + n + ")، دوس «بحث» أو «بدء» من جديد", Color.rgb(255, 120, 120)); return; }
        if (n == 0) { setStatus(c, "0 نتيجة: الرقم غلط أو تغيّر، ابدأ من جديد", Color.rgb(255, 120, 120)); return; }
        setStatus(c, n + " نتيجة" + (n <= 64 ? "، تكدر تفعّل هسه" : "، كمّل حتى تقل"),
                n <= 64 ? Color.rgb(140, 230, 160) : Color.rgb(230, 220, 230));
    }

    private void startUnknown(Cheat c) {
        RottrActivity.nativeTrUnlock(c.slot);
        work(c, "دا آخذ صورة للذاكرة…", () -> RottrActivity.nativeTrSnapshot(c.slot),
                n -> setStatus(c, n > 0 ? "جاهز (" + (n >> 20) + " MB)، هسه انضرب ودوس «نقص»" : "فشل (" + n + ")",
                        n > 0 ? Color.rgb(230, 220, 230) : Color.rgb(255, 120, 120)));
    }

    private void firstExact(Cheat c) {
        Double v = typed();
        if (v == null) return;
        RottrActivity.nativeTrUnlock(c.slot);
        work(c, "دا أدور على " + v.longValue() + "…", () -> RottrActivity.nativeTrFirstExact(c.slot, c.type, v), n -> showCount(c, n));
    }

    private void next(Cheat c, int cmp) {
        Double v = cmp == CMP_EXACT ? typed() : Double.valueOf(0);
        if (v == null) return;
        work(c, "دا أفلتر…", () -> RottrActivity.nativeTrNext(c.slot, cmp, v), n -> showCount(c, n));
    }

    private void lock(Cheat c) {
        double value = c.lockValue;
        if (c.lockMode == LOCK_VALUE && value < 0) { Double t = typed(); if (t == null) return; value = t; }
        final double v = value;
        work(c, "دا أفعّل…", () -> RottrActivity.nativeTrLock(c.slot, c.lockMode, v), n -> {
            if (n == -3) {
                setStatus(c, "النتائج بعدها كثيرة أو صفر، كمّل الفلترة لحد ما تقل عن 64", Color.rgb(255, 160, 120));
                return;
            }
            c.locked = n > 0;
            if (n > 0 && c.walkItems) {
                int added = RottrActivity.nativeTrItemsWalk(c.slot, (int) v);
                Log.i("ROTTRRecomp", "rotrx trainer-v3 items walk added=" + added);
            }
            refreshStatus(c);
            Log.i("ROTTRRecomp", "rotrx trainer-v1 lock slot=" + c.slot + " n=" + n);
        });
    }

    private void unlock(Cheat c) {
        RottrActivity.nativeTrUnlock(c.slot);
        c.locked = false;
        setStatus(c, "مو مفعّل", Color.rgb(170, 160, 170));
    }

    private boolean hookFound(Cheat c) {
        try { return (RottrActivity.nativeHooksFound() & (1 << c.hookId)) != 0; } catch (Throwable t) { return false; }
    }

    private void hookOn(Cheat c) {
        if (c.kind == 5) {
            // one speed at a time: switching speeds turns the other card off
            for (Cheat o : cheats) if (o != c && o.kind == 5 && o.locked) { o.locked = false; setStatus(o, "مو مفعّل", Color.rgb(170, 160, 170)); }
            RottrActivity.nativeSetTimeScale(c.param);
            c.locked = true;
            setStatus(c, "✅ شغّال (x" + c.param + ")", Color.rgb(120, 235, 150));
            Log.i("ROTTRRecomp", "rotrx speed-v1 scale=" + c.param);
            return;
        }
        if (!hookFound(c)) {
            setStatus(c, "⚠ ما انلكت بنسختك من اللعبة، دوس 🧪 ودزلي التقرير", Color.rgb(255, 160, 120));
            return;
        }
        RottrActivity.nativeHookEnable(c.hookId, 1, c.param);
        c.locked = true;
        Log.i("ROTTRRecomp", "rotrx hooks-v1 on id=" + c.hookId);
        refreshStatus(c);
    }

    private void hookOff(Cheat c) {
        if (c.kind == 5) RottrActivity.nativeSetTimeScale(1.0f);
        else RottrActivity.nativeHookEnable(c.hookId, 0, c.param);
        c.locked = false;
        setStatus(c, "مو مفعّل", Color.rgb(170, 160, 170));
    }

    private void autoOn(Cheat c) {
        work(c, c.kind == 2 ? "دا أدور على لارا…" : "دا أدور على الأعداء…",
                () -> c.kind == 2 ? RottrActivity.nativeTrGod(1) : RottrActivity.nativeTrDamage(1, 5f),
                n -> {
                    if (n == -1) { setStatus(c, "❌ نسخة اللعبة غير مطابقة للجدول، دزلي التقرير", Color.rgb(255, 120, 120)); return; }
                    if (n == -2) {
                        setStatus(c, "⚠ لكيت نتائج مو مؤكدة، ما فعّلته حتى ما تطفى اللعبة. دوس 🧪 ودزلي التقرير", Color.rgb(255, 160, 120));
                        return;
                    }
                    c.locked = true;
                    Log.i("ROTTRRecomp", "rotrx trainer-v3 auto kind=" + c.kind + " n=" + n);
                    refreshStatus(c);
                });
    }

    private void autoOff(Cheat c) {
        if (c.kind == 2) RottrActivity.nativeTrGod(0); else RottrActivity.nativeTrDamage(0, 0f);
        c.locked = false;
        setStatus(c, "مو مفعّل", Color.rgb(170, 160, 170));
    }

    private void refreshStatus(Cheat c) {
        if (!c.locked || c.busy) return;
        if (c.kind == 5) return;
        if (c.kind == 4) {
            long[] h;
            try { h = RottrActivity.nativeHookStatus(c.hookId); } catch (Throwable t) { return; }
            if (h == null) return;
            if (h[1] == 0) setStatus(c, "⏳ شغّال، ينتظر اللعبة توصل لهالجزء", Color.rgb(255, 210, 120));
            else setStatus(c, "✅ شغّال · اللعبة مرّت " + h[1] + " مرة · غيّر " + h[2], Color.rgb(120, 235, 150));
            return;
        }
        if (c.kind == 2 || c.kind == 3) {
            long[] h;
            try { h = RottrActivity.nativeTrHpStatus(); } catch (Throwable t) { return; }
            if (h == null) return;
            if (c.kind == 2) {
                // trainer-v5: h[3] > 0 confirmed Lara, < 0 = candidates waiting for a hit
                if (h[3] > 0) setStatus(c, "✅ لكه لارا · رجّع الدم " + h[4] + " مرة", Color.rgb(120, 235, 150));
                else if (h[3] < 0) setStatus(c, "⏳ جاهز، انضرب مرة وحدة حتى يتأكد من لارا (" + (-h[3]) + " احتمال)", Color.rgb(255, 210, 120));
                else setStatus(c, "⏳ بعده ما لكه شي، امشي شوية بالمرحلة", Color.rgb(255, 210, 120));
            } else {
                long enemies = h[2] - Math.abs(h[3]);
                if (enemies <= 0) setStatus(c, "⏳ شغّال، ماكو أعداء قريبين هسه", Color.rgb(255, 210, 120));
                else setStatus(c, "✅ " + enemies + " عدو · ضاعف " + h[5] + " ضربة", Color.rgb(120, 235, 150));
            }
            return;
        }
        long[] st;
        try { st = RottrActivity.nativeTrStatus(c.slot); } catch (Throwable t) { return; }
        if (st == null || st[0] == 0) { c.locked = false; setStatus(c, "مو مفعّل", Color.rgb(170, 160, 170)); return; }
        String s = "✅ شغّال على " + st[0] + " عنوان · رجّعها " + st[1] + " مرة";
        if (st[2] > 0) s += " · ⚠ فشل " + st[2];
        setStatus(c, s, st[2] > 0 && st[1] == 0 ? Color.rgb(255, 160, 120) : Color.rgb(120, 235, 150));
    }

    private void runReport() {
        Toast.makeText(act, "🧪 دا أفحص…", Toast.LENGTH_SHORT).show();
        String[] names = new String[8];
        for (Cheat ch : cheats) if (ch.slot >= 0 && ch.slot < 8) names[ch.slot] = ch.title;
        new Thread(() -> {
            String r;
            try { r = RottrActivity.nativeTrReport(names); } catch (Throwable t) { r = "report failed: " + t; }
            StringBuilder hk = new StringBuilder("hooks-v1 found=0x");
            try {
                hk.append(Integer.toHexString(RottrActivity.nativeHooksFound()));
                String[] hn = {"god", "ammo", "items", "skill", "reload", "damage"};
                for (int id = 0; id < hn.length; id++) {
                    long[] h = RottrActivity.nativeHookStatus(id);
                    hk.append("\n  ").append(hn[id]).append(" found=").append(h[0]).append(" hits=").append(h[1]).append(" writes=").append(h[2]);
                }
            } catch (Throwable t) { hk.append(" error ").append(t); }
            try { hk.append("\n").append(RottrActivity.nativeSitesReport()); } catch (Throwable t) { hk.append("\nsites error ").append(t); }
            try {
                int cn = RottrActivity.nativeCtCount();
                hk.append("\nct-v1 scripts=").append(cn);
                for (int i = 0; i < cn; i++) {
                    long[] st = RottrActivity.nativeCtStatus(i);
                    hk.append("\n  [").append(i).append("] ").append(RottrActivity.nativeCtName(i))
                      .append(" ok=").append(st[0]).append(" on=").append(st[1]).append(" hits=").append(st[2])
                      .append(" writes=").append(st[3]).append(" faults=").append(st[4]);
                    long[] ex = RottrActivity.nativeCtExtra(i);
                    if (ex != null && ex.length > 6 && ex[0] == 1)
                        hk.append(" lock=").append(ex[1]).append(" learn=").append(ex[2]).append(" auto=").append(ex[5])
                          .append(" seen=").append(ex[6]).append(" dmg=").append(ex[3]).append(" dmghits=").append(ex[4]);
                    String why = RottrActivity.nativeCtWhy(i);
                    if (why != null && !why.isEmpty()) hk.append(" (").append(why).append(")");
                }
            } catch (Throwable t) { hk.append(" ct error ").append(t); }
            r = "RoTr.x " + BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")\n" + hk + "\n" + r;
            final String rep = r;
            ui.post(() -> showReport(rep));
        }, "rotrx-report").start();
    }

    private void showReport(String rep) {
        TextView tv = new TextView(act);
        tv.setText(rep);
        tv.setTextSize(10f);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextIsSelectable(true);
        tv.setPadding(dp(12), dp(8), dp(12), dp(8));
        ScrollView sv = new ScrollView(act);
        sv.addView(tv);
        new android.app.AlertDialog.Builder(act)
                .setTitle("🧪 فحص المحرك")
                .setView(sv)
                .setPositiveButton("نسخ", (d, w) -> {
                    ClipboardManager cm = (ClipboardManager) act.getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("RoTr.x report", rep));
                    Toast.makeText(act, "انتسخ، دزه بالمحادثة", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("إغلاق", null)
                .show();
    }

    void show() {
        setVisibility(VISIBLE); bringToFrontZ();
        // hooks-v1 fix (rotrx.15): the panel is built before the exe is scanned,
        // so idle hook cards re-read "found" every time the panel opens
        for (Cheat c : cheats) {
            if (c.kind == 4 && !c.locked && c.status != null) {
                boolean f = hookFound(c);
                setStatus(c, f ? "مو مفعّل" : "⚠ هالغشّة ما انلكت بنسختك من اللعبة",
                        f ? Color.rgb(170, 160, 170) : Color.rgb(255, 160, 120));
            }
            refreshStatus(c);
        }
        syncCt();
        refreshCt();
        if (ctvMode() && !ctvLoadedOnce) reloadCtv(); else refreshCtv();
    }
    void hide() { setVisibility(GONE); }
    boolean isOpen() { return getVisibility() == VISIBLE; }
    private void bringToFrontZ() { setTranslationZ(dp(30)); }
}
