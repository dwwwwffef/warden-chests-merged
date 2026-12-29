package wardenchests;

import java.util.Comparator;
import java.util.List;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;

/** Ancient City / sculk list of trial chests across all visited anarchies. */
public final class TrialScreen extends Screen {
    private static final int ROW = 22;
    private final Screen parent;
    private final long openedAt = System.currentTimeMillis();
    private int page;

    public TrialScreen(Screen parent) {
        super(Text.literal("Сундуки испытаний: все анархии"));
        this.parent = parent;
    }

    private static List<ChestConfig.Chest> trials() {
        long now = System.currentTimeMillis();
        return ChestConfig.get().chests.stream()
                .filter(c -> (c.trial || "ender".equals(c.kind)) && ChestTracker.shown(c))
                .sorted(Comparator
                        .<ChestConfig.Chest>comparingInt(c -> ChestTracker.keyTrial(c) ? 0 : 1)
                        .thenComparingInt(c -> c.open ? (c.readyAt > now ? 0 : 2) : 1)
                        .thenComparingLong(c -> c.readyAt))
                .toList();
    }

    private int perPage() {
        return Math.max(1, (height - 72) / ROW);
    }

    private int pages() {
        return Math.max(1, (trials().size() + perPage() - 1) / perPage());
    }

    @Override
    protected void init() {
        clearChildren();
        int y = height - 28;
        button("<", width / 2 - 128, y, 40, UiTheme.ACCENT, () -> page = Math.max(0, page - 1));
        button(">", width / 2 - 84, y, 40, UiTheme.ACCENT, () -> page = Math.min(pages() - 1, page + 1));
        button("Назад", width / 2 + 2, y, 126, UiTheme.EMERALD, this::close);
    }

    private void button(String label, int x, int y, int w, int accent, Runnable action) {
        addDrawableChild(new UiTheme.SculkButton(x, y, w, 20, Text.literal(label), null, accent, action));
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        UiTheme.backdrop(context, width, height);
        int left = width / 2 - 140;
        UiTheme.pushPanelAnim(context, width / 2.0f, height / 2.0f, UiTheme.openProgress(openedAt));
        UiTheme.panel(context, left - 8, 4, 296, height - 8);
        List<ChestConfig.Chest> list = trials();
        page = Math.min(page, pages() - 1);
        UiTheme.headerBar(context, textRenderer, left - 8, 4, 296, 24,
                "Испытания, все анархии", (page + 1) + "/" + pages());
        if (list.isEmpty()) {
            context.drawCenteredTextWithShadow(textRenderer, Text.literal("Пока пусто"), width / 2, 54, UiTheme.MUTED);
        }
        for (int i = 0; i < perPage() && page * perPage() + i < list.size(); i++) {
            ChestConfig.Chest chest = list.get(page * perPage() + i);
            int top = 32 + i * ROW;
            int at = chest.world.lastIndexOf('#');
            String anarchy = at < 0 ? "без номера" : "Ан-" + chest.world.substring(at + 1);
            String state = ChestTracker.status(chest);
            if (chest.readyAt > System.currentTimeMillis()) {
                state = chest.open
                        ? "закроется через " + state.replace("ОТКРЫТ ", "")
                        : "откроется через " + state;
            }
            UiTheme.card(context, left, top, 280, ROW - 2, ChestTracker.kindColor(chest));
            context.drawItem(ChestTracker.icon(chest), left + 5, top + 2);
            context.drawTextWithShadow(textRenderer, Text.literal(anarchy), left + 26, top + 2,
                    ChestTracker.kindColor(chest));
            context.drawTextWithShadow(textRenderer, Text.literal(chest.x + " " + chest.y + " " + chest.z),
                    left + 26, top + 11, UiTheme.MUTED);
            context.drawTextWithShadow(textRenderer, Text.literal(state),
                    left + 275 - textRenderer.getWidth(state), top + 6, UiTheme.TEXT);
        }
        super.render(context, mouseX, mouseY, delta);
        UiTheme.popPanelAnim(context);
    }

    @Override
    public void close() {
        client.setScreen(parent);
    }

    @Override
    public boolean shouldPause() {
        return false;
    }
}
