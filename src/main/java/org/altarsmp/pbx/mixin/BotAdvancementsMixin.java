package org.altarsmp.pbx.mixin;

import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.server.PlayerAdvancements;
import net.minecraft.server.level.ServerPlayer;
import org.altarsmp.pbx.core.BotPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Bots earn no advancements: a freshly kitted army would fill the chat with them. */
@Mixin(PlayerAdvancements.class)
public abstract class BotAdvancementsMixin {

    @Shadow
    private ServerPlayer player;

    @Inject(method = "award", at = @At("HEAD"), cancellable = true)
    private void pbx$notForBots(AdvancementHolder holder, String criterion, CallbackInfoReturnable<Boolean> cir) {
        if (player instanceof BotPlayer) cir.setReturnValue(false);
    }
}
