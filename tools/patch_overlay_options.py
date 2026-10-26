#!/usr/bin/env python3
"""Runs AFTER patch_keyboard_mouse_overlay.py; customises original dnbootstrap toggle.
Never changes or replaces the upstream touch layout/editor.
"""
import argparse
from pathlib import Path

BASE = Path('app/src/main/java/git/artdeell/dnbootstrap')

def once(path, old, new):
    data = path.read_text('utf-8')
    n = data.count(old)
    if n != 1:
        raise RuntimeError(f'{path}: expected one anchor, found {n}: {old[:80]}')
    path.write_text(data.replace(old, new, 1), 'utf-8')

def patch(root):
    path = root / BASE
    main = path / 'MainActivity.java'
    settings = path / 'CarlSettingsActivity.java'
    anchor_a = '    private int carlDp(float value) {'
    anchor_b = '    private TouchCharInput touchCharInput;'
    raw = main.read_text('utf-8')
    if raw.count(anchor_a) != 1 or raw.count(anchor_b) != 1:
        raise RuntimeError('Previous keyboard/mouse overlay patch missing')
    begin = raw.index(anchor_a)
    end = raw.index(anchor_b, begin)
    replacement = r'''    private android.content.SharedPreferences carlOverlayPrefs() {
        return getSharedPreferences("carl_overlay", MODE_PRIVATE);
    }

    private int carlDp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + .5f);
    }

    private boolean carlOverlayToggleEnabled() {
        return carlOverlayPrefs().getBoolean("toggle_enabled", true);
    }

    private int carlToggleSizeDp() {
        int value = carlOverlayPrefs().getInt("toggle_width_dp", 84);
        return Math.max(48, Math.min(144, value));
    }

    private void carlPlaceOverlayToggle() {
        if (carlOverlayToggle == null || !(carlOverlayToggle.getParent() instanceof android.widget.FrameLayout)) return;
        android.widget.FrameLayout parent = (android.widget.FrameLayout)carlOverlayToggle.getParent();
        if (parent.getWidth() <= 0 || parent.getHeight() <= 0) {
            parent.post(this::carlPlaceOverlayToggle);
            return;
        }
        android.widget.FrameLayout.LayoutParams lp =
            (android.widget.FrameLayout.LayoutParams)carlOverlayToggle.getLayoutParams();
        int width = carlDp(carlToggleSizeDp());
        int height = carlDp(Math.max(28, carlToggleSizeDp() * 0.45f));
        int xMax = Math.max(0, parent.getWidth() - width);
        int yMax = Math.max(0, parent.getHeight() - height);
        float fx = Math.max(0f, Math.min(1f, carlOverlayPrefs().getFloat("toggle_x_frac", 0.98f)));
        float fy = Math.max(0f, Math.min(1f, carlOverlayPrefs().getFloat("toggle_y_frac", 0.02f)));
        lp.width = width;
        lp.height = height;
        lp.gravity = android.view.Gravity.TOP | android.view.Gravity.LEFT;
        lp.leftMargin = Math.round(xMax * fx);
        lp.topMargin = Math.round(yMax * fy);
        lp.rightMargin = 0;
        lp.bottomMargin = 0;
        carlOverlayToggle.setLayoutParams(lp);
    }

    private void carlRefreshOverlayToggle() {
        if (carlOverlayToggle == null || controlLayout == null) return;
        boolean enabled = carlOverlayToggleEnabled();
        if (!enabled && controlLayout.areCarlButtonsHidden()) {
            controlLayout.setCarlButtonsHidden(false); // don't trap user in no-buttons mode
            carlOverlayPrefs().edit().putBoolean("buttons_hidden", false).apply();
        }
        carlOverlayToggle.setVisibility(enabled ? android.view.View.VISIBLE : android.view.View.GONE);
        carlOverlayToggle.setText(controlLayout.areCarlButtonsHidden() ? "MOSTRAR" : "OCULTAR");
        carlOverlayToggle.setContentDescription(controlLayout.areCarlButtonsHidden()
            ? "Mostrar controles virtuais" : "Ocultar controles virtuais");
        float opacity = carlOverlayPrefs().getFloat("toggle_opacity", 0.90f);
        carlOverlayToggle.setAlpha(Math.max(.35f, Math.min(1f, opacity)));
        if (enabled) carlPlaceOverlayToggle();
    }

    private void carlInstallOverlayToggle() {
        android.view.ViewParent parent = controlLayout.getParent();
        if (!(parent instanceof android.widget.FrameLayout)) return;
        android.widget.FrameLayout root = (android.widget.FrameLayout)parent;
        carlOverlayToggle = new android.widget.TextView(this);
        carlOverlayToggle.setGravity(android.view.Gravity.CENTER);
        carlOverlayToggle.setTextColor(android.graphics.Color.WHITE);
        carlOverlayToggle.setTextSize(11);
        carlOverlayToggle.setClickable(true);
        carlOverlayToggle.setElevation(carlDp(12));
        carlOverlayToggle.setPadding(carlDp(4), 0, carlDp(4), 0);
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(0xCC172333);
        bg.setCornerRadius(carlDp(12));
        bg.setStroke(carlDp(1), 0xAAE0E8F2);
        carlOverlayToggle.setBackground(bg);
        android.widget.FrameLayout.LayoutParams lp = new android.widget.FrameLayout.LayoutParams(
            carlDp(84), carlDp(38), android.view.Gravity.TOP | android.view.Gravity.LEFT);
        root.addView(carlOverlayToggle, lp);
        boolean hidden = carlOverlayToggleEnabled() &&
            carlOverlayPrefs().getBoolean("buttons_hidden", false);
        controlLayout.setCarlButtonsHidden(hidden);
        carlOverlayToggle.setOnClickListener(v -> {
            boolean next = !controlLayout.areCarlButtonsHidden();
            controlLayout.setCarlButtonsHidden(next);
            carlOverlayPrefs().edit().putBoolean("buttons_hidden", next).apply();
            carlRefreshOverlayToggle();
        });
        final float[] down = new float[4];
        final boolean[] dragged = new boolean[1];
        carlOverlayToggle.setOnTouchListener((v, event) -> {
            int a = event.getActionMasked();
            if (a == android.view.MotionEvent.ACTION_DOWN) {
                down[0] = event.getRawX(); down[1] = event.getRawY();
                android.widget.FrameLayout.LayoutParams pos =
                    (android.widget.FrameLayout.LayoutParams)v.getLayoutParams();
                down[2] = pos.leftMargin; down[3] = pos.topMargin;
                dragged[0] = false;
                return true;
            }
            if (a == android.view.MotionEvent.ACTION_MOVE) {
                float dx = event.getRawX() - down[0];
                float dy = event.getRawY() - down[1];
                if (Math.abs(dx) + Math.abs(dy) > carlDp(8)) dragged[0] = true;
                if (dragged[0]) {
                    android.widget.FrameLayout p = (android.widget.FrameLayout)v.getParent();
                    android.widget.FrameLayout.LayoutParams pos =
                        (android.widget.FrameLayout.LayoutParams)v.getLayoutParams();
                    pos.leftMargin = Math.max(0, Math.min(p.getWidth() - v.getWidth(),
                            Math.round(down[2] + dx)));
                    pos.topMargin = Math.max(0, Math.min(p.getHeight() - v.getHeight(),
                            Math.round(down[3] + dy)));
                    v.setLayoutParams(pos);
                }
                return true;
            }
            if (a == android.view.MotionEvent.ACTION_UP) {
                if (dragged[0]) {
                    android.widget.FrameLayout p = (android.widget.FrameLayout)v.getParent();
                    android.widget.FrameLayout.LayoutParams pos =
                        (android.widget.FrameLayout.LayoutParams)v.getLayoutParams();
                    float maxX = Math.max(1f, p.getWidth() - v.getWidth());
                    float maxY = Math.max(1f, p.getHeight() - v.getHeight());
                    carlOverlayPrefs().edit().putFloat("toggle_x_frac", pos.leftMargin/maxX)
                        .putFloat("toggle_y_frac", pos.topMargin/maxY).apply();
                } else v.performClick();
                return true;
            }
            return a == android.view.MotionEvent.ACTION_CANCEL;
        });
        root.post(this::carlRefreshOverlayToggle);
    }

'''
    main.write_text(raw[:begin] + replacement + raw[end:], 'utf-8')
    once(settings,
         '        text(col, "TURBO AGRESSIVO", 18, 0xff63dfbf);',
         '''        text(col, "BOTÃO DE CONTROLES NA TELA", 18, 0xff63dfbf);
        button(col, overlayPrefs().getBoolean("toggle_enabled", true)
                ? "Botão OCULTAR/MOSTRAR: VISÍVEL" : "Botão OCULTAR/MOSTRAR: DESATIVADO", () -> {
            boolean enabled = !overlayPrefs().getBoolean("toggle_enabled", true);
            overlayPrefs().edit().putBoolean("toggle_enabled", enabled)
                    .putBoolean("buttons_hidden", false).apply();
            toast(enabled ? "Botão ativado; reinicie o jogo" : "Botão desativado; controles serão mostrados");
            recreate();
        });
        button(col, "Tamanho do botão: " + overlayPrefs().getInt("toggle_width_dp", 84) + "dp", () -> {
            int prev = overlayPrefs().getInt("toggle_width_dp", 84);
            int next = prev < 64 ? 84 : prev < 84 ? 112 : prev < 112 ? 144 : 56;
            overlayPrefs().edit().putInt("toggle_width_dp", next).apply();
            recreate();
        });
        button(col, "Transparência do botão: " + Math.round(overlayPrefs().getFloat("toggle_opacity", .90f) * 100) + "%", () -> {
            float prev = overlayPrefs().getFloat("toggle_opacity", .90f);
            float next = prev > .85f ? .70f : prev > .60f ? .45f : 1f;
            overlayPrefs().edit().putFloat("toggle_opacity", next).apply();
            recreate();
        });
        button(col, "Restaurar posição do botão", () -> {
            overlayPrefs().edit().putFloat("toggle_x_frac", .98f)
                    .putFloat("toggle_y_frac", .02f).apply();
            toast("Posição restaurada; reinicie o jogo");
        });
        text(col, "Arraste o botão durante o jogo para movê-lo. Desativar o botão também restaura "
                + "todos os controles visuais para evitar bloqueios. Alterações valem após reiniciar o jogo.",
                13, Color.LTGRAY);
        text(col, "TURBO AGRESSIVO", 18, 0xff63dfbf);''')
    once(settings, '    private SharedPreferences pref() {',
         '''    private SharedPreferences overlayPrefs() { return getSharedPreferences("carl_overlay", MODE_PRIVATE); }
    private SharedPreferences pref() {''')
    print('CARLBOOTSTRAP: optional draggable/resizable/transparent overlay toggle')

if __name__ == '__main__':
    p = argparse.ArgumentParser()
    p.add_argument('upstream', type=Path)
    patch(p.parse_args().upstream)
