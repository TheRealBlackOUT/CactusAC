package dev.cactusac;

import ac.grim.grimac.checks.impl.fly.FlyPhysics;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.AbstractHorse;
import org.bukkit.entity.Boat;
import org.bukkit.entity.Camel;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Horse;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Minecart;
import org.bukkit.entity.Pig;
import org.bukkit.entity.Player;
import org.bukkit.entity.Strider;
import org.bukkit.event.Listener;
import org.bukkit.event.EventHandler;
import org.bukkit.event.entity.EntityDismountEvent;
import org.bukkit.event.entity.EntityMountEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.util.Vector;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;

/** Heuristic for player-controlled vehicles maintaining physically implausible flight. */
final class EntityFlyCheck implements Listener {
    private static final int HISTORY=48;
    private static final long CONTROL_TIMEOUT=1_100_000_000L;
    private static final long FLAG_COOLDOWN=2_000_000_000L;
    private static final double GRAVITY=0.08D;
    private static final double DRAG=0.98D;

    private static final class Sample {
        final double x,y,z,dx,dy,dz,velocityY,horizontal;
        final long nanos;
        final boolean onGround;
        Sample(Location location,Vector velocity,boolean onGround,long nanos,double oldX,double oldY,double oldZ) {
            x=location.getX();y=location.getY();z=location.getZ();dx=x-oldX;dy=y-oldY;dz=z-oldZ;
            velocityY=velocity.getY();horizontal=Math.hypot(dx,dz);this.onGround=onGround;this.nanos=nanos;
        }
    }

    private static final class Compensation {
        final int pingMs;
        final double tickMillis,lagFactor,motionSlack;
        final int grace;
        Compensation(int ping,double tick) {
            pingMs=Math.max(0,Math.min(1000,ping));tickMillis=clamp(tick,25,250);
            double pingFactor=Math.min(1.0D,pingMs/350.0D);
            double tickFactor=clamp((tickMillis-50.0D)/150.0D,0,1);
            lagFactor=Math.max(pingFactor,tickFactor);
            motionSlack=1.0D+lagFactor*0.5D;grace=(int)Math.ceil(lagFactor*5.0D);
        }
        double threshold(double base){return base*motionSlack;}
        int ticks(int base){return base+grace;}
    }

    private static final class State {
        final Deque<Sample> samples=new ArrayDeque<>(HISTORY);
        final Deque<Double> residuals=new ArrayDeque<>(HISTORY);
        final Deque<Long> intervals=new ArrayDeque<>(HISTORY);
        UUID entityId,controllerId;
        double x,y,z,buffer,confidence,lastDy,groundY,peakY;
        long lastControl,lastFlag,lastSample,lastMount,lastDismount,lastEnvironment;
        int airTicks,hoverTicks,ascendingTicks,groundMismatch,stationaryTicks;
        int noGravityTicks,upwardBursts,waterTicks,lagGrace,controlPackets;
        boolean initialized,hadSupport,recentMount,recentDismount;
        String lastEvidence="none";
        void resetMotion() {
            samples.clear();residuals.clear();intervals.clear();
            airTicks=hoverTicks=ascendingTicks=groundMismatch=stationaryTicks=0;
            noGravityTicks=upwardBursts=waterTicks=0;buffer=0;confidence=0;lastDy=0;
        }
    }

    private final CactusAC plugin;
    private final Map<UUID,State> states=new HashMap<>();
    private long lastTick=System.nanoTime();
    private double tickMillis=50.0D;

    EntityFlyCheck(CactusAC plugin) {
        this.plugin=plugin;
        plugin.getServer().getScheduler().runTaskTimer(plugin,this::tick,1L,1L);
    }

    /** Called on the primary thread after ProtocolLib has copied steering values. */
    void handleControl(Player player,float sideways,float forward) {
        if(!Float.isFinite(sideways)||!Float.isFinite(forward))return;
        if(Math.abs(sideways)<0.08F&&Math.abs(forward)<0.08F)return;
        Entity vehicle=player.getVehicle();if(vehicle==null||!isCandidate(vehicle))return;
        State state=states.computeIfAbsent(vehicle.getUniqueId(),id->new State());
        long now=System.nanoTime();
        if(!player.getUniqueId().equals(state.controllerId)||!vehicle.getUniqueId().equals(state.entityId)) {
            state.resetMotion();state.entityId=vehicle.getUniqueId();state.controllerId=player.getUniqueId();
            state.x=vehicle.getLocation().getX();state.y=vehicle.getLocation().getY();state.z=vehicle.getLocation().getZ();state.initialized=true;
        }
        state.lastControl=now;state.controlPackets=Math.min(1000,state.controlPackets+1);
    }

    private void tick() {
        long now=System.nanoTime();double observed=(now-lastTick)/1_000_000.0D;lastTick=now;
        if(Double.isFinite(observed)&&observed>0)tickMillis=tickMillis*0.82D+observed*0.18D;
        if(!plugin.getConfig().getBoolean("entity-fly.enabled",false)||plugin.handedToGrim("entity-fly")){states.clear();return;}
        Iterator<Map.Entry<UUID,State>> iterator=states.entrySet().iterator();
        while(iterator.hasNext()) {
            Map.Entry<UUID,State> entry=iterator.next();State state=entry.getValue();
            Entity entity=plugin.getServer().getEntity(entry.getKey());
            state.controlPackets=Math.max(0,state.controlPackets-1);
            if(entity==null||!entity.isValid()||entity.isDead()){iterator.remove();continue;}
            Player controller=findController(entity,state);
            if(controller==null||!controller.isOnline()||controller.isDead()||plugin.isBypassed(controller)) {
                if(now-state.lastControl>CONTROL_TIMEOUT)iterator.remove();continue;
            }
            if(now-state.lastControl>CONTROL_TIMEOUT){state.buffer=Math.max(0,state.buffer-0.5D);continue;}
            if(!isCandidate(entity)||isLegitimateEnvironment(entity)||isExemptController(controller)) {state.resetMotion();continue;}
            sampleEntity(entity,controller,state,now);
        }
    }

    private Player findController(Entity entity,State state) {
        if(state.controllerId!=null) {
            Player remembered=plugin.getServer().getPlayer(state.controllerId);
            if(remembered!=null&&remembered.isOnline()&&remembered.getVehicle()!=null
                    &&remembered.getVehicle().getUniqueId().equals(entity.getUniqueId()))return remembered;
        }
        for(Entity passenger:entity.getPassengers())if(passenger instanceof Player player) {
            state.controllerId=player.getUniqueId();state.entityId=entity.getUniqueId();return player;
        }
        return null;
    }

    private void sampleEntity(Entity entity,Player controller,State state,long now) {
        Location location=entity.getLocation();
        if(!finite(location)||!location.getWorld().isChunkLoaded(location.getBlockX()>>4,location.getBlockZ()>>4))return;
        if(!state.initialized||now-state.lastSample>1_500_000_000L||isLargeDiscontinuity(state,location)) {
            rebase(state,location,now);return;
        }
        long elapsed=now-state.lastSample;
        Compensation compensation=new Compensation(controller.getPing(),tickMillis);
        Sample sample=new Sample(location,entity.getVelocity(),entity.isOnGround(),now,state.x,state.y,state.z);
        append(state,sample,elapsed,entity);
        state.x=sample.x;state.y=sample.y;state.z=sample.z;state.lastSample=now;
        updateCounters(state,sample);
        if(isGrounded(entity,state,now)){state.groundY=sample.y;state.peakY=sample.y;decayGround(state);return;}
        state.airTicks++;
        state.peakY=Math.max(state.peakY,sample.y);
        // A horse or camel may jump very high, the same arc looks like a rise plus a hover to the evidence below, so the
        // scores added up and flagged normal jumps. While the mount stays inside the arc its own jump strength allows
        // (apex, rise time and fall time from the peak), nothing is evaluated.
        if(entity instanceof AbstractHorse horse && withinJumpArc(horse,state,sample.y)){
            state.buffer=Math.max(0.0D,state.buffer-0.5D);
            return;
        }
        double score=evaluate(entity,controller,state,compensation);
        applyBuffer(controller,entity,state,compensation,score,now);
    }

    private double evaluate(Entity entity,Player controller,State s,Compensation c) {
        if(s.samples.size()<c.ticks(7))return 0;
        double score=0;
        score+=hoverEvidence(s,c);
        score+=gravityEvidence(s,c);
        score+=unsupportedRise(s,c);
        score+=vehicleGroundSpoof(s,c);
        score+=velocityEvidence(s,c);
        score+=verticalPlateau(s,c);
        score+=repeatedRise(s,c);
        score+=fallSuppression(s,c);
        score+=airControlEvidence(s,c);
        score+=motionVarianceEvidence(s,c);
        score+=packetControlEvidence(s,c);
        score+=longAirEvidence(s,c);
        score+=heightGainEvidence(s,c);
        score+=accelerationEvidence(s,c);
        score+=microHoverEvidence(s,c);
        score+=oscillationEvidence(s,c);
        score+=horizontalDriftEvidence(s,c);
        score+=gravityResidualEvidence(s,c);
        score+=recoveryEvidence(s,c);
        score+=stableVelocityEvidence(s,c);
        score+=verticalBurstEvidence(s,c);
        score+=noFallEvidence(s,c);
        score+=airTimeEvidence(s,c);
        score+=stationaryEvidence(s,c);
        score+=multiWindowEvidence(s,c);
        score+=supportDistanceEvidence(entity,s,c);
        score+=entityVelocityMismatch(entity,s,c);
        score+=sustainedControlEvidence(s,c);
        score+=lateFallEvidence(s,c);
        score+=repeatHoverWindows(s,c);
        score+=upwardWithoutImpulse(s,c);
        score+=verticalLockEvidence(s,c);
        score+=horizontalWhileLocked(s,c);
        score+=groundFlagContradiction(s,c);
        score+=longAirFlatEvidence(s,c);
        score+=tinyStepEvidence(s,c);
        score+=velocitySignEvidence(s,c);
        score+=terminalVelocityEvidence(s,c);
        score+=flatTrajectoryEvidence(s,c);
        score+=repeatedControlEvidence(s,c);
        score+=vehicleTypeEvidence(entity,s,c);
        score+=passengerMotionEvidence(entity,controller,s,c);
        score+=profiledGravityPredictionEvidence(entity,s,c);
        score+=serverVelocityPredictionEvidence(entity,s,c);
        score+=unsupportedVerticalControlEvidence(entity,s,c);
        score+=noGravityStateEvidence(entity,s,c);
        score+=mountGraceEvidence(s,c);
        score+=environmentTransitionEvidence(entity,s,c);
        score+=slowTickEvidence(s,c);
        score+=pingWindowEvidence(s,c);
        score+=supportRecheckEvidence(entity,s,c);
        score+=verticalMomentumEvidence(s,c);
        score+=horizontalMomentumEvidence(s,c);
        score+=packetIntervalEvidence(s,c);
        score+=upwardPlateauEvidence(s,c);
        score+=descentVarianceEvidence(s,c);
        score+=heightRetentionEvidence(s,c);
        score+=repeatedNeutralEvidence(s,c);
        score+=motionEnvelopeEvidence(s,c);
        score+=slowDescentEvidence(s,c);
        score+=stationaryHoverEvidence(s,c);
        score+=riseFallRatioEvidence(s,c);
        score+=packetBurstEvidence(s,c);
        score+=lowVarianceDriftEvidence(s,c);
        score+=vehicleAirDurationEvidence(s,c);
        score+=repeatedHeightEvidence(s,c);
        score+=verticalMomentumReversalEvidence(s,c);
        score+=horizontalToVerticalRatioEvidence(s,c);
        score+=unsupportedControlWindow(s,c);
        score+=lateGravityEvidence(s,c);
        score+=microCorrectionEvidence(s,c);
        score+=positionStaircaseEvidence(s,c);
        score+=nearZeroAccelerationEvidence(s,c);
        score+=repeatedNeutralVerticalEvidence(s,c);
        score+=fallDistanceEvidence(s,c);
        score+=riseDurationEvidence(s,c);
        score+=serverVelocityAgreementEvidence(entity,s,c);
        score+=controlContinuityEvidence(s,c);
        score+=environmentalSupportEvidence(entity,s,c);
        score+=lagAdjustedConfidenceEvidence(s,c);
        score+=extendedHoverEvidence(s,c);
        score+=persistentRiseEvidence(s,c);
        score+=flatVelocityWindow(s,c);
        score+=fallCurveBreakEvidence(s,c);
        score+=verticalDisplacementBalance(s,c);
        score+=controlToMotionEvidence(s,c);
        score+=longitudinalStabilityEvidence(s,c);
        score+=unsupportedAltitudeEvidence(entity,s,c);
        score+=pingCompensatedWindowEvidence(s,c);
        score+=tickCompensatedWindowEvidence(s,c);
        score+=repeatedGravityResidualEvidence(s,c);
        score+=airborneNoSupportEvidence(entity,s,c);
        score+=multiScaleHoverEvidence(s,c);
        score+=fallingVelocityFloorEvidence(s,c);
        score+=repeatedUpwardCorrectionEvidence(s,c);
        score+=movementTimeNormalizationEvidence(s,c);
        score+=vehicleAirborneRatioEvidence(s,c);
        score+=longHoverAndInputEvidence(s,c);
        score+=verticalMomentumFlatlineEvidence(s,c);
        score+=environmentalTransitionGrace(entity,s,c);
        score+=serverTickVarianceEvidence(s,c);
        score+=sampleAgeEvidence(s,c);
        score+=heightRetentionAcrossWindows(s,c);
        score+=sustainedNoSupportEvidence(entity,s,c);
        score+=lagAwareEvidence(s,c);
        return clamp(score,0,20);
    }

    private double hoverEvidence(State s,Compensation c) {
        int level=countLevel(s,Math.min(16,s.samples.size()),c.threshold(0.014D));
        return s.airTicks>=c.ticks(12)&&level>=c.ticks(8)?0.9D+level*0.04D:0;
    }
    private double gravityEvidence(State s,Compensation c) {
        double residual=meanAbs(s.residuals,Math.min(14,s.residuals.size()));
        return residual>c.threshold(0.05D)&&s.airTicks>c.ticks(9)?clamp(residual*4,0,1.6D):0;
    }
    private double unsupportedRise(State s,Compensation c) {
        return s.ascendingTicks>=c.ticks(7)&&sumRise(s,10)>c.threshold(0.25D)?1.0D:0;
    }
    private double vehicleGroundSpoof(State s,Compensation c) {
        int flags=countGroundFlags(s,16);int unsupported=countUnsupported(s,16);
        return flags>=c.ticks(8)&&unsupported>=c.ticks(9)?0.9D:0;
    }
    private double velocityEvidence(State s,Compensation c) {
        double mean=meanVelocity(s,8);double expected=meanExpectedGravity(s,8);
        return Math.abs(mean-expected)>c.threshold(0.13D)&&s.airTicks>10?0.65D:0;
    }
    private double verticalPlateau(State s,Compensation c) {
        return s.airTicks>c.ticks(15)&&variance(s,14)<c.threshold(0.0002D)&&meanAbsDy(s,14)<0.009D?0.85D:0;
    }
    private double repeatedRise(State s,Compensation c) {return countRiseBursts(s,24)>=3&&s.airTicks>18?0.8D:0;}
    private double fallSuppression(State s,Compensation c) {return countSuppressedFall(s,16)>=c.ticks(10)?0.9D:0;}
    private double airControlEvidence(State s,Compensation c) {return s.airTicks>c.ticks(12)&&meanHorizontal(s,12)>0.07D&&meanAbsDy(s,12)<0.015D?0.7D:0;}
    private double motionVarianceEvidence(State s,Compensation c) {return s.airTicks>15&&variance(s,18)<0.0001D&&meanAbsDy(s,18)<0.006D?0.65D:0;}
    private double packetControlEvidence(State s,Compensation c) {return s.controlPackets>12&&s.airTicks>12&&s.lastControl>0?0.25D:0;}
    private double longAirEvidence(State s,Compensation c) {return s.airTicks>c.ticks(35)&&sumFall(s,30)<0.2D&&Math.abs(sumDy(s,30))<0.3D?1.0D:0;}
    private double heightGainEvidence(State s,Compensation c) {return sumRise(s,24)>1.1D&&sumFall(s,24)<0.18D&&s.airTicks>20?0.8D:0;}
    private double accelerationEvidence(State s,Compensation c) {return meanAcceleration(s,12)<0.001D&&meanHorizontal(s,12)>0.06D&&s.airTicks>12?0.55D:0;}
    private double microHoverEvidence(State s,Compensation c) {return countTinyDy(s,20,c.threshold(0.004D))>=c.ticks(12)?0.7D:0;}
    private double oscillationEvidence(State s,Compensation c) {return countReversals(s,20)>=c.ticks(6)?0.6D:0;}
    private double horizontalDriftEvidence(State s,Compensation c) {return sumHorizontal(s,12)>1.0D&&sumFall(s,12)<0.08D&&s.airTicks>10?0.6D:0;}
    private double gravityResidualEvidence(State s,Compensation c) {return meanAbs(s.residuals,20)>c.threshold(0.06D)&&s.airTicks>15?0.75D:0;}
    private double recoveryEvidence(State s,Compensation c) {return countFallToRise(s,24)>=3&&s.airTicks>18?0.7D:0;}
    private double stableVelocityEvidence(State s,Compensation c) {return Math.abs(meanVelocity(s,16))<0.012D&&variance(s,16)<0.00015D&&s.airTicks>16?0.6D:0;}
    private double verticalBurstEvidence(State s,Compensation c) {return countUpward(s,16,0.03D)>=c.ticks(8)?0.8D:0;}
    private double noFallEvidence(State s,Compensation c) {return countNonDescending(s,16)>=c.ticks(11)&&s.airTicks>14?0.75D:0;}
    private double airTimeEvidence(State s,Compensation c) {return s.airTicks>c.ticks(28)&&sumFall(s,20)<0.25D?0.75D:0;}
    private double stationaryEvidence(State s,Compensation c) {return countStill(s,18)<c.ticks(4)&&meanAbsDy(s,18)<0.01D&&s.airTicks>14?0.35D:0;}
    private double multiWindowEvidence(State s,Compensation c) {return Math.abs(meanVelocity(s,6))<0.014D&&Math.abs(meanVelocity(s,18))<0.018D&&s.airTicks>18?0.55D:0;}
    private double supportDistanceEvidence(Entity entity,State s,Compensation c) {return !hasSupport(entity.getLocation())&&s.airTicks>c.ticks(15)&&sumFall(s,12)<0.12D?0.65D:0;}
    private double entityVelocityMismatch(Entity entity,State s,Compensation c) {return Math.abs(entity.getVelocity().getY()-meanVelocity(s,5))>c.threshold(0.15D)&&s.airTicks>8?0.5D:0;}
    private double sustainedControlEvidence(State s,Compensation c) {return s.controlPackets>25&&s.airTicks>c.ticks(20)&&s.hoverTicks>8?0.5D:0;}

    private void applyBuffer(Player player,Entity entity,State s,Compensation c,double score,long now) {
        double required=plugin.getConfig().getDouble("entity-fly.evidence-threshold",5.0D)+c.lagFactor*1.5D;
        if(now-s.lastMount<1_000_000_000L||now-s.lastDismount<1_000_000_000L)required+=2.0D;
        s.confidence=clamp(s.confidence*0.8D+score*0.2D,0,12);
        if(score>=required)s.buffer=Math.min(14,s.buffer+Math.min(1.35D,(score-required+1)*0.25D));
        else s.buffer=Math.max(0,s.buffer-0.2D-c.lagFactor*0.28D);
        s.lastEvidence="hover="+s.hoverTicks+",gravity="+s.noGravityTicks+",air="+s.airTicks+",score="+String.format(java.util.Locale.ROOT,"%.2f",score);
        double limit=plugin.getConfig().getDouble("entity-fly.buffer",7.0D);
        if(s.buffer>=limit&&now-s.lastFlag>=FLAG_COOLDOWN) {
            s.lastFlag=now;
            final String detail=String.format(java.util.Locale.ROOT,"Entity Fly (Heuristik): entity=%s score=%.2f buffer=%.2f ping=%d lag=%.2f evidence=%s",
                    entity.getType(),score,s.buffer,c.pingMs,c.lagFactor,s.lastEvidence);
            final double weight=plugin.getConfig().getDouble("entity-fly.weight",0.0D);
            if(weight>0.0D)plugin.flag(player,"Entity Fly",weight,detail);else plugin.alert(player,detail);
            s.buffer=limit*0.4D;
        }
    }

    private void updateCounters(State s,Sample sample) {
        if(Math.abs(sample.dy)<0.01D)s.hoverTicks++;else s.hoverTicks=Math.max(0,s.hoverTicks-1);
        if(sample.dy>0.02D){s.ascendingTicks++;s.noGravityTicks++;}else{s.ascendingTicks=Math.max(0,s.ascendingTicks-1);s.noGravityTicks=Math.max(0,s.noGravityTicks-1);}
        if(sample.horizontal<0.002D)s.stationaryTicks++;else s.stationaryTicks=Math.max(0,s.stationaryTicks-1);
        if(sample.onGround)s.groundMismatch++;else s.groundMismatch=Math.max(0,s.groundMismatch-1);
    }

    private static void append(State s,Sample sample,long elapsed,Entity entity) {
        if(s.samples.size()>=HISTORY)s.samples.removeFirst();s.samples.addLast(sample);
        if(s.intervals.size()>=HISTORY)s.intervals.removeFirst();s.intervals.addLast(elapsed/1_000_000L);
        if(s.samples.size()>1) {
            double ticks=clamp(elapsed/50_000_000.0D,0.25D,4.0D);
            double gravity=vehicleGravity(entity);
            double expected=predictVerticalVelocity(s.lastDy,ticks,gravity,DRAG);
            double residual=sample.dy-expected;
            if(s.residuals.size()>=HISTORY)s.residuals.removeFirst();s.residuals.addLast(residual);
        }
        s.lastDy=sample.dy;
    }

    private static double predictVerticalVelocity(double initial,double ticks,double gravity,double drag) {
        double velocity=initial;
        int whole=(int)Math.min(8.0D,Math.floor(ticks));
        for(int i=0;i<whole;i++)velocity=(velocity-gravity)*drag;
        double fraction=ticks-whole;
        if(fraction>0.0D)velocity=(velocity-gravity*fraction)*Math.pow(drag,fraction);
        return velocity;
    }

    /** Vehicle-specific gravity envelope with separate movement profiles. */
    private static double vehicleGravity(Entity entity) {
        if(!entity.hasGravity())return 0.0D;
        if(entity instanceof Boat)return 0.04D;
        if(entity instanceof Minecart)return 0.04D;
        return GRAVITY;
    }

    /** True while the horse is on a path a jump with its jump strength (plus margin) can explain. */
    private static boolean withinJumpArc(AbstractHorse horse,State s,double y) {
        double strength=horse.getJumpStrength();
        if(!(strength>0.0D))strength=1.0D; // unknown: assume the strongest jump, never flag by mistake
        double v0=Math.min(1.5D,strength)+0.2D;
        double gravity=0.08D;
        double apex=FlyPhysics.apexHeight(v0,gravity);
        int allowed=FlyPhysics.riseTicks(v0,gravity)+FlyPhysics.fallTicks(Math.max(0.0D,s.peakY-y),gravity)+14;
        return y-s.groundY<=apex+0.9D&&s.airTicks<=allowed;
    }

    private boolean isGrounded(Entity entity,State state,long now) {
        // Entity#isOnGround is not used: for a vehicle the client reports it with its movement packet, a flying hack would
        // simply set it to true. Support is judged from the world only.
        if(hasSupport(entity.getLocation()))return true;
        if(isLiquid(entity.getLocation())||isBubble(entity.getLocation()))return true;
        return false;
    }

    private static boolean isCandidate(Entity entity) {
        EntityType type=entity.getType();
        return entity instanceof Boat||entity instanceof Minecart||entity instanceof Horse
                ||entity instanceof Pig||entity instanceof Strider||entity instanceof Camel
                ||type==EntityType.DONKEY||type==EntityType.MULE||type==EntityType.SKELETON_HORSE
                ||type==EntityType.ZOMBIE_HORSE;
    }

    private static boolean isExemptController(Player player) {
        return player.isDead()||player.getAllowFlight()||player.isFlying()||player.isGliding()
                ||player.isSwimming()||player.isRiptiding()||player.isSleeping();
    }

    private static boolean isLegitimateEnvironment(Entity entity) {
        Location location=entity.getLocation();Material at=location.getBlock().getType();
        Material below=location.clone().subtract(0,0.35D,0).getBlock().getType();
        if(entity instanceof Boat) {
            if(isWaterMaterial(at)||isWaterMaterial(below)||at==Material.BUBBLE_COLUMN||below==Material.BUBBLE_COLUMN)return true;
        }
        if(entity instanceof Strider strider&&strider.isInLava())return true;
        if(entity instanceof Minecart) {
            Material rail=location.clone().subtract(0,0.15D,0).getBlock().getType();
            if(rail.name().contains("RAIL"))return true;
        }
        return isLiquid(location)||isWaterMaterial(below)||at==Material.BUBBLE_COLUMN||below==Material.BUBBLE_COLUMN
                ||at==Material.COBWEB||below==Material.COBWEB;
    }

    private static boolean isWaterMaterial(Material material) {
        return material==Material.WATER||material==Material.KELP||material==Material.SEAGRASS
                ||material==Material.TALL_SEAGRASS;
    }

    private static boolean isLiquid(Location location) {
        Material a=location.getBlock().getType();Material b=location.clone().subtract(0,0.2D,0).getBlock().getType();
        return a==Material.WATER||a==Material.LAVA||b==Material.WATER||b==Material.LAVA;
    }

    private static boolean isBubble(Location location) {
        return location.getBlock().getType()==Material.BUBBLE_COLUMN
                ||location.clone().subtract(0,0.3D,0).getBlock().getType()==Material.BUBBLE_COLUMN;
    }

    private static boolean hasSupport(Location location) {
        World world=location.getWorld();if(world==null)return true;
        int bx=location.getBlockX(),by=location.getBlockY(),bz=location.getBlockZ();
        for(int x=bx-1;x<=bx+1;x++)for(int z=bz-1;z<=bz+1;z++) {
            if(!world.isChunkLoaded(x>>4,z>>4))continue;
            for(int y=by-2;y<=by-1;y++)if(world.getBlockAt(x,y,z).getType().isSolid())return true;
        }
        return false;
    }

    private static boolean finite(Location l) {return Double.isFinite(l.getX())&&Double.isFinite(l.getY())&&Double.isFinite(l.getZ());}
    private static boolean isLargeDiscontinuity(State s,Location l) {return Math.abs(l.getX()-s.x)>8||Math.abs(l.getY()-s.y)>8||Math.abs(l.getZ()-s.z)>8;}

    private static void rebase(State s,Location l,long now) {s.resetMotion();s.x=l.getX();s.y=l.getY();s.z=l.getZ();s.groundY=l.getY();s.peakY=l.getY();s.lastSample=now;s.initialized=true;}
    private static void decayGround(State s) {s.airTicks=s.hoverTicks=s.ascendingTicks=s.noGravityTicks=s.groundMismatch=0;s.buffer=Math.max(0,s.buffer-1.4D);s.confidence=Math.max(0,s.confidence-0.8D);}


    private double lateFallEvidence(State s,Compensation c) {
        return s.airTicks>c.ticks(16)&&sumFall(s,16)<0.09D&&sumRise(s,16)<0.1D?0.65D:0.0D;
    }
    private double repeatHoverWindows(State s,Compensation c) {
        int shortWindow=countLevel(s,8,c.threshold(0.012D));
        int longWindow=countLevel(s,20,c.threshold(0.012D));
        return shortWindow>=c.ticks(6)&&longWindow>=c.ticks(15)?0.75D:0.0D;
    }
    private double upwardWithoutImpulse(State s,Compensation c) {
        return countUpward(s,18,c.threshold(0.025D))>=c.ticks(9)&&s.airTicks>12?0.8D:0.0D;
    }
    private double verticalLockEvidence(State s,Compensation c) {
        return s.airTicks>16&&Math.abs(meanVelocity(s,18))<0.008D&&variance(s,18)<0.00007D?0.7D:0.0D;
    }
    private double horizontalWhileLocked(State s,Compensation c) {
        return meanHorizontal(s,16)>c.threshold(0.07D)&&meanAbsDy(s,16)<0.01D&&s.airTicks>14?0.6D:0.0D;
    }
    private double groundFlagContradiction(State s,Compensation c) {
        return countGroundFlags(s,18)>=c.ticks(8)&&countUnsupported(s,18)>=c.ticks(11)?0.7D:0.0D;
    }
    private double longAirFlatEvidence(State s,Compensation c) {
        return s.airTicks>c.ticks(32)&&sumFall(s,24)<0.2D&&Math.abs(sumDy(s,24))<0.25D?0.8D:0.0D;
    }
    private double tinyStepEvidence(State s,Compensation c) {
        return countTinyDy(s,24,c.threshold(0.0045D))>=c.ticks(14)&&s.airTicks>18?0.65D:0.0D;
    }
    private double velocitySignEvidence(State s,Compensation c) {
        return countUpward(s,18,0.01D)>=c.ticks(12)&&countNonDescending(s,18)>=c.ticks(14)?0.6D:0.0D;
    }
    private double terminalVelocityEvidence(State s,Compensation c) {
        return s.airTicks>20&&sumFall(s,20)<0.25D&&countSuppressedFall(s,20)>=c.ticks(13)?0.75D:0.0D;
    }
    private double flatTrajectoryEvidence(State s,Compensation c) {
        return s.airTicks>18&&Math.abs(sumDy(s,20))<0.12D&&variance(s,20)<0.0001D?0.55D:0.0D;
    }
    private double repeatedControlEvidence(State s,Compensation c) {
        return s.controlPackets>40&&s.airTicks>c.ticks(22)&&s.hoverTicks>10?0.45D:0.0D;
    }
    private double vehicleTypeEvidence(Entity entity,State s,Compensation c) {
        if (isLegitimateEnvironment(entity) || hasSupport(entity.getLocation())) return 0.0D;
        int minimumAir;
        double hoverWeight;
        if (entity instanceof Boat) { minimumAir = 22; hoverWeight = 0.30D; }
        else if (entity instanceof Minecart) { minimumAir = 18; hoverWeight = 0.28D; }
        else if (entity instanceof Strider) { minimumAir = 16; hoverWeight = 0.22D; }
        else if (entity instanceof Camel) { minimumAir = 19; hoverWeight = 0.24D; }
        else if (entity instanceof Horse || entity instanceof Pig) { minimumAir = 17; hoverWeight = 0.24D; }
        else { minimumAir = 20; hoverWeight = 0.20D; }
        if (s.airTicks < c.ticks(minimumAir) || s.hoverTicks < c.ticks(9)) return 0.0D;
        double expectedGravity = vehicleGravity(entity);
        double residual = meanAbs(s.residuals, Math.min(12, s.residuals.size()));
        double gravityWeight = expectedGravity <= 0.0D ? 0.18D : 0.0D;
        if (expectedGravity > 0.0D && residual > c.threshold(expectedGravity * 0.85D)) gravityWeight = 0.12D;
        return hoverWeight + gravityWeight;
    }
    private double passengerMotionEvidence(Entity entity,Player controller,State s,Compensation c) {
        if(controller.getVehicle()==null||!controller.getVehicle().getUniqueId().equals(entity.getUniqueId()))return 0.0D;
        return s.airTicks>12&&meanAbsDy(s,12)<0.012D&&entity.getPassengers().size()>1?0.2D:0.0D;
    }
    /** Checks whether the observed vertical path stays inside the vehicle's gravity envelope. */
    private double profiledGravityPredictionEvidence(Entity entity,State s,Compensation c) {
        if(!entity.hasGravity()||s.residuals.size()<c.ticks(8))return 0.0D;
        double residual=meanAbs(s.residuals,Math.min(16,s.residuals.size()));
        double limit=entity instanceof Boat||entity instanceof Minecart?0.085D:0.105D;
        return residual>c.threshold(limit)&&s.airTicks>c.ticks(10)?0.55D:0.0D;
    }

    /** Compares server velocity with the displacement timeline, not just a single sample. */
    private double serverVelocityPredictionEvidence(Entity entity,State s,Compensation c) {
        if(s.samples.size()<c.ticks(7))return 0.0D;
        double displacement=meanVelocity(s,6);
        double velocity=entity.getVelocity().getY();
        double mismatch=Math.abs(displacement-velocity);
        return mismatch>c.threshold(0.16D)&&s.airTicks>c.ticks(8)&&!isLegitimateEnvironment(entity)?0.45D:0.0D;
    }

    /** Repeated unsupported ascent while the mount has no server-side launch impulse. */
    private double unsupportedVerticalControlEvidence(Entity entity,State s,Compensation c) {
        if(hasSupport(entity.getLocation())||isLiquid(entity.getLocation())||isBubble(entity.getLocation()))return 0.0D;
        double vy=entity.getVelocity().getY();
        return s.ascendingTicks>c.ticks(6)&&sumRise(s,12)>c.threshold(0.28D)
                &&vy<c.threshold(0.08D)?0.65D:0.0D;
    }

    /** A disabled gravity flag is strong evidence only when the entity is airborne and player-driven. */
    private double noGravityStateEvidence(Entity entity,State s,Compensation c) {
        if(entity.hasGravity()||isLegitimateEnvironment(entity)||hasSupport(entity.getLocation()))return 0.0D;
        return s.airTicks>c.ticks(12)&&s.controlPackets>c.ticks(8)
                &&countUnsupported(s,Math.min(18,s.samples.size()))>c.ticks(10)?0.75D:0.0D;
    }
    private double mountGraceEvidence(State s,Compensation c) {
        return System.nanoTime()-s.lastMount<700_000_000L? -0.5D:0.0D;
    }
    private double environmentTransitionEvidence(Entity entity,State s,Compensation c) {
        Material below=entity.getLocation().clone().subtract(0,0.2D,0).getBlock().getType();
        return (below==Material.WATER||below==Material.LAVA||below==Material.BUBBLE_COLUMN)?-1.0D:0.0D;
    }
    private double slowTickEvidence(State s,Compensation c) {
        return c.tickMillis>85.0D? -0.35D:0.0D;
    }
    private double pingWindowEvidence(State s,Compensation c) {
        return c.pingMs>250? -0.25D:0.0D;
    }
    private double supportRecheckEvidence(Entity entity,State s,Compensation c) {
        if(hasSupport(entity.getLocation()))return -0.5D;
        return s.airTicks>c.ticks(18)?0.35D:0.0D;
    }
    private double verticalMomentumEvidence(State s,Compensation c) {
        double velocity=meanVelocity(s,8);
        return velocity>c.threshold(0.02D)&&s.airTicks>10?0.45D:0.0D;
    }
    private double horizontalMomentumEvidence(State s,Compensation c) {
        double horizontal=meanHorizontal(s,10);
        return horizontal>c.threshold(0.12D)&&meanAbsDy(s,10)<0.015D?0.4D:0.0D;
    }
    private double packetIntervalEvidence(State s,Compensation c) {
        double mean=meanInterval(s,16);
        return mean>0&&mean<45&&c.lagFactor<0.35D&&s.airTicks>15?0.25D:0.0D;
    }
    private double upwardPlateauEvidence(State s,Compensation c) {
        return sumRise(s,14)>0.3D&&sumFall(s,14)<0.08D&&s.airTicks>14?0.55D:0.0D;
    }
    private double descentVarianceEvidence(State s,Compensation c) {
        return s.airTicks>15&&meanVelocity(s,14)>-0.01D&&variance(s,14)<0.0002D?0.45D:0.0D;
    }
    private double heightRetentionEvidence(State s,Compensation c) {
        return s.airTicks>c.ticks(24)&&sumFall(s,24)<0.16D?0.6D:0.0D;
    }
    private double repeatedNeutralEvidence(State s,Compensation c) {
        return countLevel(s,24,0.008D)>=c.ticks(16)&&s.airTicks>18?0.65D:0.0D;
    }
    private double motionEnvelopeEvidence(State s,Compensation c) {
        double vertical=meanAbsDy(s,18),horizontal=meanHorizontal(s,18);
        return s.airTicks>20&&vertical<0.012D&&horizontal>0.04D?0.5D:0.0D;
    }


    private double slowDescentEvidence(State s,Compensation c) {
        double mean=meanVelocity(s,18);
        return s.airTicks>c.ticks(16)&&mean<0&&mean> -0.025D&&sumFall(s,18)<0.35D?0.45D:0.0D;
    }
    private double stationaryHoverEvidence(State s,Compensation c) {
        return countStill(s,20)>=c.ticks(14)&&countLevel(s,20,0.008D)>=c.ticks(14)&&s.airTicks>18?0.5D:0.0D;
    }
    private double riseFallRatioEvidence(State s,Compensation c) {
        double rise=sumRise(s,20),fall=sumFall(s,20);
        return rise>0.35D&&fall<0.08D&&s.airTicks>14?0.65D:0.0D;
    }
    private double packetBurstEvidence(State s,Compensation c) {
        double interval=meanInterval(s,20);
        return interval>0&&interval<38&&c.lagFactor<0.25D&&s.controlPackets>25?0.3D:0.0D;
    }
    private double lowVarianceDriftEvidence(State s,Compensation c) {
        return meanHorizontal(s,18)>0.08D&&variance(s,18)<0.00012D&&meanAbsDy(s,18)<0.01D?0.55D:0.0D;
    }
    private double vehicleAirDurationEvidence(State s,Compensation c) {
        return s.airTicks>c.ticks(40)&&sumFall(s,30)<0.25D?0.75D:0.0D;
    }
    private double repeatedHeightEvidence(State s,Compensation c) {
        double net=sumDy(s,24);
        return s.airTicks>20&&Math.abs(net)<0.08D&&countLevel(s,24,0.01D)>=c.ticks(14)?0.55D:0.0D;
    }
    private double verticalMomentumReversalEvidence(State s,Compensation c) {
        return countReversals(s,24)>=c.ticks(7)&&s.airTicks>18?0.45D:0.0D;
    }
    private double horizontalToVerticalRatioEvidence(State s,Compensation c) {
        double horizontal=sumHorizontal(s,16),vertical=sumFall(s,16)+sumRise(s,16);
        return horizontal>0.8D&&vertical<0.12D&&s.airTicks>14?0.5D:0.0D;
    }
    private double unsupportedControlWindow(State s,Compensation c) {
        return s.controlPackets>18&&s.airTicks>c.ticks(18)&&countUnsupported(s,20)>c.ticks(14)?0.4D:0.0D;
    }
    private double lateGravityEvidence(State s,Compensation c) {
        int count=countSuppressedFall(s,24);
        return count>=c.ticks(15)&&s.airTicks>22?0.6D:0.0D;
    }
    private double microCorrectionEvidence(State s,Compensation c) {
        int tiny=countTinyDy(s,24,0.006D);
        return tiny>=c.ticks(15)&&meanHorizontal(s,24)>0.03D?0.4D:0.0D;
    }
    private double positionStaircaseEvidence(State s,Compensation c) {
        int reversals=countReversals(s,24);
        return reversals>=c.ticks(8)&&variance(s,24)<0.0004D&&s.airTicks>18?0.35D:0.0D;
    }
    private double nearZeroAccelerationEvidence(State s,Compensation c) {
        return meanAcceleration(s,20)<0.0008D&&s.airTicks>c.ticks(16)&&meanHorizontal(s,20)>0.04D?0.45D:0.0D;
    }
    private double repeatedNeutralVerticalEvidence(State s,Compensation c) {
        int level=countLevel(s,30,0.009D);
        return level>=c.ticks(20)&&s.airTicks>25?0.55D:0.0D;
    }
    private double fallDistanceEvidence(State s,Compensation c) {
        return s.airTicks>c.ticks(22)&&sumFall(s,22)<0.1D&&sumRise(s,22)<0.15D?0.5D:0.0D;
    }
    private double riseDurationEvidence(State s,Compensation c) {
        return countUpward(s,20,0.018D)>=c.ticks(13)&&sumRise(s,20)>0.4D?0.55D:0.0D;
    }
    private double serverVelocityAgreementEvidence(Entity entity,State s,Compensation c) {
        double packet=meanVelocity(s,8),server=entity.getVelocity().getY();
        return Math.abs(packet-server)>c.threshold(0.18D)&&s.airTicks>10?0.35D:0.0D;
    }
    private double controlContinuityEvidence(State s,Compensation c) {
        long age=System.nanoTime()-s.lastControl;
        return age<250_000_000L&&s.controlPackets>30&&s.airTicks>c.ticks(20)?0.35D:0.0D;
    }
    private double environmentalSupportEvidence(Entity entity,State s,Compensation c) {
        Location location=entity.getLocation();
        Material below=location.clone().subtract(0,0.45D,0).getBlock().getType();
        if(below.isSolid())return -0.7D;
        return s.airTicks>c.ticks(16)?0.25D:0.0D;
    }
    private double lagAdjustedConfidenceEvidence(State s,Compensation c) {
        if(c.lagFactor>0.7D)return -0.4D;
        return s.airTicks>18&&s.hoverTicks>12?0.3D:0.0D;
    }


    private double extendedHoverEvidence(State s,Compensation c) {
        return s.hoverTicks>c.ticks(16)&&s.airTicks>c.ticks(20)?0.55D:0.0D;
    }
    private double persistentRiseEvidence(State s,Compensation c) {
        return s.ascendingTicks>c.ticks(8)&&sumRise(s,18)>c.threshold(0.45D)?0.55D:0.0D;
    }
    private double flatVelocityWindow(State s,Compensation c) {
        return Math.abs(meanVelocity(s,10))<0.006D&&variance(s,10)<0.00005D&&s.airTicks>16?0.45D:0.0D;
    }
    private double fallCurveBreakEvidence(State s,Compensation c) {
        return countSuppressedFall(s,22)>c.ticks(14)&&sumFall(s,22)<0.2D?0.6D:0.0D;
    }
    private double verticalDisplacementBalance(State s,Compensation c) {
        double up=sumRise(s,20),down=sumFall(s,20);
        return s.airTicks>20&&up>0.25D&&down<0.08D?0.5D:0.0D;
    }
    private double controlToMotionEvidence(State s,Compensation c) {
        return s.controlPackets>50&&s.airTicks>c.ticks(24)&&meanHorizontal(s,20)>0.05D?0.35D:0.0D;
    }
    private double longitudinalStabilityEvidence(State s,Compensation c) {
        return meanHorizontal(s,20)>0.08D&&meanAbsDy(s,20)<0.012D&&s.airTicks>18?0.4D:0.0D;
    }
    private double unsupportedAltitudeEvidence(Entity entity,State s,Compensation c) {
        int y=entity.getLocation().getBlockY();
        return y>0&&!hasSupport(entity.getLocation())&&s.airTicks>c.ticks(20)?0.3D:0.0D;
    }
    private double pingCompensatedWindowEvidence(State s,Compensation c) {
        int window=Math.min(24,s.samples.size());
        return c.pingMs>180&&countLevel(s,window,0.015D)>c.ticks(14)?-0.2D:0.0D;
    }
    private double tickCompensatedWindowEvidence(State s,Compensation c) {
        return c.tickMillis>90.0D&&s.airTicks>18?-0.25D:0.0D;
    }
    private double repeatedGravityResidualEvidence(State s,Compensation c) {
        return meanAbs(s.residuals,24)>c.threshold(0.07D)&&s.airTicks>18?0.45D:0.0D;
    }
    private double airborneNoSupportEvidence(Entity entity,State s,Compensation c) {
        return !hasSupport(entity.getLocation())&&s.airTicks>c.ticks(26)&&sumFall(s,20)<0.22D?0.5D:0.0D;
    }


    private double multiScaleHoverEvidence(State s,Compensation c) {
        int a=countLevel(s,8,0.01D),b=countLevel(s,16,0.012D),d=countLevel(s,24,0.015D);
        return a>=c.ticks(6)&&b>=c.ticks(12)&&d>=c.ticks(18)?0.55D:0.0D;
    }
    private double fallingVelocityFloorEvidence(State s,Compensation c) {
        double mean=meanVelocity(s,18);
        return s.airTicks>18&&mean> -0.02D&&sumFall(s,18)<0.22D?0.45D:0.0D;
    }
    private double repeatedUpwardCorrectionEvidence(State s,Compensation c) {
        return countRiseBursts(s,28)>=4&&sumRise(s,28)>0.3D&&s.airTicks>20?0.5D:0.0D;
    }
    private double movementTimeNormalizationEvidence(State s,Compensation c) {
        double normalized=meanVelocity(s,12)/(Math.max(1.0D,c.tickMillis/50.0D));
        return s.airTicks>14&&normalized>0.008D&&sumFall(s,12)<0.12D?0.35D:0.0D;
    }
    private double vehicleAirborneRatioEvidence(State s,Compensation c) {
        int unsupported=countUnsupported(s,24);
        return unsupported>=c.ticks(18)&&s.airTicks>20&&sumFall(s,20)<0.2D?0.45D:0.0D;
    }
    private double longHoverAndInputEvidence(State s,Compensation c) {
        return s.hoverTicks>c.ticks(18)&&s.controlPackets>35&&s.airTicks>c.ticks(22)?0.4D:0.0D;
    }
    private double verticalMomentumFlatlineEvidence(State s,Compensation c) {
        double average=meanVelocity(s,20),variance=variance(s,20);
        return s.airTicks>20&&Math.abs(average)<0.007D&&variance<0.00006D?0.5D:0.0D;
    }
    private double environmentalTransitionGrace(Entity entity,State s,Compensation c) {
        if(isLiquid(entity.getLocation())||isBubble(entity.getLocation()))return -0.9D;
        return s.airTicks>c.ticks(18)?0.2D:0.0D;
    }
    private double serverTickVarianceEvidence(State s,Compensation c) {
        return c.tickMillis>110.0D?-0.35D:(s.airTicks>18?0.15D:0.0D);
    }
    private double sampleAgeEvidence(State s,Compensation c) {
        if(s.samples.isEmpty())return -0.2D;
        long age=System.nanoTime()-s.samples.peekLast().nanos;
        return age>250_000_000L?-0.4D:0.15D;
    }


    private double heightRetentionAcrossWindows(State s,Compensation c) {
        double shortFall=sumFall(s,8),longFall=sumFall(s,24);
        return s.airTicks>20&&shortFall<0.08D&&longFall<0.2D?0.35D:0.0D;
    }
    private double sustainedNoSupportEvidence(Entity entity,State s,Compensation c) {
        return !hasSupport(entity.getLocation())&&s.airTicks>c.ticks(30)&&countUnsupported(s,24)>c.ticks(18)?0.4D:0.0D;
    }
    private double lagAwareEvidence(State s,Compensation c) {
        return c.lagFactor>0.8D?-0.5D:(s.airTicks>20&&s.hoverTicks>12?0.2D:0.0D);
    }

    private static int countLevel(State s,int count,double limit) {int n=0,i=0;for(Iterator<Sample>it=s.samples.descendingIterator();it.hasNext()&&i<count;i++)if(Math.abs(it.next().dy)<limit)n++;return n;}
    private static int countGroundFlags(State s,int count) {int n=0,i=0;for(Iterator<Sample>it=s.samples.descendingIterator();it.hasNext()&&i<count;i++)if(it.next().onGround)n++;return n;}
    private static int countUnsupported(State s,int count) {int n=0,i=0;for(Iterator<Sample>it=s.samples.descendingIterator();it.hasNext()&&i<count;i++)if(!it.next().onGround)n++;return n;}
    private static int countRiseBursts(State s,int count) {int n=0,i=0;boolean up=false;for(Iterator<Sample>it=s.samples.descendingIterator();it.hasNext()&&i<count;i++){boolean next=it.next().dy>0.025D;if(next&&!up)n++;up=next;}return n;}
    private static int countSuppressedFall(State s,int count) {int n=0,i=0;Sample prev=null;for(Iterator<Sample>it=s.samples.descendingIterator();it.hasNext()&&i<count;i++){Sample cur=it.next();if(prev!=null&&cur.dy-prev.dy> -0.006D)n++;prev=cur;}return n;}
    private static int countTinyDy(State s,int count,double limit) {int n=0,i=0;for(Iterator<Sample>it=s.samples.descendingIterator();it.hasNext()&&i<count;i++)if(Math.abs(it.next().dy)<limit)n++;return n;}
    private static int countReversals(State s,int count) {int n=0,i=0,sign=0;for(Iterator<Sample>it=s.samples.descendingIterator();it.hasNext()&&i<count;i++){double dy=it.next().dy;int next=dy>0.015?1:dy< -0.015?-1:0;if(next!=0&&sign!=0&&next!=sign)n++;if(next!=0)sign=next;}return n;}
    private static int countFallToRise(State s,int count) {int n=0,i=0;double prev=0;for(Iterator<Sample>it=s.samples.descendingIterator();it.hasNext()&&i<count;i++){double dy=it.next().dy;if(prev< -0.04&&dy>0.03)n++;prev=dy;}return n;}
    private static int countUpward(State s,int count,double threshold) {int n=0,i=0;for(Iterator<Sample>it=s.samples.descendingIterator();it.hasNext()&&i<count;i++)if(it.next().dy>threshold)n++;return n;}
    private static int countNonDescending(State s,int count) {int n=0,i=0;for(Iterator<Sample>it=s.samples.descendingIterator();it.hasNext()&&i<count;i++)if(it.next().dy> -0.015)n++;return n;}
    private static int countStill(State s,int count) {int n=0,i=0;for(Iterator<Sample>it=s.samples.descendingIterator();it.hasNext()&&i<count;i++)if(it.next().horizontal<0.002)n++;return n;}

    private static double meanInterval(State s,int count) {double sum=0;int n=0;for(Iterator<Long>it=s.intervals.descendingIterator();it.hasNext()&&n<count;n++)sum+=it.next();return n==0?0:sum/n;}
    private static double meanVelocity(State s,int count) {double sum=0;int n=0;for(Iterator<Sample>it=s.samples.descendingIterator();it.hasNext()&&n<count;n++)sum+=it.next().dy;return n==0?0:sum/n;}
    private static double meanExpectedGravity(State s,int count) {double sum=0;int n=0;for(Iterator<Double>it=s.residuals.descendingIterator();it.hasNext()&&n<count;n++)sum+=it.next();return n==0?0:sum/n;}
    private static double meanAbsDy(State s,int count) {double sum=0;int n=0;for(Iterator<Sample>it=s.samples.descendingIterator();it.hasNext()&&n<count;n++)sum+=Math.abs(it.next().dy);return n==0?0:sum/n;}
    private static double meanHorizontal(State s,int count) {double sum=0;int n=0;for(Iterator<Sample>it=s.samples.descendingIterator();it.hasNext()&&n<count;n++)sum+=it.next().horizontal;return n==0?0:sum/n;}
    private static double meanAcceleration(State s,int count) {double sum=0;int n=0;Sample prev=null;for(Iterator<Sample>it=s.samples.descendingIterator();it.hasNext()&&n<count;){Sample cur=it.next();if(prev!=null){sum+=Math.abs(cur.dy-prev.dy);n++;}prev=cur;}return n==0?0:sum/n;}
    private static double sumRise(State s,int count) {double sum=0;int n=0;for(Iterator<Sample>it=s.samples.descendingIterator();it.hasNext()&&n<count;n++){double dy=it.next().dy;if(dy>0)sum+=dy;}return sum;}
    private static double sumFall(State s,int count) {double sum=0;int n=0;for(Iterator<Sample>it=s.samples.descendingIterator();it.hasNext()&&n<count;n++){double dy=it.next().dy;if(dy<0)sum-=dy;}return sum;}
    private static double sumDy(State s,int count) {double sum=0;int n=0;for(Iterator<Sample>it=s.samples.descendingIterator();it.hasNext()&&n<count;n++)sum+=it.next().dy;return sum;}
    private static double sumHorizontal(State s,int count) {double sum=0;int n=0;for(Iterator<Sample>it=s.samples.descendingIterator();it.hasNext()&&n<count;n++)sum+=it.next().horizontal;return sum;}
    private static double meanAbs(Deque<Double> values,int count) {double sum=0;int n=0;for(Iterator<Double>it=values.descendingIterator();it.hasNext()&&n<count;n++)sum+=Math.abs(it.next());return n==0?0:sum/n;}
    private static double variance(State s,int count) {double mean=meanVelocity(s,count),sum=0;int n=0;for(Iterator<Sample>it=s.samples.descendingIterator();it.hasNext()&&n<count;n++){double d=it.next().dy-mean;sum+=d*d;}return n<2?0:sum/(n-1);}
    private static double clamp(double v,double min,double max) {return Math.max(min,Math.min(max,v));}

    @EventHandler public void onQuit(PlayerQuitEvent event) {UUID id=event.getPlayer().getUniqueId();states.entrySet().removeIf(e->id.equals(e.getValue().controllerId));}
    @EventHandler public void onMount(EntityMountEvent event) {if(event.getEntity() instanceof Player p){State s=states.computeIfAbsent(event.getMount().getUniqueId(),id->new State());s.lastMount=System.nanoTime();s.resetMotion();}}
    @EventHandler public void onDismount(EntityDismountEvent event) {if(event.getEntity() instanceof Player p){State s=states.get(event.getDismounted().getUniqueId());if(s!=null){s.lastDismount=System.nanoTime();s.resetMotion();s.controllerId=null;}}}
}
