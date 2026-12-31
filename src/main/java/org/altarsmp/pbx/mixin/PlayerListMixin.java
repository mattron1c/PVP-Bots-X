package org.altarsmp.pbx.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.players.PlayerList;
import org.altarsmp.pbx.PbxMod;
import org.altarsmp.pbx.core.BotPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Lets the server owner hide "Bot joined the game" lines (config: joinMessages). */
@Mixin(PlayerList.class)
public abstract class PlayerListMixin {

    @WrapOperation(method = "placeNewPlayer",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/server/players/PlayerList;broadcastSystemMessage(Lnet/minecraft/network/chat/Component;Z)V"))
    private void pbx$maybeHideJoin(PlayerList list, Component message, boolean overlay, Operation<Void> original,
                                   Connection connection, ServerPlayer player, CommonListenerCookie cookie) {
        if (player instanceof BotPlayer && !PbxMod.config().joinMessages) {
            return;
        }
        original.call(list, message, overlay);
    }
}
