#!/usr/bin/env python3
"""Regression tests for the opt-in LTW GLSL/ESSL capture instrumentation."""
from pathlib import Path
from tempfile import TemporaryDirectory
import sys

from patch_ltw_shader_capture import patch_ltw, patch_upstream_app

ROOT = Path(__file__).resolve().parent


def write(path: Path, text: str) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(text, encoding="utf-8")


def main() -> None:
    with TemporaryDirectory() as temporary:
        root = Path(temporary)
        ltw = root / "ltw"
        upstream = root / "upstream"

        native = r'''
#include <GLES3/gl3.h>
#include <string.h>
#include "proc.h"
typedef struct {
    struct def_uval* first;
    struct def_uval* last;
} uval_list_t;
typedef struct {
    GLenum shader_type;
    const GLchar* source;
    uval_list_t uval_list;
} shader_info_t;

typedef struct {
    GLuint frag_shader;
    GLchar* colorbindings[MAX_DRAWBUFFERS];
    uval_list_t uval_list;
} program_info_t;
static void uval_list_add(uval_list_t* list, struct def_uval entry) {}
GLuint glCreateProgram(void) {
    if(!current_context) return 0;
    GLuint phys_program = es3_functions.glCreateProgram();
    if(phys_program == 0) return phys_program;
    program_info_t *prog_info = calloc(1, sizeof(program_info_t));
    if(prog_info == NULL) abort();
    unordered_map_put(current_context->program_map, (void*)phys_program, prog_info);
    return phys_program;
}
void glAttachShader( GLuint program, GLuint shader) {
    if(!current_context) return;
    es3_functions.glAttachShader(program, shader);
    program_info_t* program_info = unordered_map_get(current_context->program_map, (void*)program);
    shader_info_t* shader_info = unordered_map_get(current_context->shader_map, (void*)shader);
    if(program_info == NULL || shader_info == NULL) return;
    if(shader_info->shader_type == GL_FRAGMENT_SHADER) program_info->frag_shader = shader;
}
void glGetShaderiv(GLuint shader, GLuint pname, GLint* params) {
    (void)shader; (void)pname; (void)params;
}
static GLuint patch_fragdata_loc(program_info_t* program_info) {
    char* new_source = strdup("layout(location = 0) out vec4 fragColor;");
    GLuint patched_shader = es3_functions.glCreateShader(GL_FRAGMENT_SHADER);
    es3_functions.glShaderSource(patched_shader, 1, (const GLchar* const*)&new_source, NULL);
    es3_functions.glCompileShader(patched_shader);
    free(new_source);
    return patched_shader;
}
GLuint glCreateShader(GLenum shaderType) {
    if(!current_context) return 0;
    GLuint phys_shader = es3_functions.glCreateShader(shaderType);
    if(phys_shader == 0) return 0;
    shader_info_t* info_struct = calloc(1, sizeof(shader_info_t));
    if(info_struct == NULL) abort();
    info_struct->shader_type = shaderType;
    unordered_map_put(current_context->shader_map, (void*)phys_shader, info_struct);
    return phys_shader;
}
void glDeleteShader(GLuint shader) {
    shader_info_t * old_shaderinfo = unordered_map_remove(current_context->shader_map, (void*)shader);
    if(old_shaderinfo == NULL) return;
    if(old_shaderinfo->source != NULL) free((void*)old_shaderinfo->source);
    uval_list_free(&old_shaderinfo->uval_list);
    free(old_shaderinfo);
}
void glShaderSource(GLuint shader, GLsizei count, const GLchar *const*string, const GLint *length) {
    size_t target_length = 0;
#define SRC_LEN(x) length != NULL ? length[x] : strlen(string[x])
    for(GLsizei i = 0; i < count; i++) target_length += SRC_LEN(i);
    GLchar* target_string = malloc((target_length + 1) * sizeof(GLchar));
    size_t offset = 0;
    for(GLsizei i = 0; i < count; i++) {
        memcpy(&target_string[offset], string[i], SRC_LEN(i));
    }
    target_string[target_length] = 0;
#undef SRC_LEN
    GLchar* new_source = optimize_shader(target_string, shader_info->shader_type, 460, current_context->shader_version);
    if(new_source != NULL) {
        find_constant_uniforms(shader_info, new_source);
    }
    //printf("\n\n\nShader Result\n%s\n\n\n", new_source);
    if(shader_info->source != NULL) free((void*)shader_info->source);
    shader_info->source = new_source;
    es3_functions.glShaderSource(shader, 1, &shader_info->source, 0);
    free(target_string);
}
void glLinkProgram(GLuint program) {
    if(!current_context) return;
    program_info_t* program_info = unordered_map_get(current_context->program_map, (void*)program);
    if(program_info == NULL) {
        printf("LTWShdrWp: program info missing for program %u\n", program);
        es3_functions.glLinkProgram(program);
        return;
    }
    GLuint patched_frag_shader = patch_fragdata_loc(program_info);
    es3_functions.glLinkProgram(program);
    if(patched_frag_shader != 0) es3_functions.glDeleteShader(patched_frag_shader);
    uval_list_apply(&program_info->uval_list, program);
    return;
}
'''
        overrides = r'''
void glGetTexLevelParameteriv(GLenum target, GLint level, GLenum pname, GLint *params);
GLESOVERRIDE(glGetShaderiv)
'''
        write(ltw / "ltw/src/main/tinywrapper/shader_wrapper.c", native)
        write(ltw / "ltw/src/main/tinywrapper/es3_overrides.h", overrides)
        write(upstream / "app/build.gradle", """dependencies {
    implementation 'com.github.MojoLauncher:LTW:abd4672c6a'
    implementation fileTree(dir: 'libs', include: ['*.jar', '*.aar'])
}
""")

        patch_ltw(ltw)
        patch_upstream_app(upstream)

        instrumented = (ltw / "ltw/src/main/tinywrapper/shader_wrapper.c").read_text("utf-8")
        registered = (ltw / "ltw/src/main/tinywrapper/es3_overrides.h").read_text("utf-8")
        app_gradle = (upstream / "app/build.gradle").read_text("utf-8")
        for token in (
            "CARL_SHADER_CAPTURE_INSTRUMENTED",
            "CARL_SHADER_CAPTURE_DIR",
            "original_source",
            "driver-essl.glsl",
            "GL_COMPILE_STATUS",
            "glGetShaderInfoLog",
            "GL_LINK_STATUS",
            "glGetProgramInfoLog",
            "carl_capture_shader_compile",
            "carl_capture_program_link",
            "vert_shader",
            "fragment-patched",
        ):
            assert token in instrumented, f"Missing native capture feature: {token}"
        assert "void glCompileShader(GLuint shader)" in instrumented
        assert "GLESOVERRIDE(glCompileShader)" in registered
        assert "com.github.MojoLauncher:LTW" not in app_gradle
        assert "fileTree(dir: 'libs', include: ['*.jar', '*.aar'])" in app_gradle

        try:
            patch_ltw(ltw)
        except RuntimeError as error:
            assert "already applied" in str(error)
        else:
            raise AssertionError("Applying LTW capture patch twice must fail safely")

    safe = (ROOT / "CarlShaderSafe.java").read_text("utf-8")
    uploader = (ROOT / "CarlGitHubLogUploader.java").read_text("utf-8")
    menu = (ROOT / "CarlMenuActivity.java").read_text("utf-8")
    workflow = (ROOT.parent / ".github/workflows/android-arm64.yml").read_text("utf-8")
    assert "armNextShaderCapture" in safe
    assert "Os.setenv(\"CARL_SHADER_CAPTURE_DIR\"" in safe
    assert "CarlShaderPatcher.remove(gameDir)" in safe
    assert "GLSL_COMPAT bypassed for this run" in safe
    assert "uploadPendingShaderCapture" in uploader
    assert "não contém arquivos GLSL/ESSL do LTW" in uploader
    assert "totals[2]" in uploader
    assert "API_ROOT + \"/git/trees\"" in uploader
    assert "https://api.github.com/graphql" in uploader
    assert "shader-captures/" in uploader
    assert "CAPTURE_PENDING_DIR" in uploader
    assert "CAPTURAR SHADERS REAIS" in menu
    assert "ENVIAR CAPTURA DE SHADERS PENDENTE AO GITHUB" in menu
    assert "abd4672c6aadcbef7271148943f5d119c17a096b" in workflow
    assert "ndk;28.2.13676358" in workflow
    assert "ltw-release.aar" in workflow
    print("PASS: one-shot original-shader capture, LTW input/ESSL/compiler diagnostics and GitHub folder upload")


if __name__ == "__main__":
    main()
