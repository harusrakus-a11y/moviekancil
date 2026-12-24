package my.kancil.movie;

import android.content.Context;

/* Bahasa apps: 0 = Melayu, 1 = Indonesia, 2 = English */
class L {
    static final String[] NAMES = {"Bahasa Melayu", "Bahasa Indonesia", "English"};
    static final String[] CODES = {"BM", "ID", "EN"};
    static int lang;

    static void load(Context c) { lang = c.getSharedPreferences("tonton", 0).getInt("lang", 0); }

    static void save(Context c, int which) {
        lang = which;
        c.getSharedPreferences("tonton", 0).edit().putInt("lang", which).apply();
    }

    static String t(String bm, String id, String en) { return lang == 1 ? id : lang == 2 ? en : bm; }
}
