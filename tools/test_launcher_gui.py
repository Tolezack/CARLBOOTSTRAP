#!/usr/bin/env python3
"""Regression checks for the mobile launcher UI and preserved SAF features."""
from pathlib import Path
import ast

ROOT = Path(__file__).resolve().parent

def read(name):
    return (ROOT / name).read_text(encoding="utf-8")

def main():
    ui = read("CarlMenuActivity.java")
    settings_patch = read("patch_settings.py")
    folder_patch = read("patch_folder_menu.py")
    instance_patch = read("patch_instance_install_fix.py")
    shader_safe = read("CarlShaderSafe.java")
    diagnostics = read("CarlDiagnostics.java")
    instances = read("CarlInstances.java")
    rust_analyzer = read("CarlRustAnalyzer.java")

    assert "CARLBOOTSTRAP landscape launcher UI v3" in ui
    # javac rejects duplicate helper signatures; keep exactly one styled implementation.
    assert ui.count("private TextView addText(LinearLayout col, String value, int sp, int color)") == 1
    assert ui.count("private Button addButton(LinearLayout col, String label, Runnable fn)") == 1
    assert "PAGE_HOME" in ui and "PAGE_INSTALLS" in ui
    assert "PAGE_DOWNLOADS" in ui and "PAGE_MODS" in ui
    assert "PAGE_FILES" in ui and "PAGE_SETTINGS" in ui
    assert "loadBackgroundBitmap()" in ui
    assert "carlbootstrap-background.jpg" in ui
    assert "CarlCatalogActivity.class" in ui
    assert "SOMBRAS DINÂMICAS:" in ui
    assert "chooseNativeShadowQuality" in ui
    assert "CarlNativeShadows.label(this)" in ui
    assert "GradientDrawable.Orientation.TOP_BOTTOM, 0, 0x667b925f" in ui
    assert "showPage(PAGE_HOME)" in ui
    assert "buildHomePage()" in ui and "buildInstallPage()" in ui
    assert "buildFilesPage()" in ui and "buildSettingsPage()" in ui
    assert 'status.setText("Pronto. Escolha uma instalação ou importe seus arquivos.");' not in ui
    assert 'operationStatusCard.setVisibility(View.GONE);' in ui
    assert '"INSTALAÇÃO ATIVA"' not in ui
    assert "instanceLabel" not in ui
    assert "footerPlayButton" not in ui
    assert '"JOGAR"' not in ui and "JOGAR" not in ui
    assert "profileNameView" in ui
    assert "profileAvatarFrame" in ui
    assert "profileAvatarView" in ui
    assert "REQUEST_PROFILE_PHOTO" in ui
    assert 'intent.setType("image/*")' in ui
    assert "Intent.EXTRA_ALLOW_MULTIPLE, false" in ui
    assert "player-photo.img" in ui
    assert "MAX_PROFILE_PHOTO_BYTES" in ui
    assert "ImageView.ScaleType.CENTER_CROP" in ui
    assert "loadProfilePhoto" in ui and "ExifInterface" in ui
    assert "REMOVER FOTO E VOLTAR AO MODELO 3D" in ui
    assert "new CarlPlayerModelView(this, profile, null, false, true)" in ui
    assert "profileAvatar.setText" not in ui
    assert "ROUPAS E ARMADURAS DESTE MUNDO" in ui
    assert "worn.slotName" in ui
    assert "worn.armor" in ui
    assert "equippedItems.toString()" in ui
    assert "showPlayerProfile()" in ui
    assert "CarlPlayerProfile.load(this)" in ui
    assert "CarlPlayerModelView" in ui
    assert "chooseProfileWorld()" in ui
    assert "CarlPlayerProfile.selectWorld" in ui
    assert "CarlDiagnostics.collectPrevious(this)" in ui
    assert "CarlDiagnostics.importLog(this, data.getData())" in ui
    assert "CarlDiagnostics.exportShareFile(this)" in ui
    assert "REQUEST_DEBUG_LOG" in ui
    assert "EXTRA_STREAM" in ui
    assert "COMPARTILHAR LOG COMPLETO" in ui
    assert "DEBUG OPENGL INTERNO: BLOQUEADO NO ANDROID" in ui
    assert "doc.put(\"glDebugMode\", true)" not in diagnostics
    assert "CarlDiagnostics.restoreOpenGlDebug(this)" in ui
    assert 'getBoolean("shader_safe_mode", false)' in ui
    assert "CarlShaderPatcher.install(gameDir)" in shader_safe
    assert "CarlShaderPatcher.remove(gameDir)" in shader_safe
    assert "shadowMapQuality and ssaoQuality were not changed" in shader_safe
    assert "Link error in shader program for pass" in shader_safe
    assert "client-debug.log" in diagnostics
    assert 'new File(logs, "client-debug.log")' in diagnostics
    for token in ("celestialobject", "aurora", "shadowcoords", "framebuffer", "shadowmap"):
        assert token in diagnostics.lower(), f"Missing shader diagnostic coverage: {token}"
    assert "showDebugReportDialog()" in ui
    assert "CarlDiagnostics.setEnabled(this, next)" in ui
    assert "CarlDiagnostics.importLog(this, data.getData())" in ui
    assert "CarlDiagnostics.exportShareFile(this)" in ui
    assert "REQUEST_DEBUG_LOG" in ui
    assert "EXTRA_STREAM" in ui
    assert "COMPARTILHAR LOG COMPLETO" in ui
    assert "DEBUG OPENGL INTERNO: BLOQUEADO NO ANDROID" in ui
    assert "doc.put(\"glDebugMode\", true)" not in diagnostics
    assert "CarlDiagnostics.restoreOpenGlDebug(this)" in ui
    assert 'getBoolean("shader_safe_mode", false)' in ui
    assert "LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES" in ui
    assert "lastSkinSelection" not in ui  # Skin parsing belongs to CarlPlayerProfile.java.
    assert "hideSystemBars()" in ui
    assert "SYSTEM_UI_FLAG_FULLSCREEN" in ui
    assert "SYSTEM_UI_FLAG_HIDE_NAVIGATION" in ui
    assert "CarlTransferState.addListener(transferListener)" in ui
    assert "CarlTransferState.removeListener(transferListener)" in ui
    assert "applyTransferSnapshot" in ui
    assert "transferProgress" in ui
    assert 'addButton(settings, "TELA, GRÁFICOS E RUNTIME .NET"' not in ui
    assert "DESEMPENHO INTELIGENTE:" in ui
    assert "TECLADO, MOUSE E CONTROLE" in ui
    assert "CONTROLES VIRTUAIS NA TELA" in ui
    assert "CONFIGURAR CONTROLE FÍSICO (USB / BLUETOOTH)" in ui

    # The redesign must preserve every existing action and safety gate.
    for symbol in (
        "chooseInstance()", "newInstance()", "deleteInstance()",
        "chooseFolder()", "chooseFileDestination()", "copyTree(",
        "copyOne(", "markGameIfComplete()", "openInternalFolder(",
        "cancelled", "MAX_TOTAL_BYTES", "MAX_FILES",
        "CarlControllerSettingsActivity.class", "CarlRuntimeInstaller.ensureRuntime",
        "CarlOptimization.setEnabled", "CarlTurbo.setEnabled",
        "runtimeSettingsInfo", "REQUEST_RUNTIME", "AssetsCheckActivity.class",
    ):
        assert symbol in ui, f"Missing launcher action: {symbol}"

    assert "CARLBOOTSTRAP landscape launcher UI v3" in settings_patch
    assert "launchGame()" in settings_patch
    assert "CarlMenuActivity.java" in folder_patch
    assert "CarlCatalogActivity.java" in folder_patch
    assert "CarlTransferState.java" in folder_patch
    assert "CarlPlayerProfile.java" in folder_patch
    assert "CarlPlayerModelView.java" in folder_patch
    assert "CarlDiagnostics.java" in folder_patch
    assert 'android:screenOrientation="landscape"' in folder_patch
    assert 'getBoolean("use_cutout", true)' in settings_patch
    assert 'Reference" / "10.jpg' in folder_patch
    # Instance-install patch still depends on the create-then-open anchor in the template.
    assert 'Rust experimental — analisar assets com Rust' in ui
    assert 'ANALISAR ASSETS COM RUST' in ui
    assert 'CarlInstances.create(getFilesDir(), input.getText().toString(), engine)' in ui
    assert 'ENGINE_RUST = "rust"' in instances
    assert 'System.loadLibrary("carlrust")' in rust_analyzer
    assert 'O motor original .NET ainda executa o jogo nesta fase.' in ui
    assert 'startActivity(new Intent(this, AssetsCheckActivity.class));' in ui

    for name in ("patch_settings.py", "patch_folder_menu.py",
                 "patch_instance_install_fix.py"):
        ast.parse(read(name), filename=name)

    print("PASS: launcher navigation, one-photo gallery profile, installation/files/settings pages, "
          "shadow/sky GLSL diagnostics, SAF import actions and patch compatibility")

if __name__ == "__main__":
    main()
