#!/usr/bin/env python3
"""Add opt-in, one-session GLSL/ESSL and real compile/link capture to the pinned LTW source."""
from pathlib import Path
import argparse


def replace_once(text: str, old: str, new: str, label: str) -> str:
    count = text.count(old)
    if count != 1:
        raise RuntimeError(f"{label}: expected one source anchor, found {count}")
    return text.replace(old, new, 1)


def patch_ltw(root: Path) -> None:
    native = root / "ltw/src/main/tinywrapper/shader_wrapper.c"
    overrides = root / "ltw/src/main/tinywrapper/es3_overrides.h"
    if not native.is_file() or not overrides.is_file():
        raise RuntimeError("LTW source layout changed; shader_wrapper.c/es3_overrides.h missing")

    source = native.read_text(encoding="utf-8")
    header = overrides.read_text(encoding="utf-8")
    if "CARL_SHADER_CAPTURE_INSTRUMENTED" in source or "GLESOVERRIDE(glCompileShader)" in header:
        raise RuntimeError("LTW shader capture patch was already applied")

    source = replace_once(
        source,
        '#include <GLES3/gl3.h>\n#include <string.h>\n',
        '#include <GLES3/gl3.h>\n#include <stdio.h>\n#include <stdlib.h>\n#include <string.h>\n',
        "native standard-library includes",
    )

    source = replace_once(
        source,
        '''typedef struct {
    GLenum shader_type;
    const GLchar* source;
    uval_list_t uval_list;
} shader_info_t;

typedef struct {
    GLuint frag_shader;
    GLchar* colorbindings[MAX_DRAWBUFFERS];
    uval_list_t uval_list;
} program_info_t;
''',
        '''typedef struct {
    GLenum shader_type;
    const GLchar* source;          // LTW-converted ESSL sent to GLES
    GLchar* original_source;       // GLSL received from the game after its preprocessing
    unsigned int capture_index;
    uval_list_t uval_list;
} shader_info_t;

typedef struct {
    GLuint vert_shader;
    GLuint frag_shader;
    unsigned int capture_index;
    GLchar* colorbindings[MAX_DRAWBUFFERS];
    uval_list_t uval_list;
} program_info_t;

/* CARL_SHADER_CAPTURE_INSTRUMENTED
 * Enable only when CARL_SHADER_CAPTURE_DIR is set by CARLBOOTSTRAP for one run.
 * Captures the expanded game source, converted ESSL, and the real GLES compile/link logs.
 * The driver does not expose a portable GPU machine-code binary.
 */
static unsigned int carl_shader_capture_sequence;
static unsigned int carl_program_capture_sequence;

static const char* carl_capture_directory(void) {
    const char* directory = getenv("CARL_SHADER_CAPTURE_DIR");
    return directory != NULL && directory[0] != '\\0' ? directory : NULL;
}

static const char* carl_shader_stage_name(GLenum shader_type) {
    if (shader_type == GL_VERTEX_SHADER) return "vertex";
    if (shader_type == GL_FRAGMENT_SHADER) return "fragment";
    if (shader_type == GL_COMPUTE_SHADER) return "compute";
    return "unknown";
}

static void carl_capture_write_file(const char* filename, const char* data, size_t length) {
    const char* directory = carl_capture_directory();
    if (directory == NULL || filename == NULL || data == NULL) return;

    char path[4096];
    int count = snprintf(path, sizeof(path), "%s/%s", directory, filename);
    if (count <= 0 || (size_t)count >= sizeof(path)) return;

    FILE* file = fopen(path, "wb");
    if (file == NULL) return;
    if (length > 0) fwrite(data, 1, length, file);
    fclose(file);
}

static void carl_capture_shader_sources(GLuint shader, const shader_info_t* info,
                                        const GLchar* original, const GLchar* converted) {
    if (info == NULL || carl_capture_directory() == NULL) return;

    char filename[192];
    const char* stage = carl_shader_stage_name(info->shader_type);
    if (original != NULL) {
        snprintf(filename, sizeof(filename), "shader_%06u_id_%u_%s.input.glsl",
                 info->capture_index, shader, stage);
        carl_capture_write_file(filename, original, strlen(original));
    }
    if (converted != NULL) {
        snprintf(filename, sizeof(filename), "shader_%06u_id_%u_%s.driver-essl.glsl",
                 info->capture_index, shader, stage);
        carl_capture_write_file(filename, converted, strlen(converted));
    }
}

static void carl_capture_shader_compile_info(GLuint shader, const char* filename,
                                             const char* description) {
    if (carl_capture_directory() == NULL || filename == NULL) return;

    GLint status = GL_FALSE;
    GLint log_length = 0;
    es3_functions.glGetShaderiv(shader, GL_COMPILE_STATUS, &status);
    es3_functions.glGetShaderiv(shader, GL_INFO_LOG_LENGTH, &log_length);
    if (log_length < 0) log_length = 0;
    if (log_length > 262144) log_length = 262144;

    GLchar* log = calloc((size_t)log_length + 1, sizeof(GLchar));
    if (log == NULL) return;
    if (log_length > 1) {
        es3_functions.glGetShaderInfoLog(shader, log_length, NULL, log);
    }

    char report[320];
    int report_length = snprintf(report, sizeof(report),
            "description=%s\\nshader_id=%u\\ncompile_status=%s (%d)\\ninfo_log_length=%d\\n\\n",
            description != NULL ? description : "shader",
            shader, status == GL_TRUE ? "SUCCESS" : "FAILED",
            status, log_length);
    FILE* file = NULL;
    char path[4096];
    const char* directory = carl_capture_directory();
    if (report_length > 0 && (size_t)report_length < sizeof(report) &&
        snprintf(path, sizeof(path), "%s/%s", directory, filename) > 0) {
        file = fopen(path, "wb");
    }
    if (file != NULL) {
        fwrite(report, 1, (size_t)report_length, file);
        if (log[0] != '\\0') fwrite(log, 1, strlen(log), file);
        fclose(file);
    }
    free(log);
}

static void carl_capture_shader_compile(GLuint shader, const shader_info_t* info) {
    if (info == NULL || carl_capture_directory() == NULL) return;
    char filename[192];
    snprintf(filename, sizeof(filename), "shader_%06u_id_%u_%s.compile.txt",
             info->capture_index, shader, carl_shader_stage_name(info->shader_type));
    carl_capture_shader_compile_info(shader, filename, carl_shader_stage_name(info->shader_type));
}

static void carl_capture_program_link(GLuint program, const program_info_t* info,
                                      GLuint patched_fragment_shader) {
    if (carl_capture_directory() == NULL) return;

    GLint status = GL_FALSE;
    GLint log_length = 0;
    es3_functions.glGetProgramiv(program, GL_LINK_STATUS, &status);
    es3_functions.glGetProgramiv(program, GL_INFO_LOG_LENGTH, &log_length);
    if (log_length < 0) log_length = 0;
    if (log_length > 262144) log_length = 262144;

    GLchar* log = calloc((size_t)log_length + 1, sizeof(GLchar));
    if (log == NULL) return;
    if (log_length > 1) es3_functions.glGetProgramInfoLog(program, log_length, NULL, log);

    unsigned int index = info != NULL ? info->capture_index : 0;
    GLuint vertex_shader = info != NULL ? info->vert_shader : 0;
    GLuint fragment_shader = patched_fragment_shader != 0 ? patched_fragment_shader
            : (info != NULL ? info->frag_shader : 0);
    char report[384];
    int report_length = snprintf(report, sizeof(report),
            "program_id=%u\\nprogram_capture_index=%u\\nvertex_shader_id=%u\\n"
            "fragment_shader_id=%u\\nlink_status=%s (%d)\\ninfo_log_length=%d\\n\\n",
            program, index, vertex_shader, fragment_shader,
            status == GL_TRUE ? "SUCCESS" : "FAILED", status, log_length);

    char filename[192];
    char path[4096];
    const char* directory = carl_capture_directory();
    snprintf(filename, sizeof(filename), "program_%06u_id_%u.link.txt", index, program);
    int path_length = snprintf(path, sizeof(path), "%s/%s", directory, filename);
    if (report_length > 0 && (size_t)report_length < sizeof(report) &&
        path_length > 0 && (size_t)path_length < sizeof(path)) {
        FILE* file = fopen(path, "wb");
        if (file != NULL) {
            fwrite(report, 1, (size_t)report_length, file);
            if (log[0] != '\\0') fwrite(log, 1, strlen(log), file);
            fclose(file);
        }
    }
    free(log);
}
''',
        "shader/program structures and capture helpers",
    )

    source = replace_once(
        source,
        '    unordered_map_put(current_context->program_map, (void*)phys_program, prog_info);\n',
        '    prog_info->capture_index = ++carl_program_capture_sequence;\n'
        '    unordered_map_put(current_context->program_map, (void*)phys_program, prog_info);\n',
        "program capture index",
    )

    source = replace_once(
        source,
        '    if(shader_info->shader_type == GL_FRAGMENT_SHADER) program_info->frag_shader = shader;\n',
        '    if(shader_info->shader_type == GL_FRAGMENT_SHADER) program_info->frag_shader = shader;\n'
        '    else if(shader_info->shader_type == GL_VERTEX_SHADER) program_info->vert_shader = shader;\n',
        "attached vertex shader tracking",
    )

    source = replace_once(
        source,
        '    es3_functions.glCompileShader(patched_shader);\n    free(new_source);\n',
        '''    char patched_source_name[192];
    char patched_compile_name[192];
    snprintf(patched_source_name, sizeof(patched_source_name),
             "program_%06u_id_%u_fragment-patched.driver-essl.glsl",
             program_info->capture_index, program_info->frag_shader);
    snprintf(patched_compile_name, sizeof(patched_compile_name),
             "program_%06u_id_%u_fragment-patched.compile.txt",
             program_info->capture_index, program_info->frag_shader);
    carl_capture_write_file(patched_source_name, new_source, strlen(new_source));
    es3_functions.glCompileShader(patched_shader);
    carl_capture_shader_compile_info(patched_shader, patched_compile_name,
                                     "fragment shader with LTW fragment-output locations");
    free(new_source);
''',
        "late fragment-output shader capture",
    )

    source = replace_once(
        source,
        '    info_struct->shader_type = shaderType;\n    unordered_map_put(current_context->shader_map, (void*)phys_shader, info_struct);\n',
        '    info_struct->shader_type = shaderType;\n'
        '    info_struct->capture_index = ++carl_shader_capture_sequence;\n'
        '    unordered_map_put(current_context->shader_map, (void*)phys_shader, info_struct);\n',
        "shader capture index",
    )

    source = replace_once(
        source,
        '    if(old_shaderinfo->source != NULL) free((void*)old_shaderinfo->source);\n',
        '    if(old_shaderinfo->source != NULL) free((void*)old_shaderinfo->source);\n'
        '    if(old_shaderinfo->original_source != NULL) free((void*)old_shaderinfo->original_source);\n',
        "original source cleanup",
    )

    old_shader_source = '''    GLchar* new_source = optimize_shader(target_string, shader_info->shader_type, 460, current_context->shader_version);
    if(new_source != NULL) {
        find_constant_uniforms(shader_info, new_source);
    }
    //printf("\\n\\n\\nShader Result\\n%s\\n\\n\\n", new_source);
    if(shader_info->source != NULL) free((void*)shader_info->source);
    shader_info->source = new_source;
    es3_functions.glShaderSource(shader, 1, &shader_info->source, 0);
    free(target_string);
'''
    new_shader_source = '''    GLchar* new_source = optimize_shader(target_string, shader_info->shader_type, 460, current_context->shader_version);
    if(new_source != NULL) {
        find_constant_uniforms(shader_info, new_source);
    }
    carl_capture_shader_sources(shader, shader_info, target_string, new_source);
    if(shader_info->original_source != NULL) free((void*)shader_info->original_source);
    shader_info->original_source = target_string;
    if(shader_info->source != NULL) free((void*)shader_info->source);
    shader_info->source = new_source;
    if(new_source == NULL) {
        char failure_name[192];
        snprintf(failure_name, sizeof(failure_name), "shader_%06u_id_%u_conversion.txt",
                 shader_info->capture_index, shader);
        carl_capture_write_file(failure_name,
                "LTW optimize_shader returned NULL; converted source was not sent to GLES.\\n",
                strlen("LTW optimize_shader returned NULL; converted source was not sent to GLES.\\n"));
        return;
    }
    es3_functions.glShaderSource(shader, 1, &shader_info->source, 0);
'''
    source = replace_once(source, old_shader_source, new_shader_source, "capture source before ESSL conversion")

    source = replace_once(
        source,
        'void glGetShaderiv(GLuint shader, GLuint pname, GLint* params) {\n',
        '''void glCompileShader(GLuint shader) {
    if(!current_context) return;
    es3_functions.glCompileShader(shader);
    shader_info_t* info = unordered_map_get(current_context->shader_map, (void*)shader);
    carl_capture_shader_compile(shader, info);
}

void glGetShaderiv(GLuint shader, GLuint pname, GLint* params) {
''',
        "real compile wrapper",
    )

    source = replace_once(
        source,
        '    info_struct->shader_type = shaderType;\n',
        '    info_struct->shader_type = shaderType;\n',
        "check shader struct anchor",
    ) if False else source

    # Capture the real program link result after LTW has applied its fragment-output rewrite.
    source = replace_once(
        source,
        '''    if(program_info == NULL) {
        printf("LTWShdrWp: program info missing for program %u\\n", program);
        es3_functions.glLinkProgram(program);
        return;
    }
''',
        '''    if(program_info == NULL) {
        printf("LTWShdrWp: program info missing for program %u\\n", program);
        es3_functions.glLinkProgram(program);
        carl_capture_program_link(program, NULL, 0);
        return;
    }
''',
        "program link fallback result capture",
    )
    source = replace_once(
        source,
        '    es3_functions.glLinkProgram(program);\n    if(patched_frag_shader != 0) es3_functions.glDeleteShader(patched_frag_shader);\n',
        '    es3_functions.glLinkProgram(program);\n'
        '    carl_capture_program_link(program, program_info, patched_frag_shader);\n'
        '    if(patched_frag_shader != 0) es3_functions.glDeleteShader(patched_frag_shader);\n',
        "program link status capture",
    )

    header = replace_once(
        header,
        'void glGetTexLevelParameteriv(GLenum target, GLint level, GLenum pname, GLint *params);\n',
        'void glGetTexLevelParameteriv(GLenum target, GLint level, GLenum pname, GLint *params);\n'
        'void glCompileShader(GLuint shader);\n',
        "compile wrapper declaration",
    )
    header = replace_once(
        header,
        'GLESOVERRIDE(glGetShaderiv)\n',
        'GLESOVERRIDE(glGetShaderiv)\nGLESOVERRIDE(glCompileShader)\n',
        "compile wrapper registration",
    )

    native.write_text(source, encoding="utf-8")
    overrides.write_text(header, encoding="utf-8")


def patch_upstream_app(root: Path) -> None:
    build = root / "app/build.gradle"
    if not build.is_file():
        raise RuntimeError(f"Upstream app Gradle file missing: {build}")
    text = build.read_text(encoding="utf-8")
    remote = "    implementation 'com.github.MojoLauncher:LTW:abd4672c6a'\n"
    if remote not in text:
        raise RuntimeError("Expected pinned upstream LTW dependency was not found exactly")
    text = text.replace(remote, "", 1)
    file_tree = "    implementation fileTree(dir: 'libs', include: ['*.jar', '*.aar'])"
    if text.count(file_tree) != 1:
        raise RuntimeError("Local AAR fileTree dependency missing or ambiguous")
    build.write_text(text, encoding="utf-8")


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("ltw_dir", type=Path)
    parser.add_argument("upstream_dir", type=Path)
    args = parser.parse_args()
    patch_ltw(args.ltw_dir.resolve())
    patch_upstream_app(args.upstream_dir.resolve())
    print("LTW: one-session GLSL/ESSL source + true GLES compile/link logging enabled.")
    print("CARLBOOTSTRAP: remote LTW dependency replaced by the locally built instrumented AAR.")


if __name__ == "__main__":
    main()
