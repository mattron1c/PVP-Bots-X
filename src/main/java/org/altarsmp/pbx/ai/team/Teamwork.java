package org.altarsmp.pbx.ai.team;

import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.altarsmp.pbx.ai.Ctx;
import org.altarsmp.pbx.ai.Nav;
import org.altarsmp.pbx.bot.Bot;
import org.altarsmp.pbx.bot.Style;
import org.altarsmp.pbx.core.BotPlayer;
import org.altarsmp.pbx.util.Gear;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * The small things teammates and players do for and with each other: a
 * splash heal for a friend going down, tossing spare food, gapples or arrows
 * to a mate who has none, greeting bots they walk past, looking back (and
 * waving) at a player who stares at them, and hanging out next to a friend.
 */
public final class Teamwork {

    /** Items tossed to a mate, and who they are for (ItemEntity keeps its target private). */
    private static final java.util.Map<net.minecraft.world.entity.item.ItemEntity, UUID> GIFTS = new java.util.WeakHashMap<>();

    /** Who a dropped item was tossed to, or null. */
    public static UUID giftFor(net.minecraft.world.entity.item.ItemEntity e) {
        return GIFTS.get(e);
    }

    private int supportCooldown;
    private int shareTimer = 60;
    private int socialTimer = 80;
    private final Map<UUID, Long> greeted = new HashMap<>();

    // current social act
    private enum Act { NONE, GREET, WAVE, HANG }

    private Act act = Act.NONE;
    private int actTicks;
    private BotPlayer with;
    private Player stareFrom;
    private int stareTicks;

    public void reset() {
        act = Act.NONE;
        with = null;
        stareFrom = null;
    }

    public void timers() {
        if (supportCooldown > 0) supportCooldown--;
    }

    public String describe() {
        return switch (act) {
            case GREET -> "saying hi";
            case WAVE -> "waving";
            case HANG -> "hanging out";
            default -> "";
        };
    }

    // --- in a fight ------------------------------------------------------------------------------

    /**
     * A mate next to us is about to die: splash a healing potion at their feet
     * (it heals us both if we stand close). @return true if it used the hands
     */
    public boolean support(Ctx c) {
        if (supportCooldown > 0 || !c.has(Style.TEAMWORK) || !c.has(Style.HEAL_POTS)) return false;
        if (c.hp() < 12 || count(c, Gear.SPLASH_HEAL) < 2) return false;
        for (Bot m : Squads.mates(c.bot, 4)) {
            BotPlayer mp = m.entity();
            if (mp.getHealth() + mp.getAbsorptionAmount() >= 8) continue;
            if (!c.body.equip(Gear.SPLASH_HEAL)) return false;
            c.aim.snap(c.body, mp.position());
            c.body.use(InteractionHand.MAIN_HAND);
            supportCooldown = 100;
            c.brain.note("healed " + m.name);
            return true;
        }
        return false;
    }

    // --- between fights ----------------------------------------------------------------------------

    private static final Predicate<ItemStack>[] SHARE = share();

    @SuppressWarnings("unchecked")
    private static Predicate<ItemStack>[] share() {
        return new Predicate[]{Gear.TOTEM, Gear.GAPPLE, Gear.FOOD, Gear.ARROW, Nav.BUILDING_BLOCK, Gear.SPLASH_HEAL,
                Gear.PEARL, Gear.WIND_CHARGE, Gear.COBWEB};
    }

    /** How many of each we always keep for ourselves before giving any away. */
    private static final int[] KEEP = {1, 3, 8, 16, 32, 2, 4, 8, 6};
    /** The most we hand over at once. */
    private static final int[] MAX_GIVE = {1, 2, 16, 32, 32, 2, 4, 8, 4};

    /** Toss a mate with none of something some of our spare. @return true on a toss */
    public boolean shareGear(Ctx c) {
        if (--shareTimer > 0 || !c.has(Style.TEAMWORK)) return false;
        shareTimer = 100;
        for (Bot m : Squads.mates(c.bot, 5)) {
            BotPlayer mp = m.entity();
            if (giveArmour(c, m, mp)) return true;
            for (int k = 0; k < SHARE.length; k++) {
                Predicate<ItemStack> kind = SHARE[k];
                int mine = count(c.self(), kind);
                if (mine <= KEEP[k] || count(mp, kind) > 0) continue;
                int slot = c.body.anywhere(kind);
                if (slot < 0) continue;
                ItemStack stack = c.body.inv().getItem(slot);
                int give = Math.min(stack.getCount(), Math.min(MAX_GIVE[k], Math.max(1, (mine - KEEP[k]) / 2)));
                c.aim.snap(c.body, mp.getEyePosition());
                ItemStack out = stack.split(give);
                var e = c.self().drop(out, false, true);
                if (e != null) {
                    e.setTarget(mp.getUUID());
                    e.setPickUpDelay(10);
                    GIFTS.put(e, mp.getUUID());
                }
                c.body.swing();
                c.brain.note("gave " + m.name + " " + give + " " + out.getHoverName().getString().toLowerCase());
                return true;
            }
        }
        return false;
    }

    /** A mate is missing a piece of armour we carry a spare of: toss it over (they put it on themselves). */
    private boolean giveArmour(Ctx c, Bot m, BotPlayer mp) {
        var inv = c.body.inv();
        for (int i = 0; i < 36; i++) {
            ItemStack it = inv.getItem(i);
            if (it.isEmpty() || !it.has(net.minecraft.core.component.DataComponents.EQUIPPABLE)) continue;
            net.minecraft.world.entity.EquipmentSlot slot = c.self().getEquipmentSlotForItem(it);
            if (slot.getType() != net.minecraft.world.entity.EquipmentSlot.Type.HUMANOID_ARMOR) continue;
            if (Gear.ELYTRA.test(it)) continue;
            if (!mp.getItemBySlot(slot).isEmpty()) continue;
            c.aim.snap(c.body, mp.getEyePosition());
            ItemStack out = it.split(1);
            var e = c.self().drop(out, false, true);
            if (e != null) {
                e.setTarget(mp.getUUID());
                e.setPickUpDelay(10);
                GIFTS.put(e, mp.getUUID());
            }
            c.body.swing();
            c.brain.note("gave " + m.name + " a spare " + out.getHoverName().getString().toLowerCase());
            return true;
        }
        return false;
    }

    /**
     * Social moments while roaming or idle.
     * @return true while one is playing out (it owns the body)
     */
    public boolean social(Ctx c) {
        if (!c.has(Style.SOCIAL)) return false;
        var self = c.self();
        long now = c.tick;
        if (act != Act.NONE) return play(c);
        // Someone staring at us for a second: look back, sometimes wave.
        // Every 5 ticks: the nearest-player search walks the whole player list (bots included).
        Player near = (now % 5) == (self.getId() % 5) ? self.level().getNearestPlayer(self, 6) : stareFrom;
        if (near != null && near.isAlive() && near.distanceToSqr(self) < 36 && !(near instanceof BotPlayer) && !near.isSpectator()) {
            Vec3 look = near.getViewVector(1f);
            Vec3 to = self.getEyePosition().subtract(near.getEyePosition()).normalize();
            if (look.dot(to) > 0.97) {
                if (near == stareFrom) stareTicks += (now % 5) == (self.getId() % 5) ? 5 : 0;
                else {
                    stareFrom = near;
                    stareTicks = 0;
                }
                if (stareTicks > 20 && !recently(near.getUUID(), now, 600)) {
                    greeted.put(near.getUUID(), now);
                    start(c, Act.WAVE, 30, null);
                    stareFrom = near;
                    return true;
                }
            } else {
                stareTicks = 0;
            }
        }
        if (--socialTimer > 0) return false;
        socialTimer = 60 + self.getRandom().nextInt(80);
        if (greeted.size() > 64) greeted.values().removeIf(t -> now - t > 2400);
        for (BotPlayer other : self.level().getEntitiesOfClass(BotPlayer.class, self.getBoundingBox().inflate(7, 2, 7))) {
            if (other == self || !other.isAlive() || other.bot() == null || recently(other.getUUID(), now, 1800)) continue;
            if (!self.hasLineOfSight(other)) continue;
            greeted.put(other.getUUID(), now);
            boolean friend = Squads.allied(c.bot, other);
            if (friend && c.chance(0.35f)) start(c, Act.HANG, 100 + self.getRandom().nextInt(120), other);
            else if (c.chance(0.6f)) start(c, Act.GREET, 24, other);
            return act != Act.NONE;
        }
        return false;
    }

    private boolean recently(UUID id, long now, int ticks) {
        Long t = greeted.get(id);
        return t != null && now - t < ticks;
    }

    private void start(Ctx c, Act a, int ticks, BotPlayer other) {
        act = a;
        actTicks = ticks;
        with = other;
        if (a == Act.GREET) c.brain.note("saying hi to " + other.getName().getString());
    }

    private boolean play(Ctx c) {
        if (--actTicks <= 0 || c.self().isInWater()) {
            act = Act.NONE;
            return false;
        }
        var body = c.body;
        switch (act) {
            case WAVE -> {
                if (stareFrom == null || !stareFrom.isAlive()) {
                    act = Act.NONE;
                    return false;
                }
                body.stop();
                lookAt(c, stareFrom.getEyePosition());
                // Two quick swings, then a crouch - the universal "hi".
                if (actTicks == 22 || actTicks == 17) body.swing();
                body.sneak(actTicks < 10 && actTicks > 4);
            }
            case GREET -> {
                if (with == null || !with.isAlive()) {
                    act = Act.NONE;
                    return false;
                }
                body.stop();
                lookAt(c, with.getEyePosition());
                body.sneak((actTicks / 3) % 2 == 0 && actTicks < 18);
            }
            case HANG -> {
                if (with == null || !with.isAlive() || with.distanceTo(c.self()) > 16) {
                    act = Act.NONE;
                    return false;
                }
                if (with.distanceTo(c.self()) > 2.8) {
                    c.nav.moveTo(body, with.position(), false, true);
                } else {
                    body.stop();
                    if (actTicks % 40 < 25) lookAt(c, with.getEyePosition());
                    if (c.chance(0.01f)) body.jump();
                }
            }
            default -> {
            }
        }
        return true;
    }

    private static void lookAt(Ctx c, Vec3 at) {
        float[] r = c.body.rotationTo(at);
        c.body.look(c.body.yaw() + Mth.wrapDegrees(r[0] - c.body.yaw()) * 0.3f, c.body.pitch() + (r[1] - c.body.pitch()) * 0.3f);
    }

    private static int count(Ctx c, Predicate<ItemStack> kind) {
        return count(c.self(), kind);
    }

    private static int count(Player p, Predicate<ItemStack> kind) {
        int n = 0;
        var inv = p.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getItem(i);
            if (!s.isEmpty() && kind.test(s)) n += s.getCount();
        }
        if (kind.test(p.getOffhandItem())) n += p.getOffhandItem().getCount();
        return n;
    }
}
