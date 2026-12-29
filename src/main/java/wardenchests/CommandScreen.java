package wardenchests;

import java.util.function.Consumer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;

/** Dark-glass screen with 2 Home + 2 Warden entries, each with optional anarchy number/command and ';'-chains. */
public final class CommandScreen extends Screen {
    private static final int PANEL_W = 360;
    private static final int PANEL_H = 212;
    private final Screen parent;

    public CommandScreen(Screen parent) {
        super(Text.literal("Команды и анархии"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        clearChildren();
        ChestConfig c = ChestConfig.get();
        int px = (width - PANEL_W) / 2;
        int py = Math.max(4, (height - PANEL_H) / 2);

        entryRow(px, py + 42, c.homeAnarchy, v -> c.homeAnarchy = v,
                c.homeCommand, v -> c.homeCommand = v);
        entryRow(px, py + 68, c.homeAnarchy2, v -> c.homeAnarchy2 = v,
                c.homeCommand2, v -> c.homeCommand2 = v);

        entryRow(px, py + 110, c.wardenAnarchy, v -> c.wardenAnarchy = v,
                c.wardenCommand, v -> c.wardenCommand = v);
        entryRow(px, py + 136, c.wardenAnarchy2, v -> c.wardenAnarchy2 = v,
                c.wardenCommand2, v -> c.wardenCommand2 = v);

        button("Назад", px + (PANEL_W - 120) / 2, py + 182, 120, this::close);
    }

    private void entryRow(int px, int y,
                          String anarchyVal, Consumer<String> setAnarchy,
                          String cmdVal, Consumer<String> setCmd) {
        TextFieldWidget anField = new TextFieldWidget(textRenderer, px + 68, y, 64, 18, Text.literal("Ан."));
        anField.setMaxLength(32);
        anField.setText(anarchyVal == null ? "" : anarchyVal);
        anField.setChangedListener(setAnarchy);
        addDrawableChild(anField);

        TextFieldWidget cmdField = new TextFieldWidget(textRenderer, px + 138, y, 174, 18, Text.literal("Команда"));
        cmdField.setMaxLength(160);
        cmdField.setText(cmdVal == null ? "" : cmdVal);
        cmdField.setChangedListener(setCmd);
        addDrawableChild(cmdField);

        button("▶", px + 318, y - 1, 32, () -> {
            ChestConfig.save();
            client.setScreen(null);
            Travel.sendWithAnarchy(client, anField.getText(), cmdField.getText(), false);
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
        String curAn = ChestTracker.currentAnarchy(client);
        String right = (curAn == null ? "Ан: ?" : "Ан-" + curAn)
                + (Travel.isInPvp() ? " · PvP " + Travel.pvpSeconds() + "с" : "");
        UiTheme.headerBar(context, textRenderer, px, py, PANEL_W, 22, "Команды и анархии", right);

        context.drawTextWithShadow(textRenderer, Text.literal("Анархия"), px + 68, py + 29, UiTheme.MUTED);
        context.drawTextWithShadow(textRenderer, Text.literal("Команда (можно через ';')"), px + 138, py + 29, UiTheme.MUTED);

        context.drawTextWithShadow(textRenderer, Text.literal("Дом 1 (K):"), px + 10, py + 47, UiTheme.TEXT);
        context.drawTextWithShadow(textRenderer, Text.literal("Дом 2:"), px + 10, py + 73, UiTheme.TEXT);

        context.drawTextWithShadow(textRenderer, Text.literal("Вард. 1 (N):"), px + 10, py + 115, UiTheme.TEXT);
        context.drawTextWithShadow(textRenderer, Text.literal("Вард. 2:"), px + 10, py + 141, UiTheme.TEXT);

        context.drawCenteredTextWithShadow(textRenderer,
                Text.literal("В поле «Анархия» пиши номер (204) или команду (/an204) · ждёт PvP=0"),
                width / 2, py + 164, UiTheme.MUTED);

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
