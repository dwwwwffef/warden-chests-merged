package pvpboost;

import com.google.gson.Gson;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.CloudRenderMode;
import net.minecraft.client.option.GameOptions;

import java.nio.file.Files;
import java.nio.file.Path;

public final class Config {
    public boolean enabled = false;
    public boolean hideExtras = true;
    public boolean hideDrops = true;
    public boolean hideParticles = true;
    public boolean lowGraphics = true;

    // Graphics as they were before "lowGraphics", so they can be restored
    boolean saved = false;
    int viewDistance;
    int biomeBlend;
    boolean entityShadows;
    CloudRenderMode clouds;
    boolean smoothLight;
    boolean vsync;
    int maxFps;

    private static final Gson GSON = new Gson();
    private static Config instance = new Config();

    public static Config get() {
        return instance;
    }

    private static Path path() {
        return FabricLoader.getInstance().getConfigDir().resolve("pvp_boost.json");
    }

    static void load() {
        try {
            if (Files.exists(path())) {
                Config c = GSON.fromJson(Files.readString(path()), Config.class);
                if (c != null) instance = c;
            }
        } catch (Exception e) {
            System.err.println("[PvpBoost] config load failed: " + e);
        }
    }

    static void save() {
        try {
            Files.writeString(path(), GSON.toJson(instance));
        } catch (Exception e) {
            System.err.println("[PvpBoost] config save failed: " + e);
        }
    }

    /** Applies or restores the vanilla video settings. */
    static void applyGraphics() {
        Config c = instance;
        GameOptions o = MinecraftClient.getInstance().options;
        boolean want = c.enabled && c.lowGraphics;
        if (want && !c.saved) {
            c.viewDistance = o.getViewDistance().getValue();
            c.biomeBlend = o.getBiomeBlendRadius().getValue();
            c.entityShadows = o.getEntityShadows().getValue();
            c.clouds = o.getCloudRenderMode().getValue();
            c.smoothLight = o.getAo().getValue();
            c.vsync = o.getEnableVsync().getValue();
            c.maxFps = o.getMaxFps().getValue();
            c.saved = true;
            o.getAo().setValue(false);
            o.getEnableVsync().setValue(false);
            o.getMaxFps().setValue(260);
            o.getViewDistance().setValue(Math.min(5, c.viewDistance));
            o.getBiomeBlendRadius().setValue(0);
            o.getEntityShadows().setValue(false);
            o.getCloudRenderMode().setValue(CloudRenderMode.OFF);
            o.write();
        } else if (!want && c.saved) {
            o.getViewDistance().setValue(c.viewDistance);
            o.getBiomeBlendRadius().setValue(c.biomeBlend);
            o.getEntityShadows().setValue(c.entityShadows);
            o.getCloudRenderMode().setValue(c.clouds);
            o.getAo().setValue(c.smoothLight);
            o.getEnableVsync().setValue(c.vsync);
            o.getMaxFps().setValue(c.maxFps);
            c.saved = false;
            o.write();
        }
    }
}
