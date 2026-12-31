package org.altarsmp.pbx.net;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.world.entity.LivingEntity;
import org.altarsmp.pbx.PbxMod;
import org.altarsmp.pbx.bot.Bot;
import org.altarsmp.pbx.bot.Difficulty;
import org.altarsmp.pbx.bot.Mode;
import org.altarsmp.pbx.bot.Style;

/**
 * Client/server traffic. The client asks for a snapshot (all bots, kits,
 * metadata as JSON) and performs every action through ordinary /pbx commands,
 * so permissions and validation live in one place.
 */
public final class PbxNet {
    private PbxNet() {
    }

    public record Snapshot(String json) implements CustomPacketPayload {
        public static final Type<Snapshot> TYPE = new Type<>(Identifier.fromNamespaceAndPath(PbxMod.ID, "snapshot"));
        public static final StreamCodec<ByteBuf, Snapshot> CODEC =
                ByteBufCodecs.stringUtf8(1 << 23).map(Snapshot::new, Snapshot::json);
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** Server tells the client to open a screen: "control" or "dialogue" (+ bot id). */
    public record Open(String screen, String botId) implements CustomPacketPayload {
        public static final Type<Open> TYPE = new Type<>(Identifier.fromNamespaceAndPath(PbxMod.ID, "open"));
        public static final StreamCodec<ByteBuf, Open> CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, Open::screen, ByteBufCodecs.STRING_UTF8, Open::botId, Open::new);
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public record Request(String what) implements CustomPacketPayload {
        public static final Type<Request> TYPE = new Type<>(Identifier.fromNamespaceAndPath(PbxMod.ID, "request"));
        public static final StreamCodec<ByteBuf, Request> CODEC = ByteBufCodecs.STRING_UTF8.map(Request::new, Request::what);
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    public static void init() {
        PayloadTypeRegistry.serverboundPlay().register(Request.TYPE, castCodec(Request.CODEC));
        // Snapshots grow with the bot count; the large variant is split into several packets when needed.
        PayloadTypeRegistry.clientboundPlay().registerLarge(Snapshot.TYPE, castCodec(Snapshot.CODEC), 1 << 23);
        PayloadTypeRegistry.clientboundPlay().register(Open.TYPE, castCodec(Open.CODEC));
        ServerPlayNetworking.registerGlobalReceiver(Request.TYPE, (payload, ctx) -> {
            if (allowed(ctx.player())) send(ctx.player());
        });
    }

    @SuppressWarnings("unchecked")
    public static <T> StreamCodec<RegistryFriendlyByteBuf, T> castCodec(StreamCodec<ByteBuf, T> codec) {
        return (StreamCodec<RegistryFriendlyByteBuf, T>) (StreamCodec<?, T>) codec;
    }

    public static boolean allowed(ServerPlayer sp) {
        return sp.createCommandSourceStack().permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER);
    }

    public static boolean hasMod(ServerPlayer sp) {
        try {
            return ServerPlayNetworking.canSend(sp, Snapshot.TYPE);
        } catch (Throwable t) {
            return false;
        }
    }

    public static void open(ServerPlayer sp, String screen, String botId) {
        send(sp);
        ServerPlayNetworking.send(sp, new Open(screen, botId == null ? "" : botId));
    }

    /** One decimal is plenty for a menu, and keeps the packet small with hundreds of bots. */
    private static double r1(double v) {
        return Math.round(v * 10) / 10.0;
    }

    public static void send(ServerPlayer sp) {
        ServerPlayNetworking.send(sp, new Snapshot(snapshot(sp).toString()));
    }

    public static JsonObject snapshot(ServerPlayer viewer) {
        JsonObject root = new JsonObject();
        JsonArray bots = new JsonArray();
        for (Bot b : PbxMod.bots().all()) {
            JsonObject o = new JsonObject();
            o.addProperty("id", b.id.toString());
            o.addProperty("name", b.name);
            o.addProperty("mode", b.mode.name());
            o.addProperty("difficulty", b.difficulty.name());
            o.addProperty("kit", b.kit);
            o.addProperty("team", b.team);
            o.addProperty("skin", b.skin);
            o.addProperty("alive", b.alive());
            o.addProperty("respawn", b.respawn);
            o.addProperty("persistent", b.persistent);
            o.addProperty("chatter", b.chatter);
            o.addProperty("range", b.attackRange);
            o.addProperty("order", b.order.describe());
            o.addProperty("kills", b.stats.kills);
            o.addProperty("deaths", b.stats.deaths);
            o.addProperty("hits", b.stats.hits);
            o.addProperty("crits", b.stats.crits);
            o.addProperty("smashes", b.stats.smashes);
            o.addProperty("bestSmash", b.stats.bestSmash);
            o.addProperty("damage", b.stats.damageDealt);
            o.addProperty("streak", b.stats.killStreak);
            o.addProperty("state", b.brain().state().name());
            o.addProperty("note", b.brain().lastNote());
            LivingEntity t = b.brain().target();
            o.addProperty("target", t == null ? "" : t.getName().getString());
            if (b.alive()) {
                var e = b.entity();
                o.addProperty("hp", e.getHealth());
                o.addProperty("absorb", e.getAbsorptionAmount());
                o.addProperty("max", e.getMaxHealth());
                o.addProperty("x", r1(e.getX()));
                o.addProperty("y", r1(e.getY()));
                o.addProperty("z", r1(e.getZ()));
                o.addProperty("dist", viewer != null && e.level() == viewer.level() ? r1(e.distanceTo(viewer)) : -1);
                o.addProperty("held", e.getMainHandItem().getHoverName().getString());
            }
            JsonArray styles = new JsonArray();
            b.styles.forEach(s -> styles.add(s.name()));
            o.add("styles", styles);
            bots.add(o);
        }
        root.add("bots", bots);
        JsonArray kits = new JsonArray();
        PbxMod.kits().names().forEach(kits::add);
        root.add("kits", kits);
        JsonArray modes = new JsonArray();
        for (Mode m : Mode.values()) modes.add(m.name());
        root.add("modes", modes);
        JsonArray diffs = new JsonArray();
        for (Difficulty d : Difficulty.values()) diffs.add(d.name());
        root.add("difficulties", diffs);
        JsonArray styles = new JsonArray();
        for (Style s : Style.values()) {
            JsonObject so = new JsonObject();
            so.addProperty("id", s.name());
            so.addProperty("label", s.label);
            so.addProperty("desc", s.description);
            styles.add(so);
        }
        root.add("styles", styles);
        root.addProperty("pool", PbxMod.skins().poolSize());
        root.addProperty("max", PbxMod.config().maxBots);
        var cfg = PbxMod.config();
        JsonObject c = new JsonObject();
        c.addProperty("joinMessages", cfg.joinMessages);
        c.addProperty("botFallDamage", cfg.botFallDamage);
        c.addProperty("botsFightBots", cfg.botsFightBots);
        c.addProperty("botsFightPlayers", cfg.botsFightPlayers);
        c.addProperty("botsFightMobs", cfg.botsFightMobs);
        c.addProperty("randomSkins", cfg.randomSkins);
        c.addProperty("chatter", cfg.chatter);
        c.addProperty("dropsOnDeath", cfg.dropsOnDeath);
        c.addProperty("ignoreCreative", cfg.ignoreCreative);
        c.addProperty("botsRoam", cfg.botsRoam);
        c.addProperty("botsTeamwork", cfg.botsTeamwork);
        c.addProperty("botsBreakBlocks", cfg.botsBreakBlocks);
        c.addProperty("botsLifeSkills", cfg.botsLifeSkills);
        c.addProperty("followTeleport", cfg.followTeleport);
        root.add("config", c);
        if (PbxMod.bots().server() != null) org.altarsmp.pbx.ai.mission.Missions.snapshot(root, viewer, PbxMod.bots().server());
        return root;
    }
}
