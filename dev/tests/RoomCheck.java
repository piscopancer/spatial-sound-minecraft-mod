import dev.spatial.*; import net.minecraft.world.phys.Vec3;
import static org.lwjgl.openal.AL10.*;
import static org.lwjgl.openal.ALC10.*;
import static org.lwjgl.openal.SOFTLoopback.*;
import org.lwjgl.openal.*;

public class RoomCheck {
    static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    static void queue(int src,int count) {
        for(int i=0;i<count;i++) {
            int b=alGenBuffers();
            short[] pcm=new short[3000];
            for (int j=0;j<pcm.length;j++) pcm[j]=(short)(12000*Math.sin(j*.1));
            alBufferData(b,AL_FORMAT_MONO16,pcm,48000);
            alSourceQueueBuffers(src,b);
        }
    }
    static void drain(int src) {
        int n=alGetSourcei(src,AL_BUFFERS_PROCESSED);
        while(n-->0) alDeleteBuffers(alSourceUnqueueBuffers(src));
    }
    public static void main(String[] args) {
        long dev=alcLoopbackOpenDeviceSOFT((CharSequence)null);
        check(dev!=0);
        var caps=ALC.createCapabilities(dev);
        long ctx=alcCreateContext(dev,new int[]{ALC_FREQUENCY,48000,ALC_FORMAT_CHANNELS_SOFT,ALC_STEREO_SOFT,ALC_FORMAT_TYPE_SOFT,ALC_SHORT_SOFT,0});
        check(ctx!=0 && alcMakeContextCurrent(ctx));
        AL.createCapabilities(caps);
        int src=alGenSources();
        Effects fx=new Effects();
        Vec3 p=new Vec3(0,0,-2);
        fx.apply(src,new Response(.55f,.34f,.78f,1.8f,.025f,.5f,p),p);
        check(alGetError()==0);
        short[] impulse=new short[480];
        impulse[0]=30000;
        int buffer=alGenBuffers();
        alBufferData(buffer,AL_FORMAT_MONO16,impulse,48000);
        alSourcei(src,AL_BUFFER,buffer);
        alSourcePlay(src);
        alcRenderSamplesSOFT(dev,new short[1920],960);
        fx.release(src);
        alDeleteSources(src);
        short[] tail=new short[48000];
        alcRenderSamplesSOFT(dev,tail,24000);
        int peak=0;
        for(short v:tail)peak=Math.max(peak,Math.abs((int)v));
        check(peak>3 && alGetError()==0);
        System.out.println("PASS room tail peak "+peak);
        alDeleteBuffers(buffer);
        alcMakeContextCurrent(0);
        alcDestroyContext(ctx);
        alcCloseDevice(dev);
    }
}
