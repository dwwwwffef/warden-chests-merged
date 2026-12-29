package wardenchests;

import java.util.function.BooleanSupplier;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;

/** Route, favorite routes, 3D warden, reminders, and trail settings in Ancient City sculk style. */
public final class ExtraScreen extends Screen {
    private static final int PANEL_W = 312;
    private static final int PANEL_H = 262;
    private final Screen parent;
    private final long openedAt = System.currentTimeMillis();

    public ExtraScreen(Screen parent) {
        super(Text.literal("Маршрут и напоминания"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        clearChildren();
        ChestConfig c = ChestConfig.get();
        int px = (width - PANEL_W) / 2;
        int py = Math.max(4, (height - PANEL_H) / 2);
        int w = PANEL_W - 20;

        toggle(px + 10, py + 30, w, "Маршрут", () -> c.route, () -> c.route = !c.route);
        toggle(px + 10, py + 52, w, "Маршрут учитывает ключи", () -> c.useKeys, () -> c.useKeys = !c.useKeys);
        toggle(px + 10, py + 74, w, "3D варден и стрелка", () -> c.warden3d, () -> c.warden3d = !c.warden3d);
        toggle(px + 10, py + 96, w, "Напоминать: обычный ключ", () -> c.remindKey, () -> c.remindKey = !c.remindKey);
        toggle(px + 10, py + 118, w, "Напоминать: зловещий ключ", () -> c.remindOminous, () -> c.remindOminous = !c.remindOminous);
        toggle(px + 10, py + 140, w, "Напоминать: обычные и бочки", () -> c.remindPlain, () -> c.remindPlain = !c.remindPlain);
        toggle(px + 10, py + 162, w, "Показывать обычные и бочки", () -> c.showPlain, () -> c.showPlain = !c.showPlain);

        // Favorite routes row
        int halfW = (w - 6) / 2;
        addDrawableChild(new UiTheme.SculkButton(px + 10, py + 186, halfW, 20,
                Text.literal("★ Сохранить маршрут"), UiTheme.TEX_ICON_ROUTE, UiTheme.EMERALD, () -> {
                    Route.saveCurrentAsFavorite(client, null);
                    init();
                }));

        final UiTheme.SculkButton[] favRef = new UiTheme.SculkButton[1];
        favRef[0] = new UiTheme.SculkButton(px + 16 + halfW, py + 186, halfW, 20,
                favLabel(), UiTheme.TEX_ICON_CHESTS, UiTheme.ACCENT, () -> {
                    int size = c.favoriteRoutes.size();
                    if (size == 0) {
                        c.activeFavoriteRoute = -1;
                    } else {
                        c.activeFavoriteRoute = c.activeFavoriteRoute + 1 >= size ? -1 : c.activeFavoriteRoute + 1;
                    }
                    ChestConfig.save();
                    favRef[0].setMessage(favLabel());
                });
        addDrawableChild(favRef[0]);

        // Trails & learning reset
        final UiTheme.SculkButton[] trailsRef = new UiTheme.SculkButton[1];
        trailsRef[0] = new UiTheme.SculkButton(px + 10, py + 210, 126, 20,
                label("Мои тропы", () -> c.trails), UiTheme.TEX_ICON_ROUTE, UiTheme.ACCENT, () -> {
                    c.trails = !c.trails;
                    trailsRef[0].setToggledOn(c.trails);
                    trailsRef[0].setMessage(label("Мои тропы", () -> c.trails));
                }).setToggledOn(c.trails);
        addDrawableChild(trailsRef[0]);

        addDrawableChild(new UiTheme.SculkButton(px + 140, py + 210, 78, 20,
                Text.literal("Сброс троп"), null, UiTheme.AMBER, Trails::clear));
        addDrawableChild(new UiTheme.SculkButton(px + 222, py + 210, 80, 20,
                Text.literal("Сброс стиля"), null, UiTheme.DANGER, HumanStyle::reset));

        addDrawableChild(new UiTheme.SculkButton(px + 10, py + 235, w, 20,
                Text.literal("Назад"), null, UiTheme.EMERALD, this::close));
    }

    private static Text favLabel() {
        ChestConfig c = ChestConfig.get();
        if (c.activeFavoriteRoute < 0 || c.activeFavoriteRoute >= c.favoriteRoutes.size()) {
            return Text.literal("Режим: Оптимальный");
        }
        return Text.literal("★ " + c.favoriteRoutes.get(c.activeFavoriteRoute).name);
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

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        UiTheme.backdrop(context, width, height);
        int px = (width - PANEL_W) / 2;
        int py = Math.max(4, (height - PANEL_H) / 2);

        UiTheme.pushPanelAnim(context, px + PANEL_W / 2.0f, py + PANEL_H / 2.0f, UiTheme.openProgress(openedAt));
        UiTheme.panel(context, px, py, PANEL_W, PANEL_H);
        UiTheme.headerBar(context, textRenderer, px, py, PANEL_W, 24,
                "Маршрут и напоминания", "Избр.: " + ChestConfig.get().favoriteRoutes.size());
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
