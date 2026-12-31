package com.npiptv.app.data;

import com.npiptv.app.Lang;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.List;
import java.util.Map;

/** Match -> channel and search rules, checked with real channel and team names. */
public final class SelfCheck {
    private static int failed, passed;

    private static void ok(boolean cond, String what) {
        if (cond) passed++; else { failed++; System.out.println("FEL: " + what); }
    }

    private static String unescape(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            if (s.startsWith("\\u", i)) { b.append((char) Integer.parseInt(s.substring(i + 2, i + 6), 16)); i += 5; }
            else b.append(s.charAt(i));
        }
        return b.toString().translateEscapes();
    }

    /** Titles as the Polish schedule writes them, and the home country first. */
    private static void polishGuide() {
        long t = System.currentTimeMillis() + 3600_000L, end = t + 2 * 3600_000L;
        String[][] cases = {
                {"FC Bayern München", "AC Milan", "Piłka nożna: Liga Mistrzów UEFA - mecz: Bayern Monachium - AC Milan", "1"},
                {"Lecce", "Inter", "Liga włoska - mecz: US Lecce - Inter Mediolan", "1"},
                {"Marseille", "Levski Sofia", "Piłka nożna: Liga Europy UEFA - mecz: Olympique Marsylia - PFK Lewski Sofia", "1"},
                {"Atletico Madrid", "Sevilla", "Liga hiszpańska - mecz: Atletico Madryt - Sevilla FC", "1"},
                {"Sverige", "Tyskland", "Piłka nożna - mecz: Szwecja - Niemcy", "1"},
                {"Sverige", "Tyskland", "Koszykówka mężczyzn - mecz: Szwecja - Niemcy", ""},
                {"Sverige", "Tyskland", "Piłka nożna kobiet - mecz: Szwecja - Niemcy", ""},
                {"Real Madrid", "Sevilla", "Liga hiszpańska - mecz: Atletico Madryt - Sevilla FC", ""}};
        for (String[] one : cases) {
            FootballFeed.Match m = new FootballFeed.Match();
            m.home = one[0]; m.away = one[1]; m.title = one[0] + " - " + one[1];
            m.league = ""; m.sportId = 1; m.start = t; m.end = end;
            m.broadcasters.add("TV4 Fotboll");
            for (String home : new String[]{"se", "pl"}) {
                MatchResolver r = new MatchResolver(Arrays.asList(m), null);
                r.setHome(home);
                r.setOrder(MatchResolver.order("", "", home));
                r.addForeign(Arrays.asList(prog("pl", "CANAL+ Sport 2 HD", one[2], t, end)));
                for (String n : new String[]{"SE| TV4 Fotboll UHD", "PL| CANAL+ SPORT 2 FHD", "Canal+ Sport 2"}) r.visit(ch(n), "", null);
                StringBuilder got = new StringBuilder();
                for (MatchResolver.Hit h : r.finish(null).get(m.key())) got.append(h.channel.name.substring(0, 2)).append(' ');
                String want = one[3].isEmpty() ? "SE " : home.equals("pl") ? "PL Ca SE " : "SE PL ";
                ok(want.equals(got.toString()), "polsk tablå, " + home + ", " + one[2] + ": " + got);
            }
        }
    }

    /** Moving a channel in rows 10 20 30 40 (a b c d): the row numbers stay, the channels change places. */
    private static void rowMove() {
        String[][] cases = {{"a", "c", "true", "bcad"}, {"a", "c", "false", "bacd"}, {"d", "b", "true", "abdc"},
                {"d", "a", "false", "dabc"}, {"a", "b", "false", "abcd"}, {"b", "a", "true", "abcd"}, {"b", "c", "true", "acbd"}};
        for (String[] one : cases) {
            java.util.TreeMap<Long, String> rows = new java.util.TreeMap<>();
            for (int i = 0; i < 4; i++) rows.put(10L * (i + 1), "abcd".substring(i, i + 1));
            long from = 10L * ("abcd".indexOf(one[0]) + 1), to = 10L * ("abcd".indexOf(one[1]) + 1);
            List<Long> between = new ArrayList<>(rows.subMap(Math.min(from, to), true, Math.max(from, to), true).keySet());
            for (long[] s : RowMove.steps(between, from < to, Boolean.parseBoolean(one[2]))) {
                ok(!rows.containsKey(s[1]), "flytta: raden är ledig");
                rows.put(s[1], rows.remove(s[0]));
            }
            ok(one[3].equals(String.join("", rows.values())), "flytta " + String.join(" ", one) + ": " + rows);
        }
    }

    /** Every text in the code exists in every language file, and nothing is left over. Leaves the app in Swedish. */
    private static void languages() throws Exception {
        java.util.Set<String> used = new java.util.TreeSet<>();
        java.util.regex.Pattern call = java.util.regex.Pattern.compile("(?:Lang\\.t\\(|\\bjs\\(|Lang\\.(n)\\([^\"\\n]*, )\"((?:[^\"\\\\]|\\\\.)*)\"\\)");
        java.util.Set<String> counted = new java.util.TreeSet<>(), plain = new java.util.TreeSet<>();
        List<java.nio.file.Path> files;
        try (java.util.stream.Stream<java.nio.file.Path> all = java.nio.file.Files.walk(java.nio.file.Paths.get("app/src/main/java"))) {
            files = all.filter(f -> f.toString().endsWith(".java")).collect(java.util.stream.Collectors.toList());
        }
        for (java.nio.file.Path f : files) {
            java.util.regex.Matcher m = call.matcher(new String(java.nio.file.Files.readAllBytes(f), "UTF-8"));
            while (m.find()) {
                String key = unescape(m.group(2)).replaceAll("^ +| +$", "");
                used.add(key);
                (m.group(1) == null ? plain : counted).add(key);
            }
        }
        ok("Slow 3".equals(Lang.t("Slow##count ") + 3) && " a ".equals(Lang.t(" a ")), "engelska: märket syns inte");
        Map<String, String> swedish = null;
        for (String[] l : Lang.ALL) {
            if (l[0].equals("en")) continue;
            Map<String, String> words;
            try (java.io.Reader r = java.nio.file.Files.newBufferedReader(java.nio.file.Paths.get("app/src/main/assets/lang/" + l[0] + ".txt"))) {
                words = Lang.read(r);
            }
            java.util.Set<String> missing = new java.util.TreeSet<>(used), old = new java.util.TreeSet<>(words.keySet());
            missing.removeAll(words.keySet());
            old.removeAll(used);
            ok(missing.isEmpty(), l[0] + " saknar: " + missing);
            ok(old.isEmpty(), l[0] + " har kvar: " + old);
            for (Map.Entry<String, String> w : words.entrySet()) {
                if (w.getKey().startsWith("Searching|") || w.getKey().contains("|SE|")) continue;   // not forms of a word
                int forms = w.getValue().split("\\|", -1).length;
                boolean word = counted.contains(w.getKey()) && !plain.contains(w.getKey());
                ok(forms == 1 || word && forms == 3, l[0] + ", tre former visas bara efter en siffra: " + w.getKey());
                ok(!word || !l[0].equals("pl") || forms == 3, "pl saknar former: " + w.getKey());
            }
            if (l[0].equals("pl")) {
                Lang.use("pl", words);
                String[] want = {"0 kanałów", "1 kanał", "2 kanały", "5 kanałów", "12 kanałów", "21 kanałów", "22 kanały", "112 kanałów"};
                for (String one : want) {
                    int n = Integer.parseInt(one.split(" ")[0]);
                    ok(one.equals(n + Lang.n(n, " channels")), "polska: " + one);
                }
            }
            if (l[0].equals("sv")) swedish = words;
        }
        Lang.use("sv", swedish);
        ok("5 kanaler".equals(5 + Lang.n(5, " channels")), "svenska: samma ord efter alla siffror");
        ok("  ·  NU".equals(Lang.t("  ·  NOW")) && "Långsamma 3".equals(Lang.t("Slow##count ") + 3), "svenska: mellanslag och märke");
    }

    private static void picture() {
        float[] rates = {60, 59.94f, 50, 24, 23.976f, 30, 25};
        for (float[] c : new float[][]{{50, 2}, {25, 6}, {24, 3}, {23.976f, 4}, {59.94f, 1}, {60, -1}, {29.97f, 1}, {0, -1}}) {
            int got = FrameRate.pick(c[0], rates, 0);
            ok(got == (int) c[1] || c[0] == 29.97f && got == 5, "bildfrekvens " + c[0] + " -> " + got);
        }
        ok(FrameRate.pick(25, new float[]{60, 50}, 0) == 1, "25 bilder visas i 50 Hz");
        ok(FrameRate.pick(25, new float[]{60}, 0) == -1, "ingen passande frekvens: ändra inget");
        for (float fps : new float[]{23.976f, 24, 25, 29.97f, 50, 59.94f}) {
            long[] t = new long[61];
            for (int i = 0; i < t.length; i++) t[i] = Math.round(i * 1000 / fps) * 1000L;   // whole ms, as in MKV
            t[5] += 200_000;
            java.util.Arrays.sort(t);
            float got = FrameRate.measure(t);
            ok(Math.abs(got - fps) < 0.1f, "uppmätt " + fps + " -> " + got);
        }
    }

    private static void subtitles() {
        Subtitles s = Subtitles.parse(("\uFEFF1\r\n00:00:01,500 --> 00:00:03,000\r\n<i>Hej</i>\r\nå ä ö\r\n\r\n"
                + "2\r\n00:01:00.000 --> 00:01:02.5 line:90%\r\n{\\an8}Två\r\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        ok(s.at(1499).isEmpty() && s.at(1500).equals("Hej\nå ä ö") && s.at(3000).isEmpty(), "undertext: tid och taggar");
        ok(s.at(62_499).equals("Två"), "undertext: WebVTT-tid");
        ok(Subtitles.parse("1\n00:00:01,000 --> 00:00:02,000\nå".getBytes(java.nio.charset.Charset.forName("windows-1252"))).at(1500).equals("å"), "undertext: gammal teckenkod");
        ok(Subtitles.parse("<html>nej</html>".getBytes(java.nio.charset.StandardCharsets.UTF_8)) == null, "undertext: inte en textfil");
        for (String[] c : new String[][]{{"SE | Heat (1995) 4K", "Heat"}, {"EN - The Matrix [1999] FHD", "The Matrix"},
                {"Spider-Man: Homecoming (2017)", "Spider-Man: Homecoming"}, {"1917 (2019)", "1917"}, {"Alien", "Alien"}, {"IT (2017)", "IT"}}) {
            ok(c[1].equals(Subtitles.title(c[0])), "söktitel: " + Subtitles.title(c[0]));
        }
    }

    /** Loudness in dB of the last of ten seconds, for a tone of this strength. */
    private static double leveled(double amp, double thenAmp) {
        Leveler l = new Leveler(48000, 2);
        double e = 0;
        int n = 0, total = 48000 * 2 * 10;
        for (int i = 0; i < total; i++) {
            double a = i < total / 2 ? amp : thenAmp;
            short out = l.next((short) (a * 32767 * Math.sin(i / 2 * 0.06)));
            if (i > total - 96000) { e += out / 32768.0 * (out / 32768.0); n++; }
        }
        return 10 * Math.log10(e / n + 1e-12);
    }

    private static void loudness() {
        double quiet = leveled(0.05, 0.05), loud = leveled(0.9, 0.9), advert = leveled(0.1, 0.8);
        ok(Math.abs(quiet + 20) < 1.5 && Math.abs(loud + 20) < 1.5, "svag och stark kanal lika starka: " + quiet + " / " + loud);
        ok(Math.abs(advert + 20) < 2, "stark reklam sänks: " + advert);
        ok(leveled(0.001, 0.001) < -55, "tystnad förstärks inte");
        Leveler l = new Leveler(48000, 2);
        int top = 0;
        for (int i = 0; i < 960000; i++) top = Math.max(top, Math.abs(l.next(i < 480000 ? (short) (i % 200 < 100 ? 900 : -900) : (short) (i % 200 < 100 ? 32767 : -32768))));
        ok(top <= 32767 * 0.96, "ljudet klipper inte: " + top);
    }

    private static void tidy() {
        String[][] names = {{"|SE| TV4 HD VIP", "TV4 HD"}, {"SE: SVT1 FHD RAW", "SVT1 FHD"}, {"[UK] Sky Sports 1 (H.265)", "Sky Sports 1"},
                {"SE \u2503 V Sport Premium \u1d34\u1d30 \u25c9", "V Sport Premium HD"}, {"TV4 |SE|", "TV4"}, {"SE - Kanal 5 50 FPS", "Kanal 5"},
                {"US-Open Tennis", "US-Open Tennis"}, {"WWE RAW", "WWE RAW"}, {"VIP", "VIP"}, {"SE: 4K", "4K"}, {"IT Crowd", "IT Crowd"},
                {"NO VIP| NRK1", "NRK1"}, {"Canal+ Foot", "Canal+ Foot"}, {"\u0642\u0646\u0627\u0629 1 HD", "\u0642\u0646\u0627\u0629 1 HD"}};
        for (String[] n : names) ok(Tidy.clean(n[0]).equals(n[1]), "städat namn: " + n[0] + " -> " + Tidy.clean(n[0]));
        ok(!Tidy.key("ITV2 +1").equals(Tidy.key("ITV2 1")) && Tidy.key("TV4 FHD").equals("tv4") && !Tidy.key("TV4 4K").equals("tv4"), "nyckel");
        String[][] in = {{"1", "SE: TV4 HD", "a", "", ""}, {"2", "SE: TV4 FHD RAW", "a", "", "tv4.se"}, {"3", "TV4", "b", "http://l", ""},
                {"4", "##### SPORT #####", "a", "", ""}, {"5", "Kanal 5 FHD", "a", "", ""}, {"6", "Kanal 5", "a", "", ""}, {"7", "TV4", "uk", "", ""},
                {"8", "Sjuan", "a", "", ""}};
        List<Tidy.Row> rows = new ArrayList<>();
        for (String[] v : in) {
            Tidy.Row r = new Tidy.Row();
            r.sid = v[0]; r.name = v[1]; r.group = v[2]; r.logo = v[3]; r.epg = v[4];
            rows.add(r);
        }
        java.util.Map<String, String> lands = new java.util.HashMap<>(), icons = new java.util.HashMap<>();
        lands.put("a", "se"); lands.put("b", "se"); lands.put("uk", "uk");
        icons.put("sjuan", "http://s");
        Tidy.run(rows, lands, java.util.Collections.singleton("5"), icons);
        StringBuilder hide = new StringBuilder();
        for (Tidy.Row r : rows) hide.append(r.hide);
        ok(hide.toString().equals("10032000"), "dubbletter, rubriker och trasiga: " + hide);
        ok(rows.get(1).logo.equals("http://l") && rows.get(2).epg.equals("tv4.se") && rows.get(6).logo.isEmpty()
                && rows.get(7).logo.equals("http://s"), "logotyp och tablå från samma kanal i landet");
    }

    private static void delay() {
        CatchUp c = new CatchUp();
        float v = 1;
        for (int i = 0; i < 12; i++) v = c.tick(20_000);
        ok(v == 1.1f, "långt efter: fortare");
        for (int i = 0; i < 12; i++) v = c.tick(i % 4 == 0 ? 3500 : 9000);
        ok(v == 1.1f || v == 1.05f, "segment i klump räknas efter lägsta nivån: " + v);
        for (int i = 0; i < 12; i++) v = c.tick(2500);
        ok(v == 1f, "ikapp: vanlig fart");
        c.stalled();
        for (int i = 0; i < 12; i++) v = c.tick(6000);
        ok(v == 1f, "större reserv efter ett stopp");
        try {
            String list = "#EXTM3U\n#EXT-X-PROGRAM-DATE-TIME:2026-12-25T19:00:00.500+01:00\n#EXTINF:6,\na.ts\n#EXTINF:6,\nb.ts\n";
            HlsList h = HlsList.parse(list, "http://x/");
            ok(h.endsAt == 1798221612500L, "strömmens klocka: " + h.endsAt);
            ok(h.behind(1798221632500L).equals("minst 26 s efter"), h.behind(1798221632500L));
            ok(HlsList.parse("#EXTM3U\n#EXTINF:10,\na.ts\n", "http://x/").behind(1).startsWith("minst 10 s"), "utan klocka");
        } catch (Exception e) { ok(false, "fördröjning: " + e); }
    }

    private static void archive() {
        long start = 1798221600L;   // 2026-12-25 18:00 UTC
        ok(Util.serverOffset("2026-12-25 19:00:07", start + 5) == 3600_000L, "serverns klocka: en timme före UTC");
        ok(Util.serverOffset("skräp", start) == null && Util.serverOffset("2026-12-25 19:00:00", 0) == null, "serverns klocka saknas");
        ok(Util.archiveStamp(start * 1000, 3600_000L).equals("2026-12-25:19-00"), "arkivets tid: " + Util.archiveStamp(start * 1000, 3600_000L));
    }

    private static void recording() {
        try {
            HlsList m = HlsList.parse("#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=100\nlow.m3u8\n#EXT-X-STREAM-INF:AVERAGE-BANDWIDTH=9,BANDWIDTH=900\nhi/x.m3u8\n", "http://a.b/c/d.m3u8?t=1");
            ok(m.variant.equals("http://a.b/c/hi/x.m3u8"), "bästa strömmen: " + m.variant);
            HlsList p = HlsList.parse("#EXTM3U\r\n#EXT-X-TARGETDURATION:4\r\n#EXT-X-MEDIA-SEQUENCE:255\r\n#EXT-X-KEY:METHOD=AES-128,URI=\"k?a=1\"\r\n#EXTINF:4.0,\r\n/s/1.ts\r\n"
                    + "#EXT-X-DISCONTINUITY\r\n#EXTINF:3.5,x\r\n2.ts?t=9\r\n", "http://a.b/c/d.m3u8");
            ok(p.segs.size() == 2 && p.segs.get(0).url.equals("http://a.b/s/1.ts") && p.segs.get(1).url.equals("http://a.b/c/2.ts?t=9")
                    && p.segs.get(1).gap && p.segs.get(0).seq == 255, "segment läses");
            ok(p.segs.get(0).key.endsWith("URI=\"http://a.b/c/k?a=1\",IV=0x000000000000000000000000000000FF"), "krypterat segment behåller sitt nummer: " + p.segs.get(0).key);
            HlsList back = HlsList.parse(HlsList.write(p.segs, 3), "http://x/");
            ok(back.segs.size() == 2 && back.segs.get(1).gap && Math.abs(back.segs.get(1).sec - 3.5) < 0.01
                    && HlsList.write(p.segs, 3).contains("DISCONTINUITY-SEQUENCE:3"), "inspelningens spellista");
        } catch (Exception e) { ok(false, "spellista: " + e); }
    }

    /** Live-TV groups folded into countries. */
    private static void lands() {
        List<Models.Category> cats = new ArrayList<>();
        for (String n : new String[]{"US| SPORT", "RO| FILME", "SE| Sport", "VIP", "RO| SPORT", "SE| Film", "BG| ONE",
                "UK| MOVIES IN HD", "NO | Nyheter", "Kids"}) cats.add(new Models.Category(String.valueOf(cats.size()), n));
        StringBuilder sb = new StringBuilder();
        for (VodFilter.Folder x : VodFilter.folders(cats)) sb.append(x.name).append(x.cats.size()).append(' ');
        ok(sb.toString().equals("Sverige2 UK / engelska1 USA1 Norge1 RO2 Övriga3 "), "landmappar: " + sb);
        ok(VodFilter.folders(cats.subList(0, 8)).isEmpty(), "korta listor visas utan landmappar");
        cats.add(new Models.Category("s1", "SOCCER | SERIE A"));
        cats.add(new Models.Category("s2", "UK| Soccer PPV"));
        VodFilter.Folder first = VodFilter.folders(cats).get(0);
        ok(first.name.equals("Soccer") && first.cats.size() == 2, "all soccer i en mapp \u00f6verst: " + first.name + first.cats.size());

        cats = new ArrayList<>();
        cats.add(new Models.Category("", "Alla filmer"));
        for (String n : new String[]{"TOP MOVIES 4K 3840P DOLBY AUDIO", "TOP MOVIES BLURAY (MULTI-SUBS EN)", "TOP - SWEDEN", "ASIA MOVIES (MULTI-SUB EN)",
                "NETFLIX MOVIES", "NETFLIX ASIA", "VIP | A", "VIP | B", "SE | Action", "SE | Drama", "UK | Kids", "RO | FILME", "RO | DRAMA"}) {
            cats.add(new Models.Category(String.valueOf(cats.size()), n));
        }
        sb.setLength(0);
        for (VodFilter.Folder x : VodFilter.vodFolders(cats)) sb.append(x.name).append(x.cats.size()).append(' ');
        ok(sb.toString().equals("Sverige2 UK / engelska1 RO2 "), "landmappar i filmer, resten ligger kvar: " + sb);
        ok(VodFilter.vodFolders(cats.subList(0, 9)).isEmpty(), "filmer utan länder visas utan landmappar");
    }

    /** Which host is asked first, and what counts as a dead host. */
    private static void hosts() {
        String o = "http://a.tv:80/live/u/p/1.ts";
        List<String> h = Arrays.asList("http://b.tv", "http://c.tv:8080", "http://A.tv:80"), none = new ArrayList<>();
        String b = "http://b.tv/live/u/p/1.ts", c = "http://c.tv:8080/live/u/p/1.ts";
        ok(HostPlan.order(o, "", "http://c.tv:8080", h, none).equals(Arrays.asList(o, b, c)), "originalet först när det fungerar");
        ok(HostPlan.order(o, "http://c.tv:8080", "", h, none).equals(Arrays.asList(c, o, b)), "kanalens fungerande host först");
        ok(HostPlan.order(o, "", "http://c.tv:8080", h, Arrays.asList("http://a.tv:80")).equals(Arrays.asList(c, b, o)),
                "originalet nere: senast fungerande först, originalet sist");
        ok(HostPlan.order(o, "http://b.tv", "", h, Arrays.asList("http://b.tv")).equals(Arrays.asList(o, c, b)),
                "en host som inte svarar provas sist men glöms inte");
        ok(HostPlan.order(o, "http://borttagen.tv", "http://borttagen.tv", h, Arrays.asList("http://a.tv:80"))
                .equals(Arrays.asList(b, c, o)), "en borttagen host används aldrig");
        ok(HostPlan.order(o, "", "", none, none).equals(Arrays.asList(o)), "utan hostar bara originalet");
        ok(HostPlan.order("", "", "", h, none).equals(Arrays.asList("")), "tom adress byts inte");
        ok(HostPlan.down(new java.io.IOException(new java.net.ConnectException()), 0), "nekad anslutning är en död host");
        ok(HostPlan.down(new java.net.SocketTimeoutException("failed to connect to a.tv"), 0), "ingen anslutning i tid är en död host");
        ok(!HostPlan.down(new java.net.SocketTimeoutException("Read timed out"), 0), "en tyst kanal är inte en död host");
        ok(HostPlan.down(new java.io.IOException("HTTP 502"), 0) && HostPlan.down(null, 521), "502 och 521 är en död host");
        ok(!HostPlan.down(new java.io.IOException("HTTP 404"), 0) && !HostPlan.down(null, 403), "404 och 403 gäller bara kanalen");
    }

    private static long at(int h, int min) {
        Calendar c = Calendar.getInstance();
        c.set(2026, Calendar.DECEMBER, 26, h, min, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    private static FootballFeed.Match match(int id, int sport, String home, String away, String league,
                                            long start, String... tv) {
        FootballFeed.Match m = new FootballFeed.Match();
        m.fixtureId = id;
        m.home = home;
        m.away = away;
        m.title = home + " - " + away;
        m.league = league;
        m.start = start;
        FootballFeed.finish(m, sport);
        m.broadcasters.addAll(Arrays.asList(tv));
        return m;
    }

    private static Models.Channel ch(String name) {
        Models.Channel c = new Models.Channel();
        c.id = c.name = name;
        c.group = "g";
        return c;
    }

    private static List<String> sure(FootballFeed.Match m, List<FootballFeed.Match> all, String... names) {
        MatchResolver r = new MatchResolver(all, null);
        for (String n : names) r.visit(ch(n), "", null);
        List<String> out = new ArrayList<>();
        List<MatchResolver.Hit> hits = r.finish(null).get(m.key());
        if (hits != null) for (MatchResolver.Hit h : hits) if (h.score >= MatchResolver.LIKELY) out.add(h.channel.name);
        return out;
    }

    private static void shows(FootballFeed.Match m, String name, boolean want) {
        ok(sure(m, Arrays.asList(m), name).contains(name) == want,
                "\"" + name + "\" " + (want ? "ska visa " : "ska inte visa ") + m.title);
    }

    /** Same as sure(), with foreign schedule programmes added before the channels are visited. */
    private static List<String> worldSure(FootballFeed.Match m, List<SportsExtra.SweProgram> progs, String... names) {
        MatchResolver r = new MatchResolver(Arrays.asList(m), null);
        r.addForeign(progs);
        for (String n : names) r.visit(ch(n), "", null);
        List<String> out = new ArrayList<>();
        List<MatchResolver.Hit> hits = r.finish(null).get(m.key());
        if (hits != null) for (MatchResolver.Hit h : hits) if (h.score >= MatchResolver.LIKELY) out.add(h.channel.name);
        return out;
    }

    private static SportsExtra.SweProgram prog(String country, String channel, String title,
                                               long start, long end) {
        SportsExtra.SweProgram p = new SportsExtra.SweProgram();
        p.country = country;
        p.channel = channel;
        p.title = title;
        p.start = start;
        p.end = end;
        return p;
    }

    private static void world(FootballFeed.Match m, List<SportsExtra.SweProgram> progs, String name, boolean want) {
        ok(worldSure(m, progs, name).contains(name) == want,
                "\"" + name + "\" " + (want ? "ska visa " : "ska inte visa ") + m.title + " från utländsk tablå");
    }

    public static void main(String[] a) throws Exception {
        languages();
        rowMove();
        polishGuide();
        hosts();
        lands();
        picture();
        subtitles();
        loudness();
        archive();
        delay();
        tidy();
        recording();
        FootballFeed.Match liv = match(1, 1, "Liverpool", "Everton", "Premier League", at(16, 0),
                "Viaplay SE", "V Sport Premium");
        shows(liv, "SE| V Sport Premium FHD", true);
        shows(liv, "SE: V SPORT PREMIUM HD 50 FPS", true);
        shows(liv, "V Sport Premium 1 HEVC", true);
        shows(liv, "Viasat Sport Premium HD", true);
        shows(liv, "V Sport Football", false);
        shows(liv, "NO| V Sport Premium", false);
        shows(liv, "Viaplay 12", false);
        shows(liv, "LIVE EVENT 3", false);
        shows(liv, "VIAPLAY 4: LIVERPOOL v EVERTON 16:00", true);
        shows(liv, "UK PPV 7 | LIV vs EVE", false);
        shows(liv, "PPV 7 | Liverpool vs EVE | Sat 26 Dec 16:00", true);
        shows(liv, "PPV 7 | Liverpool vs Everton | 19 Dec 16:00", false);
        shows(liv, "PPV 2: Liverpool v Toffees 16:00", true);
        shows(liv, "PPV 2: Liverpool v Arsenal 21:00", false);
        shows(liv, "Liverpool Women v Everton Women 16:00", false);
        shows(liv, "LFC TV", false);

        FootballFeed.Match city = match(2, 1, "Manchester City", "Newcastle", "Premier League", at(18, 30));
        shows(city, "EPL: Man City v Newcastle United", true);
        shows(city, "EPL: Manchester United v Newcastle", false);
        shows(city, "EPL: Man Utd v Leicester City 18:30", false);
        FootballFeed.Match rm = match(3, 1, "Real Madrid", "Atlético Madrid", "La Liga", at(21, 0));
        shows(rm, "LALIGA: Real Madrid vs Atletico Madrid", true);
        shows(rm, "LALIGA: Real Madrid vs Barcelona", false);
        FootballFeed.Match dif = match(4, 1, "Djurgården", "Malmö FF", "Allsvenskan", at(15, 0), "TV4 Fotboll", "TV4 Play");
        shows(dif, "Djurgårdens IF - Malmö FF", true);
        shows(dif, "SE | TV4 Fotboll HD", true);
        shows(dif, "SE | TV4 HD", false);
        shows(dif, "C More Fotboll", true);

        FootballFeed.Match jvm = match(5, 2, "Sverige", "Finland", "JVM", at(19, 0), "SVT1", "TV4 Sportkanalen");
        shows(jvm, "IIHF: Sweden vs Finland", true);
        shows(jvm, "WJC | SWE - FIN", true);
        shows(jvm, "SVT 1 HD", true);
        shows(jvm, "SVT24", false);
        shows(jvm, "Sportkanalen HD", true);
        shows(jvm, "Football: Sweden vs Finland", false);

        FootballFeed.Match nhl = match(6, 2, "New York Rangers", "New Jersey Devils", "NHL", at(1, 0));
        shows(nhl, "NHL 05: Rangers @ Devils 7:00 PM ET", true);
        shows(nhl, "NHL 06: New York Islanders @ New Jersey Devils 10:00 PM ET", false);
        FootballFeed.Match ultra = match(7, 1, "Leeds", "Brighton", "Premier League", at(16, 0), "V Ultra HD", "TV10");
        shows(ultra, "SE | V Sport Ultra HD", true);
        shows(ultra, "TV 10 HD", true);
        shows(ultra, "TV1", false);

        // Two league matches at the same time: the league alone proves nothing.
        SportsExtra.SweProgram p = new SportsExtra.SweProgram();
        p.title = "Fotboll: Engelska Premier League";
        p.channel = "V Sport 1";
        p.start = at(15, 45);
        p.end = at(18, 0);
        for (int n = 1; n <= 2; n++) {
            FootballFeed.Match x = match(8, 1, "Fulham", "Burnley", "Premier League", at(16, 0));
            List<FootballFeed.Match> all = new ArrayList<>(Arrays.asList(x));
            if (n == 2) all.add(match(9, 1, "Arsenal", "Chelsea", "Premier League", at(16, 0)));
            MatchResolver r = new MatchResolver(all, null);
            r.addSwedish(Arrays.asList(p));
            r.visit(ch("V Sport 1 HD"), "", null);
            Map<String, List<MatchResolver.Hit>> hits = r.finish(null);
            ok(hits.containsKey(x.key()) == (n == 1), "ligabevis med " + n + " matcher");
        }

        // Fel som syntes i riktiga tablåer 2026-12-26.
        FootballFeed.Match thai = match(20, 28, "", "", "Muay Thai", at(13, 10));
        thai.title = "Rajadamnern World Series";
        for (String title : new String[]{"UCI Mountain Bike World Series", "Rajadamnern World Series"}) {
            SportsExtra.SweProgram tp = prog("se", "Eurosport 1", title, at(13, 0), at(15, 0));
            MatchResolver r = new MatchResolver(Arrays.asList(thai), null);
            r.addSwedish(Arrays.asList(tp));
            r.visit(ch("SE: Eurosport 1 HD"), "", null);
            ok(r.finish(null).containsKey(thai.key()) == title.startsWith("Raja"), "World Series: " + title);
        }
        FootballFeed.Match hifk = match(21, 2, "Kalpa Hockey", "IFK Helsinki", "SM-liiga", at(16, 0));
        ok(!worldSure(hifk, Arrays.asList(prog("fi", "MTV Urheilu 3", "Liiga: KalPa - HIFK", at(15, 30), at(18, 59))),
                "FI: MTV Urheilu 3 HD").isEmpty(), "HIFK är IFK Helsinki");
        MatchResolver gl = new MatchResolver(Arrays.asList(
                match(22, 5, "Utah Jazz", "Indiana Pacers", "NBA", at(23, 0), "Global NBA League Pass")), null);
        gl.visit(ch("CA: Global Durham HD"), "", null);
        ok(gl.finish(null).isEmpty(), "Global NBA League Pass är inte kanadensiska Global");

        ok("bundesliga handbold".equals(Util.normUncached("Bundesliga Håndbold")), "å normaliseras");
        ok("http://tv.se:80/l.m3u".equals(Util.webAddress(" Http://tv.se:80/l.m3u ")), "stor bokstav i http");
        ok("http://tv.se".equals(Util.webAddress("tv.se")) && Util.webAddress("http").isEmpty(), "ogiltig adress stoppas");
        ok(Util.nameComma("-1 group-title=\"SE, Nyheter\",BBC News, Världen") == 28, "komma i M3U-namn");
        ok("raw 1".equals(Util.normUncached("ᴿᴬᵂ 1")), "upphöjda tecken");
        ok("новости".equals(Util.normUncached("НОВОСТИ")), "kyrilliska behålls");
        ok("kobenhavn".equals(Util.normUncached("København")), "ø blir o");
        ok("handball".equals(Sport.typeOf("Bundesliga Håndbold", "")), "handboll är inte fotboll");
        ok("football".equals(Sport.typeOf("Real Madrid - Roma", "")), "klubbar är fotboll");
        ok(Util.hasWords("se v sport premium hd", "premium sport"), "ord i valfri ordning");

        // Foreign schedules: the country tag decides whether the proof may be used.
        ok(MatchResolver.foreignKey("UK| Sky Sports Main Event FHD")
                .equals(MatchResolver.foreignKey("Sky Sports Main Event HD")), "UK-prefix och FHD bort");
        ok(!MatchResolver.foreignKey("SPORT1").equals(MatchResolver.foreignKey("SPORT1+")), "plus ändrar nyckeln");
        ok("espn".equals(MatchResolver.foreignKey("US: ESPN HD")), "US-prefix bort");
        ok("espn".equals(MatchResolver.foreignKey("USA| ESPN HD")), "USA-prefix bort");
        for (String t : new String[]{"20261223180000 +0100", "20280229235959 -0530", "20270101000000 +0000", "20260301000000 +0200"}) {
            // The leading blank forces the slow path, which trims.
            ok(Util.parseXmltvTime(t) == Util.parseXmltvTime(" " + t) && Util.parseXmltvTime(t) > 0, "snabb tablåtid " + t);
        }
        world(match(23, 1, "Liverpool", "Everton", "Premier League", at(16, 0)),
                Arrays.asList(prog("se", "[VSSPXHD] V Sport Extra HD", "Fotboll: Liverpool - Everton", at(15, 45), at(18, 0))),
                "SE| V Sport Extra FHD", true);
        world(match(24, 1, "Aston Villa", "Leeds United", "Premier League", at(13, 30)),
                Arrays.asList(prog("se", "V Sport Premium", "Premier League Netbusters", at(13, 25), at(14, 0))),
                "SE - V Sport Premium HEVC", false);

        FootballFeed.Match pl = match(20, 1, "Liverpool", "Everton", "Premier League", at(16, 0));
        long s = at(16, 0), e = at(18, 0);
        world(pl, Arrays.asList(prog("uk", "Sky Sports Main Event HD", "Premier League · Liverpool v Everton", s, e)),
                "UK| Sky Sports Main Event FHD", true);
        world(pl, Arrays.asList(prog("uk", "Sky Sports Main Event HD", "Premier League · Liverpool v Everton", s, e)),
                "Sky Sports Main Event", false);
        world(pl, Arrays.asList(prog("uk", "Sky Sports Main Event HD", "Premier League · Liverpool v Everton", s, e)),
                "DE: Sky Sports Main Event", false);
        world(pl, Arrays.asList(prog("uk", "Sky Sports Main Event HD", "Premier League · Liverpool v Everton", s + 3 * 3600000L, e + 3 * 3600000L)),
                "UK| Sky Sports Main Event FHD", false);

        // Teams only in the description count too, but only near kick-off.
        SportsExtra.SweProgram desc = prog("uk", "Sky Sports Main Event HD", "Live: Premier League", s, e);
        desc.desc = "Liverpool against Everton from Anfield";
        world(pl, Arrays.asList(desc), "UK| Sky Sports Main Event FHD", true);
        SportsExtra.SweProgram far = prog("uk", "Sky Sports Main Event HD", "Highlights", s + 4 * 3600000L, e + 4 * 3600000L);
        far.desc = "Liverpool against Everton from Anfield";
        world(pl, Arrays.asList(far), "UK| Sky Sports Main Event FHD", false);

        FootballFeed.Match nba = match(21, 5, "Los Angeles Lakers", "Boston Celtics", "NBA", at(2, 0));
        Map<String, List<String>> espn = new java.util.HashMap<>();
        espn.put(Util.norm("Los Angeles Lakers") + "|" + Util.norm("Boston Celtics"), Arrays.asList("ESPN"));
        espn.put(Util.norm("Boston Celtics") + "|" + Util.norm("Los Angeles Lakers"), Arrays.asList("ESPN"));
        for (String name : new String[]{"US: ESPN HD", "NL| ESPN"}) {
            MatchResolver r = new MatchResolver(Arrays.asList(nba), null);
            r.addAmerican(espn);
            r.visit(ch(name), "", null);
            List<MatchResolver.Hit> hits = r.finish(null).get(nba.key());
            boolean hit = hits != null && !hits.isEmpty() && hits.get(0).score >= MatchResolver.LIKELY;
            boolean want = name.startsWith("US");
            ok(hit == want, "\"" + name + "\" " + (want ? "ska visa " : "ska inte visa ") + nba.title + " via ESPN");
        }

        // A football match must never take its channel from a basketball programme.
        FootballFeed.Match fb = match(22, 1, "Liverpool", "Everton", "Premier League", at(16, 0));
        world(fb, Arrays.asList(prog("uk", "Sky Sports Main Event HD", "NBA · Liverpool v Everton", s, e)),
                "UK| Sky Sports Main Event FHD", false);

        // USA Network aliases, "tele", brackets and short FS aliases.
        ok("usa network".equals(MatchResolver.foreignKey("USA Network HD (Pacific)")), "USA Network HD (Pacific)");
        ok("usa network".equals(MatchResolver.foreignKey("USA Net")), "USA Net");
        ok("usa network".equals(MatchResolver.foreignKey("US: USA NETWORK")), "US: USA NETWORK");
        ok("telemundo".equals(MatchResolver.foreignKey("US: Tele")), "tele = telemundo");
        ok("espn".equals(MatchResolver.foreignKey("US: ESPN [HD] [Pacific]")), "hakparentes i kanalnamn");
        ok("fox sports1".equals(MatchResolver.foreignKey("FS1")), "FS1-alias");
        ok("fox sports1".equals(MatchResolver.foreignKey("US: FS1 FOX SPORTS 1")), "FS1 FOX Sports 1-alias");
        ok("fox sports2".equals(MatchResolver.foreignKey("FS2")), "FS2-alias");
        world(pl, Arrays.asList(prog("us", "US: Telemundo", "Premier League · Liverpool v Everton", s, e)),
                "US: Tele", true);
        world(pl, Arrays.asList(prog("uk", "Sky Sports Main Event [HD]", "Premier League · Liverpool v Everton", s, e)),
                "UK| Sky Sports Main Event FHD", true);

        // Trailing digits in foreignStarts: "Eurosport" = "Eurosport 1" both ways.
        world(pl, Arrays.asList(prog("uk", "UK: Eurosport", "Premier League · Liverpool v Everton", s, e)),
                "UK| Eurosport 1", true);
        world(pl, Arrays.asList(prog("uk", "UK: Eurosport 1", "Premier League · Liverpool v Everton", s, e)),
                "UK| Eurosport", true);

        // A "se" programme in addForeign takes the Swedish path (title and desc, addBroadcaster).
        world(pl, Arrays.asList(prog("se", "TV4 Sport", "Premier League · Liverpool v Everton", s, e)),
                "SE| TV4 Sport HD", true);

        // Another sport between the same teams, and a namesake abroad.
        world(pl, Arrays.asList(prog("uk", "UK: Eurosport 1", "Handball: Liverpool v Everton", s, e)),
                "UK| Eurosport 1", false);
        ok("handball".equals(Sport.named("Handbollsligan: Sävehof - Ystad")), "handbollsligan är handboll");
        ok("hockey".equals(Sport.named("HockeyAllsvenskan: Mora - AIK")), "hockeyallsvenskan är ishockey");
        ok(Sport.named("Liverpool v Everton") == null, "bara lag säger ingen sport");
        SportsExtra.SweProgram sedesc = prog("se", "V Sport 1", "Fotboll: Premier League", s, e);
        sedesc.desc = "Liverpool mot Everton";
        world(pl, Arrays.asList(sedesc), "SE| V Sport 1 HD", true);

        // Equal certainty: se beats uk, uk beats us.
        List<String> rank = worldSure(pl, Arrays.asList(
                prog("se", "SE| Sport 1", "Premier League · Liverpool v Everton", s, e),
                prog("uk", "UK| Sport 1", "Premier League · Liverpool v Everton", s, e),
                prog("us", "US: Sport 1", "Premier League · Liverpool v Everton", s, e)),
                "SE| Sport 1", "UK| Sport 1", "US: Sport 1");
        ok(rank.size() == 3 && rank.get(0).equals("SE| Sport 1")
                && rank.get(1).equals("UK| Sport 1") && rank.get(2).equals("US: Sport 1"),
                "rangordning se > uk > us");

        // USA ticker text: "NBA Basketball" + teams in the description, at kick-off only.
        FootballFeed.Match chicago = match(23, 5, "Chicago Bulls", "Miami Heat", "NBA", at(2, 0));
        SportsExtra.SweProgram ticker = prog("us", "US: ESPN HD", "NBA Basketball", at(2, 0), at(4, 30));
        ticker.desc = "The Chicago Bulls play against the Miami Heat at 8:00 PM ET";
        world(chicago, Arrays.asList(ticker), "US: ESPN HD", true);
        SportsExtra.SweProgram repeat = prog("us", "US: ESPN HD", "NBA Basketball",
                at(2, 0) + 3 * 3600000L, at(4, 30) + 3 * 3600000L);
        repeat.desc = ticker.desc;
        world(chicago, Arrays.asList(repeat), "US: ESPN HD", false);
        SportsExtra.SweProgram fs1 = prog("us", "US| FOX SPORTS 1 HD", "NBA Basketball", at(2, 0), at(4, 30));
        fs1.desc = ticker.desc;
        world(chicago, Arrays.asList(fs1), "FS1", true);
        world(chicago, Arrays.asList(fs1), "US| FOX SPORTS 1 HD", true);
        SportsExtra.SweProgram usaNet = prog("us", "US: USA NETWORK", "NBA Basketball", at(2, 0), at(4, 30));
        usaNet.desc = ticker.desc;
        world(chicago, Arrays.asList(usaNet), "USA Network HD (Pacific)", true);
        world(chicago, Arrays.asList(usaNet), "USA Net", true);

        // PageJump: page size from visible range.
        ok(PageJump.pageSize(0, 4, 100) == 5, "pageSize 5 av 100");
        ok(PageJump.pageSize(0, 0, 100) == 1, "pageSize 1");
        ok(PageJump.pageSize(0, 0, 0) == 0, "pageSize 0 vid tom lista");
        ok(PageJump.pageSize(50, 49, 100) == 1, "pageSize felaktigt intervall ger 1");
        ok(PageJump.pageSize(90, 99, 100) == 10, "pageSize sista sidan");
        ok(PageJump.target(5, 100, 10, false) == 15, "target ner");
        ok(PageJump.target(5, 100, 10, true) == 0, "target upp clampad till 0");
        ok(PageJump.target(95, 100, 10, false) == 99, "target ner clampat till slutet");
        ok(PageJump.target(0, 0, 10, false) == -1, "target -1 vid tom lista");

        // Month names in channel names are whole words.
        long mar1 = new java.util.GregorianCalendar(2026, 2, 1, 16, 0).getTimeInMillis();
        long dec26 = new java.util.GregorianCalendar(2026, 11, 26, 16, 0).getTimeInMillis();
        for (String n : new String[]{"Ligue 1 Marseille vs Lyon", "Marseille 2 - Lyon", "Sport 1 Mariners", "DAZN 1 Decathlon"}) {
            ok(MatchResolver.dayFits(n, dec26), "inget datum: " + n);
        }
        for (String n : new String[]{"1 Mar Lyon", "1 mars Lyon", "March 1 Lyon", "1st March", "01MAR 16:00"}) {
            ok(MatchResolver.dayFits(n, mar1) && !MatchResolver.dayFits(n, dec26), "datum: " + n);
        }
        for (String n : new String[]{"26 December", "26. desember", "Dec 26", "26 Decembre"}) {
            ok(MatchResolver.dayFits(n, dec26) && !MatchResolver.dayFits(n, mar1), "datum: " + n);
        }
        // Playlist samples.
        HealthTest.Playlist enc = new HealthTest.Playlist("#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"k\"\na.ts\nb.ts", false);
        ok("a.ts".equals(enc.next) && enc.encrypted, "krypterad spellista");
        ok(!new HealthTest.Playlist("#EXTM3U\n#EXT-X-KEY:METHOD=NONE\na.ts", false).encrypted, "okrypterad spellista");
        ok(new HealthTest.Playlist("#EXTM3U\n#x\nhttp://half", true).next == null, "avklippt adress används inte");
        // HealthText result wording.
        ok("Kanalen: Fungerar (120 ms)".equals(HealthText.resultText("Kanalen", "ok", null, 120)), "resultText ok med ms");
        ok("Kanalen: Fungerar".equals(HealthText.resultText("Kanalen", "ok", null, 0)), "resultText ok utan ms");
        ok("Kanalen: Trasig – fel kod".equals(HealthText.resultText("Kanalen", "bad", "fel kod", 0)), "resultText trasig med etikett");
        ok("Kanalen: Oklar (inget svar)".equals(HealthText.resultText("Kanalen", "unclear", "Oklar (inget svar)", 0)), "resultText osäker med etikett");
        ok("Långsam".equals(HealthText.resultText("", "slow", null, 0)), "resultText långsam utan namn");
        ok("Kanalen: Okänd".equals(HealthText.resultText("Kanalen", "weird", null, 0)), "resultText okänd stat");

        // Filmer/Serier: country of a group, rating and release keys.
        String[][] regions = {{"|SE| ACTION", "se"}, {"Svenska filmer", "se"}, {"VOD | NORDIC", "nordic"}, {"EN - ACTION", "uk"},
                {"UK| Drama", "uk"}, {"NETFLIX US", "us"}, {"NO | Komedie", "no"}, {"Say no more", "other"},
                {"Film | Action", "other"}, {"It is time", "other"}, {"FRANÇAIS", "fr"}, {"", "other"}};
        for (String[] x : regions) ok(x[1].equals(VodFilter.region(x[0])), "land: " + x[0]);
        List<Models.Category> vc = new ArrayList<>();
        for (String n : new String[]{"SE | A", "NO | B", "UK | C", "Kids"}) vc.add(new Models.Category(n, n));
        java.util.Set<String> vp = new java.util.HashSet<>(java.util.Arrays.asList("nordic", "us"));
        java.util.Set<String> von = VodFilter.active(vp, vc);
        ok(von.size() == 1 && VodFilter.matches(von, "SE | A") && VodFilter.matches(von, "NO | B")
                && !VodFilter.matches(von, "UK | C"), "Norden omfattar SE och NO men inte UK");
        ok(VodFilter.options(vc).size() == 5, "länder som finns");
        ok(VodFilter.score("7,5") == 7.5 && VodFilter.score("75") == 7.5 && VodFilter.score("10") == 0
                && VodFilter.score("N/A") == 0 && VodFilter.score(null) == 0, "betyg");
        ok(VodFilter.released("2019-05-04", "X") == 20190504 && VodFilter.released("", "1917 (2019)") == 20190000
                && VodFilter.released("", "1917") == 0 && VodFilter.released(null, "Blade Runner 2049") == 0
                && VodFilter.released("", "Dune 2021") == 20210000, "släppår");

        List<Models.Season> sea = new ArrayList<>();
        for (int i = 1; i <= 3; i++) {
            Models.Season one = new Models.Season();
            for (int j = 1; i != 2 && j <= 2; j++) { Models.Episode next = new Models.Episode(); next.id = i + "-" + j; one.episodes.add(next); }
            sea.add(one);
        }
        ok("1-2".equals(Models.nextEpisode(sea, "1-1").id) && "3-1".equals(Models.nextEpisode(sea, "1-2").id)
                && Models.nextEpisode(sea, "3-2") == null && Models.nextEpisode(sea, "x") == null, "nästa avsnitt");
        Models.Progress at = new Models.Progress();
        at.id = "3-1";
        ok("3-1".equals(Models.episode(sea, at).id) && Models.episode(sea, null) == null, "fortsätt: rätt avsnitt");
        Marks mk = new Marks();
        long min = 60_000, ep = 24 * min;
        ok(!mk.inIntro(0) && mk.endMs(ep) == min && mk.endMs(8 * min) == 30_000 && Marks.filmEndMs(120 * min) == 216_000, "utan markeringar");
        ok(mk.introEnds(95_000, ep) && mk.inIntro(0) && mk.inIntro(90_000) && !mk.inIntro(95_000), "intro från början");
        ok(mk.introStarts(20_000, ep) && !mk.inIntro(10_000) && mk.inIntro(20_000), "intro efter en inledning");
        ok(!mk.introEnds(20 * min, ep) && !mk.creditsStart(min, ep) && mk.to == 95_000 && mk.credits == 0, "fel ställe sparas inte");
        ok(mk.creditsStart(22 * min, ep) && mk.endMs(ep) == 2 * min && mk.endMs(3 * min) == 30_000, "långa eftertexter");

        ok("other".equals(VodFilter.region("NEW IN CINEMA")) && "other".equals(VodFilter.region("PELICULAS DE ACCION"))
                && "in".equals(VodFilter.region("IN | HINDI")) && "se".equals(VodFilter.region("SE FILM")), "ord mitt i är inget land");
        ok(Util.isAdult("18+ Movies") && Util.isAdult("+18") && !Util.isAdult("Kanal 18") && !Util.isAdult("2018+"), "barnlås 18+");
        ok(Util.cleanName("IT: Chapter Two").equals("IT: Chapter Two") && Util.cleanName("SE: Bron").equals("Bron"), "filmnamn");
        ok(Util.netError(new java.io.IOException("HTTP 403")).contains("nekar (403)")
                && Util.netError(new IllegalStateException("Expected BEGIN_ARRAY")).startsWith("Något gick fel"), "svenska fel");
        List<Tidy.Row> mixed = new ArrayList<>();
        for (String n : new String[]{"UK: Sky Sports 1 HD", "DE: Sky Sports 1", "GB| Sky Sports 1 SD"}) {
            Tidy.Row one = new Tidy.Row(); one.sid = n; one.name = n; one.group = "Sport"; mixed.add(one);
        }
        Tidy.run(mixed, new java.util.HashMap<String, String>(), new ArrayList<String>(), new java.util.HashMap<String, String>());
        ok(mixed.get(0).hide == 0 && mixed.get(1).hide == 0 && mixed.get(2).hide == Tidy.DUPLICATE, "samma kanal i två länder");

        ok("mkv".equals(Util.extOf("http://x.test:80/movie/a.b/c/12.mkv")) && "mp4".equals(Util.extOf("http://x.test/series/a/b/12"))
                && "ts".equals(Util.extOf("http://x.test/1.ts?t=1")) && "mp4".equals(Util.extOf(null)), "filtyp ur adress");
        ok("Dolby Vision".equals(Util.hdrLabel("video/dolby-vision", 6)) && "HDR10".equals(Util.hdrLabel("video/hevc", 6))
                && "HLG".equals(Util.hdrLabel("video/hevc", 7)) && "".equals(Util.hdrLabel("video/hevc", 3))
                && "".equals(Util.hdrLabel(null, -1)), "HDR-bricka");
        ok("Dolby Digital+ 5.1".equals(Util.audioLabel("audio/eac3", 6)) && "Dolby Atmos".equals(Util.audioLabel("audio/eac3-joc", 6))
                && "Dolby Digital 2.0".equals(Util.audioLabel("audio/ac3", 2)) && "TrueHD 7.1".equals(Util.audioLabel("audio/true-hd", 8))
                && "AAC 5.1".equals(Util.audioLabel("audio/mp4a-latm", 6)) && "".equals(Util.audioLabel("audio/mp4a-latm", 2))
                && "".equals(Util.audioLabel(null, 6)), "ljudbricka");
        String[] states = {"inprogress", "notstarted", "finished"};
        for (int i = 0; i < 3; i++) {
            FootballFeed.Match late = new FootballFeed.Match();
            late.start = System.currentTimeMillis() - 6 * 3600000L;
            late.status = i == 0 ? "live" : states[i];
            FootballFeed.finish(late, 1);
            FootballFeed.Feed lf = new FootballFeed.Feed();
            lf.matches.add(late);
            ok(lf.liveOnly().matches.size() == (i == 0 ? 1 : 0), "drar ut på tiden: " + states[i]);
        }

        ok(CatalogProgress.eta(0.25, 10000) == 30 && CatalogProgress.eta(0.01, 10000) == 0
                && CatalogProgress.eta(1, 10000) == 0 && CatalogProgress.eta(0.5, 100) == 0, "tid kvar");
        CatalogProgress.start("all");
        ok(CatalogProgress.fraction(0) == -1, "andel okänd");
        CatalogProgress.step(500);
        ok(CatalogProgress.fraction(1000) == 0.5 && CatalogProgress.fraction(100) == 0.99, "andel från förra gången");
        CatalogProgress.save(200);
        CatalogProgress.saved(50);
        ok(CatalogProgress.fraction(1000) == 0.25 && CatalogProgress.saving, "andel sparat");
        CatalogProgress.finish();

        // Order: the filter's countries, then Swedish, British, American; best picture first.
        {
            ok("[uk, se, us]".equals(MatchResolver.order("", "UK, SE", "se").toString()), "filtrets ordning");
            FootballFeed.Match m = match(903, 1, "Arsenal", "Chelsea", "Premier League", at(16, 0), "V Sport 1");
            MatchResolver r = new MatchResolver(Arrays.asList(m), null);
            for (String n : new String[]{"US: Arsenal vs Chelsea 4K", "UK: Arsenal vs Chelsea HD", "SE: V Sport 1 HD",
                    "SE: V Sport 1 4K"}) r.visit(ch(n), "", null);
            StringBuilder got = new StringBuilder();
            for (MatchResolver.Hit h : r.finish(null).get(m.key())) got.append(h.channel.name).append('|');
            ok("SE: V Sport 1 4K|SE: V Sport 1 HD|UK: Arsenal vs Chelsea HD|US: Arsenal vs Chelsea 4K|".equals(got.toString()), "ordning: " + got);

            // What the channel really sent beats what its name says.
            MatchResolver seen = new MatchResolver(Arrays.asList(m), null);
            Models.Channel uhd = ch("SE: V Sport 1 4K"), fhd = ch("SE: V Sport 1 FHD");
            seen.setSeen(java.util.Collections.singletonMap(uhd.id, 720));
            seen.visit(uhd, "", null);
            seen.visit(fhd, "", null);
            ok(seen.finish(null).get(m.key()).get(0).channel == fhd, "verklig bild före namnet");
            ok(MatchResolver.stillTrue(0, 11 * 3600_000L) && !MatchResolver.stillTrue(0, 13 * 3600_000L), "mätningen gäller i 12 timmar");

            ok("[pl, uk, se, us]".equals(MatchResolver.order("pl", "UK, SE", "pl").toString())
                    && "[pl, se, uk, us]".equals(MatchResolver.order("", "", "pl").toString()), "valt land och språkets land först");
            List<String> o = MatchResolver.order("", "", "se");
            ok(MatchResolver.likelyGroup("SE| UNDERHÅLLNING", o, "football") && MatchResolver.likelyGroup("UK| SPORTS", o, "football"), "troliga grupper");
            ok(!MatchResolver.likelyGroup("UK| MOVIES", o, "football") && !MatchResolver.likelyGroup("PL| SPORT", o, "football")
                    && !MatchResolver.likelyGroup("SE| HOCKEY", o, "football"), "otroliga grupper");

            // Nothing in the picked groups: the whole list counts, and asking twice gives the same text.
            FootballFeed.Match v = match(904, 1, "Arsenal", "Chelsea", "Premier League", at(16, 0), "Viaplay");
            MatchResolver w = new MatchResolver(Arrays.asList(v), null);
            MatchResolver.Groups none = (g, sp) -> false;
            w.visit(ch("SE: Viaplay PPV 1"), "", none);
            List<MatchResolver.Hit> maybe = w.finish(none).get(v.key());
            ok(maybe != null && maybe.get(0).score < MatchResolver.LIKELY, "förslag utanför valda grupper");
            w.visit(ch("PL: Arsenal vs Chelsea"), "", none);
            w.finish(none);
            MatchResolver.Hit h = w.finish(none).get(v.key()).get(0);
            ok("PL: Arsenal vs Chelsea".equals(h.channel.name) && h.why.split("utanför").length == 2, "utanför: " + h.why);
        }

        titles();
        proxy();

        // Speed: a large playlist against a full Saturday.
        List<FootballFeed.Match> many = new ArrayList<>();
        for (int i = 0; i < 200; i++) many.add(match(100 + i, 1, "Lag" + i + " FC", "Klubb" + i, "Liga " + i, at(16, 0), "V Sport 1"));
        long t0 = System.nanoTime();
        MatchResolver r = new MatchResolver(many, null);
        for (int i = 0; i < 50000; i++) r.visit(ch("US| Channel " + i + " HD"), "USA", null);
        r.finish(null);
        long ms = (System.nanoTime() - t0) / 1000000;
        ok(ms < 3000, "50 000 kanaler tog " + ms + " ms");
        System.out.println(passed + " rätt, " + failed + " fel, 50 000 kanaler på " + ms + " ms");
        if (failed > 0) System.exit(1);
    }

    private static Models.Movie film(String name, String date) {
        Models.Movie m = new Models.Movie();
        m.id = m.name = name;
        m.released = date;
        return m;
    }

    private static String parts(List<Models.Movie> pool, String name) {
        StringBuilder sb = new StringBuilder();
        for (Models.Movie m : Titles.series(pool, film(name, ""))) sb.append(Titles.title(m.name)).append('/');
        return sb.toString();
    }

    /** Same cases as np-tizen/tests/titles-test.js. */
    private static void titles() {
        String[][] names = {{"|SE| Dune (2021) [4K]", "Dune"}, {"4K - Dune (2021)", "Dune"}, {"EN: Dune 2021", "Dune"}, {"Dune.", "Dune."},
                {"300: Rise of an Empire (2014)", "300: Rise of an Empire"}, {"(500) Days of Summer (2009)", "(500) Days of Summer"},
                {"1917 (2019)", "1917"}, {"Wonder Woman 1984 (2020) HD", "Wonder Woman 1984"}, {"Blade Runner 2049", "Blade Runner 2049"},
                {"X-Men (2000) MULTI", "X-Men"}, {"NF | Heat 1080p HEVC (1995)", "Heat"}, {"4K", "4K"}, {"", ""}};
        matchClock();
        long day = 24 * 3600_000L;
        ok(Leftovers.old("", "football_2026-12-20_1.json", 3 * day) && Leftovers.old("update", "np-iptv-2.8.0.apk", 3 * day)
                && !Leftovers.old("update", "np-iptv-2.9.0.apk", day) && !Leftovers.old("", "guide_1.xml", 3 * day)
                && Leftovers.old("", "guide_1.xml", 15 * day), "städning: bara gamla filer");
        long mb = 1024 * 1024;
        ok(Util.videoRoom(512 * mb, 0, 8000 * mb) == 512 * mb && Util.videoRoom(512 * mb, 300 * mb, 900 * mb) == 176 * mb
                && Util.videoRoom(512 * mb, 100 * mb, 500 * mb) == 0, "sparad video: lämnar 1 GB ledigt");
        ok("Munchkin Donut / Bread's".equals(Titles.episode("Bread Barbershop - S01E02 - Munchkin Donut / Bread's")), "avsnitt: serienamn och nummer bort");
        ok("Pilot".equals(Titles.episode("Pilot")) && Titles.episode("Serie S01E02").isEmpty(), "avsnitt: utan nummer eller namn");
        for (String[] x : names) ok(x[1].equals(Titles.title(x[0])), "titel: " + x[0] + " -> " + Titles.title(x[0]));
        ok(Titles.key(film("SE | Dune (2021)", "")).equals(Titles.key(film("Dune 4K HDR", "2021-09-15"))), "samma film");
        ok(!Titles.key(film("Dune (1984)", "")).equals(Titles.key(film("Dune (2021)", ""))), "nyinspelning");
        ok(Titles.key(film("Fast & Furious (2009)", "")).equals(Titles.key(film("EN - Fast and Furious (2009)", ""))), "& och and");
        ok(Titles.key(film("Am\u00e9lie (2001)", "")).equals(Titles.key(film("Amelie (2001)", ""))), "accenter");
        String[][] labels = {{"|SE| Dune (2021) [4K] HDR", "SE \u00b7 4K \u00b7 HDR"}, {"Dune (2021)", ""}, {"4K - Dune (2021)", "4K"},
                {"NORDIC | Dune FHD", "Full HD \u00b7 Nordisk"}, {"Dune (2021) (Extended)", "Extended"}, {"Dune SWESUB", "Svensk text"}};
        for (String[] x : labels) ok(x[1].equals(Titles.label(x[0])), "version: " + x[0] + " -> " + Titles.label(x[0]));
        ok(Titles.labels(Arrays.asList("Dune 4K", "Dune", "SE | Dune", "SE | Dune", "Dune"), Arrays.asList("", "Action", "Nytt", "Nytt", ""))
                .equals(Arrays.asList("4K", "Action", "SE \u00b7 Nytt", "SE \u00b7 Nytt (2)", "Version")), "versionsknappar");
        ok(Titles.query(film("Fast & Furious 6 (2013)", "")).equals("fast furious"), "sökning på serien");
        java.util.Map<String, List<Models.Movie>> seen = new java.util.HashMap<>();
        ok(Titles.unique(Arrays.asList(film("Dune (2021)", ""), film("Dune (2021) 4K", ""), film("Heat (1995)", "")), seen).size() == 2
                && Titles.unique(Arrays.asList(film("SE | Heat (1995)", "")), seen).isEmpty(), "en ruta per film");
        List<Models.Movie> pool = new ArrayList<>();
        for (String n : new String[]{"Harry Potter and the Goblet of Fire (2005)", "SE | Harry Potter och de vises sten (2001)",
                "4K - Harry Potter and the Goblet of Fire (2005)", "Harry Potter and the Chamber of Secrets (2002)", "Rocky II (1979)",
                "Rocky (1976)", "Rocky Mountain (1950)", "Alien (1979)", "Alien: Covenant (2017)", "Aliens (1986)", "Alien Nation (1988)",
                "Heat (1995)", "Heat (1986)", "The Box (2009)", "The Box Trolls (2014)", "Toy Story 3", "Toy Story", "Toy Story 2",
                "Beauty and the Beast (2017)", "Beauty Shop (2005)", "Apollo 13 (1995)", "Apollo 18 (2011)"}) pool.add(film(n, ""));
        ok(parts(pool, "Harry Potter and the Chamber of Secrets (2002)").equals("Harry Potter och de vises sten/Harry Potter and the Chamber of Secrets/"
                + "Harry Potter and the Goblet of Fire/"), "Harry Potter i ordning");
        ok(parts(pool, "Rocky II (1979)").equals("Rocky/Rocky II/"), "Rocky");
        ok(parts(pool, "Alien (1979)").equals("Alien/Alien: Covenant/"), "Alien");
        ok(parts(pool, "Toy Story 2").equals("Toy Story/Toy Story 2/Toy Story 3/"), "utan \u00e5rtal");
        for (String n : new String[]{"Heat (1995)", "The Box (2009)", "Beauty and the Beast (2017)", "Apollo 13 (1995)"}) {
            ok(parts(pool, n).isEmpty(), "ensam film: " + n);
        }
        ok(Titles.versions(pool, film("Harry Potter and the Goblet of Fire (2005)", "")).size() == 2, "versioner");
    }

    private static String proxyOf(String typed, String port) {
        Net.Config c = new Net.Config();
        c.type = "http";
        return Net.parse(typed, port, c) ? c.type + " " + c.host + " " + c.port + " " + c.user + " " + c.pass : "nej";
    }

    private static void proxy() {
        ok(proxyOf("10.0.0.5", "8080").equals("http 10.0.0.5 8080  "), "adress och port");
        ok(proxyOf("socks5://kalle:a:b@proxy.se:1080", "").equals("socks proxy.se 1080 kalle a:b"), "hel proxyadress");
        ok(proxyOf("proxy.se:3128/", "1").equals("http proxy.se 3128  "), "port i adressen");
        ok(proxyOf("", "80").equals("nej") && proxyOf("proxy.se", "").equals("nej") && proxyOf("proxy.se", "70000").equals("nej"), "ofullst\u00e4ndig proxy");
        Exception down = new Net.ProxyDown(new java.net.ConnectException("refused"));
        ok(!HostPlan.down(new RuntimeException(down), 0) && HostPlan.down(new java.net.ConnectException(), 0), "trasig proxy \u00e4r inte trasig host");
        Net.Tries t = new Net.Tries();
        ok(t.more("a", 0) && t.more("a", 1) && t.more("a", 2) && !t.more("a", 3) && t.more("b", 4) && t.more("a", 9000), "fel l\u00f6senord f\u00f6rs\u00f6ker tre g\u00e5nger");
        ok(Net.local("127.0.0.1") && !Net.local("10.0.0.5"), "bara den egna enheten g\u00e5r f\u00f6rbi proxyn");
    }

    private static void matchClock() {
        MatchClock c = new MatchClock("1");
        long k = 1_798_315_237_000L;   // 20:00:37
        c.first = k;
        c.pause = k + 2_899_000;
        c.second = k + 3_858_000;
        ok(c.text(k - 1).isEmpty() && c.text(k + 999_000).equals("16:39"), "matchklocka: första halvlek " + c.text(k + 999_000));
        ok(c.text(k + 50 * 60_000L).equals("paus") && c.at(k + 50 * 60_000L) == 50 * 60_000L, "matchklocka: paus");
        ok(c.text(c.second + 672_000).equals("56:12"), "matchklocka: andra halvlek");
        java.util.List<FootballFeed.Match> all = new java.util.ArrayList<>();
        all.add(null);
        for (String t : new String[]{"Newcastle United - Manchester City", "Sweden - Norway", "Leeds United - Fulham"}) {
            FootballFeed.Match m = new FootballFeed.Match();
            m.title = t;
            m.start = k;
            all.add(m);
        }
        FootballFeed.Match m = new FootballFeed.Match();
        m.start = k;
        m.title = "Newcastle - Manchester City";
        ok(MatchClock.pick(all, m) == 1, "matchklocka: rätt match");
        m.title = "Leeds - Okänt lag";
        ok(MatchClock.pick(all, m) == 3, "matchklocka: ett lag räcker när det är ensamt");
        m.title = "Malmö FF - AIK";
        ok(MatchClock.pick(all, m) == -1, "matchklocka: okänd match");
        m.title = "Newcastle - Manchester City";
        m.start = k + 3_600_000;
        ok(MatchClock.pick(all, m) == -1, "matchklocka: annan tid");
        ok("1 min 12 s".equals(MatchClock.words(72)) && "45 s".equals(MatchClock.words(45)), "matchklocka: ord");
    }
}
