package org.altarsmp.pbx.mixin;

import net.minecraft.advancements.triggers.SimpleCriterionTrigger;
import net.minecraft.server.level.ServerPlayer;
import org.altarsmp.pbx.core.BotPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.Predicate;

/** Every hit, meal and item change is checked against every advancement; for bots that is wasted work. */
@Mixin(SimpleCriterionTrigger.class)
public abstract class CriterionTriggerMixin {

    @Inject(method = "trigger", at = @At("HEAD"), cancellable = true)
    private void pbx$notForBots(ServerPlayer player, Predicate<?> matches, CallbackInfo ci) {
        if (player instanceof BotPlayer) ci.cancel();
    }
}
