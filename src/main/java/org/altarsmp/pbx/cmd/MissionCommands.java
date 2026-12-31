package org.altarsmp.pbx.cmd;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.coordinates.Vec3Argument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import org.altarsmp.pbx.PbxMod;
import org.altarsmp.pbx.ai.mission.Area;
import org.altarsmp.pbx.ai.mission.Mission;
import org.altarsmp.pbx.ai.mission.MissionType;
import org.altarsmp.pbx.ai.mission.Missions;
import org.altarsmp.pbx.ai.mission.SubTeam;
import org.altarsmp.pbx.ai.mission.Travel;
import org.altarsmp.pbx.bot.Bot;
import org.altarsmp.pbx.bot.Relations;
import org.altarsmp.pbx.menu.Dialogs;
import org.altarsmp.pbx.net.PbxNet;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

/** /pbx mission ..., /pbx subteam ... and the team menu. */
public final class MissionCommands {
    private MissionCommands() {
    }

    private static final SuggestionProvider<CommandSourceStack> AREAS = (c, b) ->
            SharedSuggestionProvider.suggest(Missions.areas().stream().map(a -> a.name), b);
    private static final SuggestionProvider<CommandSourceStack> TEAMS = (c, b) -> SharedSuggestionProvider.suggest(
            PbxMod.bots().all().stream().map(x -> x.team).filter(t -> t != null && !t.isEmpty()).distinct(), b);
    private static final SuggestionProvider<CommandSourceStack> TYPES = (c, b) ->
            SharedSuggestionProvider.suggest(Arrays.stream(MissionType.values()).map(MissionType::key), b);
    private static final SuggestionProvider<CommandSourceStack> TRAVELS = (c, b) ->
            SharedSuggestionProvider.suggest(Arrays.stream(Travel.values()).map(Travel::key), b);
    private static final SuggestionProvider<CommandSourceStack> BOTS = (c, b) ->
            SharedSuggestionProvider.suggest(PbxMod.bots().all().stream().map(x -> x.name), b);

    /** Bot teams plus every scoreboard team, so player teams can be allied too. */
    private static final SuggestionProvider<CommandSourceStack> ANY_TEAM = (c, b) -> {
        java.util.Set<String> s = new java.util.TreeSet<>(c.getSource().getServer().getScoreboard().getTeamNames());
        PbxMod.bots().all().forEach(x -> {
            if (x.team != null && !x.team.isEmpty()) s.add(x.team);
        });
        return SharedSuggestionProvider.suggest(s, b);
    };
    private static final SuggestionProvider<CommandSourceStack> STANCES = (c, b) ->
            SharedSuggestionProvider.suggest(List.of("ally", "neutral", "hostile"), b);

    private static int ok(CommandContext<CommandSourceStack> c, String msg) {
        c.getSource().sendSuccess(() -> Component.literal("[PBX] ").withStyle(ChatFormatting.GOLD)
                .append(Component.literal(msg).withStyle(ChatFormatting.WHITE)), false);
        return 1;
    }

    private static int fail(CommandContext<CommandSourceStack> c, String msg) {
        c.getSource().sendFailure(Component.literal(msg));
        return 0;
    }

    private static void line(CommandContext<CommandSourceStack> c, String s) {
        c.getSource().sendSuccess(() -> Component.literal(s).withStyle(ChatFormatting.GRAY), false);
    }

    private static String str(CommandContext<CommandSourceStack> c, String k) {
        return StringArgumentType.getString(c, k);
    }

    private static long now(CommandContext<CommandSourceStack> c) {
        return c.getSource().getServer().getTickCount();
    }

    public static int menu(CommandSourceStack src) {
        ServerPlayer p = src.getPlayer();
        if (p == null) return 0;
        if (PbxNet.hasMod(p)) PbxNet.open(p, "team", "");
        else Dialogs.teamPanel(p);
        return 1;
    }

    private static int pos(CommandContext<CommandSourceStack> c, int which, BlockPos at) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer p = c.getSource().getPlayerOrException();
        if (at == null) at = p.blockPosition();
        Missions.select(p, which, at, now(c));
        BlockPos[] s = Missions.selection(p.getUUID());
        String msg = "Corner " + (which + 1) + " set to " + at.getX() + " " + at.getY() + " " + at.getZ() + ".";
        if (s != null && s[0] != null && s[1] != null) {
            int x = Math.abs(s[0].getX() - s[1].getX()) + 1, y = Math.abs(s[0].getY() - s[1].getY()) + 1, z = Math.abs(s[0].getZ() - s[1].getZ()) + 1;
            msg += " Area " + x + "x" + y + "x" + z + " - now /pbx mission area create <name>.";
        }
        return ok(c, msg);
    }

    public static LiteralArgumentBuilder<CommandSourceStack> mission() {
        return literal("mission")
                .executes(c -> menu(c.getSource()))
                .then(literal("menu").executes(c -> menu(c.getSource())))
                .then(literal("area")
                        .then(literal("pos1").executes(c -> pos(c, 0, null))
                                .then(argument("pos", Vec3Argument.vec3()).executes(c -> pos(c, 0, BlockPos.containing(Vec3Argument.getVec3(c, "pos"))))))
                        .then(literal("pos2").executes(c -> pos(c, 1, null))
                                .then(argument("pos", Vec3Argument.vec3()).executes(c -> pos(c, 1, BlockPos.containing(Vec3Argument.getVec3(c, "pos"))))))
                        .then(literal("create").then(argument("name", StringArgumentType.word()).executes(c -> {
                            String err = Missions.create(c.getSource().getPlayerOrException(), str(c, "name"));
                            if (err != null) return fail(c, err);
                            return ok(c, "Area " + str(c, "name") + " created. Assign it: /pbx mission assign " + str(c, "name") + " <team> <type> [travel], or open /pbx team.");
                        })))
                        .then(literal("delete").then(argument("name", StringArgumentType.word()).suggests(AREAS).executes(c ->
                                Missions.deleteArea(str(c, "name")) ? ok(c, "Area deleted.") : fail(c, "No such area."))))
                        .then(literal("show").then(argument("name", StringArgumentType.word()).suggests(AREAS).executes(c -> {
                            if (Missions.area(str(c, "name")) == null) return fail(c, "No such area.");
                            Missions.show(c.getSource().getPlayerOrException(), Missions.area(str(c, "name")).name, now(c));
                            return ok(c, "Showing the outline for 15 seconds.");
                        })))
                        .then(literal("list").executes(MissionCommands::areas)))
                .then(literal("assign").then(argument("area", StringArgumentType.word()).suggests(AREAS)
                        .then(argument("team", StringArgumentType.word()).suggests(TEAMS)
                                .executes(c -> assign(c, null, null))
                                .then(argument("type", StringArgumentType.word()).suggests(TYPES)
                                        .executes(c -> assign(c, str(c, "type"), null))
                                        .then(argument("travel", StringArgumentType.word()).suggests(TRAVELS)
                                                .executes(c -> assign(c, str(c, "type"), str(c, "travel"))))))))
                .then(literal("type").then(argument("area", StringArgumentType.word()).suggests(AREAS)
                        .then(argument("type", StringArgumentType.word()).suggests(TYPES).executes(c -> {
                            Mission m = Missions.mission(str(c, "area"));
                            MissionType t = MissionType.parse(str(c, "type"));
                            if (m == null) return fail(c, "Assign a team to that area first.");
                            if (t == null) return fail(c, "Types: " + String.join(", ", Arrays.stream(MissionType.values()).map(MissionType::key).toList()));
                            m.type = t;
                            if (m.active) Missions.start(m, now(c));
                            Missions.save();
                            Missions.replan();
                            return ok(c, m.area + " is now a " + t.label + " mission.");
                        }))))
                .then(literal("travel").then(argument("area", StringArgumentType.word()).suggests(AREAS)
                        .then(argument("travel", StringArgumentType.word()).suggests(TRAVELS).executes(c -> {
                            Mission m = Missions.mission(str(c, "area"));
                            Travel t = Travel.parse(str(c, "travel"));
                            if (m == null) return fail(c, "Assign a team to that area first.");
                            if (t == null) return fail(c, "Travel: frantic, march, tactical, leisure.");
                            m.travel = t;
                            Missions.save();
                            return ok(c, m.area + ": travel " + t.label + ".");
                        }))))
                .then(literal("start").then(argument("area", StringArgumentType.word()).suggests(AREAS).executes(c -> {
                    Mission m = Missions.mission(str(c, "area"));
                    if (m == null) return fail(c, "Assign a team to that area first: /pbx mission assign <area> <team> <type>.");
                    Missions.start(m, now(c));
                    return ok(c, "Team " + m.team + " - " + m.type.label + " at " + m.area + " (" + m.travel.label + " travel). Go!");
                })))
                .then(literal("stop").then(argument("area", StringArgumentType.word()).suggests(AREAS).executes(c -> {
                    Mission m = Missions.mission(str(c, "area"));
                    if (m == null) return fail(c, "No mission there.");
                    Missions.stop(m);
                    return ok(c, "Mission at " + m.area + " stopped; team " + m.team + " stands down.");
                })))
                .then(literal("unassign").then(argument("area", StringArgumentType.word()).suggests(AREAS).executes(c -> {
                    Missions.unassign(str(c, "area"));
                    return ok(c, "Mission removed from " + str(c, "area") + ".");
                })))
                .then(literal("recall").then(argument("team", StringArgumentType.word()).suggests(TEAMS).executes(c ->
                        ok(c, Missions.recall(str(c, "team")) + " mission(s) stopped for team " + str(c, "team") + "."))))
                .then(literal("list").executes(MissionCommands::list));
    }

    // --- diplomacy -------------------------------------------------------------------------------

    /** /pbx relation <a> <b> ally|neutral|hostile, /pbx relation list [team]. */
    public static LiteralArgumentBuilder<CommandSourceStack> relation() {
        return literal("relation")
                .executes(c -> listRelations(c, null))
                .then(literal("list").executes(c -> listRelations(c, null))
                        .then(argument("team", StringArgumentType.word()).suggests(ANY_TEAM).executes(c -> listRelations(c, str(c, "team")))))
                .then(argument("a", StringArgumentType.word()).suggests(ANY_TEAM)
                        .then(argument("b", StringArgumentType.word()).suggests(ANY_TEAM)
                                .executes(c -> ok(c, str(c, "a") + " and " + str(c, "b") + ": "
                                        + Relations.get(str(c, "a"), str(c, "b")).name().toLowerCase(Locale.ROOT)))
                                .then(argument("stance", StringArgumentType.word()).suggests(STANCES).executes(c -> {
                                    Relations.Stance s = Relations.Stance.parse(str(c, "stance"));
                                    if (s == null) return fail(c, "Use ally, neutral or hostile.");
                                    return setRelation(c, str(c, "a"), str(c, "b"), s);
                                }))));
    }

    /** /pbx team ally|hostile|neutral <a> <b> - the same thing, under /pbx team. */
    public static LiteralArgumentBuilder<CommandSourceStack> stance(String word, Relations.Stance s) {
        return literal(word).then(argument("a", StringArgumentType.word()).suggests(ANY_TEAM)
                .then(argument("b", StringArgumentType.word()).suggests(ANY_TEAM)
                        .executes(c -> setRelation(c, str(c, "a"), str(c, "b"), s))));
    }

    private static int setRelation(CommandContext<CommandSourceStack> c, String a, String b, Relations.Stance s) {
        if (a.equalsIgnoreCase(b)) return fail(c, "A team is always allied with itself.");
        Relations.Stance was = Relations.get(a, b);
        Relations.set(a, b, s);
        if (was == s) return ok(c, a + " and " + b + " were already " + s.name().toLowerCase(Locale.ROOT) + ".");
        String text = switch (s) {
            case ALLY -> a + " and " + b + " are now allies.";
            case HOSTILE -> a + " and " + b + " are now at war!";
            case NEUTRAL -> a + " and " + b + " are now neutral.";
        };
        ChatFormatting col = s == Relations.Stance.ALLY ? ChatFormatting.GREEN : s == Relations.Stance.HOSTILE ? ChatFormatting.RED : ChatFormatting.GRAY;
        Component msg = Component.literal("[PBX] ").withStyle(ChatFormatting.GOLD).append(Component.literal(text).withStyle(col));
        // Tell both teams' players, and whoever ran it.
        for (ServerPlayer p : c.getSource().getServer().getPlayerList().getPlayers()) {
            String t = Relations.teamOf(p);
            if (t.equalsIgnoreCase(a) || t.equalsIgnoreCase(b) || p == c.getSource().getPlayer()) p.sendSystemMessage(msg);
        }
        if (c.getSource().getPlayer() == null) c.getSource().sendSuccess(() -> msg, false);
        // Bots of the two teams forget grudges between allies.
        if (s == Relations.Stance.ALLY) {
            for (Bot x : PbxMod.bots().all()) {
                if (x.alive() && (x.team.equalsIgnoreCase(a) || x.team.equalsIgnoreCase(b))) x.brain().forgetAllies();
            }
        }
        Missions.replan();
        return 1;
    }

    private static int listRelations(CommandContext<CommandSourceStack> c, String team) {
        int n = 0;
        for (var e : Relations.all().entrySet()) {
            String[] p = e.getKey().split("\\|", 2);
            if (team != null && !p[0].equalsIgnoreCase(team) && !p[1].equalsIgnoreCase(team)) continue;
            line(c, " " + p[0] + (e.getValue() == Relations.Stance.ALLY ? "  <allies>  " : "  >at war<  ") + p[1]);
            n++;
        }
        return n == 0 ? ok(c, "No alliances or wars" + (team == null ? "" : " for " + team) + ". Teams are neutral by default.") : n;
    }

    /** /pbx cleanup [team <name>] - scoreboard leftovers from bots that are gone. */
    public static LiteralArgumentBuilder<CommandSourceStack> cleanup() {
        return literal("cleanup")
                .executes(c -> {
                    int n = PbxMod.teams().cleanup(PbxMod.bots().names());
                    return ok(c, n == 0 ? "Nothing to clean - every remembered bot name is still a bot."
                            : "Removed " + n + " departed bot(s) from teams and scores.");
                })
                .then(literal("team").then(argument("team", StringArgumentType.word()).suggests(ANY_TEAM).executes(c -> {
                    int n = PbxMod.teams().purgeOffline(str(c, "team"), PbxMod.bots().names());
                    if (n < 0) return fail(c, "No team called " + str(c, "team") + ".");
                    return ok(c, "Removed " + n + " offline non-bot entr" + (n == 1 ? "y" : "ies") + " from " + str(c, "team")
                            + ". (Real players who are offline were removed too - they can /team join again.)");
                })));
    }

    public static LiteralArgumentBuilder<CommandSourceStack> subteam() {
        return literal("subteam")
                .executes(c -> menu(c.getSource()))
                .then(literal("list").executes(c -> subs(c, null))
                        .then(argument("team", StringArgumentType.word()).suggests(TEAMS).executes(c -> subs(c, str(c, "team")))))
                .then(literal("split").then(argument("team", StringArgumentType.word()).suggests(TEAMS)
                        .then(argument("groups", IntegerArgumentType.integer(1, 8)).executes(c -> {
                            int n = IntegerArgumentType.getInteger(c, "groups");
                            Missions.split(str(c, "team"), n);
                            return ok(c, n <= 1 ? "Team " + str(c, "team") + " splits up on its own again."
                                    : "Team " + str(c, "team") + " splits into " + n + " groups when it has no mission.");
                        }))))
                .then(literal("leader").then(argument("bot", StringArgumentType.word()).suggests(BOTS).executes(c -> {
                    Bot b = PbxMod.bots().byName(str(c, "bot"));
                    if (b == null) return fail(c, "No bot called " + str(c, "bot") + ".");
                    Missions.forceLeader(b);
                    return ok(c, b.name + " now leads their sub-team.");
                })))
                .then(literal("replan").executes(c -> {
                    Missions.replan();
                    return ok(c, "Teams re-planning their sub-teams.");
                }));
    }

    private static int assign(CommandContext<CommandSourceStack> c, String type, String travel) {
        Area a = Missions.area(str(c, "area"));
        if (a == null) return fail(c, "No area called " + str(c, "area") + ". Make one: /pbx mission area pos1, pos2, create <name>.");
        MissionType t = type == null ? null : MissionType.parse(type);
        Travel tr = travel == null ? null : Travel.parse(travel);
        if (type != null && t == null) return fail(c, "Unknown mission type.");
        if (travel != null && tr == null) return fail(c, "Unknown travel style.");
        String team = str(c, "team");
        boolean has = PbxMod.bots().all().stream().anyMatch(b -> team.equals(b.team));
        Mission m = Missions.assign(a.name, team, t, tr);
        return ok(c, "Team " + team + " assigned " + m.type.label + " at " + a.name + " (" + m.travel.label + ")."
                + (has ? " Start it: /pbx mission start " + a.name : " (No bots on that team yet.)"));
    }

    private static int areas(CommandContext<CommandSourceStack> c) {
        if (Missions.areas().isEmpty()) return ok(c, "No areas yet: /pbx mission area pos1, pos2, then create <name>.");
        for (Area a : Missions.areas()) {
            Mission m = Missions.mission(a.name);
            line(c, a.name + " - " + a.sizeX() + "x" + a.sizeY() + "x" + a.sizeZ() + " at " + a.minX + " " + a.minY + " " + a.minZ
                    + (m == null ? "" : " | " + m.team + ": " + m.type.label + (m.active ? " (" + m.status + ")" : " (inactive)")));
        }
        return 1;
    }

    private static int list(CommandContext<CommandSourceStack> c) {
        if (Missions.missions().isEmpty()) return ok(c, "No missions assigned.");
        for (Mission m : Missions.missions()) {
            line(c, m.area + " - team " + m.team + ", " + m.type.label + ", " + m.travel.label + " | "
                    + (m.active ? m.phase.name().toLowerCase(Locale.ROOT) + ": " + m.status + " | " + m.members + " bots, "
                    + m.enemies.size() + " enemies, " + m.kills + " kills, " + m.losses + " lost" : "inactive"));
        }
        return 1;
    }

    private static int subs(CommandContext<CommandSourceStack> c, String team) {
        int n = 0;
        for (var e : Missions.allSubteams().entrySet()) {
            if (team != null && !e.getKey().equals(team)) continue;
            for (SubTeam st : e.getValue()) {
                n++;
                List<String> names = st.members.stream().map(id -> {
                    Bot b = PbxMod.bots().get(id);
                    return b == null ? "?" : b.name;
                }).toList();
                line(c, e.getKey() + " / " + st.name + " - " + st.role.label + (st.mission == null ? "" : " @ " + st.mission)
                        + " | leader " + st.leaderName + " (" + st.leaderScore + ") | " + String.join(", ", names));
            }
        }
        return n == 0 ? ok(c, "No sub-teams yet (a team needs 2+ bots).") : 1;
    }
}
