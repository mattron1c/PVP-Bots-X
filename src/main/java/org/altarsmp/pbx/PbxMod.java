package org.altarsmp.pbx;

import dev.architectury.event.EventResult;
import dev.architectury.event.events.common.CommandRegistrationEvent;
import dev.architectury.event.events.common.EntityEvent;
import dev.architectury.event.events.common.InteractionEvent;
import dev.architectury.event.events.common.LifecycleEvent;
import dev.architectury.event.events.common.PlayerEvent;
import dev.architectury.event.events.common.TickEvent;
import dev.architectury.platform.Platform;
import net.fabricmc.api.ModInitializer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import org.altarsmp.pbx.bot.Bot;
import org.altarsmp.pbx.bot.BotManager;
import org.altarsmp.pbx.bot.Teams;
import org.altarsmp.pbx.cmd.PbxCommands;
import org.altarsmp.pbx.core.BotPlayer;
import org.altarsmp.pbx.item.PbxItems;
import org.altarsmp.pbx.kit.Kits;
import org.altarsmp.pbx.menu.Dialogs;
import org.altarsmp.pbx.net.PbxNet;
import org.altarsmp.pbx.skin.SkinService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;

/**
 * PVPBOTSX for Fabric. Bots are real server players; everything else - AI,
 * skins, kits, teams, menus - hangs off this class.
 */
public final class PbxMod implements ModInitializer {

    public static final String ID = "pbx";
    public static final Logger LOG = LoggerFactory.getLogger("PVPBOTSX");

    private static PbxConfig config;
    private static Path configFile;
    private static final BotManager BOTS = new BotManager();
    private static final Teams TEAMS = new Teams();
    private static SkinService skins;
    private static Kits kits;

    public static PbxConfig config() { return config; }
    public static BotManager bots() { return BOTS; }
    public static Teams teams() { return TEAMS; }
    public static SkinService skins() { return skins; }
    public static Kits kits() { return kits; }

    public static void reloadConfig() {
        config = PbxConfig.load(configFile);
    }

    public static void saveConfig() {
        config.save(configFile);
    }

    @Override
    public void onInitialize() {
        Path dir = Platform.getConfigFolder().resolve("pbx");
        configFile = dir.resolve("config.json");
        config = PbxConfig.load(configFile);
        skins = new SkinService(dir.resolve("skins.json"));
        kits = new Kits(dir.resolve("kits"));

        PbxItems.init();
        PbxNet.init();

        CommandRegistrationEvent.EVENT.register((dispatcher, registry, selection) -> {
            PbxCommands.register(dispatcher);
            org.altarsmp.pbx.cmd.EasyCommands.register(dispatcher, registry);
        });

        LifecycleEvent.SERVER_STARTED.register(server -> {
            BOTS.attach(server);
            TEAMS.attach(server);
            skins.load();
            if (config.onlineSkinLookups && config.randomSkins) skins.start();
            kits.load();
            BOTS.loadAndSpawn();
            int gone = TEAMS.cleanup(BOTS.names());
            if (gone > 0) LOG.info("PBX: removed {} departed bot(s) from the scoreboard", gone);
            org.altarsmp.pbx.ai.mission.Missions.load(Platform.getConfigFolder().resolve("pbx"));
            org.altarsmp.pbx.bot.Relations.load(Platform.getConfigFolder().resolve("pbx"));
        });
        LifecycleEvent.SERVER_STOPPING.register(server -> {
            BOTS.save();
            org.altarsmp.pbx.ai.mission.Missions.save();
            org.altarsmp.pbx.ai.mission.Missions.clear();
            BOTS.despawnAll();
            skins.save();
            skins.shutdown();
        });
        TickEvent.SERVER_POST.register(server -> {
            BOTS.tick();
            org.altarsmp.pbx.menu.KitMenu.flush();
        });
        dev.architectury.event.events.common.ChatEvent.RECEIVED.register((player, message) ->
                player != null && org.altarsmp.pbx.menu.KitMenu.onChat(player, message.getString()) ? EventResult.interruptFalse() : EventResult.pass());

        EntityEvent.LIVING_HURT.register((entity, source, amount) -> {
            // Allied teams have no friendly fire between them, like one vanilla team (sweeps, arrows, explosions).
            if (org.altarsmp.pbx.bot.Relations.any() && entity instanceof net.minecraft.world.entity.player.Player victim
                    && source.getEntity() instanceof net.minecraft.world.entity.player.Player hitter && hitter != victim) {
                String a = org.altarsmp.pbx.bot.Relations.teamOf(victim), b = org.altarsmp.pbx.bot.Relations.teamOf(hitter);
                if (!a.isEmpty() && !b.isEmpty() && org.altarsmp.pbx.bot.Relations.allied(a, b)) return EventResult.interruptFalse();
            }
            onHurt(entity, source.getEntity(), amount);
            return EventResult.pass();
        });
        EntityEvent.LIVING_DEATH.register((entity, source) -> {
            Bot killer = BotManager.of(source.getEntity());
            if (killer != null && !(entity instanceof BotPlayer)) BOTS.onKill(killer, entity);
            return EventResult.pass();
        });
        PlayerEvent.PLAYER_JOIN.register(player -> skins.harvest(player));

        // Right-click a bot with an empty hand to talk to it.
        InteractionEvent.INTERACT_ENTITY.register((player, entity, hand) -> {
            Bot bot = BotManager.of(entity);
            if (bot == null || hand != InteractionHand.MAIN_HAND || !player.getMainHandItem().isEmpty()) return EventResult.pass();
            if (!(player instanceof ServerPlayer sp)) return EventResult.interruptTrue();
            if (!PbxNet.allowed(sp)) return EventResult.pass();
            if (PbxNet.hasMod(sp)) PbxNet.open(sp, "dialogue", bot.id.toString());
            else Dialogs.botDialogue(sp, bot);
            return EventResult.interruptTrue();
        });
        LOG.info("PVPBOTSX loaded");
    }

    private static void onHurt(LivingEntity victim, Entity attacker, float amount) {
        if (attacker == null || attacker == victim) return;
        Bot hurtBot = BotManager.of(victim);
        Bot attackerBot = BotManager.of(attacker);
        if (attackerBot != null) attackerBot.stats.damageDealt += amount;
        if (!(attacker instanceof LivingEntity la)) return;
        if (hurtBot != null) {
            hurtBot.stats.damageTaken += amount;
            hurtBot.brain().provoked(la);
            hurtBot.brain().hurtBy(la);
        }
        // Allies within 24 blocks come to help: same or allied team (bots and players alike), same owner,
        // or the victim is their owner. Once per half second per victim/attacker pair - in a big fight
        // there are dozens of hits a second and each would walk every bot.
        long now = victim.level().getGameTime();
        long key = ((long) victim.getId() << 32) ^ attacker.getId();
        Long until = HELP_COOLDOWN.get(key);
        if (until != null && until > now) return;
        if (HELP_COOLDOWN.size() > 1024) HELP_COOLDOWN.clear();
        HELP_COOLDOWN.put(key, now + 10);
        String vt = org.altarsmp.pbx.bot.Relations.teamOf(victim);
        boolean rel = org.altarsmp.pbx.bot.Relations.any();
        for (Bot b : BOTS.all()) {
            if (b == hurtBot || b == attackerBot || !b.alive() || b.entity().level() != victim.level()) continue;
            if (b.entity().distanceToSqr(victim) > 24 * 24) continue;
            boolean ally = (!b.team.isEmpty() && !vt.isEmpty() && (b.team.equals(vt) || (rel && org.altarsmp.pbx.bot.Relations.allied(b.team, vt))))
                    || (hurtBot != null && b.owner != null && b.owner.equals(hurtBot.owner))
                    || (b.owner != null && b.owner.equals(victim.getUUID()))
                    || victim.isAlliedTo(b.entity());
            if (ally && !org.altarsmp.pbx.ai.team.Squads.allied(b, la)) b.brain().provoked(la);
        }
    }

    private static final java.util.Map<Long, Long> HELP_COOLDOWN = new java.util.HashMap<>();
}
