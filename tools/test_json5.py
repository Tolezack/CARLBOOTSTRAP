#!/usr/bin/env python3
"""Runtime regression checks for Vintage Story's JSON dialect normalizer."""
import base64
import json
import subprocess
import tempfile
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
        "normalizeBareTokens", "normalizeNumber", "BigInteger", "BigDecimal",
        "NaN", "Infinity", "comentário de bloco não terminado",
        "string não terminada", "parseObject", "parseArray",
    ):
        assert token.lower() in parser.lower(), f"VS JSON parser missing: {token}"

    assert "CarlJson5.parseObject(data)" in model
    assert "CarlJson5.parseObject(output.toByteArray())" in profile
    assert "CarlJson5.parseArray(output.toByteArray())" in profile
    assert 'json5_template = templates / "CarlJson5.java"' in folder
    assert 'java.parent / "CarlJson5.java"' in folder

    # Compile and execute the production Java parser with tiny org.json stubs.
    # This tests the actual normalizer without requiring an Android emulator.
    with tempfile.TemporaryDirectory(prefix="carl-json5-test-") as temporary:
        temp = Path(temporary)
        classes = temp / "classes"
        classes.mkdir()
        org = temp / "org" / "json"
        package = temp / "git" / "artdeell" / "dnbootstrap"
        org.mkdir(parents=True)
        package.mkdir(parents=True)

        (org / "JSONException.java").write_text(
            "package org.json; public class JSONException extends Exception {"
            " public JSONException(String message) { super(message); } }",
            encoding="utf-8",
        )
        (org / "JSONObject.java").write_text(
            "package org.json; public class JSONObject {"
            " public static String lastInput;"
            " public JSONObject(String input) throws JSONException { lastInput=input; } }",
            encoding="utf-8",
        )
        (org / "JSONArray.java").write_text(
            "package org.json; public class JSONArray {"
            " public static String lastInput;"
            " public JSONArray(String input) throws JSONException { lastInput=input; } }",
            encoding="utf-8",
        )

        harness = r"""
package git.artdeell.dnbootstrap;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.json.JSONObject;
import org.json.JSONArray;

public final class CarlJson5RuntimeTest {
    public static void main(String[] args) throws Exception {
        String object = "{\n"
            + "  // line comment\n"
            + "  exampleNull: null,\n"
            + "  quote: 'Seraph says \"hello\"',\n"
            + "  apostrophe: 'It\\'s valid',\n"
            + "  hex: 0x10,\n"
            + "  negativeHex: -0x10,\n"
            + "  negativeInfinity: -Infinity,\n"
            + "  notANumber: NaN,\n"
            + "  values: [1, 'two', true,],\n"
            + "  /* block comment with a line break\n"
            + "     retained by the normalizer */\n"
            + "  nested: { $leadingDollar: 'ok', },\n"
            + "}";
        CarlJson5.parseObject(object.getBytes(StandardCharsets.UTF_8));
        System.out.println(Base64.getEncoder().encodeToString(
            JSONObject.lastInput.getBytes(StandardCharsets.UTF_8)));

        String array = "[1, 'two', true,]";
        CarlJson5.parseArray(array.getBytes(StandardCharsets.UTF_8));
        System.out.println(Base64.getEncoder().encodeToString(
            JSONArray.lastInput.getBytes(StandardCharsets.UTF_8)));

        try {
            CarlJson5.parseObject("{value: 'bad\\x41'}".getBytes(StandardCharsets.UTF_8));
            throw new AssertionError("Vintage Story-invalid \\x escape was accepted");
        } catch (IllegalArgumentException expected) {
            if (!expected.getMessage().contains("escape não suportado")) throw expected;
        }
    }
}
"""
        harness_file = package / "CarlJson5RuntimeTest.java"
        harness_file.write_text(harness, encoding="utf-8")

        sources = [
            str(org / "JSONException.java"),
            str(org / "JSONObject.java"),
            str(org / "JSONArray.java"),
            str(ROOT / "CarlJson5.java"),
            str(harness_file),
        ]
        subprocess.run(
            ["javac", "-encoding", "UTF-8", "-d", str(classes), *sources],
            check=True,
            capture_output=True,
            text=True,
        )
        executed = subprocess.run(
            ["java", "-cp", str(classes), "git.artdeell.dnbootstrap.CarlJson5RuntimeTest"],
            check=True,
            capture_output=True,
            text=True,
        )

        outputs = executed.stdout.strip().splitlines()
        assert len(outputs) == 2, f"unexpected parser test output: {executed.stdout!r}"
        normalized_object = base64.b64decode(outputs[0]).decode("utf-8")
        normalized_array = base64.b64decode(outputs[1]).decode("utf-8")
        parsed_object = json.loads(normalized_object)
        parsed_array = json.loads(normalized_array)

        assert parsed_object["quote"] == 'Seraph says "hello"'
        assert parsed_object["apostrophe"] == "It's valid"
        assert parsed_object["hex"] == 16
        assert parsed_object["negativeHex"] == -16
        assert parsed_object["negativeInfinity"] is None
        assert parsed_object["notANumber"] is None
        assert parsed_object["values"] == [1, "two", True]
        assert parsed_object["nested"]["$leadingDollar"] == "ok"
        assert parsed_array == [1, "two", True]

    # The renderer must not allocate a new direct vertex buffer on each frame.
    draw = model[model.index("public void onDrawFrame"):model.index("private int ensureTexture")]
    assert "mesh.vertexBuffer" in draw
    assert "allocateDirect" not in draw
    assert "mesh.vertexCount" in draw

    print("PASS: Vintage Story comments, single-quoted strings, escaped quotes, keys, numbers and trailing commas")


if __name__ == "__main__":
    main()
