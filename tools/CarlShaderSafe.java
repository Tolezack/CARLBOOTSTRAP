package git.artdeell.dnbootstrap;

import android.content.Context;
import android.util.Log;
import org.json.JSONObject;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

/**
 * Installs a local content-mod overlay containing GLSL interface fixes.
 * It does not lower the user's shadowMapQuality or ssaoQuality settings.
 */
public final class CarlShaderSafe {
    private static final String TAG = "CARLBOOTSTRAP";
    private CarlShaderSafe() { }

    public static void prepare(Context ctx) {
        restoreLegacyShaderSettings(ctx);

        boolean enabled = ctx.getSharedPreferences("carl_perf", Context.MODE_PRIVATE)
                .getBoolean("shader_safe_mode", false);
        File gameDir = CarlInstances.gameDir(ctx);

        if (!enabled) {
            try {
                CarlShaderPatcher.remove(gameDir);
                Log.i(TAG, "GLSL_COMPAT disabled; original non-sky shader assets restored");
            } catch (Exception e) {
                Log.w(TAG, "GLSL_COMPAT could not restore original assets", e);
            }
        } else {
            try {
                int files = CarlShaderPatcher.install(gameDir);
                Log.i(TAG, "GLSL_COMPAT ready: patched " + files
                        + " base shader assets before the first OpenGL compile; originals backed up"
                        + "; ESSL highp defaults applied to effective shader stages"
                        + "; shadowMapQuality and ssaoQuality were not changed");
            } catch (Exception e) {
                Log.e(TAG, "GLSL_COMPAT could not be installed; original game shaders were preserved", e);
            }
        }

        // These focused repairs are deliberately independent of the broad GLSL
        // compatibility toggle. Sky-only isolation changes only passes that do not
        // use terrain shadows; cloud and particle repairs preserve the game's native
        // shadow quality and only fix their own shader interfaces/mobile precision.
        try {
            int skyFiles = CarlShaderPatcher.installSkyOnlyFix(gameDir);
            Log.i(TAG, "VANILLA_SKY_FIX ready: isolated " + skyFiles
                    + " sky-family shader files from terrain shadow varyings"
                    + "; native terrain/entity shadows remain enabled");
        } catch (Exception e) {
            Log.e(TAG, "VANILLA_SKY_FIX could not be installed; original sky shaders were preserved", e);
        }

        try {
            int cloudFiles = CarlShaderPatcher.installCloudsOnlyFix(gameDir);
            Log.i(TAG, "VANILLA_CLOUD_FIX ready: isolated cloud-map shadow interface and applied mobile precision"
                    + " plus volumetric ray/depth/bounds safeguards; changed files=" + cloudFiles);
        } catch (Exception e) {
            Log.e(TAG, "VANILLA_CLOUD_FIX could not be installed; original cloud shaders were preserved", e);
        }

        try {
            int particleFiles = CarlShaderPatcher.installParticlesOnlyFix(gameDir);
            Log.i(TAG, "VANILLA_PARTICLES_FIX ready: preserved root rgbaFog fallbacks and guarded shared declarations"
                    + "; applied ESSL precision to particlesquad/particlesquad2d; changed files="
                    + particleFiles);
        } catch (Exception e) {
            Log.e(TAG, "VANILLA_PARTICLES_FIX could not be installed; original particle shaders were preserved", e);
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
