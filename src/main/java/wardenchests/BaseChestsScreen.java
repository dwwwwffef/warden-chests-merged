package wardenchests;

import java.util.List;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;

/** The remembered storage and supply chests of this world: add the one looked at, remove any. */
public final class BaseChestsScreen extends Screen {
    private static final int PANEL_W = 348;
    private static final int PANEL_H = 236;
    private static final int ROWS = 6;
    private final Screen parent;
    private int storagePage;
    private int supplyPage;

    public BaseChestsScreen(Screen parent) {
        super(Text.literal("Сундуки базы"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        clearChildren();
        int px = (width - PANEL_W) / 2;
        int py = Math.max(4, (height - PANEL_H) / 2);
        int halfW = (PANEL_W - 26) / 2;
        column(px + 10, py, halfW, true);
        column(px + 16 + halfW, py, halfW, false);
        button(px + 10, py + PANEL_H - 26, PANEL_W - 20, "Назад", UiTheme.EMERALD, this::close);
    }

    private void column(int x, int py, int w, boolean storage) {
        List<BlockPos> list = storage ? AutoActions.allStoragePositions(client)
                : AutoActions.allSupplyPositions(client);
        int pages = Math.max(1, (list.size() + ROWS - 1) / ROWS);
        int page = Math.min(storage ? storagePage : supplyPage, pages - 1);

        button(x, py + 30, w, "+ Добавить (взгляд)", UiTheme.ACCENT, () -> {
            add(storage);
            init();
        });
        for (int i = 0; i < ROWS && page * ROWS + i < list.size(); i++) {
            BlockPos pos = list.get(page * ROWS + i);
            String label = "✖ " + pos.getX() + " " + pos.getY() + " " + pos.getZ() + "  ("
                    + Math.round(Math.sqrt(pos.getSquaredDistance(client.player.getBlockPos()))) + "м)";
            button(x, py + 66 + i * 22, w, label, UiTheme.DANGER, () -> {
                remove(pos, storage);
                init();
            });
        }
        if (pages > 1) {
            button(x, py + 66 + ROWS * 22, w, "Стр. " + (page + 1) + "/" + pages + " →", UiTheme.ACCENT, () -> {
                if (storage) storagePage = (page + 1) % pages;
                else supplyPage = (page + 1) % pages;
                init();
            });
        }
    }

    /** Adds the block the player is looking at, moving it out of the other list. */
    private void add(boolean storage) {
        HitResult target = client.player.raycast(8.0, 1.0F, false);
        String world = ChestTracker.worldKey(client);
        if (world.endsWith("#?")) {
            say("Анархия не определена, подожди секунду");
            return;
        }
        if (!(target instanceof BlockHitResult hit) || target.getType() != HitResult.Type.BLOCK
                || !(client.world.getBlockEntity(hit.getBlockPos()) instanceof net.minecraft.inventory.Inventory)) {
            say("Закрой меню, посмотри на сундук или бочку и открой снова");
            return;
        }
        BlockPos pos = hit.getBlockPos();
        remove(pos, !storage);
        remove(pos, storage);
        ChestConfig c = ChestConfig.get();
        (storage ? c.storageChests : c.supplyChests).add(world + "@" + AutoActions.formatPos(pos));
        ChestConfig.save();
        say("Добавлен сундук " + (storage ? "склада: " : "припасов: ") + AutoActions.formatPos(pos));
    }

    /** Forgets a chest in both the old and the new list of its kind. */
    private void remove(BlockPos pos, boolean storage) {
        ChestConfig c = ChestConfig.get();
        String world = ChestTracker.worldKey(client);
        String spot = AutoActions.formatPos(pos);
        String scoped = world + "@" + spot;
        if (storage) {
            c.storageChests.removeIf(s -> s.equals(scoped) || s.equals(spot));
            c.storages.remove(scoped);
        } else {
            c.supplyChests.removeIf(s -> s.equals(scoped) || s.equals(spot));
            c.supplies.remove(scoped);
            if (spot.equals(c.bases.get(world))) {
                c.bases.remove(world);
            }
        }
        ChestConfig.save();
    }

    private void say(String text) {
        client.player.sendMessage(Text.literal("§b[Warden] §f" + text), false);
    }

    private void button(int x, int y, int w, String label, int accent, Runnable action) {
        addDrawableChild(new UiTheme.SculkButton(x, y, w, 20, Text.literal(label), null, accent, action));
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        UiTheme.backdrop(context, width, height);
        int px = (width - PANEL_W) / 2;
        int py = Math.max(4, (height - PANEL_H) / 2);
        int halfW = (PANEL_W - 26) / 2;
        UiTheme.panel(context, px, py, PANEL_W, PANEL_H);
        UiTheme.headerBar(context, textRenderer, px, py, PANEL_W, 24, "Сундуки базы", "✖ — удалить");
        context.drawTextWithShadow(textRenderer,
                Text.literal("Склад: " + AutoActions.allStoragePositions(client).size()),
                px + 10, py + 54, UiTheme.MUTED);
        context.drawTextWithShadow(textRenderer,
                Text.literal("Припасы: " + AutoActions.allSupplyPositions(client).size()),
                px + 16 + halfW, py + 54, UiTheme.MUTED);
        super.render(context, mouseX, mouseY, delta);
    }

    @Override
    public void close() {
        client.setScreen(parent);
    }

    @Override
    public boolean shouldPause() {
        return false;
    }
}
