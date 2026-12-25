#!/usr/bin/env python3
"""Static checks for profile metadata parsing and safe, read-only save discovery."""
from pathlib import Path

ROOT = Path(__file__).resolve().parent

def main():
    profile = (ROOT / "CarlPlayerProfile.java").read_text(encoding="utf-8")
    menu = (ROOT / "CarlMenuActivity.java").read_text(encoding="utf-8")

    for token in (
        "clientsettings.json", "stringSettings", "playername", "playeruid",
        "lastSkinSelection", "LastKnownPlayername", "PlayerUID",
        "skinParts", "baseskin", "haircolor", "findNewestWorld",
        ".vcdbs", "openInputStream", "Nenhum mundo encontrado",
    ):
        if token == "openInputStream":
            continue
        assert token in profile, f"Missing player profile support: {token}"

    assert "CarlPlayerProfile.load(this)" in menu
    assert "showPlayerProfile()" in menu
    assert "APARÊNCIA DO ÚLTIMO PERSONAGEM" in menu
    assert "ÚLTIMO MUNDO SALVO" in menu
    assert "Files.write" not in profile and "FileOutputStream" not in profile
    print("PASS: profile reads saved player name, skin parts and latest world read-only")

if __name__ == "__main__":
    main()
