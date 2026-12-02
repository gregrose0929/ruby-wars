package dev.rubymod.block;

import dev.rubymod.game.Rules;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.phys.BlockHitResult;

/**
 * Redstone Receiver: a lever you work from anywhere with a Remote Control. Each press switches its redstone on or off
 * (it powers everything round it, like a lever would). Right-clicking it works too.
 */
public class RedstoneReceiverBlock extends Block {
	public static final BooleanProperty POWERED = BlockStateProperties.POWERED;

	public RedstoneReceiverBlock(Properties properties) {
		super(properties);
		registerDefaultState(stateDefinition.any().setValue(POWERED, false));
	}

	@Override
	protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
		builder.add(POWERED);
	}

	@Override
	public void setPlacedBy(Level level, BlockPos pos, BlockState state, LivingEntity by, ItemStack stack) {
		if (by instanceof ServerPlayer p) {
			p.sendSystemMessage(Component.literal("Redstone Receiver: a lever for your Remote Control. Put it beside anything redstone works "
					+ "(a Ruby Piston, a door, lamps), then crouch and right-click it with the Remote to link it.").withStyle(ChatFormatting.LIGHT_PURPLE));
		}
	}

	@Override
	protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
		if (!player.getMainHandItem().isEmpty()) {
			return InteractionResult.PASS; // (holding something: place it, or use it, as usual)
		}
		if (level.isClientSide()) {
			return InteractionResult.SUCCESS;
		}
		if (!Rules.canInteract(player, level, pos, state)) {
			return InteractionResult.PASS;
		}
		boolean on = toggle(level, pos);
		player.sendOverlayMessage(Component.literal("Receiver " + (on ? "on" : "off") + ".").withStyle(on ? ChatFormatting.RED : ChatFormatting.GRAY));
		return InteractionResult.SUCCESS;
	}

	/** Switch it; true if it's on now. */
	public static boolean toggle(Level level, BlockPos pos) {
		BlockState state = level.getBlockState(pos);
		boolean on = !state.getValue(POWERED);
		level.setBlock(pos, state.setValue(POWERED, on), 3);
		level.updateNeighborsAt(pos, state.getBlock(), null);
		for (Direction d : Direction.values()) {
			level.updateNeighborsAt(pos.relative(d), state.getBlock(), null);
		}
		level.playSound(null, pos, SoundEvents.LEVER_CLICK, SoundSource.BLOCKS, 0.6F, on ? 0.6F : 0.5F);
		return on;
	}

	@Override
	protected boolean isSignalSource(BlockState state) {
		return true;
	}

	@Override
	protected int getSignal(BlockState state, BlockGetter level, BlockPos pos, Direction direction) {
		return state.getValue(POWERED) ? 15 : 0;
	}

	@Override
	protected int getDirectSignal(BlockState state, BlockGetter level, BlockPos pos, Direction direction) {
		return state.getValue(POWERED) ? 15 : 0;
	}
}
