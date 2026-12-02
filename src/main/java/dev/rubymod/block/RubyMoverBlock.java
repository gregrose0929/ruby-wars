package dev.rubymod.block;

import dev.rubymod.game.Movers;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.redstone.Orientation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.BlockHitResult;

/**
 * The Ruby Bearing and the Ruby Piston: power one (a lever, a button held, any redstone) and the blocks stuck to its
 * front move: a bearing swings them a quarter turn round its axis (a drawbridge, a roof that opens), a piston slides
 * them out (a sliding gate, a lift). Power off, and they go back. What moves: every block of the kind touching its
 * plate, joined together. Right-click with an empty hand to set it up (a piston's push, a bearing's direction; crouch:
 * a quarter or a half turn); each click sparkles what it'll move.
 */
public class RubyMoverBlock extends Block {
	public static final EnumProperty<Direction> FACING = BlockStateProperties.FACING;
	public static final BooleanProperty POWERED = BlockStateProperties.POWERED;
	/** Where its blocks are now: swung (or pushed) out, or home. */
	public static final BooleanProperty OUT = BooleanProperty.create("out");
	/** A bearing that swings the other way. */
	public static final BooleanProperty REVERSED = BooleanProperty.create("reversed");
	/** A bearing that turns half way round (not a quarter). */
	public static final BooleanProperty HALF = BooleanProperty.create("half");
	/** How far a piston pushes. */
	public static final net.minecraft.world.level.block.state.properties.IntegerProperty DISTANCE =
			net.minecraft.world.level.block.state.properties.IntegerProperty.create("distance", 1, 8);

	private final boolean bearing;

	public RubyMoverBlock(boolean bearing, Properties properties) {
		super(properties);
		this.bearing = bearing;
		registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH).setValue(POWERED, false).setValue(OUT, false).setValue(REVERSED, false)
				.setValue(HALF, false).setValue(DISTANCE, 3));
	}

	@Override
	protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
		builder.add(FACING, POWERED, OUT, REVERSED, HALF, DISTANCE);
	}

	@Override
	public BlockState getStateForPlacement(BlockPlaceContext context) {
		// Its front points out of the face you put it on (build what it moves on that side).
		return defaultBlockState().setValue(FACING, context.getClickedFace());
	}

	@Override
	public void setPlacedBy(Level level, BlockPos pos, BlockState state, net.minecraft.world.entity.LivingEntity by, net.minecraft.world.item.ItemStack stack) {
		if (by instanceof ServerPlayer p) {
			Direction f = state.getValue(FACING);
			p.sendSystemMessage(Component.literal((bearing ? "Ruby Bearing" : "Ruby Piston") + ": its plate faces " + way(f) + ". Build what it moves touching the plate, "
					+ "all from one kind of block (it takes every block of that kind joined together). Right-click it with an empty hand to see what "
					+ "it'll move and change its settings; power it with a lever or button.").withStyle(ChatFormatting.LIGHT_PURPLE));
		}
	}

	private static String way(Direction d) {
		return switch (d) {
			case UP -> "up";
			case DOWN -> "down";
			default -> d.getName();
		};
	}

	/**
	 * Settings (empty hand, while its blocks are home): a piston's push (1 to 8 blocks, round and round); a bearing's
	 * direction, or (crouching) a quarter or a half turn. Every click also sparkles what it'll move.
	 */
	@Override
	protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
		if (!player.getMainHandItem().isEmpty()) {
			return InteractionResult.PASS; // (holding something: place it, or use it, as usual)
		}
		if (level.isClientSide()) {
			return InteractionResult.SUCCESS;
		}
		if (!(player instanceof ServerPlayer sp) || !dev.rubymod.game.Rules.canInteract(player, level, pos, state)) {
			return InteractionResult.PASS;
		}
		if (state.getValue(OUT) || Movers.busy(pos)) {
			player.sendOverlayMessage(Component.literal("Change it while its blocks are home (power it off first).").withStyle(ChatFormatting.YELLOW));
			return InteractionResult.SUCCESS;
		}
		String setting;
		if (!bearing) {
			int d = state.getValue(DISTANCE) % 8 + 1;
			state = state.setValue(DISTANCE, d);
			setting = "pushes " + d + (d == 1 ? " block" : " blocks") + " " + way(state.getValue(FACING));
		} else if (player.isShiftKeyDown()) {
			state = state.setValue(HALF, !state.getValue(HALF));
			setting = "turns " + (state.getValue(HALF) ? "half way round" : "a quarter turn");
		} else {
			state = state.setValue(REVERSED, !state.getValue(REVERSED));
			setting = "swings " + (state.getValue(REVERSED) ? "the other way" : "the first way");
		}
		level.setBlock(pos, state, 3);
		String[] problem = new String[1];
		java.util.List<BlockPos> blocks = Movers.attached((ServerLevel) level, pos, state.getValue(FACING), problem);
		String what;
		if (blocks == null) {
			what = problem[0];
		} else {
			Movers.outline((ServerLevel) level, sp, blocks, 0xFF55FF);
			String name = level.getBlockState(blocks.get(0)).getBlock().getName().getString();
			what = "moves " + blocks.size() + " " + name + (blocks.size() == 1 ? "" : " blocks") + " (sparkling).";
		}
		player.sendOverlayMessage(Component.literal((bearing ? "Ruby Bearing: " : "Ruby Piston: ") + setting + "; " + what)
				.withStyle(blocks == null ? ChatFormatting.YELLOW : ChatFormatting.LIGHT_PURPLE));
		return InteractionResult.SUCCESS;
	}

	@Override
	protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block block, Orientation orientation, boolean movedByPiston) {
		if (level instanceof ServerLevel server) {
			boolean powered = server.hasNeighborSignal(pos);
			if (powered != state.getValue(POWERED)) {
				server.setBlock(pos, state.setValue(POWERED, powered), 2);
				go(server, pos, null);
			}
		}
	}

	/** Move to match the power (out when powered, home when not), unless it's already there or moving. */
	public static void go(ServerLevel level, BlockPos pos, ServerPlayer tell) {
		BlockState state = level.getBlockState(pos);
		if (!(state.getBlock() instanceof RubyMoverBlock mover) || Movers.busy(pos)) {
			return;
		}
		boolean want = state.getValue(POWERED);
		if (want == state.getValue(OUT)) {
			return;
		}
		Direction front = state.getValue(FACING);
		Runnable done = () -> {
			BlockState now = level.getBlockState(pos);
			if (now.getBlock() instanceof RubyMoverBlock) {
				level.setBlock(pos, now.setValue(OUT, want), 2);
				// The power changed while it was moving: catch up.
				go(level, pos, null);
			}
		};
		String why;
		if (mover.bearing) {
			float degrees = (state.getValue(REVERSED) ? -90 : 90) * (state.getValue(HALF) ? 2 : 1) * (want ? 1 : -1);
			why = Movers.rotate(level, pos, front, degrees, done);
		} else {
			why = Movers.slide(level, pos, front, want ? front : front.getOpposite(), state.getValue(DISTANCE), done);
		}
		if (why != null) {
			for (ServerPlayer p : level.getEntitiesOfClass(ServerPlayer.class, new net.minecraft.world.phys.AABB(pos).inflate(16))) {
				p.sendOverlayMessage(Component.literal((mover.bearing ? "Ruby Bearing: " : "Ruby Piston: ") + why).withStyle(ChatFormatting.YELLOW));
			}
		}
	}
}
