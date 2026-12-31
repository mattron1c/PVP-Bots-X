package org.altarsmp.pbx.core;

import net.minecraft.network.Connection;
import net.minecraft.network.DisconnectionDetails;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.entity.Relative;

import java.util.Set;

/** Game packet listener for a bot: never times out, never sends, follows teleports. */
public final class FakeListener extends ServerGamePacketListenerImpl {

    public FakeListener(MinecraftServer server, Connection connection, ServerPlayer player, CommonListenerCookie cookie) {
        super(server, connection, player, cookie);
    }

    @Override protected void keepConnectionAlive() { }

    /** A believable ping in the tab list instead of the 0 ms no real player has. */
    @Override
    public int latency() {
        return player instanceof BotPlayer b && b.bot() != null && org.altarsmp.pbx.PbxMod.config().fakePing ? b.bot().ping : 0;
    }
    @Override public void send(Packet<?> packet) { }

    @Override
    public void disconnect(Component reason) {
        // Kicks (e.g. /kick, ban) remove the bot through the manager instead.
        if (player instanceof BotPlayer bot) {
            player.level().getServer().execute(() -> org.altarsmp.pbx.PbxMod.bots().despawn(bot.bot(), true));
        }
    }

    @Override
    public void disconnect(DisconnectionDetails details) {
        disconnect(details.reason());
    }

    @Override
    public void teleport(PositionMoveRotation pos, Set<Relative> relatives) {
        super.teleport(pos, relatives);
        // A real client would confirm the teleport; do it on its behalf.
        resetPosition();
        player.level().getChunkSource().move(player);
    }
}
