#!/usr/bin/env python3
"""Direct-finger inventory interaction and a sticky Ctrl touch modifier for Vintage Story."""
from pathlib import Path
import argparse


PACKAGE = Path("app/src/main/java/git/artdeell/dnbootstrap")


def once(path: Path, before: str, after: str) -> None:
    source = path.read_text(encoding="utf-8")
    count = source.count(before)
    if count != 1:
        raise RuntimeError(
            f"{path}: expected exactly one touch patch anchor, found {count}: {before[:120]!r}"
        )
    path.write_text(source.replace(before, after, 1), encoding="utf-8")


def replace_block(path: Path, start: str, end: str, replacement: str) -> None:
    source = path.read_text(encoding="utf-8")
    if source.count(start) != 1 or source.count(end) != 1:
        raise RuntimeError(f"{path}: touch method boundaries changed; inspect upstream before patching")
    begin = source.index(start)
    finish = source.index(end, begin + len(start))
    if finish <= begin:
        raise RuntimeError(f"{path}: invalid method boundary order")
    path.write_text(source[:begin] + replacement + source[finish:], encoding="utf-8")


def patch_control_layout(java: Path) -> None:
    control = java / "input/ControlLayout.java"

    once(control,
        """    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        return super.dispatchTouchEvent(ev);
    }""",
        """    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        return super.dispatchTouchEvent(ev);
    }

    // A real mouse movement switches the cursor back to normal mouse presentation.
    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent event) {
        if (event.isFromSource(android.view.InputDevice.SOURCE_MOUSE)) {
            GLFW.setTouchInputActive(false);
        }
        return super.dispatchGenericMotionEvent(event);
    }""")

    once(control,
        """            case MotionEvent.ACTION_UP:
                releaseAllPointers();
                break;
            case MotionEvent.ACTION_POINTER_UP:""",
        """            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                releaseAllPointers();
                break;
            case MotionEvent.ACTION_POINTER_UP:""")

    once(control,
        """        private static final float MOVE_SLOP = 20f; // pixels""",
        """        private static final float MOVE_SLOP = 20f; // pixels
        // While the inventory/UI is open, keep the left button down for the
        // complete finger gesture so taps and drag/drop both work naturally.
        private boolean uiMousePressed = false;""")

    replace_block(control,
        """        @Override
        public void onTouchState(boolean isTouched) {""",
        """        @Override
        public void onTouchPosition(float x, float y) {""",
        """        @Override
        public void onTouchState(boolean isTouched) {
            if(isTouched) {
                touchDownTime = System.currentTimeMillis();
                isLongPress = false;
                touchMovedTooFar = false;
                deltaReady = false;
                if (uiMousePressed) {
                    GLFW.sendMouseEvent(MouseCodes.GLFW_MOUSE_BUTTON_LEFT, KeyCodes.GLFW_RELEASE, 0);
                    uiMousePressed = false;
                }
            } else {
                long touchDuration = System.currentTimeMillis() - touchDownTime;

                if (uiMousePressed) {
                    GLFW.sendMouseEvent(MouseCodes.GLFW_MOUSE_BUTTON_LEFT, KeyCodes.GLFW_RELEASE, 0);
                    uiMousePressed = false;
                } else if(isLongPress) {
                    GLFW.sendMouseEvent(MouseCodes.GLFW_MOUSE_BUTTON_LEFT, KeyCodes.GLFW_RELEASE, 0);
                } else if(touchDuration < LONG_PRESS_THRESHOLD && !touchMovedTooFar) {
                    // In the grabbed 3D world a short tap is use/place (right click).
                    int shortTouch = GLFW.isGrabbing()
                            ? MouseCodes.GLFW_MOUSE_BUTTON_RIGHT
                            : MouseCodes.GLFW_MOUSE_BUTTON_LEFT;
                    GLFW.sendMouseEvent(shortTouch, KeyCodes.GLFW_PRESS, 0);
                    new Handler(android.os.Looper.getMainLooper()).postDelayed(() ->
                            GLFW.sendMouseEvent(shortTouch, KeyCodes.GLFW_RELEASE, 0), 20);
                }
            }
            lastX = lastY = 0;
            deltaReady = false;
        }

""")

    replace_block(control,
        """        @Override
        public void onTouchPosition(float x, float y) {""",
        """        @Override
        public void setVisibility(int visibility) {}""",
        """        private void movePointerToFinger(float x, float y) {
            int width = Math.max(1, getWidth());
            int height = Math.max(1, getHeight());
            GLFW.cursorX = x / (double) width;
            GLFW.cursorY = y / (double) height;
            GLFW.sendMousePos();
        }

        @Override
        public void onTouchPosition(float x, float y) {
            if(!deltaReady) {
                lastX = x;
                lastY = y;
                touchDownX = x;
                touchDownY = y;
                deltaReady = true;

                if(!GLFW.isGrabbing()) {
                    // Inventory/menu: the finger itself is the pointer. No cursor
                    // dragging or virtual mouse positioning is needed.
                    GLFW.setTouchInputActive(true);
                    movePointerToFinger(x, y);
                    GLFW.sendMouseEvent(MouseCodes.GLFW_MOUSE_BUTTON_LEFT, KeyCodes.GLFW_PRESS, 0);
                    uiMousePressed = true;
                }
                return;
            }

            float dxFromDown = x - touchDownX;
            float dyFromDown = y - touchDownY;
            if(!touchMovedTooFar &&
                    (dxFromDown * dxFromDown + dyFromDown * dyFromDown) > MOVE_SLOP * MOVE_SLOP) {
                touchMovedTooFar = true;
            }

            if(!GLFW.isGrabbing()) {
                // Absolute finger-to-screen mapping makes slot tapping and item
                // drag/drop land exactly under the finger.
                GLFW.setTouchInputActive(true);
                movePointerToFinger(x, y);
            } else {
                // In the 3D world, keep the original relative camera gesture.
                if(!isLongPress && !touchMovedTooFar
                        && System.currentTimeMillis() - touchDownTime >= LONG_PRESS_THRESHOLD) {
                    isLongPress = true;
                    GLFW.sendMouseEvent(MouseCodes.GLFW_MOUSE_BUTTON_LEFT, KeyCodes.GLFW_PRESS, 0);
                }
                float deltaX = x - lastX;
                float deltaY = y - lastY;
                GLFW.cursorX += deltaX / Math.max(1, getWidth());
                GLFW.cursorY += deltaY / Math.max(1, getHeight());
                GLFW.sendMousePos();
            }

            lastX = x;
            lastY = y;
        }

""")

    print("CARLBOOTSTRAP: menu/inventory taps and drag-drop now follow the finger directly.")


def patch_cursor(java: Path) -> None:
    glfw = java / "glfw/GLFW.java"
    interface = java / "glfw/CursorImplementor.java"
    cursor_view = java / "glfw/GLFWCursorView.java"

    once(glfw,
        """    public static boolean isGrabbing() {
        return grabbing;
    }""",
        """    public static boolean isGrabbing() {
        return grabbing;
    }

    /** Hide the rendered mouse pointer while touch is driving the UI directly. */
    public static void setTouchInputActive(boolean active) {
        CursorImplementor implementor = Utils.getWeakReference(GLFW.cursorImpl);
        if (implementor != null) implementor.onTouchInputActive(active);
    }""")

    once(interface,
        """    void onCursorChanged();
}""",
        """    void onCursorChanged();
    void onTouchInputActive(boolean active);
}""")

    once(cursor_view,
        """    private boolean noDraw = false;""",
        """    private boolean noDraw = false;
    private boolean touchInputActive = false;""")
    once(cursor_view,
        """        if(noDraw) return;""",
        """        if(noDraw || touchInputActive) return;""")
    once(cursor_view,
        """        if(!noDraw) post(this::invalidate);""",
        """        if(!noDraw && !touchInputActive) post(this::invalidate);""")
    once(cursor_view,
        """    @Override
    public void onGrabState(boolean isGrabbing) {""",
        """    @Override
    public void onTouchInputActive(boolean active) {
        touchInputActive = active;
        post(this::invalidate);
    }

    @Override
    public void onGrabState(boolean isGrabbing) {""")


def patch_main_activity(java: Path) -> None:
    main = java / "MainActivity.java"

    once(main,
        "import git.artdeell.dnbootstrap.glfw.GLFW;",
        "import git.artdeell.dnbootstrap.glfw.GLFW;\\nimport git.artdeell.dnbootstrap.glfw.GrabListener;")

    once(main,
        """    private android.widget.TextView carlOverlayToggle;""",
        """    private android.widget.TextView carlOverlayToggle;
    private android.widget.TextView carlCtrlToggle;
    private boolean carlCtrlHeld = false;
    private final GrabListener carlTouchGrabListener = isGrabbing -> {
        if (isGrabbing) runOnUiThread(() -> carlSetCtrlHeld(false));
    };""")

    once(main,
        """        carlInstallOverlayToggle();
        carlGamepad = new CarlGamepad(this);""",
        """        carlInstallOverlayToggle();
        carlInstallCtrlToggle();
        GLFW.addGrabListener(carlTouchGrabListener);
        carlGamepad = new CarlGamepad(this);""")

    methods = """    private void carlSetCtrlHeld(boolean held) {
        if (carlCtrlHeld == held) return;
        carlCtrlHeld = held;
        GLFW.sendKeyEvent(KeyCodes.GLFW_KEY_LEFT_CONTROL,
                held ? KeyCodes.GLFW_PRESS : KeyCodes.GLFW_RELEASE, 0);
        carlUpdateCtrlToggle();
    }

    private void carlUpdateCtrlToggle() {
        if (carlCtrlToggle == null) return;
        carlCtrlToggle.setText(carlCtrlHeld ? "CTRL ATIVO" : "CTRL");
        carlCtrlToggle.setContentDescription(carlCtrlHeld
                ? "Desativar Ctrl para inventário e cestos"
                : "Ativar Ctrl para inventário e cestos");
        android.graphics.drawable.GradientDrawable bg =
                new android.graphics.drawable.GradientDrawable();
        bg.setColor(carlCtrlHeld ? 0xEE287A4B : 0xCC172333);
        bg.setCornerRadius(carlDp(10));
        bg.setStroke(carlDp(1), 0xAAE0E8F2);
        carlCtrlToggle.setBackground(bg);
    }

    private void carlInstallCtrlToggle() {
        if (controlLayout == null || carlCtrlToggle != null) return;
        android.view.ViewParent parent = controlLayout.getParent();
        if (!(parent instanceof android.widget.FrameLayout)) return;
        android.widget.FrameLayout root = (android.widget.FrameLayout) parent;
        carlCtrlToggle = new android.widget.TextView(this);
        carlCtrlToggle.setGravity(android.view.Gravity.CENTER);
        carlCtrlToggle.setTextColor(android.graphics.Color.WHITE);
        carlCtrlToggle.setTextSize(10);
        carlCtrlToggle.setClickable(true);
        carlCtrlToggle.setFocusable(true);
        carlCtrlToggle.setElevation(carlDp(16));
        carlCtrlToggle.setPadding(carlDp(6), 0, carlDp(6), 0);
        android.widget.FrameLayout.LayoutParams lp =
                new android.widget.FrameLayout.LayoutParams(
                        carlDp(76), carlDp(38),
                        android.view.Gravity.TOP | android.view.Gravity.END);
        lp.setMargins(0, carlDp(10), carlDp(104), 0);
        root.addView(carlCtrlToggle, lp);
        carlCtrlToggle.setOnClickListener(v -> carlSetCtrlHeld(!carlCtrlHeld));
        carlUpdateCtrlToggle();
    }

"""
    once(main,
        "    private TouchCharInput touchCharInput;",
        methods + "    private TouchCharInput touchCharInput;")

    once(main,
        """        controlLayoutParent.removeView(controlLayout);""",
        """        carlSetCtrlHeld(false);
        if (carlCtrlToggle != null) carlCtrlToggle.setVisibility(View.GONE);
        controlLayoutParent.removeView(controlLayout);""")

    once(main,
        """        editorParent.addView(controlLayout);""",
        """        editorParent.addView(controlLayout);
        if (carlCtrlToggle != null) carlCtrlToggle.setVisibility(View.VISIBLE);""")

    once(main,
        """    protected void onPause() {
        if (carlGamepad != null) carlGamepad.pause();
        super.onPause();
    }""",
        """    protected void onPause() {
        if (carlGamepad != null) carlGamepad.pause();
        carlSetCtrlHeld(false);
        super.onPause();
    }""")

    print("CARLBOOTSTRAP: floating Ctrl modifier added; it releases on game grab and app pause.")


def patch(root: Path) -> None:
    root = root.resolve()
    java = root / PACKAGE
    required = [
        java / "MainActivity.java",
        java / "input/ControlLayout.java",
        java / "glfw/GLFW.java",
        java / "glfw/CursorImplementor.java",
        java / "glfw/GLFWCursorView.java",
    ]
    for path in required:
        if not path.is_file():
            raise RuntimeError(f"Missing upstream touch-input source: {path}")

    patch_control_layout(java)
    patch_cursor(java)
    patch_main_activity(java)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("upstream", type=Path)
    patch(parser.parse_args().upstream)
