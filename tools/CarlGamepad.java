package git.artdeell.dnbootstrap;

import android.content.Context;
import android.hardware.input.InputManager;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import git.artdeell.dnbootstrap.glfw.GLFW;

/** Physical controller -> GLFW keyboard/mouse. Touch overlay is left unchanged. */
public final class CarlGamepad {
    public static final String TAG = "CARLBOOTSTRAP";
    public static final String[] FUNCTIONS = {
            "Nenhuma", "Pular (Espaço)", "Interagir / pegar (E)", "Atacar / quebrar (mouse esquerdo)",
            "Usar / colocar (mouse direito)", "Inventário (E)", "Agachar (Shift)", "Correr (Ctrl)",
            "Menu / pausa (Esc)", "Mapa (M)", "Personagem (C)", "Chat (T)",
            "Hotbar 1", "Hotbar 2", "Hotbar 3", "Hotbar 4", "Hotbar 5", "Hotbar 6", "Hotbar 7", "Hotbar 8", "Hotbar 9", "Hotbar 0",
            "Andar frente (W)", "Andar trás (S)", "Andar esquerda (A)", "Andar direita (D)"};
    public static final String[] CODES = {
            "NONE", "K32", "K69", "M0", "M1", "K73", "K340", "K341", "K256", "K77", "K67", "K84",
            "K49", "K50", "K51", "K52", "K53", "K54", "K55", "K56", "K57", "K48",
            "K87", "K83", "K65", "K68"};
    // Android KEYCODE_BUTTON_* defaults. Players can override each button/axis.
    public static String defaultFor(String input) {
        switch (input) {
            case "K96": return "K32"; // face A (Xbox) / cross (PS)
            case "K97": return "K256";
            case "K99": return "K69";
            case "K100": return "K73";
            case "K102": return "K340";
            case "K103": return "K341";
            case "K104": case "AX17+": case "AX23+": return "M0"; // left trigger
            case "K105": case "AX18+": case "AX22+": return "M1"; // right trigger
            case "K106": return "K340";
            case "K107": return "K67";
            case "K108": return "K256";
            case "K109": return "K77";
            case "K19": case "AX15-": return "K87";
            case "K20": case "AX15+": return "K83";
            case "K21": case "AX16-": return "K65";
            case "K22": case "AX16+": return "K68";
            default: return "NONE";
        }
    }
    public static boolean isController(InputDevice d) {
        if (d == null || d.isVirtual()) return false;
        int s = d.getSources();
        return (s & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
                || (s & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK;
    }
    public static String identity(InputDevice device) {
        String raw = device.getDescriptor();
        if (raw == null || raw.isEmpty()) raw = device.getName() + ":" + device.getVendorId() + ":" + device.getProductId();
        return Integer.toHexString(raw.hashCode()) + "_" + device.getVendorId() + "_" + device.getProductId();
    }
    public static SharedPreferences prefs(Context c, InputDevice d) {
        return c.getSharedPreferences("carl_gamepad_" + identity(d), Context.MODE_PRIVATE);
    }
    public static String binding(Context c, InputDevice d, String physical) {
        return prefs(c,d).getString("bind_" + physical, defaultFor(physical));
    }
    public static void bind(Context c, InputDevice d, String physical, String action) {
        prefs(c,d).edit().putString("bind_" + physical, action).apply();
    }
    public static String inputName(String id) {
        if (id.startsWith("K")) {
            try { return KeyEvent.keyCodeToString(Integer.parseInt(id.substring(1))).replace("KEYCODE_", ""); }
            catch (NumberFormatException ignored) { }
        }
        return id;
    }
    private final Context context;
    private final InputManager inputManager;
    private boolean registered;
    private final InputManager.InputDeviceListener disconnectListener = new InputManager.InputDeviceListener() {
        @Override public void onInputDeviceAdded(int id) { }
        @Override public void onInputDeviceChanged(int id) { }
        @Override public void onInputDeviceRemoved(int id) {
            if (device != null && device.getId()==id) { releaseEverything(); device=null; }
        }
    };
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Map<String,String> down = new HashMap<>();
    private final Map<String,Integer> actionRefs = new HashMap<>();
    private InputDevice device;
    private boolean active = true, ticking;
    private float lx, ly, rx, ry;
    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            ticking = false;
            if (!active || device == null) return;
            if (InputDevice.getDevice(device.getId()) == null) {
                releaseEverything();device=null;return;
            }
            // Discrete WASD for left stick; 20% deadzone, independent diagonals.
            axisKey("stickW", ly < -.24f, "K87");
            axisKey("stickS", ly > .24f, "K83");
            axisKey("stickA", lx < -.24f, "K65");
            axisKey("stickD", lx > .24f, "K68");
            if (Math.abs(rx) > .18f || Math.abs(ry) > .18f) {
                float sens = context.getSharedPreferences("carl_gamepad", Context.MODE_PRIVATE)
                        .getInt("sensitivity", 100) / 100f;
                GLFW.cursorX += rx * .014 * sens;
                GLFW.cursorY += ry * .014 * sens;
                GLFW.sendMousePos();
            }
            if (Math.abs(lx) > .2f || Math.abs(ly) > .2f || Math.abs(rx) > .18f || Math.abs(ry) > .18f) schedule();
        }
    };
    public CarlGamepad(Context ctx) {
        context = ctx.getApplicationContext();
        inputManager = (InputManager)context.getSystemService(Context.INPUT_SERVICE);
    }
    private void schedule() { if (!ticking) { ticking = true; handler.postDelayed(ticker, 16); } }
    private void axisKey(String id, boolean pressed, String action) {
        if (pressed) press(id, action); else release(id);
    }
    private void send(String action, int state) {
        try {
            if (action.startsWith("K")) GLFW.sendKeyEvent(Integer.parseInt(action.substring(1)), state, 0);
            else if (action.startsWith("M")) GLFW.sendMouseEvent(Integer.parseInt(action.substring(1)), state, 0);
        } catch (Exception | UnsatisfiedLinkError e) { Log.w(TAG, "Gamepad GLFW input failed", e); }
    }
    private void press(String id, String action) {
        if ("NONE".equals(action) || down.containsKey(id)) return;
        down.put(id, action);
        int count = actionRefs.containsKey(action) ? actionRefs.get(action) : 0;
        actionRefs.put(action, count+1);
        if (count == 0) send(action, 1);
    }
    private void release(String id) {
        String action = down.remove(id);
        if (action == null) return;
        int count = actionRefs.containsKey(action) ? actionRefs.get(action) : 1;
        if (count <= 1) { actionRefs.remove(action); send(action, 0); }
        else actionRefs.put(action, count-1);
    }
    private void releaseEverything() {
        for (String action: new HashSet<>(actionRefs.keySet())) send(action,0);
        actionRefs.clear(); down.clear();
        lx=ly=rx=ry=0;
        ticking=false; handler.removeCallbacks(ticker);
    }
    private void setDevice(InputDevice d) {
        if (device != null && device.getId() != d.getId()) releaseEverything();
        device = d;
    }
    public void resume() {
        active=true;
        if (!registered && inputManager != null) {
            inputManager.registerInputDeviceListener(disconnectListener, handler);
            registered=true;
        }
    }
    public void pause() {
        active=false;releaseEverything();device=null;
        if (registered && inputManager != null) inputManager.unregisterInputDeviceListener(disconnectListener);
        registered=false;
    }
    public boolean key(KeyEvent e) {
        InputDevice d = e.getDevice();
        if (!isController(d) || !active) return false;
        setDevice(d);
        String physical = "K"+e.getKeyCode();
        if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount()==0) press(physical,binding(context,d,physical));
        else if (e.getAction() == KeyEvent.ACTION_UP) release(physical);
        return true;
    }
    private void axis(InputDevice d, MotionEvent e, int code, boolean positive) {
        if (d.getMotionRange(code, InputDevice.SOURCE_JOYSTICK) == null) return;
        String id="AX"+code+(positive?"+":"-");
        float value=e.getAxisValue(code);
        float cut = .62f;
        if (positive ? value>cut : value < -cut) press(id,binding(context,d,id)); else release(id);
    }
    public boolean motion(MotionEvent e) {
        InputDevice d=e.getDevice();
        if (!active || !isController(d) || e.getActionMasked()!=MotionEvent.ACTION_MOVE) return false;
        setDevice(d);
        lx=e.getAxisValue(MotionEvent.AXIS_X);
        ly=e.getAxisValue(MotionEvent.AXIS_Y);
        // Common Android controller axes: Z/RZ for right stick. Others may use RX/RY.
        rx=e.getAxisValue(MotionEvent.AXIS_Z);
        ry=e.getAxisValue(MotionEvent.AXIS_RZ);
        if (d.getMotionRange(MotionEvent.AXIS_Z,InputDevice.SOURCE_JOYSTICK)==null
                || d.getMotionRange(MotionEvent.AXIS_RZ,InputDevice.SOURCE_JOYSTICK)==null) {
            rx=e.getAxisValue(MotionEvent.AXIS_RX); ry=e.getAxisValue(MotionEvent.AXIS_RY);
        }
        axis(d,e,MotionEvent.AXIS_LTRIGGER,true);
        axis(d,e,MotionEvent.AXIS_RTRIGGER,true);
        axis(d,e,MotionEvent.AXIS_HAT_X,false);
        axis(d,e,MotionEvent.AXIS_HAT_X,true);
        axis(d,e,MotionEvent.AXIS_HAT_Y,false);
        axis(d,e,MotionEvent.AXIS_HAT_Y,true);
        if (Math.abs(lx) > .2f || Math.abs(ly) > .2f || Math.abs(rx) > .18f || Math.abs(ry) > .18f) schedule();
        else { axisKey("stickW",false,"K87"); axisKey("stickS",false,"K83");
               axisKey("stickA",false,"K65"); axisKey("stickD",false,"K68"); }
        return true;
    }
}
