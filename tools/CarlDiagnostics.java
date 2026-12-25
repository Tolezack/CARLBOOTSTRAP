package git.artdeell.dnbootstrap;

import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.util.Log;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Local, opt-in crash and graphics diagnostics.
 *
 * Collection happens when the launcher is opened again, after the game has
 * returned or crashed. This is intentional: Android may kill the game Activity
 * without calling onDestroy, so the previous process logcat and Vintage Story
 * client log are collected on the next launcher start.
 */
public final class CarlDiagnostics {
    private static final String PREFS = "carl_debug";
    private static final String ENABLED = "enabled";
    private static final String GL_DEBUG_ONCE = "gl_debug_once";
    private static final String GL_DEBUG_ACTIVE = "gl_debug_active";
    private static final int MAX_FILE_BYTES = 480 * 1024;
    private static final int MAX_LOGCAT_LINES = 4000;
    private static final int MAX_IMPORT_BYTES = 4 * 1024 * 1024;
    private static final Pattern LOGCAT_FILTER = Pattern.compile(
            "(carlbootstrap|vintagestory|shader|skyshader|celestialobject|aurora|shadow|shadowmap|framebuffer|water|cloud|glsl|opengl|egl|libegl|angle|gles|glcompileshader|gllinkprogram|mali|adreno|powervr|chromium|hostfxr|dotnet|mono|fatal|exception|crash)",
            Pattern.CASE_INSENSITIVE);

    private CarlDiagnostics() {}

    public static boolean enabled(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(ENABLED, false);
    }

    public static void setEnabled(Context context, boolean value) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(ENABLED, value).apply();
    }

    public static File latestFile(Context context) {
        return new File(new File(context.getFilesDir(), "diagnostics"), "latest-debug-report.txt");
    }

    public static String readLatest(Context context) {
        File file = latestFile(context);
        String saved = readTextFile(file, 5L * 1024 * 1024);
        if (!saved.isEmpty()) return saved;

        // The launcher can also preview/share the real Vintage Story log directly,
        // even when debug collection was never enabled or no report was generated.
        File dataRoot = new File(CarlInstances.dataHome(context), ".config/VintagestoryData");
        File logs = new File(dataRoot, "Logs");
        File[] candidates = {
                // client-debug.log contains the actual GLSL compiler output;
                // client-main.log often only reports that the fragment shader failed.
                new File(logs, "client-debug.log"),
                new File(logs, "client-main.log"),
                new File(logs, "client-main.txt"),
                new File(logs, "client-crash.log"),
                new File(logs, "client-debug.txt")
        };
        StringBuilder fallback = new StringBuilder();
        fallback.append("CARLBOOTSTRAP • LOG ORIGINAL DO VINTAGE STORY\n")
                .append("Relatório automático ainda não existe; exibindo arquivos encontrados.\n");
        int found = 0;
        for (File candidate : candidates) {
            if (!candidate.isFile() || candidate.length() <= 0) continue;
            try {
                appendFileTail(fallback, candidate);
                found++;
            } catch (Exception e) {
                fallback.append("\nFalha lendo ").append(candidate.getName())
                        .append(": ").append(e.getMessage()).append('\n');
            }
        }
        return found == 0 ? "" : fallback.toString();
    }

    private static String readTextFile(File file, long maxBytes) {
        if (file == null || !file.isFile() || file.length() <= 0 || file.length() > maxBytes) return "";
        try (FileInputStream input = new FileInputStream(file);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) {
                output.write(buffer, 0, count);
                if (output.size() > maxBytes) return "";
            }
            return new String(output.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "Não foi possível ler o relatório: " + e.getMessage();
        }
    }

    /** Imports a manually selected client-main.log / client-crash.log / TXT. */
    public static String importLog(Context context, Uri uri) throws IOException {
        if (uri == null) throw new IOException("Arquivo de log não selecionado.");
        try (InputStream input = context.getContentResolver().openInputStream(uri);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            if (input == null) throw new IOException("Não foi possível abrir o arquivo selecionado.");
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) {
                output.write(buffer, 0, count);
                if (output.size() > MAX_IMPORT_BYTES) {
                    throw new IOException("O log excede 4 MiB. Selecione o client-main.log mais recente.");
                }
            }
            String log = new String(output.toByteArray(), StandardCharsets.UTF_8);
            if (log.trim().isEmpty()) throw new IOException("O arquivo está vazio.");
            String report = "CARLBOOTSTRAP • LOG IMPORTADO MANUALMENTE\n"
                    + "Importado: " + new java.util.Date() + "\n"
                    + "Origem: " + uri + "\n\n" + log;
            File folder = latestFile(context).getParentFile();
            if (!folder.isDirectory() && !folder.mkdirs()) {
                throw new IOException("Não foi possível criar a pasta de diagnóstico.");
            }
            try (FileOutputStream file = new FileOutputStream(latestFile(context), false)) {
                file.write(report.getBytes(StandardCharsets.UTF_8));
                file.flush();
            }
            return report;
        }
    }

    public static boolean openGlDebugArmed(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(GL_DEBUG_ONCE, false);
    }

    public static void armOpenGlDebugForNextRun(Context context) {
        setOpenGlDebugArmed(context, true);
    }

    public static void setOpenGlDebugArmed(Context context, boolean armed) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(GL_DEBUG_ONCE, armed).apply();
    }

    /** Materializes the complete report inside the DocumentsProvider's private root for sharing. */
    public static File exportShareFile(Context context) throws IOException {
        String report = readLatest(context);
        if (report == null || report.trim().isEmpty()) throw new IOException("Nenhum log disponível.");
        File target = new File(new File(context.getFilesDir(), "diagnostics"),
                "vintage-story-debug-log.txt");
        File folder = target.getParentFile();
        if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("Pasta de diagnóstico indisponível.");
        try (FileOutputStream output = new FileOutputStream(target, false)) {
            output.write(report.getBytes(StandardCharsets.UTF_8));
            output.flush();
            output.getFD().sync();
        }
        return target;
    }

    /**
     * Turn on Vintage Story's glDebugMode for one game session only.
     * The original top-level JSON property is backed up and restored by the
     * launcher after the game exits or on the next launcher process start.
     */
    public static void prepareOpenGlDebugForRun(Context context) {
        android.content.SharedPreferences prefs =
                context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (!prefs.getBoolean(GL_DEBUG_ONCE, false)) return;
        File dataRoot = new File(CarlInstances.dataHome(context), ".config/VintagestoryData");
        File settings = new File(dataRoot, "clientsettings.json");
        File backup = new File(new File(context.getFilesDir(), "diagnostics"),
                "gl-debug-original.json");
        if (!settings.isFile()) {
            Log.w("CARLBOOTSTRAP_DEBUG", "OpenGL debug one-shot pending: clientsettings.json not found");
            return;
        }
        try {
            JSONObject doc = new JSONObject(readTextFile(settings, 2L * 1024 * 1024));
            JSONObject original = new JSONObject();
            original.put("wasPresent", doc.has("glDebugMode"));
            if (doc.has("glDebugMode")) original.put("value", doc.opt("glDebugMode"));
            File folder = backup.getParentFile();
            if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("diagnostics folder unavailable");
            writeAtomic(backup, original.toString(2));
            // Mark active before touching clientsettings: if the process crashes
            // during the write, the launcher still knows it must restore the backup.
            prefs.edit().putBoolean(GL_DEBUG_ACTIVE, true).apply();
            doc.put("glDebugMode", true);
            writeAtomic(settings, doc.toString(2));
            prefs.edit().putBoolean(GL_DEBUG_ONCE, false)
                    .putBoolean(GL_DEBUG_ACTIVE, true).apply();
            Log.w("CARLBOOTSTRAP_DEBUG", "OpenGL debug mode armed for one game run; it may crash on unsupported GLES drivers");
        } catch (Exception e) {
            Log.e("CARLBOOTSTRAP_DEBUG", "Could not enable one-run OpenGL debug mode", e);
        }
    }

    /** Restore the user's exact glDebugMode value after collecting the previous session. */
    public static void restoreOpenGlDebug(Context context) {
        android.content.SharedPreferences prefs =
                context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (!prefs.getBoolean(GL_DEBUG_ACTIVE, false)) return;
        File dataRoot = new File(CarlInstances.dataHome(context), ".config/VintagestoryData");
        File settings = new File(dataRoot, "clientsettings.json");
        File backup = new File(new File(context.getFilesDir(), "diagnostics"),
                "gl-debug-original.json");
        try {
            if (!settings.isFile() || !backup.isFile()) {
                Log.w("CARLBOOTSTRAP_DEBUG", "OpenGL debug restore deferred; settings or backup is missing, preserving recovery state");
                return;
            }
            JSONObject original = new JSONObject(readTextFile(backup, 64 * 1024));
            JSONObject doc = new JSONObject(readTextFile(settings, 2L * 1024 * 1024));
            if (original.optBoolean("wasPresent", false)) {
                doc.put("glDebugMode", original.opt("value"));
            } else {
                doc.remove("glDebugMode");
            }
            writeAtomic(settings, doc.toString(2));
            java.nio.file.Files.deleteIfExists(backup.toPath());
            prefs.edit().putBoolean(GL_DEBUG_ACTIVE, false).apply();
            Log.i("CARLBOOTSTRAP_DEBUG", "Restored original glDebugMode after one diagnostic run");
        } catch (Exception e) {
            Log.e("CARLBOOTSTRAP_DEBUG", "Could not restore glDebugMode; backup kept", e);
        }
    }

    private static void writeAtomic(File target, String value) throws IOException {
        File folder = target.getParentFile();
        if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("Cannot create " + folder);
        File temp = new File(folder, target.getName() + ".carl-tmp");
        try (FileOutputStream output = new FileOutputStream(temp, false)) {
            output.write(value.getBytes(StandardCharsets.UTF_8));
            output.getFD().sync();
        }
        try {
            java.nio.file.Files.move(temp.toPath(), target.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } finally {
            java.nio.file.Files.deleteIfExists(temp.toPath());
        }
    }

    /**
     * Returns true only when a new report was generated. Call before starting
     * the next game session so log.txt is not truncated by the native logger.
     */
    public static boolean collectPrevious(Context context) {
        if (!enabled(context)) return false;
        File nativeLog = new File(context.getApplicationInfo().dataDir, "log.txt");
        File dataRoot = new File(CarlInstances.dataHome(context), ".config/VintagestoryData");
        File logs = new File(dataRoot, "Logs");
        List<File> sources = new ArrayList<>();
        if (nativeLog.isFile() && nativeLog.length() > 0) sources.add(nativeLog);
        addIfPresent(sources, new File(context.getFilesDir(), "carl_host_trace.txt"));
        // Collect the debug log before the main log so the full GLSL compiler
        // diagnostics are retained even when the report reaches its size limit.
        addIfPresent(sources, new File(logs, "client-debug.log"));
        addIfPresent(sources, new File(logs, "client-main.log"));
        addIfPresent(sources, new File(logs, "client-main.txt"));
        addIfPresent(sources, new File(logs, "client-crash.log"));
        addIfPresent(sources, new File(logs, "client-debug.txt"));
        addIfPresent(sources, new File(logs, "server-debug.log"));
        addIfPresent(sources, new File(logs, "server-main.log"));
        if (sources.isEmpty()) return false;

        File directory = new File(context.getFilesDir(), "diagnostics");
        if (!directory.isDirectory() && !directory.mkdirs()) {
            Log.w("CARLBOOTSTRAP_DEBUG", "Could not create diagnostics folder");
            return false;
        }
        File marker = new File(directory, ".last-collected");
        String state = sourceState(sources);
        try {
            if (marker.isFile()) {
                String previous = readSmall(marker);
                if (state.equals(previous)) return false;
            }

            StringBuilder report = new StringBuilder(64 * 1024);
            report.append("CARLBOOTSTRAP • RELATÓRIO DE DIAGNÓSTICO\n");
            report.append("Gerado: ").append(new java.util.Date()).append('\n');
            report.append("Dispositivo: ").append(Build.MANUFACTURER).append(' ')
                    .append(Build.MODEL).append('\n');
            report.append("Android: ").append(Build.VERSION.RELEASE)
                    .append(" (API ").append(Build.VERSION.SDK_INT).append(")\n");
            report.append("Instância: ").append(CarlInstances.name(
                    context.getFilesDir(), CarlInstances.active(context.getFilesDir()))).append('\n');
            report.append("Modo debug: ativado pelo usuário\n");
            try {
                android.content.pm.PackageInfo info = context.getPackageManager()
                        .getPackageInfo(context.getPackageName(), 0);
                report.append("Launcher: ").append(info.versionName).append('\n');
            } catch (Exception ignored) {}
            try {
                CarlRuntimeSupport.Requirement requirement =
                        CarlRuntimeSupport.readRequirement(CarlInstances.gameDir(context));
                report.append("Vintage Story / .NET exigido: ")
                        .append(requirement.version).append('\n');
            } catch (Exception ignored) {
                report.append("Versão do jogo: não identificada\n");
            }

            report.append("\n================ LOGS DO JOGO ================\n");
            for (File file : sources) appendFileTail(report, file);
            report.append("\n================ LOGCAT ANDROID ================\n");
            appendLogcat(report);
            report.append("\n================ FIM DO RELATÓRIO ================\n");
            report.append("O arquivo fica privado no armazenamento do CARLBOOTSTRAP. ")
                    .append("Nada é enviado automaticamente.\n");

            File latest = latestFile(context);
            try (FileOutputStream output = new FileOutputStream(latest, false)) {
                output.write(report.toString().getBytes(StandardCharsets.UTF_8));
                output.flush();
            }
            try (FileOutputStream output = new FileOutputStream(marker, false)) {
                output.write(state.getBytes(StandardCharsets.UTF_8));
            }
            Log.i("CARLBOOTSTRAP_DEBUG", "Previous game diagnostics collected: " + latest.getAbsolutePath());
            return true;
        } catch (Exception e) {
            Log.e("CARLBOOTSTRAP_DEBUG", "Could not collect previous game diagnostics", e);
            return false;
        }
    }

    private static void addIfPresent(List<File> files, File file) {
        if (file.isFile() && file.length() > 0 && !files.contains(file)) files.add(file);
    }

    private static String sourceState(List<File> files) {
        StringBuilder state = new StringBuilder();
        for (File file : files) {
            state.append(file.getAbsolutePath()).append('|')
                    .append(file.lastModified()).append('|')
                    .append(file.length()).append('\n');
        }
        return state.toString();
    }

    private static String readSmall(File file) {
        try (FileInputStream input = new FileInputStream(file);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int count;
            while ((count = input.read(buffer)) != -1) {
                output.write(buffer, 0, count);
                if (output.size() > 64 * 1024) break;
            }
            return new String(output.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception ignored) {
            return "";
        }
    }

    private static void appendFileTail(StringBuilder report, File file) throws Exception {
        report.append("\n--- ").append(file.getAbsolutePath()).append(" ---\n");
        report.append("Tamanho: ").append(file.length())
                .append(" bytes • Modificado: ").append(new java.util.Date(file.lastModified()))
                .append('\n');
        long length = file.length();
        int wanted = (int) Math.min(length, MAX_FILE_BYTES);
        byte[] bytes = new byte[wanted];
        try (java.io.RandomAccessFile input = new java.io.RandomAccessFile(file, "r")) {
            input.seek(Math.max(0, length - wanted));
            input.readFully(bytes);
        }
        String text = new String(bytes, StandardCharsets.UTF_8);
        if (length > wanted) report.append("[início truncado: exibindo os últimos ")
                .append(wanted).append(" bytes]\n");
        report.append(text).append('\n');
        appendShaderIndex(report, text);
    }

    private static void appendShaderIndex(StringBuilder report, String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        String[] lines = text.split("\\r?\\n");
        List<String> matches = new ArrayList<>();
        for (String line : lines) {
            String probe = line.toLowerCase(Locale.ROOT);
            if (probe.contains("shader") || probe.contains("glsl")
                    || probe.contains("sky") || probe.contains("shadow")
                    || probe.contains("shadowmap") || probe.contains("shadowcoords")
                    || probe.contains("celestialobject") || probe.contains("aurora")
                    || probe.contains("blockbrightness") || probe.contains("framebuffer")
                    || probe.contains("depth") || probe.contains("sampler")
                    || probe.contains("water") || probe.contains("cloud")
                    || probe.contains("fluffycloud")
                    || probe.contains("compile") || probe.contains("link error")
                    || probe.contains("program") || probe.contains("opengl")
                    || probe.contains("gl_invalid") || probe.contains("egl_bad")
                    || probe.contains("angle") || probe.contains("mali")
                    || probe.contains("adreno") || probe.contains("powervr")) {
                matches.add(line);
                if (matches.size() >= 240) break;
            }
        }
        if (!matches.isEmpty()) {
            report.append("\n[ÍNDICE DE LINHAS RELACIONADAS A SHADERS / CÉU / SOMBRAS / ÁGUA / NUVENS / OPENGL]\n");
            for (String line : matches) report.append(line).append('\n');
        } else if (lower.contains("vintagestory")) {
            report.append("\n[ÍNDICE OPENGL] Nenhuma linha com shader/GLSL/céu/sombras/água/nuvens encontrada.\n");
        }
    }

    private static void appendLogcat(StringBuilder report) {
        Process process = null;
        try {
            process = new ProcessBuilder("logcat", "-d", "-v", "threadtime", "-t",
                    String.valueOf(MAX_LOGCAT_LINES)).redirectErrorStream(true).start();
            int count = 0;
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (LOGCAT_FILTER.matcher(line).find()) {
                        report.append(line).append('\n');
                        count++;
                    }
                }
            }
            process.waitFor();
            if (count == 0) report.append("Nenhuma linha relacionada ao jogo/renderer encontrada (ou acesso ao logcat limitado pelo Android).\n");
        } catch (Exception e) {
            report.append("Não foi possível ler logcat: ").append(e.getClass().getSimpleName())
                    .append(" • ").append(e.getMessage()).append('\n');
            if (process != null) process.destroy();
        }
    }
}
