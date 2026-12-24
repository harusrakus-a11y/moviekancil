package my.kancil.movie;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.*;
import android.util.LruCache;
import android.view.*;
import android.view.animation.DecelerateInterpolator;
import android.widget.*;
import org.json.*;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;

public class Main extends Activity {
    static final String SERVER = "http://43.156.120.217:8090";
    static final int ORANGE = 0xFFFF8A00, PINK = 0xFFFF2D6F;

    static class Movie {
        String id, title, cat, url;
        boolean web;
        int year, ep, season;
        List<Movie> eps; // isi kalau drama
    }

    final ExecutorService pool = Executors.newFixedThreadPool(4);
    final List<Movie> movies = new ArrayList<>();
    final LruCache<String, Bitmap> posters = new LruCache<String, Bitmap>(16 * 1024 * 1024) {
        @Override protected int sizeOf(String k, Bitmap v) { return v.getByteCount(); }
    };
    LinearLayout list, chips;
    ScrollView scroll;
    TextView title, status;
    EditText search;
    int selected = -1; // -1 semua, 0 tanpa tahun
    String cat = ""; // kosong = semua kategori
    LinearLayout catChips;
    Dialog sheet;
    Badge badge;
    Movie openDrama;
    int openSeason; // 0 = pilih sendiri
    SharedPreferences saved;

    int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    /* Latar belakang: bulatan warna yang bergerak perlahan */
    static class Aurora extends View {
        final int[] colors = {0x66FF8A00, 0x55FF2D6F, 0x554B3BFF, 0x3300C2FF};
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        RadialGradient[] glow;
        float radius;

        Aurora(Context c) { super(c); }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            radius = Math.max(w, 1) * 0.85f;
            glow = new RadialGradient[colors.length];
            for (int i = 0; i < colors.length; i++)
                glow[i] = new RadialGradient(0, 0, radius, colors[i], colors[i] & 0x00FFFFFF, Shader.TileMode.CLAMP);
        }

        @Override protected void onDraw(Canvas c) {
            c.drawColor(0xFF08080E);
            double t = SystemClock.uptimeMillis() / 5000.0;
            for (int i = 0; i < glow.length; i++) {
                float x = (float) (getWidth() * (0.5 + 0.45 * Math.sin(t * (0.6 + i * 0.17) + i * 1.9)));
                float y = (float) (getHeight() * (0.15 + i * 0.24 + 0.12 * Math.cos(t * (0.5 + i * 0.13) + i)));
                c.save();
                c.translate(x, y);
                paint.setShader(glow[i]);
                c.drawCircle(0, 0, radius, paint);
                c.restore();
            }
            postInvalidateDelayed(33);
        }
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        saved = getSharedPreferences("tonton", MODE_PRIVATE);
        L.load(this);
        getWindow().setStatusBarColor(0xFF08080E);
        getWindow().setNavigationBarColor(0xFF08080E);

        FrameLayout frame = new FrameLayout(this);
        frame.addView(new Aurora(this), new FrameLayout.LayoutParams(-1, -1));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setFitsSystemWindows(true);
        frame.addView(root, new FrameLayout.LayoutParams(-1, -1));

        badge = new Badge(this);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-2, -2);
        bp.setMargins(dp(9), dp(6), dp(9), 0);
        root.addView(badge, bp);

        LinearLayout bar = new LinearLayout(this);
        bar.setPadding(dp(16), dp(4), dp(16), dp(10));
        bar.setGravity(Gravity.CENTER_VERTICAL);
        title = text("MovieKancil", 26, Color.WHITE);
        title.setTypeface(Typeface.create("sans-serif-black", Typeface.NORMAL));
        title.getPaint().setShader(new LinearGradient(0, 0, dp(200), 0, ORANGE, PINK, Shader.TileMode.CLAMP));
        bar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        final TextView reload = text("\u21BB", 22, Color.WHITE);
        reload.setGravity(Gravity.CENTER);
        reload.setBackground(round(0x33FFFFFF, 21));
        reload.setOnClickListener(v -> {
            ObjectAnimator.ofFloat(reload, "rotation", 0f, 360f).setDuration(600).start();
            posters.evictAll();
            load();
        });
        press(reload);
        TextView langButton = text(L.CODES[L.lang], 13, Color.WHITE);
        langButton.setTypeface(Typeface.DEFAULT_BOLD);
        langButton.setGravity(Gravity.CENTER);
        langButton.setBackground(round(0x33FFFFFF, 21));
        langButton.setOnClickListener(v -> chooseLanguage());
        press(langButton);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(42), dp(42));
        lp.rightMargin = dp(10);
        bar.addView(langButton, lp);
        bar.addView(reload, new LinearLayout.LayoutParams(dp(42), dp(42)));
        root.addView(bar);

        search = new EditText(this);
        search.setHint("\uD83D\uDD0D  " + L.t("Cari tajuk...", "Cari judul...", "Search title..."));
        search.setHintTextColor(0xFFAAAAB8);
        search.setTextColor(Color.WHITE);
        search.setTextSize(15);
        search.setSingleLine(true);
        search.setBackground(round(0x26FFFFFF, 24));
        search.setPadding(dp(18), dp(12), dp(18), dp(12));
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int c, int d) {}
            public void onTextChanged(CharSequence s, int a, int c, int d) {}
            public void afterTextChanged(Editable e) { show(); }
        });
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, -2);
        sp.setMargins(dp(14), 0, dp(14), dp(10));
        root.addView(search, sp);

        chips = new LinearLayout(this);
        chips.setPadding(dp(10), 0, dp(10), dp(4));
        HorizontalScrollView chipScroll = new HorizontalScrollView(this);
        chipScroll.setHorizontalScrollBarEnabled(false);
        chipScroll.addView(chips);
        root.addView(chipScroll);

        catChips = new LinearLayout(this);
        catChips.setPadding(dp(10), dp(4), dp(10), dp(4));
        HorizontalScrollView catScroll = new HorizontalScrollView(this);
        catScroll.setHorizontalScrollBarEnabled(false);
        catScroll.addView(catChips);
        root.addView(catScroll);

        status = text("", 15, 0xFFCCCCD8);
        status.setGravity(Gravity.CENTER);
        status.setPadding(0, dp(8), 0, 0);
        root.addView(status, new LinearLayout.LayoutParams(-1, -2));

        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, 0, 0, dp(32));
        scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(list);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(frame);
        load();
        if (!saved.contains("lang")) chooseLanguage(); // kali pertama buka apps
    }

    void chooseLanguage() {
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setCustomTitle(languageTitle())
                .setSingleChoiceItems(L.NAMES, L.lang, (d, which) -> {
                    L.save(this, which);
                    d.dismiss();
                    recreate();
                })
                .show();
    }

    View languageTitle() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(10), dp(10), dp(10), 0);
        box.addView(new Badge(this), new LinearLayout.LayoutParams(-2, -2));
        TextView t = text("Bahasa / Language", 19, Color.WHITE);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(dp(14), dp(10), dp(14), dp(4));
        box.addView(t);
        return box;
    }

    TextView text(String s, int size, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        return t;
    }

    GradientDrawable round(int color, int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radius));
        return g;
    }

    GradientDrawable accent(int radius) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{ORANGE, PINK});
        g.setCornerRadius(dp(radius));
        return g;
    }

    /* Kesan tekan: kecil sikit, lepas tu kembali */
    void press(View view) {
        view.setOnTouchListener((v, e) -> {
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) v.animate().scaleX(0.94f).scaleY(0.94f).setDuration(120).start();
            else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL)
                v.animate().scaleX(1f).scaleY(1f).setDuration(180).start();
            return false;
        });
    }

    void enter(View v, int order) {
        v.setAlpha(0f);
        v.setTranslationY(dp(30));
        v.animate().alpha(1f).translationY(0).setStartDelay(Math.min(order, 8) * 70L)
                .setDuration(420).setInterpolator(new DecelerateInterpolator()).start();
    }

    byte[] get(String path) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(SERVER + path).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(30000);
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            return out.toByteArray();
        } finally {
            c.disconnect();
        }
    }

    void load() {
        status.setVisibility(View.VISIBLE);
        status.setText(L.t("Memuatkan...", "Memuat...", "Loading..."));
        pool.execute(() -> {
            try {
                JSONObject o = new JSONObject(new String(get("/api/movies"), "UTF-8"));
                JSONArray a = o.getJSONArray("movies");
                List<Movie> fresh = new ArrayList<>();
                for (int i = a.length() - 1; i >= 0; i--) {
                    JSONObject j = a.getJSONObject(i);
                    Movie m = new Movie();
                    m.id = j.getString("id");
                    m.title = j.getString("title");
                    m.year = j.optInt("year", 0);
                    m.cat = j.optString("cat", "");
                    m.ep = j.optInt("ep", 0);
                    m.season = j.optInt("season", 1);
                    m.url = j.optString("url", "");
                    m.web = j.optBoolean("web", false);
                    fresh.add(m);
                }
                List<Movie> grouped = group(fresh);
                String name = o.getString("name");
                String who = o.optString("dev", "");
                boolean open = o.getBoolean("open");
                runOnUiThread(() -> {
                    title.setText(name);
                    movies.clear();
                    movies.addAll(grouped);
                    selected = -1;
                    cat = "";
                    badge.setName(who);
                    buildChips();
                    show();
                    if (!open) {
                        status.setVisibility(View.VISIBLE);
                        status.setText(L.t("Apps ditutup sekejap.", "Aplikasi ditutup sementara.", "App is temporarily closed."));
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    status.setVisibility(View.VISIBLE);
                    status.setText(L.t("Tak dapat sambung server. Tekan", "Tidak bisa terhubung ke server. Tekan", "Cannot reach the server. Tap") + " \u21BB");
                });
            }
        });
    }

    /* Kumpul episod ikut nama drama */
    static List<Movie> group(List<Movie> all) {
        List<Movie> out = new ArrayList<>();
        Map<String, List<Movie>> dramas = new LinkedHashMap<>();
        for (Movie m : all) {
            if (m.ep == 0) {
                out.add(m);
                continue;
            }
            String key = m.title.toLowerCase();
            List<Movie> eps = dramas.get(key);
            if (eps == null) {
                eps = new ArrayList<>();
                dramas.put(key, eps);
                out.add(m); // tempat duduk drama = episod paling baru diupload
            }
            eps.add(m);
        }
        for (int i = 0; i < out.size(); i++) {
            Movie m = out.get(i);
            if (m.ep == 0) continue;
            List<Movie> eps = dramas.get(m.title.toLowerCase());
            Collections.sort(eps, (x, y) -> x.season != y.season ? x.season - y.season : x.ep - y.ep);
            eps.get(0).eps = eps;
            out.set(i, eps.get(0));
        }
        return out;
    }

    boolean started(Movie m) {
        if (m.eps == null) return saved.getInt("pos_" + m.id, 0) > 0;
        for (Movie e : m.eps) if (saved.getInt("pos_" + e.id, 0) > 0) return true;
        return false;
    }

    /* Tahun terbaru dulu, yang tanpa tahun (0) paling bawah */
    List<Integer> years() {
        TreeSet<Integer> set = new TreeSet<>(Collections.reverseOrder());
        for (Movie m : movies) set.add(m.year);
        return new ArrayList<>(set);
    }

    String yearName(int y) { return y == 0 ? L.t("Lain-lain", "Lainnya", "Others") : String.valueOf(y); }

    TextView chip(String s, boolean on, Runnable pick) {
        TextView c = text(s, 13, Color.WHITE);
        c.setTypeface(Typeface.DEFAULT_BOLD);
        c.setPadding(dp(16), dp(7), dp(16), dp(7));
        c.setBackground(on ? accent(20) : round(0x22FFFFFF, 20));
        c.setOnClickListener(v -> {
            pick.run();
            buildChips();
            show();
        });
        press(c);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
        p.setMargins(dp(4), 0, dp(4), 0);
        c.setLayoutParams(p);
        return c;
    }

    void buildChips() {
        chips.removeAllViews();
        catChips.removeAllViews();
        if (movies.isEmpty()) return;
        TreeSet<String> cats = new TreeSet<>();
        for (Movie m : movies) if (!m.cat.isEmpty()) cats.add(m.cat);
        if (!cats.isEmpty()) {
            catChips.addView(chip(L.t("Semua jenis", "Semua genre", "All genres"), cat.isEmpty(), () -> cat = ""));
            for (final String s : cats) catChips.addView(chip(s, cat.equals(s), () -> cat = s));
        }
        List<Integer> all = years();
        all.add(0, -1);
        for (final int y : all)
            chips.addView(chip(y == -1 ? L.t("Semua", "Semua", "All") : yearName(y), y == selected, () -> selected = y));
    }

    void show() {
        list.removeAllViews();
        scroll.scrollTo(0, 0);
        String q = search.getText().toString().trim().toLowerCase();
        List<Movie> found = new ArrayList<>();
        for (Movie m : movies)
            if (m.title.toLowerCase().contains(q) && (selected == -1 || m.year == selected)
                    && (cat.isEmpty() || m.cat.equals(cat))) found.add(m);
        status.setText(L.t("Tiada video.", "Tidak ada video.", "No videos."));
        status.setVisibility(found.isEmpty() ? View.VISIBLE : View.GONE);
        if (found.isEmpty()) return;

        int order = 0;
        if (q.isEmpty() && selected == -1 && cat.isEmpty()) {
            View hero = hero(found.get(0));
            list.addView(hero);
            enter(hero, order++);
            List<Movie> resume = new ArrayList<>();
            for (Movie m : found) if (started(m)) resume.add(m);
            if (!resume.isEmpty()) {
                list.addView(label(L.t("Sambung tonton", "Lanjutkan menonton", "Continue watching")));
                list.addView(row(resume));
            }
            for (int y : years()) {
                List<Movie> group = new ArrayList<>();
                for (Movie m : found) if (m.year == y) group.add(m);
                View head = label(yearName(y));
                list.addView(head);
                enter(head, order);
                View h = row(group);
                list.addView(h);
                enter(h, order++);
            }
        } else {
            list.addView(label(selected != -1 ? yearName(selected) : cat.isEmpty() ? L.t("Carian", "Pencarian", "Search") : cat));
            LinearLayout row = null;
            for (int i = 0; i < found.size(); i++) {
                if (i % 2 == 0) {
                    row = new LinearLayout(this);
                    row.setPadding(dp(10), 0, dp(10), 0);
                    list.addView(row);
                    enter(row, order++);
                }
                row.addView(card(found.get(i), dp(108)), new LinearLayout.LayoutParams(0, -2, 1));
            }
            if (found.size() % 2 == 1)
                row.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        }
    }

    View row(List<Movie> group) {
        LinearLayout r = new LinearLayout(this);
        r.setPadding(dp(10), 0, dp(10), 0);
        for (Movie m : group)
            r.addView(card(m, dp(105)), new LinearLayout.LayoutParams(dp(172), -2));
        HorizontalScrollView h = new HorizontalScrollView(this);
        h.setHorizontalScrollBarEnabled(false);
        h.addView(r);
        return h;
    }

    /* Bila balik dari player, kemas kini "Sambung tonton" */
    @Override protected void onResume() {
        super.onResume();
        if (!movies.isEmpty()) show();
        if (openDrama != null) episodes(openDrama);
    }

    View label(String s) {
        LinearLayout l = new LinearLayout(this);
        l.setGravity(Gravity.CENTER_VERTICAL);
        l.setPadding(dp(14), dp(16), dp(14), dp(6));
        View mark = new View(this);
        mark.setBackground(accent(3));
        l.addView(mark, new LinearLayout.LayoutParams(dp(5), dp(20)));
        TextView t = text(s, 19, Color.WHITE);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(dp(10), 0, 0, 0);
        l.addView(t);
        return l;
    }

    ImageView poster(Movie m) {
        ImageView img = new ImageView(this);
        img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        final String id = m.id;
        Bitmap cached = posters.get(id);
        if (cached != null) {
            img.setImageBitmap(cached);
            return img;
        }
        pool.execute(() -> {
            try {
                byte[] d = get("/p/" + id);
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(d, 0, d.length, o);
                o.inSampleSize = 1;
                while (o.outWidth / o.inSampleSize > 1000) o.inSampleSize *= 2;
                o.inJustDecodeBounds = false;
                Bitmap bmp = BitmapFactory.decodeByteArray(d, 0, d.length, o);
                if (bmp == null) return;
                posters.put(id, bmp);
                runOnUiThread(() -> {
                    img.setAlpha(0f);
                    img.setImageBitmap(bmp);
                    img.animate().alpha(1f).setDuration(400).start();
                });
            } catch (Exception ignored) {}
        });
        return img;
    }

    void play(Movie m) {
        if (m.web) startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(m.url)));
        else if (m.eps != null) {
            openSeason = 0;
            episodes(m);
        }
        else watch(Collections.singletonList(m), 0);
    }

    void watch(List<Movie> queue, int index) {
        String[] ids = new String[queue.size()], names = new String[queue.size()], urls = new String[queue.size()];
        for (int i = 0; i < ids.length; i++) {
            Movie m = queue.get(i);
            ids[i] = m.id;
            urls[i] = m.url.isEmpty() ? SERVER + "/v/" + m.id : m.url;
            names[i] = m.ep == 0 ? m.title : m.title + " - S" + m.season + " " + L.t("Episod", "Episode", "Episode") + " " + m.ep;
        }
        startActivity(new Intent(this, Player.class)
                .putExtra("ids", ids).putExtra("names", names).putExtra("urls", urls).putExtra("index", index));
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
    }

    /* Senarai episod, naik dari bawah */
    void episodes(Movie drama) {
        if (sheet != null) sheet.dismiss();
        openDrama = drama;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(14), dp(10), dp(14), dp(24));
        box.addView(new Badge(this), new LinearLayout.LayoutParams(-2, -2));
        box.addView(label(drama.title));
        TreeSet<Integer> seasons = new TreeSet<>();
        for (Movie e : drama.eps) seasons.add(e.season);
        if (!seasons.contains(openSeason)) {
            openSeason = seasons.first();
            for (Movie e : drama.eps)
                if (saved.getInt("pos_" + e.id, 0) > 0) openSeason = e.season;
        }
        if (seasons.size() > 1) {
            LinearLayout tabs = new LinearLayout(this);
            tabs.setPadding(0, dp(6), 0, dp(4));
            for (final int s : seasons) {
                TextView c = text(L.t("Musim", "Musim", "Season") + " " + s, 14, Color.WHITE);
                c.setTypeface(Typeface.DEFAULT_BOLD);
                c.setPadding(dp(18), dp(9), dp(18), dp(9));
                c.setBackground(s == openSeason ? accent(20) : round(0x22FFFFFF, 20));
                c.setOnClickListener(v -> {
                    openSeason = s;
                    episodes(drama);
                });
                press(c);
                LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-2, -2);
                cp.rightMargin = dp(8);
                tabs.addView(c, cp);
            }
            HorizontalScrollView bar = new HorizontalScrollView(this);
            bar.setHorizontalScrollBarEnabled(false);
            bar.addView(tabs);
            box.addView(bar);
        }
        int shown = 0;
        for (int i = 0; i < drama.eps.size(); i++) {
            final int index = i;
            Movie e = drama.eps.get(i);
            if (e.season != openSeason) continue;
            int pos = saved.getInt("pos_" + e.id, 0);
            String note = pos > 0 ? "   \u2022 " + L.t("sambung", "lanjutkan", "resume") : saved.getBoolean("done_" + e.id, false) ? "   ✓" : "";
            TextView r = text("\u25B6   " + L.t("Episod", "Episode", "Episode") + " " + e.ep + note, 16, Color.WHITE);
            r.setPadding(dp(18), dp(15), dp(18), dp(15));
            r.setBackground(pos > 0 ? accent(14) : round(0x22FFFFFF, 14));
            r.setOnClickListener(v -> watch(drama.eps, index));
            press(r);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
            p.topMargin = dp(8);
            box.addView(r, p);
            enter(r, shown++);
        }
        ScrollView s = new ScrollView(this);
        s.addView(box);
        s.setBackgroundColor(0xFF12121A);
        sheet = new Dialog(this, android.R.style.Theme_Material_NoActionBar);
        sheet.setContentView(s);
        sheet.setOnCancelListener(d -> openDrama = null);
        sheet.getWindow().getAttributes().windowAnimations = android.R.style.Animation_InputMethod;
        sheet.show();
    }

    View hero(Movie m) {
        FrameLayout box = new FrameLayout(this);
        box.setBackground(round(0xFF1C1C28, 20));
        box.setClipToOutline(true);

        ImageView img = poster(m);
        FrameLayout inner = new FrameLayout(this);
        inner.addView(img, new FrameLayout.LayoutParams(-1, -1));
        box.addView(inner, new FrameLayout.LayoutParams(-1, -1));
        ValueAnimator zoom = ValueAnimator.ofFloat(1f, 1.12f);
        zoom.setDuration(9000);
        zoom.setRepeatCount(ValueAnimator.INFINITE);
        zoom.setRepeatMode(ValueAnimator.REVERSE);
        zoom.addUpdateListener(a -> {
            float s = (Float) a.getAnimatedValue();
            inner.setScaleX(s);
            inner.setScaleY(s);
        });
        inner.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            public void onViewAttachedToWindow(View v) { zoom.start(); }
            public void onViewDetachedFromWindow(View v) { zoom.cancel(); }
        });

        View shade = new View(this);
        shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP,
                new int[]{0xF0000000, 0x55000000, 0x00000000}));
        box.addView(shade, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setPadding(dp(16), dp(16), dp(16), dp(16));
        TextView name = text(m.title, 22, Color.WHITE);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        info.addView(name);
        info.addView(text(L.t("Terbaru", "Terbaru", "Latest") + (m.year == 0 ? "" : " \u2022 " + m.year), 13, 0xFFDDDDE5));
        TextView go = text("\u25B6  " + L.t("Tonton", "Tonton", "Watch"), 15, Color.WHITE);
        go.setTypeface(Typeface.DEFAULT_BOLD);
        go.setBackground(accent(22));
        go.setPadding(dp(24), dp(10), dp(24), dp(10));
        LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(-2, -2);
        gp.topMargin = dp(10);
        info.addView(go, gp);
        box.addView(info, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

        box.setOnClickListener(v -> play(m));
        press(box);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, dp(240));
        p.setMargins(dp(14), dp(6), dp(14), 0);
        box.setLayoutParams(p);
        return box;
    }

    View card(Movie m, int height) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(5), dp(5), dp(5), dp(8));
        FrameLayout pic = new FrameLayout(this);
        pic.setBackground(round(0x33FFFFFF, 14));
        pic.setClipToOutline(true);
        pic.addView(poster(m), new FrameLayout.LayoutParams(-1, -1));
        int pos = m.eps != null ? 0 : saved.getInt("pos_" + m.id, 0), dur = saved.getInt("dur_" + m.id, 0);
        if (pos > 0 && dur > 0) {
            ProgressBar p = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            p.setMax(dur);
            p.setProgress(pos);
            p.setProgressTintList(ColorStateList.valueOf(ORANGE));
            pic.addView(p, new FrameLayout.LayoutParams(-1, dp(8), Gravity.BOTTOM));
        }
        box.addView(pic, new LinearLayout.LayoutParams(-1, height));
        TextView t = text(m.title, 13, Color.WHITE);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setPadding(dp(4), dp(6), dp(4), 0);
        box.addView(t);
        if (m.eps != null) {
            TextView n = text(m.eps.size() + " " + L.t("episod", "episode", "episodes"), 12, ORANGE);
            n.setPadding(dp(4), 0, dp(4), 0);
            box.addView(n);
        }
        box.setOnClickListener(v -> play(m));
        press(box);
        return box;
    }
}
