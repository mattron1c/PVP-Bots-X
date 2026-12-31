package org.altarsmp.pbx.core;

import com.mojang.authlib.GameProfile;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.ChatVisiblity;
import net.minecraft.world.phys.Vec3;
import org.altarsmp.pbx.PbxMod;
import org.altarsmp.pbx.bot.Bot;

/**
 * The bot's body: a genuine {@link ServerPlayer}. Real hitbox, knockback, crits,
 * cooldowns, inventory, tab entry - every other mod sees a player.
 *
 * <p>Lessons carried over from the Paper plugin:
 * <ul>
 *   <li>{@code ServerPlayer.tick()} does not run physics; {@code doTick()} does, and
 *       normally the packet listener calls it. We call it here.</li>
 *   <li>Fall distance for players comes from movement packets. We feed the same
 *       {@code doCheckFallDamage} call the packet handler makes, so bots now take
 *       real fall damage and get real crits / mace smashes.</li>
 *   <li>{@code getKnownMovement} is what the mace and spear read for a player's
 *       speed; for a bot it is the real per-tick step.</li>
 * </ul>
 */
public final class BotPlayer extends ServerPlayer {

    public static final int ALL_SKIN_LAYERS = 0x7F;

    private Bot bot;
    private Vec3 lastStep = Vec3.ZERO;
    private double chunkX;
    private double chunkZ;

    public BotPlayer(MinecraftServer server, ServerLevel level, GameProfile profile, int viewDistance) {
        super(server, level, profile, info(viewDistance));
    }

    public static ClientInformation info(int viewDistance) {
        return new ClientInformation("en_us", Math.max(2, Math.min(10, viewDistance)), ChatVisiblity.HIDDEN,
                false, ALL_SKIN_LAYERS, HumanoidArm.RIGHT, false, true, ParticleStatus.MINIMAL);
    }

    public void bind(Bot bot) {
        this.bot = bot;
    }

    public Bot bot() {
        return bot;
    }

    @Override
    public void tick() {
        if (tickCount % 10 == 0) {
            connection.resetPosition();
            // Only when it has gone somewhere: updating the chunk map is not free with hundreds of bots.
            if (distanceToSqr(chunkX, getY(), chunkZ) > 1 || tickCount % 200 == 0) {
                chunkX = getX();
                chunkZ = getZ();
                level().getChunkSource().move(this);
            }
        }
        Vec3 before = position();
        try {
            if (bot != null && isAlive()) {
                bot.brain().tick();
            }
        } catch (Throwable t) {
            if (tickCount % 200 == 0) PbxMod.LOG.warn("PBX brain tick failed for {}", getGameProfile().name(), t);
        }
        // Nobody near, standing still, nothing happening to it: a quarter of the physics is plenty.
        if (bot != null && bot.brain().resting() && onGround() && hurtTime == 0 && !isOnFire() && getHealth() >= getMaxHealth()
                && getDeltaMovement().horizontalDistanceSqr() < 1.0E-4 && (tickCount + getId() & 3) != 0) {
            lastStep = Vec3.ZERO;
            return;
        }
        super.tick();
        try {
            doTick();
            Vec3 after = position();
            lastStep = after.subtract(before);
            if (PbxMod.config().botFallDamage) {
                doCheckFallDamage(lastStep.x, lastStep.y, lastStep.z, onGround());
            } else {
                // Keep fall distance honest for crits and the mace even without damage.
                if (onGround()) fallDistance = 0;
                else if (lastStep.y < 0) fallDistance -= lastStep.y;
            }
        } catch (Throwable t) {
            if (tickCount % 200 == 0) PbxMod.LOG.warn("PBX bot tick failed for {}", getGameProfile().name(), t);
        }
    }

    @Override
    public boolean causeFallDamage(double distance, float multiplier, DamageSource source) {
        if (!PbxMod.config().botFallDamage) return false;
        return super.causeFallDamage(distance, multiplier, source);
    }

    /** The locator bar compares every player with every other one on every step. Bots have no screen to show it on. */
    @Override public boolean isReceivingWaypoints() { return false; }

    /** Nothing listens to a bot's inventory: no screen to keep in step. */
    @Override public void initInventoryMenu() { }

    @Override public Vec3 getKnownMovement() { return lastStep; }
    @Override public boolean isEffectiveAi() { return true; }
    @Override public boolean isClientAuthoritative() { return false; }
    @Override public boolean canSimulateMovement() { return true; }

    /** In a big crowd everyone shoves everyone: every other tick looks the same and costs half. */
    @Override
    protected void pushEntities() {
        if ((tickCount + getId() & 1) == 0 && (org.altarsmp.pbx.ai.Budget.strain() > 0 || PbxMod.bots().count() > 60)) return;
        super.pushEntities();
    }

    /** A kit on the ground is up to forty stacks. After a big fight that is thousands of items, so they go sooner. */
    @Override
    public net.minecraft.world.entity.item.ItemEntity drop(net.minecraft.world.item.ItemStack stack, boolean scatter, boolean thrown) {
        var item = super.drop(stack, scatter, thrown);
        int seconds = PbxMod.config().botDropSeconds;
        if (item != null && isDeadOrDying() && seconds > 0 && seconds < 300) item.age = 6000 - seconds * 20;
        return item;
    }

    public void revive() {
        unsetRemoved();
    }

    @Override
    public void die(DamageSource source) {
        if (!PbxMod.config().dropsOnDeath) {
            getInventory().clearContent();
            setExperienceLevels(0);
            setExperiencePoints(0);
        }
        super.die(source);
        if (bot != null) PbxMod.bots().onBotDeath(bot, source);
    }
}
