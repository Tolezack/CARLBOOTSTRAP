package git.artdeell.dnbootstrap;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Reads the framework requirement and validates an ARM64/Bionic shared runtime. */
public final class CarlRuntimeSupport {
    private CarlRuntimeSupport() { }

    public static final class Requirement {
        public final String framework;
        public final String version;
        public final int major;
        public final int minor;
        public final int patch;
        public final boolean applyPatches;
        public final String rollForward;

        Requirement(String framework, String version, int major, int minor, int patch,
                    boolean applyPatches, String rollForward) {
            this.framework = framework;
            this.version = version;
            this.major = major;
            this.minor = minor;
            this.patch = patch;
            this.applyPatches = applyPatches;
            this.rollForward = rollForward;
        }

        public String channel() { return major + "." + minor; }

        public boolean accepts(String candidate) {
            int[] parsed = parseVersion(candidate);
            if (parsed == null || parsed[0] != major || parsed[1] != minor) return false;
            if (!applyPatches || "Disable".equalsIgnoreCase(rollForward))
                return parsed[2] == patch;
            return parsed[2] >= patch;
        }
    }

    public static File gameDir(Context context) {
        return CarlInstances.gameDir(context);
    }

    public static Requirement readRequirement(File gameDir) throws IOException {
        File config = new File(gameDir, "Vintagestory.runtimeconfig.json");
        if (!config.isFile()) throw new IOException(
                "Não encontrei Vintagestory.runtimeconfig.json na instalação escolhida.");
        if (config.length() <= 0 || config.length() > 256 * 1024)
            throw new IOException("runtimeconfig.json vazio ou maior que 256 KiB.");

        byte[] bytes = new byte[(int) config.length()];
        try (FileInputStream input = new FileInputStream(config)) {
            int offset = 0;
            while (offset < bytes.length) {
                int count = input.read(bytes, offset, bytes.length - offset);
                if (count < 0) break;
                offset += count;
            }
            if (offset != bytes.length) throw new IOException("runtimeconfig.json incompleto.");
        } catch (IOException e) {
            throw new IOException("Não foi possível ler runtimeconfig.json: " + e.getMessage(), e);
        }

        try {
            JSONObject options = new JSONObject(new String(bytes, StandardCharsets.UTF_8))
                    .getJSONObject("runtimeOptions");
            JSONObject framework = options.optJSONObject("framework");
            String frameworkName = framework == null ? "" :
                    framework.optString("name", "Microsoft.NETCore.App");

            if (framework == null) {
                JSONArray frameworks = options.optJSONArray("frameworks");
                if (frameworks != null) {
                    for (int i = 0; i < frameworks.length(); i++) {
                        JSONObject item = frameworks.optJSONObject(i);
                        if (item != null && "Microsoft.NETCore.App".equals(
                                item.optString("name", ""))) {
                            framework = item;
                            frameworkName = "Microsoft.NETCore.App";
                            break;
                        }
                    }
                }
            }

            if (framework == null) throw new IOException(
                    "O runtimeconfig não declara Microsoft.NETCore.App.");
            if (!"Microsoft.NETCore.App".equals(frameworkName))
                throw new IOException("Framework não suportado: " + frameworkName);

            String version = framework.optString("version", "").trim();
            int[] parsed = parseVersion(version);
            if (parsed == null) throw new IOException(
                    "Versão .NET inválida no runtimeconfig: " + version);
            if (parsed[0] < 6 || parsed[0] > 99)
                throw new IOException("Versão .NET fora da faixa suportada: " + version);

            boolean applyPatches = framework.optBoolean("applyPatches",
                    options.optBoolean("applyPatches", true));
            String rollForward = framework.optString("rollForward",
                    options.optString("rollForward", "Minor"));
            return new Requirement(frameworkName, version, parsed[0], parsed[1], parsed[2],
                    applyPatches, rollForward);
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("Não foi possível interpretar runtimeconfig.json: "
                    + e.getMessage(), e);
        }
    }

    public static int requiredMajor(File gameDir) {
        try { return readRequirement(gameDir).major; }
        catch (IOException e) { return -1; }
    }

    public static File runtime(Context context, int major) {
        return runtime(context.getFilesDir(), major);
    }

    public static File runtime(File baseDir, int major) {
        if (major < 6) throw new IllegalArgumentException("Unsupported .NET major: " + major);
        return new File(baseDir, major == 8 ? "dotnet-runtime" : "dotnet-runtime" + major);
    }

    public static boolean hasRequiredLibraries(File root, int major) {
        return installedVersion(root, major, -1) != null;
    }

    public static boolean hasRequiredLibraries(File root, Requirement requirement) {
        return installedVersion(root, requirement) != null;
    }

    public static String installedVersion(File root, int major, int minor) {
        if (root == null || !root.isDirectory()) return null;
        File shared = new File(root, "shared/Microsoft.NETCore.App");
        File[] versions = shared.listFiles();
        if (versions == null) return null;
        List<String> valid = new ArrayList<>();
        for (File versionDir : versions) {
            int[] parsed = parseVersion(versionDir.getName());
            if (parsed == null || parsed[0] != major || (minor >= 0 && parsed[1] != minor))
                continue;
            if (hasMatchingNativeFiles(root, versionDir.getName())) valid.add(versionDir.getName());
        }
        if (valid.isEmpty()) return null;
        Collections.sort(valid, CarlRuntimeSupport::compareVersions);
        return valid.get(valid.size() - 1);
    }

    public static String installedVersion(File root, Requirement requirement) {
        String candidate = installedVersion(root, requirement.major, requirement.minor);
        return candidate != null && requirement.accepts(candidate) ? candidate : null;
    }

    private static boolean hasMatchingNativeFiles(File root, String version) {
        File fxr = new File(new File(root, "host/fxr"), version);
        File framework = new File(new File(root, "shared/Microsoft.NETCore.App"), version);
        File hostfxr = new File(fxr, "libhostfxr.so");
        File coreclr = new File(framework, "libcoreclr.so");
        File hostpolicy = new File(framework, "libhostpolicy.so");
        if (!isArm64(hostfxr) || !isArm64(coreclr) || !isArm64(hostpolicy)) return false;
        // Reject common glibc markers. This is an additional guard, not a proof
        // that every native dependency is compatible with the Android device.
        return !looksGlibc(hostfxr) && !looksGlibc(coreclr) && !looksGlibc(hostpolicy);
    }

    public static boolean isArm64(File file) {
        if (file == null || !file.isFile()) return false;
        try (FileInputStream input = new FileInputStream(file)) {
            byte[] header = new byte[20];
            int offset = 0;
            while (offset < header.length) {
                int count = input.read(header, offset, header.length - offset);
                if (count < 0) return false;
                offset += count;
            }
            return (header[0] & 255) == 127 && header[1] == 'E' &&
                    header[2] == 'L' && header[3] == 'F' &&
                    header[4] == 2 && header[5] == 1 &&
                    (header[18] & 255) == 183 && header[19] == 0;
        } catch (IOException e) {
            return false;
        }
    }

    private static boolean looksGlibc(File file) {
        byte[][] patterns = {
                "libc.so.6".getBytes(StandardCharsets.US_ASCII),
                "libdl.so.2".getBytes(StandardCharsets.US_ASCII),
                "GLIBC_2.".getBytes(StandardCharsets.US_ASCII),
                "ld-linux-aarch64".getBytes(StandardCharsets.US_ASCII)
        };
        byte[] buffer = new byte[32768 + 32];
        try (FileInputStream input = new FileInputStream(file)) {
            int carry = 0;
            int count;
            while ((count = input.read(buffer, carry, 32768)) > 0) {
                int end = carry + count;
                for (byte[] pattern : patterns) {
                    outer:
                    for (int i = 0; i <= end - pattern.length; i++) {
                        for (int j = 0; j < pattern.length; j++) {
                            if (buffer[i + j] != pattern[j]) continue outer;
                        }
                        return true;
                    }
                }
                carry = Math.min(32, end);
                System.arraycopy(buffer, end - carry, buffer, 0, carry);
            }
        } catch (IOException e) {
            return true;
        }
        return false;
    }

    static int[] parseVersion(String value) {
        if (value == null) return null;
        String[] parts = value.trim().split("\\.", 4);
        if (parts.length < 3) return null;
        try {
            int major = Integer.parseInt(parts[0]);
            int minor = Integer.parseInt(parts[1]);
            String patchPart = parts[2].replaceAll("[^0-9].*$", "");
            int patch = Integer.parseInt(patchPart);
            if (major < 0 || minor < 0 || patch < 0) return null;
            return new int[]{major, minor, patch};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static int compareVersions(String left, String right) {
        int[] a = parseVersion(left);
        int[] b = parseVersion(right);
        if (a == null || b == null) return left.compareTo(right);
        for (int i = 0; i < 3; i++) {
            if (a[i] != b[i]) return Integer.compare(a[i], b[i]);
        }
        return 0;
    }
}
