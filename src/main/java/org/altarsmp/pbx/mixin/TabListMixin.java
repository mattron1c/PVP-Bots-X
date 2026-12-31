package org.altarsmp.pbx.mixin;

import net.minecraft.client.gui.components.PlayerTabOverlay;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;
import org.altarsmp.pbx.client.Badges;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The client logo in front of a bot's name in the tab list. */
@Mixin(PlayerTabOverlay.class)
public abstract class TabListMixin {

    @Inject(method = "getNameForDisplay", at = @At("RETURN"), cancellable = true)
    private void pbx$badge(PlayerInfo info, CallbackInfoReturnable<Component> cir) {
        if (Badges.none()) return;
        Component with = Badges.decorate(info.getProfile().id(), cir.getReturnValue());
        if (with != null) cir.setReturnValue(with);
    }
}
