package dev.rubymod.block;

import java.util.ArrayList;
import java.util.List;

import dev.rubymod.game.Lifts;
import dev.rubymod.game.Movers;
import dev.rubymod.game.Rules;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.redstone.Orientation;
import net.minecraft.world.phys.BlockHitResult;

/**
 * Lift Platform: lay a floor of them (a helicopter pad in the basement, say). All the platforms touching are one lift.
 * Press a button beside it, power it, or use a Remote Control, and it rises (up to 16 blocks) with whatever's parked on
 * it; do it again and it comes back down. Right-click with an empty hand to set how high it goes.
 */
public class LiftPlatformBlock extends Block {
	public static final BooleanProperty RAISED = BooleanProperty.create("raised");
	public static final BooleanProperty POWERED = BlockStateProperties.POWERED;
	public static final IntegerProperty HEIGHT = IntegerProperty.create("height", 1, 16);

	public LiftPlatformBlock(Properties properties) {
		super(properties);
		registerDefaultState(stateDefinition.any().setValue(RAISED, false).setValue(POWERED, false).setValue(HEIGHT, 5));
	}

	@Override
	protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
		builder.add(RAISED, POWERED, HEIGHT);
	}

	@Override
	public void setPlacedBy(Level level, BlockPos pos, BlockState state, LivingEntity by, ItemStack stack) {
		// A new platform next to a lift joins it (same height, same up or down).
		for (Direction d : Direction.values()) {
			BlockState n = level.getBlockState(pos.relative(d));
			if (n.is(this)) {
				level.setBlock(pos, state.setValue(HEIGHT, n.getValue(HEIGHT)).setValue(RAISED, n.getValue(RAISED)), 2);
				return;
			}
		}
		if (by instanceof ServerPlayer p) {
			p.sendSystemMessage(Component.literal("Lift Platform: lay a floor of them; all the platforms touching are one lift. Press a button beside it, "
					+ "power it, or use a Remote Control to send it up (with whatever's parked on it) and back down. It can rise through an open Roof Hatch. "
					+ "Right-click with an empty hand to set how high it goes.").withStyle(ChatFormatting.LIGHT_PURPLE));
		}
	}

	/** Empty hand: how high it goes (1 to 16; crouch to go lower), and a sparkle where it'll stop. */
	@Override
	protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
		if (!player.getMainHandItem().isEmpty()) {
			return InteractionResult.PASS; // (holding something: place it, or use it, as usual)
		}
		if (level.isClientSide()) {
			return InteractionResult.SUCCESS;
		}
		if (!(player instanceof ServerPlayer sp) || !Rules.canInteract(player, level, pos, state)) {
			return InteractionResult.PASS;
		}
		ServerLevel server = (ServerLevel) level;
		if (state.getValue(RAISED)) {
			sp.sendOverlayMessage(Component.literal("Send it down first to change how high it goes.").withStyle(ChatFormatting.YELLOW));
			return InteractionResult.SUCCESS;
		}
		List<BlockPos> lift = Lifts.group(server, pos);
		if (lift == null) {
			sp.sendOverlayMessage(Component.literal("That lift's too big (" + Lifts.MAX_BLOCKS + " platforms at most).").withStyle(ChatFormatting.YELLOW));
			return InteractionResult.SUCCESS;
		}
		if (Movers.busyAt(pos)) {
			return InteractionResult.SUCCESS;
		}
		int h = Math.floorMod(state.getValue(HEIGHT) - 1 + (player.isShiftKeyDown() ? -1 : 1), 16) + 1;
		List<BlockPos> top = new ArrayList<>();
		for (BlockPos p : lift) {
			level.setBlock(p, level.getBlockState(p).setValue(HEIGHT, h), 2 | 16);
			top.add(p.above(h));
		}
		Movers.outline(server, sp, top, 0xFFAA00);
		sp.sendOverlayMessage(Component.literal("Lift (" + lift.size() + (lift.size() == 1 ? " platform" : " platforms") + "): goes up " + h
				+ (h == 1 ? " block" : " blocks") + " (it stops at the sparkles). Crouch to go lower.").withStyle(ChatFormatting.GOLD));
		return InteractionResult.SUCCESS;
	}

	/** Each time it's powered (a button press, a lever switched on) it goes: up if it's down, down if it's up. */
	@Override
	protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block block, Orientation orientation, boolean movedByPiston) {
		if (!(level instanceof ServerLevel server)) {
			return;
		}
		boolean powered = server.hasNeighborSignal(pos);
		if (powered == state.getValue(POWERED)) {
			return;
		}
		server.setBlock(pos, state.setValue(POWERED, powered), 2 | 16);
		if (powered && !Movers.busyAt(pos)) {
			String why = Lifts.toggle(server, pos);
			if (why != null) {
				dev.rubymod.game.Doors.tell(server, pos, "Lift: " + why);
			}
		}
	}
}
