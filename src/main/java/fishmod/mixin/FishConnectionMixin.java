package fishmod.mixin;

import fishmod.utils.events.FishEvents;
import fishmod.utils.events.interfaces.ServerTickHook;
import io.netty.channel.ChannelHandlerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundPingPacket;
import net.minecraft.network.protocol.ping.ClientboundPongResponsePacket;
import net.minecraft.util.Util;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Connection.class)
public class FishConnectionMixin {

    @Inject(method = "channelRead0(Lio/netty/channel/ChannelHandlerContext;Lnet/minecraft/network/protocol/Packet;)V", at = @At(value = "INVOKE", target = "Lnet/minecraft/network/Connection;genericsFtw(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;)V"), order = 0)
    private void channelRead0(ChannelHandlerContext channelHandlerContext, Packet<?> packet, CallbackInfo ci) {
        try {
            if (packet instanceof ClientboundPongResponsePacket pong) {
                fishmod.utils.PingTracker.pushRtt(Util.getMillis() - pong.time());
            }
        } catch (Throwable t) {
            fishmod.utils.debug.FishDiag.fail("FishConnectionMixin.1", "ping rtt tracking failed", t);
        }

        fishmod.utils.debug.DevReload.packet(packet);
        boolean serverTick = packet instanceof ClientboundPingPacket ping && ping.getId() != 0;
        boolean wanted;
        try {
            wanted = fishmod.utils.events.PacketFilter.wanted(packet);
        } catch (Throwable t) {
            fishmod.utils.debug.FishDiag.fail("FishConnectionMixin.3", "packet gate threw on netty packet=" + packet.getClass().getSimpleName(), t);
            wanted = false;
        }
        if (!serverTick && !wanted) return;
        boolean dispatch = wanted;

        Minecraft.getInstance().execute(() -> {
            try {
                if (serverTick) FishEvents.serverTick.invoke(ServerTickHook::onServerTick);
                if (dispatch) FishEvents.packet.invoke(packetEvent -> packetEvent.onPacket(packet));
            } catch (Throwable t) {
                fishmod.utils.debug.FishDiag.fail("FishConnectionMixin.2", "packet/server-tick event dispatch failed packet=" + packet.getClass().getSimpleName(), t);
            }
        });
    }
}
