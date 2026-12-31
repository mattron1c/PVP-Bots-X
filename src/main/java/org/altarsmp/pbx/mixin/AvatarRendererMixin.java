package org.altarsmp.pbx.mixin;

import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.world.entity.Avatar;
import org.altarsmp.pbx.client.FarBots;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Bots in the distance keep their body and lose everything on top of it. */
@Mixin(AvatarRenderer.class)
public abstract class AvatarRendererMixin {

    @Inject(method = "extractRenderState(Lnet/minecraft/world/entity/Avatar;Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;F)V", at = @At("TAIL"))
    private void pbx$far(Avatar entity, AvatarRenderState state, float partial, CallbackInfo ci) {
        boolean bare = FarBots.bare(entity, state.distanceToCameraSq);
        ((FarBots.Flag) state).pbx$bare(bare);
        if (bare) state.showHat = state.showJacket = state.showLeftPants = state.showRightPants = state.showLeftSleeve = state.showRightSleeve = state.showCape = false;
    }

    @Inject(method = "shouldRenderLayers(Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;)Z", at = @At("HEAD"), cancellable = true)
    private void pbx$noLayers(AvatarRenderState state, CallbackInfoReturnable<Boolean> cir) {
        if (((FarBots.Flag) state).pbx$bare()) cir.setReturnValue(false);
    }
}
