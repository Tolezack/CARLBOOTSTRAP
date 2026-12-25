package git.artdeell.dnbootstrap;

import android.app.ActivityManager;
import android.content.Context;
import android.os.Build;
import android.os.Debug;
import android.os.PowerManager;
import android.os.SystemClock;
import android.system.Os;
import android.util.AtomicFile;
import android.util.Log;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Locale;
import java.util.Properties;

/**
 * CARLBOOTSTRAP SMART PERF v1: opt-in only; safe game defaults are preserved.
 *
 * Uses frame presentations (not screen refresh), free RAM and Android thermal status.
 * Only chooses the buffer size for the NEXT game launch. Resizing a running EGL
 * SurfaceView may recreate the surface and crash GLFW/CoreCLR, so it is avoided.
 * Does not kill SystemUI, other apps, clear caches, modify saves or patch game DLLs.
 */
public final class CarlOptimization {
    private static final String TAG = "CARLBOOTSTRAP";
    private static final String CONTROL = ".carl-smart-control";
    private static final String STATE = ".carl-smart-state";
    private static final float[] SCALES = { .60f, .70f, .75f, .80f, .85f, .90f, 1.0f };
    private static final float DEFAULT_SCALE = 1.0f;
    private static volatile Thread watcher;
    private CarlOptimization() {}

    private static Properties load(File base, String name) {
        Properties p = new Properties();
        File f = new File(base, name);
        if (!f.isFile()) return p;
        try (FileInputStream in = new FileInputStream(f)) { p.load(in); }
        catch (Exception e) { Log.w(TAG, "SMART PERF cannot read " + name, e); }
        return p;
    }

    private static void store(File base, String name, Properties p) throws IOException {
        AtomicFile file = new AtomicFile(new File(base, name));
        FileOutputStream stream = null;
        try {
            stream = file.startWrite();
            p.store(stream, "CARLBOOTSTRAP automatic performance");
            file.finishWrite(stream);
        } catch (IOException | RuntimeException e) {
            if (stream != null) file.failWrite(stream);
            throw e;
        }
    }

    public static boolean enabled(File base) {
        return "on".equals(load(base, CONTROL).getProperty("mode", "off"));
    }

    public static void setEnabled(File base, boolean enabled) throws IOException {
        Properties p = new Properties();
        p.setProperty("mode", enabled ? "on" : "off");
        store(base, CONTROL, p);
        Log.i(TAG, "SMART PERF v1 " + (enabled ? "enabled" : "disabled"));
    }

    private static int scaleIndex(File base) {
        Properties p = load(base, STATE);
        try {
            float value = Float.parseFloat(p.getProperty("scale", "1.0"));
            for (int i = 0; i < SCALES.length; ++i)
                if (Math.abs(SCALES[i] - value) < .015f) return i;
        } catch (NumberFormatException ignored) { }
        return SCALES.length - 1; // original/native 100% resolution
    }

    /** Called by MainActivity when it configures SurfaceView, before GLFW starts. */
    public static float currentScale(Context context) {
        File base = context.getFilesDir();
        if (enabled(base)) return SCALES[scaleIndex(base)];
        // When adaptive mode is off, honor only the user's explicit manual preset.
        float manual = context.getSharedPreferences("carl_perf", Context.MODE_PRIVATE)
                .getFloat("render_scale", 1.0f);
        return Math.max(0.5f, Math.min(1.0f, manual));
    }

    public static String status(File base) {
        if (!enabled(base)) return "Desativado — resolução manual; GC original do .NET";
        int pct = Math.round(SCALES[scaleIndex(base)] * 100);
        String gc = load(base, STATE).getProperty("gc", "4");
        return "Ativado — próximo jogo: " + pct + "% da resolução; economia GC "
                + ("6".equals(gc) ? "alta" : "moderada");
    }

    /** Set .NET GC flags before hostfxr/CLR starts. Does not cap available heap. */
    public static void apply(File base, int runtimeMajor) throws IOException {
        if (!enabled(base) || runtimeMajor < 10) {
            Log.i(TAG, "SMART PERF v1: disabled or .NET 8; preserving runtime defaults");
            return;
        }
        String gc = load(base, STATE).getProperty("gc", "4");
        if (!"6".equals(gc)) gc = "4";
        try {
            Os.setenv("DOTNET_GCConserveMemory", gc, true);
            Os.setenv("DOTNET_gcServer", "0", true);
        } catch (Exception e) {
            throw new IOException("SMART PERF cannot configure .NET 10 GC", e);
        }
        Log.i(TAG, "SMART PERF v1: .NET " + runtimeMajor + " GCConserveMemory=" + gc
                + " (no heap hard cap, OpenGL unchanged)");
    }

    // Previous patch used this method; runtime monitoring is now attached to the
    // actual game process, rather than creating a second background sampler here.
    public static void startMemoryWatch() { }

    /** Called in the isolated :game activity; uses application context only. */
    public static synchronized void startWatch(Context context) {
        stopWatch();
        final Context app = context.getApplicationContext();
        final File base = context.getFilesDir();
        if (!enabled(base)) return;
        Thread t = new Thread(() -> monitor(app, base), "CarlSmartPerformance");
        t.setDaemon(true);
        watcher = t;
        t.start();
    }

    public static synchronized void stopWatch() {
        Thread t = watcher;
        watcher = null;
        if (t != null) t.interrupt();
    }

    private static void monitor(Context app, File base) {
        try {
            // Let CoreCLR start and chunk/shader compilation settle before sampling.
            Thread.sleep(20000L);
            ActivityManager am = (ActivityManager) app.getSystemService(Context.ACTIVITY_SERVICE);
            PowerManager power = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
            if (am == null) return;
            long prevTime = SystemClock.elapsedRealtime();
            long prevFrames = CarlTelemetry.frameCountOrMinusOne();
            int slowSamples = 0, fastSamples = 0;
            long lastChangeAt = 0L;
            for (;;) {
                Thread.sleep(12000L);
                if (!enabled(base)) return;
                ActivityManager.MemoryInfo memory = new ActivityManager.MemoryInfo();
                am.getMemoryInfo(memory);
                long now = SystemClock.elapsedRealtime();
                long frames = CarlTelemetry.frameCountOrMinusOne();
                double fps = -1;
                if (prevFrames >= 0 && frames >= prevFrames && now > prevTime && frames > prevFrames)
                    fps = (frames - prevFrames) * 1000.0 / (now - prevTime);
                prevFrames = frames;
                prevTime = now;

                long freeMb = Math.max(0, memory.availMem / 1048576L);
                long totalMb = Math.max(1, memory.totalMem / 1048576L);
                long pssMb = Math.max(0, Debug.getPss() / 1024L);
                boolean memoryPressure = memory.lowMemory || freeMb < Math.max(450L, totalMb / 10L);
                int thermal = -1;
                if (Build.VERSION.SDK_INT >= 29 && power != null) {
                    try { thermal = power.getCurrentThermalStatus(); }
                    catch (Exception ignored) { }
                }
                boolean hot = thermal >= PowerManager.THERMAL_STATUS_MODERATE;
                if (fps >= 0 && fps < 20) slowSamples++; else slowSamples = 0;
                if (fps > 33 && !memoryPressure && !hot) fastSamples++; else fastSamples = 0;
                Log.i(TAG, String.format(Locale.US,
                        "SMART PERF v1 RAM=%dMiB free=%d/%dMiB fps=%s thermal=%d next=%d%%",
                        pssMb, freeMb, totalMb,
                        fps < 0 ? "unknown" : String.format(Locale.US, "%.1f", fps),
                        thermal, Math.round(SCALES[scaleIndex(base)] * 100)));

                // Hysteresis and cooldown prevent changing settings on a short spike.
                // Only the NEXT launch gets the new resolution; never resize live EGL.
                if (now - lastChangeAt < 60000L) continue;
                int before = scaleIndex(base);
                int after = before;
                if ((memoryPressure && slowSamples >= 1) || slowSamples >= 2 || hot)
                    after = Math.max(0, before - 1);
                else if (fastSamples >= 4)
                    after = Math.min(SCALES.length - 1, before + 1);
                String gc = memoryPressure ? "6" : "4";
                String existingGc = load(base, STATE).getProperty("gc", "4");
                if (after != before || !gc.equals(existingGc)) {
                    Properties updated = new Properties();
                    updated.setProperty("scale", Float.toString(SCALES[after]));
                    updated.setProperty("gc", gc);
                    try {
                        store(base, STATE, updated);
                        lastChangeAt = now;
                        slowSamples = 0;
                        fastSamples = 0;
                        Log.i(TAG, "SMART PERF v1 NEXT LAUNCH scale="
                                + Math.round(SCALES[after] * 100) + "% gc=" + gc);
                    } catch (IOException e) {
                        Log.w(TAG, "SMART PERF could not save adaptive state", e);
                    }
                }
            }
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        } catch (Throwable t) {
            // Never let diagnostics bring down Vintage Story.
            Log.w(TAG, "SMART PERF monitor stopped safely", t);
        }
    }
}
