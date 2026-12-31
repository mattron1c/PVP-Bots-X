package org.altarsmp.pbx.mixin;

import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerPlayer;
import org.altarsmp.pbx.core.BotPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Bots have no client: every entity spawn, move and block-change packet the
 * server builds for them is thrown away by the fake connection. Telling the
 * chunk map a bot tracks no chunks stops those packets being built at all -
 * per bot, per entity, every tick. The bot still loads and ticks chunks
 * around it like any player; its AI reads the world directly.
 */
@Mixin(ChunkMap.class)
public abstract class ChunkMapMixin {

    @Inject(method = "isChunkTracked", at = @At("HEAD"), cancellable = true)
    private void pbx$botsTrackNothing(ServerPlayer player, int x, int z, CallbackInfoReturnable<Boolean> cir) {
        if (player instanceof BotPlayer) cir.setReturnValue(false);
    }

    /** Mob spawning walks every chunk near every player. A hundred bots would mean a hundred players' worth of it. */
    @Inject(method = "playerIsCloseEnoughForSpawning", at = @At("HEAD"), cancellable = true)
    private void pbx$botsBringNoMobs(ServerPlayer player, net.minecraft.world.level.ChunkPos pos, CallbackInfoReturnable<Boolean> cir) {
        if (player instanceof BotPlayer && !org.altarsmp.pbx.PbxMod.config().botsWakeMobs) cir.setReturnValue(false);
    }
}
