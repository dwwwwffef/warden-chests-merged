package mineboost;

import com.google.gson.Gson;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.CloudRenderMode;
import net.minecraft.client.option.GameOptions;

import java.nio.file.Files;
import java.nio.file.Path;

public final class Config {
    public boolean enabled = false; // auto-mine mode
    public boolean boxPvp = false;
    public boolean hidePlayers = true;
    public boolean hideDrops = true;
    public boolean hideParticles = true;
    public boolean lowGraphics = true;

    // Graphics as they were before "lowGraphics", so they can be restored
    boolean saved = false;
    int viewDistance;
    int biomeBlend;
    boolean entityShadows;
    CloudRenderMode clouds;
    boolean savedPvp = false;
    boolean smoothLight;
    boolean vsync;
    int maxFps;

    public boolean active() {
        return enabled || boxPvp;
    }

    private static final Gson GSON = new Gson();
    private static Config instance = new Config();

    public static Config get() {
        return instance;
    }

    private static Path path() {
        return FabricLoader.getInstance().getConfigDir().resolve("mine_boost.json");
    }

    static void load() {
        try {
            if (Files.exists(path())) {
                Config c = GSON.fromJson(Files.readString(path()), Config.class);
                if (c != null) instance = c;
            }
        } catch (Exception e) {
            System.err.println("[MineBoost] config load failed: " + e);
        }
    }

    static void save() {
        try {
            Files.writeString(path(), GSON.toJson(instance));
        } catch (Exception e) {
            System.err.println("[MineBoost] config save failed: " + e);
        }
    }

    /** Applies or restores the vanilla video settings. */
    static void applyGraphics() {
        Config c = instance;
        GameOptions o = MinecraftClient.getInstance().options;
        // Always restore first, so switching modes never saves already lowered values
        if (c.saved) {
            o.getViewDistance().setValue(c.viewDistance);
            o.getBiomeBlendRadius().setValue(c.biomeBlend);
            o.getEntityShadows().setValue(c.entityShadows);
            o.getCloudRenderMode().setValue(c.clouds);
            c.saved = false;
        }
        if (c.savedPvp) {
            o.getAo().setValue(c.smoothLight);
            o.getEnableVsync().setValue(c.vsync);
            o.getMaxFps().setValue(c.maxFps);
            c.savedPvp = false;
        }
        if (c.active() && c.lowGraphics) {
            c.viewDistance = o.getViewDistance().getValue();
            c.biomeBlend = o.getBiomeBlendRadius().getValue();
            c.entityShadows = o.getEntityShadows().getValue();
            c.clouds = o.getCloudRenderMode().getValue();
            c.saved = true;
            o.getViewDistance().setValue(Math.min(c.boxPvp ? 5 : 4, c.viewDistance));
            o.getBiomeBlendRadius().setValue(0);
            o.getEntityShadows().setValue(false);
            o.getCloudRenderMode().setValue(CloudRenderMode.OFF);
            if (c.boxPvp) {
                c.smoothLight = o.getAo().getValue();
                c.vsync = o.getEnableVsync().getValue();
                c.maxFps = o.getMaxFps().getValue();
                c.savedPvp = true;
                o.getAo().setValue(false);
                o.getEnableVsync().setValue(false);
                o.getMaxFps().setValue(260);
            }
        }
        o.write();
    }
}
