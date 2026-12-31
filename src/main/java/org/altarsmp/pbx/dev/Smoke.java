package org.altarsmp.pbx.dev;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import org.altarsmp.pbx.PbxMod;
import org.altarsmp.pbx.ai.Budget;
import org.altarsmp.pbx.bot.Bot;
import org.altarsmp.pbx.client.PbxClient;

import java.io.File;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Developer-only scripted run: gradlew runClient -Psmoke. Not in the released jar. */
public final class Smoke {
    private interface Step { boolean run(Minecraft mc) throws Exception; }   // false = try again next tick
    private record Timed(int pause, Step step) { }
    private static final List<Timed> script = new ArrayList<>();
    private static final List<String> out = new ArrayList<>();
    private static int at, wait, shots;

    private static void say(String s) {
        out.add(s);
        System.out.println("[smoke] " + s);
        try { Files.write(Path.of("smoke.txt"), out); } catch (Exception ignored) { }
    }
    private static void then(int pause, Step s) { script.add(new Timed(pause, s)); }
    private static void cmd(int pause, String... c) {
        then(pause, mc -> { for (String x : c) mc.getConnection().sendCommand(x); return true; });
    }
    private static void shot(String name) {
        then(4, mc -> {
            com.mojang.blaze3d.pipeline.RenderTarget rt = null;
            for (Object o : new Object[]{mc, mc.gameRenderer}) for (Method m : o.getClass().getMethods())
                if (rt == null && m.getParameterCount() == 0 && m.getReturnType() == com.mojang.blaze3d.pipeline.RenderTarget.class && m.getName().toLowerCase().contains("main"))
                    rt = (com.mojang.blaze3d.pipeline.RenderTarget) m.invoke(o);
            String file = String.format("%02d-%s.png", ++shots, name);
            for (Method m : Screenshot.class.getMethods()) {
                Class<?>[] p = m.getParameterTypes();
                if (m.getName().equals("grab") && p.length == 5 && p[1] == String.class) {
                    m.invoke(null, new File("."), file, rt, 1, (java.util.function.Consumer<?>) c -> { });
                    return true;
                }
            }
            Screenshot.grab(new File("."), rt, c -> { });
            return true;
        });
    }
    private static void stats(String when) {
        then(0, mc -> {
            mc.getSingleplayerServer().execute(() -> {
                int alive = 0, hits = 0, kills = 0, deaths = 0, crits = 0, smashes = 0; float dmg = 0;
                Map<String, Integer> states = new TreeMap<>(), notes = new TreeMap<>();
                for (Bot b : PbxMod.bots().all()) {
                    if (b.alive()) alive++;
                    hits += b.stats.hits; kills += b.stats.kills; deaths += b.stats.deaths; crits += b.stats.crits; smashes += b.stats.smashes; dmg += b.stats.damageDealt;
                    states.merge(b.brain().state().name(), 1, Integer::sum);
                    notes.merge(b.brain().lastNote(), 1, Integer::sum);
                }
                say(String.format("%s: bots %d alive %d hits %d crits %d smashes %d dmg %.0f kills %d deaths %d | tick %.1f ms brains %.2f ms fps %d", when,
                        PbxMod.bots().count(), alive, hits, crits, smashes, dmg, kills, deaths, mc.getSingleplayerServer().getCurrentSmoothedTickTime(), Budget.brainMs(), mc.getFps()));
                say("   states " + states + "  notes " + notes);
            });
            return true;
        });
    }

    public static void register() {
        then(30, mc -> mc.gui.screen() instanceof TitleScreen && mc.gui.overlay() == null);
        then(0, mc -> {
            for (Method m : CreateWorldScreen.class.getMethods()) if (m.getName().equals("openFresh") && m.getParameterCount() == 2) {
                m.invoke(null, mc, m.getParameterTypes()[1] == Runnable.class ? (Runnable) () -> { } : null);
                break;
            }
            return true;
        });
        then(0, mc -> {
            if (!(mc.gui.screen() instanceof CreateWorldScreen s)) return false;
            s.getUiState().setName("smoke");
            s.getUiState().setGameMode(WorldCreationUiState.SelectedGameMode.CREATIVE);
            Method m = CreateWorldScreen.class.getDeclaredMethod("onCreate");
            m.setAccessible(true);
            m.invoke(s);
            return true;
        });
        then(40, mc -> mc.level != null && mc.player != null && mc.gui.screen() == null && mc.getSingleplayerServer() != null);
        cmd(10, "pbx config onlineSkinLookups false", "time set day", "pbx spawn Ace sword hard", "pbx baton");
        cmd(60, "pbx mass 40 sword 14 red", "pbx mass 40 mace 14 blue");
        cmd(5, "pbx team hostile red blue", "pbx config chatter false");
        stats("spawned");
        then(140, mc -> true);
        shot("fight");
        stats("after 7 s of fighting");
        for (String p : new String[]{"BOTS", "SPAWN", "SQUAD", "TEAMS", "MISSIONS", "SUB_TEAMS", "RELATIONS", "SETTINGS"}) {
            then(16, mc -> { PbxClient.openPage(p); return true; });
            shot(p.toLowerCase());
        }
        then(40, mc -> { mc.gui.setScreen(null); mc.getConnection().sendCommand("pbx dialog Ace"); return true; });
        shot("dialogue");
        then(5, mc -> { mc.gui.setScreen(null); return true; });
        cmd(120, "pbx mass clear", "pbx spawn Walker sword hard", "pbx order Walker follow", "pbx order Ace follow", "tp @p ~25 ~ ~25");
        stats("following");
        then(60, mc -> { mc.disconnectFromWorld(net.minecraft.network.chat.Component.literal("bye")); return true; });
        then(0, mc -> {
            if (mc.level != null || mc.getSingleplayerServer() != null) return false;
            say("after leaving the world: " + PbxMod.bots().count() + " bots still known (want 0)");
            say("DONE");
            mc.stop();
            return true;
        });
        long began = System.currentTimeMillis();
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            try {
                if (System.currentTimeMillis() - began > 240_000) throw new IllegalStateException("took too long at step " + at);
                if (wait > 0) { wait--; return; }
                if (at >= script.size()) return;
                Timed t = script.get(at);
                if (!t.step.run(mc)) return;
                wait = t.pause;
                at++;
            } catch (Throwable e) {
                java.io.StringWriter w = new java.io.StringWriter();
                e.printStackTrace(new java.io.PrintWriter(w));
                say("CRASHED: " + w);
                Runtime.getRuntime().halt(1);
            }
        });
    }
}
