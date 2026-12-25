package git.artdeell.dnbootstrap;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;

/**
 * Loads the player identity and the actual skinConfig stored in each world.
 * Vintage Story stores the per-world Seraph appearance in EntityPlayerSerialized
 * inside the SQLite playerdata table. clientsettings.lastSkinSelection is only
 * used as a fallback for worlds whose player record cannot be decoded.
 */
public final class CarlPlayerProfile {
    private static final int MAX_SETTINGS_BYTES = 2 * 1024 * 1024;
    private static final String PROFILE_PREFS = "carl_profile";
    private static final String SELECTED_WORLD = "selected_world_file";

    public static final class WorldSave {
        public final String fileName;
        public final String displayName;
        public final long modified;

        WorldSave(File file) {
            this.fileName = file.getName();
            String name = fileName;
            if (name.toLowerCase(Locale.ROOT).endsWith(".vcdbs")) {
                name = name.substring(0, name.length() - 6);
            }
            this.displayName = name.replace('_', ' ').trim().isEmpty()
                    ? "Mundo salvo" : name.replace('_', ' ').trim();
            this.modified = file.lastModified();
        }
    }

    public static final class Profile {
        public final String name;
        public final String playerUid;
        public final String worldName;
        public final String worldFileName;
        public final String skinSource;
        public final LinkedHashMap<String, String> skinParts;
        public final List<WorldSave> worlds;

        private Profile(String name, String playerUid, String worldName,
                        String worldFileName, String skinSource,
                        LinkedHashMap<String, String> skinParts, List<WorldSave> worlds) {
            this.name = name;
            this.playerUid = playerUid;
            this.worldName = worldName;
            this.worldFileName = worldFileName;
            this.skinSource = skinSource;
            this.skinParts = skinParts;
            this.worlds = worlds;
        }
    }

    private CarlPlayerProfile() {}

    public static Profile load(Context context) {
        File dataRoot = new File(CarlInstances.dataHome(context), ".config/VintagestoryData");
        JSONObject settings = readJson(new File(dataRoot, "clientsettings.json"));
        JSONObject strings = settings == null ? null : settings.optJSONObject("stringSettings");

        String playerName = strings == null ? "" : clean(strings.optString("playername", ""));
        String playerUid = strings == null ? "" : clean(strings.optString("playeruid", ""));
        String lastSelection = strings == null ? "" : strings.optString("lastSkinSelection", "");

        if (playerName.isEmpty()) {
            playerName = findPlayerName(new File(dataRoot, "Playerdata/playerdata.json"), playerUid);
        }
        if (playerName.isEmpty()) playerName = "Jogador";
        if (playerUid.isEmpty()) playerUid = "";

        File savesDir = new File(dataRoot, "Saves");
        List<WorldSave> worlds = listWorlds(savesDir);
        String selected = context.getSharedPreferences(PROFILE_PREFS, Context.MODE_PRIVATE)
                .getString(SELECTED_WORLD, "");
        WorldSave world = findWorld(worlds, selected);
        if (world == null && !worlds.isEmpty()) {
            world = worlds.get(0);
            context.getSharedPreferences(PROFILE_PREFS, Context.MODE_PRIVATE).edit()
                    .putString(SELECTED_WORLD, world.fileName).apply();
        }

        LinkedHashMap<String, String> parts = new LinkedHashMap<>();
        String source = "Nenhuma skin encontrada";
        String worldName = "Nenhum mundo encontrado";
        String worldFileName = "";

        if (world != null) {
            worldName = world.displayName;
            worldFileName = world.fileName;
            File saveFile = new File(savesDir, world.fileName);
            parts = readWorldSkin(saveFile, playerUid);
            if (!parts.isEmpty()) source = "skinConfig salvo neste mundo";
        }

        if (parts.isEmpty()) {
            parts = parseSkinSelection(lastSelection);
            if (!parts.isEmpty()) source = "última seleção global (fallback)";
        }

        return new Profile(playerName, playerUid, worldName, worldFileName,
                source, parts, worlds);
    }

    public static void selectWorld(Context context, String fileName) {
        if (fileName == null || fileName.trim().isEmpty()) return;
        context.getSharedPreferences(PROFILE_PREFS, Context.MODE_PRIVATE).edit()
                .putString(SELECTED_WORLD, fileName).apply();
    }

    private static WorldSave findWorld(List<WorldSave> worlds, String fileName) {
        if (fileName == null || fileName.isEmpty()) return null;
        for (WorldSave world : worlds) {
            if (fileName.equals(world.fileName)) return world;
        }
        return null;
    }

    private static List<WorldSave> listWorlds(File savesDirectory) {
        List<WorldSave> result = new ArrayList<>();
        File[] files = savesDirectory == null ? null : savesDirectory.listFiles();
        if (files == null) return result;
        for (File file : files) {
            if (file.isFile() && file.getName().toLowerCase(Locale.ROOT).endsWith(".vcdbs")) {
                result.add(new WorldSave(file));
            }
        }
        result.sort((a, b) -> Long.compare(b.modified, a.modified));
        return result;
    }

    private static LinkedHashMap<String, String> readWorldSkin(File saveFile, String uid) {
        LinkedHashMap<String, String> empty = new LinkedHashMap<>();
        if (saveFile == null || !saveFile.isFile() || saveFile.length() <= 0) return empty;
        SQLiteDatabase database = null;
        try {
            database = SQLiteDatabase.openDatabase(saveFile.getAbsolutePath(), null,
                    SQLiteDatabase.OPEN_READONLY | SQLiteDatabase.NO_LOCALIZED_COLLATORS);
            if (!tableExists(database, "playerdata")) return empty;

            String query = uid == null || uid.isEmpty()
                    ? "SELECT data FROM playerdata LIMIT 1"
                    : "SELECT data FROM playerdata WHERE playeruid = ? LIMIT 1";
            try (Cursor cursor = uid == null || uid.isEmpty()
                    ? database.rawQuery(query, null)
                    : database.rawQuery(query, new String[]{uid})) {
                if (cursor.moveToFirst()) {
                    int column = cursor.getColumnIndex("data");
                    if (column >= 0 && !cursor.isNull(column)) {
                        byte[] blob = cursor.getBlob(column);
                        LinkedHashMap<String, String> parsed = parsePlayerSkinConfig(blob);
                        if (!parsed.isEmpty()) return parsed;
                    }
                }
            }
            // Some older saves have a different player UID than the current client settings.
            if (uid != null && !uid.isEmpty()) {
                try (Cursor cursor = database.rawQuery("SELECT data FROM playerdata LIMIT 1", null)) {
                    if (cursor.moveToFirst()) {
                        int column = cursor.getColumnIndex("data");
                        if (column >= 0 && !cursor.isNull(column)) {
                            return parsePlayerSkinConfig(cursor.getBlob(column));
                        }
                    }
                }
            }
        } catch (SQLiteException ignored) {
            // A locked, unsupported, or older save must not prevent opening the profile UI.
        } catch (Exception ignored) {
        } finally {
            if (database != null) {
                try { database.close(); } catch (Exception ignored) {}
            }
        }
        return empty;
    }

    private static boolean tableExists(SQLiteDatabase database, String table) {
        try (Cursor cursor = database.rawQuery(
                "SELECT name FROM sqlite_master WHERE type='table' AND name=?",
                new String[]{table})) {
            return cursor.moveToFirst();
        } catch (Exception ignored) {
            return false;
        }
    }

    /**
     * The playerdata protobuf contains EntityPlayerSerialized. Its TreeAttribute
     * payload includes skinConfig.appliedParts as BinaryWriter string attributes.
     * We scan for that named map instead of depending on one protobuf field number,
     * which has changed between Vintage Story save versions.
     */
    static LinkedHashMap<String, String> parsePlayerSkinConfig(byte[] serialized) {
        LinkedHashMap<String, String> result = new LinkedHashMap<>();
        if (serialized == null || serialized.length == 0) return result;
        int marker = indexOf(serialized, "appliedParts".getBytes(StandardCharsets.UTF_8));
        if (marker < 0) marker = indexOf(serialized, "skinConfig".getBytes(StandardCharsets.UTF_8));
        if (marker < 0) return result;

        int pos = marker + (indexOfAt(serialized, "appliedParts", marker)
                ? "appliedParts".length() : "skinConfig".length());
        int parsedStrings = 0;
        while (pos + 3 < serialized.length && parsedStrings < 96 && result.size() < 40) {
            if ((serialized[pos] & 0xff) != 5) {
                pos++;
                continue;
            }
            int keyLength = serialized[pos + 1] & 0xff;
            if (keyLength < 1 || keyLength > 80 || pos + 2 + keyLength + 2 > serialized.length) {
                pos++;
                continue;
            }
            String key = ascii(serialized, pos + 2, keyLength);
            int valueType = pos + 2 + keyLength;
            if ((serialized[valueType] & 0xff) != 5) {
                pos++;
                continue;
            }
            int valueLength = serialized[valueType + 1] & 0xff;
            int valueStart = valueType + 2;
            if (valueLength < 1 || valueLength > 100
                    || valueStart + valueLength > serialized.length) {
                pos++;
                continue;
            }
            String value = ascii(serialized, valueStart, valueLength);
            if (validSkinToken(key) && validSkinToken(value)) {
                result.put(key, value);
                parsedStrings += 2;
                pos = valueStart + valueLength;
            } else {
                pos++;
            }
        }
        return result;
    }

    private static boolean indexOfAt(byte[] bytes, String value, int from) {
        byte[] pattern = value.getBytes(StandardCharsets.UTF_8);
        if (from < 0 || from + pattern.length > bytes.length) return false;
        for (int i = 0; i < pattern.length; i++) {
            if (bytes[from + i] != pattern[i]) return false;
        }
        return true;
    }

    private static int indexOf(byte[] bytes, byte[] pattern) {
        outer:
        for (int i = 0; i <= bytes.length - pattern.length; i++) {
            for (int j = 0; j < pattern.length; j++) {
                if (bytes[i + j] != pattern[j]) continue outer;
            }
            return i;
        }
        return -1;
    }

    private static String ascii(byte[] bytes, int offset, int length) {
        return new String(bytes, offset, length, StandardCharsets.UTF_8);
    }

    private static boolean validSkinToken(String value) {
        if (value == null || value.isEmpty() || value.length() > 80) return false;
        return value.matches("[A-Za-z0-9_.:-]+");
    }

    static LinkedHashMap<String, String> parseSkinSelection(String raw) {
        LinkedHashMap<String, String> result = new LinkedHashMap<>();
        if (raw == null || raw.trim().isEmpty()) return result;
        for (String pair : raw.split(",")) {
            int separator = pair.indexOf(':');
            if (separator <= 0 || separator >= pair.length() - 1) continue;
            String key = clean(pair.substring(0, separator));
            String value = clean(pair.substring(separator + 1));
            if (!key.isEmpty() && !value.isEmpty()) result.put(key, value);
        }
        return result;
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
                if (uid != null && !uid.isEmpty() && uid.equals(knownUid)) return knownName;
                if (fallback.isEmpty()) fallback = knownName;
            }
            return fallback;
        } catch (Exception ignored) {
            return "";
        }
    }

    private static String clean(String value) {
        if (value == null) return "";
        return value.trim().replaceAll("[\\r\\n\\t]", " ");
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
