package com.xpeng.mengcong;

import android.content.Context;
import android.os.IBinder;
import android.os.Parcel;
import android.os.SystemClock;
import android.util.Log;

import java.lang.reflect.Method;

/**
 * 小鹏车机自带的 XuiServiceManager 私有 binder 通道。
 *
 * 链路（参考 P7 SHOW 的接法）：
 *   反射 ServiceManager.getService("XuiServiceManager")
 *     -> IXUIService.transact(1) 传 "mediacenter" -> 拿到 IMediaCenter binder
 *     -> IMediaCenter.transact(19) 当前媒体信息（歌名/歌手）
 *     -> IMediaCenter.transact(53) 当前歌词（LRC 原文）
 *     -> IMediaCenter.transact(20) 播放进度（秒）
 *     -> IMediaCenter.transact(18) 播放状态
 *
 * 这是车机自己的系统服务，普通 APK 直接可调：不需要通知使用权、不需要 root、也不需要 adb。
 * 任何一步失败都只记 lastErr 并置为空闲，由上层退回「按歌名联网找词」的老路。
 */
public final class XuiMedia {

    private static final String TAG = "MengCongXui";

    private static final String XUI_SERVICE_NAME = "XuiServiceManager";
    private static final String DESC_XUI = "com.xiaopeng.xuimanager.IXUIService";
    private static final String DESC_MC = "com.xiaopeng.xuimanager.mediacenter.IMediaCenter";
    private static final int T_GET_XUI_SERVICE = 1;
    private static final int T_MEDIA_INFO = 19;
    private static final int T_LYRIC = 53;
    private static final int T_POSITION = 20;
    private static final int T_PLAY_STATUS = 18;

    /** 采集节拍：400ms 一拍，换来歌词整行不掉、进度不跳 */
    private static final long POLL_MS = 400L;
    /** 超过这个时间没成功拉到数据，就认为通道失效 */
    private static final long FRESH_MS = 15000L;

    private static volatile String sTitle = "";
    private static volatile String sArtist = "";
    private static volatile String sLrc = "";
    private static volatile long sRawPosMs = -1L;
    private static volatile long sRawAt = 0L;
    private static volatile long sShownPosMs = 0L;
    private static volatile long sShownAt = 0L;
    private static volatile long sDurMs = -1L;
    private static volatile int sStatus = -1;
    private static volatile long sGotAt = 0L;
    private static volatile boolean sStarted = false;
    private static volatile String sErr = "未启动";

    private static IBinder mc = null;

    private XuiMedia() { }

    /* ---------------- 对外查询 ---------------- */

    /** 通道是否活着（15 秒内拿到过数据） */
    public static boolean ok() {
        long at = sGotAt;
        return at > 0L && SystemClock.elapsedRealtime() - at < FRESH_MS;
    }

    public static String title() { return sTitle == null ? "" : sTitle; }

    public static String artist() { return sArtist == null ? "" : sArtist; }

    /** 车机给的 LRC 原文，没有就是空串 */
    public static String lrc() { return sLrc == null ? "" : sLrc; }

    public static long durationMs() { return sDurMs; }

    public static int playStatus() { return sStatus; }

    /** 当前播放进度（毫秒）：车机只给整秒，这里在两次上报之间做最多 950ms 的平滑外推 */
    public static long positionMs() {
        long base = sShownPosMs;
        long at = sShownAt;
        if (at > 0L) {
            long gap = SystemClock.elapsedRealtime() - at;
            if (gap > 0L) base += Math.min(gap, 950L);
        }
        if (sDurMs > 0L && base > sDurMs) base = sDurMs;
        return base < 0L ? 0L : base;
    }

    /** 诊断：最近一次失败原因，给设置页的自检提示用 */
    public static String lastErr() { return sErr == null ? "" : sErr; }

    /** 强制重连（设置页点徽标时调用） */
    public static void restart() {
        mc = null;
        sGotAt = 0L;
        sErr = "重新连接中";
    }

    /* ---------------- 采集线程 ---------------- */

    public static void start(Context ctx) {
        if (sStarted) return;
        sStarted = true;
        Thread th = new Thread(new Runnable() {
            @Override
            public void run() {
                while (true) {
                    try {
                        pollOnce();
                    } catch (Throwable t) {
                        sErr = "poll:" + shortMsg(t);
                        mc = null;
                    }
                    try {
                        Thread.sleep(POLL_MS);
                    } catch (InterruptedException ie) {
                        return;
                    }
                }
            }
        }, "xui-media");
        th.setDaemon(true);
        th.start();
    }

    private static void pollOnce() {
        if (mc == null) {
            mc = connect();
            if (mc == null) {
                sGotAt = 0L;
                return;
            }
        }
        String title = "";
        String artist = "";
        String[] info = fetchInfo(mc);
        if (info != null) {
            title = info[0];
            artist = info[1];
        }
        String lrc = fetchLrc(mc);
        long[] pos = fetchPosition(mc);
        int st = fetchStatus(mc);

        if (title.length() == 0 && (lrc == null || lrc.length() == 0) && (pos == null || pos.length == 0)) {
            // 服务在但完全没产出：可能连接已死，下次重连
            sErr = "空数据";
            mc = null;
            sGotAt = 0L;
            return;
        }
        if (title.length() > 0) sTitle = title;
        if (artist.length() > 0) sArtist = artist;
        if (lrc != null) sLrc = lrc;
        if (st >= 0) sStatus = st;
        if (pos != null && pos.length >= 1 && pos[0] >= 0) {
            long nowMs = pos[0] * 1000L;
            long el = SystemClock.elapsedRealtime();
            if (nowMs != sRawPosMs) {
                // 前进或跳变（拖进度条 / 切歌）：直接换基准
                sRawPosMs = nowMs;
                sRawAt = el;
                sShownPosMs = nowMs;
                sShownAt = el;
            }
            if (pos.length >= 2 && pos[1] > 0L) sDurMs = pos[1] * 1000L;
        }
        sGotAt = SystemClock.elapsedRealtime();
        sErr = "";
    }

    /* ---------------- binder 调用 ---------------- */

    private static IBinder connect() {
        try {
            Class<?> smCls = Class.forName("android.os.ServiceManager");
            Method get = smCls.getMethod("getService", String.class);
            Object raw = get.invoke(null, XUI_SERVICE_NAME);
            if (!(raw instanceof IBinder)) {
                sErr = "取不到 XuiServiceManager";
                return null;
            }
            IBinder xui = (IBinder) raw;
            Parcel data = Parcel.obtain();
            Parcel reply = Parcel.obtain();
            try {
                data.writeInterfaceToken(DESC_XUI);
                data.writeString("mediacenter");
                if (!xui.transact(T_GET_XUI_SERVICE, data, reply, 0)) {
                    sErr = "IXUIService.transact(1) 失败";
                    return null;
                }
                reply.readException();
                IBinder b = reply.readStrongBinder();
                if (b == null) sErr = "IMediaCenter 为空";
                return b;
            } finally {
                data.recycle();
                reply.recycle();
            }
        } catch (Throwable t) {
            sErr = "connect:" + shortMsg(t);
            Log.w(TAG, "connect fail: " + t);
            return null;
        }
    }

    /** transact(19)：出参 has(int) + MediaInfo（mediaId, 歌名, 专辑, 歌手, ...） */
    private static String[] fetchInfo(IBinder b) {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESC_MC);
            data.writeInt(0);
            if (!b.transact(T_MEDIA_INFO, data, reply, 0)) return null;
            reply.readException();
            if (reply.readInt() == 0) return null;   // 没有当前媒体
            reply.readString();                      // mediaId
            String title = reply.readString();
            reply.readString();                      // album
            String artist = reply.readString();
            title = clean(title);
            artist = clean(artist);
            if (title.length() == 0 && artist.length() == 0) return null;
            return new String[]{title, artist};
        } catch (Throwable t) {
            sErr = "mediaInfo:" + shortMsg(t);
            return null;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    /** transact(53)：出参 has(int) + 占位, 歌名, 占位, 占位, type, 歌词, bundle */
    private static String fetchLrc(IBinder b) {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESC_MC);
            data.writeInt(0);
            if (!b.transact(T_LYRIC, data, reply, 0)) return null;
            reply.readException();
            if (reply.readInt() == 0) return null;   // 这首没词
            reply.readString();                      // 占位
            reply.readString();                      // 歌名
            reply.readString();                      // 占位
            reply.readString();                      // 占位
            String type = reply.readString();        // 期望 lrc
            String lyric = reply.readString();
            try {
                reply.readBundle();                  // 扩展字段不依赖
            } catch (Throwable ignore) { /* 老版本可能没有 */ }
            if (lyric == null || lyric.length() == 0) return null;
            if (type != null && type.length() > 0 && !"lrc".equalsIgnoreCase(type)) return null;
            return lyric;
        } catch (Throwable t) {
            sErr = "lyric:" + shortMsg(t);
            return null;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    /** transact(20)：出参 n(int) + n 个 long；实测 [当前秒, 总时长秒] */
    private static long[] fetchPosition(IBinder b) {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESC_MC);
            data.writeInt(0);
            if (!b.transact(T_POSITION, data, reply, 0)) return null;
            reply.readException();
            int n = reply.readInt();
            if (n <= 0 || n > 16) return null;
            long[] out = new long[n];
            for (int i = 0; i < n; i++) out[i] = reply.readLong();
            return out;
        } catch (Throwable t) {
            sErr = "position:" + shortMsg(t);
            return null;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private static int fetchStatus(IBinder b) {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(DESC_MC);
            data.writeInt(0);
            if (!b.transact(T_PLAY_STATUS, data, reply, 0)) return -1;
            reply.readException();
            return reply.readInt();
        } catch (Throwable t) {
            return -1;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private static String clean(String s) {
        if (s == null) return "";
        String t = s.trim();
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c < 0x20 && c != '\n' && c != '\t') return "";   // 读错位时的乱码保护
            if (c == '\uFFFD') return "";
        }
        return t;
    }

    private static String shortMsg(Throwable t) {
        if (t == null) return "null";
        String m = t.getMessage();
        return m == null || m.length() == 0 ? t.getClass().getSimpleName() : m;
    }
}
