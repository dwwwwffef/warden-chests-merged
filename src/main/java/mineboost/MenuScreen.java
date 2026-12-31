package mineboost;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;

import java.util.function.BooleanSupplier;

public final class MenuScreen extends Screen {
    MenuScreen() {
        super(Text.literal("Mine Boost"));
    }

    @Override
    protected void init() {
        Config c = Config.get();
        int y = height / 2 - 60;
        // Only one mode at a time: the mine hides players, box PvP must show them
        toggle(y, "Буст шахты", () -> c.enabled, () -> {
            c.enabled = !c.enabled;
            if (c.enabled) c.boxPvp = false;
        });
        toggle(y + 24, "Буст бокс PvP", () -> c.boxPvp, () -> {
            c.boxPvp = !c.boxPvp;
            if (c.boxPvp) c.enabled = false;
        });
        toggle(y + 52, "Скрывать игроков (шахта)", () -> c.hidePlayers, () -> c.hidePlayers = !c.hidePlayers);
        toggle(y + 76, "Скрывать дроп и опыт", () -> c.hideDrops, () -> c.hideDrops = !c.hideDrops);
        toggle(y + 100, "Без частиц", () -> c.hideParticles, () -> c.hideParticles = !c.hideParticles);
        toggle(y + 124, "Слабая графика", () -> c.lowGraphics, () -> c.lowGraphics = !c.lowGraphics);
    }

    private void toggle(int y, String name, BooleanSupplier value, Runnable flip) {
        addDrawableChild(ButtonWidget.builder(label(name, value.getAsBoolean()), button -> {
            flip.run();
            Config.applyGraphics();
            Config.save();
            clearAndInit();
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
