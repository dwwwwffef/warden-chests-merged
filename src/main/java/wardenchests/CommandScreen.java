package wardenchests;

import java.util.function.Consumer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;

/** Dark-glass screen with 3 Home + 3 Warden commands (each supports ';'-separated chains, waiting for PvP = 0). */
public final class CommandScreen extends Screen {
    private static final int PANEL_W = 340;
    private static final int PANEL_H = 228;
    private final Screen parent;

    public CommandScreen(Screen parent) {
        super(Text.literal("Команды телепорта"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        clearChildren();
        ChestConfig c = ChestConfig.get();
        int px = (width - PANEL_W) / 2;
        int py = Math.max(4, (height - PANEL_H) / 2);

        row(px, py + 30, "Дом 1 (K):", c.homeCommand, v -> c.homeCommand = v);
        row(px, py + 54, "Дом 2:", c.homeCommand2, v -> c.homeCommand2 = v);
        row(px, py + 78, "Дом 3:", c.homeCommand3, v -> c.homeCommand3 = v);

        row(px, py + 110, "Варден 1 (N):", c.wardenCommand, v -> c.wardenCommand = v);
        row(px, py + 134, "Варден 2:", c.wardenCommand2, v -> c.wardenCommand2 = v);
        row(px, py + 158, "Варден 3:", c.wardenCommand3, v -> c.wardenCommand3 = v);

        button("Назад", px + (PANEL_W - 120) / 2, py + 200, 120, this::close);
    }

    private void row(int px, int y, String label, String value, Consumer<String> setter) {
        TextFieldWidget field = new TextFieldWidget(textRenderer, px + 78, y, 200, 18, Text.literal(label));
        field.setMaxLength(160);
        field.setText(value == null ? "" : value);
        field.setChangedListener(setter);
        addDrawableChild(field);

        button("▶", px + 284, y - 1, 44, () -> {
            ChestConfig.save();
            client.setScreen(null);
            Travel.send(client, field.getText(), false);
        });
    }

    private void button(String label, int x, int y, int w, Runnable action) {
        addDrawableChild(ButtonWidget.builder(Text.literal(label), b -> action.run())
                .dimensions(x, y, w, 20).build());
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        UiTheme.backdrop(context, width, height);
        int px = (width - PANEL_W) / 2;
        int py = Math.max(4, (height - PANEL_H) / 2);
        UiTheme.panel(context, px, py, PANEL_W, PANEL_H);
        UiTheme.headerBar(context, textRenderer, px, py, PANEL_W, 22,
                "Команды телепорта", Travel.isInPvp() ? "PvP " + Travel.pvpSeconds() + "с" : "OK");

        context.drawTextWithShadow(textRenderer, Text.literal("Дом 1 (K):"), px + 10, py + 35, UiTheme.MUTED);
        context.drawTextWithShadow(textRenderer, Text.literal("Дом 2:"), px + 10, py + 59, UiTheme.MUTED);
        context.drawTextWithShadow(textRenderer, Text.literal("Дом 3:"), px + 10, py + 83, UiTheme.MUTED);

        context.drawTextWithShadow(textRenderer, Text.literal("Варден 1 (N):"), px + 10, py + 115, UiTheme.MUTED);
        context.drawTextWithShadow(textRenderer, Text.literal("Варден 2:"), px + 10, py + 139, UiTheme.MUTED);
        context.drawTextWithShadow(textRenderer, Text.literal("Варден 3:"), px + 10, py + 163, UiTheme.MUTED);

        context.drawCenteredTextWithShadow(textRenderer,
                Text.literal("Можно цепочки через ';' (пример: /an204; /home home) · ждут PvP=0"),
                width / 2, py + 184, UiTheme.MUTED);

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
