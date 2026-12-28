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
    // Standard Android HID button map. Some PS2-to-USB adapters expose a
    // generic USB joystick/keyboard source instead of SOURCE_GAMEPAD.
    public static String defaultFor(String input) {
        switch (input) {
            case "K96": return "K32"; // A / Cross
            case "K97": return "K256"; // B / Circle
            case "K99": return "K69"; // X / Square
            case "K100": return "K73"; // Y / Triangle
            case "K102": return "K340"; // L1
            case "K103": return "K341"; // R1
            case "K104": case "AX17+": case "AX22+": return "M0"; // L2 / Brake
            case "K105": case "AX18+": case "AX23+": return "M1"; // R2 / Gas
            case "K106": return "K340"; // L3
            case "K107": return "K67"; // R3 / Character
            case "K108": return "K256"; // Start
            case "K109": return "K77"; // Select / Map
            case "K19": case "AX15-": return "K87";
            case "K20": case "AX15+": return "K83";
            case "K21": case "AX16-": return "K65";
            case "K22": case "AX16+": return "K68";
            default: return "NONE";
        }
    }

    public static boolean hasAxis(InputDevice device, int axis) {
        if (device == null) return false;
        return device.getMotionRange(axis, InputDevice.SOURCE_JOYSTICK) != null
                || device.getMotionRange(axis) != null;
    }

    private static boolean hasStickPair(InputDevice device, int x, int y) {
        return hasAxis(device, x) && hasAxis(device, y);
    }

    private static boolean hasControllerAxes(InputDevice device) {
        return hasStickPair(device, MotionEvent.AXIS_X, MotionEvent.AXIS_Y)
                || hasStickPair(device, MotionEvent.AXIS_RX, MotionEvent.AXIS_RY)
                || hasStickPair(device, MotionEvent.AXIS_Z, MotionEvent.AXIS_RZ)
                || hasStickPair(device, MotionEvent.AXIS_HAT_X, MotionEvent.AXIS_HAT_Y)
                || hasAxis(device, MotionEvent.AXIS_LTRIGGER)
                || hasAxis(device, MotionEvent.AXIS_RTRIGGER)
                || hasAxis(device, MotionEvent.AXIS_GAS)
                || hasAxis(device, MotionEvent.AXIS_BRAKE);
    }

    private static boolean looksLikeController(InputDevice device) {
        String name = device.getName() == null ? "" : device.getName().toLowerCase(Locale.ROOT);
        String descriptor = device.getDescriptor() == null ? "" : device.getDescriptor().toLowerCase(Locale.ROOT);
        String value = name + " " + descriptor;
        return value.contains("gamepad") || value.contains("game pad")
                || value.contains("joystick") || value.contains("controller")
                || value.contains("playstation") || value.contains("ps2")
                || value.contains("twin usb") || value.contains("dragonrise")
                || value.contains("usb game") || value.contains("hid-compliant game");
    }

    public static boolean isController(InputDevice device) {
        if (device == null || device.isVirtual()) return false;
        if (device.getVendorId() == 0x0079 && device.getProductId() == 0x0006) return true;
        int sources = device.getSources();
        if ((sources & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
                || (sources & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK) {
            return true;
        }
        boolean usbIdentity = device.getVendorId() != 0 || device.getProductId() != 0;
        boolean keyboard = (sources & InputDevice.SOURCE_KEYBOARD) == InputDevice.SOURCE_KEYBOARD;
        boolean dpad = (sources & InputDevice.SOURCE_DPAD) == InputDevice.SOURCE_DPAD;
        boolean axes = hasControllerAxes(device);
        boolean named = looksLikeController(device);
        return (named && (usbIdentity || axes || keyboard || dpad))
                || (axes && (keyboard || dpad));
    }

    public static String inputName(String id) {
        if (id.startsWith("K")) {
            try {
                int code = Integer.parseInt(id.substring(1));
                String name = KeyEvent.keyCodeToString(code).replace("KEYCODE_", "");
                if (name.startsWith("BUTTON_")) return "Botão " + name.substring(7);
                if (name.startsWith("DPAD_")) return "Direcional " + name.substring(5);
                return name;
            } catch (NumberFormatException ignored) { }
        }
        if (id.startsWith("AX")) {
            String axis = id.substring(2).replace("+", " ↑/+").replace("-", " ↓/-");
            return "Eixo " + axis;
        }
        return id;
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
    private static final String USB_PREFS = "carl_gamepad_usb_0079_0006";

    public static String defaultUsbFor(String physical) {
        switch (physical) {
            case "USB_B0": return "K73";  // Triangle / inventory
            case "USB_B1": return "K256"; // Circle / pause
            case "USB_B2": return "K32";  // Cross / jump
            case "USB_B3": return "K69";  // Square / interact
            case "USB_B4": return "M0";   // L2 / crouch
            case "USB_B5": return "M1";   // R2 / sprint
            case "USB_B6": return "K340"; // L1 / attack
            case "USB_B7": return "K341"; // R1 / use
            case "USB_B8": return "K77";  // Select / map
            case "USB_B9": return "K256"; // Start / menu
            case "USB_B10": return "K340"; // L3
            case "USB_B11": return "K67";  // R3
            case "USB_HAT_UP": return "K87";
            case "USB_HAT_DOWN": return "K83";
            case "USB_HAT_LEFT": return "K65";
            case "USB_HAT_RIGHT": return "K68";
            default: return "NONE";
        }
    }

    public static String usbBinding(Context c, String physical) {
        return c.getSharedPreferences(USB_PREFS, Context.MODE_PRIVATE)
                .getString("bind_" + physical, defaultUsbFor(physical));
    }

    public static void usbBind(Context c, String physical, String action) {
        c.getSharedPreferences(USB_PREFS, Context.MODE_PRIVATE).edit()
                .putString("bind_" + physical, action).apply();
    }

    public static String usbInputName(String physical) {
        if (physical.startsWith("USB_B")) {
            try {
                int button = Integer.parseInt(physical.substring(5));
                String[] labels = {"Triângulo / Y", "Círculo / B", "X / Cross", "Quadrado / X",
                        "L1", "R1", "L2", "R2", "Select", "Start", "L3", "R3"};
                return "Botão " + (button + 1) + " • " + labels[button];
            } catch (RuntimeException ignored) { }
        }
        switch (physical) {
            case "USB_HAT_UP": return "Direcional ↑";
            case "USB_HAT_DOWN": return "Direcional ↓";
            case "USB_HAT_LEFT": return "Direcional ←";
            case "USB_HAT_RIGHT": return "Direcional →";
            default: return physical;
        }
    }

    private final Context context;
    private final InputManager inputManager;
    private final CarlUsbHidGamepad usbHid;
    private boolean registered;
    private final InputManager.InputDeviceListener disconnectListener = new InputManager.InputDeviceListener() {
        @Override public void onInputDeviceAdded(int id) {
            InputDevice added = InputDevice.getDevice(id);
            if (isController(added)) {
                Log.i(TAG, "Physical controller attached: " + added.getName()
                        + " VID=" + added.getVendorId() + " PID=" + added.getProductId()
                        + " sources=0x" + Integer.toHexString(added.getSources()));
            }
        }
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
    private boolean microntekActive;
    private float lx, ly, rx, ry;
    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            ticking = false;
            if (!active || (device == null && !microntekActive)) return;
            if (device != null && InputDevice.getDevice(device.getId()) == null) {
                releaseEverything();device=null;return;
            }
            int deadzonePercent = context.getSharedPreferences("carl_gamepad", Context.MODE_PRIVATE)
                    .getInt("deadzone", 20);
            float deadzone = Math.max(.08f, Math.min(.40f, deadzonePercent / 100f));
            axisKey("stickW", ly < -deadzone, "K87");
            axisKey("stickS", ly > deadzone, "K83");
            axisKey("stickA", lx < -deadzone, "K65");
            axisKey("stickD", lx > deadzone, "K68");
            float cameraDeadzone = Math.max(.08f, deadzone * .75f);
            if (Math.abs(rx) > cameraDeadzone || Math.abs(ry) > cameraDeadzone) {
                float sens = context.getSharedPreferences("carl_gamepad", Context.MODE_PRIVATE)
                        .getInt("sensitivity", 100) / 100f;
                GLFW.cursorX += rx * .014 * sens;
                GLFW.cursorY += ry * .014 * sens;
                GLFW.sendMousePos();
            }
            if (Math.abs(lx) > deadzone || Math.abs(ly) > deadzone
                    || Math.abs(rx) > cameraDeadzone || Math.abs(ry) > cameraDeadzone) schedule();
        }
    };
    public CarlGamepad(Context ctx) {
        context = ctx.getApplicationContext();
        inputManager = (InputManager)context.getSystemService(Context.INPUT_SERVICE);
        usbHid = new CarlUsbHidGamepad(context, new CarlUsbHidGamepad.Listener() {
            @Override public void onReport(byte[] report) { receiveMicrontekReport(report); }
            @Override public void onStatus(String status) {
                Log.i(TAG, status);
                if (status.contains("desconectado") || status.contains("não listou")
                        || status.contains("encerrada") || status.contains("Erro ao ler HID")
                        || status.contains("desativando leitura direta")) {
                    handler.post(() -> releaseMicrontekInputs());
                }
            }
        });
    }
    private void schedule() { if (!ticking) { ticking = true; handler.postDelayed(ticker, 16); } }
    private float microntekAxis(byte value) {
        return (((int) value & 0xff) - 128) / 127.0f;
    }

    private void usbPhysical(String physical, boolean pressed) {
        if (pressed) press(physical, usbBinding(context, physical));
        else release(physical);
    }

    private void receiveMicrontekReport(byte[] source) {
        if (source == null || source.length < 8) return;
        final byte[] report = source.clone();
        handler.post(() -> applyMicrontekReport(report));
    }

    private void applyMicrontekReport(byte[] report) {
        if (!active || report.length < 8) return;
        microntekActive = true;

        // 0079:0006 fixed HID layout: X, RX, Z, Y, RY, 4-bit hat,
        // 12 button bits, then one vendor byte. Interrupt packet is 8 bytes.
        lx = microntekAxis(report[0]);
        rx = microntekAxis(report[1]);
        ly = microntekAxis(report[3]);
        ry = microntekAxis(report[4]);

        int buttonBits = ((report[5] & 0xf0) >>> 4) | ((report[6] & 0xff) << 4);
        for (int i = 0; i < 12; i++) {
            usbPhysical("USB_B" + i, (buttonBits & (1 << i)) != 0);
        }

        int hat = report[5] & 0x0f;
        boolean up = hat == 0 || hat == 1 || hat == 7;
        boolean right = hat == 1 || hat == 2 || hat == 3;
        boolean down = hat == 3 || hat == 4 || hat == 5;
        boolean left = hat == 5 || hat == 6 || hat == 7;
        if (hat > 7) up = right = down = left = false;
        usbPhysical("USB_HAT_UP", up);
        usbPhysical("USB_HAT_RIGHT", right);
        usbPhysical("USB_HAT_DOWN", down);
        usbPhysical("USB_HAT_LEFT", left);

        int deadzonePercent = context.getSharedPreferences("carl_gamepad", Context.MODE_PRIVATE)
                .getInt("deadzone", 20);
        float deadzone = Math.max(.08f, Math.min(.40f, deadzonePercent / 100f));
        if (Math.abs(lx) > deadzone || Math.abs(ly) > deadzone
                || Math.abs(rx) > Math.max(.08f, deadzone * .75f)
                || Math.abs(ry) > Math.max(.08f, deadzone * .75f)) {
            schedule();
        } else {
            axisKey("stickW", false, "K87");
            axisKey("stickS", false, "K83");
            axisKey("stickA", false, "K65");
            axisKey("stickD", false, "K68");
        }
    }

    private void releaseMicrontekInputs() {
        for (int i = 0; i < 12; i++) release("USB_B" + i);
        release("USB_HAT_UP");
        release("USB_HAT_RIGHT");
        release("USB_HAT_DOWN");
        release("USB_HAT_LEFT");
        microntekActive = false;
        lx = ly = rx = ry = 0f;
        axisKey("stickW", false, "K87");
        axisKey("stickS", false, "K83");
        axisKey("stickA", false, "K65");
        axisKey("stickD", false, "K68");
    }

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
        microntekActive=false;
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
        usbHid.resume();
    }
    public void pause() {
        active=false;releaseEverything();device=null;
        usbHid.pause();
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
    private float axisValue(InputDevice d, MotionEvent e, int code) {
        float value = e.getAxisValue(code);
        InputDevice.MotionRange range = d.getMotionRange(code, InputDevice.SOURCE_JOYSTICK);
        if (range == null) range = d.getMotionRange(code);
        if (range == null) return value;
        if (code == MotionEvent.AXIS_LTRIGGER || code == MotionEvent.AXIS_RTRIGGER
                || code == MotionEvent.AXIS_GAS || code == MotionEvent.AXIS_BRAKE) {
            float min = range.getMin();
            float max = range.getMax();
            if (min < 0f && max > 0f) value = (value - min) / (max - min);
            return Math.max(0f, Math.min(1f, value));
        }
        return value;
    }

    private void axis(InputDevice d, MotionEvent e, int code, boolean positive) {
        if (!hasAxis(d, code)) return;
        String id = "AX" + code + (positive ? "+" : "-");
        float value = axisValue(d, e, code);
        InputDevice.MotionRange range = d.getMotionRange(code, InputDevice.SOURCE_JOYSTICK);
        if (range == null) range = d.getMotionRange(code);
        float cut = range == null ? .62f : Math.max(.55f, Math.min(.82f, .62f + range.getFlat()));
        boolean pressed = positive ? value > cut : value < -cut;
        if (pressed) press(id, binding(context, d, id)); else release(id);
    }

    private int[] rightStickAxes(InputDevice d) {
        String mode = context.getSharedPreferences("carl_gamepad", Context.MODE_PRIVATE)
                .getString("right_stick_axes", "AUTO");
        if ("RX_RY".equals(mode) && hasStickPair(d, MotionEvent.AXIS_RX, MotionEvent.AXIS_RY))
            return new int[]{MotionEvent.AXIS_RX, MotionEvent.AXIS_RY};
        if ("Z_RZ".equals(mode) && hasStickPair(d, MotionEvent.AXIS_Z, MotionEvent.AXIS_RZ))
            return new int[]{MotionEvent.AXIS_Z, MotionEvent.AXIS_RZ};
        if (hasStickPair(d, MotionEvent.AXIS_Z, MotionEvent.AXIS_RZ))
            return new int[]{MotionEvent.AXIS_Z, MotionEvent.AXIS_RZ};
        if (hasStickPair(d, MotionEvent.AXIS_RX, MotionEvent.AXIS_RY))
            return new int[]{MotionEvent.AXIS_RX, MotionEvent.AXIS_RY};
        return new int[]{MotionEvent.AXIS_Z, MotionEvent.AXIS_RZ};
    }

    public boolean motion(MotionEvent e) {
        InputDevice d = e.getDevice();
        if (!active || !isController(d) || e.getActionMasked() != MotionEvent.ACTION_MOVE) return false;
        setDevice(d);
        lx = axisValue(d, e, MotionEvent.AXIS_X);
        ly = axisValue(d, e, MotionEvent.AXIS_Y);
        int[] rightAxes = rightStickAxes(d);
        rx = axisValue(d, e, rightAxes[0]);
        ry = axisValue(d, e, rightAxes[1]);
        axis(d, e, MotionEvent.AXIS_LTRIGGER, true);
        axis(d, e, MotionEvent.AXIS_RTRIGGER, true);
        axis(d, e, MotionEvent.AXIS_GAS, true);
        axis(d, e, MotionEvent.AXIS_BRAKE, true);
        axis(d, e, MotionEvent.AXIS_HAT_X, false);
        axis(d, e, MotionEvent.AXIS_HAT_X, true);
        axis(d, e, MotionEvent.AXIS_HAT_Y, false);
        axis(d, e, MotionEvent.AXIS_HAT_Y, true);
        int deadzonePercent = context.getSharedPreferences("carl_gamepad", Context.MODE_PRIVATE)
                .getInt("deadzone", 20);
        float deadzone = Math.max(.08f, Math.min(.40f, deadzonePercent / 100f));
        if (Math.abs(lx) > deadzone || Math.abs(ly) > deadzone
                || Math.abs(rx) > Math.max(.08f, deadzone * .75f)
                || Math.abs(ry) > Math.max(.08f, deadzone * .75f)) {
            schedule();
        } else {
            axisKey("stickW", false, "K87");
            axisKey("stickS", false, "K83");
            axisKey("stickA", false, "K65");
            axisKey("stickD", false, "K68");
        }
        return true;
    }
}
