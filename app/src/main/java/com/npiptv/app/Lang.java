package com.npiptv.app;

import android.content.Context;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * The texts in the code are English; every other language is a file, assets/lang/(code).txt, with
 * one "English => translation" per line. "##word" after an English text only tells two uses apart
 * ("Slow##count"), it is never shown. New language: add the file and a row in {@link #ALL}.
 */
public final class Lang {
    private Lang() {}

    /** Code and the name in the language itself. */
    public static final String[][] ALL = {{"en", "English"}, {"sv", "Svenska"}, {"pl", "Polski"}};

    private static volatile Map<String, String> words = new HashMap<>();
    private static volatile String code = "en";

    /** Before any screen exists: many labels are read once. */
    static void load(Context c, String lang) {
        if (lang.isEmpty() || lang.equals("en")) return;
        try (Reader r = new InputStreamReader(c.getAssets().open("lang/" + lang + ".txt"), StandardCharsets.UTF_8)) {
            use(lang, read(r));
        } catch (IOException e) { App.logError("language", e); }   // English is always there
    }

    public static void use(String lang, Map<String, String> texts) { words = texts; code = lang; }

    public static Map<String, String> read(Reader in) throws IOException {
        Map<String, String> out = new HashMap<>();
        BufferedReader r = new BufferedReader(in);
        for (String line; (line = r.readLine()) != null; ) {
            int at = line.indexOf(" => ");
            if (at > 0 && !line.startsWith("# ")) {
                out.put(line.substring(0, at).replace("\\n", "\n"), line.substring(at + 4).replace("\\n", "\n"));
            }
        }
        return out;
    }

    public static String current() { return code; }

    /** The word after a number. A language may give three forms, "one|few|many" (1 kanał, 2 kanały, 5 kanałów). */
    public static String n(long n, String s) {
        String text = t(s);
        String word = text.trim();
        String[] forms = word.split("\\|");
        if (forms.length != 3) return text;
        long ten = n % 10, hundred = n % 100;
        int form = n == 1 ? 0 : ten >= 2 && ten <= 4 && (hundred < 12 || hundred > 14) ? 1 : 2;
        return text.replace(word, forms[form]);
    }

    /** For dates and decimals. */
    public static Locale locale() { return new Locale(code); }

    /** Spaces around the text are kept as they are in the code. */
    public static String t(String s) {
        int from = 0, to = s.length();
        while (from < to && s.charAt(from) == ' ') from++;
        while (to > from && s.charAt(to - 1) == ' ') to--;
        String key = s.substring(from, to), text = words.get(key);
        if (text == null) {
            int mark = key.indexOf("##");
            if (mark < 0) return s;
            text = key.substring(0, mark);
        }
        return s.substring(0, from) + text + s.substring(to);
    }
}
