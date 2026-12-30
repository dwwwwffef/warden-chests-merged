package wardenchests;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.SliderWidget;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

/** Ancient City / sculk list of loot rules (blacklist or whitelist mode) and auto-loot settings. */
public final class LootScreen extends Screen {
    private static final int ROW = 22;
    private final Screen parent;
    private final long openedAt = System.currentTimeMillis();
    private int page;

    public LootScreen(Screen parent) {
        super(Text.literal("Лут и фильтры"));
        this.parent = parent;
    }

    private static Map<String, String> activeMap() {
        ChestConfig c = ChestConfig.get();
        return c.lootBlacklistMode ? c.blacklist : c.valuables;
    }

    private List<Map.Entry<String, String>> items() {
        return new ArrayList<>(activeMap().entrySet());
    }

    private int perPage() {
        return Math.max(1, (height - 144) / ROW);
    }

    private int pages() {
        return Math.max(1, (items().size() + perPage() - 1) / perPage());
    }

    @Override
    protected void init() {
        clearChildren();
        ChestConfig c = ChestConfig.get();
        page = Math.min(page, pages() - 1);
        int left = width / 2 - 140;

        final UiTheme.SculkButton[] autoRef = new UiTheme.SculkButton[1];
        autoRef[0] = new UiTheme.SculkButton(left, 32, 100, 20, Loot.autoLabel(), UiTheme.TEX_ICON_LOOT, UiTheme.EMERALD, () -> {
            c.autoLoot = !c.autoLoot;
            autoRef[0].setToggledOn(c.autoLoot);
            autoRef[0].setMessage(Loot.autoLabel());
        }).setToggledOn(c.autoLoot);
        addDrawableChild(autoRef[0]);

        final UiTheme.SculkButton[] closeRef = new UiTheme.SculkButton[1];
        closeRef[0] = new UiTheme.SculkButton(left + 102, 32, 84, 20, closeLabel(), null, UiTheme.ACCENT, () -> {
            c.autoClose = !c.autoClose;
            closeRef[0].setToggledOn(c.autoClose);
            closeRef[0].setMessage(closeLabel());
        }).setToggledOn(c.autoClose);
        addDrawableChild(closeRef[0]);

        addDrawableChild(new DelaySlider(left + 188, 32, 92));

        final UiTheme.SculkButton[] openRef = new UiTheme.SculkButton[1];
        openRef[0] = new UiTheme.SculkButton(left, 56, 170, 20, openLabel(), null, UiTheme.ACCENT, () -> {
            c.autoOpen = !c.autoOpen;
            openRef[0].setToggledOn(c.autoOpen);
            openRef[0].setMessage(openLabel());
        }).setToggledOn(c.autoOpen);
        addDrawableChild(openRef[0]);

        final UiTheme.SculkButton[] turnRef = new UiTheme.SculkButton[1];
        turnRef[0] = new UiTheme.SculkButton(left + 172, 56, 108, 20, turnLabel(), null, UiTheme.ACCENT, () -> {
            c.autoTurn = !c.autoTurn;
            turnRef[0].setToggledOn(c.autoTurn);
            turnRef[0].setMessage(turnLabel());
        }).setToggledOn(c.autoTurn);
        addDrawableChild(turnRef[0]);

        addDrawableChild(new UiTheme.SculkButton(left, 80, 146, 20, modeLabel(), null,
                c.lootBlacklistMode ? UiTheme.DANGER : UiTheme.EMERALD, () -> {
                    c.lootBlacklistMode = !c.lootBlacklistMode;
                    page = 0;
                    clearAndInit();
                }).setToggledOn(c.lootBlacklistMode));

        final UiTheme.SculkButton[] junkRef = new UiTheme.SculkButton[1];
        junkRef[0] = new UiTheme.SculkButton(left + 148, 80, 132, 20, junkLabel(), null, UiTheme.AMBER, () -> {
            c.filterJunk = !c.filterJunk;
            junkRef[0].setToggledOn(c.filterJunk);
            junkRef[0].setMessage(junkLabel());
        }).setToggledOn(c.filterJunk);
        addDrawableChild(junkRef[0]);

        List<Map.Entry<String, String>> items = items();
        for (int i = 0; i < perPage() && page * perPage() + i < items.size(); i++) {
            String key = items.get(page * perPage() + i).getKey();
            addDrawableChild(new UiTheme.SculkButton(left + 222, 106 + i * ROW, 58, 19,
                    Text.literal("Убрать"), null, UiTheme.DANGER, () -> {
                        activeMap().remove(key);
                        clearAndInit();
                    }));
        }
        int y = height - 28;
        button("<", left, y, 30, UiTheme.ACCENT, () -> {
            page = Math.max(0, page - 1);
            clearAndInit();
        });
        button(">", left + 32, y, 30, UiTheme.ACCENT, () -> {
            page = Math.min(pages() - 1, page + 1);
            clearAndInit();
        });
        button(c.lootBlacklistMode ? "В ЧС из руки" : "Из руки", left + 66, y, 70,
                c.lootBlacklistMode ? UiTheme.DANGER : UiTheme.EMERALD, () -> {
                    Loot.rememberHand(client);
                    clearAndInit();
                });
        button("Очистить", left + 138, y, 80, UiTheme.DANGER, () -> {
            activeMap().clear();
            clearAndInit();
        });
        button("Назад", left + 222, y, 58, UiTheme.EMERALD, this::close);
    }

    private static Text modeLabel() {
        return Text.literal(ChestConfig.get().lootBlacklistMode ? "Режим: Чёрный список" : "Режим: Белый список");
    }

    private static Text junkLabel() {
        return Text.literal("Фильтр мусора: " + (ChestConfig.get().filterJunk ? "да" : "нет"));
    }

    private static Text openLabel() {
        return Text.literal("Открывать готовые: " + (ChestConfig.get().autoOpen ? "да" : "нет"));
    }

    private static Text turnLabel() {
        return Text.literal("Поворот: " + (ChestConfig.get().autoTurn ? "да" : "нет"));
    }

    private static Text closeLabel() {
        return Text.literal("Закрывать: " + (ChestConfig.get().autoClose ? "да" : "нет"));
    }

    private static final class DelaySlider extends SliderWidget {
        DelaySlider(int x, int y, int width) {
            super(x, y, width, 20, Text.empty(), (ChestConfig.get().lootDelayMs - 50) / 950.0);
            updateMessage();
        }

        private int delay() {
            return 50 + (int) Math.round(value * 95) * 10;
        }

        @Override
        protected void updateMessage() {
            setMessage(Text.literal(delay() + " мс"));
        }

        @Override
        protected void applyValue() {
            ChestConfig.get().lootDelayMs = delay();
        }
    }

    private void button(String label, int x, int y, int w, int accent, Runnable action) {
        addDrawableChild(new UiTheme.SculkButton(x, y, w, 20, Text.literal(label), null, accent, action));
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        UiTheme.backdrop(context, width, height);
        int left = width / 2 - 140;
        UiTheme.pushPanelAnim(context, width / 2.0f, height / 2.0f, UiTheme.openProgress(openedAt));
        UiTheme.panel(context, left - 8, 4, 296, height - 8);
        List<Map.Entry<String, String>> items = items();
        boolean bl = ChestConfig.get().lootBlacklistMode;
        UiTheme.headerBar(context, textRenderer, left - 8, 4, 296, 24,
                (bl ? "Чёрный список: " : "Ценные вещи: ") + items.size(), (page + 1) + "/" + pages());
        if (items.isEmpty()) {
            context.drawCenteredTextWithShadow(textRenderer,
                    Text.literal(bl ? "Пусто: берётся всё, кроме мусора (стрелы, яйца)"
                            : "Пусто: открой сундук и нажми «Запомнить всё»"),
                    width / 2, 120, UiTheme.MUTED);
        }
        for (int i = 0; i < perPage() && page * perPage() + i < items.size(); i++) {
            Map.Entry<String, String> item = items.get(page * perPage() + i);
            int top = 106 + i * ROW;
            UiTheme.card(context, left, top, 218, 19, bl ? UiTheme.DANGER : UiTheme.ACCENT);
            int sep = item.getKey().indexOf('|');
            Identifier id = sep > 0 ? Identifier.tryParse(item.getKey().substring(0, sep)) : null;
            if (id != null) {
                context.drawItem(new ItemStack(Registries.ITEM.get(id)), left + 3, top + 1);
            }
            context.drawTextWithShadow(textRenderer,
                    Text.literal(textRenderer.trimToWidth(item.getValue(), 190)), left + 22, top + 6, UiTheme.TEXT);
        }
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
