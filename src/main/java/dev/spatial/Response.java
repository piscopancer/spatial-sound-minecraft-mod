package dev.spatial;

import net.minecraft.world.phys.Vec3;

public record Response(float gain,float high,float send,float decay,float delay,float scatter,Vec3 position,Route route) {
    public enum Route { DIRECT, INDIRECT, REFLECTED, PENDING, NO_PATH, SKIPPED }
    public interface Output {
        void spatial$traceSound(Response r,com.mojang.blaze3d.audio.ListenerTransform listener,Vec3 src,
                                net.minecraft.resources.ResourceLocation sound,long tick);
        void spatial$apply(Response r, Vec3 original);
        void spatial$frame(Vec3 ear,long now);
    }
}
