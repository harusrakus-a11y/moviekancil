package my.kancil.movie;

import android.content.Context;
import android.graphics.*;
import android.os.SystemClock;
import android.view.View;

/* Lencana developer (atas kiri): bingkai pelangi bergerak, mahkota emas, kilauan */
class Badge extends View {
    static final int[] NEON = {0xFFFFD54A, 0xFFFF8A00, 0xFFFF2D6F, 0xFF8B5CFF, 0xFF00C2FF, 0xFFFFD54A};
    final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    final Matrix move = new Matrix();
    final RectF box = new RectF();
    final Path crown = new Path();
    final float d;
    final LinearGradient neon;
    String name;

    Badge(Context c) {
        super(c);
        d = c.getResources().getDisplayMetrics().density;
        neon = new LinearGradient(0, 0, 220 * d, 40 * d, NEON, null, Shader.TileMode.REPEAT);
        name = saved(c);
    }

    static String saved(Context c) {
        return c.getSharedPreferences("tonton", 0).getString("dev", "Shazrin Amri");
    }

    void setName(String s) {
        if (s.isEmpty()) return;
        name = s;
        getContext().getSharedPreferences("tonton", 0).edit().putString("dev", s).apply();
        requestLayout();
        invalidate();
    }

    void nameStyle() {
        paint.setTypeface(Typeface.create("sans-serif-black", Typeface.ITALIC));
        paint.setTextSize(17 * d);
        paint.setLetterSpacing(0.02f);
    }

    void titleStyle() {
        paint.setTypeface(Typeface.DEFAULT_BOLD);
        paint.setTextSize(9 * d);
        paint.setLetterSpacing(0.28f);
    }

    String title() { return L.t("DEVELOPER", "PENGEMBANG", "DEVELOPER"); }

    @Override protected void onMeasure(int w, int h) {
        nameStyle();
        float text = paint.measureText(name);
        titleStyle();
        text = Math.max(text, paint.measureText(title()));
        setMeasuredDimension(resolveSize((int) (text + 74 * d), w), (int) (52 * d));
    }

    @Override protected void onDraw(Canvas c) {
        long now = SystemClock.uptimeMillis();
        move.setTranslate((now % 2600) / 2600f * 220 * d, (now % 2600) / 2600f * 40 * d);
        neon.setLocalMatrix(move);
        box.set(5 * d, 5 * d, getWidth() - 5 * d, getHeight() - 5 * d);
        float r = box.height() / 2;

        // cahaya neon di luar bingkai
        paint.setStyle(Paint.Style.STROKE);
        paint.setShader(neon);
        for (int i = 3; i >= 1; i--) {
            paint.setStrokeWidth((2 + i * 2.6f) * d);
            paint.setAlpha(70 / i);
            c.drawRoundRect(box, r, r, paint);
        }
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(null);
        paint.setColor(0xF2101018);
        c.drawRoundRect(box, r, r, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2 * d);
        paint.setColor(Color.WHITE);
        paint.setShader(neon);
        c.drawRoundRect(box, r, r, paint);

        // mahkota dalam bulatan
        float cx = box.left + r, cy = box.centerY();
        paint.setStyle(Paint.Style.FILL);
        c.drawCircle(cx, cy, r - 4 * d, paint);
        paint.setShader(null);
        paint.setColor(0xFF101018);
        crown.reset();
        crown.moveTo(cx - 8 * d, cy + 4 * d);
        crown.lineTo(cx - 9 * d, cy - 6 * d);
        crown.lineTo(cx - 4 * d, cy - 1 * d);
        crown.lineTo(cx, cy - 8 * d);
        crown.lineTo(cx + 4 * d, cy - 1 * d);
        crown.lineTo(cx + 9 * d, cy - 6 * d);
        crown.lineTo(cx + 8 * d, cy + 4 * d);
        crown.close();
        c.drawPath(crown, paint);
        c.drawRect(cx - 8 * d, cy + 5.5f * d, cx + 8 * d, cy + 8 * d, paint);

        float x = box.left + 2 * r + 6 * d, space = box.right - x - 14 * d;
        titleStyle();
        paint.setColor(0xFFC9C9D8);
        c.drawText(title(), x, cy - 4 * d, paint);
        nameStyle();
        float wide = paint.measureText(name);
        if (wide > space && wide > 0) paint.setTextSize(17 * d * space / wide);
        paint.setColor(Color.WHITE);
        paint.setShader(neon);
        c.drawText(name, x, cy + 13 * d, paint);
        paint.setShader(null);
        paint.setLetterSpacing(0);

        // bintang berkelip di bucu kanan
        float s = (float) Math.abs(Math.sin(now / 380.0)) * 6 * d;
        float sx = box.right - 9 * d, sy = box.top + 4 * d;
        paint.setColor(Color.WHITE);
        paint.setStrokeWidth(1.4f * d);
        c.drawLine(sx - s, sy, sx + s, sy, paint);
        c.drawLine(sx, sy - s, sx, sy + s, paint);

        postInvalidateDelayed(33);
    }
}
