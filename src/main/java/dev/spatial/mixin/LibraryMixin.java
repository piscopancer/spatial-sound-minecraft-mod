package dev.spatial.mixin;

import dev.spatial.Effects;
import com.mojang.blaze3d.audio.Library;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Library.class)
abstract class LibraryMixin {
    @Inject(method="init",at=@At("HEAD"))
    private void spatial$reset(String device,boolean hrtf,CallbackInfo ci){Effects.newContext();}
}
