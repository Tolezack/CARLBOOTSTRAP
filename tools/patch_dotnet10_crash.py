#!/usr/bin/env python3
"""CARLBOOTSTRAP: use hostfxr's app-host APIs for .NET 10, keep .NET 8 path.

This is a patch applied after the other source patches. It does not include a
.NET runtime or the commercial Vintage Story assets. Runtime execution still
needs testing on a real Android device.
"""
from pathlib import Path
import argparse


def once(p: Path, a: str, b: str) -> None:
    data = p.read_text(encoding='utf8')
    count = data.count(a)
    if count != 1:
        raise RuntimeError(f'{p}: expected one anchor, found {count}: {a[:120]!r}')
    p.write_text(data.replace(a, b, 1), encoding='utf8')


def patch(root: Path) -> None:
    source = root/'app/src/main'
    native = source/'cpp/dnbootstrap.c'
    java = source/'java/git/artdeell/dnbootstrap'
    main = java/'MainActivity.java'
    starter = java/'DotnetStarter.java'
    manifest = source/'AndroidManifest.xml'
    runtime = java/'CarlRuntimeSupport.java'
    for path in (native, main, starter, manifest, runtime):
        if not path.is_file():
            raise RuntimeError(f'Missing source: {path}')

    c = native.read_text('utf8')
    if '#include <stdint.h>' not in c:
        c = c.replace('#include <stdbool.h>', '#include <stdbool.h>\n#include <stdint.h>', 1)
    start = c.index('static void dnb_run_v2(')
    end = c.index('__attribute((used)) void dnb_main(', start)
    previous = c[start:end]
    assert 'hostfxr_main_startupinfo' in previous, 'Unexpected upstream host structure'
    replacement = r'''/* Modern native hosting for framework-dependent .NET 10 apps.
 * hostfxr_initialize_for_dotnet_command_line parses the *real* game DLL,
 * Vintagestory.runtimeconfig.json and Vintagestory.deps.json. The legacy
 * hostfxr_main_startupinfo path stays reserved for the original .NET 8.
 */
struct carl_hostfxr_params {
    size_t size;
    const char *host_path;
    const char *dotnet_root;
};
typedef int32_t (*carl_hostfxr_init_fn)(int, const char **,
                                        const struct carl_hostfxr_params *, void **);
typedef int32_t (*carl_hostfxr_run_fn)(const void *);
typedef int32_t (*carl_hostfxr_close_fn)(const void *);
typedef void (*carl_hostfxr_error_fn)(const char *);
typedef carl_hostfxr_error_fn (*carl_hostfxr_set_error_fn)(carl_hostfxr_error_fn);

static void carl_host_error(const char *message) {
    if (message) LOGE("hostfxr: %s", message);
}

static int32_t dnb_run_carl(void *hostfxr_ptr, const char *dotnetRoot,
                            const char *vsDir) {
    char hostPath[PATH_MAX];
    char appPath[PATH_MAX];
    if (snprintf(hostPath, sizeof(hostPath), "%s/dotnet", dotnetRoot)
            >= (int)sizeof(hostPath) ||
        snprintf(appPath, sizeof(appPath), "%s/Vintagestory.dll", vsDir)
            >= (int)sizeof(appPath)) {
        LOGE("CARLBOOTSTRAP: game path is too long");
        return 110;
    }
    if (access(appPath, R_OK) != 0) {
        LOGE("CARLBOOTSTRAP: Vintagestory.dll not found: %s", appPath);
        return 111;
    }
    pthread_setname_np(pthread_self(), "dnb main thread");
    setenv("LIBGL_EGL", "libEGL_angle.so", 1);

    carl_hostfxr_set_error_fn set_error = (carl_hostfxr_set_error_fn)
        dlsym(hostfxr_ptr, "hostfxr_set_error_writer");
    if (set_error) set_error(carl_host_error);

    /* Keep the known .NET 8 startup behavior unchanged. */
    if (strstr(dotnetRoot, "dotnet-runtime10") == NULL) {
        hostfxr_main_startupinfo_fn start = (hostfxr_main_startupinfo_fn)
            dlsym(hostfxr_ptr, "hostfxr_main_startupinfo");
        if (!start) {
            LOGE("CARLBOOTSTRAP: legacy hostfxr_main_startupinfo not available");
            return 112;
        }
        char legacyAppPath[PATH_MAX];
        if (snprintf(legacyAppPath, sizeof(legacyAppPath),
                     "%s/dotnet.dll", dotnetRoot) >= (int)sizeof(legacyAppPath))
            return 113;
        const char *args[] = {hostPath, "Vintagestory.dll"};
        LOGI("CARLBOOTSTRAP: starting legacy .NET host: %s", appPath);
        int32_t rc = start(2, args, hostPath, dotnetRoot, legacyAppPath);
        LOGI("CARLBOOTSTRAP: legacy host exited: 0x%x", (unsigned)rc);
        return rc;
    }

    /* Do NOT claim dotnet.dll is the app: it does not exist in the runtime tar. */
    carl_hostfxr_init_fn initialize = (carl_hostfxr_init_fn)
        dlsym(hostfxr_ptr, "hostfxr_initialize_for_dotnet_command_line");
    carl_hostfxr_run_fn run = (carl_hostfxr_run_fn)
        dlsym(hostfxr_ptr, "hostfxr_run_app");
    carl_hostfxr_close_fn close_host = (carl_hostfxr_close_fn)
        dlsym(hostfxr_ptr, "hostfxr_close");
    if (!initialize || !run || !close_host) {
        LOGE("CARLBOOTSTRAP: .NET 10 hostfxr APIs missing (initialize/run/close)");
        return 114;
    }
    const char *args[] = {appPath};
    const struct carl_hostfxr_params params = {
        sizeof(struct carl_hostfxr_params), hostPath, dotnetRoot
    };
    void *context = NULL;
    LOGI("CARLBOOTSTRAP: initializing .NET 10 for real app: %s", appPath);
    int32_t rc = initialize(1, args, &params, &context);
    if (rc < 0 || context == NULL) {
        LOGE("CARLBOOTSTRAP: hostfxr init failed: 0x%x", (unsigned)rc);
        if (context) close_host(context);
        return rc < 0 ? rc : 115;
    }
    LOGI("CARLBOOTSTRAP: .NET 10 host initialized, entering managed game");
    rc = run(context);
    LOGI("CARLBOOTSTRAP: managed game exited: 0x%x", (unsigned)rc);
    close_host(context);
    return rc;
}

'''
    c = c[:start] + replacement + c[end:]
    jstart = c.index('JNIEXPORT void JNICALL\nJava_git_artdeell_dnbootstrap_MainActivity_runDotnet(')
    # Last function of this upstream source file; patch its full tail.
    c = c[:jstart] + r'''JNIEXPORT jint JNICALL
Java_git_artdeell_dnbootstrap_MainActivity_runDotnet(JNIEnv *env, jclass clazz,
                                                       jstring dotnetRoot, jstring vsDir) {
    (void)clazz;
    init_logger();
    if (!dotnetRoot || !vsDir) {
        LOGE("CARLBOOTSTRAP: missing runtime or game directory");
        return 121;
    }
    const char *root = (*env)->GetStringUTFChars(env, dotnetRoot, NULL);
    if (!root) return 122;
    const char *game = (*env)->GetStringUTFChars(env, vsDir, NULL);
    if (!game) {
        (*env)->ReleaseStringUTFChars(env, dotnetRoot, root);
        return 123;
    }
    char_t path_buf[PATH_MAX] = {0};
    int32_t rc = dnb_find_hostfxr(root, path_buf);
    if (rc != 0 || path_buf[0] == 0) {
        LOGE("CARLBOOTSTRAP: hostfxr lookup failed: 0x%x", (unsigned)rc);
        rc = 124;
        goto cleanup;
    }
    void *hostfxr = dlopen(path_buf, RTLD_NOW | RTLD_LOCAL);
    if (!hostfxr) {
        LOGE("CARLBOOTSTRAP: hostfxr load failed: %s", dlerror());
        rc = 125;
        goto cleanup;
    }
    if (chdir(game) != 0) {
        LOGE("CARLBOOTSTRAP: chdir game dir failed: %s", strerror(errno));
        rc = 126;
    } else {
        rc = dnb_run_carl(hostfxr, root, game);
    }
    dlclose(hostfxr);
cleanup:
    (*env)->ReleaseStringUTFChars(env, vsDir, game);
    (*env)->ReleaseStringUTFChars(env, dotnetRoot, root);
    return rc;
}
'''
    once(native, native.read_text('utf8'), c)

    once(main, 'public static native void runDotnet(String dotnetRoot, String vsDir);',
         'public static native int runDotnet(String dotnetRoot, String vsDir);')
    once(starter,
         'MainActivity.runDotnet(selectedRuntime.getAbsolutePath(), trueVsDir.getAbsolutePath());',
         '''// Runtime is selected before native load. Keep trace for failed startup.
        try {
            Os.setenv("DOTNET_ROOT", selectedRuntime.getAbsolutePath(), true);
            Os.setenv("DOTNET_HOST_TRACE", "1", true);
            Os.setenv("DOTNET_HOST_TRACEFILE",
                    new File(appDirs.base, "carl_host_trace.txt").getAbsolutePath(), true);
        } catch (Exception e) {
            throw new IOException("Failed to configure .NET host: " + e.getMessage(), e);
        }
        int carlExitCode = MainActivity.runDotnet(selectedRuntime.getAbsolutePath(),
                trueVsDir.getAbsolutePath());
        if (carlExitCode != 0) {
            throw new IOException(".NET host exited with code " + carlExitCode
                    + " (0x" + Integer.toHexString(carlExitCode)
                    + "). Review CARLBOOTSTRAP logcat / carl_host_trace.txt.");
        }''')
    # Java MainActivity remains in a separate process so SIGSEGV can't kill menu.
    once(manifest, '<activity android:name=".MainActivity" android:exported="true"',
         '<activity android:name=".MainActivity" android:process=":game" android:exported="true"')

    # Experimental Bionic/Android ARM64 compatibility option. Crash traces show
    # invalid tagged-looking native pointers during CoreCLR startup. This
    # disables native heap pointer tagging app-wide; it is NOT a proven fix
    # and Android documents that this escape hatch is temporary.
    once(manifest, '<application',
         '<application android:allowNativeHeapPointerTagging="false"')

    # Instead of fatal error forcing the game process to exit, allow returning to menu.
    once(main,
         '''        }catch (Throwable t) {
            Utils.showErrorDialog(this, t, true);
        }''',
         '''        } catch (Throwable t) {
            isRunning = false;
            android.util.Log.e("CARLBOOTSTRAP", "Game startup failure", t);
            runOnUiThread(() -> new android.app.AlertDialog.Builder(this)
                    .setTitle("Falha ao iniciar o jogo")
                    .setMessage(t.toString() + "\\n\\nVeja o logcat do CARLBOOTSTRAP.")
                    .setCancelable(false)
                    .setPositiveButton("Voltar ao menu", (dialog, which) -> {
                        startActivity(new Intent(this, CarlMenuActivity.class));
                        finish();
                        // A native .NET runtime cannot be restarted in this process.
                        android.os.Process.killProcess(android.os.Process.myPid());
                    }).show());
        }''')

    # Catch escaped-newline regressions before Gradle reaches javac.
    # Java requires the two literal backslash-n sequences inside the string.
    generated_java = main.read_text(encoding='utf8')
    expected_message = r'.setMessage(t.toString() + "\n\nVeja o logcat do CARLBOOTSTRAP.")'
    if expected_message not in generated_java:
        raise RuntimeError('Generated MainActivity.java has an invalid crash dialog string')

    # The older detection would approve glibc binaries and mismatched versions,
    # allowing users to import an invalid runtime and crash the process.
    once(runtime,
         '''        if (cores != null) for (File f : cores) {
            if (f.getName().startsWith(major + ".") &&
                    isArm64(new File(f, "libcoreclr.so"))) core = true;
        }
        return host && core;''',
         '''        if (cores != null) for (File f : cores) {
            if (!f.getName().startsWith(major + ".")) continue;
            File clr = new File(f, "libcoreclr.so");
            if (!isArm64(clr)) continue;
            if (major == 8) { core = true; continue; }
            // .NET 10: match hostfxr to the SAME runtime patch version.
            File fxr = new File(fxrs, f.getName());
            if (!isArm64(new File(fxr, "libhostfxr.so")) ||
                    !isArm64(new File(f, "libhostpolicy.so"))) continue;
            if (looksGlibc(new File(fxr, "libhostfxr.so")) ||
                    looksGlibc(new File(f, "libhostpolicy.so")) ||
                    looksGlibc(clr)) continue;
            core = true;
        }
        return (major == 8 ? host && core : core);''')
    once(runtime,
         '''    /** ELF64 little endian e_machine 183 (AArch64). This does NOT prove Android/Bionic compatibility. */''',
         '''    /** Catch obvious glibc Linux builds before importing into Android.
     * A successful check still does NOT prove CoreCLR will run on the device.
     */
    private static boolean looksGlibc(File file) {
        byte[][] patterns = {
                "libc.so.6".getBytes(StandardCharsets.US_ASCII),
                "libdl.so.2".getBytes(StandardCharsets.US_ASCII),
                "GLIBC_2.".getBytes(StandardCharsets.US_ASCII),
                "ld-linux-aarch64".getBytes(StandardCharsets.US_ASCII)
        };
        byte[] buf = new byte[32768 + 32];
        try (FileInputStream in = new FileInputStream(file)) {
            int carry = 0, n;
            while ((n = in.read(buf, carry, 32768)) > 0) {
                int end = carry + n;
                for (byte[] pat : patterns) {
                    outer: for (int i = 0; i <= end - pat.length; i++) {
                        for (int j = 0; j < pat.length; j++) {
                            if (buf[i + j] != pat[j]) continue outer;
                        }
                        return true;
                    }
                }
                carry = Math.min(32, end);
                System.arraycopy(buf, end - carry, buf, 0, carry);
            }
        } catch (IOException e) { return true; }
        return false;
    }
    /** ELF64 little endian e_machine 183 (AArch64). This does NOT prove Android/Bionic compatibility. */''')
    print('CARLBOOTSTRAP: .NET10 modern host API installed; game is separate Android process.')
    print('Note: native .NET10 CoreCLR still needs Android device validation, this is not a proven game launch.')


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('upstream', type=Path)
    patch(parser.parse_args().upstream.resolve())
