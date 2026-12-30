package com.xpeng.mengcong;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * 当前天气：走 open-meteo 免费接口（不用 key），默认坐标中山，可用 prefs 的 wx_lat/wx_lon 改。
 * 只关心「有没有在下雨 / 下雪」和强度，用来给背景加雨丝、雪花特效。
 * 网络不通时沿用上次缓存（存 prefs），不会把特效突然清掉。
 */
public final class Weather {

    public static final int NONE = 0, RAIN = 1, SNOW = 2;

    /** 天气状况：NONE / RAIN / SNOW */
    public static volatile int kind = NONE;
    /** 强度 0~1，决定雨丝 / 雪花的密度和尺寸 */
    public static volatile float intensity = 0f;
    /** 气温，摄氏度；用来判断要不要飘雪（<2℃ 且降水时） */
    public static volatile float tempC = 15f;
    /** 原始 WMO 天气码，排查用 */
    public static volatile int code = -1;
    public static volatile String lastErr = "";
    /** 自动定位到的城市名（走 IP 定位，不用定位权限） */
    public static volatile String city = "";
    private static volatile long cityAt = 0L;
    private static volatile long cityNextAt = 0L;   // 定位失败后的退避截止时间
    private static volatile int cityFail = 0;
    private static volatile int prevKind = NONE;
    private static volatile long prevUntil = 0L;
    public static volatile long gotAt = 0L;

    private static final long POLL_MS = 10 * 60 * 1000L;   // 正常 10 分钟刷一次
    private static final long RETRY_MS = 90 * 1000L;       // 失败 90 秒后重试
    private static volatile long nextAt = 0L;
    private static volatile boolean running = false;
    private static SharedPreferences sp;

    private Weather() { }

    public static void start(Context ctx) {
        if (running) return;
        running = true;
        try {
            sp = ctx.getApplicationContext().getSharedPreferences("pet", Context.MODE_PRIVATE);
            // 先读上次的结果，开机没网也能接着显示
            kind = sp.getInt("wx_kind", NONE);
            intensity = sp.getFloat("wx_int", 0f);
            tempC = sp.getFloat("wx_temp", 15f);
            code = sp.getInt("wx_code", -1);
            city = sp.getString("wx_city", "");
        } catch (Throwable ignore) { }
        Thread th = new Thread(new Runnable() {
            @Override
            public void run() {
                while (running) {
                    long now = System.currentTimeMillis();
                    if (now - cityAt > 6 * 3600 * 1000L && now >= cityNextAt) {
                        if (resolveCity()) {
                            cityFail = 0;
                            cityNextAt = 0L;
                            nextAt = 0L;          // 坐标变了，马上去取新地方的天气
                        } else {
                            // 失败退避：2 / 4 / 8 / 16 / 32 分钟，封顶 30 分钟（以前不管失败每 5 秒重试一次）
                            cityFail++;
                            long wait = 2 * 60 * 1000L * (1L << Math.min(cityFail - 1, 4));
                            if (wait > 30 * 60 * 1000L) wait = 30 * 60 * 1000L;
                            cityNextAt = System.currentTimeMillis() + wait;
                        }
                    }
                    if (now >= nextAt) {
                        boolean ok = fetch();
                        nextAt = System.currentTimeMillis() + (ok ? POLL_MS : RETRY_MS);
                    }
                    try {
                        Thread.sleep(5000L);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
            }
        }, "MengCongWeather");
        th.setDaemon(true);
        th.start();
    }

    /** 立刻重新取一次（设置页点了徽标时用） */
    public static void refresh() {
        nextAt = 0L;
        cityAt = 0L;
        cityNextAt = 0L;
        cityFail = 0;
    }

    /** 当前城市名，取不到就空字符串 */
    public static String cityNow() {
        return city == null ? "" : city;
    }

    /** 设置页「效果预览」：手动强制飘一段雨 / 雪，不依赖真实天气 */
    public static void preview(int k, long ms) {
        prevKind = k;
        prevUntil = System.currentTimeMillis() + ms;
    }

    public static boolean previewing() {
        return System.currentTimeMillis() < prevUntil;
    }

    /** 实际该显示的效果：预览优先，其次真实天气 */
    public static int kindNow() {
        return previewing() ? prevKind : kind;
    }

    public static float intensityNow() {
        return previewing() ? 0.78f : intensity;
    }

    /**
     * 用出口 IP 反查城市和经纬度（不需要定位权限）；失败就保持中山。
     * 以前只用 http://ip-api.com，targetSdk 34 默认禁明文，请求永远被拒，城市名一直取不到。
     * 现在优先 https 接口（ipwho.is / ipinfo.io），最后才用 http 的 ip-api.com 兜底
     * （res/xml/network_security_config.xml 只对这一个域放行明文）。
     */
    private static boolean resolveCity() {
        if (tryCity("https://ipwho.is/?lang=zh-CN", 1)) return true;
        if (tryCity("https://ipinfo.io/json", 2)) return true;
        if (tryCity("http://ip-api.com/json/?lang=zh-CN&fields=status,city,lat,lon", 3)) return true;
        lastErr = "city failed";
        return false;
    }

    /** mode：1=ipwho.is 2=ipinfo.io 3=ip-api.com；成功后写回 prefs（wx_lat / wx_lon / wx_city） */
    private static boolean tryCity(String url, int mode) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(6000);
            c.setReadTimeout(6000);
            c.setRequestProperty("User-Agent", "MengCong/3.0.6");
            c.setRequestProperty("Accept", "application/json");
            if (c.getResponseCode() != 200) return false;
            StringBuilder sb = new StringBuilder();
            BufferedReader br = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"));
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
            br.close();
            JSONObject o = new JSONObject(sb.toString());
            String cn;
            double la, lo;
            if (mode == 1) {
                if (!o.optBoolean("success", false)) return false;
                cn = o.optString("city", "");
                la = o.optDouble("latitude", 0d);
                lo = o.optDouble("longitude", 0d);
            } else if (mode == 2) {
                cn = o.optString("city", "");
                String loc = o.optString("loc", "");
                int comma = loc.indexOf(',');
                if (comma <= 0) return false;
                la = Double.parseDouble(loc.substring(0, comma).trim());
                lo = Double.parseDouble(loc.substring(comma + 1).trim());
            } else {
                if (!"success".equals(o.optString("status"))) return false;
                cn = o.optString("city", "");
                la = o.optDouble("lat", 0d);
                lo = o.optDouble("lon", 0d);
            }
            if (la == 0d && lo == 0d) return false;
            city = cn;
            if (sp != null) {
                sp.edit().putFloat("wx_lat", (float) la).putFloat("wx_lon", (float) lo)
                        .putString("wx_city", city).apply();
            }
            cityAt = System.currentTimeMillis();
            return true;
        } catch (Throwable e) {
            return false;
        } finally {
            try {
                if (c != null) c.disconnect();
            } catch (Throwable ignore) { }
        }
    }

    private static float lat() {
        try {
            return sp != null ? sp.getFloat("wx_lat", 22.5176f) : 22.5176f;
        } catch (Throwable e) {
            return 22.5176f;
        }
    }

    private static float lon() {
        try {
            return sp != null ? sp.getFloat("wx_lon", 113.3928f) : 113.3928f;
        } catch (Throwable e) {
            return 113.3928f;
        }
    }

    private static boolean fetch() {
        HttpURLConnection c = null;
        try {
            String u = "https://api.open-meteo.com/v1/forecast?latitude=" + lat()
                    + "&longitude=" + lon()
                    + "&current=weather_code,rain,snowfall,precipitation,temperature_2m"
                    + "&timezone=Asia%2FShanghai";
            c = (HttpURLConnection) new URL(u).openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(8000);
            c.setRequestProperty("User-Agent", "MengCong/3.0.6");
            if (c.getResponseCode() != 200) {
                lastErr = "http " + c.getResponseCode();
                return false;
            }
            StringBuilder sb = new StringBuilder();
            BufferedReader br = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"));
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
            br.close();

            JSONObject o = new JSONObject(sb.toString()).optJSONObject("current");
            if (o == null) {
                lastErr = "no current";
                return false;
            }
            int wc = o.optInt("weather_code", -1);
            float rain = (float) o.optDouble("rain", 0d);
            float snow = (float) o.optDouble("snowfall", 0d);
            float prec = (float) o.optDouble("precipitation", 0d);
            float tp = (float) o.optDouble("temperature_2m", 15d);

            int k = classify(wc, rain, snow, prec, tp);
            float it = level(wc, rain, snow, k);
            code = wc;
            kind = k;
            intensity = it;
            tempC = tp;
            gotAt = System.currentTimeMillis();
            lastErr = "";
            save();
            return true;
        } catch (Throwable e) {
            lastErr = e.getClass().getSimpleName();
            return false;
        } finally {
            try {
                if (c != null) c.disconnect();
            } catch (Throwable ignore) { }
        }
    }

    private static void save() {
        try {
            if (sp == null) return;
            sp.edit().putInt("wx_kind", kind).putFloat("wx_int", intensity)
                    .putFloat("wx_temp", tempC).putInt("wx_code", code).apply();
        } catch (Throwable ignore) { }
    }

    /** WMO 天气码归类；雪优先（低温 + 降水也按雪算） */
    private static int classify(int wc, float rain, float snow, float prec, float tp) {
        if (snow >= 0.05f) return SNOW;
        switch (wc) {
            case 71: case 73: case 75: case 77: case 85: case 86:
                return SNOW;
            default:
                break;
        }
        if (rain >= 0.05f || prec >= 0.1f) {
            if (tp <= 1.0f) return SNOW;
            return RAIN;
        }
        switch (wc) {
            case 51: case 53: case 55: case 56: case 57:
            case 61: case 63: case 65: case 66: case 67:
            case 80: case 81: case 82:
            case 95: case 96: case 99:
                return tp <= 1.0f ? SNOW : RAIN;
            default:
                return NONE;
        }
    }

    /** 强度：雨按 mm/h，雪按 cm/h；只有天气码时按码档位估 */
    private static float level(int wc, float rain, float snow, int k) {
        float v = 0f;
        if (k == RAIN) {
            v = rain / 2.0f;
            if (v <= 0.02f) {
                if (wc == 65 || wc == 82 || wc == 99) v = 0.95f;
                else if (wc == 63 || wc == 81 || wc == 96) v = 0.55f;
                else v = 0.18f;
            }
        } else if (k == SNOW) {
            v = snow / 1.2f;
            if (v <= 0.02f) {
                if (wc == 75 || wc == 86) v = 0.9f;
                else if (wc == 73 || wc == 85) v = 0.6f;
                else v = 0.35f;
            }
        }
        if (v < 0.12f) v = 0.12f;
        if (v > 1f) v = 1f;
        return v;
    }
}
