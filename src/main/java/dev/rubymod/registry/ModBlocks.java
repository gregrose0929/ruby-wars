package dev.rubymod.registry;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Function;

import dev.rubymod.RubyMod;
import dev.rubymod.block.ArmoryBlock;
import dev.rubymod.block.BarbedWireBlock;
import dev.rubymod.block.BlastDoorBlock;
import dev.rubymod.block.ClaymoreBlock;
import dev.rubymod.block.DefenseBlock;
import dev.rubymod.block.LaserTripwireBlock;
import dev.rubymod.block.LandmineBlock;
import dev.rubymod.block.LauncherBlock;
import dev.rubymod.block.RubyHeartBlock;
import dev.rubymod.item.HeartItem;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.valueproviders.UniformInt;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.DoubleHighBlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DropExperienceBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.phys.shapes.Shapes;

public class ModBlocks {
	/** Every block that has an item, in creative-tab order. */
	public static final List<Block> WITH_ITEMS = new ArrayList<>();

	// --- Rubies ---
	public static final Block RUBY_BLOCK = register("ruby_block", Block::new,
			props().mapColor(MapColor.FIRE).strength(5.0F, 6.0F).requiresCorrectToolForDrops().sound(SoundType.METAL));
	public static final Block RUBY_ORE = register("ruby_ore", p -> new DropExperienceBlock(UniformInt.of(3, 7), p),
			props().mapColor(MapColor.STONE).strength(3.0F, 3.0F).requiresCorrectToolForDrops());
	public static final Block DEEPSLATE_RUBY_ORE = register("deepslate_ruby_ore", p -> new DropExperienceBlock(UniformInt.of(3, 7), p),
			props().mapColor(MapColor.DEEPSLATE).strength(4.5F, 3.0F).requiresCorrectToolForDrops().sound(SoundType.DEEPSLATE));

	// --- Base ---
	/** A Spare Heart (an admin option, see SpareHearts): somewhere to come back to after your Heart is broken. Anyone can break it. */
	public static final Block SPARE_HEART = register("spare_heart", Block::new,
			props().mapColor(MapColor.FIRE).strength(4.0F, 6.0F).sound(SoundType.AMETHYST).lightLevel(s -> 9).noOcclusion()
					.pushReaction(PushReaction.IMMOVEABLE),
			dev.rubymod.item.SpareHeartItem::new);
	public static final Block RUBY_HEART = register("ruby_heart", RubyHeartBlock::new,
			props().mapColor(MapColor.FIRE).strength(3.0F, 3_600_000.0F).sound(SoundType.AMETHYST).lightLevel(s -> 12)
					.pushReaction(PushReaction.IMMOVEABLE),
			HeartItem::new);
	public static final Block ARMORY = register("armory", ArmoryBlock::new,
			props().mapColor(MapColor.METAL).strength(3.5F, 6.0F).sound(SoundType.METAL));

	// --- Fortifications ---
	public static final Block SANDBAGS = register("sandbags", Block::new,
			props().mapColor(MapColor.SAND).strength(1.5F, 4.0F).sound(SoundType.WOOL));
	public static final Block CONCRETE_WALL = register("concrete_wall", Block::new,
			props().mapColor(MapColor.STONE).strength(4.0F, 6.0F).requiresCorrectToolForDrops().sound(SoundType.STONE));
	public static final Block REINFORCED_CONCRETE = register("reinforced_concrete", Block::new,
			props().mapColor(MapColor.STONE).strength(10.0F, 6.0F).requiresCorrectToolForDrops().sound(SoundType.STONE));
	public static final Block BLAST_DOOR = register("blast_door", BlastDoorBlock::new,
			props().mapColor(MapColor.METAL).strength(8.0F, 6.0F).requiresCorrectToolForDrops().noOcclusion().pushReaction(PushReaction.IMMOVEABLE),
			DoubleHighBlockItem::new);

	// --- Defenses ---
	public static final Block SENTRY_TURRET = register("sentry_turret",
			p -> new DefenseBlock(DefenseBlock.Kind.SENTRY_TURRET, Block.box(2, 0, 2, 14, 14, 14), p),
			props().mapColor(MapColor.METAL).strength(4.0F, 6.0F).sound(SoundType.METAL).noOcclusion());
	public static final Block MISSILE_INTERCEPTOR = register("missile_interceptor",
			p -> new DefenseBlock(DefenseBlock.Kind.INTERCEPTOR, Shapes.block(), p),
			props().mapColor(MapColor.METAL).strength(4.0F, 6.0F).sound(SoundType.METAL).noOcclusion());
	public static final Block RADAR_STATION = register("radar_station",
			p -> new DefenseBlock(DefenseBlock.Kind.RADAR, Shapes.block(), p),
			props().mapColor(MapColor.METAL).strength(3.0F, 6.0F).sound(SoundType.METAL).noOcclusion());
	public static final Block ALARM_BLOCK = register("alarm_block",
			p -> new DefenseBlock(DefenseBlock.Kind.ALARM, Shapes.block(), p),
			props().mapColor(MapColor.COLOR_RED).strength(2.0F, 6.0F).sound(SoundType.METAL).noOcclusion());
	public static final Block RUBY_BEARING = register("ruby_bearing", p -> new dev.rubymod.block.RubyMoverBlock(true, p),
			props().mapColor(MapColor.COLOR_RED).strength(3.0F, 6.0F).sound(SoundType.METAL));
	public static final Block RUBY_PISTON = register("ruby_piston", p -> new dev.rubymod.block.RubyMoverBlock(false, p),
			props().mapColor(MapColor.COLOR_RED).strength(3.0F, 6.0F).sound(SoundType.METAL));
	/** Hangar doors and roof hatches: every panel touching is one door; redstone or a Remote Control opens it. */
	public static final Block DOOR_PANEL = register("door_panel", dev.rubymod.block.DoorPanelBlock::new,
			props().mapColor(MapColor.METAL).strength(4.0F, 9.0F).sound(SoundType.METAL).isRedstoneConductor((s, l, p) -> false));
	/** A lift: every platform touching rises together, riders and all. */
	public static final Block LIFT_PLATFORM = register("lift_platform", dev.rubymod.block.LiftPlatformBlock::new,
			props().mapColor(MapColor.COLOR_YELLOW).strength(3.0F, 6.0F).sound(SoundType.METAL).isRedstoneConductor((s, l, p) -> false));
	/** A lever worked by a Remote Control. */
	public static final Block REDSTONE_RECEIVER = register("redstone_receiver", dev.rubymod.block.RedstoneReceiverBlock::new,
			props().mapColor(MapColor.COLOR_RED).strength(2.0F, 6.0F).sound(SoundType.METAL).isRedstoneConductor((s, l, p) -> false)
					.lightLevel(s -> s.getValue(dev.rubymod.block.RedstoneReceiverBlock.POWERED) ? 7 : 0));
	public static final Block KEYCARD_READER = register("keycard_reader", dev.rubymod.block.KeycardReaderBlock::new,
			props().mapColor(MapColor.COLOR_BLACK).strength(3.0F, 6.0F).sound(SoundType.METAL).lightLevel(s -> s.getValue(dev.rubymod.block.KeycardReaderBlock.POWERED) ? 9 : 0));
	public static final Block SECURITY_CAMERA = register("security_camera",
			dev.rubymod.block.SecurityCameraBlock::new,
			props().mapColor(MapColor.COLOR_BLACK).strength(2.0F, 6.0F).sound(SoundType.METAL).noOcclusion());
	public static final Block MONITOR = register("monitor",
			p -> new DefenseBlock(DefenseBlock.Kind.MONITOR, Shapes.block(), p),
			props().mapColor(MapColor.COLOR_BLACK).strength(2.0F, 6.0F).sound(SoundType.METAL).lightLevel(s -> 6));
	public static final Block LASER_TRIPWIRE = register("laser_tripwire", LaserTripwireBlock::new,
			props().mapColor(MapColor.STONE).strength(2.0F, 6.0F).sound(SoundType.METAL));
	public static final Block KEYCARD_DOOR = register("keycard_door", BlastDoorBlock::new,
			props().mapColor(MapColor.METAL).strength(6.0F, 6.0F).requiresCorrectToolForDrops().noOcclusion().pushReaction(PushReaction.IMMOVEABLE),
			DoubleHighBlockItem::new);
	/** For underwater bases: pumps the water out of a sealed room. */
	public static final Block AIR_PUMP = register("air_pump", dev.rubymod.block.AirPumpBlock::new,
			props().mapColor(MapColor.COLOR_CYAN).strength(3.0F, 6.0F).sound(SoundType.METAL));
	public static final Block SEISMIC_SENSOR = register("seismic_sensor",
			p -> new DefenseBlock(DefenseBlock.Kind.SEISMIC, Block.box(0, 0, 0, 16, 8, 16), p),
			props().mapColor(MapColor.COLOR_CYAN).strength(2.0F, 6.0F).sound(SoundType.SCULK_SENSOR).noOcclusion());
	public static final Block FLAK_CANNON = register("flak_cannon",
			p -> new DefenseBlock(DefenseBlock.Kind.FLAK, Shapes.block(), p),
			props().mapColor(MapColor.METAL).strength(4.0F, 6.0F).sound(SoundType.METAL).noOcclusion());
	public static final Block SAM_SITE = register("sam_site",
			p -> new DefenseBlock(DefenseBlock.Kind.SAM, Shapes.block(), p),
			props().mapColor(MapColor.METAL).strength(5.0F, 6.0F).sound(SoundType.METAL).noOcclusion());
	public static final Block AIRFIELD_PAD = register("airfield_pad",
			p -> new DefenseBlock(DefenseBlock.Kind.AIRFIELD_PAD, Block.box(0, 0, 0, 16, 2, 16), p),
			props().mapColor(MapColor.COLOR_YELLOW).strength(3.0F, 6.0F).sound(SoundType.METAL).noOcclusion());
	public static final Block AT_MINE = register("at_mine", dev.rubymod.block.AtMineBlock::new,
			props().mapColor(MapColor.COLOR_GREEN).strength(0.5F).sound(SoundType.METAL).noOcclusion());
	public static final Block CLAYMORE = register("claymore", ClaymoreBlock::new,
			props().mapColor(MapColor.COLOR_GREEN).strength(0.5F).sound(SoundType.METAL).noOcclusion());
	public static final Block LANDMINE = register("landmine", LandmineBlock::new,
			props().mapColor(MapColor.COLOR_GRAY).strength(0.5F).sound(SoundType.METAL).noOcclusion());
	public static final Block BARBED_WIRE = register("barbed_wire", BarbedWireBlock::new,
			props().mapColor(MapColor.METAL).strength(1.0F).sound(SoundType.CHAIN).noOcclusion().noCollision());

	// --- Heavy weapons ---
	public static final Block MORTAR = register("mortar",
			p -> new LauncherBlock(LauncherBlock.Kind.MORTAR, Block.box(2, 0, 2, 14, 12, 14), p),
			props().mapColor(MapColor.COLOR_GREEN).strength(4.0F, 6.0F).sound(SoundType.METAL).noOcclusion());
	public static final Block MISSILE_SILO = register("missile_silo",
			p -> new LauncherBlock(LauncherBlock.Kind.MISSILE_SILO, Shapes.block(), p),
			props().mapColor(MapColor.METAL).strength(6.0F, 6.0F).sound(SoundType.METAL).noOcclusion());

	// --- Vehicle models (never placed; the vehicle renderers draw these block models) ---
	public static final Block JEEP_MODEL = registerModelOnly("jeep_model");
	public static final Block TANK_MODEL = registerModelOnly("tank_model");
	public static final Block TANK_TURRET_MODEL = registerModelOnly("tank_turret_model");
	public static final Block TANK_BARREL_MODEL = registerModelOnly("tank_barrel_model");
	public static final Block JET_MODEL = registerModelOnly("jet_model");
	public static final Block ATTACK_JET_MODEL = registerModelOnly("attack_jet_model");
	public static final Block BOMBER_MODEL = registerModelOnly("bomber_model");
	public static final Block HELI_MODEL = registerModelOnly("heli_model");
	public static final Block ROCKET_MODEL = registerModelOnly("rocket_model");
	public static final Block TANK_SHELL_MODEL = registerModelOnly("tank_shell_model");
	public static final Block MORTAR_SHELL_MODEL = registerModelOnly("mortar_shell_model");
	public static final Block CRUISE_MISSILE_MODEL = registerModelOnly("cruise_missile_model");
	public static final Block BOMB_MODEL = registerModelOnly("bomb_model");
	public static final Block SENTRY_HEAD = registerModelOnly("sentry_head");
	public static final Block FLAK_HEAD = registerModelOnly("flak_head");
	public static final Block SAM_HEAD = registerModelOnly("sam_head");

	/** Bulletproof window: see-through, shrugs off small arms (~30 rifle rounds) and takes two blasts. */
	public static final Block REINFORCED_GLASS = register("reinforced_glass", net.minecraft.world.level.block.TransparentBlock::new,
			props().mapColor(MapColor.NONE).strength(8.0F, 6.0F).requiresCorrectToolForDrops().sound(SoundType.GLASS).noOcclusion());
	public static final Block CONVEYOR = register("conveyor", dev.rubymod.industry.ConveyorBlock::new,
			props().mapColor(MapColor.COLOR_BLACK).strength(1.5F, 4.0F).sound(SoundType.METAL).noOcclusion());
	/** Takes things out of the chest (or furnace, or machine) behind it onto the belt in front: set it to one item to sort. */
	public static final Block BELT_LOADER = register("belt_loader", dev.rubymod.industry.BeltLoaderBlock::new,
			props().mapColor(MapColor.METAL).strength(1.5F, 4.0F).sound(SoundType.METAL).noOcclusion());
	/** A belt piece that turns one kind of item off to the side. */
	public static final Block BELT_SORTER = register("belt_sorter", dev.rubymod.industry.BeltSorterBlock::new,
			props().mapColor(MapColor.COLOR_BLACK).strength(1.5F, 4.0F).sound(SoundType.METAL).noOcclusion());
	/** Shares what comes in between its left and its right. */
	public static final Block BELT_SPLITTER = register("belt_splitter", dev.rubymod.industry.BeltSplitterBlock::new,
			props().mapColor(MapColor.COLOR_BLACK).strength(1.5F, 4.0F).sound(SoundType.METAL).noOcclusion());
	/** A pair carries things under a wall or a floor. */
	public static final Block BELT_TUNNEL = register("belt_tunnel", dev.rubymod.industry.BeltTunnelBlock::new,
			props().mapColor(MapColor.COLOR_BLACK).strength(1.5F, 4.0F).sound(SoundType.METAL).noOcclusion());
	/** A belt that climbs a block (or comes down one). */
	public static final Block BELT_RAMP = register("belt_ramp", dev.rubymod.industry.BeltRampBlock::new,
			props().mapColor(MapColor.COLOR_BLACK).strength(1.5F, 4.0F).sound(SoundType.METAL).noOcclusion());
	/** A bright base light. */
	public static final Block FLOODLIGHT = register("floodlight", p -> new dev.rubymod.block.ShapedBlock(Block.box(3, 0, 3, 13, 14, 13), p),
			props().mapColor(MapColor.METAL).strength(2.0F, 4.0F).sound(SoundType.METAL).noOcclusion().lightLevel(s -> 15));

	// --- Industry (see dev.rubymod.industry) ---
	private static final java.util.Set<Block> MACHINES = new java.util.LinkedHashSet<>();
	public static final Block COMBUSTION_GENERATOR = machine("combustion_generator", dev.rubymod.industry.MachineKind.COMBUSTION_GENERATOR, Shapes.block());
	public static final Block SOLAR_PANEL = machine("solar_panel", dev.rubymod.industry.MachineKind.SOLAR_PANEL, Block.box(0, 0, 0, 16, 6, 16));
	public static final Block BATTERY = machine("battery", dev.rubymod.industry.MachineKind.BATTERY, Shapes.block());
	public static final Block RUBY_DRILL = machine("ruby_drill", dev.rubymod.industry.MachineKind.RUBY_DRILL, Shapes.block());
	public static final Block ORE_REFINERY = machine("ore_refinery", dev.rubymod.industry.MachineKind.ORE_REFINERY, Shapes.block());
	public static final Block AMMO_FACTORY = machine("ammo_factory", dev.rubymod.industry.MachineKind.AMMO_FACTORY, Shapes.block());
	public static final Block TRADE_DEPOT = machine("trade_depot", dev.rubymod.industry.MachineKind.TRADE_DEPOT, Shapes.block());
	public static final Block VAULT = machine("vault", dev.rubymod.industry.MachineKind.VAULT, Shapes.block());
	public static final Block SHIELD_GENERATOR = machine("shield_generator", dev.rubymod.industry.MachineKind.SHIELD_GENERATOR, Shapes.block());
	public static final Block POINT_DEFENSE = machine("point_defense", dev.rubymod.industry.MachineKind.POINT_DEFENSE, Shapes.block());
	public static final Block CONSTRUCTOR = machine("constructor", dev.rubymod.industry.MachineKind.CONSTRUCTOR, Shapes.block());
	public static final Block TESLA_COIL = machine("tesla_coil", dev.rubymod.industry.MachineKind.TESLA_COIL, Block.box(3, 0, 3, 13, 16, 13));
	public static final Block ASSEMBLER = machine("assembler", dev.rubymod.industry.MachineKind.ASSEMBLER, Shapes.block());
	/** Holds a huge amount of one thing (see OreSiloBlock). */
	public static final Block ORE_SILO = register("ore_silo", dev.rubymod.industry.OreSiloBlock::new,
			props().mapColor(MapColor.METAL).strength(4.0F, 8.0F).sound(SoundType.METAL).noOcclusion().noLootTable().requiresCorrectToolForDrops());
	/** Where a player fell: holds their gear (see GraveBlock). */
	public static final Block WAR_GRAVE = register("war_grave", dev.rubymod.block.GraveBlock::new,
			props().mapColor(MapColor.COLOR_GREEN).strength(-1.0F, 3600000.0F).sound(SoundType.METAL).noOcclusion().noLootTable());
	/** Jump on it to ride up to the next Elevator above, sneak to go down. */
	public static final Block ELEVATOR = register("elevator", Block::new,
			props().mapColor(MapColor.METAL).strength(3.0F, 6.0F).sound(SoundType.METAL).requiresCorrectToolForDrops());
	/** See-through netting you can walk through: hides bases, guns and vehicles from the air. */
	public static final Block CAMO_NET = register("camo_net", p -> new dev.rubymod.block.ShapedBlock(Shapes.block(), p),
			props().mapColor(MapColor.COLOR_GREEN).strength(0.3F).sound(SoundType.WOOL).noOcclusion().noCollision());

	/** Holo Camouflage: looks like any block you show it; solid to enemies, walk-through for your side. */
	public static final Block HOLO_CAMO = register("holo_camo", dev.rubymod.block.HoloBlock::new,
			props().mapColor(MapColor.GRASS).strength(1.5F, 3.0F).sound(SoundType.METAL).noOcclusion());

	private static Block machine(String name, dev.rubymod.industry.MachineKind kind, net.minecraft.world.phys.shapes.VoxelShape shape) {
		float strength = kind == dev.rubymod.industry.MachineKind.VAULT ? 25.0F : 5.0F;
		Block block = register(name, p -> new dev.rubymod.industry.MachineBlock(kind, shape, p),
				props().mapColor(MapColor.METAL).strength(strength, 8.0F).sound(SoundType.METAL).noOcclusion().noLootTable()
						.requiresCorrectToolForDrops().lightLevel(s -> s.getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.LIT) ? 6 : 0),
				dev.rubymod.industry.MachineItem::new);
		MACHINES.add(block);
		return block;
	}

	public static java.util.Set<Block> machines() {
		return MACHINES;
	}

	// --- Hub portals (no item: they only exist in the hub) ---
	public static final Block RUBY_PORTAL = registerNoItem("ruby_portal", p -> new dev.rubymod.block.ModePortalBlock(0xFF3030, p),
			props().mapColor(MapColor.FIRE).strength(-1.0F, 3_600_000.0F).noCollision().noOcclusion().noLootTable().lightLevel(s -> 11)
					.sound(SoundType.GLASS).pushReaction(PushReaction.IMMOVEABLE));
	public static final Block HORDE_PORTAL = registerNoItem("horde_portal", p -> new dev.rubymod.block.ModePortalBlock(0x40FF60, p),
			props().mapColor(MapColor.EMERALD).strength(-1.0F, 3_600_000.0F).noCollision().noOcclusion().noLootTable().lightLevel(s -> 11)
					.sound(SoundType.GLASS).pushReaction(PushReaction.IMMOVEABLE));

	public static final Block PARTY_PORTAL = registerNoItem("party_portal", p -> new dev.rubymod.block.ModePortalBlock(0xC050FF, p),
			props().mapColor(MapColor.COLOR_PURPLE).strength(-1.0F, 3_600_000.0F).noCollision().noOcclusion().noLootTable().lightLevel(s -> 11)
					.sound(SoundType.GLASS).pushReaction(PushReaction.IMMOVEABLE));

	public static final Block RIFT_PORTAL = registerNoItem("rift_portal", p -> new dev.rubymod.block.ModePortalBlock(0xFF3D9E, p),
			props().mapColor(MapColor.COLOR_MAGENTA).strength(-1.0F, 3_600_000.0F).noCollision().noOcclusion().noLootTable().lightLevel(s -> 11)
					.sound(SoundType.GLASS).pushReaction(PushReaction.IMMOVEABLE));

	public static final Block CONVOY_PORTAL = registerNoItem("convoy_portal", p -> new dev.rubymod.block.ModePortalBlock(0xFF9A30, p),
			props().mapColor(MapColor.COLOR_ORANGE).strength(-1.0F, 3_600_000.0F).noCollision().noOcclusion().noLootTable().lightLevel(s -> 11)
					.sound(SoundType.GLASS).pushReaction(PushReaction.IMMOVEABLE));

	/** Ruby Rift's glowing veined stone (built into the rooms; can't be broken). */
	public static final Block RIFT_STONE = registerNoItem("rift_stone", Block::new, riftStone());
	public static final Block RIFT_MAGMA = registerNoItem("rift_magma", Block::new, riftStone());
	public static final Block RIFT_FROST = registerNoItem("rift_frost", Block::new, riftStone());
	public static final Block RIFT_VERDANT = registerNoItem("rift_verdant", Block::new, riftStone());

	private static BlockBehaviour.Properties riftStone() {
		return BlockBehaviour.Properties.of().strength(-1.0F, 3600000.0F).lightLevel(s -> 9).noLootTable();
	}

	private static Block registerNoItem(String name, Function<BlockBehaviour.Properties, Block> factory, BlockBehaviour.Properties properties) {
		ResourceKey<Block> key = ResourceKey.create(Registries.BLOCK, RubyMod.id(name));
		return Registry.register(BuiltInRegistries.BLOCK, key, factory.apply(properties.setId(key)));
	}

	private static Block registerModelOnly(String name) {
		ResourceKey<Block> key = ResourceKey.create(Registries.BLOCK, RubyMod.id(name));
		return Registry.register(BuiltInRegistries.BLOCK, key, new Block(props().noOcclusion().noLootTable().setId(key)));
	}

	private static BlockBehaviour.Properties props() {
		return BlockBehaviour.Properties.of();
	}

	private static Block register(String name, Function<BlockBehaviour.Properties, Block> factory, BlockBehaviour.Properties properties) {
		return register(name, factory, properties, BlockItem::new);
	}

	private static Block register(String name, Function<BlockBehaviour.Properties, Block> factory, BlockBehaviour.Properties properties,
			BiFunction<Block, Item.Properties, Item> itemFactory) {
		ResourceKey<Block> blockKey = ResourceKey.create(Registries.BLOCK, RubyMod.id(name));
		Block block = Registry.register(BuiltInRegistries.BLOCK, blockKey, factory.apply(properties.setId(blockKey)));
		ResourceKey<Item> itemKey = ResourceKey.create(Registries.ITEM, RubyMod.id(name));
		Registry.register(BuiltInRegistries.ITEM, itemKey, itemFactory.apply(block, new Item.Properties().useBlockDescriptionPrefix().setId(itemKey)));
		WITH_ITEMS.add(block);
		return block;
	}

	public static void initialize() {
	}
}
