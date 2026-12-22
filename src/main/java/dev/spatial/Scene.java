package dev.spatial;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.sounds.ChannelAccess;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.neoforged.neoforge.common.Tags;

// Game-thread geometry. No chunk loads or world references in audio commands.
public final class Scene {
    private static final Vec3[] DIRECTIONS=new Vec3[24];
    static {
        for(int i=0;i<24;i++){
            double y=(i+.5)/12-1, r=Math.sqrt(1-y*y), a=i*2.399963;
            DIRECTIONS[i]=new Vec3(Math.cos(a)*r,y,Math.sin(a)*r);
        }
    }
    private final double[] returns=new double[24], lengths=new double[24], rough=new double[24];
    private int index;
    private double room, size, scatter;
    private Vec3 anchor;
    private static final double SILENCE_DB=60;
    private final Routes routes=new Routes();
    private record Surface(Vec3 origin,Vec3 hit,BlockPos block,BlockState state,double reflection,long tick) {}
    private final Surface[] surfaces=new Surface[DIRECTIONS.length];
    private int reflectionBudget=24;
    private enum Material {
        POROUS(.65,2,.08,.9), ABSORBENT(8,19,.16,.8), GLASS(6,5,.74,.08), WOOD(10,9,.56,.32),
        LIGHT(9,10,.42,.55), MEDIUM(13,11,.65,.42), DENSE(17,13,.86,.32);

        final double loss,treble,reflection,roughness;
        Material(double loss,double treble,double reflection,double roughness){
            this.loss=loss;
            this.treble=treble;
            this.reflection=reflection;
            this.roughness=roughness;
        }

        static Material at(BlockState state,ClientLevel world,BlockPos pos){
            // Ask the block at this position: a block entity can supply its own material.
            var hit=state.getSoundType(world,pos,null).getHitSound();
            if(state.is(BlockTags.DAMPENS_VIBRATIONS) || state.is(BlockTags.OCCLUDES_VIBRATION_SIGNALS)
                || hit==SoundType.WOOL.getHitSound() || hit==SoundType.SNOW.getHitSound())return ABSORBENT;
            // A full collision box can still represent a permeable canopy.
            if(state.is(BlockTags.LEAVES))return POROUS;
            if(state.is(Tags.Blocks.GLASS_BLOCKS) || state.is(Tags.Blocks.GLASS_PANES)
                || hit==SoundType.GLASS.getHitSound())return GLASS;
            if(state.is(BlockTags.PLANKS) || state.is(BlockTags.LOGS)
                || hit==SoundType.WOOD.getHitSound())return WOOD;

            // Hardness is only a fallback estimate. Negative values mean unbreakable.
            float hardness=state.getDestroySpeed(world,pos);
            if(hardness<0 || hardness>=1.5f)return DENSE;
            return hardness<.5f?LIGHT:MEDIUM;
        }
    }

    private static final class Path implements Shapes.DoubleLineConsumer {
        Surface surface;
        double loss, treble, reflect, texture;
        Vec3 first;
        LevelChunk chunk;
        final Vec3 delta;
        final double length;
        double x,y,z,entry,exit,nearest,thickness,volume;

        Path(Vec3 a,Vec3 b){
            delta=b.subtract(a);
            length=delta.length();
        }

        // Intersect the segment with each solid box, excluding gaps in multipart blocks.
        private boolean clip(double origin,double direction,double min,double max){
            if(direction==0)return origin>=min && origin<max;
            double a=(min-origin)/direction,b=(max-origin)/direction;
            entry=Math.max(entry,Math.min(a,b));
            exit=Math.min(exit,Math.max(a,b));
            return entry<exit;
        }

        @Override
        public void consume(double x0,double y0,double z0,double x1,double y1,double z1){
            volume+=(x1-x0)*(y1-y0)*(z1-z0);
            entry=0;
            exit=1;
            if(!clip(x,delta.x,x0,x1)||!clip(y,delta.y,y0,y1)||!clip(z,delta.z,z0,z1))return;
            nearest=Math.min(nearest,entry);
            thickness+=(exit-entry)*length;
        }
    }

    static boolean clear(ClientLevel world,Vec3 a,Vec3 b,BlockPos source){
        return ray(world,a,b,source,0).first==null;
    }

    // Stop before the first occupied shape, including partial collision boxes.
    static Vec3 span(ClientLevel world,Vec3 a,Vec3 end,BlockPos source){
        Path p=ray(world,a,end,source,0);
        if(p.first==null)return end;
        double free=a.distanceTo(p.first);
        return free<2?null:a.lerp(end,(free-.25)/p.length);
    }

    static Vec3 freeEnd(ClientLevel world,Vec3 a,Vec3 end,BlockPos source){
        Path p=ray(world,a,end,source,0);
        if(p.first==null)return end;
        double free=a.distanceTo(p.first);
        return free<=.05?a:a.lerp(end,(free-.05)/p.length);
    }

    private static Path ray(ClientLevel world,Vec3 a,Vec3 b,BlockPos source,double strength){
        return ray(world,a,b,source,strength,null);
    }

    private static Path ray(ClientLevel world,Vec3 a,Vec3 b,BlockPos source,double strength,StringBuilder trace){
        Path path=new Path(a,b);
        BlockGetter.traverseBlocks(a,b,path,(p,pos)->{
            if(pos.equals(source))return null;
            int cx=pos.getX()>>4,cz=pos.getZ()>>4;
            if(p.chunk==null || p.chunk.getPos().x!=cx || p.chunk.getPos().z!=cz){
                p.chunk=world.getChunkSource().getChunk(cx,cz,ChunkStatus.FULL,false);
                if(p.chunk==null){
                    if(source!=null && strength==0)p.first=a;
                    return p;
                }
            }
            if(world.isOutsideBuildHeight(pos)){
                boolean below=pos.getY()<world.getMinBuildHeight();
                return (below?p.delta.y<=0:p.delta.y>=0)?p:null;
            }
            var state=p.chunk.getBlockState(pos);
            if(state.isAir()) return null;
            var shape=state.getCollisionShape(world,pos);
            if(shape.isEmpty()) return null;
            p.x=a.x-pos.getX();
            p.y=a.y-pos.getY();
            p.z=a.z-pos.getZ();
            p.thickness=p.volume=0;
            p.nearest=1;
            if(shape==Shapes.block())p.consume(0,0,0,1,1,1);
            else shape.forAllBoxes(p);
            if(p.thickness<=1e-7)return null;
            if(p.first==null)p.first=a.add(p.delta.scale(p.nearest));
            if(strength==0 && source!=null)return p;
            Material material=Material.at(state,world,pos);
            if(source==null){
                p.reflect=material.reflection;
                p.surface=new Surface(a,p.first,pos.immutable(),state,p.reflect,world.getGameTime());
                p.texture=shape==Shapes.block()?material.roughness:Math.max(.66,material.roughness);
                return p;
            }
            // Sparse collision shapes leave air around the intersected part.
            double thickness=p.thickness*strength*Math.min(1,p.volume);
            p.loss+=thickness*material.loss;
            p.treble+=thickness*material.treble;
            if(trace!=null && trace.length()<1800)trace.append(" [").append(pos.toShortString()).append(" ")
                .append(state).append(" material=").append(material).append(" metres=").append(p.thickness)
                .append(" cumulativeDb=").append(p.loss).append("]");
            return p.loss>=SILENCE_DB?p:null;
        },p->p);
        return path;
    }

    public void probe(ClientLevel world,Vec3 ear){
        routes.beginTick(ear);
        routes.warm(world,ear);
        reflectionBudget=surfaces.length;
        if(anchor==null||anchor.distanceToSqr(ear)>256){
            java.util.Arrays.fill(surfaces,null);
            java.util.Arrays.fill(returns,0);
            java.util.Arrays.fill(lengths,0);
            java.util.Arrays.fill(rough,0);
        }
        anchor=ear;
        for(int j=0;j<4;j++){
            int i=index++%24;
            Path p=ray(world,ear,ear.add(DIRECTIONS[(i*7)%24].scale(32)),null,0);
            surfaces[i]=p.surface;
            returns[i]=p.reflect;
            lengths[i]=p.first==null?0:ear.distanceTo(p.first)*p.reflect;
            rough[i]=p.texture*p.reflect;
        }
        double sum=0,len=0,s=0;
        for(int i=0;i<24;i++){sum+=returns[i];len+=lengths[i];s+=rough[i];}
        room=sum/24;
        size=len/Math.max(1,sum);
        scatter=s/Math.max(1,sum);
    }

    // Each probe represents an equal solid angle. Revalidate both segments
    // and the reflecting surface against the current world before mixing.
    private void reflections(ClientLevel world,Vec3 ear,Vec3 src,BlockPos block,Routes.Energy energy,StringBuilder trace){
        int count=Math.min(6,reflectionBudget);
        if(count==0)return;
        for(int i=0;i<count;i++){
            // Use the same angular samples on both sides of a voxel boundary.
            int direction=(2*i+1)*surfaces.length/(2*count);
            Surface s=surfaces[(direction*7)%surfaces.length];
            if(s==null || s.origin.distanceToSqr(ear)>16 || s.hit.distanceToSqr(ear)<.04)continue;
            reflectionBudget--;
            if(world.getChunkSource().getChunk(s.block.getX()>>4,s.block.getZ()>>4,ChunkStatus.FULL,false)==null
                || world.getBlockState(s.block)!=s.state)continue;
            Vec3 via=s.hit.add(s.origin.subtract(s.hit).normalize().scale(.08));
            if(!clear(world,ear,via,block) || !clear(world,via,src,block))continue;
            Vec3 leg=via.subtract(ear);
            energy.add(leg.normalize(),leg.length()+via.distanceTo(src),1,ear.distanceTo(src),1.0/count,s.reflection);
            if(trace!=null)trace.append(" reflectionPoint=").append(via).append(" reflector=").append(s.state);
        }
    }

    public Response solve(ClientLevel world,Vec3 ear,Vec3 src,boolean detailed,ChannelAccess.ChannelHandle channel,
                          boolean starting,StringBuilder trace){
        double d=ear.distanceTo(src);
        double strength=Client.shadow.get()*.01;
        BlockPos block=BlockPos.containing(src);
        Path direct=strength>0 && d>.2?ray(world,ear,src,block,strength,trace):null;
        double gain=1,hf=1,extra=0,coverage=0;
        Vec3 target=src;
        Routes.Energy air=new Routes.Energy();
        Routes.Energy reflected=new Routes.Energy();
        boolean search=detailed && direct!=null && Client.bend.get()>0;
        Routes.Arrival path=search
            ?routes.find(world,block,ear,src,direct.first==null,channel,starting,air):null;
        if(direct!=null && direct.first!=null){
            if(search)reflections(world,ear,src,block,reflected,trace);
            double transmission=direct.loss>=SILENCE_DB?0:Math.pow(10,-direct.loss/10);
            double treble=transmission*Math.pow(10,-direct.treble/10);
            double scale=air.volume>0?1/air.volume:0;
            double power=air.low*scale+reflected.low;
            double upper=air.high*scale+reflected.high;
            // Spend only the energy excluded from the direct beam. Preserve
            // spectral balance and bearing when several arrivals overlap.
            double bend=Client.bend.get()*.01;
            double factor=bend*bend/Math.max(1,power);
            coverage=factor*power;
            double indirect=(1-transmission)*coverage;
            gain=Math.sqrt(transmission+indirect);
            double top=treble+(1-treble)*factor*upper;
            hf=Math.sqrt(top)/Math.max(.001,gain);
            if(power>0){
                extra=(air.delay*scale+reflected.delay)/power;
                Vec3 axis=src.subtract(ear).normalize();
                Vec3 flow=reflected.flux;
                if(path!=null)flow=flow.add(path.direction().scale(air.flux.length()*scale));
                Vec3 bearing=axis.scale(transmission).add(flow.scale(indirect/power));
                if(bearing.lengthSqr()>1e-12)target=ear.add(bearing.normalize().scale(d));
                else if(path!=null)target=ear.add(path.direction().scale(d));
            }
        }
        double wet=detailed?Client.wet.get()*.01*room*room*gain:0;
        if(trace!=null){
            trace.append(" distance=").append(d).append(" indirectLength=").append(path==null?0:path.length())
                .append(" excess=").append(extra).append(" coverage=").append(coverage)
                .append(" turns=").append(path==null?0:path.bends()).append(" room=").append(room)
                .append(" size=").append(size).append(" scatter=").append(scatter);
            trace.append(" airSamples=").append(air.samples).append(" reflectedSamples=").append(reflected.samples)
                .append(" airPower=").append(air.volume>0?air.low/air.volume:0).append(" reflectedPower=").append(reflected.low);
            if(path!=null)trace.append(" ").append(routes.describe(channel));
            trace.append(" roomRays=");
            for(Surface s:surfaces){
                if(s==null)continue;
                trace.append(" [").append(s.block.toShortString()).append(" ").append(s.state.getBlock())
                    .append(" distance=").append(Math.round(s.origin.distanceTo(s.hit)*100)*.01)
                    .append(" reflect=").append(s.reflection).append(" ageTicks=").append(world.getGameTime()-s.tick).append("]");
            }
        }
        return new Response((float)gain,(float)Math.clamp(hf,.02,1),
            (float)Math.min(.85,wet),(float)Math.clamp(.18+size*room*.24,.15,5),
            (float)Math.clamp((2*size+extra)/343,.002,.25),(float)scatter,target,
            direct==null || direct.first==null?Response.Route.DIRECT:
            path!=null?Response.Route.INDIRECT:reflected.samples>0?Response.Route.REFLECTED:
            !detailed || Client.bend.get()==0?Response.Route.SKIPPED:
            routes.pending(block)?Response.Route.PENDING:Response.Route.NO_PATH);
    }
}
