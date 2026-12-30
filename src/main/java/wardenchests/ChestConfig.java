package wardenchests;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.fabricmc.loader.api.FabricLoader;

public final class ChestConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static ChestConfig instance = new ChestConfig();

    // --- Warden Chests core ---
    public boolean warden = true;
    public boolean wardenParticles = true;
    public Set<String> anarchyServers = new HashSet<>();
    public boolean markers = true;
    public int forgetRange = 500;
    public static final int FORGET_NEVER = 2000;
    public boolean showKeyTrials = true;
    public boolean showOminous = true;
    public boolean route = true;
    public boolean useKeys = true;
    public boolean warden3d = true;
    public boolean remindKey = true;
    public boolean remindOminous = true;
    public boolean remindPlain = false;
    public boolean showPlain = true;
    public int listRows = 4;
    public int listScale = 75;
    public int listX = 33;
    public int listY = 9;
    public boolean zone = true;
    public int x1 = -2100;
    public int x2 = -1900;
    public int y1 = -64;
    public int y2 = 0;
    public int z1 = -2100;
    public int z2 = -1900;
    public boolean debug = false;
    public int schema = 0;
    /** Extra loot: "namespace:item", "namespace:*" or "#namespace:tag". */
    public List<String> extraLootIds = new ArrayList<>();
    /** For tests: take anything rare, enchanted or specially named. */
    public boolean lootAllValuable = false;
    /** For tests: take modded items and items with a custom model. */
    public boolean lootUnknownItems = false;
    /** When true, loot works as a blacklist (take everything except blacklisted/junk items). */
    public boolean lootBlacklistMode = true;
    /** Automatically skip obvious junk such as arrows, spawn eggs, and plain trash. */
    public boolean filterJunk = true;
    /** Blacklisted loot: "namespace:item", "namespace:*", "#namespace:tag" or "class:ClassName". */
    public List<String> blacklistIds = new ArrayList<>();
    public List<Chest> chests = new ArrayList<>();
    public Set<String> trialSpots = new HashSet<>();
    public Map<String, String> spots = new HashMap<>();
    public Map<String, Double> loadRange = new HashMap<>();

    // --- Loot & Auto-Open ---
    public boolean autoLoot = true;
    public int lootDelayMs = 200;
    public boolean autoClose = false;
    public Map<String, String> valuables = new LinkedHashMap<>();
    public Map<String, String> blacklist = new LinkedHashMap<>();
    public Set<String> storages = new HashSet<>();
    public boolean autoOpen = false;
    public boolean autoTurn = false;

    // --- Base & Supplies ---
    public Set<String> supplies = new HashSet<>();
    public Map<String, String> bases = new HashMap<>();
    public String potionKey = "";
    public String foodKey = "minecraft:golden_carrot|Золотая морковь";
    public int potionCount = 2;
    public int foodCount = 32;
    public int freeSlots = 7;
    public boolean baseSignals = true;

    // --- Trails & Favorite Routes ---
    public boolean trails = true;
    public int trailsEpoch = 0;
    public List<FavoriteRoute> favoriteRoutes = new ArrayList<>();
    public int activeFavoriteRoute = -1; // -1 = dynamic optimal route

    // --- Travel Commands (with optional anarchy number/command) ---
    public String homeCommand = "/home home";
    public String homeAnarchy = "";
    public String homeCommand2 = "/home base";
    public String homeAnarchy2 = "";
    public String homeCommand3 = "";
    public String wardenCommand = "/warp warden";
    public String wardenAnarchy = "";
    public String wardenCommand2 = "";
    public String wardenAnarchy2 = "";
    public String wardenCommand3 = "";

    // --- Merged from Warden Auto ---
    public boolean autoWalk = false; // Main menu toggle (learning is ALWAYS ON!)
    public boolean autoRespawn = true;
    public boolean autoHomeOnFull = true;
    public boolean autoHomeOnInvisLow = true;
    public boolean autoEat = true;
    public boolean autoPotion = true;
    public boolean autoBaseLogistics = true;
    public boolean autoReturnToWarden = false;
    public int lowFood = 14;
    public float lowHealth = 12.0f;
    public int pvpCooldownSeconds = 15;
    public int invisWarnSeconds = 60;
    public List<String> supplyChests = new ArrayList<>(); // "x,y,z"
    public List<String> storageChests = new ArrayList<>(); // "x,y,z"

    // --- HUD Badges ---
    public boolean showHudBadges = true;

    public static String spot(int x, int y, int z) {
        return x + "," + y + "," + z;
    }

    public static final class Chest {
        public String world;
        public int x;
        public int y;
        public int z;
        public long readyAt;
        public boolean open;
        public long seenAt;
        public String kind;
        public boolean trial;
    }

    public static final class FavoriteRoute {
        public String name;
        public String world;
        public List<String> spots = new ArrayList<>();

        public FavoriteRoute() {
        }

        public FavoriteRoute(String name, String world, List<String> spots) {
            this.name = name;
            this.world = world;
            this.spots = new ArrayList<>(spots);
        }
    }

    public static String kindName(Chest chest) {
        return "ender".equals(chest.kind) ? "ender" : chest.trial ? "trial"
                : "barrel".equals(chest.kind) ? "barrel" : "plain";
    }

    public static ChestConfig get() {
        return instance;
    }

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("warden_chests.json");
    }

    /** Set when the old file could not be backed up: then it is never overwritten. */
    private static boolean readOnly;

    public static void load() {
        boolean existed = Files.exists(file());
        if (existed) {
            instance = ConfigMigration.read(GSON, file());
        }
        ensureDefaults(instance);
        instance.migrateFromWardenAuto();
        ConfigMigration.normalize(instance);
        boolean upgrade = existed && instance.schema < ConfigMigration.SCHEMA;
        // The old default cut off the bottom four layers of the world.
        if (upgrade && instance.y1 == -60) {
            instance.y1 = -64;
            System.out.println("[warden_chests] Zone bottom moved from -60 to -64");
        }
        instance.schema = ConfigMigration.SCHEMA;
        for (Chest chest : instance.chests) {
            if (chest.trial) {
                instance.trialSpots.add(spot(chest.x, chest.y, chest.z));
            }
        }
        for (Chest chest : instance.chests) {
            chest.trial |= instance.trialSpots.contains(spot(chest.x, chest.y, chest.z));
            instance.spots.put(spot(chest.x, chest.y, chest.z), kindName(chest));
        }
        for (String place : instance.trialSpots) {
            instance.spots.putIfAbsent(place, "trial");
        }
        instance.addBuiltInSpots();
        if (existed && (upgrade || ConfigMigration.changed() || ConfigMigration.troubled())) {
            readOnly = !ConfigMigration.backup(file());
            save();
        }
    }

    private static void ensureDefaults(ChestConfig c) {
        if (c.extraLootIds == null) c.extraLootIds = new ArrayList<>();
        if (c.blacklistIds == null) c.blacklistIds = new ArrayList<>();
        if (c.anarchyServers == null) c.anarchyServers = new HashSet<>();
        if (c.chests == null) c.chests = new ArrayList<>();
        if (c.trialSpots == null) c.trialSpots = new HashSet<>();
        if (c.spots == null) c.spots = new HashMap<>();
        if (c.loadRange == null) c.loadRange = new HashMap<>();
        if (c.valuables == null) c.valuables = new LinkedHashMap<>();
        if (c.blacklist == null) c.blacklist = new LinkedHashMap<>();
        if (c.storages == null) c.storages = new HashSet<>();
        if (c.supplies == null) c.supplies = new HashSet<>();
        if (c.bases == null) c.bases = new HashMap<>();
        if (c.favoriteRoutes == null) c.favoriteRoutes = new ArrayList<>();
        if (c.supplyChests == null) c.supplyChests = new ArrayList<>();
        if (c.storageChests == null) c.storageChests = new ArrayList<>();
        if (c.potionKey == null) c.potionKey = "";
        if (c.foodKey == null) c.foodKey = "";
        if (c.homeCommand == null) c.homeCommand = "/home home";
        if (c.wardenCommand == null) c.wardenCommand = "/warp warden";
        if (c.pvpCooldownSeconds < 1) c.pvpCooldownSeconds = 15;
        if (c.invisWarnSeconds < 10) c.invisWarnSeconds = 60;
    }

    /** Softly imports chests/commands from old warden_auto.json if user had one and merged lists are empty. */
    private void migrateFromWardenAuto() {
        Path legacy = FabricLoader.getInstance().getConfigDir().resolve("warden_auto.json");
        if (!Files.exists(legacy)) {
            return;
        }
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> raw = GSON.fromJson(Files.readString(legacy, StandardCharsets.UTF_8), Map.class);
            if (raw == null) {
                return;
            }
            if (supplyChests.isEmpty() && raw.get("supplyChests") instanceof List<?> list) {
                for (Object item : list) {
                    if (item instanceof String s && !s.isBlank() && !supplyChests.contains(s)) {
                        supplyChests.add(s);
                    }
                }
            }
            if (storageChests.isEmpty() && raw.get("storageChests") instanceof List<?> list) {
                for (Object item : list) {
                    if (item instanceof String s && !s.isBlank() && !storageChests.contains(s)) {
                        storageChests.add(s);
                    }
                }
            }
        } catch (IOException | RuntimeException e) {
            System.err.println("[warden_chests] Legacy warden_auto.json migration skipped: " + e);
        }
    }

    private void addBuiltInSpots() {
        try (java.io.InputStream in = ChestConfig.class.getResourceAsStream("/warden_spots.txt")) {
            if (in == null) {
                return;
            }
            for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\\R")) {
                String[] parts = line.trim().split(" ");
                if (parts.length == 2) {
                    spots.putIfAbsent(parts[0], parts[1]);
                    if (parts[1].equals("trial")) {
                        trialSpots.add(parts[0]);
                    }
                }
            }
        } catch (IOException e) {
            System.err.println("[warden_chests] Cannot read chest places: " + e);
        }
    }

    private static final Object WRITING = new Object();
    private static long saves;
    private static long written;

    public static void save() {
        if (readOnly) {
            return;
        }
        String json = GSON.toJson(instance);
        long number = ++saves;
        new Thread(() -> {
            synchronized (WRITING) {
                if (number < written) {
                    return;
                }
                written = number;
                try {
                    Files.writeString(file(), json, StandardCharsets.UTF_8);
                } catch (IOException e) {
                    System.err.println("[warden_chests] Cannot save config: " + e);
                }
            }
        }, "warden-chests-save").start();
    }
}
