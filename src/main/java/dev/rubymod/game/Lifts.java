package dev.rubymod.game;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import dev.rubymod.block.LiftPlatformBlock;
import dev.rubymod.registry.ModBlocks;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Lift Platforms: a floor of them joined together is one lift. Sent up, it rises its height (1 to 16 blocks) with whoever
 * and whatever is on it (a parked helicopter, a tank, the family); sent down, it comes back. Up through an open Roof Hatch
 * is fine; through anything else it won't go.
 */
public final class Lifts {
	private Lifts() {
	}

	public static final int MAX_BLOCKS = 256;

	/** The lift the block at any is part of (only its blocks at the same level, up or down), or null if too big. */
	public static List<BlockPos> group(ServerLevel level, BlockPos any) {
		List<BlockPos> all = Doors.connected(level, any, ModBlocks.LIFT_PLATFORM, MAX_BLOCKS);
		if (all == null) {
			return null;
		}
		boolean raised = level.getBlockState(any).getValue(LiftPlatformBlock.RAISED);
		List<BlockPos> out = new ArrayList<>();
		for (BlockPos p : all) {
			if (level.getBlockState(p).getValue(LiftPlatformBlock.RAISED) == raised) {
				out.add(p);
			}
		}
		return out;
	}

	/** Where a lift block sits when it's down. */
	public static BlockPos home(BlockState s, BlockPos pos) {
		return s.getValue(LiftPlatformBlock.RAISED) ? pos.below(s.getValue(LiftPlatformBlock.HEIGHT)) : pos;
	}

	/** The lift block that belongs at home: there (down), or up above it (raised), or null if it's moving or gone. */
	public static BlockPos find(ServerLevel level, BlockPos home) {
		BlockState s = level.getBlockState(home);
		if (s.is(ModBlocks.LIFT_PLATFORM) && !s.getValue(LiftPlatformBlock.RAISED)) {
			return home;
		}
		for (int k = 1; k <= 16; k++) {
			BlockState up = level.getBlockState(home.above(k));
			if (up.is(ModBlocks.LIFT_PLATFORM) && up.getValue(LiftPlatformBlock.RAISED) && up.getValue(LiftPlatformBlock.HEIGHT) == k) {
				return home.above(k);
			}
		}
		return null;
	}

	public static boolean moving(BlockPos home) {
		for (int k = 0; k <= 16; k++) {
			if (Movers.busyAt(home.above(k))) {
				return true;
			}
		}
		return false;
	}

	/** Send the lift up if it's down, down if it's up. Null if it's going, or why not. */
	public static String toggle(ServerLevel level, BlockPos any) {
		BlockState s = level.getBlockState(any);
		if (!s.is(ModBlocks.LIFT_PLATFORM)) {
			return "That lift's gone.";
		}
		List<BlockPos> blocks = group(level, any);
		if (blocks == null) {
			return "That lift's too big (" + MAX_BLOCKS + " platforms at most).";
		}
		boolean raised = s.getValue(LiftPlatformBlock.RAISED);
		int height = s.getValue(LiftPlatformBlock.HEIGHT);
		BlockPos key = Collections.min(blocks);
		if (raised) {
			key = key.below(height);
		}
		return Movers.slideBlocks(level, key, blocks, raised ? Direction.DOWN : Direction.UP, height,
				b -> b.setValue(LiftPlatformBlock.RAISED, !raised).setValue(LiftPlatformBlock.POWERED, false), null);
	}
}
