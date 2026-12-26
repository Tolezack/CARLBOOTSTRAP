package git.artdeell.dnbootstrap;

import android.content.Context;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

/** Safe editor for Vintage Story's native dynamic shadow-map quality. */
public final class CarlNativeShadows {
    private static final String SETTINGS_PATH = ".config/VintagestoryData/clientsettings.json";
    private static final String BACKUP_SUFFIX = ".carlbootstrap-shadow-backup";

    private CarlNativeShadows() { }

    private static File settingsFile(Context context) {
        return new File(CarlInstances.dataHome(context), SETTINGS_PATH);
    }

    public static int quality(Context context) {
        File file = settingsFile(context);
        if (!file.isFile() || file.length() <= 0 || file.length() > 4L * 1024L * 1024L) return -1;
        try {
            JSONObject root = CarlJson5.parseObject(Files.readAllBytes(file.toPath()));
            JSONObject ints = root.optJSONObject("intSettings");
            if (ints == null || !ints.has("shadowMapQuality")) return -1;
            int value = ints.optInt("shadowMapQuality", -1);
            return value >= 0 && value <= 4 ? value : -1;
        } catch (Exception ignored) {
            return -1;
        }
    }

    public static String label(Context context) {
        return label(quality(context));
    }

    public static String label(int value) {
        switch (value) {
            case 0: return "DESATIVADAS";
            case 1: return "BAIXA";
            case 2: return "MÉDIA";
            case 3: return "ALTA";
            case 4: return "MUITO ALTA";
            default: return "PADRÃO DO JOGO";
        }
    }

    public static void setQuality(Context context, int value) throws IOException {
        if (value < 0 || value > 4) throw new IllegalArgumentException("Qualidade inválida.");
        File file = settingsFile(context);
        File parent = file.getParentFile();
        if (parent == null) throw new IOException("Pasta de configurações inválida.");
        if (!parent.isDirectory() && !parent.mkdirs()) {
            throw new IOException("Não foi possível criar a pasta das configurações do Vintage Story.");
        }

        JSONObject root;
        try {
            if (file.isFile()) {
                if (file.length() > 4L * 1024L * 1024L) {
                    throw new IOException("clientsettings.json excede o limite de segurança.");
                }
                root = CarlJson5.parseObject(Files.readAllBytes(file.toPath()));
            } else {
                root = new JSONObject();
            }
            JSONObject ints = root.optJSONObject("intSettings");
            if (ints == null) {
                ints = new JSONObject();
                root.put("intSettings", ints);
            }
            ints.put("shadowMapQuality", value);
        } catch (Exception exception) {
            if (exception instanceof IOException) throw (IOException) exception;
            throw new IOException("Não foi possível ler clientsettings.json; o arquivo original foi preservado.",
                    exception);
        }

        File backup = new File(parent, file.getName() + BACKUP_SUFFIX);
        if (file.isFile() && !backup.exists()) {
            Files.copy(file.toPath(), backup.toPath());
        }

        File temporary = new File(parent, file.getName() + ".carlbootstrap-tmp");
        final byte[] bytes;
        try {
            bytes = (root.toString(2) + "\n").getBytes(StandardCharsets.UTF_8);
        } catch (Exception exception) {
            throw new IOException("Não foi possível serializar clientsettings.json.", exception);
        }
        try (FileOutputStream output = new FileOutputStream(temporary)) {
            output.write(bytes);
            output.getFD().sync();
        }
        try {
            Files.move(temporary.toPath(), file.toPath(),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (java.nio.file.AtomicMoveNotSupportedException exception) {
            Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } finally {
            if (temporary.exists()) temporary.delete();
        }
    }
}
