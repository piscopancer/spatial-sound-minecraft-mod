package dev.spatial.mixin;

import dev.spatial.*;
import net.minecraft.world.phys.Vec3;
import com.mojang.blaze3d.audio.Channel;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Channel.class)
abstract class ChannelMixin implements Response.Output {
    @Shadow @Final private int source;
    @Unique private final Effects spatial$fx=new Effects();
    @Unique private Response.Route spatial$lastRoute;
    @Unique private long spatial$lastTrace;
    @Unique private boolean spatial$muted;

    public void spatial$traceSound(Response r,com.mojang.blaze3d.audio.ListenerTransform listener,Vec3 src,
                                   net.minecraft.resources.ResourceLocation sound,long tick){
        long now=System.nanoTime();
        boolean muted=r.gain()==0;
        if(spatial$lastRoute==r.route() && spatial$muted==muted && now-spatial$lastTrace<150_000_000L)return;
        spatial$lastRoute=r.route();
        spatial$muted=muted;
        spatial$lastTrace=now;
        Vec3 ear=listener.position();
        Vec3 target=r.position().subtract(ear).normalize();
        Vec3 applied=spatial$fx.appliedPosition();
        Vec3 actual=(applied==null?src:applied).subtract(ear).normalize();
        com.mojang.logging.LogUtils.getLogger().info(
            "[RecordTrace] Spatial channel={} route={} targetGain={} high={} send={} ear={} source={} tick={} sound={} forward={} targetDir={} actualDir={} panTarget={} panActual={} appliedGain={} decay={} delay={}",
            source,r.route(),r.gain(),r.high(),r.send(),ear,src,tick,sound,listener.forward(),target,actual,
            target.dot(listener.right()),actual.dot(listener.right()),applied==null?1:spatial$fx.appliedGain(),r.decay(),r.delay());
    }

    public void spatial$apply(Response r,Vec3 original){
        spatial$fx.apply(source,r,original);
    }
    public void spatial$frame(Vec3 ear,long now){
        spatial$fx.frame(source,ear,now);
    }
    @Inject(method="destroy",at=@At("HEAD"))
    private void spatial$release(CallbackInfo ci){spatial$fx.release(source);}
}
