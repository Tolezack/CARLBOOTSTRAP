#!/usr/bin/env python3
"""Offline fixture for direct-finger inventory interaction and Ctrl modifier."""
from pathlib import Path
from tempfile import TemporaryDirectory
from patch_touch_inventory import patch

TOOLS = Path(__file__).resolve().parent
PACKAGE = Path("app/src/main/java/git/artdeell/dnbootstrap")


def write(root: Path, rel: str, content: str) -> None:
    path = root / PACKAGE / rel
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(content, encoding="utf-8")


with TemporaryDirectory() as temp:
    root = Path(temp)

    write(root, "input/ControlLayout.java", """
public class ControlLayout {
    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        return super.dispatchTouchEvent(ev);
    }
    public boolean onTouchEvent(MotionEvent event) {
        switch(event.getActionMasked()) {
            case MotionEvent.ACTION_UP:
                releaseAllPointers();
                break;
            case MotionEvent.ACTION_POINTER_UP:
                process();
        }
        return true;
    }
    private void releaseAllPointers() {}
    public class DefaultConsumer {
        private boolean deltaReady = false;
        private float lastX, lastY;
        private long touchDownTime = 0;
        private boolean isLongPress = false;
        private static final long LONG_PRESS_THRESHOLD = 200;
        private float touchDownX = 0f, touchDownY = 0f;
        private boolean touchMovedTooFar = false;
        private static final float MOVE_SLOP = 20f;
        @Override
        public void onTouchState(boolean isTouched) {
            if(isTouched) {
                touchDownTime = System.currentTimeMillis();
                isLongPress = false;
                touchMovedTooFar = false;
                deltaReady = false;
            } else {
                long touchDuration = System.currentTimeMillis() - touchDownTime;
                if(isLongPress) {
                    GLFW.sendMouseEvent(MouseCodes.GLFW_MOUSE_BUTTON_LEFT, KeyCodes.GLFW_RELEASE, 0);
                }
            }
            lastX = lastY = 0;
            deltaReady = false;
        }
        @Override
        public void onTouchPosition(float x, float y) {
            if(!deltaReady) {
                lastX = x; lastY = y; touchDownX = x; touchDownY = y;
                deltaReady = true;
                if(cursorToTouch && !GLFW.isGrabbing()) {
                    GLFW.cursorX = x / getWidth(); GLFW.cursorY = y / getHeight();
                    GLFW.sendMousePos();
                }
                return;
            }
            if(GLFW.isGrabbing()) {
                float deltaX = x - lastX; float deltaY = y - lastY;
                GLFW.cursorX += deltaX / getWidth(); GLFW.cursorY += deltaY / getHeight();
                GLFW.sendMousePos();
            } else if(cursorToTouch) {
                GLFW.cursorX = x / getWidth(); GLFW.cursorY = y / getHeight();
                GLFW.sendMousePos();
            } else {
                float deltaX = x - lastX; float deltaY = y - lastY;
                GLFW.cursorX += deltaX / getWidth(); GLFW.cursorY += deltaY / getHeight();
                GLFW.sendMousePos();
            }
            lastX = x; lastY = y;
        }
        private int getWidth() { return 100; }
        private int getHeight() { return 100; }
        private boolean cursorToTouch;
        @Override public void setVisibility(int visibility) {}
    }
}
""")

    write(root, "glfw/GLFW.java", """
public class GLFW {
    public static double cursorX, cursorY;
    public static boolean isGrabbing() { return false; }
    public static void sendMousePos() {}
    public static void sendMouseEvent(int button, int state, int mods) {}
    public static void sendKeyEvent(int key, int state, int mods) {}
    private static WeakReference<CursorImplementor> cursorImpl;
}
""")
    write(root, "glfw/CursorImplementor.java", """
public interface CursorImplementor extends GrabListener {
    void onCursorPosition();
    void onCursorChanged();
}
""")
    write(root, "glfw/GLFWCursorView.java", """
public class GLFWCursorView {
    private boolean noDraw = false;
    protected void onDraw(Canvas canvas) {
        if(noDraw) return;
    }
    public void onCursorPosition() {
        if(!noDraw) post(this::invalidate);
    }
    public void onCursorChanged() {
        post(this::invalidate);
    }
    public void onGrabState(boolean isGrabbing) {
        noDraw = isGrabbing;
    }
    private void post(Runnable r) {}
    private void invalidate() {}
}
""")
    write(root, "MainActivity.java", """
import git.artdeell.dnbootstrap.glfw.GLFW;
import git.artdeell.dnbootstrap.glfw.KeyCodes;
public class MainActivity {
    private android.widget.TextView carlOverlayToggle;
    private TouchCharInput touchCharInput;
    private CarlGamepad carlGamepad;
    private ControlLayout controlLayout;
    private View layoutEditor;
    void onCreate() {
        controlLayout = findViewById(R.id.control_layout);
        carlInstallOverlayToggle();
        carlGamepad = new CarlGamepad(this);
        CarlTurbo.start(this);
    }
    private void carlInstallOverlayToggle() {}
    public void openLayoutEditor() {
        ViewGroup controlLayoutParent = (ViewGroup) controlLayout.getParent();
        controlLayoutParent.removeView(controlLayout);
        if (carlOverlayToggle != null) carlOverlayToggle.setVisibility(View.GONE);
    }
    public void exitLayoutEditor() {
        ViewGroup editorParent = (ViewGroup) layoutEditor.getParent();
        editorParent.addView(controlLayout);
        if (carlOverlayToggle != null) carlOverlayToggle.setVisibility(View.VISIBLE);
    }
    protected void onPause() {
        if (carlGamepad != null) carlGamepad.pause();
        super.onPause();
    }
}
""")

    patch(root)
    control = (root / PACKAGE / "input/ControlLayout.java").read_text(encoding="utf-8")
    glfw = (root / PACKAGE / "glfw/GLFW.java").read_text(encoding="utf-8")
    cursor = (root / PACKAGE / "glfw/GLFWCursorView.java").read_text(encoding="utf-8")
    interface = (root / PACKAGE / "glfw/CursorImplementor.java").read_text(encoding="utf-8")
    main = (root / PACKAGE / "MainActivity.java").read_text(encoding="utf-8")

    for token in ("uiMousePressed = true", "GLFW.sendMouseEvent(MouseCodes.GLFW_MOUSE_BUTTON_LEFT, KeyCodes.GLFW_PRESS",
                  "GLFW.sendMouseEvent(MouseCodes.GLFW_MOUSE_BUTTON_LEFT, KeyCodes.GLFW_RELEASE",
                  "GLFW.setTouchInputActive(true)", "movePointerToFinger(x, y)",
                  "MotionEvent.ACTION_CANCEL", "SOURCE_MOUSE"):
        assert token in control, f"Missing direct touch handling: {token}"
    assert "setTouchInputActive(boolean active)" in glfw
    assert "onTouchInputActive(boolean active)" in interface
    assert "touchInputActive" in cursor and "if(noDraw || touchInputActive) return;" in cursor
    for token in ("CTRL ATIVO", "GLFW_KEY_LEFT_CONTROL", "carlInstallCtrlToggle();",
                  "GLFW.addGrabListener(carlTouchGrabListener)", "carlSetCtrlHeld(false)",
                  "carlCtrlToggle.setVisibility(View.GONE)",
                  "carlCtrlToggle.setVisibility(View.VISIBLE)"):
        assert token in main, f"Missing Ctrl touch modifier: {token}"

    try:
        patch(root)
        raise AssertionError("Second touch patch unexpectedly succeeded")
    except RuntimeError:
        pass

repo = Path(__file__).resolve().parent.parent
workflow = (repo / ".github/workflows/android-arm64.yml").read_text(encoding="utf-8")
assert workflow.index("tools/patch_physical_gamepad.py upstream") < workflow.index(
    "tools/patch_touch_inventory.py upstream")
assert "tools/test_touch_inventory.py" in workflow
print("CARLBOOTSTRAP direct-finger inventory and Ctrl modifier: PASS")
