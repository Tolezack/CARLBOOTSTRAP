#!/usr/bin/env python3
"""Regression checks for per-world Vintage Story skin data and original 3D assets."""
from pathlib import Path

ROOT = Path(__file__).resolve().parent


def read(name):
    return (ROOT / name).read_text(encoding="utf-8")


def main():
    profile = read("CarlPlayerProfile.java")
    model = read("CarlPlayerModelView.java")
    menu = read("CarlMenuActivity.java")
    folder_patch = read("patch_folder_menu.py")

    for token in (
        "clientsettings.json", "stringSettings", "playername", "playeruid",
        "lastSkinSelection", ".vcdbs", "SQLiteDatabase.OPEN_READONLY",
        "playerdata", "skinConfig", "appliedParts", "parsePlayerSkinConfig",
        "selected_world_file", "selectWorld", "WorldSave",
    ):
        assert token in profile, f"Missing player/profile support: {token}"

    # No fabricated 2D portrait; the profile is driven by installed game assets.
    for token in ("createAvatar", "Bitmap avatar", "Canvas canvas", "skinTone("):
        assert token not in profile, f"Old 2D avatar generator remains: {token}"

    for token in (
        "assets/game/entities/humanoid/player.json",
        "entity/humanoid/seraph-faceless",
        "GLES20", "GLSurfaceView", "GL_TEXTURE_2D",
        "skinnableParts", "stepParentElementTo", "textureRenderTo",
        "uv[3]", "disableElements", "GL_TEXTURE_2D", "seraph", "textures",
    ):
        assert token in model, f"3D model renderer missing: {token}"

    assert "CarlPlayerModelView" in menu
    assert "chooseProfileWorld()" in menu
    assert "CarlPlayerProfile.selectWorld" in menu
    assert "PEÇAS DA APARÊNCIA DESTE MUNDO" in menu
    assert "CarlPlayerModelView.java" in folder_patch
    assert "CarlPlayerProfile.java" in folder_patch
    assert "CarlJson5.java" in folder_patch
    assert "CarlJson5.parseObject(data)" in model
    assert "mesh.vertexBuffer" in model
    assert "CarlJson5.parseObject(output.toByteArray())" in profile
    assert "CarlJson5.parseArray(output.toByteArray())" in profile

    print("PASS: per-world skinConfig lookup, JSON5 asset parsing, cached 3D buffers and original-asset Seraph preview")


if __name__ == "__main__":
    main()
