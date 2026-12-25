package com.xpeng.mengcong;

import android.app.Activity;
import android.content.Intent;
import android.content.res.Configuration;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Log;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.Toast;

import java.lang.reflect.Field;

/**
 * 按《小鹏车机三分屏适配技术文档（P7Show 参照）》实现：
 * 1) setContentView 后依次 applyImmersiveMode() / applyXpAreaImmersive()（反射绑 areaType=immersion、areaId=103）
 * 2) onWindowFocusChanged / onMultiWindowModeChanged 两个回调都重入沉浸
 */
public class MainActivity extends Activity {

    private static final String TAG = "MengCong";

    private static final int FULL_FLAGS = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            | View.SYSTEM_UI_FLAG_FULLSCREEN
            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;

    private PetView pet;
    private boolean overlayHinted = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        pet = new PetView(this);
        pet.setOnLongPress(new Runnable() {
            @Override public void run() {
                toast(Settings.canDrawOverlays(MainActivity.this)
                        ? "悬浮窗已开启：退到桌面就能看到萌宠"
                        : "请在这里打开「显示在其他应用上层」，退到桌面萌宠就会浮在桌面上");
                if (!Settings.canDrawOverlays(MainActivity.this)) openOverlaySettings();
            }
        });
        setContentView(pet);
        getWindow().setLayout(WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT);
        applyImmersiveMode();
        applyXpAreaImmersive();
    }

    /** 通用沉浸全屏（标准 API）：边到边铺满 + 隐藏系统栏 + 延迟再压一次 */
    private void applyImmersiveMode() {
        Window win = getWindow();
        win.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_LAYOUT_INSET_DECOR
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                | WindowManager.LayoutParams.FLAG_FULLSCREEN);
        win.setStatusBarColor(0x00000000);
        win.setNavigationBarColor(0x00000000);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            win.setDecorFitsSystemWindows(false);
        }
        hideBars();
        // 系统在首帧、转场、分屏切换后会把栏重新弹出来，隔一会儿再压一次
        View decor = win.getDecorView();
        decor.removeCallbacks(reHide);
        decor.postDelayed(reHide, 300);
        decor.postDelayed(reHide, 1200);
    }

    private final Runnable reHide = new Runnable() {
        @Override public void run() {
            hideBars();
        }
    };

    /** 只负责把系统栏藏起来，不再递归排任务 */
    private void hideBars() {
        Window win = getWindow();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            win.setDecorFitsSystemWindows(false);
            WindowInsetsController c = win.getInsetsController();
            if (c != null) {
                c.hide(WindowInsets.Type.systemBars());
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            win.getDecorView().setSystemUiVisibility(FULL_FLAGS);
        }
        View decor = win.getDecorView();
        if (decor.getPaddingLeft() != 0 || decor.getPaddingTop() != 0
                || decor.getPaddingRight() != 0 || decor.getPaddingBottom() != 0) {
            decor.setPadding(0, 0, 0, 0);
        }
    }

    /** 厂商区域绑定：把窗口钉到 immersion(103)，反射兜底 */
    private void applyXpAreaImmersive() {
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.x = 0;
        lp.y = 0;
        lp.width = WindowManager.LayoutParams.MATCH_PARENT;
        lp.height = WindowManager.LayoutParams.MATCH_PARENT;

        setField(lp, "areaType", "immersion");
        setField(lp, "areaId", Integer.valueOf(103));

        getWindow().setAttributes(lp);
        // 必须是完整隐藏组合（0x1706），不能只给三个 LAYOUT_* 位
        getWindow().getDecorView().setSystemUiVisibility(FULL_FLAGS);
    }

    private static void setField(Object target, String name, Object value) {
        try {
            Field f = target.getClass().getField(name);
            f.set(target, value);
            return;
        } catch (Throwable ignore) {
        }
        try {
            Field f = target.getClass().getDeclaredField(name);
            f.setAccessible(true);
            f.set(target, value);
        } catch (Throwable e) {
            Log.w(TAG, "no field " + name + ": " + e.getMessage());
        }
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }

    private void openOverlaySettings() {
        try {
            Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Throwable e) {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION));
            } catch (Throwable ignore) {
            }
        }
    }

    /** 前台时把桌面悬浮收掉 */
    private void hideOverlay() {
        try {
            Intent i = new Intent(this, PetOverlayService.class);
            i.setAction(PetOverlayService.ACTION_HIDE);
            startService(i);
        } catch (Throwable ignore) {
        }
    }

    /** 切到后台：把萌宠挂到桌面上 */
    private void showOverlay() {
        if (!Settings.canDrawOverlays(this)) {
            if (!overlayHinted) {
                overlayHinted = true;
                toast("长按屏幕开启悬浮窗权限，退到桌面也能看到萌宠");
            }
            return;
        }
        try {
            startService(new Intent(this, PetOverlayService.class));
        } catch (Throwable ignore) {
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        hideOverlay();
    }

    @Override
    protected void onResume() {
        super.onResume();
        applyImmersiveMode();
    }

    @Override
    protected void onStop() {
        super.onStop();
        showOverlay();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) applyImmersiveMode();
    }

    /** 分屏进出 / 比例变化：系统栏会重新出现，必须重入沉浸 */
    @Override
    public void onMultiWindowModeChanged(boolean isInMultiWindowMode, Configuration newConfig) {
        super.onMultiWindowModeChanged(isInMultiWindowMode, newConfig);
        applyImmersiveMode();
        applyXpAreaImmersive();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        // 分屏尺寸变化只重排，不重建，宠物动画不中断
        if (pet != null) pet.requestLayout();
        applyImmersiveMode();
    }
}
