package pvpboost;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;

import java.util.function.BooleanSupplier;

public final class MenuScreen extends Screen {
    MenuScreen() {
        super(Text.literal("PvP Boost"));
    }

    @Override
    protected void init() {
        Config c = Config.get();
        int y = height / 2 - 60;
        toggle(y, "Буст", () -> c.enabled, () -> c.enabled = !c.enabled);
        toggle(y + 28, "Скрывать мобов и декор", () -> c.hideExtras, () -> c.hideExtras = !c.hideExtras);
        toggle(y + 52, "Скрывать дроп и опыт", () -> c.hideDrops, () -> c.hideDrops = !c.hideDrops);
        toggle(y + 76, "Без частиц", () -> c.hideParticles, () -> c.hideParticles = !c.hideParticles);
        toggle(y + 100, "Слабая графика", () -> c.lowGraphics, () -> c.lowGraphics = !c.lowGraphics);
    }

    private void toggle(int y, String name, BooleanSupplier value, Runnable flip) {
        addDrawableChild(ButtonWidget.builder(label(name, value.getAsBoolean()), button -> {
            flip.run();
            Config.applyGraphics();
            Config.save();
            button.setMessage(label(name, value.getAsBoolean()));
        }).dimensions(width / 2 - 100, y, 200, 20).build());
    }

    private static Text label(String name, boolean on) {
        return Text.literal(name + ": " + (on ? "§aВКЛ" : "§cВЫКЛ"));
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        super.render(context, mouseX, mouseY, delta);
        context.drawCenteredTextWithShadow(textRenderer, title, width / 2, height / 2 - 80, 0xFFFFFFFF);
    }

    @Override
    public boolean shouldPause() {
        return false;
    }
}
