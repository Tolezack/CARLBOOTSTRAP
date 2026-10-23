package git.artdeell.dnbootstrap;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Rect;
import android.os.Build;
import android.os.Debug;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;
import java.util.Locale;

/** In-app HUD. FPS counts actual GLFW/EGL buffer swaps, not display refresh ticks.
 * The JNI counters are implemented inside the already-loaded libglfw.so.
 * No SYSTEM_ALERT_WINDOW permission, accessibility service or root is required.
 */
public final class CarlTelemetry {
    private static final int PERIOD_MS = 1000;
    private static final String PREF = "carl_perf";
    private static final String KEY = "show_telemetry";

    private static native long nativeFrames();
    private static native String nativeRenderer();

    private final Activity activity;
    private final SurfaceView surface;
    private final TextView hud;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private long lastFrames = -1;
    private long lastTime = -1;
    private long lastCpu = -1;
    private boolean running = true;

    private final Runnable update = new Runnable() {
        @Override public void run() {
            if (!running || activity.isFinishing() ||
                    (Build.VERSION.SDK_INT >= 17 && activity.isDestroyed())) return;
            try { refresh(); }
            catch (Throwable t) { hud.setText("Monitor indisponível: " + t.getClass().getSimpleName()); }
            handler.postDelayed(this, PERIOD_MS);
        }
    };

    private CarlTelemetry(Activity a, SurfaceView s) {
        activity = a;
        surface = s;
        hud = new TextView(a);
        hud.setTextColor(Color.WHITE);
        hud.setTextSize(11);
        hud.setTypeface(android.graphics.Typeface.MONOSPACE);
        hud.setBackgroundColor(0xc9000000);
        int pad = dp(7);
        hud.setPadding(pad, pad, pad, pad);
        hud.setClickable(false);
        hud.setFocusable(false);
        if (Build.VERSION.SDK_INT >= 16)
            hud.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        ViewGroup root = (ViewGroup) a.findViewById(android.R.id.content);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.RIGHT);
        lp.setMargins(dp(6), dp(35), dp(8), dp(6));
        root.addView(hud, lp);
        hud.setElevation(dp(30));
        hud.bringToFront();
        handler.post(update);
    }

    private int dp(int px) {
        return (int)(px * activity.getResources().getDisplayMetrics().density + 0.5f);
    }

    /** Call after setContentView, before the game rendering thread is started. */
    public static void attach(Activity a, SurfaceView s) {
        if (!a.getSharedPreferences(PREF, Context.MODE_PRIVATE).getBoolean(KEY, false)) return;
        new CarlTelemetry(a, s).installTag();
    }

    // Keep the owner in the view tree; never a process-wide static Activity reference.
    private void installTag() { hud.setTag(this); }

    /** Remove callbacks when the native host activity finishes. */
    public static void detach(Activity a) {
        ViewGroup root = (ViewGroup) a.findViewById(android.R.id.content);
        if (root == null) return;
        for (int i = root.getChildCount() - 1; i >= 0; --i) {
            View v = root.getChildAt(i);
            if (v.getTag() instanceof CarlTelemetry) {
                CarlTelemetry info = (CarlTelemetry) v.getTag();
                info.running = false;
                info.handler.removeCallbacks(info.update);
                root.removeViewAt(i);
            }
        }
    }

    private void refresh() {
        long now = SystemClock.elapsedRealtime();
        long frames = nativeFrames();
        long cpu = Process.getElapsedCpuTime(); // CPU ms spent by this app, all threads
        String fpsStr = "coletando…";
        String cpuStr = "coletando…";
        if (lastTime >= 0 && now > lastTime) {
            long elapsed = now - lastTime;
            if (lastFrames >= 0 && frames >= lastFrames)
                fpsStr = String.format(Locale.US, "%.1f", (frames - lastFrames) * 1000.0 / elapsed);
            if (lastCpu >= 0 && cpu >= lastCpu) {
                int cores = Math.max(1, Runtime.getRuntime().availableProcessors());
                double usage = (cpu - lastCpu) * 100.0 / (elapsed * cores);
                cpuStr = String.format(Locale.US, "%.1f%% (%d núcleos)", usage, cores);
            }
        }
        lastTime = now;
        lastFrames = frames;
        lastCpu = cpu;

        String renderer = nativeRenderer(); // GL_RENDERER from the real game EGL context
        if (renderer == null || renderer.trim().isEmpty()) renderer = "Aguardando contexto GL";
        String request = CarlGraphicsPackages.display(CarlGraphicsPackages.requested(activity));

        Debug.MemoryInfo mem = new Debug.MemoryInfo();
        Debug.getMemoryInfo(mem);
        long pss = Math.max(0, mem.getTotalPss()) / 1024;
        ActivityManager am = (ActivityManager)activity.getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo available = new ActivityManager.MemoryInfo();
        if (am != null) am.getMemoryInfo(available);
        long freeMb = available.availMem / (1024*1024);

        Rect frame = surface.getHolder().getSurfaceFrame();
        String res = frame != null && frame.width() > 0 && frame.height() > 0
                ? frame.width() + "×" + frame.height() : "aguardando";
        String soc = Build.HARDWARE;
        if (Build.VERSION.SDK_INT >= 31 && Build.SOC_MODEL != null && !Build.SOC_MODEL.isEmpty())
            soc = Build.SOC_MODEL;
        if (soc == null || soc.isEmpty()) soc = "não informado";

        SharedPreferences pref = activity.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        boolean detailed = pref.getBoolean("telemetry_detailed", true);
        String text;
        if (detailed) {
            text = "CARLBOOTSTRAP | " + fpsStr + " FPS (EGL)"
                + "\nGPU/GL: " + renderer
                + "\nMotor solicitado: " + request
                + "\nCPU: " + soc + " · app " + cpuStr
                + "\nRAM app: " + pss + " MiB · livre: " + freeMb + " MiB"
                + "\nBuffer: " + res;
        } else {
            text = fpsStr + " FPS  |  " + pss + " MiB"
                + "\n" + request;
        }
        hud.setText(text);
    }
}
