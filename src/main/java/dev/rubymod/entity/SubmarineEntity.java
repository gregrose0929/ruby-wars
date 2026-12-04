package dev.rubymod.entity;

import java.util.List;

import dev.rubymod.game.Torpedoes;
import dev.rubymod.registry.ModItems;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * The Submarine: a one-seat boat that dives. W and S drive it, A and D turn it, and it goes where you look: look down
 * to dive, up to climb (it can't rise past the surface; its tower pokes out there). Left-click fires a torpedo, which
 * runs straight through the water and blows up on what it hits (it only travels in water). Space pings the sonar:
 * everything in the water nearby glows for a few seconds, and so does the submarine (a ping gives you away). The pilot
 * breathes and sees fine underwater while aboard.
 * <p>
 * Its counterplay: Depth Charges sink and go off near it, its hull is thin, its torpedoes can't leave the water (or
 * break blocks: water soaks up the blast), it's stuck in the water, and its own sonar shows where it is.
 */
public class SubmarineEntity extends VehicleEntity {
	private static final EntityDataAccessor<Integer> TORPEDO_RELOAD = SynchedEntityData.defineId(SubmarineEntity.class, EntityDataSerializers.INT);
	private static final EntityDataAccessor<Integer> SONAR_RELOAD = SynchedEntityData.defineId(SubmarineEntity.class, EntityDataSerializers.INT);
	private static final EntityDataAccessor<Float> TILT = SynchedEntityData.defineId(SubmarineEntity.class, EntityDataSerializers.FLOAT);

	public static final int TORPEDO_RELOAD_TICKS = 50;
	public static final int SONAR_RELOAD_TICKS = 200;
	/** How long things glow after a ping. */
	public static final int SONAR_GLOW = 160;
	public static final double SONAR_RANGE = 64;
	public static final float TORPEDO_DAMAGE = 70.0F;

	/** Diving (-1), climbing (1), or holding depth (0): from where the pilot looks. */
	private float climb;
	private boolean jumpWas;

	public SubmarineEntity(EntityType<? extends SubmarineEntity> type, Level level) {
		super(type, level);
	}

	public static AttributeSupplier.Builder attributes() {
		return Mob.createMobAttributes()
				.add(Attributes.MAX_HEALTH, 120.0)
				.add(Attributes.MOVEMENT_SPEED, 0.2)
				.add(Attributes.KNOCKBACK_RESISTANCE, 1.0)
				.add(Attributes.CAMERA_DISTANCE, 7.0);
	}

	@Override
	protected void defineSynchedData(SynchedEntityData.Builder builder) {
		super.defineSynchedData(builder);
		builder.define(TORPEDO_RELOAD, 0);
		builder.define(SONAR_RELOAD, 0);
		builder.define(TILT, 0.0F);
	}

	public int torpedoReload() {
		return entityData.get(TORPEDO_RELOAD);
	}

	public int sonarReload() {
		return entityData.get(SONAR_RELOAD);
	}

	/** Nose up (positive) or down while it climbs or dives, in degrees (for the model). */
	public float tilt() {
		return entityData.get(TILT);
	}

	@Override
	public boolean hasWeapon() {
		return true;
	}

	@Override
	public String vehicleName() {
		return "Submarine";
	}

	@Override
	public ItemStack asItem() {
		return new ItemStack(ModItems.SUBMARINE);
	}

	@Override
	protected boolean canAddPassenger(Entity passenger) {
		return getPassengers().isEmpty() && passenger instanceof Player;
	}

	@Override
	protected Vec3 getPassengerAttachmentPoint(Entity passenger, EntityDimensions dimensions, float scale) {
		return new Vec3(0, 0.5, 0.1).yRot((float) Math.toRadians(-getYRot()));
	}

	@Override
	protected net.minecraft.world.InteractionResult mobInteract(Player player, net.minecraft.world.InteractionHand hand) {
		net.minecraft.world.InteractionResult r = super.mobInteract(player, hand);
		if (r.consumesAction() && player instanceof ServerPlayer sp && hasPassenger(sp)) {
			sp.sendSystemMessage(Component.literal("Submarine: W/S drive, A/D turn, look down to dive and up to climb. Click: torpedo. "
					+ "Space: sonar ping (it shows you too).").withStyle(ChatFormatting.AQUA));
		}
		return r;
	}

	// ----- In the water -----

	/** Floats for the vehicle rules (it's never "flooded", and you stay aboard underwater). */
	@Override
	protected boolean floats() {
		return true;
	}

	@Override
	public boolean dismountsUnderwater() {
		return false;
	}

	@Override
	public boolean canBreatheUnderwater() {
		return true;
	}

	@Override
	public boolean isPushedByFluid() {
		return false;
	}

	/** Is it in the water (deep enough to drive)? */
	public boolean submerged() {
		return level().getFluidState(BlockPos.containing(getX(), getY() + 0.4, getZ())).is(FluidTags.WATER);
	}

	/** The top of the water above it (NaN if it's not in water). */
	private double surface() {
		BlockPos p = BlockPos.containing(getX(), getY() + 0.4, getZ());
		if (!level().getFluidState(p).is(FluidTags.WATER)) {
			return Double.NaN;
		}
		while (level().getFluidState(p.above()).is(FluidTags.WATER)) {
			p = p.above();
		}
		return p.getY() + level().getFluidState(p).getHeight(level(), p);
	}

	@Override
	protected Vec3 getRiddenInput(Player controller, Vec3 selfInput) {
		return new Vec3(0, 0, controller.zza > 0 ? 1 : controller.zza < 0 ? -0.5 : 0);
	}

	@Override
	protected float getRiddenSpeed(Player controller) {
		return (float) getAttributeValue(Attributes.MOVEMENT_SPEED);
	}

	@Override
	protected void tickRidden(Player controller, Vec3 riddenInput) {
		float yaw = getYRot() - Mth.clamp(controller.xxa, -1, 1) * 2.8F;
		setYRot(yaw);
		yBodyRot = yaw;
		yHeadRot = yaw;
		float pitch = controller.getXRot();
		climb = pitch > 20 ? -1 : pitch < -20 ? 1 : 0;
	}

	@Override
	public void travel(Vec3 input) {
		double top = surface();
		if (Double.isNaN(top)) {
			// Out of the water: it flops about, barely moving.
			super.travel(input.scale(0.08));
			return;
		}
		if (getControllingPassenger() == null) {
			climb = 0;
		}
		float speed = getSpeed();
		double yaw = Math.toRadians(getYRot());
		Vec3 ahead = new Vec3(-Math.sin(yaw), 0, Math.cos(yaw));
		Vec3 v = getDeltaMovement();
		double forward = v.dot(ahead) * 0.94 + input.z * speed * 0.1;
		Vec3 sideways = v.subtract(ahead.scale(v.dot(ahead))).multiply(0.6, 0, 0.6);
		double vy = v.y * 0.8 + climb * 0.025;
		// It can't fly out of the water: at the surface its tower pokes out and it stops rising.
		double ceiling = top - 1.1;
		if (getY() + vy > ceiling) {
			vy = Math.min(vy, (ceiling - getY()) * 0.3);
		}
		Vec3 next = new Vec3(ahead.x * forward + sideways.x, vy, ahead.z * forward + sideways.z);
		setDeltaMovement(next);
		move(MoverType.SELF, next);
		resetFallDistance();
	}

	// ----- Every tick -----

	@Override
	public void tick() {
		super.tick();
		if (!(level() instanceof ServerLevel level)) {
			return;
		}
		int t = torpedoReload();
		if (t > 0) {
			entityData.set(TORPEDO_RELOAD, t - 1);
		}
		int s = sonarReload();
		if (s > 0) {
			entityData.set(SONAR_RELOAD, s - 1);
		}
		float tilt = (float) Mth.clamp(getDeltaMovement().y * 120, -18, 18);
		entityData.set(TILT, tilt() + (tilt - tilt()) * 0.2F);
		ServerPlayer pilot = getControllingPassenger() instanceof ServerPlayer p ? p : null;
		if (pilot != null) {
			// Air and a clear view underwater while aboard.
			if (tickCount % 20 == 0) {
				pilot.addEffect(new MobEffectInstance(MobEffects.CONDUIT_POWER, 80, 0, true, false, true));
			}
			pilot.setAirSupply(pilot.getMaxAirSupply());
			boolean jump = pilot.getLastClientInput().jump();
			if (jump && !jumpWas) {
				sonar(level, pilot);
			}
			jumpWas = jump;
		}
		if (submerged() && getDeltaMovement().horizontalDistanceSqr() > 0.004 && tickCount % 3 == 0) {
			Vec3 back = position().add(Vec3.directionFromRotation(0, getYRot()).scale(-2.8)).add(0, 0.6, 0);
			level.sendParticles(ParticleTypes.BUBBLE, back.x, back.y, back.z, 4, 0.3, 0.3, 0.3, 0.05);
		}
	}

	// ----- Torpedoes -----

	/** Where torpedoes leave: the nose. */
	public Vec3 nose() {
		return position().add(Vec3.directionFromRotation(0, getYRot()).scale(3.4)).add(0, 0.6, 0);
	}

	/** Left-click: a torpedo, straight ahead (a little up or down, as the pilot looks). */
	@Override
	public void fireCannon(ServerPlayer driver) {
		if (getControllingPassenger() == driver) {
			fireTorpedo(driver, Mth.clamp(driver.getXRot(), -25, 25));
		}
	}

	/** Fire a torpedo, if it's loaded and the nose is in the water. Whether it fired. */
	public boolean fireTorpedo(ServerPlayer pilot, float pitch) {
		ServerLevel level = (ServerLevel) level();
		if (torpedoReload() > 0) {
			return false;
		}
		Vec3 nose = nose();
		if (!level.getFluidState(BlockPos.containing(nose)).is(FluidTags.WATER)) {
			if (pilot != null && getControllingPassenger() == pilot) {
				pilot.sendOverlayMessage(Component.literal("Torpedoes only run underwater.").withStyle(ChatFormatting.YELLOW));
			}
			return false;
		}
		entityData.set(TORPEDO_RELOAD, TORPEDO_RELOAD_TICKS);
		Torpedoes.fire(level, pilot, this, nose, Vec3.directionFromRotation(pitch, getYRot()));
		level.playSound(null, nose.x, nose.y, nose.z, SoundEvents.BUBBLE_COLUMN_WHIRLPOOL_INSIDE, SoundSource.PLAYERS, 2.0F, 0.6F);
		level.playSound(null, nose.x, nose.y, nose.z, SoundEvents.PISTON_EXTEND, SoundSource.PLAYERS, 1.2F, 0.5F);
		level.sendParticles(ParticleTypes.BUBBLE, nose.x, nose.y, nose.z, 20, 0.3, 0.3, 0.3, 0.2);
		return true;
	}

	// ----- Sonar -----

	/** A sonar ping: what's in the water nearby glows for a while, and so do you. How many contacts it found (-1: not ready). */
	public int sonar(ServerLevel level, ServerPlayer pilot) {
		if (sonarReload() > 0) {
			if (pilot != null) {
				pilot.sendOverlayMessage(Component.literal("Sonar recharging: " + (sonarReload() + 19) / 20 + "s").withStyle(ChatFormatting.GRAY));
			}
			return -1;
		}
		entityData.set(SONAR_RELOAD, SONAR_RELOAD_TICKS);
		level.playSound(null, getX(), getY(), getZ(), SoundEvents.NOTE_BLOCK_CHIME.value(), SoundSource.PLAYERS, 4.0F, 0.6F);
		level.playSound(null, getX(), getY(), getZ(), SoundEvents.NOTE_BLOCK_BELL.value(), SoundSource.PLAYERS, 3.0F, 0.5F);
		for (int ring = 1; ring <= 4; ring++) {
			double r = ring * 3.0;
			for (int i = 0; i < 24; i++) {
				double a = Math.PI * 2 * i / 24;
				level.sendParticles(ParticleTypes.NAUTILUS, getX() + Math.cos(a) * r, getY() + 0.6, getZ() + Math.sin(a) * r, 1, 0, 0, 0, 0);
			}
		}
		// A ping gives you away: you glow too.
		addEffect(new MobEffectInstance(MobEffects.GLOWING, SONAR_GLOW, 0, false, false));
		int contacts = 0;
		List<LivingEntity> found = level.getEntitiesOfClass(LivingEntity.class, getBoundingBox().inflate(SONAR_RANGE),
				e -> e != this && e != pilot && e.isAlive() && !hasPassenger(e) && (e.isInWater() || e instanceof BoatEntity || e instanceof SubmarineEntity)
						&& e.distanceToSqr(this) <= SONAR_RANGE * SONAR_RANGE && !(e instanceof Player p && p.isSpectator()));
		for (LivingEntity e : found) {
			e.addEffect(new MobEffectInstance(MobEffects.GLOWING, SONAR_GLOW, 0, false, false));
			if (e instanceof Mob || e instanceof Player) {
				contacts++;
			}
		}
		if (pilot != null) {
			pilot.sendOverlayMessage(Component.literal("Sonar: " + contacts + (contacts == 1 ? " contact" : " contacts") + " (and they can see you glow too)")
					.withStyle(ChatFormatting.AQUA));
		}
		return contacts;
	}

	/** Only glowing (from a sonar ping) affects it. */
	@Override
	public boolean canBeAffected(MobEffectInstance effect) {
		return effect.getEffect() == MobEffects.GLOWING;
	}
}
