package wardenchests;

import java.util.function.Consumer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;

/** Dark-glass screen for Home (K) and Warden (N) commands. */
public final class CommandScreen extends Screen {
    private static final int PANEL_W = 300;
    private static final int PANEL_H = 166;
    private final Screen parent;

    public CommandScreen(Screen parent) {
        super(Text.literal("Команды"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        clearChildren();
        ChestConfig c = ChestConfig.get();
        int px = (width - PANEL_W) / 2;
        int py = (height - PANEL_H) / 2;
        field(px + 92, py + 34, 198, c.homeCommand, v -> c.homeCommand = v);
        field(px + 92, py + 60, 198, c.wardenCommand, v -> c.wardenCommand = v);
        button("Домой (вне PvP)", px + 10, py + 92, 136, () -> go(c.homeCommand));
        button("На вардена (вне PvP)", px + 154, py + 92, 136, () -> go(c.wardenCommand));
        button("Назад", px + 80, py + 136, 140, this::close);
    }

    private void go(String command) {
        ChestConfig.save();
        client.setScreen(null);
        Travel.send(client, command, false);
    }

    private void field(int x, int y, int w, String value, Consumer<String> set) {
        TextFieldWidget field = new TextFieldWidget(textRenderer, x, y, w, 18, Text.empty());
        field.setMaxLength(100);
        field.setText(value);
        field.setChangedListener(set);
        addDrawableChild(field);
    }

    private void button(String label, int x, int y, int w, Runnable action) {
        addDrawableChild(ButtonWidget.builder(Text.literal(label), b -> action.run())
                .dimensions(x, y, w, 20).build());
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        UiTheme.backdrop(context, width, height);
        int px = (width - PANEL_W) / 2;
        int py = (height - PANEL_H) / 2;
        UiTheme.panel(context, px, py, PANEL_W, PANEL_H);
        UiTheme.headerBar(context, textRenderer, px, py, PANEL_W, 22,
                "Команды телепорта", Travel.isInPvp() ? "PvP " + Travel.pvpSeconds() + "с" : "OK");
        context.drawTextWithShadow(textRenderer, Text.literal("Домой:"), px + 12, py + 39, UiTheme.MUTED);
        context.drawTextWithShadow(textRenderer, Text.literal("На вардена:"), px + 12, py + 65, UiTheme.MUTED);
        context.drawTextWithShadow(textRenderer,
                Text.literal("Клавиши: K — домой, N — на вардена (ждут PvP = 0с)"),
                px + 12, py + 118, UiTheme.MUTED);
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
