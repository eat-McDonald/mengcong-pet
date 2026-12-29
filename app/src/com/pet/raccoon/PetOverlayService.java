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
import android.view.Gravity;
import android.view.WindowManager;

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
    private int screenW = 0, screenH = 0;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable autoHide = new Runnable() {
        @Override public void run() {
            hide();
            stopSelf();
        }
    };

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
        if (ACTION_WARM.equals(act)) {
            // 只是先活着，什么都不画；等退后台再 SHOW
            return START_STICKY;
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

        // 宠物盒子：高度取屏幕 26%，宽度按立绘比例，多留一点空间给跳跃和摇摆
        // 比例可在菜单「设置 → 悬浮大小」里调（60%~150%）
        float fk = Math.max(0.5f, Math.min(1.7f, PetView.floatPct / 100f));
        int petH = Math.round(screenH * 0.26f * fk);
        int petW = Math.round(petH * 0.679f);
        int boxW = Math.round(petW * 1.18f);
        int boxH = Math.round(petH * 1.14f);

        PetView v = new PetView(this);
        v.setOverlayMode(true);
        v.setDragListener(new PetView.DragListener() {
            @Override public void onDrag(float dx, float dy) { moveBy(dx, dy); }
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
        clampPos();

        try {
            wm.addView(v, lp);
            overlay = v;
            handler.removeCallbacks(autoHide);
            handler.postDelayed(autoHide, 60 * 60 * 1000L);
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
        try {
            wm.updateViewLayout(overlay, lp);
        } catch (Throwable ignore) {
        }
        getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                .putInt(KEY_X, lp.x).putInt(KEY_Y, lp.y).apply();
        handler.removeCallbacks(autoHide);
        handler.postDelayed(autoHide, 60 * 60 * 1000L);
    }

    private void hide() {
        handler.removeCallbacks(autoHide);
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
