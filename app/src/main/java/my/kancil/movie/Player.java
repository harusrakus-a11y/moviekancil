package my.kancil.movie;

import android.app.Activity;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.*;
import android.widget.*;

public class Player extends Activity {
    VideoView video;
    SeekBar seek;
    TextView time, playButton;
    FrameLayout controls;
    ProgressBar wait;
    SharedPreferences saved;
    String id;
    String[] ids, names;
    int index;
    int position, duration;
    boolean ready, dragging;
    final Handler handler = new Handler(Looper.getMainLooper());
    final Runnable hide = () -> fade(false);
    final Runnable tick = new Runnable() {
        public void run() {
            if (ready) {
                if (!dragging) seek.setProgress(video.getCurrentPosition());
                time.setText(clock(seek.getProgress()) + " / " + clock(duration));
                playButton.setText(video.isPlaying() ? "\u275A\u275A" : "\u25B6");
            }
            handler.postDelayed(this, 500);
        }
    };

    int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    static String clock(int ms) {
        int s = ms / 1000;
        if (s >= 3600) return String.format("%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60);
        return String.format("%02d:%02d", s / 60, s % 60);
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        saved = getSharedPreferences("tonton", MODE_PRIVATE);
        L.load(this);
        ids = getIntent().getStringArrayExtra("ids");
        names = getIntent().getStringArrayExtra("names");
        index = getIntent().getIntExtra("index", 0);
        id = ids[index];
        position = b != null ? b.getInt("pos") : saved.getInt("pos_" + id, 0);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF000000);
        video = new VideoView(this);
        root.addView(video, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));

        final GestureDetector taps = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { return true; }
            @Override public boolean onSingleTapConfirmed(MotionEvent e) {
                fade(controls.getVisibility() != View.VISIBLE);
                return true;
            }
            @Override public boolean onDoubleTap(MotionEvent e) {
                boolean right = e.getX() > controls.getWidth() / 2f;
                jump(right ? 10000 : -10000);
                Toast.makeText(Player.this, right ? "+10s" : "-10s", Toast.LENGTH_SHORT).show();
                return true;
            }
        });
        View touch = new View(this);
        touch.setOnTouchListener((v, e) -> taps.onTouchEvent(e));
        root.addView(touch, new FrameLayout.LayoutParams(-1, -1));

        controls = new FrameLayout(this);
        TextView name = label(names[index], 18);
        name.setPadding(dp(8), dp(4), dp(8), 0);
        name.setShadowLayer(8, 0, 0, Color.BLACK);
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.VERTICAL);
        head.setPadding(dp(16), dp(10), dp(16), 0);
        head.addView(new Badge(this), new LinearLayout.LayoutParams(-2, -2));
        head.addView(name);
        controls.addView(head, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.LEFT));

        LinearLayout middle = new LinearLayout(this);
        middle.setGravity(Gravity.CENTER);
        TextView back = button("-10", 18, 60);
        back.setOnClickListener(v -> jump(-10000));
        playButton = button("\u275A\u275A", 24, 76);
        playButton.setOnClickListener(v -> {
            if (video.isPlaying()) video.pause(); else video.start();
            fade(true);
        });
        TextView next = button("+10", 18, 60);
        next.setOnClickListener(v -> jump(10000));
        middle.addView(back);
        middle.addView(playButton);
        middle.addView(next);
        controls.addView(middle, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));

        LinearLayout bottom = new LinearLayout(this);
        bottom.setGravity(Gravity.CENTER_VERTICAL);
        bottom.setPadding(dp(20), dp(12), dp(20), dp(20));
        bottom.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP,
                new int[]{0xDD000000, 0x00000000}));
        time = label("00:00 / 00:00", 13);
        seek = new SeekBar(this);
        seek.setProgressTintList(ColorStateList.valueOf(Main.ORANGE));
        seek.setThumbTintList(ColorStateList.valueOf(Main.ORANGE));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean user) {}
            public void onStartTrackingTouch(SeekBar s) { dragging = true; handler.removeCallbacks(hide); }
            public void onStopTrackingTouch(SeekBar s) {
                dragging = false;
                video.seekTo(s.getProgress());
                fade(true);
            }
        });
        bottom.addView(seek, new LinearLayout.LayoutParams(0, -2, 1));
        bottom.addView(time);
        controls.addView(bottom, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        root.addView(controls, new FrameLayout.LayoutParams(-1, -1));

        wait = new ProgressBar(this);
        root.addView(wait, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        setContentView(root);

        video.setOnPreparedListener(p -> {
            ready = true;
            duration = video.getDuration();
            seek.setMax(duration);
            wait.setVisibility(View.GONE);
            if (position > 0) video.seekTo(position);
            video.start();
            fade(true);
        });
        video.setOnCompletionListener(p -> {
            ready = false;
            saved.edit().remove("pos_" + id).remove("dur_" + id).putBoolean("done_" + id, true).apply();
            // drama: terus ke episod seterusnya
            if (index + 1 < ids.length) startActivity(getIntent().putExtra("index", index + 1));
            finish();
        });
        video.setOnErrorListener((p, x, y) -> {
            ready = false;
            wait.setVisibility(View.GONE);
            Toast.makeText(this, L.t("Video tak dapat dimainkan.", "Video tidak bisa diputar.", "This video cannot be played."), Toast.LENGTH_LONG).show();
            finish();
            return true;
        });
        video.setVideoURI(Uri.parse(getIntent().getStringArrayExtra("urls")[index]));
        handler.post(tick);
    }

    TextView label(String s, int size) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(Color.WHITE);
        return t;
    }

    TextView button(String s, int size, int box) {
        TextView t = label(s, size);
        t.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(0x88000000);
        t.setBackground(g);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(box), dp(box));
        p.setMargins(dp(22), 0, dp(22), 0);
        t.setLayoutParams(p);
        return t;
    }

    void jump(int ms) {
        if (!ready) return;
        int to = Math.max(0, Math.min(duration, video.getCurrentPosition() + ms));
        video.seekTo(to);
        seek.setProgress(to);
        if (controls.getVisibility() == View.VISIBLE) fade(true);
    }

    void fade(boolean show) {
        handler.removeCallbacks(hide);
        controls.animate().cancel();
        if (show) {
            controls.setVisibility(View.VISIBLE);
            controls.animate().alpha(1f).setDuration(200).withEndAction(null).start();
            handler.postDelayed(hide, 3500);
        } else {
            controls.animate().alpha(0f).setDuration(300)
                    .withEndAction(() -> controls.setVisibility(View.GONE)).start();
        }
    }

    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus) getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    @Override protected void onPause() {
        super.onPause();
        if (!ready) return;
        position = video.getCurrentPosition();
        video.pause();
        // simpan hanya kalau dah tonton > 10 saat dan belum sampai hujung
        if (position > 10000 && position < duration * 0.95)
            saved.edit().putInt("pos_" + id, position).putInt("dur_" + id, duration).apply();
        else
            saved.edit().remove("pos_" + id).remove("dur_" + id).apply();
    }

    @Override protected void onResume() {
        super.onResume();
        if (ready && position > 0) video.seekTo(position);
    }

    @Override protected void onSaveInstanceState(Bundle b) { super.onSaveInstanceState(b); b.putInt("pos", position); }

    @Override protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
