package org.altarsmp.pbx.core;

import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelPipeline;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.network.Connection;
import net.minecraft.network.DisconnectionDetails;
import net.minecraft.network.PacketListener;
import net.minecraft.network.ProtocolInfo;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;

import java.net.InetSocketAddress;

/**
 * A connection with no socket. Every outbound packet is dropped here instead of
 * piling up in the embedded channel's outbound queue (which is what leaks memory
 * in naive fake-player implementations).
 */
public final class FakeConnection extends Connection {

    public FakeConnection() {
        super(PacketFlow.SERVERBOUND);
        this.channel = new EmbeddedChannel();
        this.address = new InetSocketAddress("127.0.0.1", 0);
    }

    @Override public void send(Packet<?> packet) { }
    @Override public void send(Packet<?> packet, ChannelFutureListener listener) { }
    @Override public void send(Packet<?> packet, ChannelFutureListener listener, boolean flush) { }
    @Override public void flushChannel() { }
    @Override public <T extends PacketListener> void setupInboundProtocol(ProtocolInfo<T> info, T listener) { }
    @Override public void setupOutboundProtocol(ProtocolInfo<?> info) { }
    @Override public void setListenerForServerboundHandshake(PacketListener listener) { }
    @Override public void configurePacketHandler(ChannelPipeline pipeline) { }
    @Override public boolean isConnected() { return true; }
    @Override public boolean isMemoryConnection() { return false; }
    @Override public void tick() { }
    @Override public void disconnect(Component reason) { }
    @Override public void disconnect(DisconnectionDetails details) { }
    @Override public void setReadOnly() { }
    @Override public void handleDisconnection() { }
}
