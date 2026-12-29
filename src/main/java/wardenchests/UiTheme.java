package wardenchests;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.narration.NarrationMessageBuilder;
import net.minecraft.client.gui.widget.ClickableWidget;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;

/**
 * Ancient City / Warden (sculk) UI design system:
 *  - Deep sculk gradients with neon cyan/teal & emerald accents and layered glow
 *  - Custom PNG icons, Warden emblem, and reinforced-deepslate corner ornaments
 *  - Animated sculk sensor background particles, pulsing bars, hover lift/glow buttons,
 *    and smooth panel open/tab transitions
 */
final class UiTheme {
    // Deep sculk & neon ancient-city palette
    static final int OVERLAY_TOP = 0xAA02090D;
    static final int OVERLAY_BOTTOM = 0xC403141C;
    static final int PANEL_TOP = 0xEE061922;
    static final int PANEL_BOTTOM = 0xF4030D14;
    static final int PANEL_HEADER = 0xF50B2D38;
    static final int PANEL_HEADER_BOTTOM = 0xF5061B23;
    static final int PANEL_BG = 0xE6061922;
    static final int CARD_BG = 0xD40A2430;
    static final int CARD_BG_BOTTOM = 0xD405161F;
    static final int CARD_BORDER = 0x4824E4EC;
    static final int ACCENT = 0xFF1FF0F5;
    static final int ACCENT_SOFT = 0x661FF0F5;
    static final int ACCENT_GLOW = 0x2A1FF0F5;
    static final int ACCENT_TEAL = 0xFF0E8F96;
    static final int EMERALD = 0xFF28F0A0;
    static final int EMERALD_SOFT = 0x5528F0A0;
    static final int AMBER = 0xFFFFC14D;
    static final int DANGER = 0xFFFF4D62;
    static final int TEXT = 0xFFECFDFF;
    static final int MUTED = 0xFF7CAAB5;
    static final int BAR_BG = 0xDD030F16;

    // Custom sculk GUI textures (assets/warden_chests/textures/gui/*.png)
    static final Identifier TEX_EMBLEM = Identifier.of(WardenChestsClient.MOD_ID, "textures/gui/warden_emblem.png");
    static final Identifier TEX_ICON_CHESTS = Identifier.of(WardenChestsClient.MOD_ID, "textures/gui/icon_chests.png");
    static final Identifier TEX_ICON_ROUTE = Identifier.of(WardenChestsClient.MOD_ID, "textures/gui/icon_route.png");
    static final Identifier TEX_ICON_TRAINING = Identifier.of(WardenChestsClient.MOD_ID, "textures/gui/icon_training.png");
    static final Identifier TEX_ICON_SETTINGS = Identifier.of(WardenChestsClient.MOD_ID, "textures/gui/icon_settings.png");
    static final Identifier TEX_ICON_LOOT = Identifier.of(WardenChestsClient.MOD_ID, "textures/gui/icon_loot.png");
    static final Identifier TEX_ICON_LOCK = Identifier.of(WardenChestsClient.MOD_ID, "textures/gui/icon_lock.png");
    static final Identifier TEX_CORNER_TL = Identifier.of(WardenChestsClient.MOD_ID, "textures/gui/corner_tl.png");
    static final Identifier TEX_CORNER_TR = Identifier.of(WardenChestsClient.MOD_ID, "textures/gui/corner_tr.png");
    static final Identifier TEX_CORNER_BL = Identifier.of(WardenChestsClient.MOD_ID, "textures/gui/corner_bl.png");
    static final Identifier TEX_CORNER_BR = Identifier.of(WardenChestsClient.MOD_ID, "textures/gui/corner_br.png");

    // Deterministic ambient sculk particle seeds
    private static final int PARTICLE_COUNT = 28;
    private static final float[] P_X = new float[PARTICLE_COUNT];
    private static final float[] P_Y = new float[PARTICLE_COUNT];
    private static final float[] P_SPEED = new float[PARTICLE_COUNT];
    private static final float[] P_PHASE = new float[PARTICLE_COUNT];
    private static final boolean[] P_EMERALD = new boolean[PARTICLE_COUNT];

    static {
        long seed = 0x5C01C4E7L;
        for (int i = 0; i < PARTICLE_COUNT; i++) {
            seed = seed * 6364136223846793005L + 1442695040888963407L;
            P_X[i] = ((seed >>> 16) & 0xFFFF) / 65535.0f;
            seed = seed * 6364136223846793005L + 1442695040888963407L;
            P_Y[i] = ((seed >>> 16) & 0xFFFF) / 65535.0f;
            seed = seed * 6364136223846793005L + 1442695040888963407L;
            P_SPEED[i] = 0.012f + (((seed >>> 16) & 0xFFFF) / 65535.0f) * 0.025f;
            seed = seed * 6364136223846793005L + 1442695040888963407L;
            P_PHASE[i] = (((seed >>> 16) & 0xFFFF) / 65535.0f) * 6.283185f;
            P_EMERALD[i] = (i % 3 == 0);
        }
    }

    private UiTheme() {
    }

    /** Smooth 0..1 sculk-sensor pulse wave for active glows and indicators. */
    static float pulse() {
        double t = (System.currentTimeMillis() % 100_000L) / 1000.0;
        return (float) (0.5 + 0.5 * Math.sin(t * 2.6));
    }

    /** Smooth fast pulse (0..1) for shimmer highlights. */
    static float shimmerOffset() {
        return (System.currentTimeMillis() % 2200L) / 2200.0f;
    }

    /** Ease-out cubic panel opening / tab transition progress (0..1 over 220ms). */
    static float openProgress(long openedAtMs) {
        if (openedAtMs <= 0L) return 1.0f;
        float t = MathHelper.clamp((System.currentTimeMillis() - openedAtMs) / 220.0f, 0.0f, 1.0f);
        float inv = 1.0f - t;
        return 1.0f - inv * inv * inv;
    }

    static void pushPanelAnim(DrawContext ctx, float cx, float cy, float progress) {
        ctx.getMatrices().pushMatrix();
        if (progress < 0.999f) {
            float scale = 0.94f + 0.06f * progress;
            float slideY = (1.0f - progress) * 8.0f;
            ctx.getMatrices().translate(cx, cy + slideY);
            ctx.getMatrices().scale(scale, scale);
            ctx.getMatrices().translate(-cx, -cy);
        }
    }

    static void popPanelAnim(DrawContext ctx) {
        ctx.getMatrices().popMatrix();
    }

    /** Deep sculk vertical gradient backdrop with animated floating sensor dots. */
    static void backdrop(DrawContext ctx, int width, int height) {
        ctx.fillGradient(0, 0, width, height, OVERLAY_TOP, OVERLAY_BOTTOM);
        double t = (System.currentTimeMillis() % 600_000L) / 1000.0;
        for (int i = 0; i < PARTICLE_COUNT; i++) {
            float fx = (float) ((P_X[i] + Math.sin(t * 0.4 + P_PHASE[i]) * 0.025 + 1.0) % 1.0);
            float fy = (float) ((P_Y[i] - t * P_SPEED[i]) % 1.0);
            if (fy < 0.0f) fy += 1.0f;
            int px = Math.round(fx * width);
            int py = Math.round(fy * height);
            float twinkle = (float) (0.3 + 0.7 * (0.5 + 0.5 * Math.sin(t * 2.2 + P_PHASE[i])));
            int baseRgb = P_EMERALD[i] ? 0x28F0A0 : 0x1FF0F5;
            int haloA = Math.round(twinkle * 0x28);
            int coreA = Math.round(twinkle * 0x99);
            ctx.fill(px - 2, py - 2, px + 3, py + 3, (haloA << 24) | baseRgb);
            ctx.fill(px, py, px + 1, py + 1, (coreA << 24) | 0xE6FFFF);
        }
    }

    /** Multi-layered sculk panel with subtle outer neon aura and Ancient City corner ornaments. */
    static void panel(DrawContext ctx, int x, int y, int w, int h) {
        float p = pulse();
        int glowAlpha = Math.round(0x16 + p * 0x14);
        int outerGlow = (glowAlpha << 24) | (ACCENT & 0x00FFFFFF);

        // Outer soft neon aura
        ctx.fill(x - 3, y - 3, x + w + 3, y + h + 3, (glowAlpha / 2 << 24) | (ACCENT & 0x00FFFFFF));
        ctx.fill(x - 1, y - 1, x + w + 1, y + h + 1, outerGlow);

        // Main deep sculk vertical gradient body
        ctx.fillGradient(x, y, x + w, y + h, PANEL_TOP, PANEL_BOTTOM);

        // Subtle inner sculk vein grid lines
        ctx.fill(x + 1, y + 1, x + w - 1, y + 2, 0x2C54FFFF);
        ctx.fill(x + 1, y + h - 2, x + w - 1, y + h - 1, 0x1E00B8C8);

        // Crisp translucent glowing border
        int borderTop = withAlpha(ACCENT, Math.round(0x78 + p * 0x35));
        int borderSide = withAlpha(ACCENT_TEAL, 0x88);
        ctx.fill(x, y, x + w, y + 1, borderTop);
        ctx.fill(x, y + h - 1, x + w, y + h, withAlpha(ACCENT_TEAL, 0xAA));
        ctx.fill(x, y + 1, x + 1, y + h - 1, borderSide);
        ctx.fill(x + w - 1, y + 1, x + w, y + h - 1, borderSide);

        // Custom reinforced-deepslate & cyan-vein corner ornaments
        drawTextureScaled(ctx, TEX_CORNER_TL, x - 2, y - 2, 16, 16, 12, 12, 0xE6FFFFFF);
        drawTextureScaled(ctx, TEX_CORNER_TR, x + w - 10, y - 2, 16, 16, 12, 12, 0xE6FFFFFF);
        drawTextureScaled(ctx, TEX_CORNER_BL, x - 2, y + h - 10, 16, 16, 12, 12, 0xD8FFFFFF);
        drawTextureScaled(ctx, TEX_CORNER_BR, x + w - 10, y + h - 10, 16, 16, 12, 12, 0xD8FFFFFF);
    }

    /** Header bar featuring the glowing Warden emblem and pulsing energy divider. */
    static void headerBar(DrawContext ctx, TextRenderer font, int x, int y, int w, int h, String title, String rightText) {
        ctx.fillGradient(x + 1, y + 1, x + w - 1, y + h, PANEL_HEADER, PANEL_HEADER_BOTTOM);
        float p = pulse();
        int lineColor = lerpColor(ACCENT_TEAL, ACCENT, p);
        ctx.fill(x + 1, y + h - 1, x + w - 1, y + h, withAlpha(lineColor, 0xCC));
        // Subtle glow under divider
        ctx.fill(x + 6, y + h, x + w - 6, y + h + 1, withAlpha(lineColor, 0x38));

        // Warden emblem glow halo + crisp 16x16 emblem texture
        int emblemX = x + 6;
        int emblemY = y + Math.max(1, (h - 16) / 2);
        ctx.fill(emblemX - 1, emblemY - 1, emblemX + 17, emblemY + 17,
                withAlpha(EMERALD, Math.round(0x14 + p * 0x1A)));
        drawTextureScaled(ctx, TEX_EMBLEM, emblemX, emblemY, 32, 32, 16, 16, 0xFFFFFFFF);

        ctx.drawTextWithShadow(font, Text.literal(title), x + 26, y + (h - 8) / 2, TEXT);
        if (rightText != null && !rightText.isEmpty()) {
            int rw = font.getWidth(rightText);
            ctx.drawTextWithShadow(font, Text.literal(rightText), x + w - rw - 10, y + (h - 8) / 2, ACCENT);
        }
    }

    /** Multi-layered translucent sculk card with left neon accent & subtle corner ticks. */
    static void card(DrawContext ctx, int x, int y, int w, int h, int accentColor) {
        ctx.fillGradient(x, y, x + w, y + h, CARD_BG, CARD_BG_BOTTOM);
        int edge = accentColor != 0 ? withAlpha(accentColor, 0x55) : CARD_BORDER;
        ctx.fill(x, y, x + w, y + 1, edge);
        ctx.fill(x, y + h - 1, x + w, y + h, 0x300D3B46);
        ctx.fill(x, y + 1, x + 1, y + h - 1, 0x3819B0B8);
        ctx.fill(x + w - 1, y + 1, x + w, y + h - 1, 0x3819B0B8);
        // Inner top sheen
        ctx.fill(x + 2, y + 1, x + w - 2, y + 2, 0x1AFFFFFF);
        if (accentColor != 0) {
            ctx.fill(x, y + 1, x + 2, y + h - 1, accentColor);
            ctx.fill(x + 2, y + 2, x + 5, y + h - 2, withAlpha(accentColor, 0x1C));
        }
    }

    /** Animated pulsing progress bar with travelling sculk shimmer. */
    static void progressBar(DrawContext ctx, int x, int y, int w, int h, float progress, int startColor, int endColor) {
        float clamped = Math.max(0.0f, Math.min(1.0f, progress));
        float p = pulse();
        ctx.fill(x, y, x + w, y + h, BAR_BG);
        ctx.fill(x, y, x + w, y + 1, withAlpha(ACCENT_TEAL, 0x88));
        ctx.fill(x, y + h - 1, x + w, y + h, 0x331FF0F5);
        ctx.fill(x, y + 1, x + 1, y + h - 1, 0x441FF0F5);
        ctx.fill(x + w - 1, y + 1, x + w, y + h - 1, 0x441FF0F5);

        int innerW = w - 2;
        int fillW = Math.round(innerW * clamped);
        if (fillW > 0) {
            int color = lerpColor(startColor, endColor, clamped);
            int bright = lerpColor(color, 0xFFFFFFFF, 0.20f + p * 0.14f);
            // Outer glow along filled bar
            ctx.fill(x + 1, y, x + 1 + fillW, y + h, withAlpha(color, Math.round(0x28 + p * 0x20)));
            ctx.fillGradient(x + 1, y + 1, x + 1 + fillW, y + h - 1, bright, color);

            // Travelling neon shimmer wave
            if (fillW > 14) {
                int waveW = Math.min(18, fillW / 2);
                int waveX = x + 1 + Math.round((fillW + waveW) * shimmerOffset()) - waveW;
                int sx1 = Math.max(x + 1, waveX);
                int sx2 = Math.min(x + 1 + fillW, waveX + waveW);
                if (sx2 > sx1) {
                    ctx.fill(sx1, y + 1, sx2, y + h - 1, 0x44FFFFFF);
                }
            }
            // Gloss top strip
            ctx.fill(x + 1, y + 1, x + 1 + fillW, y + 2, 0x55FFFFFF);
        }
    }

    static int badge(DrawContext ctx, TextRenderer font, int x, int y, String text, int fg, int bg) {
        return badge(ctx, font, x, y, text, fg, bg, null);
    }

    static int badge(DrawContext ctx, TextRenderer font, int x, int y, String text, int fg, int bg, Identifier icon) {
        int iconPad = icon != null ? 13 : 0;
        int padX = 5;
        int w = font.getWidth(text) + padX * 2 + iconPad;
        int h = 14;
        // Soft edge glow
        ctx.fill(x - 1, y - 1, x + w + 1, y + h + 1, withAlpha(fg, 0x22));
        ctx.fillGradient(x, y, x + w, y + h, withAlpha(bg, 0xE6), PANEL_BOTTOM);
        ctx.fill(x, y, x + w, y + 1, withAlpha(fg, 0x66));
        ctx.fill(x, y + h - 1, x + w, y + h, 0x33000000);
        ctx.fill(x, y + 1, x + 2, y + h - 1, fg);
        if (icon != null) {
            drawTextureScaled(ctx, icon, x + 4, y + 2, 16, 16, 10, 10, 0xFFFFFFFF);
        }
        ctx.drawTextWithShadow(font, Text.literal(text), x + padX + iconPad, y + 3, fg);
        return w;
    }

    static void drawTextureScaled(DrawContext ctx, Identifier id, int x, int y,
                                  int texW, int texH, int drawW, int drawH, int color) {
        if (drawW == texW && drawH == texH) {
            ctx.drawTexture(RenderPipelines.GUI_TEXTURED, id, x, y, 0.0f, 0.0f, texW, texH, texW, texH, color);
            return;
        }
        ctx.getMatrices().pushMatrix();
        ctx.getMatrices().translate(x, y);
        ctx.getMatrices().scale((float) drawW / texW, (float) drawH / texH);
        ctx.drawTexture(RenderPipelines.GUI_TEXTURED, id, 0, 0, 0.0f, 0.0f, texW, texH, texW, texH, color);
        ctx.getMatrices().popMatrix();
    }

    static int withAlpha(int argb, int alpha) {
        return (MathHelper.clamp(alpha, 0, 255) << 24) | (argb & 0x00FFFFFF);
    }

    static int lerpColor(int a, int b, float t) {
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

    /**
     * Stylish sculk-themed button with hover glow/lift, optional icon,
     * pulsing active state, and visually locked state that still fires feedback on click.
     */
    static final class SculkButton extends ClickableWidget {
        private final Runnable onPress;
        private final Identifier icon;
        private final int accentColor;
        private boolean locked;
        private boolean toggledOn;
        private float hoverAnim;

        SculkButton(int x, int y, int width, int height, Text message, Runnable onPress) {
            this(x, y, width, height, message, null, ACCENT, onPress);
        }

        SculkButton(int x, int y, int width, int height, Text message,
                    Identifier icon, int accentColor, Runnable onPress) {
            super(x, y, width, height, message);
            this.onPress = onPress;
            this.icon = icon;
            this.accentColor = accentColor;
        }

        SculkButton setLocked(boolean locked) {
            this.locked = locked;
            return this;
        }

        SculkButton setToggledOn(boolean toggledOn) {
            this.toggledOn = toggledOn;
            return this;
        }

        @Override
        public void onClick(Click click, boolean doubled) {
            if (onPress != null) {
                onPress.run();
            }
        }

        @Override
        protected void renderWidget(DrawContext ctx, int mouseX, int mouseY, float delta) {
            float targetHover = isHovered() ? 1.0f : 0.0f;
            hoverAnim += (targetHover - hoverAnim) * Math.min(1.0f, Math.max(0.18f, delta * 0.45f));

            int x = getX();
            int y = getY();
            int w = getWidth();
            int h = getHeight();
            float p = pulse();

            // Subtle hover lift
            int liftY = hoverAnim > 0.35f && !locked ? -1 : 0;
            int ry = y + liftY;

            int accent = locked ? DANGER : toggledOn ? EMERALD : accentColor;
            int bgTop = locked
                    ? lerpColor(0xD8200E14, 0xE630141E, hoverAnim)
                    : toggledOn
                    ? lerpColor(0xDC0A342B, 0xEC104A3D, hoverAnim)
                    : lerpColor(0xD80A2530, 0xEA123B4B, hoverAnim);
            int bgBottom = locked ? 0xE814080C : toggledOn ? 0xE8061F1A : 0xEA05151E;

            // Outer glow on hover or active toggle
            float glowStrength = locked ? (0.18f + hoverAnim * 0.25f) : (toggledOn ? 0.35f + p * 0.30f : hoverAnim * 0.45f);
            if (glowStrength > 0.02f) {
                ctx.fill(x - 1, ry - 1, x + w + 1, ry + h + 1, withAlpha(accent, Math.round(glowStrength * 0x80)));
            }

            // Button gradient body
            ctx.fillGradient(x, ry, x + w, ry + h, bgTop, bgBottom);

            // Border
            int borderAlpha = locked ? Math.round(0x88 + hoverAnim * 0x44)
                    : toggledOn ? Math.round(0xAA + p * 0x48)
                    : Math.round(0x55 + hoverAnim * 0x88);
            int border = withAlpha(accent, borderAlpha);
            ctx.fill(x, ry, x + w, ry + 1, border);
            ctx.fill(x, ry + h - 1, x + w, ry + h, withAlpha(accent, Math.round(borderAlpha * 0.7f)));
            ctx.fill(x, ry + 1, x + 1, ry + h - 1, withAlpha(accent, Math.round(borderAlpha * 0.65f)));
            ctx.fill(x + w - 1, ry + 1, x + w, ry + h - 1, withAlpha(accent, Math.round(borderAlpha * 0.65f)));

            // Top glossy sheen
            ctx.fill(x + 2, ry + 1, x + w - 2, ry + 2, withAlpha(0xFFFFFF, Math.round(0x16 + hoverAnim * 0x1E)));

            // Bottom expanding hover indicator bar
            if (hoverAnim > 0.05f && !locked) {
                int barW = Math.round((w - 6) * hoverAnim);
                int bx = x + (w - barW) / 2;
                ctx.fill(bx, ry + h - 2, bx + barW, ry + h - 1, withAlpha(accent, 0xCC));
            }

            // Pulsing active indicator dot on right edge when toggled ON
            if (toggledOn && !locked) {
                int dotA = Math.round(0xAA + p * 0x55);
                ctx.fill(x + w - 8, ry + h / 2 - 2, x + w - 4, ry + h / 2 + 2, withAlpha(EMERALD, dotA));
            }

            // Icon + centered/shifted label
            TextRenderer font = MinecraftClient.getInstance().textRenderer;
            String raw = getMessage().getString();
            Identifier useIcon = locked ? TEX_ICON_LOCK : icon;
            int iconSize = useIcon != null ? 12 : 0;
            int textW = font.getWidth(raw);
            int totalW = iconSize + (useIcon != null ? 4 : 0) + textW;
            int startX = x + Math.max(4, (w - totalW) / 2);

            if (useIcon != null) {
                int iy = ry + (h - iconSize) / 2;
                drawTextureScaled(ctx, useIcon, startX, iy, 16, 16, iconSize, iconSize,
                        locked ? 0xD8FFCDD4 : 0xFFFFFFFF);
                startX += iconSize + 4;
            }
            int textColor = locked ? 0xFFFFB6C0 : toggledOn ? 0xFFE9FFF6 : lerpColor(TEXT, 0xFFFFFFFF, hoverAnim);
            int maxTextW = Math.max(12, x + w - 4 - startX);
            String drawStr = textW > maxTextW ? font.trimToWidth(raw, maxTextW) : raw;
            ctx.drawTextWithShadow(font, Text.literal(drawStr), startX, ry + (h - 8) / 2, textColor);
        }

        @Override
        protected void appendClickableNarrations(NarrationMessageBuilder builder) {
            appendDefaultNarrations(builder);
        }
    }
}
