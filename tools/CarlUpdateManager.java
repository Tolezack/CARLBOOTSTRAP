package git.artdeell.dnbootstrap;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.app.ProgressDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Base64;
import android.util.Log;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Authenticated, integrity-checked self-updater using private GitHub Actions artifacts.
 * Android still owns the final install confirmation.
 */
public final class CarlUpdateManager {
    private static final String TAG = "CARLBOOTSTRAP-Update";
    private static final String OWNER = "Tolezack";
    private static final String REPOSITORY = "CARLBOOTSTRAP";
    private static final String API_ROOT = "https://api.github.com/repos/" + OWNER + "/" + REPOSITORY;
    private static final String APK_ASSET_NAME = "CARLBOOTSTRAP-ARM64-piloto.apk";
    private static final String ARTIFACT_PREFIX = "CARLBOOTSTRAP-UPDATE-";
    private static final String ACTION_INSTALL_STATUS = "org.carlbootstrap.arm64test.CARL_UPDATE_INSTALL_STATUS";
    private static final String PREFS = "carl_launcher_updates";
    private static final String KEY_PENDING_APK = "pending_apk_path";
    private static final String KEY_AWAITING_PERMISSION = "awaiting_install_permission";
    private static final String KEY_TOKEN_HINT_SHOWN = "token_hint_shown";
    private static final String KEY_ACTIONS_HINT_SHOWN = "actions_hint_shown";
    private static final long MAX_APK_BYTES = 220L * 1024L * 1024L;
    private static final long MAX_ARTIFACT_BYTES = 260L * 1024L * 1024L;
    private static final int MAX_JSON_BYTES = 5 * 1024 * 1024;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "CARLBOOTSTRAP-Updater");
        thread.setDaemon(true);
        return thread;
    });
    private static final AtomicBoolean CHECKING = new AtomicBoolean(false);
    private static final AtomicBoolean DOWNLOADING = new AtomicBoolean(false);
    private static final Pattern SHA_PATTERN = Pattern.compile("(?im)^([a-f0-9]{64})\\s+.*$");

    private CarlUpdateManager() {
    }

    private static final class Release {
        final long buildNumber;
        final long versionCode;
        final String versionName;
        final long artifactId;
        final long artifactSize;
        final String artifactDigest;
        final String headSha;
        final String notes;
        final String htmlUrl;

        Release(long buildNumber, long artifactId, long artifactSize,
                String artifactDigest, String headSha, String notes) {
            this.buildNumber = buildNumber;
            this.versionCode = 1000L + buildNumber;
            this.versionName = "2.0." + buildNumber;
            this.artifactId = artifactId;
            this.artifactSize = artifactSize;
            this.artifactDigest = artifactDigest;
            this.headSha = headSha;
            this.notes = notes;
            this.htmlUrl = "https://github.com/" + OWNER + "/" + REPOSITORY + "/commit/" + headSha;
        }
    }

    public static void checkForUpdates(Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        Context app = activity.getApplicationContext();

        // The repository is private. Reuse the user's encrypted fine-grained token;
        // never ship a personal access token inside the APK.
        if (!CarlGitHubLogUploader.isConfigured(app)) {
            SharedPreferences prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            if (!prefs.getBoolean(KEY_TOKEN_HINT_SHOWN, false)) {
                prefs.edit().putBoolean(KEY_TOKEN_HINT_SHOWN, true).apply();
                MAIN.post(() -> {
                    if (activity.isFinishing() || activity.isDestroyed()) return;
                    new AlertDialog.Builder(activity)
                            .setTitle("ATUALIZAÇÕES AUTOMÁTICAS")
                            .setMessage("O repositório do CARLBOOTSTRAP é privado. Para verificar novas versões, configure o token GitHub na seção de diagnóstico do launcher, em “CONFIGURAR ENVIO AUTOMÁTICO”. O token precisa ter permissões Contents: Read e Actions: Read no repositório CARLBOOTSTRAP. Ele fica criptografado no aparelho.")
                            .setPositiveButton("ENTENDI", null)
                            .show();
                });
            }
            return;
        }
        if (!CHECKING.compareAndSet(false, true)) return;

        EXECUTOR.execute(() -> {
            Release update = null;
            try {
                String token = CarlGitHubLogUploader.tokenForUpdateChecks(app);
                Release latest = fetchLatestRelease(token);
                long installedCode = installedVersionCode(app);
                if (latest != null && latest.versionCode > installedCode) {
                    update = latest;
                }
            } catch (Exception error) {
                String message = error.getMessage() == null ? "" : error.getMessage();
                Log.w(TAG, "Could not check private update artifacts: " + message);
                if (message.contains("HTTP 403")) {
                    SharedPreferences prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
                    if (!prefs.getBoolean(KEY_ACTIONS_HINT_SHOWN, false)) {
                        prefs.edit().putBoolean(KEY_ACTIONS_HINT_SHOWN, true).apply();
                        MAIN.post(() -> {
                            if (activity.isFinishing() || activity.isDestroyed()) return;
                            new AlertDialog.Builder(activity)
                                    .setTitle("PERMISSÃO PARA ATUALIZAÇÕES")
                                    .setMessage("O GitHub recusou a consulta de builds privados (HTTP 403). Edite o token Fine-grained usado pelo launcher e conceda Actions: Read e Contents: Read ao repositório CARLBOOTSTRAP. Depois salve o token novamente no menu de diagnóstico.")
                                    .setPositiveButton("ENTENDI", null)
                                    .show();
                        });
                    }
                }
            } finally {
                CHECKING.set(false);
            }

            if (update != null) {
                Release available = update;
                MAIN.post(() -> {
                    if (activity.isFinishing() || activity.isDestroyed()) return;
                    showUpdateDialog(activity, available);
                });
            }
        });
    }

    private static long installedVersionCode(Context context) throws Exception {
        PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
        if (Build.VERSION.SDK_INT >= 28) return info.getLongVersionCode();
        return info.versionCode;
    }

    private static Release fetchLatestRelease(String token) throws Exception {
        JSONObject response = new JSONObject(requestJson(API_ROOT + "/actions/artifacts?per_page=100", token));
        JSONArray artifacts = response.optJSONArray("artifacts");
        if (artifacts == null) return null;

        JSONObject best = null;
        long bestBuild = -1L;
        for (int i = 0; i < artifacts.length(); i++) {
            JSONObject item = artifacts.optJSONObject(i);
            if (item == null || item.optBoolean("expired", true)) continue;

            String name = item.optString("name", "");
            if (!name.startsWith(ARTIFACT_PREFIX)) continue;
            long build;
            try {
                build = Long.parseLong(name.substring(ARTIFACT_PREFIX.length()));
            } catch (NumberFormatException invalidName) {
                continue;
            }
            if (build < 1L || build > 2_000_000_000L || build <= bestBuild) continue;

            long artifactId = item.optLong("id", -1L);
            long artifactSize = item.optLong("size_in_bytes", -1L);
            JSONObject workflowRun = item.optJSONObject("workflow_run");
            if (artifactId <= 0L || artifactSize <= 0L || artifactSize > MAX_ARTIFACT_BYTES
                    || workflowRun == null
                    || !"main".equals(workflowRun.optString("head_branch", ""))
                    || workflowRun.optLong("id", -1L) <= 0L
                    || workflowRun.optString("head_sha", "").isEmpty()) {
                continue;
            }
            bestBuild = build;
            best = item;
        }
        if (best == null) return null;

        JSONObject workflowRun = best.optJSONObject("workflow_run");
        long runId = workflowRun.optLong("id", -1L);
        String runJson = requestJson(API_ROOT + "/actions/runs/" + runId, token);
        JSONObject run = new JSONObject(runJson);
        if (!"completed".equals(run.optString("status", ""))
                || !"success".equals(run.optString("conclusion", ""))
                || !".github/workflows/android-arm64.yml".equals(run.optString("path", ""))) {
            return null;
        }

        long build = Long.parseLong(best.optString("name").substring(ARTIFACT_PREFIX.length()));
        long artifactId = best.optLong("id", -1L);
        long artifactSize = best.optLong("size_in_bytes", -1L);
        String artifactDigest = best.optString("digest", "");
        if (artifactDigest.startsWith("sha256:")) artifactDigest = artifactDigest.substring(7);
        if (!artifactDigest.matches("(?i)[a-f0-9]{64}")) artifactDigest = "";
        String headSha = workflowRun.optString("head_sha", "");
        String notes = fetchUpdateNotes(token, headSha);
        return new Release(build, artifactId, artifactSize, artifactDigest, headSha, notes);
    }

    private static String fetchUpdateNotes(String token, String commitSha) throws Exception {
        String address = API_ROOT + "/contents/UPDATE_NOTES.md?ref=" + commitSha;
        JSONObject file = new JSONObject(requestJson(address, token));
        String encoded = file.optString("content", "").replaceAll("\\s", "");
        if (encoded.isEmpty()) throw new IOException("A release artifact does not contain update notes.");
        byte[] bytes = Base64.decode(encoded, Base64.DEFAULT);
        String notes = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
        return cleanReleaseNotes(notes);
    }

    private static String cleanReleaseNotes(String body) {
        if (body == null) return "Correções e melhorias do CARLBOOTSTRAP.";
        StringBuilder clean = new StringBuilder();
        String[] lines = body.split("\\r?\\n");
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.matches("(?i)^APK-SHA256:.*$")
                    || trimmed.matches("(?i)^Version(Name)?:.*$")
                    || trimmed.matches("(?i)^Android versionCode:.*$")
                    || trimmed.matches("(?i)^Commit:.*$")) {
                continue;
            }
            if (!trimmed.isEmpty() || clean.length() > 0) {
                if (clean.length() > 0) clean.append('\n');
                clean.append(line);
            }
        }
        String result = clean.toString().trim();
        if (result.isEmpty()) result = "Correções e melhorias do CARLBOOTSTRAP.";
        if (result.length() > 5000) result = result.substring(0, 5000) + "\n…";
        return result;
    }

    private static String requestJson(String address, String token) throws Exception {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(address).openConnection();
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(20000);
            connection.setUseCaches(false);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("Accept", "application/vnd.github+json");
            connection.setRequestProperty("Authorization", "Bearer " + token);
            connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
            connection.setRequestProperty("User-Agent", "CARLBOOTSTRAP-Android-Updater");
            int code = connection.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) {
                throw new IOException("GitHub API HTTP " + code);
            }
            return readLimited(connection.getInputStream(), MAX_JSON_BYTES);
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private static String readLimited(InputStream input, int maxBytes) throws IOException {
        try (InputStream in = input; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            int total = 0;
            while ((count = in.read(buffer)) != -1) {
                total += count;
                if (total > maxBytes) throw new IOException("Resposta do servidor excede o limite permitido.");
                out.write(buffer, 0, count);
            }
            return out.toString("UTF-8");
        }
    }

    private static void showUpdateDialog(Activity activity, Release release) {
        String message = "Versão instalada: " + currentVersionName(activity)
                + "\nNova versão: " + release.versionName
                + "\n\n" + release.notes
                + "\n\nO APK será verificado antes da instalação. O Android exibirá a confirmação final.";
        AlertDialog.Builder dialog = new AlertDialog.Builder(activity)
                .setTitle("NOVA ATUALIZAÇÃO DISPONÍVEL")
                .setMessage(message)
                .setPositiveButton("ATUALIZAR", (ignored, which) -> downloadAndInstall(activity, release))
                .setNegativeButton("AGORA NÃO", null);
        if (release.htmlUrl != null && !release.htmlUrl.isEmpty()) {
            dialog.setNeutralButton("VER DETALHES", (ignored, which) -> {
                try {
                    activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(release.htmlUrl)));
                } catch (Exception error) {
                    Toast.makeText(activity, "Não foi possível abrir a página da atualização.", Toast.LENGTH_LONG).show();
                }
            });
        }
        dialog.show();
    }

    private static String currentVersionName(Context context) {
        try {
            return context.getPackageManager().getPackageInfo(context.getPackageName(), 0).versionName;
        } catch (Exception ignored) {
            return "desconhecida";
        }
    }

    private static void downloadAndInstall(Activity activity, Release release) {
        if (!DOWNLOADING.compareAndSet(false, true)) {
            Toast.makeText(activity, "Já existe uma atualização em andamento.", Toast.LENGTH_LONG).show();
            return;
        }

        ProgressDialog progress = new ProgressDialog(activity);
        progress.setTitle("ATUALIZANDO CARLBOOTSTRAP");
        progress.setMessage("Conectando ao GitHub privado…");
        progress.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        progress.setIndeterminate(false);
        progress.setMax(100);
        progress.setProgress(0);
        progress.setCancelable(false);
        progress.show();

        Context app = activity.getApplicationContext();
        EXECUTOR.execute(() -> {
            File downloaded = null;
            String failure = null;
            try {
                String token = CarlGitHubLogUploader.tokenForUpdateChecks(app);
                downloaded = downloadApk(app, release, token, value ->
                        MAIN.post(() -> {
                            if (progress.isShowing()) {
                                progress.setMessage("Baixando APK… " + value + "%");
                                progress.setProgress(value);
                            }
                        }));
                verifyDownloadedApk(app, downloaded, release);
            } catch (Exception error) {
                failure = error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
                Log.e(TAG, "Update download or validation failed", error);
                if (downloaded != null) downloaded.delete();
                downloaded = null;
            }

            File ready = downloaded;
            String problem = failure;
            MAIN.post(() -> {
                DOWNLOADING.set(false);
                if (progress.isShowing()) progress.dismiss();
                if (activity.isFinishing() || activity.isDestroyed()) return;
                if (problem != null || ready == null) {
                    new AlertDialog.Builder(activity)
                            .setTitle("NÃO FOI POSSÍVEL ATUALIZAR")
                            .setMessage(problem == null ? "O APK não ficou disponível." : problem)
                            .setPositiveButton("OK", null)
                            .show();
                    return;
                }

                SharedPreferences prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
                prefs.edit().putString(KEY_PENDING_APK, ready.getAbsolutePath()).commit();
                if (Build.VERSION.SDK_INT >= 26 && !app.getPackageManager().canRequestPackageInstalls()) {
                    prefs.edit().putBoolean(KEY_AWAITING_PERMISSION, true).commit();
                    new AlertDialog.Builder(activity)
                            .setTitle("PERMITIR INSTALAÇÃO")
                            .setMessage("O Android precisa permitir que o CARLBOOTSTRAP instale atualizações baixadas por ele. Ative “Permitir desta fonte” na próxima tela e volte ao launcher.")
                            .setPositiveButton("ABRIR CONFIGURAÇÕES", (ignored, which) -> openInstallPermissionSettings(activity))
                            .setNegativeButton("DEPOIS", null)
                            .show();
                } else {
                    beginInstall(app, ready);
                }
            });
        });
    }

    private interface ProgressCallback {
        void onProgress(int percent);
    }

    private static File downloadApk(Context context, Release release, String token,
                                    ProgressCallback callback) throws Exception {
        File directory = new File(context.getCacheDir(), "carl-updates");
        if (!directory.isDirectory() && !directory.mkdirs()) {
            throw new IOException("Não foi possível criar a pasta temporária da atualização.");
        }
        File temporaryArchive = new File(directory, "CARLBOOTSTRAP-update.zip.part");
        File archive = new File(directory, "CARLBOOTSTRAP-update.zip");
        File temporaryApk = new File(directory, "CARLBOOTSTRAP-update.apk.part");
        File completeApk = new File(directory, "CARLBOOTSTRAP-update.apk");
        temporaryArchive.delete();
        archive.delete();
        temporaryApk.delete();
        completeApk.delete();

        URL currentUrl = new URL(API_ROOT + "/actions/artifacts/" + release.artifactId + "/zip");
        boolean includeAuthorization = true;
        HttpURLConnection connection = null;
        try {
            for (int redirect = 0; redirect < 5; redirect++) {
                connection = (HttpURLConnection) currentUrl.openConnection();
                connection.setRequestMethod("GET");
                connection.setConnectTimeout(20000);
                connection.setReadTimeout(60000);
                connection.setUseCaches(false);
                connection.setInstanceFollowRedirects(false);
                connection.setRequestProperty("User-Agent", "CARLBOOTSTRAP-Android-Updater");
                connection.setRequestProperty("Accept", "application/vnd.github+json");
                if (includeAuthorization) {
                    connection.setRequestProperty("Authorization", "Bearer " + token);
                    connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
                }

                int code = connection.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String location = connection.getHeaderField("Location");
                    connection.disconnect();
                    connection = null;
                    if (location == null || location.trim().isEmpty()) {
                        throw new IOException("GitHub retornou redirecionamento sem destino.");
                    }
                    URL redirected = new URL(currentUrl, location);
                    if (!"https".equalsIgnoreCase(redirected.getProtocol())) {
                        throw new IOException("O servidor tentou baixar a atualização sem HTTPS.");
                    }
                    String host = redirected.getHost().toLowerCase(java.util.Locale.ROOT);
                    if (!host.equals("api.github.com")
                            && !host.endsWith(".blob.core.windows.net")
                            && !host.endsWith(".githubusercontent.com")) {
                        throw new IOException("Host de download de artefato não autorizado: " + host);
                    }
                    includeAuthorization = false;
                    currentUrl = redirected;
                    continue;
                }
                if (code != HttpURLConnection.HTTP_OK) {
                    throw new IOException("Download do artefato recusado pelo GitHub (HTTP " + code + ").");
                }

                long declaredLength = connection.getContentLengthLong();
                if (declaredLength > MAX_ARTIFACT_BYTES) throw new IOException("O artefato excede o limite de tamanho.");
                if (declaredLength > 0 && declaredLength != release.artifactSize) {
                    throw new IOException("O tamanho do artefato não corresponde ao informado pelo GitHub.");
                }

                MessageDigest archiveDigest = MessageDigest.getInstance("SHA-256");
                long total = 0L;
                try (InputStream input = connection.getInputStream();
                     FileOutputStream output = new FileOutputStream(temporaryArchive)) {
                    byte[] buffer = new byte[32768];
                    int count;
                    while ((count = input.read(buffer)) != -1) {
                        total += count;
                        if (total > MAX_ARTIFACT_BYTES || total > release.artifactSize) {
                            throw new IOException("O download ultrapassou o tamanho publicado.");
                        }
                        archiveDigest.update(buffer, 0, count);
                        output.write(buffer, 0, count);
                        if (release.artifactSize > 0 && callback != null) {
                            int percent = (int) Math.min(80L, total * 80L / release.artifactSize);
                            callback.onProgress(percent);
                        }
                    }
                    output.flush();
                    output.getFD().sync();
                }

                if (total != release.artifactSize) {
                    throw new IOException("Download incompleto: tamanho recebido diferente do artefato publicado.");
                }
                if (!release.artifactDigest.isEmpty()
                        && !toHex(archiveDigest.digest()).equalsIgnoreCase(release.artifactDigest)) {
                    throw new IOException("SHA-256 do pacote de atualização não confere.");
                }
                if (!temporaryArchive.renameTo(archive)) {
                    throw new IOException("Não foi possível finalizar o pacote de atualização.");
                }
                String expectedApkDigest = extractApkFromArtifact(
                        archive, temporaryApk, callback);
                if (expectedApkDigest.isEmpty()) {
                    throw new IOException("O pacote não contém o checksum do APK.");
                }
                String actualApkDigest = sha256File(temporaryApk);
                if (!actualApkDigest.equalsIgnoreCase(expectedApkDigest)) {
                    throw new IOException("SHA-256 do APK não confere. A instalação foi cancelada.");
                }
                if (!temporaryApk.renameTo(completeApk)) {
                    throw new IOException("Não foi possível finalizar o arquivo APK baixado.");
                }
                archive.delete();
                if (callback != null) callback.onProgress(100);
                return completeApk;
            }
            throw new IOException("O GitHub excedeu o limite de redirecionamentos.");
        } catch (Exception error) {
            temporaryArchive.delete();
            archive.delete();
            temporaryApk.delete();
            throw error;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private static String extractApkFromArtifact(File archive, File target,
                                                  ProgressCallback callback) throws Exception {
        String expectedDigest = "";
        boolean foundApk = false;
        boolean foundChecksum = false;
        long extracted = 0L;
        try (ZipInputStream zip = new ZipInputStream(new FileInputStream(archive))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.isDirectory()) {
                    zip.closeEntry();
                    continue;
                }
                String name = entry.getName();
                if (name.contains("..") || name.startsWith("/") || name.startsWith("\\\\")) {
                    throw new IOException("O artefato contém um caminho inseguro.");
                }

                if (APK_ASSET_NAME.equals(name)) {
                    if (foundApk) throw new IOException("O artefato contém APK duplicado.");
                    foundApk = true;
                    try (FileOutputStream output = new FileOutputStream(target)) {
                        byte[] buffer = new byte[32768];
                        int count;
                        while ((count = zip.read(buffer)) != -1) {
                            extracted += count;
                            if (extracted > MAX_APK_BYTES) {
                                throw new IOException("O APK extraído excede o limite de tamanho.");
                            }
                            output.write(buffer, 0, count);
                            if (callback != null) callback.onProgress(80);
                        }
                        output.flush();
                        output.getFD().sync();
                    }
                } else if ((APK_ASSET_NAME + ".sha256").equals(name)) {
                    if (foundChecksum) throw new IOException("O artefato contém checksum duplicado.");
                    foundChecksum = true;
                    String checksum = readZipEntryLimited(zip, 4096).trim();
                    Matcher matcher = SHA_PATTERN.matcher(checksum);
                    if (!matcher.find()) throw new IOException("O checksum do APK no artefato é inválido.");
                    expectedDigest = matcher.group(1).toLowerCase(java.util.Locale.ROOT);
                }
                zip.closeEntry();
            }
        }
        if (!foundApk || !foundChecksum || !target.isFile() || target.length() <= 0L) {
            throw new IOException("O artefato não contém o APK e o checksum esperados.");
        }
        return expectedDigest;
    }

    private static String readZipEntryLimited(InputStream input, int maxBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[2048];
        int count;
        int total = 0;
        while ((count = input.read(buffer)) != -1) {
            total += count;
            if (total > maxBytes) throw new IOException("Arquivo de metadados excede o limite permitido.");
            out.write(buffer, 0, count);
        }
        return out.toString("UTF-8");
    }

    private static String sha256File(File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream input = new FileInputStream(file)) {
            byte[] buffer = new byte[32768];
            int count;
            while ((count = input.read(buffer)) != -1) digest.update(buffer, 0, count);
        }
        return toHex(digest.digest());
    }

    private static String toHex(byte[] bytes) {
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) out.append(String.format(java.util.Locale.ROOT, "%02x", value & 0xff));
        return out.toString();
    }

    private static void verifyDownloadedApk(Context context, File apk, Release release) throws Exception {
        PackageManager manager = context.getPackageManager();
        int flags = Build.VERSION.SDK_INT >= 28
                ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
        PackageInfo archive = manager.getPackageArchiveInfo(apk.getAbsolutePath(), flags);
        if (archive == null) throw new IOException("O arquivo baixado não é um APK Android válido.");
        if (!context.getPackageName().equals(archive.packageName)) {
            throw new IOException("O APK pertence a outro aplicativo. A instalação foi bloqueada.");
        }
        long archiveVersion = Build.VERSION.SDK_INT >= 28
                ? archive.getLongVersionCode() : archive.versionCode;
        if (archiveVersion != release.versionCode) {
            throw new IOException("A versão interna do APK não corresponde à versão da release.");
        }
        long installedVersion = installedVersionCode(context);
        if (archiveVersion <= installedVersion) {
            throw new IOException("A versão baixada não é mais nova que a instalada.");
        }

        PackageInfo installed = manager.getPackageInfo(context.getPackageName(), flags);
        if (!sameSigningCertificates(installed, archive)) {
            throw new IOException("A assinatura do APK é diferente da instalação atual. Atualização bloqueada para proteger seus dados.");
        }
    }

    @SuppressWarnings("deprecation")
    private static boolean sameSigningCertificates(PackageInfo installed, PackageInfo archive) {
        Signature[] installedSignatures;
        Signature[] archiveSignatures;
        if (Build.VERSION.SDK_INT >= 28) {
            if (installed.signingInfo == null || archive.signingInfo == null) return false;
            installedSignatures = installed.signingInfo.getApkContentsSigners();
            archiveSignatures = archive.signingInfo.getApkContentsSigners();
        } else {
            installedSignatures = installed.signatures;
            archiveSignatures = archive.signatures;
        }
        if (installedSignatures == null || archiveSignatures == null
                || installedSignatures.length == 0
                || installedSignatures.length != archiveSignatures.length) return false;
        Set<String> first = new HashSet<>();
        Set<String> second = new HashSet<>();
        for (Signature signature : installedSignatures) first.add(signature.toCharsString());
        for (Signature signature : archiveSignatures) second.add(signature.toCharsString());
        return first.equals(second);
    }

    private static void openInstallPermissionSettings(Activity activity) {
        try {
            Intent settings = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + activity.getPackageName()));
            activity.startActivity(settings);
        } catch (Exception error) {
            try {
                activity.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + activity.getPackageName())));
            } catch (Exception fallback) {
                Toast.makeText(activity, "Abra as configurações do Android e permita instalar apps desta fonte.", Toast.LENGTH_LONG).show();
            }
        }
    }

    /** Called from CarlMenuActivity.onResume after the user returns from Android settings. */
    public static void resumePendingInstall(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (!prefs.getBoolean(KEY_AWAITING_PERMISSION, false)) return;
        if (Build.VERSION.SDK_INT >= 26 && !context.getPackageManager().canRequestPackageInstalls()) return;

        String path = prefs.getString(KEY_PENDING_APK, "");
        File apk = path.isEmpty() ? null : new File(path);
        if (apk == null || !apk.isFile()) {
            prefs.edit().remove(KEY_PENDING_APK).putBoolean(KEY_AWAITING_PERMISSION, false).apply();
            return;
        }
        prefs.edit().putBoolean(KEY_AWAITING_PERMISSION, false).apply();
        beginInstall(context.getApplicationContext(), apk);
    }

    private static void beginInstall(Context context, File apk) {
        EXECUTOR.execute(() -> {
            try {
                PackageInstaller installer = context.getPackageManager().getPackageInstaller();
                PackageInstaller.SessionParams params =
                        new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                params.setAppPackageName(context.getPackageName());
                params.setSize(apk.length());
                if (Build.VERSION.SDK_INT >= 31) {
                    params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED);
                }

                int sessionId = installer.createSession(params);
                try (PackageInstaller.Session session = installer.openSession(sessionId);
                     FileInputStream input = new FileInputStream(apk);
                     OutputStream output = session.openWrite("base.apk", 0, apk.length())) {
                    byte[] buffer = new byte[32768];
                    int count;
                    while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
                    session.fsync(output);
                    Intent callback = new Intent(context, CarlUpdateInstallReceiver.class);
                    callback.setAction(ACTION_INSTALL_STATUS);
                    int pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT;
                    if (Build.VERSION.SDK_INT >= 31) pendingFlags |= PendingIntent.FLAG_MUTABLE;
                    PendingIntent pending = PendingIntent.getBroadcast(
                            context, sessionId, callback, pendingFlags);
                    session.commit(pending.getIntentSender());
                }
                Log.i(TAG, "PackageInstaller session committed for " + context.getPackageName());
            } catch (Exception error) {
                Log.e(TAG, "Could not start Android package installation", error);
                MAIN.post(() -> Toast.makeText(context,
                        "Não foi possível abrir o instalador: " + error.getMessage(),
                        Toast.LENGTH_LONG).show());
            }
        });
    }

    static void onInstallStatus(Context context, Intent intent) {
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirmation;
            if (Build.VERSION.SDK_INT >= 33) {
                confirmation = intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent.class);
            } else {
                confirmation = intent.getParcelableExtra(Intent.EXTRA_INTENT);
            }
            if (confirmation != null) {
                confirmation.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(confirmation);
            }
        } else if (status == PackageInstaller.STATUS_SUCCESS) {
            Toast.makeText(context, "Atualização do CARLBOOTSTRAP instalada.", Toast.LENGTH_LONG).show();
            clearPendingFile(context, true);
        } else {
            String message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
            if (message == null || message.trim().isEmpty()) message = "código " + status;
            Toast.makeText(context, "A instalação foi recusada pelo Android: " + message,
                    Toast.LENGTH_LONG).show();
            clearPendingFile(context, true);
        }
    }

    private static void clearPendingFile(Context context, boolean delete) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String path = prefs.getString(KEY_PENDING_APK, "");
        if (delete && !path.isEmpty()) new File(path).delete();
        prefs.edit().remove(KEY_PENDING_APK).putBoolean(KEY_AWAITING_PERMISSION, false).apply();
    }
}
