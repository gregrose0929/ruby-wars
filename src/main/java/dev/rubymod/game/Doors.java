package dev.rubymod.game;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

import com.mojang.math.Transformation;

import dev.rubymod.block.DoorPanelBlock;
import dev.rubymod.mixin.BlockDisplayAccessor;
import dev.rubymod.mixin.DisplayAccessor;
import dev.rubymod.registry.ModBlocks;

import org.joml.Quaternionf;
import org.joml.Vector3f;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Brightness;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

/**
 * Hangar doors and roof hatches: a wall (or a floor) of Door Panels joined together is one door. Open, its panels slide
 * apart (or roll up) into its edges and leave a clear gap a helicopter can fly through; closed, it's solid again. The
 * panels stay where they are the whole time (open ones are just empty and invisible), so a door never loses a block.
 */
public final class Doors {
	private Doors() {
	}

	/** The most panels one door can have. */
	public static final int MAX_PANELS = 256;
	private static final int TICKS = 30;

	/** One panel's picture as it slides: along axis, index along it (0..extent-1), which way (+1 or -1), how far. */
	private record Panel(BlockPos pos, Display.BlockDisplay show, Direction.Axis axis, int index, int extent, int sign, int travel) {
	}

	private static final class Anim {
		ServerLevel level;
		List<BlockPos> blocks;
		List<Panel> panels = new ArrayList<>();
		boolean opening;
		int age;
		/** Asked to go the other way while it was moving. */
		Boolean then;
	}

	private static final List<Anim> RUNNING = new ArrayList<>();

	/** The blocks of this kind joined to start (null if there are more than max). */
	public static List<BlockPos> connected(ServerLevel level, BlockPos start, Block kind, int max) {
		List<BlockPos> out = new ArrayList<>();
		if (!level.getBlockState(start).is(kind)) {
			return out;
		}
		Set<BlockPos> seen = new HashSet<>();
		ArrayDeque<BlockPos> queue = new ArrayDeque<>();
		queue.add(start);
		seen.add(start);
		while (!queue.isEmpty()) {
			BlockPos p = queue.poll();
			out.add(p);
			if (out.size() > max) {
				return null;
			}
			for (Direction d : Direction.values()) {
				BlockPos n = p.relative(d);
				if (seen.add(n) && level.isLoaded(n) && level.getBlockState(n).is(kind)) {
					queue.add(n);
				}
			}
		}
		return out;
	}

	public static List<BlockPos> group(ServerLevel level, BlockPos any) {
		return connected(level, any, ModBlocks.DOOR_PANEL, MAX_PANELS);
	}

	/** A floor or roof of panels (one block thick, lying flat) is a hatch; anything else is a door. */
	public static boolean isHatch(List<BlockPos> blocks) {
		int minY = Integer.MAX_VALUE;
		int maxY = Integer.MIN_VALUE;
		for (BlockPos p : blocks) {
			minY = Math.min(minY, p.getY());
			maxY = Math.max(maxY, p.getY());
		}
		return minY == maxY && blocks.size() > 1;
	}

	public static String name(List<BlockPos> blocks) {
		return isHatch(blocks) ? "Roof Hatch" : "Hangar Door";
	}

	/** How a door of this style opens, in words. */
	public static String how(List<BlockPos> blocks, DoorPanelBlock.Style style) {
		if (isHatch(blocks)) {
			return style == DoorPanelBlock.Style.SPLIT ? "splits open down the middle" : "slides open to one side";
		}
		return style == DoorPanelBlock.Style.SPLIT ? "splits open sideways" : "rolls up";
	}

	public static boolean busy(BlockPos pos) {
		for (Anim a : RUNNING) {
			if (a.blocks.contains(pos)) {
				return true;
			}
		}
		return false;
	}

	public static boolean isOpen(ServerLevel level, BlockPos any) {
		for (Anim a : RUNNING) {
			if (a.blocks.contains(any)) {
				return a.then != null ? a.then : a.opening;
			}
		}
		BlockState s = level.getBlockState(any);
		return s.is(ModBlocks.DOOR_PANEL) && s.getValue(DoorPanelBlock.OPEN);
	}

	/** Open it if it's shut, shut it if it's open. Null if it's going, or why not. */
	public static String toggle(ServerLevel level, BlockPos any) {
		return set(level, any, !isOpen(level, any));
	}

	/** Open (or shut) the whole door the panel at any is part of. Null if it's going (or already there), or why not. */
	public static String set(ServerLevel level, BlockPos any, boolean open) {
		for (Anim a : RUNNING) {
			if (a.blocks.contains(any)) {
				a.then = open == a.opening ? null : open;
				return null;
			}
		}
		List<BlockPos> blocks = group(level, any);
		if (blocks == null) {
			return "That door's too big (" + MAX_PANELS + " panels at most).";
		}
		if (blocks.isEmpty()) {
			return "That door's gone.";
		}
		boolean already = true;
		for (BlockPos p : blocks) {
			if (level.getBlockState(p).getValue(DoorPanelBlock.OPEN) != open) {
				already = false;
			}
		}
		if (already) {
			return null;
		}
		if (!open && blocked(level, blocks)) {
			return "Something's in the doorway.";
		}
		start(level, blocks, open);
		return null;
	}

	/** Is someone (or a vehicle) standing in the gap, where shutting it would trap them? */
	private static boolean blocked(ServerLevel level, List<BlockPos> blocks) {
		for (BlockPos p : blocks) {
			for (Entity e : level.getEntities((Entity) null, new AABB(p).deflate(0.05), e -> !e.isSpectator() && !(e instanceof Display))) {
				if (e instanceof LivingEntity || e instanceof dev.rubymod.entity.VehicleEntity || e instanceof dev.rubymod.entity.AircraftEntity) {
					return true;
				}
			}
		}
		return false;
	}

	private static void start(ServerLevel level, List<BlockPos> blocks, boolean open) {
		Anim a = new Anim();
		a.level = level;
		a.blocks = blocks;
		a.opening = open;
		int[] min = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE};
		int[] max = {Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
		for (BlockPos p : blocks) {
			int[] c = {p.getX(), p.getY(), p.getZ()};
			for (int i = 0; i < 3; i++) {
				min[i] = Math.min(min[i], c[i]);
				max[i] = Math.max(max[i], c[i]);
			}
		}
		int ex = max[0] - min[0] + 1;
		int ez = max[2] - min[2] + 1;
		BlockState first = level.getBlockState(blocks.get(0));
		boolean split = first.getValue(DoorPanelBlock.STYLE) == DoorPanelBlock.Style.SPLIT;
		Direction.Axis axis;
		if (isHatch(blocks)) {
			// The seam runs along its long side, so each half has the short way to go.
			axis = ex <= ez ? Direction.Axis.X : Direction.Axis.Z;
		} else {
			axis = split ? (ex >= ez ? Direction.Axis.X : Direction.Axis.Z) : Direction.Axis.Y;
		}
		int ai = axis.ordinal();
		int extent = max[ai] - min[ai] + 1;
		for (BlockPos p : blocks) {
			BlockState s = level.getBlockState(p);
			BlockState closed = s.setValue(DoorPanelBlock.OPEN, false).setValue(DoorPanelBlock.POWERED, false);
			int index = (ai == 0 ? p.getX() : ai == 1 ? p.getY() : p.getZ()) - min[ai];
			int sign = !split || index + 0.5 >= extent / 2.0 ? 1 : -1;
			int travel = !split ? extent : sign > 0 ? extent - extent / 2 : extent / 2;
			Display.BlockDisplay d = EntityTypes.BLOCK_DISPLAY.create(level, EntitySpawnReason.EVENT);
			if (d == null) {
				continue;
			}
			d.snapTo(p.getX(), p.getY(), p.getZ(), 0, 0);
			((BlockDisplayAccessor) d).rubymod$setBlockState(closed);
			((DisplayAccessor) d).rubymod$setTransformationInterpolationDuration(2);
			int sky = 0;
			int light = 0;
			for (Direction dir : Direction.values()) {
				sky = Math.max(sky, level.getBrightness(LightLayer.SKY, p.relative(dir)));
				light = Math.max(light, level.getBrightness(LightLayer.BLOCK, p.relative(dir)));
			}
			((DisplayAccessor) d).rubymod$setBrightness(new Brightness(light, sky));
			Panel panel = new Panel(p, d, axis, index, extent, sign, travel);
			pose(panel, open ? 0 : 1);
			level.addFreshEntity(d);
			a.panels.add(panel);
			if (open) {
				// Open straight away (so it's clear by the time it looks clear); the pictures slide away over the gap.
				level.setBlock(p, s.setValue(DoorPanelBlock.OPEN, true), 2 | 16);
			}
		}
		BlockPos mid = blocks.get(blocks.size() / 2);
		level.playSound(null, mid, open ? SoundEvents.PISTON_EXTEND : SoundEvents.PISTON_CONTRACT, SoundSource.BLOCKS, 1.0F, 0.5F);
		level.playSound(null, mid, open ? SoundEvents.IRON_DOOR_OPEN : SoundEvents.IRON_DOOR_CLOSE, SoundSource.BLOCKS, 1.0F, 0.7F);
		RUNNING.add(a);
	}

	/** Where a panel's picture is, t of the way open (0 shut, 1 open): slid along, and cut off where it goes into the door's edge. */
	private static void pose(Panel p, float t) {
		float lo = p.index() + p.sign() * p.travel() * t;
		float hi = lo + 1;
		float clo = Math.max(0, Math.min(p.extent(), lo));
		float chi = Math.max(0, Math.min(p.extent(), hi));
		float shift = clo - p.index();
		float size = Math.max(0.001F, chi - clo);
		Vector3f off = new Vector3f();
		Vector3f scale = new Vector3f(1, 1, 1);
		switch (p.axis()) {
			case X -> {
				off.x = shift;
				scale.x = size;
			}
			case Y -> {
				off.y = shift;
				scale.y = size;
			}
			case Z -> {
				off.z = shift;
				scale.z = size;
			}
		}
		((DisplayAccessor) p.show()).rubymod$setTransformation(new Transformation(off, new Quaternionf(), scale, new Quaternionf()));
		((DisplayAccessor) p.show()).rubymod$setTransformationInterpolationDelay(0);
	}

	public static void tick() {
		List<Anim> again = new ArrayList<>();
		for (Iterator<Anim> it = RUNNING.iterator(); it.hasNext();) {
			Anim a = it.next();
			a.age++;
			float t = Math.min(1, a.age / (float) TICKS);
			float eased = t * t * (3 - 2 * t);
			if (a.age % 2 == 0 && a.age < TICKS) {
				for (Panel p : a.panels) {
					pose(p, a.opening ? eased : 1 - eased);
				}
			}
			if (a.age >= TICKS + 2) {
				finish(a);
				it.remove();
				if (a.then != null) {
					again.add(a);
				}
			}
		}
		for (Anim a : again) {
			String why = set(a.level, a.blocks.get(0), a.then);
			if (why != null) {
				tell(a.level, a.blocks.get(0), why);
			}
		}
	}

	private static void finish(Anim a) {
		boolean shut = !a.opening && !blocked(a.level, a.blocks);
		for (Panel p : a.panels) {
			p.show().discard();
		}
		if (!a.opening) {
			if (!shut) {
				tell(a.level, a.blocks.get(0), "Something got in the doorway: it's staying open.");
				a.then = null;
				return;
			}
			for (BlockPos p : a.blocks) {
				BlockState s = a.level.getBlockState(p);
				if (s.is(ModBlocks.DOOR_PANEL)) {
					a.level.setBlock(p, s.setValue(DoorPanelBlock.OPEN, false), 2 | 16);
				}
			}
		}
		a.level.playSound(null, a.blocks.get(a.blocks.size() / 2), SoundEvents.IRON_TRAPDOOR_CLOSE, SoundSource.BLOCKS, 0.8F, 0.6F);
	}

	/** Tell whoever's nearby why a door won't move. */
	public static void tell(ServerLevel level, BlockPos pos, String why) {
		for (net.minecraft.server.level.ServerPlayer p : level.getEntitiesOfClass(net.minecraft.server.level.ServerPlayer.class, new AABB(pos).inflate(24))) {
			p.sendOverlayMessage(net.minecraft.network.chat.Component.literal(why).withStyle(net.minecraft.ChatFormatting.YELLOW));
		}
	}

	/** The server's stopping: every door goes straight to where it was going. */
	public static void finishAll() {
		for (Anim a : RUNNING) {
			finish(a);
		}
		RUNNING.clear();
	}
}
