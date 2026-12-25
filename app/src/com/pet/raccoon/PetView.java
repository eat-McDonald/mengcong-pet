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
            R.drawable.pet8, R.drawable.pet, R.drawable.pet4, R.drawable.pet5, R.drawable.pet10};
    private static final String[] PET_NAME = {"小P", "白云猫", "小柴犬", "小熊猫", "小浣熊",
            "大熊猫", "噦噦", "噦妹", "噦噦&噦妹", "皮卡丘"};
    private static final String[] PET_TAG = {"XPENG", "MILK", "CHAI", "PANDA", "RACCOON", "BAMBOO",
            "SHIZI", "DUCK", "DUO", "PIKA"};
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
            {0.5000f, 0.5600f}};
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

    private final float[] verts = new float[VN * 2];
    private final float[] vx0 = new float[VN];
    private final float[] vy0 = new float[VN];
    private final float[] wFruit = new float[VN];
    private final float[] wHead = new float[VN];

    private final Paint petPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tmpPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint partPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint clockPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint clockSubPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint halowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF dst = new RectF();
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
        petIdx = Math.max(0, Math.min(PET_RES.length - 1, prefs.getInt("idx", 0)));
        applyPet(petIdx);

        bornAt = SystemClock.uptimeMillis();
        blinkAt = bornAt + 2600;
        setKeepScreenOn(true);
    }

    /** 切到第 i 只萌宠：换贴图，并按新图重算网格基准与脖子位置 */
    private void applyPet(int i) {
        pet = petBmps[i];
        spriteW = pet.getWidth();
        spriteH = pet.getHeight();
        axFrac = PET_GEO[i][0];
        boolean duoArt = (PET_RES[i] == R.drawable.pet5);
        warpK = duoArt ? 0f : 1f;
        animK = duoArt ? 0.55f : 1f;
        neckPX = 0.5f * spriteW;
        neckPY = PET_GEO[i][1] * spriteH;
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
    }

    private void switchPet(int i) {
        if (i < 0 || i >= PET_RES.length || i == petIdx) return;
        petIdx = i;
        prefs.edit().putInt("idx", i).apply();
        applyPet(i);
        burstHearts(cx, groundY - bh * 0.55f, 7);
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
        narrow = h > w * 1.12f;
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
            k = Math.min(h * 0.45f / spriteH, w * 0.92f / spriteW);
            bw = spriteW * k;
            bh = spriteH * k;
            cx = w * 0.5f;
            groundY = h * 0.995f;
        } else {
            k = Math.min(h * 0.63f / spriteH, w * 0.84f / spriteW);
            bw = spriteW * k;
            bh = spriteH * k;
            cx = w * 0.5f;
            groundY = h * 0.935f;
        }

        bgPaint.setShader(new LinearGradient(0, 0, 0, h,
                new int[]{0xFF9E97C2, 0xFFC0BADD, 0xFFDED9EF, 0xFFF4F2FA, 0xFFE5E0F1, 0xFFCBC5DF},
                new float[]{0f, 0.22f, 0.45f, 0.63f, 0.84f, 1f}, Shader.TileMode.CLAMP));

        haloGrad = new RadialGradient(cx, groundY - bh * 0.52f, Math.min(w, h) * 0.86f,
                new int[]{0x3AFFFFFF, 0x12FFFFFF, 0x00FFFFFF},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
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
                if (tunerOpen) {
                    handleTunerTap(e.getX(), e.getY());
                    return true;
                }
                if (pickerOpen) {
                    handlePickerTap(e.getX(), e.getY());
                    return true;
                }
                if (!overlayMode && !narrow && btnR > 0
                        && Math.hypot(e.getX() - btnCx, e.getY() - btnCy) <= btnR * 1.5f) {
                    pickerOpen = true;
                    invalidate();
                    return true;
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
    }

    /* ---------------- 主循环 ---------------- */

    @Override
    protected void onDraw(Canvas c) {
        now = SystemClock.uptimeMillis();
        float dt = firstFrame ? 0.016f : Math.min(0.05f, (now - lastDraw) / 1000f);
        lastDraw = now;
        firstFrame = false;
        float t = (now - bornAt) / 1000f;

        update(dt);
        drawScene(c, t);
        postInvalidateOnAnimation();
    }

    private void update(float dt) {
        if (blinkStart < 0 && now >= blinkAt) {
            blinkStart = now;
            blinkDur = (rnd.nextInt(5) == 0) ? 460L : 290L;
            blinkAt = now + 2300 + rnd.nextInt(4000);
        }
        if (blinkStart > 0 && now - blinkStart > blinkDur + 260) blinkStart = -1;
        if (now - tapAt > 1900) tapHeadDeg = 0f;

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

        float breathe = 0.014f * animK * (float) Math.sin(t * TAU / 3.4f);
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

        c.save();
        c.translate(cx, groundY - hop);
        c.drawBitmapMesh(pet, MX, MY, verts, 0, null, 0, petPaint);

        // 眨眼：闭眼贴片走同一套网格顶点，和身体完全同步，不会穿模（只有小柿子有闭眼贴图）
        float ba = (PET_RES[petIdx] == R.drawable.pet) ? blinkAlpha() : 0f;
        if (ba > 0.01f) {
            petPaint.setAlpha((int) (255 * clamp(ba, 0f, 1f)));
            c.drawBitmapMesh(eye, MX, MY, verts, 0, null, 0, petPaint);
            petPaint.setAlpha(255);
        }
        c.restore();

        drawParts(c);
        if (!overlayMode) {
            drawClock(c);

            tmpPaint.setShader(vignetteGrad);
            c.drawRect(0, 0, vw, vh, tmpPaint);

            // 左下角换宠按钮：只在横版大窗出现，1/3 分屏窄窗不画
            if (!narrow) drawSwitchButton(c);
            if (pickerOpen && !narrow) drawPicker(c);
            if (tunerOpen && !narrow) drawTuner(c);
        }
    }

    /* ---------------- 换宠按钮 + 选择面板 ---------------- */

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
        tmpPaint.setStyle(Paint.Style.FILL);
        tmpPaint.setColor(0x8A2A2340);
        c.drawRect(0, 0, vw, vh, tmpPaint);

        // 两行分组：第一行默认萌宠，第二行后加的新萌宠
        int row1 = Math.min(6, PET_RES.length);
        int row2 = PET_RES.length - row1;

        float gap = dp(14);
        float cardW = Math.min(vw * 0.155f, vh * 0.28f);
        cardW = Math.min(cardW, (vw * 0.94f - (row1 - 1) * gap) / row1);
        float cardH = cardW * 1.32f;
        float labelH = vh * 0.062f;
        float gapY = vh * 0.045f;
        float totalH = labelH * 2 + cardH * 2 + gapY;
        float y0 = Math.max(vh * 0.06f, (vh - totalH) * 0.5f);

        float nameSize = Math.min(vh * 0.025f, cardW * 0.20f);
        float tagSize = Math.min(vh * 0.015f, cardW * 0.12f);

        tmpPaint.setTextAlign(Paint.Align.CENTER);
        tmpPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));

        for (int g = 0; g < 2; g++) {
            int startIdx = g == 0 ? 0 : row1;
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
                int i = startIdx + j;
                float l = x0 + j * (cardW + gap);
                cardRect[i].set(l, top, l + cardW, top + cardH);
                boolean sel = (i == petIdx);

                tmpPaint.setStyle(Paint.Style.FILL);
                tmpPaint.setColor(sel ? 0x5CFFFFFF : 0x2BFFFFFF);
                c.drawRoundRect(cardRect[i], dp(16), dp(16), tmpPaint);
                tmpPaint.setStyle(Paint.Style.STROKE);
                tmpPaint.setStrokeWidth(sel ? dp(2.4f) : dp(1.2f));
                tmpPaint.setColor(sel ? 0xFFFFFFFF : 0x59FFFFFF);
                c.drawRoundRect(cardRect[i], dp(16), dp(16), tmpPaint);
                tmpPaint.setStyle(Paint.Style.FILL);

                // 缩略图（贴图缺失时跳过，避免空指针）
                Bitmap b = petBmps[i];
                if (b == null || b.isRecycled()) continue;
                float boxW = cardW * 0.84f, boxH = cardH * 0.66f;
                float sc = Math.min(boxW / b.getWidth(), boxH / b.getHeight());
                float dw = b.getWidth() * sc, dh = b.getHeight() * sc;
                float dl = l + (cardW - dw) * 0.5f;
                float dt = top + cardH * 0.06f + (boxH - dh) * 0.5f;
                dst.set(dl, dt, dl + dw, dt + dh);
                c.drawBitmap(b, null, dst, petPaint);

                // 名字 + 角标
                tmpPaint.setTextAlign(Paint.Align.CENTER);
                tmpPaint.setTextSize(nameSize);
                tmpPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                tmpPaint.setColor(0xFFFFFFFF);
                c.drawText(PET_NAME[i], l + cardW * 0.5f, top + cardH - vh * 0.026f, tmpPaint);
                tmpPaint.setTextSize(tagSize);
                tmpPaint.setColor(sel ? 0xCCFFFFFF : 0x8CFFFFFF);
                c.drawText(PET_TAG[i], l + cardW * 0.5f, top + cardH - vh * 0.009f, tmpPaint);
                tmpPaint.setTextAlign(Paint.Align.LEFT);
            }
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
            clockSubPaint.setColor(0x808B84A6);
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
}
