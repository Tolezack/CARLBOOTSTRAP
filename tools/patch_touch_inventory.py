#!/usr/bin/env python3
"""Direct-finger inventory input plus MCPE-style tap/hold combat for Vintage Story."""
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

    // A physical mouse restores the regular cursor when it is moved.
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
        """        // Menu/inventory: left mouse stays down for a complete tap or drag.
        private boolean uiMousePressed = false;
        // Grabbed 3D world: same left press is used for both quick attacks and
        // continuous block breaking; the game decides from press duration.
        private boolean worldMousePressed = false;""")

    replace_block(control,
        """        @Override
        public void onTouchState(boolean isTouched) {""",
        """        @Override
        public void onTouchPosition(float x, float y) {""",
        """        @Override
        public void onTouchState(boolean isTouched) {
            if (isTouched) {
                lastX = lastY = 0;
                deltaReady = false;
                if (!GLFW.isGrabbing()) {
                    worldMousePressed = false;
                    uiMousePressed = false;
                } else {
                    // Begin immediately: a quick finger tap is an attack, while
                    // keeping the finger down continuously mines/breaks blocks.
                    uiMousePressed = false;
                    worldMousePressed = true;
                    GLFW.sendMouseEvent(MouseCodes.GLFW_MOUSE_BUTTON_LEFT,
                            KeyCodes.GLFW_PRESS, 0);
                }
                return;
            }

            // ACTION_UP and ACTION_CANCEL both arrive here through releaseAllPointers.
            if (uiMousePressed || worldMousePressed) {
                GLFW.sendMouseEvent(MouseCodes.GLFW_MOUSE_BUTTON_LEFT,
                        KeyCodes.GLFW_RELEASE, 0);
            }
            uiMousePressed = false;
            worldMousePressed = false;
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
            if (!deltaReady) {
                lastX = x;
                lastY = y;
                deltaReady = true;

                if (!GLFW.isGrabbing()) {
                    // Menu/inventory: finger position is the pointer. Hold the
                    // left button until finger-up so moving items between slots
                    // works as native touch drag-and-drop.
                    GLFW.setTouchInputActive(true);
                    movePointerToFinger(x, y);
                    if (!uiMousePressed) {
                        GLFW.sendMouseEvent(MouseCodes.GLFW_MOUSE_BUTTON_LEFT,
                                KeyCodes.GLFW_PRESS, 0);
                        uiMousePressed = true;
                    }
                }
                return;
            }

            if (!GLFW.isGrabbing()) {
                GLFW.setTouchInputActive(true);
                movePointerToFinger(x, y);
            } else {
                // Keep relative camera movement in the world. Left mouse remains
                // pressed independently for tap-to-attack / hold-to-break.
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

    print("CARLBOOTSTRAP: direct finger inventory, tap-to-attack and hold-to-break enabled.")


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

    /** Hide the rendered pointer while the finger is driving menu/UI input. */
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


def patch(root: Path) -> None:
    root = root.resolve()
    java = root / PACKAGE
    required = [
        java / "input/ControlLayout.java",
        java / "glfw/GLFW.java",
        java / "glfw/CursorImplementor.java",
        java / "glfw/GLFWCursorView.java",
        java / "MainActivity.java",
    ]
    for path in required:
        if not path.is_file():
            raise RuntimeError(f"Missing upstream touch-input source: {path}")

    # Ctrl already exists in the in-game control layout. Do not inject a second
    # floating Ctrl button or intercept the game's own modifier key.
    patch_control_layout(java)
    patch_cursor(java)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("upstream", type=Path)
    patch(parser.parse_args().upstream)
