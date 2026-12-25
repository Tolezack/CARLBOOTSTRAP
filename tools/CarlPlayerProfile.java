package git.artdeell.dnbootstrap;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Reads the last Vintage Story client profile without modifying game data.
 * clientsettings.json stores playername and lastSkinSelection; the newest
 * .vcdbs filename is used only as a friendly "last saved world" label.
 */
public final class CarlPlayerProfile {
    private static final int MAX_SETTINGS_BYTES = 2 * 1024 * 1024;

    public static final class Profile {
        public final String name;
        public final String playerUid;
        public final String worldName;
        public final LinkedHashMap<String, String> skinParts;
        public final Bitmap avatar;

        private Profile(String name, String playerUid, String worldName,
                        LinkedHashMap<String, String> skinParts, Bitmap avatar) {
            this.name = name;
            this.playerUid = playerUid;
            this.worldName = worldName;
            this.skinParts = skinParts;
            this.avatar = avatar;
        }
    }

    private CarlPlayerProfile() {}

    public static Profile load(Context context) {
        File dataRoot = new File(CarlInstances.dataHome(context), ".config/VintagestoryData");
        JSONObject root = readJson(new File(dataRoot, "clientsettings.json"));
        JSONObject strings = root == null ? null : root.optJSONObject("stringSettings");

        String playerName = strings == null ? "" : clean(strings.optString("playername", ""));
        String playerUid = strings == null ? "" : clean(strings.optString("playeruid", ""));
        String selection = strings == null ? "" : strings.optString("lastSkinSelection", "");
        LinkedHashMap<String, String> parts = parseSkinSelection(selection);

        if (playerName.isEmpty()) {
            playerName = findPlayerName(new File(dataRoot, "Playerdata/playerdata.json"), playerUid);
        }
        if (playerName.isEmpty()) playerName = "Jogador";
        if (playerUid.isEmpty()) playerUid = "UID não disponível";

        String worldName = findNewestWorld(new File(dataRoot, "Saves"));
        Bitmap avatar = createAvatar(parts);
        return new Profile(playerName, playerUid, worldName, parts, avatar);
    }

    private static JSONObject readJson(File file) {
        if (file == null || !file.isFile() || file.length() <= 0
                || file.length() > MAX_SETTINGS_BYTES) return null;
        try (FileInputStream input = new FileInputStream(file);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) {
                output.write(buffer, 0, count);
                if (output.size() > MAX_SETTINGS_BYTES) return null;
            }
            return new JSONObject(new String(output.toByteArray(), StandardCharsets.UTF_8));
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String findPlayerName(File playerDataFile, String uid) {
        if (playerDataFile == null || !playerDataFile.isFile()
                || playerDataFile.length() > MAX_SETTINGS_BYTES) return "";
        try (FileInputStream input = new FileInputStream(playerDataFile);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) {
                output.write(buffer, 0, count);
                if (output.size() > MAX_SETTINGS_BYTES) return "";
            }
            JSONArray players = new JSONArray(
                    new String(output.toByteArray(), StandardCharsets.UTF_8));
            String fallback = "";
            for (int i = 0; i < players.length(); i++) {
                JSONObject player = players.optJSONObject(i);
                if (player == null) continue;
                String knownUid = clean(player.optString("PlayerUID", ""));
                String knownName = clean(player.optString("LastKnownPlayername",
                        player.optString("PlayerName", "")));
                if (knownName.isEmpty()) continue;
                if (!uid.isEmpty() && uid.equals(knownUid)) return knownName;
                if (fallback.isEmpty()) fallback = knownName;
            }
            return fallback;
        } catch (Exception ignored) {
            return "";
        }
    }

    private static LinkedHashMap<String, String> parseSkinSelection(String raw) {
        LinkedHashMap<String, String> result = new LinkedHashMap<>();
        if (raw == null || raw.trim().isEmpty()) return result;
        String[] pairs = raw.split(",");
        for (String pair : pairs) {
            int separator = pair.indexOf(':');
            if (separator <= 0 || separator >= pair.length() - 1) continue;
            String key = clean(pair.substring(0, separator));
            String value = clean(pair.substring(separator + 1));
            if (!key.isEmpty() && !value.isEmpty()) result.put(key, value);
        }
        return result;
    }

    private static String findNewestWorld(File savesDirectory) {
        File[] saves = savesDirectory == null ? null : savesDirectory.listFiles();
        if (saves == null) return "Nenhum mundo encontrado";
        File newest = null;
        for (File file : saves) {
            if (!file.isFile() || !file.getName().toLowerCase(Locale.ROOT).endsWith(".vcdbs"))
                continue;
            if (newest == null || file.lastModified() > newest.lastModified()) newest = file;
        }
        if (newest == null) return "Nenhum mundo encontrado";
        String name = newest.getName();
        if (name.toLowerCase(Locale.ROOT).endsWith(".vcdbs"))
            name = name.substring(0, name.length() - 6);
        name = name.replace('_', ' ').trim();
        return name.isEmpty() ? "Mundo salvo" : name;
    }

    private static String clean(String value) {
        if (value == null) return "";
        return value.trim().replaceAll("[\\r\\n\\t]", " ");
    }

    private static int skinTone(String code) {
        int[] tones = {
                0xffe7bd9e, 0xffdcae8d, 0xffc99778, 0xffb78063,
                0xff9d6b52, 0xff7e513e, 0xffe1b69b, 0xffc18e70,
                0xffa97960, 0xff8e6049, 0xff734b3b, 0xffd4a48a,
                0xffbd8b70, 0xffa8755c, 0xff95634f, 0xff6b4438,
                0xffeac4a8, 0xffd3a187, 0xffac785f, 0xff805541
        };
        if (code == null || !code.startsWith("skin")) return 0xffb98a70;
        try {
            int index = Integer.parseInt(code.substring(4)) - 1;
            return tones[Math.max(0, Math.min(tones.length - 1, index))];
        } catch (Exception ignored) {
            return 0xffb98a70;
        }
    }

    private static int hairColor(String code) {
        String value = code == null ? "" : code.toLowerCase(Locale.ROOT);
        if (value.contains("black") || value.contains("eerie")) return 0xff24201e;
        if (value.contains("brown") || value.contains("chocolate")) return 0xff51362d;
        if (value.contains("blond") || value.contains("gold") || value.contains("lemon")) return 0xffc6a25c;
        if (value.contains("silver") || value.contains("grey") || value.contains("gray")) return 0xff999b9a;
        if (value.contains("white") || value.contains("snow")) return 0xffd8d4ca;
        if (value.contains("red") || value.contains("auburn") || value.contains("copper")) return 0xff8e4935;
        int hash = Math.abs(value.hashCode());
        float hue = (hash % 360);
        return Color.HSVToColor(new float[]{hue, 0.34f, 0.42f});
    }

    private static Bitmap createAvatar(Map<String, String> parts) {
        final int size = 160;
        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        String baseSkin = parts == null ? null : parts.get("baseskin");
        String hairBase = parts == null ? null : parts.get("hairbase");
        String hairExtra = parts == null ? null : parts.get("hairextra");
        String hairCode = parts == null ? null : parts.get("haircolor");
        String beard = parts == null ? null : parts.get("beard");
        String mustache = parts == null ? null : parts.get("mustache");
        int skin = skinTone(baseSkin);
        int hair = hairColor(hairCode);

        paint.setColor(0xff263526);
        canvas.drawCircle(80, 80, 79, paint);
        paint.setColor(0xff91ad65);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(5);
        canvas.drawCircle(80, 80, 76, paint);
        paint.setStyle(Paint.Style.FILL);

        // Neck and shoulders.
        paint.setColor(0xff34473a);
        canvas.drawRoundRect(34, 118, 126, 168, 28, 28, paint);
        paint.setColor(skin);
        canvas.drawRoundRect(67, 101, 93, 132, 9, 9, paint);

        // Head and ears.
        canvas.drawOval(44, 28, 116, 119, paint);
        canvas.drawOval(37, 65, 50, 88, paint);
        canvas.drawOval(110, 65, 123, 88, paint);

        // Hair silhouette; "none" still leaves the base skin visible.
        boolean hasHair = hairBase != null && !"none".equalsIgnoreCase(hairBase);
        if (hasHair) {
            paint.setColor(hair);
            Path topHair = new Path();
            topHair.moveTo(43, 76);
            topHair.cubicTo(35, 25, 57, 14, 82, 19);
            topHair.cubicTo(111, 13, 126, 40, 116, 78);
            topHair.cubicTo(103, 60, 91, 55, 80, 56);
            topHair.cubicTo(65, 51, 54, 62, 43, 76);
            topHair.close();
            canvas.drawPath(topHair, paint);
            if (hairExtra != null && !"none".equalsIgnoreCase(hairExtra)) {
                canvas.drawOval(89, 17, 130, 56, paint);
            }
        }

        // Eyes and brows.
        paint.setColor(0xff302c29);
        canvas.drawRoundRect(59, 70, 70, 74, 2, 2, paint);
        canvas.drawRoundRect(90, 70, 101, 74, 2, 2, paint);
        paint.setColor(0xff292420);
        canvas.drawCircle(64, 82, 3, paint);
        canvas.drawCircle(96, 82, 3, paint);
        paint.setColor(0xff875d4b);
        canvas.drawRoundRect(77, 82, 83, 99, 3, 3, paint);

        boolean facialHair = (beard != null && !"none".equalsIgnoreCase(beard))
                || (mustache != null && !"none".equalsIgnoreCase(mustache));
        if (facialHair) {
            paint.setColor(hair);
            canvas.drawRoundRect(53, 91, 107, 116, 15, 15, paint);
            paint.setColor(skin);
            canvas.drawRoundRect(65, 91, 95, 105, 8, 8, paint);
        }
        paint.setColor(0xffe0a69a);
        canvas.drawRoundRect(73, 109, 87, 112, 2, 2, paint);
        return bitmap;
    }

    public static String displayName(String part) {
        if (part == null) return "Aparência";
        switch (part) {
            case "baseskin": return "Pele";
            case "eyecolor": return "Olhos";
            case "underwear": return "Roupa base";
            case "voicetype": return "Voz";
            case "voicepitch": return "Tom de voz";
            case "hairbase": return "Cabelo";
            case "hairextra": return "Acessório de cabelo";
            case "facialexpression": return "Expressão";
            case "mustache": return "Bigode";
            case "beard": return "Barba";
            case "haircolor": return "Cor do cabelo";
            default: return part;
        }
    }
}
