#!/usr/bin/env python3
"""Regression checks for Vintage Story's JSON5-compatible asset reader."""
from pathlib import Path

ROOT = Path(__file__).resolve().parent


def read(name):
    return (ROOT / name).read_text(encoding="utf-8")


def main():
    parser = read("CarlJson5.java")
    model = read("CarlPlayerModelView.java")
    profile = read("CarlPlayerProfile.java")
    folder = read("patch_folder_menu.py")

    for token in (
        "stripCommentsAndNormalizeStrings", "appendQuotedString",
        "normalizeBareTokens", "normalizeNumber", "remove", "trailing",
        "BigInteger", "BigDecimal", "NaN", "Infinity", "undefined",
        "comentário de bloco não terminado", "string não terminada",
        "parseObject", "parseArray",
    ):
        assert token.lower() in parser.lower(), f"JSON5 parser missing: {token}"

    assert "CarlJson5.parseObject(data)" in model
    assert "CarlJson5.parseObject(output.toByteArray())" in profile
    assert "CarlJson5.parseArray(output.toByteArray())" in profile
    assert 'json5_template = templates / "CarlJson5.java"' in folder
    assert 'java.parent / "CarlJson5.java"' in folder

    # The renderer must not allocate a new direct vertex buffer on each frame.
    draw = model[model.index("public void onDrawFrame"):model.index("private int ensureTexture")]
    assert "mesh.vertexBuffer" in draw
    assert "allocateDirect" not in draw
    assert "mesh.vertexCount" in draw

    print("PASS: JSON5 comments/keys/strings/numbers, profile JSON readers and cached model buffers")


if __name__ == "__main__":
    main()
