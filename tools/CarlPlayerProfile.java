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
        android.content.SharedPreferences preferences =
                context.getSharedPreferences(PROFILE_PREFS, Context.MODE_PRIVATE);
        String preferenceKey = selectedWorldPreferenceKey(context);
        String selected = preferences.getString(preferenceKey, "");

        // Migrate the former global key once, but keep all future selections isolated
        // per game instance so identically named saves in other instances cannot collide.
        if (selected.isEmpty()) {
            String legacySelection = preferences.getString(SELECTED_WORLD, "");
            if (findWorld(worlds, legacySelection) != null) {
                selected = legacySelection;
                preferences.edit().putString(preferenceKey, selected).apply();
            }
        }

        WorldSave world = findWorld(worlds, selected);
        if (world == null && !worlds.isEmpty()) {
            world = worlds.get(0);
            preferences.edit().putString(preferenceKey, world.fileName).apply();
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

        // A global lastSkinSelection belongs to clientsettings, not to a save.
        // Never reuse it when a world was explicitly selected: that made every
        // world appear to have the same skin whenever its own playerdata failed.
        if (parts.isEmpty() && world == null) {
            parts = parseSkinSelection(lastSelection);
            if (!parts.isEmpty()) source = "última seleção global (fallback)";
        }

        return new Profile(playerName, playerUid, worldName, worldFileName,
                source, parts, worlds);
    }

    private static String selectedWorldPreferenceKey(Context context) {
        String instanceId = CarlInstances.active(context.getFilesDir());
        return SELECTED_WORLD + "_" + instanceId;
    }

    public static void selectWorld(Context context, String fileName) {
        if (fileName == null || fileName.trim().isEmpty()) return;
        String normalized = fileName.trim();
        if (!normalized.toLowerCase(Locale.ROOT).endsWith(".vcdbs")) return;
        File savesDir = new File(new File(CarlInstances.dataHome(context),
                ".config/VintagestoryData"), "Saves");
        File selectedFile = new File(savesDir, normalized);
        try {
            String root = savesDir.getCanonicalPath() + File.separator;
            if (!selectedFile.getCanonicalPath().startsWith(root) || !selectedFile.isFile()) return;
        } catch (Exception e) {
            return;
        }
        context.getSharedPreferences(PROFILE_PREFS, Context.MODE_PRIVATE).edit()
                .putString(selectedWorldPreferenceKey(context), normalized).apply();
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
            // Never substitute another player's row when the selected save has
            // no exact player UID match. That made skins leak between worlds.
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
     * ServerWorldPlayerData is protobuf-wrapped, but the serialized player
     * TreeAttribute remains the normal Vintage Story BinaryWriter format.
     * TreeAttribute strings use BinaryWriter's 7-bit encoded byte length;
     * they are not prefixed by a single length byte.
     */
    static LinkedHashMap<String, String> parsePlayerSkinConfig(byte[] serialized) {
        LinkedHashMap<String, String> result = new LinkedHashMap<>();
        if (serialized == null || serialized.length == 0) return result;

        byte[] marker = "appliedParts".getBytes(StandardCharsets.UTF_8);
        int searchFrom = 0;
        while (result.isEmpty()) {
            int found = indexOf(serialized, marker, searchFrom);
            if (found < 0) break;
            int start = found + marker.length;
            result = readTreeStringAttributes(serialized, start);
            searchFrom = found + 1;
        }
        return result;
    }

    private static LinkedHashMap<String, String> readTreeStringAttributes(byte[] bytes, int start) {
        LinkedHashMap<String, String> result = new LinkedHashMap<>();
        int pos = start;
        int entries = 0;
        while (pos < bytes.length && entries++ < 128 && result.size() < 48) {
            int type = bytes[pos++] & 0xff;
            if (type == 0) break;

            StringRead key = readBinaryString(bytes, pos, 96);
            if (key == null) break;
            pos = key.next;
            if (type != 5) break; // appliedParts is a string-to-string TreeAttribute.

            StringRead value = readBinaryString(bytes, pos, 128);
            if (value == null) break;
            pos = value.next;
            if (validSkinToken(key.value) && validSkinToken(value.value)) {
                result.put(key.value, value.value);
            }
        }
        return result;
    }

    private static final class StringRead {
        final String value;
        final int next;
        StringRead(String value, int next) {
            this.value = value;
            this.next = next;
        }
    }

    /** Reads the UTF-8 string format emitted by System.IO.BinaryWriter.Write(string). */
    private static StringRead readBinaryString(byte[] bytes, int start, int maxBytes) {
        if (start < 0 || start >= bytes.length) return null;
        int valueLength = 0;
        int shift = 0;
        int pos = start;
        while (pos < bytes.length && shift < 35) {
            int current = bytes[pos++] & 0xff;
            valueLength |= (current & 0x7f) << shift;
            if ((current & 0x80) == 0) {
                if (valueLength < 1 || valueLength > maxBytes
                        || pos + valueLength > bytes.length) return null;
                return new StringRead(new String(bytes, pos, valueLength, StandardCharsets.UTF_8),
                        pos + valueLength);
            }
            shift += 7;
        }
        return null;
    }

    private static int indexOf(byte[] bytes, byte[] pattern, int from) {
        if (bytes == null || pattern == null || pattern.length == 0) return -1;
        outer:
        for (int i = Math.max(0, from); i <= bytes.length - pattern.length; i++) {
            for (int j = 0; j < pattern.length; j++) {
                if (bytes[i + j] != pattern[j]) continue outer;
            }
            return i;
        }
        return -1;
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
            return CarlJson5.parseObject(output.toByteArray());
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
            JSONArray players = CarlJson5.parseArray(output.toByteArray());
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
