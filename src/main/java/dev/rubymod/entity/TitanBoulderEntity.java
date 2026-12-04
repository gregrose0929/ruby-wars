package dev.rubymod.entity;

import dev.rubymod.game.Explosions;
import dev.rubymod.game.Rules;

import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * A boulder the Stone Titan throws: a slow, high lob you can see coming. Where it lands it bursts, hurting and knocking
 * back anyone close (less the further out), but it never breaks a block and never hurts anyone in a base.
 */
public class TitanBoulderEntity extends ModProjectile {
	public static final double RADIUS = 3.5;
	public static final float DAMAGE = 8.0F;
	private static final double GRAVITY = 0.04;

	public TitanBoulderEntity(EntityType<? extends TitanBoulderEntity> type, Level level) {
		super(type, level);
	}

	@Override
	protected Item getDefaultItem() {
		return Items.COBBLESTONE;
	}

	@Override
	protected double gravity() {
		return GRAVITY;
	}

	@Override
	protected float drag() {
		return 1.0F;
	}

	/** Its gravity, for aiming the lob. */
	public double gravityForAim() {
		return GRAVITY;
	}

	@Override
	protected boolean canHitEntity(Entity e) {
		return e != getOwner() && !(e instanceof TitanBoulderEntity) && super.canHitEntity(e);
	}

	@Override
	public void tick() {
		super.tick();
		if (level() instanceof ServerLevel level && isAlive() && tickCount % 2 == 0) {
			level.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, Blocks.COBBLESTONE.defaultBlockState()), getX(), getY(), getZ(), 2, 0.3, 0.3, 0.3, 0);
		}
		if (tickCount > 200) {
			discard();
		}
	}

	@Override
	protected void onImpact(ServerLevel level, HitResult hitResult) {
		burst(level);
	}

	/** It bursts here: how many it hurt. */
	public int burst(ServerLevel level) {
		Vec3 at = position();
		level.playSound(null, at.x, at.y, at.z, SoundEvents.GENERIC_EXPLODE.value(), SoundSource.HOSTILE, 2.0F, 0.7F);
		level.playSound(null, at.x, at.y, at.z, SoundEvents.STONE_BREAK, SoundSource.HOSTILE, 2.5F, 0.5F);
		level.sendParticles(ParticleTypes.EXPLOSION, at.x, at.y, at.z, 2, 0.5, 0.3, 0.5, 0);
		level.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, Blocks.COBBLESTONE.defaultBlockState()), at.x, at.y + 0.3, at.z, 60, 1.2, 0.5, 1.2,
				0.2);
		Explosions.shake(level, at, 0.6F, 6);
		Entity owner = getOwner();
		int hurt = 0;
		for (LivingEntity e : level.getEntitiesOfClass(LivingEntity.class, getBoundingBox().inflate(RADIUS),
				e -> e != owner && e.isAlive() && !(e instanceof Player p && (p.isSpectator() || p.isCreative() || Rules.inBase(p)))
						&& !(e instanceof net.minecraft.world.entity.decoration.ArmorStand))) {
			double d = Math.sqrt(e.distanceToSqr(at));
			if (d > RADIUS + 0.5) {
				continue;
			}
			float scale = (float) Mth.clamp(1.15 - d / (RADIUS + 0.5), 0.3, 1.0);
			Vec3 away = new Vec3(e.getX() - at.x, 0, e.getZ() - at.z);
			away = away.lengthSqr() < 1.0E-4 ? new Vec3(0, 0, 1) : away.normalize();
			e.push(away.x * 0.8 * scale, 0.4 * scale, away.z * 0.8 * scale);
			e.syncVelocity = true;
			var source = owner instanceof LivingEntity l ? level.damageSources().mobAttack(l) : level.damageSources().generic();
			if (e.hurtServer(level, source, DAMAGE * scale)) {
				hurt++;
			}
		}
		discard();
		return hurt;
	}
}
