package org.altarsmp.pbx.mixin;

import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import org.altarsmp.pbx.client.FarBots;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/** Room for one more flag on a player's render state. */
@Mixin(AvatarRenderState.class)
public abstract class AvatarStateMixin implements FarBots.Flag {
    @Unique
    private boolean pbx$bareBody;

    @Override
    public void pbx$bare(boolean bare) {
        pbx$bareBody = bare;
    }

    @Override
    public boolean pbx$bare() {
        return pbx$bareBody;
    }
}
