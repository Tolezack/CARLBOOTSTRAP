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
import java.util.HashMap;
import java.util.Map;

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


    public static final class EquippedItem {
        public final int slotId;
        public final int itemClass;
        public final int itemId;
        public final int stackSize;
        public final String code;
        public final String slotName;
        public final boolean armor;
        public final String shapeVariant;
        public final String textureVariant;

        EquippedItem(int slotId, int itemClass, int itemId, int stackSize, String code,
                     String shapeVariant, String textureVariant) {
            this.slotId = slotId;
            this.itemClass = itemClass;
            this.itemId = itemId;
            this.stackSize = stackSize;
            this.code = code == null ? "" : code;
            this.slotName = slotName(slotId);
            this.armor = slotId >= 12 && slotId <= 14;
            this.shapeVariant = shapeVariant == null ? "" : shapeVariant;
            this.textureVariant = textureVariant == null ? "" : textureVariant;
        }

        @Override public String toString() {
            return slotId + ":" + itemClass + ":" + itemId + ":" + code
                    + ":" + shapeVariant + ":" + textureVariant;
        }
    }

    private static final class WorldAppearance {
        final LinkedHashMap<String, String> skinParts = new LinkedHashMap<>();
        final List<EquippedItem> equippedItems = new ArrayList<>();
    }

    private static final class WorldPlayerData {
        byte[] entityPlayerSerialized;
        final Map<String, byte[]> inventories = new HashMap<>();
    }

    private static final class ProtoField {
        final int number;
        final int wire;
        final long integer;
        final byte[] bytes;
        ProtoField(int number, int wire, long integer, byte[] bytes) {
            this.number = number;
            this.wire = wire;
            this.integer = integer;
            this.bytes = bytes;
        }
    }

    private static final class BinaryCursor {
        final byte[] data;
        int position;
        BinaryCursor(byte[] data) { this.data = data; }

        int readUnsignedByte() {
            if (position >= data.length) throw new IllegalArgumentException("Unexpected end of TreeAttribute");
            return data[position++] & 0xff;
        }
        int readInt32() {
            if (position + 4 > data.length) throw new IllegalArgumentException("Truncated int32");
            int value = (data[position] & 0xff)
                    | ((data[position + 1] & 0xff) << 8)
                    | ((data[position + 2] & 0xff) << 16)
                    | ((data[position + 3] & 0xff) << 24);
            position += 4;
            return value;
        }
        long readInt64() {
            if (position + 8 > data.length) throw new IllegalArgumentException("Truncated int64");
            long value = 0;
            for (int i = 0; i < 8; i++) value |= ((long) data[position + i] & 0xffL) << (8 * i);
            position += 8;
            return value;
        }
        int readUnsignedShort() {
            if (position + 2 > data.length) throw new IllegalArgumentException("Truncated uint16");
            int value = (data[position] & 0xff) | ((data[position + 1] & 0xff) << 8);
            position += 2;
            return value;
        }
        void skip(long length) {
            if (length < 0 || length > data.length - position) throw new IllegalArgumentException("Invalid TreeAttribute length");
            position += (int) length;
        }
        String readString(int maxBytes) {
            int length = 0;
            int shift = 0;
            while (position < data.length && shift < 35) {
                int value = readUnsignedByte();
                length |= (value & 0x7f) << shift;
                if ((value & 0x80) == 0) {
                    if (length < 0 || length > maxBytes || length > data.length - position) {
                        throw new IllegalArgumentException("Invalid BinaryWriter string length");
                    }
                    String result = new String(data, position, length, StandardCharsets.UTF_8);
                    position += length;
                    return result;
                }
                shift += 7;
            }
            throw new IllegalArgumentException("Invalid BinaryWriter string prefix");
        }
    }

    private static final class TreeNode {
        final Map<String, Object> values = new HashMap<>();
        TreeNode tree(String key) {
            Object value = values.get(key);
            return value instanceof TreeNode ? (TreeNode) value : null;
        }
    }

    private static final class ItemStackData {
        final int itemClass;
        final int itemId;
        final int stackSize;
        final String shapeVariant;
        final String textureVariant;
        ItemStackData(int itemClass, int itemId, int stackSize, TreeNode attributes) {
            this.itemClass = itemClass;
            this.itemId = itemId;
            this.stackSize = stackSize;
            this.shapeVariant = attributes == null ? "" : stringValue(attributes.values.get("shapeVariant"));
            this.textureVariant = attributes == null ? "" : stringValue(attributes.values.get("textureVariant"));
        }
    }

    public static final class Profile {
        public final String name;
        public final String playerUid;
        public final String worldName;
        public final String worldFileName;
        public final String skinSource;
        public final LinkedHashMap<String, String> skinParts;
        public final List<EquippedItem> equippedItems;
        public final List<WorldSave> worlds;

        private Profile(String name, String playerUid, String worldName,
                        String worldFileName, String skinSource,
                        LinkedHashMap<String, String> skinParts,
                        List<EquippedItem> equippedItems, List<WorldSave> worlds) {
            this.name = name;
            this.playerUid = playerUid;
            this.worldName = worldName;
            this.worldFileName = worldFileName;
            this.skinSource = skinSource;
            this.skinParts = skinParts;
            this.equippedItems = equippedItems;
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
        List<EquippedItem> equippedItems = new ArrayList<>();
        String source = "Nenhuma skin encontrada";
        String worldName = "Nenhum mundo encontrado";
        String worldFileName = "";

        if (world != null) {
            worldName = world.displayName;
            worldFileName = world.fileName;
            File saveFile = new File(savesDir, world.fileName);
            WorldAppearance appearance = readWorldAppearance(saveFile, playerUid);
            parts = appearance.skinParts;
            equippedItems = appearance.equippedItems;
            if (!parts.isEmpty() || !equippedItems.isEmpty()) source = "Aparência e inventário salvos neste mundo";
        }

        // A global lastSkinSelection belongs to clientsettings, not to a save.
        // Never reuse it when a world was explicitly selected: that made every
        // world appear to have the same skin whenever its own playerdata failed.
        if (parts.isEmpty() && world == null) {
            parts = parseSkinSelection(lastSelection);
            if (!parts.isEmpty()) source = "última seleção global (fallback)";
        }

        return new Profile(playerName, playerUid, worldName, worldFileName,
                source, parts, equippedItems, worlds);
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


    private static WorldAppearance readWorldAppearance(File saveFile, String uid) {
        WorldAppearance result = new WorldAppearance();
        if (saveFile == null || !saveFile.isFile() || saveFile.length() <= 0) return result;

        SQLiteDatabase database = null;
        try {
            database = SQLiteDatabase.openDatabase(saveFile.getAbsolutePath(), null,
                    SQLiteDatabase.OPEN_READONLY | SQLiteDatabase.NO_LOCALIZED_COLLATORS);
            if (!tableExists(database, "playerdata")) return result;

            byte[] playerBlob = null;
            String query = uid == null || uid.isEmpty()
                    ? "SELECT data FROM playerdata LIMIT 1"
                    : "SELECT data FROM playerdata WHERE playeruid = ? LIMIT 1";
            try (Cursor cursor = uid == null || uid.isEmpty()
                    ? database.rawQuery(query, null)
                    : database.rawQuery(query, new String[]{uid})) {
                if (cursor.moveToFirst()) {
                    int column = cursor.getColumnIndex("data");
                    if (column >= 0 && !cursor.isNull(column)) playerBlob = cursor.getBlob(column);
                }
            }
            if (playerBlob == null || playerBlob.length == 0) return result;

            WorldPlayerData playerData = parseWorldPlayerData(playerBlob);
            if (playerData == null) return result;

            if (playerData.entityPlayerSerialized != null) {
                result.skinParts.putAll(parsePlayerSkinConfig(playerData.entityPlayerSerialized));
            }

            Map<Integer, String> itemCodes = new HashMap<>();
            if (tableExists(database, "gamedata")) {
                try (Cursor cursor = database.rawQuery("SELECT data FROM gamedata LIMIT 1", null)) {
                    if (cursor.moveToFirst()) {
                        int column = cursor.getColumnIndex("data");
                        if (column >= 0 && !cursor.isNull(column)) {
                            itemCodes.putAll(parseItemIdsFromSaveGame(cursor.getBlob(column)));
                        }
                    }
                } catch (Exception ignored) {
                    // Some older saves do not expose the ItemIDs remapping table.
                }
            }

            byte[] characterInventory = null;
            for (Map.Entry<String, byte[]> entry : playerData.inventories.entrySet()) {
                String key = entry.getKey();
                if (key.startsWith("character-")
                        && (uid == null || uid.isEmpty() || key.endsWith(uid))) {
                    characterInventory = entry.getValue();
                    break;
                }
            }
            result.equippedItems.addAll(parseEquippedItems(characterInventory, itemCodes));
        } catch (SQLiteException ignored) {
            // A locked, unsupported, or older save must not prevent opening the profile UI.
        } catch (Exception ignored) {
        } finally {
            if (database != null) {
                try { database.close(); } catch (Exception ignored) {}
            }
        }
        return result;
    }

    private static WorldPlayerData parseWorldPlayerData(byte[] data) {
        if (data == null || data.length == 0) return null;
        WorldPlayerData output = new WorldPlayerData();
        try {
            for (ProtoField field : parseProtoFields(data)) {
                if (field.wire != 2 || field.bytes == null) continue;
                if (field.number == 2) {
                    String key = "";
                    byte[] value = null;
                    for (ProtoField entryField : parseProtoFields(field.bytes)) {
                        if (entryField.number == 1 && entryField.wire == 2 && entryField.bytes != null) {
                            key = new String(entryField.bytes, StandardCharsets.UTF_8);
                        } else if (entryField.number == 2 && entryField.wire == 2) {
                            value = entryField.bytes;
                        }
                    }
                    if (!key.isEmpty() && value != null) output.inventories.put(key, value);
                } else if (field.number == 3) {
                    output.entityPlayerSerialized = field.bytes;
                }
            }
            return output;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static Map<Integer, String> parseItemIdsFromSaveGame(byte[] data) {
        Map<Integer, String> result = new HashMap<>();
        if (data == null || data.length == 0) return result;
        try {
            for (ProtoField field : parseProtoFields(data)) {
                if (field.number != 11 || field.wire != 2 || field.bytes == null) continue;
                String key = "";
                byte[] value = null;
                for (ProtoField entryField : parseProtoFields(field.bytes)) {
                    if (entryField.number == 1 && entryField.wire == 2 && entryField.bytes != null) {
                        key = new String(entryField.bytes, StandardCharsets.UTF_8);
                    } else if (entryField.number == 2 && entryField.wire == 2) {
                        value = entryField.bytes;
                    }
                }
                if (!"ItemIDs".equalsIgnoreCase(key) || value == null) continue;
                for (ProtoField mapping : parseProtoFields(value)) {
                    if (mapping.number != 1 || mapping.wire != 2 || mapping.bytes == null) continue;
                    int id = -1;
                    String code = "";
                    for (ProtoField pair : parseProtoFields(mapping.bytes)) {
                        if (pair.number == 1 && pair.wire == 0) id = (int) pair.integer;
                        else if (pair.number == 2 && pair.wire == 2 && pair.bytes != null) {
                            code = new String(pair.bytes, StandardCharsets.UTF_8);
                        }
                    }
                    if (id >= 0 && !code.isEmpty()) result.put(id, code);
                }
            }
        } catch (Exception ignored) {
        }
        return result;
    }

    private static List<ProtoField> parseProtoFields(byte[] data) {
        List<ProtoField> fields = new ArrayList<>();
        if (data == null) return fields;
        int position = 0;
        int count = 0;
        while (position < data.length && count++ < 100000) {
            long tag = readProtoVarint(data, position);
            int tagLength = protoVarintLength(data, position);
            if (tagLength <= 0 || tag == 0) break;
            position += tagLength;
            int number = (int) (tag >>> 3);
            int wire = (int) (tag & 7);
            if (number <= 0) break;
            if (wire == 0) {
                long value = readProtoVarint(data, position);
                int length = protoVarintLength(data, position);
                if (length <= 0) break;
                position += length;
                fields.add(new ProtoField(number, wire, value, null));
            } else if (wire == 1) {
                if (position + 8 > data.length) break;
                position += 8;
            } else if (wire == 2) {
                long length = readProtoVarint(data, position);
                int prefix = protoVarintLength(data, position);
                if (prefix <= 0 || length < 0 || length > 16 * 1024 * 1024
                        || position + prefix + length > data.length) break;
                position += prefix;
                byte[] value = new byte[(int) length];
                System.arraycopy(data, position, value, 0, (int) length);
                position += (int) length;
                fields.add(new ProtoField(number, wire, 0, value));
            } else if (wire == 5) {
                if (position + 4 > data.length) break;
                position += 4;
            } else {
                break;
            }
        }
        return fields;
    }

    private static long readProtoVarint(byte[] data, int start) {
        long result = 0;
        int shift = 0;
        for (int pos = start; pos < data.length && shift < 64; pos++, shift += 7) {
            int current = data[pos] & 0xff;
            result |= ((long) (current & 0x7f)) << shift;
            if ((current & 0x80) == 0) return result;
        }
        return -1;
    }

    private static int protoVarintLength(byte[] data, int start) {
        if (start < 0 || start >= data.length) return -1;
        for (int pos = start; pos < data.length && pos - start < 10; pos++) {
            if ((data[pos] & 0x80) == 0) return pos - start + 1;
        }
        return -1;
    }

    private static List<EquippedItem> parseEquippedItems(byte[] serializedInventory,
                                                          Map<Integer, String> itemCodes) {
        List<EquippedItem> result = new ArrayList<>();
        if (serializedInventory == null || serializedInventory.length == 0) return result;
        try {
            BinaryCursor cursor = new BinaryCursor(serializedInventory);
            TreeNode inventory = readTreeAttribute(cursor, 0);
            TreeNode slots = inventory.tree("slots");
            if (slots == null) return result;
            for (Map.Entry<String, Object> entry : slots.values.entrySet()) {
                int slotId;
                try { slotId = Integer.parseInt(entry.getKey()); }
                catch (NumberFormatException ignored) { continue; }
                if (slotId < 0 || slotId > 14 || !(entry.getValue() instanceof ItemStackData)) continue;
                ItemStackData stack = (ItemStackData) entry.getValue();
                if (stack.stackSize <= 0 || stack.itemId < 0) continue;
                String code = itemCodes.get(stack.itemId);
                if (code == null) code = "";
                else if (!code.contains(":")) code = "game:" + code;
                result.add(new EquippedItem(slotId, stack.itemClass, stack.itemId,
                        stack.stackSize, code, stack.shapeVariant, stack.textureVariant));
            }
            result.sort((a, b) -> Integer.compare(a.slotId, b.slotId));
        } catch (Exception ignored) {
            result.clear();
        }
        return result;
    }

    private static TreeNode readTreeAttribute(BinaryCursor cursor, int depth) {
        if (depth > 24) throw new IllegalArgumentException("TreeAttribute nesting too deep");
        TreeNode tree = new TreeNode();
        int count = 0;
        while (cursor.position < cursor.data.length && count++ < 4096) {
            int type = cursor.readUnsignedByte();
            if (type == 0) return tree;
            String key = cursor.readString(512);
            tree.values.put(key, readTreeValue(cursor, type, depth));
        }
        throw new IllegalArgumentException("Unterminated TreeAttribute");
    }

    private static Object readTreeValue(BinaryCursor cursor, int type, int depth) {
        switch (type) {
            case 1: return cursor.readInt32();
            case 2: return cursor.readInt64();
            case 3: {
                long bits = cursor.readInt64();
                return Double.longBitsToDouble(bits);
            }
            case 4: {
                int bits = cursor.readInt32();
                return Float.intBitsToFloat(bits);
            }
            case 5: return cursor.readString(1024 * 1024);
            case 6: return readTreeAttribute(cursor, depth + 1);
            case 7: {
                boolean isNull = cursor.readUnsignedByte() != 0;
                if (isNull) return null;
                int itemClass = cursor.readInt32();
                int itemId = cursor.readInt32();
                int stackSize = cursor.readInt32();
                TreeNode attributes = readTreeAttribute(cursor, depth + 1);
                return new ItemStackData(itemClass, itemId, stackSize, attributes);
            }
            case 8: {
                int length = cursor.readUnsignedShort();
                cursor.skip(length);
                return null;
            }
            case 9: return cursor.readUnsignedByte() != 0;
            case 10: {
                int count = checkedArrayLength(cursor.readInt32(), 4096);
                for (int i = 0; i < count; i++) cursor.readString(1024 * 1024);
                return null;
            }
            case 11: {
                int count = checkedArrayLength(cursor.readInt32(), 65536);
                cursor.skip((long) count * 4);
                return null;
            }
            case 12: {
                int count = checkedArrayLength(cursor.readInt32(), 65536);
                cursor.skip((long) count * 4);
                return null;
            }
            case 13: {
                int count = checkedArrayLength(cursor.readInt32(), 65536);
                cursor.skip((long) count * 8);
                return null;
            }
            case 14: {
                int count = checkedArrayLength(cursor.readInt32(), 4096);
                for (int i = 0; i < count; i++) readTreeAttribute(cursor, depth + 1);
                return null;
            }
            case 15: {
                int count = checkedArrayLength(cursor.readInt32(), 65536);
                cursor.skip((long) count * 8);
                return null;
            }
            case 16: {
                int count = checkedArrayLength(cursor.readInt32(), 65536);
                cursor.skip(count);
                return null;
            }
            case 17: {
                int width = cursor.readUnsignedShort();
                int height = cursor.readUnsignedShort();
                cursor.skip((long) width * height);
                return null;
            }
            default: throw new IllegalArgumentException("Unknown TreeAttribute type " + type);
        }
    }

    private static String stringValue(Object value) {
        return value instanceof String ? (String) value : "";
    }

    private static int checkedArrayLength(int length, int maximum) {
        if (length < 0 || length > maximum) throw new IllegalArgumentException("Invalid TreeAttribute array length");
        return length;
    }

    private static String slotName(int slotId) {
        switch (slotId) {
            case 0: return "Cabeça";
            case 1: return "Ombros";
            case 2: return "Peitoral";
            case 3: return "Calças";
            case 4: return "Botas";
            case 5: return "Luvas";
            case 6: return "Pescoço";
            case 7: return "Emblema";
            case 8: return "Rosto";
            case 9: return "Cintura";
            case 10: return "Braços";
            case 11: return "Sobretudo";
            case 12: return "Armadura da cabeça";
            case 13: return "Armadura do corpo";
            case 14: return "Armadura das pernas";
            default: return "Equipamento";
        }
    }

    /**
     * Reads the UTF-8 string format emitted by System.IO.BinaryWriter.Write(string).
     */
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
