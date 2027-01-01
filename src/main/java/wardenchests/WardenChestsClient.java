package wardenchests;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;

public final class WardenChestsClient implements ClientModInitializer {
    public static final String MOD_ID = "warden_chests";

    @Override
    public void onInitializeClient() {
        ChestConfig.load();
        HumanStyle.load();
        Trails.load();
        ChestAim.load();
        ChestTracker.register();
        Loot.register();

        KeyBinding.Category category = KeyBinding.Category.create(Identifier.of(MOD_ID, "main"));
        KeyBinding menu = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.warden_chests.menu", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_J, category));
        KeyBinding home = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.warden_chests.home", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_K, category));
        KeyBinding warden = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.warden_chests.warden", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_N, category));
        KeyBinding walk = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.warden_chests.walk", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_G, category));

        ClientTickEvents.END_CLIENT_TICK.register(ChestAim::tick);
        ClientTickEvents.END_CLIENT_TICK.register(Trails::tick);
        ClientTickEvents.END_CLIENT_TICK.register(Travel::tick);
        ClientTickEvents.END_CLIENT_TICK.register(HumanStyle::tick);
        ClientTickEvents.END_CLIENT_TICK.register(AutoActions::tick);
        ClientTickEvents.END_CLIENT_TICK.register(HumanWalker::tickCityRoute);

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (home.wasPressed()) {
                Travel.sendWithAnarchy(client, ChestConfig.get().homeAnarchy, ChestConfig.get().homeCommand, false);
            }
            while (warden.wasPressed()) {
                Travel.sendWithAnarchy(client, ChestConfig.get().wardenAnarchy, ChestConfig.get().wardenCommand, false);
            }
            while (walk.wasPressed()) {
                boolean next = !ChestConfig.get().autoWalk;
                if (HumanWalker.trySetEnabled(client, next) && client.player != null) {
                    client.player.sendMessage(
                            Text.literal("§b[Warden] §fАвтоходьба (имитация): " + (next ? "§aВКЛ" : "§cВЫКЛ")), true);
                }
            }
            while (menu.wasPressed()) {
                if (client.currentScreen == null) {
                    client.setScreen(new ChestScreen());
                }
            }
        });
    }
}
