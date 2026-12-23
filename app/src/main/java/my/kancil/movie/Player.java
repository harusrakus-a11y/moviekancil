package my.kancil.movie;

import android.app.Activity;
import android.net.Uri;
import android.os.Bundle;
import android.view.*;
import android.widget.*;

public class Player extends Activity {
    VideoView video;
    int position;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF000000);
        video = new VideoView(this);
        ProgressBar wait = new ProgressBar(this);
        root.addView(video, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        root.addView(wait, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        setContentView(root);
        MediaController controls = new MediaController(this);
        controls.setAnchorView(video);
        video.setMediaController(controls);
        video.setOnPreparedListener(p -> { wait.setVisibility(View.GONE); video.start(); });
        video.setOnErrorListener((p, x, y) -> {
            wait.setVisibility(View.GONE);
            Toast.makeText(this, "Video tak dapat dimainkan.", Toast.LENGTH_LONG).show();
            finish();
            return true;
        });
        if (b != null) position = b.getInt("pos");
        video.setVideoURI(Uri.parse(getIntent().getStringExtra("url")));
    }

    @Override protected void onPause() { super.onPause(); position = video.getCurrentPosition(); video.pause(); }
    @Override protected void onResume() { super.onResume(); if (position > 0) video.seekTo(position); }
    @Override protected void onSaveInstanceState(Bundle b) { super.onSaveInstanceState(b); b.putInt("pos", position); }
}
