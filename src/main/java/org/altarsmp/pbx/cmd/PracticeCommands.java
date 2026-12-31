package org.altarsmp.pbx.cmd;

import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import org.altarsmp.pbx.PbxMod;
import org.altarsmp.pbx.ai.team.Formations;
import org.altarsmp.pbx.bot.Bot;
import org.altarsmp.pbx.bot.ClientBrand;
import org.altarsmp.pbx.bot.Difficulty;
import org.altarsmp.pbx.bot.Mode;
import org.altarsmp.pbx.bot.Order;
import org.altarsmp.pbx.kit.Kits;
import org.altarsmp.pbx.net.PbxNet;
import org.altarsmp.pbx.practice.Battle;
import org.altarsmp.pbx.practice.Drill;
import org.altarsmp.pbx.practice.Practice;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;
import static org.altarsmp.pbx.cmd.PbxCommands.fail;
import static org.altarsmp.pbx.cmd.PbxCommands.ok;
import static org.altarsmp.pbx.cmd.PbxCommands.sel;
import static org.altarsmp.pbx.cmd.PbxCommands.select;

/** /pbx practice, battle, chat, client, formation, bodyguard, and the newer /pbx kit words. */
final class PracticeCommands {
    private PracticeCommands() {
    }

    private static final SuggestionProvider<CommandSourceStack> DRILLS = (c, b) ->
            SharedSuggestionProvider.suggest(Arrays.stream(Drill.values()).map(Drill::id), b);
    private static final SuggestionProvider<CommandSourceStack> KITS = (c, b) ->
            SharedSuggestionProvider.suggest(Stream.concat(Stream.of("mine"), PbxMod.kits().names().stream()), b);
    private static final SuggestionProvider<CommandSourceStack> DIFFS = (c, b) ->
            SharedSuggestionProvider.suggest(Arrays.stream(Difficulty.values()).map(d -> d.name().toLowerCase(Locale.ROOT)), b);
    private static final SuggestionProvider<CommandSourceStack> BRANDS = (c, b) ->
            SharedSuggestionProvider.suggest(Stream.concat(Stream.of("random"), Arrays.stream(ClientBrand.values()).map(ClientBrand::id)), b);
    private static final SuggestionProvider<CommandSourceStack> SHAPES = (c, b) ->
            SharedSuggestionProvider.suggest(Arrays.stream(Formations.Shape.values()).map(Formations.Shape::id), b);

    private static String str(CommandContext<CommandSourceStack> c, String n) {
        return StringArgumentType.getString(c, n);
    }

    static LiteralArgumentBuilder<CommandSourceStack> practice() {
        return literal("practice")
                .executes(c -> {
                    ServerPlayer p = c.getSource().getPlayerOrException();
                    if (PbxNet.hasMod(p)) {
                        PbxNet.open(p, "practice", "");
                        return 1;
                    }
                    for (Drill d : Drill.values()) ok(c, d.id() + " - " + d.hint);
                    return 1;
                })
                .then(literal("stop").executes(c -> Practice.stop(c.getSource().getPlayerOrException(), "Practice over. Your items are back.")
                        ? 1 : fail(c, "You are not practising.")))
                .then(argument("drill", StringArgumentType.word()).suggests(DRILLS)
                        .executes(c -> start(c, null, null, 5, false, true))
                        .then(argument("kit", StringArgumentType.word()).suggests(KITS)
                                .executes(c -> start(c, str(c, "kit"), null, 5, false, true))
                                .then(argument("difficulty", StringArgumentType.word()).suggests(DIFFS)
                                        .executes(c -> start(c, str(c, "kit"), str(c, "difficulty"), 5, false, true))
                                        .then(argument("rounds", IntegerArgumentType.integer(1, 15))
                                                .executes(c -> start(c, str(c, "kit"), str(c, "difficulty"), IntegerArgumentType.getInteger(c, "rounds"), false, true))
                                                .then(argument("arena", BoolArgumentType.bool())
                                                        .executes(c -> start(c, str(c, "kit"), str(c, "difficulty"), IntegerArgumentType.getInteger(c, "rounds"),
                                                                BoolArgumentType.getBool(c, "arena"), true))
                                                        .then(argument("adaptive", BoolArgumentType.bool())
                                                                .executes(c -> start(c, str(c, "kit"), str(c, "difficulty"), IntegerArgumentType.getInteger(c, "rounds"),
                                                                        BoolArgumentType.getBool(c, "arena"), BoolArgumentType.getBool(c, "adaptive")))))))));
    }

    private static int start(CommandContext<CommandSourceStack> c, String kit, String diff, int rounds, boolean arena, boolean adaptive) throws CommandSyntaxException {
        Drill d = Drill.parse(str(c, "drill"));
        if (d == null) return fail(c, "No drill called " + str(c, "drill") + ". /pbx practice lists them.");
        String error = Practice.start(c.getSource().getPlayerOrException(), d, "default".equals(kit) ? null : kit,
                Difficulty.parse(diff, Difficulty.NORMAL), rounds, arena, adaptive);
        return error == null ? 1 : fail(c, error);
    }

    static LiteralArgumentBuilder<CommandSourceStack> battle() {
        return literal("battle")
                .then(literal("stop").executes(c -> Battle.stop() ? ok(c, "Battle called off.") : fail(c, "No battle is on.")))
                .then(argument("perSide", IntegerArgumentType.integer(1, 100))
                        .executes(c -> battle(c, "diamond-smp", "diamond-smp", null))
                        .then(argument("redKit", StringArgumentType.word()).suggests(KITS)
                                .executes(c -> battle(c, str(c, "redKit"), str(c, "redKit"), null))
                                .then(argument("blueKit", StringArgumentType.word()).suggests(KITS)
                                        .executes(c -> battle(c, str(c, "redKit"), str(c, "blueKit"), null))
                                        .then(argument("difficulty", StringArgumentType.word()).suggests(DIFFS)
                                                .executes(c -> battle(c, str(c, "redKit"), str(c, "blueKit"), str(c, "difficulty")))))));
    }

    private static int battle(CommandContext<CommandSourceStack> c, String red, String blue, String diff) throws CommandSyntaxException {
        for (String k : new String[]{red, blue}) if (!PbxMod.kits().exists(k)) return fail(c, "No kit called " + k + ".");
        String error = Battle.start(c.getSource().getPlayerOrException(), IntegerArgumentType.getInteger(c, "perSide"), red, blue,
                Difficulty.parse(diff, Difficulty.HARD));
        return error == null ? ok(c, "Red and Blue are lining up...") : fail(c, error);
    }

    /** One switch for every word a bot can say. */
    static LiteralArgumentBuilder<CommandSourceStack> chat() {
        return literal("chat").then(argument("on", BoolArgumentType.bool()).executes(c -> {
            boolean on = BoolArgumentType.getBool(c, "on");
            PbxMod.config().chatter = on;
            PbxMod.saveConfig();
            return ok(c, on ? "Bots may talk in chat again." : "Bots stay silent: no kill messages, no team or mission calls.");
        }));
    }

    static LiteralArgumentBuilder<CommandSourceStack> client() {
        return literal("client")
                .then(literal("new").then(argument("logo", StringArgumentType.word()).suggests(BRANDS).executes(c -> {
                    String v = str(c, "logo").toLowerCase(Locale.ROOT);
                    if (!v.equals("random") && ClientBrand.parse(v) == null) return fail(c, "No client called " + v + ".");
                    PbxMod.config().clientLogos = v;
                    PbxMod.saveConfig();
                    return ok(c, "New bots: " + (v.equals("random") ? "a client logo on about " + PbxMod.config().clientLogoChance + " in 100, none on the rest" : ClientBrand.parse(v).label) + ".");
                })))
                .then(sel().then(argument("logo", StringArgumentType.word()).suggests(BRANDS).executes(c -> {
                    String v = str(c, "logo").toLowerCase(Locale.ROOT);
                    ClientBrand brand = ClientBrand.parse(v);
                    if (brand == null && !v.equals("random")) return fail(c, "No client called " + v + ".");
                    List<Bot> bots = select(c);
                    for (Bot b : bots) b.client = brand == null ? ClientBrand.rare(PbxMod.config().clientLogoChance) : brand;
                    PbxNet.badgesChanged();
                    return ok(c, (brand == null ? "A few random logos" : brand.label) + " for " + bots.size() + " bot(s).");
                })));
    }

    static LiteralArgumentBuilder<CommandSourceStack> formation() {
        return literal("formation").then(sel().then(argument("shape", StringArgumentType.word()).suggests(SHAPES).executes(c -> {
            Formations.Shape s = Formations.Shape.parse(str(c, "shape"));
            if (s == null) return fail(c, "Shapes: loose, line, column, wedge, circle, box.");
            List<Bot> bots = select(c);
            for (Bot b : bots) b.formation = s;
            return ok(c, bots.size() + " bot(s) follow in " + s.id() + " formation.");
        })));
    }

    /** Followers who keep a ring round someone and turn on whoever touches them. */
    static LiteralArgumentBuilder<CommandSourceStack> bodyguard() {
        return literal("bodyguard").then(sel()
                .executes(c -> bodyguard(c, c.getSource().getPlayerOrException()))
                .then(argument("player", EntityArgument.player()).executes(c -> bodyguard(c, EntityArgument.getPlayer(c, "player")))));
    }

    private static int bodyguard(CommandContext<CommandSourceStack> c, ServerPlayer who) {
        List<Bot> bots = select(c);
        for (Bot b : bots) {
            if (b.id.equals(who.getUUID())) continue;
            b.owner = who.getUUID();
            b.mode = Mode.NEUTRAL;
            b.order.type = Order.Type.FOLLOW;
            b.order.subject = who.getUUID();
            b.formation = Formations.Shape.CIRCLE;
            b.brain().forgetQuarry();
        }
        return ok(c, bots.size() + " bot(s) guard " + who.getGameProfile().name() + ".");
    }

    /** Words added to /pbx kit in V13. */
    static void kit(LiteralArgumentBuilder<CommandSourceStack> kit) {
        kit.then(literal("copy").then(argument("name", StringArgumentType.word())
                .then(argument("player", EntityArgument.player()).executes(c -> {
                    String name = str(c, "name").toLowerCase(Locale.ROOT);
                    if (!Kits.validName(name)) return fail(c, "Use 1-24 letters, numbers, - or _.");
                    try {
                        PbxMod.kits().save(name, EntityArgument.getPlayer(c, "player"));
                    } catch (CommandSyntaxException e) {
                        throw e;
                    } catch (Exception e) {
                        return fail(c, "Could not save: " + e.getMessage());
                    }
                    return ok(c, "Copied everything they carry into kit " + name + ".");
                }))));
        kit.then(literal("share").then(argument("kit", StringArgumentType.word()).suggests(KITS).executes(c -> {
            String name = str(c, "kit").toLowerCase(Locale.ROOT);
            if (!PbxMod.kits().exists(name) || name.equals("random")) return fail(c, "No kit called " + name + ".");
            try {
                String code = PbxMod.kits().share(name, c.getSource().registryAccess());
                c.getSource().sendSuccess(() -> Component.literal("[PBX] Kit " + name + ": ").append(Component.literal("[click to copy the code]")
                        .withStyle(s -> s.withColor(0x7CC4FF).withUnderlined(true).withClickEvent(new ClickEvent.CopyToClipboard(code)))), false);
                return 1;
            } catch (Exception e) {
                return fail(c, "Could not make a code: " + e.getMessage());
            }
        })));
        kit.then(literal("import").then(argument("name", StringArgumentType.word())
                .then(argument("code", StringArgumentType.greedyString()).executes(c -> {
                    String error = importKit(c.getSource(), str(c, "name"), str(c, "code"));
                    return error == null ? ok(c, "Kit " + str(c, "name").toLowerCase(Locale.ROOT) + " imported.") : fail(c, error);
                }))));
    }

    static String importKit(CommandSourceStack src, String rawName, String code) {
        String name = rawName.toLowerCase(Locale.ROOT);
        if (!Kits.validName(name)) return "Use 1-24 letters, numbers, - or _ for the name.";
        var items = PbxMod.kits().readCode(code, src.registryAccess());
        if (items == null) return "That is not a kit code (they start with PBX1:).";
        try {
            PbxMod.kits().saveContents(name, items, src.registryAccess());
            return null;
        } catch (Exception e) {
            return "Could not save: " + e.getMessage();
        }
    }
}
