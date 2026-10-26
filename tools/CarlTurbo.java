package git.artdeell.dnbootstrap;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.Process;
import android.util.Log;

/** Opt-in CPU scheduling boost with thermal guard. Cannot physically cool the phone. */
public final class CarlTurbo {
    private static final String TAG="CARLBOOTSTRAP";
    private static final Handler main=new Handler(Looper.getMainLooper());
    private static Activity activity;
    private static int gameTid=-1, originalPriority=Process.THREAD_PRIORITY_DEFAULT;
    private static boolean boosted, running;
    private static int coolSamples;
    private static final Runnable monitor=new Runnable() {
        @Override public void run() {
            if(!running || activity==null)return;
            try { check(); } catch (Exception e) { Log.w(TAG,"TURBO monitor",e); }
            if(running)main.postDelayed(this,5000L);
        }
    };
    private CarlTurbo(){}
    public static boolean enabled(Context c) {
        return c.getSharedPreferences("carl_perf",Context.MODE_PRIVATE).getBoolean("turbo_aggressive",false);
    }
    public static void setEnabled(Context c,boolean on) {
        c.getSharedPreferences("carl_perf",Context.MODE_PRIVATE).edit().putBoolean("turbo_aggressive",on).apply();
    }
    public static void start(Activity a) {
        stop();activity=a;running=true;coolSamples=0;
        main.postDelayed(monitor,3000L);
    }
    // Call from actual native/.NET game worker, not the launcher/main UI thread.
    public static void onGameThread() {
        gameTid=Process.myTid();
        try{originalPriority=Process.getThreadPriority(gameTid);}
        catch(Exception e){originalPriority=Process.THREAD_PRIORITY_DEFAULT;}
        Log.i(TAG,"TURBO game worker TID="+gameTid+" original="+originalPriority);
        main.removeCallbacks(monitor);
        main.post(monitor);
    }
    private static void priority(boolean enable) {
        if(gameTid<=0 || boosted==enable)return;
        try {
            Process.setThreadPriority(gameTid,enable?Process.THREAD_PRIORITY_DISPLAY:originalPriority);
            boosted=enable;
            Log.i(TAG,enable?"TURBO CPU priority boosted":"TURBO guard: CPU priority restored");
        }catch(IllegalArgumentException | SecurityException e){Log.w(TAG,"TURBO CPU priority unavailable",e);}
    }
    private static void check() {
        Activity a=activity;if(a==null)return;
        PowerManager p=(PowerManager)a.getSystemService(Context.POWER_SERVICE);
        int thermal=-1;
        if(Build.VERSION.SDK_INT>=29 && p!=null)thermal=p.getCurrentThermalStatus();
        boolean saver=p!=null && p.isPowerSaveMode();
        Intent battery=a.registerReceiver(null,new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        int level=battery==null?100:battery.getIntExtra(BatteryManager.EXTRA_LEVEL,100);
        int scale=battery==null?100:battery.getIntExtra(BatteryManager.EXTRA_SCALE,100);
        int temp=battery==null?0:battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE,0);
        int pct=scale>0?level*100/scale:100;
        // Battery temperature is NOT GPU/CPU temperature. Only a conservative fallback.
        boolean hot=(thermal>=PowerManager.THERMAL_STATUS_MODERATE && thermal>=0) || temp>=420;
        boolean allowed=enabled(a) && !saver && pct>=15 && !hot;
        coolSamples=allowed?Math.min(5,coolSamples+1):0;
        // 3 successive cool readings before boosting again; immediately release when warm.
        priority(allowed && coolSamples>=3);
        Log.i(TAG,"TURBO thermal="+thermal+" battery="+pct+"% batteryC="+(temp/10f)
                +" boosted="+boosted+" safety="+(hot?"warm":saver?"battery-saver":pct<15?"low-battery":"ok"));
    }
    public static void stop() {
        running=false; main.removeCallbacks(monitor); priority(false);
        gameTid=-1; activity=null;coolSamples=0;
    }
}
