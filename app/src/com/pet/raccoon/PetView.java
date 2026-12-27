package com.xpeng.mengcong;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;
import java.util.Random;

/**
 * 萌宠小柿子：淡紫渐变场景 + 一只持续活动的软胶小柿子
 * 动画：drawBitmapMesh 网格形变驱动整张原图（呼吸、重心摇摆、抬头、头顶柿子晃动、抬眼看人、跳跃压扁），全部连续插值，无切图接缝。
 */
public class PetView extends View {

    private static final float TAU = (float) (Math.PI * 2);

    /* 网格单元数 */
    private static final int MX = 24, MY = 28;
    private static final int VN = (MX + 1) * (MY + 1);

    private Bitmap pet, eye;
    private int spriteW, spriteH;
    private float axFrac = 0.5009f;
    private float neckPX, neckPY;

    /* 可切换的萌宠：资源 / 名字 / 卡片角标 / 脖子与水平轴归一化位置 */
    private static final int[] PET_RES = {
            R.drawable.pet9, R.drawable.pet2, R.drawable.pet3, R.drawable.pet6, R.drawable.pet7,
            R.drawable.pet8, R.drawable.pet, R.drawable.pet4, R.drawable.pet5, R.drawable.pet10,
            R.drawable.pet11, R.drawable.pet12, R.drawable.pet13};
    private static final String[] PET_NAME = {"小P", "白云猫", "小柴犬", "小熊猫", "小浣熊",
            "大熊猫", "噜噜", "噜妹", "噜噜&噜妹", "皮卡丘", "可达鸭", "蜡笔小新", "银发女孩"};
    private static final String[] PET_TAG = {"XPENG", "MILK", "CHAI", "PANDA", "RACCOON", "BAMBOO",
            "SHIZI", "DUCK", "DUO", "PIKA", "PSYDUCK", "SHIN", "SILVER"};
    private static final boolean[] PET_HALF = {false, false, false, false, false, false,
            false, false, false, false, false, false, true};
    private static final float[][] PET_GEO = {
            {0.5000f, 0.5200f},
            {0.5000f, 0.5600f},
            {0.5000f, 0.5600f},
            {0.5000f, 0.5600f},
            {0.5000f, 0.5600f},
            {0.5000f, 0.5600f},
            {0.4999f, 0.5686f},
            {0.5000f, 0.5750f},
            {0.5000f, 0.5200f},
            {0.5000f, 0.5600f},
            {0.5000f, 0.5600f},
            {0.5000f, 0.5600f},
            {0.5000f, 0.3600f}};
    private static RectF[] newRectFs(int n) {
        RectF[] a = new RectF[n];
        for (int i = 0; i < n; i++) a[i] = new RectF();
        return a;
    }
    private final Bitmap[] petBmps = new Bitmap[PET_RES.length];
    private int petIdx = 0;
    /* 双人同框贴图是两张立绘拼的，头部网格摆动会在手臂处撕开，这里单独压低幅度 */
    private float warpK = 1f, animK = 1f;
    private SharedPreferences prefs;

    /* 左下角换宠按钮 + 选择面板 */
    private boolean pickerOpen = false;
    private float btnCx, btnCy, btnR;

    /* 横版时间/日期可调参数：长按左上角打开调节面板，存 prefs 持久化 */
    private float pSize = 0.2000f, pMargin = 0.0176f, pBase = 0.240f, pGap = 0.093f, pDateK = 0.414f;
    private boolean tunerOpen = false;
    private final RectF[] tunerBtn = {new RectF(), new RectF(), new RectF(), new RectF(), new RectF(),
            new RectF(), new RectF(), new RectF(), new RectF(), new RectF()};
    private final RectF tunerDone = new RectF(), tunerReset = new RectF();
    private final RectF[] cardRect = newRectFs(PET_RES.length);

    /* 我的萌宠：手机扫码传上来的透明底 Q 版图，运行时从 filesDir/my_pets 动态加载，
       排在换宠面板第二行末尾，前面再留一张「加萌宠」的卡 */
    private static final int MY_BASE = 1000;
    private final ArrayList<Bitmap> myBmps = new ArrayList<Bitmap>();
    private final ArrayList<String> myNames = new ArrayList<String>();
    private final ArrayList<RectF> myRects = new ArrayList<RectF>();
    private final ArrayList<RectF> myDelRects = new ArrayList<RectF>();
    private final ArrayList<File> myFiles = new ArrayList<File>();
    private final RectF addRect = new RectF();
    private Runnable addPetHook = null;

    private final float[] verts = new float[VN * 2];
    private final float[] vx0 = new float[VN];
    private final float[] vy0 = new float[VN];
    private final float[] wFruit = new float[VN];
    private final float[] wHead = new float[VN];

    private final Paint petPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    /* 夜间（18:00-06:59）自动压暗背景，白天保持淡紫 */
    private float bgK = 1f;
    private int nightMark = -1;
    private long nightCheckAt = 0L;
    private int subTone = 0x808B84A6;
    private final Paint tmpPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint partPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dbgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint clockPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint clockSubPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint halowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF dst = new RectF();
    private final RectF singDst = new RectF();

    /* 银发女孩唱歌：res/raw 里 121 张真视频逐帧（24fps，5.04 秒）
       静止一阵子自动唱一遍，唱完回到静止 */
    private static final int SING_N = 121;
    private static final float SING_FPS = 24f;
    private static final int SING_RING = 16;
    private static final int SING_AHEAD = 8;
    private final Bitmap[] singRing = new Bitmap[SING_RING];
    private final Object singLock = new Object();
    private int[] singIds = null;
    private int singLoaded = -1;
    private int singShown = -1;
    private boolean singPass = false;
    private long singPassAt = 0L;
    private long singNextAt = 0L;
    private Thread singThread = null;
    private volatile boolean singLoaderOn = false;
    private final Path shape = new Path();

    /* 时钟 */
    private static final String[] WEEK = {"周日", "周一", "周二", "周三", "周四", "周五", "周六"};
    private static final String[] WEEK_EN = {"SUN", "MON", "TUE", "WED", "THU", "FRI", "SAT"};
    private final SimpleDateFormat fmtTime = new SimpleDateFormat("HH:mm", Locale.CHINA);
    private final SimpleDateFormat fmtDate = new SimpleDateFormat("M月d日", Locale.CHINA);
    private final SimpleDateFormat fmtDateShort = new SimpleDateFormat("M/d", Locale.CHINA);
    private final Calendar cal = Calendar.getInstance();
    private String clockMain = "", clockSub = "", clockDate = "", clockWeek = "";
    private Typeface cuteFace = null;
    private long clockAt = 0L;

    /* 布局 */
    private int vw, vh;
    private float cx, groundY, k, bw, bh;
    private float safeTop = 0f;
    private boolean narrow = false;
    // 1/3 分屏双击时钟：记录上一次点击，用来判双击
    private long clockTapAt = 0L;
    private float clockTapX = 0f, clockTapY = 0f;
    private boolean overlayMode = false;
    private Runnable onLongPress;
    private RadialGradient haloGrad, shadowGrad, floorGrad, vignetteGrad;

    /* 时间戳 */
    private long bornAt, now, lastDraw;
    private boolean firstFrame = true;
    private long blinkAt, blinkStart = -100000L, blinkDur = 300L;
    private long hopStart = -100000L, hopDur = 560L;
    private long tapAt = -100000L;
    private float tapHeadDeg;

    private final Random rnd = new Random();
    private final ArrayList<Part> parts = new ArrayList<>();

    private static final class Part {
        float x, y, vx, vy, life, max, size, rot, vr;
        int type;
    }

    public PetView(Context ctx) {
        super(ctx);
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inPreferredConfig = Bitmap.Config.ARGB_8888;
        eye = BitmapFactory.decodeResource(getResources(), R.drawable.eye, o);
        for (int i = 0; i < PET_RES.length; i++) {
            petBmps[i] = BitmapFactory.decodeResource(getResources(), PET_RES[i], o);
        }
        try {
            cuteFace = ctx.getResources().getFont(R.font.zcool_huangyou);
        } catch (Throwable e) {
            cuteFace = Typeface.create("sans-serif-black", Typeface.BOLD);
        }
        prefs = ctx.getSharedPreferences("pet", Context.MODE_PRIVATE);
        pSize = prefs.getFloat("clk_size", pSize);
        pMargin = prefs.getFloat("clk_margin", pMargin);
        pBase = prefs.getFloat("clk_base", pBase);
        pGap = prefs.getFloat("clk_gap", pGap);
        pDateK = prefs.getFloat("clk_datek", pDateK);
        reloadMyPets();
        petIdx = prefs.getInt("idx", 0);
        if (!petValid(petIdx)) petIdx = 0;
        applyPet(petIdx);
        colorIdx = Math.max(0, Math.min(PAL.length - 1, prefs.getInt("bg_color", 0)));
        videoIdx = Math.max(0, Math.min(VID_NAME.length - 1, prefs.getInt("bg_video", 0)));
        int bgMode = prefs.getInt("bg_mode", 0);
        videoBg = bgMode == 1;
        customBg = bgMode == 2 || bgMode == 3;
        custIdx = customBg ? prefs.getInt("bg_cust", -1) : -1;

        bornAt = SystemClock.uptimeMillis();
        blinkAt = bornAt + 2600;
        setKeepScreenOn(true);
    }

    /* ---------------- 我的萌宠：动态加载 + 统一取图/取位 ---------------- */

    private boolean isMy(int i) {
        return i >= MY_BASE;
    }

    private boolean petValid(int i) {
        if (i < 0) return false;
        if (isMy(i)) return (i - MY_BASE) < myBmps.size();
        return i < PET_RES.length;
    }

    private Bitmap petBmpAt(int i) {
        if (isMy(i)) {
            int k = i - MY_BASE;
            return (k >= 0 && k < myBmps.size()) ? myBmps.get(k) : null;
        }
        return (i >= 0 && i < petBmps.length) ? petBmps[i] : null;
    }

    private String petNameAt(int i) {
        if (isMy(i)) {
            int k = i - MY_BASE;
            return (k >= 0 && k < myNames.size()) ? myNames.get(k) : "我的萌宠";
        }
        return (i >= 0 && i < PET_NAME.length) ? PET_NAME[i] : "";
    }

    /** 我的萌宠都是半身透明立绘，贴屏底、关网格扭动 */
    private boolean isHalfPet(int i) {
        if (isMy(i)) return true;
        return i >= 0 && i < PET_HALF.length && PET_HALF[i];
    }

    private float petAxAt(int i) {
        if (isMy(i)) return 0.5f;
        return (i >= 0 && i < PET_GEO.length) ? PET_GEO[i][0] : 0.5f;
    }

    private float petNeckAt(int i) {
        if (isMy(i)) return 0.30f;
        return (i >= 0 && i < PET_GEO.length) ? PET_GEO[i][1] : 0.52f;
    }

    public void setAddPetHook(Runnable r) {
        addPetHook = r;
    }

    /** 扫码传完图后自动切到最新的那只 */
    public void selectLastMyPet() {
        if (myBmps.isEmpty()) return;
        switchPet(MY_BASE + (myBmps.size() - 1));
        invalidate();
    }

    /** 切到第 i 只（含我的萌宠），供外部调用 */
    public void selectPet(int i) {
        switchPet(i);
        invalidate();
    }

    /** 扫描 filesDir/my_pets 下的透明底图片，装进面板第二行 */
    public void reloadMyPets() {
        File d = new File(getContext().getFilesDir(), "my_pets");
        if (!d.exists()) d.mkdirs();
        File[] fs = d.listFiles();
        ArrayList<File> list = new ArrayList<File>();
        if (fs != null) {
            for (int k = 0; k < fs.length; k++) {
                String nm = fs[k].getName().toLowerCase(Locale.US);
                if (!fs[k].isFile()) continue;
                if (nm.endsWith(".png") || nm.endsWith(".webp")) list.add(fs[k]);
            }
        }
        // 按文件名排序，保证每次进面板顺序稳定
        java.util.Collections.sort(list, new java.util.Comparator<File>() {
            @Override public int compare(File a, File b) { return a.getName().compareTo(b.getName()); }
        });
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inPreferredConfig = Bitmap.Config.ARGB_8888;
        myBmps.clear();
        myNames.clear();
        myFiles.clear();
        int max = Math.min(list.size(), 6);
        for (int k = 0; k < max; k++) {
            File f = list.get(k);
            Bitmap b = null;
            try { b = BitmapFactory.decodeFile(f.getAbsolutePath(), o); } catch (Throwable ignore) { }
            if (b == null) continue;
            // 太大就缩到 900 高，省内存
            if (b.getHeight() > 900) {
                int nh = 900, nw = Math.max(1, Math.round(b.getWidth() * (900f / b.getHeight())));
                Bitmap s = Bitmap.createScaledBitmap(b, nw, nh, true);
                if (s != b) b.recycle();
                b = s;
            }
            myBmps.add(b);
            myFiles.add(f);
            String nm = f.getName();
            int dot = nm.lastIndexOf('.');
            if (dot > 0) nm = nm.substring(0, dot);
            // 文件名形如 pet_1766..._原名，去掉前两段只留原名
            if (nm.startsWith("pet_")) {
                String rest = nm.substring(4);
                int u2 = rest.indexOf('_');
                if (u2 > 0) nm = rest.substring(u2 + 1);
                else nm = rest;
            }
            if (nm.length() > 6) nm = nm.substring(0, 6);
            if (nm.length() == 0) nm = "我的萌宠";
            myNames.add(nm);
        }
        while (myRects.size() < myBmps.size()) myRects.add(new RectF());
        while (myDelRects.size() < myBmps.size()) myDelRects.add(new RectF());
        // 选中的那只如果已经不在了，退回第一只
        if (isMy(petIdx) && !petValid(petIdx)) {
            petIdx = 0;
            applyPet(0);
        }
        invalidate();
    }

    /** 切到第 i 只萌宠：换贴图，并按新图重算网格基准与脖子位置 */
    private void applyPet(int i) {
        try {
            applyPetInner(i);
        } catch (Throwable e) {
            softError("applyPet(" + i + ")", e);
            try { applyPetInner(0); } catch (Throwable ignore) { }
        }
    }

    private void applyPetInner(int i) {
        Bitmap nb = petBmpAt(i);
        if (nb == null) nb = petBmps[0];
        pet = nb;
        spriteW = pet.getWidth();
        spriteH = pet.getHeight();
        axFrac = petAxAt(i);
        boolean duoArt = (!isMy(i) && PET_RES[i] == R.drawable.pet5);
        // 半身拟真人物：关掉网格头部扭动（会把脸拉伸变形），只保留整体刚性位移
        boolean halfArt = isHalfPet(i);
        warpK = (duoArt || halfArt) ? 0f : 1f;
        animK = (duoArt || halfArt) ? 0.5f : 1f;
        neckPX = 0.5f * spriteW;
        neckPY = petNeckAt(i) * spriteH;
        for (int j = 0; j <= MY; j++) {
            for (int w = 0; w <= MX; w++) {
                int idx = j * (MX + 1) + w;
                float u = w / (float) MX, v = j / (float) MY;
                float y = v * spriteH;
                vx0[idx] = u * spriteW;
                vy0[idx] = y;
                wHead[idx] = smooth(neckPY + 74f, neckPY - 34f, y);
                wFruit[idx] = smooth(spriteH * 0.175f, spriteH * 0.055f, y);
            }
        }
        if (vw > 0 && vh > 0) onSizeChanged(vw, vh, 0, 0);
        singReset();
    }

    /* ------- 银发女孩唱歌：真视频逐帧，静止一阵子自动唱一遍（不做拉伸/贴图变形） ------- */

    private boolean singPet() {
        return petIdx < PET_RES.length && PET_RES[petIdx] == R.drawable.pet13;
    }

    /** 121 张帧放在 res/raw/sing_000.webp … sing_120.webp，直接用编译期 id */
    private int[] singIds() {
        if (singIds == null) singIds = SingFrames.IDS;
        return singIds;
    }

    /** 解出一帧：每次都是新位图对象，硬件渲染器才不会把画面缓存成第一帧 */
    private Bitmap singDecodeFresh(int i) {
        int[] ids = singIds();
        if (ids == null || i < 0 || i >= ids.length || ids[i] == 0) return null;
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inPreferredConfig = Bitmap.Config.ARGB_8888;
            return BitmapFactory.decodeResource(getResources(), ids[i], o);
        } catch (Throwable e) {
            return null;
        }
    }

    /** 空闲多久后唱一遍：25~45 秒随机，不是每次都一样 */
    private long singDelay() {
        return 25000L + rnd.nextInt(20000);
    }

    /** 换宠/初始化：回到静止状态并重新排期 */
    private void singReset() {
        singPass = false;
        singPassAt = 0L;
        singLoaded = -1;
        singShown = -1;
        singNextAt = now + singDelay();
        synchronized (singLock) {
            singLoaderOn = false;
            java.util.Arrays.fill(singRing, null);
            singLock.notifyAll();
        }
    }

    /** 开始唱一遍：清队列、叫醒后台解码线程 */
    private void singStartPass() {
        singPass = true;
        singPassAt = now;
        synchronized (singLock) {
            java.util.Arrays.fill(singRing, null);
            singLoaded = -1;
            singShown = -1;
            singLoaderOn = true;
            if (singThread == null) {
                singThread = new Thread(new Runnable() {
                    @Override public void run() { singLoader(); }
                }, "sing-loader");
                singThread.setDaemon(true);
                singThread.start();
            }
            singLock.notifyAll();
        }
    }

    /** 后台解码：只比画面超前 SING_AHEAD 帧，界面线程一次解码都不做 */
    private void singLoader() {
        while (true) {
            int seq;
            synchronized (singLock) {
                if (!singLoaderOn) { singThread = null; return; }
                seq = singLoaded + 1;
                if (seq >= SING_N || seq > singShown + SING_AHEAD) {
                    try { singLock.wait(4); } catch (InterruptedException e) { singThread = null; return; }
                    continue;
                }
            }
            Bitmap b = singDecodeFresh(seq);
            synchronized (singLock) {
                if (!singLoaderOn) { singThread = null; return; }
                if (b != null) singRing[seq % SING_RING] = b;
                singLoaded = seq;
            }
        }
    }

    /** 当前该画的帧：按 24fps 走真实帧号，只取后台已经解好的 */
    private Bitmap singFrame() {
        if (!singPass) return null;
        int target = (int) ((now - singPassAt) * SING_FPS / 1000f);
        if (target < 0) target = 0;
        if (target >= SING_N) target = SING_N - 1;
        synchronized (singLock) {
            if (target > singLoaded) target = singLoaded;
            if (target >= 0) {
                Bitmap b = singRing[target % SING_RING];
                if (b != null && !b.isRecycled()) {
                    singShown = target;
                    return b;
                }
            }
            if (singShown >= 0) {
                Bitmap last = singRing[singShown % SING_RING];
                if (last != null && !last.isRecycled()) return last;
            }
        }
        return null;
    }

    /** 静止计时：够久了唱一遍，一遍唱完回到静止 */
    private void updateSing() {
        if (!singPet()) {
            if (singPass || singLoaderOn) singReset();
            return;
        }
        if (singPass) {
            if (now - singPassAt >= SING_N * 1000L / (long) SING_FPS + 150L) {
                singPass = false;
                singNextAt = now + singDelay();
                synchronized (singLock) {
                    singLoaderOn = false;
                    singLock.notifyAll();
                }
            }
        } else if (now >= singNextAt) {
            singStartPass();
        }
    }

    private void switchPet(int i) {
        if (!petValid(i)) return;
        forceSolidBg();
        if (i == petIdx) {
            invalidate();
            return;
        }
        petIdx = i;
        prefs.edit().putInt("idx", i).apply();
        applyPet(i);
        burstHearts(cx, groundY - bh * 0.55f, 7);
        invalidate();
    }

    /** 换萌宠时自动退出视频/图片背景，回到底色（保留上次选的色） */
    private void forceSolidBg() {
        boolean custom = customBg;
        customBg = false;
        custIdx = -1;
        if (!videoBg && !custom) return;
        videoBg = false;
        setCustomImage(null);
        prefs.edit().putInt("bg_mode", 0).putInt("bg_color", colorIdx).apply();
        if (bgHost != null) bgHost.stopVideo();
        nightMark = -1;
        nightCheckAt = 0L;
        bgK = 1f;
        applyBg();
        subTone = (colorIdx != 0) ? 0xB4C9C2DE : 0x808B84A6;
        invalidate();
    }

    /** 桌面悬浮模式：透明背景、只画萌宠，不画时钟 */
    public void setOverlayMode(boolean v) {
        if (overlayMode == v) return;
        overlayMode = v;
        if (vw > 0 && vh > 0) onSizeChanged(vw, vh, 0, 0);
        invalidate();
    }

    public boolean isOverlayMode() { return overlayMode; }

    public void setOnLongPress(Runnable r) { onLongPress = r; }

    /** 悬浮模式下拖动宠物：把手指位移交给 Service 移动窗口 */
    public interface DragListener { void onDrag(float dx, float dy); }
    private DragListener dragListener;
    public void setDragListener(DragListener l) { dragListener = l; }

    private static float clamp(float v, float a, float b) { return v < a ? a : (v > b ? b : v); }

    private static float smooth(float a, float b, float x) {
        float t = clamp((x - a) / (b - a), 0f, 1f);
        return t * t * (3f - 2f * t);
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        vw = w;
        vh = h;
        if (w <= 0 || h <= 0) return;

        // 竖长窗口（1/3 分屏那种）走另一套版式：时钟居顶、萌宠变小并下移
        boolean wasNarrow = narrow;
        narrow = h > w * 1.12f;
        if (narrow != wasNarrow && bgHost != null) bgHost.setNarrow(narrow);
        // 1/3 分屏时车机会把自绘状态栏画在窗口顶上，这里留出物理安全区（文档 3.4）
        safeTop = narrow ? statusBarHeightPx() : 0f;
        if (overlayMode) {
            // 悬浮窗口本身就是宠物盒子：宠物铺满窗口，边界由 Service 控制
            k = Math.min(w * 0.94f / spriteW, h * 0.94f / spriteH);
            bw = spriteW * k;
            bh = spriteH * k;
            cx = w * 0.5f;
            groundY = h * 0.97f;
        } else if (narrow) {
            boolean halfN = isHalfPet(petIdx);
            k = halfN ? Math.min(h * 0.46f / spriteH, w * 0.92f / spriteW)
                      : Math.min(h * 0.45f / spriteH, w * 0.92f / spriteW);
            bw = spriteW * k;
            bh = spriteH * k;
            cx = w * 0.5f;
            groundY = halfN ? h * 1.0f : h * 0.995f;
        } else {
            boolean half = isHalfPet(petIdx);
            k = half ? Math.min(h * 0.62f / spriteH, w * 0.90f / spriteW)
                     : Math.min(h * 0.63f / spriteH, w * 0.84f / spriteW);
            bw = spriteW * k;
            bh = spriteH * k;
            cx = w * 0.5f;
            groundY = half ? h * 1.0f : h * 0.935f;
        }

        applyBg();
        shadowGrad = new RadialGradient(0, 0, 1f,
                new int[]{0x59000000, 0x26000000, 0x00000000},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
        floorGrad = new RadialGradient(0, 0, 1f,
                new int[]{0x3DFFFFFF, 0x12FFFFFF, 0x00FFFFFF},
                new float[]{0f, 0.6f, 1f}, Shader.TileMode.CLAMP);
        vignetteGrad = new RadialGradient(cx, h * 0.46f, Math.max(w, h) * 0.86f,
                new int[]{0x00000000, 0x00000000, 0x1C000000},
                new float[]{0f, 0.62f, 1f}, Shader.TileMode.CLAMP);

        applyBg();

        // 换宠按钮只在横版大窗出现，1/3 分屏窄窗不加
        btnR = Math.max(dp(44), vh * 0.050f);
        btnCx = dp(26) + btnR;
        btnCy = vh - dp(26) - btnR;
    }

    /** 按昼夜重建背景渐变与光晕：夜间整体压暗一档，避免晚上开车刺眼 */
    private void applyBg() {
        if (vw <= 0 || vh <= 0) return;
        boolean night = bgK < 0.99f;
        // 默认淡紫跟随系统深色模式换成深紫；其他方案本身就是暗色，不再变
        int[] cs = !night ? PAL[colorIdx]
                : (colorIdx == 0 ? PAL_NIGHT : nightDim(PAL[colorIdx]));
        bgPaint.setShader(new LinearGradient(0, 0, 0, vh, cs,
                new float[]{0f, 0.22f, 0.45f, 0.63f, 0.84f, 1f}, Shader.TileMode.CLAMP));
        int ha1 = night ? 0x22FFFFFF : 0x3AFFFFFF;
        int ha2 = night ? 0x0AFFFFFF : 0x12FFFFFF;
        haloGrad = new RadialGradient(cx, groundY - bh * 0.52f, Math.min(vw, vh) * 0.86f,
                new int[]{ha1, ha2, 0x00FFFFFF},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
    }

    /** 深色预设夜里再压一档（0.86），和白天拉出差别 */
    private static int[] nightDim(int[] pal) {
        int[] out = new int[pal.length];
        for (int i = 0; i < pal.length; i++) {
            int c = pal[i];
            int a = (c >>> 24) & 0xFF;
            int r = (int) (((c >> 16) & 0xFF) * 0.86f);
            int g = (int) (((c >> 8) & 0xFF) * 0.86f);
            int b = (int) ((c & 0xFF) * 0.86f);
            out[i] = (a << 24) | (r << 16) | (g << 8) | b;
        }
        return out;
    }

    /** 颜色亮度 0-255，用来决定叠在上面的文字用深色还是白色 */
    private static int lumOf(int c) {
        return (((c >> 16) & 0xFF) * 299 + ((c >> 8) & 0xFF) * 587 + (c & 0xFF) * 114) / 1000;
    }

    /** 每分钟最多判定一次：18:00 到次日 06:59 算夜间 */
    private void refreshNight() {
        if (now - nightCheckAt < 2000L) return;
        nightCheckAt = now;
        int mode = getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
        boolean night = mode == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        int mark = night ? 1 : 0;
        if (mark == nightMark) return;
        nightMark = mark;
        bgK = night ? 0.68f : 1f;
        subTone = (night || colorIdx != 0) ? 0xB4C9C2DE : 0x808B84A6;
        applyBg();
    }

    /* ---------------- 交互 ---------------- */

    private float downX, downY, lastRawX, lastRawY;
    private long downAt;

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX();
                downY = e.getY();
                lastRawX = e.getRawX();
                lastRawY = e.getRawY();
                downAt = SystemClock.uptimeMillis();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (overlayMode && dragListener != null) {
                    float rdx = e.getRawX() - lastRawX;
                    float rdy = e.getRawY() - lastRawY;
                    lastRawX = e.getRawX();
                    lastRawY = e.getRawY();
                    if (Math.abs(rdx) > 0.01f || Math.abs(rdy) > 0.01f) dragListener.onDrag(rdx, rdy);
                }
                return true;
            case MotionEvent.ACTION_UP:
                float dur = SystemClock.uptimeMillis() - downAt;
                if (bgMenuOpen) {
                    handleBgTap(e.getX(), e.getY());
                    return true;
                }
                if (tunerOpen) {
                    handleTunerTap(e.getX(), e.getY());
                    return true;
                }
                if (pickerOpen) {
                    handlePickerTap(e.getX(), e.getY());
                    return true;
                }
                if (!overlayMode && dur < 600
                        && Math.hypot(e.getX() - downX, e.getY() - downY) < dp(40)
                        && (narrow ? inNarrowClock(e.getX(), e.getY()) : inWideClock(e.getX(), e.getY()))) {
                    long tn = SystemClock.uptimeMillis();
                    if (clockTapAt > 0L && tn - clockTapAt < 460L
                            && Math.hypot(e.getX() - clockTapX, e.getY() - clockTapY) < dp(140)) {
                        clockTapAt = 0L;
                        bgMenuOpen = true;
                        bgPage = narrow ? PG_PETS : PG_TOP;
                        pickerOpen = false;
                        tunerOpen = false;
                        invalidate();
                        return true;
                    }
                    clockTapAt = tn;
                    clockTapX = e.getX();
                    clockTapY = e.getY();
                }
                if (Math.hypot(e.getX() - downX, e.getY() - downY) < dp(40)) {
                    if (dur >= 900) {
                        if (!overlayMode && !narrow && downX < vw * 0.42f && downY < vh * 0.46f) {
                            // 长按左上角：打开时间/日期调节面板
                            pickerOpen = false;
                            tunerOpen = true;
                            invalidate();
                        } else if (onLongPress != null) {
                            onLongPress.run();
                        }
                    } else if (dur < 900) {
                        tap(e.getX(), e.getY());
                    }
                }
                return true;
        }
        return super.onTouchEvent(e);
    }

    private void tap(float x, float y) {
        now = SystemClock.uptimeMillis();
        hopStart = now;
        hopDur = 540L;
        tapAt = now;
        tapHeadDeg = clamp((x - cx) / Math.max(1f, vw * 0.3f), -1f, 1f) * 7.5f;
        burstHearts(clamp(x, dp(24), vw - dp(24)), y, 5 + rnd.nextInt(3));
        if (!singPass) singNextAt = now + singDelay();
    }

    /* ---------------- 主循环 ---------------- */

    @Override
    protected void onDraw(Canvas c) {
        try {
            drawFrame(c);
        } catch (Throwable e) {
            // 画崩了不让进程死：记日志，退回默认萌宠再试
            softError("onDraw", e);
            try { if (petIdx != 0) { petIdx = 0; applyPet(0); } } catch (Throwable ignore) { }
            try { postInvalidateOnAnimation(); } catch (Throwable ignore) { }
        }
    }

    private void drawFrame(Canvas c) {
        now = SystemClock.uptimeMillis();
        refreshNight();
        float dt = firstFrame ? 0.016f : Math.min(0.05f, (now - lastDraw) / 1000f);
        lastDraw = now;
        firstFrame = false;
        float t = (now - bornAt) / 1000f;

        update(dt);
        drawScene(c, t);
        postInvalidateOnAnimation();
    }

    /** 非致命异常记到 crash.log，用户可以在上传页点「看日志」念给我 */
    private void softError(String where, Throwable e) {
        CrashLog.write(getContext(), "SOFT@" + where, e);
    }

    private void update(float dt) {
        if (blinkStart < 0 && now >= blinkAt) {
            blinkStart = now;
            blinkDur = (rnd.nextInt(5) == 0) ? 460L : 290L;
            blinkAt = now + 2300 + rnd.nextInt(4000);
        }
        if (blinkStart > 0 && now - blinkStart > blinkDur + 260) blinkStart = -1;
        if (now - tapAt > 1900) tapHeadDeg = 0f;
        updateSing();

        for (int i = parts.size() - 1; i >= 0; i--) {
            Part p = parts.get(i);
            p.life -= dt;
            if (p.life <= 0) { parts.remove(i); continue; }
            p.x += p.vx * dt;
            p.y += p.vy * dt;
            p.vy += dp(12) * dt;
            p.rot += p.vr * dt;
        }
    }

    private float blinkAlpha() {
        if (blinkStart < 0) return 0f;
        long e = now - blinkStart;
        if (e < 90) return e / 90f;
        if (e < blinkDur - 90) return 1f;
        if (e < blinkDur) return 1f - (e - (blinkDur - 90)) / 90f;
        return 0f;
    }

    /* ---------------- 绘制 ---------------- */

    private void drawScene(Canvas c, float t) {
        boolean custVideo = customBg && custIdx >= 0 && custIdx < custType.length && custType[custIdx] == 0;
        boolean custPic = customBg && custImage != null && !custImage.isRecycled();
        if (!overlayMode && !narrow && (videoBg || custVideo || custPic)) {
            if (custPic) drawCover(c, custImage);
            drawClock(c);
            drawLyrics(c);
            if (bgMenuOpen) drawBgMenu(c);
            return;
        }
        if (!overlayMode) {
            c.drawRect(0, 0, vw, vh, bgPaint);
            tmpPaint.setShader(haloGrad);
            c.drawRect(0, 0, vw, vh, tmpPaint);

            c.save();
            c.translate(cx, groundY);
            c.scale(bw * 1.1f, bw * 0.2f);
            tmpPaint.setShader(floorGrad);
            c.drawCircle(0, 0, 1f, tmpPaint);
            c.restore();
        }

        float hop = 0f, squash = 0f;
        long he = now - hopStart;
        if (he < hopDur) {
            float u = he / (float) hopDur;
            hop = (float) Math.sin(Math.PI * u) * bh * 0.075f;
            squash = 0.022f * (float) Math.cos(Math.PI * u);
        }

        float breathe = (isHalfPet(petIdx) ? 0.007f : 0.014f) * animK
                * (float) Math.sin(t * TAU / 3.4f);
        float sy = 1f + breathe + squash;
        float sx = 1f - 0.5f * (breathe + squash);
        float rotDeg = 1.1f * animK * (float) Math.sin(t * TAU / 7.6f);
        float sinRot = (float) Math.sin(Math.toRadians(rotDeg));
        float swayPx = 2.0f * animK * (float) Math.sin(t * TAU / 9.6f);

        float headDeg = 3.4f * (float) Math.sin(t * TAU / 6.8f + 0.9f)
                + 1.0f * (float) Math.sin(t * TAU / 2.5f)
                + 3.4f * (float) Math.sin(t * TAU / 17f);
        headDeg += tapHeadDeg * clamp(1f - (now - tapAt) / 1900f, 0f, 1f);
        headDeg *= warpK;
        float sinAng = (float) Math.sin(Math.toRadians(headDeg));
        float bob = 1.7f * warpK * (float) Math.sin(t * TAU / 3.4f + 0.4f);

        float fruitX = 3.0f * warpK * (float) Math.sin(t * TAU / 2.2f + 1.1f);
        float fruitY = 1.4f * warpK * (float) Math.sin(t * TAU / 1.7f);

        // 脚下影子
        if (!overlayMode) {
            c.save();
            c.translate(cx, groundY + dp(3));
            float fade = 1f - hop / (bh * 0.5f);
            float sScale = bw * 0.40f * fade;
            c.scale(Math.max(dp(6), sScale), Math.max(dp(2), bw * 0.075f * fade));
            tmpPaint.setShader(shadowGrad);
            c.drawCircle(0, 0, 1f, tmpPaint);
            c.restore();
        }

        for (int idx = 0; idx < VN; idx++) {
            float x = vx0[idx], y = vy0[idx];
            float dx = (x - axFrac * spriteW) * (sx - 1f);
            float dy = (spriteH - y) * (sy - 1f);
            dx += -sinRot * (y - spriteH) + swayPx * (y / spriteH);
            dy += sinRot * (x - axFrac * spriteW);

            float hw = wHead[idx];
            if (hw > 0.001f) {
                dx += -sinAng * (y - neckPY) * hw;
                dy += (sinAng * (x - axFrac * spriteW) + bob) * hw;
            }
            float fw = wFruit[idx];
            if (fw > 0.001f) {
                dx += fruitX * fw;
                dy += fruitY * fw;
            }
            verts[idx * 2] = (x + dx) * k - axFrac * bw;
            verts[idx * 2 + 1] = (y + dy) * k - bh;
        }

        // 银发女孩：直接播放真视频逐帧（整帧刚性贴屏，不做网格拉伸）
        Bitmap singFr = singFrame();
        if (singFr != null && !singFr.isRecycled()) {
            float fs = bh / (float) singFr.getHeight();
            float fwid = singFr.getWidth() * fs;
            singDst.set(cx - fwid * 0.5f, groundY - hop - bh, cx + fwid * 0.5f, groundY - hop);
            c.drawBitmap(singFr, null, singDst, petPaint);
            drawParts(c);
        } else {
            c.save();
            c.translate(cx, groundY - hop);
            c.drawBitmapMesh(pet, MX, MY, verts, 0, null, 0, petPaint);

            // 眨眼：闭眼贴片走同一套网格顶点，和身体完全同步，不会穿模（只有小柿子有闭眼贴图）
            float ba = (!isMy(petIdx) && PET_RES[petIdx] == R.drawable.pet) ? blinkAlpha() : 0f;
            if (ba > 0.01f) {
                petPaint.setAlpha((int) (255 * clamp(ba, 0f, 1f)));
                c.drawBitmapMesh(eye, MX, MY, verts, 0, null, 0, petPaint);
                petPaint.setAlpha(255);
            }
            c.restore();
            drawParts(c);
        }
        if (!overlayMode) {
            drawClock(c);
            drawLyrics(c);

            tmpPaint.setShader(vignetteGrad);
            c.drawRect(0, 0, vw, vh, tmpPaint);

            // 左下角换宠按钮已取消：双击左上角时间呼出自定义菜单
            if (pickerOpen && !narrow) drawPicker(c);
            if (bgMenuOpen) drawBgMenu(c);
            if (tunerOpen && !narrow) drawTuner(c);
        }
    }

    /* ---------------- 换宠按钮 + 选择面板 ---------------- */

    /* ---------------- 歌词：右上角 5 行居中 ---------------- */

    private String lyricKey = "";

    private void drawLyrics(Canvas c) {
        if (narrow || overlayMode) return;
        if (!MediaWatcher.playing()) {
            lyricKey = "";
            return;
        }
        String t = MediaWatcher.title();
        String a = MediaWatcher.artist();
        String k = t + "|" + a;
        if (!k.equals(lyricKey)) {
            lyricKey = k;
            LyricsRepo.request(t, a);
        }
        java.util.List<LyricsRepo.Line> ls = LyricsRepo.get(t, a);
        if (ls == null || ls.isEmpty()) return;   // 还没拿到歌词就什么都不显示

        long pos = MediaWatcher.positionMs();
        int idx = 0;
        for (int i = 0; i < ls.size(); i++) {
            if (ls.get(i).ms <= pos + 260L) idx = i;
            else break;
        }
        float rightAnchor = vw * 0.925f;
        float midY = safeTop + vh * 0.275f;
        float gapY = vh * 0.065f;
        float sizeMid = vh * 0.046f;
        float sizeNear = vh * 0.038f;
        float sizeFar = vh * 0.033f;
        tmpPaint.setShader(null);
        tmpPaint.setStyle(Paint.Style.FILL);
        tmpPaint.setTextAlign(Paint.Align.CENTER);
        tmpPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        // 以当前句右边界定位中心轴，整块位置保持不变
        tmpPaint.setTextSize(sizeMid);
        float w0 = tmpPaint.measureText(ls.get(idx).text);
        float maxW0 = vw * 0.44f;
        if (w0 > maxW0 && w0 > 0f) w0 = maxW0;
        float cx = rightAnchor - w0 / 2f;
        for (int d = -2; d <= 2; d++) {
            int i = idx + d;
            if (i < 0 || i >= ls.size()) continue;
            float sz = d == 0 ? sizeMid : (Math.abs(d) == 1 ? sizeNear : sizeFar);
            int col = d == 0 ? 0xFFFFFFFF : (Math.abs(d) == 1 ? 0x88FFFFFF : 0x55FFFFFF);
            drawLyricLine(c, ls.get(i).text, cx, midY + d * gapY, sz, col);
        }
        tmpPaint.setTextAlign(Paint.Align.LEFT);
    }

    private void drawLyricLine(Canvas c, String s, float cx, float y, float size, int color) {
        if (s == null || s.length() == 0) return;
        tmpPaint.setTextSize(size);
        float maxW = vw * 0.44f;
        float w = tmpPaint.measureText(s);
        if (w > maxW && w > 0f) tmpPaint.setTextSize(size * (maxW / w));
        tmpPaint.setColor(0x8C000000);
        c.drawText(s, cx + dp(1.6f), y + dp(2.0f), tmpPaint);
        tmpPaint.setColor(color);
        c.drawText(s, cx, y, tmpPaint);
    }

    private void drawSwitchButton(Canvas c) {
        tmpPaint.setShader(null);
        tmpPaint.setStyle(Paint.Style.FILL);
        tmpPaint.setColor(0x4DFFFFFF);
        c.drawCircle(btnCx, btnCy, btnR, tmpPaint);
        tmpPaint.setStyle(Paint.Style.STROKE);
        tmpPaint.setStrokeWidth(Math.max(dp(1.4f), vh * 0.0022f));
        tmpPaint.setColor(0xA6FFFFFF);
        c.drawCircle(btnCx, btnCy, btnR, tmpPaint);

        // 两条对向箭头，表示切换
        float a = btnR * 0.42f, g = btnR * 0.20f;
        tmpPaint.setStyle(Paint.Style.STROKE);
        tmpPaint.setStrokeWidth(Math.max(dp(2.0f), vh * 0.0034f));
        tmpPaint.setStrokeCap(Paint.Cap.ROUND);
        tmpPaint.setColor(0xFFFFFFFF);
        c.drawLine(btnCx - a, btnCy - g, btnCx + a, btnCy - g, tmpPaint);
        c.drawLine(btnCx + a, btnCy - g, btnCx + a * 0.55f, btnCy - g - a * 0.42f, tmpPaint);
        c.drawLine(btnCx + a, btnCy - g, btnCx + a * 0.55f, btnCy - g + a * 0.42f, tmpPaint);
        c.drawLine(btnCx + a, btnCy + g, btnCx - a, btnCy + g, tmpPaint);
        c.drawLine(btnCx - a, btnCy + g, btnCx - a * 0.55f, btnCy + g - a * 0.42f, tmpPaint);
        c.drawLine(btnCx - a, btnCy + g, btnCx - a * 0.55f, btnCy + g + a * 0.42f, tmpPaint);
        tmpPaint.setStrokeCap(Paint.Cap.BUTT);
        tmpPaint.setStyle(Paint.Style.FILL);
    }

    private void drawPicker(Canvas c) {
        tmpPaint.setShader(null);
        // 每次重画先把删除叉的命中区清空，只有画到的「我的萌宠」才重新填
        for (int q = 0; q < myDelRects.size(); q++) myDelRects.get(q).setEmpty();
        tmpPaint.setStyle(Paint.Style.FILL);
        tmpPaint.setColor(0x8A2A2340);
        c.drawRect(0, 0, vw, vh, tmpPaint);

        // 两行分组：第一行默认萌宠，第二行后加的新萌宠 + 我的萌宠 + 「加萌宠」入口
        int row1 = Math.min(6, PET_RES.length);
        int builtinRow2 = PET_RES.length - row1;
        int myCnt = myBmps.size();
        int row2 = builtinRow2 + myCnt + 1;

        float gap = dp(14);
        float cardW = Math.min(vw * 0.155f, vh * 0.28f);
        int maxCnt = Math.max(row1, row2);
        cardW = Math.min(cardW, (vw * 0.94f - (maxCnt - 1) * gap) / maxCnt);
        float cardH = cardW * 1.32f;
        float labelH = vh * 0.062f;
        float gapY = vh * 0.045f;
        float totalH = labelH * 2 + cardH * 2 + gapY;
        float y0 = Math.max(vh * 0.06f, (vh - totalH) * 0.5f);

        float nameSize = Math.min(vh * 0.025f, cardW * 0.20f);
        float tagSize = Math.min(vh * 0.015f, cardW * 0.12f);
        float rad = dp(16);

        tmpPaint.setTextAlign(Paint.Align.CENTER);
        tmpPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));

        for (int g = 0; g < 2; g++) {
            int cnt = g == 0 ? row1 : row2;
            if (cnt <= 0) continue;
            float ty = y0 + g * (labelH + cardH + gapY);

            tmpPaint.setTextSize(vh * 0.028f);
            tmpPaint.setColor(0xE6FFFFFF);
            String lab = g == 0 ? "默认萌宠" : "6.4 要 9.9元萌宠";
            tmpPaint.setTextAlign(Paint.Align.LEFT);
            float labW = tmpPaint.measureText(lab);
            c.drawText(lab, (vw - labW) * 0.5f, ty + labelH * 0.5f + vh * 0.010f, tmpPaint);
            tmpPaint.setTextAlign(Paint.Align.CENTER);

            float top = ty + labelH;
            float rowW = cnt * cardW + (cnt - 1) * gap;
            float x0 = (vw - rowW) * 0.5f;

            for (int j = 0; j < cnt; j++) {
                float l = x0 + j * (cardW + gap);
                RectF rc;
                int petId = -1;
                boolean isAdd = false;
                if (g == 0) {
                    petId = j;
                    rc = cardRect[petId];
                } else if (j < builtinRow2) {
                    petId = row1 + j;
                    rc = cardRect[petId];
                } else if (j < builtinRow2 + myCnt) {
                    int k = j - builtinRow2;
                    petId = MY_BASE + k;
                    while (myRects.size() <= k) myRects.add(new RectF());
                    rc = myRects.get(k);
                } else {
                    isAdd = true;
                    rc = addRect;
                }
                rc.set(l, top, l + cardW, top + cardH);

                boolean sel = (!isAdd && petId == petIdx);

                if (isAdd) {
                    // 「加萌宠」：虚线感的淡卡 + 大加号
                    tmpPaint.setStyle(Paint.Style.FILL);
                    tmpPaint.setColor(0x1FFFFFFF);
                    c.drawRoundRect(rc, rad, rad, tmpPaint);
                    tmpPaint.setStyle(Paint.Style.STROKE);
                    tmpPaint.setStrokeWidth(dp(1.6f));
                    tmpPaint.setColor(0x8AFFFFFF);
                    c.drawRoundRect(rc, rad, rad, tmpPaint);
                    tmpPaint.setStyle(Paint.Style.FILL);

                    float pcx = rc.centerX(), pcy = rc.centerY() - cardH * 0.06f;
                    float arm = cardW * 0.18f;
                    tmpPaint.setColor(0xFFFFFFFF);
                    tmpPaint.setStrokeWidth(dp(3.2f));
                    tmpPaint.setStrokeCap(Paint.Cap.ROUND);
                    tmpPaint.setStyle(Paint.Style.STROKE);
                    c.drawLine(pcx - arm, pcy, pcx + arm, pcy, tmpPaint);
                    c.drawLine(pcx, pcy - arm, pcx, pcy + arm, tmpPaint);
                    tmpPaint.setStyle(Paint.Style.FILL);
                    tmpPaint.setStrokeCap(Paint.Cap.BUTT);

                    tmpPaint.setTextAlign(Paint.Align.CENTER);
                    tmpPaint.setTextSize(nameSize * 0.92f);
                    tmpPaint.setColor(0xFFFFFFFF);
                    c.drawText("加我的萌宠", rc.centerX(), top + cardH - vh * 0.026f, tmpPaint);
                    tmpPaint.setTextSize(tagSize);
                    tmpPaint.setColor(0x8CFFFFFF);
                    c.drawText("扫码传图", rc.centerX(), top + cardH - vh * 0.009f, tmpPaint);
                    tmpPaint.setTextAlign(Paint.Align.LEFT);
                    continue;
                }

                tmpPaint.setStyle(Paint.Style.FILL);
                tmpPaint.setColor(sel ? 0x5CFFFFFF : 0x2BFFFFFF);
                c.drawRoundRect(rc, rad, rad, tmpPaint);
                tmpPaint.setStyle(Paint.Style.STROKE);
                tmpPaint.setStrokeWidth(sel ? dp(2.4f) : dp(1.2f));
                tmpPaint.setColor(sel ? 0xFFFFFFFF : 0x59FFFFFF);
                c.drawRoundRect(rc, rad, rad, tmpPaint);
                tmpPaint.setStyle(Paint.Style.FILL);

                // 缩略图（贴图缺失时跳过，避免空指针）
                Bitmap b = petBmpAt(petId);
                if (b != null && !b.isRecycled()) {
                    float boxW = cardW * 0.84f, boxH = cardH * 0.66f;
                    float sc = Math.min(boxW / b.getWidth(), boxH / b.getHeight());
                    float dw = b.getWidth() * sc, dh = b.getHeight() * sc;
                    float dl = l + (cardW - dw) * 0.5f;
                    float dt = top + cardH * 0.06f + (boxH - dh) * 0.5f;
                    dst.set(dl, dt, dl + dw, dt + dh);
                    c.drawBitmap(b, null, dst, petPaint);
                }

                // 名字 + 角标
                tmpPaint.setTextAlign(Paint.Align.CENTER);
                tmpPaint.setTextSize(nameSize);
                tmpPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                tmpPaint.setColor(0xFFFFFFFF);
                c.drawText(petNameAt(petId), l + cardW * 0.5f, top + cardH - vh * 0.026f, tmpPaint);
                tmpPaint.setTextSize(tagSize);
                tmpPaint.setColor(sel ? 0xCCFFFFFF : 0x8CFFFFFF);
                String tag = isMy(petId) ? "MINE" : PET_TAG[petId];
                c.drawText(tag, l + cardW * 0.5f, top + cardH - vh * 0.009f, tmpPaint);
                tmpPaint.setTextAlign(Paint.Align.LEFT);

                // 我的萌宠：右上角加个删除叉
                if (isMy(petId)) {
                    int k = petId - MY_BASE;
                    while (myDelRects.size() <= k) myDelRects.add(new RectF());
                    float r = cardW * 0.105f;
                    float dcx = rc.right - r * 1.15f;
                    float dcy = rc.top + r * 1.15f;
                    myDelRects.get(k).set(dcx - r, dcy - r, dcx + r, dcy + r);
                    tmpPaint.setStyle(Paint.Style.FILL);
                    tmpPaint.setColor(0xCC1E1A2B);
                    c.drawCircle(dcx, dcy, r, tmpPaint);
                    tmpPaint.setStyle(Paint.Style.STROKE);
                    tmpPaint.setStrokeWidth(dp(1.6f));
                    tmpPaint.setStrokeCap(Paint.Cap.ROUND);
                    tmpPaint.setColor(0xFFFFFFFF);
                    float a = r * 0.42f;
                    c.drawLine(dcx - a, dcy - a, dcx + a, dcy + a, tmpPaint);
                    c.drawLine(dcx + a, dcy - a, dcx - a, dcy + a, tmpPaint);
                    tmpPaint.setStyle(Paint.Style.FILL);
                    tmpPaint.setStrokeCap(Paint.Cap.BUTT);
                }
            }
        }
        tmpPaint.setTextAlign(Paint.Align.LEFT);
    }

    /** 全屏横版双击左上角时间（时间+日期那一块）的命中区 */
    private boolean inWideClock(float x, float y) {
        return x >= 0f && x <= vw * 0.46f && y >= safeTop && y <= safeTop + vh * 0.46f;
    }

    /** 1/3 分屏里双击时钟的命中区（表盘 + 日期那一块） */
    private boolean inNarrowClock(float x, float y) {
        return x >= 0f && x <= vw && y >= safeTop && y <= safeTop + vh * 0.455f;
    }

    /** 1/3 分屏双击时钟弹出的面板：只有定制萌宠，3 列网格排满 */
    private void drawPickerNarrow(Canvas c) {
        tmpPaint.setShader(null);
        tmpPaint.setStyle(Paint.Style.FILL);
        // 窄窗底下是浅色渐变，压得比大窗更黑，白字才看得清
        tmpPaint.setColor(0xD912101C);
        c.drawRect(0, 0, vw, vh, tmpPaint);
        // 窄版不画「加萌宠」，把大窗留下的命中区清掉，免得误触
        addRect.setEmpty();

        tmpPaint.setTextAlign(Paint.Align.CENTER);
        tmpPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        tmpPaint.setTextSize(vh * 0.026f);
        tmpPaint.setColor(0xF5FFFFFF);
        c.drawText("定制萌宠", vw * 0.5f, vh * 0.070f, tmpPaint);
        tmpPaint.setTextSize(vh * 0.018f);
        tmpPaint.setColor(0xB3FFFFFF);
        c.drawText("点一只换上，点空白关闭", vw * 0.5f, vh * 0.070f + vh * 0.033f, tmpPaint);

        int cols = 3;
        int n = PET_RES.length;
        int rows = (n + cols - 1) / cols;
        float gap = dp(10);
        float cardW = (vw * 0.92f - (cols - 1) * gap) / cols;
        float cardH = cardW * 1.22f;
        float areaTop = vh * 0.150f, areaBottom = vh * 0.975f;
        float availH = areaBottom - areaTop;
        float needH = rows * cardH + (rows - 1) * gap;
        if (needH > availH) {
            float kk = (availH - (rows - 1) * gap) / (rows * cardH);
            cardW *= kk;
            cardH *= kk;
            needH = rows * cardH + (rows - 1) * gap;
        }
        float x0 = (vw - (cols * cardW + (cols - 1) * gap)) * 0.5f;
        float y0 = areaTop + Math.max(0f, (availH - needH) * 0.5f);

        float nameSize = Math.min(vh * 0.019f, cardW * 0.19f);
        float tagSize = Math.min(vh * 0.0125f, cardW * 0.12f);

        for (int i = 0; i < n; i++) {
            int r = i / cols, col = i % cols;
            float l = x0 + col * (cardW + gap);
            float top = y0 + r * (cardH + gap);
            cardRect[i].set(l, top, l + cardW, top + cardH);
            boolean sel = (i == petIdx);

            tmpPaint.setStyle(Paint.Style.FILL);
            tmpPaint.setColor(sel ? 0x5CFFFFFF : 0x2BFFFFFF);
            c.drawRoundRect(cardRect[i], dp(14), dp(14), tmpPaint);
            tmpPaint.setStyle(Paint.Style.STROKE);
            tmpPaint.setStrokeWidth(sel ? dp(2.2f) : dp(1.1f));
            tmpPaint.setColor(sel ? 0xFFFFFFFF : 0x59FFFFFF);
            c.drawRoundRect(cardRect[i], dp(14), dp(14), tmpPaint);
            tmpPaint.setStyle(Paint.Style.FILL);

            Bitmap b = petBmps[i];
            if (b != null && !b.isRecycled()) {
                float boxW = cardW * 0.82f, boxH = cardH * 0.60f;
                float sc = Math.min(boxW / b.getWidth(), boxH / b.getHeight());
                float dw = b.getWidth() * sc, dh = b.getHeight() * sc;
                float dl = l + (cardW - dw) * 0.5f;
                float dt = top + cardH * 0.055f + (boxH - dh) * 0.5f;
                dst.set(dl, dt, dl + dw, dt + dh);
                c.drawBitmap(b, null, dst, petPaint);
            }

            tmpPaint.setTextAlign(Paint.Align.CENTER);
            tmpPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            tmpPaint.setTextSize(nameSize);
            tmpPaint.setColor(0xFFFFFFFF);
            c.drawText(PET_NAME[i], l + cardW * 0.5f, top + cardH - cardH * 0.115f, tmpPaint);
            tmpPaint.setTextSize(tagSize);
            tmpPaint.setColor(sel ? 0xCCFFFFFF : 0x8CFFFFFF);
            c.drawText(PET_TAG[i], l + cardW * 0.5f, top + cardH - cardH * 0.035f, tmpPaint);
            tmpPaint.setTextAlign(Paint.Align.LEFT);
        }
        tmpPaint.setTextAlign(Paint.Align.LEFT);
    }

    private void handlePickerTap(float x, float y) {
        for (int i = 0; i < PET_RES.length; i++) {
            if (cardRect[i].contains(x, y)) {
                pickerOpen = false;
                switchPet(i);
                invalidate();
                return;
            }
        }
        for (int k = 0; k < myRects.size(); k++) {
            if (myRects.get(k).contains(x, y)) {
                pickerOpen = false;
                switchPet(MY_BASE + k);
                invalidate();
                return;
            }
        }
        // 「加我的萌宠」：交给 Activity 打开扫码上传面板
        if (addRect.contains(x, y)) {
            pickerOpen = false;
            invalidate();
            if (addPetHook != null) {
                final Runnable hook = addPetHook;
                post(hook);
            }
            return;
        }
        pickerOpen = false;
        invalidate();
    }


    /* ---------------- 横版时间 / 日期调节面板 ---------------- */

    private void drawTuner(Canvas c) {
        tmpPaint.setShader(null);
        tmpPaint.setStyle(Paint.Style.FILL);
        tmpPaint.setColor(0x8A2A2340);
        c.drawRect(0, 0, vw, vh, tmpPaint);

        float panelW = Math.min(vw * 0.66f, vh * 1.15f);
        float panelH = vh * 0.80f;
        float left = (vw - panelW) * 0.5f;
        float top = (vh - panelH) * 0.5f;
        RectF panel = new RectF(left, top, left + panelW, top + panelH);

        tmpPaint.setColor(0xF2201A32);
        c.drawRoundRect(panel, dp(22), dp(22), tmpPaint);
        tmpPaint.setStyle(Paint.Style.STROKE);
        tmpPaint.setStrokeWidth(Math.max(dp(1.6f), vh * 0.0024f));
        tmpPaint.setColor(0x66FFFFFF);
        c.drawRoundRect(panel, dp(22), dp(22), tmpPaint);
        tmpPaint.setStyle(Paint.Style.FILL);

        clockSubPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        clockSubPaint.setColor(0xFFFFFFFF);
        clockSubPaint.setTextSize(vh * 0.030f);
        String title = "时间 / 日期 调节";
        c.drawText(title, left + panelW * 0.5f - clockSubPaint.measureText(title) * 0.5f,
                top + vh * 0.068f, clockSubPaint);

        String[] names = {"字号", "左边距", "上边距", "行距", "日期字号"};
        float[] vals = {pSize, pMargin, pBase, pGap, pDateK};
        float rowH = panelH * 0.128f;
        float firstCy = top + panelH * 0.225f;
        float bR = Math.min(vh * 0.040f, rowH * 0.30f);

        for (int i = 0; i < 5; i++) {
            float cy = firstCy + i * rowH;

            clockSubPaint.setTextSize(vh * 0.026f);
            clockSubPaint.setColor(0xFFEDE9F7);
            c.drawText(names[i], left + panelW * 0.09f, cy + vh * 0.009f, clockSubPaint);

            clockSubPaint.setColor(0xB3FFFFFF);
            String v = String.format(Locale.US, "%.1f%%", vals[i] * 100f);
            float vx = left + panelW * 0.62f;
            c.drawText(v, vx - clockSubPaint.measureText(v) * 0.5f, cy + vh * 0.009f, clockSubPaint);

            float mx = left + panelW * 0.795f, px = left + panelW * 0.930f;
            tunerBtn[i * 2].set(mx - bR, cy - bR, mx + bR, cy + bR);
            tunerBtn[i * 2 + 1].set(px - bR, cy - bR, px + bR, cy + bR);

            tmpPaint.setColor(0xE6FFFFFF);
            c.drawCircle(mx, cy, bR, tmpPaint);
            c.drawCircle(px, cy, bR, tmpPaint);
            tmpPaint.setStyle(Paint.Style.STROKE);
            tmpPaint.setStrokeWidth(Math.max(dp(2.0f), vh * 0.0032f));
            tmpPaint.setColor(0xFF241E33);
            c.drawLine(mx - bR * 0.42f, cy, mx + bR * 0.42f, cy, tmpPaint);
            c.drawLine(px - bR * 0.42f, cy, px + bR * 0.42f, cy, tmpPaint);
            c.drawLine(px, cy - bR * 0.42f, px, cy + bR * 0.42f, tmpPaint);
            tmpPaint.setStyle(Paint.Style.FILL);
        }

        float fy = top + panelH * 0.925f;
        tunerReset.set(left + panelW * 0.14f, fy - vh * 0.033f, left + panelW * 0.42f, fy + vh * 0.033f);
        tunerDone.set(left + panelW * 0.58f, fy - vh * 0.033f, left + panelW * 0.86f, fy + vh * 0.033f);
        tmpPaint.setColor(0x26FFFFFF);
        c.drawRoundRect(tunerReset, dp(12), dp(12), tmpPaint);
        tmpPaint.setColor(0xE6FFFFFF);
        c.drawRoundRect(tunerDone, dp(12), dp(12), tmpPaint);

        clockSubPaint.setTextSize(vh * 0.024f);
        clockSubPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        String r1 = "重置", r2 = "完成";
        clockSubPaint.setColor(0xCCFFFFFF);
        c.drawText(r1, tunerReset.centerX() - clockSubPaint.measureText(r1) * 0.5f,
                tunerReset.centerY() + vh * 0.008f, clockSubPaint);
        clockSubPaint.setColor(0xFF241E33);
        c.drawText(r2, tunerDone.centerX() - clockSubPaint.measureText(r2) * 0.5f,
                tunerDone.centerY() + vh * 0.008f, clockSubPaint);
    }

    private void handleTunerTap(float x, float y) {
        float[] steps = {0.002f, 0.001f, 0.002f, 0.002f, 0.010f};
        float[] lo = {0.05f, 0.000f, 0.000f, 0.020f, 0.20f};
        float[] hi = {0.25f, 0.150f, 0.600f, 0.300f, 1.00f};
        for (int i = 0; i < 5; i++) {
            if (tunerBtn[i * 2].contains(x, y)) { bumpTuner(i, -steps[i], lo[i], hi[i]); return; }
            if (tunerBtn[i * 2 + 1].contains(x, y)) { bumpTuner(i, steps[i], lo[i], hi[i]); return; }
        }
        if (tunerDone.contains(x, y)) {
            tunerOpen = false;
            saveTuner();
            invalidate();
            return;
        }
        if (tunerReset.contains(x, y)) {
            pSize = 0.2000f;
            pMargin = 0.0176f;
            pBase = 0.240f;
            pGap = 0.093f;
            pDateK = 0.414f;
            saveTuner();
            invalidate();
        }
    }

    private void bumpTuner(int row, float d, float lo, float hi) {
        if (row == 0) pSize = clamp(pSize + d, lo, hi);
        else if (row == 1) pMargin = clamp(pMargin + d, lo, hi);
        else if (row == 2) pBase = clamp(pBase + d, lo, hi);
        else if (row == 3) pGap = clamp(pGap + d, lo, hi);
        else pDateK = clamp(pDateK + d, lo, hi);
        saveTuner();
        invalidate();
    }

    private void saveTuner() {
        if (prefs == null) return;
        prefs.edit()
                .putFloat("clk_size", pSize)
                .putFloat("clk_margin", pMargin)
                .putFloat("clk_base", pBase)
                .putFloat("clk_gap", pGap)
                .putFloat("clk_datek", pDateK)
                .apply();
    }

    /** 时间 + 日期：竖长窗口居中偏上，横版窗口左上角 */
    private void drawClock(Canvas c) {
        long t = System.currentTimeMillis();
        if (clockAt == 0L || t - clockAt > 1000L) {
            clockAt = t;
            Date d = new Date(t);
            cal.setTime(d);
            clockMain = fmtTime.format(d);
            int wd = cal.get(Calendar.DAY_OF_WEEK) - 1;
            clockDate = fmtDateShort.format(d);
            clockWeek = WEEK[wd];
            clockSub = clockDate + " " + WEEK[wd];
        }
        if (clockMain.length() == 0) return;

        float s, margin, baseline, subBaseline;
        float faceCx, faceCy, faceRx, faceRy, faceRad;
        if (narrow) {
            // 方一点的表盘 + 更大的时间 + 更小的日期
            s = Math.min(vw * 0.44f, vh * 0.310f);
            clockPaint.setTextSize(s);
            clockPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            clockPaint.setTextScaleX(0.60f);
            clockSubPaint.setTextSize(s * 0.082f);
            clockSubPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
            faceRx = vw * 0.425f;
            faceRy = vh * 0.20f;
            faceRad = Math.min(faceRx, faceRy) * 0.42f;
            faceCx = vw * 0.5f;
            faceCy = safeTop + vh * 0.008f + faceRy;
            margin = vw * 0.5f - clockPaint.measureText(clockMain) * 0.5f;
            baseline = faceCy + s * 0.36f;
            subBaseline = faceCy + faceRy + s * 0.125f;
        } else {
            faceCx = faceCy = faceRx = faceRy = faceRad = 0f;
            s = Math.min(vh * pSize, vw * 0.20f);
            clockPaint.setTextSize(s);
            clockPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            clockPaint.setTextScaleX(0.96f);
            clockSubPaint.setTextSize(s * pDateK);
            clockSubPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
            margin = vw * pMargin;
            baseline = vh * pBase;
            subBaseline = baseline + vh * pGap * 0.72f;
        }

        float subS = narrow ? s * 0.082f : s * pDateK;
        clockSubPaint.setTextSize(subS);
        float subX = narrow ? vw * 0.5f - clockSubPaint.measureText(clockSub) * 0.5f : margin;

        if (!narrow) {
            // 横版：时间（黑）/ 日期 / 星期（灰紫、更小、行距更紧）
            clockPaint.setStyle(Paint.Style.FILL);
            clockPaint.setColor(0xCCFFFFFF);
            if (cuteFace != null) clockPaint.setTypeface(cuteFace);
            clockSubPaint.setColor(subTone);
            clockSubPaint.setTextSize(vh * 0.038f * (pDateK / 0.414f));
            clockSubPaint.setTypeface(Typeface.create("sans-serif-black", Typeface.BOLD));
            c.drawText(clockMain, margin, baseline, clockPaint);
            String dateLine = clockDate + " " + clockWeek;
            c.drawText(dateLine, margin, subBaseline, clockSubPaint);
            c.drawText(dateLine, margin + Math.max(dp(0.7f), vh * 0.0007f), subBaseline, clockSubPaint);
            return;
        }

        // 竖版：先铺圆角方框刻度和 12/3/6/9（在数字后面），数字画完再叠指针
        if (narrow) {
            drawTicks(c, faceCx, faceCy, faceRx, faceRy, faceRad);
            drawFaceNumerals(c, faceCx, faceCy, faceRx, faceRy, s);
        }

        clockPaint.setStyle(Paint.Style.FILL);
        clockPaint.setColor(0x808B84A6);
        clockSubPaint.setColor(0x808B84A6);
        c.drawText(clockMain, margin, baseline, clockPaint);
        c.drawText(clockSub, subX, subBaseline, clockSubPaint);

        if (narrow) drawHands(c, faceCx, faceCy, faceRx, faceRy);
    }

    /* ---------------- 圆角方框表盘 ---------------- */

    /** 60 个角度落在圆角矩形边界上的单位偏移，尺寸不变就复用 */
    private final float[] tickX = new float[60], tickY = new float[60];
    private float geoRx = -1f, geoRy = -1f, geoRad = -1f;

    private void buildTicks(float rx, float ry, float rad) {
        if (Math.abs(rx - geoRx) < 0.5f && Math.abs(ry - geoRy) < 0.5f && Math.abs(rad - geoRad) < 0.5f) return;
        geoRx = rx;
        geoRy = ry;
        geoRad = rad;
        for (int i = 0; i < 60; i++) {
            double a = Math.toRadians(i * 6 - 90);
            float u = (float) Math.cos(a), v = (float) Math.sin(a);
            float t = roundRectHit(u, v, rx, ry, rad);
            tickX[i] = u * t;
            tickY[i] = v * t;
        }
    }

    /** 射线 (u,v) 打到圆角矩形（半宽 a / 半高 b / 圆角 r）边界的距离 */
    private static float roundRectHit(float u, float v, float a, float b, float r) {
        float lo = 0f, hi = Math.max(a, b) * 1.6f;
        for (int k = 0; k < 24; k++) {
            float mid = (lo + hi) * 0.5f;
            float x = Math.abs(mid * u), y = Math.abs(mid * v);
            float cxx = Math.max(0f, x - (a - r)), cyy = Math.max(0f, y - (b - r));
            boolean inside = x <= a + 0.001f && y <= b + 0.001f && cxx * cxx + cyy * cyy <= r * r + 0.001f;
            if (inside) lo = mid;
            else hi = mid;
        }
        return lo;
    }

    /** 表盘刻度：沿圆角矩形一圈细白短线，整点格稍粗 */
    private void drawTicks(Canvas c, float fx, float cy, float rx, float ry, float rad) {
        buildTicks(rx, ry, rad);
        float kk = Math.min(rx, ry);
        tmpPaint.setStyle(Paint.Style.STROKE);
        tmpPaint.setStrokeCap(Paint.Cap.ROUND);
        tmpPaint.setShader(null);
        for (int i = 0; i < 60; i++) {
            boolean major = (i % 5 == 0);
            float in = major ? 0.905f : 0.945f;
            tmpPaint.setStrokeWidth(major ? Math.max(dp(1.2f), kk * 0.017f) : Math.max(dp(0.9f), kk * 0.011f));
            tmpPaint.setColor(major ? 0xE2FFFFFF : 0xA8FFFFFF);
            c.drawLine(fx + tickX[i] * in, cy + tickY[i] * in,
                    fx + tickX[i], cy + tickY[i], tmpPaint);
        }
    }

    /** 12 / 3 / 6 / 9 四个刻度数字，摆在四边内侧 */
    private void drawFaceNumerals(Canvas c, float fx, float cy, float rx, float ry, float s) {
        String[] lab = {"12", "3", "6", "9"};
        float[] dx = {0f, 1f, 0f, -1f};
        float[] dy = {-1f, 0f, 1f, 0f};
        Paint.Align old = tmpPaint.getTextAlign();
        tmpPaint.setStyle(Paint.Style.FILL);
        tmpPaint.setShader(null);
        tmpPaint.setTextAlign(Paint.Align.CENTER);
        tmpPaint.setTextSize(s * 0.062f);
        tmpPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        tmpPaint.setColor(0xE2FFFFFF);
        for (int i = 0; i < 4; i++) {
            float px = fx + dx[i] * rx * 0.84f;
            float py = cy + dy[i] * ry * 0.82f + s * 0.062f * 0.36f;
            c.drawText(lab[i], px, py, tmpPaint);
        }
        tmpPaint.setTextAlign(old);
        tmpPaint.setStyle(Paint.Style.FILL);
    }

    /** 时分指针：白色实线，比之前粗一点，加一层很淡的投影 */
    private void drawHands(Canvas c, float fx, float cy, float rx, float ry) {
        if (clockMain.length() < 4) return;
        int hh = cal.get(Calendar.HOUR_OF_DAY) % 12;
        int mm = cal.get(Calendar.MINUTE);
        float angH = (hh + mm / 60f) * 30f - 90f;
        float angM = mm * 6f - 90f;
        float lhH = rx * 0.26f, lhM = rx * 0.46f;
        float wH = Math.max(dp(2.2f), rx * 0.030f), wM = Math.max(dp(2.0f), rx * 0.023f);
        float hx = (float) Math.cos(Math.toRadians(angH)), hy = (float) Math.sin(Math.toRadians(angH));
        float mx = (float) Math.cos(Math.toRadians(angM)), my = (float) Math.sin(Math.toRadians(angM));

        tmpPaint.setStyle(Paint.Style.STROKE);
        tmpPaint.setShader(null);
        tmpPaint.setStrokeCap(Paint.Cap.ROUND);
        // 加一层极淡的投影，浅色背景也能看清，不做粗描边
        float off = Math.max(dp(0.7f), rx * 0.006f);
        tmpPaint.setColor(0x3C1E1633);
        tmpPaint.setStrokeWidth(wH + off);
        c.drawLine(fx + off, cy + off * 1.6f, fx + off + hx * lhH, cy + off * 1.6f + hy * lhH, tmpPaint);
        tmpPaint.setStrokeWidth(wM + off);
        c.drawLine(fx + off, cy + off * 1.6f, fx + off + mx * lhM, cy + off * 1.6f + my * lhM, tmpPaint);

        tmpPaint.setColor(0xFFFFFFFF);
        tmpPaint.setStrokeWidth(wH);
        c.drawLine(fx, cy, fx + hx * lhH, cy + hy * lhH, tmpPaint);
        tmpPaint.setStrokeWidth(wM);
        c.drawLine(fx, cy, fx + mx * lhM, cy + my * lhM, tmpPaint);

        // 最中心小小的白针轴
        tmpPaint.setStyle(Paint.Style.FILL);
        c.drawCircle(fx, cy, Math.max(dp(1.6f), rx * 0.017f), tmpPaint);
        tmpPaint.setStyle(Paint.Style.FILL);
    }

    private void drawParts(Canvas c) {        for (int i = 0; i < parts.size(); i++) {
            Part p = parts.get(i);
            float lifeK = p.life / p.max;
            int a = (int) (255 * Math.min(1f, lifeK * 1.7f));
            c.save();
            c.translate(p.x, p.y);
            c.rotate(p.rot);
            if (p.type == 0) {
                partPaint.setStyle(Paint.Style.FILL);
                partPaint.setColor((a << 24) | 0xFF7CA6);
                c.drawPath(heart(p.size * (0.78f + 0.3f * (1f - lifeK))), partPaint);
            } else {
                partPaint.setStyle(Paint.Style.FILL);
                partPaint.setColor((a << 24) | 0xFFE86A3C);
                c.drawPath(star(p.size), partPaint);
            }
            c.restore();
        }
    }

    private void burstHearts(float x, float y, int n) {
        for (int i = 0; i < n; i++) {
            Part p = new Part();
            p.type = rnd.nextInt(4) == 0 ? 1 : 0;
            p.x = x + (rnd.nextFloat() - 0.5f) * dp(80);
            p.y = y + (rnd.nextFloat() - 0.5f) * dp(50);
            p.vx = (rnd.nextFloat() - 0.5f) * dp(50);
            p.vy = -dp(60) - rnd.nextFloat() * dp(50);
            p.size = dp(13) + rnd.nextFloat() * dp(12);
            p.rot = (rnd.nextFloat() - 0.5f) * 30f;
            p.vr = (rnd.nextFloat() - 0.5f) * 70f;
            p.max = 1.15f + rnd.nextFloat() * 0.75f;
            p.life = p.max;
            parts.add(p);
        }
    }

    private Path heart(float s) {
        shape.reset();
        shape.moveTo(0, s * 0.62f);
        shape.cubicTo(-s * 1.05f, -s * 0.05f, -s * 0.62f, -s * 0.95f, 0, -s * 0.42f);
        shape.cubicTo(s * 0.62f, -s * 0.95f, s * 1.05f, -s * 0.05f, 0, s * 0.62f);
        shape.close();
        return shape;
    }

    private Path star(float s) {
        shape.reset();
        shape.moveTo(0, -s);
        shape.quadTo(s * 0.16f, -s * 0.16f, s, 0);
        shape.quadTo(s * 0.16f, s * 0.16f, 0, s);
        shape.quadTo(-s * 0.16f, s * 0.16f, -s, 0);
        shape.quadTo(-s * 0.16f, -s * 0.16f, 0, -s);
        shape.close();
        return shape;
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    /** 车机自绘状态栏的物理高度，取不到就兜底 90px（E28U 实测 90px） */
    private float statusBarHeightPx() {
        try {
            int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
            if (id > 0) {
                int px = getResources().getDimensionPixelSize(id);
                if (px > 0) return px;
            }
        } catch (Throwable ignore) {
        }
        return 90f;
    }

    /* ---------------- 自定义按键：三级菜单 ---------------- */

    private static final int[][] PAL = {
            {0xFF9E97C2, 0xFFC0BADD, 0xFFDED9EF, 0xFFF4F2FA, 0xFFE5E0F1, 0xFFCBC5DF},
            {0xFF2C4662, 0xFF3F5A78, 0xFF6E93B2, 0xFF8CAAC5, 0xFF62809E, 0xFF425C78},
            {0xFF101012, 0xFF161619, 0xFF1C1C20, 0xFF222226, 0xFF1D1D21, 0xFF141417},
            {0xFF1C1614, 0xFF261E1A, 0xFF302621, 0xFF3A2E28, 0xFF312722, 0xFF221B18}};
    private static final String[] PAL_NAME = {"薰衣草雾", "深空蓝灰", "石墨黑", "暖咖灰"};
    /** 薰衣草雾到晚上的样子（原来是独立一套「深夜紫」，跟它的夜间版重复，已并进来） */
    private static final int[] PAL_NIGHT = {0xFF1A172A, 0xFF221E38, 0xFF2A2545, 0xFF312B50, 0xFF2A2544, 0xFF1D1A30};

    /** 三段视频：0=bg1 真新镇, 1=bg2 圣诞节, 2=bg3 盖欧卡 */
    private static final String[] VID_NAME = {"真新镇", "盖欧卡", "耿鬼富士山", "小智骑单车",
            "圣诞节", "冰天雪地", "冬日限定"};
    /** 视频总数（assets/bgN.mp4 的个数） */
    public static final int VIDEO_COUNT = VID_NAME.length;
    private static final String[] GRP_NAME = {"宝可梦", "噜噜&噜妹", "自定义"};
    /** 每个分组里放哪几段视频（下标对应 VID_NAME / assets 的 bgN.mp4） */
    private static final int[][] VID_GROUP = {{0, 1, 2, 3}, {4, 5, 6}, {}};

    private static final int PG_TOP = 0;      // 自定义背景 / 定制萌宠
    private static final int PG_WALL = 1;     // 宝可梦 / 噜噜&噜妹 / 自定义
    private static final int PG_VIDEOS = 2;   // 某个分组下的视频
    private static final int PG_PETROOT = 3;  // 萌宠 / 背景
    private static final int PG_PETS = 4;     // 萌宠网格
    private static final int PG_COLOR = 5;    // 纯色
    private static final int PG_ABOUT = 6;    // 关于

    /** 顶层菜单三张卡的封面配色：桌面壁纸用抽帧图，萌宠定制用奶油橙 */
    private static final int[] CREAM_TOP = {0xFFFFF4E2, 0xFFFFE7C4, 0xFFFFD8A6};
    /** 「背景」卡的色板：{白天, 夜间}，跟 PAL 四套对应 */
    private static final int[][] PAL_BAR = {
            {0xFFD6CBEE, 0xFF6E5E9C},
            {0xFFAEBACA, 0xFF3A4658},
            {0xFF74747A, 0xFF1E1E24},
            {0xFFCBB8A8, 0xFF58463E}};

    private int colorIdx = 0;
    private int videoIdx = 0;
    private int videoGroup = 0;
    private boolean videoBg = false;

    /* ---- 手机上传的自定义素材（名字/类型/缩略图由 Activity 维护） ---- */
    private String[] custName = new String[0];
    private int[] custType = new int[0];          // 0=视频 1=图片
    private Bitmap[] custThumb = new Bitmap[0];
    private boolean customBg = false;             // 当前背景是自定义素材
    private int custIdx = -1;
    private Bitmap custImage = null;              // 自定义图片背景

    private boolean bgMenuOpen = false;
    private int bgPage = PG_TOP;
    private final RectF[] bgRect = newRectFs(24);
    private final RectF[] delRect = newRectFs(16);

    /** 视频由 Activity 侧的播放器负责，这里只发指令 */
    public interface BgHost {
        void playVideo(int i);
        void stopVideo();
        void setNarrow(boolean narrow);
        /** 打开扫码上传面板 */
        void openUpload();
        /** 用第 i 个自定义素材（视频或图片）当背景 */
        void playCustom(int i);
        /** 删掉第 i 个自定义素材 */
        void deleteCustom(int i);
    }
    private BgHost bgHost;
    public void setBgHost(BgHost h) { bgHost = h; }

    /** 视频首帧缩略图，由 Activity 抽帧后回填 */
    private final Bitmap[] vidThumb = new Bitmap[VID_NAME.length];

    public void setVideoThumbs(Bitmap[] b) {
        if (b == null) return;
        for (int i = 0; i < vidThumb.length && i < b.length; i++) vidThumb[i] = b[i];
        invalidate();
    }

    /** 抽好一张就回填一张，不用等全部抽完 */
    public void setVideoThumb(int i, Bitmap b) {
        if (b == null || i < 0 || i >= vidThumb.length) return;
        Bitmap old = vidThumb[i];
        vidThumb[i] = b;
        if (old != null && old != b) old.recycle();
        invalidate();
    }
    public boolean isVideoBg() { return videoBg; }
    public int videoIndex() { return videoIdx; }

    /* ---------------- 自定义素材 ---------------- */

    public void setCustomItems(String[] names, int[] types, Bitmap[] thumbs) {
        custName = (names == null) ? new String[0] : names;
        custType = (types == null) ? new int[0] : types;
        custThumb = (thumbs == null) ? new Bitmap[0] : thumbs;
        if (custIdx >= custName.length) custIdx = -1;
        invalidate();
    }

    /** 缩略图一张好一张就回填 */
    public void setCustomThumb(int i, Bitmap b) {
        if (b == null || i < 0 || i >= custThumb.length) return;
        Bitmap old = custThumb[i];
        if (old == b) return;
        custThumb[i] = b;
        if (old != null && !old.isRecycled()) old.recycle();
        invalidate();
    }

    public void setCustomImage(Bitmap b) {
        Bitmap old = custImage;
        custImage = b;
        if (old != null && old != b && !old.isRecycled()) old.recycle();
        invalidate();
    }

    public boolean isCustomBg() { return customBg; }
    public int customIndex() { return custIdx; }
    public boolean isCustomVideo() {
        return customBg && custIdx >= 0 && custIdx < custType.length && custType[custIdx] == 0;
    }

    private void chooseCustom(int i) {
        if (i < 0 || i >= custName.length) return;
        customBg = true;
        videoBg = false;
        custIdx = i;
        if (custType[i] == 1) setCustomImage(null);   // 图片由 Activity 解码后回填
        prefs.edit().putInt("bg_mode", custType[i] == 0 ? 2 : 3).putInt("bg_cust", i).apply();
        if (bgHost != null) bgHost.playCustom(i);
        bgMenuOpen = false;
        bgPage = PG_TOP;
        invalidate();
    }

    /** 删了别的素材后，序号往前挪了一位 */
    public void reselectCustom(int i) {
        if (i < 0 || i >= custName.length) {
            clearCustomBg();
            return;
        }
        customBg = true;
        videoBg = false;
        custIdx = i;
        if (custType[i] == 1) setCustomImage(null);
        prefs.edit().putInt("bg_mode", custType[i] == 0 ? 2 : 3).putInt("bg_cust", i).apply();
        if (bgHost != null) bgHost.playCustom(i);
        invalidate();
    }

    public void clearCustomBg() {
        customBg = false;
        custIdx = -1;
        videoBg = false;
        setCustomImage(null);
        colorIdx = 0;
        prefs.edit().putInt("bg_mode", 0).putInt("bg_color", 0).apply();
        if (bgHost != null) bgHost.stopVideo();
        nightMark = -1;
        nightCheckAt = 0L;
        bgK = 1f;
        applyBg();
        subTone = 0x808B84A6;
        invalidate();
    }

    /** 整屏铺满、不变形，多出来的裁掉 */
    private void drawCover(Canvas c, Bitmap b) {
        float s = Math.max(vw / (float) b.getWidth(), vh / (float) b.getHeight());
        float w = b.getWidth() * s, h = b.getHeight() * s;
        c.drawBitmap(b, null, new RectF((vw - w) * 0.5f, (vh - h) * 0.5f,
                (vw + w) * 0.5f, (vh + h) * 0.5f), petPaint);
    }

    /** 自定义分组的卡片：素材 + 最后一张「扫码上传」 */
    private void drawCustomCards(Canvas c, float cy) {
        int cnt = custName.length;
        int n = cnt + 1;
        float gap = dp(22);
        float cw = Math.min(vw * 0.24f, vh * 0.44f);
        cw = Math.min(cw, (vw * 0.92f - (n - 1) * gap) / n);
        float ch = cw * 0.60f;
        float totalW = n * cw + (n - 1) * gap;
        float x0 = (vw - totalW) * 0.5f;
        float top = cy - ch * 0.5f;
        for (int i = 0; i < n; i++) {
            float l = x0 + i * (cw + gap);
            bgRect[i].set(l, top, l + cw, top + ch);
            if (i >= delRect.length) delRect[delRect.length - 1].setEmpty();
            if (i < delRect.length) delRect[i].setEmpty();

            if (i == cnt) {   // 上传入口
                tmpPaint.setStyle(Paint.Style.FILL);
                tmpPaint.setColor(0x26FFFFFF);
                c.drawRoundRect(bgRect[i], dp(16), dp(16), tmpPaint);
                tmpPaint.setStyle(Paint.Style.STROKE);
                tmpPaint.setStrokeWidth(dp(1.6f));
                tmpPaint.setColor(0x8CFFFFFF);
                c.drawRoundRect(bgRect[i], dp(16), dp(16), tmpPaint);
                tmpPaint.setStyle(Paint.Style.FILL);
                tmpPaint.setTextSize(Math.min(vh * 0.062f, cw * 0.28f));
                tmpPaint.setColor(0xF2FFFFFF);
                c.drawText("＋", l + cw * 0.5f, top + ch * 0.50f, tmpPaint);
                tmpPaint.setTextSize(Math.min(vh * 0.025f, cw * 0.12f));
                tmpPaint.setColor(0xCCFFFFFF);
                c.drawText("扫码上传", l + cw * 0.5f, top + ch - dp(12), tmpPaint);
                continue;
            }

            boolean sel = customBg && i == custIdx;
            tmpPaint.setStyle(Paint.Style.FILL);
            tmpPaint.setColor(0x33FFFFFF);
            c.drawRoundRect(bgRect[i], dp(16), dp(16), tmpPaint);
            Bitmap th = (i < custThumb.length) ? custThumb[i] : null;
            if (th != null && !th.isRecycled()) {
                Path clip = new Path();
                clip.addRoundRect(bgRect[i], dp(16), dp(16), Path.Direction.CW);
                c.save();
                c.clipPath(clip);
                float ts = Math.max(cw / th.getWidth(), ch / th.getHeight());
                float tw = th.getWidth() * ts, thh = th.getHeight() * ts;
                c.drawBitmap(th, null, new RectF(l + (cw - tw) * 0.5f, top + (ch - thh) * 0.5f,
                        l + (cw + tw) * 0.5f, top + (ch + thh) * 0.5f), petPaint);
                tmpPaint.setColor(0x50000000);
                c.drawRect(bgRect[i], tmpPaint);
                c.restore();
            }
            if (custType[i] == 0) {   // 视频给个播放三角
                float pcx = l + cw * 0.5f, pcy = top + ch * 0.42f, pr = Math.min(cw, ch) * 0.15f;
                tmpPaint.setColor(0xE6FFFFFF);
                Path tri = new Path();
                tri.moveTo(pcx - pr * 0.62f, pcy - pr);
                tri.lineTo(pcx + pr * 0.85f, pcy);
                tri.lineTo(pcx - pr * 0.62f, pcy + pr);
                tri.close();
                c.drawPath(tri, tmpPaint);
            }
            tmpPaint.setStyle(Paint.Style.STROKE);
            tmpPaint.setStrokeWidth(sel ? dp(2.6f) : dp(1.2f));
            tmpPaint.setColor(sel ? 0xFFFFFFFF : 0x59FFFFFF);
            c.drawRoundRect(bgRect[i], dp(16), dp(16), tmpPaint);
            tmpPaint.setStyle(Paint.Style.FILL);
            tmpPaint.setTextSize(Math.min(vh * 0.028f, cw * 0.13f));
            tmpPaint.setColor(0xFFFFFFFF);
            String nm = custName[i];
            if (nm.length() > 7) nm = nm.substring(0, 7);
            c.drawText(nm, l + cw * 0.5f, top + ch - dp(12), tmpPaint);

            // 右上角删除键
            float r = Math.min(cw, ch) * 0.105f;
            float dcx = l + cw - r - dp(7), dcy = top + r + dp(7);
            tmpPaint.setColor(0x8C000000);
            c.drawCircle(dcx, dcy, r, tmpPaint);
            tmpPaint.setColor(0xF2FFFFFF);
            tmpPaint.setTextSize(r * 1.45f);
            c.drawText("×", dcx, dcy + r * 0.52f, tmpPaint);
            if (i < delRect.length) {
                delRect[i].set(dcx - r * 1.5f, dcy - r * 1.5f, dcx + r * 1.5f, dcy + r * 1.5f);
            }
        }
    }

    private void chooseColor(int i) {
        colorIdx = i;
        videoBg = false;
        prefs.edit().putInt("bg_mode", 0).putInt("bg_color", i).apply();
        if (bgHost != null) bgHost.stopVideo();
        nightMark = -1;
        nightCheckAt = 0L;
        bgK = 1f;
        applyBg();
        subTone = (colorIdx != 0) ? 0xB4C9C2DE : 0x808B84A6;
        bgMenuOpen = false;
        bgPage = PG_TOP;
        invalidate();
    }

    private void chooseVideo(int i) {
        videoIdx = i;
        videoBg = true;
        prefs.edit().putInt("bg_mode", 1).putInt("bg_video", i).apply();
        if (bgHost != null) bgHost.playVideo(i);
        bgMenuOpen = false;
        bgPage = PG_TOP;
        invalidate();
    }

    private int pageParent(int p) {
        if (p == PG_WALL || p == PG_PETROOT || p == PG_ABOUT) return PG_TOP;
        if (p == PG_VIDEOS) return PG_WALL;
        if (p == PG_PETS || p == PG_COLOR) return PG_PETROOT;
        return -1;
    }

    private void handleBgTap(float x, float y) {
        if (narrow) {
            for (int i = 0; i < PET_RES.length; i++) {
                if (cardRect[i].contains(x, y)) {
                    switchPet(i);
                    bgMenuOpen = false;
                    bgPage = PG_TOP;
                    invalidate();
                    return;
                }
            }
            bgMenuOpen = false;
            bgPage = PG_TOP;
            invalidate();
            return;
        }
        if (bgPage == PG_ABOUT) {   // 关于页：点哪都关
            bgPage = PG_TOP;
            invalidate();
            return;
        }
        if (bgPage != PG_TOP && bgRect[7].contains(x, y)) {
            bgPage = pageParent(bgPage);
            invalidate();
            return;
        }
        if (bgPage == PG_PETS) {
            // 先判删除叉：命中就把这只从 my_pets 删掉
            for (int k = 0; k < myDelRects.size(); k++) {
                if (!myDelRects.get(k).isEmpty() && myDelRects.get(k).contains(x, y)) {
                    if (k < myFiles.size()) {
                        try { myFiles.get(k).delete(); } catch (Throwable ignore) { }
                    }
                    if (petIdx == MY_BASE + k) {
                        petIdx = 0;
                        applyPet(0);
                        prefs.edit().putInt("idx", 0).apply();
                    }
                    reloadMyPets();
                    invalidate();
                    return;
                }
            }
            for (int i = 0; i < PET_RES.length; i++) {
                if (cardRect[i].contains(x, y)) {
                    switchPet(i);
                    bgMenuOpen = false;
                    bgPage = PG_TOP;
                    return;
                }
            }
            for (int k = 0; k < myRects.size(); k++) {
                if (myRects.get(k).contains(x, y)) {
                    switchPet(MY_BASE + k);
                    bgMenuOpen = false;
                    bgPage = PG_TOP;
                    return;
                }
            }
            if (addRect.contains(x, y)) {
                bgMenuOpen = false;
                bgPage = PG_TOP;
                invalidate();
                if (addPetHook != null) {
                    final Runnable hook = addPetHook;
                    post(hook);
                }
                return;
            }
        } else {
            if (bgPage == PG_VIDEOS && videoGroup == 2 && bgHost != null) {
                for (int i = 0; i < custName.length && i < delRect.length; i++) {
                    if (!delRect[i].isEmpty() && delRect[i].contains(x, y)) {
                        if (i < custThumb.length) custThumb[i] = null;
                        bgHost.deleteCustom(i);
                        return;
                    }
                }
            }
            int n = pageCount();
            for (int i = 0; i < n; i++) {
                if (bgRect[i].contains(x, y)) {
                    onPageTap(i);
                    return;
                }
            }
        }
        if (bgPage == PG_TOP) {
            bgMenuOpen = false;
        } else {
            bgPage = pageParent(bgPage);
        }
        invalidate();
    }

    private int pageCount() {
        switch (bgPage) {
            case PG_TOP: return 3;
            case PG_PETROOT: return 2;
            case PG_WALL: return GRP_NAME.length;
            case PG_VIDEOS: return videoGroup == 2 ? (custName.length + 1) : VID_GROUP[videoGroup].length;
            case PG_COLOR: return PAL.length;
        }
        return 0;
    }

    private void onPageTap(int i) {
        if (bgPage == PG_TOP) {
            bgPage = (i == 0) ? PG_WALL : (i == 1 ? PG_PETROOT : PG_ABOUT);
        } else if (bgPage == PG_WALL) {
            videoGroup = i;
            bgPage = PG_VIDEOS;
        } else if (bgPage == PG_VIDEOS) {
            if (videoGroup == 2) {
                if (i >= custName.length) {
                    if (bgHost != null) bgHost.openUpload();
                } else {
                    chooseCustom(i);
                }
                return;
            }
            chooseVideo(VID_GROUP[videoGroup][i]);
            return;
        } else if (bgPage == PG_PETROOT) {
            bgPage = (i == 0) ? PG_PETS : PG_COLOR;
            if (bgPage == PG_PETS) reloadMyPets();   // 每次进萌宠页刷一遍「我的萌宠」
        } else if (bgPage == PG_COLOR) {
            chooseColor(i);
            return;
        }
        invalidate();
    }

    private String pageTitle() {
        switch (bgPage) {
            case PG_TOP: return "自定义按键";
            case PG_WALL: return "桌面壁纸";
            case PG_VIDEOS: return GRP_NAME[videoGroup];
            case PG_PETROOT: return "萌宠定制";
            case PG_PETS: return "萌宠";
            case PG_COLOR: return "背景";
            case PG_ABOUT: return "关于";
        }
        return "";
    }

    private String pageHint() {
        switch (bgPage) {
            case PG_TOP: return videoBg ? ("当前：自定义背景 · " + VID_NAME[videoIdx])
                    : ("当前：纯色 " + PAL_NAME[colorIdx]);
            case PG_WALL: return "选一个背景来源";
            case PG_VIDEOS: return videoGroup == 2
                    ? "扫码传视频或图片，点卡片就用，点右上角 × 删除"
                    : (pageCount() == 0 ? "这里还没有素材" : "点一下，视频循环播放（不放萌宠）");
            case PG_PETROOT: return "换萌宠，或换纯色背景";
            case PG_PETS: return "点一只换上，点空白返回";
            case PG_COLOR: return "左半边白天、右半边晚上，选一个用";
            case PG_ABOUT: return "";
        }
        return "";
    }

    private void drawBack(Canvas c) {
        float hh = vh * 0.070f;
        float ww = vh * 0.150f;
        float l = vw * 0.020f, t = vh * 0.020f;
        bgRect[7].set(l, t, l + ww, t + hh);
        tmpPaint.setStyle(Paint.Style.FILL);
        tmpPaint.setColor(0x40FFFFFF);
        c.drawRoundRect(bgRect[7], dp(14), dp(14), tmpPaint);
        tmpPaint.setTextAlign(Paint.Align.CENTER);
        tmpPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        tmpPaint.setTextSize(vh * 0.030f);
        tmpPaint.setColor(0xFFFFFFFF);
        c.drawText("返回", l + ww * 0.5f, t + hh * 0.66f, tmpPaint);
    }

    private void drawCards(Canvas c, String[] names, float cw, float ch, float gap, float cy) {
        int n = names.length;
        float totalW = n * cw + (n - 1) * gap;
        float x0 = (vw - totalW) * 0.5f;
        float top = cy - ch * 0.5f;
        for (int i = 0; i < n; i++) {
            float l = x0 + i * (cw + gap);
            bgRect[i].set(l, top, l + cw, top + ch);
            tmpPaint.setStyle(Paint.Style.FILL);
            tmpPaint.setColor(0x3DFFFFFF);
            c.drawRoundRect(bgRect[i], dp(18), dp(18), tmpPaint);
            tmpPaint.setStyle(Paint.Style.STROKE);
            tmpPaint.setStrokeWidth(dp(1.6f));
            tmpPaint.setColor(0x8CFFFFFF);
            c.drawRoundRect(bgRect[i], dp(18), dp(18), tmpPaint);
            tmpPaint.setStyle(Paint.Style.FILL);
            tmpPaint.setTextSize(vh * 0.030f);
            tmpPaint.setColor(0xFFFFFFFF);
            c.drawText(names[i], l + cw * 0.5f, top + ch * 0.60f, tmpPaint);
        }
    }

    /* ---------------- v3.0.1 新菜单视觉 ---------------- */

    /** 菜单封面图缓存（decoded lazily，退出才回收） */
    private final android.util.SparseArray<Bitmap> resCache = new android.util.SparseArray<>();

    private Bitmap resBmp(int id) {
        Bitmap b = resCache.get(id);
        if (b == null || b.isRecycled()) {
            try {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inPreferredConfig = Bitmap.Config.ARGB_8888;
                b = BitmapFactory.decodeResource(getResources(), id, o);
            } catch (Throwable ignore) {
                b = null;
            }
            resCache.put(id, b);
        }
        return b;
    }

    /** 铺满 + 居中裁切，画进圆角矩形 */
    private void coverInto(Canvas c, Bitmap b, RectF dst, float rad) {
        if (b == null || b.isRecycled()) return;
        Path clip = new Path();
        clip.addRoundRect(dst, rad, rad, Path.Direction.CW);
        int sav = c.save();
        c.clipPath(clip);
        float s = Math.max(dst.width() / b.getWidth(), dst.height() / b.getHeight());
        float w = b.getWidth() * s, h = b.getHeight() * s;
        c.drawBitmap(b, null, new RectF(dst.centerX() - w * 0.5f, dst.centerY() - h * 0.5f,
                dst.centerX() + w * 0.5f, dst.centerY() + h * 0.5f), petPaint);
        c.restoreToCount(sav);
    }

    /** 顶部黄色防骗通栏 */
    private void drawFakeWarn(Canvas c) {
        float h = vh * 0.080f;
        tmpPaint.setStyle(Paint.Style.FILL);
        tmpPaint.setColor(0xFFFFC73D);
        c.drawRect(0, 0, vw, h, tmpPaint);
        tmpPaint.setStyle(Paint.Style.STROKE);
        tmpPaint.setStrokeWidth(4f);
        tmpPaint.setColor(0xFFE8A816);
        c.drawRect(2f, 2f, vw - 2f, h - 2f, tmpPaint);
        tmpPaint.setStyle(Paint.Style.FILL);
        tmpPaint.setTypeface(Typeface.create("sans-serif-black", Typeface.BOLD));
        tmpPaint.setTextAlign(Paint.Align.CENTER);
        tmpPaint.setTextSize(vh * 0.030f);
        tmpPaint.setColor(0xFF4A3200);
        Paint.FontMetrics fm = tmpPaint.getFontMetrics();
        c.drawText("开源免费，分文不取 · 若有人向你收钱，定是冒名行骗，切勿上当",
                vw * 0.5f, h * 0.5f - (fm.ascent + fm.descent) * 0.5f, tmpPaint);
        tmpPaint.setTextAlign(Paint.Align.LEFT);
    }

    /** 顶层菜单：两卡并排 + 关于扁条 */
    private void drawTopMenu(Canvas c) {
        float cw = vw * 0.2583f;
        float ch = cw * 0.4839f;
        float gap = vw * 0.0108f;
        float total = cw * 2 + gap;
        float x0 = (vw - total) * 0.5f;
        float top = vh * 0.348f;

        for (int i = 0; i < 2; i++) {
            float l = x0 + i * (cw + gap);
            RectF r = new RectF(l, top, l + cw, top + ch);
            bgRect[i].set(r);

            if (i == 0) {
                // 桌面壁纸：真新镇抽帧封面
                Bitmap b = resBmp(R.drawable.cover_wall);
                tmpPaint.setColor(0x33FFFFFF);
                c.drawRoundRect(r, dp(18), dp(18), tmpPaint);
                if (b != null) coverInto(c, b, r, dp(18));
                int sav = c.save();
                Path clip = new Path();
                clip.addRoundRect(r, dp(18), dp(18), Path.Direction.CW);
                c.clipPath(clip);
                tmpPaint.setShader(new LinearGradient(0, top + ch * 0.38f, 0, top + ch,
                        new int[]{0x00000000, 0x59000000, 0xA6000000},
                        new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
                c.drawRect(r, tmpPaint);
                tmpPaint.setShader(null);
                c.restoreToCount(sav);

                tmpPaint.setTypeface(Typeface.create("sans-serif-black", Typeface.BOLD));
                tmpPaint.setTextAlign(Paint.Align.CENTER);
                tmpPaint.setTextSize(vh * 0.032f);
                tmpPaint.setColor(0xFFFFFFFF);
                tmpPaint.setShadowLayer(dp(5), 0, dp(2), 0x99000000);
                c.drawText("桌面壁纸", r.centerX(), r.top + ch * 0.64f, tmpPaint);
                tmpPaint.clearShadowLayer();
            } else {
                // 萌宠定制：奶油橙渐变 + 圆点 + 噜噜探头
                tmpPaint.setShader(new LinearGradient(0, r.top, 0, r.bottom,
                        CREAM_TOP, null, Shader.TileMode.CLAMP));
                c.drawRoundRect(r, dp(18), dp(18), tmpPaint);
                tmpPaint.setShader(null);
                tmpPaint.setColor(0x4DFFFFFF);
                float[][] dots = {{0.10f, 0.16f, 0.030f}, {0.22f, 0.74f, 0.020f}, {0.36f, 0.30f, 0.016f},
                        {0.52f, 0.14f, 0.022f}, {0.62f, 0.62f, 0.018f}, {0.74f, 0.88f, 0.024f}};
                for (float[] dd : dots) c.drawCircle(r.left + cw * dd[0], r.top + ch * dd[1], cw * dd[2], tmpPaint);

                int sav = c.save();
                Path clip = new Path();
                clip.addRoundRect(r, dp(18), dp(18), Path.Direction.CW);
                c.clipPath(clip);
                Bitmap lu = resBmp(R.drawable.lulu_probe);
                if (lu != null && !lu.isRecycled()) {
                    float lh = ch * 0.63f;
                    float lw = lu.getWidth() * lh / lu.getHeight();
                    float lb = r.bottom - dp(2);
                    float ll = r.right - lw - cw * 0.035f;
                    tmpPaint.setShader(new RadialGradient(ll + lw * 0.5f, lb - lh * 0.04f, lw * 0.66f,
                            new int[]{0x3DB07840, 0x00B07840}, new float[]{0f, 1f}, Shader.TileMode.CLAMP));
                    c.drawCircle(ll + lw * 0.5f, lb - lh * 0.04f, lw * 0.66f, tmpPaint);
                    tmpPaint.setShader(null);
                    c.drawBitmap(lu, null, new RectF(ll, lb - lh, ll + lw, lb), petPaint);
                }
                c.restoreToCount(sav);

                tmpPaint.setTypeface(Typeface.create("sans-serif-black", Typeface.BOLD));
                tmpPaint.setTextAlign(Paint.Align.LEFT);
                tmpPaint.setTextSize(vh * 0.030f);
                tmpPaint.setColor(0xFF6E340B);
                c.drawText("萌宠定制", r.left + cw * 0.075f, r.top + ch * 0.48f, tmpPaint);
                tmpPaint.setTextSize(vh * 0.0183f);
                tmpPaint.setColor(0xB36E340B);
                c.drawText("换萌宠 · 我的萌宠", r.left + cw * 0.075f, r.top + ch * 0.48f + vh * 0.030f, tmpPaint);
            }

            tmpPaint.setStyle(Paint.Style.STROKE);
            tmpPaint.setStrokeWidth(dp(1.6f));
            tmpPaint.setColor(0xA6FFFFFF);
            c.drawRoundRect(r, dp(18), dp(18), tmpPaint);
            tmpPaint.setStyle(Paint.Style.FILL);
        }

        // 关于：扁条
        float ah = vh * 0.080f;
        float at = top + ch + vh * 0.025f;
        RectF ar = new RectF(vw * 0.5f - cw * 0.5f, at, vw * 0.5f + cw * 0.5f, at + ah);
        bgRect[2].set(ar);
        tmpPaint.setColor(0x26FFFFFF);
        c.drawRoundRect(ar, dp(18), dp(18), tmpPaint);
        tmpPaint.setStyle(Paint.Style.STROKE);
        tmpPaint.setStrokeWidth(dp(1.6f));
        tmpPaint.setColor(0x8CFFFFFF);
        c.drawRoundRect(ar, dp(18), dp(18), tmpPaint);
        tmpPaint.setStyle(Paint.Style.FILL);
        tmpPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        tmpPaint.setTextAlign(Paint.Align.CENTER);
        tmpPaint.setTextSize(vh * 0.027f);
        tmpPaint.setColor(0xF2FFFFFF);
        Paint.FontMetrics fm = tmpPaint.getFontMetrics();
        c.drawText("关于", ar.centerX(), ar.centerY() - (fm.ascent + fm.descent) * 0.5f, tmpPaint);
        tmpPaint.setTextAlign(Paint.Align.CENTER);
    }

    /** 桌面壁纸页：三张带封面的卡 */
    private void drawWallCards(Canvas c, float cy) {
        String[] nm = {"宝可梦主题", "噜噜&噜妹主题", "我的主题"};
        int[] cov = {R.drawable.cover_poke, R.drawable.cover_pair, R.drawable.cover_c3};
        float cw = Math.min(vw * 0.22f, vh * 0.46f);
        float ch = cw * 0.55f;
        float gap = dp(22);
        float total = nm.length * cw + (nm.length - 1) * gap;
        float x0 = (vw - total) * 0.5f;
        float top = cy - ch * 0.5f;
        for (int i = 0; i < nm.length; i++) {
            float l = x0 + i * (cw + gap);
            RectF r = new RectF(l, top, l + cw, top + ch);
            bgRect[i].set(r);
            tmpPaint.setColor(0x33FFFFFF);
            c.drawRoundRect(r, dp(18), dp(18), tmpPaint);
            Bitmap b = resBmp(cov[i]);
            if (b != null) {
                coverInto(c, b, r, dp(18));
                int sav = c.save();
                Path clip = new Path();
                clip.addRoundRect(r, dp(18), dp(18), Path.Direction.CW);
                c.clipPath(clip);
                tmpPaint.setShader(new LinearGradient(0, top + ch * 0.55f, 0, top + ch,
                        new int[]{0x00000000, 0x59000000, 0x99000000},
                        new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
                c.drawRect(r, tmpPaint);
                tmpPaint.setShader(null);
                c.restoreToCount(sav);
            }
            tmpPaint.setStyle(Paint.Style.STROKE);
            tmpPaint.setStrokeWidth(dp(1.6f));
            tmpPaint.setColor(0x8CFFFFFF);
            c.drawRoundRect(r, dp(18), dp(18), tmpPaint);
            tmpPaint.setStyle(Paint.Style.FILL);
            tmpPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            tmpPaint.setTextAlign(Paint.Align.LEFT);
            tmpPaint.setTextSize(vh * 0.030f);
            tmpPaint.setColor(0xFFFFFFFF);
            tmpPaint.setShadowLayer(dp(6), 0, dp(2), 0xCC000000);
            c.drawText(nm[i], l + cw * 0.055f, top + ch - dp(16), tmpPaint);
            tmpPaint.clearShadowLayer();
        }
        tmpPaint.setTextAlign(Paint.Align.CENTER);
    }

    /** 萌宠定制页：萌宠大合照 + 四色条，字用 Q 字体四向居中 */
    private void drawPetRootCards(Canvas c, float cy) {
        String[] nm = {"萌宠", "背景"};
        float cw = Math.min(vw * 0.26f, vh * 0.52f);
        float ch = cw * 0.50f;
        float gap = dp(28);
        float total = nm.length * cw + gap;
        float x0 = (vw - total) * 0.5f;
        float top = cy - ch * 0.5f;
        for (int i = 0; i < 2; i++) {
            float l = x0 + i * (cw + gap);
            RectF r = new RectF(l, top, l + cw, top + ch);
            bgRect[i].set(r);
            if (i == 0) {
                Bitmap b = resBmp(R.drawable.petgroup);
                if (b != null) {
                    coverInto(c, b, r, dp(18));
                } else {
                    tmpPaint.setColor(0x33FFFFFF);
                    c.drawRoundRect(r, dp(18), dp(18), tmpPaint);
                }
            } else {
                int sav = c.save();
                Path clip = new Path();
                clip.addRoundRect(r, dp(18), dp(18), Path.Direction.CW);
                c.clipPath(clip);
                float bw = cw / 4f;
                for (int j = 0; j < 4; j++) {
                    float bl = l + j * bw;
                    tmpPaint.setShader(new LinearGradient(bl, top, bl, top + ch,
                            new int[]{PAL_BAR[j][0], PAL_BAR[j][1]}, null, Shader.TileMode.CLAMP));
                    c.drawRect(bl, top, bl + bw + 1f, top + ch, tmpPaint);
                    tmpPaint.setShader(null);
                    if (j > 0) {
                        tmpPaint.setColor(0x28000000);
                        c.drawRect(bl - 1f, top, bl + 1f, top + ch, tmpPaint);
                    }
                }
                tmpPaint.setShader(new RadialGradient(r.centerX(), r.centerY(), cw * 0.48f,
                        new int[]{0x8C000000, 0x33000000, 0x00000000},
                        new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
                c.drawRect(r, tmpPaint);
                tmpPaint.setShader(null);
                c.restoreToCount(sav);
            }
            tmpPaint.setStyle(Paint.Style.STROKE);
            tmpPaint.setStrokeWidth(dp(1.6f));
            tmpPaint.setColor(0xA6FFFFFF);
            c.drawRoundRect(r, dp(18), dp(18), tmpPaint);
            tmpPaint.setStyle(Paint.Style.FILL);

            tmpPaint.setTypeface(cuteFace != null ? cuteFace
                    : Typeface.create("sans-serif-black", Typeface.BOLD));
            tmpPaint.setTextAlign(Paint.Align.CENTER);
            tmpPaint.setTextSize(vh * 0.055f);
            tmpPaint.setColor(0xFFFFFFFF);
            tmpPaint.setShadowLayer(dp(7), dp(1.5f), dp(2.5f), 0xCC000000);
            Paint.FontMetrics fm = tmpPaint.getFontMetrics();
            c.drawText(nm[i], r.centerX(), r.centerY() - (fm.ascent + fm.descent) * 0.5f, tmpPaint);
            tmpPaint.clearShadowLayer();
        }
        tmpPaint.setTextAlign(Paint.Align.CENTER);
    }

    /** 关于页：浅色卡片 + 左右两栏 */
    private void drawAboutCard(Canvas c) {
        float cw = vw * 0.84f, chh = vh * 0.76f;
        RectF r = new RectF((vw - cw) * 0.5f, (vh - chh) * 0.5f,
                (vw + cw) * 0.5f, (vh + chh) * 0.5f);
        tmpPaint.setStyle(Paint.Style.FILL);
        tmpPaint.setColor(0xF7F7F5FC);
        c.drawRoundRect(r, dp(26), dp(26), tmpPaint);

        tmpPaint.setTypeface(Typeface.create("sans-serif-black", Typeface.BOLD));
        tmpPaint.setTextAlign(Paint.Align.CENTER);
        tmpPaint.setTextSize(vh * 0.030f);
        tmpPaint.setColor(0xFF2B2B33);
        c.drawText("关于", r.centerX(), r.top + dp(58), tmpPaint);

        tmpPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        tmpPaint.setTextSize(vh * 0.0192f);
        tmpPaint.setColor(0xFF6A6A78);
        c.drawText("作者：噜噜大王、Zgaiss", r.centerX(), r.top + dp(104), tmpPaint);

        tmpPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        tmpPaint.setTextSize(vh * 0.0172f);
        tmpPaint.setColor(0xFF5B4BC4);
        c.drawText("仓库：https://github.com/eat-McDonald/mengcong-pet", r.centerX(), r.top + dp(140), tmpPaint);

        tmpPaint.setColor(0x22000000);
        c.drawRect(r.left + dp(60), r.top + dp(158), r.right - dp(60), r.top + dp(159.5f), tmpPaint);

        float colGap = dp(44);
        float colW = (cw - dp(140) - colGap) * 0.5f;
        float lx = r.left + dp(70);
        float rx = r.centerX() + colGap * 0.5f;
        float y0 = r.top + dp(196);

        float y = y0;
        y = drawBlock(c, lx, y, colW, "开源声明",
                "本项目开源免费，仅限个人学习与车机自用；禁止倒卖、加价转售或作为付费服务的一部分分发。源码以 MIT 许可证发布，保留署名即可自由使用。");
        y = drawBlock(c, lx, y + dp(20), colW, "免责声明",
                "本应用为个人作品，与汽车厂商无关，非官方出品；开启 ADB、安装第三方应用的风险由使用者自行承担，作者不承担由此产生的任何直接或间接损失。");
        drawBlock(c, lx, y + dp(20), colW, "鸣谢",
                "感谢技术支持：可达鸭、很好吃、Hades；以及所有帮忙测试、反馈问题的车友。");

        float ry = y0;
        ry = drawBlock(c, rx, ry, colW, "第三方素材",
                "背景视频素材版权归各自权利人，仅用于个人车机展示，不用于商业用途。角色立绘由作者使用 AI 生成并二次加工，其余界面元素自制。");
        drawBlock(c, rx, ry + dp(20), colW, "隐私",
                "不收集、不上传任何个人信息，无网络请求、无统计埋点。扫码上传只在局域网内进行，且由你主动发起。");

        tmpPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        tmpPaint.setTextAlign(Paint.Align.CENTER);
        tmpPaint.setTextSize(vh * 0.0165f);
        tmpPaint.setColor(0xFF9A9AA6);
        c.drawText("点空白处关闭", r.centerX(), r.bottom - dp(26), tmpPaint);
        tmpPaint.setTextAlign(Paint.Align.LEFT);
        tmpPaint.setStyle(Paint.Style.FILL);
    }

    /** 关于页的小节：标题 + 黄色短横 + 自动换行正文，返回下一段的 y */
    private float drawBlock(Canvas c, float x, float y, float w, String head, String body) {
        tmpPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        tmpPaint.setTextAlign(Paint.Align.LEFT);
        tmpPaint.setTextSize(vh * 0.0202f);
        tmpPaint.setColor(0xFF3A3A46);
        c.drawText(head, x, y, tmpPaint);
        tmpPaint.setColor(0xFFFFC73D);
        c.drawRect(x, y + dp(9), x + dp(32), y + dp(13), tmpPaint);

        tmpPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        tmpPaint.setTextSize(vh * 0.0172f);
        tmpPaint.setColor(0xFF4E4E5A);
        float lh = vh * 0.0286f;
        float yy = y + lh * 1.45f;
        String rest = body;
        int guard = 0;
        while (rest.length() > 0 && guard++ < 16) {
            int cut = rest.length();
            while (cut > 1 && tmpPaint.measureText(rest.substring(0, cut)) > w) cut--;
            c.drawText(rest.substring(0, cut), x, yy, tmpPaint);
            rest = rest.substring(cut);
            yy += lh;
        }
        return yy;
    }

    private void drawBgMenu(Canvas c) {
        // 1/3 分屏：双击时钟只弹「定制萌宠」，没有自定义背景
        if (narrow) {
            drawPickerNarrow(c);
            return;
        }
        tmpPaint.setShader(null);
        tmpPaint.setStyle(Paint.Style.FILL);
        // 纯色页先把底色铺不透明，免得背后那只大萌宠透过来把色卡搅浑
        if (bgPage == PG_COLOR) {
            c.drawRect(0, 0, vw, vh, bgPaint);
            tmpPaint.setShader(haloGrad);
            c.drawRect(0, 0, vw, vh, tmpPaint);
            tmpPaint.setShader(null);
        }
        // 纯色页只轻轻压暗，让五套色本身的明暗差看得出来
        tmpPaint.setColor(bgPage == PG_COLOR ? 0x3312101C : 0x9E12101C);
        c.drawRect(0, 0, vw, vh, tmpPaint);

        if (bgPage == PG_TOP) drawFakeWarn(c);
        if (bgPage == PG_ABOUT) {
            drawAboutCard(c);
            tmpPaint.setTextAlign(Paint.Align.LEFT);
            return;
        }

        tmpPaint.setTextAlign(Paint.Align.CENTER);
        tmpPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        tmpPaint.setTextSize(vh * 0.033f);
        tmpPaint.setColor(0xF5FFFFFF);
        c.drawText(pageTitle(), vw * 0.5f, vh * 0.115f, tmpPaint);
        tmpPaint.setTextSize(vh * 0.021f);
        tmpPaint.setColor(0xB3FFFFFF);
        String h = pageHint();
        if (h.length() > 0) c.drawText(h, vw * 0.5f, vh * 0.115f + vh * 0.045f, tmpPaint);

        if (bgPage != PG_TOP) drawBack(c);

        // 视频多于 3 段时整排下移，避开左上角时钟
        float cy = (bgPage == PG_VIDEOS && pageCount() >= 3) ? vh * 0.60f : vh * 0.48f;
        if (bgPage == PG_TOP) {
            drawTopMenu(c);
        } else if (bgPage == PG_WALL) {
            drawWallCards(c, cy);
        } else if (bgPage == PG_PETROOT) {
            drawPetRootCards(c, cy);
        } else if (bgPage == PG_VIDEOS && videoGroup == 2) {
            drawCustomCards(c, cy);
        } else if (bgPage == PG_VIDEOS) {
            int n = pageCount();
            if (n == 0) {
                tmpPaint.setTextSize(vh * 0.028f);
                tmpPaint.setColor(0x80FFFFFF);
                c.drawText("还没有素材，下次把视频放进来", vw * 0.5f, cy, tmpPaint);
            } else {
                float gap = dp(22);
                float cw = Math.min(vw * 0.24f, vh * 0.44f);
                cw = Math.min(cw, (vw * 0.92f - (n - 1) * gap) / n);
                float ch = cw * 0.60f;
                float totalW = n * cw + (n - 1) * gap;
                float x0 = (vw - totalW) * 0.5f;
                float top = cy - ch * 0.5f;
                for (int i = 0; i < n; i++) {
                    int vi = VID_GROUP[videoGroup][i];
                    float l = x0 + i * (cw + gap);
                    bgRect[i].set(l, top, l + cw, top + ch);
                    boolean sel = videoBg && vi == videoIdx;
                    tmpPaint.setStyle(Paint.Style.FILL);
                    tmpPaint.setColor(0x33FFFFFF);
                    c.drawRoundRect(bgRect[i], dp(16), dp(16), tmpPaint);
                    // 首帧预览
                    Bitmap th = (vi < vidThumb.length) ? vidThumb[vi] : null;
                    if (th != null && !th.isRecycled()) {
                        Path clip = new Path();
                        clip.addRoundRect(bgRect[i], dp(16), dp(16), Path.Direction.CW);
                        c.save();
                        c.clipPath(clip);
                        float ts = Math.max(cw / th.getWidth(), ch / th.getHeight());
                        float tw = th.getWidth() * ts, thh = th.getHeight() * ts;
                        c.drawBitmap(th, null, new RectF(l + (cw - tw) * 0.5f, top + (ch - thh) * 0.5f,
                                l + (cw + tw) * 0.5f, top + (ch + thh) * 0.5f), petPaint);
                        tmpPaint.setColor(0x50000000);
                        c.drawRect(bgRect[i], tmpPaint);
                        c.restore();
                    }
                    float pcx = l + cw * 0.5f, pcy = top + ch * 0.42f, pr = Math.min(cw, ch) * 0.15f;
                    tmpPaint.setColor(0xE6FFFFFF);
                    Path tri = new Path();
                    tri.moveTo(pcx - pr * 0.62f, pcy - pr);
                    tri.lineTo(pcx + pr * 0.85f, pcy);
                    tri.lineTo(pcx - pr * 0.62f, pcy + pr);
                    tri.close();
                    c.drawPath(tri, tmpPaint);
                    tmpPaint.setStyle(Paint.Style.STROKE);
                    tmpPaint.setStrokeWidth(sel ? dp(2.6f) : dp(1.2f));
                    tmpPaint.setColor(sel ? 0xFFFFFFFF : 0x59FFFFFF);
                    c.drawRoundRect(bgRect[i], dp(16), dp(16), tmpPaint);
                    tmpPaint.setStyle(Paint.Style.FILL);
                    tmpPaint.setTextSize(Math.min(vh * 0.028f, cw * 0.13f));
                    tmpPaint.setColor(0xFFFFFFFF);
                    c.drawText(VID_NAME[vi], l + cw * 0.5f, top + ch - dp(12), tmpPaint);
                }
            }
        } else if (bgPage == PG_COLOR) {
            int n = PAL.length;
            float gap = dp(14);
            float cw = Math.min(vw * 0.155f, vh * 0.28f);
            cw = Math.min(cw, (vw * 0.92f - (n - 1) * gap) / n);
            float ch = cw * 1.30f;
            float totalW = n * cw + (n - 1) * gap;
            float x0 = (vw - totalW) * 0.5f;
            float top = cy - ch * 0.5f;
            for (int i = 0; i < n; i++) {
                float l = x0 + i * (cw + gap);
                bgRect[i].set(l, top, l + cw, top + ch);
                boolean sel = !videoBg && !customBg && i == colorIdx;
                tmpPaint.setStyle(Paint.Style.FILL);
                tmpPaint.setColor(0x33FFFFFF);
                c.drawRoundRect(bgRect[i], dp(16), dp(16), tmpPaint);

                // 卡片里放一块缩小的真画面：左半边白天、右半边晚上
                float pad = dp(9);
                RectF inner = new RectF(l + pad, top + pad, l + cw - pad, top + ch - dp(34));
                int[] dayPal = (i == 0) ? PAL[0] : PAL[i];
                int[] nightPal = (i == 0) ? PAL_NIGHT : nightDim(PAL[i]);
                float[] stops = {0f, 0.22f, 0.45f, 0.63f, 0.84f, 1f};

                int sav = c.save();
                Path clipP = new Path();
                clipP.addRoundRect(inner, dp(11), dp(11), Path.Direction.CW);
                c.clipPath(clipP);

                tmpPaint.setAlpha(255);          // 不吃卡片底色那层半透明
                tmpPaint.setShader(new LinearGradient(inner.left, inner.top, inner.left, inner.bottom,
                        dayPal, stops, Shader.TileMode.CLAMP));
                c.drawRect(inner.left, inner.top, inner.centerX(), inner.bottom, tmpPaint);
                tmpPaint.setShader(new LinearGradient(inner.right, inner.top, inner.right, inner.bottom,
                        nightPal, stops, Shader.TileMode.CLAMP));
                c.drawRect(inner.centerX(), inner.top, inner.right, inner.bottom, tmpPaint);
                tmpPaint.setShader(new RadialGradient(inner.centerX(), inner.bottom - inner.height() * 0.28f,
                        Math.max(inner.width(), inner.height()) * 0.80f,
                        new int[]{0x3AFFFFFF, 0x12FFFFFF, 0x00FFFFFF},
                        new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
                c.drawRect(inner, tmpPaint);
                tmpPaint.setShader(null);
                tmpPaint.setAlpha(255);

                Bitmap pb = petBmpAt(petIdx);
                if (pb != null && !pb.isRecycled()) {
                    float ph = inner.height() * 0.80f;
                    float pw = pb.getWidth() * ph / pb.getHeight();
                    if (pw > inner.width() * 0.86f) {
                        pw = inner.width() * 0.86f;
                        ph = pb.getHeight() * pw / pb.getWidth();
                    }
                    float bl = inner.centerX() - pw * 0.5f;
                    float bt = inner.bottom - ph;
                    c.drawBitmap(pb, null, new RectF(bl, bt, bl + pw, bt + ph), petPaint);
                }

                // 中缝 + 早 / 晚 小字
                tmpPaint.setColor(0x3DFFFFFF);
                c.drawRect(inner.centerX() - dp(0.7f), inner.top, inner.centerX() + dp(0.7f), inner.bottom, tmpPaint);
                tmpPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                tmpPaint.setTextSize(inner.height() * 0.125f);
                tmpPaint.setTextAlign(Paint.Align.LEFT);
                tmpPaint.setColor(lumOf(dayPal[3]) > 150 ? 0xCC4A4560 : 0xD9FFFFFF);
                c.drawText("早", inner.left + dp(6), inner.top + inner.height() * 0.18f, tmpPaint);
                tmpPaint.setTextAlign(Paint.Align.RIGHT);
                tmpPaint.setColor(lumOf(nightPal[3]) > 150 ? 0xCC4A4560 : 0xD9FFFFFF);
                c.drawText("晚", inner.right - dp(6), inner.top + inner.height() * 0.18f, tmpPaint);

                c.restoreToCount(sav);
                tmpPaint.setTextAlign(Paint.Align.CENTER);
                tmpPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));

                tmpPaint.setStyle(Paint.Style.STROKE);
                tmpPaint.setStrokeWidth(sel ? dp(2.6f) : dp(1.2f));
                tmpPaint.setColor(sel ? 0xFFFFFFFF : 0x59FFFFFF);
                c.drawRoundRect(bgRect[i], dp(16), dp(16), tmpPaint);
                tmpPaint.setStyle(Paint.Style.FILL);
                float ts = Math.min(vh * 0.026f, cw * 0.17f);
                tmpPaint.setTextSize(ts);
                float tw = tmpPaint.measureText(PAL_NAME[i]);
                float bl0 = top + ch - dp(11);
                tmpPaint.setColor(0x59000000);
                c.drawRoundRect(new RectF(l + cw * 0.5f - tw * 0.5f - dp(9), bl0 - ts * 0.95f,
                        l + cw * 0.5f + tw * 0.5f + dp(9), bl0 + ts * 0.30f), dp(12), dp(12), tmpPaint);
                tmpPaint.setColor(0xFFFFFFFF);
                c.drawText(PAL_NAME[i], l + cw * 0.5f, bl0, tmpPaint);
            }
        } else if (bgPage == PG_PETS) {
            drawPicker(c);
        }
        tmpPaint.setTextAlign(Paint.Align.LEFT);
    }

}
