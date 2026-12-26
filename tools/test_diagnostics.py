#!/usr/bin/env python3
"""Static regression checks for opt-in crash and shader diagnostics."""
from pathlib import Path

ROOT = Path(__file__).resolve().parent


def read(name):
    return (ROOT / name).read_text(encoding="utf-8")


def main():
    diagnostics = read("CarlDiagnostics.java")
    uploader = read("CarlGitHubLogUploader.java")
    menu = read("CarlMenuActivity.java")
    safe_shader = read("CarlShaderSafe.java")
    folder = read("patch_folder_menu.py")

    for token in (
        '"carl_debug"', '"enabled"', "collectPrevious", "latest-debug-report.txt",
        "client-main.log", "client-main.txt", "client-crash.log", "log.txt",
        "logcat", "shader", "glsl", "water", "compile", "link error",
        "carl_host_trace.txt",
        "FileOutputStream", ".last-collected", "latestFile",
        "context.getApplicationInfo().dataDir",
        "importLog", "exportShareFile", "prepareOpenGlDebugForRun",
        "restoreOpenGlDebug", "setOpenGlDebugArmed", "client-debug.txt",
        "glDebugMode", "JSONObject", "5L * 1024 * 1024", "adreno", "mali", "gllinkprogram", "cloud",
        "Android GLES/ANGLE", "Skipped Vintage Story glDebugMode",
    ):
        assert token in diagnostics, f"Missing diagnostic feature: {token}"

    assert "CarlDiagnostics.collectPrevious(this)" in menu
    assert "showDebugReportDialog()" in menu
    assert "CarlDiagnostics.enabled(this)" in menu
    assert "CarlDiagnostics.setEnabled(this, next)" in menu
    assert "ClipboardManager" in menu
    assert "Intent.ACTION_SEND" in menu
    assert "EXTRA_TEXT" in menu
    assert "EXTRA_STREAM" in menu
    assert "DocumentsContract.buildDocumentUri" in menu
    assert "ClipData.newUri" in menu
    assert "COPIAR LOG COMPLETO" in menu
    assert "COMPARTILHAR LOG COMPLETO" in menu
    assert "IMPORTAR client-main.log / .txt" in menu
    assert "DEBUG OPENGL INTERNO: BLOQUEADO NO ANDROID" in menu
    assert "client-debug.log, client-main.log e logcat" in menu
    assert "doc.put(\"glDebugMode\", true)" not in diagnostics
    assert "CarlDiagnostics.restoreOpenGlDebug(this)" in menu
    assert "CarlDiagnostics.prepareOpenGlDebugForRun(this)" in read("patch_shader_guard.py")
    assert "CarlDiagnostics.java" in folder
    assert 'getBoolean("shader_safe_mode", false)' in safe_shader
    assert "CarlShaderPatcher.install(gameDir)" in safe_shader
    assert "CarlShaderPatcher.remove(gameDir)" in safe_shader
    assert "patched " in safe_shader and "before the first OpenGL compile" in safe_shader
    assert ".carlbootstrap-shader-backup" in safe_shader
    assert "shadowMapQuality and ssaoQuality were not changed" in safe_shader
    assert "CarlDiagnostics.prepareOpenGlDebugForRun(this)" in read("patch_shader_guard.py")

    # Automatic upload uses a user-provided fine-grained token encrypted by Android Keystore
    # and only overwrites one path in the private repository.
    assert "autoUploadIfPending" in menu
    assert "uploadPendingShaderCapture" in uploader
    assert "hasPendingShaderCapture" in menu
    assert "Enviando também a captura de shaders pendente" in menu
    assert "uploadPendingShaderCapture(this" in menu
    assert "não contém arquivos GLSL/ESSL do LTW" in uploader
    assert "last_shader_capture_status" in uploader
    assert "CAPTURE_PENDING_DIR" in uploader
    assert 'API_ROOT + "/git/trees"' in uploader
    assert "https://api.github.com/graphql" in uploader
    assert "shader-captures/" in uploader
    assert "MAX_CAPTURE_BYTES" in uploader
    assert "armNextShaderCapture" in safe_shader
    assert "CARL_SHADER_CAPTURE_DIR" in safe_shader
    assert "CAPTURAR SHADERS REAIS" in menu
    assert "showGitHubTokenDialog" in menu
    assert "uploadLatestLogToGitHub" in menu
    assert "CarlGitHubLogUploader.java" in folder
    assert "github_pat_" in uploader
    assert "AndroidKeyStore" in uploader
    assert "AES/GCM/NoPadding" in uploader
    assert 'API_ROOT = "https://api.github.com/repos/" + OWNER + "/" + REPOSITORY' in uploader
    assert "private static final String API_ROOT" in uploader
    assert 'private static final String CONTENT_URL = API_ROOT + "/contents/" + REPORT_PATH' in uploader
    assert 'private static final String REPORT_PATH = "vintage-story-debug-log.txt"' in uploader
    assert 'private static final String BRANCH = "main"' in uploader
    assert "last_uploaded_sha256" in uploader
    assert "Authorization" in uploader and "Bearer " in uploader
    assert "Base64.NO_WRAP" in uploader
    assert "Contents: Read and write" in menu
    assert "Only select repositories > CARLBOOTSTRAP" in menu
    assert "GitHub recusou" in uploader
    assert "X-Accepted-GitHub-Permissions" in uploader
    assert "X-RateLimit-Remaining" in uploader
    assert "githubApiMessage" in uploader
    assert "emptyIfNull(acceptedPermissions)" in uploader
    assert "emptyIfNull(rateLimitRemaining)" in uploader
    assert "emptyIfNull(rateLimitReset)" in uploader
    assert "emptyIfNull(retryAfter)" in uploader
    assert "result.retryAfter != null" in uploader
    assert "Contents: Read and write e acesso ao repositório CARLBOOTSTRAP" in uploader
    assert '"/git/ref/heads/" + BRANCH' in uploader
    assert '"/git/commits/" + commitSha' in uploader
    assert '"/git/trees/" + treeSha' in uploader
    assert 'optJSONArray("tree")' in uploader
    assert 'REPORT_PATH.equals(entry.optString("path", ""))' in uploader
    assert 'request("GET", CONTENT_URL + "?ref=" + BRANCH' not in uploader
    assert "checkRepositoryAccess" not in uploader
    assert "Nada é enviado automaticamente." not in diagnostics
    print("PASS: crash diagnostics + private GitHub overwrite + encrypted token + upload deduplication")


if __name__ == "__main__":
    main()
