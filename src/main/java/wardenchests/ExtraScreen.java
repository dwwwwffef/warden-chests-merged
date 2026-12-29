package wardenchests;

import java.util.function.BooleanSupplier;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;

/** Route, favorite routes, 3D warden, reminders, and trail settings. */
public final class ExtraScreen extends Screen {
    private static final int PANEL_W = 300;
    private static final int PANEL_H = 258;
    private final Screen parent;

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

        toggle(px + 10, py + 28, w, "Маршрут", () -> c.route, () -> c.route = !c.route);
        toggle(px + 10, py + 50, w, "Маршрут учитывает ключи", () -> c.useKeys, () -> c.useKeys = !c.useKeys);
        toggle(px + 10, py + 72, w, "3D варден и стрелка", () -> c.warden3d, () -> c.warden3d = !c.warden3d);
        toggle(px + 10, py + 94, w, "Напоминать: обычный ключ", () -> c.remindKey, () -> c.remindKey = !c.remindKey);
        toggle(px + 10, py + 116, w, "Напоминать: зловещий ключ", () -> c.remindOminous, () -> c.remindOminous = !c.remindOminous);
        toggle(px + 10, py + 138, w, "Напоминать: обычные и бочки", () -> c.remindPlain, () -> c.remindPlain = !c.remindPlain);
        toggle(px + 10, py + 160, w, "Показывать обычные и бочки", () -> c.showPlain, () -> c.showPlain = !c.showPlain);

        // Favorite routes row
        int halfW = (w - 6) / 2;
        addDrawableChild(ButtonWidget.builder(Text.literal("★ Сохранить маршрут"), b -> {
            Route.saveCurrentAsFavorite(client, null);
            init();
        }).dimensions(px + 10, py + 184, halfW, 20).build());

        addDrawableChild(ButtonWidget.builder(favLabel(), b -> {
            int size = c.favoriteRoutes.size();
            if (size == 0) {
                c.activeFavoriteRoute = -1;
            } else {
                c.activeFavoriteRoute = c.activeFavoriteRoute + 1 >= size ? -1 : c.activeFavoriteRoute + 1;
            }
            ChestConfig.save();
            b.setMessage(favLabel());
        }).dimensions(px + 16 + halfW, py + 184, halfW, 20).build());

        // Trails & learning reset
        addDrawableChild(ButtonWidget.builder(label("Мои тропы", () -> c.trails), b -> {
            c.trails = !c.trails;
            b.setMessage(label("Мои тропы", () -> c.trails));
        }).dimensions(px + 10, py + 208, 120, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("Сброс троп"), b -> Trails.clear())
                .dimensions(px + 134, py + 208, 76, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("Сброс стиля"), b -> HumanStyle.reset())
                .dimensions(px + 214, py + 208, 76, 20).build());

        addDrawableChild(ButtonWidget.builder(Text.literal("Назад"), b -> close())
                .dimensions(px + 10, py + 232, w, 20).build());
    }

    private static Text favLabel() {
        ChestConfig c = ChestConfig.get();
        if (c.activeFavoriteRoute < 0 || c.activeFavoriteRoute >= c.favoriteRoutes.size()) {
            return Text.literal("Режим: §bОптимальный");
        }
        return Text.literal("★ " + c.favoriteRoutes.get(c.activeFavoriteRoute).name);
    }

    private void toggle(int x, int y, int w, String label, BooleanSupplier state, Runnable flip) {
        addDrawableChild(ButtonWidget.builder(label(label, state), button -> {
            flip.run();
            button.setMessage(label(label, state));
        }).dimensions(x, y, w, 19).build());
    }

    private static Text label(String label, BooleanSupplier state) {
        return Text.literal(label + ": " + (state.getAsBoolean() ? "§aВКЛ" : "§cВЫКЛ"));
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        UiTheme.backdrop(context, width, height);
        int px = (width - PANEL_W) / 2;
        int py = Math.max(4, (height - PANEL_H) / 2);
        UiTheme.panel(context, px, py, PANEL_W, PANEL_H);
        UiTheme.headerBar(context, textRenderer, px, py, PANEL_W, 22,
                "Маршрут и напоминания", "Избранных: " + ChestConfig.get().favoriteRoutes.size());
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
