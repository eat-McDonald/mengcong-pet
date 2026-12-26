package com.xpeng.mengcong;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 把崩溃/软异常写到 filesDir/crash.log，
 * 手机端上传页可以点「看日志」直接读出来，不用 adb。
 */
public class CrashLog {

    public static File file(Context ctx) {
        return new File(ctx.getFilesDir(), "crash.log");
    }

    public static void write(Context ctx, String where, Throwable e) {
        try {
            StringWriter sw = new StringWriter();
            PrintWriter pw = new PrintWriter(sw);
            pw.println("==== " + new SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(new Date())
                    + "  " + where);
            if (e != null) e.printStackTrace(pw);
            pw.flush();
            File f = file(ctx);
            // 只留最近 3 次，别把存储撑大
            FileOutputStream fo = new FileOutputStream(f, f.exists());
            fo.write(sw.toString().getBytes("UTF-8"));
            fo.flush();
            fo.close();
            if (f.length() > 200 * 1024) {
                try { f.delete(); } catch (Throwable ignore) { }
            }
        } catch (Throwable ignore) {
        }
    }

    /** 装一个总兜底：主线程崩之前先落盘，日志才不会丢 */
    public static void install(final Context ctx) {
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override public void uncaughtException(Thread t, Throwable e) {
                write(ctx, "CRASH@" + t.getName(), e);
                if (prev != null) prev.uncaughtException(t, e);
            }
        });
    }
}
