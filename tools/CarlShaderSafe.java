package git.artdeell.dnbootstrap;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.system.Os;
import android.util.Log;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Applies the optional GLSL content patch or arms one isolated native shader-capture run.
 * A capture run always removes GLSL_COMPAT first and leaves the game shader assets untouched.
 */
public final class CarlShaderSafe {
    private static final String TAG = "CARLBOOTSTRAP";
    private static final String CAPTURE_PREFS = "carl_shader_capture";
    private static final String CAPTURE_ONCE = "capture_once";
    private static final String PENDING_DIR = "pending_dir";
    private static final String PENDING_ID = "pending_id";

    private CarlShaderSafe() { }

    /** Arms exactly one following game launch. Refuses to replace an unsent capture. */
    public static boolean armNextShaderCapture(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(CAPTURE_PREFS, Context.MODE_PRIVATE);
        if (!prefs.getString(PENDING_DIR, "").isEmpty()
                || prefs.getBoolean(CAPTURE_ONCE, false)) {
            return false;
        }
        return prefs.edit()
                .putBoolean(CAPTURE_ONCE, true)
                .remove("last_error")
                .commit();
    }

    public static boolean hasPendingShaderCapture(Context context) {
        return !context.getSharedPreferences(CAPTURE_PREFS, Context.MODE_PRIVATE)
                .getString(PENDING_DIR, "").isEmpty();
    }

    public static String shaderCaptureStatus(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(CAPTURE_PREFS, Context.MODE_PRIVATE);
        if (prefs.getBoolean(CAPTURE_ONCE, false)) {
            return "Captura armada: abra o jogo e deixe a tela ou mundo carregar; depois volte ao launcher.";
        }

        String directoryPath = prefs.getString(PENDING_DIR, "");
        String pending = prefs.getString(PENDING_ID, "");
        if (!directoryPath.isEmpty()) {
            File directory = new File(directoryPath);
            int[] counts = new int[6]; // GLSL inputs, ESSL outputs, compile logs, link logs, files, bytes.
            if (directory.isDirectory()) countCaptureFiles(directory, counts, 0);
            String summary = counts[0] + " GLSL • " + counts[1] + " ESSL • "
                    + counts[2] + " compilação • " + counts[3] + " linkagem • "
                    + counts[5] + " bytes";
            if (counts[0] + counts[1] == 0) {
                return "Captura pendente: " + pending
                        + " • pasta criada, mas o LTW ainda não gravou fontes GLSL/ESSL. " + summary;
            }
            return "Captura pendente: " + pending + " • " + summary;
        }

        String uploaded = prefs.getString("last_uploaded_capture_id", "");
        if (!uploaded.isEmpty()) return "Última captura enviada: " + uploaded + ".";
        String error = prefs.getString("last_error", "");
        return error.isEmpty() ? "Nenhuma captura de shaders pendente."
                : "Último erro ao preparar captura: " + error;
    }

    private static void countCaptureFiles(File directory, int[] counts, int depth) {
        if (depth > 8) return;
        File[] children = directory.listFiles();
        if (children == null) return;
        for (File child : children) {
            if (child.isDirectory()) {
                countCaptureFiles(child, counts, depth + 1);
                continue;
            }
            if (!child.isFile()) continue;
            String name = child.getName().toLowerCase(Locale.ROOT);
            if (name.endsWith(".input.glsl")) counts[0]++;
            else if (name.endsWith(".driver-essl.glsl")) counts[1]++;
            else if (name.endsWith(".compile.txt")) counts[2]++;
            else if (name.endsWith(".link.txt")) counts[3]++;
            counts[4]++;
            counts[5] += (int) Math.min(Integer.MAX_VALUE - counts[5], child.length());
        }
    }

    public static void prepare(Context ctx) {
        restoreLegacyShaderSettings(ctx);
        File gameDir = CarlInstances.gameDir(ctx);
        SharedPreferences capturePrefs = ctx.getSharedPreferences(CAPTURE_PREFS, Context.MODE_PRIVATE);

        // A capture is deliberately one-shot and takes precedence over the persistent GLSL toggle.
        if (capturePrefs.getBoolean(CAPTURE_ONCE, false)) {
            boolean started = prepareOneShotCapture(ctx, gameDir, capturePrefs);
            if (started) return;

            // Do not silently fall through and reinstall the compatibility patch during a capture test.
            try {
                CarlShaderPatcher.remove(gameDir);
            } catch (Exception restoreError) {
                Log.e(TAG, "Shader capture could not guarantee original assets", restoreError);
            }
            unsetCaptureEnvironment();
            Log.e(TAG, "Shader capture could not be armed; this run will not enable GLSL_COMPAT");
            return;
        }

        unsetCaptureEnvironment();
        boolean enabled = ctx.getSharedPreferences("carl_perf", Context.MODE_PRIVATE)
                .getBoolean("shader_safe_mode", false);

        if (!enabled) {
            try {
                CarlShaderPatcher.remove(gameDir);
                Log.i(TAG, "GLSL_COMPAT disabled; original shader assets restored from verified backups");
            } catch (Exception e) {
                Log.w(TAG, "GLSL_COMPAT could not remove generated compatibility mod", e);
            }
            return;
        }

        try {
            int files = CarlShaderPatcher.install(gameDir);
            Log.i(TAG, "GLSL_COMPAT ready: patched " + files
                    + " base shader assets before the first OpenGL compile; originals backed up for exact restoration"
                    + "; shadowMapQuality and ssaoQuality were not changed");
        } catch (Exception e) {
            Log.e(TAG, "GLSL_COMPAT could not be installed; original game shaders were not modified", e);
        }
    }

    private static boolean prepareOneShotCapture(Context context, File gameDir,
                                                  SharedPreferences prefs) {
        File captureRoot = new File(context.getFilesDir(), "diagnostics/shader-captures");
        String captureId = "capture-" + new SimpleDateFormat(
                "yyyyMMdd-HHmmss-SSS", Locale.US).format(new Date())
                + "-pid" + android.os.Process.myPid();
        File captureDir = new File(captureRoot, captureId);

        try {
            if (!captureRoot.isDirectory() && !captureRoot.mkdirs()) {
                throw new IOException("Não foi possível criar a pasta privada de captura.");
            }
            if (!captureDir.mkdirs()) {
                throw new IOException("Não foi possível criar a pasta desta captura.");
            }

            // Restore all managed source assets before setting the native capture flag.
            CarlShaderPatcher.remove(gameDir);
            writeCaptureMetadata(context, captureDir, captureId);

            Os.setenv("CARL_SHADER_CAPTURE_DIR", captureDir.getAbsolutePath(), true);
            boolean saved = prefs.edit()
                    .putBoolean(CAPTURE_ONCE, false)
                    .putString(PENDING_DIR, captureDir.getAbsolutePath())
                    .putString(PENDING_ID, captureId)
                    .remove("last_error")
                    .commit();
            if (!saved) {
                unsetCaptureEnvironment();
                throw new IOException("Não foi possível registrar a captura pendente.");
            }

            Log.i(TAG, "SHADER_CAPTURE armed: GLSL_COMPAT bypassed for this run; output="
                    + captureDir.getAbsolutePath()
                    + "; captures expanded game GLSL, LTW driver ESSL and actual GLES compile/link logs");
            return true;
        } catch (Exception error) {
            unsetCaptureEnvironment();
            String message = error.getMessage() == null
                    ? error.getClass().getSimpleName() : error.getMessage();
            prefs.edit().putString("last_error", message.length() > 180
                    ? message.substring(0, 180) : message).commit();
            Log.e(TAG, "SHADER_CAPTURE could not start; capture remains armed for retry", error);
            return false;
        }
    }

    private static void writeCaptureMetadata(Context context, File directory,
                                             String captureId) throws IOException {
        StringBuilder info = new StringBuilder();
        info.append("CARLBOOTSTRAP native shader capture\n")
                .append("capture_id=").append(captureId).append('\n')
                .append("device_model=").append(Build.MODEL).append('\n')
                .append("device=").append(Build.DEVICE).append('\n')
                .append("android_release=").append(Build.VERSION.RELEASE).append('\n')
                .append("android_sdk=").append(Build.VERSION.SDK_INT).append('\n')
                .append("glsl_compat=FORCED_OFF_FOR_THIS_RUN\n")
                .append("ltw_revision=abd4672c6aadcbef7271148943f5d119c17a096b (instrumented local build)\n")
                .append("capture_types=game source after engine preprocessing; LTW converted ESSL passed to GLES; real shader compile status/log; real program link status/log\n")
                .append("gpu_binary=NOT_CAPTURED (driver machine code is not portable/exposed by this wrapper)\n");
        File file = new File(directory, "capture-info.txt");
        try (FileOutputStream output = new FileOutputStream(file)) {
            output.write(info.toString().getBytes(StandardCharsets.UTF_8));
            output.getFD().sync();
        }

        String readme = "# CARLBOOTSTRAP shader capture\n\n"
                + "This capture was made with GLSL_COMPAT disabled and the original Vintage Story shader assets restored.\n\n"
                + "- *.input.glsl: source submitted by Vintage Story after its include/macro preprocessing.\n"
                + "- *.driver-essl.glsl: LTW-converted ESSL source sent to the Android GLES driver.\n"
                + "- *.compile.txt: real GLES shader compile status and compiler info log.\n"
                + "- *.link.txt: real GLES program link status and linker info log, including attached shader object IDs.\n\n"
                + "These are shader sources and driver diagnostics, not a portable GPU machine-code binary.\n";
        try (FileOutputStream output = new FileOutputStream(new File(directory, "README.md"))) {
            output.write(readme.getBytes(StandardCharsets.UTF_8));
            output.getFD().sync();
        }
    }

    private static void unsetCaptureEnvironment() {
        try {
            Os.unsetenv("CARL_SHADER_CAPTURE_DIR");
        } catch (Exception ignored) {
            // The variable may not have been set in this process.
        }
    }

    /**
     * Older CARLBOOTSTRAP builds temporarily forced both values to zero.
     * Restore only values that are still zero, so a user's later manual change
     * is never overwritten. The backup is removed only after a successful read.
     */
    private static void restoreLegacyShaderSettings(Context ctx) {
        File data = new File(CarlInstances.dataHome(ctx), ".config/VintagestoryData");
        File setting = new File(data, "clientsettings.json");
        File backup = new File(data, "carlboost-shader-original-values.json");
        if (!setting.isFile() || !backup.isFile()) return;

        try {
            JSONObject doc = new JSONObject(new String(
                    Files.readAllBytes(setting.toPath()), StandardCharsets.UTF_8));
            JSONObject ints = doc.optJSONObject("intSettings");
            if (ints == null) return;

            JSONObject original = new JSONObject(new String(
                    Files.readAllBytes(backup.toPath()), StandardCharsets.UTF_8));
            boolean changed = false;
            for (String key : new String[]{"shadowMapQuality", "ssaoQuality"}) {
                if (original.has(key) && ints.has(key) && ints.optInt(key) == 0) {
                    ints.put(key, original.getInt(key));
                    changed = true;
                }
            }
            if (changed) atomicWrite(setting, doc.toString(2));
            Files.deleteIfExists(backup.toPath());
            Log.i(TAG, "GLSL_COMPAT restored legacy graphics settings; changes=" + changed);
        } catch (Exception e) {
            Log.w(TAG, "GLSL_COMPAT could not restore legacy settings; backup retained", e);
        }
    }

    /** Read-only status and shader-link errors from the previous client log. */
    public static String lastFailures(Context ctx) {
        File gameDir = CarlInstances.gameDir(ctx);
        File backupMarker = new File(new File(gameDir, ".carlbootstrap-shader-backup"),
                ".carlbootstrap-managed");
        String status = backupMarker.isFile()
                ? "Shaders-base corrigidos antes da compilação; backup reversível ativo."
                : "Correção GLSL ainda não aplicada.";

        File logs = new File(CarlInstances.dataHome(ctx),
                ".config/VintagestoryData/Logs");
        File file = new File(logs, "client-main.log");
        if (!file.isFile()) file = new File(logs, "client-main.txt");
        if (!file.isFile()) return status + " Sem log anterior para comparar.";

        try {
            long length = file.length();
            int wanted = (int) Math.min(length, 768 * 1024);
            byte[] chunk = new byte[wanted];
            try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(file, "r")) {
                raf.seek(length - wanted);
                raf.readFully(chunk);
            }
            String text = new String(chunk, StandardCharsets.UTF_8);
            java.util.regex.Matcher matcher = java.util.regex.Pattern.compile(
                    "Link error in shader program for pass ([a-zA-Z0-9_-]+)").matcher(text);
            java.util.LinkedHashSet<String> found = new java.util.LinkedHashSet<>();
            while (matcher.find() && found.size() < 25) found.add(matcher.group(1));
            if (found.isEmpty()) return status + " Nenhuma falha de link registrada no último log.";
            return status + " Passes com falha no último log: "
                    + android.text.TextUtils.join(", ", found);
        } catch (Exception e) {
            return status + " Não foi possível ler o último log: "
                    + e.getClass().getSimpleName();
        }
    }

    private static void atomicWrite(File target, String text) throws Exception {
        File tmp = new File(target.getParentFile(), target.getName() + ".carl-tmp");
        Files.write(tmp.toPath(), text.getBytes(StandardCharsets.UTF_8));
        Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
    }
}
