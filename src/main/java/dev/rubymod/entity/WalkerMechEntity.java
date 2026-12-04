package dev.rubymod.entity;

import java.util.ArrayList;
import java.util.List;

import dev.rubymod.game.Explosions;
import dev.rubymod.game.Rules;
import dev.rubymod.net.Net;
import dev.rubymod.net.Payloads;
import dev.rubymod.registry.ModDamage;
import dev.rubymod.registry.ModItems;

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
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * The Walker Mech: a one-seat war machine about five blocks tall that walks on two legs. It steps over two-block walls,
 * stomps anything hostile next to its feet, and punches through walls it walks into (wood, stone, iron: not obsidian or
 * anything that tough, and only where a pickaxe could dig). Left-click sprays the arm minigun at the crosshair; Space
 * fires a salvo of four rockets from the shoulder pod. Everything it does builds heat: at full heat it overheats and
 * stands frozen for five seconds, glowing and easier to hurt, while its pilot can hop out.
 * <p>
 * Its weak points (its counterplay): rockets and other anti-armor hit it hard, the glowing vents on its back take extra
 * damage, it turns slowly and stands tall, deep water floods it, and tough walls (obsidian) stop its fists.
 */
public class WalkerMechEntity extends VehicleEntity {
	private static final EntityDataAccessor<Float> HEAT = SynchedEntityData.defineId(WalkerMechEntity.class, EntityDataSerializers.FLOAT);
	private static final EntityDataAccessor<Integer> COOLING = SynchedEntityData.defineId(WalkerMechEntity.class, EntityDataSerializers.INT);
	private static final EntityDataAccessor<Float> TORSO = SynchedEntityData.defineId(WalkerMechEntity.class, EntityDataSerializers.FLOAT);
	private static final EntityDataAccessor<Integer> POD_RELOAD = SynchedEntityData.defineId(WalkerMechEntity.class, EntityDataSerializers.INT);
	private static final EntityDataAccessor<Integer> PUNCHED = SynchedEntityData.defineId(WalkerMechEntity.class, EntityDataSerializers.INT);

	public static final float MAX_HEAT = 100.0F;
	/** Ticks it stands frozen after overheating. */
	public static final int OVERHEAT_TICKS = 100;
	public static final int POD_RELOAD_TICKS = 100;
	/** Heat each thing adds. */
	public static final float GUN_HEAT = 3.0F;
	public static final float SALVO_HEAT = 30.0F;
	public static final float PUNCH_HEAT = 12.0F;
	/** Hits on the vents on its back do this much more. */
	public static final float VENT_HIT = 1.75F;
	/** Hits while it's overheated (and glowing) do this much more. */
	public static final float HOT_HIT = 1.5F;
	/** The toughest block its fists break (iron blocks yes; obsidian, netherite and the like no). */
	public static final float PUNCH_HARDNESS = 6.0F;
	/** Blocks walked between footfalls. */
	private static final double STEP = 1.7;

	private int gunCooldown;
	private int punchCooldown;
	private long lastHeat = -100;
	/** Rockets of the current salvo still to leave the pod. */
	private int salvoLeft;
	private int salvoDelay;
	private ServerPlayer salvoBy;
	/** Distance walked (server: for footfalls; client: for the legs). */
	public double stride;
	public double strideO;
	private Vec3 lastStep;
	private double stepAt;
	/** How far it moved in the last tick, and for how many ticks it's been pushing at something without moving. */
	private double moved;
	private int stuck;

	/** For the self-test (its stand-in players can't ride): who counts as driving. */
	public ServerPlayer testDriver;
	/** For the How It Works film (its actor has no crosshair): where the guns point. */
	public Vec3 aimOverride;

	public WalkerMechEntity(EntityType<? extends WalkerMechEntity> type, Level level) {
		super(type, level);
	}

	public static AttributeSupplier.Builder attributes() {
		return Mob.createMobAttributes()
				.add(Attributes.MAX_HEALTH, 240.0)
				.add(Attributes.MOVEMENT_SPEED, 0.12)
				.add(Attributes.STEP_HEIGHT, 2.1)
				.add(Attributes.KNOCKBACK_RESISTANCE, 1.0)
				.add(Attributes.EXPLOSION_KNOCKBACK_RESISTANCE, 1.0)
				.add(Attributes.CAMERA_DISTANCE, 13.0);
	}

	@Override
	protected void defineSynchedData(SynchedEntityData.Builder builder) {
		super.defineSynchedData(builder);
		builder.define(HEAT, 0.0F);
		builder.define(COOLING, 0);
		builder.define(TORSO, 0.0F);
		builder.define(POD_RELOAD, 0);
		builder.define(PUNCHED, -100);
	}

	/** Heat, 0 to {@link #MAX_HEAT}. */
	public float heat() {
		return entityData.get(HEAT);
	}

	/** Overheated: frozen, glowing, can't fire or walk. */
	public boolean overheated() {
		return entityData.get(COOLING) > 0;
	}

	/** Ticks left frozen (0 when it isn't overheated). */
	public int coolingLeft() {
		return entityData.get(COOLING);
	}

	/** Where the upper body (cockpit and arms) faces: it swings round after the pilot's view. */
	public float torsoYaw() {
		return entityData.get(TORSO);
	}

	public int podReload() {
		return entityData.get(POD_RELOAD);
	}

	/** Ticks since the last punch (for the arm swinging forward). */
	public int sincePunch() {
		return tickCount - entityData.get(PUNCHED);
	}

	@Override
	public boolean hasWeapon() {
		return true;
	}

	@Override
	public String vehicleName() {
		return "Walker Mech";
	}

	@Override
	public ItemStack asItem() {
		return new ItemStack(ModItems.WALKER_MECH);
	}

	/** Who's driving (null: nobody). */
	public ServerPlayer pilot() {
		return getControllingPassenger() instanceof ServerPlayer p ? p : testDriver;
	}

	@Override
	protected boolean canAddPassenger(Entity passenger) {
		return getPassengers().isEmpty();
	}

	@Override
	protected InteractionResult mobInteract(Player player, InteractionHand hand) {
		InteractionResult r = super.mobInteract(player, hand);
		if (r.consumesAction() && player instanceof ServerPlayer sp && hasPassenger(sp)) {
			sp.sendSystemMessage(Component.literal("Walker Mech: W/S walk, A/D turn. Click: minigun. Space: rocket salvo. Walk into a wall to punch through it. "
					+ "Watch the heat: at full heat it freezes for five seconds.").withStyle(ChatFormatting.GOLD));
		}
		return r;
	}

	/** The pilot sits in the cockpit, in the middle of the hull. */
	@Override
	protected Vec3 getPassengerAttachmentPoint(Entity passenger, EntityDimensions dimensions, float scale) {
		return new Vec3(0, 2.9, 0.2).yRot((float) Math.toRadians(-getYRot()));
	}

	// ----- Walking: heavy legs, slow turns -----

	@Override
	protected Vec3 getRiddenInput(Player controller, Vec3 selfInput) {
		if (overheated()) {
			return Vec3.ZERO;
		}
		return new Vec3(0, 0, controller.zza > 0 ? 1 : controller.zza < 0 ? -0.6 : 0);
	}

	@Override
	protected float getRiddenSpeed(Player controller) {
		return overheated() ? 0 : (float) getAttributeValue(Attributes.MOVEMENT_SPEED);
	}

	@Override
	protected void tickRidden(Player controller, Vec3 riddenInput) {
		if (overheated()) {
			return;
		}
		float yaw = getYRot() - Mth.clamp(controller.xxa, -1, 1) * 2.2F;
		setYRot(yaw);
		yBodyRot = yaw;
		yHeadRot = yaw;
	}

	// ----- Every tick -----

	@Override
	public void tick() {
		super.tick();
		strideO = stride;
		if (!(level() instanceof ServerLevel level)) {
			stride += Math.sqrt((getX() - xo) * (getX() - xo) + (getZ() - zo) * (getZ() - zo));
			return;
		}
		ServerPlayer pilot = pilot();
		if (gunCooldown > 0) {
			gunCooldown--;
		}
		if (punchCooldown > 0) {
			punchCooldown--;
		}
		int pod = podReload();
		if (pod > 0) {
			entityData.set(POD_RELOAD, pod - 1);
		}
		// The torso swings round after the pilot's view (up to 70 degrees either side of the legs).
		float torso = torsoYaw();
		if (tickCount == 1 && torso == 0.0F) {
			torso = getYRot();
		}
		float want = pilot != null && !overheated() ? pilot.getYHeadRot() : getYRot();
		float rel = Mth.clamp(Mth.wrapDegrees(want - getYRot()), -70, 70);
		float aim = getYRot() + rel;
		torso = torso + Mth.clamp(Mth.wrapDegrees(aim - torso), -6.0F, 6.0F);
		entityData.set(TORSO, Mth.wrapDegrees(torso));

		heatTick(level);
		salvoTick(level);
		footfalls(level, pilot);
		// Walking into a wall (W held, but it isn't getting anywhere): the fists swing. (The pilot's game moves the mech,
		// so the server can't see it bump: it sees it stop.)
		boolean pushing = pilot != null && getControllingPassenger() == pilot && pilot.getLastClientInput().forward();
		stuck = pushing && moved < 0.03 ? stuck + 1 : 0;
		if (pushing && !overheated() && (horizontalCollision || stuck >= 4) && wallAhead(level)) {
			punch(level, pilot);
		}
	}

	private void heatTick(ServerLevel level) {
		int cooling = coolingLeft();
		if (cooling > 0) {
			entityData.set(COOLING, cooling - 1);
			// Steam pours off it while it's frozen.
			if (tickCount % 2 == 0) {
				level.sendParticles(ParticleTypes.CLOUD, getX(), getY() + 4.2, getZ(), 3, 1.0, 0.5, 1.0, 0.04);
				Vec3 back = ventPosition();
				level.sendParticles(ParticleTypes.FLAME, back.x, back.y, back.z, 2, 0.5, 0.4, 0.2, 0.01);
			}
			if (cooling == 1) {
				entityData.set(HEAT, 35.0F);
				level.playSound(null, getX(), getY(), getZ(), SoundEvents.IRON_GOLEM_REPAIR, SoundSource.NEUTRAL, 1.5F, 0.6F);
			}
			return;
		}
		float heat = heat();
		if (heat > 0 && level.getGameTime() - lastHeat > 20) {
			entityData.set(HEAT, Math.max(0, heat - 0.6F));
		}
	}

	/** Add heat; at full heat it overheats. */
	private void addHeat(ServerLevel level, float amount) {
		lastHeat = level.getGameTime();
		float heat = Math.min(MAX_HEAT, heat() + amount);
		entityData.set(HEAT, heat);
		if (heat >= MAX_HEAT) {
			entityData.set(COOLING, OVERHEAT_TICKS);
			salvoLeft = 0;
			level.playSound(null, getX(), getY(), getZ(), SoundEvents.FIRE_EXTINGUISH, SoundSource.NEUTRAL, 3.0F, 0.5F);
			level.playSound(null, getX(), getY(), getZ(), SoundEvents.NOTE_BLOCK_BASS.value(), SoundSource.NEUTRAL, 2.0F, 0.5F);
			ServerPlayer pilot = pilot();
			if (pilot != null) {
				pilot.sendSystemMessage(Component.literal("The Walker Mech overheated! It's frozen for five seconds (and easier to hurt). Crouch to jump out.")
						.withStyle(ChatFormatting.RED));
			}
		}
	}

	/** For the self-test: heat it up by this much. */
	public void testHeat(float amount) {
		addHeat((ServerLevel) level(), amount);
	}

	// ----- Footfalls: stomping -----

	private void footfalls(ServerLevel level, ServerPlayer pilot) {
		Vec3 here = position();
		moved = lastStep == null ? 0 : Math.sqrt((here.x - lastStep.x) * (here.x - lastStep.x) + (here.z - lastStep.z) * (here.z - lastStep.z));
		if (onGround()) {
			stride += moved;
		}
		lastStep = here;
		if (stride - stepAt < STEP) {
			return;
		}
		stepAt = stride;
		stomp(level, pilot);
	}

	/** A foot coming down: a thud, a puff of dust, and anything hostile right next to it is knocked flying. How many it hurt. */
	public int stomp(ServerLevel level, ServerPlayer pilot) {
		BlockState ground = level.getBlockState(blockPosition().below());
		level.playSound(null, getX(), getY(), getZ(), SoundEvents.RAVAGER_STEP, SoundSource.NEUTRAL, 2.0F, 0.5F);
		if (!ground.isAir()) {
			level.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, ground), getX(), getY() + 0.1, getZ(), 14, 1.2, 0.05, 1.2, 0.1);
		}
		Explosions.shake(level, position(), 0.5F, 6);
		if (pilot == null) {
			return 0;
		}
		int hurt = 0;
		for (LivingEntity e : level.getEntitiesOfClass(LivingEntity.class, getBoundingBox().inflate(1.2, 0, 1.2).setMaxY(getY() + 1.5),
				e -> e != this && e.isAlive() && !hasPassenger(e) && !e.isPassenger() && !dev.rubymod.game.Armor.isArmored(e)
						&& !(e instanceof net.minecraft.world.entity.decoration.ArmorStand) && !(e instanceof Player p && p.isSpectator()))) {
			boolean may = e instanceof SoldierEntity s ? s.isHostileTo(pilot)
					: e instanceof Player ? Rules.canHurt(pilot, e)
					: e instanceof net.minecraft.world.entity.monster.Enemy;
			Vec3 away = new Vec3(e.getX() - getX(), 0, e.getZ() - getZ());
			away = away.lengthSqr() < 1.0E-4 ? Vec3.directionFromRotation(0, getYRot()) : away.normalize();
			e.push(away.x * (may ? 1.1 : 0.4), may ? 0.5 : 0.1, away.z * (may ? 1.1 : 0.4));
			e.syncVelocity = true;
			if (may && e.hurtServer(level, level.damageSources().playerAttack(pilot), 7.0F)) {
				hurt++;
			}
		}
		return hurt;
	}

	// ----- Punching through walls -----

	/** Blocks its fists can reach: three wide, five high, just in front of it. */
	private List<BlockPos> fistReach() {
		Vec3 ahead = Vec3.directionFromRotation(0, getYRot());
		Vec3 side = ahead.yRot((float) Math.PI / 2);
		Vec3 front = position().add(ahead.scale(getBbWidth() / 2 + 0.6));
		List<BlockPos> out = new ArrayList<>();
		for (int s = -1; s <= 1; s++) {
			for (int h = 0; h <= 4; h++) {
				BlockPos p = BlockPos.containing(front.add(side.scale(s * 0.9)).add(0, h + 0.2, 0));
				if (!out.contains(p)) {
					out.add(p);
				}
			}
		}
		return out;
	}

	/** Is there something solid in front, above the height its legs can step over? */
	private boolean wallAhead(ServerLevel level) {
		for (BlockPos p : fistReach()) {
			if (p.getY() >= getY() + 1.5 && !level.getBlockState(p).getCollisionShape(level, p).isEmpty()) {
				return true;
			}
		}
		return false;
	}

	/** Can its fists break this block (as this pilot)? Same rule as a pickaxe, and nothing tougher than iron. */
	public boolean punchable(ServerLevel level, ServerPlayer pilot, BlockPos p) {
		BlockState state = level.getBlockState(p);
		if (state.isAir() || !state.getFluidState().isEmpty() || level.getBlockEntity(p) != null) {
			return false;
		}
		float hardness = state.getDestroySpeed(level, p);
		return hardness >= 0 && hardness <= PUNCH_HARDNESS && !state.is(Blocks.BEDROCK) && !state.is(dev.rubymod.registry.ModBlocks.RUBY_HEART)
				&& Rules.canBuild(pilot, level, p);
	}

	/** A punch at the wall in front: breaks what its fists can. How many blocks broke (-1: it was cooling down). */
	public int punch(ServerLevel level, ServerPlayer pilot) {
		if (punchCooldown > 0) {
			return -1;
		}
		int broke = 0;
		boolean tough = false;
		for (BlockPos p : fistReach()) {
			BlockState state = level.getBlockState(p);
			if (state.isAir()) {
				continue;
			}
			if (!punchable(level, pilot, p)) {
				tough = tough || state.getFluidState().isEmpty();
				continue;
			}
			level.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, state), p.getX() + 0.5, p.getY() + 0.5, p.getZ() + 0.5, 10, 0.3, 0.3, 0.3, 0.15);
			level.destroyBlock(p, false, this);
			broke++;
		}
		punchCooldown = 14;
		if (broke > 0) {
			entityData.set(PUNCHED, tickCount);
			addHeat(level, PUNCH_HEAT);
			level.playSound(null, getX(), getY() + 2, getZ(), SoundEvents.ZOMBIE_BREAK_WOODEN_DOOR, SoundSource.NEUTRAL, 2.0F, 0.6F);
			level.playSound(null, getX(), getY() + 2, getZ(), SoundEvents.GENERIC_EXPLODE.value(), SoundSource.NEUTRAL, 0.8F, 1.4F);
			Explosions.shake(level, position(), 1.0F, 8);
			dev.rubymod.game.Goals.add(level.getServer(), pilot.getUUID(), "dig", broke);
		} else if (tough && getControllingPassenger() == pilot) {
			pilot.sendOverlayMessage(Component.literal("Too tough to punch through (or protected).").withStyle(ChatFormatting.YELLOW));
		}
		return broke;
	}

	// ----- Weapons -----

	/** A point on the mech's upper body (x right-ish, y up from the feet, z forward), in the world. */
	private Vec3 upper(double x, double y, double z) {
		return position().add(new Vec3(x, y, z).yRot((float) Math.toRadians(-torsoYaw())));
	}

	/** The minigun's muzzle, at the end of the long left arm. */
	public Vec3 gunMuzzle() {
		return upper(-1.93, 3.47, 2.2);
	}

	/** The rocket pod's face, on the right shoulder. */
	public Vec3 podMuzzle() {
		return upper(1.92, 3.47, 1.0);
	}

	/** The vents on its back (its weak spot). */
	public Vec3 ventPosition() {
		return position().add(new Vec3(0, 3.6, -1.35).yRot((float) Math.toRadians(-torsoYaw())));
	}

	/** Where the pilot's crosshair is (the first block it meets, or far away). */
	private Vec3 crosshair(ServerPlayer pilot) {
		Vec3 eye = pilot.getEyePosition();
		Vec3 far = eye.add(pilot.getLookAngle().scale(120));
		var hit = level().clip(new ClipContext(eye, far, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, pilot));
		return hit.getType() == HitResult.Type.MISS ? far : hit.getLocation();
	}

	/** Toward the crosshair from a muzzle, kept within reach of the arms (they can't point backwards or straight down). */
	private Vec3 aimFrom(ServerPlayer pilot, Vec3 muzzle) {
		if (aimOverride != null) {
			return aimOverride.normalize();
		}
		Vec3 dir = crosshair(pilot).subtract(muzzle);
		if (dir.lengthSqr() < 1.0E-4) {
			return Vec3.directionFromRotation(0, torsoYaw());
		}
		dir = dir.normalize();
		Vec3 facing = Vec3.directionFromRotation(0, torsoYaw());
		if (dir.dot(facing) < 0.5) {
			// Off to the side (or behind): the gun fires straight ahead, tilted as the pilot looks.
			dir = Vec3.directionFromRotation(Mth.clamp(pilot.getXRot(), -40, 35), torsoYaw());
		}
		return dir;
	}

	/** Left-click held: the minigun (bullets: shreds soldiers, only scratches armor). */
	@Override
	public void fireCannon(ServerPlayer driver) {
		if (getControllingPassenger() != driver) {
			return;
		}
		fireGun(driver);
	}

	/** One round from the minigun, if it's ready. Whether it fired. */
	public boolean fireGun(ServerPlayer pilot) {
		if (gunCooldown > 0 || overheated()) {
			return false;
		}
		ServerLevel level = (ServerLevel) level();
		gunCooldown = 3;
		Vec3 muzzle = gunMuzzle();
		Vec3 dir = aimFrom(pilot, muzzle).add((random.nextDouble() - 0.5) * 0.03, (random.nextDouble() - 0.5) * 0.03, (random.nextDouble() - 0.5) * 0.03)
				.normalize();
		dev.rubymod.game.CannonRounds.fire(level, pilot, this, muzzle, dir.scale(dev.rubymod.game.CannonRounds.SPEED), 3.0F, 1.0F);
		level.sendParticles(ParticleTypes.FLAME, true, false, muzzle.x, muzzle.y, muzzle.z, 2, 0.08, 0.08, 0.08, 0.02);
		level.playSound(null, muzzle.x, muzzle.y, muzzle.z, SoundEvents.FIREWORK_ROCKET_BLAST, SoundSource.PLAYERS, 2.5F, 1.8F + random.nextFloat() * 0.2F);
		addHeat(level, GUN_HEAT);
		return true;
	}

	/** Space: a salvo of four rockets from the shoulder pod (anti-armor, a few ticks apart). */
	@Override
	public void popSmoke(ServerPlayer driver) {
		if (getControllingPassenger() == driver) {
			fireSalvo(driver);
		}
	}

	/** Start a rocket salvo, if the pod's loaded. Whether it started. */
	public boolean fireSalvo(ServerPlayer pilot) {
		if (podReload() > 0 || overheated() || salvoLeft > 0) {
			return false;
		}
		salvoLeft = 4;
		salvoDelay = 0;
		salvoBy = pilot;
		entityData.set(POD_RELOAD, POD_RELOAD_TICKS);
		addHeat((ServerLevel) level(), SALVO_HEAT);
		return true;
	}

	private void salvoTick(ServerLevel level) {
		if (salvoLeft <= 0 || salvoBy == null) {
			return;
		}
		if (salvoDelay-- > 0) {
			return;
		}
		salvoDelay = 3;
		salvoLeft--;
		Vec3 muzzle = podMuzzle().add((salvoLeft % 2 == 0 ? 0.25 : -0.25), (salvoLeft < 2 ? 0.25 : -0.25), 0);
		Vec3 dir = aimFrom(salvoBy, muzzle).add((random.nextDouble() - 0.5) * 0.05, (random.nextDouble() - 0.5) * 0.03, (random.nextDouble() - 0.5) * 0.05)
				.normalize();
		RocketEntity rocket = RocketEntity.shell(level, salvoBy, muzzle, dir.scale(1.9), 2.4F).withAntiArmor(30.0F).fromLauncher(this);
		level.addFreshEntity(rocket);
		level.sendParticles(ParticleTypes.LARGE_SMOKE, muzzle.x, muzzle.y, muzzle.z, 4, 0.2, 0.2, 0.2, 0.03);
		level.playSound(null, muzzle.x, muzzle.y, muzzle.z, SoundEvents.FIREWORK_ROCKET_LAUNCH, SoundSource.PLAYERS, 2.5F, 0.7F);
		if (salvoLeft == 0) {
			salvoBy = null;
		}
	}

	// ----- Getting hurt -----

	/** Did this hit come from behind (where the vents are)? */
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
		return to.normalize().dot(Vec3.directionFromRotation(0, torsoYaw())) < -0.5;
	}

	@Override
	public boolean hurtServer(ServerLevel level, DamageSource source, float amount) {
		if (source.is(DamageTypes.IN_WALL) || source.is(DamageTypes.CRAMMING)) {
			return false;
		}
		if (source.is(ModDamage.BULLET) || source.is(ModDamage.HEADSHOT) || source.is(ModDamage.TURRET)) {
			amount *= 0.4F; // with the vehicle's own 0.25: a tenth
		}
		boolean vent = fromBehind(source);
		if (vent) {
			amount *= VENT_HIT;
		}
		if (overheated()) {
			amount *= HOT_HIT;
		}
		boolean hurt = super.hurtServer(level, source, amount);
		if (hurt && vent && source.getEntity() instanceof ServerPlayer attacker && attacker != pilot()) {
			attacker.sendOverlayMessage(Component.literal("Vent hit! The back of a Walker Mech is its weak spot.").withStyle(ChatFormatting.GOLD));
			Vec3 v = ventPosition();
			level.sendParticles(ParticleTypes.LAVA, v.x, v.y, v.z, 4, 0.4, 0.3, 0.2, 0.0);
		}
		return hurt;
	}

	// ----- Saving -----

	@Override
	protected void addAdditionalSaveData(net.minecraft.world.level.storage.ValueOutput out) {
		super.addAdditionalSaveData(out);
		out.putFloat("heat", heat());
		out.putFloat("torso", torsoYaw());
	}

	@Override
	protected void readAdditionalSaveData(net.minecraft.world.level.storage.ValueInput in) {
		super.readAdditionalSaveData(in);
		entityData.set(HEAT, in.getFloatOr("heat", 0.0F));
		entityData.set(TORSO, in.getFloatOr("torso", 0.0F));
	}
}
