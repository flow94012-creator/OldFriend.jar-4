package com.oldfriend.entity;

import com.oldfriend.dream.DreamManager;
import com.oldfriend.net.EffectPacket;
import com.oldfriend.net.ModNetwork;
import com.oldfriend.registry.ModSounds;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;

public class FriendEntity extends PathfinderMob {
    public enum Mode { STATIC, IDLE, SCREAM, CHASE }

    private Mode mode = Mode.STATIC;
    private int modeTicks = 0;
    private int stun = 0;
    /**
     * Chase speed in BLOCKS PER SECOND (exact: the entity is moved by velocity, not by the vanilla attribute).
     * Reference: player walking = 4.32, player sprinting = 5.61.
     */
    private double speedBps = 5.0;

    public FriendEntity(EntityType<? extends FriendEntity> type, Level level) {
        super(type, level);
        this.setPersistenceRequired();
        this.xpReward = 0;
    }

    public static AttributeSupplier.Builder createAttributes() {
        return Mob.createMobAttributes()
                .add(Attributes.MAX_HEALTH, 20.0)
                .add(Attributes.MOVEMENT_SPEED, 0.02)
                .add(Attributes.FOLLOW_RANGE, 150.0);
    }

    public void setMode(Mode m) {
        this.mode = m;
        this.modeTicks = 0;
        if (m != Mode.CHASE) this.getNavigation().stop();
        if (m == Mode.CHASE) this.playLoud(ModSounds.SCREAM.get(), 4.0F);
    }

    public void setChaseSpeed(double blocksPerSecond) { this.speedBps = blocksPerSecond; }

    /** Memory item effect: the friend disappears, and reappears somewhere near the player a bit later. */
    public void vanishTo(Vec3 pos, int ticks) {
        this.stun = ticks;
        this.setInvisible(true);
        this.getNavigation().stop();
        this.moveTo(pos.x, pos.y, pos.z, getYRot(), 0F);
        this.setDeltaMovement(Vec3.ZERO);
    }

    private void playLoud(SoundEvent s, float vol) {
        level().playSound(null, getX(), getY(), getZ(), s, SoundSource.HOSTILE, vol, 1.0F);
    }

    private void faceTarget(Player p) {
        this.lookAt(EntityAnchorArgument.Anchor.EYES, p.getEyePosition());
        this.setYHeadRot(this.getYRot());
        this.setYBodyRot(this.getYRot());
    }

    @Override
    public void tick() {
        super.tick();
        if (level().isClientSide) return;
        modeTicks++;
        Player pl = level().getNearestPlayer(this, 200.0);
        if (!(pl instanceof ServerPlayer sp) || sp.isSpectator()) return;

        if (stun > 0) {
            stun--;
            faceTarget(sp);
            if (stun == 0) {
                this.setInvisible(false);
                level().playSound(null, getX(), getY(), getZ(), ModSounds.FRIEND_APPEAR.get(), SoundSource.HOSTILE, 1.5F, 1.0F);
                ModNetwork.send(sp, EffectPacket.glitch(12));
                setMode(Mode.CHASE);
            }
            return;
        }

        switch (mode) {
            case STATIC -> faceTarget(sp);
            case IDLE -> {
                faceTarget(sp);
                if (distanceToSqr(sp) < 100.0 && hasLineOfSight(sp)) {
                    mode = Mode.SCREAM;
                    modeTicks = 0;
                    playLoud(ModSounds.SCREAM.get(), 4.0F);
                    ModNetwork.send(sp, EffectPacket.glitch(15));
                }
            }
            case SCREAM -> {
                faceTarget(sp);
                if (modeTicks >= 35) { mode = Mode.CHASE; modeTicks = 0; }
            }
            case CHASE -> chase(sp);
        }
    }

    private void chase(ServerPlayer sp) {
        PathNavigation nav = this.getNavigation();
        if (modeTicks % 8 == 1) nav.moveTo(sp, 1.0);

        Vec3 target = sp.position();
        Path path = nav.getPath();
        if (path != null && !path.isDone()) target = path.getNextEntityPos(this);

        double dx = target.x - getX(), dz = target.z - getZ();
        double len = Math.sqrt(dx * dx + dz * dz);
        if (len > 1.0E-4) {
            double step = speedBps / 20.0;
            Vec3 d = getDeltaMovement();
            setDeltaMovement(dx / len * step, d.y, dz / len * step);
            float yaw = (float) (Math.atan2(dz, dx) * 57.29578F) - 90.0F;
            setYRot(yaw); setYHeadRot(yaw); setYBodyRot(yaw);
        }

        if (modeTicks % 70 == 1) playLoud(ModSounds.SCREAM.get(), 3.0F);
        if (modeTicks % 70 == 36) playLoud(ModSounds.GROWL.get(), 3.0F);
        if (distanceToSqr(sp) < 2.25) DreamManager.onCaught(sp, this);
    }

    @Override public boolean isInvulnerableTo(DamageSource s) { return !s.is(DamageTypeTags.BYPASSES_INVULNERABILITY); }
    @Override public boolean isPushable() { return false; }
    @Override public boolean removeWhenFarAway(double d) { return false; }
    @Override public boolean shouldBeSaved() { return false; }
}
