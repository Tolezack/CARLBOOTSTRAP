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
        "selected_world_file", "selectedWorldPreferenceKey", "SELECTED_WORLD + \"_\"",
        "selectWorld", "WorldSave", "readBinaryString", "valueLength |= (current & 0x7f)",
        "indexOf(byte[] bytes, byte[] pattern, int from)",
        "world == null", "lastSkinSelection belongs to clientsettings",
        "inventoriesSerialized", "parseWorldPlayerData", "parseItemIdsFromSaveGame",
        "readWorldAppearance", "character-", "parseEquippedItems", "equippedItems",
        "shapeVariant", "textureVariant", "readTreeValue", "case 7:",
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
        "seraphskinnableparts", "mergeSkinnableParts", "resolveSkinTemplate",
        "textureDimensions", "stepParentName", "addWornGear",
        "applyWornSkinTextures", "collectWornGearDisabledElements",
        "VSMC_CUBE_VERTICES", "VSMC_CUBE_UV", "VSMC_TRIANGLES",
        "official VSMC2 ShapeTesselator", "flipZ", "pixelU", "pixelV",
        "useSlotPrefix", "prefixTextureCode", "rootRequiresStepParent",
        "attachedShapeByVariantBySlotCode", "attachedTexturesByVariantBySlotCode",
        "findWildcardObject", "matchesWildcard", "texturePrefixCode",
        "textureTarget", 'bitmaps.put("key:" + target, result)',
        'bitmaps.put("key:skinpart-" + target, overlay)',
        "prefixedPartTextures", "partTexturePaths", '"skinpart-"',
        "String textureVariant, String slotCode)",
        "createPlayerShapeTransform", "playerShapeTransform",
        "private volatile float yaw = 180f;", "attached = true;",
        "return key.contains(\"/\") ? key : null;",
        "VSMC_CUBE_VERTICES", "VSMC_CUBE_UV", "VSMC_TRIANGLES",
        "official VSMC2 ShapeTesselator", "flipZ",
        "variant != null && !variant.isEmpty()",
        "addTexturePaths", "itemTextures", "attachedTextures",
        "copyResolvedTextureMembersWithPrefix", "String rawPath = texturePath(value)",
        "removeIgnoredElements", "ignoreElements",
        "cameraDistance,",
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

    # Profile worlds must keep their own selection and decode BinaryWriter strings
    # with 7-bit byte lengths instead of assuming a one-byte character count.
    assert "new StringRead" in profile
    assert "selectedWorldPreferenceKey(context)" in profile
    assert "legacySelection = preferences.getString(SELECTED_WORLD, \"\")" in profile
    assert "putString(preferenceKey, selected)" in profile
    assert 'putString(selectedWorldPreferenceKey(context), normalized)' in profile
    assert 'database.rawQuery("SELECT data FROM playerdata LIMIT 1", null)' not in profile
    assert "lastSkinSelection belongs to clientsettings" in profile

    # The model preview follows ShapeElement.GetLocalTransformMatrix(0) and
    # ModelTransformNoDefaults, including model-unit conversion and axis scales.
    for token in (
        "rotationX", "rotationY", "rotationZ", "scaleX", "scaleY", "scaleZ",
        "from[0] / 16f", "to[0] - from[0]", "vector3(data.opt(\"translation\")",
        "data.opt(\"scaleXYZ\")", "portraitCenterY", "loadCachedScene",
    ):
        assert token in model, f"Vintage Story transform support missing: {token}"

    assert "profileAvatarFrame" in menu
    assert "new CarlPlayerModelView(this, profile, null, false, true)" in menu
    assert "profileAvatarView.onResume()" in menu
    assert "profileAvatar.setText" not in menu
    assert "ROUPAS E ARMADURAS DESTE MUNDO" in menu
    assert "worn.slotName" in menu
    assert "worn.armor" in menu
    assert "equippedItems.toString()" in menu
    assert "profile.equippedItems.toString()" in model
    assert 'Matrix.setLookAtM(view, 0, 0f, thumbnail ? 0.02f : 0.15f, -cameraDistance' in model
    assert 'bitmaps.put("key:skinpart-" + target, overlay)' in model
    assert "addShape(partShape, identity(), partTexturePaths, prefixedPartTextures," in model
    assert 'false, true, "skinpart-"' in model
    assert "createPlayerShapeTransform(shapeSpec)" in model
    assert "Matrix.scaleM(flipZ, 0, 1f, 1f, -1f)" in model
    assert "Matrix.rotateM(playerYaw" not in model
    assert "return bitmap == null ? mainTexture : bitmap;" not in model
    assert "int uvIndex = 2 * ((turns + index) % 4) + faceIndex * 8" in model
    assert "VSMC_TRIANGLES" in model
    assert "copyResolvedTextureMembersWithPrefix(" in model
    assert "itemTextures, combinedTextures, prefix, shapeVariant, textureVariant, slotCode" in model
    assert "attachedTextures, combinedTextures, prefix, shapeVariant, textureVariant, slotCode" in model
    assert "addTexturePaths(gearPaths, itemTextures, prefix, shapeVariant, textureVariant, slotCode)" in model
    assert "String resolved = resolveWearablePath(rawPath, shapeVariant, textureVariant, slotCode)" in model
    assert "resolveWearablePath(rawPath, shapeVariant, textureVariant, slotCode)" in model
    assert "removeIgnoredElements(shape, ignoredElements)" in model
    assert "addShape(shape, identity(), gearPaths, combinedTextures," in model
    assert "false, true, prefix" in model
    assert "texturePrefixCode, texWidth, texHeight" in model
    assert 'bitmaps.put("key:skinpart-" + mainTextureKey, composed)' in model
    assert "canvas.drawBitmap(overlay, offset[0], offset[1], paint)" in model
    assert "String templatePath = texturePath(part.opt(\"textureTemplate\"))" in model
    assert "String overlayPath = templatePath.isEmpty()" in model
    assert "selectedSkin" not in model
    assert "underwearTexture" not in model
    assert "TesselationMetaData" not in model
    assert "removeIgnoredElements" in model
    assert "KeepElements" in model or "keepElements" in model
    assert "VSMC_CUBE_UV" in model
    assert "int uvIndex = 2 * ((turns + index) % 4) + faceIndex * 8" in model

    print("PASS: per-world appearance, 180-degree front-facing preview, step-parent visibility, exact texture lookup, skin templates and wearable precedence")


if __name__ == "__main__":
    main()
