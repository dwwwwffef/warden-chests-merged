package wardenchests;

import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.SliderWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

/** Ancient City / sculk dashboard combining Warden Chests, Auto-Logistics, and locked Human Walking toggle. */
public final class ChestScreen extends Screen {
    private static final int PANEL_W = 356;
    private static final int PANEL_H = 280;
    private final long openedAt = System.currentTimeMillis();
    private UiTheme.SculkButton walkButton;

    public ChestScreen() {
        super(Text.literal("Warden Chests Merged"));
    }

    @Override
    protected void init() {
        clearChildren();
        ChestConfig c = ChestConfig.get();
        int px = (width - PANEL_W) / 2;
        int py = Math.max(4, (height - PANEL_H) / 2);

        // Hero toggle: human auto-walk (LOCKED until training == 100% AND validation >= 90%)
        boolean unlocked = HumanStyle.isWalkUnlocked();
        walkButton = new UiTheme.SculkButton(px + 10, py + 29, PANEL_W - 20, 21,
                walkLabel(),
                unlocked ? UiTheme.TEX_ICON_TRAINING : UiTheme.TEX_ICON_LOCK,
                unlocked ? UiTheme.EMERALD : UiTheme.DANGER,
                () -> {
                    boolean want = !c.autoWalk;
                    HumanWalker.trySetEnabled(client, want);
                    refreshWalkButton();
                });
        walkButton.setLocked(!unlocked).setToggledOn(unlocked && c.autoWalk);
        addDrawableChild(walkButton);

        // Navigation card row with custom sculk icons
        int navW = (PANEL_W - 20 - 12) / 4;
        iconButton(px + 10, py + 98, navW, "База", UiTheme.TEX_ICON_SETTINGS, UiTheme.EMERALD,
                () -> client.setScreen(new BaseScreen(this)));
        iconButton(px + 10 + (navW + 4), py + 98, navW, "Лут", UiTheme.TEX_ICON_LOOT, UiTheme.AMBER,
                () -> client.setScreen(new LootScreen(this)));
        iconButton(px + 10 + (navW + 4) * 2, py + 98, navW, "Маршрут", UiTheme.TEX_ICON_ROUTE, UiTheme.ACCENT,
                () -> client.setScreen(new ExtraScreen(this)));
        iconButton(px + 10 + (navW + 4) * 3, py + 98, navW, "Испытан.", UiTheme.TEX_ICON_CHESTS, 0xFFFF9B42,
                () -> client.setScreen(new TrialScreen(this)));

        // Core toggles
        int tW = (PANEL_W - 20 - 8) / 3;
        toggle(px + 10, py + 126, tW, "Мод", () -> c.warden, () -> c.warden = !c.warden);
        toggle(px + 10 + tW + 4, py + 126, tW, "Рамки", () -> c.markers, () -> c.markers = !c.markers);
        toggle(px + 10 + (tW + 4) * 2, py + 126, tW, "Частицы", () -> c.wardenParticles, () -> c.wardenParticles = !c.wardenParticles);

        toggle(px + 10, py + 148, tW, "Зона", () -> c.zone, () -> c.zone = !c.zone);
        toggle(px + 10 + tW + 4, py + 148, tW, "Бейджи", () -> c.showHudBadges, () -> c.showHudBadges = !c.showHudBadges);
        toggle(px + 10 + (tW + 4) * 2, py + 148, tW, "Диагн.", () -> c.debug, () -> c.debug = !c.debug);

        toggle(px + 10, py + 170, tW, "Авто-лут", () -> c.autoLoot, () -> c.autoLoot = !c.autoLoot);
        toggle(px + 10 + tW + 4, py + 170, tW, "Сундуки исп.", () -> c.showKeyTrials, () -> c.showKeyTrials = !c.showKeyTrials);
        toggle(px + 10 + (tW + 4) * 2, py + 170, tW, "Зловещие исп.", () -> c.showOminous, () -> c.showOminous = !c.showOminous);

        // Compact zone coordinates
        number(px + 42, py + 198, 54, c.x1, v -> c.x1 = v);
        number(px + 114, py + 198, 54, c.x2, v -> c.x2 = v);
        number(px + 202, py + 198, 50, c.y1, v -> c.y1 = v);
        number(px + 274, py + 198, 50, c.y2, v -> c.y2 = v);

        number(px + 42, py + 220, 54, c.z1, v -> c.z1 = v);
        number(px + 114, py + 220, 54, c.z2, v -> c.z2 = v);
        number(px + 202, py + 220, 50, c.listX, v -> c.listX = Math.max(0, Math.min(90, v)));
        number(px + 274, py + 220, 50, c.listY, v -> c.listY = Math.max(0, Math.min(90, v)));

        // Range slider + bottom buttons
        addDrawableChild(new RangeSlider(px + 10, py + 247, PANEL_W - 168));
        button(px + PANEL_W - 152, py + 247, 78, "Сброс тайм.", UiTheme.DANGER, () -> {
            for (ChestConfig.Chest chest : c.chests) {
                String spot = ChestConfig.spot(chest.x, chest.y, chest.z);
                c.spots.put(spot, ChestConfig.kindName(chest));
                if (chest.trial) {
                    c.trialSpots.add(spot);
                }
            }
            c.chests.clear();
            ChestConfig.save();
            if (client != null && client.player != null) {
                client.player.sendMessage(Text.literal("Таймеры сундуков сброшены (не прогружены)"), true);
            }
        });
        button(px + PANEL_W - 70, py + 247, 60, "Готово", UiTheme.EMERALD, this::close);
    }

    private void refreshWalkButton() {
        if (walkButton == null) return;
        boolean unlocked = HumanStyle.isWalkUnlocked();
        boolean on = unlocked && ChestConfig.get().autoWalk;
        walkButton.setLocked(!unlocked).setToggledOn(on);
        walkButton.setMessage(walkLabel());
    }

    private static Text walkLabel() {
        if (!HumanStyle.isWalkUnlocked()) {
            return Text.literal("Автоходьба (G): ЗАБЛОКИРОВАНА");
        }
        boolean on = ChestConfig.get().autoWalk;
        return Text.literal("Автоходьба (имитация · G): " + (on ? "ВКЛ" : "ВЫКЛ"));
    }

    private static final class RangeSlider extends SliderWidget {
        RangeSlider(int x, int y, int width) {
            super(x, y, width, 20, Text.empty(), (ChestConfig.get().forgetRange - 100) / 1900.0);
            updateMessage();
        }

        @Override
        protected void updateMessage() {
            int range = ChestConfig.get().forgetRange;
            setMessage(Text.literal("Дальность: "
                    + (range >= ChestConfig.FORGET_NEVER ? "∞" : range + "м")));
        }

        @Override
        protected void applyValue() {
            ChestConfig.get().forgetRange = 100 + (int) Math.round(value * 19) * 100;
        }
    }

    private void button(int x, int y, int w, String label, int accent, Runnable action) {
        addDrawableChild(new UiTheme.SculkButton(x, y, w, 20, Text.literal(label), null, accent, action));
    }

    private void iconButton(int x, int y, int w, String label, Identifier icon, int accent, Runnable action) {
        addDrawableChild(new UiTheme.SculkButton(x, y, w, 21, Text.literal(label), icon, accent, action));
    }

    private void toggle(int x, int y, int w, String label, BooleanSupplier state, Runnable flip) {
        final UiTheme.SculkButton[] ref = new UiTheme.SculkButton[1];
        ref[0] = new UiTheme.SculkButton(x, y, w, 19, label(label, state), null, UiTheme.ACCENT, () -> {
            flip.run();
            ref[0].setToggledOn(state.getAsBoolean());
            ref[0].setMessage(label(label, state));
        }).setToggledOn(state.getAsBoolean());
        addDrawableChild(ref[0]);
    }

    private static Text label(String label, BooleanSupplier state) {
        return Text.literal(label + ": " + (state.getAsBoolean() ? "ВКЛ" : "ВЫКЛ"));
    }

    private void number(int x, int y, int w, int current, IntConsumer setter) {
        TextFieldWidget field = new TextFieldWidget(textRenderer, x, y, w, 17, Text.literal("Число"));
        field.setMaxLength(9);
        field.setText(Integer.toString(current));
        field.setChangedListener(text -> {
            if (text.trim().matches("-?\\d+")) {
                setter.accept(Integer.parseInt(text.trim()));
            }
        });
        addDrawableChild(field);
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        refreshWalkButton();
        UiTheme.backdrop(context, width, height);
        int px = (width - PANEL_W) / 2;
        int py = Math.max(4, (height - PANEL_H) / 2);

        float anim = UiTheme.openProgress(openedAt);
        UiTheme.pushPanelAnim(context, px + PANEL_W / 2.0f, py + PANEL_H / 2.0f, anim);

        UiTheme.panel(context, px, py, PANEL_W, PANEL_H);
        UiTheme.headerBar(context, textRenderer, px, py, PANEL_W, 24,
                "Warden Chests v3.0", "J: меню · K: дом · N: варден");

        // Learning + Hold-out Validation status card
        int cardX = px + 10;
        int cardY = py + 54;
        int cardW = PANEL_W - 20;
        boolean unlocked = HumanStyle.isWalkUnlocked();
        UiTheme.card(context, cardX, cardY, cardW, 39, unlocked ? UiTheme.EMERALD : UiTheme.ACCENT);

        UiTheme.drawTextureScaled(context, UiTheme.TEX_ICON_TRAINING, cardX + 6, cardY + 5, 16, 16, 12, 12, 0xFFFFFFFF);
        String statusLine = HumanStyle.unlockStatusLine();
        context.drawTextWithShadow(textRenderer,
                Text.literal(textRenderer.trimToWidth(statusLine, cardW - 26)),
                cardX + 21, cardY + 6, unlocked ? UiTheme.EMERALD : UiTheme.TEXT);

        // Training bar (left) + Validation bar (right)
        int barW = (cardW - 20) / 2;
        UiTheme.progressBar(context, cardX + 6, cardY + 19, barW, 7,
                HumanStyle.quality(), UiTheme.ACCENT_TEAL, UiTheme.ACCENT);
        UiTheme.progressBar(context, cardX + 12 + barW, cardY + 19, barW, 7,
                HumanStyle.validationAccuracy(),
                HumanStyle.validationAccuracy() >= HumanStyle.MIN_VALIDATION_ACCURACY ? UiTheme.EMERALD : UiTheme.AMBER,
                UiTheme.EMERALD);

        HumanStyle.Profile p = HumanStyle.get();
        String subLeft = "OK " + p.acceptedSamples + "/" + HumanStyle.TARGET_CLEAN_SAMPLES
                + " · мусор " + p.filteredJunk;
        String subRight = "p92: " + String.format(java.util.Locale.ROOT, "%.1f°/t", HumanStyle.yawMaxPerTick())
                + " · " + HumanStyle.qualityLabel();
        context.drawTextWithShadow(textRenderer, Text.literal(subLeft), cardX + 6, cardY + 29, UiTheme.MUTED);
        context.drawTextWithShadow(textRenderer, Text.literal(subRight),
                cardX + cardW - textRenderer.getWidth(subRight) - 6, cardY + 29,
                unlocked ? UiTheme.EMERALD : UiTheme.MUTED);

        // Zone coordinate labels
        context.drawTextWithShadow(textRenderer, Text.literal("X:"), px + 14, py + 202, UiTheme.MUTED);
        context.drawTextWithShadow(textRenderer, Text.literal("—"), px + 101, py + 202, UiTheme.MUTED);
        context.drawTextWithShadow(textRenderer, Text.literal("Y:"), px + 178, py + 202, UiTheme.MUTED);
        context.drawTextWithShadow(textRenderer, Text.literal("—"), px + 258, py + 202, UiTheme.MUTED);

        context.drawTextWithShadow(textRenderer, Text.literal("Z:"), px + 14, py + 224, UiTheme.MUTED);
        context.drawTextWithShadow(textRenderer, Text.literal("—"), px + 101, py + 224, UiTheme.MUTED);
        context.drawTextWithShadow(textRenderer, Text.literal("HUD"), px + 174, py + 224, UiTheme.MUTED);
        context.drawTextWithShadow(textRenderer, Text.literal("%"), px + 258, py + 224, UiTheme.MUTED);

        super.render(context, mouseX, mouseY, delta);
        UiTheme.popPanelAnim(context);
    }

    @Override
    public void close() {
        ChestConfig.save();
        super.close();
    }

    @Override
    public boolean shouldPause() {
        return false;
    }
}
