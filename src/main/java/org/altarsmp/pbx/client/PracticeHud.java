package org.altarsmp.pbx.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.Locale;

/** The card beside the screen while practising: score, time left, combo and accuracy. */
final class PracticeHud {
    private PracticeHud() {
    }

    static final int W = 146, H = 76;

    private static JsonObject now;
    /** The last finished drill, for the results page. */
    static JsonObject result;
    private static long at, comboAt;
    private static int lastCombo;

    static void clear() {
        now = null;
    }

    static boolean running() {
        return now != null && System.currentTimeMillis() - at < 4000;
    }

    static void accept(String text) {
        if (text.isEmpty()) {
            clear();
            return;
        }
        JsonObject o = JsonParser.parseString(text).getAsJsonObject();
        if (o.has("result")) {
            now = null;
            result = o;
            Minecraft mc = Minecraft.getInstance();
            if (mc.gui.screen() == null || mc.gui.screen() instanceof PbxScreen) mc.gui.setScreen(new PracticeScreen());
            return;
        }
        if (!o.has("label")) {
            clear();
            return;
        }
        int combo = num(o, "combo");
        if (combo > lastCombo) comboAt = System.currentTimeMillis();
        lastCombo = combo;
        now = o;
        at = System.currentTimeMillis();
    }

    private static int num(JsonObject o, String k) {
        return o.has(k) ? (int) o.get(k).getAsDouble() : 0;
    }

    private static String str(JsonObject o, String k) {
        return o.has(k) ? o.get(k).getAsString() : "";
    }

    static void render(GuiGraphicsExtractor g, DeltaTracker delta) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.gui.hud.isHidden() || mc.gui.screen() != null || !Prefs.get().practiceHud || !running()) return;
        Prefs p = Prefs.get();
        int x = 6 + (int) Math.round((g.guiWidth() - W - 12) * p.practiceX), y = 6 + (int) Math.round((g.guiHeight() - H - 12) * p.practiceY);
        draw(g, x, y, now);
    }

    static JsonObject sample() {
        JsonObject o = new JsonObject();
        o.addProperty("label", "Combo trainer");
        o.addProperty("head", "7 longest combo");
        o.addProperty("left", 54);
        o.addProperty("of", 90);
        o.addProperty("hits", 38);
        o.addProperty("swings", 52);
        o.addProperty("combo", 5);
        o.addProperty("bestCombo", 7);
        o.addProperty("reach", 2.7);
        return o;
    }

    static void draw(GuiGraphicsExtractor g, int x, int y, JsonObject o) {
        Ui.shadow(g, x, y, W, H, 0.35f);
        Ui.pane(g, x, y, W, H, Ui.R, Ui.WIN, Ui.LINE);
        Ui.icon(g, "practice", x + 7, y + 6, 9, Ui.ACCENT);
        Ui.text(g, Ui.fitted(Ui.head(str(o, "label")), W - 26), x + 20, y + 7, Ui.MUTED);
        Ui.text(g, Ui.fitted(str(o, "head"), W - 14), x + 7, y + 20, Ui.TEXT);
        double of = o.has("of") ? o.get("of").getAsDouble() : 0, left = o.has("left") ? o.get("left").getAsDouble() : 0;
        Ui.round(g, x + 7, y + 32, W - 14, 3, 1, Ui.OFF);
        if (of > 0) Ui.round(g, x + 7, y + 32, (int) Math.round((W - 14) * left / of), 3, 1, left < 10 ? Ui.BAD : Ui.ACCENT);
        int hits = num(o, "hits"), swings = Math.max(hits, num(o, "swings"));
        int acc = swings == 0 ? 0 : Math.round(100f * hits / swings);
        // The combo number jumps a little with every hit.
        float pop = Math.max(0, 1 - (System.currentTimeMillis() - comboAt) / 160f);
        g.pose().pushMatrix();
        g.pose().translate(x + 26, y + 47);
        g.pose().scale(1 + 0.35f * pop, 1 + 0.35f * pop);
        Ui.centered(g, String.valueOf(num(o, "combo")), 0, -4, pop > 0 ? Ui.ACCENT : Ui.TEXT);
        g.pose().popMatrix();
        Ui.centered(g, acc + "%", x + W / 2, y + 43, Ui.TEXT);
        Ui.centered(g, o.has("level") ? str(o, "level") : String.format(Locale.ROOT, "%.1f", o.has("reach") ? o.get("reach").getAsDouble() : 0), x + W - 26, y + 43, Ui.TEXT);
        Ui.centered(g, "combo", x + 26, y + 57, Ui.MUTED);
        Ui.centered(g, "accuracy", x + W / 2, y + 57, Ui.MUTED);
        Ui.centered(g, o.has("level") ? "level" : "reach", x + W - 26, y + 57, Ui.MUTED);
    }

    static JsonArray lines() {
        return result != null && result.has("lines") ? result.getAsJsonArray("lines") : new JsonArray();
    }
}
