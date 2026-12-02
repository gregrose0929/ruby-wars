package dev.rubymod.item;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import dev.rubymod.block.LiftPlatformBlock;
import dev.rubymod.block.RedstoneReceiverBlock;
import dev.rubymod.game.Doors;
import dev.rubymod.game.Lifts;
import dev.rubymod.game.Rules;
import dev.rubymod.registry.ModBlocks;
import dev.rubymod.registry.ModComponents;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Remote Control: four buttons, each working up to four things (Hangar Doors, Roof Hatches, Lifts, Redstone Receivers).
 * Right-click presses the button it's on; crouch + right-click the air goes to the next button; crouch + right-click a
 * door, lift or receiver links it to that button (or unlinks it). One button can open the hatch and send the lift up.
 */
public class RemoteControlItem extends Item {
	public static final int BUTTONS = 4;
	public static final int PER_BUTTON = 4;
	/** How far away it reaches. */
	public static final int RANGE = 160;

	/** One thing a button works. */
	public record Link(int button, String dim, BlockPos pos, String kind, String label) {
		String save() {
			return button + "|" + dim + "|" + pos.getX() + "|" + pos.getY() + "|" + pos.getZ() + "|" + kind + "|" + label;
		}

		static Link load(String s) {
			String[] p = s.split("\\|", 7);
			if (p.length < 7) {
				return null;
			}
			try {
				return new Link(Integer.parseInt(p[0]), p[1], new BlockPos(Integer.parseInt(p[2]), Integer.parseInt(p[3]), Integer.parseInt(p[4])), p[5], p[6]);
			} catch (NumberFormatException e) {
				return null;
			}
		}
	}

	public RemoteControlItem(Properties properties) {
		super(properties);
	}

	public static int button(ItemStack stack) {
		return Math.floorMod(stack.getOrDefault(ModComponents.REMOTE_BUTTON, 0), BUTTONS);
	}

	public static List<Link> links(ItemStack stack) {
		List<Link> out = new ArrayList<>();
		for (String s : stack.getOrDefault(ModComponents.REMOTE_LINKS, List.<String>of())) {
			Link l = Link.load(s);
			if (l != null) {
				out.add(l);
			}
		}
		return out;
	}

	private static void save(ItemStack stack, List<Link> links) {
		List<String> out = new ArrayList<>();
		for (Link l : links) {
			out.add(l.save());
		}
		stack.set(ModComponents.REMOTE_LINKS, out);
	}

	private static List<Link> on(ItemStack stack, int button) {
		List<Link> out = new ArrayList<>();
		for (Link l : links(stack)) {
			if (l.button() == button) {
				out.add(l);
			}
		}
		return out;
	}

	private static String describe(ItemStack stack, int button) {
		List<Link> here = on(stack, button);
		if (here.isEmpty()) {
			return "nothing yet";
		}
		StringBuilder b = new StringBuilder();
		for (Link l : here) {
			b.append(b.isEmpty() ? "" : ", ").append(l.label());
		}
		return b.toString();
	}

	@Override
	public InteractionResult use(Level level, Player player, InteractionHand hand) {
		ItemStack stack = player.getItemInHand(hand);
		if (!(player instanceof ServerPlayer sp) || !(level instanceof ServerLevel server)) {
			return InteractionResult.SUCCESS;
		}
		if (player.isShiftKeyDown()) {
			int next = (button(stack) + 1) % BUTTONS;
			stack.set(ModComponents.REMOTE_BUTTON, next);
			sp.sendOverlayMessage(Component.literal("Remote: button " + (next + 1) + " (" + describe(stack, next) + ")").withStyle(ChatFormatting.AQUA));
			level.playSound(null, player.blockPosition(), SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.PLAYERS, 0.4F, 1.8F);
			return InteractionResult.SUCCESS;
		}
		press(server, sp, stack);
		return InteractionResult.SUCCESS;
	}

	@Override
	public InteractionResult useOn(UseOnContext context) {
		Player player = context.getPlayer();
		if (player == null) {
			return InteractionResult.PASS;
		}
		if (!player.isShiftKeyDown()) {
			return use(context.getLevel(), player, context.getHand());
		}
		Level level = context.getLevel();
		BlockPos pos = context.getClickedPos();
		BlockState state = level.getBlockState(pos);
		String kind = state.is(ModBlocks.DOOR_PANEL) ? "door" : state.is(ModBlocks.LIFT_PLATFORM) ? "lift" : state.is(ModBlocks.REDSTONE_RECEIVER) ? "receiver" : null;
		if (kind == null) {
			return use(level, player, context.getHand());
		}
		if (!(player instanceof ServerPlayer sp) || !(level instanceof ServerLevel server)) {
			return InteractionResult.SUCCESS;
		}
		if (!Rules.canInteract(player, level, pos, state)) {
			sp.sendOverlayMessage(Component.literal("That's not yours to link.").withStyle(ChatFormatting.RED));
			return InteractionResult.SUCCESS;
		}
		ItemStack stack = context.getItemInHand();
		int button = button(stack);
		String dim = Rules.dim(level);
		BlockPos at = pos;
		String label;
		if (kind.equals("door")) {
			List<BlockPos> door = Doors.group(server, pos);
			label = door == null ? "Door" : Doors.name(door);
		} else if (kind.equals("lift")) {
			at = Lifts.home(state, pos);
			label = "Lift";
		} else {
			label = "Receiver";
		}
		List<Link> all = links(stack);
		// Already on this button (any block of the same door or lift counts): unlink it.
		for (Link l : all) {
			if (l.button() == button && l.dim().equals(dim) && same(server, l, kind, at)) {
				all.remove(l);
				save(stack, all);
				sp.sendOverlayMessage(Component.literal("Remote button " + (button + 1) + ": unlinked the " + l.label() + ".").withStyle(ChatFormatting.GRAY));
				return InteractionResult.SUCCESS;
			}
		}
		if (on(stack, button).size() >= PER_BUTTON) {
			sp.sendOverlayMessage(Component.literal("Button " + (button + 1) + " already works " + PER_BUTTON + " things (crouch + right-click one to unlink it).")
					.withStyle(ChatFormatting.YELLOW));
			return InteractionResult.SUCCESS;
		}
		all.add(new Link(button, dim, at, kind, label));
		save(stack, all);
		level.playSound(null, pos, SoundEvents.NOTE_BLOCK_CHIME.value(), SoundSource.PLAYERS, 0.6F, 1.6F);
		sp.sendOverlayMessage(Component.literal("Remote button " + (button + 1) + " now works: " + describe(stack, button) + ".").withStyle(ChatFormatting.GREEN));
		return InteractionResult.SUCCESS;
	}

	/** Is this link the same door, lift or receiver as the one at pos? */
	private static boolean same(ServerLevel level, Link l, String kind, BlockPos pos) {
		if (!l.kind().equals(kind)) {
			return false;
		}
		if (l.pos().equals(pos)) {
			return true;
		}
		if (kind.equals("door")) {
			List<BlockPos> door = Doors.group(level, pos);
			return door != null && door.contains(l.pos());
		}
		if (kind.equals("lift")) {
			BlockPos now = Lifts.find(level, pos);
			List<BlockPos> lift = now == null ? null : Lifts.group(level, now);
			BlockPos other = Lifts.find(level, l.pos());
			return lift != null && other != null && lift.contains(other);
		}
		return false;
	}

	/** Press the button it's on: everything linked to it opens or shuts, goes up or down, switches on or off. */
	private static void press(ServerLevel level, ServerPlayer player, ItemStack stack) {
		int button = button(stack);
		List<Link> here = on(stack, button);
		level.playSound(null, player.blockPosition(), SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.PLAYERS, 0.5F, 1.4F);
		if (here.isEmpty()) {
			player.sendOverlayMessage(Component.literal("Button " + (button + 1) + " isn't linked to anything. Crouch + right-click a Door Panel, "
					+ "Lift Platform or Redstone Receiver to link it.").withStyle(ChatFormatting.YELLOW));
			return;
		}
		player.getCooldowns().addCooldown(stack, 10);
		StringBuilder said = new StringBuilder();
		for (Link l : here) {
			String what = work(level, player, l);
			said.append(said.isEmpty() ? "" : "; ").append(l.label()).append(": ").append(what);
		}
		player.sendOverlayMessage(Component.literal("Button " + (button + 1) + " - " + said).withStyle(ChatFormatting.AQUA));
	}

	private static String work(ServerLevel level, ServerPlayer player, Link l) {
		if (!l.dim().equals(Rules.dim(level))) {
			return "it's in another world";
		}
		if (!l.pos().closerToCenterThan(player.position(), RANGE)) {
			return "too far away";
		}
		if (!level.isLoaded(l.pos())) {
			return "too far away";
		}
		switch (l.kind()) {
			case "door" -> {
				BlockState s = level.getBlockState(l.pos());
				if (!s.is(ModBlocks.DOOR_PANEL)) {
					return "it's gone";
				}
				if (!Rules.canInteract(player, level, l.pos(), s)) {
					return "locked";
				}
				boolean open = !Doors.isOpen(level, l.pos());
				String why = Doors.set(level, l.pos(), open);
				return why != null ? why : open ? "opening" : "shutting";
			}
			case "lift" -> {
				BlockPos now = Lifts.find(level, l.pos());
				if (now == null) {
					return Lifts.moving(l.pos()) ? "still moving" : "it's gone";
				}
				BlockState s = level.getBlockState(now);
				if (!Rules.canInteract(player, level, now, s)) {
					return "locked";
				}
				if (dev.rubymod.game.Movers.busyAt(now)) {
					return "still moving";
				}
				boolean up = !s.getValue(LiftPlatformBlock.RAISED);
				String why = Lifts.toggle(level, now);
				return why != null ? why : up ? "going up" : "going down";
			}
			default -> {
				BlockState s = level.getBlockState(l.pos());
				if (!s.is(ModBlocks.REDSTONE_RECEIVER)) {
					return "it's gone";
				}
				if (!Rules.canInteract(player, level, l.pos(), s)) {
					return "locked";
				}
				return RedstoneReceiverBlock.toggle(level, l.pos()) ? "on" : "off";
			}
		}
	}

	@Override
	@SuppressWarnings("deprecation")
	public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display, Consumer<Component> builder, TooltipFlag flag) {
		int now = button(stack);
		for (int b = 0; b < BUTTONS; b++) {
			builder.accept(Component.literal((b == now ? "> " : "  ") + "Button " + (b + 1) + ": " + describe(stack, b))
					.withStyle(b == now ? ChatFormatting.AQUA : ChatFormatting.GRAY));
		}
		builder.accept(Component.literal("Right-click: press   Crouch + right-click: next button").withStyle(ChatFormatting.DARK_GRAY));
		builder.accept(Component.literal("Crouch + right-click a Door Panel, Lift Platform or Receiver: link it").withStyle(ChatFormatting.DARK_GRAY));
	}
}
