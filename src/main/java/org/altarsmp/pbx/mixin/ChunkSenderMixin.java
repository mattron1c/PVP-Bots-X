package org.altarsmp.pbx.mixin;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.PlayerChunkSender;
import org.altarsmp.pbx.core.BotPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Packing up chunks for somebody without a screen is the slow part of spawning an army. */
@Mixin(PlayerChunkSender.class)
public abstract class ChunkSenderMixin {

    @Inject(method = "sendNextChunks", at = @At("HEAD"), cancellable = true)
    private void pbx$notForBots(ServerPlayer player, CallbackInfo ci) {
        if (player instanceof BotPlayer) ci.cancel();
    }
}
