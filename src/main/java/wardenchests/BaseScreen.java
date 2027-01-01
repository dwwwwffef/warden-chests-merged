package wardenchests;

import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.item.ItemStack;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

/** Ancient City / sculk Base & Automation settings screen. */
public final class BaseScreen extends Screen {
    private static final int PANEL_W = 348;
    private static final int PANEL_H = 268;
    private final Screen parent;
    private final long openedAt = System.currentTimeMillis();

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

        toggle(px + 10, py + 30, halfW, "Авто-возрождение", () -> c.autoRespawn, () -> c.autoRespawn = !c.autoRespawn);
        toggle(px + 16 + halfW, py + 30, halfW, "Авто-ТП (инв.)", () -> c.autoHomeOnFull, () -> c.autoHomeOnFull = !c.autoHomeOnFull);

        toggle(px + 10, py + 52, halfW, "Авто-ТП (невид.)", () -> c.autoHomeOnInvisLow, () -> c.autoHomeOnInvisLow = !c.autoHomeOnInvisLow);
        toggle(px + 16 + halfW, py + 52, halfW, "Авто-логистика", () -> c.autoBaseLogistics, () -> c.autoBaseLogistics = !c.autoBaseLogistics);

        toggle(px + 10, py + 74, halfW, "Авто-еда", () -> c.autoEat, () -> c.autoEat = !c.autoEat);
        toggle(px + 16 + halfW, py + 74, halfW, "Авто-зелье", () -> c.autoPotion, () -> c.autoPotion = !c.autoPotion);

        toggle(px + 10, py + 96, halfW, "Возврат на варден", () -> c.autoReturnToWarden, () -> c.autoReturnToWarden = !c.autoReturnToWarden);
        toggle(px + 16 + halfW, py + 96, halfW, "Сигналы «на базу»", () -> c.baseSignals, () -> c.baseSignals = !c.baseSignals);

        number(px + 110, py + 122, 48, c.potionCount, v -> c.potionCount = Math.min(36, v));
        number(px + 210, py + 122, 48, c.foodCount, v -> c.foodCount = Math.min(2304, v));
        number(px + 298, py + 122, 40, c.freeSlots, v -> c.freeSlots = Math.min(27, v));

        button(px + 10, py + 146, halfW, "Зелье из руки", UiTheme.TEX_ICON_LOOT, UiTheme.ACCENT, () -> fromHand(true));
        button(px + 16 + halfW, py + 146, halfW, "Еда из руки", UiTheme.TEX_ICON_LOOT, UiTheme.EMERALD, () -> fromHand(false));

        button(px + 10, py + 170, halfW, "+ Сундук склада (взгляд)", UiTheme.TEX_ICON_CHESTS, UiTheme.EMERALD, () -> addTargetedChest(true));
        button(px + 16 + halfW, py + 170, halfW, "+ Сундук припасов (взгляд)", UiTheme.TEX_ICON_CHESTS, UiTheme.ACCENT, () -> addTargetedChest(false));

        int actW = (PANEL_W - 28) / 3;
        button(px + 10, py + 196, actW, "На склад", UiTheme.TEX_ICON_ROUTE, UiTheme.EMERALD, () -> {
            AutoActions.startStorageCycle(client, true);
            close();
        });
        button(px + 14 + actW, py + 196, actW, "За припасами", UiTheme.TEX_ICON_ROUTE, UiTheme.ACCENT, () -> {
            AutoActions.startSupplyCycle(client, true);
            close();
        });
        button(px + 18 + actW * 2, py + 196, actW, "Стоп авто", UiTheme.TEX_ICON_LOCK, UiTheme.DANGER, () -> {
            AutoActions.cancel(client);
            HumanWalker.setEnabled(client, false);
        });

        button(px + 10, py + 238, actW, "Сундуки…", UiTheme.TEX_ICON_CHESTS, UiTheme.EMERALD,
                () -> client.setScreen(new BaseChestsScreen(this)));
        button(px + 14 + actW, py + 238, actW, "Команды…", UiTheme.TEX_ICON_SETTINGS, UiTheme.ACCENT,
                () -> client.setScreen(new CommandScreen(this)));
        button(px + 18 + actW * 2, py + 238, actW, "Назад", null, UiTheme.EMERALD, this::close);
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
        final UiTheme.SculkButton[] ref = new UiTheme.SculkButton[1];
        ref[0] = new UiTheme.SculkButton(x, y, w, 19,
                Text.literal(label + ": " + (state.getAsBoolean() ? "ВКЛ" : "ВЫКЛ")),
                null, UiTheme.ACCENT, () -> {
                    flip.run();
                    ref[0].setToggledOn(state.getAsBoolean());
                    ref[0].setMessage(Text.literal(label + ": " + (state.getAsBoolean() ? "ВКЛ" : "ВЫКЛ")));
                }).setToggledOn(state.getAsBoolean());
        addDrawableChild(ref[0]);
    }

    private void button(int x, int y, int w, String label, Identifier icon, int accent, Runnable action) {
        addDrawableChild(new UiTheme.SculkButton(x, y, w, 20, Text.literal(label), icon, accent, action));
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

        UiTheme.pushPanelAnim(context, px + PANEL_W / 2.0f, py + PANEL_H / 2.0f, UiTheme.openProgress(openedAt));
        UiTheme.panel(context, px, py, PANEL_W, PANEL_H);
        UiTheme.headerBar(context, textRenderer, px, py, PANEL_W, 24,
                "База и Авто-действия",
                Travel.isInPvp() ? "PvP " + Travel.pvpSeconds() + "с" : "PvP: нет");

        context.drawTextWithShadow(textRenderer, Text.literal("Зелий:"), px + 70, py + 126, UiTheme.MUTED);
        context.drawTextWithShadow(textRenderer, Text.literal("Еды:"), px + 178, py + 126, UiTheme.MUTED);
        context.drawTextWithShadow(textRenderer, Text.literal("Слотов:"), px + 262, py + 126, UiTheme.MUTED);

        ChestConfig c = ChestConfig.get();
        UiTheme.card(context, px + 10, py + 219, PANEL_W - 20, 15, UiTheme.ACCENT);
        String info = "Склад: " + AutoActions.allStoragePositions(client).size()
                + " · Припасы: " + AutoActions.allSupplyPositions(client).size()
                + " · " + labelOf(c.foodKey) + " / " + labelOf(c.potionKey);
        context.drawTextWithShadow(textRenderer, Text.literal(textRenderer.trimToWidth(info, PANEL_W - 34)),
                px + 16, py + 223, UiTheme.TEXT);

        super.render(context, mouseX, mouseY, delta);
        UiTheme.popPanelAnim(context);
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
