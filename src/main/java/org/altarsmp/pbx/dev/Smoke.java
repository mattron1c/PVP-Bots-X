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

    private static void call(String type, String method, Class<?> arg, Object value, Minecraft mc) throws Exception {
        Method m = Class.forName("org.altarsmp.pbx.client." + type).getDeclaredMethod(method, arg);
        m.setAccessible(true);
        mc.gui.setScreen((net.minecraft.client.gui.screens.Screen) m.invoke(null, value));
    }

    private static void set(String type, String field, Object value) throws Exception {
        java.lang.reflect.Field f = Class.forName("org.altarsmp.pbx.client." + type).getDeclaredField(field);
        f.setAccessible(true);
        f.set(null, value instanceof String v && f.getType().isEnum() ? enumOf(f.getType(), v) : value);
    }
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Object enumOf(Class<?> t, String v) { return Enum.valueOf((Class) t, v); }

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
        if (System.getenv("PBX_QUICK") != null) {
            quick();
            run();
            return;
        }
        cmd(10, "pbx config onlineSkinLookups false", "time set day", "pbx spawn Ace sword hard", "pbx baton", "pbx client Ace lunar");
        cmd(60, "pbx mass 40 sword 14 red", "pbx mass 40 mace 14 blue");
        cmd(5, "pbx team hostile red blue", "pbx config chatter false");
        stats("spawned");
        then(140, mc -> true);
        shot("fight");
        stats("after 7 s of fighting");
        then(0, mc -> {
            int logos = 0;
            for (var pl : mc.level.players()) if (org.altarsmp.pbx.client.Badges.of(pl.getUUID()) != org.altarsmp.pbx.bot.ClientBrand.NONE) logos++;
            say("players near with a client logo: " + logos + " of " + mc.level.players().size());
            var ace = mc.level.players().stream().filter(x -> x.getGameProfile().name().equals("Ace")).findFirst().orElse(null);
            if (ace != null) say("Ace in the tab list: " + java.util.Arrays.toString(mc.gui.hud.getTabList().getNameForDisplay(mc.getConnection().getPlayerInfo(ace.getUUID())).getString().codePoints().limit(3).toArray()));
            return true;
        });
        then(0, mc -> {
            var ace = mc.level.players().stream().filter(x -> x.getGameProfile().name().equals("Ace")).findFirst().orElse(null);
            say("Ace's client: " + (ace == null ? "not in sight" : org.altarsmp.pbx.client.Badges.of(ace.getUUID())));
            return true;
        });
        for (String p : new String[]{"BOTS", "SPAWN", "SQUAD", "PRACTICE", "KITS", "TEAMS", "MISSIONS", "SUB_TEAMS", "RELATIONS", "SETTINGS", "THEMES"}) {
            then(22, mc -> { PbxClient.openPage(p); return true; });
            shot(p.toLowerCase());
        }
        then(24, mc -> { PbxClient.open("control", org.altarsmp.pbx.client.ClientState.bots.stream().filter(b -> b.name.equals("Ace")).findFirst().map(b -> b.id).orElse("")); return true; });
        shot("bot");
        for (String t : new String[]{"FIGHTING", "STYLES", "LOOK"}) {
            then(20, mc -> { set("ControlCenterScreen", "sub", t); return true; });
            shot("bot-" + t.toLowerCase());
        }
        for (int t = 1; t < 3; t++) {
            int tab = t;
            then(20, mc -> { set("ThemeScreen", "tab", tab); PbxClient.openPage("THEMES"); return true; });
            shot("themes-" + tab);
        }
        then(20, mc -> { set("PracticeScreen", "tab", 1); PbxClient.openPage("PRACTICE"); return true; });
        shot("battle");
        then(20, mc -> {
            Class<?> c = Class.forName("org.altarsmp.pbx.client.HudEditor");
            var k = c.getDeclaredConstructor();
            k.setAccessible(true);
            mc.gui.setScreen((net.minecraft.client.gui.screens.Screen) k.newInstance());
            return true;
        });
        shot("hud-editor");
        then(24, mc -> { call("KitScreen", "edit", String.class, "diamond-smp", mc); return true; });
        shot("kit-editor");
        for (String th : new String[]{"norisk", "lunar", "vanilla"}) {
            then(22, mc -> { org.altarsmp.pbx.client.Prefs.get().theme = th; org.altarsmp.pbx.client.Prefs.get().save(); PbxClient.openPage("KITS"); return true; });
            shot("theme-" + th);
        }
        then(0, mc -> { org.altarsmp.pbx.client.Prefs.get().theme = "one"; org.altarsmp.pbx.client.Prefs.get().save(); return true; });
        then(40, mc -> { mc.gui.setScreen(null); mc.getConnection().sendCommand("pbx dialog Ace"); return true; });
        shot("dialogue");
        then(5, mc -> { mc.gui.setScreen(null); return true; });
        cmd(4, "pbx mass clear", "give @s apple 7");
        cmd(170, "pbx practice duel diamond-smp hard 1 true true");
        then(0, mc -> { say("practising: " + mc.player.getInventory().countItem(net.minecraft.world.item.Items.APPLE) + " apples (want 0), y " + (int) mc.player.getY() + ", hp " + mc.player.getHealth()); return true; });
        shot("practice");
        cmd(30, "pbx practice stop");
        then(0, mc -> { say("afterwards: " + mc.player.getInventory().countItem(net.minecraft.world.item.Items.APPLE) + " apples (want 7), y " + (int) mc.player.getY() + ", screen " + mc.gui.screen()); return true; });
        shot("results");
        then(5, mc -> { mc.gui.setScreen(null); return true; });
        cmd(120, "pbx spawn Walker sword hard", "pbx order Walker follow", "pbx order Ace follow", "tp @p ~25 ~ ~25");
        stats("following");
        then(60, mc -> { mc.disconnectFromWorld(net.minecraft.network.chat.Component.literal("bye")); return true; });
        then(0, mc -> {
            if (mc.level != null || mc.getSingleplayerServer() != null) return false;
            say("after leaving the world: " + PbxMod.bots().count() + " bots still known (want 0)");
            say("DONE");
            mc.stop();
            return true;
        });
        run();
    }

    /** Only the pages touched last. */
    private static void quick() {
        cmd(10, "pbx config onlineSkinLookups false", "time set day", "pbx spawn Ace elytra-mace hard", "pbx spawn Bolt smp hard", "pbx client Ace essential");
        cmd(30, "pbx mass 30 crystal 14 red", "pbx mass 30 uhc 14 blue");
        cmd(100, "pbx team hostile red blue", "pbx config chatter false");
        then(0, mc -> {
            var reg = mc.level.registryAccess();
            StringBuilder o = new StringBuilder();
            for (String k : org.altarsmp.pbx.kit.Kits.BUILT_IN) {
                int n = 0, pots = 0;
                boolean wind = false, blast = false;
                for (var it : org.altarsmp.pbx.PbxMod.kits().list(k, reg)) {
                    if (it.isEmpty()) continue;
                    n++;
                    if (it.is(net.minecraft.world.item.Items.SPLASH_POTION)) pots++;
                    wind |= it.is(net.minecraft.world.item.Items.WIND_CHARGE);
                    for (var e : it.getEnchantments().keySet()) blast |= e.is(net.minecraft.world.item.enchantment.Enchantments.BLAST_PROTECTION);
                }
                o.append(k).append('=').append(n).append('/').append(pots).append(wind && blast ? " WASTED" : "").append(", ");
            }
            say("kits (items/splashes): " + o);
            writeKits(reg);
            int logos = 0, bots = 0;
            for (var b : org.altarsmp.pbx.PbxMod.bots().all()) {
                bots++;
                if (b.client != org.altarsmp.pbx.bot.ClientBrand.NONE) logos++;
            }
            say("logos: " + logos + " of " + bots + ", Ace styles " + org.altarsmp.pbx.PbxMod.bots().byName("Ace").styles);
            return true;
        });
        shot("world");
        stats("fighting");
        for (String p : new String[]{"HOME", "SPAWN", "BOTS", "KITS", "PRACTICE", "TEAMS"}) {
            then(24, mc -> { PbxClient.openPage(p); return true; });
            shot(p.toLowerCase());
        }
        then(24, mc -> { PbxClient.open("control", org.altarsmp.pbx.client.ClientState.bots.stream().filter(b -> b.name.equals("Ace")).findFirst().map(b -> b.id).orElse("")); return true; });
        shot("bot");
        then(24, mc -> { call("KitScreen", "edit", String.class, "elytra-mace", mc); return true; });
        shot("kit-editor");
        then(24, mc -> { set("KitScreen", "editing", false); set("ControlCenterScreen", "settingsTab", 4); PbxClient.openPage("SETTINGS"); return true; });
        shot("performance");
        then(24, mc -> { PbxClient.openPage("THEMES"); return true; });
        shot("themes");
        then(24, mc -> { set("ThemeScreen", "tab", 1); PbxClient.openPage("THEMES"); return true; });
        shot("details");
        then(40, mc -> { mc.disconnectFromWorld(net.minecraft.network.chat.Component.literal("bye")); return true; });
        then(0, mc -> {
            if (mc.level != null || mc.getSingleplayerServer() != null) return false;
            say("DONE");
            mc.stop();
            return true;
        });
    }

    /** Every kit in the notation of the server plugin, so both have the same ones. */
    private static void writeKits(net.minecraft.core.RegistryAccess reg) throws Exception {
        StringBuilder all = new StringBuilder();
        for (String k : org.altarsmp.pbx.kit.Kits.BUILT_IN) {
            var items = org.altarsmp.pbx.PbxMod.kits().list(k, reg);
            java.util.LinkedHashMap<String, java.util.List<Integer>> where = new java.util.LinkedHashMap<>();
            for (int i = 0; i < items.size() && i < 41; i++) {
                var it = items.get(i);
                if (it.isEmpty()) continue;
                String id = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(it.getItem()).getPath();
                if (it.is(net.minecraft.world.item.Items.GOLDEN_APPLE) && it.has(net.minecraft.core.component.DataComponents.CUSTOM_NAME)) id = "golden_head";
                var pot = it.get(net.minecraft.core.component.DataComponents.POTION_CONTENTS);
                if (pot != null && pot.potion().isPresent()) id += "/" + pot.potion().get().unwrapKey().get().identifier().getPath();
                if (it.getCount() > 1) id += "*" + it.getCount();
                StringBuilder e = new StringBuilder(id);
                for (var en : it.getEnchantments().entrySet()) e.append(' ').append(en.getKey().unwrapKey().get().identifier().getPath()).append(':').append(en.getIntValue());
                where.computeIfAbsent(e.toString(), x -> new java.util.ArrayList<>()).add(i >= 36 && i < 40 ? 75 - i : i);
            }
            all.append(k).append('\t');
            where.forEach((w, at) -> {
                java.util.Collections.sort(at);
                StringBuilder r = new StringBuilder();
                for (int i = 0; i < at.size(); i++) {
                    int from = at.get(i), to = from;
                    while (i + 1 < at.size() && at.get(i + 1) == to + 1) to = at.get(++i);
                    r.append(r.isEmpty() ? "" : ",").append(from).append(to > from ? "-" + to : "");
                }
                all.append(r).append('=').append(w).append(';');
            });
            all.append('\n');
        }
        java.nio.file.Files.writeString(java.nio.file.Path.of("kits-dsl.txt"), all.toString());
    }

    private static void run() {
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
