package git.artdeell.dnbootstrap;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** CARLBOOTSTRAP owned code: diagnostics and optional separate Android ARM64 .NET 10 root. */
public final class CarlRuntimeSupport {
    private CarlRuntimeSupport() { }
    public static File gameDir(Context c) { return new File(c.getFilesDir(), "vs/vintagestory"); }
    public static int requiredMajor(File gameDir) {
        File json = new File(gameDir, "Vintagestory.runtimeconfig.json");
        if (!json.isFile()) return -1;
        try (FileInputStream in = new FileInputStream(json)) {
            byte[] bytes = new byte[(int)Math.min(json.length(), 256 * 1024)];
            int pos = 0, n;
            while (pos < bytes.length && (n = in.read(bytes, pos, bytes.length - pos)) > 0) pos += n;
            JSONObject options = new JSONObject(new String(bytes, 0, pos, StandardCharsets.UTF_8))
                    .getJSONObject("runtimeOptions");
            JSONObject fw = options.optJSONObject("framework");
            if (fw == null) {
                JSONArray list = options.optJSONArray("frameworks");
                if (list != null) {
                    for (int i = 0; i < list.length(); i++) {
                        JSONObject item = list.optJSONObject(i);
                        if (item != null && "Microsoft.NETCore.App".equals(item.optString("name"))) { fw = item; break; }
                    }
                    if (fw == null && list.length() > 0) fw = list.optJSONObject(0);
                }
            }
            if (fw == null) return -1;
            String version = fw.optString("version", "");
            return Integer.parseInt(version.split("\\.")[0]);
        } catch (Exception e) { return -1; }
    }
    public static File runtime(Context c, int major) {
        return new File(c.getFilesDir(), major >= 10 ? "dotnet-runtime10" : "dotnet-runtime");
    }
    public static boolean hasRequiredLibraries(File root, int major) {
        if (major != 8 && major != 10) return false;
        File fxrs = new File(root, "host/fxr");
        File shared = new File(root, "shared/Microsoft.NETCore.App");
        File[] fxs = fxrs.listFiles();
        File[] cores = shared.listFiles();
        boolean host = false, core = false;
        if (fxs != null) for (File f : fxs) {
            if (f.getName().startsWith(major + ".") &&
                    isArm64(new File(f, "libhostfxr.so"))) host = true;
        }
        if (cores != null) for (File f : cores) {
            if (f.getName().startsWith(major + ".") &&
                    isArm64(new File(f, "libcoreclr.so"))) core = true;
        }
        return host && core;
    }
    /** ELF64 little endian e_machine 183 (AArch64). This does NOT prove Android/Bionic compatibility. */
    public static boolean isArm64(File f) {
        if (!f.isFile()) return false;
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] h = new byte[20];
            if (in.read(h) != 20) return false;
            return (h[0]&255)==127 && h[1]=='E' && h[2]=='L' && h[3]=='F'
                    && h[4]==2 && h[5]==1 && (h[18]&255)==183 && h[19]==0;
        } catch (IOException e) { return false; }
    }
}
