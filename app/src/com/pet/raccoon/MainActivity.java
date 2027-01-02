package com.xpeng.mengcong;

import android.app.Activity;
import android.content.Intent;
import android.content.res.AssetFileDescriptor;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.GradientDrawable;
import android.graphics.SurfaceTexture;
import android.media.MediaMetadataRetriever;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Log;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;

/**
 * 按《小鹏车机三分屏适配技术文档（P7Show 参照）》实现：
 * 1) setContentView 后依次 applyImmersiveMode() / applyXpAreaImmersive()（反射绑 areaType=immersion、areaId=103）
 * 2) onWindowFocusChanged / onMultiWindowModeChanged 两个回调都重入沉浸
 */
public class MainActivity extends Activity implements PetView.BgHost {

    private static final String TAG = "MengCong";

    private static final int FULL_FLAGS = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            | View.SYSTEM_UI_FLAG_FULLSCREEN
            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;

    private PetView pet;
    private TextureView videoView;
    private FrameLayout root;
    private MediaPlayer player;
    private int wantVideo = -1;
    /** 抽封面备选时间点（秒），从亮处往暗处退 */
    private static final long[] THUMB_MS = {3, 5, 2, 8, 12, 1};
    private boolean narrowNow = false;
    private boolean overlayHinted = false;
    private boolean isForeground = false;

    /* ---- 手机扫码上传 + 自定义素材 ---- */
    private static final int UP_PORT = 8899;
    private UploadServer uploadServer;
    /** 现在这个上传服务是「加萌宠」模式还是「加背景」模式 */
    private boolean uploadServerIsPet = false;
    private View uploadPanel;
    private String[] custFiles = new String[0];
    private String[] custNames = new String[0];
    private int[] custTypes = new int[0];

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        CrashLog.install(getApplicationContext());
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        root = new FrameLayout(this);
        root.setBackgroundColor(0xFF000000);
        videoView = new TextureView(this);
        videoView.setAlpha(0f);
        root.addView(videoView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        pet = new PetView(this);
        pet.setBgHost(this);
        pet.setAddPetHook(new Runnable() {
            @Override public void run() { showUploadPanel(true); }
        });
        pet.setOnLongPress(new Runnable() {
            @Override public void run() {
                toast(Settings.canDrawOverlays(MainActivity.this)
                        ? "悬浮窗已开启：退到桌面就能看到萌宠"
                        : "请在这里打开「显示在其他应用上层」，退到桌面萌宠就会浮在桌面上");
                if (!Settings.canDrawOverlays(MainActivity.this)) openOverlaySettings();
            }
        });
        root.addView(pet, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        setContentView(root);
        // 窗口尺寸真正变化后（全屏 <-> 2/3 分屏、自由窗口拖动、旋转）重新适配视频。
        // 系统回调里读到的 root 宽高往往是布局前的旧值，这里等布局完成再算。
        root.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int left, int top, int right, int bottom,
                                                 int oldLeft, int oldTop, int oldRight, int oldBottom) {
                if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) {
                    refitVideo();
                }
            }
        });
        getWindow().setLayout(WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT);
        videoView.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) {
                if (wantVideo >= 0) startVideo(wantVideo);
            }
            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) {
                refitVideo();
            }
            @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture st) { return true; }
            @Override public void onSurfaceTextureUpdated(SurfaceTexture st) { }
        });

        applyImmersiveMode();
        applyXpAreaImmersive();

        loadThumbs();
        loadCustom();
        if (pet.isVideoBg()) startVideo(pet.videoIndex());
        else if (pet.isCustomBg()) playCustom(pet.customIndex());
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

    /** 前台时先把服务叫醒放着：Android 8 以后在 onStop 里「新起服务」会被拦掉 */
    private void warmOverlay() {
        try {
            Intent i = new Intent(this, PetOverlayService.class);
            i.setAction(PetOverlayService.ACTION_WARM);
            startService(i);
        } catch (Throwable ignore) {
        }
    }

    /** 切到后台：把萌宠挂到桌面上 */
    private void showOverlay() {
        boolean want = getSharedPreferences("pet", MODE_PRIVATE).getBoolean("set_float_on", true);
        if (!want) {
            hideOverlay();
            return;
        }
        if (!Settings.canDrawOverlays(this)) {
            if (!overlayHinted) {
                overlayHinted = true;
                toast("长按屏幕开启悬浮窗权限，退到桌面也能看到萌宠");
            }
            return;
        }
        try {
            Intent i = new Intent(this, PetOverlayService.class);
            i.setAction(PetOverlayService.ACTION_SHOW);
            startService(i);
        } catch (Throwable e) {
            // 后台起服务被拦时，至少把原因说出来，别再静默
            toast("悬浮萌宠没挂上：" + e.getClass().getSimpleName());
        }
    }

    /**
     * 桌面壁纸模式（内置视频 / 上传的视频 / 上传的照片）下，前台也照样挂着「退后台」那只整屏悬浮萌宠：
     * 整屏任意位置能放能拖、会散步会互动，压在最上层。
     * 1/3 分屏（narrowNow）或纯色底、后台悬浮开关关着时不挂。
     */
    private boolean wantWallFloat() {
        if (narrowNow) return false;
        android.content.SharedPreferences sp = getSharedPreferences("pet", MODE_PRIVATE);
        if (!sp.getBoolean("set_float_on", true)) return false;
        return sp.getInt("bg_mode", 0) != 0;
    }

    /** 前台：按当前模式决定悬浮萌宠挂还是收（壁纸模式→挂，纯色底→收） */
    private void syncOverlay() {
        if (wantWallFloat()) showOverlay();
        else hideOverlay();
    }

    /** 悬浮大小等参数变了：正挂着（壁纸模式前台 / 退后台）就按新参数重挂一次 */
    private void refreshOverlayIfShown() {
        if (isForeground && !wantWallFloat()) return;   // 纯色底前台：本来就没悬浮，别乱挂
        if (!getSharedPreferences("pet", MODE_PRIVATE).getBoolean("set_float_on", true)) return;
        if (!Settings.canDrawOverlays(this)) return;
        try {
            Intent i = new Intent(this, PetOverlayService.class);
            i.setAction(PetOverlayService.ACTION_REFRESH);
            startService(i);
        } catch (Throwable ignore) {
        }
    }

    @Override
    public void onWallModeChanged() {
        syncOverlay();
    }

    @Override
    public void refreshFloatOverlay() {
        refreshOverlayIfShown();
    }

    @Override
    protected void onStart() {
        super.onStart();
        syncOverlay();
    }

    @Override
    protected void onResume() {
        super.onResume();
        isForeground = true;
        applyImmersiveMode();
        warmOverlay();
        syncOverlay();
        if (pet != null && pet.isVideoBg()) startVideo(pet.videoIndex());
        else if (pet != null && pet.isCustomBg()) playCustom(pet.customIndex());
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        try {
            if (requestCode == 0x5A12) {
                // 定位权限结果：拿到了马上按 GPS 重新定位、取一次天气；没拿到 Weather 内部会自动退回 IP
                Weather.refresh();
            } else if (requestCode == 0x5A11) {
                // 录音权限结果：拿到后立刻按麦克风启动律动采集
                AudioBeat.ensure(this, true);
            }
            if (pet != null) pet.invalidate();
        } catch (Throwable ignore) { }
    }

    @Override
    protected void onPause() {
        isForeground = false;
        super.onPause();
    }

    @Override
    protected void onStop() {
        super.onStop();
        // 退到后台（含切成退后台悬浮宠）就别再占着麦克风：停掉律动采集，省电也不让车机一直亮麦克风图标；
        // 回到前台窗口重新可见时，PetView 会按灯条开关状态自动把采集拉起
        try { AudioBeat.ensure(this, false); } catch (Throwable ignore) { }
        if (player != null && player.isPlaying()) player.pause();
        if (uploadPanel != null) closeUploadPanel();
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
        refitVideo();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        // 分屏尺寸变化只重排，不重建，宠物动画不中断
        if (pet != null) pet.requestLayout();
        refitVideo();
        applyImmersiveMode();
    }

    /* ---------------- 视频背景（PetView 会回调这两个方法） ---------------- */

    @Override
    public void playVideo(int i) {
        startVideo(i);
    }

    /** 1/3 分屏：切回定制萌宠画面，视频停掉省电 */
    @Override
    public void setNarrow(boolean narrow) {
        narrowNow = narrow;
        if (narrow) {
            releasePlayer();
            if (videoView != null) {
                videoView.setAlpha(0f);
                videoView.setVisibility(View.INVISIBLE);
            }
        } else if (pet != null && pet.isVideoBg()) {
            startVideo(pet.videoIndex());
        } else if (pet != null && pet.isCustomVideo()) {
            playCustom(pet.customIndex());
        }
        // 1/3 分屏回到 App 自带的萌宠画面，不叠悬浮；切回全屏/2/3 壁纸模式时再挂上
        syncOverlay();
    }

    @Override
    public void openUpload() {
        showUploadPanel(false);
    }

    @Override
    public void playCustom(int i) {
        if (i < 0 || i >= custFiles.length) return;
        if (narrowNow) {   // 1/3 分屏只留萌宠
            stopVideo();
            pet.setCustomImage(null);
            return;
        }
        applyFit(custFiles[i]);
        if (custTypes[i] == 0) {
            pet.setCustomImage(null);
            startVideoFile(custFiles[i]);
        } else {
            stopVideo();
            pet.setCustomImage(decodeImage(custFiles[i]));
        }
    }

    @Override
    public void deleteCustom(int i) {
        if (i < 0 || i >= custFiles.length) return;
        String delName = new File(custFiles[i]).getName();
        int cur = pet.customIndex();
        try { new File(custFiles[i]).delete(); } catch (Throwable ignore) { }
        BgFit.remove(this, delName);
        loadCustom();
        if (pet.isCustomBg()) {
            if (cur == i) {
                stopVideo();
                pet.clearCustomBg();
            } else if (cur > i) {
                pet.reselectCustom(cur - 1);
            }
        }
        toast("已删除这个素材");
    }

    @Override
    public void stopVideo() {
        wantVideo = -1;
        releasePlayer();
        if (videoView != null) {
            videoView.setAlpha(0f);
            videoView.setVisibility(View.INVISIBLE);
        }
    }

    private int curVideoIdx = -1;   // 当前在播的内置视频序号（-1=自定义/没有）

    private void startVideo(int idx) {
        curVideoIdx = idx;
        wantVideo = idx;
        if (videoView == null) return;
        if (narrowNow) return;   // 1/3 分屏时只显示萌宠，不播视频
        // 必须先把 TextureView 设为可见，系统才会创建 SurfaceTexture
        videoView.setVisibility(View.VISIBLE);
        videoView.setAlpha(0f);
        releasePlayer();
        if (videoView.getSurfaceTexture() == null) return;   // 等 surface 回调
        try {
            AssetFileDescriptor afd = getAssets().openFd("bg" + (idx + 1) + ".mp4");
            player = new MediaPlayer();
            player.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
            afd.close();
            player.setSurface(new Surface(videoView.getSurfaceTexture()));
            player.setLooping(true);
            player.setVolume(0f, 0f);
            player.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                @Override public void onPrepared(MediaPlayer mp) {
                    fitVideo(mp.getVideoWidth(), mp.getVideoHeight());
                    refitVideo();
                    mp.start();
                    videoView.setAlpha(1f);
                }
            });
            player.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override public boolean onError(MediaPlayer mp, int what, int extra) {
                    Log.w(TAG, "video error " + what + "/" + extra);
                    return true;
                }
            });
            player.prepareAsync();
        } catch (Throwable e) {
            Log.w(TAG, "startVideo failed: " + e.getMessage());
            videoView.setAlpha(0f);
        }
    }

    /** 视频等比放大铺满整屏：不变形，多出来的边裁掉；位置/缩放只对「自己传的视频」生效 */
    private void fitVideo(int vw, int vh) {
        if (vw <= 0 || vh <= 0 || root == null || root.getWidth() == 0) return;
        float rw = root.getWidth(), rh = root.getHeight();
        // 内置壁纸只用铺满，不叠加用户给自定义素材调过的缩放/位置
        boolean custom = pet != null && pet.isCustomVideo();
        float[] f = (custom && pet != null) ? pet.currentFit() : new float[]{1f, 0f, 0f};
        // 小智骑单车（bg4）：窄窗口下贴最右边裁，左边多出的部分裁掉，主体不被切
        if (!custom && curVideoIdx == 3) f = new float[]{1f, 1f, 0f};
        float zoom = f[0] < 1f ? 1f : f[0];
        float base = Math.max(rw / (float) vw, rh / (float) vh) * zoom;
        float dw = vw * base, dh = vh * base;
        videoView.setPivotX(rw * 0.5f);
        videoView.setPivotY(rh * 0.5f);
        videoView.setScaleX(dw / rw);
        videoView.setScaleY(dh / rh);
        // 位置：0 = 居中，-1 贴左(上)边，1 贴右(下)边
        videoView.setTranslationX(-(dw - rw) * f[1] * 0.5f);
        videoView.setTranslationY(-(dh - rh) * f[2] * 0.5f);
    }

    /* 等本轮 layout 结束再重算视频尺寸，避免拿到旧窗口宽高（分屏切换会踩这个坑） */
    private boolean refitQueued = false;
    private void refitVideo() {
        if (player == null || root == null) return;
        int vw = player.getVideoWidth(), vh = player.getVideoHeight();
        if (vw <= 0 || vh <= 0) return;
        if (root.getWidth() > 0 && root.getHeight() > 0) fitVideo(vw, vh);
        if (refitQueued) return;
        refitQueued = true;
        root.post(new Runnable() {
            @Override public void run() {
                refitQueued = false;
                if (player == null) return;
                int w = player.getVideoWidth(), h = player.getVideoHeight();
                if (w <= 0 || h <= 0) return;
                fitVideo(w, h);
                if (pet != null) pet.requestLayout();
            }
        });
    }

    private void releasePlayer() {
        if (player != null) {
            try { player.stop(); } catch (Throwable ignore) { }
            try { player.release(); } catch (Throwable ignore) { }
            player = null;
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        releasePlayer();
        if (uploadServer != null) uploadServer.stop();
    }

    /* ---------------- 自定义素材（手机扫码传上来的） ---------------- */

    /**
     * 扫码传上来的图如果是「透明底的 Q 版图」，就收进 my_pets 变成一只新萌宠；
     * 普通照片（没有透明像素）只留在 custom 里，不占面板。
     */
    /** @return 1=已加进面板 2=加进去了但没有透明底（方底） 3=面板已满 0=失败 */
    private int acceptPetFile(String fileName) {
        try {
            File dir = new File(getFilesDir(), "my_pets");
            if (!dir.exists()) dir.mkdirs();
            File src = new File(dir, fileName);
            if (!src.isFile()) return 0;
            File[] old = dir.listFiles();
            int cnt = 0;
            if (old != null) {
                for (int k = 0; k < old.length; k++) if (old[k].isFile()) cnt++;
            }
            if (cnt > 6) { src.delete(); return 3; }
            final boolean alpha = hasAlpha(src);
            BitmapFactory.Options ob = new BitmapFactory.Options();
            ob.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(src.getAbsolutePath(), ob);
            int sample = 1;
            while (ob.outHeight / (sample * 2) >= 1200) sample *= 2;
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inPreferredConfig = Bitmap.Config.ARGB_8888;
            o.inSampleSize = sample;
            Bitmap b = BitmapFactory.decodeFile(src.getAbsolutePath(), o);
            if (b == null) { src.delete(); return 0; }
            if (b.getHeight() > 1400) {
                int nh = 1400, nw = Math.max(1, Math.round(b.getWidth() * (1400f / b.getHeight())));
                Bitmap s2 = Bitmap.createScaledBitmap(b, nw, nh, true);
                if (s2 != b) b.recycle();
                b = s2;
            }
            String base = fileName;
            int dot = base.lastIndexOf('.');
            if (dot > 0) base = base.substring(0, dot);
            int us = base.indexOf('_');
            if (us > 0) base = base.substring(us + 1);
            File dst = new File(dir, "pet_" + System.currentTimeMillis() + "_" + base + ".png");
            java.io.FileOutputStream fo = new java.io.FileOutputStream(dst);
            try {
                b.compress(Bitmap.CompressFormat.PNG, 100, fo);
                fo.flush();
            } finally {
                try { fo.close(); } catch (Throwable ignore) { }
            }
            b.recycle();
            if (!dst.getAbsolutePath().equals(src.getAbsolutePath())) {
                try { src.delete(); } catch (Throwable ignore) { }
            }
            return alpha ? 1 : 2;
        } catch (Throwable e) {
            return 0;
        }
    }

    private boolean hasAlpha(File f) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getAbsolutePath(), o);
            int sc = 1;
            while (o.outWidth / (sc * 2) >= 240) sc *= 2;
            BitmapFactory.Options o2 = new BitmapFactory.Options();
            o2.inSampleSize = sc;
            o2.inPreferredConfig = Bitmap.Config.ARGB_8888;
            Bitmap b = BitmapFactory.decodeFile(f.getAbsolutePath(), o2);
            if (b == null) return false;
            int w = b.getWidth(), h = b.getHeight();
            boolean found = false;
            outer:
            for (int y = 0; y < h; y += 3) {
                for (int x = 0; x < w; x += 3) {
                    if ((b.getPixel(x, y) >>> 24) < 250) { found = true; break outer; }
                }
            }
            b.recycle();
            return found;
        } catch (Throwable e) {
            return false;
        }
    }

    private void copyFile(File src, File dst) throws Exception {
        java.io.FileInputStream in = new java.io.FileInputStream(src);
        java.io.FileOutputStream out = new java.io.FileOutputStream(dst);
        try {
            byte[] buf = new byte[64 * 1024];
            int r;
            while ((r = in.read(buf)) > 0) out.write(buf, 0, r);
            out.flush();
        } finally {
            try { in.close(); } catch (Throwable ignore) { }
            try { out.close(); } catch (Throwable ignore) { }
        }
    }

    private void loadCustom() {
        File dir = new File(getFilesDir(), "custom");
        if (!dir.exists()) dir.mkdirs();
        File[] fs = dir.listFiles();
        ArrayList<File> list = new ArrayList<File>();
        if (fs != null) {
            for (int k = 0; k < fs.length; k++) {
                String nm = fs[k].getName();
                if (fs[k].isFile() && (UploadServer.isVideo(nm) || UploadServer.isImage(nm))) list.add(fs[k]);
            }
        }
        Collections.sort(list, new Comparator<File>() {
            @Override public int compare(File a, File b) { return a.getName().compareTo(b.getName()); }
        });
        // 只保留最新的 MAX_CUSTOM 个：PetView 的卡片槽位固定，历史多出来的既画不下也会数组越界
        if (list.size() > PetView.MAX_CUSTOM) {
            list = new ArrayList<File>(list.subList(list.size() - PetView.MAX_CUSTOM, list.size()));
        }
        int n = list.size();
        custFiles = new String[n];
        custNames = new String[n];
        custTypes = new int[n];
        for (int k = 0; k < n; k++) {
            File f = list.get(k);
            custFiles[k] = f.getAbsolutePath();
            String nm = f.getName();
            int us = nm.indexOf('_');
            String show = us > 0 ? nm.substring(us + 1) : nm;
            int dot = show.lastIndexOf('.');
            if (dot > 0) show = show.substring(0, dot);
            custNames[k] = show;
            custTypes[k] = UploadServer.isVideo(nm) ? 0 : 1;
        }
        if (pet != null) pet.setCustomItems(custNames, custTypes, new Bitmap[n]);
        loadCustomThumbs();
        refreshFitForCurrent();
    }

    /** 把某个素材存好的画面适配参数灌进 PetView（全屏一套、2/3 分屏一套） */
    private void applyFit(String path) {
        if (pet == null || path == null) return;
        String name = new File(path).getName();
        pet.setCustomFit(
                BgFit.read(this, name, BgFit.M_FULL),
                BgFit.read(this, name, BgFit.M_TWO3));
        refitVideo();
    }

    /** 当前正在用的自定义素材，参数可能刚在手机上改过，重灌一次 */
    private void refreshFitForCurrent() {
        if (pet == null || !pet.isCustomBg()) return;
        int i = pet.customIndex();
        if (i < 0 || i >= custFiles.length) return;
        applyFit(custFiles[i]);
    }

    private void loadCustomThumbs() {
        final int n = custFiles.length;
        if (n == 0) return;
        final String[] files = custFiles;
        final int[] types = custTypes;
        new Thread(new Runnable() {
            @Override public void run() {
                for (int i = 0; i < n; i++) {
                    final Bitmap b = customThumb(files[i], types[i]);
                    if (b == null) continue;
                    final int idx = i;
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (pet != null) pet.setCustomThumb(idx, b);
                        }
                    });
                }
            }
        }, "cust-thumb").start();
    }

    private Bitmap customThumb(String path, int type) {
        if (type == 0) return videoFrame(path);
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, o);
            int sc = 1;
            while (o.outWidth / (sc * 2) >= 480) sc *= 2;
            BitmapFactory.Options o2 = new BitmapFactory.Options();
            o2.inSampleSize = sc;
            return BitmapFactory.decodeFile(path, o2);
        } catch (Throwable e) {
            return null;
        }
    }

    private Bitmap videoFrame(String path) {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(path);
            long dur = 0;
            try {
                dur = Long.parseLong(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
            } catch (Throwable ignore) { }
            long[] times = (dur > 2000)
                    ? new long[]{dur * 8 / 10, dur * 6 / 10, 12000, dur * 4 / 10, 8000, 6000, 3000}
                    : new long[]{300, 800, 1200};
            Bitmap best = null;
            int bs = -1;
            for (int k = 0; k < times.length; k++) {
                if (dur > 0 && times[k] > dur - 150) continue;
                Bitmap f = frameAt(r, times[k], MediaMetadataRetriever.OPTION_CLOSEST);
                if (f == null) continue;
                int sc = brightness(f);
                if (sc > bs) {
                    if (best != null && best != f) best.recycle();
                    best = f;
                    bs = sc;
                } else if (best != f) {
                    f.recycle();
                }
                if (bs >= 55) break;
            }
            if (best == null) return null;
            int w = 480;
            int h = Math.max(1, Math.round(best.getHeight() * (w / (float) best.getWidth())));
            try {
                Bitmap out = Bitmap.createScaledBitmap(best, w, h, true);
                if (out != best) best.recycle();
                return out;
            } catch (Throwable e) {
                return best;
            }
        } catch (Throwable e) {
            return null;
        } finally {
            try { r.release(); } catch (Throwable ignore) { }
        }
    }

    /** 图片背景按屏宽采样，别把 4K 图整个读进内存 */
    private Bitmap decodeImage(String path) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, o);
            int target = (root != null && root.getWidth() > 0) ? root.getWidth() : 2400;
            int sc = 1;
            while (o.outWidth / (sc * 2) >= target) sc *= 2;
            BitmapFactory.Options o2 = new BitmapFactory.Options();
            o2.inSampleSize = sc;
            o2.inPreferredConfig = Bitmap.Config.ARGB_8888;
            return BitmapFactory.decodeFile(path, o2);
        } catch (Throwable e) {
            return null;
        }
    }

    /** 播手机传上来的视频文件（和内置视频同一套 TextureView 流程） */
    private void startVideoFile(String path) {
        curVideoIdx = -1;
        if (videoView == null) return;
        if (narrowNow) return;
        videoView.setVisibility(View.VISIBLE);
        videoView.setAlpha(0f);
        releasePlayer();
        if (videoView.getSurfaceTexture() == null) return;
        try {
            player = new MediaPlayer();
            player.setDataSource(path);
            player.setSurface(new Surface(videoView.getSurfaceTexture()));
            player.setLooping(true);
            player.setVolume(0f, 0f);
            player.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                @Override public void onPrepared(MediaPlayer mp) {
                    fitVideo(mp.getVideoWidth(), mp.getVideoHeight());
                    refitVideo();
                    mp.start();
                    videoView.setAlpha(1f);
                }
            });
            player.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override public boolean onError(MediaPlayer mp, int what, int extra) {
                    toast("这段视频车机放不了，转成 H.264 的 mp4 再传");
                    return true;
                }
            });
            player.prepareAsync();
        } catch (Throwable e) {
            videoView.setAlpha(0f);
        }
    }

    /* ---------------- 扫码上传面板 ---------------- */

    private void showUploadPanel(final boolean forPet) {
        if (uploadPanel != null) return;
        // 只认车机连别人 Wi-Fi 的地址：没连上就没有可扫的网址，直接提示
        java.util.List<String> ips = UploadServer.localIps(this);
        if (ips.isEmpty()) {
            toast("车机没连 Wi-Fi，扫码上传用不了；先让车机连上手机热点或路由器再点");
            return;
        }
        final String ip = ips.get(0);
        final String url = "http://" + ip + ":" + UP_PORT + "/";
        // 两个入口落不同目录：加萌宠→my_pets，加背景→custom（端口只有一个，换模式要重建服务）
        if (uploadServer != null && uploadServerIsPet != forPet) {
            uploadServer.stop();
            uploadServer = null;
        }
        if (uploadServer == null) {
            uploadServerIsPet = forPet;
            uploadServer = new UploadServer(this, UP_PORT, new UploadServer.Listener() {
                @Override public void onUploaded(final String fileName) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (forPet) {
                                final int r = acceptPetFile(fileName);
                                if (pet != null && (r == 1 || r == 2)) {
                                    pet.reloadMyPets();
                                    pet.selectLastMyPet();
                                    closeUploadPanel();
                                    toast(r == 1
                                            ? "加好了：进「换宠」面板第二行最后一只就是它"
                                            : "加进去了，但照片没有透明底，会带一块方底；换成透明底 PNG 更干净");
                                } else if (r == 3) {
                                    toast("换宠面板已经有 6 只了，先删一只（文件管理 my_pets 目录）再传");
                                } else {
                                    toast("这张图没读出来，换成 png 或 jpg 再试");
                                }
                            } else {
                                // 不自动关面板：手机上还要接着拖画面位置，关了服务器就断了
                                loadCustom();
                                toast("传好了，在手机上拖好位置点保存，再关这个面板");
                            }
                        }
                    });
                }

                /** 扫码拍照 → 车机本地算力生成 Q 版 → 直接当萌宠 */
                @Override public void onAutoPet(final String fileName) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (pet != null) {
                                pet.reloadMyPets();
                                pet.selectLastMyPet();
                                closeUploadPanel();
                                toast("本地生成好了：换宠面板第二行最后一只就是它");
                            } else {
                                toast("生成好了，回主界面「换宠」面板看看");
                            }
                        }
                    });
                }
            }, forPet ? "my_pets" : "custom", forPet);
        }
        uploadServer.start();
        final UploadServer us = uploadServer;

        FrameLayout scrim = new FrameLayout(this);
        scrim.setBackgroundColor(0xF2100E16);
        // 点空白不再关闭面板：只是吃掉这一下，退出只认右上角「×」和下方「关闭」
        scrim.setClickable(true);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        int pad = dp(26);
        card.setPadding(pad, pad, pad, pad);
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(0xFFF8F6FF);
        gd.setCornerRadius(dp(26));
        card.setBackground(gd);
        card.setClickable(true);

        TextView t1 = new TextView(this);
        t1.setText(forPet ? "扫码加我的萌宠" : "扫码加背景素材");
        t1.setTextSize(23);
        t1.setTextColor(0xFF2B2440);
        t1.setGravity(Gravity.CENTER);
        card.addView(t1);

        TextView t2 = new TextView(this);
        t2.setText(forPet ? "手机连同一个 Wi-Fi，扫下面的码传透明底 PNG" : "手机连同一个 Wi-Fi，扫下面的码");
        t2.setTextSize(14);
        t2.setTextColor(0xFF6F6885);
        t2.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp2.topMargin = dp(10);
        lp2.bottomMargin = dp(18);
        card.addView(t2, lp2);

        // 只留一个入口：扫码传现成 PNG（「拍照自动生成 Q 版」用不上，已去掉，不再出第二个码）
        {
            // 按当前窗口尺寸算，不能拿整块屏幕的 DisplayMetrics：
            // 分屏 / 自由窗口下窗口比屏小，按整屏算会把卡片和二维码挤出可视区
            int winW = (root != null && root.getWidth() > 0)
                    ? root.getWidth() : getResources().getDisplayMetrics().widthPixels;
            int winH = (root != null && root.getHeight() > 0)
                    ? root.getHeight() : getResources().getDisplayMetrics().heightPixels;
            int fitW = Math.max(dp(120), winW - dp(26) * 2 - dp(40));
            int fitH = Math.max(dp(140), winH - dp(290));
            int qsBg = Math.min(forPet ? dp(380) : dp(300), Math.max(dp(180), Math.min(fitW, fitH)));
            ImageView qr = new ImageView(this);
            Bitmap qb = QrUtil.make(url, qsBg);
            if (qb != null) {
                qr.setImageBitmap(qb);
                qsBg = qb.getWidth();
            } else {
                toast("二维码没生成出来，直接输下面的网址");
            }
            qr.setScaleType(ImageView.ScaleType.FIT_XY);
            qr.setBackgroundColor(0xFFFFFFFF);
            LinearLayout.LayoutParams lp3 = new LinearLayout.LayoutParams(qsBg, qsBg);
            lp3.gravity = Gravity.CENTER_HORIZONTAL;
            card.addView(qr, lp3);

            TextView t3 = new TextView(this);
            t3.setText(url);
            t3.setTextSize(13);
            t3.setTextColor(0xFF3B3363);
            t3.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams lp4 = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp4.topMargin = dp(12);
            card.addView(t3, lp4);
        }

        TextView t4 = new TextView(this);
        t4.setText(forPet
                ? "打不开就把上面这行网址手输到手机浏览器；传完车机「换宠」面板就多一只"
                : "视频建议 mp4（H.264），图片 jpg / png；传完点下面关闭，就能在「自定义」里看到");
        t4.setTextSize(12);
        t4.setTextColor(0xFF7B7490);
        t4.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams lp5 = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp5.topMargin = dp(12);
        t4.setLayoutParams(lp5);
        card.addView(t4);

        TextView close = new TextView(this);
        close.setText("关闭");
        close.setTextSize(19);
        close.setTextColor(0xFFFFFFFF);
        close.setGravity(Gravity.CENTER);
        GradientDrawable bd = new GradientDrawable();
        bd.setColor(0xFF7A6BD6);
        bd.setCornerRadius(dp(20));
        close.setBackground(bd);
        LinearLayout.LayoutParams lp6 = new LinearLayout.LayoutParams(dp(180), dp(46));
        lp6.topMargin = dp(22);
        lp6.gravity = Gravity.CENTER_HORIZONTAL;
        close.setLayoutParams(lp6);
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { closeUploadPanel(); }
        });
        card.addView(close);

        // 卡片 + 右上角「×」：包一层 FrameLayout，叉号压在卡片右上角，点它才关闭
        FrameLayout wrap = new FrameLayout(this);
        wrap.addView(card, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT));

        TextView xClose = new TextView(this);
        xClose.setText("×");
        xClose.setTextSize(24);
        xClose.setTextColor(0xFF2B2440);
        xClose.setGravity(Gravity.CENTER);
        GradientDrawable xd = new GradientDrawable();
        xd.setColor(0x142B2440);
        xd.setCornerRadius(dp(14));
        xClose.setBackground(xd);
        xClose.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { closeUploadPanel(); }
        });
        FrameLayout.LayoutParams xlp = new FrameLayout.LayoutParams(dp(48), dp(48));
        xlp.gravity = Gravity.TOP | Gravity.END;
        xlp.topMargin = dp(10);
        xlp.rightMargin = dp(10);
        wrap.addView(xClose, xlp);

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.CENTER;
        scrim.addView(wrap, lp);
        root.addView(scrim, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        uploadPanel = scrim;

        // 端口真没起来的话，界面上直接说出来，不要让人对着二维码猜
        scrim.postDelayed(new Runnable() {
            @Override public void run() {
                if (us.lastError != null) {
                    toast("上传服务没启动起来：" + us.lastError);
                }
            }
        }, 800);
    }

    /** 面板上的一个二维码方块：标题 + 码 + 一行说明；qs 为码的像素边长 */
    private LinearLayout qrBox(String title, String url, String hint, int qs) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        blp.leftMargin = dp(20);
        blp.rightMargin = dp(20);
        box.setLayoutParams(blp);

        TextView a = new TextView(this);
        a.setText(title);
        a.setTextSize(20);
        a.setTextColor(0xFF2B2440);
        a.setGravity(Gravity.CENTER);
        box.addView(a);

        int px = qs;
        ImageView iv = new ImageView(this);
        Bitmap b = QrUtil.make(url, px);
        if (b != null) {
            iv.setImageBitmap(b);
            px = b.getWidth();
        }
        iv.setScaleType(ImageView.ScaleType.FIT_XY);
        iv.setBackgroundColor(0xFFFFFFFF);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(px, px);
        ilp.topMargin = dp(10);
        ilp.gravity = Gravity.CENTER_HORIZONTAL;
        box.addView(iv, ilp);

        TextView c = new TextView(this);
        c.setText(hint);
        c.setTextSize(15);
        c.setTextColor(0xFF7B7490);
        c.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(px,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        clp.topMargin = dp(8);
        box.addView(c, clp);
        return box;
    }

    private void closeUploadPanel() {
        if (uploadPanel != null && root != null) {
            root.removeView(uploadPanel);
        }
        uploadPanel = null;
        if (uploadServer != null) uploadServer.stop();
        loadCustom();
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }


    /** 粗算画面亮度，用来避开黑屏帧 */
    private static int brightness(Bitmap b) {
        try {
            Bitmap t2 = Bitmap.createScaledBitmap(b, 32, 18, false);
            long sum = 0;
            for (int y = 0; y < 18; y++) {
                for (int x = 0; x < 32; x++) {
                    int c = t2.getPixel(x, y);
                    sum += (((c >> 16) & 0xFF) + ((c >> 8) & 0xFF) + (c & 0xFF)) / 3;
                }
            }
            if (t2 != b) t2.recycle();
            return (int) (sum / (32 * 18));
        } catch (Throwable e) {
            return -1;   // 算不了就不要让它当封面
        }
    }

    /** 抽每段视频的封面做菜单预览图：一张好一张就交给菜单，不用等全部 */
    private void loadThumbs() {
        new Thread(new Runnable() {
            @Override public void run() {
                final int cnt = PetView.VIDEO_COUNT;
                boolean[] got = new boolean[cnt];
                for (int i = 0; i < cnt; i++) {
                    got[i] = postThumb(i);
                }
                // 有没抽出来的，歇一下再补一轮
                boolean miss = false;
                for (int i = 0; i < cnt; i++) if (!got[i]) miss = true;
                if (miss) {
                    try { Thread.sleep(1500); } catch (Throwable ignore) { }
                    for (int i = 0; i < cnt; i++) if (!got[i]) postThumb(i);
                }
            }

            private boolean postThumb(final int i) {
                final Bitmap b = thumbOf(i);
                if (b == null) return false;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (pet != null) pet.setVideoThumb(i, b);
                    }
                });
                return true;
            }
        }, "thumb").start();
    }

    /** 一段视频的封面：多个时间点抽帧取最亮的那张，开头黑屏也不会拿到黑图 */
    private Bitmap thumbOf(int i) {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            AssetFileDescriptor afd = getAssets().openFd("bg" + (i + 1) + ".mp4");
            r.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
            afd.close();
            long dur = 0;
            try {
                dur = Long.parseLong(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
            } catch (Throwable ignore) { }

            long[] times;
            if (dur > 2000) {
                // 从靠后的位置开始取（开头常有黑屏/淡入），再往前兜底
                times = new long[]{dur * 8 / 10, dur * 6 / 10, 12000, dur * 4 / 10,
                        10000, 8000, 6000, 3000};
            } else {
                times = new long[]{300, 600, 1000, 1500};
            }

            Bitmap best = null;
            int bestSc = -1;
            for (int k = 0; k < times.length; k++) {
                long t = times[k];
                if (dur > 0 && t > dur - 150) continue;
                Bitmap f = frameAt(r, t, MediaMetadataRetriever.OPTION_CLOSEST);
                if (f == null) continue;
                int sc = brightness(f);
                if (sc > bestSc) {
                    if (best != null && best != f) best.recycle();
                    best = f;
                    bestSc = sc;
                } else if (best != f) {
                    f.recycle();
                }
                if (bestSc >= 55) break;      // 够亮了就用它
            }
            if (best == null || bestSc < 10) {   // 还是黑的，退一步用最近关键帧再试
                if (best != null) { best.recycle(); best = null; }
                for (int k = 0; k < times.length; k++) {
                    long t = times[k];
                    if (dur > 0 && t > dur - 150) continue;
                    Bitmap f = frameAt(r, t, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                    if (f == null) continue;
                    int sc = brightness(f);
                    if (sc > bestSc) {
                        if (best != null && best != f) best.recycle();
                        best = f;
                        bestSc = sc;
                    } else if (best != f) {
                        f.recycle();
                    }
                    if (bestSc >= 55) break;
                }
            }
            if (best == null) return null;
            // 缩到 480 宽存着，省内存；缩不了（硬件位图）就先转普通位图再缩
            int w = 480;
            int h = Math.max(1, Math.round(best.getHeight() * (w / (float) best.getWidth())));
            try {
                Bitmap out = Bitmap.createScaledBitmap(best, w, h, true);
                if (out != best) best.recycle();
                return out;
            } catch (Throwable e) {
                try {
                    Bitmap sw = best.copy(Bitmap.Config.ARGB_8888, false);
                    if (sw != null) {
                        Bitmap out = Bitmap.createScaledBitmap(sw, w, h, true);
                        if (out != sw) sw.recycle();
                        best.recycle();
                        return out;
                    }
                } catch (Throwable ignore) { }
                return best;
            }
        } catch (Throwable e) {
            Log.w(TAG, "thumb " + i + " failed: " + e.getMessage());
            return null;
        } finally {
            try { r.release(); } catch (Throwable ignore) { }
        }
    }

    private static Bitmap frameAt(MediaMetadataRetriever r, long ms, int opt) {
        try {
            return r.getFrameAtTime(ms * 1000L, opt);
        } catch (Throwable e) {
            return null;
        }
    }

}
