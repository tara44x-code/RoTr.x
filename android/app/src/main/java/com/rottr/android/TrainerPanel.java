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
        TextView status; boolean busy, locked;
        Cheat(int slot, int kind, String title, String help, int lockMode, double lockValue) {
            this.slot = slot; this.kind = kind; this.title = title; this.help = help;
            this.lockMode = lockMode; this.lockValue = lockValue;
        }
        Cheat word() { type = T_WORD; return this; }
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
            if (getVisibility() == VISIBLE) for (Cheat c : cheats) refreshStatus(c);
            ui.postDelayed(this, 1000);
        }
    };

    TrainerPanel(Activity a) {
        super(a);
        act = a;
        dens = a.getResources().getDisplayMetrics().density;
        // trainer-v3: data layout from the owner's CE table (health component,
        // 16-bit item counts). Auto cheats first, guided searches after.
        cheats = new Cheat[]{
            new Cheat(6, 2, "❤️ دم لا نهائي (تلقائي)",
                "دوس «تشغيل» وانت باللعب (مو بالقائمة)، وبعدين انضرب مرة وحدة: يتأكد منها إنها لارا ومن هناك يرجّع دمها كامل وحده.",
                LOCK_VALUE, 0),
            new Cheat(7, 3, "💥 دمج عالي x5 (تلقائي)",
                "دوس «تشغيل» وبعدين قاتل. كل ضربة على العدو تنقّص دمه 5 أضعاف. يحدّث الأعداء وحده كل كم ثانية.",
                LOCK_VALUE, 0),
            new Cheat(1, 1, "🔫 ذخيرة (999)",
                "اكتب عدد الأسهم أو الطلقات اللي يبين ودوس «بحث». ارمي وحدة واكتب العدد الجديد ودوس «تالي». "
                + "لما يصير «تكدر تفعّل» دوس «تفعيل».",
                LOCK_VALUE, 999).word(),
            new Cheat(2, 1, "🪵 كل الموارد (999)",
                "افتح الحقيبة، اكتب عدد مورد واحد (مثلاً الخشب) ودوس «بحث». اجمع أو اصرف منه، اكتب العدد الجديد ودوس «تالي». "
                + "«تفعيل» يخليه 999 ويدور على باقي الموارد اللي بنفس القائمة ويخليها 999 هم.",
                LOCK_VALUE, 999).word().items(),
            new Cheat(3, 1, "⭐ نقاط المهارات (99)",
                "من شاشة المهارات اكتب عدد النقاط ودوس «بحث». لما يتغير العدد اكتب الجديد ودوس «تالي». «تفعيل» يخليها 99.",
                LOCK_VALUE, 99),
            new Cheat(5, 1, "💰 عملات (9999)",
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
        TextView soon = text("⚡ السرعة و🐢 الإبطاء: بالمرحلة الجاية.",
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
        for (Cheat c : cheats) list.addView(card(c));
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
            r = "RoTr.x " + BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")\n" + r;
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

    void show() { setVisibility(VISIBLE); bringToFrontZ(); for (Cheat c : cheats) refreshStatus(c); }
    void hide() { setVisibility(GONE); }
    boolean isOpen() { return getVisibility() == VISIBLE; }
    private void bringToFrontZ() { setTranslationZ(dp(30)); }
}
