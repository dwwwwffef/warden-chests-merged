package wardenchests;

import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.SliderWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;

/** Dark-glass main dashboard combining Warden Chests, Auto-Logistics, and Human Walking toggle + learning bar. */
public final class ChestScreen extends Screen {
    private static final int PANEL_W = 340;
    private static final int PANEL_H = 264;

    public ChestScreen() {
        super(Text.literal("Warden Chests Merged"));
    }

    @Override
    protected void init() {
        clearChildren();
        ChestConfig c = ChestConfig.get();
        int px = (width - PANEL_W) / 2;
        int py = Math.max(4, (height - PANEL_H) / 2);

        // Hero toggle: human auto-walk (separate toggle right in the main menu; learning stays ALWAYS ON)
        addDrawableChild(ButtonWidget.builder(walkLabel(), b -> {
            HumanWalker.setEnabled(client, !c.autoWalk);
            b.setMessage(walkLabel());
        }).dimensions(px + 10, py + 28, PANEL_W - 20, 20).build());

        // Navigation card row
        int navW = (PANEL_W - 20 - 12) / 4;
        button(px + 10, py + 84, navW, "§aБаза и авто", () -> client.setScreen(new BaseScreen(this)));
        button(px + 10 + (navW + 4), py + 84, navW, "§eЛут", () -> client.setScreen(new LootScreen(this)));
        button(px + 10 + (navW + 4) * 2, py + 84, navW, "§bМаршрут", () -> client.setScreen(new ExtraScreen(this)));
        button(px + 10 + (navW + 4) * 3, py + 84, navW, "§6Испытания", () -> client.setScreen(new TrialScreen(this)));

        // Core toggles
        int tW = (PANEL_W - 20 - 8) / 3;
        toggle(px + 10, py + 112, tW, "Мод", () -> c.warden, () -> c.warden = !c.warden);
        toggle(px + 10 + tW + 4, py + 112, tW, "Рамки", () -> c.markers, () -> c.markers = !c.markers);
        toggle(px + 10 + (tW + 4) * 2, py + 112, tW, "Частицы", () -> c.wardenParticles, () -> c.wardenParticles = !c.wardenParticles);

        toggle(px + 10, py + 134, tW, "Зона", () -> c.zone, () -> c.zone = !c.zone);
        toggle(px + 10 + tW + 4, py + 134, tW, "Бейджи", () -> c.showHudBadges, () -> c.showHudBadges = !c.showHudBadges);
        toggle(px + 10 + (tW + 4) * 2, py + 134, tW, "Диагн.", () -> c.debug, () -> c.debug = !c.debug);

        int halfW = (PANEL_W - 20 - 6) / 2;
        halfToggle(px + 10, py + 156, halfW, "Обычный ключ", () -> c.showKeyTrials, () -> c.showKeyTrials = !c.showKeyTrials);
        halfToggle(px + 10 + halfW + 6, py + 156, halfW, "Зловещий ключ", () -> c.showOminous, () -> c.showOminous = !c.showOminous);

        // Compact zone coordinates
        number(px + 42, py + 184, 52, c.x1, v -> c.x1 = v);
        number(px + 112, py + 184, 52, c.x2, v -> c.x2 = v);
        number(px + 196, py + 184, 48, c.y1, v -> c.y1 = v);
        number(px + 266, py + 184, 48, c.y2, v -> c.y2 = v);

        number(px + 42, py + 206, 52, c.z1, v -> c.z1 = v);
        number(px + 112, py + 206, 52, c.z2, v -> c.z2 = v);
        number(px + 196, py + 206, 48, c.listX, v -> c.listX = Math.max(0, Math.min(90, v)));
        number(px + 266, py + 206, 48, c.listY, v -> c.listY = Math.max(0, Math.min(90, v)));

        // Range slider + bottom buttons
        addDrawableChild(new RangeSlider(px + 10, py + 232, PANEL_W - 150));
        button(px + PANEL_W - 134, py + 232, 62, "§cОчистить", () -> {
            c.chests.clear();
            ChestConfig.save();
        });
        button(px + PANEL_W - 68, py + 232, 58, "Готово", this::close);
    }

    private static Text walkLabel() {
        boolean on = ChestConfig.get().autoWalk;
        return Text.literal("Автоходьба (имитация · G): " + (on ? "§aВКЛ" : "§cВЫКЛ"));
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

    private void button(int x, int y, int w, String label, Runnable action) {
        addDrawableChild(ButtonWidget.builder(Text.literal(label), b -> action.run())
                .dimensions(x, y, w, 20).build());
    }

    private void toggle(int x, int y, int w, String label, BooleanSupplier state, Runnable flip) {
        addDrawableChild(ButtonWidget.builder(label(label, state), button -> {
            flip.run();
            button.setMessage(label(label, state));
        }).dimensions(x, y, w, 19).build());
    }

    private void halfToggle(int x, int y, int w, String label, BooleanSupplier state, Runnable flip) {
        addDrawableChild(ButtonWidget.builder(label(label, state), button -> {
            flip.run();
            button.setMessage(label(label, state));
        }).dimensions(x, y, w, 19).build());
    }

    private static Text label(String label, BooleanSupplier state) {
        return Text.literal(label + ": " + (state.getAsBoolean() ? "§aВКЛ" : "§cВЫКЛ"));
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
        UiTheme.backdrop(context, width, height);
        int px = (width - PANEL_W) / 2;
        int py = Math.max(4, (height - PANEL_H) / 2);

        UiTheme.panel(context, px, py, PANEL_W, PANEL_H);
        UiTheme.headerBar(context, textRenderer, px, py, PANEL_W, 22,
                "Warden Chests Merged v3.0", "J: меню · K: дом · N: варден");

        // Always-on learning quality card with progress bar
        int cardX = px + 10;
        int cardY = py + 52;
        int cardW = PANEL_W - 20;
        UiTheme.card(context, cardX, cardY, cardW, 28, UiTheme.EMERALD);
        HumanStyle.Profile p = HumanStyle.get();
        int pct = HumanStyle.qualityPercent();
        context.drawTextWithShadow(textRenderer,
                Text.literal("Обучение стиля: §aПОСТОЯННО§f · " + HumanStyle.qualityLabel() + " (" + pct + "%)"),
                cardX + 7, cardY + 4, UiTheme.TEXT);
        String stats = "OK " + p.acceptedSamples + " | мусор " + p.filteredJunk;
        context.drawTextWithShadow(textRenderer, Text.literal(stats),
                cardX + cardW - textRenderer.getWidth(stats) - 6, cardY + 4, UiTheme.MUTED);
        UiTheme.progressBar(context, cardX + 7, cardY + 16, cardW - 14, 8,
                HumanStyle.quality(), UiTheme.ACCENT, UiTheme.EMERALD);

        // Zone coordinate labels
        context.drawTextWithShadow(textRenderer, Text.literal("X:"), px + 12, py + 188, UiTheme.MUTED);
        context.drawTextWithShadow(textRenderer, Text.literal("—"), px + 99, py + 188, UiTheme.MUTED);
        context.drawTextWithShadow(textRenderer, Text.literal("Y:"), px + 174, py + 188, UiTheme.MUTED);
        context.drawTextWithShadow(textRenderer, Text.literal("—"), px + 250, py + 188, UiTheme.MUTED);

        context.drawTextWithShadow(textRenderer, Text.literal("Z:"), px + 12, py + 210, UiTheme.MUTED);
        context.drawTextWithShadow(textRenderer, Text.literal("—"), px + 99, py + 210, UiTheme.MUTED);
        context.drawTextWithShadow(textRenderer, Text.literal("HUD"), px + 170, py + 210, UiTheme.MUTED);
        context.drawTextWithShadow(textRenderer, Text.literal("%"), px + 250, py + 210, UiTheme.MUTED);

        super.render(context, mouseX, mouseY, delta);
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
