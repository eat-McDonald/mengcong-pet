package com.xpeng.mengcong;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Process;
import android.os.SystemClock;

/**
 * 车机音乐律动采集（v3.0.30 起只用麦克风）：
 * 车机不 root 拿不到系统混音（Visualizer session 0 不出数），所以不再尝试，直接用麦克风 AudioRecord 抓环境声。
 * - 有没有录音权限只看 hasPermission()：有权限徽标就显示「已生效」、灯条一直画（安静低位呼吸，有声随音量起伏）；
 * - 自适应增益：跟住房间底噪做噪声地板，再把信号按「近期峰值」归一化，安静的车厢也能跟着音乐起伏，不设死阈值。
 */
public final class AudioBeat {
    private static final Object LOCK = new Object();

    private static volatile boolean want = false;      // 是否希望采集（灯条开关开着）
    private static volatile boolean started = false;
    private static volatile int mode = 0;              // 0 未启动 2 麦克风采集中
    private static volatile float level = 0f;          // 平滑能量 0~1
    private static volatile float beat = 0f;           // 节拍脉冲 0~1（快起慢落）
    private static volatile long lastSigAt = 0L;       // 最近一次采到「有声音能量」的时刻
    private static volatile long lastDataAt = 0L;      // 最近一次采到数据的时刻
    private static volatile long lastTryAt = 0L;
    private static volatile long failAt = 0L;          // 最近一次采集启动失败的时刻（失败后退避 6 秒再试）
    private static volatile long gen = 0L;             // 代次：停一次加 1，旧线程自己退出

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

    /** 采集线程是否还在出数（徽标不再看它，灯条也不看它，只保留给调试/兼容） */
    public static boolean active() {
        long now = SystemClock.uptimeMillis();
        return want && mode == 2 && lastDataAt > 0L && now - lastDataAt < 1600L;
    }

    /** 当前采集方式：0 没启动 2 麦克风 */
    public static int mode() {
        return mode;
    }

    public static float level() {
        return level;
    }

    public static float beat() {
        return beat;
    }

    /** 每帧可以调（内部限流）：on=true 按需启动麦克风采集，on=false 彻底停掉释放资源 */
    public static void ensure(Context ctx, boolean on) {
        if (!on) {
            disable();
            return;
        }
        want = true;
        if (started && mode == 2) return;
        long now = SystemClock.uptimeMillis();
        if (now - lastTryAt < 1500L) return;
        if (now - failAt < 6000L) return;
        lastTryAt = now;
        if (ctx == null || !hasPermission(ctx)) {
            return;
        }
        synchronized (LOCK) {
            if (started && mode == 2) return;
            started = true;
            startMic(ctx.getApplicationContext());
        }
    }

    /** 关掉灯条/退出页面：停采集，清掉状态 */
    public static void disable() {
        want = false;
        started = false;
        mode = 0;
        level = 0f;
        beat = 0f;
        lastSigAt = 0L;
        lastDataAt = 0L;
        gen++;
        final AudioRecord r = rec;
        rec = null;
        if (r != null) {
            try {
                r.stop();
            } catch (Throwable ignore) { }
        }
    }

    private static void push(float norm) {
        if (!want) return;
        long now = SystemClock.uptimeMillis();
        mode = 2;
        lastDataAt = now;
        float n = Math.max(0f, Math.min(1f, norm));
        level += (n - level) * 0.35f;
        beat = Math.max(n, beat * 0.88f);
        if (n > 0.06f) lastSigAt = now;
    }

    /* ================= 麦克风抓环境声（自适应增益） ================= */

    private static void startMic(final Context app) {
        if (!want) {
            started = false;
            return;
        }
        final long myGen = ++gen;
        mode = 2;
        lastDataAt = 0L;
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
                        synchronized (LOCK) {
                            if (myGen == gen) { mode = 0; started = false; }
                        }
                        failAt = SystemClock.uptimeMillis();
                        return;
                    }
                    rec = r;
                    try {
                        r.startRecording();
                    } catch (Throwable e) {
                        rec = null;
                        try { r.release(); } catch (Throwable ignore) { }
                        synchronized (LOCK) {
                            if (myGen == gen) { mode = 0; started = false; }
                        }
                        failAt = SystemClock.uptimeMillis();
                        return;
                    }
                    short[] pcm = new short[1024];
                    float noise = 0.003f;   // 房间底噪（RMS），慢慢跟着走
                    float peak = 0.02f;     // 近期信号峰值，自适应参考电平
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
                        // 噪声地板：只在安静时慢慢跟（底噪低于 2.2 倍噪声才算安静）
                        if (rms < noise * 2.2f) noise += (rms - noise) * 0.02f;
                        if (noise < 0.0005f) noise = 0.0005f;
                        float sig = rms - noise * 1.6f;
                        if (sig < 0f) sig = 0f;
                        // 自适应参考：大信号快跟、安静慢落，声音变小后增益慢慢提起来
                        if (sig > peak) peak += (sig - peak) * 0.35f;
                        else peak += (sig - peak) * 0.0025f;
                        if (peak < 0.012f) peak = 0.012f;
                        float ref = Math.max(0.014f, peak * 0.55f);
                        float norm = 0f;
                        if (sig > 0.0012f) {
                            norm = (float) Math.min(1.0, Math.pow(sig / ref, 0.70));
                        }
                        if (want && myGen == gen) push(norm);
                    }
                } catch (Throwable e) {
                    // 静默失败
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
                    synchronized (LOCK) {
                        if (myGen == gen) {
                            mode = 0;
                            started = false;
                            if (want) failAt = SystemClock.uptimeMillis();
                        }
                    }
                }
            }
        }, "PetAudioBeat");
        t.setDaemon(true);
        try {
            t.start();
        } catch (Throwable e) {
            synchronized (LOCK) {
                mode = 0;
                started = false;
            }
            failAt = SystemClock.uptimeMillis();
        }
    }
}
