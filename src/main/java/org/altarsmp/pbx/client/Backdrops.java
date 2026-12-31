package org.altarsmp.pbx.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;

/** The moving scenery behind the window. No state: every shape is worked out from its number and the time. */
final class Backdrops {
    private Backdrops() {
    }

    private static float hash(int n) {
        int x = n * 0x27d4eb2d;
        x ^= x >>> 15;
        x *= 0x85ebca6b;
        x ^= x >>> 13;
        return (x & 0xFFFFFF) / (float) 0x1000000;
    }

    private static float frac(float v) {
        return v - (float) Math.floor(v);
    }

    static void draw(GuiGraphicsExtractor g, int w, int h, float t) {
        switch (Ui.theme.backdrop) {
            case GRID -> grid(g, w, h, t);
            case SUNRISE -> sunrise(g, w, h, t);
            case STARS -> stars(g, w, h, t);
            case PETALS -> petals(g, w, h, t);
            case RAIN -> rain(g, w, h, t);
            case EMBERS -> embers(g, w, h, t);
            case SNOW -> snow(g, w, h, t);
            case LIQUID -> liquid(g, w, h, t);
            default -> {
            }
        }
    }

    /** Slow pools of colour for the glass to bend. */
    private static void liquid(GuiGraphicsExtractor g, int w, int h, float t) {
        g.fillGradient(0, 0, w, h, Ui.a(0x4A04060C), Ui.a(0x8604060C));
        int[] pools = {Ui.ACCENT, 0xFF7A5CFF, 0xFF1FC4E4, Ui.ACCENT2, 0xFFC85CE0};
        for (int i = 0; i < pools.length; i++) {
            float a = t * (0.10f + 0.021f * i) + i * 1.9f, b = t * (0.083f + 0.017f * i) + i * 2.6f;
            int x = Math.round(w * (0.5f + 0.44f * (float) Math.sin(a))), y = Math.round(h * (0.5f + 0.42f * (float) Math.cos(b)));
            float breathe = 0.85f + 0.15f * (float) Math.sin(t * 0.5f + i * 1.3f);
            Ui.glow(g, x, y, Math.round(h * (0.95f + 0.13f * i) * breathe), Ui.alpha(pools[i], 0.26f));
        }
    }

    private static void grid(GuiGraphicsExtractor g, int w, int h, float t) {
        int hy = Math.round(h * 0.56f), c = Ui.ACCENT;
        g.fillGradient(0, 0, w, hy, 0x90050918, Ui.a(Ui.alpha(c, 0.30f)));
        g.fill(0, hy, w, h, 0xB0040816);
        Ui.glow(g, w / 2, hy, w, Ui.alpha(c, 0.35f));
        g.fill(0, hy, w, hy + 1, Ui.a(Ui.alpha(c, 0.9f)));
        float phase = frac(t * 0.35f);
        for (int i = 0; i < 11; i++) {
            float k = (i + phase) / 11f, y = hy + (h - hy) * k * k;
            int yy = Math.round(y);
            g.fill(0, yy, w, yy + 1, Ui.a(Ui.alpha(c, 0.12f + 0.5f * k)));
        }
        for (int i = -12; i <= 12; i++) {
            g.pose().pushMatrix();
            g.pose().translate(w / 2f + i * w * 0.018f, hy);
            g.pose().rotate((float) -Math.atan(i * 0.42));
            int len = Math.round((h - hy) * (float) Math.hypot(1, i * 0.42) + 4);
            g.fillGradient(0, 0, 1, len, Ui.a(Ui.alpha(c, 0.10f)), Ui.a(Ui.alpha(c, 0.55f)));
            g.pose().popMatrix();
        }
    }

    private static void sunrise(GuiGraphicsExtractor g, int w, int h, float t) {
        g.fillGradient(0, 0, w, h, 0x70100A14, 0x90401808);
        float breathe = 0.85f + 0.15f * (float) Math.sin(t * 0.7f);
        Ui.glow(g, w / 2, h + h / 10, Math.round(w * 1.5f), Ui.alpha(0xFFFF7A1E, 0.62f * breathe));
        Ui.glow(g, w / 2, h + h / 12, Math.round(w * 0.7f), Ui.alpha(0xFFFFC45A, 0.75f * breathe));
        for (int i = 0; i < 9; i++) {
            g.pose().pushMatrix();
            g.pose().translate(w / 2f, h + 10);
            g.pose().rotate((float) (Math.PI + (i - 4) * 0.33 + Math.sin(t * 0.12f + i) * 0.05));
            g.fillGradient(-7, 0, 7, h, Ui.alpha(0xFFFFB35A, 0.16f), 0x00FFB35A);
            g.pose().popMatrix();
        }
    }

    private static void stars(GuiGraphicsExtractor g, int w, int h, float t) {
        g.fillGradient(0, 0, w, h, 0xA0060414, Ui.alpha(Ui.solid(Ui.ACCENT2), 0.22f));
        for (int i = 0; i < 70; i++) {
            float x = frac(hash(i) + t * 0.0016f * (1 + i % 3)) * w, y = hash(i + 500) * h;
            float tw = 0.35f + 0.65f * Math.abs((float) Math.sin(t * (0.5f + hash(i + 900)) + i));
            int s = i % 9 == 0 ? 2 : 1;
            g.fill((int) x, (int) y, (int) x + s, (int) y + s, Ui.a(Ui.alpha(0xFFFFFFFF, tw * 0.8f)));
        }
        float shot = t % 7f;
        if (shot < 0.8f) {
            int n = (int) (t / 7f);
            float x = hash(n) * w * 0.7f + shot * w * 0.35f, y = hash(n + 77) * h * 0.4f + shot * h * 0.25f;
            g.pose().pushMatrix();
            g.pose().translate(x, y);
            g.pose().rotate((float) Math.atan2(h * 0.25, w * 0.35));
            for (int i = 0; i < 6; i++) g.fill(-8 * i - 8, 0, -8 * i, 1, Ui.a(Ui.alpha(0xFFFFFFFF, (1 - i / 6f) * (1 - shot / 0.8f))));
            g.pose().popMatrix();
        }
    }

    private static void petals(GuiGraphicsExtractor g, int w, int h, float t) {
        g.fillGradient(0, 0, w, h, 0x60FFE3EC, 0x90F7B7CC);
        for (int i = 0; i < 34; i++) {
            float fall = frac(hash(i) + t * (0.035f + 0.03f * hash(i + 40)));
            float x = frac(hash(i + 80) + t * 0.012f) * (w + 60) - 30 + (float) Math.sin(t * 0.9f + i) * 14;
            g.pose().pushMatrix();
            g.pose().translate(x, fall * (h + 20) - 10);
            g.pose().rotate(t * (0.4f + hash(i + 9)) + i);
            Ui.round(g, -3, -2, 6 + i % 2, 4, 2, i % 3 == 0 ? 0xE0FFFFFF : 0xE0F590B2);
            g.pose().popMatrix();
        }
    }

    private static void snow(GuiGraphicsExtractor g, int w, int h, float t) {
        g.fillGradient(0, 0, w, h, 0x70DDEBF7, 0x90A9C8E2);
        for (int i = 0; i < 60; i++) {
            float fall = frac(hash(i) + t * (0.03f + 0.05f * hash(i + 40)));
            float x = hash(i + 80) * w + (float) Math.sin(t * 0.6f + i) * 10;
            Ui.dot(g, Math.round(x), Math.round(fall * (h + 10) - 5), 2 + i % 3, 0xD0FFFFFF);
        }
    }

    private static void embers(GuiGraphicsExtractor g, int w, int h, float t) {
        g.fillGradient(0, 0, w, h, 0x80080202, 0xA0401008);
        Ui.glow(g, w / 2, h + h / 8, Math.round(w * 1.4f), Ui.alpha(0xFFE8401C, 0.45f + 0.08f * (float) Math.sin(t * 2.1f)));
        for (int i = 0; i < 46; i++) {
            float up = frac(hash(i) + t * (0.05f + 0.08f * hash(i + 40)));
            float x = hash(i + 80) * w + (float) Math.sin(t * 1.3f + i * 2) * (6 + up * 18);
            int s = 1 + (i % 4 == 0 ? 1 : 0);
            int y = Math.round((1 - up) * (h + 10));
            g.fill((int) x, y, (int) x + s, y + s, Ui.a(Ui.alpha(i % 3 == 0 ? 0xFFFFC46A : 0xFFFF6A32, (1 - up) * 0.95f)));
        }
    }

    private static final String GLYPHS = "01<>/\\{}[]+*#$%=;:PBX";

    private static void rain(GuiGraphicsExtractor g, int w, int h, float t) {
        g.fill(0, 0, w, h, 0x90000402);
        int cols = Math.min(34, w / 18);
        for (int c = 0; c < cols; c++) {
            float speed = 0.10f + 0.12f * hash(c + 3), head = frac(hash(c) + t * speed) * 1.5f;
            int x = (int) ((c + 0.5f) * w / cols);
            for (int i = 0; i < 7; i++) {
                int y = Math.round(head * h - i * 11);
                if (y < -10 || y > h) continue;
                char ch = GLYPHS.charAt((int) (hash(c * 31 + (y / 11) * 7 + (int) (t * 2 + hash(c) * 9)) * GLYPHS.length()));
                Ui.text(g, String.valueOf(ch), x, y, Ui.alpha(i == 0 ? 0xFFD8FFE8 : Ui.ACCENT, i == 0 ? 0.9f : 0.55f * (1 - i / 7f)));
            }
        }
    }
}
