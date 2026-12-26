package com.xpeng.mengcong;

import android.app.Notification;
import android.content.ComponentName;
import android.content.Context;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.util.Log;

import java.util.List;

/**
 * 读出「车机现在在放哪首歌」。
 * 两条路：① 每秒轮询系统里活着的 MediaSession（主流播放器都能抓到，进度也准）；
 * ② 播放器通知里的 MediaSession 兜底。
 * 都需要用户在系统设置里给本 App 打开「通知使用权」。
 */
public class MediaWatcher extends NotificationListenerService {

    private static final String TAG = "MengCongMedia";

    private static volatile String sTitle = "";
    private static volatile String sArtist = "";
    private static volatile String sPkg = "";
    private static volatile long sPosMs = 0L;
    private static volatile long sPosAt = 0L;
    private static volatile long sDurMs = 0L;
    private static volatile boolean sPlaying = false;
    private static volatile long sSeq = 0L;
    /** 最近一次收到播放器通知的时刻（elapsedRealtime），通知比轮询新鲜 */
    private static volatile long sNotifAt = 0L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable poller = new Runnable() {
        @Override
        public void run() {
            pollSessions();
            handler.postDelayed(this, 1000);
        }
    };

    /** 通知使用权有没有打开 */
    public static boolean hasAccess(Context ctx) {
        try {
            String flat = android.provider.Settings.Secure.getString(ctx.getContentResolver(),
                    "enabled_notification_listeners");
            if (flat == null || flat.length() == 0) return false;
            ComponentName cn = new ComponentName(ctx, MediaWatcher.class);
            return flat.contains(cn.flattenToString())
                    || flat.contains(cn.flattenToShortString())
                    || flat.contains(ctx.getPackageName());
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean playing() {
        return sPlaying && sTitle.length() > 0;
    }

    public static String title() { return sTitle; }

    public static String artist() { return sArtist; }

    /** 换歌序号，变了说明是另一首 */
    public static long seq() { return sSeq; }

    /** 当前播放进度（毫秒）：按播放状态自己往前走 */
    public static long positionMs() {
        long base = sPosMs;
        if (sPlaying) base += SystemClock.elapsedRealtime() - sPosAt;
        if (sDurMs > 0 && base > sDurMs) base = sDurMs;
        return base < 0 ? 0L : base;
    }

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        Log.i(TAG, "listener connected");
        handler.removeCallbacks(poller);
        handler.post(poller);
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(poller);
        super.onDestroy();
    }

    /** 轮询所有活着的 MediaSession，取正在播放的那个 */
    private void pollSessions() {
        // 通知刚更新过就信通知，别让轮询把它盖掉
        if (SystemClock.elapsedRealtime() - sNotifAt < 3000L) return;
        try {
            MediaSessionManager msm = (MediaSessionManager) getSystemService(Context.MEDIA_SESSION_SERVICE);
            if (msm == null) return;
            List<MediaController> list = msm.getActiveSessions(new ComponentName(this, MediaWatcher.class));
            if (list == null || list.isEmpty()) return;
            MediaController best = null;
            for (int i = 0; i < list.size(); i++) {
                MediaController mc = list.get(i);
                if (mc == null) continue;
                PlaybackState ps = mc.getPlaybackState();
                boolean on = ps != null && ps.getState() == PlaybackState.STATE_PLAYING;
                if (on) {
                    best = mc;
                    break;
                }
                if (best == null && mc.getMetadata() != null) best = mc;
            }
            if (best != null) take(best, "");
        } catch (Throwable t) {
            Log.w(TAG, "poll failed: " + t);
        }
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null) return;
        Notification n = sbn.getNotification();
        if (n == null) return;
        Bundle ex = n.extras;
        if (ex == null) return;
        Object raw = ex.getParcelable(Notification.EXTRA_MEDIA_SESSION);
        if (!(raw instanceof MediaSession.Token)) return;
        MediaController mc = new MediaController(this, (MediaSession.Token) raw);
        if (mc.getMetadata() == null) return;
        take(mc, sbn.getPackageName());
        sNotifAt = SystemClock.elapsedRealtime();
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        if (sbn == null || !sbn.getPackageName().equals(sPkg)) return;
        Notification n = sbn.getNotification();
        if (n == null || n.extras == null) return;
        Object raw = n.extras.getParcelable(Notification.EXTRA_MEDIA_SESSION);
        if (!(raw instanceof MediaSession.Token)) return;
        sPlaying = false;
    }

    private void take(MediaController mc, String pkg) {
        try {
            MediaMetadata md = mc.getMetadata();
            if (md == null) return;
            String title = text(md.getText(MediaMetadata.METADATA_KEY_TITLE));
            if (title.length() == 0) return;
            String artist = text(md.getText(MediaMetadata.METADATA_KEY_ARTIST));
            if (artist.length() == 0) artist = text(md.getText(MediaMetadata.METADATA_KEY_ALBUM_ARTIST));
            PlaybackState st = mc.getPlaybackState();
            boolean playing = st != null && st.getState() == PlaybackState.STATE_PLAYING;
            long pos = st != null ? st.getPosition() : 0L;
            long dur = md.getLong(MediaMetadata.METADATA_KEY_DURATION);
            push(pkg.length() == 0 ? sPkg : pkg, title, artist, pos, dur, playing);
        } catch (Throwable t) {
            Log.w(TAG, "take failed: " + t);
        }
    }

    private static void push(String pkg, String title, String artist, long pos, long dur, boolean playing) {
        if (!title.equals(sTitle) || !artist.equals(sArtist)) sSeq++;
        sPkg = pkg;
        sTitle = title;
        sArtist = artist;
        sPosMs = pos;
        sPosAt = SystemClock.elapsedRealtime();
        sDurMs = dur;
        sPlaying = playing;
    }

    private static String text(CharSequence cs) {
        if (cs == null) return "";
        return cs.toString().trim();
    }
}
