#!/usr/bin/env python3
"""CARLBOOTSTRAP: keep dnbootstrap's original touch controls and keyboard/mouse,
remove physical-gamepad integration, preserve opt-in guarded turbo, and add
an always-accessible hide/show button for the original touch button overlay.

Runs after patch_smart_performance.py in the upstream checkout.
"""
import argparse
from pathlib import Path
import shutil


def once(path: Path, old: str, new: str) -> None:
    src = path.read_text(encoding='utf-8')
    matches = src.count(old)
    if matches != 1:
        raise RuntimeError(f'{path}: expected one occurrence, found {matches}: {old[:130]!r}')
    path.write_text(src.replace(old, new, 1), encoding='utf-8')


def patch(root: Path) -> None:
    root = root.resolve()
    package = root / 'app/src/main/java/git/artdeell/dnbootstrap'
    menu = package / 'CarlMenuActivity.java'
    settings = package / 'CarlSettingsActivity.java'
    main = package / 'MainActivity.java'
    controls = package / 'input/ControlLayout.java'
    for p in (menu, settings, main, controls):
        if not p.is_file():
            raise RuntimeError(f'Missing source after previous patches: {p}')

    # Explicitly do not include gamepad mapper, gamepad-settings Activity,
    # InputDevice listeners, dispatchKeyEvent intercepts, or USB host features.
    for obsolete in (package / 'CarlGamepad.java', package / 'CarlControllerSettingsActivity.java'):
        if obsolete.exists():
            obsolete.unlink()

    shutil.copyfile(Path(__file__).with_name('CarlTurbo.java'), package / 'CarlTurbo.java')

    # The user keeps the optional guarded Turbo, with no gamepad settings.
    once(settings,
        '        text(col, "VERSÃO DO JOGO / .NET", 18, 0xff63dfbf);',
        '''        text(col, "CONTROLES", 18, 0xff63dfbf);
        text(col, "Teclado e mouse USB/Bluetooth, mais os controles virtuais originais do dnbootstrap. "
                + "Dentro do jogo, use OCULTAR para esconder todos os botões e MOSTRAR para recuperá-los.",
                13, Color.LTGRAY);
        text(col, "TURBO AGRESSIVO", 18, 0xff63dfbf);
        button(col, CarlTurbo.enabled(this) ? "Turbo agressivo: ATIVADO" : "Turbo agressivo: DESATIVADO", () -> {
            boolean next = !CarlTurbo.enabled(this);
            CarlTurbo.setEnabled(this,next);
            toast(next ? "Turbo ligado: proteção térmica automática. Reinicie o jogo." :
                    "Turbo desligado. Reinicie o jogo.");
            recreate();
        });
        text(col, "Tenta priorizar o processamento do jogo enquanto o Android informa margem térmica. "
                + "Restaura prioridade quando esquenta ou há pouca bateria. Não é overclock, "
                + "não resfria fisicamente e não garante mais FPS.", 13, Color.LTGRAY);
        text(col, "VERSÃO DO JOGO / .NET", 18, 0xff63dfbf);''')

    # Add a visibility gate inside dnbootstrap's *existing* control layout;
    # keep the view itself active so cursor/touch gestures still work.
    once(controls,
        '    public boolean cursorToTouch = false;',
        '''    public boolean cursorToTouch = false;
    private boolean carlButtonsHidden = false;

    /** Hides only dnbootstrap's on-screen buttons, NOT the entire touch layer. */
    public void setCarlButtonsHidden(boolean hidden) {
        if (carlButtonsHidden == hidden) return;
        releaseAllPointers(); // never leave WASD or mouse buttons held down
        carlButtonsHidden = hidden;
        updateVisibility();
    }

    public boolean areCarlButtonsHidden() {
        return carlButtonsHidden;
    }
''')
    once(controls,
        '        layoutTouchConsumer.setVisibility(visible ? View.VISIBLE : View.GONE);',
        '''        // Respect the normal game/menu visibility rules and CARL's hide switch.
        visible = visible && !carlButtonsHidden;
        layoutTouchConsumer.setVisibility(visible ? View.VISIBLE : View.GONE);''')

    # Floating toggle is an overlay SIBLING, not a child of ControlLayout.
    # This is crucial because ControlLayout intercepts touch events and
    # the toggle must still receive clicks when the buttons are hidden.
    once(main,
        '    private TouchCharInput touchCharInput;',
        '''    private android.widget.TextView carlOverlayToggle;

    private int carlDp(float value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void carlRefreshOverlayToggle() {
        if (carlOverlayToggle == null || controlLayout == null) return;
        boolean hidden = controlLayout.areCarlButtonsHidden();
        carlOverlayToggle.setText(hidden ? "MOSTRAR" : "OCULTAR");
        carlOverlayToggle.setContentDescription(hidden
                ? "Mostrar controles virtuais" : "Esconder controles virtuais");
        android.widget.FrameLayout.LayoutParams params =
                (android.widget.FrameLayout.LayoutParams) carlOverlayToggle.getLayoutParams();
        params.width = carlDp(78);
        carlOverlayToggle.setLayoutParams(params);
    }

    private void carlInstallOverlayToggle() {
        android.view.ViewParent parent = controlLayout.getParent();
        if (!(parent instanceof android.widget.FrameLayout)) return;
        android.widget.FrameLayout root = (android.widget.FrameLayout) parent;
        carlOverlayToggle = new android.widget.TextView(this);
        carlOverlayToggle.setGravity(android.view.Gravity.CENTER);
        carlOverlayToggle.setTextColor(android.graphics.Color.WHITE);
        carlOverlayToggle.setTextSize(11);
        carlOverlayToggle.setClickable(true);
        carlOverlayToggle.setFocusable(true);
        carlOverlayToggle.setElevation(carlDp(12));
        carlOverlayToggle.setPadding(carlDp(4), 0, carlDp(4), 0);
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(0xCC172333);
        bg.setCornerRadius(carlDp(12));
        bg.setStroke(carlDp(1), 0xAAE0E8F2);
        carlOverlayToggle.setBackground(bg);
        android.widget.FrameLayout.LayoutParams lp = new android.widget.FrameLayout.LayoutParams(
                carlDp(78), carlDp(36),
                android.view.Gravity.TOP | android.view.Gravity.END);
        lp.setMargins(carlDp(10), carlDp(10), carlDp(10), 0);
        root.addView(carlOverlayToggle, lp);
        boolean hidden = getSharedPreferences("carl_overlay", MODE_PRIVATE)
                .getBoolean("buttons_hidden", false);
        controlLayout.setCarlButtonsHidden(hidden);
        carlRefreshOverlayToggle();
        carlOverlayToggle.setOnClickListener(v -> {
            boolean next = !controlLayout.areCarlButtonsHidden();
            controlLayout.setCarlButtonsHidden(next);
            getSharedPreferences("carl_overlay", MODE_PRIVATE).edit()
                    .putBoolean("buttons_hidden", next).apply();
            carlRefreshOverlayToggle();
        });
    }

    private TouchCharInput touchCharInput;''')
    once(main,
        '        controlLayout = findViewById(R.id.control_layout);',
        '''        controlLayout = findViewById(R.id.control_layout);
        carlInstallOverlayToggle();
        CarlTurbo.start(this);''')
    once(main,
        '        controlLayoutParent.removeView(controlLayout);',
        '''        controlLayoutParent.removeView(controlLayout);
        if (carlOverlayToggle != null) carlOverlayToggle.setVisibility(View.GONE);''')
    once(main,
        '        editorParent.addView(controlLayout);',
        '''        editorParent.addView(controlLayout);
        if (carlOverlayToggle != null) carlOverlayToggle.setVisibility(View.VISIBLE);''')
    once(main,
        '''        try {
            DotnetStarter.kickstart(new AppDirs(getFilesDir()), new File(getApplicationInfo().nativeLibraryDir));''',
        '''        try {
            CarlTurbo.onGameThread();
            DotnetStarter.kickstart(new AppDirs(getFilesDir()), new File(getApplicationInfo().nativeLibraryDir));''')
    once(main,
        '''        CarlOptimization.stopWatch();
        CarlTelemetry.detach(this);''',
        '''        CarlOptimization.stopWatch();
        CarlTurbo.stop();
        CarlTelemetry.detach(this);''')

    print('CARLBOOTSTRAP: keyboard/mouse + original touch, hide/show overlay, guarded turbo; NO gamepad mapping')


if __name__ == '__main__':
    ap = argparse.ArgumentParser()
    ap.add_argument('upstream', type=Path)
    patch(ap.parse_args().upstream)
