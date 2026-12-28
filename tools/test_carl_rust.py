#!/usr/bin/env python3
"""Structural regression checks for the experimental Rust instance and ARM64 JNI bridge."""
from pathlib import Path
import ast

ROOT = Path(__file__).resolve().parent


def read(name):
    return (ROOT / name).read_text(encoding="utf-8")


def main():
    instances = read("CarlInstances.java")
    menu = read("CarlMenuActivity.java")
    bridge = read("CarlRustAnalyzer.java")
    rust = (ROOT.parent / "rust/src/lib.rs").read_text(encoding="utf-8")
    cargo = (ROOT.parent / "rust/Cargo.toml").read_text(encoding="utf-8")
    folder_patch = read("patch_folder_menu.py")
    instance_patch = read("patch_instance_install_fix.py")
    build_script = read("build_rust_native.py")
    verify_script = read("verify_rust_native_apk.py")

    assert 'ENGINE_RUST = "rust"' in instances
    assert 'ENGINE_DOTNET = "dotnet"' in instances
    assert 'new File(dir, ".engine")' in instances
    assert 'public static boolean isRust(File base)' in instances
    assert 'return create(base, name, ENGINE_DOTNET);' in instances
    assert 'Instances created before engine profiles existed' in instances

    assert 'Rust experimental — analisar assets com Rust' in menu
    assert 'CarlInstances.create(getFilesDir(), input.getText().toString(), engine)' in menu
    assert 'ANALISAR ASSETS COM RUST' in menu
    assert 'CarlRustAnalyzer.analyze(game)' in menu
    assert 'O motor original .NET ainda executa o jogo nesta fase' in menu

    assert 'System.loadLibrary("carlrust")' in bridge
    assert 'nativeAnalyze(String gameDirectory)' in bridge
    assert '.carlrust-analysis.json' in bridge
    assert 'Nenhum asset foi convertido ou sobrescrito' in bridge
    assert 'rust_analyzer_template' in folder_patch
    assert 'CarlRustAnalyzer.java' in folder_patch

    assert 'crate-type = ["cdylib", "rlib"]' in cargo
    assert 'jni = "0.21.1"' in cargo
    assert 'Java_git_artdeell_dnbootstrap_CarlRustAnalyzer_nativeAnalyze' in rust
    assert 'MAX_FILES: u64 = 250_000' in rust
    assert 'MAX_ENTRIES: u64 = 500_000' in rust
    assert 'MAX_DEPTH: usize = 40' in rust
    assert 'state.visited_entries += 1' in rust
    assert 'visitedEntries' in rust
    assert 'file_type.is_symlink()' in rust
    assert 'extension_category' in rust
    assert '"textures"' in rust and '"models"' in rust and '"shaders"' in rust
    assert 'fn analyze_directory' in rust and 'fn recommendations' in rust

    assert 'aarch64-linux-android' in build_script
    assert 'libcarlrust.so' in build_script
    assert 'jniLibs/arm64-v8a' in build_script
    assert 'e_machine' in build_script
    assert 'lib/arm64-v8a/libcarlrust.so' in verify_script
    assert 'ELF64 AArch64' in verify_script

    for name in ("build_rust_native.py", "verify_rust_native_apk.py",
                 "patch_folder_menu.py", "patch_instance_install_fix.py"):
        ast.parse(read(name), filename=name)

    assert 'engineGroup.getCheckedRadioButtonId() == rustOption.getId()' in instance_patch
    assert 'CarlInstances.create(getFilesDir(), input.getText().toString(), engine)' in instance_patch

    print("PASS: selectable Rust profile, per-instance engine marker, JNI bridge, "
          "bounded/symlink-safe asset scan and ARM64 APK verification")


if __name__ == "__main__":
    main()
