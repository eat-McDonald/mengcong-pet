package com.xpeng.mengcong;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.WindowManager;
import java.util.Random;

/** 桌面悬浮：App 退到后台时把萌宠单独挂到桌面上，可按住拖动，位置会记住 */
public class PetOverlayService extends Service {

    public static final String ACTION_HIDE = "com.xpeng.mengcong.HIDE_OVERLAY";
    /** 前台时先把服务叫醒放着，退后台再显示就不用「后台启动服务」了 */
    public static final String ACTION_WARM = "com.xpeng.mengcong.WARM_OVERLAY";
    public static final String ACTION_SHOW = "com.xpeng.mengcong.SHOW_OVERLAY";
    private static final String PREF = "pet_overlay";
    private static final String KEY_X = "x";
    private static final String KEY_Y = "y";

    private WindowManager wm;
    private PetView overlay;
    private WindowManager.LayoutParams lp;
    private int showTries = 0;
    private long lastAutoHidePush = 0L;  // autoHide 续期节流：心跳活着就每分钟续一次
    private long walkSaveAt = 0L;
    private float pendingDx = 0f;        // 走动位移合批：攒到 2px 或 50ms 再更新窗口
    private long lastPosPush = 0L;
    private int screenW = 0, screenH = 0;
    // 兜底散步：PetView 那边如果卡住不再画（心跳停了），由服务自己挪窗口，保证还会动
    private final Handler walkHandler = new Handler(Looper.getMainLooper());
    private final Random walkRnd = new Random();
    private int fbDir = 1;
    private int fbWalking = 0;          // 0 发呆 / 1 走
    private long fbNextAt = 0L;
    private final Runnable walkWatch = new Runnable() {
        @Override public void run() {
            try {
                long t = SystemClock.uptimeMillis();
                boolean alive = overlay != null && lp != null;
                boolean viewOk = t - PetView.overlayFrameAt < 2500L;
                if (alive && viewOk) keepAlive(t);
                if (alive && PetView.walkOn && !viewOk) {
                    if (t >= fbNextAt) {
                        if (fbWalking == 0) {
                            fbWalking = 1;
                            fbNextAt = t + 2200L;
                            if (walkRnd.nextInt(100) < 22) fbDir = -fbDir;
                        } else {
                            fbWalking = 0;
                            fbNextAt = t + 1800L + walkRnd.nextInt(2400);
                        }
                    }
                    if (fbWalking == 1) {
                        float dps = PetView.walkSpeed == 0 ? 60f : (PetView.walkSpeed == 1 ? 94f : 130f);
                        float step = dps * getResources().getDisplayMetrics().density * 0.06f;
                        if (!walkBy(step * fbDir)) {
                            fbDir = -fbDir;
                            fbWalking = 0;
                            fbNextAt = t + 1500L;
                        }
                    }
                }
            } catch (Throwable ignore) {
            }
            walkHandler.removeCallbacks(this);
            if (overlay != null) walkHandler.postDelayed(this, 60L);
        }
    };
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable autoHide = new Runnable() {
        @Override public void run() {
            hide();
            stopSelf();
        }
    };

    /** 宠物还在正常画（心跳有效）就续 autoHide：散步/发呆挂着都不至于满 1 小时凭空消失 */
    private void keepAlive(long t) {
        if (t - lastAutoHidePush < 60000L) return;
        lastAutoHidePush = t;
        handler.removeCallbacks(autoHide);
        handler.postDelayed(autoHide, 60 * 60 * 1000L);
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override
    public void onCreate() {
        super.onCreate();
        CrashLog.install(getApplicationContext());
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String act = intent == null ? null : intent.getAction();
        if (ACTION_HIDE.equals(act)) {
            hide();
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_WARM.equals(act) || act == null) {
            // 只是先活着，什么都不画；等退后台再 SHOW。
            // 系统按 START_STICKY 重启服务时 intent 为 null，也走这里：
            // 以前 null 直接落到 show()，关了「退后台悬浮」也会自己冒出来
            return START_NOT_STICKY;
        }
        show();
        return START_STICKY;
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void show() {
        if (overlay != null) return;
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        if (wm == null) { stopSelf(); return; }

        Point sz = new Point();
        try {
            wm.getDefaultDisplay().getRealSize(sz);
        } catch (Throwable ignore) {
        }
        screenW = sz.x > 0 ? sz.x : getResources().getDisplayMetrics().widthPixels;
        screenH = sz.y > 0 ? sz.y : getResources().getDisplayMetrics().heightPixels;
        pendingDx = 0f;
        lastPosPush = 0L;

        // 宠物盒子：高度取屏幕 26%，宽度按立绘比例，多留一点空间给跳跃和摇摆
        // 比例可在菜单「设置 → 悬浮大小」里调（60%~150%）
        float fk = Math.max(0.5f, Math.min(1.7f, PetView.floatPct / 100f));
        int petH = Math.round(screenH * 0.26f * fk);
        int petW = Math.round(petH * 0.679f);
        int boxW = Math.round(petW * 1.06f);
        int boxH = Math.round(petH * 1.18f);   // 1.10 → 1.18：上面多留一截，跳跃/被拎起来时头才不会被窗口顶边裁掉

        PetView v = new PetView(this);
        v.setOverlayMode(true);
        v.setDragListener(new PetView.DragListener() {
            @Override public void onDrag(float dx, float dy) { moveBy(dx, dy); }
        });
        v.setWalkListener(new PetView.WalkListener() {
            @Override public boolean onWalkBy(float dx) { return walkBy(dx); }
        });

        lp = new WindowManager.LayoutParams(
                boxW, boxH,
                Build.VERSION.SDK_INT >= 26
                        ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        : WindowManager.LayoutParams.TYPE_SYSTEM_ALERT,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.setTitle("pet-overlay");

        SharedPreferences sp = getSharedPreferences(PREF, Context.MODE_PRIVATE);
        lp.x = sp.getInt(KEY_X, Math.round(screenW * 0.20f));
        lp.y = sp.getInt(KEY_Y, Math.round(screenH * 0.88f) - boxH);
        // 盒子从 1.10 加高到 1.18，存的 y 是旧盒子的顶端：一次性往上让出这截，萌宠在屏幕上的位置才不变
        if (sp.getInt("ov_box_ver", 0) < 2) {
            int d = Math.round((boxH - Math.round(petH * 1.10f)) * 0.97f);
            lp.y = Math.max(0, lp.y - d);
            sp.edit().putInt("ov_box_ver", 2).putInt(KEY_Y, lp.y).apply();
        }
        clampPos();

        try {
            wm.addView(v, lp);
            overlay = v;
            showTries = 0;                      // 成功挂上就清零，不然之前失败两次后这边再也拿不到重试机会
            PetView.overlayFrameAt = 0L;
            fbWalking = 0;
            fbNextAt = 0L;
            fbDir = 1;
            walkHandler.removeCallbacks(walkWatch);
            walkHandler.postDelayed(walkWatch, 900L);
            handler.removeCallbacks(autoHide);
            handler.postDelayed(autoHide, 60 * 60 * 1000L);
            lastAutoHidePush = SystemClock.uptimeMillis();
        } catch (Throwable e) {
            overlay = null;
            // 权限刚被收回时第一次 addView 常会失败，隔一下再试一次（最多两次，避免无限重试）
            if (showTries < 2) {
                showTries++;
                handler.postDelayed(new Runnable() {
                    @Override public void run() {
                        if (overlay == null) show();
                    }
                }, 400);
            } else {
                stopSelf();
            }
        }
    }

    private void clampPos() {
        if (lp == null) return;
        int maxX = Math.max(0, screenW - lp.width);
        int maxY = Math.max(0, screenH - lp.height - dp(56));
        lp.x = Math.max(0, Math.min(lp.x, maxX));
        lp.y = Math.max(0, Math.min(lp.y, maxY));
    }

    private void moveBy(float dx, float dy) {
        if (overlay == null || lp == null) return;
        lp.x = Math.round(lp.x + dx);
        lp.y = Math.round(lp.y + dy);
        clampPos();
        pendingDx = 0f;                      // 拖动为即时操作：清空走动合批缓存
        try {
            wm.updateViewLayout(overlay, lp);
        } catch (Throwable ignore) {
        }
        getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                .putInt(KEY_X, lp.x).putInt(KEY_Y, lp.y).apply();
        handler.removeCallbacks(autoHide);
        handler.postDelayed(autoHide, 60 * 60 * 1000L);
    }

    /**
     * 悬浮萌宠自己散步：只平移窗口，不动窗口大小。
     * 左边永远留出 dock 的宽度不给进，右边到「屏宽 - 窗口宽」为止；
     * 撞到任何一边都返回 false，PetView 收到就掉头。
     */
    private boolean walkBy(float dx) {
        if (overlay == null || lp == null) return true;
        pendingDx += dx;
        // 散步时左侧 dock 竖条不踏入（拖拽不受此限，允许用户把萌宠放在任意位置）。
        // 但如果用户本来就把它拖到了 dock 区域里（lp.x < minX），不能一开走就把它瞬移到 96dp，
        // 这时把下限收到当前位置：原地掉头，只往右走。
        int minX = Math.min(dp(96), Math.max(0, lp.x));       // 左侧 dock 竖条，禁止踏入
        int maxX = Math.max(minX, screenW - lp.width);
        int nx = Math.round(lp.x + pendingDx);
        boolean hit = nx < minX || nx > maxX;
        if (nx < minX) nx = minX;
        if (nx > maxX) nx = maxX;
        long t = SystemClock.uptimeMillis();
        // 每 2px 或 50ms 合并一次位置更新，避免逐帧 alter 悬浮窗
        boolean due = Math.abs(pendingDx) >= 2f || t - lastPosPush >= 50L;
        if (hit || due) {
            lp.x = nx;
            pendingDx = 0f;
            lastPosPush = t;
            try {
                wm.updateViewLayout(overlay, lp);
            } catch (Throwable ignore) {
            }
            if (t - walkSaveAt > 2000L) {                     // 走动中每 2 秒记一次位置，别每帧写盘
                walkSaveAt = t;
                getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                        .putInt(KEY_X, lp.x).putInt(KEY_Y, lp.y).apply();
            }
        }
        return !hit;
    }

    private void hide() {
        handler.removeCallbacks(autoHide);
        walkHandler.removeCallbacks(walkWatch);
        if (overlay == null) return;
        try {
            wm.removeView(overlay);
        } catch (Throwable ignore) {
        }
        overlay = null;
    }

    @Override
    public void onDestroy() {
        hide();
        super.onDestroy();
    }
}
