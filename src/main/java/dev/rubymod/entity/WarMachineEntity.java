package dev.rubymod.entity;

import java.util.ArrayList;
import java.util.List;

import dev.rubymod.registry.ModEntities;
import dev.rubymod.registry.ModSounds;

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
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * A War Machine (the War Machines party game): a vehicle made of the blocks someone built on their plot, round its
 * Helm (a lodestone, where the driver sits). Blast Furnaces are its engines (more engines: faster; more blocks:
 * heavier and slower), Dispensers its cannons and Droppers its rocket pods, all aiming where the driver looks.
 * W/S drive, A/D turn, left-click fires everything.
 *
 * Every block has its own toughness (wool and glass hardly any, stone and iron more, obsidian lots): a hit knocks off
 * the blocks nearest to it, so a machine comes apart where it's hit, and loses an engine or a gun when that block goes.
 * Lose the Helm (or every block) and it's wrecked. A machine with no driver and {@link #bot} set drives itself.
 */
public class WarMachineEntity extends VehicleEntity {
	private static final EntityDataAccessor<String> BLOCKS = SynchedEntityData.defineId(WarMachineEntity.class, EntityDataSerializers.STRING);
	private static final EntityDataAccessor<String> OWNER_NAME = SynchedEntityData.defineId(WarMachineEntity.class, EntityDataSerializers.STRING);

	/** How far a machine may reach from its Helm, and how tall. */
	public static final int MAX_RADIUS = 5;
	public static final int MAX_HEIGHT = 8;
	public static final int MAX_BLOCKS = 300;

	/** The blocks: where each is (from the Helm's column, y up from the bottom), and what it is. */
	private final List<int[]> at = new ArrayList<>();
	private final List<BlockState> states = new ArrayList<>();
	/** Server: what's left of each block's toughness. */
	private final List<Float> toughness = new ArrayList<>();
	private String parsed = "";
	private int engines;
	private float weight;
	private float width = 1;
	private float height = 1;
	private int cannonCooldown;
	private int podCooldown;
	/** Drives itself (no driver): the War Machines game's bots. */
	public boolean bot;
	private int botFireIn;

	public WarMachineEntity(EntityType<? extends WarMachineEntity> type, Level level) {
		super(type, level);
	}

	public static AttributeSupplier.Builder attributes() {
		return Mob.createMobAttributes().add(Attributes.MAX_HEALTH, 1000.0).add(Attributes.MOVEMENT_SPEED, 0.2).add(Attributes.KNOCKBACK_RESISTANCE, 1.0)
				.add(Attributes.STEP_HEIGHT, 1.05)
				.add(Attributes.CAMERA_DISTANCE, 8.0);
	}

	@Override
	protected void defineSynchedData(SynchedEntityData.Builder builder) {
		super.defineSynchedData(builder);
		builder.define(BLOCKS, "");
		builder.define(OWNER_NAME, "");
	}

	// ----- Its blocks -----

	public static boolean isHelm(BlockState s) {
		return s.is(Blocks.LODESTONE);
	}

	public static boolean isEngine(BlockState s) {
		return s.is(Blocks.BLAST_FURNACE);
	}

	public static boolean isCannon(BlockState s) {
		return s.is(Blocks.DISPENSER);
	}

	public static boolean isPod(BlockState s) {
		return s.is(Blocks.DROPPER);
	}

	/** How much a block can take before it's knocked off. */
	public static float toughnessOf(BlockState s) {
		if (isHelm(s)) {
			return 40;
		}
		if (isEngine(s) || isCannon(s) || isPod(s)) {
			return 18;
		}
		float r = s.getBlock().getExplosionResistance();
		return 4 + 2.0F * Math.min(r, 12.0F);
	}

	/** How heavy a block is (dense blocks weigh more). */
	private static float weightOf(BlockState s) {
		return s.getBlock().getExplosionResistance() >= 6.0F ? 1.5F : 1.0F;
	}

	/** Make this machine from the blocks built round a Helm at {@code helm} (up to {@link #MAX_RADIUS} out). */
	public static WarMachineEntity fromWorld(ServerLevel level, BlockPos helm, int floorY) {
		List<int[]> where = new ArrayList<>();
		List<BlockState> what = new ArrayList<>();
		int lowest = Integer.MAX_VALUE;
		for (int y = floorY; y < floorY + MAX_HEIGHT; y++) {
			for (int dx = -MAX_RADIUS; dx <= MAX_RADIUS; dx++) {
				for (int dz = -MAX_RADIUS; dz <= MAX_RADIUS; dz++) {
					BlockState s = level.getBlockState(new BlockPos(helm.getX() + dx, y, helm.getZ() + dz));
					if (s.isAir() || !s.getFluidState().isEmpty() || s.getCollisionShape(level, helm).isEmpty() && !isHelm(s)) {
						continue;
					}
					if (where.size() >= MAX_BLOCKS) {
						break;
					}
					where.add(new int[] {dx, y, dz});
					what.add(s);
					lowest = Math.min(lowest, y);
				}
			}
		}
		WarMachineEntity m = new WarMachineEntity(ModEntities.WAR_MACHINE, level);
		for (int[] p : where) {
			p[1] -= lowest;
		}
		m.setBlocks(where, what);
		m.snapTo(helm.getX() + 0.5, lowest, helm.getZ() + 0.5, 0, 0);
		return m;
	}

	/** Make one from a list of blocks (the bots' ready-made machines). */
	public static WarMachineEntity fromBlocks(ServerLevel level, List<int[]> where, List<BlockState> what) {
		WarMachineEntity m = new WarMachineEntity(ModEntities.WAR_MACHINE, level);
		m.setBlocks(where, what);
		return m;
	}

	public void setBlocks(List<int[]> where, List<BlockState> what) {
		StringBuilder b = new StringBuilder();
		for (int i = 0; i < where.size(); i++) {
			int[] p = where.get(i);
			if (i > 0) {
				b.append(';');
			}
			b.append(p[0]).append(',').append(p[1]).append(',').append(p[2]).append(',').append(Block.getId(what.get(i)));
		}
		entityData.set(BLOCKS, b.toString());
		parse();
		toughness.clear();
		float total = 0;
		for (BlockState s : states) {
			toughness.add(toughnessOf(s));
			total += toughnessOf(s);
		}
		getAttribute(Attributes.MAX_HEALTH).setBaseValue(Math.max(1, total));
		setHealth(Math.max(1, total));
	}

	private void parse() {
		String data = entityData.get(BLOCKS);
		if (data.equals(parsed)) {
			return;
		}
		parsed = data;
		at.clear();
		states.clear();
		engines = 0;
		weight = 0;
		int r = 0;
		int top = 0;
		if (!data.isEmpty()) {
			for (String one : data.split(";")) {
				String[] f = one.split(",");
				if (f.length != 4) {
					continue;
				}
				int[] p = {Integer.parseInt(f[0]), Integer.parseInt(f[1]), Integer.parseInt(f[2])};
				BlockState s = Block.stateById(Integer.parseInt(f[3]));
				at.add(p);
				states.add(s);
				engines += isEngine(s) ? 1 : 0;
				weight += weightOf(s);
				r = Math.max(r, Math.max(Math.abs(p[0]), Math.abs(p[2])));
				top = Math.max(top, p[1] + 1);
			}
		}
		width = Math.min(2 * MAX_RADIUS + 1, 2 * r + 1);
		height = Math.max(1, top);
		refreshDimensions();
		// The third-person camera sits back far enough to see the whole machine.
		var camera = getAttribute(Attributes.CAMERA_DISTANCE);
		if (camera != null) {
			camera.setBaseValue(Math.max(4.0, width * 1.1 + height * 0.5 + 2.0));
		}
	}

	@Override
	public void onSyncedDataUpdated(EntityDataAccessor<?> key) {
		super.onSyncedDataUpdated(key);
		if (BLOCKS.equals(key)) {
			parse();
		}
	}

	@Override
	protected EntityDimensions getDefaultDimensions(Pose pose) {
		return EntityDimensions.scalable(width, height);
	}

	/** For the renderer: each block's place (from the Helm's column, y up from the bottom). */
	public List<int[]> blockPlaces() {
		parse();
		return at;
	}

	public List<BlockState> blockStates() {
		parse();
		return states;
	}

	public int blockCount() {
		parse();
		return states.size();
	}

	public int engines() {
		parse();
		return engines;
	}

	public int guns() {
		parse();
		int n = 0;
		for (BlockState s : states) {
			n += isCannon(s) || isPod(s) ? 1 : 0;
		}
		return n;
	}

	public boolean hasHelm() {
		parse();
		for (BlockState s : states) {
			if (isHelm(s)) {
				return true;
			}
		}
		return false;
	}

	public String ownerName() {
		return entityData.get(OWNER_NAME);
	}

	public void setOwnerName(String name) {
		entityData.set(OWNER_NAME, name);
		setCustomName(Component.literal(name + "'s War Machine"));
	}

	@Override
	public String vehicleName() {
		return "War Machine";
	}

	@Override
	public ItemStack asItem() {
		return ItemStack.EMPTY;
	}

	@Override
	public boolean hasWeapon() {
		return guns() > 0;
	}

	@Override
	public boolean isTank() {
		return false;
	}

	/** Where a block (by its place) is in the world now, its middle. */
	public Vec3 worldOf(int[] p) {
		return position().add(new Vec3(p[0], p[1] + 0.5, p[2]).yRot((float) Math.toRadians(-getYRot())));
	}

	// ----- Driving -----

	/** Top speed, blocks a tick: engines push, weight holds it back. */
	public float topSpeed() {
		parse();
		float s = 0.04F + 0.55F * engines / (float) Math.sqrt(Math.max(4.0F, weight));
		return Math.min(0.42F, s);
	}

	private float turnRate() {
		return 1.5F + 8.0F * Math.min(1.0F, topSpeed() / 0.3F);
	}

	@Override
	protected float getRiddenSpeed(Player controller) {
		return topSpeed();
	}

	@Override
	protected Vec3 getRiddenInput(Player controller, Vec3 selfInput) {
		float forward = controller.zza;
		return new Vec3(0, 0, forward < 0 ? forward * 0.5F : forward);
	}

	@Override
	protected void tickRidden(Player controller, Vec3 riddenInput) {
		float yaw = getYRot() - Mth.clamp(controller.xxa, -1, 1) * turnRate();
		setYRot(yaw);
		yRotO = yaw;
		yBodyRot = yaw;
		yHeadRot = yaw;
	}

	@Override
	protected Vec3 getPassengerAttachmentPoint(Entity passenger, EntityDimensions dimensions, float scale) {
		parse();
		for (int i = 0; i < states.size(); i++) {
			if (isHelm(states.get(i))) {
				int[] p = at.get(i);
				return new Vec3(p[0], p[1] + 1.0, p[2]).yRot((float) Math.toRadians(-getYRot()));
			}
		}
		return new Vec3(0, height, 0);
	}

	@Override
	protected boolean canAddPassenger(Entity passenger) {
		return getPassengers().isEmpty() && passenger instanceof Player;
	}

	@Override
	protected InteractionResult mobInteract(Player player, InteractionHand hand) {
		if (bot || isVehicle()) {
			return InteractionResult.PASS;
		}
		if (!level().isClientSide()) {
			player.startRiding(this);
		}
		return InteractionResult.SUCCESS;
	}

	// ----- Firing -----

	@Override
	public void fireCannon(ServerPlayer driver) {
		if (getControllingPassenger() != driver) {
			return;
		}
		fire(driver, driver.getLookAngle());
	}

	/** Every gun that's ready fires: along {@code look} if it's close to the way the gun faces, else straight out. */
	public void fire(LivingEntity shooter, Vec3 look) {
		if (!(level() instanceof ServerLevel level)) {
			return;
		}
		parse();
		boolean cannons = cannonCooldown <= 0;
		boolean pods = podCooldown <= 0;
		if (!cannons && !pods) {
			return;
		}
		boolean fired = false;
		boolean firedPod = false;
		for (int i = 0; i < states.size(); i++) {
			BlockState s = states.get(i);
			boolean cannon = isCannon(s);
			boolean pod = isPod(s);
			if (!(cannon && cannons || pod && pods)) {
				continue;
			}
			// Every gun aims where the driver looks (not too steeply up or down).
			Vec3 flatLook = new Vec3(look.x, 0, look.z).normalize();
			double pitch = Mth.clamp(Math.asin(Mth.clamp(look.y, -1, 1)), -0.4, 0.3);
			Vec3 dir = flatLook.scale(Math.cos(pitch)).add(0, Math.sin(pitch), 0);
			Vec3 muzzle = worldOf(at.get(i)).add(dir.scale(0.9));
			if (cannon) {
				RocketEntity shell = RocketEntity.tankShell(level, shooter, muzzle, dir.scale(2.4), 3.0F).fromLauncher(this);
				level.addFreshEntity(shell);
				level.sendParticles(ParticleTypes.EXPLOSION, muzzle.x, muzzle.y, muzzle.z, 1, 0, 0, 0, 0);
				level.sendParticles(ParticleTypes.LARGE_SMOKE, muzzle.x, muzzle.y, muzzle.z, 6, 0.2, 0.2, 0.2, 0.03);
				fired = true;
			} else {
				for (int k = 0; k < 2; k++) {
					Vec3 spread = dir.add((random.nextDouble() - 0.5) * 0.08, (random.nextDouble() - 0.5) * 0.05, (random.nextDouble() - 0.5) * 0.08).normalize();
					RocketEntity rocket = RocketEntity.shell(level, shooter, muzzle.add(spread.scale(k * 0.4)), spread.scale(1.8), 2.2F).withAntiArmor(36.0F)
							.fromLauncher(this);
					level.addFreshEntity(rocket);
				}
				level.sendParticles(ParticleTypes.FLAME, muzzle.x, muzzle.y, muzzle.z, 6, 0.1, 0.1, 0.1, 0.03);
				firedPod = true;
			}
		}
		if (fired) {
			cannonCooldown = 30;
			Vec3 c = position();
			level.playSound(null, c.x, c.y, c.z, ModSounds.TANK_CANNON, SoundSource.PLAYERS, 2.5F, 1.1F);
			LightEntity.flash(level, c.add(0, height, 0));
		}
		if (firedPod) {
			podCooldown = 44;
			level.playSound(null, getX(), getY(), getZ(), SoundEvents.FIREWORK_ROCKET_LAUNCH, SoundSource.PLAYERS, 2.0F, 0.8F);
		}
	}

	// ----- Being hit -----

	@Override
	public boolean hurtServer(ServerLevel level, DamageSource source, float amount) {
		if (source.is(DamageTypeTags.BYPASSES_INVULNERABILITY)) {
			return super.hurtServer(level, source, amount);
		}
		if (source.getEntity() != null && hasPassenger(source.getEntity()) || source.getDirectEntity() == this || source.getEntity() == this) {
			return false; // its own shots
		}
		if (source.is(dev.rubymod.registry.ModDamage.ANTI_ARMOR)) {
			// full damage
		} else if (source.is(dev.rubymod.registry.ModDamage.BULLET) || source.is(dev.rubymod.registry.ModDamage.HEADSHOT)) {
			amount *= 0.3F;
		} else if (source.is(DamageTypeTags.IS_EXPLOSION)) {
			amount *= 0.5F;
		} else if (source.is(DamageTypeTags.IS_FALL) || source.is(DamageTypeTags.IS_DROWNING)) {
			return false;
		}
		if (amount <= 0 || isDeadOrDying()) {
			return false;
		}
		Vec3 from = source.getSourcePosition();
		if (from == null && source.getEntity() != null) {
			// No blast point (flak and the like): it lands on the side facing whoever did it.
			Vec3 to = source.getEntity().position().subtract(position()).multiply(1, 0, 1);
			from = position().add(0, height * 0.6, 0).add(to.lengthSqr() > 0.01 ? to.normalize().scale(width) : Vec3.ZERO);
		} else if (from == null) {
			parse();
			from = at.isEmpty() ? position() : worldOf(at.get(random.nextInt(at.size())));
		}
		chip(level, from, amount);
		if (source.getEntity() instanceof ServerPlayer shooter && !hasPassenger(shooter)) {
			int left = Math.max(0, Math.round(getHealth() / getMaxHealth() * 100));
			dev.rubymod.net.Net.send(shooter, new dev.rubymod.net.Payloads.HitMarker(false, getHealth() <= 0));
			shooter.sendOverlayMessage(Component.literal(getName().getString() + ": " + left + "% left").withStyle(ChatFormatting.GOLD));
		}
		if (getControllingPassenger() instanceof ServerPlayer driver) {
			driver.sendOverlayMessage(Component.literal("Your War Machine: " + blockCount() + " blocks left, " + engines() + " engines, " + guns() + " guns")
					.withStyle(ChatFormatting.YELLOW));
		}
		if (getHealth() <= 0 || !hasHelm()) {
			setHealth(0);
			die(source);
		}
		return true;
	}

	/** Knock off the blocks nearest {@code hit}, worst first, until {@code amount} is used up (at most eight). */
	private void chip(ServerLevel level, Vec3 hit, float amount) {
		parse();
		List<int[]> where = new ArrayList<>(at);
		List<BlockState> what = new ArrayList<>(states);
		boolean changed = false;
		for (int n = 0; n < 8 && amount > 0 && !where.isEmpty(); n++) {
			int best = -1;
			double bestD = Double.MAX_VALUE;
			for (int i = 0; i < where.size(); i++) {
				double d = worldOf(where.get(i)).distanceToSqr(hit);
				if (d < bestD) {
					bestD = d;
					best = i;
				}
			}
			float t = toughness.get(best);
			if (amount < t) {
				toughness.set(best, t - amount);
				amount = 0;
				break;
			}
			amount -= t;
			Vec3 c = worldOf(where.get(best));
			level.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, what.get(best)), c.x, c.y, c.z, 24, 0.35, 0.35, 0.35, 0.15);
			level.playSound(null, c.x, c.y, c.z, what.get(best).getSoundType().getBreakSound(), SoundSource.PLAYERS, 1.2F, 0.8F);
			where.remove(best);
			what.remove(best);
			toughness.remove(best);
			changed = true;
		}
		float total = 0;
		for (float t : toughness) {
			total += t;
		}
		if (changed) {
			List<Float> keep = new ArrayList<>(toughness);
			int oldCount = states.size();
			setBlocksKeeping(where, what, keep);
			if (states.size() < oldCount && getControllingPassenger() == null && !bot) {
				ejectPassengers();
			}
		}
		setHealth(where.isEmpty() ? 0 : Math.max(0.5F, total));
	}

	private void setBlocksKeeping(List<int[]> where, List<BlockState> what, List<Float> keep) {
		float max = getMaxHealth();
		float hp = 0;
		setBlocks(where, what);
		toughness.clear();
		toughness.addAll(keep);
		for (float t : keep) {
			hp += t;
		}
		getAttribute(Attributes.MAX_HEALTH).setBaseValue(max);
		setHealth(Math.max(0.5F, hp));
	}

	@Override
	public void die(DamageSource source) {
		if (level() instanceof ServerLevel level) {
			parse();
			for (int i = 0; i < states.size(); i++) {
				Vec3 c = worldOf(at.get(i));
				if (i % 2 == 0) {
					level.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, states.get(i)), c.x, c.y, c.z, 10, 0.4, 0.4, 0.4, 0.3);
				}
			}
			level.sendParticles(ParticleTypes.EXPLOSION_EMITTER, getX(), getY() + height / 2, getZ(), 1, 0, 0, 0, 0);
		}
		super.die(source);
	}

	// ----- Each tick -----

	@Override
	public void tick() {
		super.tick();
		if (cannonCooldown > 0) {
			cannonCooldown--;
		}
		if (podCooldown > 0) {
			podCooldown--;
		}
		if (level() instanceof ServerLevel level) {
			// Engines puff smoke while it moves.
			if (tickCount % 4 == 0 && getDeltaMovement().horizontalDistanceSqr() > 0.002) {
				parse();
				for (int i = 0; i < states.size(); i++) {
					if (isEngine(states.get(i))) {
						Vec3 c = worldOf(at.get(i)).add(0, 0.6, 0);
						level.sendParticles(ParticleTypes.SMOKE, c.x, c.y, c.z, 2, 0.15, 0.05, 0.15, 0.01);
					}
				}
			}
		}
	}

	@Override
	protected void customServerAiStep(ServerLevel level) {
		super.customServerAiStep(level);
		if (bot && getControllingPassenger() == null) {
			drive(level);
		}
	}

	/** A bot: turn to the nearest other machine, close in, and fire when it's in the sights. */
	private void drive(ServerLevel level) {
		WarMachineEntity target = null;
		double best = 140 * 140;
		for (WarMachineEntity m : level.getEntitiesOfClass(WarMachineEntity.class, getBoundingBox().inflate(140), m -> m != this && m.isAlive())) {
			double d = m.distanceToSqr(this);
			if (d < best) {
				best = d;
				target = m;
			}
		}
		if (target == null) {
			return;
		}
		Vec3 to = target.position().subtract(position());
		float want = (float) Math.toDegrees(Math.atan2(-to.x, to.z));
		float step = Mth.clamp(Mth.wrapDegrees(want - getYRot()), -turnRate(), turnRate());
		float yaw = getYRot() + step;
		setYRot(yaw);
		yBodyRot = yaw;
		yHeadRot = yaw;
		double dist = Math.sqrt(best);
		float go = dist > 16 ? 1.0F : dist < 9 ? -0.5F : 0.0F;
		if (horizontalCollision && tickCount % 40 < 20) {
			go = -0.6F; // stuck on something: back off a little
		}
		Vec3 ahead = Vec3.directionFromRotation(0, yaw).scale(go * topSpeed());
		setDeltaMovement(ahead.x, getDeltaMovement().y, ahead.z);
		if (botFireIn > 0) {
			botFireIn--;
		} else if (dist < 70 && Math.abs(Mth.wrapDegrees(want - yaw)) < 25) {
			Vec3 aim = target.position().add(0, target.getBbHeight() / 2, 0).subtract(position().add(0, height / 2, 0)).normalize();
			fire(this, aim);
			botFireIn = 20 + random.nextInt(25);
		}
	}

	@Override
	public boolean removeWhenFarAway(double distanceSquared) {
		return false;
	}

	@Override
	protected void addAdditionalSaveData(net.minecraft.world.level.storage.ValueOutput output) {
		super.addAdditionalSaveData(output);
		output.putString("blocks", entityData.get(BLOCKS));
		output.putBoolean("bot", bot);
	}

	@Override
	protected void readAdditionalSaveData(net.minecraft.world.level.storage.ValueInput input) {
		super.readAdditionalSaveData(input);
		entityData.set(BLOCKS, input.getStringOr("blocks", ""));
		bot = input.getBooleanOr("bot", false);
		parse();
		toughness.clear();
		for (BlockState s : states) {
			toughness.add(toughnessOf(s));
		}
	}
}
