package my.kancil.movie;

import android.app.Activity;
import android.content.Intent;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.*;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;

public class Main extends Activity {
    static final String SERVER = "http://43.156.120.217:8090";
    final ExecutorService pool = Executors.newFixedThreadPool(4);
    final List<String[]> movies = new ArrayList<>();
    LinearLayout list;
    TextView title, status;
    EditText search;

    int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF0B0B0F);
        root.setFitsSystemWindows(true);

        LinearLayout bar = new LinearLayout(this);
        bar.setPadding(dp(16), dp(12), dp(16), dp(8));
        bar.setGravity(Gravity.CENTER_VERTICAL);
        title = text("MovieKancil", 24, 0xFFFF8A00);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        bar.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        TextView reload = text("\u21BB", 26, Color.WHITE);
        reload.setPadding(dp(12), 0, dp(4), 0);
        reload.setOnClickListener(v -> load());
        bar.addView(reload);
        root.addView(bar);

        search = new EditText(this);
        search.setHint("Cari tajuk...");
        search.setHintTextColor(0xFF888888);
        search.setTextColor(Color.WHITE);
        search.setSingleLine(true);
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int c, int d) {}
            public void onTextChanged(CharSequence s, int a, int c, int d) {}
            public void afterTextChanged(Editable e) { show(); }
        });
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, -2);
        sp.setMargins(dp(12), 0, dp(12), dp(4));
        root.addView(search, sp);

        status = text("", 15, 0xFFAAAAAA);
        status.setGravity(Gravity.CENTER);
        root.addView(status);

        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(8), dp(4), dp(8), dp(24));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(list);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
        load();
    }

    TextView text(String s, int size, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        return t;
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
        status.setText("Memuatkan...");
        pool.execute(() -> {
            try {
                JSONObject o = new JSONObject(new String(get("/api/movies"), "UTF-8"));
                JSONArray a = o.getJSONArray("movies");
                List<String[]> fresh = new ArrayList<>();
                for (int i = a.length() - 1; i >= 0; i--) {
                    JSONObject m = a.getJSONObject(i);
                    fresh.add(new String[]{m.getString("id"), m.getString("title")});
                }
                String name = o.getString("name");
                boolean open = o.getBoolean("open");
                runOnUiThread(() -> {
                    title.setText(name);
                    movies.clear();
                    movies.addAll(fresh);
                    show();
                    if (!open) status.setText("Apps ditutup sekejap.");
                });
            } catch (Exception e) {
                runOnUiThread(() -> status.setText("Tak dapat sambung server. Tekan \u21BB"));
            }
        });
    }

    void show() {
        list.removeAllViews();
        String q = search.getText().toString().trim().toLowerCase();
        List<String[]> found = new ArrayList<>();
        for (String[] m : movies) if (m[1].toLowerCase().contains(q)) found.add(m);
        status.setText(found.isEmpty() ? "Tiada video." : "");
        if (found.isEmpty()) return;
        int i = 0;
        if (q.isEmpty()) {
            list.addView(label("Terbaru"));
            list.addView(card(found.get(0), dp(210)), new LinearLayout.LayoutParams(-1, -2));
            i = 1;
            if (found.size() > 1) list.addView(label("Lagi untuk ditonton"));
        }
        LinearLayout row = null;
        for (int n = 0; i < found.size(); i++, n++) {
            if (n % 2 == 0) {
                row = new LinearLayout(this);
                list.addView(row);
            }
            row.addView(card(found.get(i), dp(110)), new LinearLayout.LayoutParams(0, -2, 1));
            if (i == found.size() - 1 && n % 2 == 0)
                row.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        }
    }

    TextView label(String s) {
        TextView t = text(s, 18, Color.WHITE);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(dp(4), dp(12), 0, dp(4));
        return t;
    }

    View card(String[] m, int height) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(4), dp(4), dp(4), dp(8));
        ImageView img = new ImageView(this);
        img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF23232B);
        bg.setCornerRadius(dp(10));
        img.setBackground(bg);
        img.setClipToOutline(true);
        box.addView(img, new LinearLayout.LayoutParams(-1, height));
        TextView t = text(m[1], 14, Color.WHITE);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setPadding(dp(2), dp(4), 0, 0);
        box.addView(t);
        box.setOnClickListener(v -> startActivity(new Intent(this, Player.class).putExtra("url", SERVER + "/v/" + m[0])));
        pool.execute(() -> {
            try {
                byte[] d = get("/p/" + m[0]);
                Bitmap bmp = BitmapFactory.decodeByteArray(d, 0, d.length);
                runOnUiThread(() -> img.setImageBitmap(bmp));
            } catch (Exception ignored) {}
        });
        return box;
    }
}
