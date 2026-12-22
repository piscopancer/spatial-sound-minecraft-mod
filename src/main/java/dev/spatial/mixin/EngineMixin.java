package dev.spatial.mixin;

import java.util.*;
import dev.spatial.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.*;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(SoundEngine.class)
abstract class EngineMixin {
    // Sample one start per sound ID in ten client ticks, with a bounded set
    // even when a mod generates many distinct events in the same frame.
    @Unique private final Map<net.minecraft.resources.ResourceLocation,Integer> spatial$samples=new HashMap<>();
    @Unique private int spatial$traceTick;

    @Unique private boolean spatial$sample(net.minecraft.resources.ResourceLocation sound){
        return spatial$samples.size()<4 && spatial$samples.putIfAbsent(sound,spatial$traceTick)==null;
    }

    @Shadow @Final private Map<SoundInstance,ChannelAccess.ChannelHandle> instanceToChannel;
    @Shadow @Final private ChannelAccess channelAccess;
    @Unique private final Set<ChannelAccess.ChannelHandle> spatial$history=Collections.newSetFromMap(new IdentityHashMap<>());
    @Unique private final Map<ChannelAccess.ChannelHandle,Long> spatial$traceTicks=new IdentityHashMap<>();
    @Unique private Scene spatial$scene=new Scene();
    @Unique private ClientLevel spatial$world;
    @Unique private int spatial$cursor, spatial$starts;

    @Unique private static boolean spatial$eligible(SoundInstance s){
        return !s.isRelative() && s.getAttenuation()==SoundInstance.Attenuation.LINEAR;
    }
    @Unique private Vec3 spatial$ear(){
        return ((SoundEngine)(Object)this).getListenerTransform().position();
    }
    @Unique private void spatial$update(SoundInstance s, ChannelAccess.ChannelHandle h, Vec3 ear, boolean starting){
        Vec3 src=new Vec3(s.getX(),s.getY(),s.getZ());
        if(spatial$world==null || !Client.active()){
            if(spatial$history.remove(h)) h.execute(c->((Response.Output)c).spatial$apply(null,src));
            return;
        }
        var sound=s.getLocation();
        boolean blast=sound.equals(net.minecraft.sounds.SoundEvents.GENERIC_EXPLODE.value().getLocation());
        boolean continuous=blast || s.getSource()==net.minecraft.sounds.SoundSource.RECORDS;
        long tick=spatial$world.getGameTime();
        Long previous=spatial$traceTicks.get(h);
        boolean due=previous==null || tick-previous>=(blast?5:20);
        boolean trace=continuous || (starting?spatial$sample(sound):previous!=null && due);
        StringBuilder geometry=trace && due?new StringBuilder():null;
        boolean detailed=!starting || spatial$starts++<Client.budget.get();
        Response result=spatial$scene.solve(spatial$world,ear,src,detailed,h,starting,geometry);
        if(geometry!=null){
            spatial$traceTicks.put(h,tick);
            com.mojang.logging.LogUtils.getLogger().info(
                "[RecordTrace] Geometry tick={} sound={} ear={} source={} route={} category={} volume={} pitch={} walls={}",
                tick,sound,ear,src,result.route(),s.getSource(),s.getVolume(),s.getPitch(),geometry);
        }
        spatial$history.add(h);
        var listener=trace?((SoundEngine)(Object)this).getListenerTransform():null;
        h.execute(c->{
            Response.Output output=(Response.Output)c;
            output.spatial$apply(result,src);
            if(trace)output.spatial$traceSound(result,listener,src,sound,tick);
        });
    }

    @Inject(method="updateSource",at=@At("TAIL"))
    private void spatial$frame(net.minecraft.client.Camera camera,CallbackInfo ci){
        if(spatial$history.isEmpty() || !camera.isInitialized())return;
        Vec3 ear=camera.getPosition();
        channelAccess.executeOnChannels(channels->{
            long now=System.nanoTime();
            channels.forEach(c->((Response.Output)c).spatial$frame(ear,now));
        });
    }

    @Inject(method="play",at=@At(value="INVOKE",target="Lnet/minecraft/client/sounds/ChannelAccess$ChannelHandle;execute(Ljava/util/function/Consumer;)V",ordinal=0,shift=At.Shift.AFTER))
    private void spatial$start(SoundInstance s,CallbackInfo ci){
        if(!Minecraft.getInstance().isSameThread() || !Client.active() || !spatial$eligible(s)) return;
        var h=instanceToChannel.get(s);
        var level=Minecraft.getInstance().level;
        if(h!=null && level!=null){
            if(level!=spatial$world){spatial$scene=new Scene(); spatial$world=level;}
            spatial$update(s,h,spatial$ear(),true);
        }
    }

    @Inject(method="stopAll",at=@At("HEAD"))
    private void spatial$clear(CallbackInfo ci){
        spatial$samples.clear();
        spatial$history.clear();
        spatial$traceTicks.clear();
        spatial$world=null;
        spatial$scene=new Scene();
    }

    @Inject(method="tickNonPaused",at=@At("TAIL"))
    private void spatial$tick(CallbackInfo ci){
        spatial$traceTick++;
        if(!spatial$samples.isEmpty())spatial$samples.values().removeIf(t->spatial$traceTick-t>=10);
        spatial$starts=0;
        if(!Client.active() && spatial$history.isEmpty())return;
        var level=Minecraft.getInstance().level;
        if(level!=spatial$world){spatial$scene=new Scene(); spatial$world=level;}
        Vec3 ear=spatial$ear();
        if(level!=null && Client.active()) spatial$scene.probe(level,ear);
        spatial$history.removeIf(ChannelAccess.ChannelHandle::isStopped);
        spatial$traceTicks.keySet().removeIf(ChannelAccess.ChannelHandle::isStopped);
        int n=instanceToChannel.size(), i=0;
        if(n==0){spatial$history.clear();return;}
        int budget=Client.active()?Client.budget.get():0;
        for(var e:instanceToChannel.entrySet()){
            boolean sample=Math.floorMod(i++-spatial$cursor,n)<budget;
            if((sample || budget==0 || level==null) && spatial$eligible(e.getKey()) && !e.getValue().isStopped())
                spatial$update(e.getKey(),e.getValue(),ear,false);
        }
        spatial$cursor=(spatial$cursor+budget)%n;
    }
}
