package dev.rubymod.game;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Submarine torpedoes: they run straight through the water, trailing bubbles, and blow up on the first thing they
 * meet (a boat, a submarine, a swimmer, the sea bed). They only travel in water: one that reaches the surface or the
 * shore fizzles. Their blast hurts vehicles a lot (anti-armor) and swimmers a little, and breaks no blocks (the water
 * soaks it up).
 */
public final class Torpedoes {
	private Torpedoes() {
	}

	public static final double SPEED = 0.9;
	public static final int LIFE = 120;

	private static final class Torpedo {
		final ServerLevel level;
		final ServerPlayer owner;
		final Entity launcher;
		Vec3 pos;
		final Vec3 dir;
		int age;

		Torpedo(ServerLevel level, ServerPlayer owner, Entity launcher, Vec3 pos, Vec3 dir) {
			this.level = level;
			this.owner = owner;
			this.launcher = launcher;
			this.pos = pos;
			this.dir = dir.normalize();
		}
	}

	private static final List<Torpedo> RUNNING = new ArrayList<>();

	/** How many are running (for the tests). */
	public static int running() {
		return RUNNING.size();
	}

	public static void fire(ServerLevel level, ServerPlayer owner, Entity launcher, Vec3 from, Vec3 dir) {
		RUNNING.add(new Torpedo(level, owner, launcher, from, dir));
	}

	/** Called every server tick. */
	public static void tick() {
		for (Iterator<Torpedo> it = RUNNING.iterator(); it.hasNext();) {
			Torpedo t = it.next();
			if (step(t)) {
				it.remove();
			}
		}
	}

	/** For the self-test: run every torpedo until it's done (at most this many ticks). */
	public static void runAll(int ticks) {
		for (int i = 0; i < ticks && !RUNNING.isEmpty(); i++) {
			tick();
		}
	}

	/** Move one torpedo a tick. Whether it's finished. */
	private static boolean step(Torpedo t) {
		ServerLevel level = t.level;
		t.age++;
		// It starts slowly out of the tube, then runs at full speed.
		double speed = SPEED * Math.min(1.0, 0.35 + t.age * 0.13);
		Vec3 next = t.pos.add(t.dir.scale(speed));
		if (!level.isLoaded(BlockPos.containing(next))) {
			return true;
		}
		// What it would hit on the way: a vehicle or someone (not the submarine it came from, or its crew)...
		AABB sweep = new AABB(t.pos, next).inflate(0.7);
		Entity hit = null;
		double best = Double.MAX_VALUE;
		for (Entity e : level.getEntities((Entity) null, sweep, e -> e instanceof LivingEntity && e.isAlive() && e != t.launcher
				&& !(t.launcher != null && t.launcher.hasPassenger(e)) && !(e instanceof net.minecraft.world.entity.player.Player p && p.isSpectator()))) {
			double d = e.distanceToSqr(t.pos);
			if (d < best) {
				best = d;
				hit = e;
			}
		}
		if (hit != null) {
			blow(t, hit.getBoundingBox().getCenter().add(t.pos).scale(0.5));
			return true;
		}
		// ...or the sea bed and walls.
		var block = level.clip(new ClipContext(t.pos, next, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, net.minecraft.world.phys.shapes.CollisionContext.empty()));
		if (block.getType() == HitResult.Type.BLOCK) {
			blow(t, block.getLocation());
			return true;
		}
		if (!level.getFluidState(BlockPos.containing(next)).is(FluidTags.WATER)) {
			// Out of the water: it pops up and fizzles.
			level.sendParticles(ParticleTypes.SPLASH, next.x, next.y, next.z, 20, 0.4, 0.1, 0.4, 0.1);
			level.playSound(null, next.x, next.y, next.z, SoundEvents.FIRE_EXTINGUISH, SoundSource.PLAYERS, 1.0F, 1.2F);
			return true;
		}
		t.pos = next;
		level.sendParticles(ParticleTypes.BUBBLE, next.x, next.y, next.z, 4, 0.08, 0.08, 0.08, 0.02);
		if (t.age % 2 == 0) {
			level.sendParticles(ParticleTypes.BUBBLE_POP, next.x, next.y, next.z, 2, 0.05, 0.05, 0.05, 0.0);
		}
		if (t.age % 10 == 0) {
			level.playSound(null, next.x, next.y, next.z, SoundEvents.BUBBLE_COLUMN_UPWARDS_AMBIENT, SoundSource.PLAYERS, 1.0F, 1.5F);
		}
		return t.age >= LIFE;
	}

	/** The warhead: a big anti-armor punch to vehicles close by, a smaller blast for everyone else, no broken blocks. */
	private static void blow(Torpedo t, Vec3 at) {
		ServerLevel level = t.level;
		Armor.blast(level, null, t.owner, at, dev.rubymod.entity.SubmarineEntity.TORPEDO_DAMAGE, t.dir);
		Explosions.explode(level, null, at.x, at.y, at.z, 2.0F, false);
		level.sendParticles(ParticleTypes.BUBBLE, at.x, at.y, at.z, 60, 1.2, 1.2, 1.2, 0.3);
		level.sendParticles(ParticleTypes.EXPLOSION, at.x, at.y, at.z, 3, 0.5, 0.5, 0.5, 0);
		// A plume of spray where it breaks the surface above.
		BlockPos p = BlockPos.containing(at);
		for (int i = 0; i < 24 && level.getFluidState(p.above()).is(FluidTags.WATER); i++) {
			p = p.above();
		}
		if (p.getY() - at.y < 24) {
			level.sendParticles(ParticleTypes.SPLASH, p.getX() + 0.5, p.getY() + 1.0, p.getZ() + 0.5, 60, 1.0, 0.6, 1.0, 0.3);
			level.sendParticles(ParticleTypes.CLOUD, p.getX() + 0.5, p.getY() + 1.4, p.getZ() + 0.5, 10, 0.6, 0.8, 0.6, 0.04);
		}
		level.playSound(null, at.x, at.y, at.z, SoundEvents.GENERIC_EXPLODE.value(), SoundSource.PLAYERS, 3.0F, 0.55F);
	}
}
