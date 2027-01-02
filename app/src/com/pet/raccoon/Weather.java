package com.xpeng.mengcong;

import android.Manifest;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Looper;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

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
    /** 自动定位到的城市名（v3.0.30 起优先 GPS 定位，拿不到权限/坐标再退回 IP 反查） */
    public static volatile String city = "";
    private static volatile long cityAt = 0L;
    private static volatile long cityNextAt = 0L;   // 定位失败后的退避截止时间
    private static volatile int cityFail = 0;
    private static volatile int prevKind = NONE;
    private static volatile long prevUntil = 0L;
    public static volatile long gotAt = 0L;

    private static final long POLL_MS = 10 * 60 * 1000L;   // 正常 10 分钟刷一次
    private static final long RETRY_MS = 90 * 1000L;       // 失败 90 秒后重试
    private static final long LAST_KNOWN_MAX_AGE = 30 * 60 * 1000L;  // 最后已知位置超过 30 分钟就当过期，不用
    private static final long FIX_WAIT_MS = 8000L;                   // 没有新鲜位置时主动定一次，最多等 8 秒
    private static volatile long nextAt = 0L;
    private static volatile boolean running = false;
    private static SharedPreferences sp;
    private static Context appCtx;

    private Weather() { }

    /** 有没有拿到定位权限（精确或大致都算） */
    public static boolean hasLocationPermission(Context c) {
        if (c == null) return false;
        try {
            return c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                    || c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable e) {
            return false;
        }
    }

    public static void start(Context ctx) {
        if (running) return;
        running = true;
        try {
            appCtx = ctx.getApplicationContext();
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
     * 先 GPS 定位（LocationManager 最后已知位置，不用等卫星；有权限才走），拿不到再 IP 反查兜底。
     * IP 反查的坑：车机流量卡出口在运营商省会机房，人在中山也会被判成广州。
     * IP 接口优先 https（ipwho.is / ipinfo.io），最后才用 http 的 ip-api.com
     * （res/xml/network_security_config.xml 只对这一个域放行明文）。
     */
    private static boolean resolveCity() {
        if (tryGps()) return true;
        if (tryCity("https://ipwho.is/?lang=zh-CN", 1)) return true;
        if (tryCity("https://ipinfo.io/json", 2)) return true;
        if (tryCity("http://ip-api.com/json/?lang=zh-CN&fields=status,city,lat,lon", 3)) return true;
        lastErr = "city failed";
        return false;
    }

    /**
     * GPS 路线：先读系统最后已知位置（GPS / 网络 / 融合里最新的那个），但只看 30 分钟以内的；
     * 没有新鲜的就主动请求一次定位（最多等 8 秒），还拿不到才返回 false 退给 IP 反查。
     */
    private static boolean tryGps() {
        Context c = appCtx;
        if (c == null || !hasLocationPermission(c)) return false;
        try {
            LocationManager lm = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
            if (lm == null) return false;
            Location best = null;
            long now = System.currentTimeMillis();
            for (String p : lm.getProviders(true)) {
                Location l = null;
                try {
                    l = lm.getLastKnownLocation(p);
                } catch (Throwable ignore) { }
                if (l == null) continue;
                long age = now - l.getTime();
                // 太旧的（超过 30 分钟，可能是几天前在外地留下的）不要，否则城市一直错还缓存 6 小时
                if (age > LAST_KNOWN_MAX_AGE || age < -60000L) continue;
                if (best == null || l.getTime() > best.getTime()) best = l;
            }
            if (best == null) best = requestFix(lm);
            if (best == null) return false;
            double la = best.getLatitude();
            double lo = best.getLongitude();
            if (la == 0d && lo == 0d) return false;
            if (Double.isNaN(la) || Double.isNaN(lo)) return false;
            city = nearestCity(la, lo);
            if (sp != null) {
                sp.edit().putFloat("wx_lat", (float) la).putFloat("wx_lon", (float) lo)
                        .putString("wx_city", city).putString("wx_src", "gps").apply();
            }
            cityAt = System.currentTimeMillis();
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    /** 主动请求一次定位（GPS / 网络 / fused 谁先回来用谁），最多等 FIX_WAIT_MS；拿不到返回 null */
    private static Location requestFix(LocationManager lm) {
        final CountDownLatch latch = new CountDownLatch(1);
        final Location[] box = new Location[1];
        LocationListener li = new LocationListener() {
            @Override public void onLocationChanged(Location location) {
                if (location != null && box[0] == null) {
                    box[0] = location;
                    latch.countDown();
                }
            }
            @Override public void onStatusChanged(String provider, int status, Bundle extras) { }
            @Override public void onProviderEnabled(String provider) { }
            @Override public void onProviderDisabled(String provider) { }
        };
        boolean asked = false;
        try {
            List<String> ps = lm.getProviders(true);
            if (ps != null) {
                for (String p : ps) {
                    if (!LocationManager.GPS_PROVIDER.equals(p)
                            && !LocationManager.NETWORK_PROVIDER.equals(p)
                            && !"fused".equals(p)) continue;
                    try {
                        lm.requestSingleUpdate(p, li, Looper.getMainLooper());
                        asked = true;
                    } catch (Throwable ignore) { }
                }
            }
        } catch (Throwable ignore) { }
        if (!asked) return null;
        try {
            latch.await(FIX_WAIT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ignore) { }
        try { lm.removeUpdates(li); } catch (Throwable ignore) { }
        return box[0];
    }

    /** 内置城市坐标表（城市名 + 纬度 + 经度），取球面距离最近的一个 */
    private static final String[][] CITIES = {
            {"中山", "22.52", "113.39"}, {"珠海", "22.27", "113.58"}, {"广州", "23.13", "113.26"},
            {"深圳", "22.54", "114.06"}, {"佛山", "23.02", "113.12"}, {"江门", "22.58", "113.08"},
            {"东莞", "23.02", "113.75"}, {"惠州", "23.11", "114.42"}, {"肇庆", "23.05", "112.47"},
            {"汕头", "23.35", "116.68"}, {"潮州", "23.66", "116.62"}, {"揭阳", "23.55", "116.37"},
            {"汕尾", "22.79", "115.37"}, {"梅州", "24.29", "116.12"}, {"河源", "23.74", "114.70"},
            {"韶关", "24.81", "113.60"}, {"清远", "23.68", "113.06"}, {"云浮", "22.92", "112.04"},
            {"阳江", "21.86", "111.98"}, {"茂名", "21.66", "110.93"}, {"湛江", "21.27", "110.36"},
            {"香港", "22.32", "114.17"}, {"澳门", "22.20", "113.55"}, {"南宁", "22.82", "108.37"},
            {"桂林", "25.27", "110.29"}, {"海口", "20.04", "110.34"}, {"三亚", "18.25", "109.51"},
            {"长沙", "28.23", "112.94"}, {"南昌", "28.68", "115.86"}, {"福州", "26.07", "119.30"},
            {"厦门", "24.48", "118.09"}, {"泉州", "24.87", "118.68"}, {"杭州", "30.27", "120.15"},
            {"宁波", "29.87", "121.55"}, {"温州", "28.00", "120.70"}, {"嘉兴", "30.75", "120.76"},
            {"金华", "29.08", "119.65"}, {"台州", "28.66", "121.42"}, {"绍兴", "30.00", "120.58"},
            {"上海", "31.23", "121.47"}, {"南京", "32.06", "118.80"}, {"苏州", "31.30", "120.58"},
            {"无锡", "31.49", "120.31"}, {"常州", "31.81", "119.97"}, {"南通", "31.98", "120.89"},
            {"徐州", "34.20", "117.28"}, {"合肥", "31.82", "117.23"}, {"武汉", "30.59", "114.31"},
            {"青岛", "36.07", "120.38"}, {"济南", "36.65", "117.12"}, {"郑州", "34.75", "113.63"},
            {"北京", "39.90", "116.41"}, {"天津", "39.08", "117.20"}, {"石家庄", "38.04", "114.51"},
            {"太原", "37.87", "112.55"}, {"呼和浩特", "40.84", "111.75"}, {"沈阳", "41.80", "123.43"},
            {"大连", "38.91", "121.61"}, {"长春", "43.82", "125.32"}, {"哈尔滨", "45.80", "126.53"},
            {"成都", "30.57", "104.07"}, {"重庆", "29.56", "106.55"}, {"贵阳", "26.65", "106.63"},
            {"昆明", "25.04", "102.71"}, {"西安", "34.34", "108.94"}, {"兰州", "36.06", "103.83"},
            {"银川", "38.49", "106.23"}, {"西宁", "36.62", "101.78"}, {"乌鲁木齐", "43.83", "87.62"},
            {"拉萨", "29.65", "91.14"}
    };

    private static String nearestCity(double la, double lo) {
        String bestName = null;
        double bestD = Double.MAX_VALUE;
        double cos = Math.cos(Math.toRadians(la));
        for (int i = 0; i < CITIES.length; i++) {
            try {
                double cl = Double.parseDouble(CITIES[i][1]);
                double co = Double.parseDouble(CITIES[i][2]);
                double dla = la - cl;
                double dlo = (lo - co) * cos;
                double d = dla * dla + dlo * dlo;
                if (d < bestD) {
                    bestD = d;
                    bestName = CITIES[i][0];
                }
            } catch (Throwable ignore) { }
        }
        return bestName == null ? "" : bestName;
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
