package wardenchests;

import java.util.function.Consumer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;

/** Ancient City / sculk screen with 2 Home + 2 Warden entries and optional anarchy switching. */
public final class CommandScreen extends Screen {
    private static final int PANEL_W = 364;
    private static final int PANEL_H = 216;
    private final Screen parent;
    private final long openedAt = System.currentTimeMillis();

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

        entryRow(px, py + 45, c.homeAnarchy, v -> c.homeAnarchy = v,
                c.homeCommand, v -> c.homeCommand = v);
        entryRow(px, py + 71, c.homeAnarchy2, v -> c.homeAnarchy2 = v,
                c.homeCommand2, v -> c.homeCommand2 = v);

        entryRow(px, py + 113, c.wardenAnarchy, v -> c.wardenAnarchy = v,
                c.wardenCommand, v -> c.wardenCommand = v);
        entryRow(px, py + 139, c.wardenAnarchy2, v -> c.wardenAnarchy2 = v,
                c.wardenCommand2, v -> c.wardenCommand2 = v);

        button("Назад", px + (PANEL_W - 120) / 2, py + 186, 120, UiTheme.EMERALD, this::close);
    }

    private void entryRow(int px, int y,
                          String anarchyVal, Consumer<String> setAnarchy,
                          String cmdVal, Consumer<String> setCmd) {
        TextFieldWidget anField = new TextFieldWidget(textRenderer, px + 70, y, 64, 18, Text.literal("Ан."));
        anField.setMaxLength(32);
        anField.setText(anarchyVal == null ? "" : anarchyVal);
        anField.setChangedListener(setAnarchy);
        addDrawableChild(anField);

        TextFieldWidget cmdField = new TextFieldWidget(textRenderer, px + 140, y, 174, 18, Text.literal("Команда"));
        cmdField.setMaxLength(160);
        cmdField.setText(cmdVal == null ? "" : cmdVal);
        cmdField.setChangedListener(setCmd);
        addDrawableChild(cmdField);

        button("▶", px + 320, y - 1, 32, UiTheme.ACCENT, () -> {
            ChestConfig.save();
            client.setScreen(null);
            Travel.sendWithAnarchy(client, anField.getText(), cmdField.getText(), false);
        });
    }

    private void button(String label, int x, int y, int w, int accent, Runnable action) {
        addDrawableChild(new UiTheme.SculkButton(x, y, w, 20, Text.literal(label), null, accent, action));
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        UiTheme.backdrop(context, width, height);
        int px = (width - PANEL_W) / 2;
        int py = Math.max(4, (height - PANEL_H) / 2);

        UiTheme.pushPanelAnim(context, px + PANEL_W / 2.0f, py + PANEL_H / 2.0f, UiTheme.openProgress(openedAt));
        UiTheme.panel(context, px, py, PANEL_W, PANEL_H);
        String curAn = ChestTracker.currentAnarchy(client);
        String right = (curAn == null ? "Ан: ?" : "Ан-" + curAn)
                + (Travel.isInPvp() ? " · PvP " + Travel.pvpSeconds() + "с" : "");
        UiTheme.headerBar(context, textRenderer, px, py, PANEL_W, 24, "Команды и анархии", right);

        context.drawTextWithShadow(textRenderer, Text.literal("Анархия"), px + 70, py + 32, UiTheme.MUTED);
        context.drawTextWithShadow(textRenderer, Text.literal("Команда (можно через ';')"), px + 140, py + 32, UiTheme.MUTED);

        context.drawTextWithShadow(textRenderer, Text.literal("Дом 1 (K):"), px + 10, py + 50, UiTheme.TEXT);
        context.drawTextWithShadow(textRenderer, Text.literal("Дом 2:"), px + 10, py + 76, UiTheme.TEXT);

        context.drawTextWithShadow(textRenderer, Text.literal("Вард. 1 (N):"), px + 10, py + 118, UiTheme.TEXT);
        context.drawTextWithShadow(textRenderer, Text.literal("Вард. 2:"), px + 10, py + 144, UiTheme.TEXT);

        context.drawCenteredTextWithShadow(textRenderer,
                Text.literal("В поле «Анархия» пиши номер (204) или команду (/an204) · ждёт PvP=0"),
                width / 2, py + 167, UiTheme.MUTED);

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
