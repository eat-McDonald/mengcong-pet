package com.xpeng.mengcong;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.graphics.Typeface;
import android.os.Build;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Toast;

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
    // 萌宠页三行各自左右滑动：卡片不因数量变多而缩小，放不下就滑
    private final float[] pickerScrollX = new float[3];
    private final float[] pickerScrollMax = new float[3];
    private final float[] pickerRowTop = new float[3];
    private final float[] pickerRowBottom = new float[3];
    private int pickerDragRow = -1;
    private float pickerDragX = 0f, pickerDragY = 0f, pickerDragStartScroll = 0f;
    private boolean pickerDragging = false;

    /* 横版时间/日期可调参数：长按左上角打开调节面板，存 prefs 持久化 */
    private float pSize = 0.2000f, pMargin = 0.0176f, pBase = 0.240f, pGap = 0.093f, pDateK = 0.414f;
    private int pPos = 0;   // 时间+日期整块位置：0 左上 1 左下 2 中上 3 右下 4 右上
    /** 时间+日期那块的实际占位：双击开菜单、长按调时间都以它为命中区，跟着位置设置走 */
    private final RectF clockRect = new RectF();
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

    /* 我的P7：固定置顶的专属机器人，不参与删除/上传，齿轮打开定制页 */
    private static final int P7_ID = 2000;
    private Bitmap p7Bmp = null;
    private Bitmap p7Base = null;            // 自定义调色中性金属底：脸部跟车身同色，不叠中性面罩
    private Bitmap p7Hi = null;              // 高光层（白底透贴，按 alpha 叠亮部）
    private Bitmap p7Lights = null;          // 眼睛/侧灯带原色层：不跟随车身换色
    private Bitmap p7Glow = null;            // 预设贴图用的光晕层
    private Bitmap[] p7Preset = null;        // 六个预设色的预染色贴图（与 P7_COLORS 顺序一致）
    private int p7Color = 0x16161A;          // 车身 HEX（默认暗夜黑，贴近底图）
    private int p7Mat = 1;                   // 0 哑光 1 金属 2 亮面
    private float p7H = 240f, p7S = 0.15f, p7V = 0.10f;   // 色盘/滑杆用的 HSV 状态
    private android.graphics.ColorMatrixColorFilter p7Cf = null;
    private static final int[] P7_COLORS = {
            0xB8BCC2, 0x6E6E76, 0x16161A, 0xF2F2F2, 0xB5232A, 0xA8E12E};
    private static final String[] P7_COLOR_NAMES = {"月光银", "天辰灰", "暗夜黑", "星慕白", "曜日红", "超闪绿"};
    private static final String[] P7_MATS = {"哑光", "金属", "亮面"};
    private boolean p7Open = false;
    private final RectF p7Rect = new RectF();
    private final RectF p7GearRect = new RectF();
    private final RectF p7Back = new RectF();
    private final RectF[] p7Swatch = new RectF[6];
    private final RectF[] p7MatRect = new RectF[3];
    private final RectF p7WheelBox = new RectF();
    private final RectF p7SliderHue = new RectF();
    private final RectF p7SliderVal = new RectF();
    private final RectF p7HexBtn = new RectF();
    private float p7WheelCx, p7WheelCy, p7WheelR;
    private float p7SliderY0, p7SliderH;
    private int p7Drag = 0;                  // 0 无 1 色盘 2 色相滑杆 3 明度滑杆
    {
        for (int i = 0; i < 6; i++) p7Swatch[i] = new RectF();
        for (int i = 0; i < 3; i++) p7MatRect[i] = new RectF();
    }

    private final float[] verts = new float[VN * 2];
    private final float[] vx0 = new float[VN];
    private final float[] vy0 = new float[VN];
    private final float[] wFruit = new float[VN];
    private final float[] wHead = new float[VN];

    private final Paint petPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint fpPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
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

    /* 噜噜侧身走路：res/raw 里 60 张侧身行走帧（424x640，脚底贴齐、左右居中），悬浮散步时逐帧播放，
       一停下就切回原来的正面立绘。和唱歌帧一样后台解码、环形缓存，界面线程不做解码。 */
    private static final int WALK_N = 60;                 // 一轮 60 帧
    private static final long WALK_FRAME_MS = 70L;        // 慢档每帧 70ms（一轮 60 帧 ≈ 4.2 秒）
    private static final int WALK_RING = 18;
    private static final int WALK_AHEAD = 8;
    private static final int WALK_SESSION = 60;           // 每次散步走满一整轮（60 帧 ≈ 4.2 秒），距离比原来半轮远一倍
    private static final float WALK_STEP_BH = 0.0245f;    // 每帧往前挪「萌宠身高」的 2.45%（≈ 0.35 身高/秒）
    private final Bitmap[] walkRing = new Bitmap[WALK_RING];
    private final Object walkLock = new Object();
    private int[] walkIds = null;
    private int walkLoaded = -1;
    private int walkShown = -1;
    private boolean walkPass = false;
    private long walkPassAt = 0L;
    private Thread walkThread = null;
    private volatile boolean walkLoaderOn = false;
    private final RectF walkDst = new RectF();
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
    private long lastThrottleAt = 0L;          // 静止降帧节流时间戳
    private boolean screenOn = true;           // 熄屏/不可见时停止重绘
    private BroadcastReceiver screenReceiver = null;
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
            p7Bmp = BitmapFactory.decodeResource(getResources(), R.drawable.pet_p7, o);
        } catch (Throwable ignore) { p7Bmp = null; }
        try {
            p7Base = BitmapFactory.decodeResource(getResources(), R.drawable.pet_p7_base, o);
        } catch (Throwable ignore) { p7Base = null; }
        try {
            p7Hi = BitmapFactory.decodeResource(getResources(), R.drawable.pet_p7_hi, o);
        } catch (Throwable ignore) { p7Hi = null; }
        try {
            p7Lights = BitmapFactory.decodeResource(getResources(), R.drawable.pet_p7_lights, o);
        } catch (Throwable ignore) { p7Lights = null; }
        try {
            p7Glow = BitmapFactory.decodeResource(getResources(), R.drawable.pet_p7_glow, o);
        } catch (Throwable ignore) { p7Glow = null; }
        try {
            p7Preset = new Bitmap[6];
            int[] pid = { R.drawable.pet_p7_silver, R.drawable.pet_p7_gray, R.drawable.pet_p7_black,
                    R.drawable.pet_p7_white, R.drawable.pet_p7_red, R.drawable.pet_p7_green };
            for (int i = 0; i < 6; i++) p7Preset[i] = BitmapFactory.decodeResource(getResources(), pid[i], o);
        } catch (Throwable ignore) { p7Preset = null; }
        try {
            cuteFace = ctx.getResources().getFont(R.font.zcool_huangyou);
        } catch (Throwable e) {
            cuteFace = tfBlack();
        }
        prefs = ctx.getSharedPreferences("pet", Context.MODE_PRIVATE);
        // 车机歌词通道：直接调小鹏自带的 XuiService（无需任何权限），装完就能出词
        try {
            XuiMedia.start(ctx);
        } catch (Throwable ignore) { }
        // 天气：有雨 / 下雪时给背景加特效
        try {
            Weather.start(ctx);
        } catch (Throwable ignore) { }
        pSize = prefs.getFloat("clk_size", pSize);
        pMargin = prefs.getFloat("clk_margin", pMargin);
        pBase = prefs.getFloat("clk_base", pBase);
        pGap = prefs.getFloat("clk_gap", pGap);
        pDateK = prefs.getFloat("clk_datek", pDateK);
        pPos = prefs.getInt("clk_pos", pPos);
        // 设置页那几项也接着上次的印象来
        lyricOn = prefs.getBoolean("set_lyric_on", lyricOn);
        wxOn = prefs.getBoolean("set_wx_on", wxOn);
        floatOn = prefs.getBoolean("set_float_on", floatOn);
        lyricK = prefs.getFloat("set_lyric_k", lyricK);
        lyricLock = prefs.getBoolean("set_lyric_lock", lyricLock);
        lyricShift = prefs.getFloat("set_lyric_shift", lyricShift);
        lyricShiftX = prefs.getFloat("set_lyric_sx", lyricShiftX);
        fontIdx = prefs.getInt("set_lyric_font", fontIdx);
        lyricColorIdx = Math.max(0, Math.min(LYRIC_COLORS.length - 1, prefs.getInt("set_lyric_color", 0)));
        floatPct = prefs.getFloat("set_float_pct", floatPct);
        walkOn = prefs.getBoolean("set_walk_on", walkOn);
        walkSpeed = prefs.getInt("set_walk_speed", walkSpeed);
        int lbS = prefs.getInt("set_lb_style", lbStyle);
        if (lbS == 0) {                       // 旧版本用 0 表示关闭，迁移成「开关关 + 记住霓虹」
            lbOn = false;
            lbStyle = 1;
        } else {
            lbStyle = Math.max(1, Math.min(4, lbS));
            lbOn = prefs.getBoolean("set_lb_on", lbOn);
        }
        reloadMyPets();
        p7Color = prefs.getInt("p7_color", p7Color);
        p7Mat = Math.max(0, Math.min(2, prefs.getInt("p7_mat", p7Mat)));
        p7SyncHsvFromColor();
        p7UpdateFilter();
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

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        try {
            IntentFilter f = new IntentFilter(Intent.ACTION_SCREEN_ON);
            f.addAction(Intent.ACTION_SCREEN_OFF);
            screenReceiver = new BroadcastReceiver() {
                @Override public void onReceive(Context ctx, Intent intent) {
                    String a = intent == null ? null : intent.getAction();
                    screenOn = Intent.ACTION_SCREEN_ON.equals(a);
                    if (screenOn) invalidate();
                }
            };
            if (Build.VERSION.SDK_INT >= 33) {
                getContext().registerReceiver(screenReceiver, f, Context.RECEIVER_NOT_EXPORTED);
            } else {
                getContext().registerReceiver(screenReceiver, f);
            }
        } catch (Throwable ignore) { }
        // 天气改用 GPS 定位：首次进来要一次定位权限（给不给都能用，不给自动退回 IP 反查）
        try {
            if (wxOn && !overlayMode && prefs != null
                    && !prefs.getBoolean("wx_loc_asked", false)
                    && !Weather.hasLocationPermission(getContext())) {
                askLocationPermission();
            }
        } catch (Throwable ignore) { }
        lastThrottleAt = 0L;          // 重新挂上窗口就把节流清零，别等上一拍的间隔
        invalidate();
    }

    /**
     * 申请定位权限（天气用）：已授权、或不是 Activity（悬浮窗模式）就不弹。
     * 首次进来由 onAttachedToWindow 调一次；之后每次在设置页把「天气特效」开关重新打开，
     * 只要还没授权就再弹一次系统授权框（Android 12 给过一次「不允许」的话，第二次起系统会直接静默拒绝，不会烦人）。
     */
    private void askLocationPermission() {
        try {
            Context lc = getContext();
            if (!(lc instanceof Activity) || Weather.hasLocationPermission(lc)) return;
            if (prefs != null) prefs.edit().putBoolean("wx_loc_asked", true).apply();
            ((Activity) lc).requestPermissions(new String[]{
                    "android.permission.ACCESS_FINE_LOCATION",
                    "android.permission.ACCESS_COARSE_LOCATION"}, 0x5A12);
        } catch (Throwable ignore) { }
    }

    /** 窗口被挡到后台再回来：之前已经停止排帧，这里重新把动画叫醒 */
    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility == VISIBLE) invalidate();
    }

    @Override
    protected void onDetachedFromWindow() {
        try {
            if (screenReceiver != null) {
                getContext().unregisterReceiver(screenReceiver);
                screenReceiver = null;
            }
        } catch (Throwable ignore) { }
        if (!overlayMode) {
            try { AudioBeat.ensure(getContext(), false); } catch (Throwable ignore) { }
        }
        if (walkPass || walkLoaderOn) walkReset();   // 悬浮窗被移除：后台解走路帧的线程也停掉
        super.onDetachedFromWindow();
    }

    /* ---------------- 我的萌宠：动态加载 + 统一取图/取位 ---------------- */

    private boolean isMy(int i) {
        return i >= MY_BASE && i != P7_ID;
    }

    private boolean petValid(int i) {
        if (i < 0) return false;
        if (i == P7_ID) return p7CurrentBmp() != null;
        if (isMy(i)) return (i - MY_BASE) < myBmps.size();
        return i < PET_RES.length;
    }

    private Bitmap petBmpAt(int i) {
        if (i == P7_ID) return p7CurrentBmp();
        if (isMy(i)) {
            int k = i - MY_BASE;
            return (k >= 0 && k < myBmps.size()) ? myBmps.get(k) : null;
        }
        return (i >= 0 && i < petBmps.length) ? petBmps[i] : null;
    }

    /** 当前颜色命中哪个预设色（-1 表示自定义调色，需走矩阵换色） */
    private int p7PresetIndex() {
        int c = p7Color & 0xFFFFFF;
        for (int i = 0; i < 6; i++) if (c == (P7_COLORS[i] & 0xFFFFFF)) return i;
        return -1;
    }

    /** 预设色直接用预染色贴图；自定义调色回退到中性金属底再套换色滤镜 */
    private Bitmap p7CurrentBmp() {
        int i = p7PresetIndex();
        if (i >= 0 && p7Preset != null && i < p7Preset.length && p7Preset[i] != null) return p7Preset[i];
        return p7Base != null ? p7Base : p7Bmp;
    }

    private String petNameAt(int i) {
        if (i == P7_ID) return "我的P7";
        if (isMy(i)) {
            int k = i - MY_BASE;
            return (k >= 0 && k < myNames.size()) ? myNames.get(k) : "我的萌宠";
        }
        return (i >= 0 && i < PET_NAME.length) ? PET_NAME[i] : "";
    }

    /** 我的萌宠都是半身透明立绘，贴屏底、关网格扭动；P7 机器人也按刚体立绘处理 */
    private boolean isHalfPet(int i) {
        if (i == P7_ID) return true;
        if (isMy(i)) return true;
        return i >= 0 && i < PET_HALF.length && PET_HALF[i];
    }

    private float petAxAt(int i) {
        if (i == P7_ID) return 0.5f;
        if (isMy(i)) return 0.5f;
        return (i >= 0 && i < PET_GEO.length) ? PET_GEO[i][0] : 0.5f;
    }

    private float petNeckAt(int i) {
        if (i == P7_ID) return 0.42f;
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
        // 旧的几张先记下来，新的解完再回收；当前正在显示的那张（pet 指向它）先留给 GC
        ArrayList<Bitmap> oldBmps = new ArrayList<Bitmap>(myBmps);
        myBmps.clear();
        myNames.clear();
        myFiles.clear();
        int max = Math.min(list.size(), 6);
        for (int k = 0; k < max; k++) {
            File f = list.get(k);
            Bitmap b = null;
            try {
                // 先量尺寸再按 2 的幂采样解码：以前直接全尺寸 ARGB_8888 解码再缩，大图瞬间吃几十 MB
                BitmapFactory.Options ob = new BitmapFactory.Options();
                ob.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(f.getAbsolutePath(), ob);
                int sample = 1;
                while (ob.outHeight > 0 && ob.outHeight / (sample * 2) >= 900) sample *= 2;
                o.inSampleSize = sample;
                b = BitmapFactory.decodeFile(f.getAbsolutePath(), o);
            } catch (Throwable ignore) { }
            if (b == null) continue;
            // 采样后仍高于 900 的，再精确缩到 900 高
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
        // 回收被换掉的旧图（pet 正引用的那张不能回收）
        for (int k = 0; k < oldBmps.size(); k++) {
            Bitmap ob = oldBmps.get(k);
            if (ob != null && ob != pet && !ob.isRecycled()) {
                try { ob.recycle(); } catch (Throwable ignore) { }
            }
        }
        while (myRects.size() < myBmps.size()) myRects.add(new RectF());
        while (myDelRects.size() < myBmps.size()) myDelRects.add(new RectF());
        // 删过萌宠后列表变短：把多出来的命中矩形删掉并清空旧坐标，
        // 否则残留的旧矩形会压在「加我的萌宠」卡片上抢点击（点上传直接跳回主画面）
        while (myRects.size() > myBmps.size()) myRects.remove(myRects.size() - 1);
        while (myDelRects.size() > myBmps.size()) myDelRects.remove(myDelRects.size() - 1);
        for (int k = 0; k < myRects.size(); k++) myRects.get(k).setEmpty();
        for (int k = 0; k < myDelRects.size(); k++) myDelRects.get(k).setEmpty();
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
        boolean duoArt = (!isMy(i) && i < PET_RES.length && PET_RES[i] == R.drawable.pet5);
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
        if (walkPass || walkLoaderOn) walkReset();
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

    /* ------- 侧身走路：60 帧逐帧（悬浮散步时用，停下即回正面立绘） ------- */

    /** 「噜噜」「噜妹」这两只做了侧身走路帧（walk_000…059 / lumei_walk_000…059） */
    private boolean walkSpritePet() {
        return petIdx >= 0 && petIdx < PET_RES.length
                && (PET_RES[petIdx] == R.drawable.pet || PET_RES[petIdx] == R.drawable.pet4);
    }

    /** 当前档位下每帧停留多久：慢 70ms · 中 56ms · 快 44ms */
    private long walkFrameMs() {
        return walkSpeed == 0 ? WALK_FRAME_MS : (walkSpeed == 1 ? 56L : 44L);
    }

    /** 一次散步走多少帧：走满一整轮（快慢档只改帧间隔，不改帧数） */
    private int walkSessionFrames() { return WALK_SESSION; }

    private int[] walkIds() {
        // 按当前萌宠取对应的一套走路帧：噜妹用 lumei_walk_000…059，其余（噜噜）用 walk_000…059
        boolean lumei = petIdx >= 0 && petIdx < PET_RES.length && PET_RES[petIdx] == R.drawable.pet4;
        return lumei ? WalkFramesLumei.IDS : WalkFrames.IDS;
    }

    /** 解出一帧：每次新位图，硬件渲染器才不会把画面缓存成同一张 */
    private Bitmap walkDecodeFresh(int i) {
        int[] ids = walkIds();
        if (ids == null || i < 0 || i >= ids.length || ids[i] == 0) return null;
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inPreferredConfig = Bitmap.Config.ARGB_8888;
            return BitmapFactory.decodeResource(getResources(), ids[i], o);
        } catch (Throwable e) {
            return null;
        }
    }

    private void walkReset() {
        walkPass = false;
        walkLoaded = -1;
        walkShown = -1;
        synchronized (walkLock) {
            walkLoaderOn = false;
            java.util.Arrays.fill(walkRing, null);
            walkLock.notifyAll();
        }
    }

    private void walkStartPass() {
        walkPass = true;
        walkPassAt = now;
        synchronized (walkLock) {
            java.util.Arrays.fill(walkRing, null);
            walkLoaded = -1;
            walkShown = -1;
            walkLoaderOn = true;
            if (walkThread == null) {
                walkThread = new Thread(new Runnable() {
                    @Override public void run() { walkLoader(); }
                }, "walk-loader");
                walkThread.setDaemon(true);
                walkThread.start();
            }
            walkLock.notifyAll();
        }
    }

    /** 后台解码：只比画面超前 WALK_AHEAD 帧，界面线程一次解码都不做 */
    private void walkLoader() {
        while (true) {
            int seq;
            synchronized (walkLock) {
                if (!walkLoaderOn) { walkThread = null; return; }
                seq = walkLoaded + 1;
                if (seq >= walkSessionFrames() || seq > walkShown + WALK_AHEAD) {
                    try { walkLock.wait(4); } catch (InterruptedException e) { walkThread = null; return; }
                    continue;
                }
            }
            Bitmap b = walkDecodeFresh(seq % WALK_N);
            synchronized (walkLock) {
                if (!walkLoaderOn) { walkThread = null; return; }
                if (b != null) walkRing[seq % WALK_RING] = b;
                walkLoaded = seq;
            }
        }
    }

    /** 这一帧该画的走路帧：按 walkFrameMs 推帧号，只取后台已经解好的；没在散步返回 null（画回正面立绘） */
    private Bitmap walkFrame() {
        if (!walkPass || !overlayMode || ovState != OV_WALK) return null;
        long el = now - walkPassAt;
        int target = (int) (Math.max(0L, el) / Math.max(30L, walkFrameMs()));
        if (target >= walkSessionFrames()) return null;
        synchronized (walkLock) {
            if (target > walkLoaded) target = walkLoaded;
            if (target >= 0) {
                Bitmap b = walkRing[target % WALK_RING];
                if (b != null && !b.isRecycled()) {
                    walkShown = target;
                    return b;
                }
            }
            if (walkShown >= 0) {
                Bitmap last = walkRing[walkShown % WALK_RING];
                if (last != null && !last.isRecycled()) return last;
            }
        }
        return null;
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
        if (bgHost != null) bgHost.onWallModeChanged();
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
        // 主界面要常亮，桌面悬浮不能常亮：否则退后台悬浮时车机一直不息屏
        setKeepScreenOn(!v);
        if (vw > 0 && vh > 0) onSizeChanged(vw, vh, 0, 0);
        invalidate();
    }

    public boolean isOverlayMode() { return overlayMode; }

    public void setOnLongPress(Runnable r) { onLongPress = r; }

    /** 悬浮模式下拖动宠物：把手指位移交给 Service 移动窗口 */
    public interface DragListener { void onDrag(float dx, float dy); }
    private DragListener dragListener;
    public void setDragListener(DragListener l) { dragListener = l; }

    /** 悬浮模式自己散步：把这一帧该走的位移交给 Service，返回 false 表示撞到边界 */
    public interface WalkListener { boolean onWalkBy(float dx); }
    private WalkListener walkListener;
    public void setWalkListener(WalkListener l) { walkListener = l; }

    /**
     * 悬浮萌宠是否正在散步：悬浮那只自己据此暂停雨雪绘制，避免「一边平移窗口一边刷特效」。
     * 必须是实例字段——以前写成 static，主界面那份 PetView 每帧 update() 都会把它清零，
     * 悬浮那只永远读不到 true，等于没生效。
     */
    private boolean overlayWalking = false;
    /** 上一次真正画完的时间：悬浮服务据此判断「这边是不是卡死了」 */
    static volatile long overlayFrameAt = 0L;

    private static final int OV_IDLE = 0, OV_WALK = 1, OV_HOP = 2, OV_DRAG = 3, OV_REPLY = 4;
    private int ovState = OV_IDLE;
    private int ovDir = 1;                 // 1 向右 -1 向左
    private long ovNextAt;                 // 下次决定干什么的时间
    private long ovStateAt;                // 本次状态开始时间
    private float ovWalkAcc;               // 不足 1px 的位移先攒着
    private float ovBob, ovLift, ovLean;   // 走动上下起伏 / 被拎起来的高度 / 侧倾角度
    private long ovTapAt;                  // 上一次摸它的时间（判断连点两下）
    private boolean ovDragging;
    private String ovSay;                  // 头顶气泡台词（点它时说一句）
    private long ovSayAt, ovSayDur;
    private static final String[] OV_LINES = {
            "戳我干嘛～", "摸摸头", "再戳就飞啦", "我在这儿呢", "叫我吗？", "嘿嘿", "好舒服呀"
    };
    private float ovSpeedPx() {            // 慢 60dp/s · 中 94dp/s · 快 130dp/s
        float dps = walkSpeed == 0 ? 60f : (walkSpeed == 1 ? 94f : 130f);
        return dps * getResources().getDisplayMetrics().density;
    }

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
                // 我的P7 定制页：落在色盘/滑杆上直接进入拖动，松手再落盘保存
                p7Drag = 0;
                if (p7Open && !p7Back.contains(e.getX(), e.getY())) {
                    if (p7WheelBox.contains(e.getX(), e.getY())) { p7Drag = 1; p7DragApply(e.getX(), e.getY()); }
                    else if (p7SliderHue.contains(e.getX(), e.getY())) { p7Drag = 2; p7DragApply(e.getX(), e.getY()); }
                    else if (p7SliderVal.contains(e.getX(), e.getY())) { p7Drag = 3; p7DragApply(e.getX(), e.getY()); }
                }
                // 歌词没锁住时：按住歌词那一块就能直接上下拖
                lyricDrag = false;
                lyricDragMoved = false;
                if (!overlayMode && !narrow && !bgMenuOpen && !tunerOpen && !p7Open && !pickerOpen
                        && lyricOn && !lyricLock && !inWideClock(e.getX(), e.getY())
                        && inLyricBox(e.getX(), e.getY())) {
                    lyricDrag = true;
                    lyricGrabY = e.getY();
                    lyricGrabShift = lyricShift;
                    lyricGrabX = e.getX();
                    lyricGrabShiftX = lyricShiftX;
                    return true;
                }
                // 设置页：落点若在滑块上，直接开始拖动（边拖边生效）
                setRow = -1;
                setScrollDrag = false;
                setScrollMoved = false;
                pickerDragRow = -1;
                pickerDragging = false;
                // 检查更新弹窗开着：落点在「更新说明」区就开始上下滑（说明太长不截断，滑着看）
                updScrollDrag = false;
                updScrollMoved = false;
                if (bgMenuOpen && bgPage == PG_SETTINGS && updDialog
                        && Updater.state == Updater.ST_HAS_UPDATE && updScrollMax > 0f
                        && updNotesRect.contains(e.getX(), e.getY())) {
                    updScrollDrag = true;
                    updScrollGrabY = e.getY();
                    updScrollGrab = updScroll;
                    return true;
                }
                if (bgMenuOpen && !narrow && bgPage == PG_PETS) {
                    for (int g = 0; g < 3; g++) {
                        if (pickerScrollMax[g] > 0f && e.getY() >= pickerRowTop[g] && e.getY() <= pickerRowBottom[g]) {
                            pickerDragRow = g;
                            pickerDragX = e.getX();
                            pickerDragY = e.getY();
                            pickerDragStartScroll = pickerScrollX[g];
                            break;
                        }
                    }
                }
                if (bgMenuOpen && bgPage == PG_SETTINGS && !narrow && !updDialog) {
                    int row = setRowAt(e.getX(), e.getY());
                    if (row > 0) {
                        setRow = row;
                        applySetPointer(row, e.getX());
                        invalidate();
                    } else if (e.getY() > setContentTop && e.getY() < setContentBottom
                            && setMaxScroll > 0f) {
                        // 落点在内容区但没压到滑块：开始上下拖看装不下的行
                        setScrollDrag = true;
                        setScrollGrabY = e.getY();
                        setScrollGrab = setScroll;
                    }
                }
                return true;
            case MotionEvent.ACTION_MOVE:
                if (p7Open && p7Drag != 0) {
                    p7DragApply(e.getX(), e.getY());
                    return true;
                }
                if (pickerDragRow >= 0) {
                    float pdx = e.getX() - pickerDragX;
                    float pdy = e.getY() - pickerDragY;
                    // 必须明显是横向滑动（>16dp 且横向位移大于纵向）才算滑行：
                    // 车机触摸按下时手抖一下不能把点击吞掉，否则「加我的萌宠」点了没反应
                    if (!pickerDragging && Math.abs(pdx) > dp(16f) && Math.abs(pdx) > Math.abs(pdy)) {
                        pickerDragging = true;
                    }
                    if (pickerDragging) {
                        int pg = pickerDragRow;
                        pickerScrollX[pg] = Math.max(0f,
                                Math.min(pickerScrollMax[pg], pickerDragStartScroll - pdx));
                        invalidate();
                        return true;
                    }
                    // 还没真正滑起来：不吞事件，留到 UP 时按点击处理
                    return true;
                }
                if (lyricDrag) {
                    float ldx = e.getX() - lyricGrabX;
                    float ldy = e.getY() - lyricGrabY;
                    if (!lyricDragMoved && Math.hypot(ldx, ldy) <= dp(12f)) return true;
                    lyricDragMoved = true;
                    float dy = ldy / Math.max(1f, vh);
                    lyricShift = Math.max(lyricMinShift(), Math.min(lyricMaxShift(), lyricGrabShift + dy));
                    // 左右也能拖：整屏范围内自由挪，两边各留 3.5% 不出界
                    float bw2 = lyricBoxW > 0f ? lyricBoxW : vw * 0.44f;
                    float dx2 = ldx / Math.max(1f, vw);
                    lyricShiftX = clamp(lyricGrabShiftX + dx2, lyricMinShiftX(bw2), lyricMaxShiftX(bw2));
                    invalidate();
                    return true;
                }
                if (updScrollDrag) {
                    // 只有真正滑动过才吞点击：车机触摸按下会有几像素抖动，不能拿位移直接判成滑动
                    if (!updScrollMoved && Math.abs(e.getY() - updScrollGrabY) > dp(10f)) {
                        updScrollMoved = true;
                    }
                    if (updScrollMoved) {
                        float ns = updScrollGrab - (e.getY() - updScrollGrabY);
                        updScroll = Math.max(0f, Math.min(updScrollMax, ns));
                        invalidate();
                    }
                    return true;
                }
                if (setRow > 0 && bgMenuOpen && bgPage == PG_SETTINGS) {
                    applySetPointer(setRow, e.getX());
                    invalidate();
                    return true;
                }
                if (setScrollDrag && bgMenuOpen && bgPage == PG_SETTINGS) {
                    // 只有真正滚动过才吞点击：车机触摸按下会有几像素抖动，不能拿位移直接判成滑动
                    if (!setScrollMoved && Math.abs(e.getY() - setScrollGrabY) > dp(12f)) {
                        setScrollMoved = true;
                    }
                    if (setScrollMoved) {
                        float ns = setScrollGrab - (e.getY() - setScrollGrabY);
                        setScroll = Math.max(0f, Math.min(setMaxScroll, ns));
                        invalidate();
                    }
                    return true;
                }
                if (overlayMode && dragListener != null) {
                    float rdx = e.getRawX() - lastRawX;
                    float rdy = e.getRawY() - lastRawY;
                    lastRawX = e.getRawX();
                    lastRawY = e.getRawY();
                    if (Math.abs(rdx) > 0.01f || Math.abs(rdy) > 0.01f) {
                        if (Math.hypot(rdx, rdy) > dp(2f)) { ovDragging = true; ovState = OV_DRAG; }
                        dragListener.onDrag(rdx, rdy);
                    }
                }
                return true;
            case MotionEvent.ACTION_UP:
                float dur = SystemClock.uptimeMillis() - downAt;
                if (p7Open && p7Drag != 0) {
                    p7Drag = 0;
                    saveP7();
                    invalidate();
                    return true;
                }
                // 悬浮拖动时窗口跟着手指走，View 内的 x/y 几乎不变，
                // 所以必须先记下「这轮到底拖没拖」，再清标志；拖过就绝不能当成点了一下
                boolean wasOverlayDrag = overlayMode && (ovDragging || ovState == OV_DRAG);
                if (overlayMode) ovDragging = false;
                if (lyricDrag) {
                    lyricDrag = false;
                    boolean wasTap = !lyricDragMoved && dur < 500;
                    lyricDragMoved = false;
                    if (wasTap) {
                        // 解锁状态下按住歌词没动 = 点了一下：连点两下可以把歌词重新锁上
                        long tn0 = SystemClock.uptimeMillis();
                        if (lyricTapAt > 0L && tn0 - lyricTapAt < 480L
                                && Math.hypot(e.getX() - lyricTapX, e.getY() - lyricTapY) < dp(80)) {
                            lyricTapAt = 0L;
                            lyricLock = true;
                            lyricDrag = false;
                            if (prefs != null) prefs.edit().putBoolean("set_lyric_lock", true).apply();
                            lyricHint = "歌词已锁定";
                            lyricHintAt = tn0;
                        } else {
                            lyricTapAt = tn0;
                            lyricTapX = e.getX();
                            lyricTapY = e.getY();
                        }
                        invalidate();
                        return true;
                    }
                    // 松手就把歌词新位置记住，重启也在那儿
                    if (prefs != null) prefs.edit().putFloat("set_lyric_shift", lyricShift).putFloat("set_lyric_sx", lyricShiftX).apply();
                    invalidate();
                    return true;
                }
                // 双击歌词那一块：直接切换「锁定 / 可拖动」（不用再进设置页）
                if (!overlayMode && !narrow && !bgMenuOpen && !tunerOpen && !p7Open && !pickerOpen && lyricOn
                        && dur < 600
                        && Math.hypot(e.getX() - downX, e.getY() - downY) < dp(20)
                        && !inWideClock(e.getX(), e.getY())
                        && inLyricBox(e.getX(), e.getY())) {
                    long tn0 = SystemClock.uptimeMillis();
                    if (lyricTapAt > 0L && tn0 - lyricTapAt < 420L
                            && Math.hypot(e.getX() - lyricTapX, e.getY() - lyricTapY) < dp(60)) {
                        lyricTapAt = 0L;
                        lyricLock = !lyricLock;
                        lyricDrag = false;
                        if (prefs != null) prefs.edit().putBoolean("set_lyric_lock", lyricLock).apply();
                        lyricHint = lyricLock ? "歌词已锁定" : "歌词可拖动";
                        lyricHintAt = tn0;
                        invalidate();
                        return true;
                    }
                    lyricTapAt = tn0;
                    lyricTapX = e.getX();
                    lyricTapY = e.getY();
                    invalidate();
                    return true;
                }
                if (setRow > 0 && bgMenuOpen && bgPage == PG_SETTINGS) {
                    // 松手：面板恢复不透明，浮动预览收起，并把这次调的值落盘
                    int wasRow = setRow;
                    setRow = -1;
                    saveSettings();
                    // 调的是「后台悬浮萌宠调节大小」：让悬浮窗按新尺寸重挂（壁纸模式下也在用同一个窗口）
                    if (wasRow == 5 && bgHost != null) bgHost.refreshFloatOverlay();
                    invalidate();
                    return true;
                }
                if (setScrollDrag) {
                    setScrollDrag = false;
                    // 真正滚动过才吞点击；只是按下时手抖一下不算，照样交给 handleBgTap
                    if (setScrollMoved) {
                        setScrollMoved = false;
                        invalidate();
                        return true;
                    }
                }
                if (updScrollDrag) {
                    updScrollDrag = false;
                    // 真滑过就吞掉这次点击；只是按下时手抖，照样交给弹窗按钮判定
                    if (updScrollMoved) {
                        updScrollMoved = false;
                        invalidate();
                        return true;
                    }
                }
                if (bgMenuOpen && bgPage == PG_PETS) {
                    boolean pDragged = pickerDragging;
                    pickerDragRow = -1;
                    pickerDragging = false;
                    if (!pDragged) handleBgTap(e.getX(), e.getY());
                    return true;
                }
                if (bgMenuOpen) {
                    handleBgTap(e.getX(), e.getY());
                    return true;
                }
                if (p7Open) {
                    handleP7Tap(e.getX(), e.getY());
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
                if (!wasOverlayDrag && Math.hypot(e.getX() - downX, e.getY() - downY) < dp(40)) {
                    if (dur >= 900) {
                        if (!overlayMode && !narrow && inWideClock(downX, downY)) {
                            // 长按时间/日期那一块：打开时间/日期调节面板（跟着位置走）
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
            case MotionEvent.ACTION_CANCEL:
                // 手指被系统收回：把歌词拖动收尾，别让它卡在拖动状态
                if (lyricDrag) {
                    lyricDrag = false;
                    lyricDragMoved = false;
                    if (prefs != null) prefs.edit().putFloat("set_lyric_shift", lyricShift).putFloat("set_lyric_sx", lyricShiftX).apply();
                }
                setRow = -1;
                setScrollDrag = false;
                setScrollMoved = false;
                updScrollDrag = false;
                updScrollMoved = false;
                pickerDragRow = -1;
                pickerDragging = false;
                // 悬浮拖动被系统收回（来电话 / 切窗口）：同样要清掉拎起标志并落回地面，
                // 否则会一直悬空卡在 OV_DRAG，之后再也不散步
                if (overlayMode) {
                    ovDragging = false;
                    if (ovState == OV_DRAG) {
                        ovState = OV_IDLE;
                        ovStateAt = SystemClock.uptimeMillis();
                        ovNextAt = ovStateAt + 700L;
                    }
                }
                invalidate();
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
        // 悬浮时被摸：立刻站住回应，连点两下会蹦得更高
        if (overlayMode) {
            boolean twice = ovTapAt > 0L && now - ovTapAt < 420L;
            ovTapAt = now;
            hopDur = twice ? 900L : 620L;
            if (twice) burstHearts(clamp(x, dp(24), vw - dp(24)), y, 8);
            sayBubble(twice ? "再戳就飞起来啦" : OV_LINES[rnd.nextInt(OV_LINES.length)], twice ? 1900L : 1600L);
            ovState = OV_REPLY;
            ovStateAt = now;
            ovWalkAcc = 0f;
            ovBob = 0f;
            ovDragging = false;
            overlayWalking = false;
            if (walkPass || walkLoaderOn) walkReset();   // 被摸就站住回应，走路帧先收起来
        }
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
        // 律动灯条：开关开着就确保音频采集在跑（有权限才启动，内部限流）
        if (!overlayMode && now - lbCheckAt > 400L) {
            lbCheckAt = now;
            try { AudioBeat.ensure(getContext(), lbOn); } catch (Throwable ignore) { }
        }
        float dt = firstFrame ? 0.016f : Math.min(0.05f, (now - lastDraw) / 1000f);
        lastDraw = now;
        firstFrame = false;
        float t = (now - bornAt) / 1000f;

        update(dt);
        drawScene(c, t);
        if (overlayMode) overlayFrameAt = now;   // 心跳：给悬浮服务判断这边有没有卡死

        // 续帧：无条件排下一帧，绝不用「时间差 >= 间隔」来判。
        // 老版本就是这里出了事：某一帧实测间隔差 1ms 没达标就不排下一帧，链条当场断掉，
        // 表现就是「点一下动一下，不点就定住」。
        if (isAttachedToWindow() && screenOn) {
            try {
                postInvalidateOnAnimation();
            } catch (Throwable ignore) {
                postInvalidateDelayed(16);
            }
        }
        // 不在窗口 / 熄屏：不排下一帧（以前排 120ms 等于熄屏后还 8fps 全量重绘）。
        // 唤醒靠 onAttachedToWindow() 和 ACTION_SCREEN_ON 里的 invalidate()。
    }

    /* 字体只造一次：早先每个绘制函数每帧都 Typeface.create 一遍，几十次/帧，车机上就是掉帧元凶 */
    private static Typeface tfBlackV, tfMedV, tfNormV;
    private static Typeface tfBlack() {
        if (tfBlackV == null) tfBlackV = Typeface.create("sans-serif-black", Typeface.BOLD);
        return tfBlackV;
    }
    private static Typeface tfMed() {
        if (tfMedV == null) tfMedV = Typeface.create("sans-serif-medium", Typeface.BOLD);
        return tfMedV;
    }
    private static Typeface tfNorm() {
        if (tfNormV == null) tfNormV = Typeface.create("sans-serif", Typeface.NORMAL);
        return tfNormV;
    }
    /** 非致命异常记到 crash.log，用户可以在上传页点「看日志」念给我 */
    private void softError(String where, Throwable e) {
        CrashLog.write(getContext(), "SOFT@" + where, e);
    }

    private void update(float dt) {
        updateOverlayWalk(dt);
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

    /**
     * 悬浮模式的行为：站着 → 隔几秒自己走一段（慢/中/快）→ 偶尔蹦一下；
     * 被摸一下会停下回应，被拎起来就先不走了。
     * 位移交给 Service 平移窗口，这里只算「这一帧该走多少」。
     */
    private void updateOverlayWalk(float dt) {
        if (!overlayMode || walkListener == null || !walkOn) {
            overlayWalking = false;
            ovBob = 0f;
            ovLift += (0f - ovLift) * Math.min(1f, dt * 8f);
            if (walkPass || walkLoaderOn) walkReset();
            return;
        }
        overlayWalking = (ovState == OV_WALK);
        // 保底：发呆的下一拍时间被异常写坏（或休眠回来时间跳变）时，别一直杵着不动
        if (ovState == OV_IDLE && ovNextAt != 0L && now - ovNextAt > 3500L) {
            ovNextAt = now + 500L;
        }
        // 被拎起来：整只往上提一截，脚离地；松手慢慢落回去（悬浮窗里要按头顶余量来，提太高会被裁掉）
        float room = Math.max(0f, groundY - bh - dp(2));
        float liftTarget = ovDragging ? Math.min(bh * 0.34f, room * 0.85f) : 0f;
        ovLift += (liftTarget - ovLift) * Math.min(1f, dt * (ovDragging ? 14f : 7f));

        if (ovDragging) {
            ovState = OV_DRAG;
            ovLean = 0f;
            if (walkPass || walkLoaderOn) walkReset();
            return;
        }
        if (ovState == OV_DRAG) {          // 刚松手
            ovState = OV_IDLE;
            ovStateAt = now;
            ovNextAt = now + 900;
        }

        switch (ovState) {
            case OV_WALK: {
                boolean sprite = walkSpritePet();      // 噜噜：播侧身走路帧，起伏和重心变化都在帧里
                if (sprite) {
                    ovBob = 0f;
                    ovLean = 0f;
                } else {
                    ovBob = -Math.abs((float) Math.sin((now - ovStateAt) / 420f)) * bh * 0.022f;
                    ovLean = ovDir * 2.4f;
                }
                // 噜噜的脚步节奏跟位移对上：每帧往前挪 WALK_STEP_BH 个身高，按帧间隔折算成每秒多少像素
                float spd = sprite ? (bh * WALK_STEP_BH * 1000f / Math.max(30L, walkFrameMs())) : ovSpeedPx();
                ovWalkAcc += spd * dt * ovDir;
                if (Math.abs(ovWalkAcc) >= 1f) {
                    float step = Math.round(ovWalkAcc);
                    ovWalkAcc -= step;
                    boolean ok = false;
                    try {
                        ok = walkListener.onWalkBy(step);
                    } catch (Throwable ignore) {
                    }
                    if (!ok) {                  // 撞到 dock 或屏边：掉头歇一下再走
                        ovDir = -ovDir;
                        ovState = OV_IDLE;
                        ovStateAt = now;
                        ovNextAt = now + 1400;
                        ovWalkAcc = 0f;
                        ovBob = 0f;
                        ovLean = 0f;
                        overlayWalking = false;
                        if (walkPass || walkLoaderOn) walkReset();
                    }
                }
                // 噜噜：走满一整轮（60 帧）就停，切回正面立绘；歇 10 秒再走下一段
                long dur = sprite ? walkFrameMs() * walkSessionFrames() : 6000L;
                if (ovState == OV_WALK && now - ovStateAt > dur) {   // 走够了歇着
                    ovState = OV_IDLE;
                    ovStateAt = now;
                    ovNextAt = now + (sprite ? 10000L : 1800 + rnd.nextInt(2600));
                    ovBob = 0f;
                    ovLean = 0f;
                    if (walkPass || walkLoaderOn) walkReset();
                }
                break;
            }
            case OV_REPLY: {
                ovLean = (float) Math.sin((now - ovStateAt) / 220f) * 3.0f;
                ovBob = 0f;
                if (now - ovStateAt > 1600L) {
                    ovState = OV_IDLE;
                    ovStateAt = now;
                    ovNextAt = now + 800;
                }
                break;
            }
            case OV_HOP: {
                ovLean = 0f;
                ovBob = 0f;
                if (now - ovStateAt > 700L) {
                    ovState = OV_IDLE;
                    ovStateAt = now;
                    ovNextAt = now + 1200 + rnd.nextInt(2000);
                }
                break;
            }
            default: {                     // 站着发呆，到点再决定
                ovBob = (float) Math.sin(now / 520f) * bh * 0.004f;
                ovLean = 0f;
                if (ovNextAt == 0L) ovNextAt = now + 1500 + rnd.nextInt(2000);
                if (now >= ovNextAt) {
                    int dice = rnd.nextInt(100);
                    ovStateAt = now;
                    if (dice < 74) {
                        ovState = OV_WALK;
                        if (rnd.nextInt(100) < 22) ovDir = -ovDir;   // 偶尔换个方向
                        ovWalkAcc = 0f;
                        if (walkSpritePet()) walkStartPass();        // 噜噜：从头播侧身走路帧（朝右，往左走时镜像）
                    } else if (dice < 88) {
                        ovState = OV_HOP;
                        tapperHop();
                    } else {
                        ovState = OV_IDLE;
                        ovNextAt = now + 1200 + rnd.nextInt(2400);
                    }
                }
            }
        }
    }

    /** 让它说一句话：头顶冒个气泡，淡入淡出 */
    private void sayBubble(String s, long ms) {
        now = SystemClock.uptimeMillis();
        ovSay = s;
        ovSayAt = now;
        ovSayDur = ms;
    }

    /** 气泡：白底深字，悬浮时钉在窗口顶部，整屏时浮在头顶 */
    private void drawSayBubble(Canvas c, float hop) {
        if (ovSay == null || ovSay.length() == 0) return;
        long el = now - ovSayAt;
        if (el < 0L || el > ovSayDur) { ovSay = null; return; }
        float a;
        if (el < 180L) a = el / 180f;
        else if (el > ovSayDur - 300L) a = (ovSayDur - el) / 300f;
        else a = 1f;
        a = clamp(a, 0f, 1f);

        float base = overlayMode ? vh * 0.082f : vh * 0.030f;   // 悬浮窗小，字也要跟着小
        tmpPaint.setTypeface(tfNorm());
        tmpPaint.setTextAlign(Paint.Align.CENTER);
        tmpPaint.setTextSize(base);
        float maxW = vw * 0.94f;
        while (tmpPaint.measureText(ovSay) > maxW - vh * 0.10f && base > vh * 0.02f) {
            base -= vh * 0.004f;
            tmpPaint.setTextSize(base);
        }
        float tw = tmpPaint.measureText(ovSay);
        float padX = base * 0.55f, padY = base * 0.45f;
        float w = tw + padX * 2f, h = base + padY * 2f;
        float bx = clamp(cx, w * 0.5f + dp(3), vw - w * 0.5f - dp(3));
        float bottom = overlayMode ? (h + dp(2)) : (groundY - hop - bh * 0.96f);
        bottom = Math.max(bottom, h + dp(2));
        RectF rr = new RectF(bx - w * 0.5f, bottom - h, bx + w * 0.5f, bottom);

        int alpha = (int) (a * 235f);
        tmpPaint.setStyle(Paint.Style.FILL);
        tmpPaint.setShader(null);
        tmpPaint.setColor((alpha << 24) | 0x00FFFFFF);
        float rad = h * 0.42f;
        c.drawRoundRect(rr, rad, rad, tmpPaint);
        // 小尖角指向宠物
        Path tail = new Path();
        tail.moveTo(bx - base * 0.30f, bottom - dp(1));
        tail.lineTo(bx, bottom + base * 0.55f);
        tail.lineTo(bx + base * 0.30f, bottom - dp(1));
        tail.close();
        c.drawPath(tail, tmpPaint);

        tmpPaint.setColor(((int) (a * 255f) << 24) | 0x002B2440);
        c.drawText(ovSay, bx, bottom - h * 0.5f + base * 0.36f, tmpPaint);
        tmpPaint.setShader(null);
    }

    /** 悬浮时被点一下 / 自己高兴蹦一下：走蹦跳那不做网格拉伸，直接用位移 */
    private void tapperHop() {
        hopStart = now;
        hopDur = 620L;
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
        boolean custVideo = customBg && custIdx >= 0 && custIdx < customCount() && custIdx < custType.length && custType[custIdx] == 0;
        boolean custPic = customBg && !videoBg && custImage != null && !custImage.isRecycled();
        if (!overlayMode && !narrow && (videoBg || custVideo || custPic)) {
            if (custPic) drawCover(c, custImage);
            drawLightBars(c, t);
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
            drawWeather(c);
            drawLightBars(c, t);
        }

        float hop = 0f, squash = 0f;
        long he = now - hopStart;
        if (he < hopDur) {
            float u = he / (float) hopDur;
            hop = (float) Math.sin(Math.PI * u) * bh * 0.075f;
            squash = 0.022f * (float) Math.cos(Math.PI * u);
        }
        // 悬浮散步：走路时的上下起伏、被拎起来的高度都折进 hop 里一起抬升
        if (overlayMode) {
            hop = hop - ovBob + ovLift;
            // 悬浮窗只有宠物那么高，抬过余量就会被窗口顶边裁掉（头顶缺一块），这里按实际余量夹住
            float room = groundY - bh - dp(2);
            if (room > 0f && hop > room) hop = room;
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

        // P7 定制面板打开时，背景里的主宠物不再画出来，面板只保留右侧那一只预览机器人
        if (!p7Open) {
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

        // 噜噜悬浮散步：画侧身走路帧（脚底贴地、左右居中，脚底锚点跟正面立绘一致），停下就回正面立绘
        Bitmap walkFr = walkFrame();
        if (walkFr != null && !walkFr.isRecycled()) {
            float ws = bh / (float) walkFr.getHeight();        // 帧高 640 ≈ 站立身高 → 画成 bh，和正面立绘一样大
            float wdw = walkFr.getWidth() * ws;
            c.save();
            c.translate(cx, groundY - hop);
            if (ovDir < 0) c.scale(-1f, 1f);                   // 往左走：水平镜像（帧本身朝右）
            walkDst.set(-wdw * 0.5f, -bh, wdw * 0.5f, 0f);
            c.drawBitmap(walkFr, null, walkDst, petPaint);
            c.restore();
            drawParts(c);
        } else {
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
            if (overlayMode && Math.abs(ovLean) > 0.05f) c.rotate(ovLean, 0f, -bh * 0.08f);
            boolean isP7 = (petIdx == P7_ID);
            boolean p7Tint = isP7 && p7PresetIndex() < 0;   // 预设色贴图不套滤镜，自定义调色才换色
            if (p7Tint) { if (p7Cf == null) p7UpdateFilter(); petPaint.setColorFilter(p7Cf); }
            c.drawBitmapMesh(pet, MX, MY, verts, 0, null, 0, petPaint);
            if (isP7) {
                petPaint.setColorFilter(null);
                if (p7Tint) {
                    // 自定义调色：高光层 + 眼睛/侧灯带原色层，叠在同一套网格上
                    if (p7Hi != null && !p7Hi.isRecycled()) c.drawBitmapMesh(p7Hi, MX, MY, verts, 0, null, 0, petPaint);
                    if (p7Lights != null && !p7Lights.isRecycled()) c.drawBitmapMesh(p7Lights, MX, MY, verts, 0, null, 0, petPaint);
                } else if (p7Glow != null && !p7Glow.isRecycled()) {
                    c.drawBitmapMesh(p7Glow, MX, MY, verts, 0, null, 0, petPaint);
                }
            }

            // 眨眼：闭眼贴片走同一套网格顶点，和身体完全同步，不会穿模（只有小柿子有闭眼贴图）
            float ba = (!isMy(petIdx) && petIdx < PET_RES.length && PET_RES[petIdx] == R.drawable.pet) ? blinkAlpha() : 0f;
            if (ba > 0.01f) {
                petPaint.setAlpha((int) (255 * clamp(ba, 0f, 1f)));
                c.drawBitmapMesh(eye, MX, MY, verts, 0, null, 0, petPaint);
                petPaint.setAlpha(255);
            }
            c.restore();
            drawParts(c);
        }
        }
        }
        if (overlayMode) drawSayBubble(c, hop);
        if (!overlayMode) {
            drawClock(c);
            drawLyrics(c);

            tmpPaint.setShader(vignetteGrad);
            c.drawRect(0, 0, vw, vh, tmpPaint);

            // 左下角换宠按钮已取消：双击左上角时间呼出自定义菜单
            if (pickerOpen && !narrow) drawPicker(c);
            if (bgMenuOpen) drawBgMenu(c);
            if (tunerOpen && !narrow) drawTuner(c);
            if (p7Open && !narrow) drawP7Panel(c);
        }
    }

    /* ---------------- 换宠按钮 + 选择面板 ---------------- */

    /* ---------------- 歌词：右上角 5 行居中 ---------------- */

    private String netKey = "";
    private java.util.List<Lrc.Line> lyricLines = null;
    private java.util.List<Lrc.Line> netLines = null;
    private String lyricRawKey = "";
    private int lyricIdx = -1;

    /**
     * 歌词：右上角 5 行居中。
     * 词源顺序：① 车机 XuiService 直接给的 LRC（无需权限、自带时间轴）
     *           ② 车机没报词 → 按歌名联网找一份（老路）
     *           ③ 车机 binder 完全不通 → 旧的通知使用权通道兜底
     */
    private void drawLyrics(Canvas c) {
        if (narrow || overlayMode) return;
        if (!lyricOn) { resetLyric(); return; }   // 设置里关掉歌词就整块不画

        String title = XuiMedia.title();
        String artist = XuiMedia.artist();
        String raw = XuiMedia.lrc();
        long pos = XuiMedia.positionMs();

        if (!XuiMedia.ok() || title.length() == 0) {
            // 退到旧通道（只有给了通知使用权才有数据）
            if (MediaWatcher.title().length() > 0) {
                title = MediaWatcher.title();
                artist = MediaWatcher.artist();
                pos = MediaWatcher.positionMs();
                raw = "";
            }
        }
        if (title.length() == 0) { resetLyric(); return; }

        if (raw.length() > 0) {
            String k = title + "|" + artist + "|" + raw.length() + "|" + raw.hashCode();
            if (!k.equals(lyricRawKey) || lyricLines == null) {
                lyricRawKey = k;
                lyricLines = Lrc.parse(raw);
                lyricIdx = -1;
            }
        } else {
            // 车机没报歌词：按歌名上网找（30 秒才允许重试一次，不会一直刷）
            String k = title + "|" + artist;
            if (!k.equals(netKey)) {
                netKey = k;
                netLines = null;
                lyricIdx = -1;
                LyricsRepo.request(title, artist);
            }
            java.util.List<LyricsRepo.Line> got = LyricsRepo.get(title, artist);
            if (got != null && !got.isEmpty()) {
                if (netLines == null || netLines.size() != got.size()) {
                    netLines = new java.util.ArrayList<Lrc.Line>(got.size());
                    for (int i = 0; i < got.size(); i++) {
                        LyricsRepo.Line l = got.get(i);
                        netLines.add(new Lrc.Line(l.ms, l.text));
                    }
                }
            } else {
                netLines = null;
            }
            lyricLines = netLines;
        }

        java.util.List<Lrc.Line> ls = lyricLines;
        if (ls == null || ls.size() < 2) return;

        int idx = Lrc.pick(ls, pos, lyricIdx);
        if (idx < 0) idx = 0;      // 前奏还没到第一句：先亮第一句，别让歌词区空着
        lyricIdx = idx;

        // 位置全部按固定栏位算：句子长短只影响自身缩放，不动整块的位置
        float gapY = vh * 0.065f * lyricK;
        float sizeMid = vh * 0.046f * lyricK;
        float sizeNear = vh * 0.038f * lyricK;
        float sizeFar = vh * 0.033f * lyricK;
        tmpPaint.setShader(null);
        tmpPaint.setStyle(Paint.Style.FILL);
        tmpPaint.setTextAlign(Paint.Align.CENTER);
        tmpPaint.setTypeface(fontFor(fontIdx));
        // 框宽按当前 5 句里最宽那句的实际字宽收紧（左右只留一点内边距），不再固定占 44% 屏宽
        float widest = 0f;
        for (int dq = -2; dq <= 2; dq++) {
            int iq = idx + dq;
            if (iq < 0 || iq >= ls.size()) continue;
            float szq = dq == 0 ? sizeMid : (Math.abs(dq) == 1 ? sizeNear : sizeFar);
            tmpPaint.setTextSize(szq);
            widest = Math.max(widest, tmpPaint.measureText(ls.get(iq).text));
        }
        float boxW = Math.max(vw * 0.16f, Math.min(vw * 0.46f, widest + dp(34)));
        lyricBoxW = boxW;
        float cx = vw * 0.925f - boxW * 0.5f + vw * lyricShiftX;
        float cxMin = vw * 0.035f + boxW * 0.5f;
        float cxMax = vw * 0.965f - boxW * 0.5f;
        if (cxMax < cxMin) cx = vw * 0.5f;
        else cx = clamp(cx, cxMin, cxMax);
        float midY = lyricMidY(gapY, sizeFar);
        int singCol = LYRIC_COLORS[Math.max(0, Math.min(LYRIC_COLORS.length - 1, lyricColorIdx))];
        for (int d = -2; d <= 2; d++) {
            int i = idx + d;
            if (i < 0 || i >= ls.size()) continue;
            float sz = d == 0 ? sizeMid : (Math.abs(d) == 1 ? sizeNear : sizeFar);
            int col = d == 0 ? singCol : (Math.abs(d) == 1 ? 0x88FFFFFF : 0x55FFFFFF);
            drawLyricLine(c, ls.get(i).text, cx, midY + d * gapY, sz, col, boxW);
        }
        if (!lyricLock) drawLyricFrame(c, cx, midY, boxW, gapY, sizeFar);   // 解锁时给一圈可拖的虚线框
        // 双击切换锁定后的一秒半提示，不常驻
        if (lyricHintAt > 0L) {
            long el2 = SystemClock.uptimeMillis() - lyricHintAt;
            if (el2 < 1600L) {
                tmpPaint.setTypeface(tfMed());
                tmpPaint.setTextAlign(Paint.Align.CENTER);
                tmpPaint.setTextSize(vh * 0.019f);
                tmpPaint.setColor(0xE6FFFFFF);
                c.drawText(lyricHint, cx, midY - lyricHalfH(gapY, sizeFar) - dp(28f), tmpPaint);
            } else {
                lyricHintAt = 0L;
            }
        }
        tmpPaint.setTextAlign(Paint.Align.LEFT);
    }

    /** 歌词整块中心的默认 y（右上角那一栏） */
    private float lyricDefY() {
        return safeTop + vh * 0.275f;
    }

    /** 歌词块（五行）的大致半高 */
    private float lyricHalfH(float gapY, float sizeFar) {
        return 2f * gapY + sizeFar * 0.75f;
    }

    /** 加上用户拖出来的偏移后，实际画在哪：上下都留边，别跑出屏幕 */
    private float lyricMidY(float gapY, float sizeFar) {
        float def = lyricDefY();
        float half = lyricHalfH(gapY, sizeFar);
        float yMin = safeTop + half + vh * 0.015f;
        float yMax = vh - half - vh * 0.030f;
        if (yMax < yMin) yMax = yMin;
        return clamp(def + vh * lyricShift, yMin, yMax);
    }

    /** 拖动时允许的偏移范围（占屏高的比例） */
    private float lyricMinShift() {
        float gapY = vh * 0.065f * lyricK, sizeFar = vh * 0.033f * lyricK;
        float half = lyricHalfH(gapY, sizeFar);
        return (safeTop + half + vh * 0.015f - lyricDefY()) / Math.max(1f, vh);
    }

    private float lyricMaxShift() {
        float gapY = vh * 0.065f * lyricK, sizeFar = vh * 0.033f * lyricK;
        float half = lyricHalfH(gapY, sizeFar);
        float lo = lyricMinShift();
        float hi = (vh - half - vh * 0.030f - lyricDefY()) / Math.max(1f, vh);
        return Math.max(lo, hi);
    }

    /** 歌词外的淡紫虚线框 + 上下箭头：告诉用户现在可以整块上下拖 */
    private void drawLyricFrame(Canvas c, float cx, float midY, float boxW, float gapY, float sizeFar) {
        float half = lyricHalfH(gapY, sizeFar);
        RectF r = new RectF(cx - boxW * 0.5f - dp(12), midY - half - dp(7),
                cx + boxW * 0.5f + dp(12), midY + half + dp(7));
        tmpPaint.setShader(null);
        tmpPaint.setStyle(Paint.Style.STROKE);
        tmpPaint.setStrokeWidth(dp(lyricDrag ? 2.6f : 1.6f));
        tmpPaint.setColor(lyricDrag ? 0xE6B79CFF : 0x59B79CFF);
        c.drawRoundRect(r, dp(16), dp(16), tmpPaint);

        float aw = dp(9), ah = dp(7), ax = r.centerX();
        tmpPaint.setStrokeWidth(dp(2.2f));
        tmpPaint.setStrokeCap(Paint.Cap.ROUND);
        tmpPaint.setColor(lyricDrag ? 0xE6B79CFF : 0x8CB79CFF);
        float upY = r.top - dp(5), dnY = r.bottom + dp(5);
        c.drawLine(ax, upY, ax, upY - ah, tmpPaint);
        c.drawLine(ax, upY - ah, ax - aw * 0.5f, upY - ah + ah * 0.55f, tmpPaint);
        c.drawLine(ax, upY - ah, ax + aw * 0.5f, upY - ah + ah * 0.55f, tmpPaint);
        c.drawLine(ax, dnY, ax, dnY + ah, tmpPaint);
        c.drawLine(ax, dnY + ah, ax - aw * 0.5f, dnY + ah - ah * 0.55f, tmpPaint);
        c.drawLine(ax, dnY + ah, ax + aw * 0.5f, dnY + ah - ah * 0.55f, tmpPaint);
        tmpPaint.setStrokeCap(Paint.Cap.BUTT);
        tmpPaint.setStyle(Paint.Style.FILL);
    }

    /** 手指按在歌词那块上了吗（只用来起拖，不抢面板的点击） */
    private boolean inLyricBox(float x, float y) {
        float gapY = vh * 0.065f * lyricK, sizeFar = vh * 0.033f * lyricK;
        float boxW = lyricBoxW > 0f ? lyricBoxW : vw * 0.44f;
        float cx = vw * 0.925f - boxW * 0.5f + vw * lyricShiftX;
        float cxMin0 = vw * 0.035f + boxW * 0.5f, cxMax0 = vw * 0.965f - boxW * 0.5f;
        if (cxMax0 < cxMin0) cx = vw * 0.5f;
        else cx = clamp(cx, cxMin0, cxMax0);
        float midY = lyricMidY(gapY, sizeFar);
        float half = lyricHalfH(gapY, sizeFar) + dp(16);
        return x >= cx - boxW * 0.5f - dp(14) && x <= cx + boxW * 0.5f + dp(14)
                && y >= midY - half && y <= midY + half;
    }

    /** 歌词左右能挪的范围（占屏宽的比例），两边各留 3.5% */
    private float lyricMinShiftX(float boxW) {
        float lo = (vw * 0.035f + boxW * 0.5f) - (vw * 0.925f - boxW * 0.5f);
        return lo / Math.max(1f, vw);
    }

    private float lyricMaxShiftX(float boxW) {
        float hi = (vw * 0.965f - boxW * 0.5f) - (vw * 0.925f - boxW * 0.5f);
        return Math.max(lyricMinShiftX(boxW), hi / Math.max(1f, vw));
    }

    /** 歌词字体：0 用系统，1~4 用内置的毛笔字体 */
    private Typeface fontFor(int i) {
        if (i <= 0 || i >= FONT_FILE.length) return tfMed();
        if (fontCache[i] != null) return fontCache[i];
        String how = "res";
        Throwable err = null;
        Typeface tf = null;
        // 1) res/font 资源字体（最稳，和标题字体同一条加载路径）
        try {
            if (FONT_RES[i] != 0) tf = getResources().getFont(FONT_RES[i]);
        } catch (Throwable e) {
            err = e;
        }
        // 2) assets 兜底
        if (tf == null) {
            how = "asset";
            try {
                tf = Typeface.createFromAsset(getContext().getAssets(), FONT_FILE[i]);
            } catch (Throwable e) {
                if (err == null) err = e;
            }
        }
        // 3) 系统字体族兜底：宁可字形不完美，也不能永远显示成默认无衬线
        if (tf == null) {
            how = "sys";
            try {
                tf = Typeface.create(FONT_SYS[i], Typeface.NORMAL);
            } catch (Throwable e) {
                if (err == null) err = e;
            }
        }
        if (tf == null) {
            how = "fail";
            tf = tfMed();
        }
        fontCache[i] = tf;
        // 每种字体只在第一次加载时记一条日志：下次还有问题，一看 crash.log 就知道卡在哪一步
        if (!fontLogged[i]) {
            fontLogged[i] = true;
            try {
                Log.e("mengcong", "load lyric font " + i + " via " + how, err);
                CrashLog.write(getContext(), "FONTLOAD@" + i + "=" + how + (err != null ? " (" + err + ")" : ""), null);
            } catch (Throwable ignore) { }
        }
        return tf;
    }

    /** 字体预览图：走 drawable 资源解码（懒加载 + resBmp 缓存），不在每帧读图；首次用时按墨迹裁掉透明留白 */
    private Bitmap fontPrevBmp(int k) {
        if (k < 0 || k >= FP_RES.length) return null;
        Bitmap cut = fontPrevCut.get(k);
        if (cut != null && !cut.isRecycled()) return cut;
        Bitmap src = resBmp(FP_RES[k]);
        if (src == null || src.isRecycled()) return src;
        cut = src;
        try {
            int w = src.getWidth(), h = src.getHeight();
            int[] px = new int[w * h];
            src.getPixels(px, 0, w, 0, 0, w, h);
            int minX = w, minY = h, maxX = -1, maxY = -1;
            for (int yy = 0; yy < h; yy++) {
                int off = yy * w;
                for (int xx = 0; xx < w; xx++) {
                    if ((px[off + xx] >>> 24) > 24) {
                        if (xx < minX) minX = xx;
                        if (xx > maxX) maxX = xx;
                        if (yy < minY) minY = yy;
                        if (yy > maxY) maxY = yy;
                    }
                }
            }
            if (maxX >= minX && maxY >= minY) {
                cut = Bitmap.createBitmap(src, minX, minY, maxX - minX + 1, maxY - minY + 1);
            }
        } catch (Throwable e) {
            softError("fontprev.crop", e);
            cut = src;
        }
        fontPrevCut.put(k, cut);
        return cut;
    }

    private void resetLyric() {
        netKey = "";
        lyricRawKey = "";
        lyricLines = null;
        netLines = null;
        lyricIdx = -1;
    }

    private void drawLyricLine(Canvas c, String s, float cx, float y, float size, int color, float boxW) {
        if (s == null || s.length() == 0) return;
        tmpPaint.setTypeface(fontFor(fontIdx));
        tmpPaint.setTextSize(size);
        float w = tmpPaint.measureText(s);
        if (w > boxW && w > 0f) tmpPaint.setTextSize(size * (boxW / w));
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
        // 每次重画先把删除叉、我的萌宠、「加我的萌宠」的命中区全部清空，只有这一帧真正画到的才重新填
        for (int q = 0; q < myDelRects.size(); q++) myDelRects.get(q).setEmpty();
        for (int q = 0; q < myRects.size(); q++) myRects.get(q).setEmpty();
        addRect.setEmpty();
        p7Rect.setEmpty();
        p7GearRect.setEmpty();
        tmpPaint.setStyle(Paint.Style.FILL);
        tmpPaint.setColor(0x8A2A2340);
        c.drawRect(0, 0, vw, vh, tmpPaint);

        // 三行分组：第一行默认萌宠，第二行 6.4 要 9.9 元萌宠，第三行「我的萌宠」+「加萌宠」
        int row1 = Math.min(6, PET_RES.length);
        int builtinRow2 = PET_RES.length - row1;
        int myCnt = myBmps.size();
        int[] cnts = {row1, builtinRow2, myCnt + 2};
        String[] labels = {"默认萌宠", "6.4 要 9.9元萌宠", "我的萌宠"};

        float gap = dp(14);
        // 卡片宽度沿用原来的算法，不因为一行放不下就缩小
        float cardW = Math.min(vw * 0.155f, vh * 0.28f);
        float labelH = vh * 0.036f;
        float gapY = vh * 0.008f;
        float areaTop = vh * 0.185f, areaBottom = vh * 0.985f;   // 让开顶部标题和返回键
        float availH = areaBottom - areaTop;
        float cardH = Math.min(cardW * 1.22f, (availH - 3f * labelH - 2f * gapY) / 3f);
        if (cardH < vh * 0.09f) cardH = vh * 0.09f;
        float totalH = labelH * 3f + cardH * 3f + gapY * 2f;
        float y0 = areaTop + Math.max(0f, (availH - totalH) * 0.5f);

        float nameSize = Math.min(vh * 0.025f, cardW * 0.20f);
        float tagSize = Math.min(vh * 0.015f, cardW * 0.12f);
        float rad = dp(16);
        float vpL = vw * 0.03f, vpR = vw * 0.97f;      // 每行可视范围
        float vpW = vpR - vpL;

        tmpPaint.setTextAlign(Paint.Align.CENTER);
        tmpPaint.setTypeface(tfMed());

        for (int g = 0; g < 3; g++) {
            int cnt = cnts[g];
            if (g < 2 && cnt <= 0) continue;
            float ty = y0 + g * (labelH + cardH + gapY);
            float top = ty + labelH;
            pickerRowTop[g] = top;
            pickerRowBottom[g] = top + cardH;

            tmpPaint.setTextSize(vh * 0.024f);
            tmpPaint.setColor(0xE6FFFFFF);
            tmpPaint.setTextAlign(Paint.Align.LEFT);
            float labW = tmpPaint.measureText(labels[g]);
            c.drawText(labels[g], (vw - labW) * 0.5f, ty + labelH * 0.68f, tmpPaint);
            tmpPaint.setTextAlign(Paint.Align.CENTER);

            float rowW = cnt * cardW + (cnt - 1) * gap;
            float maxScroll = Math.max(0f, rowW - vpW);
            pickerScrollMax[g] = maxScroll;
            if (pickerScrollX[g] > maxScroll) pickerScrollX[g] = maxScroll;
            if (pickerScrollX[g] < 0f) pickerScrollX[g] = 0f;
            float x0 = (maxScroll > 0f) ? (vpL - pickerScrollX[g]) : ((vw - rowW) * 0.5f);

            int savP = c.save();
            if (maxScroll > 0f) {
                c.clipRect(vpL - dp(2f), top - dp(2f), vpR + dp(2f), top + cardH + dp(2f));
            }
            for (int j = 0; j < cnt; j++) {
                float l = x0 + j * (cardW + gap);
                RectF rc;
                int petId = -1;
                boolean isAdd = false;
                if (g == 0) {
                    petId = j;
                    rc = cardRect[petId];
                } else if (g == 1) {
                    petId = row1 + j;
                    rc = cardRect[petId];
                } else if (j == 0) {
                    petId = P7_ID;
                    rc = p7Rect;
                } else if (j <= myCnt) {
                    int k = j - 1;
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
                    c.drawText("加我的萌宠", rc.centerX(), top + cardH - cardH * 0.17f, tmpPaint);
                    tmpPaint.setTextSize(tagSize);
                    tmpPaint.setColor(0x8CFFFFFF);
                    c.drawText("扫码传图", rc.centerX(), top + cardH - cardH * 0.055f, tmpPaint);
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
                    float boxW = cardW * 0.84f, boxH = cardH * 0.62f;
                    float sc = Math.min(boxW / b.getWidth(), boxH / b.getHeight());
                    float dw = b.getWidth() * sc, dh = b.getHeight() * sc;
                    float dl = l + (cardW - dw) * 0.5f;
                    float dt = top + cardH * 0.055f + (boxH - dh) * 0.5f;
                    dst.set(dl, dt, dl + dw, dt + dh);
                    c.drawBitmap(b, null, dst, petPaint);
                }

                // 名字 + 角标
                tmpPaint.setTextAlign(Paint.Align.CENTER);
                tmpPaint.setTextSize(nameSize);
                tmpPaint.setTypeface(tfMed());
                tmpPaint.setColor(0xFFFFFFFF);
                c.drawText(petNameAt(petId), l + cardW * 0.5f, top + cardH - cardH * 0.17f, tmpPaint);
                tmpPaint.setTextSize(tagSize);
                tmpPaint.setColor(sel ? 0xCCFFFFFF : 0x8CFFFFFF);
                String tag = (petId == P7_ID) ? "P7" : (isMy(petId) ? "MINE" : PET_TAG[petId]);
                c.drawText(tag, l + cardW * 0.5f, top + cardH - cardH * 0.055f, tmpPaint);
                tmpPaint.setTextAlign(Paint.Align.LEFT);

                // 我的萌宠：右上角加个删除叉；P7 专属卡：右上角齿轮（点进定制页）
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
                } else if (petId == P7_ID) {
                    float r = cardW * 0.105f;
                    float dcx = rc.right - r * 1.15f;
                    float dcy = rc.top + r * 1.15f;
                    p7GearRect.set(dcx - r, dcy - r, dcx + r, dcy + r);
                    tmpPaint.setStyle(Paint.Style.FILL);
                    tmpPaint.setColor(0xCC1E1A2B);
                    c.drawCircle(dcx, dcy, r, tmpPaint);
                    tmpPaint.setStyle(Paint.Style.STROKE);
                    tmpPaint.setStrokeWidth(dp(1.4f));
                    tmpPaint.setStrokeCap(Paint.Cap.ROUND);
                    tmpPaint.setColor(0xFFFFFFFF);
                    c.drawCircle(dcx, dcy, r * 0.55f, tmpPaint);
                    for (int s = 0; s < 6; s++) {
                        double ang = s * Math.PI / 3.0;
                        float sx = dcx + (float) Math.cos(ang) * r * 0.55f;
                        float sy = dcy + (float) Math.sin(ang) * r * 0.55f;
                        float ex = dcx + (float) Math.cos(ang) * r * 0.85f;
                        float ey = dcy + (float) Math.sin(ang) * r * 0.85f;
                        c.drawLine(sx, sy, ex, ey, tmpPaint);
                    }
                    tmpPaint.setStyle(Paint.Style.FILL);
                    tmpPaint.setStrokeCap(Paint.Cap.BUTT);
                }
            }
            c.restoreToCount(savP);

            // 还能往左/右滑时，边上给个小箭头提示
            if (maxScroll > 0f) {
                float cy2 = top + cardH * 0.5f;
                tmpPaint.setStyle(Paint.Style.FILL);
                tmpPaint.setColor(0x66000000);
                if (pickerScrollX[g] > dp(2f)) {
                    c.drawCircle(vpL + dp(2f), cy2, dp(13f), tmpPaint);
                }
                if (pickerScrollX[g] < maxScroll - dp(2f)) {
                    c.drawCircle(vpR - dp(2f), cy2, dp(13f), tmpPaint);
                }
                tmpPaint.setStyle(Paint.Style.STROKE);
                tmpPaint.setStrokeWidth(dp(2.4f));
                tmpPaint.setStrokeCap(Paint.Cap.ROUND);
                tmpPaint.setColor(0xE6FFFFFF);
                float cr = dp(5f);
                if (pickerScrollX[g] > dp(2f)) {
                    float ccx = vpL + dp(2f);
                    c.drawLine(ccx + cr * 0.4f, cy2 - cr, ccx - cr * 0.5f, cy2, tmpPaint);
                    c.drawLine(ccx - cr * 0.5f, cy2, ccx + cr * 0.4f, cy2 + cr, tmpPaint);
                }
                if (pickerScrollX[g] < maxScroll - dp(2f)) {
                    float ccx = vpR - dp(2f);
                    c.drawLine(ccx - cr * 0.4f, cy2 - cr, ccx + cr * 0.5f, cy2, tmpPaint);
                    c.drawLine(ccx + cr * 0.5f, cy2, ccx - cr * 0.4f, cy2 + cr, tmpPaint);
                }
                tmpPaint.setStrokeCap(Paint.Cap.BUTT);
                tmpPaint.setStyle(Paint.Style.FILL);
            }
        }
        tmpPaint.setTextAlign(Paint.Align.LEFT);
    }

    /** 全屏横版双击时间（时间+日期那一块）的命中区：跟着「位置」设置走，不再固定在左上角 */
    private boolean inWideClock(float x, float y) {
        if (!clockRect.isEmpty()) {
            float pad = dp(46f);
            return x >= clockRect.left - pad && x <= clockRect.right + pad
                    && y >= clockRect.top - pad && y <= clockRect.bottom + pad;
        }
        // 还没画过第一帧时退回老区域（左上）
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
        tmpPaint.setTypeface(tfMed());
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
            tmpPaint.setTypeface(tfMed());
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
        // 「加我的萌宠」先判：它在第三行末尾，和「我的萌宠」同处一行，
        // 顺序反了的话旧矩形/边界重叠会把它抢走，表现为点上传没二维码
        if (!addRect.isEmpty() && addRect.contains(x, y)) {
            if (addPetHook != null) addPetHook.run();
            invalidate();
            return;
        }
        for (int i = 0; i < PET_RES.length; i++) {
            if (cardRect[i].contains(x, y)) {
                pickerOpen = false;
                switchPet(i);
                invalidate();
                return;
            }
        }
        if (!p7GearRect.isEmpty() && p7GearRect.contains(x, y)) {
            pickerOpen = false;
            p7Open = true;
            invalidate();
            return;
        }
        if (!p7Rect.isEmpty() && p7Rect.contains(x, y)) {
            pickerOpen = false;
            switchPet(P7_ID);
            invalidate();
            return;
        }
        for (int k = 0; k < myRects.size() && k < myBmps.size(); k++) {
            if (!myRects.get(k).isEmpty() && myRects.get(k).contains(x, y)) {
                pickerOpen = false;
                switchPet(MY_BASE + k);
                invalidate();
                return;
            }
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

        clockSubPaint.setTypeface(tfMed());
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
        clockSubPaint.setTypeface(tfMed());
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

    /* ---------------- 我的P7 定制页 ---------------- */

    private void saveP7() {
        if (prefs == null) return;
        prefs.edit().putInt("p7_color", p7Color).putInt("p7_mat", p7Mat).apply();
    }

    private String p7Hex() {
        return String.format(Locale.US, "#%06X", p7Color & 0xFFFFFF);
    }

    /** 外部（预设色/数字输入/启动读取）定了新颜色后，把 HSV 状态同步过来给色盘和滑杆用 */
    private void p7SyncHsvFromColor() {
        float[] hsv = new float[3];
        android.graphics.Color.colorToHSV(0xFF000000 | (p7Color & 0xFFFFFF), hsv);
        if (hsv[1] > 0.02f) p7H = hsv[0];
        p7S = hsv[1];
        p7V = hsv[2];
    }

    /**
     * 换色滤镜：中性金属底乘目标色 out_c = T_c * g * k * lum + T_c * floor。
     * 底图是中性银灰（亮度中位约 145），明暗由底图本身保留；暗部留 10% 基色防发闷，
     * 三档质感用增益区分：哑光压一点、亮面提一点高光。
     */
    private void p7UpdateFilter() {
        int tr = (p7Color >> 16) & 0xFF, tg = (p7Color >> 8) & 0xFF, tb = p7Color & 0xFF;
        float g = p7Mat == 0 ? 0.88f : (p7Mat == 1 ? 1.00f : 1.15f);
        float k = 1.67f / 255f;
        float floor = 0.10f;
        float aR = 0.299f, aG = 0.587f, aB = 0.114f;
        float[] m = {
                tr * g * k * aR, tr * g * k * aG, tr * g * k * aB, 0f, tr * g * floor,
                tg * g * k * aR, tg * g * k * aG, tg * g * k * aB, 0f, tg * g * floor,
                tb * g * k * aR, tb * g * k * aG, tb * g * k * aB, 0f, tb * g * floor,
                0f, 0f, 0f, 1f, 0f};
        p7Cf = new ColorMatrixColorFilter(new ColorMatrix(m));
    }

    /** 颜色/质感变了以后，主界面缓存的贴图也要跟着换（预设 ↔ 自定义底图） */
    private void p7RefreshPet() {
        if (petIdx == P7_ID) applyPet(P7_ID);
    }

    /** 预设色 / 数字输入：直接定色，同步色盘和滑杆位置 */
    private void p7SetColor(int rgb) {
        p7Color = 0xFF000000 | (rgb & 0xFFFFFF);
        p7SyncHsvFromColor();
        p7UpdateFilter();
        p7RefreshPet();
        saveP7();
        invalidate();
    }

    /** 色盘/滑杆调出来的 HSV → 车身色（拖动过程中只刷新预览，松手才落盘） */
    private void p7ApplyHsv() {
        p7H = ((p7H % 360f) + 360f) % 360f;
        p7S = clamp(p7S, 0f, 1f);
        p7V = clamp(p7V, 0f, 1f);
        p7Color = 0xFF000000 | (android.graphics.Color.HSVToColor(new float[]{p7H, p7S, p7V}) & 0xFFFFFF);
        p7UpdateFilter();
        p7RefreshPet();
        invalidate();
    }

    /** 画一只换好色、带发光眼睛的 P7（enlarge 直接给目标矩形，等比由调用方保证） */
    private void p7DrawRobot(Canvas c, RectF target) {
        Bitmap cur = p7CurrentBmp();
        if (cur == null || cur.isRecycled()) return;
        boolean custom = p7PresetIndex() < 0;
        if (custom) {
            if (p7Cf == null) p7UpdateFilter();
            petPaint.setColorFilter(p7Cf);
        }
        c.drawBitmap(cur, null, target, petPaint);
        petPaint.setColorFilter(null);
        if (custom) {
            if (p7Hi != null && !p7Hi.isRecycled()) c.drawBitmap(p7Hi, null, target, petPaint);
            if (p7Lights != null && !p7Lights.isRecycled()) c.drawBitmap(p7Lights, null, target, petPaint);
        } else if (p7Glow != null && !p7Glow.isRecycled()) {
            c.drawBitmap(p7Glow, null, target, petPaint);
        }
    }

    /** 色盘/滑杆拖动：1 色盘（角度=色相，半径=饱和度） 2 色相条 3 明度条 */
    private void p7DragApply(float x, float y) {
        if (p7Drag == 1) {
            float dx = x - p7WheelCx, dy = y - p7WheelCy;
            float dist = (float) Math.hypot(dx, dy);
            p7H = (float) Math.toDegrees(Math.atan2(dy, dx));
            if (p7H < 0f) p7H += 360f;
            p7S = clamp(dist / Math.max(1f, p7WheelR), 0f, 1f);
            p7ApplyHsv();
        } else if (p7Drag == 2) {
            float f = clamp((y - p7SliderY0) / Math.max(1f, p7SliderH), 0f, 1f);
            p7H = Math.min(359.9f, f * 360f);
            p7ApplyHsv();
        } else if (p7Drag == 3) {
            float f = clamp((y - p7SliderY0) / Math.max(1f, p7SliderH), 0f, 1f);
            p7V = 1f - f;
            p7ApplyHsv();
        }
    }

    private void drawP7Panel(Canvas c) {
        tmpPaint.setShader(null);
        tmpPaint.setStyle(Paint.Style.FILL);
        tmpPaint.setColor(0x8A2A2340);
        c.drawRect(0, 0, vw, vh, tmpPaint);

        float W = Math.min(vw * 0.78f, vh * 1.28f);
        float H = vh * 0.86f;
        float left = (vw - W) * 0.5f;
        float top = (vh - H) * 0.5f;
        RectF panel = new RectF(left, top, left + W, top + H);
        tmpPaint.setColor(0xF0201A32);
        c.drawRoundRect(panel, dp(24), dp(24), tmpPaint);
        tmpPaint.setStyle(Paint.Style.STROKE);
        tmpPaint.setStrokeWidth(Math.max(dp(1.6f), vh * 0.0024f));
        tmpPaint.setColor(0x66FFFFFF);
        c.drawRoundRect(panel, dp(24), dp(24), tmpPaint);
        tmpPaint.setStyle(Paint.Style.FILL);

        float lx = left + W * 0.06f;
        float Lw = W * 0.38f;

        // ---------- 返回键（左上角）----------
        float bR = Math.min(H * 0.036f, W * 0.05f);
        float bx = left + W * 0.055f, by = top + H * 0.068f;
        p7Back.set(bx - bR * 1.35f, by - bR * 1.35f, bx + bR * 1.35f, by + bR * 1.35f);
        tmpPaint.setColor(0x26FFFFFF);
        c.drawCircle(bx, by, bR, tmpPaint);
        tmpPaint.setStyle(Paint.Style.STROKE);
        tmpPaint.setStrokeWidth(dp(2.4f));
        tmpPaint.setStrokeCap(Paint.Cap.ROUND);
        tmpPaint.setColor(0xFFFFFFFF);
        c.drawLine(bx + bR * 0.45f, by, bx - bR * 0.35f, by, tmpPaint);
        c.drawLine(bx - bR * 0.35f, by, bx - bR * 0.05f, by - bR * 0.35f, tmpPaint);
        c.drawLine(bx - bR * 0.35f, by, bx - bR * 0.05f, by + bR * 0.35f, tmpPaint);
        tmpPaint.setStyle(Paint.Style.FILL);
        tmpPaint.setStrokeCap(Paint.Cap.BUTT);

        // ---------- 标题 + 副标题 ----------
        clockSubPaint.setTypeface(tfBlack());
        clockSubPaint.setTextAlign(Paint.Align.LEFT);
        clockSubPaint.setColor(0xFFFFFFFF);
        clockSubPaint.setTextSize(H * 0.056f);
        c.drawText("我的P7", left + W * 0.10f, top + H * 0.094f, clockSubPaint);
        clockSubPaint.setTypeface(tfMed());
        clockSubPaint.setTextSize(H * 0.024f);
        clockSubPaint.setColor(0xD9FFFFFF);
        c.drawText("选择颜色和质感，生成你的专属 P7 萌宠", left + W * 0.10f, top + H * 0.142f, clockSubPaint);

        // ---------- 六预设色（两行三列）----------
        float s = Math.min(Lw / 3f * 0.72f, H * 0.113f);
        float rowPitch = s * 1.60f;
        float cy0 = top + H * 0.185f + s * 0.5f;
        float labelSize = H * 0.021f;
        clockSubPaint.setTypeface(tfMed());
        clockSubPaint.setTextAlign(Paint.Align.CENTER);
        for (int i = 0; i < 6; i++) {
            int col = i % 3, row = i / 3;
            float ccx = lx + (col + 0.5f) * (Lw / 3f);
            float ccy = cy0 + row * rowPitch;
            p7Swatch[i].set(ccx - s * 0.56f, ccy - s * 0.56f, ccx + s * 0.56f, ccy + s * 0.56f);
            tmpPaint.setStyle(Paint.Style.FILL);
            tmpPaint.setColor(0xFF000000 | (P7_COLORS[i] & 0xFFFFFF));
            c.drawCircle(ccx, ccy, s * 0.5f, tmpPaint);
            boolean on = (p7Color & 0xFFFFFF) == (P7_COLORS[i] & 0xFFFFFF);
            tmpPaint.setStyle(Paint.Style.STROKE);
            tmpPaint.setStrokeWidth(on ? Math.max(dp(3.2f), s * 0.055f) : Math.max(dp(1.4f), s * 0.02f));
            tmpPaint.setColor(on ? 0xFFFFFFFF : 0x55FFFFFF);
            c.drawCircle(ccx, ccy, s * 0.5f, tmpPaint);
            tmpPaint.setStyle(Paint.Style.FILL);
            clockSubPaint.setTextSize(labelSize);
            clockSubPaint.setColor(on ? 0xFFFFFFFF : 0xCCFFFFFF);
            c.drawText(P7_COLOR_NAMES[i], ccx, ccy + s * 0.5f + labelSize * 1.15f, clockSubPaint);
        }

        // ---------- 自定义颜色：彩虹色盘 + 色相/明度两根竖滑杆 ----------
        clockSubPaint.setTypeface(tfMed());
        clockSubPaint.setTextAlign(Paint.Align.LEFT);
        clockSubPaint.setTextSize(H * 0.024f);
        clockSubPaint.setColor(0xE6FFFFFF);
        c.drawText("自定义颜色", lx, top + H * 0.544f, clockSubPaint);

        float S = Math.min(H * 0.235f, Lw * 0.52f);
        float wy = top + H * 0.575f;
        p7WheelBox.set(lx, wy, lx + S, wy + S);
        tmpPaint.setStyle(Paint.Style.FILL);
        tmpPaint.setColor(0x33000000);
        c.drawRoundRect(p7WheelBox, S * 0.10f, S * 0.10f, tmpPaint);
        float wcx = lx + S * 0.5f, wcy = wy + S * 0.5f, wR = S * 0.42f;
        p7WheelCx = wcx;
        p7WheelCy = wcy;
        p7WheelR = wR;
        int[] hueStops = new int[61];
        for (int i = 0; i <= 60; i++) hueStops[i] = android.graphics.Color.HSVToColor(new float[]{i * 6f % 360f, 1f, 1f});
        tmpPaint.setShader(new SweepGradient(wcx, wcy, hueStops, null));
        c.drawCircle(wcx, wcy, wR, tmpPaint);
        tmpPaint.setShader(new RadialGradient(wcx, wcy, wR, 0xFFFFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
        c.drawCircle(wcx, wcy, wR, tmpPaint);
        tmpPaint.setShader(null);
        if (p7V < 0.985f) {
            int av = (int) ((1f - p7V) * 215f);
            tmpPaint.setColor(av << 24);
            c.drawCircle(wcx, wcy, wR, tmpPaint);
        }
        tmpPaint.setStyle(Paint.Style.STROKE);
        tmpPaint.setStrokeWidth(Math.max(dp(1.5f), H * 0.0022f));
        tmpPaint.setColor(0x55FFFFFF);
        c.drawCircle(wcx, wcy, wR, tmpPaint);
        tmpPaint.setStyle(Paint.Style.FILL);
        float angR = (float) Math.toRadians(p7H);
        float mkx = wcx + (float) Math.cos(angR) * wR * p7S;
        float mky = wcy + (float) Math.sin(angR) * wR * p7S;
        tmpPaint.setColor(0xFFFFFFFF);
        c.drawCircle(mkx, mky, wR * 0.095f + dp(2.5f), tmpPaint);
        tmpPaint.setColor(0xFF000000 | (p7Color & 0xFFFFFF));
        c.drawCircle(mkx, mky, wR * 0.095f, tmpPaint);

        // 两根竖滑杆：左=色相，右=明度
        float sw = S * 0.085f;
        float sx1 = lx + S + S * 0.085f;
        float sx2 = sx1 + sw + S * 0.095f;
        float sy0 = wy + S * 0.07f;
        float sh = S * 0.86f;
        p7SliderY0 = sy0;
        p7SliderH = sh;
        float hitW = Math.max(sw * 1.1f, dp(22f));
        p7SliderHue.set(sx1 - hitW, sy0 - sw * 0.7f, sx1 + hitW, sy0 + sh + sw * 0.7f);
        p7SliderVal.set(sx2 - hitW, sy0 - sw * 0.7f, sx2 + hitW, sy0 + sh + sw * 0.7f);
        int[] hueBar = new int[13];
        for (int i = 0; i <= 12; i++) hueBar[i] = android.graphics.Color.HSVToColor(new float[]{(i == 12 ? 359.9f : i * 30f), 1f, 1f});
        tmpPaint.setShader(new LinearGradient(sx1, sy0, sx1, sy0 + sh, hueBar, null, Shader.TileMode.CLAMP));
        c.drawRoundRect(new RectF(sx1 - sw * 0.5f, sy0, sx1 + sw * 0.5f, sy0 + sh), sw * 0.5f, sw * 0.5f, tmpPaint);
        tmpPaint.setShader(null);
        int brightCol = android.graphics.Color.HSVToColor(new float[]{p7H, Math.max(0.35f, p7S), 1f});
        tmpPaint.setShader(new LinearGradient(sx2, sy0, sx2, sy0 + sh, brightCol, 0xFF000000, Shader.TileMode.CLAMP));
        c.drawRoundRect(new RectF(sx2 - sw * 0.5f, sy0, sx2 + sw * 0.5f, sy0 + sh), sw * 0.5f, sw * 0.5f, tmpPaint);
        tmpPaint.setShader(null);
        float ky1 = sy0 + sh * (p7H / 360f);
        tmpPaint.setStyle(Paint.Style.FILL);
        tmpPaint.setColor(0xFFFFFFFF);
        c.drawCircle(sx1, ky1, sw * 0.80f, tmpPaint);
        tmpPaint.setStyle(Paint.Style.STROKE);
        tmpPaint.setStrokeWidth(dp(2f));
        tmpPaint.setColor(0x99000000);
        c.drawCircle(sx1, ky1, sw * 0.80f, tmpPaint);
        float ky2 = sy0 + sh * (1f - p7V);
        tmpPaint.setStyle(Paint.Style.FILL);
        tmpPaint.setColor(0xFFFFFFFF);
        c.drawCircle(sx2, ky2, sw * 0.80f, tmpPaint);
        tmpPaint.setStyle(Paint.Style.STROKE);
        tmpPaint.setColor(0x99000000);
        c.drawCircle(sx2, ky2, sw * 0.80f, tmpPaint);
        tmpPaint.setStyle(Paint.Style.FILL);

        // ---------- 色值读数 + 输入数字按钮 ----------
        float rowT = top + H * 0.831f, rowB = top + H * 0.881f;
        float rowMid = (rowT + rowB) * 0.5f;
        RectF hexChip = new RectF(lx, rowT, lx + Lw * 0.56f, rowB);
        tmpPaint.setColor(0x26FFFFFF);
        c.drawRoundRect(hexChip, (rowB - rowT) * 0.5f, (rowB - rowT) * 0.5f, tmpPaint);
        float dotR = (rowB - rowT) * 0.24f;
        float dotCx = hexChip.left + (rowB - rowT) * 0.55f;
        tmpPaint.setColor(0xFF000000 | (p7Color & 0xFFFFFF));
        c.drawCircle(dotCx, rowMid, dotR, tmpPaint);
        tmpPaint.setStyle(Paint.Style.STROKE);
        tmpPaint.setStrokeWidth(dp(1.5f));
        tmpPaint.setColor(0x88FFFFFF);
        c.drawCircle(dotCx, rowMid, dotR, tmpPaint);
        tmpPaint.setStyle(Paint.Style.FILL);
        clockSubPaint.setTypeface(tfMed());
        clockSubPaint.setTextAlign(Paint.Align.LEFT);
        clockSubPaint.setTextSize(H * 0.024f);
        clockSubPaint.setColor(0xFFFFFFFF);
        c.drawText(p7Hex(), dotCx + dotR + (rowB - rowT) * 0.22f, rowMid + H * 0.0085f, clockSubPaint);

        p7HexBtn.set(lx + Lw * 0.60f, rowT, lx + Lw, rowB);
        tmpPaint.setColor(0xFF7A6BD6);
        c.drawRoundRect(p7HexBtn, (rowB - rowT) * 0.5f, (rowB - rowT) * 0.5f, tmpPaint);
        clockSubPaint.setTextAlign(Paint.Align.CENTER);
        clockSubPaint.setColor(0xFFFFFFFF);
        c.drawText("输入数字", p7HexBtn.centerX(), rowMid + H * 0.0085f, clockSubPaint);

        // ---------- 右侧单只机器人预览，同色同质感 ----------
        Bitmap p7Cur = p7CurrentBmp();
        if (p7Cur != null && !p7Cur.isRecycled()) {
            float asp = p7Cur.getWidth() / (float) p7Cur.getHeight();
            float bigH = H * 0.78f;
            float bigW = bigH * asp;
            float bigR = left + W * 0.96f;
            float bigB = top + H * 0.95f;
            dst.set(bigR - bigW, bigB - bigH, bigR, bigB);
            p7DrawRobot(c, dst);
        }

        // ---------- 质感三档 ----------
        float matH = H * 0.072f;
        float matCy = top + H * 0.925f;
        float gapM = W * 0.02f;
        float matW = (Lw - gapM * 2f) / 3f;
        for (int i = 0; i < 3; i++) {
            float ml = lx + i * (matW + gapM);
            p7MatRect[i].set(ml, matCy - matH * 0.5f, ml + matW, matCy + matH * 0.5f);
            tmpPaint.setStyle(Paint.Style.FILL);
            tmpPaint.setColor(p7Mat == i ? 0xE6FFFFFF : 0x26FFFFFF);
            c.drawRoundRect(p7MatRect[i], matH * 0.5f, matH * 0.5f, tmpPaint);
            clockSubPaint.setTypeface(tfMed());
            clockSubPaint.setTextAlign(Paint.Align.CENTER);
            clockSubPaint.setTextSize(H * 0.026f);
            clockSubPaint.setColor(p7Mat == i ? 0xFF241E33 : 0xE6FFFFFF);
            c.drawText(P7_MATS[i], p7MatRect[i].centerX(), matCy + H * 0.0092f, clockSubPaint);
        }
    }

    private void handleP7Tap(float x, float y) {
        if (!p7Back.isEmpty() && p7Back.contains(x, y)) { p7Open = false; p7Drag = 0; invalidate(); return; }
        for (int i = 0; i < 6; i++) {
            if (p7Swatch[i].contains(x, y)) { p7SetColor(P7_COLORS[i]); return; }
        }
        for (int i = 0; i < 3; i++) {
            if (p7MatRect[i].contains(x, y)) { p7Mat = i; p7UpdateFilter(); p7RefreshPet(); saveP7(); invalidate(); return; }
        }
        if (p7HexBtn.contains(x, y)) { showP7InputDialog(); return; }
    }

    /** 数字直输：原生弹窗 + 系统输入法，支持 #RRGGBB / RRGGBB / R,G,B */
    private void showP7InputDialog() {
        try {
            final Context ctx = getContext();
            final float dn = getResources().getDisplayMetrics().density;
            final android.app.Dialog dlg = new android.app.Dialog(ctx);
            int pad = Math.round(26 * dn);

            android.widget.LinearLayout lay = new android.widget.LinearLayout(ctx);
            lay.setOrientation(android.widget.LinearLayout.VERTICAL);
            lay.setPadding(pad, pad, pad, pad);
            android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
            bg.setColor(0xFF241E33);
            bg.setCornerRadius(22 * dn);
            lay.setBackground(bg);

            android.widget.TextView tip = new android.widget.TextView(ctx);
            tip.setText("输入颜色");
            tip.setTextColor(0xFFFFFFFF);
            tip.setTextSize(20);
            lay.addView(tip);

            android.widget.TextView sub = new android.widget.TextView(ctx);
            sub.setText("支持十六进制 #RRGGBB 或 R,G,B（0-255），例如 #A8E12E、168,225,46");
            sub.setTextColor(0xB3FFFFFF);
            sub.setTextSize(13);
            sub.setPadding(0, Math.round(6 * dn), 0, Math.round(12 * dn));
            lay.addView(sub);

            final android.widget.EditText et = new android.widget.EditText(ctx);
            et.setText(p7Hex());
            et.setSingleLine(true);
            et.setSelectAllOnFocus(true);
            et.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            et.setTextColor(0xFFFFFFFF);
            et.setTextSize(22);
            et.setHint("#RRGGBB 或 R,G,B");
            et.setHintTextColor(0x66FFFFFF);
            android.graphics.drawable.GradientDrawable eb = new android.graphics.drawable.GradientDrawable();
            eb.setColor(0x33FFFFFF);
            eb.setCornerRadius(12 * dn);
            eb.setStroke(Math.max(1, Math.round(1.5f * dn)), 0x66FFFFFF);
            et.setBackground(eb);
            et.setPadding(Math.round(14 * dn), Math.round(10 * dn), Math.round(14 * dn), Math.round(10 * dn));
            lay.addView(et, new android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT));

            android.widget.LinearLayout row = new android.widget.LinearLayout(ctx);
            row.setOrientation(android.widget.LinearLayout.HORIZONTAL);
            android.widget.LinearLayout.LayoutParams rlp = new android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT);
            rlp.topMargin = Math.round(16 * dn);

            android.widget.TextView cancel = new android.widget.TextView(ctx);
            cancel.setText("取消");
            cancel.setGravity(android.view.Gravity.CENTER);
            cancel.setTextColor(0xFFFFFFFF);
            cancel.setTextSize(18);
            android.graphics.drawable.GradientDrawable cb = new android.graphics.drawable.GradientDrawable();
            cb.setColor(0x33FFFFFF);
            cb.setCornerRadius(14 * dn);
            cancel.setBackground(cb);
            cancel.setPadding(0, Math.round(12 * dn), 0, Math.round(12 * dn));
            android.widget.LinearLayout.LayoutParams clp = new android.widget.LinearLayout.LayoutParams(
                    0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            clp.rightMargin = Math.round(8 * dn);
            row.addView(cancel, clp);

            android.widget.TextView ok = new android.widget.TextView(ctx);
            ok.setText("确定");
            ok.setGravity(android.view.Gravity.CENTER);
            ok.setTextColor(0xFFFFFFFF);
            ok.setTextSize(18);
            android.graphics.drawable.GradientDrawable ob = new android.graphics.drawable.GradientDrawable();
            ob.setColor(0xFF7A6BD6);
            ob.setCornerRadius(14 * dn);
            ok.setBackground(ob);
            ok.setPadding(0, Math.round(12 * dn), 0, Math.round(12 * dn));
            android.widget.LinearLayout.LayoutParams olp = new android.widget.LinearLayout.LayoutParams(
                    0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            olp.leftMargin = Math.round(8 * dn);
            row.addView(ok, olp);
            lay.addView(row, rlp);

            dlg.setContentView(lay);
            cancel.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { dlg.dismiss(); }
            });
            ok.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    String txt = et.getText() == null ? "" : et.getText().toString();
                    int rgb = parseP7Color(txt);
                    if (rgb < 0) {
                        Toast.makeText(ctx, "格式不对：输入 #RRGGBB 或 R,G,B（0~255）", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    p7SetColor(rgb);
                    dlg.dismiss();
                }
            });
            int dw = (int) Math.min(Math.max(vw * 0.42f, dp(520)), Math.max(dp(520), vw * 0.9f));
            android.view.Window w = dlg.getWindow();
            if (w != null) {
                w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0x00000000));
                w.setLayout(dw, android.view.WindowManager.LayoutParams.WRAP_CONTENT);
                w.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                        | android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
                w.addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
                android.view.WindowManager.LayoutParams lp = w.getAttributes();
                lp.dimAmount = 0.45f;
                w.setAttributes(lp);
            }
            dlg.show();
            if (w != null) w.setLayout(dw, android.view.WindowManager.LayoutParams.WRAP_CONTENT);
            et.requestFocus();
        } catch (Throwable e) {
            Toast.makeText(getContext(), "输入框打不开：" + e.getClass().getSimpleName(), Toast.LENGTH_SHORT).show();
        }
    }

    /** 解析用户输入的颜色：'#RRGGBB'、'#RGB'、'RRGGBB'、'R,G,B'、'R G B' */
    private static int parseP7Color(String s) {
        if (s == null) return -1;
        s = s.trim();
        if (s.isEmpty()) return -1;
        s = s.replace('＃', '#').replace('，', ',').replace('；', ',').replace(' ', ',').replace('\t', ',');
        if (s.startsWith("#")) {
            String h = s.substring(1).trim();
            if (h.length() == 3) {
                h = "" + h.charAt(0) + h.charAt(0) + h.charAt(1) + h.charAt(1) + h.charAt(2) + h.charAt(2);
            }
            if (h.length() == 6) {
                try { return Integer.parseInt(h, 16) & 0xFFFFFF; } catch (Throwable e) { return -1; }
            }
            return -1;
        }
        String[] parts = s.split("[,;\\s]+");
        if (parts.length == 3) {
            try {
                int r = Integer.parseInt(parts[0]), g = Integer.parseInt(parts[1]), b = Integer.parseInt(parts[2]);
                if (r < 0 || r > 255 || g < 0 || g > 255 || b < 0 || b > 255) return -1;
                return ((r & 0xFF) << 16) | ((g & 0xFF) << 8) | (b & 0xFF);
            } catch (Throwable e) { return -1; }
        }
        if (s.length() == 6) {
            try { return Integer.parseInt(s, 16) & 0xFFFFFF; } catch (Throwable e) { return -1; }
        }
        return -1;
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
            clockPaint.setTypeface(tfMed());
            clockPaint.setTextScaleX(0.60f);
            clockSubPaint.setTextSize(s * 0.082f);
            clockSubPaint.setTypeface(tfNorm());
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
            clockPaint.setTypeface(tfMed());
            clockPaint.setTextScaleX(0.96f);
            clockSubPaint.setTextSize(s * pDateK);
            clockSubPaint.setTypeface(tfNorm());
            margin = vw * pMargin;
            baseline = vh * pBase;
            subBaseline = baseline + vh * pGap * 0.72f;
        }
        if (!narrow) {
            // 字号变化锚在「左上角」：文字顶部不动，只朝下长；日期挂在时间下沿固定间距外，永不重叠
            Paint.FontMetrics cm = clockPaint.getFontMetrics();
            float ascR = s > 0 ? -cm.ascent / s : 0.90f;
            float baseS = vh * 0.2000f;
            float topRef = vh * pBase - baseS * ascR;   // 上排：时间墨迹顶端沿用老版本高度
            float dSize = vh * 0.038f * (pDateK / 0.414f);
            clockSubPaint.setTextSize(dSize);
            clockSubPaint.setTypeface(tfBlack());

            Rect inkTime = new Rect();
            clockPaint.getTextBounds(clockMain, 0, clockMain.length(), inkTime);
            Rect inkDate = new Rect();
            String dateProbe0 = clockDate + " " + clockWeek;
            clockSubPaint.getTextBounds(dateProbe0, 0, dateProbe0.length(), inkDate);
            float gap0 = vh * 0.025f;
            boolean atBottom = (pPos == 1 || pPos == 3);
            if (atBottom) {
                // 下排：日期在上、时间在下，时间墨迹下沿离屏底 3.5%
                baseline = vh * 0.965f - inkTime.bottom;
                subBaseline = baseline + inkTime.top - gap0 - inkDate.bottom;
            } else {
                baseline = topRef + s * ascR;
                subBaseline = baseline + gap0 - inkDate.top;
            }
        }

        float subS = narrow ? s * 0.082f : s * pDateK;
        clockSubPaint.setTextSize(subS);
        float subX = narrow ? vw * 0.5f - clockSubPaint.measureText(clockSub) * 0.5f : margin;

        if (!narrow) {
            // 横版：时间（白）/ 日期 / 星期（灰紫），整块位置按设置里的 5 个位置切换
            clockPaint.setStyle(Paint.Style.FILL);
            clockPaint.setColor(0xCCFFFFFF);
            if (cuteFace != null) clockPaint.setTypeface(cuteFace);
            clockSubPaint.setColor(subTone);
            clockSubPaint.setTextSize(vh * 0.038f * (pDateK / 0.414f));
            clockSubPaint.setTypeface(tfBlack());
            clockPaint.setTextAlign(Paint.Align.LEFT);
            clockSubPaint.setTextAlign(Paint.Align.LEFT);
            String dateLine0 = clockDate + " " + clockWeek;
            Rect ti = new Rect();
            clockPaint.getTextBounds(clockMain, 0, clockMain.length(), ti);
            Rect di = new Rect();
            clockSubPaint.getTextBounds(dateLine0, 0, dateLine0.length(), di);
            float mLeft = Math.max(vw * 0.035f, vw * pMargin);
            float tx, dx;
            if (pPos == 2) {                        // 中上：两行都水平居中（按各自墨迹中心对齐）
                tx = vw * 0.5f - (ti.left + ti.right) * 0.5f;
                dx = vw * 0.5f - (di.left + di.right) * 0.5f;
            } else if (pPos == 3 || pPos == 4) {    // 右侧：日期与时间右缘对齐，右边留 3.5%
                tx = vw * 0.965f - ti.right;
                dx = (tx + ti.right) - di.right;
            } else {                                // 左侧：日期与时间左缘对齐，左边留 3.5%
                tx = mLeft - ti.left;
                dx = tx;
            }
            c.drawText(clockMain, tx, baseline, clockPaint);
            c.drawText(dateLine0, dx, subBaseline, clockSubPaint);
            c.drawText(dateLine0, dx + Math.max(dp(0.7f), vh * 0.0007f), subBaseline, clockSubPaint);
            // 记下这一帧的真实占位：位置改到左下/右上/右下后，双击开菜单的命中区跟着走
            // 装饰字体字形上下边距和系统度量有出入，墨迹外再留一圈余量，避免只有上方空白能点中
            float slackY = s * 0.18f;
            float slackX = s * 0.30f;
            clockRect.set(
                    Math.min(tx + ti.left, dx + di.left) - slackX,
                    Math.min(baseline + ti.top, subBaseline + di.top) - slackY,
                    Math.max(tx + ti.right, dx + di.right) + slackX,
                    Math.max(baseline + ti.bottom, subBaseline + di.bottom) + slackY);
            return;
        }

        // 竖版：先铺圆角方框刻度和 12/3/6/9（在数字后面），数字画完再叠指针
        clockRect.setEmpty();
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
        tmpPaint.setTypeface(tfMed());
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
    private static final int PG_SETTINGS = 7; // 设置（歌词开关 / 歌词字号 / 时间字号 / 悬浮大小）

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
    /** 自定义素材上限：卡片槽位固定 24 个（含「＋」上传入口），再多 bgRect 会数组越界 */
    public static final int MAX_CUSTOM = 23;
    private String[] custName = new String[0];
    private int[] custType = new int[0];          // 0=视频 1=图片
    private Bitmap[] custThumb = new Bitmap[0];

    /** 实际可展示的自定义素材数（封顶 MAX_CUSTOM，历史多出来的文件不参与绘制/点击） */
    private int customCount() {
        return Math.min(custName.length, MAX_CUSTOM);
    }
    private boolean customBg = false;             // 当前背景是自定义素材
    private int custIdx = -1;
    private Bitmap custImage = null;              // 自定义图片背景
    /** 自定义素材的画面适配：{缩放, 水平位置, 垂直位置}；全屏、2/3 分屏各一套 */
    private float[] fitFull = new float[]{1f, 0f, 0f};
    private float[] fitTwo3 = new float[]{1f, 0f, 0f};

    private boolean bgMenuOpen = false;
    private int bgPage = PG_TOP;

    /* ---- 设置页：本轮先不写入磁盘，重启回默认，方便先试用 ---- */
    private boolean lyricOn = true;        // 歌词开关
    private float lyricK = 1f;             // 歌词大小倍率（56px 为 1.0）
    private boolean lyricLock = true;      // 歌词锁定：true=锁住不许拖，false=可在画面上拖动
    private float lyricShift = 0f;         // 歌词整块相对默认位置的上下偏移（占屏高的比例）
    private boolean lyricDrag = false;     // 正在拖动歌词
    private boolean lyricDragMoved = false; // 本轮按下后是否真的拖动过（没动就是点击）
    private float lyricGrabY = 0f;         // 按下时手指的 y
    private float lyricGrabShift = 0f;     // 按下时歌词的上下偏移
    private float lyricShiftX = 0f;        // 歌词整块相对默认位置的左右偏移（占屏宽的比例）
    private float lyricGrabX = 0f;         // 按下时手指的 x
    private float lyricGrabShiftX = 0f;    // 按下时歌词的左右偏移
    private float lyricBoxW = 0f;          // 当前歌词框宽度（按最宽一句收紧，拖动/命中都用它）
    private long lyricTapAt = 0L;          // 上一次点歌词的时间（双击判定）
    private float lyricTapX = 0f, lyricTapY = 0f;
    private long lyricHintAt = 0L;         // 双击切换锁定后的短提示
    private String lyricHint = "";
    private int fontIdx = 0;               // 歌词字体：0 默认 1 马善政 2 志莽行书 3 龙藏 4 刘建毛草
    // 歌词颜色：只染「正在唱的那一句」，其余四句仍用原来的白色半透明
    private int lyricColorIdx = 0;         // 0 纯白 1 浅绿 2 樱花粉 3 天青蓝 4 星光紫
    private static final int[] LYRIC_COLORS = {0xFFFFFFFF, 0xFF9FE870, 0xFFFF9CBF, 0xFF7FD8FF, 0xFFC3A6FF};
    private static final String[] LYRIC_COLOR_NAME = {"纯白", "浅绿", "樱花粉", "天青蓝", "星光紫"};
    private final Typeface[] fontCache = new Typeface[5];
    /**
     * 歌词字体加载方式：优先走 res/font 资源（getResources().getFont），和标题用的 zcool_huangyou 同一条路。
     * 以前走 assets/fonts + Typeface.createFromAsset，在某些车机 ROM 上返回失败（异常被吞成默认字体），
     * 表现就是「怎么点字体，歌词都不变」。assets 的旧路径留作兜底，再不行退到系统字体族，保证肉眼能看出变化。
     */
    private static final int[] FONT_RES = {0,
            R.font.mashanzheng, R.font.zhimangxing, R.font.longcang, R.font.liujianmaocao};
    private static final String[] FONT_FILE = {null,
            "fonts/MaShanZheng.ttf", "fonts/ZhiMangXing.ttf",
            "fonts/LongCang.ttf", "fonts/LiuJianMaoCao.ttf"};
    /** 每种字体的兜底系统字体族（万一资源、assets 都加载不了，也要让用户看见字体确实换了） */
    private static final String[] FONT_SYS = {null, "serif", "cursive", "monospace", "sans-serif-condensed"};
    private final boolean[] fontLogged = new boolean[5];
    // 预览图格子 k -> 资源：0 默认->fp4(微软雅黑)，1 马善政->fp0，2 志莽->fp1，3 龙藏->fp2，4 毛草->fp3
    // 走 res/drawable-nodpi（编译期由 aapt2 校验，运行期 decodeResource 不会像 assets 那样静默失败）
    private static final int[] FP_RES = {
            R.drawable.fp4, R.drawable.fp0, R.drawable.fp1, R.drawable.fp2, R.drawable.fp3};
    public static float floatPct = 100f;   // 退后台悬浮萌宠大小百分比
    private int setRow = -1;               // 正在拖的行：1 歌词 2 时间 3 日期 5 悬浮
    private final RectF[] setRowRect = newRectFs(16);
    private int setExpand = 0;             // 设置页展开的卡片：0 无 1 歌词字体 2 时间位置 3 歌词颜色
    private long setFontPreviewAt = 0L;    // 刚点完字体预览：让卡片短暂变半透明，能直接看到背后歌词换了字体
    private float setScroll = 0f;          // 设置页内容上下滚动偏移
    private float setMaxScroll = 0f;
    private float setContentTop = 0f, setContentBottom = 0f;
    private boolean setScrollDrag = false;
    private boolean setScrollMoved = false; // 只有真正滚动过才吞点击，手指轻抖不算
    private float setScrollGrabY = 0f, setScrollGrab = 0f;
    private final RectF[] setFontRect = newRectFs(8);
    private final RectF[] setPosRect = newRectFs(8);
    private final RectF[] setColorRect = newRectFs(8);
    private final RectF setFontCard = new RectF(), setPosCard = new RectF(), setColorCard = new RectF();
    private RectF setSwitch = new RectF();
    private RectF setLyricLockSwitch = new RectF();   // 歌词锁定开关
    private RectF setLyricLockBadge = new RectF();    // 歌词锁定状态徽标
    private RectF setBadge = new RectF();  // 歌词通道状态徽标（点一下重连）
    private RectF setWxBadge = new RectF();  // 天气状态徽标（点一下重新取）
    private RectF setWxSwitch = new RectF(); // 天气特效开关
    private RectF setFloatSwitch = new RectF();  // 退后台悬浮萌宠开关
    private RectF setFloatBadge = new RectF();
    private boolean floatOn = true;           // 退后台是否把萌宠挂到桌面
    private RectF setWalkSwitch = new RectF(), setWalkBadge = new RectF();  // 退后台走动开关
    private RectF setChipSlow = new RectF(), setChipMid = new RectF(), setChipFast = new RectF();
    static boolean walkOn = true;     // 退后台萌宠自己散步（静态：设置页一改，悬浮那只立刻跟着变）
    static int walkSpeed = 0;         // 0 慢 · 1 中 · 2 快
    private RectF setChipRain = new RectF(), setChipSnow = new RectF(); // 效果预览两颗胶囊
    private boolean wxOn = true;           // 天气特效总开关

    /* ---- 左右音乐律动灯条（设置→歌词→律动灯条）：开关 lbOn；样式 1 霓虹 2 极光 3 星尘 4 三线 ---- */
    private static final String[] LB_NAME = {"关闭", "霓虹", "极光", "星尘", "三线"};
    private static final String[] LB_DESC = {"", "分段灯柱 · 点亮", "柔光边晕 · 呼吸", "星点微光 · 明灭", "三色细线 · 滑动"};
    private boolean lbOn = true;           // 灯条总开关（关了不画，样式保留，再开自动选回上次那款）
    private int lbStyle = 1;               // 当前灯条样式（1~4，默认霓虹分段灯柱；关开关也不丢）
    private final RectF[] setLbRect = newRectFs(6);    // 灯条预览卡片（两列两行）命中区
    private final RectF setLbCard = new RectF();       // 灯条展开卡片区域
    private RectF setLbSwitch = new RectF(), setLbBadge = new RectF();  // 律动灯条开关 / 状态徽标
    private final RectF lbTmp = new RectF();           // 灯条绘制复用的临时矩形
    private float lbEnergy = 0f;           // 音乐活跃度 0~1（播放中升起来，停了落回去）
    private float lbGain = 1f;             // 浅色壁纸上的提亮倍数（深色/夜间为 1）
    private long lbPosLast = -1L;          // 上一次拿到的播放进度（变了就说明音乐在走）
    private long lbMoveAt = 0L;            // 进度最近一次变化的时间
    private long lbLastAt = 0L;            // 上一帧时间（算 dt 用）
    private long lbCheckAt = 0L;           // 上次检查音频采集的时间（限流）
    private boolean lbPermAsked = false;   // 本次启动是否已经自动要过录音权限
    private LinearGradient[] lbFShaders;   // 极光边晕：横向分条渐变（按尺寸缓存）
    private float lbFW = -1f, lbFH = -1f;
    private LinearGradient[] lbRShaders;   // 三线律动：三条线的竖向渐隐（y 局部 0~1）
    private LinearGradient lbDarkL, lbDarkR; // 浅色壁纸上的两侧淡暗边影（衬出灯条）
    private float lbDW = -1f, lbDH = -1f;
    private static final int LB_STARS = 44; // 星尘：每侧 44 颗
    private float[] lbStarFx, lbStarFy, lbStarR, lbStarA, lbStarPh, lbStarSp;
    private int[] lbStarC;
    private RectF setReset = new RectF();  // 一键恢复默认设置（底右）
    private RectF setUpdate = new RectF(); // 检查更新（底左，与恢复默认并排）
    private RectF setClose = new RectF();  // 设置页右上角「×」关闭框
    private RectF menuClose = new RectF(); // 顶层菜单右上角「×」关闭框
    private long resetTipAt = 0L;          // 恢复完给两秒提示
    // 检查更新弹窗（全 Canvas 自绘，跟设置页同一套配色）
    private int updLastState = 0;
    private boolean updDialog = false;
    private final RectF updDlgGo = new RectF(), updDlgAlt = new RectF(), updDlgAlt2 = new RectF();
    // 「发现新版本」弹窗里更新说明的上下滑动（说明太长时不再截断，靠滑着看）
    private float updScroll = 0f;          // 当前滚动偏移（像素）
    private float updScrollMax = 0f;       // 最大可滚距离，0 表示不用滚
    private boolean updScrollDrag = false; // 本次按下是不是落在说明区、正在上下拖
    private boolean updScrollMoved = false;// 真拖动了才吞点击（手指轻抖不算）
    private float updScrollGrabY = 0f, updScrollGrab = 0f;
    private final RectF updNotesRect = new RectF();   // 说明区可接收滑动的范围
    private float updNotesTop = 0f, updNotesBottom = 0f;
    private RectF setTrack1 = new RectF(), setTrack2 = new RectF(),
            setTrack3 = new RectF(), setTrack4 = new RectF();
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
        /** 背景模式 / 悬浮开关变了：让前台按需挂出或收起悬浮萌宠（壁纸模式下整屏悬浮） */
        void onWallModeChanged();
        /** 悬浮大小等参数变了：正挂着就按新参数重挂一次 */
        void refreshFloatOverlay();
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
        if (custIdx >= customCount()) custIdx = -1;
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

    /** Activity 在读/换自定义素材时把这一档参数灌进来 */
    public void setCustomFit(float[] full, float[] two3) {
        fitFull = (full == null) ? new float[]{1f, 0f, 0f} : full;
        fitTwo3 = (two3 == null) ? new float[]{1f, 0f, 0f} : two3;
        invalidate();
    }

    /** 当前窗口该用哪一套：够宽算全屏，其余按 2/3 分屏 */
    public float[] currentFit() {
        if (vw <= 0 || vh <= 0) return fitFull;
        return (vw / vh) >= 1.75f ? fitFull : fitTwo3;
    }
    public boolean isCustomVideo() {
        return customBg && custIdx >= 0 && custIdx < customCount() && custIdx < custType.length && custType[custIdx] == 0;
    }

    private void chooseCustom(int i) {
        if (i < 0 || i >= customCount()) return;
        customBg = true;
        videoBg = false;
        custIdx = i;
        if (custType[i] == 1) setCustomImage(null);   // 图片由 Activity 解码后回填
        prefs.edit().putInt("bg_mode", custType[i] == 0 ? 2 : 3).putInt("bg_cust", i).apply();
        if (bgHost != null) bgHost.playCustom(i);
        if (bgHost != null) bgHost.onWallModeChanged();
        bgMenuOpen = false;
        bgPage = PG_TOP;
        invalidate();
    }

    /** 删了别的素材后，序号往前挪了一位 */
    public void reselectCustom(int i) {
        if (i < 0 || i >= customCount()) {
            clearCustomBg();
            return;
        }
        customBg = true;
        videoBg = false;
        custIdx = i;
        if (custType[i] == 1) setCustomImage(null);
        prefs.edit().putInt("bg_mode", custType[i] == 0 ? 2 : 3).putInt("bg_cust", i).apply();
        if (bgHost != null) bgHost.playCustom(i);
        if (bgHost != null) bgHost.onWallModeChanged();
        invalidate();
    }

    /**
     * 切到内置背景时用：只把「当前选中的自定义素材」在内存里清掉，
     * 不动 SharedPreferences（bg_mode 由调用方写成内置的那一档），也不打断播放器。
     */
    private void clearCustomBgMem() {
        customBg = false;
        custIdx = -1;
        setCustomImage(null);
    }

    public void clearCustomBg() {
        customBg = false;
        custIdx = -1;
        videoBg = false;
        setCustomImage(null);
        colorIdx = 0;
        prefs.edit().putInt("bg_mode", 0).putInt("bg_color", 0).apply();
        if (bgHost != null) bgHost.stopVideo();
        if (bgHost != null) bgHost.onWallModeChanged();
        nightMark = -1;
        nightCheckAt = 0L;
        bgK = 1f;
        applyBg();
        subTone = 0x808B84A6;
        invalidate();
    }

    /**
     * 整屏铺满、不变形，多出来的裁掉；位置和缩放按用户在上传页里拖的那一套来。
     * nx / ny：-1 = 左(上)边贴住屏幕，0 = 居中，1 = 右(下)边贴住。
     */
    private void drawCover(Canvas c, Bitmap b) {
        float[] f = currentFit();
        float zoom = f[0] < 1f ? 1f : f[0];
        float s = Math.max(vw / (float) b.getWidth(), vh / (float) b.getHeight()) * zoom;
        float w = b.getWidth() * s, h = b.getHeight() * s;
        float left = -(w - vw) * (1f + f[1]) * 0.5f;
        float top = -(h - vh) * (1f + f[2]) * 0.5f;
        c.drawBitmap(b, null, new RectF(left, top, left + w, top + h), petPaint);
    }

    /** 自定义分组的卡片：素材 + 最后一张「扫码上传」 */
    private void drawCustomCards(Canvas c, float cy) {
        int cnt = customCount();
        int n = cnt + 1;
        float gap = dp(22);
        float cw = Math.min(vw * 0.24f, vh * 0.44f);
        cw = Math.min(cw, (vw * 0.92f - (n - 1) * gap) / n);
        float ch = cw * 0.60f;
        float totalW = n * cw + (n - 1) * gap;
        float x0 = (vw - totalW) * 0.5f;
        float top = cy - ch * 0.5f;
        // 进本函数前对齐方式可能被 drawBack 等改成 LEFT，会让「＋」和文字整体偏右，这里锁成居中
        tmpPaint.setTextAlign(Paint.Align.CENTER);
        for (int i = 0; i < n && i < bgRect.length; i++) {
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
        clearCustomBgMem();          // 切内置背景先把自定义背景的内存状态清掉，免得旧图继续盖着
        colorIdx = i;
        videoBg = false;
        prefs.edit().putInt("bg_mode", 0).putInt("bg_color", i).apply();
        if (bgHost != null) bgHost.stopVideo();
        if (bgHost != null) bgHost.onWallModeChanged();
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
        clearCustomBgMem();          // 同上：切内置视频时清掉自定义背景残留
        videoIdx = i;
        videoBg = true;
        prefs.edit().putInt("bg_mode", 1).putInt("bg_video", i).apply();
        if (bgHost != null) bgHost.playVideo(i);
        if (bgHost != null) bgHost.onWallModeChanged();
        bgMenuOpen = false;
        bgPage = PG_TOP;
        invalidate();
    }

    private int pageParent(int p) {
        if (p == PG_WALL || p == PG_PETROOT || p == PG_ABOUT || p == PG_SETTINGS) return PG_TOP;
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
        if (bgPage == PG_TOP && menuClose.contains(x, y)) {
            // 顶层菜单右上角「×」：整个菜单收掉，回到壁纸/萌宠画面
            bgMenuOpen = false;
            bgPage = PG_TOP;
            invalidate();
            return;
        }
        if (bgPage == PG_SETTINGS) {
            // 检查更新弹窗开着：只认弹窗里的按钮，其它地方点不动
            if (updDialog) {
                handleUpdDialogTap(x, y);
                return;
            }
            // 先判钉在卡底与右上角的固定按钮（在滚动内容区之外）
            if (setClose.contains(x, y)) {
                bgPage = PG_TOP;
                invalidate();
                return;
            }
            if (setUpdate.contains(x, y)) {
                int st = Updater.state;
                if (st == Updater.ST_CHECKING) {
                    invalidate();
                    return;
                }
                if (st == Updater.ST_DOWNLOADING || st == Updater.ST_INSTALLING
                        || st == Updater.ST_HAS_UPDATE || st == Updater.ST_DL_ERROR
                        || st == Updater.ST_NEED_ADB) {
                    updDialog = true;
                    if (st == Updater.ST_HAS_UPDATE) updScroll = 0f;   // 重新打开从第一行看起
                    invalidate();
                    return;
                }
                // 空闲 / 上次已拉过安装器：重新查一遍
                Updater.check(getContext());
                invalidate();
                return;
            }
            if (setReset.contains(x, y)) {
                resetAllSettings();
                if (bgHost != null) {
                    bgHost.onWallModeChanged();
                    bgHost.refreshFloatOverlay();
                }
                invalidate();
                return;
            }
            // 下面都是滚动内容区里的行：只认真正画在可视区里的那一截。
            // 被滚出去的行矩形还留着旧坐标，如果照样判命中，会压在「恢复默认设置」上面抢点击。
            boolean inC = (y > setContentTop - dp(6f) && y < setContentBottom + dp(6f));
            if (inC) {
            // 点徽标：重连车机歌词通道（不用去系统设置开权限）
            if (setBadge.contains(x, y)) {
                XuiMedia.restart();
                invalidate();
                return;
            }
            // 点天气徽标：立刻重新定位城市并取一次天气
            if (setWxBadge.contains(x, y)) {
                Weather.refresh();
                invalidate();
                return;
            }
            if (setWxSwitch.contains(x, y)) {
                wxOn = !wxOn;
                if (prefs != null) prefs.edit().putBoolean("set_wx_on", wxOn).apply();
                // 重新打开天气开关时：没定位授权就再问一次（给不给都能用，不给会退回 IP 反查）
                if (wxOn) askLocationPermission();
                invalidate();
                return;
            }
            // 效果预览：点一下先飘 15 秒看看
            if (setChipRain.contains(x, y)) {
                Weather.preview(Weather.RAIN, 15000L);
                invalidate();
                return;
            }
            if (setChipSnow.contains(x, y)) {
                Weather.preview(Weather.SNOW, 15000L);
                invalidate();
                return;
            }
            // 开关行：点一下切换；其它地方点空白 → 回上级（设置页不关菜单）
            if (setSwitch.contains(x, y)) {
                lyricOn = !lyricOn;
                resetLyric();
                if (prefs != null) prefs.edit().putBoolean("set_lyric_on", lyricOn).apply();
                invalidate();
                return;
            }
            if (setLyricLockSwitch.contains(x, y)) {
                // 歌词锁定：开了就拖不动，关掉才能在画面上按住歌词上下拖
                lyricLock = !lyricLock;
                lyricDrag = false;
                if (prefs != null) prefs.edit().putBoolean("set_lyric_lock", lyricLock).apply();
                invalidate();
                return;
            }
            if (setFloatSwitch.contains(x, y)) {
                floatOn = !floatOn;
                if (prefs != null) prefs.edit().putBoolean("set_float_on", floatOn).apply();
                if (!floatOn) {
                    try {
                        Intent fi = new Intent(getContext(), PetOverlayService.class);
                        fi.setAction(PetOverlayService.ACTION_HIDE);
                        getContext().startService(fi);
                    } catch (Throwable ignore) {
                    }
                }
                if (bgHost != null) bgHost.onWallModeChanged();
                invalidate();
                return;
            }
            if (setWalkSwitch.contains(x, y)) {
                walkOn = !walkOn;
                overlayWalking = false;
                if (prefs != null) prefs.edit().putBoolean("set_walk_on", walkOn).apply();
                invalidate();
                return;
            }
            if (setChipSlow.contains(x, y)) { pickWalkSpeed(0); return; }
            if (setChipMid.contains(x, y)) { pickWalkSpeed(1); return; }
            if (setChipFast.contains(x, y)) { pickWalkSpeed(2); return; }
            // 律动灯条总开关：关了不画灯条（保留上次样式），开了自动选回上次那款并展开预览图
            if (setLbSwitch.contains(x, y)) {
                lbOn = !lbOn;
                lbLastAt = 0L;
                if (prefs != null) prefs.edit().putBoolean("set_lb_on", lbOn).apply();
                Context cx = getContext();
                if (lbOn) {
                    // 抓车机音乐要录音权限：没有就弹一次系统授权框
                    if (!AudioBeat.hasPermission(cx)) {
                        if (!lbPermAsked && cx instanceof Activity) {
                            lbPermAsked = true;
                            try {
                                ((Activity) cx).requestPermissions(
                                        new String[]{"android.permission.RECORD_AUDIO"}, 0x5A11);
                            } catch (Throwable ignore) { }
                        }
                        try {
                            Toast.makeText(cx, "需要允许录音权限，才能抓车机音乐节奏", Toast.LENGTH_LONG).show();
                        } catch (Throwable ignore) { }
                    }
                    try { AudioBeat.ensure(cx, true); } catch (Throwable ignore) { }
                } else {
                    try { AudioBeat.ensure(cx, false); } catch (Throwable ignore) { }
                }
                invalidate();
                return;
            }
            // 律动灯条卡（开关开着才显示）：点预览图直接选样式并落盘；卡片短暂半透明，能直接看到屏幕两侧真效果
            if (lbOn) {
                for (int k = 1; k <= 4; k++) {
                    if (setLbRect[k].contains(x, y)) {
                        lbStyle = k;
                        lbLastAt = 0L;
                        setFontPreviewAt = SystemClock.uptimeMillis();
                        if (prefs != null) prefs.edit().putInt("set_lb_style", lbStyle).apply();
                        invalidate();
                        return;
                    }
                }
            }
            // 歌词字体卡 / 时间位置卡：点缩略图直接选
            if (setExpand == 1) {
                for (int k = 0; k < 5; k++) {
                    if (setFontRect[k].contains(x, y)) {
                        fontIdx = k;
                        long tn = SystemClock.uptimeMillis();
                        setFontPreviewAt = tn;
                        Typeface tf = fontFor(fontIdx);      // 立刻把字体加载并缓存好，下一帧歌词就用新字体
                        if (prefs != null) prefs.edit().putInt("set_lyric_font", fontIdx).apply();
                        // 给一句看得见的反馈：点没点上、字体换没换成功，一眼就知道
                        lyricHint = (k == 0 || tf != tfMed())
                                ? ("字体：" + FONT_NAME[k])
                                : "字体加载失败，已记日志";
                        lyricHintAt = tn;
                        try {
                            CrashLog.write(getContext(), "FONTSEL@" + k + "=" + (lyricHint), null);
                        } catch (Throwable ignore) { }
                        invalidate();
                        return;
                    }
                }
            }
            if (setExpand == 2) {
                for (int k = 0; k < 5; k++) {
                    if (setPosRect[k].contains(x, y)) {
                        pPos = k;
                        if (prefs != null) prefs.edit().putInt("clk_pos", pPos).apply();
                        invalidate();
                        return;
                    }
                }
            }
            if (setExpand == 3) {
                for (int k = 0; k < 5; k++) {
                    if (setColorRect[k].contains(x, y)) {
                        lyricColorIdx = k;
                        long tn = SystemClock.uptimeMillis();
                        setFontPreviewAt = tn;               // 卡片短暂半透明，直接看背后歌词变色
                        lyricHint = "歌词颜色：" + LYRIC_COLOR_NAME[k];
                        lyricHintAt = tn;
                        if (prefs != null) prefs.edit().putInt("set_lyric_color", lyricColorIdx).apply();
                        invalidate();
                        return;
                    }
                }
            }
            // 点「歌词字体」「歌词颜色」「时间位置」这几行：就地展开 / 收起
            if (setRowRect[3].contains(x, y)) {
                setExpand = (setExpand == 1) ? 0 : 1;
                invalidate();
                return;
            }
            if (setRowRect[4].contains(x, y)) {
                setExpand = (setExpand == 3) ? 0 : 3;
                invalidate();
                return;
            }
            if (setRowRect[8].contains(x, y)) {
                setExpand = (setExpand == 2) ? 0 : 2;
                invalidate();
                return;
            }
            }   // if (inC)
            // 点空白完全无反应：不收起展开卡、不退出页面；退出只认右上角「×」
            return;
        }
        if (bgPage != PG_TOP && bgRect[7].contains(x, y)) {
            bgPage = pageParent(bgPage);
            invalidate();
            return;
        }
        if (bgPage == PG_PETS) {
            if (x < vw * 0.03f - dp(4f) || x > vw * 0.97f + dp(4f)) return;
            // 先判删除叉：命中就把这只从 my_pets 删掉
            for (int k = 0; k < myDelRects.size() && k < myBmps.size(); k++) {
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
            // 「加我的萌宠」单独在第三行末尾，先于其它卡片判：绝不能让旧矩形把它抢走
            if (!addRect.isEmpty() && addRect.contains(x, y)) {
                // 换宠页留在原地：上传面板关掉后仍在这里挑萌宠
                if (addPetHook != null) addPetHook.run();
                invalidate();
                return;
            }
            for (int i = 0; i < PET_RES.length; i++) {
                if (cardRect[i].contains(x, y)) {
                    switchPet(i);
                    bgMenuOpen = false;
                    bgPage = PG_TOP;
                    return;
                }
            }
            if (!p7GearRect.isEmpty() && p7GearRect.contains(x, y)) {
                p7Open = true;
                invalidate();
                return;
            }
            if (!p7Rect.isEmpty() && p7Rect.contains(x, y)) {
                switchPet(P7_ID);
                bgMenuOpen = false;
                bgPage = PG_TOP;
                invalidate();
                return;
            }
            for (int k = 0; k < myRects.size() && k < myBmps.size(); k++) {
                if (!myRects.get(k).isEmpty() && myRects.get(k).contains(x, y)) {
                    switchPet(MY_BASE + k);
                    bgMenuOpen = false;
                    bgPage = PG_TOP;
                    return;
                }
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
        // 二级、三级页点空白完全无反应：不退出、不回上级；返回只认左上角「返回」键
    }

    private int pageCount() {
        switch (bgPage) {
            case PG_TOP: return 4;
            case PG_PETROOT: return 2;
            case PG_WALL: return GRP_NAME.length;
            case PG_VIDEOS: return videoGroup == 2 ? (customCount() + 1) : VID_GROUP[videoGroup].length;
            case PG_COLOR: return PAL.length;
        }
        return 0;
    }

    private void onPageTap(int i) {
        if (bgPage == PG_TOP) {
            bgPage = (i == 0) ? PG_WALL : (i == 1 ? PG_PETROOT : (i == 2 ? PG_SETTINGS : PG_ABOUT));
        } else if (bgPage == PG_WALL) {
            videoGroup = i;
            bgPage = PG_VIDEOS;
        } else if (bgPage == PG_VIDEOS) {
            if (videoGroup == 2) {
                if (i >= customCount()) {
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
            case PG_TOP: return "";   // 顶层主菜单不再显示「自定义按键」标题
            case PG_WALL: return "桌面壁纸";
            case PG_VIDEOS: return GRP_NAME[videoGroup];
            case PG_PETROOT: return "萌宠定制";
            case PG_PETS: return "萌宠";
            case PG_COLOR: return "背景";
            case PG_ABOUT: return "关于";
            case PG_SETTINGS: return "设置";
        }
        return "";
    }

    private String pageHint() {
        switch (bgPage) {
            case PG_TOP: return "";   // 顶层主菜单不再显示「当前：...」那行字
            case PG_WALL: return "选一个背景来源";
            case PG_VIDEOS: return videoGroup == 2
                    ? "扫码传视频或图片，点卡片就用，点右上角 × 删除"
                    : (pageCount() == 0 ? "这里还没有素材" : "点一下，视频循环播放（不放萌宠）");
            case PG_PETROOT: return "换萌宠，或换纯色背景";
            case PG_PETS: return "点一只换上，点左上角返回键退出";
            case PG_COLOR: return "左半边白天、右半边晚上，选一个用";
            case PG_ABOUT: return "";
            case PG_SETTINGS: return "";
        }
        return "";
    }

    private void drawBack(Canvas c) {
        float hh = vh * 0.070f;
        float ww = vh * 0.175f;
        float l = vw * 0.020f;
        float t = vh * 0.105f;      // 下移到面板顶部头像下面一行，别再被头像压住
        bgRect[7].set(l, t, l + ww, t + hh);
        tmpPaint.setStyle(Paint.Style.FILL);
        tmpPaint.setColor(0x73000000);      // 半透明深色底：压着花壁纸也看得清
        c.drawRoundRect(bgRect[7], dp(16), dp(16), tmpPaint);
        tmpPaint.setStyle(Paint.Style.STROKE);
        tmpPaint.setStrokeWidth(dp(1.4f));
        tmpPaint.setColor(0x59FFFFFF);
        c.drawRoundRect(bgRect[7], dp(16), dp(16), tmpPaint);

        // 左边一个箭头
        tmpPaint.setStyle(Paint.Style.STROKE);
        tmpPaint.setStrokeWidth(dp(2.6f));
        tmpPaint.setStrokeCap(Paint.Cap.ROUND);
        tmpPaint.setColor(0xFFFFFFFF);
        float ay = t + hh * 0.5f;
        float ar = hh * 0.21f;
        float ax = l + hh * 0.40f;
        c.drawLine(ax - ar, ay, ax + ar, ay, tmpPaint);
        c.drawLine(ax - ar, ay, ax - ar * 0.10f, ay - ar, tmpPaint);
        c.drawLine(ax - ar, ay, ax - ar * 0.10f, ay + ar, tmpPaint);
        tmpPaint.setStrokeCap(Paint.Cap.BUTT);
        tmpPaint.setStyle(Paint.Style.FILL);

        tmpPaint.setTextAlign(Paint.Align.CENTER);
        tmpPaint.setTypeface(tfMed());
        tmpPaint.setTextSize(vh * 0.030f);
        tmpPaint.setColor(0xFFFFFFFF);
        Paint.FontMetrics fm = tmpPaint.getFontMetrics();
        c.drawText("返回", (ax + ar + bgRect[7].right) * 0.5f,
                ay - (fm.ascent + fm.descent) * 0.5f, tmpPaint);
        tmpPaint.setTextAlign(Paint.Align.LEFT);
    }

    /** 顶层菜单右上角「×」：退出菜单只认这颗，点空白不退出 */
    private void drawMenuClose(Canvas c) {
        float sz = vh * 0.070f;
        float rm = vw * 0.020f;
        float t = vh * 0.105f;
        menuClose.set(vw - rm - sz, t, vw - rm, t + sz);
        tmpPaint.setShader(null);
        tmpPaint.setStyle(Paint.Style.FILL);
        tmpPaint.setColor(0x73000000);
        c.drawRoundRect(menuClose, dp(16), dp(16), tmpPaint);
        tmpPaint.setStyle(Paint.Style.STROKE);
        tmpPaint.setStrokeWidth(dp(1.4f));
        tmpPaint.setColor(0x59FFFFFF);
        c.drawRoundRect(menuClose, dp(16), dp(16), tmpPaint);
        tmpPaint.setStyle(Paint.Style.STROKE);
        tmpPaint.setStrokeWidth(dp(2.6f));
        tmpPaint.setStrokeCap(Paint.Cap.ROUND);
        tmpPaint.setColor(0xFFFFFFFF);
        float mx = menuClose.centerX(), my = menuClose.centerY();
        float mr = sz * 0.22f;
        c.drawLine(mx - mr, my - mr, mx + mr, my + mr, tmpPaint);
        c.drawLine(mx - mr, my + mr, mx + mr, my - mr, tmpPaint);
        tmpPaint.setStrokeCap(Paint.Cap.BUTT);
        tmpPaint.setStyle(Paint.Style.FILL);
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
    /** 字体预览图裁掉透明边之后的版本：原图是 220×220 方图、墨迹只占中间一小块，不裁根本放不大 */
    private final android.util.SparseArray<Bitmap> fontPrevCut = new android.util.SparseArray<>();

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
        tmpPaint.setTypeface(tfBlack());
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

                tmpPaint.setTypeface(tfBlack());
                tmpPaint.setTextAlign(Paint.Align.CENTER);
                tmpPaint.setTextSize(vh * 0.032f);
                tmpPaint.setColor(0xFFFFFFFF);
                tmpPaint.setShadowLayer(dp(5), 0, dp(2), 0x99000000);
                c.drawText("桌面壁纸", r.centerX(), r.top + ch * 0.64f, tmpPaint);
                tmpPaint.clearShadowLayer();
            } else {
                // 萌宠定制：奶油橙渐变 + 小圆点装饰 + 噜噜大头探头（按设计稿方案A）
                tmpPaint.setShader(new LinearGradient(0, r.top, 0, r.bottom,
                        CREAM_TOP, null, Shader.TileMode.CLAMP));
                c.drawRoundRect(r, dp(18), dp(18), tmpPaint);
                tmpPaint.setShader(null);

                int sav = c.save();
                Path clip = new Path();
                clip.addRoundRect(r, dp(18), dp(18), Path.Direction.CW);
                c.clipPath(clip);

                // 白点：改用旧版的小/淡/密圆点（6 个，半径按卡宽归一化，透明度约 30%），只动背景装饰
                tmpPaint.setColor(0x4DFFFFFF);
                float[][] dots = {{0.10f, 0.16f, 0.030f}, {0.22f, 0.74f, 0.020f}, {0.36f, 0.30f, 0.016f},
                        {0.52f, 0.14f, 0.022f}, {0.62f, 0.62f, 0.018f}, {0.74f, 0.88f, 0.024f}};
                for (float[] dd : dots) c.drawCircle(r.left + cw * dd[0], r.top + ch * dd[1], cw * dd[2], tmpPaint);

                // 噜噜探头：立绘放大到 1.62 倍卡高，只露头部，下方被卡片圆角裁掉
                Bitmap lu = resBmp(R.drawable.lulu_probe);
                if (lu != null && !lu.isRecycled()) {
                    float lh = ch * 1.62f;
                    float lw = lh * lu.getWidth() / lu.getHeight();
                    float ll = r.left + cw * 0.464f;
                    float lt = r.top + ch * 0.106f;
                    c.drawBitmap(lu, null, new RectF(ll, lt, ll + lw, lt + lh), petPaint);
                }
                c.restoreToCount(sav);

                // 两行字整体比旧版下移一点，颜色加深到设计稿的深棕/浅棕
                tmpPaint.setTypeface(tfBlack());
                tmpPaint.setTextAlign(Paint.Align.LEFT);
                tmpPaint.setTextSize(vh * 0.030f);
                tmpPaint.setColor(0xFF5E3206);
                c.drawText("萌宠定制", r.left + cw * 0.075f, r.top + ch * 0.506f, tmpPaint);
                tmpPaint.setTextSize(vh * 0.0183f);
                tmpPaint.setColor(0x8C6E340B);
                c.drawText("换萌宠 · 我的萌宠", r.left + cw * 0.075f, r.top + ch * 0.506f + vh * 0.030f, tmpPaint);
            }

            tmpPaint.setStyle(Paint.Style.STROKE);
            tmpPaint.setStrokeWidth(dp(1.6f));
            tmpPaint.setColor(0xA6FFFFFF);
            c.drawRoundRect(r, dp(18), dp(18), tmpPaint);
            tmpPaint.setStyle(Paint.Style.FILL);
        }

        // 设置：扁条（压在「关于」上面）
        float ah = vh * 0.076f;
        float sgap = vh * 0.016f;
        float at = top + ch + vh * 0.025f;
        RectF sr = new RectF(vw * 0.5f - cw - gap * 0.5f, at,
                vw * 0.5f + cw + gap * 0.5f, at + ah);
        bgRect[2].set(sr);
        drawStrip(c, sr, "设置", true);
        RectF ar = new RectF(sr.left, sr.bottom + sgap, sr.right, sr.bottom + sgap + ah);
        bgRect[3].set(ar);
        drawStrip(c, ar, "关于", false);
        tmpPaint.setTextAlign(Paint.Align.CENTER);
    }

    /** 顶层菜单的整行扁条：strong=true 稍微亮一点，作为主入口 */
    private void drawStrip(Canvas c, RectF r, String text, boolean strong) {
        tmpPaint.setStyle(Paint.Style.FILL);
        tmpPaint.setColor(strong ? 0x33FFFFFF : 0x26FFFFFF);
        c.drawRoundRect(r, dp(18), dp(18), tmpPaint);
        tmpPaint.setStyle(Paint.Style.STROKE);
        tmpPaint.setStrokeWidth(dp(1.6f));
        tmpPaint.setColor(0x8CFFFFFF);
        c.drawRoundRect(r, dp(18), dp(18), tmpPaint);
        tmpPaint.setStyle(Paint.Style.FILL);
        tmpPaint.setTypeface(tfMed());
        tmpPaint.setTextAlign(Paint.Align.CENTER);
        tmpPaint.setTextSize(vh * 0.027f);
        tmpPaint.setColor(0xF2FFFFFF);
        Paint.FontMetrics fm = tmpPaint.getFontMetrics();
        c.drawText(text, r.centerX(), r.centerY() - (fm.ascent + fm.descent) * 0.5f, tmpPaint);
    }

    /* ================= 天气特效（雨丝 / 雪花） ================= */

    private static final int WX_MAX = 400;
    private final float[] wxX = new float[WX_MAX];
    private final float[] wxY = new float[WX_MAX];
    private final float[] wxV = new float[WX_MAX];
    private final float[] wxS = new float[WX_MAX];
    private final float[] wxP = new float[WX_MAX];
    private int wxLive = 0;
    private int wxSeq = 0;
    private int wxLastKind = -1;
    private long wxTick = 0L;

    /* 雨点落地涟漪 */
    private static final int RIPPLE_MAX = 120;
    private float wxLastIt = -1f;
    private final float[] rpX = new float[RIPPLE_MAX];
    private final float[] rpY = new float[RIPPLE_MAX];
    private final float[] rpS = new float[RIPPLE_MAX];
    private final long[] rpAt = new long[RIPPLE_MAX];
    private int rpSeq = 0;
    private float rpEmit = 0f;
    /* 地面积雪厚度：下雪时慢慢涨，停雪/下雨慢慢化 */
    private float snowCover = 0f;

    /** 只在萌宠模式（萌宠站在渐变背景上）里飘雨丝 / 落雪花；壁纸模式与窄窗不画 */
    private void drawWeather(Canvas c) {
        // 后台萌宠在散步时先不画雨雪：一边平移悬浮窗一边刷特效会明显掉帧
        if (overlayWalking) return;
        if (!wxOn && !Weather.previewing()) {
            wxLive = 0;
            wxLastKind = -1;
            return;
        }
        int k = Weather.kindNow();
        if (k == Weather.NONE) {
            wxLive = 0;
            wxLastKind = -1;
            // 放晴/关掉天气：地上剩下的积雪也快速化掉，不要凭空消失
            if (snowCover > 0.004f) {
                long n0 = SystemClock.uptimeMillis();
                float d0 = wxTick == 0L ? 0.016f : Math.min(0.05f, (n0 - wxTick) / 1000f);
                wxTick = n0;
                snowCover = Math.max(0f, snowCover - d0 * 0.65f);
                if (snowCover > 0.004f) drawSnowCover(c, snowCover);
                else snowCover = 0f;
            }
            return;
        }
        long nowMs = SystemClock.uptimeMillis();
        float dt = wxTick == 0L ? 0.016f : Math.min(0.05f, (nowMs - wxTick) / 1000f);
        wxTick = nowMs;
        float tt = nowMs / 1000f;

        float it = Weather.intensityNow();
        boolean rain = k == Weather.RAIN;
        // 雨量按强度非线性拉开：毛毛雨二三十条、暴雨三百多条
        int want = rain
                ? (int) (26 + 300 * Math.pow(it, 1.55))
                : (int) (70 + 170 * Math.pow(it, 1.30));
        if (want < 18) want = 18;
        if (want > WX_MAX) want = WX_MAX;

        if (k != wxLastKind) {
            wxLastKind = k;
            wxLastIt = it;
            wxLive = want;
            for (int i = 0; i < WX_MAX; i++) spawnWx(i, rain, true);
        } else if (Math.abs(it - wxLastIt) > 0.06f) {
            // 雨量等级变了（小雨转暴雨之类）：整批重生成，长度/速度一起换档
            for (int i = 0; i < wxLive; i++) spawnWx(i, rain, true);
        } else if (wxLive < want) {
            for (int i = wxLive; i < want; i++) spawnWx(i, rain, true);
            wxLive = want;
        }
        if (Math.abs(it - wxLastIt) > 0.06f) wxLastIt = it;

        // 天色薄纱：雨偏冷灰、雪偏淡白
        tmpPaint.setShader(null);
        tmpPaint.setStyle(Paint.Style.FILL);
        // 天色薄纱随雨量加深：毛毛雨几乎看不出来，暴雨明显压暗
        tmpPaint.setColor(rain ? (((int) (8 + 30 * it) << 24) | 0x222C38) : 0x10FFFFFF);
        c.drawRect(0f, 0f, vw, vh, tmpPaint);

        // 地面积雪：下雪时一点点厚起来；一旦转成下雨就快速化掉（约 1.5 秒），
        // 不然上一场雪的积雪会一直挂在地面上
        if (rain) snowCover = Math.max(0f, snowCover - dt * 0.65f);
        else snowCover = Math.min(1f, snowCover + dt * 0.032f * (0.60f + 0.40f * it));   // 慢慢积，约 30 秒铺满
        if (snowCover > 0.02f) drawSnowCover(c, snowCover);

        if (rain) {
            // 地面整片都在溅：按固定节奏补圈，保证从左到右整个地面带都有涟漪
            rpEmit += dt;
            float rpGap = 0.070f - 0.052f * it;
            while (rpEmit > rpGap) {
                rpEmit -= rpGap;
                addRipple(rnd.nextFloat() * vw, groundY, 0.85f + rnd.nextFloat() * 0.35f);
            }
            drawRipples(c);
            tmpPaint.setStyle(Paint.Style.STROKE);
            tmpPaint.setStrokeCap(Paint.Cap.ROUND);
            for (int i = 0; i < wxLive; i++) {
                float v = wxV[i];
                float py = wxY[i];
                wxY[i] += v * dt;
                wxX[i] -= v * 0.30f * dt;
                float len = wxS[i];
                // 穿过地面的那一瞬溅一圈涟漪，但雨丝继续往屏幕下方落
                // （近处的雨在镜头前面，整块地面到右下角都要有雨）
                if (py < groundY && wxY[i] >= groundY) addRipple(wxX[i], groundY, 1f);
                // 往左飘出界就从右侧接回来，右侧/右下角才不会长期没雨
                if (wxX[i] < -dp(24)) wxX[i] += vw + dp(48);
                if (wxY[i] > vh + dp(24)) {
                    spawnWx(i, true, false);
                    wxY[i] = -rnd.nextFloat() * vh * 0.3f;
                }
                tmpPaint.setStrokeWidth(Math.max(dp(1.3f), len * 0.050f) * (0.80f + 0.55f * it));
                tmpPaint.setColor(0x9FB6CC);
                int aa = (int) (50 + 55 * it + (85 + 60 * it) * wxP[i]);
                tmpPaint.setAlpha(aa > 255 ? 255 : aa);
                // 雨丝往左上收，与「向下偏左」的运动方向平行，看起来才顺
                c.drawLine(wxX[i], wxY[i] - len, wxX[i] - len * 0.30f, wxY[i], tmpPaint);
            }
            tmpPaint.setStyle(Paint.Style.FILL);
        } else {
            tmpPaint.setStyle(Paint.Style.FILL);
            for (int i = 0; i < wxLive; i++) {
                float v = wxV[i];
                wxY[i] += v * dt;
                wxX[i] += (float) Math.sin(tt * 1.4f + wxS[i]) * dp(22) * dt;
                // 雪片落到雪面（有积雪时落到雪沿）就化掉，再从天上落
                float snowSurf = snowSurfY();
                if (wxY[i] >= snowSurf) {
                    spawnWx(i, false, false);
                    wxY[i] = -dp(12);
                }
                float r = wxP[i];
                tmpPaint.setColor(0xE8F2FF);
                tmpPaint.setAlpha((int) (155 + 95 * (r - Math.floor(r))));
                c.drawCircle(wxX[i], wxY[i], r, tmpPaint);
            }
        }
    }

    /** 初始化一颗雨滴 / 雪花：rain=true 雨丝，randomY=true 铺满整屏避免一开始全从顶上落 */
    private void spawnWx(int i, boolean rain, boolean randomY) {
        // 纯随机散布：x 与 y 都在整屏均匀取，避免网格化留出空档
        wxX[i] = rnd.nextFloat() * vw;
        wxY[i] = randomY ? rnd.nextFloat() * vh : -dp(10);
        float itw = Weather.intensityNow();
        wxS[i] = rain ? vh * (0.012f + 0.030f * itw) * (0.62f + 0.75f * rnd.nextFloat()) : rnd.nextFloat() * 6.28f;
        wxV[i] = rain ? vh * (0.30f + 0.60f * itw) * (0.85f + 0.30f * rnd.nextFloat())
                : vh * (0.045f + rnd.nextFloat() * 0.075f);
        wxP[i] = rain ? 0.45f + rnd.nextFloat() * 0.55f
                : dp(1.9f) + rnd.nextFloat() * dp(3.7f);
    }

    /** 雨点砸到地面：记一圈涟漪（压扁成椭圆，像站在地面上看） */
    private void addRipple(float x, float y, float scale) {
        int i = (rpSeq++) % RIPPLE_MAX;
        rpX[i] = x;
        // 落点在地面带里散布，不要都挤在同一条线上
        rpY[i] = y + (rnd.nextFloat() - 0.45f) * vh * 0.055f;
        // 近大远小：越靠下的圈越大
        rpS[i] = scale * (0.62f + rnd.nextFloat() * 0.85f);
        rpAt[i] = SystemClock.uptimeMillis();
    }

    private void drawRipples(Canvas c) {
        long n = SystemClock.uptimeMillis();
        tmpPaint.setStyle(Paint.Style.STROKE);
        tmpPaint.setStrokeCap(Paint.Cap.ROUND);
        for (int i = 0; i < RIPPLE_MAX; i++) {
            if (rpAt[i] == 0L) continue;
            float life = (n - rpAt[i]) / 640f;
            if (life >= 1f) {
                rpAt[i] = 0L;
                continue;
            }
            float sc = rpS[i];
            float rad = (dp(5f) + dp(30f) * life) * sc;
            tmpPaint.setStrokeWidth(Math.max(dp(1.8f), dp(4.2f) * sc * (1f - life * 0.55f)));
            tmpPaint.setColor(0x8FA6C2);
            tmpPaint.setAlpha((int) (175 * (1f - life) * (1f - life * 0.4f)));
            c.drawOval(new RectF(rpX[i] - rad, rpY[i] - rad * 0.42f,
                    rpX[i] + rad, rpY[i] + rad * 0.42f), tmpPaint);
        }
        tmpPaint.setStrokeCap(Paint.Cap.BUTT);
        tmpPaint.setStyle(Paint.Style.FILL);
    }

    /** 雪沿高度（左右微微起伏，看着像一堆雪而不是一条直线） */
    private float snowEdge(float x, float top, float amp) {
        return top + amp * ((float) Math.sin(x / vw * 6.2f) * 0.7f
                + (float) Math.sin(x / vw * 11.5f + 1.7f) * 0.3f);
    }

    /** 地面积雪：从雪沿到屏底整片白，雪沿只做轻微起伏，不分堆 */
    private void drawSnowCover(Canvas c, float k) {
        float gy = Math.min(groundY, vh - dp(2f));
        // 一开始就要有一层像样的厚度（约 14px 起），不要先冒出一条细白线
        float th = vh * 0.009f + vh * 0.030f * k;   // 薄薄一层：最厚也才约 47px
        float amp = vh * 0.003f + vh * 0.005f * k;
        float top = gy - th;

        // 1) 雪沿上方一小段柔和冷影：浅色底上靠它看出这层雪的厚度
        drawSnowWavyLine(c, top - vh * 0.002f, amp, vh * 0.014f, 0x8FA2BE, (int) (66 * k));

        // 2) 雪体：整片白一直铺到屏底，中间不画任何雪堆
        Path body = new Path();
        body.moveTo(0f, snowEdge(0f, top, amp));
        for (float x = 0f; x <= vw; x += vw / 80f) body.lineTo(x, snowEdge(x, top, amp));
        body.lineTo(vw, vh);
        body.lineTo(0f, vh);
        body.close();
        int ba = (int) (150 + 100 * Math.min(1f, k * 1.6f));
        c.save();
        c.clipPath(body);
        tmpPaint.setShader(new LinearGradient(0, top, 0, vh,
                new int[]{(ba << 24) | 0xEDF3FB, (ba << 24) | 0xF6FAFE,
                        (ba << 24) | 0xFFFFFF},
                new float[]{0f, 0.24f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(0f, top - amp, vw, vh, tmpPaint);
        tmpPaint.setShader(null);
        tmpPaint.setColor(0xFFFFFFFF);
        tmpPaint.setAlpha((int) (200 * Math.min(1f, k * 1.4f)));
        c.drawRect(0f, top + vh * 0.010f, vw, vh, tmpPaint);
        c.restore();

        // 3) 雪沿一条干净的白边
        drawSnowWavyLine(c, top, amp, Math.max(dp(2f), vh * 0.004f), 0xFFFFFF, (int) (238 * k));
    }

    /** 雪花落到的雪面高度（和 drawSnowCover 的厚度一致） */
    private float snowSurfY() {
        if (snowCover <= 0.004f) return groundY;
        return Math.min(groundY, vh - dp(2f)) - (vh * 0.009f + vh * 0.030f * snowCover);
    }

    /** 沿波浪雪沿画一条线 */
    private void drawSnowWavyLine(Canvas c, float y0, float amp, float w, int color, int alpha) {
        Path p = new Path();
        p.moveTo(0f, snowEdge(0f, y0, amp));
        for (float x = 0f; x <= vw; x += vw / 60f) p.lineTo(x, snowEdge(x, y0, amp));
        tmpPaint.setShader(null);
        tmpPaint.setStyle(Paint.Style.STROKE);
        tmpPaint.setStrokeCap(Paint.Cap.ROUND);
        tmpPaint.setStrokeWidth(w);
        tmpPaint.setColor(color);
        tmpPaint.setAlpha(alpha);
        c.drawPath(p, tmpPaint);
        tmpPaint.setStrokeCap(Paint.Cap.BUTT);
        tmpPaint.setStyle(Paint.Style.FILL);
    }
    /* ================= 左右音乐律动灯条 ================= */

    /** 两个 rgb 颜色按 t 线性混合（不含 alpha） */
    private static int lbMix(int c1, int c2, float t) {
        if (t <= 0f) return c1;
        if (t >= 1f) return c2;
        int r = (int) ((c1 >> 16 & 0xFF) + ((c2 >> 16 & 0xFF) - (c1 >> 16 & 0xFF)) * t);
        int g = (int) ((c1 >> 8 & 0xFF) + ((c2 >> 8 & 0xFF) - (c1 >> 8 & 0xFF)) * t);
        int b = (int) ((c1 & 0xFF) + ((c2 & 0xFF) - (c1 & 0xFF)) * t);
        return ((r & 0xFF) << 16) | ((g & 0xFF) << 8) | (b & 0xFF);
    }

    /** 律动灯条强弱：有声音跟音量起伏；安静时低位慢慢呼吸（有录音权限就一直画） */
    private float lbPulse(float t) {
        float e = Math.max(0f, Math.min(1f, AudioBeat.level()));
        float b = Math.max(0f, Math.min(1f, AudioBeat.beat()));
        float s = Math.min(1f, 0.55f * e + 0.45f * b);
        float quiet = 0.30f + 0.08f * (0.5f + 0.5f * (float) Math.sin(t * 2.2f));
        return quiet + (1f - quiet) * s;
    }

    /** 主屏左右两侧的律动灯条入口：全屏/自定义背景都画；悬浮小窗和 1/3 分屏不画 */
    private void drawLightBars(Canvas c, float t) {
        if (!lbOn || lbStyle <= 0 || overlayMode || narrow) return;
        // 只用麦克风：有录音权限就一直画，没权限不画（开关旁徽标显示「未生效」）
        if (!AudioBeat.hasPermission(getContext())) return;
        // 默认浅色壁纸（薰衣草雾·白天）：浅底上光条会糊掉，先在两侧垫一层很淡的深色边影，灯条才亮得出来
        boolean lightBg = !videoBg && !customBg && colorIdx == 0 && bgK > 0.99f;
        lbGain = lightBg ? 1.45f : 1f;
        if (lightBg) {
            if (lbDarkL == null || lbDW != vw || lbDH != vh) {
                float bw = vw * 0.090f;
                int[] cs = {0x66161228, 0x2A161228, 0x00161228};
                float[] pp = {0f, 0.45f, 1f};
                lbDarkL = new LinearGradient(0, 0, bw, 0, cs, pp, Shader.TileMode.CLAMP);
                lbDarkR = new LinearGradient(vw, 0, vw - bw, 0, cs, pp, Shader.TileMode.CLAMP);
                lbDW = vw;
                lbDH = vh;
            }
            tmpPaint.setStyle(Paint.Style.FILL);
            tmpPaint.setAlpha(255);
            tmpPaint.setShader(lbDarkL);
            c.drawRect(0, 0, vw * 0.090f, vh, tmpPaint);
            tmpPaint.setShader(lbDarkR);
            c.drawRect(vw - vw * 0.090f, 0, vw, vh, tmpPaint);
            tmpPaint.setShader(null);
        }
        float pulse = lbPulse(t);
        switch (lbStyle) {
            case 1: drawLbNeon(c, t, pulse); break;
            case 2: drawLbAurora(c, t, pulse); break;
            case 3: drawLbStars(c, t, pulse); break;
            case 4: drawLbLines(c, t, pulse); break;
        }
        tmpPaint.setShader(null);
        tmpPaint.setAlpha(255);
        tmpPaint.setStyle(Paint.Style.FILL);
    }

    /* ---- A 霓虹分段灯柱：左右各 14 段圆角短条，从下往上按节拍点亮，青→粉渐变 ---- */
    private static final float[] LB_NEON_V = {
            0.92f, 0.78f, 0.95f, 0.62f, 0.84f, 0.50f, 0.90f,
            0.70f, 0.55f, 0.86f, 0.74f, 0.64f, 0.58f, 0.68f};

    private void drawLbNeon(Canvas c, float t, float pulse) {
        final int n = 14;
        float segH = vh * 0.030f;
        float gap = vh * 0.013f;
        float total = n * segH + (n - 1) * gap;
        float y0 = (vh - total) * 0.5f;
        float bw = vh * 0.0278f;          // 720 高约 20px，贴边不压到左上角时间
        float xL = vh * 0.0194f;
        float rad = segH * 0.46f;
        int cBot = 0x3EF2FF, cTop = 0xFF5FD2;   // 底青 → 顶粉
        tmpPaint.setShader(null);
        tmpPaint.setStyle(Paint.Style.FILL);
        for (int side = 0; side < 2; side++) {
            float x = side == 0 ? xL : vw - xL - bw;
            // 三遍叠柔光：外圈大而淡、中圈稍亮、本体实色
            for (int pass = 0; pass < 3; pass++) {
                float grow = pass == 0 ? vh * 0.014f : (pass == 1 ? vh * 0.0055f : 0f);
                float amul = pass == 0 ? 0.09f : (pass == 1 ? 0.18f : 1f);
                for (int i = 0; i < n; i++) {
                    float wave = 0.5f + 0.5f * (float) Math.sin(t * 2.6f - i * 0.62f + (side == 0 ? 0f : 0.9f));
                    float scale = Math.min(1f, 0.30f + 0.95f * pulse + 0.30f * wave * pulse);
                    float lvl = LB_NEON_V[i] * n * scale;
                    float on = Math.max(0f, Math.min(1f, lvl - i));   // 1=整段亮，0=灭，中间=渐亮
                    if (on <= 0f && pass < 2) continue;
                    float y = y0 + (n - 1 - i) * (segH + gap);
                    int col = lbMix(cBot, cTop, i / (float) (n - 1));
                    int a = on > 0f ? (int) (255f * amul * on) : 18;
                    if (a <= 0) continue;
                    tmpPaint.setColor((a << 24) | col);
                    float gy = grow * 0.7f;
                    lbTmp.set(x - grow, y - gy, x + bw + grow, y + segH + gy);
                    c.drawRoundRect(lbTmp, rad + grow, rad + grow, tmpPaint);
                }
            }
        }
    }

    /* ---- F 极光边晕：无形状，贴边柔光渐变（青→紫→粉），很淡，随节拍呼吸 ---- */
    private static final int LB_F_STRIPS = 14;

    private void drawLbAurora(Canvas c, float t, float pulse) {
        final int ns = LB_F_STRIPS;
        float bw = vw * 0.050f;
        if (lbFShaders == null || lbFW != vw || lbFH != vh) {
            lbFShaders = new LinearGradient[ns * 2];
            int cy = 0x5AC8FF, pu = 0xA078FF, pk = 0xFF82C8;
            float[] pp = {0f, 1f / 6f, 2f / 6f, 0.5f, 4f / 6f, 5f / 6f, 1f};
            for (int side = 0; side < 2; side++) {
                for (int k = 0; k < ns; k++) {
                    float fa = (float) Math.pow(1f - (k + 0.5f) / ns, 1.9f);
                    int[] cc = new int[7];
                    for (int s = 0; s < 7; s++) {
                        float ty = pp[s];
                        int col = lbMix(lbMix(cy, pu, Math.min(1f, ty * 2f)), pk, Math.max(0f, (ty - 0.5f) * 2f));
                        float mod = 0.55f + 0.45f * (float) Math.sin(ty * Math.PI * 2.0 + (side == 0 ? 0.6f : 2.1f));
                        int a = (int) (130f * fa * mod);
                        cc[s] = (Math.max(0, Math.min(255, a)) << 24) | col;
                    }
                    lbFShaders[side * ns + k] = new LinearGradient(0, 0, 0, vh, cc, pp,
                            Shader.TileMode.CLAMP);
                }
            }
            lbFW = vw;
            lbFH = vh;
        }
        tmpPaint.setShader(null);
        tmpPaint.setStyle(Paint.Style.FILL);
        for (int side = 0; side < 2; side++) {
            for (int k = 0; k < ns; k++) {
                float x0 = side == 0 ? k * bw / ns : vw - (k + 1) * bw / ns;
                float x1 = side == 0 ? (k + 1) * bw / ns : vw - k * bw / ns;
                float b = 0.70f + 0.30f * (float) Math.sin(t * (1.1f + 0.5f * pulse)
                        + (side == 0 ? 0f : 1.5f) + k * 0.05f);
                int aa = (int) (255f * (0.50f + 0.50f * pulse) * b * lbGain);
                tmpPaint.setShader(lbFShaders[side * ns + k]);
                tmpPaint.setAlpha(Math.max(0, Math.min(255, aa)));
                c.drawRect(x0, 0, x1, vh, tmpPaint);
            }
        }
        tmpPaint.setAlpha(255);
        tmpPaint.setShader(null);
    }

    /* ---- J 星尘：边缘附近细小星点，各自按不同节奏随机明灭 ---- */
    private void lbInitStars() {
        if (lbStarFx != null) return;
        int n = LB_STARS * 2;
        lbStarFx = new float[n];
        lbStarFy = new float[n];
        lbStarR = new float[n];
        lbStarA = new float[n];
        lbStarPh = new float[n];
        lbStarSp = new float[n];
        lbStarC = new int[n];
        java.util.Random r = new java.util.Random(21);   // 固定种子：星点位置每次启动都一样
        int[] pal = {0xFFC8E6FF, 0xFFDCBEFF, 0xFFB4F5EB, 0xFFFFFFFF};
        float[] rr = {0.9f, 1.1f, 1.4f, 1.8f, 2.3f};
        int idx = 0;
        for (int side = 0; side < 2; side++) {
            for (int i = 0; i < LB_STARS; i++) {
                float fx = (float) Math.pow(r.nextFloat(), 1.7f);   // 越靠边越密
                float fy = 0.05f + 0.90f * r.nextFloat();
                float rad = rr[r.nextInt(rr.length)];
                int al = 50 + r.nextInt(161);
                int col = pal[r.nextInt(pal.length)];
                lbStarFx[idx] = fx;
                lbStarFy[idx] = fy;
                lbStarR[idx] = rad;
                lbStarA[idx] = al;
                lbStarC[idx] = col;
                lbStarPh[idx] = r.nextFloat() * TAU;
                lbStarSp[idx] = 0.8f + r.nextFloat() * 1.8f;
                idx++;
            }
        }
    }

    private void drawLbStars(Canvas c, float t, float pulse) {
        lbInitStars();
        float sc = vh / 720f;
        tmpPaint.setShader(null);
        tmpPaint.setStyle(Paint.Style.FILL);
        for (int i = 0; i < LB_STARS * 2; i++) {
            float xin = vh * 0.020f + lbStarFx[i] * vw * 0.080f;
            float x = (i < LB_STARS) ? xin : vw - xin;
            float y = lbStarFy[i] * vh;
            float r = Math.max(0.9f, lbStarR[i] * sc);
            float tw = 0.5f + 0.5f * (float) Math.sin(t * lbStarSp[i] + lbStarPh[i]);
            float a = lbStarA[i] * (0.18f + 0.82f * tw * tw) * (0.40f + 0.60f * pulse) * lbGain;
            int rgb = lbStarC[i] & 0xFFFFFF;
            int aa = (int) Math.min(255f, a);
            if (aa <= 0) continue;
            // 外圈柔光 + 星点本体
            tmpPaint.setColor(((int) (aa * 0.28f) << 24) | rgb);
            c.drawCircle(x, y, r * 2.4f, tmpPaint);
            tmpPaint.setColor((aa << 24) | rgb);
            c.drawCircle(x, y, r, tmpPaint);
            if (lbStarR[i] > 2.0f) {          // 大星点带十字星芒
                int ca = (int) (aa * 0.45f);
                tmpPaint.setColor((ca << 24) | rgb);
                tmpPaint.setStyle(Paint.Style.STROKE);
                tmpPaint.setStrokeWidth(Math.max(1f, sc));
                c.drawLine(x - r * 3f, y, x + r * 3f, y, tmpPaint);
                c.drawLine(x, y - r * 3f, x, y + r * 3f, tmpPaint);
                tmpPaint.setStyle(Paint.Style.FILL);
            }
        }
    }

    /* ---- R 三线律动：白 / 青 / 粉三条细光线错位上下滑动，中段最亮、两头渐隐 ---- */
    private static final float[][] LB_R_SPEC = {
            // 离边距离(720基准) 长度起 长度止 相位 颜色
            {10f, 0.18f, 0.62f, 0.0f, 0xFFFFFF},
            {20f, 0.30f, 0.78f, 1.6f, 0x78E6FF},
            {30f, 0.12f, 0.50f, 3.2f, 0xFF8CD2}};

    private void lbInitLines() {
        if (lbRShaders != null) return;
        lbRShaders = new LinearGradient[3];
        float[] st = {0f, 0.06f, 0.16f, 0.32f, 0.5f, 0.68f, 0.84f, 0.94f, 1f};
        for (int i = 0; i < 3; i++) {
            int rgb = ((int) LB_R_SPEC[i][4]) & 0xFFFFFF;
            int[] cs = new int[st.length];
            for (int s = 0; s < st.length; s++) {
                float env = (float) Math.pow(Math.max(0f, (float) Math.sin(Math.PI * st[s])), 0.8f);
                cs[s] = ((int) (215f * env) << 24) | rgb;
            }
            lbRShaders[i] = new LinearGradient(0f, 0f, 0f, 1f, cs, st, Shader.TileMode.CLAMP);
        }
    }

    private void drawLbLines(Canvas c, float t, float pulse) {
        lbInitLines();
        float sc = vh / 720f;
        float lw = Math.max(2f, 3f * sc);
        float speed = 0.55f + 0.45f * pulse;
        tmpPaint.setShader(null);
        tmpPaint.setStyle(Paint.Style.FILL);
        for (int side = 0; side < 2; side++) {
            for (int i = 0; i < 3; i++) {
                float[] sp = LB_R_SPEC[i];
                float off = sp[0] * sc;
                float sway = (float) Math.sin(sp[3] + (side == 0 ? 0f : 1.0f) + t * speed);
                float cy = vh * (sp[1] + sp[2]) * 0.5f + vh * 0.05f * sway;
                float lenK = 0.88f + 0.12f * (float) Math.sin(t * (0.9f + 0.5f * pulse) + sp[3] * 1.7f
                        + (side == 0 ? 0f : 0.7f));
                float hh = vh * (sp[2] - sp[1]) * 0.5f * lenK;
                float top = cy - hh, bot = cy + hh;
                float x = side == 0 ? off : vw - off - lw;
                float alphaK = 255f * (0.50f + 0.50f * pulse) * (0.82f + 0.18f * (0.5f + 0.5f * sway)) * lbGain;
                // 三遍叠柔光：宽而淡 → 中 → 本体
                for (int pass = 0; pass < 3; pass++) {
                    float w = pass == 0 ? lw * 5.0f : (pass == 1 ? lw * 2.4f : lw);
                    float pa = pass == 0 ? alphaK * 0.20f : (pass == 1 ? alphaK * 0.42f : alphaK);
                    tmpPaint.setShader(lbRShaders[i]);
                    tmpPaint.setAlpha(Math.max(0, Math.min(255, (int) pa)));
                    c.save();
                    c.translate(x - (w - lw) * 0.5f, top);
                    c.scale(w, bot - top);            // 局部坐标 0~1 铺满整条线
                    c.drawRect(0f, 0f, 1f, 1f, tmpPaint);
                    c.restore();
                }
            }
        }
        tmpPaint.setAlpha(255);
        tmpPaint.setShader(null);
    }

    /* ================= 设置页 ================= */

    private static final int SET_ROWS = 15;   // 设置页行数
    private static final String[] FONT_NAME = {"默认", "马善政", "志莽行书", "龙藏", "刘建毛草"};
    private static final String[] POS_NAME = {"左上", "左下", "中上", "右下", "右上"};
    private static final int SET_GRP = 0xFF9C9689;      // 分组标题
    private static final int SET_LABEL = 0xFF2E2B25;    // 行标题
    private static final int SET_TRACK = 0xFFE5E1D7;    // 滑块底轨
    private static final int SET_ACCENT = 0xFFF0B429;   // 强调色（暖黄）
    private static final int SET_ROW = 0xFFFFFFFF;      // 组内白条

    /** 设置面板：平时不透明；拖动滑块时整块变半透明，让后面的时间/歌词/悬浮萌宠露出来实时变化 */
    private void drawSettingsCard(Canvas c) {
        // 灯条开着但还没给录音权限：进设置页时自动要一次授权，不然采集起不来
        if (lbOn && !lbPermAsked && !overlayMode) {
            Context pcx = getContext();
            if (!AudioBeat.hasPermission(pcx)) {
                lbPermAsked = true;
                if (pcx instanceof Activity) {
                    try {
                        ((Activity) pcx).requestPermissions(
                                new String[]{"android.permission.RECORD_AUDIO"}, 0x5A11);
                    } catch (Throwable ignore) { }
                }
            }
        }
        // 拖滑块时、或刚点完字体缩略图后 1.6 秒内，整张卡半透明，好让背后的歌词/时间实时露出来
        boolean dragging = setRow > 0
                || (setFontPreviewAt > 0L && now - setFontPreviewAt < 1600L);
        float cw = vw * 0.62f, ch = vh * 0.84f;
        RectF r = new RectF(vw * 0.5f - cw * 0.5f, vh * 0.5f - ch * 0.5f,
                vw * 0.5f + cw * 0.5f, vh * 0.5f + ch * 0.5f);

        // 卡片：底部投影 + 浅灰底
        tmpPaint.setShader(null);
        tmpPaint.setStyle(Paint.Style.FILL);
        tmpPaint.setColor(dragging ? 0x1A000000 : 0x2E000000);
        c.drawRoundRect(new RectF(r.left, r.top + dp(7), r.right, r.bottom + dp(9)),
                dp(30), dp(30), tmpPaint);
        tmpPaint.setColor(dragging ? 0x8CF3F2EF : 0xFFF3F2EF);
        c.drawRoundRect(r, dp(30), dp(30), tmpPaint);

        // 右上角「×」关闭框：退出设置页只认这颗，点空白不退出
        float csz = vh * 0.052f;
        float cpad = cw * 0.055f;
        setClose.set(r.right - cpad - csz, r.top + cpad * 0.55f,
                r.right - cpad, r.top + cpad * 0.55f + csz);
        tmpPaint.setStyle(Paint.Style.FILL);
        tmpPaint.setColor(dragging ? 0x14000000 : 0x12000000);
        c.drawRoundRect(setClose, dp(12), dp(12), tmpPaint);
        tmpPaint.setStyle(Paint.Style.STROKE);
        tmpPaint.setStrokeWidth(dp(1.4f));
        tmpPaint.setColor(0x33000000);
        c.drawRoundRect(setClose, dp(12), dp(12), tmpPaint);
        tmpPaint.setStyle(Paint.Style.STROKE);
        tmpPaint.setStrokeWidth(dp(2.4f));
        tmpPaint.setStrokeCap(Paint.Cap.ROUND);
        tmpPaint.setColor(dragging ? 0xB32E2B25 : 0xFF2E2B25);
        float cxm = (setClose.left + setClose.right) * 0.5f;
        float cym = (setClose.top + setClose.bottom) * 0.5f;
        float cxr = csz * 0.26f;
        c.drawLine(cxm - cxr, cym - cxr, cxm + cxr, cym + cxr, tmpPaint);
        c.drawLine(cxm - cxr, cym + cxr, cxm + cxr, cym - cxr, tmpPaint);
        tmpPaint.setStrokeCap(Paint.Cap.BUTT);
        tmpPaint.setStyle(Paint.Style.FILL);

        // 噜噜趴在卡顶，头在上沿外、小爪搭在卡面上，下沿紧贴「设置」二字
        Bitmap lu = resBmp(R.drawable.lulu_probe);
        if (lu != null && !lu.isRecycled()) {
            int sw = lu.getWidth();
            int sh = (int) (lu.getHeight() * 0.80f);
            float dh = vh * 0.095f;
            float dw = dh * sw / (float) sh;
            float lb = r.top + vh * 0.042f;
            float ll = r.centerX() - dw * 0.5f;
            c.drawBitmap(lu, new Rect(0, 0, sw, sh),
                    new RectF(ll, lb - dh, ll + dw, lb), petPaint);
        }

        // 标题
        tmpPaint.setTypeface(cuteFace != null ? cuteFace : Typeface.DEFAULT_BOLD);
        tmpPaint.setTextAlign(Paint.Align.CENTER);
        tmpPaint.setTextSize(vh * 0.048f);
        tmpPaint.setColor(dragging ? 0xB32E2B25 : SET_LABEL);
        Paint.FontMetrics tfm = tmpPaint.getFontMetrics();
        float ty = r.top + vh * 0.058f;
        c.drawText("设置", r.centerX(), ty - (tfm.ascent + tfm.descent) * 0.5f, tmpPaint);
        float pad = cw * 0.055f;
        float x0 = r.left + pad, x1 = r.right - pad;
        float y0 = ty + vh * 0.052f;
        float gtH = vh * 0.032f;
        float rh = vh * 0.072f;     // 行高 7.2%，一屏放得下更多行，装不下的靠上下滑
        float rgap = vh * 0.0045f;

        // 底部两个按钮并排钉在卡底：左「检查更新」（暖黄主按钮）、右「恢复默认设置」；装不下的行在上面滚出来看
        float bhRest = vh * 0.062f;
        float gapUpd = vh * 0.010f;
        float halfUpd = (x1 - x0 - gapUpd) * 0.5f;
        float bTop = r.bottom - vh * 0.030f - bhRest;
        float bBot = r.bottom - vh * 0.030f;
        setUpdate.set(x0, bTop, x0 + halfUpd, bBot);
        setReset.set(x1 - halfUpd, bTop, x1, bBot);
        setContentTop = y0;
        setContentBottom = bTop - vh * 0.008f;

        int[] grp = {0, 0, 0, 0, 0, 0, 1, 1, 1, 2, 2, 2, 2, 3, 3};
        int[] ic = {0, 1, 7, 8, 13, 12, 2, 3, 9, 4, 4, 10, 11, 5, 6};
        String[] gt = {"歌词", "时间", "悬浮", "天气"};
        String[] nm = {"歌词显示", "歌词调节大小", "歌词锁定", "歌词字体", "歌词颜色", "律动灯条",
                "时间调节大小", "日期调节大小", "时间位置",
                "退后台悬浮萌宠", "后台悬浮萌宠调节大小", "退后台走动", "走动速度",
                "天气特效", "效果预览"};

        // 先估总高，算最大滚动量
        float totalH = 0f;
        int pc0 = -1;
        for (int i = 0; i < SET_ROWS; i++) {
            if (grp[i] != pc0) {
                pc0 = grp[i];
                totalH += gtH;
            }
            totalH += rh + rgap;
            if (i == 3 && setExpand == 1) totalH += fontCardH();
            if (i == 4 && setExpand == 3) totalH += colorCardH();
            if (i == 5 && lbOn) totalH += lbCardH();
            if (i == 8 && setExpand == 2) totalH += posCardH();
        }
        float viewH = Math.max(1f, setContentBottom - setContentTop);
        setMaxScroll = Math.max(0f, totalH + vh * 0.006f - viewH);
        if (setScroll > setMaxScroll) setScroll = setMaxScroll;
        if (setScroll < 0f) setScroll = 0f;

        c.save();
        c.clipRect(x0 - dp(8f), setContentTop - dp(6f), x1 + dp(8f), setContentBottom + dp(6f));
        float y = y0 - setScroll;
        int cur = -1;
        for (int i = 0; i < SET_ROWS; i++) {
            if (grp[i] != cur) {
                cur = grp[i];
                tmpPaint.setShader(null);
                tmpPaint.setTypeface(tfMed());
                tmpPaint.setTextAlign(Paint.Align.LEFT);
                tmpPaint.setTextSize(vh * 0.0185f);
                tmpPaint.setColor(dragging ? 0x739C9689 : SET_GRP);
                Paint.FontMetrics gfm = tmpPaint.getFontMetrics();
                c.drawText(gt[cur], x0 + dp(4),
                        y + gtH * 0.66f - (gfm.ascent + gfm.descent) * 0.5f, tmpPaint);
                y += gtH;
            }
            RectF row = new RectF(x0, y, x1, y + rh);
            setRowRect[i].set(row);
            boolean hot = (sliderRowOf(i) > 0 && sliderRowOf(i) == setRow);

            tmpPaint.setStyle(Paint.Style.FILL);
            tmpPaint.setShader(null);
            tmpPaint.setColor(dragging ? 0x14000000 : 0x12000000);
            c.drawRoundRect(new RectF(row.left, row.top + dp(3), row.right, row.bottom + dp(3)),
                    dp(16), dp(16), tmpPaint);
            tmpPaint.setColor(dragging ? 0x7CFFFFFF : SET_ROW);
            c.drawRoundRect(row, dp(16), dp(16), tmpPaint);
            if (hot) {
                tmpPaint.setStyle(Paint.Style.STROKE);
                tmpPaint.setStrokeWidth(dp(2.4f));
                tmpPaint.setColor(SET_ACCENT);
                c.drawRoundRect(row, dp(16), dp(16), tmpPaint);
                tmpPaint.setStyle(Paint.Style.FILL);
            }

            // 左侧图标 + 行标题
            float ir = vh * 0.0155f;
            float icx = row.left + dp(18) + ir, icy = row.centerY();
            drawSetIcon(c, ic[i], icx, icy, ir, dragging ? 0x738A8478 : 0xFF8A8478);
            tmpPaint.setTypeface(tfMed());
            tmpPaint.setTextAlign(Paint.Align.LEFT);
            tmpPaint.setTextSize(vh * 0.0225f);
            tmpPaint.setColor(dragging ? 0xEB2E2B25 : SET_LABEL);
            Paint.FontMetrics lfm = tmpPaint.getFontMetrics();
            c.drawText(nm[i], icx + ir + dp(12),
                    row.centerY() - (lfm.ascent + lfm.descent) * 0.5f, tmpPaint);

            if (i == 0 || i == 2 || i == 5 || i == 9 || i == 11 || i == 13) {
                // 右：状态徽标 + 开关
                boolean on = (i == 0) ? lyricOn : (i == 2 ? lyricLock : (i == 5 ? lbOn
                        : (i == 9 ? floatOn : (i == 11 ? walkOn : wxOn))));
                float sh = vh * 0.042f, swd = sh * 1.85f;
                float sr = row.right - dp(16);
                RectF swr = (i == 0) ? setSwitch
                        : (i == 2 ? setLyricLockSwitch : (i == 5 ? setLbSwitch
                        : (i == 9 ? setFloatSwitch
                        : (i == 11 ? setWalkSwitch : setWxSwitch))));
                swr.set(sr - swd, row.centerY() - sh * 0.5f, sr, row.centerY() + sh * 0.5f);
                tmpPaint.setColor(on ? 0xFF34C759 : 0xFFD6D1C6);
                c.drawRoundRect(swr, sh * 0.5f, sh * 0.5f, tmpPaint);
                float kr = sh * 0.5f - dp(3);
                float kx = on ? swr.right - kr - dp(3) : swr.left + kr + dp(3);
                tmpPaint.setColor(0xFFFFFFFF);
                c.drawCircle(kx, swr.centerY(), kr, tmpPaint);

                boolean good;
                String bt;
                if (i == 0) {
                    good = XuiMedia.ok();
                    bt = good ? "已连接" : "未连接";
                } else if (i == 2) {
                    good = lyricLock;
                    bt = lyricLock ? "已锁定" : "可拖动";
                } else if (i == 9) {
                    boolean perm = false;
                    try {
                        perm = Settings.canDrawOverlays(getContext());
                    } catch (Throwable ignore) {
                    }
                    good = floatOn && perm;
                    if (!floatOn) bt = "已关闭";
                    else if (!perm) bt = "缺悬浮窗权限";
                    else bt = "已生效";
                } else if (i == 5) {
                    // 律动灯条：v3.0.30 起只用麦克风，徽标只看有没有录音权限
                    good = lbOn && AudioBeat.hasPermission(getContext());
                    if (!lbOn) bt = "已关闭";
                    else if (good) bt = "已生效";
                    else bt = "未生效";
                } else if (i == 11) {
                    // 退后台走动：悬浮关掉时它自然不会动，这里如实写清楚
                    boolean perm = false;
                    try {
                        perm = Settings.canDrawOverlays(getContext());
                    } catch (Throwable ignore) {
                    }
                    good = walkOn && floatOn && perm;
                    if (!floatOn) bt = "悬浮已关";
                    else if (!walkOn) bt = "已关闭";
                    else if (!perm) bt = "缺悬浮窗权限";
                    else bt = "已生效";
                } else {
                    int kn = Weather.kindNow();
                    good = wxOn && kn != Weather.NONE;
                    String ct = Weather.cityNow();
                    String st;
                    if (!wxOn) st = "已关闭";
                    else if (Weather.previewing()) st = "预览中";
                    else if (kn == Weather.RAIN) st = "雨·已生效";
                    else if (kn == Weather.SNOW) st = "雪·已生效";
                    else st = "无降水";
                    bt = (ct.length() > 0 ? ct + " " : "") + st;
                }
                tmpPaint.setTypeface(tfMed());
                tmpPaint.setTextSize(vh * 0.0155f);
                float bw = tmpPaint.measureText(bt) + dp(32);
                float bh = vh * 0.034f;
                RectF bgr = (i == 0) ? setBadge
                        : (i == 2 ? setLyricLockBadge : (i == 5 ? setLbBadge
                        : (i == 9 ? setFloatBadge
                        : (i == 11 ? setWalkBadge : setWxBadge))));
                bgr.set(swr.left - dp(12) - bw, row.centerY() - bh * 0.5f,
                        swr.left - dp(12), row.centerY() + bh * 0.5f);
                int bg = good ? 0xFFE6F7E8 : 0xFFFFEFD8;
                int fg = good ? 0xFF1F9C4A : 0xFFB96A0B;
                int dot = good ? 0xFF24A854 : 0xFFE98C14;
                if (dragging) {
                    bg = (bg & 0x00FFFFFF) | 0x66000000;
                    fg = (fg & 0x00FFFFFF) | 0x99000000;
                    dot = (dot & 0x00FFFFFF) | 0x99000000;
                }
                tmpPaint.setColor(bg);
                c.drawRoundRect(bgr, bh * 0.5f, bh * 0.5f, tmpPaint);
                tmpPaint.setColor(dot);
                c.drawCircle(bgr.left + dp(10), row.centerY(), dp(3f), tmpPaint);
                tmpPaint.setColor(fg);
                Paint.FontMetrics bfm = tmpPaint.getFontMetrics();
                c.drawText(bt, bgr.left + dp(17),
                        row.centerY() - (bfm.ascent + bfm.descent) * 0.5f, tmpPaint);
            } else if (i == 3 || i == 4 || i == 8) {
                // 选择行：右边显示当前值 + 箭头，点整行就地展开（不做二级页）
                String val = (i == 3) ? FONT_NAME[Math.max(0, Math.min(4, fontIdx))]
                        : (i == 4 ? LYRIC_COLOR_NAME[Math.max(0, Math.min(4, lyricColorIdx))]
                        : POS_NAME[Math.max(0, Math.min(4, pPos))]);
                boolean open = (i == 3) ? (setExpand == 1) : (i == 4 ? (setExpand == 3) : (setExpand == 2));
                tmpPaint.setTypeface(tfMed());
                tmpPaint.setTextSize(vh * 0.0165f);
                float vw0 = tmpPaint.measureText(val);
                float cwd2 = vw0 + dp(30);
                float chh2 = vh * 0.034f;
                float ax = row.right - dp(18);
                RectF vrect = new RectF(ax - dp(16) - cwd2, row.centerY() - chh2 * 0.5f,
                        ax - dp(16), row.centerY() + chh2 * 0.5f);
                tmpPaint.setColor(open ? SET_ACCENT : 0xFFF7F5EF);
                c.drawRoundRect(vrect, chh2 * 0.5f, chh2 * 0.5f, tmpPaint);
                tmpPaint.setColor(open ? 0xFF4A3A10 : 0xFF5C574C);
                tmpPaint.setTextAlign(Paint.Align.CENTER);
                Paint.FontMetrics vfm = tmpPaint.getFontMetrics();
                c.drawText(val, vrect.centerX(), row.centerY() - (vfm.ascent + vfm.descent) * 0.5f, tmpPaint);
                tmpPaint.setTextAlign(Paint.Align.LEFT);
                // 小箭头：收起朝右、展开朝上
                float ar = vh * 0.0068f;
                float ay = row.centerY();
                tmpPaint.setStyle(Paint.Style.STROKE);
                tmpPaint.setStrokeWidth(dp(1.7f));
                tmpPaint.setColor(0xFF8A8478);
                if (open) {
                    c.drawLine(ax - ar * 0.6f, ay + ar * 0.3f, ax, ay - ar * 0.6f, tmpPaint);
                    c.drawLine(ax, ay - ar * 0.6f, ax + ar * 0.6f, ay + ar * 0.3f, tmpPaint);
                } else {
                    c.drawLine(ax - ar * 0.3f, ay - ar * 0.6f, ax + ar * 0.6f, ay, tmpPaint);
                    c.drawLine(ax + ar * 0.6f, ay, ax - ar * 0.3f, ay + ar * 0.6f, tmpPaint);
                }
                tmpPaint.setStyle(Paint.Style.FILL);
            } else if (i == 12) {
                // 走动速度：慢 / 中 / 快 三颗胶囊，点一下立刻生效
                float chh = vh * 0.040f;
                float cwid = vh * 0.050f;
                float gap2 = dp(8);
                float crr = row.right - dp(16);
                RectF c3 = new RectF(crr - cwid, row.centerY() - chh * 0.5f, crr, row.centerY() + chh * 0.5f);
                RectF c2 = new RectF(c3.left - gap2 - cwid, c3.top, c3.left - gap2, c3.bottom);
                RectF c1 = new RectF(c2.left - gap2 - cwid, c2.top, c2.left - gap2, c2.bottom);
                setChipSlow.set(c1);
                setChipMid.set(c2);
                setChipFast.set(c3);
                RectF[] crs = {c1, c2, c3};
                String[] cn = {"慢", "中", "快"};
                for (int k = 0; k < 3; k++) {
                    boolean act = (walkSpeed == k);
                    tmpPaint.setStyle(Paint.Style.FILL);
                    tmpPaint.setShader(null);
                    tmpPaint.setColor(act ? SET_ACCENT : (dragging ? 0x66FFFFFF : 0xFFF7F5EF));
                    c.drawRoundRect(crs[k], chh * 0.5f, chh * 0.5f, tmpPaint);
                    if (!act) {
                        tmpPaint.setStyle(Paint.Style.STROKE);
                        tmpPaint.setStrokeWidth(dp(1.3f));
                        tmpPaint.setColor(dragging ? 0x66C9C3B6 : 0xFFC9C3B6);
                        c.drawRoundRect(crs[k], chh * 0.5f, chh * 0.5f, tmpPaint);
                        tmpPaint.setStyle(Paint.Style.FILL);
                    }
                    tmpPaint.setTypeface(tfMed());
                    tmpPaint.setTextAlign(Paint.Align.CENTER);
                    tmpPaint.setTextSize(vh * 0.018f);
                    tmpPaint.setColor(act ? 0xFF4A3A10 : (dragging ? 0x992E2B25 : 0xFF2E2B25));
                    Paint.FontMetrics cfm = tmpPaint.getFontMetrics();
                    c.drawText(cn[k], crs[k].centerX(),
                            crs[k].centerY() - (cfm.ascent + cfm.descent) * 0.5f, tmpPaint);
                    tmpPaint.setTextAlign(Paint.Align.LEFT);
                }
            } else if (i == 14) {
                // 效果预览：下雨 / 下雪两颗胶囊，点了强制飘 15 秒
                float chh = vh * 0.040f;
                float cwid = vh * 0.068f;
                float gap2 = dp(10);
                float crr = row.right - dp(16);
                RectF c2 = new RectF(crr - cwid, row.centerY() - chh * 0.5f, crr, row.centerY() + chh * 0.5f);
                RectF c1 = new RectF(c2.left - gap2 - cwid, c2.top, c2.left - gap2, c2.bottom);
                setChipRain.set(c1);
                setChipSnow.set(c2);
                RectF[] crs = {c1, c2};
                String[] cn = {"下雨", "下雪"};
                int[] ck = {Weather.RAIN, Weather.SNOW};
                for (int k = 0; k < 2; k++) {
                    boolean act = Weather.previewing() && Weather.kindNow() == ck[k];
                    tmpPaint.setStyle(Paint.Style.FILL);
                    tmpPaint.setShader(null);
                    tmpPaint.setColor(act ? SET_ACCENT : (dragging ? 0x66FFFFFF : 0xFFF7F5EF));
                    c.drawRoundRect(crs[k], chh * 0.5f, chh * 0.5f, tmpPaint);
                    if (!act) {
                        tmpPaint.setStyle(Paint.Style.STROKE);
                        tmpPaint.setStrokeWidth(dp(1.3f));
                        tmpPaint.setColor(dragging ? 0x66C9C3B6 : 0xFFC9C3B6);
                        c.drawRoundRect(crs[k], chh * 0.5f, chh * 0.5f, tmpPaint);
                        tmpPaint.setStyle(Paint.Style.FILL);
                    }
                    tmpPaint.setTypeface(tfMed());
                    tmpPaint.setTextAlign(Paint.Align.CENTER);
                    tmpPaint.setTextSize(vh * 0.018f);
                    tmpPaint.setColor(act ? 0xFF4A3A10 : (dragging ? 0x992E2B25 : 0xFF2E2B25));
                    Paint.FontMetrics cfm = tmpPaint.getFontMetrics();
                    c.drawText(cn[k], crs[k].centerX(),
                            crs[k].centerY() - (cfm.ascent + cfm.descent) * 0.5f, tmpPaint);
                    tmpPaint.setTextAlign(Paint.Align.LEFT);
                }
            } else {
                // 右：滑块（轨道后面不放数值，拖的时候看真界面变化）
                float kr2 = vh * 0.0155f;
                float trackRight = row.right - dp(18) - kr2;
                float trackW = (x1 - x0) * 0.34f;
                float trackLeft = trackRight - trackW;
                int rn = sliderRowOf(i);
                RectF track = (rn > 0) ? trackFor(rn) : null;
                if (track == null) track = setTrack1;
                track.set(trackLeft, row.centerY() - dp(3f), trackRight, row.centerY() + dp(3f));
                tmpPaint.setColor(dragging ? 0x66E5E1D7 : SET_TRACK);
                c.drawRoundRect(track, dp(3f), dp(3f), tmpPaint);
                float rt = setRatio(rn);
                float knobX = trackLeft + trackW * rt;
                tmpPaint.setColor(dragging ? 0x99F0B429 : SET_ACCENT);
                if (knobX > trackLeft + dp(3f)) {
                    c.drawRoundRect(new RectF(trackLeft, track.top, knobX, track.bottom),
                            dp(3f), dp(3f), tmpPaint);
                }
                tmpPaint.setColor(0xFFFFFFFF);
                c.drawCircle(knobX, row.centerY(), kr2, tmpPaint);
                tmpPaint.setColor(SET_ACCENT);
                tmpPaint.setStyle(Paint.Style.STROKE);
                tmpPaint.setStrokeWidth(dp(2.6f));
                c.drawCircle(knobX, row.centerY(), kr2, tmpPaint);
                tmpPaint.setStyle(Paint.Style.FILL);
            }
            y += rh + rgap;
            if (i == 3 && setExpand == 1) {
                y += drawFontCard(c, new RectF(x0, y, x1, y + fontCardH() - dp(6f)));
            }
            if (i == 4 && setExpand == 3) {
                y += drawColorCard(c, new RectF(x0, y, x1, y + colorCardH() - dp(6f)));
            }
            if (i == 5 && lbOn) {
                y += drawLbCard(c, new RectF(x0, y, x1, y + lbCardH() - dp(6f)));
            }
            if (i == 8 && setExpand == 2) {
                y += drawPosCard(c, new RectF(x0, y, x1, y + posCardH() - dp(6f)));
            }
        }
        c.restore();

        // 最下面两个按钮（钉住不随内容滚动）：左「检查更新」暖黄主按钮 / 右「恢复默认设置」
        int ust = Updater.state;
        boolean checking = (ust == Updater.ST_CHECKING);
        boolean busy = checking || ust == Updater.ST_DOWNLOADING || ust == Updater.ST_INSTALLING;
        tmpPaint.setStyle(Paint.Style.FILL);
        tmpPaint.setShader(null);
        // 检查更新：底部投影 + 暖黄主色（检查中/下载中压暗一点）
        tmpPaint.setColor(busy ? 0xFFD29C20 : 0xFFE2A61E);
        c.drawRoundRect(new RectF(setUpdate.left, setUpdate.top + dp(3),
                setUpdate.right, setUpdate.bottom + dp(3)), dp(18), dp(18), tmpPaint);
        tmpPaint.setColor(busy ? 0xFFF8E09E : SET_ACCENT);
        c.drawRoundRect(setUpdate, dp(18), dp(18), tmpPaint);
        // 圆形刷新箭头图标
        float icx = setUpdate.left + dp(30) + vh * 0.014f;
        float icy = setUpdate.centerY();
        float ir = vh * 0.0135f;
        int icol = busy ? 0xFF786028 : 0xFF4A3A10;
        tmpPaint.setStyle(Paint.Style.STROKE);
        tmpPaint.setStrokeWidth(dp(2.4f));
        tmpPaint.setStrokeCap(Paint.Cap.ROUND);
        tmpPaint.setColor(icol);
        c.drawArc(new RectF(icx - ir, icy - ir, icx + ir, icy + ir), 40f, 290f, false, tmpPaint);
        tmpPaint.setStyle(Paint.Style.FILL);
        tmpPaint.setStrokeCap(Paint.Cap.BUTT);
        float ax = icx + ir * 0.72f, ay = icy - ir * 0.72f;
        Path ap = new Path();
        ap.moveTo(ax + ir * 0.28f, ay + ir * 0.02f);
        ap.lineTo(ax - ir * 0.36f, ay - ir * 0.06f);
        ap.lineTo(ax + ir * 0.02f, ay + ir * 0.40f);
        ap.close();
        c.drawPath(ap, tmpPaint);
        String ulbl = checking ? "检查中…" : (ust == Updater.ST_DOWNLOADING ? "下载中…"
                : (ust == Updater.ST_INSTALLING ? "安装中…" : "检查更新"));
        tmpPaint.setTypeface(tfMed());
        tmpPaint.setTextAlign(Paint.Align.LEFT);
        tmpPaint.setTextSize(vh * 0.0225f);
        tmpPaint.setColor(icol);
        Paint.FontMetrics ufm = tmpPaint.getFontMetrics();
        c.drawText(ulbl, setUpdate.left + dp(30) + vh * 0.014f * 2 + dp(12),
                setUpdate.centerY() - (ufm.ascent + ufm.descent) * 0.5f, tmpPaint);

        // 恢复默认设置（样式不变，宽度让出一半）
        tmpPaint.setStyle(Paint.Style.FILL);
        tmpPaint.setColor(dragging ? 0x1A000000 : 0x14000000);
        c.drawRoundRect(new RectF(setReset.left, setReset.top + dp(3),
                setReset.right, setReset.bottom + dp(3)), dp(18), dp(18), tmpPaint);
        tmpPaint.setColor(dragging ? 0x66FFF2ED : 0xFFFFF2ED);
        c.drawRoundRect(setReset, dp(18), dp(18), tmpPaint);
        tmpPaint.setStyle(Paint.Style.STROKE);
        tmpPaint.setStrokeWidth(dp(1.4f));
        tmpPaint.setColor(dragging ? 0x66E5A795 : 0x66E5A795);
        c.drawRoundRect(setReset, dp(18), dp(18), tmpPaint);
        tmpPaint.setStyle(Paint.Style.FILL);
        tmpPaint.setTypeface(tfMed());
        tmpPaint.setTextAlign(Paint.Align.CENTER);
        tmpPaint.setTextSize(vh * 0.0225f);
        tmpPaint.setColor(dragging ? 0x99D2563C : 0xFFD2563C);
        Paint.FontMetrics rfm = tmpPaint.getFontMetrics();
        c.drawText("恢复默认设置", setReset.centerX(),
                setReset.centerY() - (rfm.ascent + rfm.descent) * 0.5f, tmpPaint);

        // 按钮上方一行小灰字提示：「已恢复默认」/ 检查更新结果
        long tipNow = SystemClock.uptimeMillis();
        tmpPaint.setTypeface(tfMed());
        tmpPaint.setTextAlign(Paint.Align.CENTER);
        tmpPaint.setTextSize(vh * 0.0165f);
        tmpPaint.setColor(0xFF8A8478);
        if (resetTipAt > 0L && tipNow - resetTipAt < 2200L) {
            c.drawText("已恢复默认", setReset.centerX(),
                    setReset.top - vh * 0.016f, tmpPaint);
        } else if (resetTipAt > 0L) {
            resetTipAt = 0L;
        }
        if (Updater.tipAt > 0L && tipNow - Updater.tipAt < 2600L
                && Updater.tip != null && Updater.tip.length() > 0) {
            c.drawText(Updater.tip, setUpdate.centerX(),
                    setUpdate.top - vh * 0.016f, tmpPaint);
        }
        tmpPaint.setTextAlign(Paint.Align.LEFT);

        // 状态一跳变（查到新版本）就把弹窗打开；回到空闲（已是最新/检查失败）自动收起
        if (ust != updLastState) {
            if (ust == Updater.ST_HAS_UPDATE) {
                updDialog = true;
                updScroll = 0f;               // 每次弹出来都从说明第一行开始看
            }
            if (ust == Updater.ST_IDLE) updDialog = false;
            updLastState = ust;
        }
        if (updDialog) drawUpdateDialog(c);
    }

    /** 检查更新弹窗：发现新版本 → 立即更新 → 下载进度 → 拉起系统安装器 / 引导开无线调试 */
    private void drawUpdateDialog(Canvas c) {
        int st = Updater.state;
        if (st != Updater.ST_HAS_UPDATE) {
            updScroll = 0f;
            updScrollMax = 0f;
            updScrollDrag = false;
            updScrollMoved = false;
        }
        tmpPaint.setShader(null);
        tmpPaint.setStyle(Paint.Style.FILL);
        tmpPaint.setColor(0x99000000);
        c.drawRect(0, 0, vw, vh, tmpPaint);
        float bw = Math.min(vw * 0.50f, vh * 1.10f);
        float bh = vh * 0.74f;
        RectF box = new RectF(vw * 0.5f - bw * 0.5f, vh * 0.5f - bh * 0.5f,
                vw * 0.5f + bw * 0.5f, vh * 0.5f + bh * 0.5f);
        tmpPaint.setColor(0x55000000);
        c.drawRoundRect(new RectF(box.left, box.top + dp(10), box.right, box.bottom + dp(10)),
                dp(28), dp(28), tmpPaint);
        tmpPaint.setColor(0xFFF7F6F2);
        c.drawRoundRect(box, dp(28), dp(28), tmpPaint);
        float pd = vh * 0.050f;
        float left = box.left + pd, right = box.right - pd;
        float cxm = box.centerX();
        float bhBtn = vh * 0.070f;
        float btnTop = box.bottom - pd - bhBtn;
        float gpx = vh * 0.014f;
        float mid = (left + right) * 0.5f;
        updDlgAlt.set(left, btnTop, mid - gpx * 0.5f, btnTop + bhBtn);
        updDlgGo.set(mid + gpx * 0.5f, btnTop, right, btnTop + bhBtn);

        boolean updateUi = (st == Updater.ST_HAS_UPDATE || st == Updater.ST_DOWNLOADING || st == Updater.ST_DL_ERROR);
        String title = updateUi ? "发现新版本" : (st == Updater.ST_INSTALLING || st == Updater.ST_INSTALLED
                || st == Updater.ST_NEED_ADB ? "正在更新" : "检查更新");
        tmpPaint.setTypeface(cuteFace != null ? cuteFace : tfBlack());
        tmpPaint.setTextAlign(Paint.Align.CENTER);
        tmpPaint.setTextSize(vh * 0.050f);
        tmpPaint.setColor(SET_LABEL);
        Paint.FontMetrics tfmU = tmpPaint.getFontMetrics();
        float ty = box.top + vh * 0.072f;
        c.drawText(title, cxm, ty - (tfmU.ascent + tfmU.descent) * 0.5f, tmpPaint);
        tmpPaint.setTypeface(tfMed());
        tmpPaint.setTextSize(vh * 0.019f);
        tmpPaint.setColor(0xFF8A8478);
        String sub = "v" + (Updater.newVer.length() > 0 ? Updater.newVer : "?")
                + "  ·  当前版本 v" + (Updater.curVer.length() > 0 ? Updater.curVer : "3.0.x");
        c.drawText(sub, cxm, box.top + vh * 0.126f, tmpPaint);
        tmpPaint.setColor(0xFFE2DCCF);
        c.drawRect(left, box.top + vh * 0.152f, right, box.top + vh * 0.152f + dp(2f), tmpPaint);

        float yy = box.top + vh * 0.185f;
        tmpPaint.setTextAlign(Paint.Align.LEFT);
        if (st == Updater.ST_HAS_UPDATE) {
            float lineH = vh * 0.045f;                        // 正文行高（配 vh*0.030 的大字，约 1.5 倍）
            float areaTop = yy + vh * 0.036f;                 // 说明第一行的基线
            float areaBottom = btnTop - vh * 0.060f;          // 正文下边界（给底部提示留一行）
            if (areaBottom - areaTop < lineH * 3f) areaBottom = areaTop + lineH * 3f;
            float winTop = areaTop - lineH * 0.80f;           // 可见窗口：第一行字顶到最后一行的字底
            float winBot = areaBottom + lineH * 0.25f;
            updNotesTop = winTop;
            updNotesBottom = winBot;
            updNotesRect.set(box.left + dp(12f), winTop, box.right - dp(12f), winBot);
            // 先把全部内容按宽度折行（不再限制行数），装不下的靠上下滑看
            tmpPaint.setTypeface(tfNorm());
            tmpPaint.setTextSize(vh * 0.030f);
            tmpPaint.setColor(0xFF3A362E);
            ArrayList<String> allLines = wrapLines(cleanNotes(Updater.notes), tmpPaint, right - left, 100000);
            float contentH = allLines.size() * lineH;
            float viewH = winBot - winTop;
            updScrollMax = Math.max(0f, contentH - viewH);
            if (updScroll > updScrollMax) updScroll = updScrollMax;
            if (updScroll < 0f) updScroll = 0f;

            // 小标题「更新说明」；说明装不下时右侧挂一行小字提示可以滑
            tmpPaint.setTypeface(tfMed());
            tmpPaint.setTextSize(vh * 0.020f);
            tmpPaint.setColor(0xFF9C9689);
            c.drawText("更新说明", left, yy, tmpPaint);
            if (updScrollMax > 0f) {
                tmpPaint.setTypeface(tfNorm());
                tmpPaint.setTextSize(vh * 0.018f);
                tmpPaint.setColor(0xFFB3ADA0);
                tmpPaint.setTextAlign(Paint.Align.RIGHT);
                c.drawText("上下滑动看全部", right, yy, tmpPaint);
                tmpPaint.setTextAlign(Paint.Align.LEFT);
            }

            // 正文：按滚动偏移画，裁剪在说明窗口里
            tmpPaint.setTypeface(tfNorm());
            tmpPaint.setTextSize(vh * 0.030f);
            tmpPaint.setColor(0xFF3A362E);
            int sav = c.save();
            c.clipRect(updNotesRect.left, winTop, updNotesRect.right, winBot);
            float by = areaTop - updScroll;
            for (int i = 0; i < allLines.size(); i++) {
                if (by > winBot + lineH) break;
                if (by >= winTop - lineH * 0.8f) c.drawText(allLines.get(i), left, by, tmpPaint);
                by += lineH;
            }
            c.restoreToCount(sav);

            // 右侧细滚动条（滑块大小按「可见/全部」比例，跟着滚动走）
            if (updScrollMax > 0f) {
                float trackX = right + dp(24f);
                float tw = dp(6f);
                float tTop = winTop + dp(4f), tBot = winBot - dp(4f);
                tmpPaint.setColor(0xFFE7E2D6);
                c.drawRoundRect(new RectF(trackX - tw * 0.5f, tTop, trackX + tw * 0.5f, tBot),
                        tw * 0.5f, tw * 0.5f, tmpPaint);
                float thumbH = Math.max(dp(28f), (tBot - tTop) * viewH / contentH);
                float thumbTop = tTop + (tBot - tTop - thumbH) * (updScroll / updScrollMax);
                tmpPaint.setColor(0xFFC9C2B2);
                c.drawRoundRect(new RectF(trackX - tw * 0.5f, thumbTop, trackX + tw * 0.5f, thumbTop + thumbH),
                        tw * 0.5f, tw * 0.5f, tmpPaint);
            }

            tmpPaint.setTypeface(tfNorm());
            tmpPaint.setTextSize(vh * 0.018f);
            tmpPaint.setColor(0xFF9C9689);
            c.drawText("点「立即更新」后车机自动下载并拉起系统安装器", left, btnTop - vh * 0.020f, tmpPaint);
        } else if (st == Updater.ST_DOWNLOADING) {
            tmpPaint.setTypeface(tfMed());
            tmpPaint.setTextSize(vh * 0.026f);
            tmpPaint.setColor(SET_LABEL);
            c.drawText("正在下载安装包  " + Updater.progress + "%", left, yy, tmpPaint);
            yy += vh * 0.050f;
            float bwBar = right - left;
            tmpPaint.setColor(SET_TRACK);
            c.drawRoundRect(new RectF(left, yy, right, yy + vh * 0.018f), vh * 0.009f, vh * 0.009f, tmpPaint);
            float fw = bwBar * Math.max(0.02f, Math.min(1f, Updater.progress / 100f));
            tmpPaint.setColor(SET_ACCENT);
            c.drawRoundRect(new RectF(left, yy, left + fw, yy + vh * 0.018f), vh * 0.009f, vh * 0.009f, tmpPaint);
            yy += vh * 0.070f;
            tmpPaint.setTypeface(tfNorm());
            tmpPaint.setTextSize(vh * 0.019f);
            tmpPaint.setColor(0xFF8A8478);
            c.drawText("下载到 /sdcard/Download/，完成后自动打开系统安装器", left, yy, tmpPaint);
            tmpPaint.setTextSize(vh * 0.018f);
            c.drawText("首次连接会在车机上弹「允许调试吗？」，点一下「允许」即可", left, yy + vh * 0.034f, tmpPaint);
        } else if (st == Updater.ST_INSTALLING) {
            tmpPaint.setTypeface(tfMed());
            tmpPaint.setTextSize(vh * 0.024f);
            tmpPaint.setColor(SET_LABEL);
            c.drawText("正在连接车机并打开系统安装器…", left, yy, tmpPaint);
            yy += vh * 0.044f;
            tmpPaint.setTypeface(tfNorm());
            tmpPaint.setTextSize(vh * 0.019f);
            tmpPaint.setColor(0xFF8A8478);
            c.drawText("首次连接会在车机上弹「允许调试吗？」，请在车机上点「允许」", left, yy, tmpPaint);
            yy += vh * 0.034f;
            c.drawText("如果车机没弹窗，说明无线调试还没打开，稍后按提示去开", left, yy, tmpPaint);
        } else if (st == Updater.ST_INSTALLED) {
            tmpPaint.setTypeface(tfMed());
            tmpPaint.setTextSize(vh * 0.026f);
            tmpPaint.setColor(0xFF2F8F4E);
            c.drawText("已打开系统安装器", left, yy, tmpPaint);
            yy += vh * 0.052f;
            tmpPaint.setTypeface(tfNorm());
            tmpPaint.setTextSize(vh * 0.020f);
            tmpPaint.setColor(0xFF4A463C);
            c.drawText("请在车机上点「安装」完成更新。", left, yy, tmpPaint);
            yy += vh * 0.038f;
            c.drawText("装完会自动覆盖旧版本，萌宠、背景、设置全部保留。", left, yy, tmpPaint);
            // 单颗全宽「知道了」
            updDlgAlt.setEmpty();
            updDlgGo.set(left, btnTop, right, btnTop + bhBtn);
        } else if (st == Updater.ST_NEED_ADB) {
            tmpPaint.setTypeface(tfMed());
            tmpPaint.setTextSize(vh * 0.024f);
            tmpPaint.setColor(SET_LABEL);
            c.drawText("需要先在车机上打开无线调试", left, yy, tmpPaint);
            yy += vh * 0.046f;
            tmpPaint.setTypeface(tfNorm());
            tmpPaint.setTextSize(vh * 0.0195f);
            tmpPaint.setColor(0xFF4A463C);
            String[] steps = {
                    "1. 点右下「去打开调试」，进入小鹏车机调试页",
                    "2. 打开 ADB / 无线调试开关",
                    "3. 车机弹「允许调试吗？」时点「允许」",
                    "4. 回到萌宠设置页，点左下「重试安装」"
            };
            for (String s : steps) {
                c.drawText(s, left, yy, tmpPaint);
                yy += vh * 0.036f;
            }
            yy += vh * 0.006f;
            tmpPaint.setTextSize(vh * 0.0165f);
            tmpPaint.setColor(0xFF9C9689);
            String dt = Updater.detail == null ? "" : Updater.detail;
            if (dt.length() > 46) dt = dt.substring(0, 46) + "…";
            if (dt.length() > 0) c.drawText("诊断：" + dt, left, yy, tmpPaint);
            tmpPaint.setTextSize(vh * 0.018f);
            c.drawText("装好一次后，以后检查更新都能直接自动装。", left, btnTop - vh * 0.022f, tmpPaint);
        } else if (st == Updater.ST_DL_ERROR) {
            tmpPaint.setTypeface(tfMed());
            tmpPaint.setTextSize(vh * 0.026f);
            tmpPaint.setColor(0xFFD2563C);
            c.drawText("下载失败", left, yy, tmpPaint);
            yy += vh * 0.048f;
            tmpPaint.setTypeface(tfNorm());
            tmpPaint.setTextSize(vh * 0.0195f);
            tmpPaint.setColor(0xFF4A463C);
            String why = (Updater.detail == null || Updater.detail.length() == 0) ? "网络异常" : Updater.detail;
            c.drawText("原因：" + why, left, yy, tmpPaint);
            yy += vh * 0.040f;
            c.drawText("请检查车机网络后点「重新下载」再试一次。", left, yy, tmpPaint);
        }

        // 底部按钮
        tmpPaint.setTypeface(tfMed());
        tmpPaint.setTextAlign(Paint.Align.CENTER);
        tmpPaint.setTextSize(vh * 0.0225f);
        String alt = null, go = null;
        if (st == Updater.ST_HAS_UPDATE) { alt = "稍后再说"; go = "立即更新"; }
        else if (st == Updater.ST_DL_ERROR) { alt = "关闭"; go = "重新下载"; }
        else if (st == Updater.ST_INSTALLED) { go = "知道了"; }
        else if (st == Updater.ST_NEED_ADB) { alt = "重试安装"; go = "去打开调试"; }
        if (alt != null) {
            tmpPaint.setStyle(Paint.Style.FILL);
            tmpPaint.setColor(0xFFFFFFFF);
            c.drawRoundRect(updDlgAlt, dp(18), dp(18), tmpPaint);
            tmpPaint.setStyle(Paint.Style.STROKE);
            tmpPaint.setStrokeWidth(dp(1.4f));
            tmpPaint.setColor(0xFFC9C3B6);
            c.drawRoundRect(updDlgAlt, dp(18), dp(18), tmpPaint);
            tmpPaint.setStyle(Paint.Style.FILL);
            tmpPaint.setColor(SET_LABEL);
            Paint.FontMetrics afm = tmpPaint.getFontMetrics();
            c.drawText(alt, updDlgAlt.centerX(), updDlgAlt.centerY() - (afm.ascent + afm.descent) * 0.5f, tmpPaint);
        }
        if (go != null) {
            tmpPaint.setColor(0xFFE2A61E);
            c.drawRoundRect(new RectF(updDlgGo.left, updDlgGo.top + dp(3), updDlgGo.right, updDlgGo.bottom + dp(3)),
                    dp(18), dp(18), tmpPaint);
            tmpPaint.setColor(SET_ACCENT);
            c.drawRoundRect(updDlgGo, dp(18), dp(18), tmpPaint);
            tmpPaint.setColor(0xFF4A3A10);
            Paint.FontMetrics gfm = tmpPaint.getFontMetrics();
            c.drawText(go, updDlgGo.centerX(), updDlgGo.centerY() - (gfm.ascent + gfm.descent) * 0.5f, tmpPaint);
        }
        tmpPaint.setTextAlign(Paint.Align.LEFT);
    }

    /** 检查更新弹窗里点按：只认弹窗里的两颗按钮 */
    private void handleUpdDialogTap(float x, float y) {
        int st = Updater.state;
        if (updDlgGo.contains(x, y)) {
            if (st == Updater.ST_HAS_UPDATE || st == Updater.ST_DL_ERROR) {
                Updater.download(getContext());
            } else if (st == Updater.ST_NEED_ADB) {
                if (!Updater.openDebugPage(getContext())) {
                    Updater.setTip("没找到小鹏调试页，请手动打开车机无线调试");
                }
            } else if (st == Updater.ST_INSTALLED) {
                updDialog = false;
            }
            invalidate();
            return;
        }
        if (updDlgAlt.contains(x, y)) {
            if (st == Updater.ST_HAS_UPDATE || st == Updater.ST_DL_ERROR) {
                updDialog = false;
            } else if (st == Updater.ST_NEED_ADB) {
                Updater.install(getContext());
            }
            invalidate();
        }
    }

    /** Release 正文清理：去掉 markdown 井号、压缩空行，保留分条 */
    private static String cleanNotes(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder();
        String[] ls = s.replace("\r", "").split("\n");
        for (String l : ls) {
            String t = l.trim();
            while (t.startsWith("#")) t = t.substring(1).trim();
            t = t.replace("**", "");
            if (t.length() == 0) continue;
            if (sb.length() > 0) sb.append('\n');
            sb.append(t);
        }
        return sb.toString();
    }

    /** 按宽度折行（中文按字折），最多 maxLines 行，超出的最后一行加省略号 */
    private ArrayList<String> wrapLines(String text, Paint p, float maxW, int maxLines) {
        ArrayList<String> out = new ArrayList<String>();
        if (text == null || text.length() == 0 || maxLines <= 0) return out;
        String[] paras = text.split("\n");
        for (String para : paras) {
            if (out.size() >= maxLines) break;
            String rest = para;
            while (rest.length() > 0 && out.size() < maxLines) {
                int n = p.breakText(rest, true, maxW, null);
                if (n <= 0) n = 1;
                if (n >= rest.length()) {
                    out.add(rest);
                    rest = "";
                } else {
                    if (out.size() == maxLines - 1) {
                        String last = rest.substring(0, Math.max(0, n - 1)) + "…";
                        out.add(last);
                        rest = "";
                    } else {
                        out.add(rest.substring(0, n));
                        rest = rest.substring(n);
                    }
                }
            }
        }
        return out;
    }

    private float fontCardH() {
        return vh * 0.120f;
    }

    private float posCardH() {
        return vh * 0.108f;
    }

    private float colorCardH() {
        return vh * 0.128f;
    }

    /** 歌词颜色卡：一排 5 个，深色小屏上用该颜色写个「萌」字，下面写颜色名；选中的加暖黄描边 */
    private float drawColorCard(Canvas c, RectF box) {
        tmpPaint.setShader(null);
        tmpPaint.setStyle(Paint.Style.FILL);
        tmpPaint.setColor(0xFFF7F5EF);
        c.drawRoundRect(box, dp(14), dp(14), tmpPaint);
        setColorCard.set(box);
        float pd = dp(9f);
        float gp = dp(7f);
        float bw = (box.width() - pd * 2 - gp * 4) / 5f;
        float bh = box.height() - pd * 2;
        for (int k = 0; k < 5; k++) {
            RectF b = new RectF(box.left + pd + k * (bw + gp), box.top + pd,
                    box.left + pd + k * (bw + gp) + bw, box.top + pd + bh);
            setColorRect[k].set(b);
            boolean on = (lyricColorIdx == k);
            int col = LYRIC_COLORS[k];
            // 格底：深色小屏，浅色字在上面才看得清
            tmpPaint.setStyle(Paint.Style.FILL);
            tmpPaint.setColor(0xFF2C2A36);
            c.drawRoundRect(b, dp(10), dp(10), tmpPaint);
            if (on) {
                tmpPaint.setColor((col & 0x00FFFFFF) | 0x3A000000);
                c.drawRoundRect(b, dp(10), dp(10), tmpPaint);
            }
            tmpPaint.setStyle(Paint.Style.STROKE);
            tmpPaint.setStrokeWidth(dp(on ? 2.2f : 1.2f));
            tmpPaint.setColor(on ? SET_ACCENT : 0xFFE2DCCF);
            c.drawRoundRect(b, dp(10), dp(10), tmpPaint);
            tmpPaint.setStyle(Paint.Style.FILL);
            // 预览：用该颜色写一个「萌」字
            tmpPaint.setTypeface(cuteFace != null ? cuteFace : Typeface.DEFAULT_BOLD);
            tmpPaint.setTextAlign(Paint.Align.CENTER);
            tmpPaint.setTextSize(bh * 0.44f);
            tmpPaint.setColor(col);
            Paint.FontMetrics fmc = tmpPaint.getFontMetrics();
            float midY = b.top + bh * 0.42f;
            c.drawText("萌", b.centerX(), midY - (fmc.ascent + fmc.descent) * 0.5f, tmpPaint);
            // 颜色名
            tmpPaint.setTypeface(tfMed());
            tmpPaint.setTextSize(vh * 0.0148f);
            tmpPaint.setColor(on ? SET_ACCENT : 0xFFD8D3C6);
            Paint.FontMetrics fmn = tmpPaint.getFontMetrics();
            float nameY = b.bottom - dp(12f);
            c.drawText(LYRIC_COLOR_NAME[k], b.centerX(), nameY - (fmn.ascent + fmn.descent) * 0.5f, tmpPaint);
            tmpPaint.setTextAlign(Paint.Align.LEFT);
        }
        return colorCardH();
    }

    /** 歌词字体卡：一排 5 个，直接用该字体写个「萌」字给用户挑 */
    private float drawFontCard(Canvas c, RectF box) {
        tmpPaint.setShader(null);
        tmpPaint.setStyle(Paint.Style.FILL);
        tmpPaint.setColor(0xFFF7F5EF);
        c.drawRoundRect(box, dp(14), dp(14), tmpPaint);
        setFontCard.set(box);
        float pd = dp(9f);
        float gp = dp(7f);
        float bw = (box.width() - pd * 2 - gp * 4) / 5f;
        float bh = box.height() - pd * 2;
        for (int k = 0; k < 5; k++) {
            RectF b = new RectF(box.left + pd + k * (bw + gp), box.top + pd,
                    box.left + pd + k * (bw + gp) + bw, box.top + pd + bh);
            setFontRect[k].set(b);
            boolean on = (fontIdx == k);
            tmpPaint.setStyle(Paint.Style.FILL);
            tmpPaint.setColor(on ? 0xFFFFF7E4 : 0xFFFFFFFF);
            c.drawRoundRect(b, dp(10), dp(10), tmpPaint);
            tmpPaint.setStyle(Paint.Style.STROKE);
            tmpPaint.setStrokeWidth(dp(on ? 2.2f : 1.2f));
            tmpPaint.setColor(on ? SET_ACCENT : 0xFFE2DCCF);
            c.drawRoundRect(b, dp(10), dp(10), tmpPaint);
            tmpPaint.setStyle(Paint.Style.FILL);
            // 预览图：底和边框都画完之后再贴图，图一定在最上层；等比放大到基本占满格子
            Bitmap fb = fontPrevBmp(k);
            if (fb != null && !fb.isRecycled()) {
                float iw = fb.getWidth(), ih = fb.getHeight();
                float maxW = bw * 0.74f, maxH = bh * 0.64f;
                float s = Math.min(maxW / iw, maxH / ih);
                float dw = iw * s, dh = ih * s;
                float dx = b.centerX() - dw * 0.5f;
                float dy = b.centerY() - dh * 0.5f;
                c.drawBitmap(fb, null, new RectF(dx, dy, dx + dw, dy + dh), fpPaint);
            } else {
                // 兜底：图取不到时直接用该字体画字，绝不出现空格子
                tmpPaint.setTypeface(fontFor(k));
                tmpPaint.setTextAlign(Paint.Align.CENTER);
                tmpPaint.setTextSize(bh * 0.50f);
                tmpPaint.setColor(0xFF2E2B25);
                Paint.FontMetrics fmz = tmpPaint.getFontMetrics();
                c.drawText("萌", b.centerX(), b.centerY() - (fmz.ascent + fmz.descent) * 0.5f, tmpPaint);
                tmpPaint.setTextAlign(Paint.Align.LEFT);
            }
        }
        tmpPaint.setTextAlign(Paint.Align.LEFT);
        return fontCardH();
    }

    /** 时间位置卡：一排 5 个缩略图（只有黄块，代表时间+日期那一整块） */
    private float drawPosCard(Canvas c, RectF box) {
        tmpPaint.setShader(null);
        tmpPaint.setStyle(Paint.Style.FILL);
        tmpPaint.setColor(0xFFF7F5EF);
        c.drawRoundRect(box, dp(14), dp(14), tmpPaint);
        setPosCard.set(box);
        float pd = dp(9f);
        float gp = dp(7f);
        float bw = (box.width() - pd * 2 - gp * 4) / 5f;
        float bh = box.height() - pd * 2;
        for (int k = 0; k < 5; k++) {
            RectF b = new RectF(box.left + pd + k * (bw + gp), box.top + pd,
                    box.left + pd + k * (bw + gp) + bw, box.top + pd + bh);
            setPosRect[k].set(b);
            boolean on = (pPos == k);
            tmpPaint.setStyle(Paint.Style.FILL);
            tmpPaint.setColor(on ? 0xFFFFF7E4 : 0xFFFFFFFF);
            c.drawRoundRect(b, dp(10), dp(10), tmpPaint);
            tmpPaint.setStyle(Paint.Style.STROKE);
            tmpPaint.setStrokeWidth(dp(on ? 2.2f : 1.2f));
            tmpPaint.setColor(on ? SET_ACCENT : 0xFFE2DCCF);
            c.drawRoundRect(b, dp(10), dp(10), tmpPaint);
            tmpPaint.setStyle(Paint.Style.FILL);
            // 屏示意
            float sw2 = b.width() * 0.62f;
            float sh2 = b.height() * 0.42f;
            float sx = b.centerX() - sw2 * 0.5f;
            float sy = b.top + b.height() * 0.10f;
            RectF scr = new RectF(sx, sy, sx + sw2, sy + sh2);
            tmpPaint.setColor(0xFFEDE8DD);
            c.drawRoundRect(scr, dp(4), dp(4), tmpPaint);
            // 黄块：时间+日期整块
            float wbl = sw2 * 0.44f, hbl = sh2 * 0.18f;
            float mg = sw2 * 0.09f;
            float wx, wy;
            if (k == 0) {
                wx = scr.left + mg;
                wy = scr.top + mg;
            } else if (k == 1) {
                wx = scr.left + mg;
                wy = scr.bottom - mg - hbl;
            } else if (k == 2) {
                wx = scr.centerX() - wbl * 0.5f;
                wy = scr.top + mg;
            } else if (k == 3) {
                wx = scr.right - mg - wbl;
                wy = scr.bottom - mg - hbl;
            } else {
                wx = scr.right - mg - wbl;
                wy = scr.top + mg;
            }
            tmpPaint.setColor(on ? SET_ACCENT : 0xFFEFC060);
            c.drawRoundRect(new RectF(wx, wy, wx + wbl, wy + hbl), dp(3), dp(3), tmpPaint);
            // 名字
            tmpPaint.setTypeface(tfMed());
            tmpPaint.setTextAlign(Paint.Align.CENTER);
            tmpPaint.setTextSize(vh * 0.0138f);
            tmpPaint.setColor(on ? 0xFFB96A0B : 0xFF8A8478);
            c.drawText(POS_NAME[k], b.centerX(), b.bottom - dp(6f), tmpPaint);
            tmpPaint.setTextAlign(Paint.Align.LEFT);
        }
        return posCardH();
    }

    private float lbCellH() {
        return vh * 0.104f;
    }

    private float lbCardH() {
        return dp(9f) * 2 + lbCellH() * 2 + dp(7f) + dp(6f);
    }

    /** 律动灯条预览卡：一行 2 个，共 4 款（霓虹 / 极光 / 星尘 / 三线）；开关关着时整张卡不画 */
    private float drawLbCard(Canvas c, RectF box) {
        tmpPaint.setShader(null);
        tmpPaint.setAlpha(255);
        tmpPaint.setStyle(Paint.Style.FILL);
        tmpPaint.setColor(0xFFF7F5EF);
        c.drawRoundRect(box, dp(14), dp(14), tmpPaint);
        setLbCard.set(box);
        float pd = dp(9f), gp = dp(7f);
        float cellW = (box.width() - pd * 2 - gp) / 2f;
        float cellH = (box.height() - pd * 2 - gp) / 2f;
        float t = SystemClock.uptimeMillis() * 0.001f;
        for (int k = 1; k <= 4; k++) {
            int idx = k - 1;
            int row = idx / 2, col = idx % 2;
            RectF b = new RectF(box.left + pd + col * (cellW + gp),
                    box.top + pd + row * (cellH + gp),
                    box.left + pd + col * (cellW + gp) + cellW,
                    box.top + pd + row * (cellH + gp) + cellH);
            setLbRect[k].set(b);
            boolean on = (lbStyle == k);
            tmpPaint.setStyle(Paint.Style.FILL);
            tmpPaint.setShader(null);
            tmpPaint.setAlpha(255);
            tmpPaint.setColor(on ? 0xFFFFF7E4 : 0xFFFFFFFF);
            c.drawRoundRect(b, dp(10), dp(10), tmpPaint);
            tmpPaint.setStyle(Paint.Style.STROKE);
            tmpPaint.setStrokeWidth(dp(on ? 2.2f : 1.2f));
            tmpPaint.setColor(on ? SET_ACCENT : 0xFFE2DCCF);
            c.drawRoundRect(b, dp(10), dp(10), tmpPaint);
            tmpPaint.setStyle(Paint.Style.FILL);

            // 左：迷你屏（16:9）+ 同款灯条预览
            float m = dp(5f);
            float sh = cellH - m * 2;
            float sw = sh * 16f / 9f;
            RectF scr = new RectF(b.left + dp(6f), b.top + m, b.left + dp(6f) + sw, b.top + m + sh);
            drawLbMini(c, scr, k, t);

            // 右：名字 + 一句说明
            tmpPaint.setShader(null);
            tmpPaint.setAlpha(255);
            tmpPaint.setStyle(Paint.Style.FILL);
            tmpPaint.setTypeface(tfMed());
            tmpPaint.setTextAlign(Paint.Align.LEFT);
            tmpPaint.setTextSize(vh * 0.0195f);
            tmpPaint.setColor(on ? 0xFF4A3A10 : 0xFF2E2B25);
            Paint.FontMetrics tfm2 = tmpPaint.getFontMetrics();
            c.drawText(LB_NAME[k], scr.right + dp(9f),
                    b.centerY() - vh * 0.006f - (tfm2.ascent + tfm2.descent) * 0.5f, tmpPaint);
            tmpPaint.setTypeface(tfNorm());
            tmpPaint.setTextSize(vh * 0.0132f);
            tmpPaint.setColor(on ? 0xFF9C6A1B : 0xFF8A8478);
            Paint.FontMetrics dfm2 = tmpPaint.getFontMetrics();
            c.drawText(LB_DESC[k], scr.right + dp(9f),
                    b.centerY() + vh * 0.021f - (dfm2.ascent + dfm2.descent) * 0.5f, tmpPaint);
        }
        tmpPaint.setShader(null);
        tmpPaint.setAlpha(255);
        tmpPaint.setStyle(Paint.Style.FILL);
        tmpPaint.setTextAlign(Paint.Align.LEFT);
        return lbCardH();
    }

    /** 灯条预览迷你屏：深色渐变底 + 按样式画两侧灯条（尺寸全按 scr 算，不动主屏的 vw/vh） */
    private void drawLbMini(Canvas c, RectF s, int style, float t) {
        int state = c.save();
        Path cp = new Path();
        cp.addRoundRect(s, dp(6), dp(6), Path.Direction.CW);
        c.clipPath(cp);
        float W = s.width(), H = s.height();
        tmpPaint.setStyle(Paint.Style.FILL);
        tmpPaint.setAlpha(255);
        tmpPaint.setShader(new LinearGradient(s.left, s.top, s.right, s.bottom,
                0xFF1A1730, 0xFF332B56, Shader.TileMode.CLAMP));
        c.drawRect(s, tmpPaint);
        tmpPaint.setShader(null);
        if (style == 1) {
            // 霓虹分段：左右各 14 段，底青 → 顶粉
            final int n = 14;
            float segH = H * 0.040f, gap = H * 0.020f;
            float total = n * segH + (n - 1) * gap;
            float y0 = s.top + (H - total) * 0.5f;
            float bw = Math.max(1.8f, W * 0.020f);
            float rad = segH * 0.46f;
            for (int side = 0; side < 2; side++) {
                float x = side == 0 ? s.left + W * 0.030f : s.right - W * 0.030f - bw;
                for (int i = 0; i < n; i++) {
                    float wave = 0.5f + 0.5f * (float) Math.sin(t * 2.6f - i * 0.62f + (side == 0 ? 0f : 0.9f));
                    float lv = LB_NEON_V[i] * (0.45f + 0.60f * wave);
                    int col = lbMix(0x3EF2FF, 0xFF5FD2, i / (float) (n - 1));
                    int a = (int) (Math.max(0f, Math.min(1f, lv)) * 255f);
                    float y = y0 + (n - 1 - i) * (segH + gap);
                    tmpPaint.setColor(((int) (a * 0.22f) << 24) | col);
                    c.drawRoundRect(new RectF(x - bw * 0.7f, y - segH * 0.15f,
                            x + bw * 1.7f, y + segH * 1.15f), rad, rad, tmpPaint);
                    tmpPaint.setColor((a << 24) | col);
                    c.drawRoundRect(new RectF(x, y, x + bw, y + segH), rad, rad, tmpPaint);
                }
            }
        } else if (style == 2) {
            // 极光：贴边柔光带，青 → 紫 → 粉
            LinearGradient lg = new LinearGradient(0, s.top, 0, s.bottom,
                    new int[]{0xFF5AC8FF, 0xFFA078FF, 0xFFFF82C8}, new float[]{0f, 0.5f, 1f},
                    Shader.TileMode.CLAMP);
            final int ns = 10;
            float bw = W * 0.062f;
            for (int side = 0; side < 2; side++) {
                for (int k = 0; k < ns; k++) {
                    float fa = (float) Math.pow(1f - (k + 0.5f) / ns, 1.5f);
                    float x0 = side == 0 ? s.left + k * bw / ns : s.right - (k + 1) * bw / ns;
                    float x1 = side == 0 ? s.left + (k + 1) * bw / ns : s.right - k * bw / ns;
                    float mod = 0.65f + 0.35f * (float) Math.sin(t * 1.3f + k * 0.35f + (side == 0 ? 0f : 1.4f));
                    tmpPaint.setShader(lg);
                    tmpPaint.setAlpha((int) (220f * fa * mod));
                    c.drawRect(x0, s.top, x1, s.bottom, tmpPaint);
                }
            }
            tmpPaint.setShader(null);
            tmpPaint.setAlpha(255);
        } else if (style == 3) {
            // 星尘：边缘星星点点
            java.util.Random r = new java.util.Random(21);
            int[] pal = {0xFFC8E6FF, 0xFFDCBEFF, 0xFFB4F5EB, 0xFFFFFFFF};
            for (int side = 0; side < 2; side++) {
                for (int i = 0; i < 16; i++) {
                    float fx = (float) Math.pow(r.nextFloat(), 1.7f);
                    float fy = 0.06f + 0.88f * r.nextFloat();
                    float rr = 0.6f + r.nextFloat() * 0.9f;
                    float al = 0.35f + r.nextFloat() * 0.65f;
                    int col = pal[r.nextInt(pal.length)];
                    float ph = r.nextFloat() * 6.28f, sp = 0.8f + r.nextFloat() * 1.8f;
                    float xin = W * 0.018f + fx * W * 0.15f;
                    float x = side == 0 ? s.left + xin : s.right - xin;
                    float y = s.top + fy * H;
                    float tw = 0.5f + 0.5f * (float) Math.sin(t * sp + ph);
                    int a = (int) (255f * al * (0.25f + 0.75f * tw * tw));
                    int rgb = col & 0xFFFFFF;
                    tmpPaint.setColor(((int) (a * 0.30f) << 24) | rgb);
                    c.drawCircle(x, y, rr * 2.2f, tmpPaint);
                    tmpPaint.setColor((a << 24) | rgb);
                    c.drawCircle(x, y, rr, tmpPaint);
                }
            }
        } else if (style == 4) {
            // 三线：白 / 青 / 粉三条细线错位滑动
            int[] cols = {0xFFFFFF, 0x78E6FF, 0xFF8CD2};
            float[] fx = {0.016f, 0.030f, 0.044f};
            float[] c0 = {0.40f, 0.54f, 0.32f};
            float[] c1 = {0.22f, 0.26f, 0.24f};
            float lw = Math.max(1.4f, H * 0.026f);
            tmpPaint.setStyle(Paint.Style.STROKE);
            tmpPaint.setStrokeCap(Paint.Cap.ROUND);
            for (int side = 0; side < 2; side++) {
                for (int i = 0; i < 3; i++) {
                    float sway = (float) Math.sin(i * 1.6f + (side == 0 ? 0f : 1f) + t * 0.9f);
                    float cy = s.top + H * (c0[i] + 0.07f * sway);
                    float hh = H * c1[i] * (0.88f + 0.12f * (float) Math.sin(t * 1.1f + i * 1.7f));
                    float x = side == 0 ? s.left + W * fx[i] : s.right - W * fx[i];
                    int rgb = cols[i];
                    tmpPaint.setShader(null);
                    tmpPaint.setColor((46 << 24) | rgb);
                    tmpPaint.setStrokeWidth(lw * 3.2f);
                    c.drawLine(x, cy - hh, x, cy + hh, tmpPaint);
                    tmpPaint.setColor((150 << 24) | rgb);
                    tmpPaint.setStrokeWidth(lw * 1.8f);
                    c.drawLine(x, cy - hh, x, cy + hh, tmpPaint);
                    tmpPaint.setColor((255 << 24) | rgb);
                    tmpPaint.setStrokeWidth(lw);
                    c.drawLine(x, cy - hh * 0.82f, x, cy + hh * 0.82f, tmpPaint);
                }
            }
            tmpPaint.setStyle(Paint.Style.FILL);
            tmpPaint.setStrokeCap(Paint.Cap.BUTT);
        }
        // 细边：让深色迷你屏和白色卡片分开
        tmpPaint.setShader(null);
        tmpPaint.setAlpha(255);
        tmpPaint.setStyle(Paint.Style.STROKE);
        tmpPaint.setStrokeWidth(dp(1f));
        tmpPaint.setColor(0x33000000);
        c.drawRoundRect(s, dp(6), dp(6), tmpPaint);
        tmpPaint.setStyle(Paint.Style.FILL);
        c.restoreToCount(state);
    }

    /** 设置页每行左侧的小图标：0/1 歌词、2 时钟、3 日历、4 悬浮窗 */
    private void drawSetIcon(Canvas c, int kind, float cx, float cy, float r, int col) {
        tmpPaint.setShader(null);
        tmpPaint.setStyle(Paint.Style.STROKE);
        tmpPaint.setStrokeWidth(Math.max(dp(1.6f), r * 0.17f));
        tmpPaint.setStrokeCap(Paint.Cap.ROUND);
        tmpPaint.setColor(col);
        if (kind <= 1) {
            float w = r * 0.80f, g = r * 0.48f;
            c.drawLine(cx - w, cy - g, cx + w, cy - g, tmpPaint);
            c.drawLine(cx - w, cy, cx + w * 0.55f, cy, tmpPaint);
            c.drawLine(cx - w, cy + g, cx + w * 0.08f, cy + g, tmpPaint);
        } else if (kind == 2) {
            c.drawCircle(cx, cy, r * 0.94f, tmpPaint);
            c.drawLine(cx, cy, cx, cy - r * 0.58f, tmpPaint);
            c.drawLine(cx, cy, cx + r * 0.46f, cy + r * 0.20f, tmpPaint);
        } else if (kind == 3) {
            RectF b = new RectF(cx - r * 0.94f, cy - r * 0.74f, cx + r * 0.94f, cy + r * 0.88f);
            c.drawRoundRect(b, r * 0.28f, r * 0.28f, tmpPaint);
            c.drawLine(b.left + r * 0.18f, b.top + r * 0.46f, b.right - r * 0.18f, b.top + r * 0.46f, tmpPaint);
            c.drawLine(cx - r * 0.46f, b.top - r * 0.26f, cx - r * 0.46f, b.top + r * 0.14f, tmpPaint);
            c.drawLine(cx + r * 0.46f, b.top - r * 0.26f, cx + r * 0.46f, b.top + r * 0.14f, tmpPaint);
        } else if (kind == 4) {
            RectF back = new RectF(cx - r * 0.98f, cy - r * 0.98f, cx + r * 0.32f, cy + r * 0.32f);
            RectF front = new RectF(cx - r * 0.32f, cy - r * 0.32f, cx + r * 0.98f, cy + r * 0.98f);
            c.drawRoundRect(back, r * 0.30f, r * 0.30f, tmpPaint);
            c.drawRoundRect(front, r * 0.30f, r * 0.30f, tmpPaint);
        } else if (kind == 5) {
            // 水滴（天气）
            Path dp = new Path();
            dp.moveTo(cx, cy - r);
            dp.cubicTo(cx + r * 0.82f, cy - r * 0.20f, cx + r * 0.80f, cy + r * 0.94f, cx, cy + r * 0.94f);
            dp.cubicTo(cx - r * 0.80f, cy + r * 0.94f, cx - r * 0.82f, cy - r * 0.20f, cx, cy - r);
            c.drawPath(dp, tmpPaint);
        } else if (kind == 7) {
            // 小锁（歌词锁定）
            RectF body = new RectF(cx - r * 0.74f, cy - r * 0.10f, cx + r * 0.74f, cy + r * 0.92f);
            c.drawRoundRect(body, r * 0.26f, r * 0.26f, tmpPaint);
            RectF shackle = new RectF(cx - r * 0.44f, cy - r * 0.84f, cx + r * 0.44f, cy - r * 0.02f);
            c.drawArc(shackle, 180f, 180f, false, tmpPaint);
            c.drawLine(cx - r * 0.44f, cy - r * 0.43f, cx - r * 0.44f, cy - r * 0.06f, tmpPaint);
            c.drawLine(cx + r * 0.44f, cy - r * 0.43f, cx + r * 0.44f, cy - r * 0.06f, tmpPaint);
        } else if (kind == 8) {
            // 字体（Aa 的 A）
            c.drawLine(cx - r * 0.62f, cy + r * 0.86f, cx, cy - r * 0.92f, tmpPaint);
            c.drawLine(cx, cy - r * 0.92f, cx + r * 0.62f, cy + r * 0.86f, tmpPaint);
            c.drawLine(cx - r * 0.34f, cy + r * 0.18f, cx + r * 0.34f, cy + r * 0.18f, tmpPaint);
        } else if (kind == 9) {
            // 位置（屏幕方框 + 左上小块）
            RectF b9 = new RectF(cx - r * 0.92f, cy - r * 0.78f, cx + r * 0.92f, cy + r * 0.90f);
            c.drawRoundRect(b9, r * 0.26f, r * 0.26f, tmpPaint);
            tmpPaint.setStyle(Paint.Style.FILL);
            c.drawRoundRect(new RectF(b9.left + r * 0.18f, b9.top + r * 0.18f,
                    b9.left + r * 0.86f, b9.top + r * 0.50f), r * 0.12f, r * 0.12f, tmpPaint);
            tmpPaint.setStyle(Paint.Style.STROKE);
        } else if (kind == 10) {
            // 走动（两只脚印）
            tmpPaint.setStyle(Paint.Style.FILL);
            c.save();
            c.rotate(-24f, cx, cy);
            c.drawOval(new RectF(cx - r * 0.52f, cy - r * 0.92f, cx - r * 0.02f, cy - r * 0.10f), tmpPaint);
            c.drawOval(new RectF(cx + r * 0.02f, cy + r * 0.06f, cx + r * 0.52f, cy + r * 0.92f), tmpPaint);
            c.restore();
            tmpPaint.setStyle(Paint.Style.STROKE);
        } else if (kind == 11) {
            // 速度（表盘 + 指针）
            c.drawArc(new RectF(cx - r * 0.94f, cy - r * 0.62f, cx + r * 0.94f, cy + r * 1.06f),
                    180f, 180f, false, tmpPaint);
            c.drawLine(cx, cy + r * 0.20f, cx + r * 0.58f, cy - r * 0.42f, tmpPaint);
            c.drawCircle(cx, cy + r * 0.20f, r * 0.14f, tmpPaint);
        } else if (kind == 12) {
            // 律动灯条：三根高低不一的竖条
            tmpPaint.setStyle(Paint.Style.FILL);
            float bw2 = r * 0.36f;
            c.drawRoundRect(new RectF(cx - r * 0.90f, cy - r * 0.28f, cx - r * 0.90f + bw2, cy + r * 0.88f),
                    bw2 * 0.5f, bw2 * 0.5f, tmpPaint);
            c.drawRoundRect(new RectF(cx - bw2 * 0.5f, cy - r * 0.94f, cx + bw2 * 0.5f, cy + r * 0.88f),
                    bw2 * 0.5f, bw2 * 0.5f, tmpPaint);
            c.drawRoundRect(new RectF(cx + r * 0.90f - bw2, cy - r * 0.08f, cx + r * 0.90f, cy + r * 0.88f),
                    bw2 * 0.5f, bw2 * 0.5f, tmpPaint);
        } else if (kind == 13) {
            // 歌词颜色：三只相交的圆（调色三原色）
            float rc = r * 0.60f;
            c.drawCircle(cx, cy - r * 0.42f, rc, tmpPaint);
            c.drawCircle(cx - r * 0.40f, cy + r * 0.34f, rc, tmpPaint);
            c.drawCircle(cx + r * 0.40f, cy + r * 0.34f, rc, tmpPaint);
        } else {
            // 播放三角（效果预览）
            Path tp = new Path();
            tp.moveTo(cx - r * 0.56f, cy - r * 0.92f);
            tp.lineTo(cx + r * 0.94f, cy);
            tp.lineTo(cx - r * 0.56f, cy + r * 0.92f);
            tp.close();
            c.drawPath(tp, tmpPaint);
        }
        tmpPaint.setStrokeCap(Paint.Cap.BUTT);
        tmpPaint.setStyle(Paint.Style.FILL);
    }

    /** 设置页行索引 → 滑块行号（1 歌词 2 时间 3 日期 5 悬浮）；不是滑块就 -1 */
    private int sliderRowOf(int i) {
        if (i == 1) return 1;
        if (i == 6) return 2;
        if (i == 7) return 3;
        if (i == 10) return 5;
        return -1;
    }

    /** 行号 → 该行的滑块矩形（1 歌词 2 时间 3 日期 5 悬浮） */
    private RectF trackFor(int row) {
        if (row == 1) return setTrack1;
        if (row == 2) return setTrack2;
        if (row == 3) return setTrack3;
        if (row == 5) return setTrack4;
        return null;
    }

    /** 四根滑块的当前比例（0~1） */
    private float setRatio(int row) {
        float v;
        if (row == 1) v = (lyricK * 56f - 26f) / 54f;
        else if (row == 2) v = (pSize - 0.14f) / 0.18f;
        else if (row == 3) v = (pDateK - 0.26f) / 0.42f;
        else v = (floatPct - 60f) / 90f;
        return Math.max(0f, Math.min(1f, v));
    }

    /** 拖「后台悬浮萌宠」时，在设置卡右侧把那只宠物按当前比例画出来 */
    private void drawFloatPreview(Canvas c) {
        if (pet == null) return;
        float h = vh * 0.26f * (floatPct / 100f);
        float w = h * pet.getWidth() / (float) pet.getHeight();
        float cx = vw * 0.875f, cy = vh * 0.60f;
        RectF dst = new RectF(cx - w * 0.5f, cy - h * 0.5f, cx + w * 0.5f, cy + h * 0.5f);
        c.drawBitmap(pet, null, dst, tmpPaint);
        tmpPaint.setTypeface(tfMed());
        tmpPaint.setTextAlign(Paint.Align.CENTER);
        tmpPaint.setTextSize(vh * 0.017f);
        tmpPaint.setColor(0xCCFFFFFF);
        c.drawText("后台悬浮实际大小", cx, cy + h * 0.5f + vh * 0.028f, tmpPaint);
    }

    /** 手指落点压在滑块上就返回滑块行号（1 歌词 2 时间 3 日期 5 悬浮），否则 -1 */
    private int setRowAt(float x, float y) {
        if (y < setContentTop || y > setContentBottom) return -1;
        for (int i = 0; i < SET_ROWS; i++) {
            int rn = sliderRowOf(i);
            if (rn < 0) continue;
            RectF t = trackFor(rn);
            if (t == null || t.width() <= 0f) continue;
            if (x >= t.left - dp(50) && x <= t.right + dp(50)
                    && y >= setRowRect[i].top && y <= setRowRect[i].bottom) return rn;
        }
        return -1;
    }

    /** 按手指 x 推出该行的值，边拖边生效 */
    private void applySetPointer(int row, float x) {
        RectF t = trackFor(row);
        if (t == null || t.width() <= 0f) return;
        float rt = Math.max(0f, Math.min(1f, (x - t.left) / t.width()));
        if (row == 1) {
            int px = Math.round(26f + rt * 54f);     // 歌词 26~80px
            lyricK = px / 56f;
        } else if (row == 2) {
            int pct = Math.round(14f + rt * 18f);    // 时间 14%~32%
            pSize = pct / 100f;
        } else if (row == 3) {
            float dk = 0.26f + rt * 0.42f;           // 日期 26%~68%（相对时间字号）
            pDateK = Math.round(dk * 100f) / 100f;
        } else {
            floatPct = Math.round(60f + rt * 90f);   // 悬浮 60%~150%
        }
    }

    /** 选走动速度：0 慢 · 1 中 · 2 快（立刻生效，悬浮那只不用重开） */
    private void pickWalkSpeed(int k) {
        walkSpeed = Math.max(0, Math.min(2, k));
        if (prefs != null) prefs.edit().putInt("set_walk_speed", walkSpeed).apply();
        invalidate();
    }

    /** 松手落盘：时间是 clk_size、日期是 clk_datek（和长按微调共用），歌词和悬浮另存自己的键 */
    private void saveSettings() {
        if (prefs == null) return;
        prefs.edit()
                .putBoolean("set_lyric_on", lyricOn)
                .putBoolean("set_wx_on", wxOn)
                .putBoolean("set_float_on", floatOn)
                .putFloat("set_lyric_k", lyricK)
                .putBoolean("set_lyric_lock", lyricLock)
                .putFloat("set_lyric_shift", lyricShift)
                .putFloat("set_lyric_sx", lyricShiftX)
                .putInt("set_lyric_font", fontIdx)
                .putInt("set_lyric_color", lyricColorIdx)
                .putFloat("clk_size", pSize)
                .putFloat("clk_datek", pDateK)
                .putInt("clk_pos", pPos)
                .putFloat("set_float_pct", floatPct)
                .putBoolean("set_walk_on", walkOn)
                .putInt("set_walk_speed", walkSpeed)
                .putInt("set_lb_style", lbStyle)
                .putBoolean("set_lb_on", lbOn)
                .apply();
    }

    /** 一键把显示相关的设置全恢复出厂：歌词开关/大小、时间大小与位置、日期大小、后台悬浮大小 */
    private void resetAllSettings() {
        lyricOn = true;
        lyricK = 1f;                 // 歌词回到 56px
        lyricLock = true;            // 歌词回到锁住状态
        lyricShift = 0f;             // 歌词回到默认位置
        lyricShiftX = 0f;
        fontIdx = 0;                 // 歌词字体回到默认
        lyricColorIdx = 0;           // 歌词颜色回到纯白
        lyricDrag = false;
        pSize = 0.2000f;
        pMargin = 0.0176f;
        pBase = 0.240f;
        pGap = 0.093f;
        pDateK = 0.414f;
        pPos = 0;                    // 时间回到左上角
        floatPct = 100f;
        walkOn = true;               // 走动回到开启、速度回到慢
        walkSpeed = 0;
        wxOn = true;
        floatOn = true;
        lbOn = true;                 // 律动灯条回到开启
        lbStyle = 1;                 // 律动灯条回到默认霓虹
        lbEnergy = 0f;
        lbLastAt = 0L;
        resetLyric();
        if (prefs != null) {
            prefs.edit()
                    .putBoolean("set_lyric_on", lyricOn)
                    .putBoolean("set_wx_on", wxOn)
                    .putBoolean("set_float_on", floatOn)
                    .putFloat("set_lyric_k", lyricK)
                    .putBoolean("set_lyric_lock", lyricLock)
                    .putFloat("set_lyric_shift", lyricShift)
                    .putFloat("set_lyric_sx", lyricShiftX)
                    .putInt("set_lyric_font", fontIdx)
                    .putInt("set_lyric_color", lyricColorIdx)
                    .putFloat("clk_size", pSize)
                    .putFloat("clk_margin", pMargin)
                    .putFloat("clk_base", pBase)
                    .putFloat("clk_gap", pGap)
                    .putFloat("clk_datek", pDateK)
                    .putInt("clk_pos", pPos)
                    .putFloat("set_float_pct", floatPct)
                    .putBoolean("set_walk_on", walkOn)
                    .putInt("set_walk_speed", walkSpeed)
                    .putInt("set_lb_style", lbStyle)
                    .putBoolean("set_lb_on", lbOn)
                    .apply();
        }
        resetTipAt = SystemClock.uptimeMillis();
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
            tmpPaint.setTypeface(tfMed());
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
                    : tfBlack());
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

        tmpPaint.setTypeface(tfBlack());
        tmpPaint.setTextAlign(Paint.Align.CENTER);
        tmpPaint.setTextSize(vh * 0.030f);
        tmpPaint.setColor(0xFF2B2B33);
        c.drawText("关于", r.centerX(), r.top + dp(58), tmpPaint);

        tmpPaint.setTypeface(tfMed());
        tmpPaint.setTextSize(vh * 0.0192f);
        tmpPaint.setColor(0xFF6A6A78);
        c.drawText("作者：噜噜大王、Zgaiss", r.centerX(), r.top + dp(104), tmpPaint);

        tmpPaint.setTypeface(tfNorm());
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

        tmpPaint.setTypeface(tfNorm());
        tmpPaint.setTextAlign(Paint.Align.CENTER);
        tmpPaint.setTextSize(vh * 0.0165f);
        tmpPaint.setColor(0xFF9A9AA6);
        c.drawText("点左上角「返回」关闭", r.centerX(), r.bottom - dp(26), tmpPaint);
        tmpPaint.setTextAlign(Paint.Align.LEFT);
        tmpPaint.setStyle(Paint.Style.FILL);
    }

    /** 关于页的小节：标题 + 黄色短横 + 自动换行正文，返回下一段的 y */
    private float drawBlock(Canvas c, float x, float y, float w, String head, String body) {
        tmpPaint.setTypeface(tfMed());
        tmpPaint.setTextAlign(Paint.Align.LEFT);
        tmpPaint.setTextSize(vh * 0.0202f);
        tmpPaint.setColor(0xFF3A3A46);
        c.drawText(head, x, y, tmpPaint);
        tmpPaint.setColor(0xFFFFC73D);
        c.drawRect(x, y + dp(9), x + dp(32), y + dp(13), tmpPaint);

        tmpPaint.setTypeface(tfNorm());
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
        // 设置页正在拖动滑块时同样轻压暗，好让用户看清时间和歌词的实时变化
        boolean setDragging = (bgPage == PG_SETTINGS && (setRow > 0
                || (setFontPreviewAt > 0L && now - setFontPreviewAt < 1600L)));
        tmpPaint.setColor(bgPage == PG_COLOR ? 0x3312101C : (setDragging ? 0x2E12101C : 0x9E12101C));
        c.drawRect(0, 0, vw, vh, tmpPaint);

        if (bgPage == PG_TOP) drawFakeWarn(c);
        if (bgPage == PG_SETTINGS) {
            if (setRow == 5) drawFloatPreview(c);   // 只有拖「后台悬浮萌宠」那颗才拉出宠物
            drawSettingsCard(c);
            tmpPaint.setTextAlign(Paint.Align.LEFT);
            return;
        }
        if (bgPage == PG_ABOUT) {
            // 关于卡片是不透明的，先画卡片再画返回按钮，否则 16:9 屏上返回按钮右半截会被盖住
            drawAboutCard(c);
            drawBack(c);
            tmpPaint.setTextAlign(Paint.Align.LEFT);
            return;
        }

        tmpPaint.setTextAlign(Paint.Align.CENTER);
        tmpPaint.setTypeface(tfMed());
        tmpPaint.setTextSize(vh * 0.033f);
        tmpPaint.setColor(0xF5FFFFFF);
        String t = pageTitle();
        if (t.length() > 0) c.drawText(t, vw * 0.5f, vh * 0.115f, tmpPaint);
        tmpPaint.setTextSize(vh * 0.021f);
        tmpPaint.setColor(0xB3FFFFFF);
        String h = pageHint();
        if (h.length() > 0) c.drawText(h, vw * 0.5f, vh * 0.115f + vh * 0.045f, tmpPaint);

        if (bgPage != PG_TOP) drawBack(c);
        else drawMenuClose(c);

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
                tmpPaint.setTypeface(tfMed());
                tmpPaint.setTextSize(inner.height() * 0.125f);
                tmpPaint.setTextAlign(Paint.Align.LEFT);
                tmpPaint.setColor(lumOf(dayPal[3]) > 150 ? 0xCC4A4560 : 0xD9FFFFFF);
                c.drawText("早", inner.left + dp(6), inner.top + inner.height() * 0.18f, tmpPaint);
                tmpPaint.setTextAlign(Paint.Align.RIGHT);
                tmpPaint.setColor(lumOf(nightPal[3]) > 150 ? 0xCC4A4560 : 0xD9FFFFFF);
                c.drawText("晚", inner.right - dp(6), inner.top + inner.height() * 0.18f, tmpPaint);

                c.restoreToCount(sav);
                tmpPaint.setTextAlign(Paint.Align.CENTER);
                tmpPaint.setTypeface(tfMed());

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
