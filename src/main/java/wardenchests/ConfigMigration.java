package wardenchests;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.world.HeightLimitView;

/** Reads saves of any version entry by entry, so one bad record never loses the rest. */
final class ConfigMigration {
    static final int SCHEMA = 2;
    private static int migrated;
    private static int warnings;
    private static long shownSince;
    private static Object checkedWorld;

    private ConfigMigration() {
    }

    private static void warn(String text) {
        warnings++;
        System.err.println("[warden_chests] MIGRATION WARNING: " + text);
    }

    /** Text for the HUD: empty when there is nothing to report, or after 30 seconds on screen. */
    static String status() {
        if (migrated == 0 && warnings == 0) {
            return "";
        }
        long now = System.currentTimeMillis();
        if (shownSince == 0) {
            shownSince = now;
        }
        return now - shownSince > 30_000L ? ""
                : "Миграция: обновлено " + migrated + ", предупреждений " + warnings + " (см. лог)";
    }

    static boolean changed() {
        return migrated > 0;
    }

    static boolean troubled() {
        return warnings > 0;
    }

    /** Keeps the original before anything overwrites it. */
    static boolean backup(Path file) {
        Path copy = file.resolveSibling(file.getFileName() + ".bak-" + System.currentTimeMillis());
        try {
            Files.copy(file, copy);
            System.out.println("[warden_chests] Old save kept as " + copy.getFileName());
            return true;
        } catch (IOException e) {
            warn("cannot back up " + file.getFileName() + ": " + e);
            return false;
        }
    }

    static ChestConfig read(Gson gson, Path file) {
        ChestConfig config = new ChestConfig();
        JsonObject root;
        try {
            root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (IOException | RuntimeException e) {
            warn("cannot read " + file.getFileName() + ", starting with defaults: " + e);
            return config;
        }
        for (Field field : ChestConfig.class.getDeclaredFields()) {
            JsonElement value = root.get(field.getName());
            if (Modifier.isStatic(field.getModifiers()) || value == null || value.isJsonNull()) {
                continue;
            }
            try {
                read(gson, config, field, value);
            } catch (IllegalAccessException | RuntimeException e) {
                warn("field " + field.getName() + " not read: " + e);
            }
        }
        return config;
    }

    @SuppressWarnings("unchecked")
    private static void read(Gson gson, ChestConfig config, Field field, JsonElement value)
            throws IllegalAccessException {
        Type type = field.getGenericType();
        Object current = field.get(config);
        if (current instanceof Collection<?> && value.isJsonArray()) {
            Type item = ((ParameterizedType) type).getActualTypeArguments()[0];
            Collection<Object> target = (Collection<Object>) current;
            target.clear();
            for (JsonElement element : value.getAsJsonArray()) {
                try {
                    Object read = gson.fromJson(element, item);
                    if (read != null) {
                        target.add(read);
                    }
                } catch (RuntimeException e) {
                    warn("entry of " + field.getName() + " not read: " + element);
                }
            }
        } else if (current instanceof Map<?, ?> && value.isJsonObject()) {
            Type item = ((ParameterizedType) type).getActualTypeArguments()[1];
            Map<String, Object> target = (Map<String, Object>) current;
            target.clear();
            for (Map.Entry<String, JsonElement> element : value.getAsJsonObject().entrySet()) {
                try {
                    Object read = gson.fromJson(element.getValue(), item);
                    if (read != null) {
                        target.put(element.getKey(), read);
                    }
                } catch (RuntimeException e) {
                    warn("entry " + element.getKey() + " of " + field.getName() + " not read");
                }
            }
        } else {
            Object read = gson.fromJson(value, type);
            if (read != null) {
                field.set(config, read);
            }
        }
    }

    /** Brings keys and coordinates to the current spelling. Safe to run on every start. */
    static void normalize(ChestConfig c) {
        long now = System.currentTimeMillis();
        for (ChestConfig.Chest chest : c.chests) {
            String world = WorldKeys.canonical(chest.world);
            if (!world.equals(chest.world)) {
                chest.world = world;
                migrated++;
            }
            if (world.isEmpty()) {
                warn("chest " + ChestConfig.spot(chest.x, chest.y, chest.z) + " has no world; kept, not shown");
            }
            if (chest.seenAt <= 0) {
                chest.seenAt = now; // otherwise it would expire at once
                migrated++;
            }
        }
        c.anarchyServers = keys(c.anarchyServers, WorldKeys::server);
        c.trialSpots = keys(c.trialSpots, ConfigMigration::spotOrSame);
        c.storages = keys(c.storages, WorldKeys::scoped);
        c.supplies = keys(c.supplies, WorldKeys::scoped);
        c.supplyChests.replaceAll(ConfigMigration::moved);
        c.storageChests.replaceAll(ConfigMigration::moved);
        c.spots = rekey(c.spots, ConfigMigration::spotOrSame);
        c.loadRange = rekey(c.loadRange, ConfigMigration::spotOrSame);
        // Only a cache of hologram distances; its keys are parsed every scan.
        c.loadRange.keySet().removeIf(key -> {
            boolean bad = WorldKeys.spot(key) == null;
            if (bad) {
                warn("unreadable loadRange key " + key + " removed (kept in the backup)");
            }
            return bad;
        });
        c.bases = rekey(c.bases, WorldKeys::canonical);
        c.bases.replaceAll((world, spot) -> spotOrSame(spot));
        for (ChestConfig.FavoriteRoute route : c.favoriteRoutes) {
            if (route.spots == null) {
                route.spots = new ArrayList<>();
                warn("route " + route.name + " had no points");
            }
            if (route.world != null && !route.world.isEmpty()) {
                String world = WorldKeys.canonical(route.world);
                if (!world.equals(route.world)) {
                    route.world = world;
                    migrated++;
                }
            }
            route.spots.replaceAll(ConfigMigration::moved);
        }
        for (String key : c.spots.keySet()) {
            if (WorldKeys.spot(key) == null) {
                warn("unreadable point " + key + "; kept, not shown");
            }
        }
        for (ChestConfig.Chest chest : c.chests) {
            int hash = chest.world.lastIndexOf('#');
            int bar = chest.world.indexOf('|');
            if (hash < 0 && bar > 0 && c.anarchyServers.contains(chest.world.substring(0, bar))) {
                warn("chest " + ChestConfig.spot(chest.x, chest.y, chest.z)
                        + " has no anarchy number; kept, not shown");
            }
        }
    }

    /** Heights outside the current world point to an old offset or format. Nothing is changed. */
    static void checkHeights(ChestConfig c, HeightLimitView world, String worldKey) {
        if (world == checkedWorld) {
            return;
        }
        checkedWorld = world;
        List<String> places = new ArrayList<>(c.spots.keySet());
        for (ChestConfig.Chest chest : c.chests) {
            if (worldKey.equals(chest.world)) {
                places.add(ChestConfig.spot(chest.x, chest.y, chest.z));
            }
        }
        for (String place : places) {
            String spot = WorldKeys.spot(place);
            if (spot != null && !WorldBounds.contains(world, Integer.parseInt(spot.split(",")[1]))) {
                warn("point " + place + " is outside " + world.getBottomY() + ".." + world.getTopYInclusive()
                        + " (old offset or other dimension?); kept");
                shownSince = 0;
            }
        }
    }

    private static String spotOrSame(String text) {
        String spot = WorldKeys.spot(text);
        return spot == null ? text : spot;
    }

    private static String moved(String entry) {
        String result = WorldKeys.scoped(entry);
        if (result != null && !result.equals(entry)) {
            migrated++;
        }
        return result;
    }

    private static Set<String> keys(Set<String> old, java.util.function.UnaryOperator<String> fix) {
        Set<String> result = new HashSet<>();
        for (String key : old) {
            String fixed = fix.apply(key);
            if (!fixed.equals(key)) {
                migrated++;
            }
            result.add(fixed);
        }
        return result;
    }

    private static <V> Map<String, V> rekey(Map<String, V> old, java.util.function.UnaryOperator<String> fix) {
        Map<String, V> result = new LinkedHashMap<>();
        // Entries already in the current spelling win over old duplicates.
        old.forEach((key, value) -> {
            if (fix.apply(key).equals(key)) {
                result.put(key, value);
            }
        });
        old.forEach((key, value) -> {
            String fixed = fix.apply(key);
            if (!fixed.equals(key)) {
                migrated++;
                result.putIfAbsent(fixed, value);
            }
        });
        return result;
    }
}
