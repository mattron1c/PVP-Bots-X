package org.altarsmp.pbx.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import org.altarsmp.pbx.client.ClientState.BotView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * RPG-style dialogue with a bot: large live portrait, a typewriter speech box
 * and branching options. Each bot gets a stable personality from its name.
 */
public final class BotDialogueScreen extends PbxScreen {

    private enum Page { MAIN, KIT, DIFFICULTY, MODE, STATS, SKIN }

    private record Option(String text, Runnable action) {
    }

    private static final String[][] GREET = {
            {"Need something? Make it quick, I've got people to smash.", "You again? Ready to lose?", "Talk fast. My mace is getting cold."},
            {"Hello. What do you need from me?", "I'm listening.", "Standing by for orders."},
            {"Hey hey! Good to see you!", "Oh hi! Want to go fight something?", "Hiya! What's the plan, boss?"},
            {"Hmph. What.", "This had better be important.", "...Yes?"},
    };
    private static final String[][] OK = {
            {"Easy.", "Watch and learn.", "Finally, something fun."},
            {"Understood.", "Acknowledged.", "Consider it done."},
            {"You got it!", "On it!", "Yesss, let's go!"},
            {"Fine.", "If I must.", "Whatever you say."},
    };

    private final String botId;
    private Page page = Page.MAIN;
    private String speech = "";
    private long speechStart;
    private Field skinBox;
    private final int personality;

    public BotDialogueScreen(String botId) {
        super(Component.literal("Bot Dialogue"));
        this.botId = botId;
        BotView b = ClientState.byId(botId);
        this.personality = b == null ? 1 : Math.floorMod(b.name.hashCode(), GREET.length);
        say(greeting(b));
    }

    private BotView bot() {
        return ClientState.byId(botId);
    }

    private String pick(String[][] table) {
        String[] row = table[personality];
        return row[(int) ((System.nanoTime() / 1000) % row.length)];
    }

    private String greeting(BotView b) {
        if (b == null) return "...";
        if (!b.alive) return "*the bot is not spawned right now*";
        if (!b.target.isEmpty()) return "Kinda busy fighting " + b.target + " here! " + pick(OK);
        if (b.streak >= 3) return "I'm on a " + b.streak + " kill streak. " + pick(GREET);
        return pick(GREET);
    }

    private void say(String text) {
        speech = text;
        speechStart = System.currentTimeMillis();
    }

    private void act(String command, String reply) {
        cmd(command);
        say(reply == null ? pick(OK) : reply);
        page = Page.MAIN;
    }

    @Override
    protected void init() {
        layout();
        skinBox = box(skinBox, 40, "player name or UUID");
        PbxClient.request();
    }

    private List<Option> options(BotView b) {
        List<Option> o = new ArrayList<>();
        String n = b.name;
        switch (page) {
            case MAIN -> {
                o.add(new Option("Follow me.", () -> act("pbx order " + n + " follow", "Right behind you.")));
                o.add(new Option("Hold this position.", () -> act("pbx order " + n + " hold", "I'll hold here.")));
                o.add(new Option("Guard this area.", () -> act("pbx guard " + n, "Nobody gets past me.")));
                o.add(new Option("Fight me. 1v1.", () -> act("pbx duel " + n, personality == 0 ? "You'll regret this." : "Duel accepted. Good luck!")));
                o.add(new Option("Change your gear...", () -> { page = Page.KIT; say("What should I bring?"); }));
                o.add(new Option("How hard do you fight?", () -> { page = Page.DIFFICULTY; say("Currently: " + ClientState.pretty(b.difficulty) + ". Want me to adjust?"); }));
                o.add(new Option("Change your attitude...", () -> { page = Page.MODE; say("Right now I'm " + ClientState.pretty(b.mode) + "."); }));
                o.add(new Option("Change your look...", () -> { page = Page.SKIN; say("New skin? Give me a name or UUID, or I'll pick someone random."); }));
                o.add(new Option("Show me your record.", () -> { page = Page.STATS; say(stats(b)); }));
                o.add(new Option("Stand down.", () -> act("pbx order " + n + " none", "Taking a break.")));
                o.add(new Option("[Open Control Center]", () -> minecraft.gui.setScreen(new ControlCenterScreen(botId))));
                o.add(new Option("Goodbye.", this::onClose));
            }
            case KIT -> {
                for (String k : ClientState.kits) o.add(new Option(k + (k.equals(b.kit) ? " (current)" : ""),
                        () -> act("pbx kit apply " + n + " " + k, "Gearing up with " + k + ".")));
                o.add(new Option("Never mind.", this::back));
            }
            case DIFFICULTY -> {
                for (String d : ClientState.difficulties) o.add(new Option(ClientState.pretty(d),
                        () -> act("pbx difficulty " + n + " " + d.toLowerCase(Locale.ROOT), d.equals("INSANE") ? "No more holding back." : null)));
                o.add(new Option("Never mind.", this::back));
            }
            case MODE -> {
                for (String m : ClientState.modes) o.add(new Option(ClientState.pretty(m),
                        () -> act("pbx mode " + n + " " + m.toLowerCase(Locale.ROOT), null)));
                o.add(new Option("Never mind.", this::back));
            }
            case STATS -> {
                o.add(new Option("Respawn now.", () -> act("pbx respawn-now " + n, "Back in action.")));
                o.add(new Option("Come here.", () -> act("pbx bring " + n, "Coming!")));
                o.add(new Option("Back.", this::back));
            }
            case SKIN -> {
                String v = skinBox.getValue().trim();
                o.add(new Option("Use that player's skin (name)", () -> {
                    if (!v.isEmpty()) act("pbx skin " + n + " name " + v, "Do I look like " + v + " now?");
                }));
                o.add(new Option("Use that UUID's skin", () -> {
                    if (!v.isEmpty()) act("pbx skin " + n + " uuid " + v, "Fresh look.");
                }));
                o.add(new Option("Surprise me (random real skin)", () -> act("pbx skin " + n + " random", "Who am I today?")));
                o.add(new Option("Go back to default", () -> act("pbx skin " + n + " default", "Classic.")));
                o.add(new Option("Never mind.", this::back));
            }
        }
        return o;
    }

    private void back() {
        page = Page.MAIN;
        say(pick(GREET));
    }

    private String stats(BotView b) {
        return String.format("%d kills, %d deaths, best streak running %d. %d hits, %d crits, %d mace smashes (best %.1f damage). "
                        + "%.0f damage dealt total. Kit: %s, reach %.2f.", b.kills, b.deaths, b.streak, b.hits, b.crits, b.smashes,
                b.bestSmash, b.damage, b.kit, b.range);
    }

    /** Cinematic: the world stays clear, only the bottom fades to dark behind the words. */
    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mx, int my, float pt) {
        g.fillGradient(0, height / 2, width, height, 0x00080A10, 0xD0080A10);
    }

    @Override
    protected void draw(GuiGraphicsExtractor g, int mx, int my, float pt) {
        BotView b = bot();
        // Long lists (kits) get a third column, and the box grows to fit its rows.
        List<Option> opts = b == null ? List.of() : options(b);
        int cols = opts.size() > 12 ? 3 : 2, rows = (opts.size() + cols - 1) / cols, rowH = opts.size() > 27 ? 12 : 15;
        int bw = Math.min(500, vw - 16), bh = Math.max(104, 50 + rows * rowH + (page == Page.SKIN ? 20 : 0));
        int bx = (vw - bw) / 2, by = vh - bh - 10;
        Ui.shadow(g, bx, by, bw, bh, 0.5f);
        Ui.pane(g, bx, by, bw, bh, Ui.R + 2, Ui.WIN, Ui.LINE);
        if (b == null) {
            centered(g, "That bot is gone.", vw / 2, by + 20, MUTED);
            button(g, vw / 2 - 40, by + 50, 80, 18, "Close", this::onClose);
            return;
        }
        // Portrait standing on top of the box.
        int pw = 96, ph = 140, px = bx + 12, py = by - ph + 22;
        Player e = minecraft.level == null || b.uuid == null ? null : minecraft.level.getPlayerByUUID(b.uuid);
        Ui.round(g, px, py, pw, ph, Ui.R, Ui.glass ? 0xD0141A26 : Ui.solid(Ui.CARD));
        Ui.glow(g, px + pw / 2, py + ph / 2, 120, Ui.alpha(Ui.ACCENT, 0.2f));
        Ui.ring(g, px, py, pw, ph, Ui.R, Ui.LINE);
        if (e != null) model(g, px + 4, py + 4, px + pw - 4, py + ph - 4, 62, e);
        else centered(g, "far away", px + pw / 2, py + ph / 2, MUTED);

        int textX = px + pw + 12, textW = bx + bw - textX - 12;
        var brand = org.altarsmp.pbx.bot.ClientBrand.parse(b.client);
        int nx = textX;
        if (brand != null && brand != org.altarsmp.pbx.bot.ClientBrand.NONE) {
            ControlCenterScreen.logo(g, brand, nx, by + 8, 12);
            nx += 16;
        }
        Ui.big(g, Ui.raw(b.name), nx, by + 8, TEXT);
        nx += Ui.bigWidth(Ui.raw(b.name)) + 10;
        if (b.alive && b.max > 0) bar(g, nx, by + 12, 60, 4, b.hp / b.max, "bar_hp");
        String tag = ClientState.pretty(b.mode) + " • " + ClientState.pretty(b.difficulty) + " • " + b.kit;
        label(g, fit(tag, bx + bw - nx - 78), nx + 68, by + 10, MUTED);

        // Typewriter speech.
        int chars = (int) Math.min(speech.length(), (System.currentTimeMillis() - speechStart) / 18);
        int ty = wrapped(g, speech.substring(0, chars) + (chars < speech.length() ? "_" : ""), textX, by + 26, textW, TEXT);

        int oy = Math.max(ty + 4, by + 44);
        if (page == Page.SKIN) {
            place(g, skinBox, textX, oy, Math.min(180, textW));
            oy += 20;
        }
        int colW = (textW - 4 * (cols - 1)) / cols;
        rowH = Math.max(11, Math.min(rowH, (by + bh - 6 - oy) / Math.max(1, rows)));
        for (int i = 0; i < opts.size(); i++) {
            Option op = opts.get(i);
            int ox = textX + (i % cols) * (colW + 4), oyy = oy + (i / cols) * rowH;
            float lit = glow("say" + page + i, hovered(ox, oyy, colW, rowH - 1));
            if (lit > 0) Ui.round(g, ox, oyy, colW, rowH - 1, Math.min(4, Ui.R), Ui.alpha(Ui.HOVER, lit));
            if (i < 9) label(g, String.valueOf(i + 1), ox + 4, oyy + (rowH - 8) / 2, Ui.alpha(GOLD, 0.8f));
            label(g, fit(op.text(), colW - 18), ox + 14 + Math.round(lit * 2), oyy + (rowH - 8) / 2, Theme.mix(TEXT, GOLD, lit));
            region(ox, oyy, colW, rowH - 1, op.action());
        }
    }

    @Override
    public boolean keyPressed(net.minecraft.client.input.KeyEvent e) {
        int k = e.key();
        if (page != Page.SKIN && k >= 49 && k <= 57) { // number keys pick options
            BotView b = bot();
            if (b != null) {
                List<Option> o = options(b);
                int i = k - 49;
                if (i < o.size()) {
                    click();
                    o.get(i).action().run();
                    return true;
                }
            }
        }
        if (k == 32 && page != Page.SKIN) { // space skips the typewriter
            speechStart = 0;
            return true;
        }
        return super.keyPressed(e);
    }
}
