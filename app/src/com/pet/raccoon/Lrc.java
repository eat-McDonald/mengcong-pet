package com.xpeng.mengcong;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * LRC 解析 + 当前行选取。
 * 选行规则照 P7 SHOW 的做法：前视 800ms 取「时间 &lt;= 进度+800ms」的最后一条；
 * 记住上一次的行号只向前推进，进度往回拖（拖进度条 / 重播）时自动重新找。
 */
public final class Lrc {

    /** 前视量：让歌词比人声早一点跳，眼睛看着才跟得上 */
    public static final long LEAD_MS = 800L;

    public static final class Line {
        public final long ms;
        public final String text;

        Line(long ms, String text) {
            this.ms = ms;
            this.text = text;
        }
    }

    private static final Pattern TAG =
            Pattern.compile("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?\\]");
    /** 作词/作曲这类制作信息，当歌词显示会很怪 */
    private static final Pattern CREDIT = Pattern.compile(
            "^(作词|作曲|编曲|制作人|监制|出品|发行|录音|混音|母带|吉他|贝斯|鼓|键盘|和声|弦乐|"
                    + "词|曲|演唱|原唱|OP|SP|统筹|企划|封面|文案|by|By)\\s*[:：]");

    private Lrc() { }

    /** 解析 LRC；一行多个时间标签会展开成多行，无时间轴的纯文字行丢掉 */
    public static List<Line> parse(String raw) {
        List<Line> out = new ArrayList<Line>();
        if (raw == null || raw.length() == 0) return out;
        String[] rows = raw.split("\r?\n");
        Matcher m = TAG.matcher("");
        for (int r = 0; r < rows.length; r++) {
            String row = rows[r];
            if (row == null) continue;
            String s = row.trim();
            if (s.length() == 0) continue;
            m.reset(s);
            List<Long> times = new ArrayList<Long>(2);
            int end = -1;
            while (m.find()) {
                long min = num(m.group(1));
                long sec = num(m.group(2));
                long frac = 0L;
                String f = m.group(3);
                if (f != null && f.length() > 0) {
                    if (f.length() == 1) frac = num(f) * 100L;
                    else if (f.length() == 2) frac = num(f) * 10L;
                    else frac = num(f.substring(0, 3));
                }
                times.add(Long.valueOf(min * 60000L + sec * 1000L + frac));
                end = m.end();
            }
            if (times.isEmpty() || end < 0) continue;
            String text = s.substring(end).trim();
            if (text.length() == 0 || text.startsWith("//")) continue;
            if (CREDIT.matcher(text).find()) continue;
            for (int i = 0; i < times.size(); i++) {
                out.add(new Line(times.get(i).longValue(), text));
            }
        }
        sort(out);
        return out;
    }

    /** 选当前行；返回 -1 表示进度还没到第一句（调用方自己决定要不要显示第一句） */
    public static int pick(List<Line> list, long posMs, int lastIdx) {
        int n = list.size();
        if (n <= 0) return -1;
        long limit = posMs + LEAD_MS;
        int start = 0;
        if (lastIdx >= 0 && lastIdx < n) {
            Line last = list.get(lastIdx);
            if (posMs + 1500L < last.ms) {
                start = 0;                       // 进度被往回拖：从头重新找
            } else if (last.ms <= limit) {
                start = lastIdx;                 // 正常往前走：从上次那行起算
            }
        }
        int idx = -1;
        for (int i = start; i < n && list.get(i).ms <= limit; i++) idx = i;
        return idx;
    }

    /** 是否一首歌的时间轴（首尾有时间、行数不像乱码） */
    public static boolean usable(List<Line> list) {
        if (list == null || list.size() < 4) return false;
        long last = list.get(list.size() - 1).ms;
        return last >= 8000L;
    }

    private static void sort(List<Line> out) {
        for (int i = 1; i < out.size(); i++) {
            Line key = out.get(i);
            int j = i - 1;
            while (j >= 0 && out.get(j).ms > key.ms) {
                out.set(j + 1, out.get(j));
                j--;
            }
            out.set(j + 1, key);
        }
    }

    private static long num(String s) {
        if (s == null || s.length() == 0) return 0L;
        try {
            return Long.parseLong(s);
        } catch (Throwable t) {
            return 0L;
        }
    }
}
