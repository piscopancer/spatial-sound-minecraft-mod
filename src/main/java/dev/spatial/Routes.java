package dev.spatial;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.PriorityQueue;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.sounds.ChannelAccess;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

// Source and listener wavefronts share the same air segments and cost model.
final class Routes {
    record Arrival(Vec3 direction,double length,double bends) {}

    // Integrate intensities, not amplitudes. Spatial interpolation weights
    // represent sampled volume, so finer sampling cannot increase loudness.
    static final class Energy {
        double low,high,delay,volume;
        Vec3 flux=Vec3.ZERO;
        int samples;

        void add(Vec3 direction,double length,double turns,double distance,double weight,double reflect){
            double excess=Math.max(0,length-distance);
            double amplitude=(1+distance)/cost(distance+excess,turns)*reflect;
            double power=weight*amplitude*amplitude;
            double time=excess/343;
            double spectrum=(1+2*125*time)/(1+2*2000*time);
            low+=power;
            high+=power*spectrum/(1+.45*turns);
            delay+=power*excess;
            flux=flux.add(direction.scale(power));
            samples++;
        }
    }
    static double cost(double length,double bends){
        return (1+length)*Math.exp(.065*bends);
    }
    private static final double MIN_IMPROVEMENT=.01;
    private static final Direction[] STEPS=Direction.values();
    private static final Direction[] OFFSETS={Direction.UP,Direction.DOWN,Direction.WEST,
        Direction.EAST,Direction.NORTH,Direction.SOUTH};
    private static final int MAX_FIELDS=16,MAX_CELLS=8192;
    private static final long NANOS_PER_TICK=1_000_000;
    private final LinkedHashMap<BlockPos,Field> fields=new LinkedHashMap<>(16,.75f,true);
    // Keep only the upstream chain, never the field or its expansion queue.
    private record Checkpoint(Vec3 listener,Cell probe,Arrival arrival,int tick) {}
    private static final class Playback {
        final Vec3 source;
        final ArrayDeque<Checkpoint> history=new ArrayDeque<>();
        int conflictSince=-1;
        Playback(Vec3 source){this.source=source;}

        void remember(Vec3 ear,Cell probe,Arrival result,int tick){
            // Keep spatially distinct points instead of filling the history while stationary.
            if(!history.isEmpty() && history.getFirst().listener.distanceToSqr(ear)<.01)
                history.removeFirst();
            if(history.size()>1){
                Checkpoint last=history.removeFirst();
                if(history.getFirst().listener.distanceToSqr(last.listener)>=1)history.addFirst(last);
            }
            history.addFirst(new Checkpoint(ear,probe,result,tick));
            if(history.size()>48)history.removeLast();
        }
    }
    private final IdentityHashMap<ChannelAccess.ChannelHandle,Playback> playing=new IdentityHashMap<>();
    private final Vec3[] trail=new Vec3[32];
    private int tick,remaining;
    private long nanos;

    private long availableNanos(boolean starting){
        return nanos-(starting?0:NANOS_PER_TICK/5);
    }

    // Look for a common clear segment beyond both occluding edges. Each end
    // can move only through the air visible from its own endpoint.
    private Arrival diffract(ClientLevel world,Field f,Vec3 ear,boolean starting){
        long available=availableNanos(starting);
        if(available<=0 || remaining<3)return null;
        long start=System.nanoTime();
        Vec3 src=f.root.point;
        BlockPos block=f.root.block;
        Cell best=null;
        BlockPos here=BlockPos.containing(ear);
        Vec3 centre=Vec3.atCenterOf(here);
        double reach=Math.min(48,Math.max(2,ear.distanceTo(src)*.5));
        try{
            for(int i=0;i<OFFSETS.length && remaining>=3;i++){
                if(i>0 && System.nanoTime()-start>=available/2)break;
                Direction side=OFFSETS[f.edgeCursor];
                f.edgeCursor=(f.edgeCursor+1)%OFFSETS.length;
                Vec3 offset=new Vec3(side.getStepX(),side.getStepY(),side.getStepZ()).scale(reach);
                remaining-=3;
                Vec3 limitA=Scene.freeEnd(world,ear,ear.add(offset),block);
                Vec3 limitB=Scene.freeEnd(world,src,src.add(offset),block);
                if(limitA.equals(ear) && limitB.equals(src))continue;
                Vec3 a,b;
                boolean connected=false;
                for(double radius=1;;radius*=3){
                    double t=Math.min(1,radius/reach);
                    a=ear.lerp(limitA,t);
                    b=src.lerp(limitB,t);
                    if(Scene.clear(world,a,b,block)){
                        connected=true;
                        break;
                    }
                    if(t==1 || remaining==0 || System.nanoTime()-start>=available)break;
                    remaining--;
                }
                if(!connected)continue;

                // Tighten each side independently. The last verified segment
                // remains usable even if refinement runs out of time.
                for(int end=0;end<2;end++){
                    Vec3 blocked=end==0?ear:src;
                    Vec3 open=end==0?a:b;
                    for(int j=0;j<7 && remaining>0 && open.distanceToSqr(blocked)>.04;j++){
                        if(System.nanoTime()-start>=available)break;
                        Vec3 mid=open.lerp(blocked,.5);
                        remaining--;
                        if(Scene.clear(world,mid,end==0?b:a,block))open=mid;
                        else blocked=mid;
                    }
                    if(end==0)a=open;
                    else b=open;
                }
                // Slide the bends toward the silhouette so the bearing follows
                // the edge instead of the initial search axis.
                a=slide(world,block,ear,a,b,start,available);
                b=slide(world,block,src,b,a,start,available);
                Cell tail=f.root;
                if(!b.equals(src))tail=new Cell(BlockPos.containing(b),b,tail,ear);
                if(!a.equals(b))tail=new Cell(BlockPos.containing(a),a,tail,ear);
                f.anchor(world,ear,tail);
                Cell probe=f.listenerProbe;
                if(best==null || probe.cost<best.cost)best=probe;
                if(!here.equals(block) && Scene.clear(world,tail.point,centre,block))
                    f.add(new Cell(here,centre,tail,ear));
            }
            if(best==null)return null;
            f.listenerProbe=best;
            return new Arrival(best.flow,best.length,best.bends);
        }finally{
            nanos-=System.nanoTime()-start;
        }
    }
    private Vec3 slide(ClientLevel world,BlockPos block,Vec3 origin,Vec3 open,Vec3 far,long start,long available){
        for(int j=0;j<7 && remaining>0 && open.distanceToSqr(far)>.04;j++){
            if(System.nanoTime()-start>=available)break;
            Vec3 candidate=j==0?far:open.lerp(far,.5);
            remaining--;
            if(Scene.clear(world,origin,candidate,block))open=candidate;
            else far=candidate;
        }
        return open;
    }

    private Field listener;

    // Grow one reverse tree for the whole neighbourhood. Keep the listener's
    // walk back to its root so rounding a corner preserves work.
    void warm(ClientLevel world,Vec3 ear){
        if(Client.bend.get()==0 || Client.shadow.get()==0)return;
        if(listener==null || listener.invalid || listener.root.point.distanceToSqr(ear)>32*32
            || tick-listener.lastUsed>200 || listener.listenerProbe.point.distanceToSqr(ear)>16
            || !Scene.clear(world,listener.listenerProbe.point,ear,listener.root.block)){
            listener=new Field(BlockPos.containing(ear),ear,ear);
            listener.listenerProbe=listener.root;
            listener.lastUsed=tick;
        }else listener.anchor(world,ear,listener.listenerProbe);
        long start=System.nanoTime();
        long limit=Math.min(availableNanos(false),NANOS_PER_TICK/5);
        int quota=Math.min(remaining/2,48);
        while(quota-->0 && !listener.full() && !listener.front.isEmpty()
            && System.nanoTime()-start<limit){
            Cell next=listener.front.poll();
            if(next.expanded || !listener.current(next))continue;
            remaining--;
            listener.expand(world,next);
        }
        nanos-=System.nanoTime()-start;
    }

    // Try nearby entry points before spending the forward expansion budget.
    private Arrival connect(ClientLevel world,Field f,Vec3 ear,boolean starting){
        if(listener==null || listener.invalid)return null;
        for(int i=0;i<15;i++){
            BlockPos pos=i==0?f.root.block:i<=6?f.root.block.relative(STEPS[i-1])
                :BlockPos.containing(f.root.point.lerp(ear,(i-6)/9.0));
            Cell join=listener.cells.get(pos.asLong());
            if(join!=null && Scene.clear(world,f.root.point,join.point,f.root.block))
                return bridge(world,f,ear,f.root,join);
        }
        // Test a rotating subset of the listener's long edges. A connection
        // can cross an entire volume without both fronts visiting the same voxel.
        int count=listener.links.size();
        int probes=Math.min(8,count);
        for(int i=0;i<probes && remaining>0 && availableNanos(starting)>0;i++){
            BlockPos pos=listener.links.get((f.cursor+i*count/probes)%count);
            Cell join=listener.cells.get(pos.asLong());
            remaining--;
            long start=System.nanoTime();
            boolean visible=Scene.clear(world,f.root.point,join.point,f.root.block);
            nanos-=System.nanoTime()-start;
            if(visible)return bridge(world,f,ear,f.root,join);
        }
        f.cursor=(f.cursor+1)%Math.max(1,count);
        return null;
    }

    // Reverse verified air segments into the usual source-to-ear order.
    private Arrival bridge(ClientLevel world,Field f,Vec3 ear,Cell sourceSide,Cell join){
        Cell tail=sourceSide;
        int left=96;
        for(Cell c=join;c!=null;c=c.upstream){
            if(--left<0)return null;
            if(tail.point.distanceToSqr(c.point)>1e-8){
                if(c!=join && !Scene.clear(world,tail.point,c.point,f.root.block)){
                    listener.invalid=true;
                    return null;
                }
                tail=new Cell(c.block,c.point,tail,ear);
            }
            if(c.point.distanceToSqr(ear)<=64 && Scene.clear(world,c.point,ear,f.root.block))break;
            if(c.upstream==null){
                ArrayDeque<Cell> walk=new ArrayDeque<>();
                for(Cell p=listener.listenerProbe;p.upstream!=null;p=p.upstream){
                    if(--left<0)return null;
                    walk.push(p);
                }
                for(Cell p:walk){
                    if(!Scene.clear(world,tail.point,p.point,f.root.block))return null;
                    tail=new Cell(p.block,p.point,tail,ear);
                }
            }
        }
        if(!Scene.clear(world,tail.point,ear,f.root.block))return null;
        f.anchor(world,ear,tail);
        Cell probe=f.listenerProbe;
        return new Arrival(probe.flow,probe.length,probe.bends);
    }

    boolean pending(BlockPos block){
        Field f=fields.get(block);
        return f!=null && !f.front.isEmpty();
    }

    void beginTick(Vec3 ear){
        tick++;
        trail[tick & (trail.length-1)]=ear;
        playing.keySet().removeIf(ChannelAccess.ChannelHandle::isStopped);
        remaining=64*Client.budget.get();
        nanos=NANOS_PER_TICK;
    }

    private static final class Cell {
        final BlockPos block;
        final Vec3 point,flow;
        final Cell upstream;
        final double length,bends,cost,priority;
        int checked=-1;
        boolean expanded;

        Cell(BlockPos block,Vec3 point,Cell upstream,Vec3 focus){
            this.block=block;
            this.point=point;
            this.upstream=upstream;
            if(upstream==null){
                flow=Vec3.ZERO;
                length=bends=0;
            }else{
                Vec3 segment=upstream.point.subtract(point);
                double distance=segment.length();
                Vec3 toward=segment.normalize();
                length=upstream.length+distance;
                double turn=upstream.upstream==null?0:Math.max(0,1-toward.dot(upstream.flow));
                bends=upstream.bends+turn;
                flow=toward.lerp(upstream.flow,.5*Math.exp(-distance/2)).normalize();
            }
            // Rank routes by the same spreading and turn losses used for playback.
            cost=Routes.cost(length,bends);
            priority=cost+point.distanceTo(focus);
        }
    }

    private static final class Field {
        final ArrayList<BlockPos> links=new ArrayList<>();
        int cursor,expansions,edgeCursor;
        final Long2ObjectOpenHashMap<Cell> cells=new Long2ObjectOpenHashMap<>();
        // Keep one additional incident direction per junction. Both travel
        // through the same frontier and count against the same cell budget.
        final Long2ObjectOpenHashMap<Cell> branches=new Long2ObjectOpenHashMap<>();
        boolean full(){return cells.size()+branches.size()>=MAX_CELLS;}
        boolean current(Cell c){
            long key=c.block.asLong();
            return cells.get(key)==c || branches.get(key)==c;
        }
        final PriorityQueue<Cell> front=new PriorityQueue<>(Comparator.comparingDouble(c->c.priority));
        final Cell root;
        final Vec3 focus;
        Cell listenerProbe;
        int lastUsed,lastFound=-1;
        boolean invalid;

        Field(BlockPos block,Vec3 src,Vec3 ear){
            focus=ear;
            root=new Cell(block,src,null,focus);
            add(root);
        }

        void add(Cell cell){
            long key=cell.block.asLong();
            Cell old=cells.get(key);
            if(old==root)return;
            if(old==null){
                if(full())return;
                cells.put(key,cell);
                front.add(cell);
                return;
            }
            Cell other=branches.get(key);
            boolean promoted=false;
            if(cell.cost+MIN_IMPROVEMENT<old.cost){
                cells.put(key,cell);
                front.add(cell);
                if(other!=null && other.flow.dot(cell.flow)>.5){
                    branches.remove(key);
                    other=null;
                }
                promoted=true;
                Cell swap=old;
                old=cell;
                cell=swap;
            }
            // Discard redundant rays and paths returning along their own chain.
            if(cell.flow.dot(old.flow)>.5 || cell.cost>old.cost*2 ||
                (other==null?full():cell.cost+MIN_IMPROVEMENT>=other.cost))return;
            for(Cell p=cell.upstream;p!=null;p=p.upstream)
                if(p.block.equals(cell.block))return;
            branches.put(key,cell);
            if(!promoted)front.add(cell);
        }

        // Fill the next turn before spending work on distant branches.
        Cell nearby(BlockPos here){
            Cell centre=cells.get(here.asLong());
            if(centre!=null && !centre.expanded)return centre;
            for(Direction step:STEPS){
                Cell neighbour=cells.get(here.relative(step).asLong());
                if(neighbour!=null && !neighbour.expanded)return neighbour;
            }
            return null;
        }

        // Recheck shared segments once per tick, including doors and changed terrain.
        boolean connected(ClientLevel world,Cell cell,int tick){
            for(Cell c=cell;c.upstream!=null && c.checked!=tick;c=c.upstream){
                if(!Scene.clear(world,c.point,c.upstream.point,root.block)){
                    invalid=true;
                    return false;
                }
            }
            for(Cell c=cell;c!=null && c.checked!=tick;c=c.upstream)c.checked=tick;
            return true;
        }

        void expand(ClientLevel world,Cell cell){
            cell.expanded=true;
            boolean extend=expansions++%4==0 || cell.upstream==null
                || cell.point.distanceToSqr(cell.upstream.point)>=4;
            for(Direction step:STEPS){
                BlockPos block=cell.block.relative(step);
                if(world.isOutsideBuildHeight(block))continue;
                Cell old=cells.get(block.asLong());
                if(old==root)continue;
                Vec3 p=Vec3.atCenterOf(block);
                // Even a straight shortcut cannot improve on this lower bound.
                Cell parent=cell.upstream;
                if(old!=null && parent!=null && parent.cost+parent.point.distanceTo(p)>=2*old.cost)continue;
                if(parent!=null && parent.block.equals(block))continue;
                if(!Scene.clear(world,cell.point,p,root.block))continue;
                // Straight runs share a segment. A corner always retains its air connection.
                if(parent==null || parent.point.distanceToSqr(p)>64 ||
                    !Scene.clear(world,parent.point,p,root.block))parent=cell;
                Cell candidate=new Cell(block,p,parent,focus);
                if(parent!=cell){
                    Cell via=new Cell(block,p,cell,focus);
                    if(via.cost<candidate.cost)candidate=via;
                }
                add(candidate);
                // Retain adjacent steps for narrow openings and periodically
                // sample the free span along the same axis.
                if(old!=null || !extend || full())continue;
                Vec3 end=p.add(step.getStepX()*16,step.getStepY()*16,step.getStepZ()*16);
                Vec3 span=Scene.span(world,p,end,root.block);
                if(span==null)continue;
                BlockPos far=BlockPos.containing(span);
                Vec3 centre=Vec3.atCenterOf(far);
                if(centre.distanceToSqr(p)>span.distanceToSqr(p)){
                    far=far.relative(step.getOpposite());
                    centre=Vec3.atCenterOf(far);
                }
                if(far.equals(block) || world.isOutsideBuildHeight(far))continue;
                boolean fresh=!cells.containsKey(far.asLong());
                Cell link=new Cell(far,centre,candidate,focus);
                add(link);
                if(fresh && cells.get(far.asLong())==link && links.size()<512)links.add(far);
            }
        }

        // Keep a verified point in the actual air space, even where the centre
        // of a voxel is inside a stair, slab or other partial collision shape.
        void anchor(ClientLevel world,Vec3 ear,Cell parent){
            if(parent.point.distanceToSqr(ear)<.01){
                listenerProbe=parent;
                return;
            }
            // Collapse straight runs and backtracking without cutting corners.
            for(int i=0;i<4 && parent.upstream!=null;i++){
                Cell next=parent.upstream;
                if(next.point.distanceToSqr(ear)>64 || !Scene.clear(world,ear,next.point,root.block))break;
                parent=next;
            }
            listenerProbe=new Cell(BlockPos.containing(ear),ear,parent,focus);
        }

        Arrival interpolate(ClientLevel world,Vec3 ear,int tick,int radius,Energy energy){
            BlockPos base=BlockPos.containing(ear.x-.5,ear.y-.5,ear.z-.5);
            double distance=ear.distanceTo(root.point);
            Cell best=null;
            double strongest=0;
            int width=2*radius;
            for(int i=0;i<width*width*width;i++){
                int x=base.getX()+1-radius+i%width;
                int y=base.getY()+1-radius+i/width%width;
                int z=base.getZ()+1-radius+i/(width*width);
                long key=BlockPos.asLong(x,y,z);
                Cell centre=cells.get(key);
                if(centre==null || centre==root)continue;
                Vec3 v=centre.point.subtract(ear);
                double weight=(radius-Math.abs(v.x))*(radius-Math.abs(v.y))*(radius-Math.abs(v.z));
                if(weight<=0 || !Scene.clear(world,ear,centre.point,root.block))continue;
                boolean reached=false;
                for(int lane=0;lane<2;lane++){
                    Cell c=lane==0?centre:branches.get(key);
                    if(c==null || !connected(world,c,tick))continue;
                    double length=c.length+(radius==1?v.dot(c.flow):v.length());
                    Vec3 direction=radius==1?c.flow:v.normalize().lerp(c.flow,.35).normalize();
                    energy.add(direction,length,c.bends,distance,weight,1);
                    reached=true;
                    double strength=weight/(c.cost*c.cost);
                    if(strength>strongest){
                        strongest=strength;
                        best=c;
                    }
                }
                if(reached)energy.volume+=weight;
            }
            if(best==null)return null;
            anchor(world,ear,best);
            Vec3 bearing=energy.flux.lengthSqr()<energy.low*energy.low*.01?best.flow:energy.flux.normalize();
            return new Arrival(bearing,listenerProbe.length,listenerProbe.bends);
        }

        Arrival sample(ClientLevel world,Vec3 ear,int tick,Energy energy){
            Arrival local=interpolate(world,ear,tick,1,energy);
            return local!=null?local:interpolate(world,ear,tick,2,energy);
        }
    }

    private Arrival reconnect(ClientLevel world,Field field,Vec3 ear,Playback saved){
        // A channel may be sampled only once every several ticks. The chord
        // between samples can cross a wall even when the intervening walk did not.
        Checkpoint last=saved.history.getFirst();
        int elapsed=tick-last.tick;
        if(elapsed>0 && elapsed<=trail.length && ear.distanceToSqr(last.listener)<=32*32
            && field.connected(world,last.probe,tick)){
            Cell parent=last.probe;
            for(int i=1;i<=elapsed;i++){
                Vec3 point=i==elapsed?ear:trail[(last.tick+i)&(trail.length-1)];
                if(parent.point.distanceToSqr(point)>16*16 ||
                    !Scene.clear(world,parent.point,point,field.root.block))break;
                field.anchor(world,point,parent);
                parent=field.listenerProbe;
                if(i==elapsed){
                    if(last.arrival!=null && ear.equals(last.listener) && parent==last.probe)return last.arrival;
                    return new Arrival(parent.flow,parent.length,parent.bends);
                }
            }
        }

        // Returning along a corridor must work even after the large field was evicted.
        // A missing connection leaves old checkpoints available for the return trip.
        Checkpoint best=null;
        double nearest=16*16;
        for(Checkpoint candidate:saved.history){
            double distance=ear.distanceToSqr(candidate.listener);
            if(distance>=nearest || !Scene.clear(world,ear,candidate.probe.point,field.root.block)
                || !field.connected(world,candidate.probe,tick))continue;
            best=candidate;
            nearest=distance;
            if(distance<.01)break;
        }
        if(best==null)return null;
        field.anchor(world,ear,best.probe);
        if(best.arrival!=null && ear.equals(best.listener))return best.arrival;
        Cell probe=field.listenerProbe;
        return new Arrival(probe.flow,probe.length,probe.bends);
    }

    private Field create(BlockPos block,Vec3 src,Vec3 ear){
        if(!fields.containsKey(block) && fields.size()>=MAX_FIELDS){
            // Prefer evicting cold or unconfirmed work over a live, connected field.
            BlockPos victim=fields.firstEntry().getKey();
            for(var entry:fields.entrySet()){
                Field candidate=entry.getValue();
                if(candidate.lastFound<0 || tick-candidate.lastFound>40){
                    victim=entry.getKey();
                    break;
                }
            }
            fields.remove(victim);
        }
        Field field=new Field(block,src,ear);
        fields.put(block,field);
        return field;
    }

    String describe(ChannelAccess.ChannelHandle channel){
        Playback playback=playing.get(channel);
        if(playback==null || playback.history.isEmpty())return "none";
        Checkpoint checkpoint=playback.history.getFirst();
        if(checkpoint.tick!=tick)return "no current path";
        StringBuilder text=new StringBuilder("via=");
        Cell c=checkpoint.probe;
        for(int i=0;c!=null && i<48;i++,c=c.upstream)text.append(c.point);
        if(c!=null)text.append("...");
        return text.toString();
    }

    Arrival find(ClientLevel world,BlockPos block,Vec3 ear,Vec3 src,boolean clear,ChannelAccess.ChannelHandle channel,
                 boolean starting,Energy energy){
        Field f=fields.get(block);
        if(f==null || f.root.point.distanceToSqr(src)>.25 || tick-f.lastUsed>40)
            f=create(block,src,ear);
        Playback saved=playing.get(channel);
        if(saved!=null && !saved.source.equals(src)){
            playing.remove(channel);
            saved=null;
        }
        f.lastUsed=tick;
        BlockPos here=BlockPos.containing(ear);
        Cell local=f.cells.get(here.asLong());
        if(clear){
            f.anchor(world,ear,f.root);
        }
        // Seed the visible end before the listener rounds the first corner.
        if(clear && local!=f.root && (local==null || local.upstream!=f.root)){
            Vec3 centre=Vec3.atCenterOf(here);
            if(Scene.clear(world,src,centre,block)){
                f.add(new Cell(here,centre,f.root,f.focus));
                local=f.cells.get(here.asLong());
            }
        }
        Arrival joined=null;
        if(!clear && saved==null && local==null){
            joined=diffract(world,f,ear,starting);
            if(joined==null)joined=connect(world,f,ear,starting);
        }
        // Reserve part of the shared tick for a short attack arriving after
        // the routine updates. Unused work stays within the same time limit.
        int reserve=starting?0:16;
        long available=availableNanos(starting);
        if(joined==null && remaining>reserve && available>0){
            long start=System.nanoTime();
            double displacement=f.focus.distanceTo(ear);
            int quota=Math.min(remaining-reserve,clear?2:local==null?64:32);
            for(int i=0;i<quota;i++){
                if(System.nanoTime()-start>=available)break;
                // Reserve work for the other arm of a loop even after reaching the ear.
                Cell next=i<8?f.nearby(here):null;
                if(next==null && !clear){
                    // Bound the old priority by the listener's displacement, so
                    // walking reopens useful branches without rebuilding the heap.
                    Cell head=f.front.peek();
                    if(head==null || local!=null && head.priority>local.cost+displacement+2)break;
                    next=f.front.poll();
                }
                if(next==null)break;
                if(next.expanded || !f.current(next))continue;
                remaining--;
                // The same visibility shortcut works from the source side when
                // an obstacle hides the source from every listener probe.
                if(!clear && local==null && saved==null && next.upstream!=null
                    && next.point.distanceToSqr(next.upstream.point)>=4
                    && Scene.clear(world,next.point,ear,block) && f.connected(world,next,tick)){
                    f.anchor(world,ear,next);
                    Cell probe=f.listenerProbe;
                    joined=new Arrival(probe.flow,probe.length,probe.bends);
                    f.front.add(next);
                    break;
                }
                Cell join=!clear && saved==null && listener!=null && !listener.invalid
                    ?listener.cells.get(next.block.asLong()):null;
                if(join!=null && f.connected(world,next,tick)
                    && Scene.clear(world,next.point,join.point,f.root.block)){
                    joined=bridge(world,f,ear,next,join);
                    if(joined!=null){
                        f.front.add(next);
                        break;
                    }
                }
                f.expand(world,next);
                local=f.cells.get(here.asLong());
            }
            nanos-=System.nanoTime()-start;
        }
        Arrival result=clear?null:f.sample(world,ear,tick,energy);
        if(result==null)result=joined;
        if(joined!=null)local=f.cells.get(here.asLong());
        if(result!=null && saved!=null){
            Checkpoint previous=saved.history.getFirst();
            boolean conflict=false;
            if(previous.arrival!=null && previous.listener.distanceToSqr(ear)<4){
                Vec3 prior=previous.arrival.direction;
                double agreement=prior.dot(result.direction);
                // A near tie between opposite passages has no reliable bearing.
                // Keep the previous bearing briefly only while that path is open.
                if(agreement<.5 && tick-previous.tick<=8 &&
                    Scene.clear(world,ear,previous.probe.point,block) && f.connected(world,previous.probe,tick)){
                    double ratio=cost(previous.arrival.length,previous.arrival.bends)/cost(result.length,result.bends);
                    if(ratio<1.08){
                        conflict=true;
                        if(saved.conflictSince<0)saved.conflictSince=tick;
                        if(tick-saved.conflictSince<4){
                            Vec3 mixed=prior.lerp(result.direction,.25).normalize();
                            result=new Arrival(mixed,result.length,result.bends);
                        }
                    }
                }
            }
            if(!conflict)saved.conflictSince=-1;
        }
        if(!clear && result==null && saved!=null){
            result=reconnect(world,f,ear,saved);
            if(result==null)result=diffract(world,f,ear,starting);
        }
        if(!clear && result==null && (f.invalid || f.full() || f.front.isEmpty())){
            fields.remove(block);
            return null;
        }
        if(result!=null && (f.invalid || local==null && f.full())){
            Cell connected=f.listenerProbe;
            f=create(block,src,ear);
            f.listenerProbe=connected;
            f.lastUsed=tick;
            local=null;
        }
        if(result!=null){
            f.lastFound=tick;
            if(energy.samples==0){
                energy.add(result.direction,result.length,result.bends,ear.distanceTo(src),1,1);
                energy.volume=1;
            }
        }
        if((result!=null || clear) && f.root.point.equals(src)){
            if(saved==null){
                saved=new Playback(src);
                playing.put(channel,saved);
            }
            saved.remember(ear,f.listenerProbe,result,tick);
        }
        // Resume expansion on this side of a gap without rebuilding the field.
        if(result!=null && local==null && !f.full()){
            Vec3 centre=Vec3.atCenterOf(here);
            Cell probe=f.listenerProbe;
            if(Scene.clear(world,probe.point,centre,block)){
                f.add(probe.point.equals(centre)?probe:new Cell(here,centre,probe,f.focus));
            }
        }
        return result;
    }
}
