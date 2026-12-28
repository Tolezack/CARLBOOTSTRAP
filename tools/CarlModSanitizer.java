package git.artdeell.dnbootstrap;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

/**
 * Quarantines a single legacy archive confirmed by Vintage Story logs to have
 * an invalid ModInfo. The ZIP is moved, never deleted, and kept outside both
 * folders searched by the game for mods.
 */
public final class CarlModSanitizer {
    private static final String TAG = "CARLBOOTSTRAP";
    private static final String BAD_ARCHIVE = "CARLBOOTSTRAP_Shader_Profiler_Update.zip";

    private CarlModSanitizer() {}

    public static void prepare(Context context) {
        if (context == null) return;

        File home = CarlInstances.dataHome(context);
        File quarantine = new File(home, "CARLBOOTSTRAP/QuarantinedMods");
        File[] modRoots = new File[] {
                new File(CarlInstances.gameDir(context), "Mods"),
                new File(home, ".config/VintagestoryData/Mods")
        };

        for (File modRoot : modRoots) {
            quarantineKnownArchive(modRoot, quarantine);
        }
    }

    private static void quarantineKnownArchive(File modRoot, File quarantineRoot) {
        if (modRoot == null || !modRoot.isDirectory()) return;

        File archive = new File(modRoot, BAD_ARCHIVE);
        try {
            if (!archive.exists()) return;
            if (Files.isSymbolicLink(archive.toPath())) {
                Log.w(TAG, "Skipped symbolic-link profiler archive in " + modRoot);
                return;
            }

            File canonicalRoot = modRoot.getCanonicalFile();
            File canonicalArchive = archive.getCanonicalFile();
            if (!canonicalArchive.getParentFile().equals(canonicalRoot)
                    || !canonicalArchive.isFile()) {
                Log.w(TAG, "Skipped profiler archive outside the active Mods folder: " + archive);
                return;
            }

            if (!quarantineRoot.isDirectory() && !quarantineRoot.mkdirs()) {
                throw new IOException("Could not create the private mod quarantine folder");
            }

            String targetName = BAD_ARCHIVE + ".quarantined";
            File target = new File(quarantineRoot, targetName);
            if (target.exists()) {
                target = new File(quarantineRoot,
                        "CARLBOOTSTRAP_Shader_Profiler_Update-"
                                + System.currentTimeMillis() + ".zip.quarantined");
            }

            Files.move(canonicalArchive.toPath(), target.toPath());
            Log.w(TAG, "Quarantined invalid legacy profiler mod archive: "
                    + target.getAbsolutePath());
        } catch (Exception error) {
            // A cleanup issue must never prevent the game from starting.
            Log.e(TAG, "Could not quarantine invalid profiler archive from "
                    + modRoot.getAbsolutePath(), error);
        }
    }
}
