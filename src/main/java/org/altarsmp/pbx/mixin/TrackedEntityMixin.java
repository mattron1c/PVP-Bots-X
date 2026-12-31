package org.altarsmp.pbx.mixin;

import net.minecraft.server.level.ServerPlayer;
import org.altarsmp.pbx.core.BotPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Who can see whom is worked out for every pair of players; a bot never sees anything, so its half is skipped. */
@Mixin(targets = "net.minecraft.server.level.ChunkMap$TrackedEntity")
public abstract class TrackedEntityMixin {

    @Inject(method = "updatePlayer", at = @At("HEAD"), cancellable = true)
    private void pbx$botsWatchNobody(ServerPlayer viewer, CallbackInfo ci) {
        if (viewer instanceof BotPlayer) ci.cancel();
    }
}
