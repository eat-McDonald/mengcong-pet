package com.xpeng.mengcong;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.audiofx.Visualizer;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;

/**
 * 车机音乐节拍采集：
 * 1) 首选系统混音 Visualizer(session 0)——直接拿车机正在播放的音频波形，不挑音源（电台/蓝牙/U 盘都行）；
 * 2) 拿不到（部分 ROM 限制 session 0 / 不出数）自动退回麦克风 AudioRecord 抓环境声；
 * 3) 都拿不到就保持未生效（active()=false），灯条不亮、开关旁徽标显示未生效，绝不假装在律动。
 * 需要 RECORD_AUDIO 权限。
 */
public final class AudioBeat {
    private static final Object LOCK = new Object();

    private static volatile boolean want = false;      // 是否希望采集（灯条开关开着）
    private static volatile boolean started = false;
    private static volatile int mode = 0;              // 0 未抓到 1 系统混音 2 麦克风
    private static volatile float level = 0f;          // 平滑能量 0~1
    private static volatile float beat = 0f;           // 节拍脉冲 0~1（快起慢落）
    private static volatile long lastSigAt = 0L;       // 最近一次采到「有音乐能量」的时刻
    private static volatile long lastDataAt = 0L;      // 最近一次采到数据的时刻
    private static volatile long lastTryAt = 0L;
    private static volatile long failAt = 0L;          // 最近一次采集启动失败的时刻（失败后退避 6 秒再试）
    private static volatile long gen = 0L;             // 代次：停一次加 1，旧线程自己退出

    private static Visualizer vis;
    private static AudioRecord rec;

    private AudioBeat() { }

    public static boolean hasPermission(Context ctx) {
        if (ctx == null) return false;
        try {
            return ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                    == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable e) {
            return false;
        }
    }

    /** 是否真正抓到了正在播放的音乐（1.6 秒内有过有效音频能量） */
    public static boolean active() {
        long now = SystemClock.uptimeMillis();
        return want && lastSigAt > 0L && now - lastSigAt < 1600L && (mode == 1 || mode == 2);
    }

    /** 当前采集方式：0 没抓到 1 系统混音 2 麦克风 */
    public static int mode() {
        return mode;
    }

    public static float level() {
        return level;
    }

    public static float beat() {
        return beat;
    }

    private static Handler mainHandler() {
        return new Handler(Looper.getMainLooper());
    }

    /** 每帧可以调（内部限流）：on=true 按需启动采集，on=false 彻底停掉释放资源 */
    public static void ensure(Context ctx, boolean on) {
        if (!on) {
            disable();
            return;
        }
        want = true;
        if (started && mode != 0) return;
        long now = SystemClock.uptimeMillis();
        if (now - lastTryAt < 1500L) return;
        if (mode == 0 && now - failAt < 6000L) return;
        lastTryAt = now;
        if (ctx == null || !hasPermission(ctx)) return;
        synchronized (LOCK) {
            if (started && mode != 0) return;
            started = true;
            final Context app = ctx.getApplicationContext();
            try {
                mainHandler().post(new Runnable() {
                    @Override
                    public void run() {
                        if (!want || !hasPermission(app)) {
                            return;
                        }
                        if (!startVisualizer(app)) {
                            startMic(app);
                        }
                        failAt = SystemClock.uptimeMillis();
                    }
                });
            } catch (Throwable ignore) {
                started = false;
            }
        }
    }

    /** 关掉灯条/退出页面：停采集，清掉状态（样式不影响，只停抓取） */
    public static void disable() {
        boolean had = want || started || mode != 0;
        want = false;
        started = false;
        mode = 0;
        level = 0f;
        beat = 0f;
        lastSigAt = 0L;
        lastDataAt = 0L;
        gen++;
        if (!had) return;
        try {
            mainHandler().post(new Runnable() {
                @Override
                public void run() {
                    releaseVis();
                }
            });
        } catch (Throwable ignore) { }
        final AudioRecord r = rec;
        rec = null;
        if (r != null) {
            try {
                r.stop();
            } catch (Throwable ignore) { }
        }
    }

    private static void releaseVis() {
        Visualizer v = vis;
        vis = null;
        if (v != null) {
            try {
                v.setEnabled(false);
            } catch (Throwable ignore) { }
            try {
                v.release();
            } catch (Throwable ignore) { }
        }
    }

    private static void push(int m, float norm) {
        if (!want) return;
        long now = SystemClock.uptimeMillis();
        mode = m;
        lastDataAt = now;
        float n = Math.max(0f, Math.min(1f, norm));
        level += (n - level) * 0.35f;
        beat = Math.max(n, beat * 0.88f);
        if (n > 0.06f) lastSigAt = now;
    }

    /* ================= 方案一：系统混音 Visualizer(session 0) ================= */

    private static boolean startVisualizer(final Context app) {
        try {
            releaseVis();
            final Visualizer v = new Visualizer(0);
            int[] range = Visualizer.getCaptureSizeRange();
            int size = (range != null && range.length >= 2) ? Math.min(1024, range[1]) : 1024;
            if (size < 128) size = 128;
            int r0 = v.setCaptureSize(size);
            if (r0 != Visualizer.SUCCESS) {
                try { v.release(); } catch (Throwable ignore) { }
                return false;
            }
            int rate = Visualizer.getMaxCaptureRate();
            if (rate <= 0) rate = 20000;
            int r1 = v.setDataCaptureListener(new Visualizer.OnDataCaptureListener() {
                @Override
                public void onWaveFormDataCapture(Visualizer visualizer, byte[] waveform, int samplingRate) {
                    if (!want || waveform == null || waveform.length == 0) return;
                    double sum = 0;
                    for (int i = 0; i < waveform.length; i++) {
                        double s = waveform[i] / 128.0;
                        sum += s * s;
                    }
                    float rms = (float) Math.sqrt(sum / waveform.length);
                    // 8bit 波形：安静底噪约 0.005~0.02，正常音乐 0.05~0.30 → 归一化到 0~1
                    float n;
                    if (rms <= 0.030f) n = 0f;
                    else n = (float) Math.min(1.0, Math.pow((rms - 0.030f) / 0.22f, 0.7));
                    push(1, n);
                }

                @Override
                public void onFftDataCapture(Visualizer visualizer, byte[] fft, int samplingRate) { }
            }, rate, true, false);
            if (r1 != Visualizer.SUCCESS) {
                try { v.release(); } catch (Throwable ignore) { }
                return false;
            }
            v.setEnabled(true);
            vis = v;
            mode = 1;
            lastDataAt = 0L;
            // 看门狗：1.8 秒不出数据说明这个 ROM 不给 session 0，自动换麦克风
            mainHandler().postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (!want || mode != 1) return;
                    long now = SystemClock.uptimeMillis();
                    if (lastDataAt == 0L || now - lastDataAt > 1800L) {
                        releaseVis();
                        mode = 0;
                        startMic(app);
                    }
                }
            }, 1800L);
            return true;
        } catch (Throwable e) {
            mode = 0;
            return false;
        }
    }

    /* ================= 方案二：麦克风抓环境声 ================= */

    private static void startMic(final Context app) {
        if (!want || mode == 2) return;
        final long myGen = ++gen;
        mode = 2;
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
                } catch (Throwable ignore) { }
                AudioRecord r = null;
                try {
                    int sr = 16000;
                    int min = AudioRecord.getMinBufferSize(sr, AudioFormat.CHANNEL_IN_MONO,
                            AudioFormat.ENCODING_PCM_16BIT);
                    if (min <= 0) min = 2048;
                    int buf = Math.max(min * 2, 4096);
                    // 音源依次试：麦克风 → 语音识别源（部分车机只开这个）→ 默认
                    int[] sources = {MediaRecorder.AudioSource.MIC,
                            MediaRecorder.AudioSource.VOICE_RECOGNITION,
                            MediaRecorder.AudioSource.DEFAULT};
                    for (int si = 0; si < sources.length && r == null; si++) {
                        try {
                            AudioRecord tr = new AudioRecord(sources[si], sr,
                                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, buf);
                            if (tr.getState() == AudioRecord.STATE_INITIALIZED) r = tr;
                            else try { tr.release(); } catch (Throwable ignore) { }
                        } catch (Throwable ignore) { }
                    }
                    if (r == null) {
                        mode = 0;
                        failAt = SystemClock.uptimeMillis();
                        return;
                    }
                    rec = r;
                    try {
                        r.startRecording();
                    } catch (Throwable e) {
                        rec = null;
                        try { r.release(); } catch (Throwable ignore) { }
                        mode = 0;
                        failAt = SystemClock.uptimeMillis();
                        return;
                    }
                    short[] pcm = new short[1024];
                    float noise = 0.003f;
                    while (want && myGen == gen) {
                        int n;
                        try {
                            n = r.read(pcm, 0, pcm.length);
                        } catch (Throwable e) {
                            break;
                        }
                        if (n <= 0) {
                            if (!want || myGen != gen) break;
                            SystemClock.sleep(20);
                            continue;
                        }
                        double sum = 0;
                        for (int i = 0; i < n; i++) {
                            double s = pcm[i] / 32768.0;
                            sum += s * s;
                        }
                        float rms = (float) Math.sqrt(sum / Math.max(1, n));
                        // 噪声地板慢慢跟着安静时的底噪走；有信号时不动
                        if (rms < noise * 2.2f) noise += (rms - noise) * 0.02f;
                        float sig = rms - noise * 1.8f;
                        float norm;
                        if (sig <= 0.0015f) norm = 0f;
                        else norm = (float) Math.min(1.0, Math.pow(sig / 0.060f, 0.65));
                        if (want && myGen == gen) push(2, norm);
                    }
                } catch (Throwable e) {
                    // 静默失败：mode 归零，徽标会显示未生效
                } finally {
                    if (rec == r) rec = null;
                    try {
                        if (r != null) {
                            if (r.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) {
                                try { r.stop(); } catch (Throwable ignore) { }
                            }
                            try { r.release(); } catch (Throwable ignore) { }
                        }
                    } catch (Throwable ignore) { }
                    if (myGen == gen && mode == 2) mode = 0;
                }
            }
        }, "PetAudioBeat");
        t.setDaemon(true);
        try {
            t.start();
        } catch (Throwable e) {
            mode = 0;
        }
    }
}
