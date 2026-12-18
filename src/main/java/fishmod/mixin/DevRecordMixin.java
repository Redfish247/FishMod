package fishmod.mixin;

import fishmod.utils.debug.DevReload;
import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import net.minecraft.network.PacketDecoder;
import net.minecraft.network.ProtocolInfo;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

@Mixin(PacketDecoder.class)
public class DevRecordMixin {
    @Shadow @Final private ProtocolInfo<?> protocolInfo;

    @Inject(method = "decode", at = @At("HEAD"))
    private void fishmod$record(ChannelHandlerContext ctx, ByteBuf in, List<Object> out, CallbackInfo ci) {
        try {
            DevReload.frame(protocolInfo.id(), protocolInfo.flow(), in, ctx.channel());
        } catch (Throwable ignored) {
        }
    }
}
