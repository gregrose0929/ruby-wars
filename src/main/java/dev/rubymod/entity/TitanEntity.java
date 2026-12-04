package dev.rubymod.entity;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import dev.rubymod.game.Explosions;
import dev.rubymod.game.Rules;
import dev.rubymod.game.SeasonData;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

/**
 * The Stone Titan, a build-phase world event: a giant of stone with ruby growing out of it, ten blocks tall, that walks
 * the open land between the bases. Anyone can fight it, and when it falls its rubies are shared out by how much damage
 * each of you did (the most damage gets the biggest share and a prize). Missing it costs nothing.
 * <p>
 * It fights back, but always warns first: it rears up and rumbles before it stomps (get out from under its feet), and
 * raises an arm before it throws a boulder (slow and easy to see coming: sidestep it). The glowing ruby core on its back
 * is its weak spot. It never walks into a base or near one, never breaks a block, and leaves alone anyone standing in a
 * base.
 */
public class TitanEntity extends PathfinderMob {
	/** 0: walking; 1: winding up a stomp; 2: winding up a throw. */
	private static final EntityDataAccessor<Integer> ACTION = SynchedEntityData.defineId(TitanEntity.class, EntityDataSerializers.INT);
	private static final EntityDataAccessor<Integer> ACTION_TICKS = SynchedEntityData.defineId(TitanEntity.class, EntityDataSerializers.INT);

	public static final int STOMP_WINDUP = 24;
	public static final int THROW_WINDUP = 30;
	public static final double STOMP_RADIUS = 6.0;
	public static final float STOMP_DAMAGE = 6.0F;
	public static final double THROW_RANGE = 34.0;
	/** How far it keeps from every base (on top of the base's own size). */
	public static final int BASE_MARGIN = 14;
	/** How far it wanders from where it rose. */
	public static final int ROAM = 44;
	/** The back core takes this much more. */
	public static final float CORE_HIT = 2.0F;

	/** Damage each player has done to it. */
	private Map<UUID, Float> damage = new HashMap<>();
	/** Tests and films: keep it even though no world event owns it. */
	public boolean keep;
	private BlockPos home;
	private float heading = Float.NaN;
	private int turnIn;
	private Vec3 lastCheck;
	private int stuckFor;
	private int stompCooldown = 60;
	private int throwCooldown = 100;
	private LivingEntity windupTarget;

	public TitanEntity(EntityType<? extends TitanEntity> type, Level level) {
		super(type, level);
		setPersistenceRequired();
		this.xpReward = 0;
	}

	public static AttributeSupplier.Builder attributes() {
		return PathfinderMob.createMobAttributes()
				.add(Attributes.MAX_HEALTH, 400.0)
				.add(Attributes.MOVEMENT_SPEED, 0.2)
				.add(Attributes.STEP_HEIGHT, 2.1)
				.add(Attributes.KNOCKBACK_RESISTANCE, 1.0)
				.add(Attributes.ARMOR, 6.0)
				.add(Attributes.FOLLOW_RANGE, 48.0);
	}

	@Override
	protected void defineSynchedData(SynchedEntityData.Builder builder) {
		super.defineSynchedData(builder);
		builder.define(ACTION, 0);
		builder.define(ACTION_TICKS, 0);
	}

	public int action() {
		return entityData.get(ACTION);
	}

	/** How far into its wind-up it is, 0 to 1. */
	public float windup() {
		int a = action();
		return a == 0 ? 0 : Mth.clamp(entityData.get(ACTION_TICKS) / (float) (a == 1 ? STOMP_WINDUP : THROW_WINDUP), 0, 1);
	}

	/** Set up for a world event: where it rose (it stays near), and how tough (by how many are playing). */
	public void setUp(BlockPos home, int players) {
		this.home = home.immutable();
		var health = getAttribute(Attributes.MAX_HEALTH);
		if (health != null) {
			health.setBaseValue(400 + 200 * Math.max(1, Math.min(players, 6)));
		}
		setHealth(getMaxHealth());
		setCustomName(Component.literal("Stone Titan").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));
	}

	/** The world event keeps the tally (so it survives the Titan's chunk being unloaded and loaded again). */
	public void shareDamage(Map<UUID, Float> tally) {
		this.damage = tally;
	}

	public void setHome(BlockPos home) {
		this.home = home.immutable();
	}

	@Override
	public void tick() {
		super.tick();
		// A Titan no world event owns (left from before a restart): it crumbles away.
		if (level() instanceof ServerLevel level && !keep && tickCount % 20 == 5 && !dev.rubymod.game.WorldEvents.isTitan(getUUID())) {
			level.sendParticles(ParticleTypes.POOF, getX(), getY() + 4, getZ(), 60, 1.5, 3, 1.5, 0.05);
			discard();
		}
	}

	public BlockPos home() {
		return home == null ? blockPosition() : home;
	}

	/** Damage done to it, by player. */
	public Map<UUID, Float> damageDone() {
		return damage;
	}

	@Override
	protected void registerGoals() {
		// It walks where it likes (see customServerAiStep): no goals.
	}

	@Override
	public boolean removeWhenFarAway(double distance) {
		return false;
	}

	@Override
	public boolean isPushable() {
		return false;
	}

	@Override
	public boolean causeFallDamage(double distance, float multiplier, DamageSource source) {
		return false;
	}

	@Override
	public boolean canBeLeashed() {
		return false;
	}

	@Override
	protected boolean canRide(Entity vehicle) {
		return false;
	}

	// ----- Getting hurt -----

	/** Is the hit from behind it (on its ruby core)? */
	public boolean fromBehind(DamageSource source) {
		Vec3 from = source.getSourcePosition();
		if (from == null && source.getEntity() != null) {
			from = source.getEntity().position();
		}
		if (from == null) {
			return false;
		}
		Vec3 to = new Vec3(from.x - getX(), 0, from.z - getZ());
		if (to.lengthSqr() < 0.25) {
			return false;
		}
		return to.normalize().dot(Vec3.directionFromRotation(0, yBodyRot)) < -0.5;
	}

	@Override
	public boolean hurtServer(ServerLevel level, DamageSource source, float amount) {
		if (source.getEntity() == this || source.is(DamageTypes.IN_WALL) || source.is(DamageTypes.DROWN) || source.is(DamageTypes.CRAMMING)
				|| source.is(DamageTypes.CACTUS) || source.is(DamageTypes.SWEET_BERRY_BUSH)) {
			return false;
		}
		boolean core = fromBehind(source);
		if (core) {
			amount *= CORE_HIT;
		}
		float before = getHealth();
		// Every hit counts (several players at once, or a fast gun): no "just hit" pause, so the tally is fair.
		damageCooldownTime = 0;
		boolean hurt = super.hurtServer(level, source, amount);
		float done = before - getHealth();
		if (hurt && done > 0 && source.getEntity() instanceof ServerPlayer attacker) {
			damage.merge(attacker.getUUID(), done, Float::sum);
			if (core) {
				attacker.sendOverlayMessage(Component.literal("Core hit! The ruby on the Titan's back is its weak spot.").withStyle(ChatFormatting.GOLD));
				Vec3 c = position().add(Vec3.directionFromRotation(0, yBodyRot).scale(-1.6)).add(0, 6, 0);
				level.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, dev.rubymod.registry.ModBlocks.RUBY_BLOCK.defaultBlockState()), c.x, c.y, c.z,
						8, 0.3, 0.3, 0.3, 0.1);
			}
		}
		return hurt;
	}

	// ----- Walking -----

	/** Is this spot all right to walk to: near where it rose, well clear of every base, and not in deep water? */
	public boolean safe(ServerLevel level, double x, double z) {
		BlockPos h = home();
		if ((x - h.getX()) * (x - h.getX()) + (z - h.getZ()) * (z - h.getZ()) > ROAM * ROAM) {
			return false;
		}
		String dim = Rules.dim(level);
		for (SeasonData.Claim claim : SeasonData.get().claims.values()) {
			if (!claim.destroyed && dim.equals(claim.dimension) && Math.abs(claim.x - x) < claim.radius() + BASE_MARGIN
					&& Math.abs(claim.z - z) < claim.radius() + BASE_MARGIN) {
				return false;
			}
		}
		int bx = Mth.floor(x);
		int bz = Mth.floor(z);
		if (!level.hasChunk(bx >> 4, bz >> 4)) {
			return false;
		}
		BlockPos top = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, new BlockPos(bx, 0, bz));
		return level.getFluidState(top.below()).isEmpty() && Math.abs(top.getY() - getY()) < 8;
	}

	/** The way to walk, as near {@code wanted} as it can and still stay clear of bases (NaN: nowhere safe, stand still). */
	public float steer(ServerLevel level, float wanted) {
		int[] tries = {0, 30, -30, 60, -60, 90, -90, 120, -120, 150, -150, 180};
		for (int t : tries) {
			float yaw = wanted + t;
			Vec3 dir = Vec3.directionFromRotation(0, yaw);
			boolean ok = true;
			for (double d : new double[] {4, 9, 15}) {
				if (!safe(level, getX() + dir.x * d, getZ() + dir.z * d)) {
					ok = false;
					break;
				}
			}
			if (ok) {
				return Mth.wrapDegrees(yaw);
			}
		}
		return Float.NaN;
	}

	/** Who it goes for: the nearest player out in the open (never anyone standing in a base). */
	public ServerPlayer pickTarget(List<ServerPlayer> players) {
		ServerPlayer best = null;
		double bestD = THROW_RANGE * THROW_RANGE;
		for (ServerPlayer p : players) {
			if (!p.isAlive() || p.isSpectator() || p.isCreative() || p.level() != level() || Rules.inBase(p)) {
				continue;
			}
			double d = p.distanceToSqr(this);
			if (d < bestD) {
				bestD = d;
				best = p;
			}
		}
		return best;
	}

	@Override
	protected void customServerAiStep(ServerLevel level) {
		super.customServerAiStep(level);
		if (home == null) {
			home = blockPosition();
		}
		stompCooldown = Math.max(0, stompCooldown - 1);
		throwCooldown = Math.max(0, throwCooldown - 1);
		int action = action();
		if (action != 0) {
			tickWindup(level, action);
			return;
		}
		ServerPlayer target = pickTarget(level.players());
		if (target != null) {
			double d = Math.sqrt(target.distanceToSqr(this));
			if (d < STOMP_RADIUS + 1 && stompCooldown == 0) {
				startWindup(level, 1, target);
				return;
			}
			if (d > 8 && throwCooldown == 0 && hasLineOfSight(target)) {
				startWindup(level, 2, target);
				return;
			}
		}
		walk(level, target);
	}

	private void walk(ServerLevel level, ServerPlayer target) {
		// Stuck against a tree or a cliff: turn.
		if (tickCount % 40 == 0) {
			if (lastCheck != null && lastCheck.distanceToSqr(position()) < 1.0) {
				stuckFor++;
			} else {
				stuckFor = 0;
			}
			lastCheck = position();
		}
		BlockPos h = home();
		float wanted;
		if (target != null && tickCount % 200 < 120) {
			// It lumbers after whoever's fighting it (but never into a base).
			wanted = (float) Math.toDegrees(Math.atan2(-(target.getX() - getX()), target.getZ() - getZ()));
		} else if (Float.isNaN(heading) || --turnIn <= 0 || stuckFor > 0) {
			// A new way to wander, drifting back towards where it rose when it's far out.
			double far = Math.sqrt(distanceToSqr(Vec3.atCenterOf(h)));
			float home = (float) Math.toDegrees(Math.atan2(-(h.getX() + 0.5 - getX()), h.getZ() + 0.5 - getZ()));
			wanted = far > ROAM * 0.6 ? home + (random.nextFloat() - 0.5F) * 60 : random.nextFloat() * 360;
			if (stuckFor > 0) {
				wanted = (Float.isNaN(heading) ? getYRot() : heading) + 90 + random.nextInt(180);
				stuckFor = 0;
			}
			turnIn = 100 + random.nextInt(120);
		} else {
			wanted = heading;
		}
		heading = steer(level, wanted);
		if (Float.isNaN(heading)) {
			getNavigation().stop();
			getMoveControl().setWantedPosition(getX(), getY(), getZ(), 0);
			return;
		}
		Vec3 dir = Vec3.directionFromRotation(0, heading);
		getMoveControl().setWantedPosition(getX() + dir.x * 4, getY(), getZ() + dir.z * 4, 1.0);
		if (walkAnimation.isMoving() && tickCount % 16 == 0) {
			footfall(level, 1.4F);
		}
	}

	private void startWindup(ServerLevel level, int action, LivingEntity target) {
		entityData.set(ACTION, action);
		entityData.set(ACTION_TICKS, 0);
		windupTarget = target;
		getMoveControl().setWantedPosition(getX(), getY(), getZ(), 0);
		lookAt(target, 360, 90);
		if (action == 1) {
			level.playSound(null, getX(), getY(), getZ(), SoundEvents.RAVAGER_ROAR, SoundSource.HOSTILE, 2.5F, 0.5F);
		} else {
			level.playSound(null, getX(), getY(), getZ(), SoundEvents.IRON_GOLEM_REPAIR, SoundSource.HOSTILE, 2.5F, 0.5F);
		}
	}

	private void tickWindup(ServerLevel level, int action) {
		int t = entityData.get(ACTION_TICKS) + 1;
		entityData.set(ACTION_TICKS, t);
		LivingEntity target = windupTarget;
		if (target != null && target.isAlive()) {
			float yaw = (float) Math.toDegrees(Math.atan2(-(target.getX() - getX()), target.getZ() - getZ()));
			setYRot(Mth.approachDegrees(getYRot(), yaw, 4));
			yBodyRot = getYRot();
			yHeadRot = getYRot();
		}
		if (action == 1) {
			// Rearing up: the ground trembles where it's going to come down.
			if (t % 4 == 0) {
				BlockState ground = level.getBlockState(blockPosition().below());
				if (!ground.isAir()) {
					level.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, ground), getX(), getY() + 0.1, getZ(), 20, STOMP_RADIUS * 0.5, 0.05,
							STOMP_RADIUS * 0.5, 0.05);
				}
			}
			if (t >= STOMP_WINDUP) {
				stomp(level);
				stompCooldown = 70;
				entityData.set(ACTION, 0);
			}
		} else {
			if (t >= THROW_WINDUP) {
				if (target != null && target.isAlive() && !(target instanceof Player p && Rules.inBase(p))) {
					throwBoulder(level, target);
				}
				throwCooldown = 110 + random.nextInt(40);
				entityData.set(ACTION, 0);
			}
		}
	}

	private void footfall(ServerLevel level, float strength) {
		level.playSound(null, getX(), getY(), getZ(), SoundEvents.RAVAGER_STEP, SoundSource.HOSTILE, 2.5F, 0.4F);
		BlockState ground = level.getBlockState(blockPosition().below());
		if (!ground.isAir()) {
			level.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, ground), getX(), getY() + 0.1, getZ(), 10, 1.4, 0.05, 1.4, 0.1);
		}
		Explosions.shake(level, position(), strength * 0.4F, 5);
	}

	/** It comes down hard: everyone close is knocked back and hurt (less the further out). How many it hit. */
	public int stomp(ServerLevel level) {
		footfall(level, 3.0F);
		level.playSound(null, getX(), getY(), getZ(), SoundEvents.GENERIC_EXPLODE.value(), SoundSource.HOSTILE, 2.0F, 0.5F);
		level.sendParticles(ParticleTypes.EXPLOSION, getX(), getY() + 0.3, getZ(), 6, STOMP_RADIUS * 0.4, 0.1, STOMP_RADIUS * 0.4, 0);
		int hit = 0;
		for (LivingEntity e : level.getEntitiesOfClass(LivingEntity.class, getBoundingBox().inflate(STOMP_RADIUS, 1, STOMP_RADIUS).setMaxY(getY() + 2.5),
				e -> e != this && e.isAlive() && !(e instanceof Player p && (p.isSpectator() || p.isCreative() || Rules.inBase(p)))
						&& !(e instanceof net.minecraft.world.entity.decoration.ArmorStand))) {
			double d = Math.sqrt(e.distanceToSqr(getX(), e.getY(), getZ()));
			if (d > STOMP_RADIUS + getBbWidth() / 2) {
				continue;
			}
			float scale = (float) Mth.clamp(1.2 - d / (STOMP_RADIUS + 2), 0.35, 1.0);
			Vec3 away = new Vec3(e.getX() - getX(), 0, e.getZ() - getZ());
			away = away.lengthSqr() < 1.0E-4 ? Vec3.directionFromRotation(0, getYRot()) : away.normalize();
			e.push(away.x * 1.3 * scale, 0.55 * scale, away.z * 1.3 * scale);
			e.syncVelocity = true;
			if (e.hurtServer(level, level.damageSources().mobAttack(this), STOMP_DAMAGE * scale)) {
				hit++;
			}
		}
		return hit;
	}

	/** A boulder lobbed at where the target's heading. */
	public TitanBoulderEntity throwBoulder(ServerLevel level, LivingEntity target) {
		Vec3 hand = position().add(Vec3.directionFromRotation(0, getYRot()).scale(1.5)).add(Vec3.directionFromRotation(0, getYRot() + 90).scale(-1.8))
				.add(0, 8.5, 0);
		Vec3 aim = target.position().add(target.getDeltaMovement().multiply(1, 0, 1).scale(12)).add(0, 0.5, 0);
		TitanBoulderEntity rock = new TitanBoulderEntity(dev.rubymod.registry.ModEntities.TITAN_BOULDER, level);
		rock.setOwner(this);
		rock.setPos(hand.x, hand.y, hand.z);
		// A slow, high lob (about two seconds in the air) you can see coming.
		Vec3 to = aim.subtract(hand);
		double flat = Math.sqrt(to.x * to.x + to.z * to.z);
		int ticks = (int) Mth.clamp(flat / 0.75, 20, 50);
		double g = rock.gravityForAim();
		Vec3 v = new Vec3(to.x / ticks, (to.y + 0.5 * g * ticks * ticks) / ticks, to.z / ticks);
		rock.setDeltaMovement(v);
		level.addFreshEntity(rock);
		level.playSound(null, hand.x, hand.y, hand.z, SoundEvents.WITCH_THROW, SoundSource.HOSTILE, 2.5F, 0.4F);
		return rock;
	}
}
