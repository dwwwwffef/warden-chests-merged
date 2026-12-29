package wardenchests;

import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.item.ItemStack;
import net.minecraft.text.Text;

/** Merged Base & Automation settings (from warden-chests BaseScreen + warden-auto triggers/chests). */
public final class BaseScreen extends Screen {
    private static final int PANEL_W = 340;
    private static final int PANEL_H = 264;
    private final Screen parent;

    public BaseScreen(Screen parent) {
        super(Text.literal("База и Авто-действия"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        clearChildren();
        ChestConfig c = ChestConfig.get();
        int px = (width - PANEL_W) / 2;
        int py = Math.max(4, (height - PANEL_H) / 2);
        int halfW = (PANEL_W - 26) / 2;

        toggle(px + 10, py + 28, halfW, "Авто-возрождение", () -> c.autoRespawn, () -> c.autoRespawn = !c.autoRespawn);
        toggle(px + 16 + halfW, py + 28, halfW, "Авто-ТП (инв.)", () -> c.autoHomeOnFull, () -> c.autoHomeOnFull = !c.autoHomeOnFull);

        toggle(px + 10, py + 50, halfW, "Авто-ТП (невид.)", () -> c.autoHomeOnInvisLow, () -> c.autoHomeOnInvisLow = !c.autoHomeOnInvisLow);
        toggle(px + 16 + halfW, py + 50, halfW, "Авто-логистика", () -> c.autoBaseLogistics, () -> c.autoBaseLogistics = !c.autoBaseLogistics);

        toggle(px + 10, py + 72, halfW, "Авто-еда", () -> c.autoEat, () -> c.autoEat = !c.autoEat);
        toggle(px + 16 + halfW, py + 72, halfW, "Авто-зелье", () -> c.autoPotion, () -> c.autoPotion = !c.autoPotion);

        toggle(px + 10, py + 94, halfW, "Возврат на варден", () -> c.autoReturnToWarden, () -> c.autoReturnToWarden = !c.autoReturnToWarden);
        toggle(px + 16 + halfW, py + 94, halfW, "Сигналы «на базу»", () -> c.baseSignals, () -> c.baseSignals = !c.baseSignals);

        number(px + 108, py + 120, 48, c.potionCount, v -> c.potionCount = Math.min(36, v));
        number(px + 206, py + 120, 48, c.foodCount, v -> c.foodCount = Math.min(2304, v));
        number(px + 292, py + 120, 38, c.freeSlots, v -> c.freeSlots = Math.min(27, v));

        button(px + 10, py + 144, halfW, "Зелье из руки", () -> fromHand(true));
        button(px + 16 + halfW, py + 144, halfW, "Еда из руки", () -> fromHand(false));

        button(px + 10, py + 168, halfW, "+ Сундук склада (взгляд)", () -> addTargetedChest(true));
        button(px + 16 + halfW, py + 168, halfW, "+ Сундук припасов (взгляд)", () -> addTargetedChest(false));

        int actW = (PANEL_W - 28) / 3;
        button(px + 10, py + 194, actW, "§aНа склад", () -> {
            AutoActions.startStorageCycle(client, true);
            close();
        });
        button(px + 14 + actW, py + 194, actW, "§bЗа припасами", () -> {
            AutoActions.startSupplyCycle(client, true);
            close();
        });
        button(px + 18 + actW * 2, py + 194, actW, "§cСтоп авто", () -> {
            AutoActions.cancel(client);
            HumanWalker.setEnabled(client, false);
        });

        button(px + 10, py + 234, halfW, "Команды (K / N)…", () -> client.setScreen(new CommandScreen(this)));
        button(px + 16 + halfW, py + 234, halfW, "Назад", this::close);
    }

    private void addTargetedChest(boolean storage) {
        if (client.crosshairTarget instanceof net.minecraft.util.hit.BlockHitResult hit
                && client.crosshairTarget.getType() == net.minecraft.util.hit.HitResult.Type.BLOCK) {
            String world = ChestTracker.worldKey(client);
            if (world.endsWith("#?")) {
                if (client.player != null) {
                    client.player.sendMessage(Text.literal("§c[Warden] Анархия не определена — подожди 1 сек"), true);
                }
                return;
            }
            String key = world + "@" + AutoActions.formatPos(hit.getBlockPos());
            ChestConfig c = ChestConfig.get();
            if (storage) {
                if (!c.storageChests.contains(key)) c.storageChests.add(key);
                c.supplyChests.remove(key);
            } else {
                if (!c.supplyChests.contains(key)) c.supplyChests.add(key);
                c.storageChests.remove(key);
            }
            ChestConfig.save();
            if (client.player != null) {
                client.player.sendMessage(Text.literal("§b[Warden] §fДобавлен сундук "
                        + (storage ? "склада: " : "припасов: ") + AutoActions.formatPos(hit.getBlockPos())), true);
            }
        }
    }

    private void fromHand(boolean potion) {
        if (client.player == null) return;
        ItemStack stack = client.player.getMainHandStack();
        if (stack.isEmpty()) return;
        ChestConfig c = ChestConfig.get();
        if (potion) c.potionKey = Loot.key(stack);
        else c.foodKey = Loot.key(stack);
        ChestConfig.save();
    }

    private static String labelOf(String key) {
        return key == null || key.isEmpty() ? "не задано" : key.substring(key.indexOf('|') + 1);
    }

    private void toggle(int x, int y, int w, String label, BooleanSupplier state, Runnable flip) {
        addDrawableChild(ButtonWidget.builder(Text.literal(label + ": " + (state.getAsBoolean() ? "§aВКЛ" : "§cВЫКЛ")),
                b -> {
                    flip.run();
                    b.setMessage(Text.literal(label + ": " + (state.getAsBoolean() ? "§aВКЛ" : "§cВЫКЛ")));
                }).dimensions(x, y, w, 19).build());
    }

    private void button(int x, int y, int w, String label, Runnable action) {
        addDrawableChild(ButtonWidget.builder(Text.literal(label), b -> action.run())
                .dimensions(x, y, w, 20).build());
    }

    private void number(int x, int y, int w, int value, IntConsumer set) {
        TextFieldWidget field = new TextFieldWidget(textRenderer, x, y, w, 17, Text.empty());
        field.setMaxLength(4);
        field.setText(String.valueOf(value));
        field.setChangedListener(text -> {
            if (text.matches("\\d{1,4}")) {
                set.accept(Integer.parseInt(text));
            }
        });
        addDrawableChild(field);
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        UiTheme.backdrop(context, width, height);
        int px = (width - PANEL_W) / 2;
        int py = Math.max(4, (height - PANEL_H) / 2);

        UiTheme.panel(context, px, py, PANEL_W, PANEL_H);
        UiTheme.headerBar(context, textRenderer, px, py, PANEL_W, 22,
                "База и Авто-действия",
                Travel.isInPvp() ? "PvP " + Travel.pvpSeconds() + "с" : "PvP: нет");

        context.drawTextWithShadow(textRenderer, Text.literal("Зелий:"), px + 68, py + 124, UiTheme.MUTED);
        context.drawTextWithShadow(textRenderer, Text.literal("Еды:"), px + 174, py + 124, UiTheme.MUTED);
        context.drawTextWithShadow(textRenderer, Text.literal("Слотов:"), px + 258, py + 124, UiTheme.MUTED);

        ChestConfig c = ChestConfig.get();
        UiTheme.card(context, px + 10, py + 216, PANEL_W - 20, 15, UiTheme.ACCENT);
        String info = "Склад: " + AutoActions.allStoragePositions(client).size()
                + " · Припасы: " + AutoActions.allSupplyPositions(client).size()
                + " · " + labelOf(c.foodKey) + " / " + labelOf(c.potionKey);
        context.drawTextWithShadow(textRenderer, Text.literal(textRenderer.trimToWidth(info, PANEL_W - 34)),
                px + 16, py + 220, UiTheme.TEXT);

        super.render(context, mouseX, mouseY, delta);
    }

    @Override
    public void close() {
        ChestConfig.save();
        client.setScreen(parent);
    }

    @Override
    public boolean shouldPause() {
        return false;
    }
}
