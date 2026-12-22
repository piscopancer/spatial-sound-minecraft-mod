import java.io.*;
import java.util.*;
import java.net.URL;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import org.spongepowered.asm.service.*;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.transformer.IMixinTransformerFactory;
import org.spongepowered.asm.launch.MixinBootstrap;
import org.spongepowered.asm.launch.platform.container.*;

/** Offline mixin smoke test against the actual mapped game and optional SPR jar. */
public class MixinCheck extends MixinServiceAbstract implements IClassProvider,IClassBytecodeProvider {
    public static class Properties implements IGlobalPropertyService {
        record Key(String name) implements IPropertyKey {}
        final Map<IPropertyKey,Object> map=new HashMap<>();
        public IPropertyKey resolveKey(String name){return new Key(name);}
        @SuppressWarnings("unchecked") public <T> T getProperty(IPropertyKey k){return (T)map.get(k);}
        public void setProperty(IPropertyKey k,Object v){map.put(k,v);}
        public <T> T getProperty(IPropertyKey k,T fallback){return map.containsKey(k)?getProperty(k):fallback;}
        public String getPropertyString(IPropertyKey k,String fallback){return Objects.toString(map.get(k),fallback);}
    }
    public MixinEnvironment.Phase getInitialPhase(){return MixinEnvironment.Phase.DEFAULT;}
    public String getName(){return "FarSoundCheck";}
    public boolean isValid(){return true;}
    public IClassProvider getClassProvider(){return this;}
    public IClassBytecodeProvider getBytecodeProvider(){return this;}
    public ITransformerProvider getTransformerProvider(){return null;}
    public IClassTracker getClassTracker(){return null;}
    public IMixinAuditTrail getAuditTrail(){return null;}
    public Collection<String> getPlatformAgents(){return List.of();}
    public IContainerHandle getPrimaryContainer(){return new ContainerHandleVirtual("check");}
    public InputStream getResourceAsStream(String s){return getClass().getClassLoader().getResourceAsStream(s);}
    public URL[] getClassPath(){return new URL[0];}
    public Class<?> findClass(String s)throws ClassNotFoundException{return findClass(s,false);}
    public Class<?> findAgentClass(String s,boolean init)throws ClassNotFoundException{return findClass(s,init);}
    public Class<?> findClass(String s,boolean init)throws ClassNotFoundException{return Class.forName(s,init,getClass().getClassLoader());}
    public ClassNode getClassNode(String s)throws IOException,ClassNotFoundException{return getClassNode(s,false);}
    public ClassNode getClassNode(String s,boolean run)throws IOException,ClassNotFoundException{return getClassNode(s,run,0);}
    public ClassNode getClassNode(String s,boolean run,int flags)throws IOException,ClassNotFoundException{
        try(var in=getResourceAsStream(s.replace('.','/')+".class")){
            if(in==null)throw new ClassNotFoundException(s);
            var node=new ClassNode();new ClassReader(in).accept(node,flags);return node;
        }
    }
    public static void main(String[] args)throws Exception{
        MixinBootstrap.init();
        MixinEnvironment.getCurrentEnvironment().setSide(MixinEnvironment.Side.CLIENT);
        
        var service=(MixinCheck)MixinService.getService();
        var transformer=service.getInternal(IMixinTransformerFactory.class).createTransformer();
        com.llamalad7.mixinextras.MixinExtrasBootstrap.init();
        boolean spr=args[0].equals("spr");
        String physics="com.sonicether.soundphysics.SoundPhysics";
        if((service.getResourceAsStream(physics.replace('.','/')+".class")!=null)!=spr)throw new AssertionError();
        Mixins.addConfiguration("spatial_sound.mixins.json"); if(!args[0].equals("solo")) Mixins.addConfiguration("far_sound.mixins.json");
        if(spr){
            Mixins.addConfiguration("sound_physics_remastered.mixins.json");

        }
        for(String name:List.of("net.minecraft.client.sounds.SoundEngine","com.mojang.blaze3d.audio.Channel","com.mojang.blaze3d.audio.Library")){
            ClassNode n=service.getClassNode(name);
            transformer.transformClass(MixinEnvironment.getCurrentEnvironment(),name,n);
            if(n.methods.stream().noneMatch(m->m.name.contains("spatial$")))throw new AssertionError(name);
            if(!args[0].equals("solo") && !name.endsWith("Library") && n.methods.stream().noneMatch(m->m.name.contains("farSound$")))throw new AssertionError(name);
            System.out.println(args[0]+" PASS "+name);
        }
    }
}
