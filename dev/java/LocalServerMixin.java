package dev.spatial.mixin;

import com.google.common.util.concurrent.ThreadFactoryBuilder;
import io.netty.channel.DefaultEventLoopGroup;
import java.util.function.Supplier;
import net.minecraft.server.network.ServerConnectionListener;
import net.neoforged.fml.util.thread.SidedThreadGroups;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

// Dev only. LocalServerChannel needs no selector or TCP loopback socket.
@Mixin(ServerConnectionListener.class)
abstract class LocalServerMixin {
    @Unique
    private static final DefaultEventLoopGroup spatial_sound$localIo =
        new DefaultEventLoopGroup(2, new ThreadFactoryBuilder()
            .setThreadFactory(SidedThreadGroups.SERVER)
            .setNameFormat("Netty Local Server IO #%d").setDaemon(true).build());

    @Redirect(method = "startMemoryChannel", at = @At(value = "INVOKE",
        target = "Ljava/util/function/Supplier;get()Ljava/lang/Object;"))
    private Object spatial_sound$memoryOnly(Supplier<?> unused) {
        return spatial_sound$localIo;
    }
}


