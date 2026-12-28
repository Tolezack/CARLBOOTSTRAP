#!/usr/bin/env python3
"""Ensure the generated APK actually bundles the Rust JNI library as Android ARM64 ELF."""
from pathlib import Path
import sys
import zipfile


ENTRY = "lib/arm64-v8a/libcarlrust.so"


def verify(apk: Path) -> None:
    if not apk.is_file():
        raise RuntimeError(f"APK ausente: {apk}")
    with zipfile.ZipFile(apk) as archive:
        try:
            info = archive.getinfo(ENTRY)
        except KeyError as exc:
            raise RuntimeError(f"Biblioteca Rust não foi empacotada: {ENTRY}") from exc
        data = archive.read(info)
    if len(data) < 32 * 1024 or data[:4] != b"\x7fELF":
        raise RuntimeError("Biblioteca Rust no APK está ausente, truncada ou inválida")
    if data[4] != 2 or data[5] != 1 or int.from_bytes(data[18:20], "little") != 183:
        raise RuntimeError("Biblioteca Rust do APK não é ELF64 Android ARM64")
    print(f"PASS: {ENTRY} presente, ELF64 AArch64, {len(data)} bytes")


if __name__ == "__main__":
    if len(sys.argv) != 2:
        raise SystemExit("uso: verify_rust_native_apk.py <apk>")
    verify(Path(sys.argv[1]))
