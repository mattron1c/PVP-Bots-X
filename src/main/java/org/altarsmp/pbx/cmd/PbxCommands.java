package org.altarsmp.pbx.cmd;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.coordinates.Vec3Argument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.altarsmp.pbx.PbxMod;
import org.altarsmp.pbx.bot.Bot;
import org.altarsmp.pbx.bot.BotManager;
import org.altarsmp.pbx.bot.Difficulty;
import org.altarsmp.pbx.bot.Mode;
import org.altarsmp.pbx.bot.Order;
import org.altarsmp.pbx.bot.Style;
import org.altarsmp.pbx.item.PbxItems;
import org.altarsmp.pbx.menu.Dialogs;
import org.altarsmp.pbx.menu.KitMenu;
import org.altarsmp.pbx.net.PbxNet;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Stream;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

/**
 * /pbx - everything the GUI does goes through here, so console, command blocks
 * and datapacks can drive bots too.
 *
 * <p>Selectors: a bot name, {@code all}, {@code near} (closest to you),
 * {@code look} (the bot you are looking at), {@code team.<name>},
 * {@code kit.<name>}, {@code mode.<mode>}, {@code r.<blocks>} (radius), or
 * several names joined with {@code +}.
 */
public final class PbxCommands {
    private PbxCommands() {
    }

    private static final SuggestionProvider<CommandSourceStack> SELECTORS = (ctx, b) -> {
        List<String> s = new ArrayList<>(List.of("all", "near", "look", "mass", "r.16", "team.", "kit.", "mode.", "pct.50"));
        for (Bot bot : PbxMod.bots().all()) s.add(bot.name);
        return SharedSuggestionProvider.suggest(s, b);
    };
    private static final SuggestionProvider<CommandSourceStack> BOTS = (ctx, b) ->
            SharedSuggestionProvider.suggest(PbxMod.bots().all().stream().map(x -> x.name), b);
    private static final SuggestionProvider<CommandSourceStack> KITS = (ctx, b) ->
            SharedSuggestionProvider.suggest(PbxMod.kits().names(), b);
    private static final SuggestionProvider<CommandSourceStack> MODES = (ctx, b) ->
            SharedSuggestionProvider.suggest(Arrays.stream(Mode.values()).map(m -> m.name().toLowerCase(Locale.ROOT)), b);
    private static final SuggestionProvider<CommandSourceStack> DIFFS = (ctx, b) ->
            SharedSuggestionProvider.suggest(Arrays.stream(Difficulty.values()).map(m -> m.name().toLowerCase(Locale.ROOT)), b);
    private static final SuggestionProvider<CommandSourceStack> STYLES = (ctx, b) ->
            SharedSuggestionProvider.suggest(Arrays.stream(Style.values()).map(Style::key), b);
    private static final SuggestionProvider<CommandSourceStack> NAMES_OR_RANDOM = (ctx, b) ->
            SharedSuggestionProvider.suggest(Stream.of("random"), b);

    public static void register(CommandDispatcher<CommandSourceStack> d) {
        LiteralArgumentBuilder<CommandSourceStack> root = literal("pbx").requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS));

        root.executes(PbxCommands::help);
        root.then(literal("help").executes(PbxCommands::help));
        root.then(literal("menu").executes(c -> menu(c.getSource())));
        root.then(literal("dialog").then(argument("bot", StringArgumentType.word()).suggests(BOTS).executes(c -> {
            Bot bot = one(c);
            ServerPlayer p = c.getSource().getPlayerOrException();
            if (PbxNet.hasMod(p)) PbxNet.open(p, "dialogue", bot.id.toString());
            else Dialogs.botDialogue(p, bot);
            return 1;
        })));

        // --- spawning ---
        root.then(literal("spawn")
                .executes(c -> spawn(c, "random", null, null, c.getSource().getPosition()))
                .then(argument("name", StringArgumentType.word()).suggests(NAMES_OR_RANDOM)
                        .executes(c -> spawn(c, str(c, "name"), null, null, c.getSource().getPosition()))
                        .then(argument("kit", StringArgumentType.word()).suggests(KITS)
                                .executes(c -> spawn(c, str(c, "name"), str(c, "kit"), null, c.getSource().getPosition()))
                                .then(argument("difficulty", StringArgumentType.word()).suggests(DIFFS)
                                        .executes(c -> spawn(c, str(c, "name"), str(c, "kit"), str(c, "difficulty"), c.getSource().getPosition()))))));
        root.then(literal("spawnat").then(argument("pos", Vec3Argument.vec3())
                .then(argument("name", StringArgumentType.word()).suggests(NAMES_OR_RANDOM)
                        .executes(c -> spawn(c, str(c, "name"), null, null, Vec3Argument.getVec3(c, "pos")))
                        .then(argument("kit", StringArgumentType.word()).suggests(KITS)
                                .executes(c -> spawn(c, str(c, "name"), str(c, "kit"), null, Vec3Argument.getVec3(c, "pos")))))));
        root.then(massSettings());
        root.then(literal("mass").then(argument("count", IntegerArgumentType.integer(1, 1000))
                .executes(c -> mass(c, null, 8, null))
                .then(argument("kit", StringArgumentType.word()).suggests(KITS)
                        .executes(c -> mass(c, str(c, "kit"), 8, null))
                        .then(argument("radius", IntegerArgumentType.integer(1, 64))
                                .executes(c -> mass(c, str(c, "kit"), IntegerArgumentType.getInteger(c, "radius"), null))
                                .then(argument("team", StringArgumentType.word())
                                        .executes(c -> mass(c, str(c, "kit"), IntegerArgumentType.getInteger(c, "radius"), str(c, "team"))))))));
        root.then(literal("despawn").then(sel().executes(c -> {
            List<Bot> bots = select(c);
            bots.forEach(b -> PbxMod.bots().despawn(b, true));
            return ok(c, "Despawned " + bots.size() + " bot(s).");
        })));
        root.then(literal("clear").executes(c -> {
            int n = PbxMod.bots().count();
            for (Bot b : new ArrayList<>(PbxMod.bots().all())) PbxMod.bots().despawn(b, true);
            return ok(c, "Removed " + n + " bot(s).");
        }));
        root.then(literal("list").executes(PbxCommands::list));
        root.then(literal("info").then(argument("bot", StringArgumentType.word()).suggests(BOTS).executes(PbxCommands::info)));
        root.then(literal("respawn-now").then(sel().executes(c -> {
            List<Bot> bots = select(c);
            bots.forEach(b -> PbxMod.bots().respawn(b));
            return ok(c, "Respawned " + bots.size() + " bot(s).");
        })));

        // --- behaviour ---
        root.then(literal("mode").then(sel().then(argument("mode", StringArgumentType.word()).suggests(MODES).executes(c -> {
            Mode m = Mode.parse(str(c, "mode"), null);
            if (m == null) return fail(c, "Unknown mode.");
            List<Bot> bots = select(c);
            bots.forEach(b -> b.mode = m);
            return ok(c, bots.size() + " bot(s) now " + m.label + ".");
        }))));
        root.then(literal("difficulty").then(sel().then(argument("difficulty", StringArgumentType.word()).suggests(DIFFS).executes(c -> {
            Difficulty df = Difficulty.parse(str(c, "difficulty"), null);
            if (df == null) return fail(c, "Unknown difficulty.");
            List<Bot> bots = select(c);
            bots.forEach(b -> b.difficulty = df);
            return ok(c, bots.size() + " bot(s) now " + df.label + ".");
        }))));
        root.then(literal("style").then(sel().then(argument("style", StringArgumentType.word()).suggests(STYLES)
                .executes(c -> style(c, null))
                .then(argument("on", BoolArgumentType.bool()).executes(c -> style(c, BoolArgumentType.getBool(c, "on")))))));
        root.then(literal("range").then(sel().then(argument("blocks", DoubleArgumentType.doubleArg(1.0, 6.0)).executes(c -> {
            double r = DoubleArgumentType.getDouble(c, "blocks");
            List<Bot> bots = select(c);
            bots.forEach(b -> b.attackRange = r);
            return ok(c, "Attack range set to " + r + " for " + bots.size() + " bot(s).");
        }))));
        root.then(flag("respawn", (b, v) -> b.respawn = v));
        root.then(flag("freeze", (b, v) -> {
            b.frozen = v;
            if (b.alive()) b.entity().setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
        }));
        root.then(flag("glow", (b, v) -> {
            if (b.alive()) b.entity().setGlowingTag(v);
        }));
        root.then(literal("pause").executes(c -> {
            PbxMod.bots().setAiPaused(true);
            return ok(c, "All bot AI paused. /pbx resume to continue.");
        }));
        root.then(literal("resume").executes(c -> {
            PbxMod.bots().setAiPaused(false);
            return ok(c, "Bot AI resumed.");
        }));
        root.then(literal("heal").then(sel().executes(c -> {
            List<Bot> bots = select(c);
            for (Bot b : bots) {
                if (!b.alive()) continue;
                var e = b.entity();
                e.setHealth(e.getMaxHealth());
                e.getFoodData().setFoodLevel(20);
                e.getFoodData().setSaturation(10f);
                e.clearFire();
            }
            return ok(c, "Healed " + bots.size() + " bot(s).");
        })));
        root.then(literal("regear").then(sel().executes(c -> {
            List<Bot> bots = select(c);
            for (Bot b : bots) if (b.alive()) b.kit = PbxMod.kits().apply(b.entity(), b.kit);
            return ok(c, "Re-geared " + bots.size() + " bot(s).");
        })));
        root.then(literal("kill").then(sel().executes(c -> {
            List<Bot> bots = select(c);
            for (Bot b : bots) if (b.alive()) b.entity().kill((net.minecraft.server.level.ServerLevel) b.entity().level());
            return ok(c, "Killed " + bots.size() + " bot(s).");
        })));
        root.then(literal("say").then(argument("bot", StringArgumentType.word()).suggests(BOTS)
                .then(argument("message", StringArgumentType.greedyString()).executes(c -> {
                    Bot b = one(c);
                    c.getSource().getServer().getPlayerList().broadcastSystemMessage(
                            Component.literal("<" + b.name + "> " + str(c, "message")), false);
                    return 1;
                }))));
        root.then(literal("top").executes(PbxCommands::top));
        root.then(literal("perf").executes(PbxCommands::perf));
        root.then(literal("summary").executes(PbxCommands::summary));
        root.then(flag("persist", (b, v) -> b.persistent = v));
        root.then(flag("chatter", (b, v) -> b.chatter = v));
        root.then(flag("regear", (b, v) -> b.regearOnRespawn = v));
        root.then(flag("roam", (b, v) -> {
            if (v) b.styles.add(Style.ROAM);
            else b.styles.remove(Style.ROAM);
        }));
        root.then(flag("teamwork", (b, v) -> {
            if (v) b.styles.add(Style.TEAMWORK);
            else b.styles.remove(Style.TEAMWORK);
        }));
        root.then(literal("home").then(sel().executes(c -> {
            List<Bot> bots = select(c);
            Vec3 at = c.getSource().getPosition();
            bots.forEach(b -> b.home = at);
            PbxMod.bots().save();
            return ok(c, bots.size() + " bot(s) now roam around here.");
        })));
        root.then(literal("squads").executes(PbxCommands::squads));
        root.then(literal("strategy").then(argument("team", StringArgumentType.word()).suggests(TEAMS)
                .then(argument("strategy", StringArgumentType.word()).suggests((x, b) -> SharedSuggestionProvider.suggest(
                                List.of("auto", "focus", "pincer", "peel", "regroup", "spread"), b))
                        .executes(c -> {
                            String name = str(c, "strategy").toUpperCase(Locale.ROOT);
                            org.altarsmp.pbx.ai.team.Squads.Strategy s;
                            try {
                                s = org.altarsmp.pbx.ai.team.Squads.Strategy.valueOf(name);
                            } catch (IllegalArgumentException e) {
                                return fail(c, "Strategies: auto, focus, pincer, peel, regroup, spread.");
                            }
                            org.altarsmp.pbx.ai.team.Squads.force(str(c, "team"), s);
                            return ok(c, "Team " + str(c, "team") + " strategy: " + name.toLowerCase(Locale.ROOT)
                                    + (s == org.altarsmp.pbx.ai.team.Squads.Strategy.AUTO ? " (chosen per fight)" : " (forced)"));
                        }))));

        // --- kits ---
        LiteralArgumentBuilder<CommandSourceStack> kitRoot = literal("kit");
        PracticeCommands.kit(kitRoot);
        root.then(kitRoot
                .then(literal("apply").then(sel().then(argument("kit", StringArgumentType.word()).suggests(KITS).executes(c -> {
                    String kit = str(c, "kit").toLowerCase(Locale.ROOT);
                    if (!PbxMod.kits().exists(kit)) return fail(c, "No kit called " + kit + ".");
                    List<Bot> bots = select(c);
                    for (Bot b : bots) {
                        b.kit = kit;
                        if (b.alive()) b.kit = PbxMod.kits().apply(b.entity(), kit);
                        org.altarsmp.pbx.bot.BotManager.suitStyle(b);
                    }
                    return ok(c, "Kit " + kit + " applied to " + bots.size() + " bot(s).");
                }))))
                .then(literal("save").then(argument("name", StringArgumentType.word()).executes(c -> {
                    try {
                        PbxMod.kits().save(str(c, "name"), c.getSource().getPlayerOrException());
                    } catch (Exception e) {
                        return fail(c, "Could not save: " + e.getMessage());
                    }
                    return ok(c, "Saved your inventory as kit " + str(c, "name").toLowerCase(Locale.ROOT) + ".");
                })))
                .then(literal("delete").then(argument("name", StringArgumentType.word()).suggests(KITS).executes(c ->
                        PbxMod.kits().delete(str(c, "name")) ? ok(c, "Deleted.") : fail(c, "Only saved kits can be deleted."))))
                .then(literal("list").executes(c -> ok(c, "Kits: " + String.join(", ", PbxMod.kits().names()))))
                .then(literal("menu").executes(c -> {
                    KitMenu.openList(c.getSource().getPlayerOrException(), 0);
                    return 1;
                }))
                .then(literal("preview").then(argument("kit", StringArgumentType.word()).suggests(KITS).executes(c -> {
                    String kit = kitArg(c);
                    if (kit == null) return fail(c, "No kit called " + str(c, "kit") + ".");
                    KitMenu.openPreview(c.getSource().getPlayerOrException(), kit);
                    return 1;
                })))
                .then(literal("edit").then(argument("kit", StringArgumentType.word()).suggests(KITS).executes(c -> {
                    String kit = str(c, "kit").toLowerCase(Locale.ROOT);
                    if (kit.equals("random")) return fail(c, "The random kit can't be edited.");
                    KitMenu.openEditor(c.getSource().getPlayerOrException(), kit);
                    return 1;
                })))
                .then(literal("give").then(argument("players", EntityArgument.players())
                        .then(argument("kit", StringArgumentType.word()).suggests(KITS).executes(c -> {
                            String kit = kitArg(c);
                            if (kit == null || kit.equals("random")) return fail(c, "No kit called " + str(c, "kit") + ".");
                            var players = EntityArgument.getPlayers(c, "players");
                            for (ServerPlayer p : players) {
                                Bot b = BotManager.of(p);
                                if (b != null) giveKit(List.of(b), kit);
                                else PbxMod.kits().give(p, kit);
                            }
                            return ok(c, "Gave kit " + kit + " to " + players.size() + " player(s).");
                        }))))
                .then(literal("near").then(argument("kit", StringArgumentType.word()).suggests(KITS)
                        .executes(c -> kitTo(c, "r.16"))
                        .then(argument("radius", IntegerArgumentType.integer(1, 512))
                                .executes(c -> kitTo(c, "r." + IntegerArgumentType.getInteger(c, "radius"))))))
                .then(literal("team").then(argument("team", StringArgumentType.word()).suggests(TEAMS)
                        .then(argument("kit", StringArgumentType.word()).suggests(KITS)
                                .executes(c -> kitTo(c, "team." + str(c, "team"))))))
                .then(literal("spread").then(argument("kit", StringArgumentType.word()).suggests(KITS)
                        .then(argument("percent", IntegerArgumentType.integer(1, 100))
                                .executes(c -> kitTo(c, "pct." + IntegerArgumentType.getInteger(c, "percent") + ".r.32"))
                                .then(argument("radius", IntegerArgumentType.integer(1, 512))
                                        .executes(c -> kitTo(c, "pct." + IntegerArgumentType.getInteger(c, "percent")
                                                + ".r." + IntegerArgumentType.getInteger(c, "radius")))))))
                .then(literal("rename").then(argument("kit", StringArgumentType.word()).suggests(KITS)
                        .then(argument("name", StringArgumentType.word()).executes(c -> {
                            try {
                                return PbxMod.kits().rename(str(c, "kit").toLowerCase(Locale.ROOT), str(c, "name").toLowerCase(Locale.ROOT))
                                        ? ok(c, "Renamed.") : fail(c, "Only saved kits can be renamed, and the new name must be free.");
                            } catch (Exception e) {
                                return fail(c, "Could not rename: " + e.getMessage());
                            }
                        }))))
                .then(literal("default").then(argument("kit", StringArgumentType.word()).suggests(KITS).executes(c -> {
                    String kit = kitArg(c);
                    if (kit == null) return fail(c, "No kit called " + str(c, "kit") + ".");
                    PbxMod.config().defaultKit = kit;
                    PbxMod.saveConfig();
                    return ok(c, "New bots now spawn with kit " + kit + ".");
                }))));
        root.then(literal("kits").executes(c -> {
            if (PbxNet.hasMod(c.getSource().getPlayerOrException())) {
                PbxNet.open(c.getSource().getPlayerOrException(), "kits", "");
                return 1;
            }
            KitMenu.openList(c.getSource().getPlayerOrException(), 0);
            return 1;
        }));

        // --- skins ---
        root.then(literal("skin").then(sel()
                .then(literal("random").executes(c -> skin(c, "random")))
                .then(literal("default").executes(c -> skin(c, "default")))
                .then(literal("name").then(argument("player", StringArgumentType.word()).executes(c -> skin(c, "name:" + str(c, "player")))))
                .then(literal("uuid").then(argument("uuid", StringArgumentType.word()).executes(c -> skin(c, "uuid:" + str(c, "uuid")))))));
        root.then(literal("skins").executes(c -> ok(c, PbxMod.skins().poolSize() + " random skins ready, "
                + PbxMod.skins().cachedCount() + " cached.")));

        // --- orders ---
        root.then(literal("order").then(sel()
                .then(literal("none").executes(c -> order(c, Order.Type.NONE, null, null, null)))
                .then(literal("follow").executes(c -> order(c, Order.Type.FOLLOW, c.getSource().getPlayerOrException(), null, null))
                        .then(argument("leader", EntityArgument.player()).executes(c ->
                                order(c, Order.Type.FOLLOW, EntityArgument.getPlayer(c, "leader"), null, null))))
                .then(literal("hold").executes(c -> order(c, Order.Type.HOLD, null, c.getSource().getPosition(), null))
                        .then(argument("pos", Vec3Argument.vec3()).executes(c -> order(c, Order.Type.HOLD, null, Vec3Argument.getVec3(c, "pos"), null))))
                .then(literal("march").then(argument("pos", Vec3Argument.vec3()).executes(c ->
                        order(c, Order.Type.MARCH, null, Vec3Argument.getVec3(c, "pos"), null))))
                .then(literal("patrol").then(argument("a", Vec3Argument.vec3()).then(argument("b", Vec3Argument.vec3()).executes(c ->
                        order(c, Order.Type.PATROL, null, Vec3Argument.getVec3(c, "a"), Vec3Argument.getVec3(c, "b"))))))
                .then(literal("attack").then(argument("target", EntityArgument.entity()).executes(c ->
                        order(c, Order.Type.ATTACK, EntityArgument.getEntity(c, "target"), null, null))))));
        root.then(literal("target").then(sel().then(argument("target", EntityArgument.entity()).executes(c ->
                order(c, Order.Type.ATTACK, EntityArgument.getEntity(c, "target"), null, null)))));
        root.then(literal("duel")
                .then(argument("bot", StringArgumentType.word()).suggests(SELECTORS).executes(c -> duel(c, c.getSource().getPlayerOrException()))
                        .then(argument("opponent", EntityArgument.player()).executes(c -> duel(c, EntityArgument.getPlayer(c, "opponent"))))));
        root.then(literal("guard").then(sel()
                .executes(c -> guard(c, BlockPos.containing(c.getSource().getPosition()), 12))
                .then(argument("pos", Vec3Argument.vec3()).executes(c -> guard(c, BlockPos.containing(Vec3Argument.getVec3(c, "pos")), 12))
                        .then(argument("radius", IntegerArgumentType.integer(2, 128)).executes(c ->
                                guard(c, BlockPos.containing(Vec3Argument.getVec3(c, "pos")), IntegerArgumentType.getInteger(c, "radius")))))));
        root.then(MissionCommands.mission());
        root.then(PracticeCommands.practice());
        root.then(PracticeCommands.battle());
        root.then(PracticeCommands.chat());
        root.then(PracticeCommands.client());
        root.then(PracticeCommands.formation());
        root.then(PracticeCommands.bodyguard());
        root.then(MissionCommands.subteam());
        root.then(MissionCommands.relation());
        root.then(MissionCommands.cleanup());
        root.then(literal("team")
                .executes(c -> MissionCommands.menu(c.getSource()))
                .then(literal("menu").executes(c -> MissionCommands.menu(c.getSource())))
                .then(MissionCommands.stance("ally", org.altarsmp.pbx.bot.Relations.Stance.ALLY))
                .then(MissionCommands.stance("hostile", org.altarsmp.pbx.bot.Relations.Stance.HOSTILE))
                .then(MissionCommands.stance("neutral", org.altarsmp.pbx.bot.Relations.Stance.NEUTRAL))
                .then(literal("leave").then(sel().executes(c -> {
                    List<Bot> bots = select(c);
                    bots.forEach(b -> PbxMod.teams().leave(b));
                    return ok(c, bots.size() + " bot(s) left their team.");
                })))
                .then(literal("join").then(sel().then(argument("team", StringArgumentType.word()).executes(c -> team(c, null))
                        .then(argument("colour", StringArgumentType.word()).suggests((x, b) ->
                                        SharedSuggestionProvider.suggest(Arrays.stream(net.minecraft.world.scores.TeamColor.values())
                                                .map(net.minecraft.world.scores.TeamColor::getSerializedName), b))
                                .executes(c -> team(c, net.minecraft.world.scores.TeamColor.byName(str(c, "colour").toLowerCase(java.util.Locale.ROOT)))))))));

        // Companions: an owner is never targeted (unless they start the fight) and is defended.
        root.then(literal("owner").then(sel()
                .then(literal("none").executes(c -> {
                    List<Bot> bots = select(c);
                    bots.forEach(b -> b.owner = null);
                    PbxMod.bots().save();
                    return ok(c, bots.size() + " bot(s) now have no owner and will fight anyone their mode allows.");
                }))
                .then(argument("player", EntityArgument.player()).executes(c -> {
                    List<Bot> bots = select(c);
                    ServerPlayer owner = EntityArgument.getPlayer(c, "player");
                    bots.forEach(b -> b.owner = owner.getUUID());
                    PbxMod.bots().save();
                    return ok(c, bots.size() + " bot(s) now belong to " + owner.getGameProfile().name() + ".");
                }))));

        // --- movement ---
        root.then(literal("tp").then(argument("bot", StringArgumentType.word()).suggests(BOTS).executes(c -> {
            Bot b = one(c);
            if (!b.alive()) return fail(c, b.name + " is not spawned.");
            ServerPlayer p = c.getSource().getPlayerOrException();
            p.teleportTo((ServerLevel) b.entity().level(), b.entity().getX(), b.entity().getY(), b.entity().getZ(),
                    java.util.Set.of(), p.getYRot(), p.getXRot(), true);
            return 1;
        })));
        root.then(literal("bring").then(sel().executes(c -> {
            List<Bot> bots = select(c);
            Vec3 at = c.getSource().getPosition();
            for (Bot b : bots) {
                if (!b.alive()) continue;
                b.entity().teleportTo(c.getSource().getLevel(), at.x, at.y, at.z, java.util.Set.of(), b.entity().getYRot(), 0f, true);
                b.home = at;
                b.dimension = c.getSource().getLevel().dimension();
            }
            return ok(c, "Brought " + bots.size() + " bot(s).");
        })));

        // --- admin ---
        root.then(literal("baton").executes(c -> {
            ServerPlayer p = c.getSource().getPlayerOrException();
            p.getInventory().add(new ItemStack(PbxItems.BATON));
            return ok(c, "Here is a Commander's Baton. Right-click a bot to talk to it, sneak-right-click a block to send selected bots there.");
        }));
        root.then(literal("config")
                .then(literal("list").executes(c -> ok(c, PbxNet.snapshot(c.getSource().getPlayer() == null ? null : c.getSource().getPlayer()).get("config").toString())))
                .then(argument("key", StringArgumentType.word()).suggests((x, b) -> SharedSuggestionProvider.suggest(List.of(
                                "joinMessages", "quitMessages", "botFallDamage", "botsFightBots", "botsFightPlayers", "botsFightMobs",
                                "ignoreCreative", "followTeleport", "dropsOnDeath", "randomSkins", "onlineSkinLookups",
                                "randomBotsUseSkinOwnerName", "harvestJoinedSkins", "chatter", "showHudInfo", "botsBreakBlocks", "botsLifeSkills",
                                "botsRoam", "roamRadius", "botsTeamwork", "farThinkDistance", "pathSearchesPerTick", "dormantDistance",
                                "relentless", "pursuitRange", "sightRange", "maxMeleeAttackers", "retreatHealth", "packTactics",
                                "clientLogos", "clientLogoChance", "autoPerformance", "botsWakeMobs", "botDropSeconds", "fakePing", "autoRestock", "missionCallouts",
                                "maxBots", "respawnSeconds", "botViewDistance", "skinPoolTarget", "defaultKit", "defaultDifficulty", "defaultMode"), b))
                        .then(argument("value", StringArgumentType.word()).executes(PbxCommands::config))));
        root.then(literal("performance").then(argument("preset", StringArgumentType.word())
                .suggests((x, b) -> SharedSuggestionProvider.suggest(List.of("quality", "balanced", "max"), b)).executes(c -> {
                    var cfg = PbxMod.config();
                    String v = str(c, "preset").toLowerCase(Locale.ROOT);
                    int[] n = switch (v) {
                        case "quality" -> new int[]{160, 96, 12, 6, 200};
                        case "balanced" -> new int[]{96, 64, 6, 4, 90};
                        case "max" -> new int[]{40, 28, 3, 2, 30};
                        default -> null;
                    };
                    if (n == null) return fail(c, "Presets: quality, balanced, max.");
                    cfg.farThinkDistance = n[0];
                    cfg.dormantDistance = n[1];
                    cfg.pathSearchesPerTick = n[2];
                    cfg.botViewDistance = n[3];
                    cfg.botDropSeconds = n[4];
                    cfg.autoPerformance = true;
                    cfg.botsWakeMobs = v.equals("quality");
                    PbxMod.saveConfig();
                    return ok(c, "Performance: " + v + ". Automatic easing stays on; view distance counts for bots spawned from now on.");
                })));
        root.then(literal("reload").executes(c -> {
            PbxMod.reloadConfig();
            PbxMod.kits().load();
            return ok(c, "Config and kits reloaded.");
        }));
        root.then(literal("save").executes(c -> {
            PbxMod.bots().save();
            PbxMod.skins().save();
            return ok(c, "Saved.");
        }));

        d.register(root);
        d.register(literal("pvpbots").requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS)).redirect(d.getRoot().getChild("pbx")));
    }

    // --- helpers ------------------------------------------------------------------

    static RequiredArgumentBuilder<CommandSourceStack, String> sel() {
        return argument("sel", StringArgumentType.word()).suggests(SELECTORS);
    }

    private interface Setter {
        void set(Bot b, boolean v);
    }

    private static LiteralArgumentBuilder<CommandSourceStack> flag(String name, Setter setter) {
        return literal(name).then(sel().then(argument("on", BoolArgumentType.bool()).executes(c -> {
            boolean v = BoolArgumentType.getBool(c, "on");
            List<Bot> bots = select(c);
            bots.forEach(b -> setter.set(b, v));
            return ok(c, name + " " + (v ? "on" : "off") + " for " + bots.size() + " bot(s).");
        })));
    }

    private static String str(CommandContext<CommandSourceStack> c, String n) {
        return StringArgumentType.getString(c, n);
    }

    private static MutableComponent prefix() {
        return Component.literal("[PBX] ").withStyle(ChatFormatting.GOLD);
    }

    private static final SuggestionProvider<CommandSourceStack> TEAMS = (ctx, b) ->
            SharedSuggestionProvider.suggest(PbxMod.bots().all().stream().map(x -> x.team).filter(t -> !t.isEmpty()).distinct(), b);

    private static String kitArg(CommandContext<CommandSourceStack> c) {
        String kit = str(c, "kit").toLowerCase(Locale.ROOT);
        return PbxMod.kits().exists(kit) ? kit : null;
    }

    private static int kitTo(CommandContext<CommandSourceStack> c, String selector) {
        String kit = kitArg(c);
        if (kit == null) return fail(c, "No kit called " + str(c, "kit") + ".");
        List<Bot> bots = resolve(c.getSource(), selector);
        if (bots.isEmpty()) return fail(c, "No bots matched (" + selector + ").");
        giveKit(bots, kit);
        return ok(c, "Kit " + kit + " given to " + bots.size() + " bot(s).");
    }

    /** Re-gears bots with a kit (and remembers it for respawns). */
    public static void giveKit(List<Bot> bots, String kit) {
        for (Bot b : bots) {
            b.kit = kit;
            if (b.alive()) b.kit = PbxMod.kits().apply(b.entity(), kit);
            org.altarsmp.pbx.bot.BotManager.suitStyle(b);
        }
    }

    static int ok(CommandContext<CommandSourceStack> c, String msg) {
        c.getSource().sendSuccess(() -> prefix().append(Component.literal(msg).withStyle(ChatFormatting.GRAY)), false);
        return 1;
    }

    static int fail(CommandContext<CommandSourceStack> c, String msg) {
        c.getSource().sendFailure(prefix().append(Component.literal(msg)));
        return 0;
    }

    private static Bot one(CommandContext<CommandSourceStack> c) {
        String raw = str(c, "bot");
        List<Bot> list = resolve(c.getSource(), raw);
        if (list.isEmpty()) throw new IllegalArgumentException("No bot matches " + raw);
        return list.get(0);
    }

    static List<Bot> select(CommandContext<CommandSourceStack> c) {
        List<Bot> list = resolve(c.getSource(), str(c, "sel"));
        if (list.isEmpty()) throw new IllegalArgumentException("No bots match " + str(c, "sel"));
        return list;
    }

    public static List<Bot> resolve(CommandSourceStack src, String raw) {
        List<Bot> out = new ArrayList<>();
        String s = raw.toLowerCase(Locale.ROOT).replace(':', '.');
        var all = PbxMod.bots().all();
        Vec3 pos = src.getPosition();
        if (s.equals("all")) return new ArrayList<>(all);
        if (s.equals("mass")) {
            for (Bot b : all) if (b.massSpawned) out.add(b);
            return out;
        }
        if (s.equals("near")) {
            Bot best = null;
            double bd = Double.MAX_VALUE;
            for (Bot b : all) {
                if (!b.alive() || b.entity().level() != src.getLevel()) continue;
                double d = b.entity().position().distanceToSqr(pos);
                if (d < bd) {
                    bd = d;
                    best = b;
                }
            }
            if (best != null) out.add(best);
            return out;
        }
        if (s.equals("look")) {
            Entity e = src.getEntity();
            if (e != null) {
                Vec3 eye = e.getEyePosition();
                Vec3 look = e.getViewVector(1f);
                Bot best = null;
                double bestDot = 0.97;
                for (Bot b : all) {
                    if (!b.alive() || b.entity().level() != e.level()) continue;
                    Vec3 to = b.entity().getBoundingBox().getCenter().subtract(eye);
                    double dist = to.length();
                    if (dist > 64) continue;
                    double dot = to.normalize().dot(look);
                    if (dot > bestDot) {
                        bestDot = dot;
                        best = b;
                    }
                }
                if (best != null) out.add(best);
            }
            return out;
        }
        // pct.<percent>[.<inner selector>] - a random share of the matching bots, e.g. pct.50.r.32 or pct.25.team.red
        if (s.startsWith("pct.")) {
            String rest = s.substring(4);
            int dot = rest.indexOf('.');
            String num = dot < 0 ? rest : rest.substring(0, dot);
            String inner = dot < 0 ? "all" : rest.substring(dot + 1);
            try {
                double pct = Math.max(0, Math.min(100, Double.parseDouble(num)));
                List<Bot> pool = resolve(src, inner);
                java.util.Collections.shuffle(pool);
                int n = pool.isEmpty() || pct <= 0 ? 0 : Math.max(1, (int) Math.round(pool.size() * pct / 100.0));
                return new ArrayList<>(pool.subList(0, Math.min(n, pool.size())));
            } catch (NumberFormatException ignored) {
                return out;
            }
        }
        if (s.startsWith("team.")) {
            String t = s.substring(5);
            for (Bot b : all) if (b.team.equalsIgnoreCase(t)) out.add(b);
            return out;
        }
        if (s.startsWith("kit.")) {
            String k = s.substring(4);
            for (Bot b : all) if (b.kit.equalsIgnoreCase(k)) out.add(b);
            return out;
        }
        if (s.startsWith("mode.")) {
            Mode m = Mode.parse(s.substring(5), null);
            for (Bot b : all) if (b.mode == m) out.add(b);
            return out;
        }
        if (s.startsWith("r.")) {
            try {
                double r = Double.parseDouble(s.substring(2));
                for (Bot b : all) {
                    if (b.alive() && b.entity().level() == src.getLevel() && b.entity().position().distanceTo(pos) <= r) out.add(b);
                }
            } catch (NumberFormatException ignored) {
            }
            return out;
        }
        for (String part : raw.split("\\+")) {
            Bot b = PbxMod.bots().byName(part);
            if (b != null) out.add(b);
        }
        return out;
    }

    // --- actions ----------------------------------------------------------------------

    private static int help(CommandContext<CommandSourceStack> c) {
        String[] lines = {
                "/pbx menu - open the control center (dialog menu without the mod)",
                "/pbx spawn [name|random] [kit] [difficulty]  /pbx mass <n> [kit] [radius] [team]",
                "/pbx despawn <sel>  /pbx clear  /pbx list  /pbx info <bot>",
                "/pbx mass team set <team>|clear  /pbx mass mode|kit|difficulty <value>  /pbx mass despawn <true|false>",
                "/pbx mass lifetime <minutes>  /pbx mass settings  /pbx mass clear - selector 'mass' = every mass bot",
                "/pbx freeze|glow <sel> <true|false>  /pbx heal|regear|kill <sel>  /pbx pause  /pbx resume",
                "/pbx say <bot> <message>  /pbx top  /pbx perf  /pbx summary",
                "/pbx mode|difficulty <sel> <value>   /pbx style <sel> <style> [true|false]",
                "/pbx kit apply <sel> <kit>  /pbx kit save <name>  /pbx kit list",
                "/pbx kits - kit menu   /pbx kit give <players> <kit>   /pbx kit near <kit> [radius]",
                "/pbx kit team <team> <kit>   /pbx kit spread <kit> <percent> [radius]   /pbx kit preview|edit|rename|default",
                "/e - quick item commands (enchant, trim, rename, repair, copy gear to bots)",
                "/pbx skin <sel> random|default|name <player>|uuid <uuid>",
                "/pbx order <sel> follow|hold|march|patrol|attack|none ...  /pbx target <sel> <entity>",
                "/pbx duel <bot> [player]  /pbx guard <sel> [pos] [radius]  /pbx team join <sel> <team> [colour]",
                "/pbx owner <sel> <player>|none - companions never target their owner (until hit by them)",
                "/pbx respawn|persist|chatter|regear|roam|teamwork <sel> <true|false>  /pbx range <sel> <blocks>",
                "/pbx team - team menu (teams, missions, sub-teams)   /pbx mission area pos1|pos2|create <name>|show|list|delete",
                "/pbx mission assign <area> <team> [type] [travel]  /pbx mission start|stop|type|travel <area> ...  /pbx mission recall <team>",
                "/pbx subteam list [team] | split <team> <n> | leader <bot> | replan",
                "/pbx team ally|hostile|neutral <teamA> <teamB>   /pbx relation list [team]   /pbx cleanup [team <t>]",
                "/pbx home <sel> - roam around here   /pbx squads   /pbx strategy <team> auto|focus|pincer|peel|regroup|spread",
                "/pbx tp <bot>  /pbx bring <sel>  /pbx baton  /pbx config <key> <value>  /pbx reload",
                "Selectors: name, all, near, look, team.<t>, kit.<k>, mode.<m>, r.<blocks>, pct.<n>.<sel>, a+b+c"};
        c.getSource().sendSuccess(() -> prefix().append(Component.literal("PVPBOTSX commands").withStyle(ChatFormatting.YELLOW)), false);
        for (String l : lines) c.getSource().sendSuccess(() -> Component.literal(" " + l).withStyle(ChatFormatting.GRAY), false);
        return 1;
    }

    public static int menu(CommandSourceStack src) {
        ServerPlayer p = src.getPlayer();
        if (p == null) return 0;
        if (PbxNet.hasMod(p)) PbxNet.open(p, "control", "");
        else Dialogs.controlPanel(p);
        return 1;
    }

    private static int spawn(CommandContext<CommandSourceStack> c, String name, String kit, String diff, Vec3 at) {
        CommandSourceStack src = c.getSource();
        if (kit != null && !PbxMod.kits().exists(kit.toLowerCase(Locale.ROOT))) return fail(c, "No kit called " + kit + ".");
        BotManager.SpawnRequest r = new BotManager.SpawnRequest();
        r.name = name;
        r.level = src.getLevel();
        r.pos = at;
        r.yaw = src.getRotation().y;
        r.kit = kit == null ? null : kit.toLowerCase(Locale.ROOT);
        r.difficulty = diff == null ? null : Difficulty.parse(diff, null);
        r.owner = null;   // command bots are free agents; /pbx owner makes a companion
        try {
            Bot b = PbxMod.bots().spawn(r);
            return ok(c, "Spawned " + b.name + " (" + b.kit + ", " + b.difficulty.label + ").");
        } catch (Exception e) {
            return fail(c, e.getMessage());
        }
    }

    private static int mass(CommandContext<CommandSourceStack> c, String kit, int radius, String team) {
        int room = PbxMod.config().maxBots - PbxMod.bots().count() - PbxMod.bots().queued();
        if (room <= 0) return fail(c, "Bot limit reached (" + PbxMod.config().maxBots + "). Raise it with /pbx config maxBots <number>.");
        int count = Math.min(room, IntegerArgumentType.getInteger(c, "count"));
        CommandSourceStack src = c.getSource();
        Vec3 base = src.getPosition();
        int made = 0;
        for (int i = 0; i < count; i++) {
            double angle = ThreadLocalRandom.current().nextDouble(Math.PI * 2);
            double dist = ThreadLocalRandom.current().nextDouble(1, radius);
            double x = base.x + Math.cos(angle) * dist, z = base.z + Math.sin(angle) * dist;
            int y = src.getLevel().getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, (int) Math.floor(x), (int) Math.floor(z));
            BotManager.SpawnRequest r = new BotManager.SpawnRequest();
            r.name = "random";
            r.level = src.getLevel();
            r.pos = new Vec3(x, y, z);
            r.yaw = ThreadLocalRandom.current().nextFloat() * 360f;
            r.kit = kit == null ? null : kit.toLowerCase(Locale.ROOT);
            var cfg = PbxMod.config();
            if (team == null && !cfg.massTeam.isBlank()) team = cfg.massTeam;
            if (r.kit == null && !cfg.massKit.isBlank()) r.kit = cfg.massKit.toLowerCase(Locale.ROOT);
            if (!cfg.massDifficulty.isBlank()) r.difficulty = Difficulty.parse(cfg.massDifficulty, null);
            r.mode = Mode.parse(cfg.massMode, Mode.NEUTRAL);
            r.team = team == null ? "" : team;
            r.owner = null;
            made++;
            PbxMod.bots().queueSpawn(() -> {
                Bot b = PbxMod.bots().spawn(r);
                b.massSpawned = true;
                b.persistent = false;
                b.respawn = !cfg.massDespawnOnDeath;
                if (cfg.massLifetimeMinutes > 0) {
                    b.despawnAtTick = src.getServer().getTickCount() + cfg.massLifetimeMinutes * 1200L
                            + ThreadLocalRandom.current().nextInt(200);
                }
            });
        }
        var cfg = PbxMod.config();
        return ok(c, "Spawning " + made + " " + Mode.parse(cfg.massMode, Mode.NEUTRAL).label.toLowerCase(Locale.ROOT) + " bot(s)"
                + (team == null || team.isEmpty() ? "" : " on team " + team)
                + (cfg.massDespawnOnDeath ? ", despawning on death" : "")
                + (cfg.massLifetimeMinutes > 0 ? ", lifetime " + cfg.massLifetimeMinutes + " min" : "") + ".");
    }

    /** /pbx mass team|mode|despawn|lifetime|kit|difficulty|settings|clear - defaults for every mass spawn. */
    private static LiteralArgumentBuilder<CommandSourceStack> massSettings() {
        var cfg = PbxMod.config();
        return literal("mass")
                .then(literal("settings").executes(PbxCommands::massShow))
                .then(literal("team")
                        .then(literal("set").then(argument("team", StringArgumentType.word()).suggests(TEAMS)
                                .executes(c -> massSet(c, () -> PbxMod.config().massTeam = str(c, "team")))))
                        .then(literal("clear").executes(c -> massSet(c, () -> PbxMod.config().massTeam = ""))))
                .then(literal("mode").then(argument("mode", StringArgumentType.word()).suggests(MODES)
                        .executes(c -> {
                            Mode m = Mode.parse(str(c, "mode"), null);
                            if (m == null) return fail(c, "Unknown mode.");
                            return massSet(c, () -> PbxMod.config().massMode = m.name());
                        })))
                .then(literal("despawn").then(argument("on", BoolArgumentType.bool())
                        .executes(c -> massSet(c, () -> PbxMod.config().massDespawnOnDeath = BoolArgumentType.getBool(c, "on")))))
                .then(literal("lifetime").then(argument("minutes", IntegerArgumentType.integer(0, 1440))
                        .executes(c -> massSet(c, () -> PbxMod.config().massLifetimeMinutes = IntegerArgumentType.getInteger(c, "minutes")))))
                .then(literal("kit")
                        .then(literal("default").executes(c -> massSet(c, () -> PbxMod.config().massKit = "")))
                        .then(argument("kit", StringArgumentType.word()).suggests(KITS)
                                .executes(c -> massSet(c, () -> PbxMod.config().massKit = str(c, "kit")))))
                .then(literal("difficulty")
                        .then(literal("default").executes(c -> massSet(c, () -> PbxMod.config().massDifficulty = "")))
                        .then(argument("difficulty", StringArgumentType.word()).suggests(DIFFS)
                                .executes(c -> massSet(c, () -> PbxMod.config().massDifficulty = str(c, "difficulty")))))
                .then(literal("clear").executes(c -> {
                    int n = 0;
                    PbxMod.bots().cancelSpawns();
                    for (Bot b : new ArrayList<>(PbxMod.bots().all())) {
                        if (!b.massSpawned) continue;
                        PbxMod.bots().despawn(b, true);
                        n++;
                    }
                    return ok(c, "Despawned " + n + " mass-spawned bot(s).");
                }));
    }

    private static int massShow(CommandContext<CommandSourceStack> c) {
        var cfg = PbxMod.config();
        return ok(c, "Mass spawn: mode " + cfg.massMode.toLowerCase(Locale.ROOT)
                + ", team " + (cfg.massTeam.isBlank() ? "none" : cfg.massTeam)
                + ", kit " + (cfg.massKit.isBlank() ? "default" : cfg.massKit)
                + ", difficulty " + (cfg.massDifficulty.isBlank() ? "default" : cfg.massDifficulty.toLowerCase(Locale.ROOT))
                + ", despawn on death " + (cfg.massDespawnOnDeath ? "on" : "off")
                + ", lifetime " + (cfg.massLifetimeMinutes > 0 ? cfg.massLifetimeMinutes + " min" : "none") + ".");
    }

    private static int massSet(CommandContext<CommandSourceStack> c, Runnable change) {
        change.run();
        PbxMod.saveConfig();
        return massShow(c);
    }

    private static int top(CommandContext<CommandSourceStack> c) {
        List<Bot> sorted = new ArrayList<>(PbxMod.bots().all());
        sorted.sort((a, b) -> b.stats.kills != a.stats.kills ? Integer.compare(b.stats.kills, a.stats.kills)
                : Integer.compare(a.stats.deaths, b.stats.deaths));
        ok(c, "Top bots by kills:");
        for (int i = 0; i < Math.min(10, sorted.size()); i++) {
            Bot b = sorted.get(i);
            String line = String.format(" %d. %s  %d kills / %d deaths  best streak %d  best smash %.1f",
                    i + 1, b.name, b.stats.kills, b.stats.deaths, b.stats.bestStreak, b.stats.bestSmash);
            c.getSource().sendSuccess(() -> Component.literal(line).withStyle(ChatFormatting.GRAY), false);
        }
        return 1;
    }

    private static int perf(CommandContext<CommandSourceStack> c) {
        var server = c.getSource().getServer();
        int alive = 0, dormant = 0, fighting = 0;
        for (Bot b : PbxMod.bots().all()) {
            if (!b.alive()) continue;
            alive++;
            if (b.brain().dormant()) dormant++;
            if (b.brain().target() != null) fighting++;
        }
        double mspt = server.getAverageTickTimeNanos() / 1.0e6;
        return ok(c, String.format("%d bots (%d alive, %d fighting, %d dormant). Bot AI %.2f ms/tick, server %.1f ms/tick (%.1f TPS), %d path searches last tick.%s",
                PbxMod.bots().count(), alive, fighting, dormant, org.altarsmp.pbx.ai.Budget.brainMs(), mspt,
                Math.min(20.0, 1000.0 / Math.max(1e-3, mspt)), org.altarsmp.pbx.ai.Budget.searchesLastTick(),
                PbxMod.bots().aiPaused() ? " AI PAUSED." : ""));
    }

    private static int summary(CommandContext<CommandSourceStack> c) {
        java.util.Map<String, Integer> teams = new java.util.TreeMap<>(), modes = new java.util.TreeMap<>();
        for (Bot b : PbxMod.bots().all()) {
            teams.merge(b.team.isEmpty() ? "(none)" : b.team, 1, Integer::sum);
            modes.merge(b.mode.label, 1, Integer::sum);
        }
        ok(c, PbxMod.bots().count() + " bot(s). Teams: " + teams + "  Modes: " + modes);
        return 1;
    }

    private static int list(CommandContext<CommandSourceStack> c) {
        ok(c, PbxMod.bots().count() + " bot(s):");
        for (Bot b : PbxMod.bots().all()) {
            String hp = b.alive() ? String.format("%.0f/%.0f", b.entity().getHealth(), b.entity().getMaxHealth()) : "dead";
            String line = String.format(" %s  %s  %s  %s  %s  K/D %d/%d  %s", b.name, hp, b.kit, b.difficulty.label,
                    b.mode.label, b.stats.kills, b.stats.deaths, b.brain().state().name().toLowerCase(Locale.ROOT));
            c.getSource().sendSuccess(() -> Component.literal(line).withStyle(ChatFormatting.GRAY), false);
        }
        return 1;
    }

    private static int squads(CommandContext<CommandSourceStack> c) {
        var all = org.altarsmp.pbx.ai.team.Squads.all();
        if (all.isEmpty()) return ok(c, "No squads - put bots on a team (/pbx team join) or give them an owner.");
        for (var s : all) {
            String forced = s.key.startsWith("t:") ? org.altarsmp.pbx.ai.team.Squads.forcedFor(s.label).name().toLowerCase(Locale.ROOT) : "auto";
            String line = s.label + ": " + s.members.size() + " bots, " + s.strategy.name().toLowerCase(Locale.ROOT)
                    + (s.focus != null && !s.focusName.isEmpty() ? " on " + s.focusName : "")
                    + (s.enemies > 0 ? ", " + s.enemies + " enemies" : "")
                    + (s.leader != null ? ", leader " + s.leader.name : "")
                    + (forced.equals("auto") ? "" : " [forced " + forced + "]");
            c.getSource().sendSuccess(() -> Component.literal(line).withStyle(ChatFormatting.GRAY), false);
        }
        return 1;
    }

    private static int info(CommandContext<CommandSourceStack> c) {
        Bot b = one(c);
        List<String> on = new ArrayList<>();
        b.styles.forEach(s -> on.add(s.key()));
        String[] lines = {
                b.name + " - " + b.mode.label + ", " + b.difficulty.label + ", kit " + b.kit + (b.team.isEmpty() ? "" : ", team " + b.team),
                "State " + b.brain().state() + (b.brain().target() == null ? "" : " vs " + b.brain().target().getName().getString())
                        + " | order " + b.order.describe() + " | skin " + b.skin
                        + (b.brain().activity().isEmpty() ? "" : " | " + b.brain().activity())
                        + (b.massSpawned ? " | mass" : "") + (b.frozen ? " | FROZEN" : "")
                        + (b.brain().squad().isEmpty() ? "" : " | " + b.brain().squad())
                        + (b.brain().shots() > 0 ? " | shots " + b.brain().shots() : ""),
                String.format("Kills %d  Deaths %d  Hits %d  Crits %d  Smashes %d  Best smash %.1f  Best streak %d",
                        b.stats.kills, b.stats.deaths, b.stats.hits, b.stats.crits, b.stats.smashes, b.stats.bestSmash, b.stats.bestStreak),
                "Styles: " + String.join(", ", on)};
        for (String l : lines) c.getSource().sendSuccess(() -> Component.literal(l).withStyle(ChatFormatting.GRAY), false);
        return 1;
    }

    private static int style(CommandContext<CommandSourceStack> c, Boolean value) {
        if (str(c, "style").equalsIgnoreCase("all") && value != null) {
            List<Bot> bots = select(c);
            for (Bot b : bots) for (Style s : Style.values()) {
                if (value) b.styles.add(s);
                else b.styles.remove(s);
            }
            return ok(c, "Every technique " + (value ? "on" : "off") + " for " + bots.size() + " bot(s).");
        }
        Style s = Style.parse(str(c, "style"));
        if (s == null) return fail(c, "Unknown style.");
        List<Bot> bots = select(c);
        for (Bot b : bots) {
            boolean on = value == null ? !b.styles.contains(s) : value;
            if (on) b.styles.add(s);
            else b.styles.remove(s);
        }
        return ok(c, s.label + " " + (value == null ? "toggled" : value ? "on" : "off") + " for " + bots.size() + " bot(s).");
    }

    private static int skin(CommandContext<CommandSourceStack> c, String spec) {
        List<Bot> bots = select(c);
        CommandSourceStack src = c.getSource();
        for (Bot b : bots) {
            PbxMod.bots().changeSkin(b, spec, msg -> src.sendSuccess(() -> prefix().append(Component.literal(b.name + ": " + msg).withStyle(ChatFormatting.GRAY)), false));
        }
        return 1;
    }

    private static int order(CommandContext<CommandSourceStack> c, Order.Type type, Entity subject, Vec3 a, Vec3 b) {
        List<Bot> bots = select(c);
        for (Bot bot : bots) {
            Order o = bot.order;
            o.type = type;
            o.subject = subject == null ? null : subject.getUUID();
            if (a != null) {
                o.x = a.x; o.y = a.y; o.z = a.z;
            }
            if (b != null) {
                o.x2 = b.x; o.y2 = b.y; o.z2 = b.z;
            }
            if (type == Order.Type.ATTACK && subject != null) bot.brain().hunt(subject.getUUID(), 20 * 120);
        }
        return ok(c, bots.size() + " bot(s): " + type.name().toLowerCase(Locale.ROOT) + ".");
    }

    private static int duel(CommandContext<CommandSourceStack> c, ServerPlayer opponent) {
        List<Bot> bots = resolve(c.getSource(), str(c, "bot"));
        if (bots.isEmpty()) return fail(c, "No bot matches.");
        Bot b = bots.get(0);
        b.mode = Mode.DUELIST;
        b.duelOpponent = opponent.getUUID();
        if (b.alive()) {
            b.entity().setHealth(b.entity().getMaxHealth());
            b.kit = PbxMod.kits().apply(b.entity(), b.kit);
        }
        b.brain().hunt(opponent.getUUID(), 20 * 600);
        opponent.sendSystemMessage(prefix().append(Component.literal(b.name + " accepts your duel. Fight!").withStyle(ChatFormatting.RED)));
        return 1;
    }

    private static int guard(CommandContext<CommandSourceStack> c, BlockPos post, int radius) {
        List<Bot> bots = select(c);
        for (Bot b : bots) {
            b.mode = Mode.GUARD;
            b.guardPost = post;
            b.guardRadius = radius;
            b.order.type = Order.Type.NONE;
        }
        return ok(c, bots.size() + " bot(s) guarding " + post.toShortString() + " (radius " + radius + ").");
    }

    private static int team(CommandContext<CommandSourceStack> c, net.minecraft.world.scores.TeamColor colour) {
        String t = str(c, "team");
        PbxMod.teams().ensure(t, colour);
        List<Bot> bots = select(c);
        bots.forEach(b -> PbxMod.teams().join(b, t));
        return ok(c, bots.size() + " bot(s) joined team " + t + ".");
    }

    private static int config(CommandContext<CommandSourceStack> c) {
        String key = str(c, "key"), value = str(c, "value");
        try {
            var f = org.altarsmp.pbx.PbxConfig.class.getField(key);
            Class<?> t = f.getType();
            Object v = t == boolean.class ? Boolean.parseBoolean(value) : t == int.class ? Integer.parseInt(value) : value;
            f.set(PbxMod.config(), v);
            PbxMod.saveConfig();
            return ok(c, key + " = " + v);
        } catch (Exception e) {
            return fail(c, "Unknown key or bad value.");
        }
    }
}
