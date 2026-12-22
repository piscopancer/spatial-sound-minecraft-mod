package dev.spatial;

import dev.isxander.yacl3.api.*;
import dev.isxander.yacl3.api.controller.*;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.client.gui.screens.Screen;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.common.ModConfigSpec;

@Mod(value="spatial_sound",dist=Dist.CLIENT)
public final class Client {
    private static final ModConfigSpec.Builder b = new ModConfigSpec.Builder();
    public static final ModConfigSpec.BooleanValue enabled = b.define("enabled",true);
    private static final int MAX_SHADOW=200;
    public static final ModConfigSpec.IntValue shadow=b.defineInRange("shadow",100,0,MAX_SHADOW),
        bend=b.defineInRange("bend",100,0,100), wet=b.defineInRange("wet",75,0,150),
        budget=b.defineInRange("budget",4,1,16);    private static final ModConfigSpec spec = b.build();
    public static boolean active() { return spec.isLoaded() && enabled.get() && !net.neoforged.fml.ModList.get().isLoaded("sound_physics_remastered"); }


    public Client(ModContainer mod) {
        mod.registerConfig(ModConfig.Type.CLIENT,spec);
        mod.registerExtensionPoint(IConfigScreenFactory.class,(IConfigScreenFactory)(m,p)->screen(p));
    }
    private static Component text(String key) { return Component.translatable("spatial_sound."+key); }
    private static OptionDescription help(String key,Component initial) {
        return OptionDescription.of(Component.translatable("editGamerule.default",initial)
            .withStyle(ChatFormatting.GOLD),Component.empty(),text(key+".help"));
    }
    private static Option<Boolean> toggle(String key,ModConfigSpec.BooleanValue value) {
        return Option.<Boolean>createBuilder().name(text(key))
            .description(help(key,Component.translatable(value.getDefault()?"options.on":"options.off")))
            .binding(value.getDefault(),value::get,value::set)
            .controller(o->BooleanControllerBuilder.create(o).coloured(true).onOffFormatter()).build();
    }
    private static Option<Integer> slider(String key,ModConfigSpec.IntValue value,int min,int max,int step) {
        java.util.function.Function<Integer,Component> fmt = i -> value==budget ?
            Component.translatable("spatial_sound.unit",i) : Component.literal(i+"%");
        return Option.<Integer>createBuilder().name(text(key))
            .description(help(key,fmt.apply(value.getDefault())))
            .binding(value.getDefault(),value::get,value::set)
            .controller(o->IntegerSliderControllerBuilder.create(o).range(min,max).step(step)
                .formatValue(fmt::apply)).build();
    }
    private static Screen screen(Screen parent) {
        return YetAnotherConfigLib.createBuilder().title(Component.literal("Spatial Sound"))
            .category(ConfigCategory.createBuilder().name(text("space"))
                .group(OptionGroup.createBuilder().name(text("general"))
                    .option(toggle("enabled",enabled)).option(slider("wet",wet,0,150,5)).build())
                .group(OptionGroup.createBuilder().name(text("paths"))
                    .option(slider("shadow",shadow,0,MAX_SHADOW,5)).option(slider("bend",bend,0,100,5)).build()).build())
            .category(ConfigCategory.createBuilder().name(text("performance"))
                .group(OptionGroup.createBuilder().name(text("updates"))
                    .option(slider("budget",budget,1,16,1)).build()).build())
            .save(spec::save).build().generateScreen(parent);
    }
}
