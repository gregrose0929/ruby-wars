package dev.rubymod.block;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import dev.rubymod.game.Rules;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

/**
 * The Air Pump, for underwater bases: build a sealed room underwater (doors keep the water out, so two doors make an
 * air lock), put the pump inside and right-click it: it pumps the water out of the room. If the room isn't sealed (or
 * it's very big) it says so and pumps nothing. Blow a hole in the wall and the sea comes back in; pump it out again.
 */
public class AirPumpBlock extends Block {
	/** The most water it pumps out at once (a room about 16 x 16 x 7). */
	public static final int MAX_WATER = 1800;

	public AirPumpBlock(Properties properties) {
		super(properties);
	}

	/** The connected water next to the pump, or null if there's more than {@link #MAX_WATER} of it (it's not a sealed room). */
	public static Set<BlockPos> room(Level level, BlockPos pump) {
		Set<BlockPos> seen = new HashSet<>();
		ArrayDeque<BlockPos> todo = new ArrayDeque<>();
		for (Direction d : Direction.values()) {
			BlockPos p = pump.relative(d);
			if (isWater(level, p) && seen.add(p)) {
				todo.add(p);
			}
		}
		while (!todo.isEmpty()) {
			BlockPos p = todo.poll();
			for (Direction d : Direction.values()) {
				BlockPos n = p.relative(d);
				if (!seen.contains(n) && isWater(level, n)) {
					seen.add(n);
					if (seen.size() > MAX_WATER) {
						return null;
					}
					todo.add(n);
				}
			}
		}
		return seen;
	}

	/** Water (and the plants that grow in it, which go too). */
	private static boolean isWater(Level level, BlockPos p) {
		BlockState s = level.getBlockState(p);
		return s.is(Blocks.WATER) || s.is(Blocks.BUBBLE_COLUMN) || s.is(Blocks.SEAGRASS) || s.is(Blocks.TALL_SEAGRASS) || s.is(Blocks.KELP)
				|| s.is(Blocks.KELP_PLANT);
	}

	/** Pump the room out. How many blocks of water went (0: nothing to pump; -1: the room isn't sealed). */
	public static int pump(ServerLevel level, BlockPos pump, ServerPlayer player) {
		Set<BlockPos> water = room(level, pump);
		if (water == null) {
			return -1;
		}
		// Top down, so nothing flows back in while it works.
		List<BlockPos> order = water.stream().sorted((a, b) -> Integer.compare(b.getY(), a.getY())).toList();
		int pumped = 0;
		for (BlockPos p : order) {
			if (player != null && !Rules.canBuild(player, level, p)) {
				continue;
			}
			level.setBlock(p, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
			pumped++;
		}
		for (BlockPos p : order) {
			level.updateNeighborsAt(p, Blocks.AIR);
		}
		return pumped;
	}

	@Override
	protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hitResult) {
		if (!(level instanceof ServerLevel server) || !(player instanceof ServerPlayer sp)) {
			return InteractionResult.SUCCESS;
		}
		int pumped = pump(server, pos, sp);
		if (pumped < 0) {
			sp.sendOverlayMessage(Component.literal("This room isn't sealed (or it's too big): the sea gets in. Close the gaps (doors keep water out).")
					.withStyle(ChatFormatting.YELLOW));
			server.playSound(null, pos, SoundEvents.BUBBLE_COLUMN_WHIRLPOOL_AMBIENT, SoundSource.BLOCKS, 1.0F, 0.6F);
		} else if (pumped == 0) {
			sp.sendOverlayMessage(Component.literal("No water to pump here.").withStyle(ChatFormatting.GRAY));
		} else {
			sp.sendOverlayMessage(Component.literal("Pumped out " + pumped + " blocks of water. Two doors make an air lock.").withStyle(ChatFormatting.AQUA));
			server.playSound(null, pos, SoundEvents.BUCKET_FILL, SoundSource.BLOCKS, 1.5F, 0.6F);
			server.playSound(null, pos, SoundEvents.PISTON_CONTRACT, SoundSource.BLOCKS, 1.0F, 0.7F);
			server.sendParticles(ParticleTypes.BUBBLE_POP, pos.getX() + 0.5, pos.getY() + 1.2, pos.getZ() + 0.5, 30, 0.6, 0.4, 0.6, 0.05);
		}
		return InteractionResult.SUCCESS;
	}

	/** Is this block of water touching the pump (for the self-test)? */
	public static boolean isRoomWater(Level level, BlockPos p) {
		return level.getFluidState(p).is(FluidTags.WATER);
	}
}
