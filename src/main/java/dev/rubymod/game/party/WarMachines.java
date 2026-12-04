package dev.rubymod.game.party;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import dev.rubymod.entity.WarMachineEntity;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * War Machines: everyone builds their own war machine on a plot (creative mode, four minutes), round a Helm where
 * they'll sit. Blast Furnaces are engines, Dispensers cannons, Droppers rocket pods, and the rest is up to you: armor
 * it with obsidian and iron (tough, but heavy and slow), or keep it light and fast. Then every machine comes to life on
 * the battlefield, and it's a free for all: hits knock blocks off, and the last machine still running wins. Played on
 * your own (or with bots on), bot machines join the fight.
 */
public class WarMachines extends PartyGame {
	private static final int PLOTS = 8;
	private static final int SPACING = 22;
	private static final int HALF = WarMachineEntity.MAX_RADIUS;
	/** How far back from the middle the row of plots is (the battlefield is the middle). */
	private static final int PLOT_Z = -84;
	private static final int BUILD_TICKS = 4 * 60 * 20;
	private static final int FIGHT_TICKS = 5 * 60 * 20;
	private static final int FIELD = 58;

	private boolean fighting;
	private int fightStartedAt;
	private final List<UUID> plotOwners = new ArrayList<>();
	/** Each player's machine. */
	private final Map<UUID, UUID> machines = new HashMap<>();
	/** The bot machines, and their names. */
	private final Map<UUID, String> bots = new LinkedHashMap<>();
	private final Map<UUID, Integer> boardIn = new HashMap<>();
	private int startedWith;

	public WarMachines() {
		super("machines", "War Machines", "Build your own war machine in 4 minutes, then battle! Last machine running wins.", "minecraft:dispenser",
				1, true, false, false);
	}

	@Override
	protected BlockPos center() {
		return new BlockPos(-135000, GROUND + 1, 0);
	}

	@Override
	protected int reach() {
		return 110;
	}

	private int plotX(int i) {
		return -((PLOTS - 1) * SPACING) / 2 + i * SPACING;
	}

	/** The Helm of this plot (where its builder will sit). */
	private BlockPos helm(int plot) {
		BlockPos c = center();
		return new BlockPos(c.getX() + plotX(plot), GROUND + 1, c.getZ() + PLOT_Z);
	}

	// ----- The arena -----

	@Override
	protected void build(ServerLevel level) {
		flatArena(level, 96, 100, 20, Blocks.GRASS_BLOCK.defaultBlockState(), true);
		later(() -> {
			BlockState border = Blocks.POLISHED_ANDESITE.defaultBlockState();
			BlockState floor = Blocks.SMOOTH_STONE.defaultBlockState();
			BlockState arrow = BuiltInRegistries.BLOCK.getValue(net.minecraft.resources.Identifier.withDefaultNamespace("red_concrete")).defaultBlockState();
			for (int i = 0; i < PLOTS; i++) {
				int x = plotX(i);
				box(level, x - HALF - 1, 0, PLOT_Z - HALF - 1, x + HALF + 1, 0, PLOT_Z + HALF + 1, border);
				box(level, x - HALF, 0, PLOT_Z - HALF, x + HALF, 0, PLOT_Z + HALF, floor);
				// An arrow on the floor pointing to the front.
				box(level, x, 0, PLOT_Z + 1, x, 0, PLOT_Z + HALF, arrow);
				set(level, x - 1, 0, PLOT_Z + HALF - 1, arrow);
				set(level, x + 1, 0, PLOT_Z + HALF - 1, arrow);
				set(level, x, 1, PLOT_Z, Blocks.LODESTONE.defaultBlockState());
			}
			// The battlefield: low walls to hide behind, a few mounds, and ruined pillars.
			BlockState wall = Blocks.STONE_BRICKS.defaultBlockState();
			BlockState mossy = Blocks.MOSSY_COBBLESTONE.defaultBlockState();
			int[][] walls = {{-30, -20, -18, -20}, {18, 22, 30, 22}, {-8, 30, 8, 30}, {-8, -34, 8, -34}, {34, -10, 34, 6}, {-34, -4, -34, 12}};
			for (int[] w : walls) {
				box(level, w[0], 1, w[1], w[2], 2, w[3], w[0] % 2 == 0 ? wall : mossy);
			}
			for (int[] m : new int[][] {{0, 0, 7}, {-24, 16, 5}, {26, -18, 5}, {40, 30, 4}, {-42, -32, 4}}) {
				for (int dx = -m[2]; dx <= m[2]; dx++) {
					for (int dz = -m[2]; dz <= m[2]; dz++) {
						int h = (int) Math.round(2.5 - Math.sqrt(dx * dx + dz * dz) * 2.5 / m[2]);
						for (int y = 1; y <= h; y++) {
							set(level, m[0] + dx, y, m[1] + dz, y == h ? Blocks.GRASS_BLOCK.defaultBlockState() : Blocks.DIRT.defaultBlockState());
						}
					}
				}
			}
			for (int[] p : new int[][] {{14, -6}, {-15, 6}, {22, 40}, {-20, -44}, {46, -2}, {-48, 20}}) {
				box(level, p[0], 1, p[1], p[0], 2 + Math.floorMod(p[0], 3), p[1], Blocks.COBBLESTONE.defaultBlockState());
			}
		});
	}

	// ----- Building -----

	@Override
	protected String roundStatus() {
		if (!fighting) {
			int left = Math.max(0, BUILD_TICKS - roundTicks) / 20;
			return "Build your War Machine  •  " + left / 60 + ":" + String.format("%02d", left % 60);
		}
		return alive().size() + " machines still running";
	}

	@Override
	protected float barProgress() {
		return fighting ? 1 - (roundTicks - fightStartedAt) / (float) FIGHT_TICKS : 1 - roundTicks / (float) BUILD_TICKS;
	}

	@Override
	protected void startRound() {
		fighting = false;
		plotOwners.clear();
		machines.clear();
		bots.clear();
		boardIn.clear();
		for (ServerPlayer p : online()) {
			Part part = players.get(p.getUUID());
			if (plotOwners.size() >= PLOTS) {
				part.watching = true;
				watch(p, center().above(12));
				continue;
			}
			part.level = plotOwners.size();
			plotOwners.add(p.getUUID());
			spawn(p, part);
			dev.rubymod.game.Alerts.title(p, "BUILD YOUR WAR MACHINE", "4 minutes, then battle!", ChatFormatting.GOLD);
			p.sendSystemMessage(Component.literal("Build round the Helm (the lodestone: you sit on it). Blast Furnace = engine, Dispenser = cannon, "
					+ "Dropper = rocket pods. Everything else is armor: obsidian and iron are tough but heavy. The red arrow points to the front.")
					.withStyle(ChatFormatting.GOLD));
		}
	}

	private static ItemStack part(net.minecraft.world.item.Item item, int count, String name) {
		ItemStack s = new ItemStack(item, count);
		s.set(DataComponents.CUSTOM_NAME, Component.literal(name).withStyle(ChatFormatting.GOLD));
		return s;
	}

	@Override
	protected void spawn(ServerPlayer player, Part part) {
		if (fighting) {
			watch(player, center().above(16));
			return;
		}
		BlockPos h = helm(part.level);
		teleport(player, h.getX() + 0.5, h.getY(), h.getZ() - 2.5, 0);
		player.setGameMode(GameType.CREATIVE);
		clearPlayer(player);
		var inv = player.getInventory();
		inv.setItem(0, part(Items.BLAST_FURNACE, 16, "Engine (faster)"));
		inv.setItem(1, part(Items.DISPENSER, 16, "Cannon"));
		inv.setItem(2, part(Items.DROPPER, 16, "Rocket Pod"));
		inv.setItem(3, part(Items.OBSIDIAN, 64, "Heavy Armor (toughest, heavy)"));
		inv.setItem(4, part(Items.IRON_BLOCK, 64, "Armor (tough, heavy)"));
		inv.setItem(5, part(Items.STONE_BRICKS, 64, "Stone (middling)"));
		inv.setItem(6, part(Items.OAK_PLANKS, 64, "Wood (light)"));
		inv.setItem(7, part(Items.WOOL.pick(net.minecraft.world.item.DyeColor.RED), 64, "Wool (lightest, weak)"));
		inv.setItem(8, part(Items.GLASS, 64, "Glass (weak)"));
		player.inventoryMenu.broadcastChanges();
	}

	private boolean insidePlot(int plot, BlockPos pos) {
		BlockPos h = helm(plot);
		return Math.abs(pos.getX() - h.getX()) <= HALF && Math.abs(pos.getZ() - h.getZ()) <= HALF && pos.getY() >= GROUND + 1
				&& pos.getY() < GROUND + 1 + WarMachineEntity.MAX_HEIGHT;
	}

	private Part part(ServerPlayer player) {
		return players.get(player.getUUID());
	}

	/** Blocks only (no explosives, machines or command blocks). */
	private static boolean buildable(ItemStack stack) {
		if (stack.isEmpty()) {
			return true;
		}
		if (!(stack.getItem() instanceof BlockItem blockItem)) {
			return false;
		}
		Block block = blockItem.getBlock();
		if (!BuiltInRegistries.BLOCK.getKey(block).getNamespace().equals("minecraft")) {
			return block == dev.rubymod.registry.ModBlocks.RUBY_BLOCK || block == dev.rubymod.registry.ModBlocks.SANDBAGS
					|| block == dev.rubymod.registry.ModBlocks.CONCRETE_WALL || block == dev.rubymod.registry.ModBlocks.REINFORCED_CONCRETE;
		}
		return block != Blocks.TNT && block != Blocks.SPAWNER && block != Blocks.COMMAND_BLOCK && block != Blocks.CHAIN_COMMAND_BLOCK
				&& block != Blocks.REPEATING_COMMAND_BLOCK && block != Blocks.STRUCTURE_BLOCK && block != Blocks.JIGSAW && block != Blocks.BARRIER
				&& block != Blocks.LODESTONE;
	}

	private int blocksOn(int plot) {
		ServerLevel level = level();
		BlockPos h = helm(plot);
		int n = 0;
		for (int y = 0; y < WarMachineEntity.MAX_HEIGHT; y++) {
			for (int dx = -HALF; dx <= HALF; dx++) {
				for (int dz = -HALF; dz <= HALF; dz++) {
					if (!level.getBlockState(h.offset(dx, y, dz)).isAir()) {
						n++;
					}
				}
			}
		}
		return n;
	}

	@Override
	public boolean allowsItemUse(ServerPlayer player, ItemStack stack) {
		if (phase != Phase.PLAYING || part(player) == null) {
			return true;
		}
		return !fighting && buildable(stack);
	}

	@Override
	public boolean allowsGuns(ServerPlayer player) {
		return false;
	}

	@Override
	public boolean onUseBlock(ServerPlayer player, BlockPos pos, ItemStack held, BlockPos placeAt) {
		Part part = part(player);
		if (phase != Phase.PLAYING || part == null) {
			return false;
		}
		if (fighting || part.watching || !buildable(held)) {
			return true;
		}
		if (held.isEmpty()) {
			return false;
		}
		if (!insidePlot(part.level, placeAt)) {
			player.sendOverlayMessage(Component.literal("Build on your own plot (up to " + WarMachineEntity.MAX_HEIGHT + " blocks high).").withStyle(ChatFormatting.RED));
			return true;
		}
		if (blocksOn(part.level) >= WarMachineEntity.MAX_BLOCKS) {
			player.sendOverlayMessage(Component.literal("That's the most a War Machine can have (" + WarMachineEntity.MAX_BLOCKS + " blocks).")
					.withStyle(ChatFormatting.RED));
			return true;
		}
		return false;
	}

	@Override
	public boolean allowsBreak(ServerPlayer player, BlockPos pos) {
		Part part = part(player);
		return part != null && phase == Phase.PLAYING && !fighting && !part.watching && insidePlot(part.level, pos)
				&& !level().getBlockState(pos).is(Blocks.LODESTONE);
	}

	@Override
	public Boolean canHurt(Player attacker, Player victim) {
		if (!contains(attacker) && !contains(victim)) {
			return null;
		}
		return fighting && phase == Phase.PLAYING ? Boolean.TRUE : Boolean.FALSE;
	}

	// ----- The battle -----

	@Override
	protected void tickRound() {
		if (!fighting) {
			if (roundTicks % 10 == 0) {
				for (ServerPlayer p : online()) {
					Part part = part(p);
					if (part.watching) {
						continue;
					}
					BlockPos h = helm(part.level);
					if (Math.abs(p.getX() - h.getX() - 0.5) > HALF + 3 || Math.abs(p.getZ() - h.getZ() - 0.5) > HALF + 3 || p.getY() > GROUND + 14) {
						teleport(p, h.getX() + 0.5, h.getY(), h.getZ() - 2.5, p.getYRot());
						p.sendOverlayMessage(Component.literal("Stay by your own plot!").withStyle(ChatFormatting.RED));
					}
				}
			}
			int left = BUILD_TICKS - roundTicks;
			if (left == 60 * 20 || left == 10 * 20) {
				titleAll(left / 20 + " SECONDS LEFT", "Finish your War Machine!", ChatFormatting.YELLOW);
			}
			if (left <= 0) {
				startFight();
			}
			return;
		}
		ServerLevel level = level();
		for (ServerPlayer p : online()) {
			UUID id = machines.get(p.getUUID());
			Entity m = id == null ? null : level.getEntity(id);
			Integer wait = boardIn.get(p.getUUID());
			if (wait != null) {
				if (wait > 0) {
					boardIn.put(p.getUUID(), wait - 1);
					continue;
				}
				boardIn.remove(p.getUUID());
			}
			if (m instanceof WarMachineEntity machine && machine.isAlive()) {
				if (p.getVehicle() != machine && !p.isSpectator()) {
					p.startRiding(machine, true, true);
				}
				// Sitting in a War Machine keeps you safe: it's the machine that takes the hits.
				p.addEffect(new MobEffectInstance(MobEffects.RESISTANCE, 40, 4, false, false));
				p.addEffect(new MobEffectInstance(MobEffects.FIRE_RESISTANCE, 40, 0, false, false));
			}
		}
		List<WarMachineEntity> left = alive();
		if (startedWith >= 2 && left.size() <= 1) {
			finish(left.isEmpty() ? null : left.get(0), "the last machine running");
			return;
		}
		int elapsed = roundTicks - fightStartedAt;
		if (elapsed == FIGHT_TICKS - 30 * 20) {
			titleAll("30 SECONDS LEFT", "Most of its machine left wins", ChatFormatting.YELLOW);
		}
		if (elapsed >= FIGHT_TICKS) {
			WarMachineEntity best = null;
			for (WarMachineEntity m : left) {
				if (best == null || m.getHealth() / m.getMaxHealth() > best.getHealth() / best.getMaxHealth()) {
					best = m;
				}
			}
			finish(best, "the most machine left at the end");
		}
	}

	/** The machines still in the fight. */
	private List<WarMachineEntity> alive() {
		List<WarMachineEntity> out = new ArrayList<>();
		ServerLevel level = level();
		for (UUID id : machines.values()) {
			if (level.getEntity(id) instanceof WarMachineEntity m && m.isAlive()) {
				out.add(m);
			}
		}
		for (UUID id : bots.keySet()) {
			if (level.getEntity(id) instanceof WarMachineEntity m && m.isAlive()) {
				out.add(m);
			}
		}
		return out;
	}

	/** Where machine {@code i} of {@code n} starts: round a ring, facing the middle. Returns {x, z, yaw}. */
	private double[] ringSpot(int i, int n) {
		BlockPos c = center();
		double a = Math.PI * 2 * i / n + 0.4;
		double x = c.getX() + 0.5 + Math.sin(a) * 44;
		double z = c.getZ() + 0.5 + Math.cos(a) * 44;
		float yaw = (float) Math.toDegrees(Math.atan2(-(c.getX() + 0.5 - x), c.getZ() + 0.5 - z));
		return new double[] {x, z, yaw};
	}

	private void startFight() {
		ServerLevel level = level();
		fighting = true;
		fightStartedAt = roundTicks;
		List<Object[]> toPlace = new ArrayList<>();
		for (int plot = 0; plot < plotOwners.size(); plot++) {
			UUID owner = plotOwners.get(plot);
			ServerPlayer p = PartyGames.player(server, owner);
			if (p == null) {
				continue;
			}
			WarMachineEntity m = WarMachineEntity.fromWorld(level, helm(plot), GROUND + 1);
			m.setOwnerName(p.getGameProfile().name());
			toPlace.add(new Object[] {m, p});
		}
		int humans = toPlace.size();
		int botCount = useBots() ? Math.max(botsOn ? 4 - humans : 0, 2 - humans) : 0;
		String[] names = {"Bolt Bot", "Turtle Bot", "Rumble Bot", "Zippy Bot"};
		for (int b = 0; b < botCount; b++) {
			WarMachineEntity m = botMachine(level, b % 2 == 0);
			m.setOwnerName(names[b % names.length]);
			m.bot = true;
			toPlace.add(new Object[] {m, null});
		}
		startedWith = toPlace.size();
		for (int i = 0; i < toPlace.size(); i++) {
			WarMachineEntity m = (WarMachineEntity) toPlace.get(i)[0];
			ServerPlayer p = (ServerPlayer) toPlace.get(i)[1];
			double[] spot = ringSpot(i, toPlace.size());
			double y = dev.rubymod.game.Hub.safeY(level, spot[0], center().getY(), spot[1]);
			m.snapTo(spot[0], y, spot[1], (float) spot[2], 0);
			m.yBodyRot = (float) spot[2];
			m.yHeadRot = (float) spot[2];
			m.shield(60);
			m.addTag(tag());
			level.addFreshEntity(m);
			spawned.add(m.getUUID());
			if (p != null) {
				machines.put(p.getUUID(), m.getUUID());
				ready(p);
				clearPlayer(p);
				p.addEffect(new MobEffectInstance(MobEffects.NIGHT_VISION, -1, 0, false, false));
				teleport(p, spot[0], y + m.getBbHeight() + 0.5, spot[1], (float) spot[2]);
				boardIn.put(p.getUUID(), 10);
				dev.rubymod.game.Alerts.title(p, "BATTLE!", "W/S drive, A/D turn, left-click fires", ChatFormatting.RED);
				p.sendSystemMessage(Component.literal("Your War Machine: " + m.blockCount() + " blocks, " + m.engines() + " engines, " + m.guns()
						+ " guns. Every gun fires where you look. Hits knock blocks off: lose the Helm and you're out!").withStyle(ChatFormatting.GOLD));
			} else {
				bots.put(m.getUUID(), m.ownerName());
			}
		}
		if (startedWith < 2) {
			titleAll("NOBODY TO FIGHT", "Drive about, or switch bots on in the game picker", ChatFormatting.GRAY);
		}
	}

	/** A ready-made bot machine: a tough slow one (iron, one engine, three cannons) or a quick light one. */
	private static WarMachineEntity botMachine(ServerLevel level, boolean tough) {
		List<int[]> where = new ArrayList<>();
		List<BlockState> what = new ArrayList<>();
		BlockState hull = tough ? Blocks.IRON_BLOCK.defaultBlockState() : Blocks.OAK_PLANKS.defaultBlockState();
		BlockState side = tough ? Blocks.STONE_BRICKS.defaultBlockState() : Blocks.SPRUCE_PLANKS.defaultBlockState();
		int half = tough ? 2 : 1;
		int length = tough ? 3 : 2;
		for (int x = -half; x <= half; x++) {
			for (int z = -length; z <= length; z++) {
				where.add(new int[] {x, 0, z});
				what.add(Math.abs(x) == half ? side : hull);
			}
		}
		where.add(new int[] {0, 1, 0});
		what.add(Blocks.LODESTONE.defaultBlockState());
		where.add(new int[] {0, 1, -length});
		what.add(Blocks.BLAST_FURNACE.defaultBlockState());
		if (!tough) {
			where.add(new int[] {1, 1, -length});
			what.add(Blocks.BLAST_FURNACE.defaultBlockState());
			where.add(new int[] {-1, 1, -length});
			what.add(Blocks.BLAST_FURNACE.defaultBlockState());
			where.add(new int[] {1, 1, length});
			what.add(Blocks.DROPPER.defaultBlockState());
			where.add(new int[] {-1, 1, length});
			what.add(Blocks.DISPENSER.defaultBlockState());
		} else {
			for (int x = -1; x <= 1; x++) {
				where.add(new int[] {x, 1, length});
				what.add(Blocks.DISPENSER.defaultBlockState());
			}
			where.add(new int[] {-2, 1, 0});
			what.add(Blocks.OBSIDIAN.defaultBlockState());
			where.add(new int[] {2, 1, 0});
			what.add(Blocks.OBSIDIAN.defaultBlockState());
		}
		return WarMachineEntity.fromBlocks(level, where, what);
	}

	@Override
	protected void onEntityDied(LivingEntity entity, DamageSource source) {
		if (!(entity instanceof WarMachineEntity m) || !fighting) {
			return;
		}
		String who = m.ownerName();
		Part killer = source.getEntity() instanceof ServerPlayer k ? players.get(k.getUUID()) : null;
		if (killer != null && !killer.name.equals(who)) {
			killer.kills++;
			killer.score++;
			tell(Component.literal(who + "'s War Machine is wrecked by " + killer.name + "!").withStyle(ChatFormatting.GOLD));
		} else {
			tell(Component.literal(who + "'s War Machine is wrecked!").withStyle(ChatFormatting.GOLD));
		}
		for (Map.Entry<UUID, UUID> e : machines.entrySet()) {
			if (e.getValue().equals(m.getUUID())) {
				ServerPlayer p = PartyGames.player(server, e.getKey());
				if (p != null) {
					dev.rubymod.game.Alerts.title(p, "WRECKED!", "Watch the rest of the battle", ChatFormatting.RED);
					p.removeEffect(MobEffects.RESISTANCE);
					watch(p, BlockPos.containing(m.getX(), m.getY() + 12, m.getZ()));
				}
			}
		}
	}

	@Override
	protected void onDowned(ServerPlayer victim, Part part, Entity killer) {
		// Out of the machine and down (it shouldn't happen: the machine keeps you safe): you watch from here.
		UUID id = machines.remove(victim.getUUID());
		if (id != null && level().getEntity(id) instanceof WarMachineEntity m) {
			m.discard();
		}
	}

	private void finish(WarMachineEntity winner, String how) {
		if (winner == null) {
			endRound("NOBODY WINS", "Every machine was wrecked!", ChatFormatting.GRAY);
			return;
		}
		UUID human = null;
		for (Map.Entry<UUID, UUID> e : machines.entrySet()) {
			if (e.getValue().equals(winner.getUUID())) {
				human = e.getKey();
			}
		}
		String name = winner.ownerName();
		endRound(name.toUpperCase() + " WINS!", name + "'s War Machine is " + how + ".", ChatFormatting.GOLD, human == null ? List.of() : one(human));
	}

	@Override
	protected void onLeft(UUID id, Part part) {
		UUID m = machines.remove(id);
		if (m != null && level().getEntity(m) instanceof WarMachineEntity machine) {
			machine.discard();
		}
		if (!fighting && activeCount() < 1) {
			endRound("EVERYONE LEFT", "", ChatFormatting.GRAY);
		}
	}
}
