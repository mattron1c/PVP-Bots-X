package org.altarsmp.pbx.mixin;

import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import org.altarsmp.pbx.client.Badges;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The client logo in front of a bot's name tag. */
@Mixin(EntityRenderer.class)
public abstract class NameTagMixin {

    @Inject(method = "getNameTag", at = @At("RETURN"), cancellable = true)
    private void pbx$badge(Entity entity, CallbackInfoReturnable<Component> cir) {
        if (Badges.none()) return;
        Component with = Badges.decorate(entity.getUUID(), cir.getReturnValue());
        if (with != null) cir.setReturnValue(with);
    }
}
