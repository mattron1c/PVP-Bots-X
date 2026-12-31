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

    /** Small server messages: "hud" (practice card and results), "badges" (client logos), "code" (a kit share code), "toast". */
    public record Info(String kind, String text) implements CustomPacketPayload {
        public static final Type<Info> TYPE = new Type<>(Identifier.fromNamespaceAndPath(PbxMod.ID, "info"));
        public static final StreamCodec<ByteBuf, Info> CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, Info::kind, ByteBufCodecs.stringUtf8(1 << 19), Info::text, Info::new);
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** A kit's items on the way to the editor (to the client) or back from it (to the server). */
    public record KitItems(String name, java.util.List<net.minecraft.world.item.ItemStack> items) implements CustomPacketPayload {
        public static final Type<KitItems> TYPE = new Type<>(Identifier.fromNamespaceAndPath(PbxMod.ID, "kit_items"));
        public static final StreamCodec<RegistryFriendlyByteBuf, KitItems> CODEC = StreamCodec.composite(
                castCodec(ByteBufCodecs.STRING_UTF8), KitItems::name,
                net.minecraft.world.item.ItemStack.OPTIONAL_UNTRUSTED_STREAM_CODEC.apply(ByteBufCodecs.list(org.altarsmp.pbx.kit.Kits.LIST_SIZE)),
                KitItems::items, KitItems::new);
        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    private static boolean badgesDirty;

    /** Someone joined, spawned or changed clients: the list goes out with the next batch. */
    public static void badgesChanged() {
        badgesDirty = true;
    }

    public static void tick(net.minecraft.server.MinecraftServer server) {
        if (!badgesDirty || server.getTickCount() % 10 != 0) return;
        badgesDirty = false;
        JsonObject o = new JsonObject();
        for (Bot b : PbxMod.bots().all()) {
            if (b.client != org.altarsmp.pbx.bot.ClientBrand.NONE) o.addProperty(b.id.toString(), b.client.id());
        }
        Info info = new Info("badges", o.toString());
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            if (!(p instanceof org.altarsmp.pbx.core.BotPlayer) && canInfo(p)) ServerPlayNetworking.send(p, info);
        }
    }

    private static boolean canInfo(ServerPlayer p) {
        try {
            return ServerPlayNetworking.canSend(p, Info.TYPE);
        } catch (Throwable t) {
            return false;
        }
    }

    public static void info(ServerPlayer p, String kind, String text) {
        if (canInfo(p)) ServerPlayNetworking.send(p, new Info(kind, text));
    }

    /** The practice card. Players without the mod get the headline above their hotbar. */
    public static void hud(ServerPlayer p, JsonObject o) {
        if (canInfo(p)) ServerPlayNetworking.send(p, new Info("hud", o.toString()));
        else if (o.has("head") && p.connection != null) {
            p.sendOverlayMessage(net.minecraft.network.chat.Component.literal(o.get("head").getAsString()
                    + "   hits " + o.get("hits").getAsInt() + "   combo " + o.get("combo").getAsInt()));
        }
    }

    private static void request(ServerPlayer p, String what) {
        if (what.startsWith("kit:")) {
            String kit = what.substring(4);
            if (PbxMod.kits().exists(kit)) ServerPlayNetworking.send(p, new KitItems(kit, PbxMod.kits().list(kit, p.registryAccess())));
        } else if (what.equals("inventory")) {
            // Empty name: "what you carry right now", for copying into the editor.
            ServerPlayNetworking.send(p, new KitItems("", org.altarsmp.pbx.kit.Kits.list(p)));
        } else if (what.startsWith("code:")) {
            try {
                info(p, "code", PbxMod.kits().share(what.substring(5), p.registryAccess()));
            } catch (Exception e) {
                info(p, "toast", "Could not make a code for that kit");
            }
        } else if (what.startsWith("import:")) {
            int at = what.indexOf(':', 7);
            String error = at < 0 ? "Give the kit a name" : org.altarsmp.pbx.cmd.KitImport.run(p.createCommandSourceStack(), what.substring(7, at), what.substring(at + 1));
            info(p, "toast", error == null ? "Kit " + what.substring(7, at) + " imported" : error);
            send(p);
        } else {
            send(p);
        }
    }

    private static void saveKit(ServerPlayer p, KitItems k) {
        String name = k.name().toLowerCase(java.util.Locale.ROOT);
        if (!org.altarsmp.pbx.kit.Kits.validName(name)) {
            info(p, "toast", "Kit names: 1-24 letters, numbers, - or _");
            return;
        }
        java.util.List<net.minecraft.world.item.ItemStack> items = new java.util.ArrayList<>();
        for (var s : k.items()) {
            var c = s.copy();
            if (!c.isEmpty()) c.setCount(Math.max(1, Math.min(c.getCount(), c.getMaxStackSize())));
            items.add(c);
        }
        try {
            PbxMod.kits().saveList(name, items, p.registryAccess());
            info(p, "toast", "Kit " + name + " saved");
        } catch (Exception e) {
            info(p, "toast", "Could not save: " + e.getMessage());
        }
        send(p);
    }

    public static void init() {
        PayloadTypeRegistry.serverboundPlay().register(Request.TYPE, castCodec(Request.CODEC));
        PayloadTypeRegistry.serverboundPlay().registerLarge(KitItems.TYPE, KitItems.CODEC, 1 << 20);
        PayloadTypeRegistry.clientboundPlay().registerLarge(KitItems.TYPE, KitItems.CODEC, 1 << 20);
        PayloadTypeRegistry.clientboundPlay().register(Info.TYPE, castCodec(Info.CODEC));
        ServerPlayNetworking.registerGlobalReceiver(KitItems.TYPE, (payload, ctx) -> {
            if (allowed(ctx.player())) saveKit(ctx.player(), payload);
        });
        // Snapshots grow with the bot count; the large variant is split into several packets when needed.
        PayloadTypeRegistry.clientboundPlay().registerLarge(Snapshot.TYPE, castCodec(Snapshot.CODEC), 1 << 23);
        PayloadTypeRegistry.clientboundPlay().register(Open.TYPE, castCodec(Open.CODEC));
        ServerPlayNetworking.registerGlobalReceiver(Request.TYPE, (payload, ctx) -> {
            if (allowed(ctx.player())) request(ctx.player(), payload.what());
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

    private static byte[] reversed(byte[] b) {
        byte[] r = new byte[b.length];
        for (int i = 0; i < b.length; i++) r[i] = b[b.length - 1 - i];
        return r;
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
            o.addProperty("client", b.client.id());
            o.addProperty("formation", b.formation.id());
            o.addProperty("move", b.brain().maneuver());
            o.addProperty("combo", b.stats.bestCombo);
            // One bit per style, in the order of the list below: a word list per bot made up most of the packet.
            java.util.BitSet bits = new java.util.BitSet();
            b.styles.forEach(s -> bits.set(s.ordinal()));
            o.addProperty("styles", new java.math.BigInteger(1, reversed(bits.toByteArray())).toString(36));
            bots.add(o);
        }
        root.add("bots", bots);
        JsonArray kits = new JsonArray();
        PbxMod.kits().names().forEach(kits::add);
        root.add("kits", kits);
        if (viewer != null) {
            JsonObject icons = new JsonObject();
            for (String k : PbxMod.kits().names()) icons.addProperty(k, PbxMod.kits().iconId(k, viewer.registryAccess()));
            root.add("kitIcons", icons);
            JsonArray own = new JsonArray();
            for (String k : PbxMod.kits().names()) if (PbxMod.kits().isCustom(k)) own.add(k);
            root.add("customKits", own);
            JsonObject bests = new JsonObject();
            org.altarsmp.pbx.practice.Practice.bests(viewer.getUUID()).forEach(bests::addProperty);
            root.add("bests", bests);
        }
        JsonObject all = new JsonObject();
        for (var f : org.altarsmp.pbx.PbxConfig.class.getFields()) {
            try {
                if (!java.lang.reflect.Modifier.isStatic(f.getModifiers())) all.addProperty(f.getName(), String.valueOf(f.get(PbxMod.config())));
            } catch (IllegalAccessException ignored) {
            }
        }
        root.add("settings", all);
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
        if (PbxMod.bots().server() != null) {
            JsonObject perf = new JsonObject();
            int resting = 0;
            for (Bot b : PbxMod.bots().all()) if (b.alive() && b.brain().dormant()) resting++;
            perf.addProperty("mspt", r1(PbxMod.bots().server().getCurrentSmoothedTickTime()));
            perf.addProperty("brain", Math.round(org.altarsmp.pbx.ai.Budget.brainMs() * 100) / 100.0);
            perf.addProperty("searches", org.altarsmp.pbx.ai.Budget.searchesLastTick());
            perf.addProperty("resting", resting);
            perf.addProperty("strain", org.altarsmp.pbx.ai.Budget.strain());
            root.add("perf", perf);
        }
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
