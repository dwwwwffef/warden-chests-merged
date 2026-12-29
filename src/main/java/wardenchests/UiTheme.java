package wardenchests;

import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.text.Text;

/** Dark-glass UI design system: panels, cards, borders, progress bars, and compact HUD badges. */
final class UiTheme {
    static final int OVERLAY = 0x90070A0F;
    static final int PANEL_BG = 0xE60E131B;
    static final int PANEL_HEADER = 0xF2151D28;
    static final int CARD_BG = 0xC8141B25;
    static final int CARD_BORDER = 0x44FFFFFF;
    static final int ACCENT = 0xFF29DFEB;
    static final int ACCENT_SOFT = 0x5529DFEB;
    static final int EMERALD = 0xFF2FE39A;
    static final int AMBER = 0xFFFFAE42;
    static final int DANGER = 0xFFFF4D5A;
    static final int TEXT = 0xFFF2F6FA;
    static final int MUTED = 0xFF93A4B8;
    static final int BAR_BG = 0xCC0A0F16;

    private UiTheme() {
    }

    static void backdrop(DrawContext ctx, int width, int height) {
        ctx.fill(0, 0, width, height, OVERLAY);
    }

    static void panel(DrawContext ctx, int x, int y, int w, int h) {
        ctx.fill(x, y, x + w, y + h, PANEL_BG);
        ctx.fill(x, y, x + w, y + 1, ACCENT_SOFT);
        ctx.fill(x, y + h - 1, x + w, y + h, 0x33FFFFFF);
        ctx.fill(x, y + 1, x + 1, y + h - 1, 0x2AFFFFFF);
        ctx.fill(x + w - 1, y + 1, x + w, y + h - 1, 0x2AFFFFFF);
        // Subtle top glass sheen
        ctx.fill(x + 1, y + 1, x + w - 1, y + 2, 0x22FFFFFF);
    }

    static void headerBar(DrawContext ctx, TextRenderer font, int x, int y, int w, int h, String title, String rightText) {
        ctx.fill(x, y, x + w, y + h, PANEL_HEADER);
        ctx.fill(x, y + h - 1, x + w, y + h, ACCENT_SOFT);
        ctx.drawTextWithShadow(font, Text.literal(title), x + 10, y + (h - 8) / 2, TEXT);
        if (rightText != null && !rightText.isEmpty()) {
            int rw = font.getWidth(rightText);
            ctx.drawTextWithShadow(font, Text.literal(rightText), x + w - rw - 10, y + (h - 8) / 2, ACCENT);
        }
    }

    static void card(DrawContext ctx, int x, int y, int w, int h, int accentColor) {
        ctx.fill(x, y, x + w, y + h, CARD_BG);
        ctx.fill(x, y, x + w, y + 1, CARD_BORDER);
        ctx.fill(x, y + h - 1, x + w, y + h, 0x26FFFFFF);
        ctx.fill(x, y + 1, x + 1, y + h - 1, 0x26FFFFFF);
        ctx.fill(x + w - 1, y + 1, x + w, y + h - 1, 0x26FFFFFF);
        if (accentColor != 0) {
            ctx.fill(x, y + 1, x + 2, y + h - 1, accentColor);
        }
    }

    static void progressBar(DrawContext ctx, int x, int y, int w, int h, float progress, int startColor, int endColor) {
        float clamped = Math.max(0.0f, Math.min(1.0f, progress));
        ctx.fill(x, y, x + w, y + h, BAR_BG);
        ctx.fill(x, y, x + w, y + 1, 0x33FFFFFF);
        ctx.fill(x, y + h - 1, x + w, y + h, 0x22FFFFFF);
        int fillW = Math.round((w - 2) * clamped);
        if (fillW > 0) {
            int color = lerpColor(startColor, endColor, clamped);
            ctx.fill(x + 1, y + 1, x + 1 + fillW, y + h - 1, color);
            // Gloss strip
            ctx.fill(x + 1, y + 1, x + 1 + fillW, y + 2, 0x44FFFFFF);
        }
    }

    static int badge(DrawContext ctx, TextRenderer font, int x, int y, String text, int fg, int bg) {
        int padX = 5;
        int w = font.getWidth(text) + padX * 2;
        int h = 13;
        ctx.fill(x, y, x + w, y + h, bg);
        ctx.fill(x, y, x + w, y + 1, 0x33FFFFFF);
        ctx.fill(x, y + h - 1, x + w, y + h, 0x22FFFFFF);
        ctx.fill(x, y + 1, x + 2, y + h - 1, fg);
        ctx.drawTextWithShadow(font, Text.literal(text), x + padX, y + 3, fg);
        return w;
    }

    private static int lerpColor(int a, int b, float t) {
        int aa = (a >>> 24) & 0xFF;
        int ar = (a >>> 16) & 0xFF;
        int ag = (a >>> 8) & 0xFF;
        int ab = a & 0xFF;
        int ba = (b >>> 24) & 0xFF;
        int br = (b >>> 16) & 0xFF;
        int bg = (b >>> 8) & 0xFF;
        int bb = b & 0xFF;
        int ra = Math.round(aa + (ba - aa) * t);
        int rr = Math.round(ar + (br - ar) * t);
        int rg = Math.round(ag + (bg - ag) * t);
        int rb = Math.round(ab + (bb - ab) * t);
        return (ra << 24) | (rr << 16) | (rg << 8) | rb;
    }
}
