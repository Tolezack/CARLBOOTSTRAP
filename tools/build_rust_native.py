#!/usr/bin/env python3
"""Cross-compile the CARLBOOTSTRAP Rust analyzer for Android ARM64 and stage its JNI library."""
from pathlib import Path
import os
import shutil
import subprocess
import sys


TARGET = "aarch64-linux-android"
MIN_API = 24


def find_ndk() -> Path:
    candidates = []
    for key in ("ANDROID_NDK_HOME", "ANDROID_NDK_ROOT"):
        value = os.environ.get(key)
        if value:
            candidates.append(Path(value))
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    if sdk:
        candidates.extend(sorted((Path(sdk) / "ndk").glob("*"), reverse=True))
    candidates.extend([
        Path.home() / "Android/Sdk/ndk/27.2.12479018",
        Path("/opt/android-sdk/ndk/27.2.12479018"),
        Path("/usr/lib/android-sdk/ndk/27.2.12479018"),
    ])
    for candidate in candidates:
        if (candidate / "toolchains/llvm/prebuilt/linux-x86_64/bin").is_dir():
            return candidate.resolve()
    raise RuntimeError("Android NDK linux-x86_64 não encontrado; instale o NDK do workflow.")


def verify_elf(path: Path) -> None:
    data = path.read_bytes()[:20]
    if len(data) < 20 or data[:4] != b"\x7fELF":
        raise RuntimeError(f"{path} não é uma biblioteca ELF válida")
    if data[4] != 2 or data[5] != 1:
        raise RuntimeError(f"{path} não é ELF64 little-endian")
    machine = int.from_bytes(data[18:20], "little")
    if machine != 183:
        raise RuntimeError(f"{path} não é Android ARM64/AArch64 (e_machine={machine})")
    if path.stat().st_size < 32 * 1024:
        raise RuntimeError(f"{path} é pequena demais para a biblioteca Rust esperada")


def build(upstream: Path) -> Path:
    repo = Path(__file__).resolve().parent.parent
    manifest = repo / "rust/Cargo.toml"
    if not manifest.is_file():
        raise RuntimeError(f"Manifest Rust ausente: {manifest}")
    ndk = find_ndk()
    bin_dir = ndk / "toolchains/llvm/prebuilt/linux-x86_64/bin"
    linker = bin_dir / f"{TARGET}{MIN_API}-clang"
    if not linker.is_file():
        raise RuntimeError(f"Linker do Android NDK ausente: {linker}")

    env = os.environ.copy()
    env["ANDROID_NDK_HOME"] = str(ndk)
    env["CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER"] = str(linker)
    env["CC_aarch64_linux_android"] = str(linker)
    env["AR_aarch64_linux_android"] = str(bin_dir / "llvm-ar")

    subprocess.run([
        "cargo", "build", "--release", "--target", TARGET,
        "--manifest-path", str(manifest),
    ], cwd=repo, env=env, check=True)

    built = repo / "rust/target/aarch64-linux-android/release/libcarlrust.so"
    if not built.is_file():
        raise RuntimeError(f"Cargo não produziu a biblioteca esperada: {built}")
    verify_elf(built)

    destination = upstream / "app/src/main/jniLibs/arm64-v8a/libcarlrust.so"
    destination.parent.mkdir(parents=True, exist_ok=True)
    shutil.copy2(built, destination)
    verify_elf(destination)
    print(f"Rust JNI ARM64 instalado: {destination} ({destination.stat().st_size} bytes)")
    return destination


if __name__ == "__main__":
    if len(sys.argv) != 2:
        raise SystemExit("uso: build_rust_native.py <pasta-upstream>")
    build(Path(sys.argv[1]).resolve())
