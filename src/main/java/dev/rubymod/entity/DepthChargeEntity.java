package dev.rubymod.entity;

import dev.rubymod.game.Armor;
import dev.rubymod.game.Explosions;
import dev.rubymod.registry.ModEntities;
import dev.rubymod.registry.ModItems;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * A Depth Charge (the answer to submarines): throw it into the water and it sinks, then goes off when it's near a
 * submarine (or anything armored), when it reaches the bottom, or after a few seconds. The blast hits vehicles hard
 * and swimmers a little and breaks no blocks. It only works in water: one that lands on dry ground just drops as an
 * item to pick up again.
 */
public class DepthChargeEntity extends ModProjectile {
	/** Ticks it sinks before it goes off by itself. */
	public static final int FUSE = 70;
	/** It goes off when an armored thing is this close. */
	public static final double PROXIMITY = 4.0;
	public static final float DAMAGE = 55.0F;
	private int sinking;

	public DepthChargeEntity(EntityType<? extends DepthChargeEntity> type, Level level) {
		super(type, level);
	}

	public static DepthChargeEntity throwFrom(Level level, LivingEntity thrower) {
		DepthChargeEntity charge = new DepthChargeEntity(ModEntities.DEPTH_CHARGE, level);
		charge.setPos(thrower.getX(), thrower.getEyeY() - 0.1, thrower.getZ());
		charge.setOwner(thrower);
		charge.setItem(ModItems.DEPTH_CHARGE.getDefaultInstance());
		return charge;
	}

	@Override
	protected Item getDefaultItem() {
		return ModItems.DEPTH_CHARGE;
	}

	@Override
	protected double gravity() {
		return 0.05;
	}

	private boolean wet() {
		return level().getFluidState(BlockPos.containing(position())).is(FluidTags.WATER);
	}

	@Override
	public void tick() {
		if (wet()) {
			// Sinking steadily, drifting to a stop.
			Vec3 v = getDeltaMovement();
			setDeltaMovement(v.x * 0.6, -0.13, v.z * 0.6);
		}
		super.tick();
		if (!(level() instanceof ServerLevel level) || !isAlive()) {
			return;
		}
		if (wet()) {
			sinking++;
			if (sinking % 3 == 0) {
				level.sendParticles(ParticleTypes.BUBBLE, getX(), getY(), getZ(), 2, 0.1, 0.1, 0.1, 0.02);
			}
			boolean near = !level.getEntities(this, getBoundingBox().inflate(PROXIMITY), Armor::isArmored).isEmpty();
			if (near || sinking >= FUSE) {
				blow(level);
			}
		}
	}

	/** For the self-test: let it sink (and go off) for up to this many ticks. Whether it went off. */
	public boolean testSink(int ticks) {
		for (int i = 0; i < ticks && isAlive(); i++) {
			tick();
		}
		return !isAlive();
	}

	public void blow(ServerLevel level) {
		Vec3 at = position();
		Armor.blast(level, this, getOwner(), at, DAMAGE, null);
		Explosions.explode(level, this, at.x, at.y, at.z, 2.0F, false);
		level.sendParticles(ParticleTypes.BUBBLE, at.x, at.y, at.z, 80, 1.5, 1.5, 1.5, 0.3);
		BlockPos p = BlockPos.containing(at);
		for (int i = 0; i < 24 && level.getFluidState(p.above()).is(FluidTags.WATER); i++) {
			p = p.above();
		}
		level.sendParticles(ParticleTypes.SPLASH, p.getX() + 0.5, p.getY() + 1.0, p.getZ() + 0.5, 80, 1.4, 0.8, 1.4, 0.35);
		level.sendParticles(ParticleTypes.CLOUD, p.getX() + 0.5, p.getY() + 1.5, p.getZ() + 0.5, 12, 0.8, 1.0, 0.8, 0.05);
		level.playSound(null, at.x, at.y, at.z, SoundEvents.GENERIC_EXPLODE.value(), SoundSource.PLAYERS, 3.0F, 0.5F);
		discard();
	}

	@Override
	protected float antiArmor(float power) {
		return DAMAGE;
	}

	@Override
	protected void onImpact(ServerLevel level, HitResult hitResult) {
		// See onHitBlock / onHitEntity.
	}

	@Override
	protected void onHitBlock(BlockHitResult hit) {
		super.onHitBlock(hit);
		if (!(level() instanceof ServerLevel level)) {
			return;
		}
		if (wet()) {
			blow(level); // the bottom
			return;
		}
		// On dry ground it's a dud: it drops, to be picked up again.
		Vec3 at = hit.getLocation();
		level.addFreshEntity(new ItemEntity(level, at.x, at.y + 0.2, at.z, ModItems.DEPTH_CHARGE.getDefaultInstance()));
		level.playSound(null, at.x, at.y, at.z, SoundEvents.CHAIN_HIT, SoundSource.PLAYERS, 0.8F, 0.8F);
		discard();
	}

	@Override
	protected void onHitEntity(EntityHitResult hit) {
		if (level() instanceof ServerLevel level && wet() && hit.getEntity() != getOwner()) {
			blow(level);
			return;
		}
		setDeltaMovement(getDeltaMovement().scale(-0.1));
	}
}
