package git.artdeell.dnbootstrap;

import android.content.Context;
import android.os.Build;
import android.util.Log;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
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
    private static final int MAX_FILE_BYTES = 480 * 1024;
    private static final int MAX_LOGCAT_LINES = 1600;
    private static final Pattern LOGCAT_FILTER = Pattern.compile(
            "(carlbootstrap|vintagestory|shader|water|glsl|opengl|egl|angle|hostfxr|dotnet|mono|fatal|exception|crash)",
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
        if (!file.isFile() || file.length() <= 0 || file.length() > 4L * 1024 * 1024) return "";
        try (FileInputStream input = new FileInputStream(file);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
            return new String(output.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "Não foi possível ler o relatório: " + e.getMessage();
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
        addIfPresent(sources, new File(logs, "client-main.log"));
        addIfPresent(sources, new File(logs, "client-main.txt"));
        addIfPresent(sources, new File(logs, "client-crash.log"));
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
                    || probe.contains("water") || probe.contains("compile")
                    || probe.contains("link error") || probe.contains("program")) {
                matches.add(line);
                if (matches.size() >= 180) break;
            }
        }
        if (!matches.isEmpty()) {
            report.append("\n[ÍNDICE DE LINHAS RELACIONADAS A SHADER / ÁGUA]\n");
            for (String line : matches) report.append(line).append('\n');
        } else if (lower.contains("vintagestory")) {
            report.append("\n[ÍNDICE DE SHADERS] Nenhuma linha com shader/GLSL/água encontrada.\n");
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
