package dev.rubymod.block;

import java.util.List;

import dev.rubymod.game.Doors;
import dev.rubymod.game.Movers;
import dev.rubymod.game.Rules;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.redstone.Orientation;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Door Panel: build a wall of them for a hangar door, or a floor (a roof) of them for a hatch. All the panels joined
 * together are one door. Power any panel (a lever, a button, a Redstone Receiver) and the whole door opens; power off and
 * it shuts. A Remote Control opens and shuts it too. Right-click a shut door with an empty hand to change how it opens.
 */
public class DoorPanelBlock extends Block {
	public enum Style implements StringRepresentable {
		SPLIT("split"), SLIDE("slide");

		private final String name;

		Style(String name) {
			this.name = name;
		}

		@Override
		public String getSerializedName() {
			return name;
		}
	}

	public static final BooleanProperty OPEN = BlockStateProperties.OPEN;
	public static final BooleanProperty POWERED = BlockStateProperties.POWERED;
	public static final EnumProperty<Style> STYLE = EnumProperty.create("style", Style.class);

	public DoorPanelBlock(Properties properties) {
		super(properties);
		registerDefaultState(stateDefinition.any().setValue(OPEN, false).setValue(POWERED, false).setValue(STYLE, Style.SPLIT));
	}

	@Override
	protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
		builder.add(OPEN, POWERED, STYLE);
	}

	@Override
	protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
		return state.getValue(OPEN) ? Shapes.empty() : Shapes.block();
	}

	@Override
	protected VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
		return state.getValue(OPEN) ? Shapes.empty() : Shapes.block();
	}

	/** A lever or button on a panel stays put while the door's open. */
	@Override
	protected VoxelShape getBlockSupportShape(BlockState state, BlockGetter level, BlockPos pos) {
		return Shapes.block();
	}

	@Override
	protected RenderShape getRenderShape(BlockState state) {
		return state.getValue(OPEN) ? RenderShape.INVISIBLE : RenderShape.MODEL;
	}

	@Override
	public void setPlacedBy(Level level, BlockPos pos, BlockState state, LivingEntity by, ItemStack stack) {
		// A new panel next to a door takes on that door's way of opening.
		for (net.minecraft.core.Direction d : net.minecraft.core.Direction.values()) {
			BlockState n = level.getBlockState(pos.relative(d));
			if (n.is(this)) {
				level.setBlock(pos, state.setValue(STYLE, n.getValue(STYLE)), 2);
				break;
			}
		}
		if (by instanceof ServerPlayer p && level instanceof ServerLevel server) {
			List<BlockPos> door = Doors.group(server, pos);
			if (door != null && door.size() == 1) {
				p.sendSystemMessage(Component.literal("Door Panel: build a wall of them for a hangar door, or lay them flat in a roof for a hatch. "
						+ "All the panels touching are one door. Power any panel (lever, button, Redstone Receiver) to open it, or use a Remote Control. "
						+ "Right-click with an empty hand to change how it opens.").withStyle(ChatFormatting.LIGHT_PURPLE));
			}
		}
	}

	/** Empty hand on a shut door: switch how it opens (and see the whole door). */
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
		List<BlockPos> door = Doors.group(server, pos);
		if (door == null) {
			sp.sendOverlayMessage(Component.literal("That door's too big (" + Doors.MAX_PANELS + " panels at most).").withStyle(ChatFormatting.YELLOW));
			return InteractionResult.SUCCESS;
		}
		if (Doors.busy(pos)) {
			return InteractionResult.SUCCESS;
		}
		Style next = state.getValue(STYLE) == Style.SPLIT ? Style.SLIDE : Style.SPLIT;
		for (BlockPos p : door) {
			BlockState s = level.getBlockState(p);
			level.setBlock(p, s.setValue(STYLE, next), 2 | 16);
		}
		Movers.outline(server, sp, door, 0x55FFFF);
		sp.sendOverlayMessage(Component.literal(Doors.name(door) + " (" + door.size() + (door.size() == 1 ? " panel" : " panels") + "): "
				+ Doors.how(door, next) + ".").withStyle(ChatFormatting.AQUA));
		return InteractionResult.SUCCESS;
	}

	/** Power on: the whole door opens. Power off (and no other panel powered): it shuts. */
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
		if (!powered) {
			List<BlockPos> door = Doors.group(server, pos);
			if (door != null) {
				for (BlockPos p : door) {
					if (server.hasNeighborSignal(p)) {
						return; // still powered somewhere else
					}
				}
			}
		}
		String why = Doors.set(server, pos, powered);
		if (why != null) {
			Doors.tell(server, pos, why);
		}
	}
}
