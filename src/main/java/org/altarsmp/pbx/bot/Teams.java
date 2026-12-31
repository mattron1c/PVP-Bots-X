package org.altarsmp.pbx.bot;

import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.ScoreHolder;
import net.minecraft.world.scores.Scoreboard;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * Teams are vanilla scoreboard teams, so colours show on nametags and in the
 * tab list, real players join with plain {@code /team join}, and
 * {@code isAlliedTo} (which the targeting uses) just works.
 */
public final class Teams {

    private MinecraftServer server;

    /**
     * Every bot name that has a scoreboard entry, so the ones that are gone can be cleaned up -
     * even after a crash, or for bots from a run that ended without a clean shutdown.
     */
    private final Set<String> known = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);

    public void attach(MinecraftServer server) {
        this.server = server;
        known.clear();
        try {
            Path f = file();
            if (Files.exists(f)) for (String l : Files.readAllLines(f)) if (!l.isBlank()) known.add(l.trim());
        } catch (Exception ignored) {
        }
    }

    private Path file() {
        return server.getWorldPath(LevelResource.ROOT).resolve("pbx").resolve("bot-names.txt");
    }

    private void saveKnown() {
        if (server == null) return;
        try {
            Path f = file();
            Files.createDirectories(f.getParent());
            Files.write(f, List.copyOf(known));
        } catch (Exception ignored) {
        }
    }

    /** A bot got a name on this server: remember it so it can be cleaned off the scoreboard later. */
    public void remember(String name) {
        if (known.add(name)) saveKnown();
    }

    /**
     * A bot left for good: off its team and every objective, so its name stops showing up in
     * /team, /scoreboard, the sidebar and command suggestions.
     */
    public void forget(String name) {
        if (server == null || name == null) return;
        Scoreboard sb = server.getScoreboard();
        // Never touch a real player who happens to share the name and is online right now.
        if (server.getPlayerList().getPlayerByName(name) instanceof net.minecraft.server.level.ServerPlayer sp
                && !(sp instanceof org.altarsmp.pbx.core.BotPlayer)) return;
        PlayerTeam current = sb.getPlayersTeam(name);
        if (current != null) sb.removePlayerFromTeam(name, current);
        sb.resetAllPlayerScores(ScoreHolder.forNameOnly(name));
        if (known.remove(name)) saveKnown();
    }

    /** Cleans every remembered bot name that isn't a bot any more. @return how many were removed */
    public int cleanup(Collection<String> liveBots) {
        Set<String> live = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        live.addAll(liveBots);
        int n = 0;
        for (String name : new HashSet<>(known)) {
            if (live.contains(name)) continue;
            forget(name);
            n++;
        }
        return n;
    }

    /**
     * Removes everyone on a team who isn't online and isn't a PBX bot - for scoreboard leftovers
     * from before bot names were tracked. @return how many entries were removed
     */
    public int purgeOffline(String teamName, Collection<String> liveBots) {
        if (server == null) return 0;
        Scoreboard sb = server.getScoreboard();
        PlayerTeam team = sb.getPlayerTeam(teamName);
        if (team == null) return -1;
        Set<String> live = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        live.addAll(liveBots);
        int n = 0;
        for (String name : List.copyOf(team.getPlayers())) {
            if (live.contains(name) || server.getPlayerList().getPlayerByName(name) != null) continue;
            sb.removePlayerFromTeam(name, team);
            known.remove(name);
            n++;
        }
        if (n > 0) saveKnown();
        return n;
    }

    private static final net.minecraft.world.scores.TeamColor[] AUTO = {
            net.minecraft.world.scores.TeamColor.RED, net.minecraft.world.scores.TeamColor.BLUE, net.minecraft.world.scores.TeamColor.GREEN,
            net.minecraft.world.scores.TeamColor.YELLOW, net.minecraft.world.scores.TeamColor.AQUA, net.minecraft.world.scores.TeamColor.LIGHT_PURPLE,
            net.minecraft.world.scores.TeamColor.GOLD};

    public PlayerTeam ensure(String name, net.minecraft.world.scores.TeamColor colour) {
        Scoreboard sb = server.getScoreboard();
        PlayerTeam team = sb.getPlayerTeam(name);
        if (team == null) {
            team = sb.addPlayerTeam(name);
            team.setDisplayName(Component.literal(name));
            team.setAllowFriendlyFire(false);
            // A new team always gets a colour: the one it's named after, or a steady pick from its name.
            if (colour == null) colour = net.minecraft.world.scores.TeamColor.byName(name.toLowerCase(java.util.Locale.ROOT));
            if (colour == null) colour = AUTO[Math.floorMod(name.hashCode(), AUTO.length)];
        }
        if (colour != null) team.setColor(java.util.Optional.of(colour));
        return team;
    }

    public void join(Bot bot, String teamName) {
        if (server == null) return;
        Scoreboard sb = server.getScoreboard();
        if (teamName == null || teamName.isEmpty()) {
            leave(bot);
            return;
        }
        PlayerTeam team = ensure(teamName, null);
        sb.addPlayerToTeam(bot.name, team);
        bot.team = teamName;
        remember(bot.name);
    }

    public void leave(Bot bot) {
        if (server == null) return;
        Scoreboard sb = server.getScoreboard();
        PlayerTeam current = sb.getPlayersTeam(bot.name);
        if (current != null) sb.removePlayerFromTeam(bot.name, current);
        bot.team = "";
    }
}
