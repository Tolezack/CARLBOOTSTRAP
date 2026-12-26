#!/usr/bin/env python3
"""Regression checks for the Android .NET 10 LOH compaction workaround."""
from pathlib import Path

ROOT = Path(__file__).resolve().parent


def main() -> None:
    source = (ROOT / "CarlWorldCompat.java").read_text(encoding="utf-8")
    workflow = (ROOT.parent / ".github/workflows/android-arm64.yml").read_text(encoding="utf-8")
    notes = (ROOT.parent / "NOTAS_CORRECAO_MUNDOS_NET10.txt").read_text(encoding="utf-8")

    # Cover the two earlier server/game-loop targets plus the exact client
    # main-menu method observed in the Galaxy A16 exception stack.
    for method in ("OnServerTick", "TryCompactLargeObjectHeap", "ensureLOHCompacted"):
        assert f'"{method}".equals(methodName)' in source, (
            f"Android LOH workaround does not cover {method}"
        )

    # The patch must resolve the exact GCSettings setter token, then replace
    # only the 5-byte IL call site with POP + four NOPs.
    assert "set_LargeObjectHeapCompactionMode" in source
    assert '"System.Runtime.GCSettings".equals(full)' in source
    assert "if(u1(a,at)!=0x28)continue;" in source
    assert "a[at]=0x26;" in source
    assert "for(int k=1;k<=4;k++)a[at+k]=0x00;" in source
    assert 'Files.copy(f.toPath(), backup.toPath())' in source
    assert 'Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING)' in source

    # Ensure this test remains part of every Android build, after patching the source.
    patch_step = workflow.index("python3 tools/patch_android_gc_world.py upstream")
    test_step = workflow.index("python3 tools/test_world_compat.py")
    assert test_step > patch_step
    assert "GuiScreenMainRight.ensureLOHCompacted(Single dt)" in notes

    print("PASS: Android .NET 10 LOH workaround covers server, client loop and main-menu rendering")


if __name__ == "__main__":
    main()
