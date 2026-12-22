package dev.spatial;

import net.minecraft.world.phys.Vec3;
import org.lwjgl.openal.ALC;
import static org.lwjgl.openal.AL11.alSource3i;
import static org.lwjgl.openal.AL10.*;
import static org.lwjgl.openal.EXTEfx.*;

public final class Effects {
    private int direct,send;
    // One room per audio context. The device owns the tail even after a source stops.
    private static int slot,effect;
    public static void newContext(){slot=effect=0;}
    private boolean tried;
    private Vec3 position,original;
    private Response target;
    private float gain,high,wet,decay,delay,scatter;
    private long last,quietSince;

    public Vec3 appliedPosition(){return position;}
    public float appliedGain(){return gain;}

    private static void filter(int id,float gain,float high){
        alFilterf(id,AL_LOWPASS_GAIN,gain);
        alFilterf(id,AL_LOWPASS_GAINHF,high);
    }
    public void apply(int source,Response r,Vec3 original){
        if(!ALC.getCapabilities().ALC_EXT_EFX)return;
        if(r==null){
            release(source);
            alSource3f(source,AL_POSITION,(float)original.x,(float)original.y,(float)original.z);
            return;
        }
        if(direct==0){
            direct=alGenFilters();
            if(direct==0){alGetError();return;}
            alFilteri(direct,AL_FILTER_TYPE,AL_FILTER_LOWPASS);
        }
        this.original=original;
        // A newly confirmed path must not spend its attack fading up from silence.
        if(target==null || target.route()==Response.Route.PENDING && gain==0 && r.gain()>0){
            last=System.nanoTime();
            gain=r.gain();
            high=r.high();
            wet=r.send();
            decay=r.decay();
            delay=r.delay();
            scatter=r.scatter();
            position=r.position();
        }
        target=r;
        if(r.gain()>0)quietSince=0;
        else if(quietSince==0)quietSince=System.nanoTime();
        filter(direct,gain,high);
        alSourcei(source,AL_DIRECT_FILTER,direct);
        move(source,position);
        if(!tried && r.send()>.001){
            tried=true;
            if(slot==0)slot=alGenAuxiliaryEffectSlots();
            if(slot==0){alGetError();return;}
            if(effect==0)effect=alGenEffects();
            send=alGenFilters();
            if(effect==0||send==0){alGetError();return;}
            alEffecti(effect,AL_EFFECT_TYPE,AL_EFFECT_REVERB);
            alFilteri(send,AL_FILTER_TYPE,AL_FILTER_LOWPASS);
            alEffectf(effect,AL_REVERB_GAIN,.65f);
            alEffectf(effect,AL_REVERB_REFLECTIONS_GAIN,.65f);
        }
        if(slot==0||effect==0||send==0)return;
        decay=approach(decay,r.decay(),.38f);
        delay=approach(delay,r.delay(),.38f);
        scatter=approach(scatter,r.scatter(),.38f);
        alEffectf(effect,AL_REVERB_DECAY_TIME,decay);
        alEffectf(effect,AL_REVERB_REFLECTIONS_DELAY,delay);
        alEffectf(effect,AL_REVERB_DIFFUSION,.45f+.55f*scatter);
        alAuxiliaryEffectSloti(slot,AL_EFFECTSLOT_EFFECT,effect);
        updateSend(source);
    }

    private void updateSend(int source){
        filter(send,wet,.5f+.5f*high);
        alSource3i(source,AL_AUXILIARY_SEND_FILTER,slot,0,send);
    }

    private static void move(int source,Vec3 p){
        alSource3f(source,AL_POSITION,(float)p.x,(float)p.y,(float)p.z);
    }

    private static float approach(float value,float goal,float t){
        return Math.abs(value-goal)<.00001f?goal:value+t*(goal-value);
    }

    public void frame(int source,Vec3 ear,long now){
        if(target==null)return;
        double dt=Math.clamp((now-last)*1e-9,0,.1);
        last=now;
        // Bridge short gaps between successive path searches.
        if(quietSince!=0 && now-quietSince<100_000_000L)return;
        float t=(float)-Math.expm1(-dt/.16);
        if(gain!=target.gain() || high!=target.high() || wet!=target.send()){
            gain=approach(gain,target.gain(),t);
            high=approach(high,target.high(),t);
            wet=approach(wet,target.send(),t);
            filter(direct,gain,high);
            alSourcei(source,AL_DIRECT_FILTER,direct);
            if(send!=0 && slot!=0 && effect!=0)updateSend(source);
        }
        if(target.gain()==0 || position.equals(original) && target.position().equals(original))return;
        // Rotate on the listener's sphere so a pan cannot change distance gain.
        Vec3 a=position.subtract(ear).normalize(), b=target.position().subtract(ear).normalize();
        double dot=Math.clamp(a.dot(b),-1,1);
        double angle=Math.acos(dot);
        if(angle<.001 || a.lengthSqr()==0 || b.lengthSqr()==0){
            position=target.position().equals(original)?original:ear.add(b.scale(ear.distanceTo(original)));
        }else{
            Vec3 tangent=b.subtract(a.scale(dot));
            if(tangent.lengthSqr()<1e-12)tangent=a.cross(Math.abs(a.y)<.9?new Vec3(0,1,0):new Vec3(1,0,0));
            double step=angle*t;
            Vec3 direction=a.scale(Math.cos(step)).add(tangent.normalize().scale(Math.sin(step)));
            position=ear.add(direction.scale(ear.distanceTo(original)));
        }
        move(source,position);
    }
    public void release(int source){
        if(direct==0)return;
        alSourcei(source,AL_DIRECT_FILTER,0);
        if(send!=0 && slot!=0){
            alSource3i(source,AL_AUXILIARY_SEND_FILTER,0,0,0);

        }

        if(send!=0)alDeleteFilters(send);
        alDeleteFilters(direct);
        direct=send=0;
        tried=false;
        target=null;
        position=original=null;
        quietSince=0;
    }
}


