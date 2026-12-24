package git.artdeell.dnbootstrap;

import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;
import java.util.zip.GZIPInputStream;

/**
 * Downloads the official Microsoft linux-bionic-arm64 runtime matching the
 * framework declared by the selected game's runtimeconfig.json.
 *
 * Downloads are SHA-512 verified before extraction. Extraction happens in a
 * staging directory and the previous runtime is kept until validation passes.
 */
public final class CarlRuntimeInstaller {
    private static final String RELEASES_BASE =
            "https://builds.dotnet.microsoft.com/dotnet/release-metadata/";
    private static final String MICROSOFT_HOST = "builds.dotnet.microsoft.com";
    private static final long MAX_METADATA_BYTES = 16L * 1024L * 1024L;
    private static final long MAX_DOWNLOAD_BYTES = 350L * 1024L * 1024L;
    private static final long MAX_EXTRACTED_BYTES = 1500L * 1024L * 1024L;
    private static final int MAX_ENTRIES = 30000;

    private CarlRuntimeInstaller() { }

    private static final class RuntimeAsset {
        final String version;
        final String url;
        final String sha512;
        RuntimeAsset(String version, String url, String sha512) {
            this.version = version;
            this.url = url;
            this.sha512 = sha512;
        }
    }

    public static synchronized String ensureRuntime(File baseDir, File gameDir)
            throws IOException {
        if (baseDir == null || gameDir == null)
            throw new IOException("Pasta da instalação não informada.");
        if (!baseDir.isDirectory() && !baseDir.mkdirs())
            throw new IOException("Não foi possível criar a pasta de dados.");

        CarlRuntimeSupport.Requirement requirement =
                CarlRuntimeSupport.readRequirement(gameDir);
        File target = CarlRuntimeSupport.runtime(baseDir, requirement.major);
        String installed = CarlRuntimeSupport.installedVersion(target, requirement);
        if (installed != null) return installed;

        RuntimeAsset asset = findLatestAsset(requirement);
        File archive = new File(baseDir, ".carl-dotnet-" + requirement.channel() + ".tar.gz.part");
        File staging = new File(baseDir, ".carl-dotnet-" + requirement.major + "-staging");
        File backup = new File(baseDir, ".carl-dotnet-" + requirement.major + "-previous");

        deleteTree(archive);
        deleteTree(staging);
        if (!staging.mkdirs()) throw new IOException("Não foi possível criar a pasta temporária do .NET.");

        try {
            downloadAndVerify(asset, archive);
            extractRuntime(archive, staging);
            String unpacked = CarlRuntimeSupport.installedVersion(staging, requirement);
            if (unpacked == null) {
                throw new IOException("O pacote oficial foi extraído, mas não contém hostfxr, "
                        + "hostpolicy e CoreCLR ARM64/Bionic compatíveis com .NET "
                        + requirement.channel() + ".");
            }

            deleteTree(backup);
            boolean hadPrevious = target.exists();
            if (hadPrevious && !target.renameTo(backup))
                throw new IOException("Não foi possível preservar o runtime anterior.");
            if (!staging.renameTo(target)) {
                if (hadPrevious) backup.renameTo(target);
                throw new IOException("Não foi possível ativar o novo runtime.");
            }

            String active = CarlRuntimeSupport.installedVersion(target, requirement);
            if (active == null) {
                deleteTree(target);
                if (hadPrevious) backup.renameTo(target);
                throw new IOException("O runtime instalado falhou na validação final; a versão anterior foi restaurada.");
            }
            deleteTree(backup);
            return active;
        } finally {
            deleteTree(archive);
            deleteTree(staging);
        }
    }

    /**
     * Imports a user-provided Bionic ARM64 runtime for channels where Microsoft
     * does not publish the linux-bionic-arm64 asset. The selected game's
     * runtimeconfig is still authoritative; an unrelated major/minor is rejected.
     */
    public static synchronized String importLocalRuntime(File baseDir, File gameDir,
                                                           InputStream packageStream)
            throws IOException {
        if (baseDir == null || gameDir == null || packageStream == null)
            throw new IOException("Arquivo ou pasta da instalação não informado.");
        if (!baseDir.isDirectory() && !baseDir.mkdirs())
            throw new IOException("Não foi possível criar a pasta de dados.");

        CarlRuntimeSupport.Requirement requirement =
                CarlRuntimeSupport.readRequirement(gameDir);
        File target = CarlRuntimeSupport.runtime(baseDir, requirement.major);
        File staging = new File(baseDir, ".carl-local-dotnet-" + requirement.major + "-staging");
        File backup = new File(baseDir, ".carl-local-dotnet-" + requirement.major + "-previous");
        deleteTree(staging);
        if (!staging.mkdirs()) throw new IOException("Não foi possível criar a pasta temporária do runtime.");

        try (InputStream raw = packageStream) {
            extractRuntime(raw, staging);
            String imported = CarlRuntimeSupport.installedVersion(staging, requirement);
            if (imported == null) {
                throw new IOException("O pacote importado não corresponde ao .NET "
                        + requirement.version + " ou não contém hostfxr, hostpolicy e CoreCLR "
                        + "ARM64/Bionic na mesma versão. O runtime anterior foi preservado.");
            }

            deleteTree(backup);
            boolean hadPrevious = target.exists();
            if (hadPrevious && !target.renameTo(backup))
                throw new IOException("Não foi possível preservar o runtime anterior.");
            if (!staging.renameTo(target)) {
                if (hadPrevious) backup.renameTo(target);
                throw new IOException("Não foi possível ativar o runtime importado.");
            }

            String active = CarlRuntimeSupport.installedVersion(target, requirement);
            if (active == null) {
                deleteTree(target);
                if (hadPrevious) backup.renameTo(target);
                throw new IOException("O runtime importado falhou na validação final; "
                        + "a versão anterior foi restaurada.");
            }
            deleteTree(backup);
            return active;
        } finally {
            deleteTree(staging);
        }
    }

    private static RuntimeAsset findLatestAsset(CarlRuntimeSupport.Requirement requirement)
            throws IOException {
        String metadataUrl = RELEASES_BASE + requirement.channel() + "/releases.json";
        JSONObject metadata = readJson(metadataUrl);
        JSONArray releases = metadata.optJSONArray("releases");
        if (releases == null) throw new IOException(
                "Os metadados oficiais do .NET não contêm a lista de releases.");

        RuntimeAsset best = null;
        for (int i = 0; i < releases.length(); i++) {
            JSONObject item = releases.optJSONObject(i);
            if (item == null) continue;
            JSONObject runtime = item.optJSONObject("runtime");
            if (runtime == null) {
                JSONObject release = item.optJSONObject("release");
                if (release != null) runtime = release.optJSONObject("runtime");
            }
            if (runtime == null) continue;

            String version = runtime.optString("version", "");
            if (version.isEmpty()) {
                JSONObject release = item.optJSONObject("release");
                if (release == null) release = new JSONObject();
                version = release.optString("release-version",
                        item.optString("release-version", ""));
            }
            // Stable games must never receive an old preview/RC runtime just because
            // a prerelease channel happens to publish a Bionic asset.
            if (version.contains("-") || version.contains("+")) continue;
            if (!sameChannel(version, requirement)) continue;
            if (!requirement.accepts(version)) continue;

            JSONArray files = runtime.optJSONArray("files");
            if (files == null) continue;
            for (int n = 0; n < files.length(); n++) {
                JSONObject file = files.optJSONObject(n);
                if (file == null) continue;
                String rid = file.optString("rid", "");
                String name = file.optString("name", "");
                if (!"linux-bionic-arm64".equals(rid) ||
                        !"dotnet-runtime-linux-bionic-arm64.tar.gz".equals(name)) continue;

                String url = file.optString("url", "");
                String hash = file.optString("hash", "").toLowerCase(Locale.ROOT);
                validateMicrosoftUrl(url);
                if (!isSha512(hash)) throw new IOException(
                        "Os metadados oficiais não forneceram um SHA-512 válido para " + version + ".");
                RuntimeAsset candidate = new RuntimeAsset(version, url, hash);
                if (best == null || CarlRuntimeSupport.compareVersions(
                        candidate.version, best.version) > 0) best = candidate;
            }
        }

        if (best == null) {
            throw new IOException("A Microsoft não publicou um runtime linux-bionic-arm64 "
                    + "compatível com .NET " + requirement.channel()
                    + " e a política de roll-forward desta instalação.");
        }
        return best;
    }

    private static boolean sameChannel(String version,
            CarlRuntimeSupport.Requirement requirement) {
        int[] parsed = CarlRuntimeSupport.parseVersion(version);
        return parsed != null && parsed[0] == requirement.major &&
                parsed[1] == requirement.minor;
    }

    private static JSONObject readJson(String address) throws IOException {
        validateMicrosoftUrl(address);
        HttpURLConnection connection = open(address);
        try {
            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK)
                throw new IOException("Falha ao consultar metadados .NET (HTTP "
                        + connection.getResponseCode() + ").");
            byte[] data = readLimited(connection.getInputStream(), MAX_METADATA_BYTES);
            try {
                return new JSONObject(new String(data, StandardCharsets.UTF_8));
            } catch (Exception e) {
                throw new IOException("Metadados oficiais do .NET retornaram JSON inválido.", e);
            }
        } finally {
            connection.disconnect();
        }
    }

    private static void downloadAndVerify(RuntimeAsset asset, File output) throws IOException {
        validateMicrosoftUrl(asset.url);
        HttpURLConnection connection = open(asset.url);
        try {
            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK)
                throw new IOException("Falha ao baixar runtime .NET (HTTP "
                        + connection.getResponseCode() + ").");
            int expectedSize = connection.getContentLength();
            if (expectedSize > MAX_DOWNLOAD_BYTES)
                throw new IOException("O pacote .NET ultrapassa o limite de download permitido.");

            MessageDigest digest = sha512();
            long total = 0;
            try (InputStream input = connection.getInputStream();
                 FileOutputStream out = new FileOutputStream(output)) {
                byte[] buffer = new byte[128 * 1024];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    total += count;
                    if (total > MAX_DOWNLOAD_BYTES)
                        throw new IOException("O pacote .NET ultrapassou 350 MiB.");
                    digest.update(buffer, 0, count);
                    out.write(buffer, 0, count);
                }
                out.getFD().sync();
            }
            String actual = toHex(digest.digest());
            if (!asset.sha512.equalsIgnoreCase(actual))
                throw new IOException("SHA-512 incorreto: o download foi descartado.");
        } finally {
            connection.disconnect();
        }
    }

    private static void extractRuntime(File archive, File destination) throws IOException {
        try (InputStream raw = new FileInputStream(archive)) {
            extractRuntime(raw, destination);
        }
    }

    private static void extractRuntime(InputStream raw, File destination) throws IOException {
        long total = 0;
        int entries = 0;
        String root = destination.getCanonicalPath();
        String prefix = root + File.separator;

        try (TarArchiveInputStream tar = new TarArchiveInputStream(new GZIPInputStream(raw))) {
            TarArchiveEntry entry;
            while ((entry = tar.getNextTarEntry()) != null) {
                if (++entries > MAX_ENTRIES)
                    throw new IOException("O pacote .NET contém arquivos demais.");
                if (!entry.isDirectory() && !entry.isFile())
                    throw new IOException("O pacote .NET contém link ou tipo de arquivo não permitido.");

                String name = entry.getName();
                while (name.startsWith("./")) name = name.substring(2);
                if (name.isEmpty() && entry.isDirectory()) continue;
                if (name.startsWith("/") || name.indexOf('\\') >= 0)
                    throw new IOException("Caminho inseguro no pacote .NET.");

                File target = new File(destination, name).getCanonicalFile();
                String absolute = target.getPath();
                if (!absolute.startsWith(prefix)) {
                    if (absolute.equals(root) && entry.isDirectory()) continue;
                    throw new IOException("O pacote .NET tentou gravar fora da pasta temporária.");
                }

                if (entry.isDirectory()) {
                    if (!target.isDirectory() && !target.mkdirs())
                        throw new IOException("Não foi possível criar pasta do runtime.");
                    continue;
                }

                File parent = target.getParentFile();
                if (!parent.isDirectory() && !parent.mkdirs())
                    throw new IOException("Não foi possível criar pasta para biblioteca .NET.");

                try (FileOutputStream out = new FileOutputStream(target)) {
                    byte[] buffer = new byte[64 * 1024];
                    int count;
                    long fileBytes = 0;
                    while ((count = tar.read(buffer)) != -1) {
                        fileBytes += count;
                        total += count;
                        if (total > MAX_EXTRACTED_BYTES)
                            throw new IOException("O runtime extraído ultrapassou 1,5 GiB.");
                        out.write(buffer, 0, count);
                    }
                    if (entry.getSize() >= 0 && fileBytes != entry.getSize())
                        throw new IOException("Arquivo truncado dentro do pacote .NET: " + name);
                }
                if ((entry.getMode() & 0111) != 0) target.setExecutable(true, false);
                target.setReadable(true, false);
            }
        }
    }

    private static HttpURLConnection open(String address) throws IOException {
        URL url = new URL(address);
        validateMicrosoftUrl(url.toString());
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setConnectTimeout(20000);
        connection.setReadTimeout(60000);
        connection.setInstanceFollowRedirects(true);
        connection.setRequestProperty("User-Agent", "CARLBOOTSTRAP-Android/2.0");
        connection.setRequestProperty("Accept", "*/*");
        return connection;
    }

    private static void validateMicrosoftUrl(String address) throws IOException {
        try {
            URL url = new URL(address);
            if (!"https".equalsIgnoreCase(url.getProtocol()) ||
                    !MICROSOFT_HOST.equalsIgnoreCase(url.getHost()))
                throw new IOException("URL de runtime não autorizada: origem fora do servidor oficial da Microsoft.");
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("URL de runtime inválida.", e);
        }
    }

    private static byte[] readLimited(InputStream input, long maximum) throws IOException {
        try (InputStream in = input; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[32 * 1024];
            long total = 0;
            int count;
            while ((count = in.read(buffer)) != -1) {
                total += count;
                if (total > maximum) throw new IOException("Metadados do .NET excedem o limite permitido.");
                out.write(buffer, 0, count);
            }
            return out.toByteArray();
        }
    }

    private static MessageDigest sha512() throws IOException {
        try { return MessageDigest.getInstance("SHA-512"); }
        catch (NoSuchAlgorithmException e) { throw new IOException("SHA-512 não disponível no Android.", e); }
    }

    private static boolean isSha512(String value) {
        if (value == null || value.length() != 128) return false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'))) return false;
        }
        return true;
    }

    private static String toHex(byte[] bytes) {
        final char[] digits = "0123456789abcdef".toCharArray();
        char[] result = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int value = bytes[i] & 255;
            result[i * 2] = digits[value >>> 4];
            result[i * 2 + 1] = digits[value & 15];
        }
        return new String(result);
    }

    private static void deleteTree(File file) throws IOException {
        if (file == null || !file.exists()) return;
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) for (File child : children) deleteTree(child);
        }
        if (!file.delete()) throw new IOException("Não foi possível remover " + file.getName());
    }
}
