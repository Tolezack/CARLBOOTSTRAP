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

/**
 * Authenticated, integrity-checked self-updater using a private Git update branch.
 * Android still owns the final install confirmation.
 */
public final class CarlUpdateManager {
    private static final String TAG = "CARLBOOTSTRAP-Update";
    private static final String OWNER = "Tolezack";
    private static final String REPOSITORY = "CARLBOOTSTRAP";
    private static final String API_ROOT = "https://api.github.com/repos/" + OWNER + "/" + REPOSITORY;
    private static final String APK_ASSET_NAME = "CARLBOOTSTRAP-ARM64-piloto.apk";
    private static final String UPDATE_BRANCH = "updates";
    private static final String ACTION_INSTALL_STATUS = "org.carlbootstrap.arm64test.CARL_UPDATE_INSTALL_STATUS";
    private static final String PREFS = "carl_launcher_updates";
    private static final String KEY_PENDING_APK = "pending_apk_path";
    private static final String KEY_AWAITING_PERMISSION = "awaiting_install_permission";
    private static final String KEY_TOKEN_HINT_SHOWN = "token_hint_shown";
    private static final long MAX_APK_BYTES = 220L * 1024L * 1024L;
    private static final int MAX_JSON_BYTES = 5 * 1024 * 1024;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "CARLBOOTSTRAP-Updater");
        thread.setDaemon(true);
        return thread;
    });
    private static final AtomicBoolean CHECKING = new AtomicBoolean(false);
    private static final AtomicBoolean DOWNLOADING = new AtomicBoolean(false);

    private CarlUpdateManager() {
    }

    private static final class Release {
        final long buildNumber;
        final long versionCode;
        final String versionName;
        final long apkSize;
        final String sha256;
        final String headSha;
        final String notes;
        final String htmlUrl;

        Release(long buildNumber, long apkSize, String sha256, String headSha, String notes) {
            this.buildNumber = buildNumber;
            this.versionCode = 1000L + buildNumber;
            this.versionName = "2.0." + buildNumber;
            this.apkSize = apkSize;
            this.sha256 = sha256;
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
                            .setMessage("O repositório do CARLBOOTSTRAP é privado. Para verificar novas versões, configure o token GitHub na seção de diagnóstico do launcher, em “CONFIGURAR ENVIO AUTOMÁTICO”. O token precisa ter Contents: Read no repositório CARLBOOTSTRAP. Ele fica criptografado no aparelho.")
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
                Log.w(TAG, "Could not check private update branch: " + error.getMessage());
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
        String address = API_ROOT + "/contents/update.json?ref=" + UPDATE_BRANCH;
        JSONObject file = new JSONObject(requestJson(address, token));
        String encoded = file.optString("content", "").replaceAll("\\s", "");
        if (encoded.isEmpty() || !"base64".equalsIgnoreCase(file.optString("encoding", ""))) {
            throw new IOException("O manifesto de atualização está vazio ou inválido.");
        }

        byte[] bytes = Base64.decode(encoded, Base64.DEFAULT);
        JSONObject update = new JSONObject(new String(bytes, java.nio.charset.StandardCharsets.UTF_8));
        long build = update.optLong("build", -1L);
        long versionCode = update.optLong("versionCode", -1L);
        String versionName = update.optString("versionName", "");
        long apkSize = update.optLong("apkSize", -1L);
        String apkName = update.optString("apk", "");
        String digest = update.optString("sha256", "").toLowerCase(java.util.Locale.ROOT);
        String headSha = update.optString("commit", "");
        String notes = update.optString("notes", "");

        if (build < 1L || build > 2_000_000_000L
                || versionCode != 1000L + build
                || !versionName.equals("2.0." + build)
                || !APK_ASSET_NAME.equals(apkName)
                || apkSize <= 0L || apkSize > MAX_APK_BYTES
                || !digest.matches("(?i)[a-f0-9]{64}")
                || !headSha.matches("(?i)[a-f0-9]{40}")) {
            throw new IOException("O manifesto da atualização contém dados incompatíveis.");
        }

        String cleanNotes = cleanReleaseNotes(notes);
        return new Release(build, apkSize, digest, headSha, cleanNotes);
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
        File temporary = new File(directory, "CARLBOOTSTRAP-update.apk.part");
        File complete = new File(directory, "CARLBOOTSTRAP-update.apk");
        temporary.delete();
        complete.delete();

        URL currentUrl = new URL(API_ROOT + "/contents/" + APK_ASSET_NAME + "?ref=" + UPDATE_BRANCH);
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
                connection.setRequestProperty("Accept", "application/vnd.github.raw+json");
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
                            && !host.equals("raw.githubusercontent.com")
                            && !host.equals("github.com")
                            && !host.endsWith(".githubusercontent.com")) {
                        throw new IOException("Host de download não autorizado: " + host);
                    }
                    includeAuthorization = false;
                    currentUrl = redirected;
                    continue;
                }
                if (code != HttpURLConnection.HTTP_OK) {
                    throw new IOException("Download do APK recusado pelo GitHub (HTTP " + code + ").");
                }

                long declaredLength = connection.getContentLengthLong();
                if (declaredLength > MAX_APK_BYTES) {
                    throw new IOException("O APK excede o limite de tamanho.");
                }
                if (declaredLength > 0L && declaredLength != release.apkSize) {
                    throw new IOException("O tamanho do APK não corresponde ao manifesto.");
                }

                MessageDigest digest = MessageDigest.getInstance("SHA-256");
                long total = 0L;
                try (InputStream input = connection.getInputStream();
                     FileOutputStream output = new FileOutputStream(temporary)) {
                    byte[] buffer = new byte[32768];
                    int count;
                    while ((count = input.read(buffer)) != -1) {
                        total += count;
                        if (total > MAX_APK_BYTES || total > release.apkSize) {
                            throw new IOException("O download ultrapassou o tamanho publicado.");
                        }
                        digest.update(buffer, 0, count);
                        output.write(buffer, 0, count);
                        if (release.apkSize > 0L && callback != null) {
                            int percent = (int) Math.min(100L, total * 100L / release.apkSize);
                            callback.onProgress(percent);
                        }
                    }
                    output.flush();
                    output.getFD().sync();
                }

                if (total != release.apkSize) {
                    throw new IOException("Download incompleto: tamanho diferente do manifesto.");
                }
                if (!toHex(digest.digest()).equalsIgnoreCase(release.sha256)) {
                    throw new IOException("SHA-256 do APK não confere. A instalação foi cancelada.");
                }
                if (!temporary.renameTo(complete)) {
                    throw new IOException("Não foi possível finalizar o arquivo APK baixado.");
                }
                return complete;
            }
            throw new IOException("O GitHub excedeu o limite de redirecionamentos.");
        } catch (Exception error) {
            temporary.delete();
            throw error;
        } finally {
            if (connection != null) connection.disconnect();
        }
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
            PackageInstaller installer = null;
            int sessionId = -1;
            try {
                installer = context.getPackageManager().getPackageInstaller();
                PackageInstaller.SessionParams params =
                        new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                params.setAppPackageName(context.getPackageName());
                params.setSize(apk.length());
                if (Build.VERSION.SDK_INT >= 31) {
                    params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED);
                }

                sessionId = installer.createSession(params);
                try (PackageInstaller.Session session = installer.openSession(sessionId)) {
                    // PackageInstaller rejects commit while any openWrite stream is still open.
                    // The helper returns only after both the source APK and session output close.
                    copyApkIntoSession(session, apk);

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
                if (installer != null && sessionId >= 0) {
                    try {
                        installer.abandonSession(sessionId);
                    } catch (Exception cleanupError) {
                        Log.w(TAG, "Could not abandon failed installer session " + sessionId,
                                cleanupError);
                    }
                }
                Log.e(TAG, "Could not start Android package installation", error);
                MAIN.post(() -> Toast.makeText(context,
                        "Não foi possível abrir o instalador: " + error.getMessage(),
                        Toast.LENGTH_LONG).show());
            }
        });
    }

    /** Closes the APK source and PackageInstaller output before Session.commit(). */
    private static void copyApkIntoSession(PackageInstaller.Session session, File apk)
            throws IOException {
        try (FileInputStream input = new FileInputStream(apk);
             OutputStream output = session.openWrite("base.apk", 0, apk.length())) {
            byte[] buffer = new byte[32768];
            int count;
            while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
            session.fsync(output);
        }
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
