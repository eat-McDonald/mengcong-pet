package com.xpeng.mengcong;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 按「歌名 + 歌手」联网找 LRC 歌词，解析成时间轴；内存缓存。
 * 拿不到不算永久失败，30 秒后允许重试（车机刚开机网络还没起来时不至于永远没歌词）。
 */
public class LyricsRepo {

    private static final String TAG = "MengCongLyrics";

    public static class Line {
        public final long ms;
        public final String text;

        Line(long ms, String text) {
            this.ms = ms;
            this.text = text;
        }
    }

    private static final Map<String, List<Line>> READY = new HashMap<String, List<Line>>();
    private static final Set<String> BUSY = new HashSet<String>();
    private static final Map<String, Long> FAILED_AT = new HashMap<String, Long>();
    /** 失败后隔多久允许重试 */
    private static final long RETRY_MS = 30000L;

    private static final Pattern TAG_RE = Pattern.compile("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?\\]");
    /** LRC 头部的制作人员信息，不当歌词显示 */
    private static final Pattern CREDIT = Pattern.compile(
            "^(作词|作曲|编曲|制作人|监制|出品|发行|录音|混音|母带|吉他|贝斯|鼓|键盘|和声|弦乐|"
                    + "词|曲|演唱|原唱|OP|SP|统筹|企划|封面|文案)\\s*[:：]");
    /** 歌名末尾常见的版本后缀，搜歌时去掉更容易命中 */
    private static final Pattern SUFFIX = Pattern.compile(
            "[\\s\\-_]*[(（\\[【][^)）\\]】]{0,24}(session|live|remix|version|版|现场|伴奏|纯音乐|"
                    + "feat\\.?[^)）\\]】]*|with[^)）\\]】]*)[)）\\]】]",
            Pattern.CASE_INSENSITIVE);

    private static String key(String title, String artist) {
        return title + "|" + artist;
    }

    /** 已经拿到的歌词，没有就返回 null */
    public static List<Line> get(String title, String artist) {
        synchronized (READY) {
            return READY.get(key(title, artist));
        }
    }

    /** 没有就后台去拿，重复调用不会重复请求 */
    public static void request(final String title, final String artist) {
        if (title == null || title.length() == 0) return;
        final String k = key(title, artist);
        synchronized (READY) {
            if (READY.containsKey(k) || BUSY.contains(k)) return;
            Long f = FAILED_AT.get(k);
            if (f != null && System.currentTimeMillis() - f.longValue() < RETRY_MS) return;
            BUSY.add(k);
        }
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                List<Line> out = null;
                try {
                    out = fetch(title, artist == null ? "" : artist);
                } catch (Throwable e) {
                    Log.w(TAG, "fetch fail " + title + " / " + artist + " : " + e);
                }
                synchronized (READY) {
                    BUSY.remove(k);
                    if (out != null && !out.isEmpty()) {
                        READY.put(k, out);
                        FAILED_AT.remove(k);
                        Log.i(TAG, "ok " + title + " lines=" + out.size());
                    } else {
                        FAILED_AT.put(k, Long.valueOf(System.currentTimeMillis()));
                        Log.i(TAG, "no lyric " + title + " / " + artist);
                    }
                }
            }
        }, "lyrics-" + k.hashCode());
        t.setDaemon(true);
        t.start();
    }

    private static List<Line> fetch(String title, String artist) throws Exception {
        String cleanTitle = clean(title);
        String cleanArtist = artist == null ? "" : artist.trim();
        List<Line> out = fetchOnce(cleanTitle, cleanArtist);
        if (out == null || out.isEmpty()) {
            // 带歌手搜不到就只按歌名再搜一次
            if (cleanArtist.length() > 0) out = fetchOnce(cleanTitle, "");
        }
        return out;
    }

    private static List<Line> fetchOnce(String title, String artist) throws Exception {
        String kw = artist.length() == 0 ? title : (title + " " + artist);
        String sUrl = "https://music.163.com/api/search/get/web?type=1&offset=0&total=true&limit=8&s="
                + URLEncoder.encode(kw, "UTF-8");
        JSONObject sr = new JSONObject(http(sUrl));
        JSONObject res = sr.optJSONObject("result");
        if (res == null) {
            Log.i(TAG, "search no result obj kw=" + kw);
            return null;
        }
        JSONArray songs = res.optJSONArray("songs");
        if (songs == null || songs.length() == 0) {
            Log.i(TAG, "search 0 songs kw=" + kw);
            return null;
        }

        int n = Math.min(8, songs.length());
        String nt = norm(title), na = norm(artist);
        int[] score = new int[n];
        Integer[] order = new Integer[n];
        for (int i = 0; i < n; i++) {
            order[i] = Integer.valueOf(i);
            JSONObject so = songs.optJSONObject(i);
            if (so == null) continue;
            String nm = norm(so.optString("name", ""));
            StringBuilder ar = new StringBuilder();
            JSONArray ars = so.optJSONArray("artists");
            if (ars != null) {
                for (int j = 0; j < ars.length(); j++) {
                    JSONObject o = ars.optJSONObject(j);
                    if (o != null) ar.append(norm(o.optString("name", "")));
                }
            }
            int sc = 0;
            if (na.length() > 0 && ar.indexOf(na) >= 0) sc += 3;
            if (nt.length() > 0 && nm.indexOf(nt) >= 0) sc += 3;
            if (nm.indexOf("伴奏") >= 0 || nm.indexOf("纯音乐") >= 0 || nm.indexOf("cover") >= 0
                    || nm.indexOf("原唱") >= 0 || nm.indexOf("remix") >= 0 || nm.indexOf("翻唱") >= 0) {
                sc -= 5;
            }
            score[i] = sc;
        }
        for (int i = 0; i < n; i++) {
            for (int j = i + 1; j < n; j++) {
                if (score[order[j].intValue()] > score[order[i].intValue()]) {
                    Integer tmp = order[i];
                    order[i] = order[j];
                    order[j] = tmp;
                }
            }
        }
        int tries = Math.min(5, n);
        for (int k = 0; k < tries; k++) {
            JSONObject song = songs.optJSONObject(order[k].intValue());
            if (song == null) continue;
            long id = song.optLong("id");
            if (id <= 0) continue;
            JSONObject ly;
            try {
                ly = new JSONObject(http("https://music.163.com/api/song/lyric?id=" + id + "&lv=1&kv=1&tv=-1"));
            } catch (Throwable t) {
                Log.w(TAG, "lyric http fail id=" + id + " : " + t);
                continue;
            }
            JSONObject jo = ly.optJSONObject("lrc");
            if (jo == null) continue;
            String raw = jo.optString("lyric", "");
            List<Line> lines = parse(raw);
            Log.i(TAG, "try id=" + id + " name=" + song.optString("name", "") + " raw=" + raw.length()
                    + " lines=" + lines.size() + " score=" + score[order[k].intValue()]);
            if (!lines.isEmpty()) return lines;
        }
        return null;
    }

    /** 去掉歌名里的版本后缀、括号说明，提高搜索命中率 */
    private static String clean(String title) {
        String t = title;
        if (t == null) return "";
        t = SUFFIX.matcher(t).replaceAll(" ");
        int p = t.indexOf(" - ");
        if (p > 0) t = t.substring(0, p);
        t = t.replaceAll("\\s+", " ").trim();
        return t.length() == 0 ? title.trim() : t;
    }

    /** 解析 LRC：一行可带多个时间标签；无时间轴的纯文字行、制作人员信息都丢掉 */
    static List<Line> parse(String lrc) {
        List<Line> out = new ArrayList<Line>();
        if (lrc == null || lrc.length() == 0) return out;
        String[] rows = lrc.split("\n");
        for (String row : rows) {
            if (row == null) continue;
            String s = row.trim();
            if (s.length() == 0) continue;
            Matcher m = TAG_RE.matcher(s);
            List<Long> times = new ArrayList<Long>();
            int end = -1;
            while (m.find()) {
                long min = Long.parseLong(m.group(1));
                long sec = Long.parseLong(m.group(2));
                long frac = 0L;
                String f = m.group(3);
                if (f != null) {
                    if (f.length() == 1) frac = Long.parseLong(f) * 100L;
                    else if (f.length() == 2) frac = Long.parseLong(f) * 10L;
                    else frac = Long.parseLong(f.substring(0, 3));
                }
                times.add(Long.valueOf(min * 60000L + sec * 1000L + frac));
                end = m.end();
            }
            if (times.isEmpty() || end < 0) continue;
            String text = s.substring(end).trim();
            if (text.length() == 0 || text.startsWith("//")) continue;
            if (CREDIT.matcher(text).find()) continue;
            for (Long t : times) out.add(new Line(t.longValue(), text));
        }
        out.sort(new java.util.Comparator<Line>() {
            @Override
            public int compare(Line a, Line b) {
                return a.ms < b.ms ? -1 : (a.ms > b.ms ? 1 : 0);
            }
        });
        return out;
    }

    /** 只保留中文、字母、数字，用来做包含判断 */
    private static String norm(String s) {
        if (s == null) return "";
        String t = s.toLowerCase();
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (Character.isLetterOrDigit(c)) b.append(c);
        }
        return b.toString();
    }

    private static String http(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(6000);
            c.setReadTimeout(8000);
            c.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36");
            c.setRequestProperty("Referer", "https://music.163.com/");
            c.setRequestProperty("Cookie", "appver=2.9.7; os=android");
            int code = c.getResponseCode();
            StringBuilder sb = new StringBuilder();
            BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"));
            try {
                String l;
                while ((l = r.readLine()) != null) sb.append(l);
            } finally {
                r.close();
            }
            Log.i(TAG, "http " + code + " len=" + sb.length() + " " + url);
            return sb.toString();
        } finally {
            c.disconnect();
        }
    }
}
