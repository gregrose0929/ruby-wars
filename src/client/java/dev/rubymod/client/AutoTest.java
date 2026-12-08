package dev.rubymod.client;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import dev.rubymod.RubyMod;
import dev.rubymod.game.Shop;
import dev.rubymod.net.Payloads;
import dev.rubymod.registry.ModComponents;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.Vec3;

/**
 * Scripted visual checks for development. Set the RUBYMOD_AUTOTEST environment
 * variable and launch into a world with --quickPlaySingleplayer. The client
 * runs a list of steps, saves screenshots to screenshots/autotest-*.png, and
 * quits. Modes: "guns" (each gun held, aimed, and in third person), "vehicles",
 * anything else = the full tour. Does nothing in normal play.
 */
public final class AutoTest {
	private record Step(int tick, Consumer<Minecraft> action) {
	}

	private static final List<Step> STEPS = new ArrayList<>();
	private static int tick = -1;
	private static int waiting;
	private static int cursor;
	private static Vec3 start;

	private AutoTest() {
	}

	public static void register() {
		String mode = System.getenv("RUBYMOD_AUTOTEST");
		if (mode == null) {
			return;
		}
		RubyMod.LOGGER.info("[autotest] enabled, mode {}", mode);
		buildScript(mode);
		ClientTickEvents.END_CLIENT_TICK.register(AutoTest::tick);
	}

	// ----- Helpers -----

	private static int at;

	/** The script waits here until this is true (or {@link #holdLeft} ticks go by): a busy server can be slow to answer. */
	private static java.util.function.Predicate<Minecraft> holdUntil;
	private static int holdLeft;

	static void hold(java.util.function.Predicate<Minecraft> done, int maxTicks) {
		holdUntil = done;
		holdLeft = maxTicks;
	}

	static void then(int delay, Consumer<Minecraft> action) {
		at += delay;
		STEPS.add(new Step(at, action));
	}

	static void command(Minecraft mc, String command) {
		IntegratedServer server = mc.getSingleplayerServer();
		if (server != null) {
			server.execute(() -> server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), command));
		}
	}

	static void shot(Minecraft mc, String name) {
		Screenshot.grab(mc.gameDirectory, "autotest-" + name + ".png", mc.gameRenderer.mainRenderTarget(), 1,
				message -> RubyMod.LOGGER.info("[autotest] screenshot {}: {}", name, message.getString()));
	}

	private static void aimAtNearest(net.minecraft.server.MinecraftServer server) {
		var me = me(server);
		var level = (net.minecraft.server.level.ServerLevel) me.level();
		var near = level.getEntities((net.minecraft.world.entity.Entity) null, me.getBoundingBox().inflate(30),
				e -> e instanceof net.minecraft.world.entity.Mob m && m.isAlive() && dev.rubymod.game.rift.Rift.isEnemy(e));
		near.sort(java.util.Comparator.comparingDouble(e -> e.distanceToSqr(me)));
		if (!near.isEmpty()) {
			var to = near.get(0).getBoundingBox().getCenter().subtract(me.getEyePosition());
			float yaw = (float) Math.toDegrees(Math.atan2(-to.x, to.z));
			me.setYRot(yaw);
			me.setYHeadRot(yaw);
			me.setXRot((float) -Math.toDegrees(Math.atan2(to.y, Math.sqrt(to.x * to.x + to.z * to.z))));
		}
	}

	private static net.minecraft.world.entity.item.ItemEntity arenaLantern;
	private static net.minecraft.world.entity.item.ItemEntity arenaRock;

	private static void logPanels(Minecraft mc, String name) {
		StringBuilder b = new StringBuilder();
		for (var e : mc.level.entitiesForRendering()) {
			if (e instanceof net.minecraft.world.entity.Display.BlockDisplay) {
				b.append(e.blockPosition().toShortString()).append("; ");
			}
		}
		log("{}: me {} yaw {} pitch {} panels on client: {}", name, mc.player.blockPosition().toShortString(), Math.round(mc.player.getYRot()), Math.round(mc.player.getXRot()), b);
		var server = mc.getSingleplayerServer();
		server.execute(() -> log("{}: server sees me {} | {}", name, me(server).blockPosition().toShortString(), pg("air").debugState()));
		shot(mc, name);
	}

	/** Ruby Convoy tests: move the truck (and the player) to Z, then ride it again. */
	private static void convoyGoto(String z) {
		then(5, mc -> onServer(mc, server -> {
			var me = me(server);
			me.setNoGravity(false);
			me.stopRiding();
			dev.rubymod.game.convoy.Convoy.testSkip(server, "goto:" + z);
			dev.rubymod.game.convoy.Convoy.testSkip(server, "hp:5000");
		}));
		then(30, mc -> onServer(mc, server -> dev.rubymod.game.convoy.Convoy.testSkip(server, "ride")));
	}

	/** Ruby Convoy tests: hop off and look at the truck from (dx, dy, dz) off it. */
	private static void convoyView(double dx, double dy, double dz) {
		then(5, mc -> onServer(mc, server -> {
			var me = me(server);
			var t = dev.rubymod.game.convoy.Convoy.truckPos();
			if (t == null) {
				return;
			}
			me.stopRiding();
			me.setNoGravity(true);
			me.teleportTo(t.x + dx, t.y + dy, t.z + dz);
		}));
		then(8, mc -> {
			var h = dev.rubymod.client.convoy.ConvoyClient.hud;
			if (h == null || h.nums().size() < 12) {
				return;
			}
			var t = new net.minecraft.world.phys.Vec3(h.nums().get(6), h.nums().get(7) + 1, h.nums().get(8));
			var e = mc.player.getEyePosition();
			var to = t.subtract(e);
			mc.player.setYRot((float) Math.toDegrees(Math.atan2(-to.x, to.z)));
			mc.player.setXRot((float) -Math.toDegrees(Math.atan2(to.y, Math.sqrt(to.x * to.x + to.z * to.z))));
		});
	}

	static void log(String message, Object... args) {
		RubyMod.LOGGER.info("[autotest] " + message, args);
	}

	private static void aim(Minecraft mc, boolean on) {
		mc.options.keyUse.setDown(on);
		if (on) {
			mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);
		}
	}

	private static String inventorySummary(Minecraft mc) {
		int stacks = 0;
		int items = 0;
		var inv = mc.player.getInventory();
		for (int i = 0; i < inv.getContainerSize(); i++) {
			if (!inv.getItem(i).isEmpty()) {
				stacks++;
				items += inv.getItem(i).getCount();
			}
		}
		return stacks + " stacks / " + items + " items, at " + mc.player.blockPosition().toShortString() + " in "
				+ mc.player.level().dimension().identifier() + ", " + mc.gameMode.getPlayerMode();
	}

	static void onServer(Minecraft mc, java.util.function.Consumer<net.minecraft.server.MinecraftServer> action) {
		var server = mc.getSingleplayerServer();
		server.execute(() -> action.accept(server));
	}

	private static net.fabricmc.fabric.api.entity.FakePlayer buddy;

	private static dev.rubymod.game.party.PartyGame pg(String id) {
		return dev.rubymod.game.party.PartyGames.byId(id);
	}

	static net.minecraft.server.level.ServerPlayer me(net.minecraft.server.MinecraftServer server) {
		return server.getPlayerList().getPlayers().get(0);
	}

	private static net.fabricmc.fabric.api.entity.FakePlayer partyBuddy(net.minecraft.server.MinecraftServer server) {
		return net.fabricmc.fabric.api.entity.FakePlayer.get(server.getLevel(dev.rubymod.game.Duels.ARENA),
				new com.mojang.authlib.GameProfile(java.util.UUID.fromString("00000000-0000-0000-0000-0000000b0d1e"), "Buddy"));
	}

	/** Join a party game (with Buddy if it needs two), skip the lobby, run {@code mechanics}, look, leave. */
	private static void partyMode(String id, boolean withBuddy, Runnable mechanics) {
		then(5, mc -> {
			log("=== {} ===", id);
			command(mc, "execute as @p run play " + id);
		});
		if (withBuddy) {
			then(10, mc -> onServer(mc, server -> dev.rubymod.game.party.PartyGames.addTestPlayer(pg(id), partyBuddy(server))));
		}
		// A fresh test world builds every arena first: keep skipping the lobby until the round is on.
		for (int i = 0; i < 20; i++) {
			then(i == 0 ? 10 : 40, mc -> onServer(mc, server -> pg(id).skipLobby()));
		}
		then(60, mc -> {
			log("{} started: {}", id, pg(id).debugState());
			shot(mc, "party-" + id + "-start");
		});
		mechanics.run();
		then(5, mc -> {
			mc.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON);
			mc.options.keyShift.setDown(false);
			mc.gui.setScreen(null);
			log("{} end: {}", id, pg(id).debugState());
			onServer(mc, server -> {
				if (pg(id).contains(partyBuddy(server))) {
					pg(id).leave(partyBuddy(server));
				}
			});
			command(mc, "execute as @p run hub");
		});
		then(40, mc -> log("{} left: player in {}", id, mc.player.level().dimension().identifier()));
	}

	private static net.minecraft.core.BlockPos tankMark;

	private static String freeRoamCounts(net.minecraft.server.MinecraftServer server) {
		var level = server.getLevel(dev.rubymod.game.Duels.ARENA);
		var box = new net.minecraft.world.phys.AABB(-100400, -64, -400, -99600, 400, 1100);
		var all = level.getEntities((net.minecraft.world.entity.Entity) null, box, e -> !(e instanceof net.minecraft.world.entity.player.Player));
		java.util.Map<String, Integer> n = new java.util.TreeMap<>();
		for (var e : all) {
			String k = net.minecraft.world.entity.EntityType.getKey(e.getType()).getPath();
			if (e instanceof net.minecraft.world.entity.item.ItemEntity item) {
				k += ":" + item.getItem().getItem() + "@" + e.blockPosition().toShortString();
			}
			n.merge(k, 1, Integer::sum);
		}
		return n.toString();
	}

	private static void freeRoamWhere(net.minecraft.server.MinecraftServer server, String at) {
		var me = me(server);
		var level = (net.minecraft.server.level.ServerLevel) me.level();
		var feet = me.blockPosition();
		log("{}: me at {} in {} ({}, hp {}, vehicle {}) | below {} | column {}", at, feet, level.dimension().identifier(), me.gameMode.getGameModeForPlayer(),
				me.getHealth(), me.getVehicle(), level.getBlockState(feet.below()), level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, feet.getX(), feet.getZ()));
	}

	private static void freeRoamScript() {
		then(0, mc -> {
			command(mc, "time set noon");
			command(mc, "gamemode survival @a");
			command(mc, "execute as @p run play freeroam");
		});
		for (int i = 0; i < 30; i++) {
			then(40, mc -> log("free roam: {} | building {}", pg("freeroam").debugState(), mc.player.blockPosition()));
		}
		then(20, mc -> onServer(mc, server -> log("after build: {}", freeRoamCounts(server))));
		then(5, mc -> shot(mc, "fr-spawn"));
		then(5, mc -> command(mc, "execute in rubymod:arena run tp @p -99996.5 65 -1.5 0 20"));
		then(40, mc -> shot(mc, "fr-button"));
		then(1, mc -> onServer(mc, server -> freeRoamWhere(server, "fr-button")));
		then(5, mc -> command(mc, "execute in rubymod:arena run tp @p -100040 65 4 160 10"));
		then(60, mc -> shot(mc, "fr-chests"));
		then(1, mc -> onServer(mc, server -> freeRoamWhere(server, "fr-chests")));
		then(5, mc -> command(mc, "execute in rubymod:arena run tp @p -99963 67 -10 0 10"));
		then(60, mc -> shot(mc, "fr-yard"));
		then(1, mc -> onServer(mc, server -> freeRoamWhere(server, "fr-yard")));
		then(5, mc -> command(mc, "execute in rubymod:arena run tp @p -99966 70 92 0 10"));
		then(80, mc -> shot(mc, "fr-apron"));
		then(1, mc -> onServer(mc, server -> freeRoamWhere(server, "fr-apron")));
		then(5, mc -> command(mc, "execute in rubymod:arena run tp @p -100000 65 0 0 0"));
		// Ammo refills itself.
		then(40, mc -> onServer(mc, server -> {
			var me = me(server);
			for (int i = 0; i < me.getInventory().getContainerSize(); i++) {
				var st = me.getInventory().getItem(i);
				if (st.is(dev.rubymod.registry.ModItems.HEAVY_AMMO)) {
					st.setCount(3);
				}
			}
		}));
		then(60, mc -> onServer(mc, server -> log("heavy ammo after refill: {}", me(server).getInventory().countItem(dev.rubymod.registry.ModItems.HEAVY_AMMO))));
		// Wreck the place: tanks gone, a crater, blocks on the runway.
		then(5, mc -> onServer(mc, server -> {
			var level = server.getLevel(dev.rubymod.game.Duels.ARENA);
			for (var e : level.getEntities((net.minecraft.world.entity.Entity) null, new net.minecraft.world.phys.AABB(-100100, 0, -100, -99900, 200, 200),
					e -> e instanceof dev.rubymod.entity.VehicleEntity)) {
				e.discard();
			}
			for (int x = -3; x <= 3; x++) {
				for (int z = 8; z <= 14; z++) {
					level.setBlock(new net.minecraft.core.BlockPos(-100000 + x, 64, z), net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 3);
					level.setBlock(new net.minecraft.core.BlockPos(-100000 + x, 63, z), net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 3);
				}
			}
			var button = new net.minecraft.core.BlockPos(-99996, 66, 4);
			log("wrecked: {} | button breakable by weapons? {}", freeRoamCounts(server),
					dev.rubymod.game.Rules.canWeaponBreak(level, button, level.getBlockState(button)));
		}));
		then(5, mc -> command(mc, "execute in rubymod:arena run tp @p -100000 65 -6 0 30"));
		then(30, mc -> shot(mc, "fr-wrecked"));
		then(1, mc -> onServer(mc, server -> freeRoamWhere(server, "fr-wrecked")));
		then(5, mc -> onServer(mc, server -> log("press: handled {}", pg("freeroam").onUseBlock(me(server), new net.minecraft.core.BlockPos(-99996, 67, 4),
				net.minecraft.world.item.ItemStack.EMPTY, new net.minecraft.core.BlockPos(-99996, 67, 4)))));
		then(10, mc -> onServer(mc, server -> log("press again: handled {}", pg("freeroam").onUseBlock(me(server), new net.minecraft.core.BlockPos(-99996, 66, 4),
				net.minecraft.world.item.ItemStack.EMPTY, new net.minecraft.core.BlockPos(-99996, 66, 4)))));
		then(50, mc -> shot(mc, "fr-countdown"));
		for (int i = 0; i < 20; i++) {
			then(40, mc -> onServer(mc, server -> log("resetting: {} | slowest tick {} ms", pg("freeroam").debugState(), maxTickMs(server))));
		}
		then(40, mc -> onServer(mc, server -> {
			var level = server.getLevel(dev.rubymod.game.Duels.ARENA);
			log("after reset: {} | ground at crater {} | me at {}", freeRoamCounts(server),
					level.getBlockState(new net.minecraft.core.BlockPos(-100000, 64, 10)), me(server).blockPosition());
		}));
		then(5, mc -> command(mc, "execute in rubymod:arena run tp @p -99963 67 -10 0 10"));
		then(60, mc -> shot(mc, "fr-yard-after"));
		then(1, mc -> onServer(mc, server -> freeRoamWhere(server, "fr-yard-after")));
		then(5, mc -> command(mc, "execute as @p run hub"));
		then(60, mc -> onServer(mc, server -> log("left: {} | {}", pg("freeroam").debugState(), me(server).level().dimension().identifier())));
		// Back in: no rebuild, straight into play, everything where it was.
		then(5, mc -> command(mc, "execute as @p run play freeroam"));
		then(60, mc -> onServer(mc, server -> log("rejoined: {} | {}", pg("freeroam").debugState(), freeRoamCounts(server))));
		then(5, mc -> command(mc, "execute as @p run hub"));
	}

	private static String riftOpenNode() {
		var screen = dev.rubymod.client.rift.RiftClient.lastScreen;
		if (screen != null && screen.kind().equals("map")) {
			for (String line : screen.lines()) {
				String[] f = line.split("[|]", -1);
				if (f.length >= 8 && f[7].equals("open")) {
					return f[0];
				}
			}
		}
		return "0";
	}

	private static String riftFirstOffer() {
		var screen = dev.rubymod.client.rift.RiftClient.lastScreen;
		if (screen != null) {
			for (String line : screen.lines()) {
				String[] f = line.split("[|]", -1);
				if (f.length >= 7 && !f[0].equals("title") && !f[0].equals("gold")) {
					return f[0];
				}
			}
		}
		return "";
	}

	/** Shoot your rifle at the nearest Rift monster (server side, aimed for you). */
	private static void riftShoot(Minecraft mc) {
		onServer(mc, server -> {
			var me = me(server);
			var level = (net.minecraft.server.level.ServerLevel) me.level();
			var target = level.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class, me.getBoundingBox().inflate(40),
					e -> dev.rubymod.game.rift.Rift.isEnemy(e) && e.isAlive()).stream()
					.min(java.util.Comparator.comparingDouble(e -> e.distanceToSqr(me))).orElse(null);
			if (target == null) {
				return;
			}
			var to = target.getBoundingBox().getCenter().subtract(me.getEyePosition());
			me.setYRot((float) Math.toDegrees(Math.atan2(-to.x, to.z)));
			me.setXRot((float) -Math.toDegrees(Math.atan2(to.y, Math.sqrt(to.x * to.x + to.z * to.z))));
			me.setYHeadRot(me.getYRot());
			me.getInventory().setSelectedSlot(0);
			var stack = me.getMainHandItem();
			if (stack.getItem() instanceof dev.rubymod.gun.GunItem gun) {
				dev.rubymod.gun.Gunfire.forget(me.getUUID());
				dev.rubymod.gun.Gunfire.tryFire(level, me, stack, gun);
			}
		});
	}

	private static void riftScript() {
		then(0, mc -> {
			command(mc, "time set noon");
			command(mc, "difficulty normal");
			command(mc, "gamemode survival @a");
		});
		then(20, mc -> command(mc, "execute as @p run play rift"));
		then(160, mc -> {
			command(mc, "effect give @a minecraft:resistance infinite 255 true");
			log("threshold: {}", dev.rubymod.game.rift.Rift.debugState());
			shot(mc, "rift-threshold");
		});
		// The Altar of Echoes: some shards, a loadout and a relic unlocked.
		then(5, mc -> onServer(mc, server -> {
			dev.rubymod.game.Stats.get(me(server)).riftShards = 120;
			dev.rubymod.game.rift.RiftChoices.handle(me(server), "loadout", "demolitionist");
			dev.rubymod.game.rift.RiftChoices.handle(me(server), "unlock", "thunderclap");
		}));
		then(20, mc -> dev.rubymod.client.rift.RiftClient.reopen());
		then(30, mc -> {
			log("altar: screen {}", mc.gui.screen());
			shot(mc, "rift-altar");
			mc.gui.setScreen(null);
		});
		then(5, mc -> onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "start")));
		then(30, mc -> {
			log("vote: {} | screen {} | inventory {}", dev.rubymod.game.rift.Rift.debugState(), mc.gui.screen(), inventorySummary(mc));
			shot(mc, "rift-map");
		});
		then(5, mc -> net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(
				new dev.rubymod.net.MorePayloads.RiftChoice("vote", riftOpenNode())));
		then(200, mc -> {
			log("room: {}", dev.rubymod.game.rift.Rift.debugState());
			shot(mc, "rift-room");
		});
		then(80, mc -> {
			log("fight: {}", dev.rubymod.game.rift.Rift.debugState());
			shot(mc, "rift-fight");
		});
		// Relics, with the flashy pickup.
		then(5, mc -> onServer(mc, server -> {
			dev.rubymod.game.rift.Rift.testSkip(server, "chain_lightning");
			dev.rubymod.game.rift.Rift.testSkip(server, "pocket_tank");
			dev.rubymod.game.rift.Rift.testSkip(server, "drop_turret");
		}));
		then(6, mc -> shot(mc, "rift-pickup"));
		then(10, mc -> onServer(mc, server -> {
			dev.rubymod.game.rift.Rift.testSkip(server, "orbital_strike");
			dev.rubymod.game.rift.Rift.testSkip(server, "cryo");
			dev.rubymod.game.rift.Rift.testSkip(server, "napalm");
		}));
		then(8, mc -> shot(mc, "rift-legendary"));
		for (int i = 0; i < 24; i++) {
			then(4, mc -> riftShoot(mc));
		}
		then(2, mc -> {
			log("after shooting: {}", dev.rubymod.game.rift.Rift.debugState());
			shot(mc, "rift-shooting");
		});
		then(60, mc -> shot(mc, "rift-orbital"));
		// Clear the room: the relic choice.
		then(5, mc -> onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "clear")));
		then(80, mc -> {
			log("cleared: {} | screen {}", dev.rubymod.game.rift.Rift.debugState(), mc.gui.screen());
			shot(mc, "rift-offer");
		});
		// Close the choice without picking and walk into the portal: the choice comes back.
		then(5, mc -> mc.gui.setScreen(null));
		then(5, mc -> onServer(mc, server -> {
			var at = dev.rubymod.game.rift.Rift.portalPos();
			var me = me(server);
			me.teleportTo((net.minecraft.server.level.ServerLevel) me.level(), at.x + 0.5, at.y, at.z + 0.5, java.util.Set.of(), 180, 20, true);
		}));
		then(40, mc -> {
			log("in the portal without picking: screen {} | {}", mc.gui.screen(), dev.rubymod.game.rift.Rift.debugState());
			shot(mc, "rift-portal-pickfirst");
		});
		then(5, mc -> net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(
				new dev.rubymod.net.MorePayloads.RiftChoice("pick", riftFirstOffer())));
		then(40, mc -> {
			log("picked, standing in the portal: screen {} | {}", mc.gui.screen(), dev.rubymod.game.rift.Rift.debugState());
			shot(mc, "rift-portal");
		});
		then(5, mc -> onServer(mc, server -> {
			var me = me(server);
			var b = dev.rubymod.game.rift.Rift.debugState();
			log("picked: {}", b);
		}));
		// A tank room.
		then(5, mc -> onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "tank")));
		then(220, mc -> {
			log("tank room: {} riding {}", dev.rubymod.game.rift.Rift.debugState(), mc.player.getVehicle());
			shot(mc, "rift-tank");
		});
		then(120, mc -> {
			log("tank fight: {}", dev.rubymod.game.rift.Rift.debugState());
			shot(mc, "rift-tank2");
		});
		then(5, mc -> onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "clear")));
		then(60, mc -> {
			log("tank cleared: {} riding {}", dev.rubymod.game.rift.Rift.debugState(), mc.player.getVehicle());
			net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new dev.rubymod.net.MorePayloads.RiftChoice("pick", riftFirstOffer()));
		});
		// The boss.
		then(5, mc -> onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "boss")));
		then(200, mc -> onServer(mc, server -> {
			var me = me(server);
			var level = (net.minecraft.server.level.ServerLevel) me.level();
			me.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.RESISTANCE, -1, 255, false, false));
			level.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class, me.getBoundingBox().inflate(80),
					e -> dev.rubymod.game.rift.JuggernautMech.isBoss(e)).stream().findFirst().ifPresent(b ->
					me.teleportTo(level, b.getX() + 7, b.getY() + 2, b.getZ() + 9, java.util.Set.of(), 140, 5, true));
		}));
		then(30, mc -> {
			log("boss: {}", dev.rubymod.game.rift.Rift.debugState());
			shot(mc, "rift-boss");
		});
		then(120, mc -> {
			log("boss fight: {}", dev.rubymod.game.rift.Rift.debugState());
			shot(mc, "rift-boss2");
		});
		then(5, mc -> onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "clear")));
		then(30, mc -> shot(mc, "rift-boss-dying"));
		then(80, mc -> {
			log("after the boss: {} | screen {}", dev.rubymod.game.rift.Rift.debugState(), mc.gui.screen());
			shot(mc, "rift-actclear");
		});
		// Act 2: the Gunship.
		then(5, mc -> {
			mc.gui.setScreen(null);
			onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "act2"));
		});
		then(260, mc -> onServer(mc, server -> {
			var me = me(server);
			me.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.RESISTANCE, -1, 255, false, false));
			log("gunship: {}", dev.rubymod.game.rift.Rift.debugState());
		}));
		then(60, mc -> {
			var heli = mc.level.getEntitiesOfClass(dev.rubymod.entity.AircraftEntity.class, mc.player.getBoundingBox().inflate(80));
			if (!heli.isEmpty()) {
				var to = heli.get(0).position().subtract(mc.player.getEyePosition());
				mc.player.setYRot((float) Math.toDegrees(Math.atan2(-to.x, to.z)));
				mc.player.setXRot((float) -Math.toDegrees(Math.atan2(to.y, Math.sqrt(to.x * to.x + to.z * to.z))));
			}
		});
		then(5, mc -> shot(mc, "rift-gunship"));
		then(5, mc -> onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "clear")));
		then(80, mc -> log("gunship down: {}", dev.rubymod.game.rift.Rift.debugState()));
		// Act 3: the Ruby Titan.
		then(5, mc -> {
			mc.gui.setScreen(null);
			onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "act3"));
		});
		then(260, mc -> onServer(mc, server -> {
			var me = me(server);
			var level = (net.minecraft.server.level.ServerLevel) me.level();
			me.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.RESISTANCE, -1, 255, false, false));
			log("titan: {}", dev.rubymod.game.rift.Rift.debugState());
			level.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class, me.getBoundingBox().inflate(80),
					e -> dev.rubymod.game.rift.JuggernautMech.isBoss(e)).stream().findFirst().ifPresent(b ->
					me.teleportTo(level, b.getX() + 10, b.getY() + 3, b.getZ() + 14, java.util.Set.of(), 145, 10, true));
		}));
		then(40, mc -> shot(mc, "rift-titan"));
		then(5, mc -> onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "clear")));
		then(20, mc -> log("pylons broken: {}", dev.rubymod.game.rift.Rift.debugState()));
		then(5, mc -> onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "clear")));
		then(40, mc -> shot(mc, "rift-titan-dying"));
		then(80, mc -> {
			log("after the titan: {}", dev.rubymod.game.rift.Rift.debugState());
			shot(mc, "rift-victory");
		});
		then(20, mc -> {
			log("done");
			mc.stop();
		});
	}

	private static long maxTickMs(net.minecraft.server.MinecraftServer server) {
		long max = 0;
		for (long t : server.getTickTimesNanos()) {
			max = Math.max(max, t);
		}
		return max / 1_000_000;
	}

	/** The hub, profile and cosmetics, leaderboards, bots in CTF and Gun Game, crash safety, tick times. */
	private static void extrasScript() {
		then(0, mc -> {
			command(mc, "time set noon");
			command(mc, "difficulty normal");
			command(mc, "gamemode survival @a");
		});
		then(60, mc -> onServer(mc, server -> log("tick times after start (arenas building in the background): max {} ms, avg {} ms",
				maxTickMs(server), server.getAverageTickTimeNanos() / 1_000_000)));
		// First visit to the hub.
		then(5, mc -> command(mc, "execute as @p run hub"));
		then(80, mc -> shot(mc, "extras-hub"));
		// Some wins: cosmetics unlock.
		then(5, mc -> onServer(mc, server -> {
			var me = me(server);
			dev.rubymod.game.Stats.won(me.getUUID(), me.getName().getString(), "gungame");
			dev.rubymod.game.Stats.won(me.getUUID(), me.getName().getString(), "tanks");
			dev.rubymod.game.Stats.horde(me.getUUID(), me.getName().getString(), 6, 40, 2);
			dev.rubymod.game.Stats.skyRace(me.getUUID(), me.getName().getString(), 1300);
			log("unlocked: {}", dev.rubymod.game.Stats.get(me).unlocked);
		}));
		then(10, mc -> net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new dev.rubymod.net.MorePayloads.CosmeticSelect("set_recruit")));
		then(5, mc -> net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new dev.rubymod.net.MorePayloads.CosmeticSelect("trail_snow")));
		then(5, mc -> mc.gui.setScreen(new ProfileScreen()));
		then(30, mc -> shot(mc, "extras-profile"));
		then(5, mc -> {
			mc.gui.setScreen(null);
			mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_FRONT);
		});
		then(40, mc -> {
			shot(mc, "extras-hat");
			onServer(mc, server -> {
				var me = me(server);
				var hats = ((net.minecraft.server.level.ServerLevel) me.level()).getEntitiesOfClass(net.minecraft.world.entity.Display.ItemDisplay.class,
						me.getBoundingBox().inflate(5));
				log("armor set check: wearing '{}', displays near: {}", dev.rubymod.game.Stats.get(me).armor, hats.stream().map(h -> h.position().toString()).toList());
			});
			log("client sees item displays: {}", mc.level.getEntitiesOfClass(net.minecraft.world.entity.Display.ItemDisplay.class,
					mc.player.getBoundingBox().inflate(5)).size());
		});
		then(5, mc -> {
			mc.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON);
			command(mc, "execute as @p at @s run tp @s 0.5 101 3.5 -90 5");
		});
		then(60, mc -> shot(mc, "extras-board-records"));
		then(5, mc -> command(mc, "execute as @p at @s run tp @s 0.5 101 3.5 90 5"));
		then(40, mc -> shot(mc, "extras-board-party"));
		// Capture the Flag, solo against bots.
		then(5, mc -> command(mc, "execute as @p run play ctf"));
		then(20, mc -> onServer(mc, server -> pg("ctf").skipLobby()));
		then(80, mc -> log("ctf with bots: {}", pg("ctf").debugState()));
		then(5, mc -> onServer(mc, server -> pg("ctf").fastForward(20 * 20 - 1)));
		then(5, mc -> command(mc, "effect give @a minecraft:resistance infinite 255 true"));
		for (int i = 0; i < 4; i++) {
			then(200, mc -> {
				log("ctf: {} | tick max {} ms", pg("ctf").debugState(), "?");
				var bots = mc.level.getEntitiesOfClass(dev.rubymod.entity.SoldierEntity.class, mc.player.getBoundingBox().inflate(120));
				StringBuilder where = new StringBuilder();
				for (var b : bots) {
					where.append(b.getName().getString()).append("@").append((int) b.getZ()).append(b.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.HEAD).isEmpty() ? "" : "(FLAG)").append(" ");
				}
				log("ctf bots: {}", where);
			});
		}
		then(5, mc -> shot(mc, "extras-ctf"));
		then(5, mc -> command(mc, "execute as @p run play gungame"));
		then(20, mc -> onServer(mc, server -> pg("gungame").skipLobby()));
		then(100, mc -> {
			var bots = mc.level.getEntitiesOfClass(dev.rubymod.entity.SoldierEntity.class, mc.player.getBoundingBox().inflate(80));
			StringBuilder where = new StringBuilder();
			for (var b : bots) {
				where.append(b.getName().getString()).append(" holds ").append(b.getMainHandItem().getHoverName().getString()).append("; ");
			}
			log("gungame bots: {}", where);
			shot(mc, "extras-gungame-bots");
		});
		then(200, mc -> log("gungame after 10s with bots: health {} {}", mc.player.getHealth(), pg("gungame").debugState()));
		// Crash safety: a game that throws sends its players to the hub.
		then(5, mc -> onServer(mc, server -> {
			dev.rubymod.game.party.PartyGames.crashed(pg("gungame"), new RuntimeException("test crash"));
			log("after the test crash: {} | player in {}", pg("gungame").debugState(), me(server).level().dimension().identifier());
		}));
		then(40, mc -> onServer(mc, server -> log("tick times overall: max {} ms, avg {} ms", maxTickMs(server), server.getAverageTickTimeNanos() / 1_000_000)));
	}

	/** Every party game in turn (or just one: party:<id>). */	/** Every party game in turn (or just one: party:<id>). */
	/** The Walker Mech: climb in, stride into a stone wall and punch through it, spray the minigun, fire the rockets, overheat. */
	private static void mechCheckScript() {
		then(5, mc -> {
			command(mc, "time set noon");
			command(mc, "gamemode survival @a");
			command(mc, "execute as @p at @s run tp @s ~ ~ ~ 0 0");
		});
		then(200, mc -> {
			command(mc, "execute as @p at @s run fill ~-4 ~ ~2 ~4 ~6 ~20 minecraft:air");
			command(mc, "execute as @p at @s run fill ~-3 ~ ~10 ~3 ~4 ~11 minecraft:stone_bricks");
			command(mc, "execute as @p at @s run setblock ~ ~1 ~10 minecraft:obsidian");
		});
		then(20, mc -> onServer(mc, server -> {
			var p = me(server);
			var m = dev.rubymod.registry.ModEntities.WALKER_MECH.create(p.level(), net.minecraft.world.entity.EntitySpawnReason.COMMAND);
			m.snapTo(p.getX(), p.getY(), p.getZ() + 3, 0, 0);
			p.level().addFreshEntity(m);
			p.teleportTo(p.level(), p.getX() + 6, p.getY() + 2, p.getZ() + 1, java.util.Set.of(), 50, 15, false);
		}));
		then(30, mc -> shot(mc, "mech-1-parked"));
		then(5, mc -> onServer(mc, server -> {
			var p = me(server);
			for (var m : p.level().getEntitiesOfClass(dev.rubymod.entity.WalkerMechEntity.class, p.getBoundingBox().inflate(12))) {
				log("mech: rode it: {}", p.startRiding(m));
			}
		}));
		then(5, mc -> {
			mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
			mc.player.setYRot(0);
			mc.player.setXRot(10);
			mc.options.keyUp.setDown(true);
		});
		then(30, mc -> shot(mc, "mech-2-walking"));
		then(90, mc -> {
			var v = mc.player.getVehicle();
			log("mech: after walking 6 s: at {}, heat {}", v == null ? "not riding" : v.blockPosition(),
					v instanceof dev.rubymod.entity.WalkerMechEntity w ? w.heat() : -1);
			shot(mc, "mech-3-punched");
			mc.options.keyUp.setDown(false);
		});
		then(5, mc -> onServer(mc, server -> {
			var p = me(server);
			var level = p.level();
			int left = 0;
			boolean obsidian = false;
			for (var pos : net.minecraft.core.BlockPos.betweenClosed(p.blockPosition().offset(-6, -4, -6), p.blockPosition().offset(6, 4, 12))) {
				var st = level.getBlockState(pos);
				left += st.is(net.minecraft.world.level.block.Blocks.STONE_BRICKS) ? 1 : 0;
				obsidian |= st.is(net.minecraft.world.level.block.Blocks.OBSIDIAN);
			}
			log("mech: stone bricks left near it: {} of 70, obsidian still there: {}", left, obsidian);
		}));
		then(1, mc -> mc.options.keyAttack.setDown(true));
		then(24, mc -> {
			shot(mc, "mech-4-minigun");
			mc.options.keyAttack.setDown(false);
		});
		then(2, mc -> onServer(mc, server -> log("mech: heat after holding the trigger 1.2 s: {}",
				me(server).getVehicle() instanceof dev.rubymod.entity.WalkerMechEntity w ? w.heat() : -1)));
		then(5, mc -> net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new dev.rubymod.net.Payloads.VehicleSmoke()));
		then(8, mc -> shot(mc, "mech-5-rockets"));
		then(20, mc -> log("mech: after the salvo: heat {}, pod reload {}",
				mc.player.getVehicle() instanceof dev.rubymod.entity.WalkerMechEntity w ? w.heat() : -1,
				mc.player.getVehicle() instanceof dev.rubymod.entity.WalkerMechEntity w2 ? w2.podReload() : -1));
		then(5, mc -> onServer(mc, server -> {
			if (me(server).getVehicle() instanceof dev.rubymod.entity.WalkerMechEntity w) {
				w.testHeat(100);
			}
		}));
		then(15, mc -> {
			log("mech: overheated {}", mc.player.getVehicle() instanceof dev.rubymod.entity.WalkerMechEntity w && w.overheated());
			shot(mc, "mech-6-overheated");
		});
		then(5, mc -> mc.options.keyShift.setDown(true));
		then(20, mc -> {
			mc.options.keyShift.setDown(false);
			log("mech: hopped out: {}", mc.player.getVehicle() == null);
			command(mc, "execute as @p at @s run tp @s ~-7 ~3 ~-4 -60 20");
		});
		then(20, mc -> shot(mc, "mech-7-outside"));
		then(20, mc -> mc.stop());
	}

	/** The Submarine: dive in a pool, torpedo the other sub, ping sonar, check the crew can breathe, hop out. */
	private static void subCheckScript() {
		then(5, mc -> {
			command(mc, "time set noon");
			command(mc, "gamemode survival @a");
		});
		then(200, mc -> {
			command(mc, "execute as @p at @s run tp @s ~ ~30 ~ 0 0");
			command(mc, "execute as @p at @s run fill ~-11 ~-12 ~-5 ~11 ~-11 ~33 minecraft:stone");
			command(mc, "execute as @p at @s run fill ~-10 ~-10 ~-4 ~10 ~-1 ~32 minecraft:water");
			command(mc, "execute as @p at @s run fill ~-10 ~ ~-4 ~10 ~8 ~32 minecraft:air");
			command(mc, "execute as @p at @s run fill ~-11 ~-11 ~-5 ~11 ~-1 ~-5 minecraft:stone");
			command(mc, "execute as @p at @s run fill ~-11 ~-11 ~33 ~11 ~-1 ~33 minecraft:stone");
			command(mc, "execute as @p at @s run fill ~-11 ~-11 ~-5 ~-11 ~-1 ~33 minecraft:stone");
			command(mc, "execute as @p at @s run fill ~11 ~-11 ~-5 ~11 ~-1 ~33 minecraft:stone");
		});
		then(20, mc -> onServer(mc, server -> {
			var p = me(server);
			for (int i = 0; i < 2; i++) {
				var sub = dev.rubymod.registry.ModEntities.SUBMARINE.create(p.level(), net.minecraft.world.entity.EntitySpawnReason.COMMAND);
				sub.snapTo(p.getX(), p.getY() - 1.6, p.getZ() + (i == 0 ? 3 : 24), 0, 0);
				p.level().addFreshEntity(sub);
			}
			p.teleportTo(p.level(), p.getX() + 6, p.getY() + 2, p.getZ() + 1, java.util.Set.of(), 50, 25, false);
		}));
		then(30, mc -> shot(mc, "sub-1-surfaced"));
		then(5, mc -> onServer(mc, server -> {
			var p = me(server);
			var subs = p.level().getEntitiesOfClass(dev.rubymod.entity.SubmarineEntity.class, p.getBoundingBox().inflate(10));
			subs.sort(java.util.Comparator.comparingDouble(s -> s.distanceToSqr(p)));
			log("sub: rode it: {}", !subs.isEmpty() && p.startRiding(subs.get(0)));
		}));
		then(5, mc -> {
			mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
			mc.player.setYRot(0);
			mc.player.setXRot(40);
			mc.options.keyUp.setDown(true);
		});
		then(40, mc -> {
			var v = mc.player.getVehicle();
			log("sub: after diving 2 s: y {} (started {}), submerged {}", v == null ? "not riding" : String.format("%.1f", v.getY()),
					String.format("%.1f", mc.player.getY()), v instanceof dev.rubymod.entity.SubmarineEntity s && s.submerged());
			mc.player.setXRot(0);
		});
		then(20, mc -> {
			mc.options.keyUp.setDown(false);
			shot(mc, "sub-2-dived");
		});
		then(5, mc -> onServer(mc, server -> {
			var p = me(server);
			for (var s : p.level().getEntitiesOfClass(dev.rubymod.entity.SubmarineEntity.class, p.getBoundingBox().inflate(40))) {
				if (!s.hasPassenger(p)) {
					log("sub: target health before: {}", s.getHealth());
				}
			}
			log("sub: pilot air {}, conduit {}", p.getAirSupply(), p.hasEffect(net.minecraft.world.effect.MobEffects.CONDUIT_POWER));
		}));
		then(1, mc -> mc.options.keyAttack.setDown(true));
		then(4, mc -> mc.options.keyAttack.setDown(false));
		then(10, mc -> shot(mc, "sub-3-torpedo"));
		then(40, mc -> onServer(mc, server -> {
			var p = me(server);
			for (var s : p.level().getEntitiesOfClass(dev.rubymod.entity.SubmarineEntity.class, p.getBoundingBox().inflate(40))) {
				if (!s.hasPassenger(p)) {
					log("sub: target health after the torpedo: {}", s.getHealth());
				}
			}
		}));
		then(5, mc -> mc.options.keyJump.setDown(true));
		then(4, mc -> mc.options.keyJump.setDown(false));
		then(10, mc -> onServer(mc, server -> {
			var p = me(server);
			for (var s : p.level().getEntitiesOfClass(dev.rubymod.entity.SubmarineEntity.class, p.getBoundingBox().inflate(40))) {
				log("sub: {} glowing after the ping: {}, sonar reload {}", s.hasPassenger(p) ? "mine" : "target",
						s.hasEffect(net.minecraft.world.effect.MobEffects.GLOWING), s.sonarReload());
			}
		}));
		then(10, mc -> shot(mc, "sub-4-sonar"));
		then(5, mc -> mc.options.keyShift.setDown(true));
		then(20, mc -> {
			mc.options.keyShift.setDown(false);
			log("sub: hopped out: {}", mc.player.getVehicle() == null);
		});
		then(20, mc -> mc.stop());
	}

	/** War Machines: build one round the Helm, then battle the bot machines (drive, fire, knock blocks off). */
	private static void machineCheckScript() {
		then(5, mc -> command(mc, "time set noon"));
		partyMode("machines", false, () -> {
			then(40, mc -> onServer(mc, server -> {
				var p = me(server);
				var level = p.level();
				net.minecraft.core.BlockPos helm = null;
				for (var pos : net.minecraft.core.BlockPos.betweenClosed(p.blockPosition().offset(-6, -3, -6), p.blockPosition().offset(6, 3, 6))) {
					if (level.getBlockState(pos).is(net.minecraft.world.level.block.Blocks.LODESTONE)) {
						helm = pos.immutable();
					}
				}
				log("machines: helm at {}", helm);
				for (int x = -2; x <= 2; x++) {
					for (int z = -3; z <= 3; z++) {
						if (x != 0 || z != 0) {
							level.setBlockAndUpdate(helm.offset(x, 0, z), (Math.abs(x) == 2 ? net.minecraft.world.level.block.Blocks.IRON_BLOCK
									: net.minecraft.world.level.block.Blocks.STONE_BRICKS).defaultBlockState());
						}
					}
				}
				level.setBlockAndUpdate(helm.offset(-1, 1, -3), net.minecraft.world.level.block.Blocks.BLAST_FURNACE.defaultBlockState());
				level.setBlockAndUpdate(helm.offset(1, 1, -3), net.minecraft.world.level.block.Blocks.BLAST_FURNACE.defaultBlockState());
				level.setBlockAndUpdate(helm.offset(-1, 1, 3), net.minecraft.world.level.block.Blocks.DISPENSER.defaultBlockState());
				level.setBlockAndUpdate(helm.offset(1, 1, 3), net.minecraft.world.level.block.Blocks.DISPENSER.defaultBlockState());
				level.setBlockAndUpdate(helm.offset(0, 1, 3), net.minecraft.world.level.block.Blocks.DROPPER.defaultBlockState());
				level.setBlockAndUpdate(helm.offset(-2, 1, 0), net.minecraft.world.level.block.Blocks.OBSIDIAN.defaultBlockState());
				level.setBlockAndUpdate(helm.offset(2, 1, 0), net.minecraft.world.level.block.Blocks.OBSIDIAN.defaultBlockState());
				p.teleportTo(level, helm.getX() + 6.5, helm.getY() + 4, helm.getZ() - 6.5, java.util.Set.of(), 45, 30, false);
			}));
			then(30, mc -> shot(mc, "machines-1-built"));
			then(5, mc -> onServer(mc, server -> pg("machines").fastForward(4 * 60 * 20 - 1)));
			then(60, mc -> {
				log("machines battle: {} | riding {}", pg("machines").debugState(), mc.player.getVehicle());
				mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_BACK);
			});
			then(20, mc -> shot(mc, "machines-2-riding"));
			then(5, mc -> mc.options.keyUp.setDown(true));
			then(40, mc -> {
				mc.options.keyUp.setDown(false);
				log("machines: drove to {} (speed {})", mc.player.getVehicle() == null ? "none" : mc.player.getVehicle().blockPosition(),
						mc.player.getVehicle() instanceof dev.rubymod.entity.WarMachineEntity w ? w.topSpeed() : 0);
				net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new dev.rubymod.net.Payloads.VehicleFire());
			});
			then(3, mc -> onServer(mc, server -> log("machines: shells and rockets in the air after firing: {}",
					server.getLevel(dev.rubymod.game.Duels.ARENA).getEntitiesOfClass(dev.rubymod.entity.RocketEntity.class, me(server).getBoundingBox().inflate(40)).size())));
			then(3, mc -> shot(mc, "machines-3-fire"));
			// Turn to face the bot and let it all fly for a few seconds.
			then(5, mc -> onServer(mc, server -> {
				var level = server.getLevel(dev.rubymod.game.Duels.ARENA);
				for (var m : level.getEntitiesOfClass(dev.rubymod.entity.WarMachineEntity.class, me(server).getBoundingBox().inflate(150), m -> m.bot)) {
					log("machines: bot {} has {} blocks, {} away", m.ownerName(), m.blockCount(), Math.round(m.distanceTo(me(server))));
				}
			}));
			for (int i = 0; i < 6; i++) {
				then(20, mc -> {
					var bot = mc.level.getEntitiesOfClass(dev.rubymod.entity.WarMachineEntity.class, mc.player.getBoundingBox().inflate(150),
							m -> m != mc.player.getVehicle()).stream().findFirst().orElse(null);
					if (bot != null) {
						var to = bot.position().subtract(mc.player.position());
						mc.player.setYRot((float) Math.toDegrees(Math.atan2(-to.x, to.z)));
						mc.player.setXRot(2);
					}
					net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new dev.rubymod.net.Payloads.VehicleFire());
				});
			}
			then(30, mc -> onServer(mc, server -> {
				var level = server.getLevel(dev.rubymod.game.Duels.ARENA);
				for (var m : level.getEntitiesOfClass(dev.rubymod.entity.WarMachineEntity.class, me(server).getBoundingBox().inflate(150), m -> true)) {
					log("machines: after the shooting, {} has {} blocks ({} / {})", m.ownerName(), m.blockCount(), Math.round(m.getHealth()), Math.round(m.getMaxHealth()));
				}
			}));
			then(5, mc -> onServer(mc, server -> {
				var level = server.getLevel(dev.rubymod.game.Duels.ARENA);
				for (var m : level.getEntitiesOfClass(dev.rubymod.entity.WarMachineEntity.class, me(server).getBoundingBox().inflate(150), m -> m.bot)) {
					int before = m.blockCount();
					dev.rubymod.game.Armor.hit(level, m, null, me(server), 60.0F);
					log("machines: hit bot {} with 60: blocks {} -> {}, health {}/{}", m.ownerName(), before, m.blockCount(), m.getHealth(), m.getMaxHealth());
				}
			}));
			then(100, mc -> {
				log("machines later: {}", pg("machines").debugState());
				shot(mc, "machines-4-battle");
			});
			// Wreck the bots: the round is won.
			then(5, mc -> onServer(mc, server -> {
				var level = server.getLevel(dev.rubymod.game.Duels.ARENA);
				for (var m : level.getEntitiesOfClass(dev.rubymod.entity.WarMachineEntity.class, me(server).getBoundingBox().inflate(150), m -> m.bot)) {
					for (int i = 0; i < 40 && m.isAlive(); i++) {
						dev.rubymod.game.Armor.hit(level, m, null, me(server), 200.0F);
					}
					log("machines: bot {} alive after a pounding: {}", m.ownerName(), m.isAlive());
				}
			}));
			then(40, mc -> {
				log("machines won: {}", pg("machines").debugState());
				shot(mc, "machines-5-won");
			});
		});
		then(40, mc -> mc.stop());
	}

	private static void partyScript(String only) {
		then(0, mc -> {
			command(mc, "time set noon");
			command(mc, "difficulty normal");
			command(mc, "gamemode survival @a");
		});
		then(20, mc -> {
			mc.gui.setScreen(new ModeScreen());
		});
		then(40, mc -> {
			shot(mc, "party-picker");
			mc.gui.setScreen(null);
		});
		if (only.isEmpty() || only.equals("gungame")) {
			partyMode("gungame", false, () -> {
				for (int i = 0; i < 2; i++) {
					then(20, mc -> onServer(mc, server -> {
						var player = me(server);
						var level = server.getLevel(dev.rubymod.game.Duels.ARENA);
						var bot = level.getEntitiesOfClass(dev.rubymod.entity.SoldierEntity.class, player.getBoundingBox().inflate(90)).stream().findFirst();
						bot.ifPresent(b -> b.hurtServer(level, player.damageSources().playerAttack(player), 1000));
						log("gungame after a bot kill: {}", pg("gungame").debugState());
					}));
				}
				then(30, mc -> shot(mc, "party-gungame-level"));
			});
		}
		if (only.isEmpty() || only.equals("hideseek")) {
			partyMode("hideseek", true, () -> {
				then(5, mc -> onServer(mc, server -> {
					pg("hideseek").forceTeam(me(server), 0);
					pg("hideseek").forceTeam(partyBuddy(server), 1);
					var pos = new net.minecraft.core.BlockPos(-45005, 65, -5);
					dev.rubymod.game.party.PartyGames.onUseBlock(me(server), pos, net.minecraft.world.item.ItemStack.EMPTY, pos);
					log("hider disguised: {}", pg("hideseek").debugState());
				}));
				then(70, mc -> {
					mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_BACK);
				});
				then(20, mc -> shot(mc, "party-hideseek-disguise"));
				then(5, mc -> onServer(mc, server -> pg("hideseek").fastForward(40 * 20 - 1)));
				then(10, mc -> onServer(mc, server -> {
					dev.rubymod.game.Rules.canHurt(partyBuddy(server), me(server));
					log("after the seeker's hit: {}", pg("hideseek").debugState());
				}));
				then(20, mc -> shot(mc, "party-hideseek-found"));
			});
		}
		if (only.isEmpty() || only.equals("infection")) {
			partyMode("infection", true, () -> {
				then(5, mc -> onServer(mc, server -> {
					pg("infection").forceTeam(me(server), 0);
					pg("infection").forceTeam(partyBuddy(server), 1);
				}));
				then(30, mc -> shot(mc, "party-infection-survivor"));
				then(160, mc -> onServer(mc, server -> {
					var buddy = partyBuddy(server);
					me(server).hurtServer(me(server).level(), buddy.damageSources().playerAttack(buddy), 1000);
					log("after the bite: {}", pg("infection").debugState());
				}));
				then(30, mc -> shot(mc, "party-infection-end"));
			});
		}
		if (only.isEmpty() || only.equals("ctf")) {
			partyMode("ctf", true, () -> {
				then(5, mc -> onServer(mc, server -> {
					pg("ctf").forceTeam(me(server), 0);
					pg("ctf").forceTeam(partyBuddy(server), 1);
				}));
				then(20, mc -> shot(mc, "party-ctf-base"));
				then(5, mc -> onServer(mc, server -> pg("ctf").fastForward(20 * 20 - 1)));
				then(10, mc -> command(mc, "execute as @p at @s run tp @s -59999.5 67 43.5 180 20"));
				then(20, mc -> {
					log("at the blue flag: {} head {}", pg("ctf").debugState(), mc.player.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.HEAD));
					shot(mc, "party-ctf-carrying");
				});
				then(5, mc -> command(mc, "execute as @p at @s run tp @s -59999.5 67 -40.5 0 20"));
				then(20, mc -> log("back home: {}", pg("ctf").debugState()));
			});
		}
		if (only.isEmpty() || only.equals("koth")) {
			partyMode("koth", false, () -> {
				then(5, mc -> command(mc, "execute as @p at @s run tp @s -54999.5 68 0.5 0 10"));
				then(120, mc -> {
					log("koth on the hill: {}", pg("koth").debugState());
					shot(mc, "party-koth-hill");
				});
			});
		}
		if (only.isEmpty() || only.equals("tanks")) {
			partyMode("tanks", true, () -> {
				for (int i = 0; i < 8; i++) {
					then(100, mc -> onServer(mc, server -> {
						log("tanks building: {} | slowest tick {} ms", pg("tanks").debugState(), maxTickMs(server));
						pg("tanks").skipLobby();
					}));
				}
				then(160, mc -> {
					log("tanks: riding {} | {}", mc.player.getVehicle(), pg("tanks").debugState());
					shot(mc, "party-tanks-ride");
				});
				// Bullets can't reach someone inside a tank.
				then(5, mc -> onServer(mc, server -> {
					var me = me(server);
					var buddy = partyBuddy(server);
					float before = me.getHealth();
					me.hurtServer(me.level(), dev.rubymod.registry.ModDamage.source(me.level(), dev.rubymod.registry.ModDamage.BULLET, buddy, buddy), 6.0F);
					log("tank crew shot with a bullet: riding {} health {} -> {}", me.getVehicle() != null, before, me.getHealth());
				}));
				// A crater in the arena: the next round's rebuild should fill it, without freezing the server.
				then(5, mc -> onServer(mc, server -> {
					var level = server.getLevel(dev.rubymod.game.Duels.ARENA);
					var p = new net.minecraft.core.BlockPos(me(server).getBlockX() + 20, dev.rubymod.game.Duels.GROUND + 1, me(server).getBlockZ() + 20);
					level.setBlock(p.below(), net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 3);
					level.setBlock(p.above(), net.minecraft.world.level.block.Blocks.GOLD_BLOCK.defaultBlockState(), 3);
					tankMark = p;
					maxTickMs(server);
					pg("tanks").queueBuild();
				}));
				then(200, mc -> onServer(mc, server -> {
					var level = server.getLevel(dev.rubymod.game.Duels.ARENA);
					log("tanks rebuilt: crater filled {}, gold gone {}, slowest tick {} ms",
							!level.getBlockState(tankMark.below()).isAir(), level.getBlockState(tankMark.above()).isAir(), maxTickMs(server));
				}));
			});
		}
		if (only.isEmpty() || only.equals("air")) {
			partyMode("air", true, () -> {
				then(100, mc -> {
					log("air: riding {} | {}", mc.player.getVehicle(), pg("air").debugState());
					shot(mc, "party-air-runway");
				});
				then(5, mc -> onServer(mc, server -> {
					var level = server.getLevel(dev.rubymod.game.Duels.ARENA);
					log("AA guns: {}", level.getEntitiesOfClass(dev.rubymod.entity.HeavyAAGunEntity.class, me(server).getBoundingBox().inflate(400)).size());
				}));
				then(5, mc -> onServer(mc, server -> {
					var level = server.getLevel(dev.rubymod.game.Duels.ARENA);
					java.util.Map<String, Integer> found = new java.util.TreeMap<>();
					for (int x = -30; x <= 30; x++) {
						for (int z = -60; z <= 60; z++) {
							for (int y = 1; y <= 30; y++) {
								var st = level.getBlockState(new net.minecraft.core.BlockPos(-82000 + x, dev.rubymod.game.Duels.GROUND + y, z));
								if (!st.isAir()) {
									found.merge(st.getBlock().getName().getString() + " y+" + y + " x" + x / 10 * 10 + " z" + z / 10 * 10, 1, Integer::sum);
								}
							}
						}
					}
					log("blocks over the middle: {}", found);
					log("entities near the middle: {}", level.getEntities((net.minecraft.world.entity.Entity) null, new net.minecraft.world.phys.AABB(-82030, 60, -60, -81970, 110, 60), e -> true));
				}));
				// Take off: full throttle down the runway, then pull up.
				then(5, mc -> {
					mc.player.setXRot(0);
					mc.options.keyUp.setDown(true);
				});
				for (int i = 0; i < 14; i++) {
					int n = i;
					then(20, mc -> {
						if (n == 8) {
							mc.player.setXRot(-20);
						}
						var a2 = aircraft(mc);
						log("takeoff {}: {}", n, a2 == null ? "not in an aircraft, at " + mc.player.blockPosition()
								: "y " + Math.round(a2.getY()) + " z " + Math.round(a2.getZ()) + " speed " + String.format("%.2f", a2.speed()) + " throttle "
										+ String.format("%.2f", a2.throttle()));
					});
				}
				then(5, mc -> {
					mc.options.keyUp.setDown(false);
					shot(mc, "party-air-flying");
				});
				// Fly off the edge: five seconds to turn back, then you're out.
				// The edge of the battle, on foot so the camera stays put: a wall, then the ceiling.
				then(5, mc -> onServer(mc, server -> {
					var me = me(server);
					me.stopRiding();
					me.setNoGravity(true);
					me.teleportTo(-82000 + 575, 120, -100);
				}));
				then(160, mc -> {
					mc.player.setYRot(-90);
					mc.player.setXRot(0);
				});
				then(10, mc -> logPanels(mc, "party-air-wall"));
				then(5, mc -> onServer(mc, server -> me(server).teleportTo(-82000, dev.rubymod.game.Duels.GROUND + 1 + 120, 100)));
				then(100, mc -> {
					mc.player.setYRot(0);
					mc.player.setXRot(-55);
				});
				then(10, mc -> logPanels(mc, "party-air-ceiling"));
				then(5, mc -> onServer(mc, server -> {
					var me = me(server);
					me.setNoGravity(false);
					me.teleportTo(-82000 + 680, 140, 0);
				}));
				then(40, mc -> logPanels(mc, "party-air-edge"));
				then(90, mc -> log("after leaving the area: {} health {}", pg("air").debugState(), mc.player.getHealth()));
			});
		}
		if (only.isEmpty() || only.equals("skyrace")) {
			partyMode("skyrace", false, () -> {
				then(160, mc -> shot(mc, "party-skyrace-go"));
				for (int i = 0; i < 24; i++) {
					int ring = i % 12;
					int[] heights = {10, 15, 20, 14, 9, 16, 22, 17, 11, 18, 13, 8};
					double a = Math.toRadians(15 + ring * 30);
					double cx = -70000 + 0.5 + Math.cos(a) * 50;
					double cy = dev.rubymod.game.Duels.GROUND + heights[ring];
					double cz = 0.5 + Math.sin(a) * 34;
					double tx = -Math.sin(a) * 50;
					double tz = Math.cos(a) * 34;
					double len = Math.sqrt(tx * tx + tz * tz);
					double fx = tx / len;
					double fz = tz / len;
					then(2, mc -> command(mc, String.format(java.util.Locale.ROOT, "execute as @p at @s run tp @s %.2f %.2f %.2f", cx - fx * 1.5, cy - 0.9, cz - fz * 1.5)));
					then(2, mc -> command(mc, String.format(java.util.Locale.ROOT, "execute as @p at @s run tp @s %.2f %.2f %.2f", cx + fx * 1.5, cy - 0.9, cz + fz * 1.5)));
				}
				then(20, mc -> {
					log("skyrace after the course: {}", pg("skyrace").debugState());
					shot(mc, "party-skyrace-finish");
				});
				// The next round is an elytra race (run the clock out on this one).
				then(5, mc -> onServer(mc, server -> pg("skyrace").fastForward(3 * 60 * 20 - 1)));
				then(260, mc -> onServer(mc, server -> {
					log("skyrace before round 2: {}", pg("skyrace").debugState());
					pg("skyrace").skipLobby();
				}));
				then(60, mc -> {
					log("round 2: {} chest {}", pg("skyrace").debugState(), mc.player.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST));
					shot(mc, "party-skyrace-tower");
				});
				then(60, mc -> command(mc, "execute as @p at @s run tp @s ~ ~ ~-8 180 10"));
				then(25, mc -> {
					log("off the tower: fall flying {}, minimap race data {}", mc.player.isFallFlying(), ClientState.race != null);
					shot(mc, "party-skyrace-glide");
				});
				// Then a boat race on the ice track.
				then(5, mc -> onServer(mc, server -> pg("skyrace").fastForward(3 * 60 * 20 - 1)));
				then(260, mc -> onServer(mc, server -> pg("skyrace").skipLobby()));
				then(70, mc -> {
					log("round 3: {} riding {}", pg("skyrace").debugState(), mc.player.getVehicle());
					shot(mc, "party-skyrace-boats");
				});
				then(60, mc -> {
					log("go: at {}", mc.player.position());
					mc.options.keyUp.setDown(true);
				});
				then(100, mc -> {
					log("after 5s of W: at {} riding {} | {}", mc.player.position(), mc.player.getVehicle(), pg("skyrace").debugState());
					shot(mc, "party-skyrace-boating");
					mc.options.keyUp.setDown(false);
					mc.options.keyShift.setDown(true);
				});
				then(10, mc -> {
					mc.options.keyShift.setDown(false);
					log("climbed out: riding {}", mc.player.getVehicle());
				});
				then(60, mc -> log("2s later: riding {} at {}", mc.player.getVehicle(), mc.player.position()));
			});
		}
		if (only.isEmpty() || only.equals("build")) {
			partyMode("build", true, () -> {
				then(20, mc -> onServer(mc, server -> {
					var player = me(server);
					log("build: TNT allowed {}, oak planks allowed {}, rifle allowed {}",
							pg("build").allowsItemUse(player, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.TNT)),
							pg("build").allowsItemUse(player, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.OAK_PLANKS)),
							pg("build").allowsItemUse(player, new net.minecraft.world.item.ItemStack(dev.rubymod.registry.ModItems.ARR_RIFLE)));
					var level = server.getLevel(dev.rubymod.game.Duels.ARENA);
					for (int y = 0; y < 5; y++) {
						level.setBlock(player.blockPosition().offset(2, y, 2), net.minecraft.world.level.block.Blocks.GOLD_BLOCK.defaultBlockState(), 3);
					}
				}));
				then(20, mc -> shot(mc, "party-build-building"));
				then(5, mc -> onServer(mc, server -> pg("build").fastForward(5 * 60 * 20 - 1)));
				then(260, mc -> onServer(mc, server -> {
					var player = me(server);
					pg("build").allowsItemUse(player, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.WOOL.pick(net.minecraft.world.item.DyeColor.GREEN)));
					log("voted on plot 2: {}", pg("build").debugState());
				}));
				then(10, mc -> shot(mc, "party-build-voting"));
				then(260, mc -> {
					log("build results: {}", pg("build").debugState());
					shot(mc, "party-build-results");
				});
			});
		}
		if (only.isEmpty() || only.equals("rush")) {
			partyMode("rush", false, () -> {
				then(20, mc -> shot(mc, "party-rush-drop"));
				then(260, mc -> {
					log("rush landed: {} at {}", pg("rush").debugState(), mc.player.blockPosition());
					shot(mc, "party-rush-landed");
				});
				then(5, mc -> onServer(mc, server -> pg("rush").fastForward(60 * 20 + 7 * 60 * 20 - 40)));
				then(80, mc -> {
					log("rush zone closed: health {} {}", mc.player.getHealth(), pg("rush").debugState());
					shot(mc, "party-rush-zone");
				});
				then(5, mc -> onServer(mc, server -> {
					me(server).hurtServer(me(server).level(), me(server).damageSources().generic(), 1000);
					log("rush after going down: {}", pg("rush").debugState());
				}));
				then(20, mc -> shot(mc, "party-rush-out"));
			});
		}
	}

	/** Co-op Horde with a stand-in teammate: scaling, revive, rewards, the cache, fog, air raid, Second Wind. */	/** Co-op Horde with a stand-in teammate: scaling, revive, rewards, the cache, fog, air raid, Second Wind. */
	private static void hordePlusScript() {
		then(0, mc -> {
			for (String line : dev.rubymod.game.Horde.scalingTable()) {
				log("scale {}", line);
			}
			command(mc, "time set noon");
			command(mc, "difficulty normal");
			command(mc, "gamemode survival @a");
		});
		then(20, mc -> command(mc, "execute as @p run play horde normal"));
		then(40, mc -> onServer(mc, server -> {
			var arena = server.getLevel(dev.rubymod.game.Duels.ARENA);
			buddy = net.fabricmc.fabric.api.entity.FakePlayer.get(arena,
					new com.mojang.authlib.GameProfile(java.util.UUID.fromString("00000000-0000-0000-0000-0000000b0d1e"), "Buddy"));
			dev.rubymod.game.Horde.addTestFighter(buddy);
			log("with buddy: {}", dev.rubymod.game.Horde.debugState());
		}));
		then(10, mc -> {
			command(mc, "effect give @a minecraft:resistance infinite 255 true");
			command(mc, "execute as @p at @s run tp @s -20003.5 66 4.5 -135 15");
			onServer(mc, server -> dev.rubymod.game.Horde.skipWait());
		});
		then(60, mc -> {
			log("wave 1: {}", dev.rubymod.game.Horde.debugState());
			shot(mc, "plus-cache");
		});
		// Buddy goes down; we crouch next to them to bring them back.
		then(10, mc -> onServer(mc, server -> {
			buddy.teleportTo(-20004.5, 66, 6.5);
			dev.rubymod.game.Horde.knockDown(buddy);
			log("buddy down: {}", dev.rubymod.game.Horde.debugState());
		}));
		then(5, mc -> command(mc, "execute as @p at @s run tp @s -20003.5 66 4.5 -60 30"));
		then(20, mc -> shot(mc, "plus-down"));
		then(5, mc -> mc.options.keyShift.setDown(true));
		then(30, mc -> shot(mc, "plus-reviving"));
		then(50, mc -> {
			mc.options.keyShift.setDown(false);
			log("after revive: {}", dev.rubymod.game.Horde.debugState());
		});
		// Let raiders reach the cache for a while (we stand back in a tower).
		then(5, mc -> command(mc, "execute as @p at @s run tp @s -19971.5 72 29.5 135 25"));
		then(500, mc -> {
			log("cache under attack: {}", dev.rubymod.game.Horde.debugState());
			shot(mc, "plus-raiders");
		});
		// Clear the wave: rubies for the team.
		then(5, mc -> command(mc, "kill @e[tag=rubymod_horde,type=!minecraft:text_display]"));
		then(30, mc -> command(mc, "kill @e[tag=rubymod_horde,type=!minecraft:text_display]"));
		then(30, mc -> command(mc, "kill @e[tag=rubymod_horde,type=!minecraft:text_display]"));
		then(30, mc -> command(mc, "kill @e[tag=rubymod_horde,type=!minecraft:text_display]"));
		then(40, mc -> {
			log("cleared: {} screen {}", dev.rubymod.game.Horde.debugState(), mc.gui.screen());
			shot(mc, "plus-cleared");
		});
		// Open the Armory and buy a turret and some walls.
		then(5, mc -> mc.player.connection.sendCommand("horde shop"));
		then(20, mc -> {
			log("shop open: {}", mc.gui.screen());
			shot(mc, "plus-shop");
		});
		then(5, mc -> {
			net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new dev.rubymod.net.MorePayloads.HordeBuy("turret"));
			net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new dev.rubymod.net.MorePayloads.HordeBuy("walls"));
			net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new dev.rubymod.net.MorePayloads.HordeBuy("tank"));
		});
		then(20, mc -> {
			log("bought: {} | {}", dev.rubymod.game.Horde.debugState(), inventorySummary(mc));
			shot(mc, "plus-shop-after");
			mc.gui.setScreen(null);
		});
		// Fog wave.
		then(5, mc -> onServer(mc, server -> dev.rubymod.game.Horde.jumpTo(server, 4)));
		then(5, mc -> command(mc, "execute as @p at @s run tp @s -20000.5 66 -4.5 180 5"));
		then(260, mc -> {
			log("fog wave: {} darkness {}", dev.rubymod.game.Horde.debugState(), mc.player.hasEffect(net.minecraft.world.effect.MobEffects.DARKNESS));
			shot(mc, "plus-fog");
		});
		// Air raid.
		then(5, mc -> {
			mc.gui.setScreen(null);
			onServer(mc, server -> dev.rubymod.game.Horde.jumpTo(server, 7));
		});
		then(140, mc -> {
			var heli = mc.level.getEntitiesOfClass(dev.rubymod.entity.AircraftEntity.class, mc.player.getBoundingBox().inflate(80));
			log("air raid: {} gunships {} skyhammer {}", dev.rubymod.game.Horde.debugState(), heli.size(),
					mc.player.getInventory().contains(new net.minecraft.world.item.ItemStack(dev.rubymod.registry.ModItems.SKYHAMMER)));
			if (!heli.isEmpty()) {
				var h = heli.get(0);
				var to = h.position().subtract(mc.player.getEyePosition());
				mc.player.setYRot((float) Math.toDegrees(Math.atan2(-to.x, to.z)));
				mc.player.setXRot((float) -Math.toDegrees(Math.atan2(to.y, Math.sqrt(to.x * to.x + to.z * to.z))));
			}
		});
		then(10, mc -> shot(mc, "plus-airraid"));
		then(100, mc -> log("after 5s of air raid: health {} {}", mc.player.getHealth(), dev.rubymod.game.Horde.debugState()));
		// Brutes, with two players.
		then(5, mc -> onServer(mc, server -> dev.rubymod.game.Horde.jumpTo(server, 5)));
		then(200, mc -> {
			log("brute wave: {}", dev.rubymod.game.Horde.debugState());
			var brutes = mc.level.getEntitiesOfClass(net.minecraft.world.entity.monster.Ravager.class, mc.player.getBoundingBox().inflate(90));
			log("brutes {}", brutes.size());
			shot(mc, "plus-brute");
		});
		// Everyone down: one Second Wind, then game over.
		then(5, mc -> onServer(mc, server -> {
			dev.rubymod.game.Horde.knockDown(buddy);
			dev.rubymod.game.Horde.knockDown(server.getPlayerList().getPlayers().get(0));
			log("team down: {}", dev.rubymod.game.Horde.debugState());
		}));
		then(80, mc -> log("after second wind: {} mode {}", dev.rubymod.game.Horde.debugState(), mc.gameMode.getPlayerMode()));
		then(5, mc -> onServer(mc, server -> {
			dev.rubymod.game.Horde.knockDown(server.getPlayerList().getPlayers().get(0));
			log("down again: {}", dev.rubymod.game.Horde.debugState());
		}));
		then(30, mc -> shot(mc, "plus-gameover"));
		then(240, mc -> log("end: {} in {}", dev.rubymod.game.Horde.debugState(), mc.player.level().dimension().identifier()));
	}

	/** Stand in the Horde outpost (unkillable) and watch the enemies come: where they are, what they are. */
	private static void hordeFightScript() {
		then(0, mc -> {
			command(mc, "time set noon");
			command(mc, "difficulty normal");
			command(mc, "gamemode survival @a");
		});
		then(20, mc -> command(mc, "execute as @p run play horde"));
		then(40, mc -> {
			command(mc, "effect give @a minecraft:resistance infinite 255 true");
			command(mc, "effect give @a minecraft:regeneration infinite 5 true");
			command(mc, "execute as @p at @s run tp @s -20000.5 66 -4.5 180 5");
		});
		for (int i = 0; i < 8; i++) {
			int n = i;
			then(100, mc -> {
				var c = new net.minecraft.world.phys.Vec3(-20000.5, 65, 0.5);
				var mobs = mc.level.getEntitiesOfClass(net.minecraft.world.entity.Mob.class, new net.minecraft.world.phys.AABB(c, c).inflate(70));
				java.util.Map<String, Integer> kinds = new java.util.TreeMap<>();
				double near = 999;
				for (var m : mobs) {
					kinds.merge(m.getType().getDescriptionId().replace("entity.minecraft.", "").replace("entity.rubymod.", ""), 1, Integer::sum);
					near = Math.min(near, m.position().distanceTo(mc.player.position()));
				}
				log("t={}s health {} mobs {} closest {}m", (n + 1) * 5, mc.player.getHealth(), kinds, Math.round(near));
				shot(mc, "fight-" + n);
			});
		}
	}

	/** The hub, the game picker, a few waves of Co-op Horde, going down, and back to Ruby Wars with your things. */
	private static void hubScript() {
		then(0, mc -> {
			command(mc, "time set noon");
			command(mc, "weather clear");
			command(mc, "give @p minecraft:diamond 5");
			log("difficulty {}", mc.level.getDifficulty());
		});
		then(20, mc -> log("before: {}", inventorySummary(mc)));
		then(5, mc -> command(mc, "execute as @p run hub"));
		then(80, mc -> {
			log("in hub: {}", inventorySummary(mc));
			shot(mc, "hub-arrive");
		});
		then(5, mc -> command(mc, "execute as @p at @s run tp @s 0.5 101 4.5 180 -8"));
		then(60, mc -> shot(mc, "hub-wide"));
		then(5, mc -> mc.gui.setScreen(new ModeScreen()));
		then(30, mc -> shot(mc, "hub-picker"));
		then(5, mc -> mc.gui.setScreen(null));
		// Walk into the Horde portal.
		then(5, mc -> command(mc, "execute as @p at @s run tp @s 7.5 101 -13.5 180 0"));
		then(60, mc -> {
			log("horde: {}", inventorySummary(mc));
			shot(mc, "horde-arrive");
		});
		then(5, mc -> command(mc, "execute as @p at @s run tp @s ~ ~ ~ 0 10"));
		then(200, mc -> shot(mc, "horde-wave1"));
		then(60, mc -> {
			log("wave mobs: {}", mc.level.getEntitiesOfClass(net.minecraft.world.entity.Mob.class, mc.player.getBoundingBox().inflate(80)).size());
			shot(mc, "horde-wave1b");
		});
		then(5, mc -> command(mc, "kill @e[tag=rubymod_horde]"));
		then(60, mc -> command(mc, "kill @e[tag=rubymod_horde]"));
		then(60, mc -> command(mc, "kill @e[tag=rubymod_horde]"));
		then(60, mc -> command(mc, "kill @e[tag=rubymod_horde]"));
		then(40, mc -> {
			log("after wave 1: {}", inventorySummary(mc));
			shot(mc, "horde-cleared");
		});
		then(5, mc -> command(mc, "execute as @p at @s run tp @s -20000.5 75 -20 0 30"));
		then(340, mc -> shot(mc, "horde-wave2"));
		then(5, mc -> command(mc, "execute as @p at @s run tp @s -20000.5 66 0 0 0"));
		then(5, mc -> command(mc, "kill @p"));
		then(40, mc -> {
			log("down: {}", inventorySummary(mc));
			shot(mc, "horde-gameover");
		});
		then(240, mc -> {
			log("after game over: {}", inventorySummary(mc));
			shot(mc, "hub-back");
		});
		then(5, mc -> command(mc, "execute as @p run play rubywars"));
		then(80, mc -> {
			log("back in Ruby Wars: {}", inventorySummary(mc));
			shot(mc, "rubywars-back");
		});
	}

	/** A camera tour of the Ruby Wars map (run on a world made with the Ruby Wars Map type). */
	private static void mapTourScript() {
		then(0, mc -> {
			command(mc, "time set noon");
			command(mc, "weather clear");
			command(mc, "gamemode spectator @a");
		});
		String[][] stops = {
				{"crater", "0 100 -175 0 25"},
				{"crater-floor", "20 70 20 135 5"},
				{"mountains", "160 105 160 -135 10"},
				{"pass", "300 90 300 -135 15"},
				{"home-green", "250 90 250 45 15"},
				{"home-pine", "-250 90 250 135 15"},
				{"home-desert", "-250 90 -250 -135 15"},
				{"home-snow", "250 90 -250 -45 15"},
				{"river", "420 75 -30 -90 15"},
				{"coast", "0 95 650 0 15"},
				{"high", "300 220 300 -135 40"},
		};
		for (String[] stop : stops) {
			then(10, mc -> command(mc, "tp @p " + stop[1]));
			then(160, mc -> {
				log("at {}: {}", stop[0], mc.level.getChunkSource().gatherStats());
				shot(mc, "map-" + stop[0]);
			});
		}
	}

	// ----- Scripts -----

	private static void buildScript(String mode) {
		at = 40;
		then(0, mc -> {
			command(mc, "gamerule send_command_feedback false");
			command(mc, "gamerule sendCommandFeedback false");
		});
		if (mode.equals("fixes")) {
			final double[] saved = new double[3];
			then(0, mc -> {
				command(mc, "gamemode survival @a");
				command(mc, "difficulty normal");
			});
			then(900, mc -> onServer(mc, server -> log("after first-time builds: tick max {} ms avg {} ms", maxTickMs(server),
					server.getAverageTickTimeNanos() / 1_000_000)));
			then(20, mc -> {
				saved[0] = mc.player.getX();
				saved[1] = mc.player.getY();
				saved[2] = mc.player.getZ();
				command(mc, "execute as @p run hub");
			});
			then(60, mc -> onServer(mc, server -> {
				// Someone builds right where we left off.
				var level = server.overworld();
				var at = net.minecraft.core.BlockPos.containing(saved[0], saved[1], saved[2]);
				for (int y = 0; y < 4; y++) {
					level.setBlock(at.above(y), net.minecraft.world.level.block.Blocks.STONE.defaultBlockState(), 3);
				}
				log("built stone at {}", at.toShortString());
			}));
			then(10, mc -> command(mc, "execute as @p run play rubywars"));
			then(60, mc -> onServer(mc, server -> {
				var me = me(server);
				var feet = me.blockPosition();
				log("back in Ruby Wars at y {} (left at {}): feet {} head {}, in wall {}", me.getY(), saved[1],
						me.level().getBlockState(feet).getBlock(), me.level().getBlockState(feet.above()).getBlock(), me.isInWall());
			}));
			then(10, mc -> command(mc, "execute as @p run play horde"));
			then(60, mc -> log("horde countdown: {}", dev.rubymod.game.Horde.debugState()));
			then(5, mc -> mc.player.connection.sendCommand("horde ready"));
			for (int i = 0; i < 8; i++) {
				then(40, mc -> log("after ready: {}", dev.rubymod.game.Horde.debugState()));
			}
			then(5, mc -> command(mc, "kill @e[tag=rubymod_horde,type=!minecraft:text_display]"));
			then(30, mc -> command(mc, "kill @e[tag=rubymod_horde,type=!minecraft:text_display]"));
			then(30, mc -> command(mc, "kill @e[tag=rubymod_horde,type=!minecraft:text_display]"));
			then(30, mc -> command(mc, "kill @e[tag=rubymod_horde,type=!minecraft:text_display]"));
			then(30, mc -> {
				log("break: {} screen {}", dev.rubymod.game.Horde.debugState(), mc.gui.screen());
				shot(mc, "fixes-break");
			});
			then(200, mc -> log("still the break 10s later: {}", dev.rubymod.game.Horde.debugState()));
			then(5, mc -> mc.player.connection.sendCommand("horde ready"));
			then(140, mc -> log("after ready again (wave 2 should have started): {}", dev.rubymod.game.Horde.debugState()));
			then(20, mc -> {
				log("done");
				mc.stop();
			});
			return;
		}
		if (mode.equals("extras")) {
			extrasScript();
			then(20, mc -> {
				log("done");
				mc.stop();
			});
			return;
		}
		if (mode.startsWith("party")) {
			partyScript(mode.length() > 5 ? mode.substring(6) : "");
			then(20, mc -> {
				log("done");
				mc.stop();
			});
			return;
		}
		if (mode.equals("rift")) {
			riftScript();
			return;
		}
		if (mode.equals("freeroam")) {
			freeRoamScript();
			then(20, mc -> {
				log("done");
				mc.stop();
			});
			return;
		}
		if (mode.equals("riftgunmen")) {
			// One gunman of each rank, 14 blocks away, 10 seconds each: how much damage do they do?
			then(0, mc -> {
				command(mc, "time set noon");
				command(mc, "gamemode survival @a");
				command(mc, "difficulty normal");
				command(mc, "tp @p ~ ~ ~ 0 5");
			});
			then(300, mc -> log("world ready"));
			for (int act = 1; act <= 3; act++) {
				int a = act;
				float[] taken = new float[1];
				int[] hits = new int[1];
				net.minecraft.world.entity.Mob[] gunman = new net.minecraft.world.entity.Mob[1];
				then(5, mc -> onServer(mc, server -> {
					var me = me(server);
					me.setHealth(me.getMaxHealth());
					var level = (net.minecraft.server.level.ServerLevel) me.level();
					gunman[0] = dev.rubymod.game.rift.RiftEnemies.testGunman(level, me.blockPosition().south(14), a);
					level.addFreshEntity(gunman[0]);
					gunman[0].setTarget(me);
				}));
				for (int t = 0; t < 200; t++) {
					int tick = t;
					then(1, mc -> onServer(mc, server -> {
						var me = me(server);
						gunman[0].setTarget(me);
						float lost = me.getMaxHealth() - me.getHealth();
						if (lost > 0) {
							taken[0] += lost;
							hits[0]++;
							me.setHealth(me.getMaxHealth());
						}
					}));
					if (a == 1 && t == 15) {
						then(0, mc -> shot(mc, "gunman-laser"));
					}
				}
				then(1, mc -> onServer(mc, server -> {
					log("act {}: {} ({} hp) did {} damage ({} hits) in 10 s", a, gunman[0].getCustomName().getString(), gunman[0].getMaxHealth(),
							taken[0], hits[0]);
					gunman[0].discard();
				}));
			}
			then(20, mc -> {
				log("done");
				mc.stop();
			});
			return;
		}
		if (mode.equals("riftfixes")) {
			then(0, mc -> {
				command(mc, "time set noon");
				command(mc, "difficulty normal");
				command(mc, "gamemode survival @a");
			});
			then(20, mc -> command(mc, "execute as @p run play rift"));
			then(160, mc -> command(mc, "effect give @a minecraft:resistance infinite 255 true"));
			then(5, mc -> onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "start")));
			then(30, mc -> net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(
					new dev.rubymod.net.MorePayloads.RiftChoice("vote", riftOpenNode())));
			then(200, mc -> onServer(mc, server -> {
				var level = (net.minecraft.server.level.ServerLevel) me(server).level();
				long glowing = level.getEntities((net.minecraft.world.entity.Entity) null, me(server).getBoundingBox().inflate(80),
						e -> e.entityTags().contains(dev.rubymod.game.rift.Rift.TAG) && e instanceof net.minecraft.world.entity.LivingEntity l
								&& l.hasEffect(net.minecraft.world.effect.MobEffects.GLOWING)).size();
				log("fight start: {} | glowing {}", dev.rubymod.game.rift.Rift.debugState(), glowing);
			}));
			// Free ammo: empty the gun, no ammo in the bag, reload.
			then(5, mc -> onServer(mc, server -> {
				var me = me(server);
				for (int i = 0; i < me.getInventory().getContainerSize(); i++) {
					var st = me.getInventory().getItem(i);
					if (st.getItem() instanceof dev.rubymod.gun.GunItem && me.getInventory().getSelectedSlot() != i) {
						continue;
					}
					if (st.getItem() instanceof dev.rubymod.gun.GunItem) {
						st.set(dev.rubymod.registry.ModComponents.AMMO, 0);
					}
				}
				for (int k = 0; k < me.getInventory().getContainerSize(); k++) {
					var st = me.getInventory().getItem(k);
					if (st.is(dev.rubymod.registry.ModItems.LIGHT_AMMO) || st.is(dev.rubymod.registry.ModItems.HEAVY_AMMO)) {
						st.setCount(0);
					}
				}
				log("held {} ammo {} | reserve heavy {} light {}", me.getMainHandItem(), dev.rubymod.gun.GunItem.ammo(me.getMainHandItem()),
						me.getInventory().countItem(dev.rubymod.registry.ModItems.HEAVY_AMMO), me.getInventory().countItem(dev.rubymod.registry.ModItems.LIGHT_AMMO));
				dev.rubymod.gun.Gunfire.startReload(me);
				try {
					var f = dev.rubymod.gun.Gunfire.class.getDeclaredField("RELOADS");
					f.setAccessible(true);
					log("reloading? {} | free ammo {} | slot {}", ((java.util.Map<?, ?>) f.get(null)).get(me.getUUID()), dev.rubymod.gun.Gunfire.freeAmmo(me),
							me.getInventory().getSelectedSlot());
				} catch (ReflectiveOperationException e) {
					log("no field {}", e);
				}
			}));
			for (int k = 0; k < 20; k++) {
				then(10, mc -> onServer(mc, server -> log("reload tick: time {} avg tick {} ms max {} ms ammo {} slot {} held {}", me(server).level().getGameTime(), server.getAverageTickTimeNanos() / 1_000_000, maxTickMs(server), dev.rubymod.gun.GunItem.ammo(me(server).getMainHandItem()),
						me(server).getInventory().getSelectedSlot(), me(server).getMainHandItem())));
			}
			then(20, mc -> onServer(mc, server -> log("after reload: ammo {}", dev.rubymod.gun.GunItem.ammo(me(server).getMainHandItem()))));
			// More max health: arrives full.
			then(5, mc -> onServer(mc, server -> {
				log("health before {} / {}", me(server).getHealth(), me(server).getMaxHealth());
				dev.rubymod.game.rift.Rift.testSkip(server, "titan_blood");
			}));
			then(10, mc -> onServer(mc, server -> log("health after {} / {}", me(server).getHealth(), me(server).getMaxHealth())));
			then(5, mc -> {
				mc.gui.setScreen(null);
				mc.gui.setScreen(new net.minecraft.client.gui.screens.inventory.InventoryScreen(mc.player));
			});
			then(20, mc -> shot(mc, "riftfix-inventory"));
			then(5, mc -> mc.gui.setScreen(null));
			// The merchant.
			then(5, mc -> onServer(mc, server -> {
				dev.rubymod.game.rift.Rift.testSkip(server, "clear");
			}));
			then(100, mc -> onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "room:SHOP")));
			for (int i = 0; i < 20; i++) {
				then(20, mc -> {});
			}
			then(200, mc -> {
				log("shop: {} | screen {} | last {}", dev.rubymod.game.rift.Rift.debugState(), mc.gui.screen(),
						dev.rubymod.client.rift.RiftClient.lastScreen == null ? null : dev.rubymod.client.rift.RiftClient.lastScreen.lines());
				dev.rubymod.client.rift.RiftClient.reopen();
			});
			then(30, mc -> shot(mc, "riftfix-shop"));
			then(5, mc -> {
				mc.gui.setScreen(null);
				onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "room:REST"));
			});
			for (int i = 0; i < 20; i++) {
				then(20, mc -> {});
			}
			then(200, mc -> {
				log("arsenal: {} | screen {} | last {}", dev.rubymod.game.rift.Rift.debugState(), mc.gui.screen(),
						dev.rubymod.client.rift.RiftClient.lastScreen == null ? null : dev.rubymod.client.rift.RiftClient.lastScreen.lines());
				shot(mc, "riftfix-arsenal");
			});
			then(5, mc -> {
				var lines = dev.rubymod.client.rift.RiftClient.lastScreen.lines();
				String pick = lines.get(1).split("[|]")[0];
				net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new dev.rubymod.net.MorePayloads.RiftChoice("event", pick));
				log("picked {}", pick);
			});
			then(40, mc -> {
				log("inventory now: {}", inventorySummary(mc));
				shot(mc, "riftfix-picked");
			});
			then(20, mc -> {
				log("done");
				mc.stop();
			});
			return;
		}
		if (mode.equals("fusion")) {
			then(0, mc -> {
				command(mc, "time set noon");
				command(mc, "difficulty normal");
				command(mc, "gamemode survival @a");
			});
			then(20, mc -> command(mc, "execute as @p run play rift"));
			then(160, mc -> onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "start")));
			then(30, mc -> net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(
					new dev.rubymod.net.MorePayloads.RiftChoice("vote", riftOpenNode())));
			for (int i = 0; i < 30; i++) {
				then(20, mc -> {});
			}
			then(5, mc -> onServer(mc, server -> {
				var me = me(server);
				for (String w : new String[] {"ruby_minigun", "dragons_breath", "rocket_launcher"}) {
					me.getInventory().add(new net.minecraft.world.item.ItemStack(net.minecraft.core.registries.BuiltInRegistries.ITEM.getValue(
							net.minecraft.resources.Identifier.parse("rubymod:" + w))));
				}
				dev.rubymod.game.rift.Rift.testSkip(server, "clear");
			}));
			then(100, mc -> onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "room:REST")));
			for (int i = 0; i < 25; i++) {
				then(20, mc -> {});
			}
			then(40, mc -> {
				log("arsenal: {}", dev.rubymod.client.rift.RiftClient.lastScreen == null ? null : dev.rubymod.client.rift.RiftClient.lastScreen.lines());
				dev.rubymod.client.rift.RiftClient.reopen();
			});
			then(20, mc -> shot(mc, "fusion-arsenal"));
			then(5, mc -> net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new dev.rubymod.net.MorePayloads.RiftChoice("event", "arm:fuse")));
			then(30, mc -> {
				log("fusions: {}", dev.rubymod.client.rift.RiftClient.lastScreen.lines());
				shot(mc, "fusion-list");
			});
			then(5, mc -> {
				String pick = dev.rubymod.client.rift.RiftClient.lastScreen.lines().get(1).split("[|]")[0];
				net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new dev.rubymod.net.MorePayloads.RiftChoice("event", pick));
				log("fusing {}", pick);
			});
			then(30, mc -> {
				for (int i = 0; i < 36; i++) {
					var st = mc.player.getInventory().getItem(i);
					if (st.has(dev.rubymod.registry.ModComponents.TRAITS)) {
						log("fused: slot {} {} traits {} stats {}", i, st.getHoverName().getString(), st.get(dev.rubymod.registry.ModComponents.TRAITS),
								((dev.rubymod.gun.GunItem) st.getItem()).stats(st));
					}
				}
				shot(mc, "fusion-done");
			});
			then(5, mc -> {
				mc.gui.setScreen(null);
				onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "room:FIGHT"));
			});
			for (int i = 0; i < 25; i++) {
				then(20, mc -> {});
			}
			then(5, mc -> onServer(mc, server -> {
				var me = me(server);
				me.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.RESISTANCE, -1, 4, false, false));
				for (int i = 0; i < 36; i++) {
					if (me.getInventory().getItem(i).has(dev.rubymod.registry.ModComponents.TRAITS)) {
						var st = me.getInventory().getItem(i).copy();
						me.getInventory().setItem(i, net.minecraft.world.item.ItemStack.EMPTY);
						me.getInventory().setItem(0, st);
					}
				}
				me.getInventory().setSelectedSlot(0);
				dev.rubymod.game.rift.Rift.testSkip(server, "spawn");
			}));
			then(2, mc -> mc.player.getInventory().setSelectedSlot(0));
			for (int t = 0; t < 120; t++) {
				int tick = t;
				then(1, mc -> onServer(mc, server -> {
					var me = me(server);
					var level = (net.minecraft.server.level.ServerLevel) me.level();
					var near = level.getEntities((net.minecraft.world.entity.Entity) null, me.getBoundingBox().inflate(30),
							e -> dev.rubymod.game.rift.Rift.isEnemy(e) && e.isAlive());
					near.sort(java.util.Comparator.comparingDouble(e -> e.distanceToSqr(me)));
					if (!near.isEmpty()) {
						var to = near.get(0).getBoundingBox().getCenter().subtract(me.getEyePosition());
						me.setYRot((float) Math.toDegrees(Math.atan2(-to.x, to.z)));
						me.setXRot((float) -Math.toDegrees(Math.atan2(to.y, Math.sqrt(to.x * to.x + to.z * to.z))));
					}
					me.clearFire();
					var stack = me.getInventory().getItem(0);
					if (stack.getItem() instanceof dev.rubymod.gun.GunItem g) {
						dev.rubymod.gun.Gunfire.tryFire(level, me, stack, g);
					}
				}));
				if (t == 40) {
					then(0, mc -> {
						var sp = mc.getSingleplayerServer().getPlayerList().getPlayers().get(0);
						mc.player.setYRot(sp.getYRot());
						mc.player.setXRot(sp.getXRot());
						shot(mc, "fusion-fire");
						log("firing: {}", dev.rubymod.game.rift.Rift.debugState());
					});
				}
			}
			then(20, mc -> {
				log("done");
				mc.stop();
			});
			return;
		}
		if (mode.equals("portaltest")) {
			// The hub's portals, the Rift portal, fair spawns, Hold the Zone, and the brighter screens.
			then(0, mc -> {
				command(mc, "time set noon");
				command(mc, "difficulty normal");
				command(mc, "gamemode survival @a");
				command(mc, "execute as @p run hub");
			});
			then(80, mc -> onServer(mc, server -> {
				var me = me(server);
				me.teleportTo(0.5, dev.rubymod.game.Hub.FLOOR + 1, 4.5);
				me.setYRot(180);
				me.setXRot(-8);
			}));
			then(10, mc -> {
				mc.player.setYRot(180);
				mc.player.setXRot(-8);
			});
			then(30, mc -> shot(mc, "fixes-hub-front"));
			then(5, mc -> onServer(mc, server -> {
				me(server).setYRot(0);
			}));
			then(5, mc -> mc.player.setYRot(0));
			then(20, mc -> shot(mc, "fixes-hub-back"));
			// Walk into the Rift's portal.
			then(5, mc -> onServer(mc, server -> me(server).teleportTo(0.5, dev.rubymod.game.Hub.FLOOR + 1, -13.5)));
			then(80, mc -> onServer(mc, server -> log("after the Rift portal: {}", dev.rubymod.game.Hub.where(me(server)))));
			then(40, mc -> onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "start")));
			for (int i = 0; i < 30; i++) {
				then(20, mc -> {
					onServer(mc, server -> me(server).addEffect(new net.minecraft.world.effect.MobEffectInstance(
							net.minecraft.world.effect.MobEffects.RESISTANCE, -1, 4, false, false)));
					if (dev.rubymod.game.rift.Rift.debugState().startsWith("VOTE")) {
						net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(
								new dev.rubymod.net.MorePayloads.RiftChoice("vote", riftOpenNode()));
					}
				});
			}
			// Where did the first monsters come through?
			then(5, mc -> onServer(mc, server -> {
				var me = me(server);
				var mobs = me.level().getEntities((net.minecraft.world.entity.Entity) null, me.getBoundingBox().inflate(60),
						e -> dev.rubymod.game.rift.Rift.isEnemy(e));
				log("monsters: {} | distances {} | {}", mobs.size(), mobs.stream().map(e -> Math.round(e.distanceTo(me))).sorted().toList(),
						dev.rubymod.game.rift.Rift.debugState());
			}));
			then(5, mc -> onServer(mc, server -> {
				dev.rubymod.game.rift.Rift.testSkip(server, "clear");
			}));
			then(40, mc -> shot(mc, "fixes-offer"));
			then(5, mc -> {
				mc.gui.setScreen(null);
				onServer(mc, server -> {
					dev.rubymod.game.rift.Rift.testSkip(server, "nooffer");
					dev.rubymod.game.rift.Rift.testSkip(server, "room:HOLD");
				});
			});
			for (int i = 0; i < 15; i++) {
				then(20, mc -> mc.gui.setScreen(null));
			}
			then(40, mc -> {
				log("hold: zone {} | {}", dev.rubymod.game.rift.Rift.zonePos(), dev.rubymod.game.rift.Rift.debugState());
				shot(mc, "fixes-hold");
			});
			// Never step into the zone: the waves must still run out.
			for (int t = 0; t < 2400; t++) {
				int tick = t;
				then(1, mc -> onServer(mc, server -> {
					var me = me(server);
					var level = (net.minecraft.server.level.ServerLevel) me.level();
					if (!dev.rubymod.game.rift.Rift.debugState().startsWith("FIGHT")) {
						return;
					}
					var zone = dev.rubymod.game.rift.Rift.zonePos();
					if (zone != null && me.position().distanceTo(zone) < 8) {
						me.teleportTo(zone.x + 12, zone.y, zone.z);
					}
					aimAtNearest(server);
					var stack = me.getInventory().getItem(0);
					me.getInventory().setSelectedSlot(0);
					if (stack.getItem() instanceof dev.rubymod.gun.GunItem g) {
						if (dev.rubymod.gun.GunItem.ammo(stack) <= 0) {
							stack.set(dev.rubymod.registry.ModComponents.AMMO, 30);
						}
						dev.rubymod.gun.Gunfire.tryFire(level, me, stack, g);
					}
					if (tick % 400 == 0) {
						log("hold t{}: {}", tick, dev.rubymod.game.rift.Rift.debugState());
					}
				}));
			}
			then(5, mc -> {
				log("hold end: {}", dev.rubymod.game.rift.Rift.debugState());
				shot(mc, "fixes-hold-end");
			});
			then(5, mc -> {
				mc.gui.setScreen(null);
				onServer(mc, server -> {
					dev.rubymod.game.rift.Rift.testSkip(server, "nooffer");
					dev.rubymod.game.rift.Rift.testSkip(server, "room:SHOP");
				});
			});
			for (int i = 0; i < 12; i++) {
				then(20, mc -> {});
			}
			then(5, mc -> dev.rubymod.client.rift.RiftClient.reopen());
			then(20, mc -> shot(mc, "fixes-shop"));
			then(20, mc -> {
				log("done");
				mc.stop();
			});
			return;
		}
		if (mode.equals("fkey")) {
			// F in the Rift: your ability, and your hands don't swap.
			then(0, mc -> {
				command(mc, "time set noon");
				command(mc, "difficulty peaceful");
			});
			then(20, mc -> command(mc, "execute as @p run play rift"));
			then(200, mc -> net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new dev.rubymod.net.MorePayloads.RiftChoice("pick_ability", "nova")));
			then(10, mc -> onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "start")));
			for (int i = 0; i < 30; i++) {
				then(20, mc -> {
					if (dev.rubymod.game.rift.Rift.debugState().startsWith("VOTE")) {
						net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(
								new dev.rubymod.net.MorePayloads.RiftChoice("vote", riftOpenNode()));
					}
				});
			}
			then(5, mc -> onServer(mc, server -> {
				var me = me(server);
				me.getInventory().setSelectedSlot(0);
				log("before F: main {} | off {} | ability wait {} | {}", me.getMainHandItem().getItem(), me.getOffhandItem().getItem(),
						dev.rubymod.game.rift.Rift.abilityWait(me), dev.rubymod.game.rift.Rift.debugState());
			}));
			then(5, mc -> {
				mc.gui.setScreen(null);
				net.minecraft.client.KeyMapping.click(mc.options.keySwapOffhand.getDefaultKey());
			});
			then(10, mc -> onServer(mc, server -> {
				var me = me(server);
				log("after F: main {} | off {} | ability wait {}", me.getMainHandItem().getItem(), me.getOffhandItem().getItem(),
						dev.rubymod.game.rift.Rift.abilityWait(me));
			}));
			then(10, mc -> shot(mc, "fkey-hud"));
			then(400, mc -> net.minecraft.client.KeyMapping.click(dev.rubymod.client.RubyModClient.autopilotKey.getDefaultKey()));
			then(10, mc -> onServer(mc, server -> log("after Z (once F's cooldown is over): ability wait {}", dev.rubymod.game.rift.Rift.abilityWait(me(server)))));
			then(20, mc -> {
				log("done");
				mc.stop();
			});
			return;
		}
		if (mode.equals("convoy")) {
			// Ruby Convoy from the mine to the vault: the job cards, each stage's set piece, a depot, the Dreadnought, the delivery.
			then(0, mc -> {
				command(mc, "time set noon");
				command(mc, "difficulty normal");
			});
			then(20, mc -> command(mc, "execute as @p run play convoy"));
			then(80, mc -> shot(mc, "convoy-jobs"));
			then(5, mc -> {
				if (mc.gui.screen() instanceof dev.rubymod.client.convoy.ConvoyScreen s) {
					s.pick(1);
				}
			});
			for (int i = 0; i < 12; i++) {
				then(40, mc -> log("waiting: {}", dev.rubymod.game.convoy.Convoy.debugState()));
			}
			then(5, mc -> onServer(mc, server -> {
				var me = me(server);
				me.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.RESISTANCE, -1, 4, false, false));
				me.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.REGENERATION, -1, 2, false, false));
				log("ready {} | {} | {}", dev.rubymod.game.convoy.Convoy.ready(), dev.rubymod.game.convoy.Convoy.debugState(), inventorySummary(mc));
			}));
			convoyView(-7, 3, 10);
			then(30, mc -> shot(mc, "convoy-mine"));
			then(5, mc -> onServer(mc, server -> {
				dev.rubymod.game.convoy.Convoy.testSkip(server, "start");
			}));
			then(40, mc -> onServer(mc, server -> {
				dev.rubymod.game.convoy.Convoy.testSkip(server, "ride");
				dev.rubymod.game.convoy.Convoy.testSkip(server, "hp:5000");
			}));
			then(200, mc -> {
				log("rolling: {} | riding {}", dev.rubymod.game.convoy.Convoy.debugState(), mc.player.getVehicle());
				mc.player.setYRot(0);
				mc.player.setXRot(10);
			});
			then(10, mc -> shot(mc, "convoy-ride"));
			// Greenwood Road: the fallen logs.
			convoyGoto("" + (dev.rubymod.game.convoy.ConvoyRouteView.logs() - 6));
			then(120, mc -> log("logs: {}", dev.rubymod.game.convoy.Convoy.debugState()));
			convoyView(9, 4, 2);
			then(20, mc -> shot(mc, "convoy-logs"));
			then(5, mc -> onServer(mc, server -> dev.rubymod.game.convoy.Convoy.testSkip(server, "logs")));
			then(20, mc -> onServer(mc, server -> dev.rubymod.game.convoy.Convoy.testSkip(server, "ride")));
			then(80, mc -> log("after logs: {}", dev.rubymod.game.convoy.Convoy.debugState()));
			// Into Depot 1.
			convoyGoto("170");
			then(20, mc -> onServer(mc, server -> dev.rubymod.game.convoy.Convoy.testSkip(server, "clear")));
			then(300, mc -> log("depot: {} | screen {}", dev.rubymod.game.convoy.Convoy.debugState(), mc.gui.screen()));
			then(10, mc -> shot(mc, "convoy-depot-cards"));
			then(5, mc -> {
				if (mc.gui.screen() instanceof dev.rubymod.client.convoy.ConvoyScreen s) {
					s.pick(0);
				}
			});
			convoyView(-9, 5, 14);
			then(20, mc -> shot(mc, "convoy-depot"));
			then(160, mc -> log("left depot: {}", dev.rubymod.game.convoy.Convoy.debugState()));
			// Ember Town, and its tanks.
			convoyGoto("" + (dev.rubymod.game.convoy.ConvoyRouteView.start(1) + 40));
			then(100, mc -> log("town: {}", dev.rubymod.game.convoy.Convoy.debugState()));
			convoyView(-6, 5, -8);
			then(20, mc -> shot(mc, "convoy-town"));
			convoyGoto("" + (dev.rubymod.game.convoy.ConvoyRouteView.square() - 24));
			then(160, mc -> log("tanks: {}", dev.rubymod.game.convoy.Convoy.debugState()));
			convoyView(0, 9, -10);
			then(20, mc -> shot(mc, "convoy-tanks"));
			then(5, mc -> command(mc, "execute as @p at @e[name=\"Legion Tank\",limit=1,sort=nearest] run tp @s ~6 ~3.5 ~6 135 22"));
			then(25, mc -> shot(mc, "convoy-tank-close"));
			then(5, mc -> onServer(mc, server -> dev.rubymod.game.convoy.Convoy.testSkip(server, "tanks")));
			then(60, mc -> log("after tanks: {}", dev.rubymod.game.convoy.Convoy.debugState()));
			// Red Canyon: the gunship and the bridge.
			convoyGoto("346");
			then(20, mc -> onServer(mc, server -> dev.rubymod.game.convoy.Convoy.testSkip(server, "clear")));
			then(300, mc -> log("depot 2: {}", dev.rubymod.game.convoy.Convoy.debugState()));
			then(5, mc -> onServer(mc, server -> dev.rubymod.game.convoy.Convoy.testSkip(server, "pick")));
			then(140, mc -> log("left depot 2: {}", dev.rubymod.game.convoy.Convoy.debugState()));
			convoyGoto("" + (dev.rubymod.game.convoy.ConvoyRouteView.gap() - 8));
			then(160, mc -> log("bridge: {}", dev.rubymod.game.convoy.Convoy.debugState()));
			convoyView(10, 6, -6);
			then(20, mc -> shot(mc, "convoy-bridge"));
			then(5, mc -> onServer(mc, server -> dev.rubymod.game.convoy.Convoy.testSkip(server, "bridge")));
			then(40, mc -> onServer(mc, server -> dev.rubymod.game.convoy.Convoy.testSkip(server, "ride")));
			then(100, mc -> log("after bridge: {}", dev.rubymod.game.convoy.Convoy.debugState()));
			convoyView(12, 4, 6);
			then(20, mc -> shot(mc, "convoy-bridge-built"));
			// Frost Pass: the avalanche.
			convoyGoto("522");
			then(20, mc -> onServer(mc, server -> dev.rubymod.game.convoy.Convoy.testSkip(server, "clear")));
			then(220, mc -> log("depot 3: {}", dev.rubymod.game.convoy.Convoy.debugState()));
			then(5, mc -> onServer(mc, server -> dev.rubymod.game.convoy.Convoy.testSkip(server, "pick")));
			then(140, mc -> log("left depot 3: {}", dev.rubymod.game.convoy.Convoy.debugState()));
			convoyGoto("" + (dev.rubymod.game.convoy.ConvoyRouteView.snow() - 26));
			then(200, mc -> log("avalanche: {}", dev.rubymod.game.convoy.Convoy.debugState()));
			convoyView(-8, 5, -6);
			then(20, mc -> shot(mc, "convoy-avalanche"));
			then(5, mc -> onServer(mc, server -> dev.rubymod.game.convoy.Convoy.testSkip(server, "logs")));
			then(40, mc -> log("dug out: {}", dev.rubymod.game.convoy.Convoy.debugState()));
			// The Iron Fortress and the Dreadnought.
			convoyGoto("698");
			then(20, mc -> onServer(mc, server -> dev.rubymod.game.convoy.Convoy.testSkip(server, "clear")));
			then(280, mc -> log("depot 4: {}", dev.rubymod.game.convoy.Convoy.debugState()));
			then(5, mc -> onServer(mc, server -> dev.rubymod.game.convoy.Convoy.testSkip(server, "pick")));
			then(140, mc -> log("left depot 4: {}", dev.rubymod.game.convoy.Convoy.debugState()));
			convoyGoto("" + (dev.rubymod.game.convoy.ConvoyRouteView.courtyard() - 4));
			then(200, mc -> log("boss: {}", dev.rubymod.game.convoy.Convoy.debugState()));
			convoyView(-10, 8, -12);
			then(20, mc -> shot(mc, "convoy-boss"));
			then(5, mc -> command(mc, "execute as @p at @e[name=\"The Iron Dreadnought\",limit=1,sort=nearest] run tp @s ~11 ~7 ~11 135 22"));
			then(25, mc -> shot(mc, "convoy-dread-close"));
			then(5, mc -> command(mc, "execute as @p at @e[name=\"The Iron Dreadnought\",limit=1,sort=nearest] run tp @s ~-9 ~5 ~-13 -35 18"));
			then(25, mc -> shot(mc, "convoy-dread-front"));
			then(5, mc -> onServer(mc, server -> dev.rubymod.game.convoy.Convoy.testSkip(server, "ride")));
			then(160, mc -> log("boss fight: {}", dev.rubymod.game.convoy.Convoy.debugState()));
			then(5, mc -> onServer(mc, server -> dev.rubymod.game.convoy.Convoy.testSkip(server, "killboss")));
			then(120, mc -> log("boss down: {}", dev.rubymod.game.convoy.Convoy.debugState()));
			then(5, mc -> onServer(mc, server -> dev.rubymod.game.convoy.Convoy.testSkip(server, "ride")));
			then(10, mc -> {
				mc.player.setYRot(0);
				mc.player.setXRot(5);
			});
			then(20, mc -> shot(mc, "convoy-gate"));
			for (int i = 0; i < 8; i++) {
				then(100, mc -> log("to the vault: {}", dev.rubymod.game.convoy.Convoy.debugState()));
			}
			then(5, mc -> shot(mc, "convoy-delivered"));
			then(20, mc -> {
				log("done");
				mc.stop();
			});
			return;
		}
		if (mode.equals("uimenus")) {
			// Just the hub's menus (quick look while restyling).
			then(100, mc -> mc.gui.setScreen(new ModeScreen()));
			then(5, mc -> onServer(mc, server -> {
				try {
					log("mode lines: {} | where {}", dev.rubymod.game.Hub.modeLines(server).size(), dev.rubymod.game.Hub.whereLabel(me(server)));
				} catch (RuntimeException e) {
					log("mode lines failed: {}", e.toString());
					e.printStackTrace();
				}
			}));
			then(5, mc -> {
				log("can send mode select: {}", net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.canSend(dev.rubymod.net.MorePayloads.ModeSelect.TYPE));
				try {
					net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new dev.rubymod.net.MorePayloads.ModeSelect(""));
				} catch (RuntimeException e) {
					log("send failed: {}", e.toString());
				}
			});
			then(30, mc -> {
				log("mode info: {}", ModeScreen.info);
				shot(mc, "ui-modes");
			});
			then(5, mc -> mc.gui.setScreen(new ManualScreen()));
			then(15, mc -> shot(mc, "ui-manual"));
			then(5, mc -> mc.gui.setScreen(new ProfileScreen()));
			then(30, mc -> shot(mc, "ui-profile"));
			then(5, mc -> mc.gui.setScreen(new SquadScreen()));
			then(15, mc -> shot(mc, "ui-squad"));
			then(5, mc -> mc.gui.setScreen(new ResearchScreen()));
			then(30, mc -> shot(mc, "ui-guide"));
			then(20, mc -> {
				log("done");
				mc.stop();
			});
			return;
		}
		if (mode.equals("uitour")) {
			// Every menu and HUD, one screenshot each (for reviewing the look).
			then(0, mc -> {
				command(mc, "time set noon");
				command(mc, "difficulty peaceful");
				command(mc, "execute as @p run hub");
			});
			then(100, mc -> shot(mc, "ui-hub-hud"));
			then(5, mc -> mc.gui.setScreen(new ModeScreen()));
			then(120, mc -> shot(mc, "ui-modes"));
			then(5, mc -> {
				ManualScreen m = new ManualScreen();
				mc.gui.setScreen(m);
			});
			then(15, mc -> shot(mc, "ui-manual"));
			then(5, mc -> mc.gui.setScreen(new ProfileScreen()));
			then(30, mc -> shot(mc, "ui-profile"));
			then(5, mc -> mc.gui.setScreen(new SquadScreen()));
			then(15, mc -> shot(mc, "ui-squad"));
			then(5, mc -> mc.gui.setScreen(null));
			// Ruby Wars: the game HUD, the guide, the map.
			then(5, mc -> command(mc, "execute as @p run play rubywars"));
			then(100, mc -> shot(mc, "ui-rubywars-hud"));
			then(5, mc -> mc.gui.setScreen(new ResearchScreen()));
			then(30, mc -> shot(mc, "ui-guide"));
			then(5, mc -> mc.gui.setScreen(new dev.rubymod.client.map.MapScreen()));
			then(30, mc -> shot(mc, "ui-map"));
			then(5, mc -> {
				mc.gui.setScreen(null);
				IntegratedServer server = mc.getSingleplayerServer();
				server.execute(() -> Shop.open(server.getPlayerList().getPlayers().get(0), 0));
			});
			then(15, mc -> {
				if (mc.gui.screen() instanceof ArmoryScreen armory) {
					armory.selected = 1;
				}
			});
			then(10, mc -> shot(mc, "ui-armory"));
			then(5, mc -> mc.gui.setScreen(null));
			// Co-op Horde: the HUD and the shop.
			then(5, mc -> command(mc, "execute as @p run play horde normal"));
			then(120, mc -> shot(mc, "ui-horde-hud"));
			then(5, mc -> command(mc, "execute as @p run horde shop"));
			then(30, mc -> shot(mc, "ui-horde-shop"));
			then(5, mc -> mc.gui.setScreen(null));
			// Ruby Rift: the Altar, the map, a relic choice, the HUD.
			then(5, mc -> command(mc, "execute as @p run play rift"));
			then(160, mc -> shot(mc, "ui-rift-threshold-hud"));
			then(5, mc -> dev.rubymod.client.rift.RiftClient.reopen());
			then(20, mc -> shot(mc, "ui-rift-altar"));
			then(5, mc -> mc.gui.setScreen(null));
			then(5, mc -> onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "start")));
			then(40, mc -> shot(mc, "ui-rift-map"));
			then(5, mc -> net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(
					new dev.rubymod.net.MorePayloads.RiftChoice("vote", riftOpenNode())));
			for (int i = 0; i < 10; i++) {
				then(20, mc -> {});
			}
			then(5, mc -> onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "offer:chain_lightning,napalm,blink")));
			then(30, mc -> shot(mc, "ui-rift-relics"));
			then(5, mc -> mc.gui.setScreen(null));
			then(10, mc -> shot(mc, "ui-rift-hud"));
			// Your relics beside the inventory, hovering the first one.
			then(5, mc -> mc.gui.setScreen(new net.minecraft.client.gui.screens.inventory.InventoryScreen(mc.player)));
			then(5, mc -> onServer(mc, server -> {
				dev.rubymod.game.rift.Rift.testSkip(server, "chain_lightning");
				dev.rubymod.game.rift.Rift.testSkip(server, "napalm");
			}));
			then(5, mc -> {
				var w = mc.getWindow();
				int sw = w.getGuiScaledWidth();
				int sh = w.getGuiScaledHeight();
				dev.rubymod.client.rift.RiftClient.testMouse = new int[] {Math.max(4, (sw - 176) / 2 - 96) + 14, (sh - 166) / 2 + 24};
			});
			then(15, mc -> {
				if (!(mc.gui.screen() instanceof net.minecraft.client.gui.screens.inventory.InventoryScreen)) {
					mc.gui.setScreen(new net.minecraft.client.gui.screens.inventory.InventoryScreen(mc.player));
				}
			});
			then(15, mc -> shot(mc, "ui-rift-inventory"));
			then(5, mc -> {
				dev.rubymod.client.rift.RiftClient.testMouse = null;
				mc.gui.setScreen(null);
			});
			then(5, mc -> net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new dev.rubymod.net.MorePayloads.RiftChoice("codex", "open")));
			then(20, mc -> shot(mc, "ui-rift-codex"));
			then(5, mc -> mc.gui.setScreen(null));
			then(5, mc -> onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "win")));
			then(40, mc -> shot(mc, "ui-rift-summary"));
			then(5, mc -> mc.gui.setScreen(null));
			// Ruby Convoy: the job cards and the HUD.
			then(5, mc -> command(mc, "execute as @p run play convoy"));
			then(60, mc -> shot(mc, "ui-convoy-jobs"));
			then(5, mc -> {
				if (mc.gui.screen() instanceof dev.rubymod.client.convoy.ConvoyScreen cs) {
					cs.pick(0);
				}
			});
			for (int i = 0; i < 12; i++) {
				then(20, mc -> {});
			}
			then(5, mc -> onServer(mc, server -> dev.rubymod.game.convoy.Convoy.testSkip(server, "start")));
			then(60, mc -> {
				mc.player.setYRot(0);
				shot(mc, "ui-convoy-hud");
			});
			then(20, mc -> {
				log("done");
				mc.stop();
			});
			return;
		}
		if (mode.equals("feedback")) {
			// Player feedback: Rift relics stacking, dash, dropping, Time Loop; Gun Game spawns; Tank Battle's walls.
			then(0, mc -> {
				command(mc, "time set noon");
				command(mc, "difficulty normal");
			});
			then(20, mc -> command(mc, "execute as @p run play rift"));
			then(200, mc -> onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "start")));
			for (int i = 0; i < 30; i++) {
				then(20, mc -> {
					if (dev.rubymod.game.rift.Rift.debugState().startsWith("VOTE")) {
						net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new dev.rubymod.net.MorePayloads.RiftChoice("vote", riftOpenNode()));
					}
				});
			}
			then(5, mc -> {
				mc.gui.setScreen(null);
				onServer(mc, server -> {
					var me = me(server);
					me.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.RESISTANCE, -1, 4, false, false));
					dev.rubymod.game.rift.Rift.testSkip(server, "black_hole");
					log("one black hole: {}", dev.rubymod.game.rift.Rift.relicState(me));
					dev.rubymod.game.rift.Rift.testSkip(server, "black_hole");
					log("two black holes: {}", dev.rubymod.game.rift.Rift.relicState(me));
					dev.rubymod.game.rift.Rift.testSkip(server, "time_loop");
				});
			});
			// Dash, looking at the floor, three times.
			for (int i = 0; i < 3; i++) {
				then(120, mc -> {
					mc.gui.setScreen(null);
					mc.player.setXRot(70);
					mc.player.setYRot(mc.player.getYRot() + 100);
				});
				then(5, mc -> net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new dev.rubymod.net.MorePayloads.RiftChoice("ability", "active")));
				then(3, mc -> onServer(mc, server -> {
					var me = me(server);
					log("after dash: at {} stuck {} | ability wait {}", me.blockPosition().toShortString(), !me.level().noCollision(me, me.getBoundingBox().deflate(0.05)),
							dev.rubymod.game.rift.Rift.abilityWait(me));
				}));
			}
			// Throw your gun away.
			then(10, mc -> {
				mc.player.getInventory().setSelectedSlot(0);
			});
			then(5, mc -> onServer(mc, server -> log("before drop: holding {}", me(server).getMainHandItem().getItem())));
			then(5, mc -> net.minecraft.client.KeyMapping.click(mc.options.keyDrop.getDefaultKey()));
			then(20, mc -> onServer(mc, server -> {
				log("after drop: holding {} | client {}", me(server).getMainHandItem().getItem(), mc.player.getMainHandItem().getItem());
			}));
			// Time Loop: the whole team down.
			then(5, mc -> command(mc, "kill @p"));
			then(40, mc -> onServer(mc, server -> {
				var me = me(server);
				log("after time loop: at {} stuck {} sees sky {} room {} | {}", me.blockPosition().toShortString(), !me.level().noCollision(me, me.getBoundingBox().deflate(0.05)),
						me.level().canSeeSky(me.blockPosition()), dev.rubymod.game.rift.Rift.roomCenter(), me.isSpectator());
			}));
			then(5, mc -> command(mc, "execute as @p run hub"));
			// Gun Game spawns.
			then(60, mc -> {
				log("=== gungame ===");
				command(mc, "execute as @p run play gungame");
			});
			then(10, mc -> onServer(mc, server -> dev.rubymod.game.party.PartyGames.addTestPlayer(pg("gungame"), partyBuddy(server))));
			for (int i = 0; i < 20; i++) {
				then(i == 0 ? 10 : 40, mc -> onServer(mc, server -> pg("gungame").skipLobby()));
			}
			for (int i = 0; i < 8; i++) {
				then(100, mc -> onServer(mc, server -> {
					var me = me(server);
					double nearest = 999;
					for (var e : me.level().getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class, me.getBoundingBox().inflate(80), e -> e != me && e.isAlive())) {
						nearest = Math.min(nearest, e.distanceTo(me));
					}
					log("gun game spawn: at {} stuck {} nearest {} {}", me.blockPosition().toShortString(), !me.level().noCollision(me, me.getBoundingBox().deflate(0.05)),
							Math.round(nearest), me.isSpectator());
					me.kill((net.minecraft.server.level.ServerLevel) me.level());
				}));
			}
			then(100, mc -> onServer(mc, server -> {
				if (pg("gungame").contains(partyBuddy(server))) {
					pg("gungame").leave(partyBuddy(server));
				}
			}));
			then(5, mc -> command(mc, "execute as @p run hub"));
			// Tank Battle: the wall holds, and out of bounds comes back.
			then(60, mc -> {
				log("=== tanks ===");
				command(mc, "execute as @p run play tanks");
			});
			then(10, mc -> onServer(mc, server -> dev.rubymod.game.party.PartyGames.addTestPlayer(pg("tanks"), partyBuddy(server))));
			for (int i = 0; i < 20; i++) {
				then(i == 0 ? 10 : 40, mc -> onServer(mc, server -> pg("tanks").skipLobby()));
			}
			then(60, mc -> onServer(mc, server -> {
				var level = server.getLevel(dev.rubymod.game.Duels.ARENA);
				var wall = new net.minecraft.core.BlockPos(-65000 + 121, dev.rubymod.game.Duels.GROUND + 2, 10);
				var inside = new net.minecraft.core.BlockPos(-65000 + 60, dev.rubymod.game.Duels.GROUND + 1, 10);
				log("tanks: wall block {} breakable {} | inside breakable {}", level.getBlockState(wall).getBlock().getName().getString(),
						dev.rubymod.game.Rules.canWeaponBreak(level, wall, level.getBlockState(wall)),
						dev.rubymod.game.Rules.canWeaponBreak(level, inside, level.getBlockState(inside)));
				var me = me(server);
				log("tanks: spawned at {} riding {}", me.blockPosition().toShortString(), me.getVehicle());
				var body = me.getVehicle() != null ? me.getVehicle() : me;
				body.teleportTo(-65000 + 130, dev.rubymod.game.Duels.GROUND + 1, 10);
			}));
			then(40, mc -> onServer(mc, server -> log("tanks: after going out, at {}", me(server).blockPosition().toShortString())));
			then(20, mc -> {
				log("done");
				mc.stop();
			});
			return;
		}
		if (mode.equals("tanksffa")) {
			// Tank Battle as a free for all: the picker's switch, each player on their own, round the edge, a knockout scores.
			then(100, mc -> mc.gui.setScreen(new ModeScreen()));
			then(5, mc -> net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new dev.rubymod.net.MorePayloads.ModeSelect("")));
			then(60, mc -> shot(mc, "tanksffa-picker-off"));
			then(5, mc -> net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new dev.rubymod.net.MorePayloads.ModeSelect("ffa:tanks")));
			then(60, mc -> {
				shot(mc, "tanksffa-picker-on");
				mc.gui.setScreen(null);
			});
			then(5, mc -> onServer(mc, server -> {
				for (String line : dev.rubymod.game.party.PartyGames.lines()) {
					if (line.startsWith("game:tanks|") || line.startsWith("game:ctf|")) {
						log("tanksffa: picker line {}", line.replaceAll("^(game:[a-z]+)\\|.*\\|([^|]*\\|[^|]*\\|[^|]*)$", "$1 ... $2"));
					}
				}
			}));
			then(20, mc -> command(mc, "execute as @p run play tanks"));
			then(10, mc -> onServer(mc, server -> dev.rubymod.game.party.PartyGames.addTestPlayer(pg("tanks"), partyBuddy(server))));
			for (int i = 0; i < 20; i++) {
				then(i == 0 ? 10 : 40, mc -> onServer(mc, server -> pg("tanks").skipLobby()));
			}
			then(30, mc -> shot(mc, "tanksffa-start"));
			then(70, mc -> onServer(mc, server -> {
				var me = me(server);
				var buddy = partyBuddy(server);
				var sb = server.getScoreboard();
				var myTeam = sb.getPlayersTeam(me.getScoreboardName());
				var buddyTeam = sb.getPlayersTeam(buddy.getScoreboardName());
				log("tanksffa: {}", pg("tanks").debugState());
				log("tanksffa: me hurts buddy {} | buddy hurts me {} | teamOf me {}", dev.rubymod.game.party.PartyGames.canHurt(me, buddy),
						dev.rubymod.game.party.PartyGames.canHurt(buddy, me), dev.rubymod.game.party.PartyGames.teamOf(me));
				log("tanksffa: colors me {} buddy {}", myTeam == null ? null : myTeam.getColor(), buddyTeam == null ? null : buddyTeam.getColor());
				log("tanksffa: me at {} (from middle {}, {}) riding {} | buddy at {}", me.blockPosition().toShortString(), Math.round(me.getX() + 65000),
						Math.round(me.getZ()), me.getVehicle(), buddy.blockPosition().toShortString());
				// Buddy knocks me out (out of my tank, past the spawn protection): a point for Buddy.
				me.stopRiding();
				dev.rubymod.game.SpawnShield.clear(me);
				me.hurtServer((net.minecraft.server.level.ServerLevel) me.level(), buddy.damageSources().playerAttack(buddy), 1000);
			}));
			then(20, mc -> onServer(mc, server -> log("tanksffa: after a knockout: {}", pg("tanks").debugState())));
			// Knocked out (watching until I'm back): the Lancer and a rocket launcher mustn't fire.
			then(0, mc -> onServer(mc, server -> {
				var me = me(server);
				me.getInventory().setItem(me.getInventory().getSelectedSlot(), new net.minecraft.world.item.ItemStack(dev.rubymod.registry.ModItems.LANCER));
				me.getInventory().add(new net.minecraft.world.item.ItemStack(dev.rubymod.registry.ModItems.AT_MISSILE, 4));
				log("tanksffa: knocked out: spectator {} canShoot {}", me.isSpectator(), dev.rubymod.gun.Gunfire.canShoot(me));
			}));
			then(4, mc -> {
				net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new dev.rubymod.net.Payloads.LauncherFire(-1));
				net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new dev.rubymod.net.Payloads.Fire());
				net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new dev.rubymod.net.Payloads.VehicleFire());
			});
			then(4, mc -> onServer(mc, server -> {
				var me = me(server);
				int rockets = me.level().getEntitiesOfClass(dev.rubymod.entity.RocketEntity.class, me.getBoundingBox().inflate(40)).size();
				log("tanksffa: knocked out and tried to fire: {} missiles", rockets);
			}));
			then(20, mc -> shot(mc, "tanksffa-scored"));
			then(5, mc -> mc.gui.setScreen(new ModeScreen()));
			then(5, mc -> net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new dev.rubymod.net.MorePayloads.ModeSelect("")));
			then(60, mc -> {
				log("tanksffa: picker info {}", ModeScreen.info == null ? null : ModeScreen.info.modes().stream().filter(l -> l.startsWith("game:tanks")).toList());
				shot(mc, "tanksffa-picker-in-game");
				mc.gui.setScreen(null);
			});
			then(5, mc -> net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new dev.rubymod.net.MorePayloads.ModeSelect("ffa:tanks")));
			then(20, mc -> onServer(mc, server -> {
				for (String line : dev.rubymod.game.party.PartyGames.lines()) {
					if (line.startsWith("game:tanks|")) {
						log("tanksffa: switched back: {}", line.substring(line.lastIndexOf('|') + 1));
					}
				}
			}));
			then(20, mc -> {
				log("done");
				mc.stop();
			});
			return;
		}
		if (mode.equals("hubfix")) {
			// Signs saved in their old places move back over the gates; loose lanterns don't stay.
			then(0, mc -> {
				command(mc, "time set noon");
				command(mc, "execute as @p run hub");
			});
			// Wait until the signs are there (they're made while someone's in the hub).
			then(300, mc -> onServer(mc, server -> {
				var hub = server.getLevel(dev.rubymod.game.Hub.HUB);
				int moved = 0;
				for (var d : hub.getEntitiesOfClass(net.minecraft.world.entity.Display.TextDisplay.class, new net.minecraft.world.phys.AABB(-40, 60, -40, 40, 160, 40))) {
					if (d.entityTags().contains("label_ruby_title")) {
						d.teleportTo(-8.5, d.getY(), d.getZ());
						moved++;
					} else if (d.entityTags().contains("label_rift_title")) {
						d.teleportTo(0.5, d.getY(), d.getZ());
						moved++;
					} else if (d.entityTags().contains("label_horde_title")) {
						d.teleportTo(9.5, d.getY(), d.getZ());
						moved++;
					}
				}
				log("signs pushed to their old spots: {}", moved);
				var hubItem = new net.minecraft.world.entity.item.ItemEntity(hub, 0.5, 105, 4.5, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.LANTERN));
				hub.addFreshEntity(hubItem);
				log("loose lantern in the hub removed: {}", hubItem.isRemoved());
				var arena = server.getLevel(dev.rubymod.game.Duels.ARENA);
				arena.setChunkForced(0, 0, true);
				arenaLantern = new net.minecraft.world.entity.item.ItemEntity(arena, 4.5, 70, 4.5, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.LANTERN));
				arena.addFreshEntity(arenaLantern);
				arenaRock = new net.minecraft.world.entity.item.ItemEntity(arena, 6.5, 70, 4.5, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.COBBLESTONE));
				arena.addFreshEntity(arenaRock);
			}));
			then(100, mc -> onServer(mc, server -> {
				var hub = server.getLevel(dev.rubymod.game.Hub.HUB);
				for (var d : hub.getEntitiesOfClass(net.minecraft.world.entity.Display.TextDisplay.class, new net.minecraft.world.phys.AABB(-40, 60, -40, 40, 160, 40))) {
					if (d.entityTags().stream().anyMatch(t -> t.endsWith("_title"))) {
						log("sign {} at x {}", d.entityTags(), d.getX());
					}
				}
				log("arena: loose lantern removed {}, other item removed {}", arenaLantern.isRemoved(), arenaRock.isRemoved());
				server.getLevel(dev.rubymod.game.Duels.ARENA).setChunkForced(0, 0, false);
			}));
			then(20, mc -> onServer(mc, server -> {
				var me = me(server);
				me.setNoGravity(true);
				me.teleportTo(0.5, dev.rubymod.game.Hub.FLOOR + 6, 12);
			}));
			then(30, mc -> {
				mc.player.setYRot(180);
				mc.player.setXRot(-8);
			});
			then(20, mc -> shot(mc, "hub-signs"));
			then(20, mc -> {
				log("done");
				mc.stop();
			});
			return;
		}
		if (mode.equals("hubtour")) {
			// The hub from a few angles (silent: the test client's sound is off).
			then(0, mc -> {
				command(mc, "time set noon");
				command(mc, "execute as @p run hub");
			});
			double[][] views = {
					{0.5, 1, 8.5, 180, -6}, // where you arrive
					{0.5, 1, 8.5, 0, -6}, // turning round: the Party Games gate
					{0.5, 26, 34, 180, 32}, // from above and behind
					{-26, 14, -2, 250, 18}, // from the side
					{0.5, 2, -6, 180, -12}, // up close: the Rift gate
					{-9, 2, -6, 180, -12}, // up close: the Ruby Wars gate
			};
			then(100, mc -> {});
			for (int i = 0; i < views.length; i++) {
				double[] v = views[i];
				int n = i;
				then(5, mc -> onServer(mc, server -> {
					var me = me(server);
					me.setNoGravity(true);
					me.teleportTo(v[0], dev.rubymod.game.Hub.FLOOR + v[1], v[2]);
					me.setYRot((float) v[3]);
					me.setXRot((float) v[4]);
				}));
				then(6, mc -> {
					mc.player.setYRot((float) v[3]);
					mc.player.setXRot((float) v[4]);
				});
				then(30, mc -> shot(mc, "hub-view-" + n));
			}
			then(20, mc -> {
				log("done");
				mc.stop();
			});
			return;
		}
		if (mode.equals("safety")) {
			// The map's rooms (no lanes), shooting your own companion, and falling into lava.
			then(0, mc -> {
				command(mc, "time set noon");
				command(mc, "difficulty normal");
				command(mc, "gamemode survival @a");
			});
			then(20, mc -> command(mc, "execute as @p run play rift"));
			then(260, mc -> net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new dev.rubymod.net.MorePayloads.RiftChoice("companion", "pebble")));
			then(20, mc -> onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "start")));
			then(60, mc -> {
				shot(mc, "safety-map");
				var screen = dev.rubymod.client.rift.RiftClient.lastScreen;
				if (screen != null) {
					StringBuilder cols = new StringBuilder();
					for (String line : screen.lines()) {
						String[] f = line.split("[|]", -1);
						if (f.length >= 8 && !f[0].equals("boss") && !f[0].equals("votes") && !f[0].equals("keys")) {
							cols.append(f[1]).append(':').append(f[2]).append('=').append(f[4]).append(' ');
						}
					}
					log("map rooms: {}", cols);
				}
			});
			for (int i = 0; i < 40; i++) {
				then(20, mc -> {
					onServer(mc, server -> me(server).addEffect(new net.minecraft.world.effect.MobEffectInstance(
							net.minecraft.world.effect.MobEffects.RESISTANCE, -1, 4, false, false)));
					if (dev.rubymod.game.rift.Rift.debugState().startsWith("VOTE")) {
						net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(
								new dev.rubymod.net.MorePayloads.RiftChoice("vote", riftOpenNode()));
					}
				});
			}
			// Shoot the companion point blank.
			float[] before = {0};
			then(5, mc -> onServer(mc, server -> {
				var me = me(server);
				var stack = new net.minecraft.world.item.ItemStack(dev.rubymod.registry.ModItems.COMBAT_SHOTGUN);
				stack.set(dev.rubymod.registry.ModComponents.AMMO, 8);
				me.getInventory().setItem(0, stack);
				me.getInventory().setSelectedSlot(0);
			}));
			for (int t = 0; t < 40; t++) {
				then(1, mc -> onServer(mc, server -> {
					var me = me(server);
					var level = (net.minecraft.server.level.ServerLevel) me.level();
					var pets = level.getEntitiesOfClass(net.minecraft.world.entity.animal.golem.IronGolem.class, me.getBoundingBox().inflate(40),
							g -> g.hasCustomName() && g.getCustomName().getString().contains("Pebble"));
					if (pets.isEmpty()) {
						return;
					}
					var pet = pets.get(0);
					if (before[0] == 0) {
						before[0] = pet.getHealth();
						me.teleportTo(pet.getX() + 2, pet.getY(), pet.getZ());
					}
					var to = pet.getBoundingBox().getCenter().subtract(me.getEyePosition());
					me.setYRot((float) Math.toDegrees(Math.atan2(-to.x, to.z)));
					me.setXRot((float) -Math.toDegrees(Math.atan2(to.y, Math.sqrt(to.x * to.x + to.z * to.z))));
					var stack = me.getInventory().getItem(0);
					stack.set(dev.rubymod.registry.ModComponents.AMMO, 8);
					if (stack.getItem() instanceof dev.rubymod.gun.GunItem g) {
						dev.rubymod.gun.Gunfire.tryFire(level, me, stack, g);
					}
					me.hurtServer(level, me.damageSources().playerAttack(me), 0);
					pet.hurtServer(level, me.damageSources().playerAttack(me), 10);
				}));
			}
			then(5, mc -> onServer(mc, server -> {
				var me = me(server);
				var pets = me.level().getEntitiesOfClass(net.minecraft.world.entity.animal.golem.IronGolem.class, me.getBoundingBox().inflate(40),
						g -> g.hasCustomName() && g.getCustomName().getString().contains("Pebble"));
				log("companion health: before {} after {} ({})", before[0], pets.isEmpty() ? -1 : pets.get(0).getHealth(),
						pets.isEmpty() ? "none" : pets.get(0).getCustomName().getString());
			}));
			// Into the lava.
			then(5, mc -> onServer(mc, server -> {
				var me = me(server);
				me.removeAllEffects();
				var below = me.blockPosition();
				for (int dx = -1; dx <= 1; dx++) {
					for (int dz = -1; dz <= 1; dz++) {
						me.level().setBlock(below.offset(dx, -1, dz), net.minecraft.world.level.block.Blocks.LAVA.defaultBlockState(), 3);
						me.level().setBlock(below.offset(dx, 0, dz), net.minecraft.world.level.block.Blocks.LAVA.defaultBlockState(), 3);
					}
				}
				log("into the lava at {} health {}", me.position(), me.getHealth());
			}));
			then(40, mc -> onServer(mc, server -> log("after the lava: at {} health {} burning {} | {}", me(server).position(), me(server).getHealth(),
					me(server).isOnFire(), dev.rubymod.game.rift.Rift.debugState())));
			then(20, mc -> {
				log("done");
				mc.stop();
			});
			return;
		}
		if (mode.equals("riftextras")) {
			// Companion and mutators (the Altar's EXTRAS page), music, a secret stash, the Codex rewards, the Endless Descent.
			then(0, mc -> {
				command(mc, "time set noon");
				command(mc, "difficulty normal");
				command(mc, "gamemode survival @a");
			});
			then(20, mc -> command(mc, "execute as @p run play rift"));
			then(260, mc -> {
				var send = new dev.rubymod.net.MorePayloads.RiftChoice("companion", "hound");
				net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(send);
				for (String m : new String[] {"party", "explosive_kills", "low_gravity"}) {
					net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new dev.rubymod.net.MorePayloads.RiftChoice("mutator", m));
				}
			});
			then(10, mc -> onServer(mc, server -> {
				dev.rubymod.game.rift.RiftMeta.sendTo(me(server));
				log("mutators: {}", dev.rubymod.game.rift.Rift.mutators());
			}));
			then(10, mc -> dev.rubymod.client.rift.RiftClient.reopen());
			then(10, mc -> {
				if (mc.gui.screen() instanceof dev.rubymod.client.rift.ThresholdScreen ts) {
					ts.flip();
				}
			});
			then(10, mc -> shot(mc, "extras-altar"));
			then(5, mc -> {
				mc.gui.setScreen(null);
				log("music in the Threshold: {}", dev.rubymod.client.rift.RiftMusic.current() == null ? "none"
						: dev.rubymod.client.rift.RiftMusic.current().sound().unwrapKey().map(Object::toString).orElse("?"));
				onServer(mc, server -> {
					dev.rubymod.game.rift.Rift.testSkip(server, "secret");
					dev.rubymod.game.rift.Rift.testSkip(server, "start");
				});
			});
			for (int i = 0; i < 40; i++) {
				then(20, mc -> {
					onServer(mc, server -> me(server).addEffect(new net.minecraft.world.effect.MobEffectInstance(
							net.minecraft.world.effect.MobEffects.RESISTANCE, -1, 4, false, false)));
					if (dev.rubymod.game.rift.Rift.debugState().startsWith("VOTE")) {
						net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(
								new dev.rubymod.net.MorePayloads.RiftChoice("vote", riftOpenNode()));
					}
				});
			}
			then(5, mc -> {
				log("music in a fight: {}", dev.rubymod.client.rift.RiftMusic.current() == null ? "none"
						: dev.rubymod.client.rift.RiftMusic.current().sound().unwrapKey().map(Object::toString).orElse("?"));
				onServer(mc, server -> {
					me(server).addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.RESISTANCE, -1, 3, false, false));
					log("secret at {} | {}", dev.rubymod.game.rift.RiftSecrets.where(), dev.rubymod.game.rift.Rift.debugState());
				});
			});
			then(5, mc -> onServer(mc, server -> {
				var at = dev.rubymod.game.rift.RiftSecrets.where();
				if (at != null) {
					var me = me(server);
					me.teleportTo(at.x + 3, at.y + 0.5, at.z + 3);
					var to = at.subtract(me.getEyePosition());
					me.setYRot((float) Math.toDegrees(Math.atan2(-to.x, to.z)));
					me.setXRot((float) -Math.toDegrees(Math.atan2(to.y, Math.sqrt(to.x * to.x + to.z * to.z))));
				}
			}));
			then(5, mc -> {
				var sp = mc.getSingleplayerServer().getPlayerList().getPlayers().get(0);
				mc.player.setYRot(sp.getYRot());
				mc.player.setXRot(sp.getXRot());
				shot(mc, "extras-secret");
			});
			then(5, mc -> onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "opensecret")));
			then(15, mc -> {
				shot(mc, "extras-secret-open");
				log("after secret: {}", dev.rubymod.game.rift.Rift.debugState());
			});
			// Fight with the hound (and the mutators), then level it up.
			then(5, mc -> onServer(mc, server -> {
				var stack = new net.minecraft.world.item.ItemStack(dev.rubymod.registry.ModItems.ARR_RIFLE);
				stack.set(dev.rubymod.registry.ModComponents.AMMO, 30);
				me(server).getInventory().setItem(0, stack);
				dev.rubymod.game.rift.Rift.testSkip(server, "kills:85");
			}));
			for (int t = 0; t < 300; t++) {
				int tick = t;
				then(1, mc -> onServer(mc, server -> {
					var me = me(server);
					var level = (net.minecraft.server.level.ServerLevel) me.level();
					if (!dev.rubymod.game.rift.Rift.debugState().startsWith("FIGHT")) {
						return;
					}
					aimAtNearest(server);
					me.getInventory().setSelectedSlot(0);
					var stack = me.getInventory().getItem(0);
					if (dev.rubymod.gun.GunItem.ammo(stack) <= 0) {
						stack.set(dev.rubymod.registry.ModComponents.AMMO, 30);
					}
					if (tick % 2 == 0 && stack.getItem() instanceof dev.rubymod.gun.GunItem g) {
						dev.rubymod.gun.Gunfire.tryFire(level, me, stack, g);
					}
				}));
				if (t == 120) {
					then(0, mc -> {
						var sp = mc.getSingleplayerServer().getPlayerList().getPlayers().get(0);
						mc.player.setYRot(sp.getYRot());
						mc.player.setXRot(sp.getXRot());
						shot(mc, "extras-fight");
						onServer(mc, server -> log("companions near: {}", me(server).level().getEntities((net.minecraft.world.entity.Entity) null,
								me(server).getBoundingBox().inflate(30), e -> e instanceof net.minecraft.world.entity.animal.wolf.Wolf || e.hasCustomName() && e.getCustomName().getString().contains("Ruby Hound"))
								.stream().map(e -> e.getName().getString() + " alive " + e.isAlive()).toList()));
					});
				}
			}
			// The Codex's Rewards tab.
			then(5, mc -> net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new dev.rubymod.net.MorePayloads.RiftChoice("codex", "open")));
			then(15, mc -> {
				if (mc.gui.screen() instanceof dev.rubymod.client.rift.CodexScreen cs) {
					cs.tab(5);
				}
			});
			then(10, mc -> shot(mc, "extras-codex-rewards"));
			// Win, then keep going down.
			then(5, mc -> {
				mc.gui.setScreen(null);
				onServer(mc, server -> {
					dev.rubymod.game.rift.Rift.testSkip(server, "nooffer");
					dev.rubymod.game.rift.Rift.testSkip(server, "win");
				});
			});
			then(40, mc -> shot(mc, "extras-descend-offer"));
			then(5, mc -> net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new dev.rubymod.net.MorePayloads.RiftChoice("event", "end:descend")));
			then(20, mc -> {
				log("descending: {}", dev.rubymod.game.rift.Rift.debugState());
				onServer(mc, server -> {
					var c = dev.rubymod.game.rift.Rift.roomCenter();
					if (c != null) {
						me(server).teleportTo(c.x, c.y + 0.2, c.z);
					}
				});
			});
			then(60, mc -> {
				log("depth: {}", dev.rubymod.game.rift.Rift.debugState());
				shot(mc, "extras-depth-map");
			});
			then(20, mc -> {
				log("done");
				mc.stop();
			});
			return;
		}
		if (mode.equals("polish")) {
			// The new Mysteries, the relic grid, a ping, and the run summary.
			then(0, mc -> {
				command(mc, "time set noon");
				command(mc, "difficulty normal");
				command(mc, "gamemode survival @a");
			});
			then(20, mc -> command(mc, "execute as @p run play rift"));
			then(160, mc -> onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "start")));
			then(40, mc -> net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(
					new dev.rubymod.net.MorePayloads.RiftChoice("vote", riftOpenNode())));
			for (int i = 0; i < 15; i++) {
				then(20, mc -> {});
			}
			then(5, mc -> onServer(mc, server -> {
				me(server).addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.RESISTANCE, -1, 3, false, false));
				int k = 0;
				for (var relic : dev.rubymod.game.rift.Relic.values()) {
					if (relic.tier != dev.rubymod.game.rift.Relic.Tier.CURSED && k++ < 32) {
						dev.rubymod.game.rift.Rift.testSkip(server, relic.id());
					}
				}
			}));
			then(40, mc -> {
				mc.gui.setScreen(null);
				shot(mc, "polish-grid");
			});
			// A ping on the nearest monster.
			then(5, mc -> onServer(mc, server -> aimAtNearest(server)));
			then(3, mc -> {
				var sp = mc.getSingleplayerServer().getPlayerList().getPlayers().get(0);
				mc.player.setYRot(sp.getYRot());
				mc.player.setXRot(sp.getXRot());
				dev.rubymod.client.map.Pinger.ping(mc);
			});
			then(20, mc -> shot(mc, "polish-ping"));
			then(5, mc -> onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "clear")));
			for (int kind = 3; kind < 13; kind++) {
				int kd = kind;
				then(60, mc -> {
					mc.gui.setScreen(null);
					onServer(mc, server -> {
						dev.rubymod.game.rift.Rift.testSkip(server, "nooffer");
						dev.rubymod.game.Stats.get(me(server)); // keep the gold up for the paid ones
						dev.rubymod.game.rift.Rift.testSkip(server, "event:" + kd);
					});
				});
				for (int i = 0; i < 14; i++) {
					then(20, mc -> {});
				}
				then(5, mc -> shot(mc, "event-" + kd));
				then(5, mc -> {
					var screen = dev.rubymod.client.rift.RiftClient.lastScreen;
					String pick = null;
					if (screen != null) {
						for (String line : screen.lines()) {
							if (!line.startsWith("title|")) {
								pick = line.split("[|]")[0];
								break;
							}
						}
					}
					log("event {} picks {}", kd, pick);
					if (pick != null) {
						net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new dev.rubymod.net.MorePayloads.RiftChoice("event", pick));
					}
				});
				then(30, mc -> {
					shot(mc, "event-" + kd + "-after");
					log("after event {}: {}", kd, dev.rubymod.game.rift.Rift.debugState());
				});
			}
			then(60, mc -> {
				mc.gui.setScreen(null);
				onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "win"));
			});
			then(40, mc -> shot(mc, "polish-summary"));
			then(20, mc -> {
				log("done");
				mc.stop();
			});
			return;
		}
		if (mode.equals("finale")) {
			// All three keys, the act 3 boss, the Heart of the Rift, the echoes and the Sovereign.
			then(0, mc -> {
				command(mc, "time set noon");
				command(mc, "difficulty normal");
				command(mc, "gamemode survival @a");
			});
			then(20, mc -> command(mc, "execute as @p run play rift"));
			then(160, mc -> onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "start")));
			then(40, mc -> net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(
					new dev.rubymod.net.MorePayloads.RiftChoice("vote", riftOpenNode())));
			for (int i = 0; i < 15; i++) {
				then(20, mc -> {});
			}
			then(5, mc -> onServer(mc, server -> {
				me(server).addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.RESISTANCE, -1, 3, false, false));
				for (String r : new String[] {"quick_hands", "twin_barrels", "headhunter", "chain_lightning", "key:flame", "key:gold", "key:life"}) {
					dev.rubymod.game.rift.Rift.testSkip(server, r);
				}
				var stack = new net.minecraft.world.item.ItemStack(dev.rubymod.registry.ModItems.ARR_RIFLE);
				stack.set(dev.rubymod.registry.ModComponents.AMMO, 30);
				me(server).getInventory().setItem(0, stack);
				dev.rubymod.game.rift.Rift.testSkip(server, "clear");
			}));
			then(60, mc -> {
				mc.gui.setScreen(null);
				onServer(mc, server -> {
					dev.rubymod.game.rift.Rift.testSkip(server, "nooffer");
					dev.rubymod.game.rift.Rift.testSkip(server, "act3");
				});
			});
			String[] last = {""};
			for (int t = 0; t < 7000; t++) {
				int tick = t;
				then(1, mc -> onServer(mc, server -> {
					var me = me(server);
					var level = (net.minecraft.server.level.ServerLevel) me.level();
					String st = dev.rubymod.game.rift.Rift.debugState();
					String phase = st.substring(0, st.indexOf(' ')) + " " + dev.rubymod.game.rift.Rift.bossDebug().split(" ")[0];
					if (!phase.equals(last[0])) {
						last[0] = phase;
						log("finale t{}: {} | {}", tick, st.length() > 120 ? st.substring(0, 120) : st, dev.rubymod.game.rift.Rift.bossDebug());
					}
					if (me.getHealth() < 12) {
						me.setHealth(me.getMaxHealth());
					}
					if (st.startsWith("FIGHT") && tick % 100 == 0 && dev.rubymod.game.rift.Rift.bossDebug().contains("titan")) {
						// (The bot can't plan around pylons: the Titan and its echo are skipped.)
						dev.rubymod.game.rift.Rift.testSkip(server, "killboss");
					}
					var held = me.getInventory().getItem(0);
					if (held.getItem() instanceof dev.rubymod.gun.GunItem && dev.rubymod.gun.GunItem.ammo(held) <= 0) {
						held.set(dev.rubymod.registry.ModComponents.AMMO, 30);
					}
					if (st.startsWith("FIGHT")) {
						aimAtNearest(server);
						me.clearFire();
						me.getInventory().setSelectedSlot(0);
						var stack = me.getInventory().getItem(0);
						if (stack.getItem() instanceof dev.rubymod.gun.GunItem g) {
							dev.rubymod.gun.Gunfire.tryFire(level, me, stack, g);
						}
					} else if (st.startsWith("CALM") && tick % 100 == 0) {
						// Done here: through the portal.
						dev.rubymod.game.rift.Rift.testSkip(server, "nooffer");
						var c = dev.rubymod.game.rift.Rift.roomCenter();
						if (c != null) {
							me.teleportTo(c.x, c.y + 0.2, c.z);
						}
					}
				}));
				if (t % 100 == 50) {
					then(0, mc -> {
						var st = dev.rubymod.game.rift.Rift.debugState();
						if (st.startsWith("VOTE")) {
							net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new dev.rubymod.net.MorePayloads.RiftChoice("vote", riftOpenNode()));
						}
						if (!(mc.gui.screen() instanceof dev.rubymod.client.rift.RiftMapScreen) || !st.startsWith("VOTE")) {
							mc.gui.setScreen(null);
						}
					});
				}
				if (t % 600 == 300) {
					then(0, mc -> {
						var sp = mc.getSingleplayerServer().getPlayerList().getPlayers().get(0);
						mc.player.setYRot(sp.getYRot());
						mc.player.setXRot(sp.getXRot());
						shot(mc, "finale-" + tick);
					});
				}
			}
			then(20, mc -> {
				log("done");
				mc.stop();
			});
			return;
		}
		if (mode.equals("bosses")) {
			// The three new bosses, fought one after another.
			then(0, mc -> {
				command(mc, "time set noon");
				command(mc, "difficulty normal");
				command(mc, "gamemode survival @a");
			});
			then(20, mc -> command(mc, "execute as @p run play rift"));
			then(160, mc -> onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "start")));
			then(40, mc -> net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(
					new dev.rubymod.net.MorePayloads.RiftChoice("vote", riftOpenNode())));
			for (int i = 0; i < 15; i++) {
				then(20, mc -> {});
			}
			boolean look = System.getenv("LOOK") != null;
			then(5, mc -> onServer(mc, server -> {
				me(server).addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.RESISTANCE, -1, 3, false, false));
				for (String r : look ? new String[0] : new String[] {"quick_hands", "twin_barrels", "headhunter", "chain_lightning"}) {
					dev.rubymod.game.rift.Rift.testSkip(server, r);
				}
				var stack = new net.minecraft.world.item.ItemStack(dev.rubymod.registry.ModItems.ARR_RIFLE);
				stack.set(dev.rubymod.registry.ModComponents.AMMO, 30);
				me(server).getInventory().setItem(0, stack);
				dev.rubymod.game.rift.Rift.testSkip(server, "clear");
			}));
			String only = System.getenv("BOSS");
			for (String b : only != null ? new String[] {only} : new String[] {"HIVE_QUEEN", "MIRROR_KNIGHT", "STORM_WYRM"}) {
				then(60, mc -> {
					mc.gui.setScreen(null);
					onServer(mc, server -> {
						dev.rubymod.game.rift.Rift.testSkip(server, "nooffer");
						dev.rubymod.game.rift.Rift.testSkip(server, "bossfight:" + b);
					});
				});
				for (int i = 0; i < 18; i++) {
					then(20, mc -> mc.gui.setScreen(null));
				}
				then(5, mc -> log("{} start: {} | {}", b, dev.rubymod.game.rift.Rift.bossDebug(), dev.rubymod.game.rift.Rift.debugState()));
				for (int t = 0; t < 2400; t++) {
					int tick = t;
					then(1, mc -> onServer(mc, server -> {
						var me = me(server);
						var level = (net.minecraft.server.level.ServerLevel) me.level();
						if (!dev.rubymod.game.rift.Rift.debugState().startsWith("FIGHT")) {
							return;
						}
						aimAtNearest(server);
						me.clearFire();
						me.getInventory().setSelectedSlot(0);
						var stack = me.getInventory().getItem(0);
						if (stack.getItem() instanceof dev.rubymod.gun.GunItem g && (!look || tick > 900)) {
							dev.rubymod.gun.Gunfire.tryFire(level, me, stack, g);
						}
						if (me.getHealth() < 12) {
							me.setHealth(me.getMaxHealth());
						}
						if (tick % 400 == 0) {
							log("{} t{}: {}", b, tick, dev.rubymod.game.rift.Rift.bossDebug());
						}
					}));
					if (look && t % 150 == 120 && t < 900) {
						// A wide view from off to the side.
						then(0, mc -> onServer(mc, server -> {
							var at = dev.rubymod.game.rift.Rift.bossPos(server);
							var me = me(server);
							if (at != null) {
								me.setNoGravity(true);
								var c = dev.rubymod.game.rift.Rift.roomCenter();
								me.teleportTo(c.x + 4, c.y + 1, c.z + 4);
								var to = at.add(0, 1.5, 0).subtract(me.getEyePosition());
								me.setYRot((float) Math.toDegrees(Math.atan2(-to.x, to.z)));
								me.setXRot((float) -Math.toDegrees(Math.atan2(to.y, Math.sqrt(to.x * to.x + to.z * to.z))));
							}
						}));
						then(4, mc -> {
							var sp = mc.getSingleplayerServer().getPlayerList().getPlayers().get(0);
							mc.player.setYRot(sp.getYRot());
							mc.player.setXRot(sp.getXRot());
						});
						then(2, mc -> shot(mc, "boss-" + b.toLowerCase() + "-view" + tick));
						then(1, mc -> onServer(mc, server -> me(server).setNoGravity(false)));
					}
					if (t == 140 || t == 700 || t == 1300 || look && t % 150 == 50 && t < 900) {
						then(0, mc -> {
							mc.gui.setScreen(null);
							var sp = mc.getSingleplayerServer().getPlayerList().getPlayers().get(0);
							mc.player.setYRot(sp.getYRot());
							mc.player.setXRot(sp.getXRot());
							shot(mc, "boss-" + b.toLowerCase() + "-" + tick);
						});
					}
				}
				then(5, mc -> log("{} end: {} | {}", b, dev.rubymod.game.rift.Rift.bossDebug(), dev.rubymod.game.rift.Rift.debugState()));
			}
			then(20, mc -> {
				log("done");
				mc.stop();
			});
			return;
		}
		if (mode.equals("rooms")) {
			// The four new rooms, one after another.
			then(0, mc -> {
				command(mc, "time set noon");
				command(mc, "difficulty normal");
				command(mc, "gamemode survival @a");
			});
			then(20, mc -> command(mc, "execute as @p run play rift"));
			then(160, mc -> onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "start")));
			then(40, mc -> net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(
					new dev.rubymod.net.MorePayloads.RiftChoice("vote", riftOpenNode())));
			for (int i = 0; i < 15; i++) {
				then(20, mc -> {});
			}
			then(5, mc -> onServer(mc, server -> {
				me(server).addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.RESISTANCE, -1, 3, false, false));
				var stack = new net.minecraft.world.item.ItemStack(dev.rubymod.registry.ModItems.ARR_RIFLE);
				stack.set(dev.rubymod.registry.ModComponents.AMMO, 30);
				me(server).getInventory().setItem(0, stack);
				dev.rubymod.game.rift.Rift.testSkip(server, "quick_hands");
				dev.rubymod.game.rift.Rift.testSkip(server, "clear");
			}));
			for (String type : new String[] {"GAUNTLET", "HEIST", "RESCUE", "DARK"}) {
				then(60, mc -> {
					mc.gui.setScreen(null);
					onServer(mc, server -> {
						dev.rubymod.game.rift.Rift.testSkip(server, "nooffer");
						dev.rubymod.game.rift.Rift.testSkip(server, "room:" + type);
					});
				});
				for (int i = 0; i < 15; i++) {
					then(20, mc -> mc.gui.setScreen(null));
				}
				then(5, mc -> log("{} start: {}", type, dev.rubymod.game.rift.Rift.debugState()));
				for (int t = 0; t < 1350; t++) {
					int tick = t;
					then(1, mc -> onServer(mc, server -> {
						var me = me(server);
						var level = (net.minecraft.server.level.ServerLevel) me.level();
						if (!dev.rubymod.game.rift.Rift.debugState().startsWith("FIGHT")) {
							return;
						}
						if (type.equals("HEIST") && tick % 12 == 0) {
							var rubies = level.getEntitiesOfClass(net.minecraft.world.entity.Display.ItemDisplay.class, me.getBoundingBox().inflate(40),
									d -> d.getItemStack().is(dev.rubymod.registry.ModItems.RUBY) || d.getItemStack().is(dev.rubymod.registry.ModBlocks.RUBY_BLOCK.asItem()));
							rubies.sort(java.util.Comparator.comparingDouble(d -> d.distanceToSqr(me)));
							if (!rubies.isEmpty()) {
								var d = rubies.get(0);
								me.teleportTo(d.getX(), d.getY() - 0.5, d.getZ());
							}
						}
						if (type.equals("RESCUE") && tick % 40 == 0) {
							var c = dev.rubymod.game.rift.Rift.roomCenter();
							if (c != null) {
								me.teleportTo(c.x + 3.2, c.y, c.z);
							}
						}
						aimAtNearest(server);
						me.clearFire();
						me.getInventory().setSelectedSlot(0);
						var stack = me.getInventory().getItem(0);
						if (stack.getItem() instanceof dev.rubymod.gun.GunItem g) {
							dev.rubymod.gun.Gunfire.tryFire(level, me, stack, g);
						}
						if (me.getHealth() < 10) {
							me.setHealth(me.getMaxHealth());
						}
					}));
					if (t == 160) {
						then(0, mc -> {
							mc.gui.setScreen(null);
							var sp = mc.getSingleplayerServer().getPlayerList().getPlayers().get(0);
							mc.player.setYRot(sp.getYRot());
							mc.player.setXRot(sp.getXRot());
							shot(mc, "room-" + type.toLowerCase());
						});
					}
					if (t == 600 && type.equals("RESCUE")) {
						then(0, mc -> shot(mc, "room-rescue-late"));
					}
				}
				then(5, mc -> {
					log("{} end: {}", type, dev.rubymod.game.rift.Rift.debugState());
					shot(mc, "room-" + type.toLowerCase() + "-end");
				});
			}
			then(20, mc -> {
				log("done");
				mc.stop();
			});
			return;
		}
		if (mode.equals("codex")) {
			// The Codex (empty, then after finding things) and every charm, used in a fight.
			then(0, mc -> {
				command(mc, "time set noon");
				command(mc, "difficulty normal");
				command(mc, "gamemode survival @a");
			});
			then(20, mc -> command(mc, "execute as @p run play rift"));
			then(140, mc -> net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new dev.rubymod.net.MorePayloads.RiftChoice("codex", "open")));
			then(20, mc -> shot(mc, "codex-empty"));
			then(5, mc -> mc.gui.setScreen(null));
			then(5, mc -> onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "start")));
			then(40, mc -> net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(
					new dev.rubymod.net.MorePayloads.RiftChoice("vote", riftOpenNode())));
			for (int i = 0; i < 20; i++) {
				then(20, mc -> {});
			}
			then(5, mc -> onServer(mc, server -> {
				me(server).addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.RESISTANCE, -1, 3, false, false));
				for (String r : new String[] {"chain_lightning", "napalm", "blink", "hall_of_mirrors", "cryo"}) {
					dev.rubymod.game.rift.Rift.testSkip(server, r);
				}
			}));
			for (String c : new String[] {"BOTTLED_LIGHTNING", "SHIELD_TONIC", "RAGE_BREW", "FROST_BOMB", "HEALING_GEM", "TIME_STOP", "POCKET_PORTAL",
					"METEOR_CALL"}) {
				then(5, mc -> onServer(mc, server -> {
					dev.rubymod.game.rift.Rift.testSkip(server, "spawn");
					dev.rubymod.game.rift.Rift.testSkip(server, "charm:" + c);
				}));
				then(50, mc -> onServer(mc, server -> {
					var me = me(server);
					aimAtNearest(server);
					var inv = me.getInventory();
					for (int i = 0; i < inv.getContainerSize(); i++) {
						var st = inv.getItem(i);
						if (c.equals(st.get(dev.rubymod.registry.ModComponents.CHARM))) {
							boolean used = dev.rubymod.game.rift.RiftCharms.use(me, st);
							log("charm {} used {} | {}", c, used, dev.rubymod.game.rift.Rift.debugState());
							break;
						}
					}
				}));
				then(12, mc -> {
					var sp = mc.getSingleplayerServer().getPlayerList().getPlayers().get(0);
					mc.player.setYRot(sp.getYRot());
					mc.player.setXRot(sp.getXRot());
					shot(mc, "charm-" + c.toLowerCase());
				});
			}
			// A full pouch: the 4th sells.
			then(5, mc -> onServer(mc, server -> {
				for (int k = 0; k < 4; k++) {
					dev.rubymod.game.rift.Rift.testSkip(server, "charm:HEALING_GEM");
				}
				log("charms held after 4: {}", me(server).getInventory().countItem(net.minecraft.world.item.Items.GOLDEN_APPLE));
			}));
			then(10, mc -> mc.gui.setScreen(new net.minecraft.client.gui.screens.inventory.InventoryScreen(mc.player)));
			then(15, mc -> shot(mc, "charm-inventory"));
			then(5, mc -> {
				mc.gui.setScreen(null);
				net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new dev.rubymod.net.MorePayloads.RiftChoice("codex", "open"));
			});
			then(20, mc -> shot(mc, "codex-relics"));
			for (int t = 1; t < 5; t++) {
				int tab = t;
				then(5, mc -> {
					if (mc.gui.screen() instanceof dev.rubymod.client.rift.CodexScreen cs) {
						cs.tab(tab);
					}
				});
				then(10, mc -> shot(mc, "codex-tab" + tab));
			}
			then(20, mc -> {
				log("done");
				mc.stop();
			});
			return;
		}
		if (mode.equals("lanes")) {
			// The three-lane map, the Ruby Spring's three gifts, and a Burning Elite.
			then(0, mc -> {
				command(mc, "time set noon");
				command(mc, "difficulty normal");
				command(mc, "gamemode survival @a");
			});
			then(20, mc -> command(mc, "execute as @p run play rift"));
			then(160, mc -> onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "start")));
			then(60, mc -> shot(mc, "lanes-map"));
			then(5, mc -> {
				var screen = dev.rubymod.client.rift.RiftClient.lastScreen;
				if (screen != null) {
					for (String line : screen.lines()) {
						log("map line: {}", line);
					}
				}
			});
			then(5, mc -> net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(
					new dev.rubymod.net.MorePayloads.RiftChoice("vote", riftOpenNode())));
			for (int i = 0; i < 20; i++) {
				then(20, mc -> {});
			}
			then(5, mc -> onServer(mc, server -> {
				me(server).addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.RESISTANCE, -1, 3, false, false));
				for (String r : new String[] {"chain_lightning", "napalm", "quick_hands"}) {
					dev.rubymod.game.rift.Rift.testSkip(server, r);
				}
				me(server).setHealth(6);
				dev.rubymod.game.rift.Rift.testSkip(server, "clear");
			}));
			then(60, mc -> {
				mc.gui.setScreen(null);
				onServer(mc, server -> {
					dev.rubymod.game.rift.Rift.testSkip(server, "nooffer");
					dev.rubymod.game.rift.Rift.testSkip(server, "room:SPRING");
				});
			});
			for (int i = 0; i < 15; i++) {
				then(20, mc -> {});
			}
			then(5, mc -> shot(mc, "lanes-spring"));
			then(5, mc -> {
				log("spring hp before: {}", mc.player.getHealth());
				net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new dev.rubymod.net.MorePayloads.RiftChoice("event", "spr:relic"));
			});
			then(20, mc -> shot(mc, "lanes-spring-relic"));
			then(5, mc -> net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new dev.rubymod.net.MorePayloads.RiftChoice("event", "spr:back")));
			then(10, mc -> net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new dev.rubymod.net.MorePayloads.RiftChoice("event", "spr:temper")));
			then(20, mc -> shot(mc, "lanes-spring-temper"));
			then(5, mc -> {
				var screen = dev.rubymod.client.rift.RiftClient.lastScreen;
				String pick = "spr:back";
				if (screen != null) {
					for (String line : screen.lines()) {
						if (line.startsWith("spr:t:")) {
							pick = line.split("[|]")[0];
							break;
						}
					}
				}
				log("temper pick {}", pick);
				net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new dev.rubymod.net.MorePayloads.RiftChoice("event", pick));
			});
			then(30, mc -> onServer(mc, server -> {
				var me = me(server);
				for (int i = 0; i < 9; i++) {
					var s = me.getInventory().getItem(i);
					if (!s.isEmpty()) {
						log("slot {}: {} traits {}", i, s.getHoverName().getString(), s.get(dev.rubymod.registry.ModComponents.TRAITS));
					}
				}
			}));
			then(10, mc -> shot(mc, "lanes-tempered"));
			// A Burning Elite.
			then(5, mc -> {
				mc.gui.setScreen(null);
				onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "room:ELITE:burning"));
			});
			for (int i = 0; i < 22; i++) {
				then(20, mc -> {});
			}
			then(5, mc -> onServer(mc, server -> {
				var me = me(server);
				var stack = new net.minecraft.world.item.ItemStack(dev.rubymod.registry.ModItems.ARR_RIFLE);
				stack.set(dev.rubymod.registry.ModComponents.AMMO, 30);
				me.getInventory().setItem(0, stack);
				log("burning: {}", dev.rubymod.game.rift.Rift.debugState());
			}));
			for (int t = 0; t < 600; t++) {
				int tick = t;
				then(1, mc -> onServer(mc, server -> {
					var me = me(server);
					var level = (net.minecraft.server.level.ServerLevel) me.level();
					aimAtNearest(server);
					me.clearFire();
					me.getInventory().setSelectedSlot(0);
					var stack = me.getInventory().getItem(0);
					if (stack.getItem() instanceof dev.rubymod.gun.GunItem g) {
						dev.rubymod.gun.Gunfire.tryFire(level, me, stack, g);
					}
					if (me.getHealth() < 10) {
						me.setHealth(me.getMaxHealth());
					}
				}));
				if (t == 200) {
					then(0, mc -> {
						var sp = mc.getSingleplayerServer().getPlayerList().getPlayers().get(0);
						mc.player.setYRot(sp.getYRot());
						mc.player.setXRot(sp.getXRot());
						shot(mc, "lanes-burning");
					});
				}
			}
			then(40, mc -> {
				log("after burning: {}", dev.rubymod.game.rift.Rift.debugState());
				shot(mc, "lanes-burning-reward");
			});
			then(20, mc -> {
				log("done");
				mc.stop();
			});
			return;
		}
		if (mode.equals("combos")) {
			// Relic duos, the new Bonds and every legendary's signature, in a real fight.
			then(0, mc -> {
				command(mc, "time set noon");
				command(mc, "difficulty normal");
				command(mc, "gamemode survival @a");
			});
			then(20, mc -> command(mc, "execute as @p run play rift"));
			then(160, mc -> onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "start")));
			then(30, mc -> net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(
					new dev.rubymod.net.MorePayloads.RiftChoice("vote", riftOpenNode())));
			for (int i = 0; i < 25; i++) {
				then(20, mc -> {});
			}
			boolean legendsOnly = System.getenv("LEGENDS_ONLY") != null;
			// A card that would complete a combo.
			if (!legendsOnly) {
			then(5, mc -> onServer(mc, server -> {
				me(server).addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.RESISTANCE, -1, 3, false, false));
				dev.rubymod.game.rift.Rift.testSkip(server, "blink");
				dev.rubymod.game.rift.Rift.testSkip(server, "offer:hall_of_mirrors,quick_hands,cryo");
			}));
			then(60, mc -> shot(mc, "combos-card"));
			then(5, mc -> {
				mc.gui.setScreen(null);
				onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "nooffer"));
			});
			// Every duo (one at a time, so each one's COMBO! fires), then every new Bond.
			String[] relics = {"hall_of_mirrors", "bottomless_mag", "quick_hands", "twin_barrels", "echo_shot", "titan_blood", "thorn_armor", "rocket_boots",
					"ground_pound", "field_medic", "time_loop", "headhunter", "lucky_coin", "ricochet", "split_shot", "overkill", "glass_cannon", "drop_turret",
					"arsenal", "shadow_clone", "necromancer", "mirror_guard", "rewind", "black_hole", "overclock", "the_hunted", "gamblers_dice",
					"thunderbomb", "neurotoxin", "firestorm", "ember_heart", "crystal_heart", "black_ice", "gem_bomb", "plague_bomb", "bloodsucker",
					"chain_lightning", "venom_rounds", "napalm", "cryo", "domino"};
			for (String r : relics) {
				then(3, mc -> onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, r)));
				if (r.equals("quick_hands")) {
					then(8, mc -> shot(mc, "combos-banner"));
				}
			}
			then(10, mc -> onServer(mc, server -> {
				log("combos: {}", dev.rubymod.game.rift.Rift.debugCombos());
				me(server).setHealth(me(server).getMaxHealth());
			}));
			then(10, mc -> mc.gui.setScreen(new net.minecraft.client.gui.screens.inventory.InventoryScreen(mc.player)));
			then(20, mc -> shot(mc, "combos-inventory"));
			then(5, mc -> mc.gui.setScreen(null));
			// Fight with all of it: shoot, blink, reload, again and again.
			then(5, mc -> onServer(mc, server -> {
				var me = me(server);
				var stack = new net.minecraft.world.item.ItemStack(dev.rubymod.registry.ModItems.ARR_RIFLE);
				stack.set(dev.rubymod.registry.ModComponents.AMMO, 30);
				me.getInventory().setItem(0, stack);
				dev.rubymod.game.rift.Rift.testSkip(server, "spawn");
			}));
			for (int t = 0; t < 240; t++) {
				int tick = t;
				then(1, mc -> onServer(mc, server -> {
					var me = me(server);
					var level = (net.minecraft.server.level.ServerLevel) me.level();
					aimAtNearest(server);
					me.clearFire();
					me.getInventory().setSelectedSlot(0);
					var stack = me.getInventory().getItem(0);
					if (stack.getItem() instanceof dev.rubymod.gun.GunItem g) {
						dev.rubymod.gun.Gunfire.tryFire(level, me, stack, g);
					}
					if (tick % 60 == 30) {
						dev.rubymod.game.rift.Rift.testSkip(server, "do:blink");
					}
					if (tick % 80 == 40) {
						dev.rubymod.game.rift.Rift.testSkip(server, "do:reloaded");
					}
					if (tick % 80 == 0) {
						dev.rubymod.game.rift.Rift.testSkip(server, "spawn");
					}
					if (me.getHealth() < 10) {
						me.setHealth(me.getMaxHealth());
					}
				}));
				if (t == 60 || t == 150) {
					then(0, mc -> {
						log("combos fight: {} | hp {}", dev.rubymod.game.rift.Rift.debugState(), mc.player.getHealth());
						shot(mc, "combos-fight-" + tick);
					});
				}
			}
			}
			then(5, mc -> onServer(mc, server -> me(server).addEffect(new net.minecraft.world.effect.MobEffectInstance(
					net.minecraft.world.effect.MobEffects.RESISTANCE, -1, 3, false, false))));
			// Every legendary's signature, in a fresh fight.
			then(5, mc -> {
				mc.gui.setScreen(null);
				onServer(mc, server -> {
					dev.rubymod.game.rift.Rift.testSkip(server, "nooffer");
					dev.rubymod.game.rift.Rift.testSkip(server, "room:FIGHT");
				});
			});
			for (int i = 0; i < 20; i++) {
				then(20, mc -> mc.gui.setScreen(null));
			}
			String[][] legends = {{"ruby_minigun", "Inferno Gatling"}, {"ruby_chakram", "Storm Disc"}, {"longshot_sniper", "Event Horizon"},
					{"swarm_launcher", "Apocalypse Pod"}, {"combat_shotgun", "Dragon Duster"}, {"ruby_warhammer", "Ruby Titan Blade"},
					{"arr_rifle", "Railstorm Rifle"}, {"rail_lance", "Prism Lance"}, {"swarm_launcher", "Hydra"}, {"tesla_coilgun", "Thunderbird"},
					{"service_pistol", "Deadeye"}, {"bouncer", "Firecracker"}};
			for (String[] lg : legends) {
				then(5, mc -> onServer(mc, server -> {
					var me = me(server);
					var item = net.minecraft.core.registries.BuiltInRegistries.ITEM.getValue(net.minecraft.resources.Identifier.parse("rubymod:" + lg[0]));
					var stack = new net.minecraft.world.item.ItemStack(item);
					java.util.List<String> traits = new java.util.ArrayList<>();
					if (lg[1].equals("Railstorm Rifle")) {
						traits.add("RAIL");
					}
					traits.add("LEGEND:" + lg[1]);
					stack.set(dev.rubymod.registry.ModComponents.TRAITS, traits);
					if (item instanceof dev.rubymod.gun.GunItem g) {
						stack.set(dev.rubymod.registry.ModComponents.AMMO, g.stats(stack).magazine());
					}
					me.getInventory().setItem(0, stack);
					dev.rubymod.game.rift.Rift.testSkip(server, "spawn");
				}));
				then(30, mc -> {});
				for (int t = 0; t < 60; t++) {
					int tick = t;
					then(1, mc -> onServer(mc, server -> {
						var me = me(server);
						var level = (net.minecraft.server.level.ServerLevel) me.level();
						aimAtNearest(server);
						me.clearFire();
						me.getInventory().setSelectedSlot(0);
						var stack = me.getInventory().getItem(0);
						if (stack.getItem() instanceof dev.rubymod.gun.GunItem g) {
							dev.rubymod.gun.Gunfire.tryFire(level, me, stack, g);
						}
						if (me.getHealth() < 10) {
							me.setHealth(me.getMaxHealth());
						}
					}));
					if (t == 14) {
						then(0, mc -> {
							mc.gui.setScreen(null);
							var sp = mc.getSingleplayerServer().getPlayerList().getPlayers().get(0);
							mc.player.setYRot(sp.getYRot());
							mc.player.setXRot(sp.getXRot());
							shot(mc, "legend-" + lg[1].replace(" ", "_").toLowerCase());
						});
					}
				}
				then(5, mc -> log("legend {}: {}", lg[1], dev.rubymod.game.rift.Rift.debugState()));
			}
			then(20, mc -> {
				log("done");
				mc.stop();
			});
			return;
		}
		if (mode.equals("relics2")) {
			then(0, mc -> {
				command(mc, "time set noon");
				command(mc, "difficulty normal");
				command(mc, "gamemode survival @a");
			});
			then(20, mc -> command(mc, "execute as @p run play rift"));
			then(160, mc -> onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "start")));
			then(30, mc -> net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(
					new dev.rubymod.net.MorePayloads.RiftChoice("vote", riftOpenNode())));
			for (int i = 0; i < 30; i++) {
				then(20, mc -> {});
			}
			then(5, mc -> onServer(mc, server -> {
				for (String r : new String[] {"lucky_coin", "thorn_armor", "overclock", "venom_rounds", "echo_shot", "ground_pound", "split_shot",
						"static_charge", "hall_of_mirrors", "meteor_shower", "ruby_dragon", "rewind", "the_hunted", "gamblers_dice", "superconductor",
						"toxic_inferno", "cryo", "chain_lightning", "napalm"}) {
					dev.rubymod.game.rift.Rift.testSkip(server, r);
				}
				dev.rubymod.game.rift.Rift.testSkip(server, "clear");
			}));
			then(100, mc -> onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "room:FIGHT")));
			for (int i = 0; i < 30; i++) {
				then(20, mc -> {});
			}
			then(5, mc -> onServer(mc, server -> {
				me(server).addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.RESISTANCE, -1, 3, false, false));
				dev.rubymod.game.rift.Rift.testSkip(server, "spawn");
			}));
			for (int t = 0; t < 300; t++) {
				int tick = t;
				then(1, mc -> onServer(mc, server -> {
					var me = me(server);
					var level = (net.minecraft.server.level.ServerLevel) me.level();
					var near = level.getEntities((net.minecraft.world.entity.Entity) null, me.getBoundingBox().inflate(30),
							e -> e.entityTags().contains(dev.rubymod.game.rift.Rift.TAG) && e instanceof net.minecraft.world.entity.Mob m && m.isAlive()
									&& !dev.rubymod.game.rift.Rift.isAllyEntity(e) && dev.rubymod.game.rift.Rift.isEnemy(e));
					near.sort(java.util.Comparator.comparingDouble(e -> e.distanceToSqr(me)));
					if (!near.isEmpty()) {
						var to = near.get(0).getBoundingBox().getCenter().subtract(me.getEyePosition());
						me.setYRot((float) Math.toDegrees(Math.atan2(-to.x, to.z)));
						me.setXRot((float) -Math.toDegrees(Math.atan2(to.y, Math.sqrt(to.x * to.x + to.z * to.z))));
					}
					me.clearFire();
					me.setSprinting(tick % 60 < 30);
					var stack = me.getInventory().getItem(0);
					me.getInventory().setSelectedSlot(0);
					if (stack.getItem() instanceof dev.rubymod.gun.GunItem g) {
						dev.rubymod.gun.Gunfire.tryFire(level, me, stack, g);
					}
					if (tick % 100 == 50) {
						dev.rubymod.game.rift.Rift.testSkip(server, "spawn");
					}
				}));
				if (t == 120 || t == 240) {
					then(0, mc -> {
						log("relics2: {} | hp {}", dev.rubymod.game.rift.Rift.debugState(), mc.player.getHealth());
						shot(mc, "relics2-" + tick);
					});
				}
			}
			then(20, mc -> {
				log("done");
				mc.stop();
			});
			return;
		}
		if (mode.equals("weapons")) {
			then(0, mc -> {
				command(mc, "time set noon");
				command(mc, "difficulty normal");
				command(mc, "gamemode survival @a");
			});
			then(20, mc -> command(mc, "execute as @p run play rift"));
			then(160, mc -> onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "start")));
			then(30, mc -> net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(
					new dev.rubymod.net.MorePayloads.RiftChoice("vote", riftOpenNode())));
			then(220, mc -> command(mc, "effect give @a minecraft:resistance infinite 255 true"));
			for (int i = 0; i < 30; i++) {
				then(20, mc -> {});
			}
			then(5, mc -> command(mc, "effect give @a minecraft:resistance infinite 255 true"));
			String[] weapons = System.getenv("GUNS") != null ? System.getenv("GUNS").split(",") : new String[] {"ruby_minigun", "rail_lance", "ruby_chakram",
					"dragons_breath", "swarm_launcher", "tesla_coilgun", "bouncer", "six_shooter", "ruby_warhammer", "singularity_cannon"};
			for (String w : weapons) {
				int[] before = new int[1];
				then(5, mc -> onServer(mc, server -> {
					dev.rubymod.game.rift.Rift.testSkip(server, "spawn");
					var me = me(server);
					var item = net.minecraft.core.registries.BuiltInRegistries.ITEM.getValue(net.minecraft.resources.Identifier.parse("rubymod:" + w));
					var stack = new net.minecraft.world.item.ItemStack(item);
					if (item instanceof dev.rubymod.gun.GunItem g) {
						stack.set(dev.rubymod.registry.ModComponents.AMMO, g.stats().magazine());
					}
					me.getInventory().setItem(0, stack);
					me.getInventory().setSelectedSlot(0);
				}));
				then(2, mc -> mc.player.getInventory().setSelectedSlot(0));
				then(40, mc -> onServer(mc, server -> {
					before[0] = (int) server.getLevel(dev.rubymod.game.Duels.ARENA).getEntities((net.minecraft.world.entity.Entity) null,
							me(server).getBoundingBox().inflate(40), e -> e.entityTags().contains(dev.rubymod.game.rift.Rift.TAG)
									&& e instanceof net.minecraft.world.entity.Mob).size();
				}));
				for (int t = 0; t < 50; t++) {
					int tick = t;
					then(1, mc -> onServer(mc, server -> {
						var me = me(server);
						var level = (net.minecraft.server.level.ServerLevel) me.level();
						// Face the nearest monster, then pull the trigger.
						var near = level.getEntities((net.minecraft.world.entity.Entity) null, me.getBoundingBox().inflate(30),
								e -> e.entityTags().contains(dev.rubymod.game.rift.Rift.TAG) && e instanceof net.minecraft.world.entity.Mob m && m.isAlive()
										&& !dev.rubymod.game.rift.Rift.isAllyEntity(e));
						near.sort(java.util.Comparator.comparingDouble(e -> e.distanceToSqr(me)));
						if (!near.isEmpty()) {
							var to = near.get(0).getBoundingBox().getCenter().subtract(me.getEyePosition());
							float yaw = (float) Math.toDegrees(Math.atan2(-to.x, to.z));
							float pitch = (float) -Math.toDegrees(Math.atan2(to.y, Math.sqrt(to.x * to.x + to.z * to.z)));
							me.setYRot(yaw);
							me.setXRot(pitch);
							me.setYHeadRot(yaw);
						}
						me.clearFire();
						me.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.FIRE_RESISTANCE, 100, 0, false, false));
						var stack = me.getMainHandItem();
						if (stack.getItem() instanceof dev.rubymod.gun.GunItem g) {
							dev.rubymod.gun.Gunfire.tryFire(level, me, stack, g);
						}
					}));
					if (t == 1 || t == 12) {
						then(0, mc -> {
							var sp = mc.getSingleplayerServer().getPlayerList().getPlayers().get(0);
							mc.player.setYRot(sp.getYRot());
							mc.player.setXRot(sp.getXRot());
						});
					}
					if (t == 8 || System.getenv("GUNS") != null && (t == 4 || t == 20 || t == 35)) {
						then(0, mc -> shot(mc, "weapon-" + w + (tick == 8 ? "" : "-" + tick)));
					}
				}
				then(40, mc -> onServer(mc, server -> {
					int after = (int) server.getLevel(dev.rubymod.game.Duels.ARENA).getEntities((net.minecraft.world.entity.Entity) null,
							me(server).getBoundingBox().inflate(40), e -> e.entityTags().contains(dev.rubymod.game.rift.Rift.TAG)
									&& e instanceof net.minecraft.world.entity.Mob).size();
					log("weapon {}: monsters {} -> {} | {}", w, before[0], after, dev.rubymod.game.rift.Rift.debugState());
				}));
			}
			then(20, mc -> {
				log("done");
				mc.stop();
			});
			return;
		}
		if (mode.equals("shapes")) {
			then(0, mc -> {
				command(mc, "time set noon");
				command(mc, "gamemode creative @a");
			});
			then(20, mc -> command(mc, "execute as @p run play rift"));
			then(160, mc -> onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "start")));
			then(30, mc -> net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(
					new dev.rubymod.net.MorePayloads.RiftChoice("vote", riftOpenNode())));
			then(220, mc -> {});
			for (String shape : new String[] {"CIRCLE", "OCTAGON", "CROSS", "COURTYARD", "TIERED"}) {
				then(5, mc -> onServer(mc, server -> {
					dev.rubymod.game.rift.Rift.testSkip(server, "clear");
					dev.rubymod.game.rift.Rift.testSkip(server, "shape:" + shape);
				}));
				then(80, mc -> onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "room:FIGHT")));
				for (int i = 0; i < 25; i++) {
					then(20, mc -> {});
				}
				then(5, mc -> onServer(mc, server -> {
					dev.rubymod.game.rift.Rift.testSkip(server, "clear");
					var me = me(server);
					me.teleportTo(me.getX(), me.getY() + 12, me.getZ() + 2);
					me.setXRot(38);
					me.setYRot(180);
				}));
				then(40, mc -> {
					mc.gui.setScreen(null);
					mc.player.setXRot(38);
					mc.player.setYRot(180);
				});
				then(10, mc -> {
					log("shape {}: {}", shape, dev.rubymod.game.rift.Rift.jobLine());
					onServer(mc, server -> log("plan {}{}", shape, dev.rubymod.game.rift.Rift.floorPlan(server)));
					shot(mc, "shape-" + shape);
				});
			}
			then(20, mc -> {
				log("done");
				mc.stop();
			});
			return;
		}
		if (mode.equals("stage2")) {
			then(0, mc -> {
				command(mc, "time set noon");
				command(mc, "difficulty normal");
				command(mc, "gamemode survival @a");
			});
			then(20, mc -> command(mc, "execute as @p run play rift"));
			then(160, mc -> onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "start")));
			then(30, mc -> net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(
					new dev.rubymod.net.MorePayloads.RiftChoice("vote", riftOpenNode())));
			then(220, mc -> {
				command(mc, "effect give @a minecraft:resistance infinite 255 true");
				log("first room: {} | {}", dev.rubymod.game.rift.Rift.debugState(), dev.rubymod.game.rift.Rift.jobLine());
				shot(mc, "stage2-room1");
			});
			then(5, mc -> onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "clear")));
			then(100, mc -> onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "room:DEFEND")));
			for (int i = 0; i < 25; i++) {
				then(20, mc -> {});
			}
			then(5, mc -> command(mc, "effect give @a minecraft:resistance infinite 255 true"));
			for (int i = 0; i < 6; i++) {
				int n = i;
				then(100, mc -> {
					log("defend: {} | {}", dev.rubymod.game.rift.Rift.debugState(), dev.rubymod.game.rift.Rift.jobLine());
					if (n == 1 || n == 4) {
						shot(mc, "stage2-defend" + n);
					}
				});
			}
			then(5, mc -> onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "clear")));
			then(100, mc -> onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "room:HOLD")));
			for (int i = 0; i < 25; i++) {
				then(20, mc -> {});
			}
			then(5, mc -> command(mc, "effect give @a minecraft:resistance infinite 255 true"));
			then(40, mc -> onServer(mc, server -> {
				var z = dev.rubymod.game.rift.Rift.zonePos();
				log("hold: zone at {} | {}", z, dev.rubymod.game.rift.Rift.jobLine());
				if (z != null) {
					me(server).teleportTo(z.x, z.y, z.z);
				}
			}));
			for (int i = 0; i < 14; i++) {
				int n = i;
				then(100, mc -> {
					onServer(mc, server -> {
						var z = dev.rubymod.game.rift.Rift.zonePos();
						if (z != null && me(server).position().distanceTo(z) > 2) {
							me(server).teleportTo(z.x, z.y, z.z);
						}
					});
					log("hold: {} | {}", dev.rubymod.game.rift.Rift.debugState(), dev.rubymod.game.rift.Rift.jobLine());
					if (n == 2) {
						shot(mc, "stage2-hold");
					}
				});
			}
			then(5, mc -> shot(mc, "stage2-after"));
			then(20, mc -> {
				log("done");
				mc.stop();
			});
			return;
		}
		if (mode.equals("stage1")) {
			then(0, mc -> {
				command(mc, "time set noon");
				command(mc, "difficulty normal");
				command(mc, "gamemode survival @a");
			});
			then(20, mc -> command(mc, "execute as @p run play rift"));
			then(160, mc -> onServer(mc, server -> dev.rubymod.game.rift.RiftChoices.handle(me(server), "pick_ability", "nova")));
			then(20, mc -> dev.rubymod.client.rift.RiftClient.reopen());
			then(30, mc -> {
				shot(mc, "stage1-altar");
				mc.gui.setScreen(null);
			});
			then(5, mc -> onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "start")));
			then(30, mc -> net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(
					new dev.rubymod.net.MorePayloads.RiftChoice("vote", riftOpenNode())));
			then(220, mc -> {
				command(mc, "effect give @a minecraft:resistance infinite 255 true");
				log("fight: {}", dev.rubymod.game.rift.Rift.debugState());
			});
			// Ruby Nova (Z).
			then(5, mc -> onServer(mc, server -> dev.rubymod.game.rift.RiftChoices.handle(me(server), "ability", "active")));
			then(2, mc -> shot(mc, "stage1-nova"));
			then(30, mc -> {
				log("after nova: {}", dev.rubymod.game.rift.Rift.debugState());
				shot(mc, "stage1-cooldown");
			});
			// Try again at once: still recharging.
			then(5, mc -> onServer(mc, server -> dev.rubymod.game.rift.RiftChoices.handle(me(server), "ability", "active")));
			// Switch to the Shield Dome mid-run (only allowed at the Threshold: should refuse).
			then(5, mc -> onServer(mc, server -> dev.rubymod.game.rift.RiftChoices.handle(me(server), "pick_ability", "dome")));
			// Combining: Chain Lightning three times.
			then(5, mc -> onServer(mc, server -> {
				for (int k = 0; k < 3; k++) {
					dev.rubymod.game.rift.Rift.testSkip(server, "chain_lightning");
				}
				dev.rubymod.game.rift.Rift.testSkip(server, "quick_hands");
				dev.rubymod.game.rift.Rift.testSkip(server, "quick_hands");
			}));
			then(30, mc -> {
				log("relics on the HUD: {}", dev.rubymod.client.rift.RiftClient.hud.relics());
				shot(mc, "stage1-combined");
			});
			then(5, mc -> {
				mc.gui.setScreen(new net.minecraft.client.gui.screens.inventory.InventoryScreen(mc.player));
			});
			then(20, mc -> {
				shot(mc, "stage1-inventory");
				mc.gui.setScreen(null);
			});
			then(5, mc -> onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "clear")));
			then(100, mc -> onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "boss")));
			for (int i = 0; i < 40; i++) {
				then(20, mc -> {});
			}
			then(5, mc -> command(mc, "effect give @a minecraft:resistance infinite 255 true"));
			then(200, mc -> {
				log("boss: {}", dev.rubymod.game.rift.Rift.debugState());
				shot(mc, "stage1-boss");
			});
			then(200, mc -> shot(mc, "stage1-boss2"));
			then(20, mc -> {
				log("done");
				mc.stop();
			});
			return;
		}
		if (mode.equals("gunship")) {
			// Straight to the act 2 boss: where does the Gunship fly?
			then(0, mc -> {
				command(mc, "time set noon");
				command(mc, "difficulty normal");
				command(mc, "gamemode survival @a");
			});
			then(20, mc -> command(mc, "execute as @p run play rift"));
			then(160, mc -> command(mc, "effect give @a minecraft:resistance infinite 255 true"));
			then(5, mc -> onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "start")));
			then(30, mc -> net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(
					new dev.rubymod.net.MorePayloads.RiftChoice("vote", riftOpenNode())));
			then(200, mc -> onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "clear")));
			then(100, mc -> onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "act2")));
			then(5, mc -> command(mc, "effect give @a minecraft:resistance infinite 255 true"));
			for (int i = 0; i < 90; i++) {
				int n = i;
				then(20, mc -> {
					String st = dev.rubymod.game.rift.Rift.debugState();
					if (st.contains("gunship")) {
						log("gunship: {}", st.substring(st.indexOf("boss ")));
					}
					if (n % 15 == 14 && st.contains("gunship")) {
						shot(mc, "gunship-" + n);
					}
				});
			}
			then(20, mc -> {
				log("done");
				mc.stop();
			});
			return;
		}
		if (mode.equals("titan")) {
			// Straight to the act 3 boss with a Ruby Golem and Necromancer: does the Titan stay?
			then(0, mc -> {
				command(mc, "time set noon");
				command(mc, "difficulty normal");
				command(mc, "gamemode survival @a");
			});
			then(20, mc -> command(mc, "execute as @p run play rift"));
			then(160, mc -> command(mc, "effect give @a minecraft:resistance infinite 255 true"));
			then(5, mc -> onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "start")));
			then(30, mc -> net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(
					new dev.rubymod.net.MorePayloads.RiftChoice("vote", riftOpenNode())));
			then(200, mc -> onServer(mc, server -> {
				dev.rubymod.game.rift.Rift.testSkip(server, "ruby_golem");
				dev.rubymod.game.rift.Rift.testSkip(server, "necromancer");
				dev.rubymod.game.rift.Rift.testSkip(server, "clear");
			}));
			then(100, mc -> onServer(mc, server -> dev.rubymod.game.rift.Rift.testSkip(server, "act3")));
			for (int i = 0; i < 70; i++) {
				then(20, mc -> onServer(mc, server -> log("titan: {} | at {}", dev.rubymod.game.rift.Rift.debugState(), me(server).blockPosition())));
			}
			then(5, mc -> shot(mc, "titan"));
			then(20, mc -> {
				log("done");
				mc.stop();
			});
			return;
		}
		if (mode.equals("starter")) {
			// Start a season, place a Heart: the starter base appears and the drill fills the bank.
			net.minecraft.core.BlockPos[] heart = new net.minecraft.core.BlockPos[1];
			then(0, mc -> {
				command(mc, "time set noon");
				command(mc, "gamemode survival @a");
				command(mc, "rubywars start");
			});
			then(300, mc -> onServer(mc, server -> {
				var me = me(server);
				var level = server.overworld();
				int x = 180;
				int z = 40;
				level.getChunk(x >> 4, z >> 4);
				int y = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
				heart[0] = new net.minecraft.core.BlockPos(x, y, z);
				me.teleportTo(level, x + 0.5, y, z - 6.5, java.util.Set.of(), 0, 30, true);
				dev.rubymod.game.Research.sync(me);
			}));
			then(60, mc -> onServer(mc, server -> {
				var me = me(server);
				var level = server.overworld();
				log("problem placing here? {}", dev.rubymod.game.Claims.placementProblem(level, me, heart[0]));
				level.setBlock(heart[0], dev.rubymod.registry.ModBlocks.RUBY_HEART.defaultBlockState(), 3);
				dev.rubymod.game.Claims.onHeartPlaced(level, me, heart[0]);
				java.util.List<String> found = new java.util.ArrayList<>();
				for (var pos : net.minecraft.core.BlockPos.betweenClosed(heart[0].offset(-4, -3, -4), heart[0].offset(4, 3, 4))) {
					var b = level.getBlockState(pos).getBlock();
					if (b instanceof dev.rubymod.industry.MachineBlock || b == dev.rubymod.registry.ModBlocks.ARMORY) {
						found.add(b.getName().getString() + "@" + pos.subtract(heart[0]).toShortString());
					}
				}
				log("starter base: {}", found);
			}));
			then(40, mc -> {
				log("guide step {}", dev.rubymod.client.Guide.current());
				shot(mc, "starter-base");
			});
			for (int i = 0; i < 4; i++) {
				then(400, mc -> onServer(mc, server -> log("bank {} | charge {}", dev.rubymod.industry.Grid.rubies(me(server).getUUID()),
						dev.rubymod.industry.Grid.charge(me(server).getUUID()))));
			}
			then(5, mc -> command(mc, "tp @p ~ ~8 ~ 0 50"));
			then(40, mc -> shot(mc, "starter-above"));
			then(5, mc -> mc.gui.setScreen(new ResearchScreen()));
			then(20, mc -> shot(mc, "starter-guide"));
			then(5, mc -> mc.gui.setScreen(null));
			then(20, mc -> {
				log("done");
				mc.stop();
			});
			return;
		}
		if (mode.equals("guide")) {
			// The NEXT STEP panel and the J guide as goals get done.
			then(0, mc -> {
				command(mc, "time set noon");
				command(mc, "gamemode survival @a");
			});
			then(300, mc -> onServer(mc, server -> {
				var me = me(server);
				dev.rubymod.game.SeasonData.get().player(me.getUUID(), me.getName().getString());
				dev.rubymod.game.Research.sync(me);
			}));
			then(40, mc -> {
				log("guide: step {} | phase {} | research {}", dev.rubymod.client.Guide.current(), ClientState.phase(), ClientState.research != null);
				shot(mc, "guide-hud-start");
			});
			then(5, mc -> onServer(mc, server -> {
				var me = me(server);
				dev.rubymod.game.Goals.add(server, me.getUUID(), "heart", 1);
				dev.rubymod.game.Goals.add(server, me.getUUID(), "ruby10", 4);
			}));
			then(60, mc -> {
				log("guide: step {}", dev.rubymod.client.Guide.current());
				shot(mc, "guide-hud-ruby");
			});
			then(5, mc -> onServer(mc, server -> {
				var me = me(server);
				for (String id : new String[] {"ruby10", "armory", "power", "drill"}) {
					dev.rubymod.game.Goals.add(server, me.getUUID(), id, 10);
				}
			}));
			then(60, mc -> {
				log("guide: step {}", dev.rubymod.client.Guide.current());
				mc.gui.setScreen(new ResearchScreen());
			});
			then(20, mc -> shot(mc, "guide-tab"));
			then(5, mc -> mc.gui.setScreen(new ManualScreen()));
			then(20, mc -> shot(mc, "guide-manual"));
			then(5, mc -> mc.gui.setScreen(null));
			then(20, mc -> {
				log("done");
				mc.stop();
			});
			return;
		}
		if (mode.equals("riftthemes")) {
			// Each level's glow color on a rifle, with the sword and a grenade in the hotbar.
			then(0, mc -> {
				command(mc, "time set noon");
				command(mc, "gamemode creative @a");
				command(mc, "tp @p ~ ~ ~ 0 0");
			});
			then(400, mc -> log("world ready"));
			String[][] themes = {{"threshold", "16724580", ""}, {"crystal", "11817215", ""}, {"forge", "16747546", ""}, {"frost", "6088959", ""},
					{"lab", "7077706", ""}, {"foundry", "16765466", ""}, {"skydock", "4033535", ""}, {"heart", "16719695", ",\"pulse\""}};
			for (String[] t : themes) {
				String data = "[custom_model_data={strings:[\"rift\"" + t[2] + "],colors:[" + t[1] + "]}]";
				then(10, mc -> {
					command(mc, "item replace entity @p hotbar.1 with rubymod:ruby_sword" + data);
					command(mc, "item replace entity @p hotbar.2 with rubymod:frag_grenade" + data);
					command(mc, "item replace entity @p hotbar.3 with rubymod:service_pistol" + data);
					command(mc, "item replace entity @p weapon.mainhand with rubymod:arr_rifle" + data);
				});
				then(30, mc -> shot(mc, "theme-" + t[0]));
			}
			then(5, mc -> command(mc, "item replace entity @p weapon.mainhand with rubymod:ruby_sword[custom_model_data={strings:[\"rift\"],colors:[11817215]}]"));
			then(30, mc -> shot(mc, "theme-sword"));
			then(20, mc -> {
				log("done");
				mc.stop();
			});
			return;
		}
		if (mode.equals("riftguns")) {
			// Each Rift gun skin in the hand, against the sky and against stone.
			then(0, mc -> {
				command(mc, "time set noon");
				command(mc, "gamemode creative @a");
				command(mc, "tp @p ~ ~ ~ 0 0");
			});
			then(100, mc -> log("world ready"));
			String[] guns = System.getenv("GUNS") != null ? System.getenv("GUNS").split(",")
					: new String[] {"arr_rifle", "service_pistol", "combat_shotgun", "longshot_sniper", "ruby_blaster", "rocket_launcher", "skyhammer", "lancer"};
			for (String gun : guns) {
				then(10, mc -> command(mc, "item replace entity @p weapon.mainhand with rubymod:" + gun + "[custom_model_data={strings:[\"rift\"]}]"));
				then(30, mc -> shot(mc, "riftgun-" + gun));
				then(5, mc -> mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_FRONT));
				then(25, mc -> shot(mc, "riftgun-" + gun + "-3p"));
				then(5, mc -> mc.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON));
			}
			then(20, mc -> {
				log("done");
				mc.stop();
			});
			return;
		}
		if (mode.equals("villagetour")) {
			// Villages and ruins on the Ruby Wars map (run on a world made with that map type).
			then(0, mc -> {
				command(mc, "gamemode spectator @a");
				command(mc, "time set noon");
				command(mc, "weather clear");
			});
			var centers = dev.rubymod.world.MapFeatures.villageCenters();
			var ruins = dev.rubymod.world.MapFeatures.ruins();
			then(5, mc -> log("villages at {} | {} ruins", centers.stream().map(c -> c[0] + "," + c[1]).toList(), ruins.size()));
			for (int i = 0; i < centers.size(); i++) {
				int[] c = centers.get(i);
				int g = dev.rubymod.world.WarzoneTerrain.column(c[0], c[1]).height();
				int n = i;
				then(10, mc -> command(mc, String.format("tp @p %d %d %d facing %d %d %d", c[0] + 34, g + 26, c[1] + 34, c[0], g, c[1])));
				then(300, mc -> shot(mc, "village-" + n));
			}
			for (int i = 0; i < 8; i++) {
				var r = ruins.get(i * ruins.size() / 8);
				int g = dev.rubymod.world.WarzoneTerrain.column(r.x(), r.z()).height();
				int n = i;
				then(10, mc -> command(mc, String.format("tp @p %d %d %d facing %d %d %d", r.x() + 11, g + 7, r.z() + 11, r.x(), g + 2, r.z())));
				then(200, mc -> {
					log("ruin {} kind {} at {},{}", n, r.kind(), r.x(), r.z());
					shot(mc, "ruin-" + n);
				});
			}
			then(20, mc -> {
				log("done");
				mc.stop();
			});
			return;
		}
		if (mode.equals("botswitch")) {
			// Party bots: off by default with 2+ players, a switch in the game picker.
			then(120, mc -> net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new dev.rubymod.net.MorePayloads.ModeSelect("")));
			then(20, mc -> {
			ModeScreen.info = new dev.rubymod.net.MorePayloads.ModeInfo("HUB", dev.rubymod.game.Hub.modeLines(mc.getSingleplayerServer()));
			mc.gui.setScreen(new ModeScreen());
		});
			then(30, mc -> {
				log("picker lines: {}", ModeScreen.info.modes().stream().filter(l -> l.startsWith("game:")).map(l -> l.substring(l.lastIndexOf('|'))).toList());
				shot(mc, "bots-picker");
				mc.gui.setScreen(null);
			});
			then(5, mc -> command(mc, "execute as @p run play gungame"));
			then(10, mc -> onServer(mc, server -> dev.rubymod.game.party.PartyGames.addTestPlayer(pg("gungame"), partyBuddy(server))));
			for (int i = 0; i < 20; i++) {
				then(40, mc -> onServer(mc, server -> pg("gungame").skipLobby()));
			}
			then(60, mc -> log("two players, bots off: {}", pg("gungame").debugState()));
			then(5, mc -> net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new dev.rubymod.net.MorePayloads.ModeSelect("bots:gungame")));
			then(20, mc -> {
				mc.gui.setScreen(new ModeScreen());
				log("after the switch: {}", ModeScreen.info.modes().stream().filter(l -> l.startsWith("game:gungame")).toList());
			});
			then(20, mc -> {
				shot(mc, "bots-on");
				mc.gui.setScreen(null);
				log("done");
				mc.stop();
			});
			return;
		}
		if (mode.equals("hordebase")) {
			// Co-op Horde as base defense: the battlefield, the Armory, walls the horde smashes.
			then(0, mc -> {
				command(mc, "time set noon");
				command(mc, "difficulty normal");
				command(mc, "gamemode survival @a");
			});
			then(20, mc -> command(mc, "execute as @p run play horde normal"));
			then(200, mc -> {
				log("joined: {} | {}", dev.rubymod.game.Horde.debugState(), inventorySummary(mc));
				command(mc, "effect give @a minecraft:resistance infinite 255 true");
				command(mc, "effect give @a minecraft:night_vision infinite 0 true");
				command(mc, "execute as @p at @s run tp @s -20000 112 52 180 45");
			});
			then(60, mc -> shot(mc, "base-field"));
			then(5, mc -> command(mc, "execute as @p at @s run tp @s -20000.5 65 3.5 0 10"));
			then(20, mc -> mc.player.connection.sendCommand("horde shop"));
			then(20, mc -> {
				log("shop: {}", mc.gui.screen());
				shot(mc, "base-shop");
			});
			then(5, mc -> {
				for (String id : new String[] {"turret", "walls", "landmines", "solar", "tesla"}) {
					net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new dev.rubymod.net.MorePayloads.HordeBuy(id));
				}
			});
			then(20, mc -> {
				log("bought: {} | {}", dev.rubymod.game.Horde.debugState(), inventorySummary(mc));
				shot(mc, "base-shop-after");
				mc.gui.setScreen(null);
			});
			// A concrete ring round the Core, 2 high.
			then(5, mc -> {
				command(mc, "execute in rubymod:arena run fill -20007 65 -7 -19993 66 -7 rubymod:concrete_wall");
				command(mc, "execute in rubymod:arena run fill -20007 65 7 -19993 66 7 rubymod:concrete_wall");
				command(mc, "execute in rubymod:arena run fill -20007 65 -7 -20007 66 7 rubymod:concrete_wall");
				command(mc, "execute in rubymod:arena run fill -19993 65 -7 -19993 66 7 rubymod:concrete_wall");
			});
			then(10, mc -> onServer(mc, server -> dev.rubymod.game.Horde.skipWait()));
			then(60, mc -> {
				log("wave 1: {}", dev.rubymod.game.Horde.debugState());
				command(mc, "execute as @p at @s run tp @s -20000.5 65 -4.5 0 15");
			});
			then(600, mc -> {
				log("30s into wave 1: {}", dev.rubymod.game.Horde.debugState());
				shot(mc, "base-siege");
			});
			then(400, mc -> {
				onServer(mc, server -> {
					var arena = server.getLevel(dev.rubymod.game.Duels.ARENA);
					int walls = 0;
					for (int x = -20007; x <= -19993; x++) {
						for (int z = -7; z <= 7; z++) {
							for (int y = 65; y <= 66; y++) {
								if (arena.getBlockState(new net.minecraft.core.BlockPos(x, y, z)).is(dev.rubymod.registry.ModBlocks.CONCRETE_WALL)) {
									walls++;
								}
							}
						}
					}
					log("walls left {} of 112 | {}", walls, dev.rubymod.game.Horde.debugState());
				});
				shot(mc, "base-siege2");
			});
			then(5, mc -> command(mc, "kill @e[tag=rubymod_horde,type=!minecraft:text_display]"));
			then(30, mc -> command(mc, "kill @e[tag=rubymod_horde,type=!minecraft:text_display]"));
			then(30, mc -> command(mc, "kill @e[tag=rubymod_horde,type=!minecraft:text_display]"));
			then(60, mc -> log("cleared: {}", dev.rubymod.game.Horde.debugState()));
			then(20, mc -> {
				log("done");
				mc.stop();
			});
			return;
		}
		if (mode.equals("hordeplus")) {
			hordePlusScript();
			then(20, mc -> {
				log("done");
				mc.stop();
			});
			return;
		}
		if (mode.equals("joinprofile")) {
			// Dedicated server: does the profile (P) fill in when opened fresh?
			then(60, mc -> {
				ProfileScreen.data = null;
				mc.gui.setScreen(new ProfileScreen());
			});
			then(40, mc -> {
				log("profile data arrived: {}", ProfileScreen.data == null ? "NO" : ProfileScreen.data.stats().size() + " stat lines, "
						+ ProfileScreen.data.cosmetics().size() + " cosmetics");
				shot(mc, "join-profile");
			});
			then(5, mc -> mc.gui.setScreen(null));
			then(5, mc -> mc.player.connection.sendCommand("play horde"));
			then(120, mc -> log("in horde: {}", inventorySummary(mc)));
			then(5, mc -> mc.player.connection.sendCommand("horde ready"));
			then(40, mc -> shot(mc, "join-horde-ready"));
			then(20, mc -> {
				log("done");
				mc.stop();
			});
			return;
		}
		if (mode.equals("joinflow")) {
			// Joined a real (dedicated) server: should land in the hub, then switch games by command.
			then(60, mc -> {
				log("joined: {}", inventorySummary(mc));
				shot(mc, "join-hub");
			});
			then(5, mc -> mc.player.connection.sendCommand("play rubywars"));
			then(80, mc -> { log("ruby wars: {} screen {}", inventorySummary(mc), mc.gui.screen()); shot(mc, "join-rubywars"); });
			then(5, mc -> mc.player.connection.sendCommand("play horde"));
			then(80, mc -> { log("horde: {} screen {}", inventorySummary(mc), mc.gui.screen()); shot(mc, "join-horde"); });
			then(5, mc -> mc.player.connection.sendCommand("hub"));
			then(80, mc -> { log("hub again: {} screen {}", inventorySummary(mc), mc.gui.screen()); shot(mc, "join-hub2"); });
			then(20, mc -> {
				log("done");
				mc.stop();
			});
			return;
		}
		if (mode.equals("hordefight")) {
			hordeFightScript();
			then(20, mc -> {
				log("done");
				mc.stop();
			});
			return;
		}
		if (mode.equals("hub")) {
			hubScript();
			then(20, mc -> {
				log("done");
				mc.stop();
			});
			return;
		}
		if (mode.equals("maptour")) {
			mapTourScript();
			then(20, mc -> {
				log("done");
				mc.stop();
			});
			return;
		}
		if (mode.equals("training") || mode.equals("yard")) {
			if (mode.equals("training")) {
				trainingScript();
			} else {
				yardScript();
			}
			then(20, mc -> {
				log("done");
				mc.stop();
			});
			return;
		}
		then(0, mc -> {
			command(mc, "time set noon");
			command(mc, "weather clear");
			command(mc, "gamemode creative @a");
			command(mc, "kill @e[type=!minecraft:player]");
			// A flat 60x60 arena (split into quarters to stay under the fill limit).
			for (String q : new String[] {"~-30 ~-1 ~-30 ~0 ~14 ~0", "~1 ~-1 ~-30 ~30 ~14 ~0", "~-30 ~-1 ~1 ~0 ~14 ~30", "~1 ~-1 ~1 ~30 ~14 ~30"}) {
				command(mc, "execute at @p run fill " + q + " minecraft:air");
			}
			for (String q : new String[] {"~-30 ~-1 ~-30 ~0 ~-1 ~0", "~1 ~-1 ~-30 ~30 ~-1 ~0", "~-30 ~-1 ~1 ~0 ~-1 ~30", "~1 ~-1 ~1 ~30 ~-1 ~30"}) {
				command(mc, "execute at @p run fill " + q + " minecraft:smooth_stone");
			}
			command(mc, "clear @a");
		});
		then(15, mc -> command(mc, "execute as @p at @s run tp @s ~ ~ ~ 0 10"));
		switch (mode) {
			case "guns" -> gunsScript();
			case "view" -> viewScript();
			case "features" -> featuresScript();
			case "events" -> eventsScript();
			case "building" -> buildingScript();
			case "machinecheck" -> machineCheckScript();
			case "mechcheck" -> mechCheckScript();
			case "mechpilot" -> mechPilotScript();
			case "mechlook" -> mechLookScript();
			case "nametags" -> nameTagScript();
			case "subcheck" -> subCheckScript();
			case "titancheck" -> titanCheckScript();
			case "gear" -> gearScript();
			case "impact" -> impactScript();
			case "follow" -> followScript();
			case "bombrun" -> bombRunScript();
			case "duel" -> duelScript();
			case "tankfire" -> {
				then(5, mc -> command(mc, "execute at @p run summon rubymod:tank ~ ~ ~8 {Rotation:[0f,0f]}"));
				then(10, mc -> command(mc, "ride @p mount @e[type=rubymod:tank,limit=1,sort=nearest]"));
				then(10, mc -> {
					mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
					mc.player.setYRot(mc.player.getVehicle().getYRot() + 40);
					mc.player.setYHeadRot(mc.player.getYRot());
					mc.player.setXRot(-15);
				});
				then(60, mc -> {
					var t = (dev.rubymod.entity.VehicleEntity) mc.player.getVehicle();
					log("tank yaw {} turret {} pitch {}", t.getYRot(), t.turretYaw(), t.barrelPitch());
					ClientPlayNetworking.send(new Payloads.VehicleFire());
				});
				then(1, mc -> shot(mc, "tankfire-1"));
				then(2, mc -> shot(mc, "tankfire-3"));
				then(6, mc -> shot(mc, "tankfire-9"));
				then(2, mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT));
				then(10, mc -> shot(mc, "tankfire-front"));
				then(2, mc -> {
					mc.options.setCameraType(CameraType.FIRST_PERSON);
					command(mc, "ride @p dismount");
				});
				// Side view: the turret was aimed 40 degrees right (toward -x) and 15 up; look at it across its gun.
				then(10, mc -> command(mc, "execute as @p at @e[type=rubymod:tank,limit=1,sort=nearest] run tp @s ~-9 ~1 ~-2 -100 0"));
				then(15, mc -> shot(mc, "tankfire-side"));
			}
			case "turret" -> {
				then(5, mc -> command(mc, "execute at @p run summon rubymod:tank ~ ~ ~8 {Rotation:[0f,0f]}"));
				then(10, mc -> command(mc, "ride @p mount @e[type=rubymod:tank,limit=1,sort=nearest]"));
				then(5, mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_BACK));
				// Turn the view the way a mouse would, and see whether the turret follows.
				for (int deg : new int[] {0, 60, 120, -90}) {
					then(5, mc -> {
						float yaw = mc.player.getVehicle().getYRot() + deg;
						mc.player.setYRot(yaw);
						mc.player.setYHeadRot(yaw);
						mc.player.setXRot(-10);
					});
					then(40, mc -> {
						var t = (dev.rubymod.entity.VehicleEntity) mc.player.getVehicle();
						log("turret test: look {} hull {} turret {} (rel {}) pitch {}", Math.round(mc.player.getYRot()), Math.round(t.getYRot()),
								Math.round(t.turretYaw()), Math.round(net.minecraft.util.Mth.wrapDegrees(t.turretYaw() - t.getYRot())), Math.round(t.barrelPitch()));
						shot(mc, "turret-" + (deg < 0 ? "m" + -deg : deg));
					});
				}
				// Barrel elevation from the side: aim 90 right and up, then look across it.
				then(5, mc -> {
					float yaw = mc.player.getVehicle().getYRot() - 90;
					mc.player.setYRot(yaw);
					mc.player.setYHeadRot(yaw);
					mc.player.setXRot(-20);
				});
				then(40, mc -> {
					mc.options.setCameraType(CameraType.FIRST_PERSON);
					command(mc, "ride @p dismount");
				});
				then(5, mc -> command(mc, "execute as @p at @e[type=rubymod:tank,limit=1,sort=nearest] run tp @s ~3 ~2.5 ~-11 0 8"));
				then(25, mc -> shot(mc, "turret-side-up"));
			}
			case "scope" -> {
				then(5, mc -> {
					command(mc, "clear @p");
					command(mc, "give @p rubymod:longshot_sniper");
					command(mc, "give @p rubymod:skyhammer");
					command(mc, "execute as @p at @s run tp @s ~ ~ ~ 0 0");
					command(mc, "execute at @p run summon rubymod:target_dummy ~ ~ ~20");
				});
				then(10, mc -> mc.player.getInventory().setSelectedSlot(0));
				then(10, mc -> aim(mc, true));
				then(25, mc -> shot(mc, "scope-sniper"));
				then(2, mc -> aim(mc, false));
				then(10, mc -> mc.player.getInventory().setSelectedSlot(1));
				then(10, mc -> aim(mc, true));
				then(25, mc -> shot(mc, "scope-skyhammer"));
				then(2, mc -> aim(mc, false));
			}
			case "apoff" -> {
				then(5, mc -> {
					command(mc, "execute as @p at @s run tp @s ~ ~ ~ 180 0");
					command(mc, "execute at @p run summon rubymod:fighter_jet ~ ~60 ~ {Rotation:[180f,0f]}");
				});
				then(5, mc -> command(mc, "ride @p mount @e[type=rubymod:fighter_jet,limit=1,sort=nearest]"));
				then(5, mc -> {
					var a = aircraft(mc);
					a.launch(2.4);
					mc.player.setYRot(180);
					mc.player.setXRot(0);
					mc.options.keyUp.setDown(true);
				});
				then(40, mc -> {
					mc.options.keyUp.setDown(false);
					Vehicles.toggleAutopilot(mc);
					Vehicles.freePitch = 70; // looking down to aim
					mc.options.keyDown.setDown(true); // throttle back
				});
				then(30, mc -> mc.options.keyDown.setDown(false));
				for (int i = 0; i < 6; i++) {
					then(20, mc -> {
						var a = aircraft(mc);
						if (a == null) { log("autopilot: not flying, vehicle {} pos {}", mc.player.getVehicle(), mc.player.blockPosition()); return; }
						log("autopilot: y {} speed {} pitch {} throttle {}", Math.round(a.getY()), String.format("%.2f", a.speed()), Math.round(a.getXRot()), String.format("%.2f", a.throttle()));
					});
				}
				then(1, mc -> Vehicles.toggleAutopilot(mc));
				for (int i = 0; i < 8; i++) {
					then(10, mc -> {
						var a = aircraft(mc);
						log("after off: y {} speed {} pitch {} player pitch {}", Math.round(a.getY()), String.format("%.2f", a.speed()), Math.round(a.getXRot()), Math.round(mc.player.getXRot()));
					});
				}
			}
			case "heli" -> {
				then(5, mc -> {
					command(mc, "gamemode survival @p");
					command(mc, "execute as @p at @s run tp @s ~ ~ ~ 0 0");
					command(mc, "execute at @p run summon rubymod:attack_heli ~ ~ ~3 {Rotation:[0f,0f]}");
					command(mc, "execute at @p run summon rubymod:tank ~ ~ ~60 {Rotation:[180f,0f]}");
				});
				then(10, mc -> command(mc, "ride @p mount @e[type=rubymod:attack_heli,limit=1,sort=nearest]"));
				then(10, mc -> {
					mc.player.setYRot(0);
					mc.player.setXRot(0);
					mc.options.keyJump.setDown(true);
				});
				then(30, mc -> mc.options.keyJump.setDown(false));
				then(5, mc -> heliY = aircraft(mc).getY());
				then(40, mc -> log("heli hover: drifted {} blocks vertically, speed {}", String.format("%.2f", aircraft(mc).getY() - heliY),
						String.format("%.2f", aircraft(mc).speed())));
				then(1, mc -> {
					mc.player.setXRot(40); // looking down must NOT fly it forward any more
				});
				then(30, mc -> {
					log("heli looking down, no keys: speed {}", String.format("%.2f", aircraft(mc).speed()));
					mc.player.setXRot(0);
					mc.options.keyUp.setDown(true);
				});
				then(40, mc -> {
					log("heli W held 2s: speed {} km/h, nose pitch {}", Math.round(aircraft(mc).speed() * 72), Math.round(aircraft(mc).getXRot()));
					mc.options.keyUp.setDown(false);
				});
				then(40, mc -> log("heli released 2s: speed {} km/h", Math.round(aircraft(mc).speed() * 72)));
				then(1, mc -> {
					for (var e : mc.level.entitiesForRendering()) {
						if (e instanceof dev.rubymod.entity.VehicleEntity v) {
							track = v;
						}
					}
				});
				then(1, mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
				// Aim the crosshair at the tank (look only) and use the gun.
				for (int i = 0; i < 40; i++) {
					int n = i;
					then(1, mc -> {
						if (track == null || aircraft(mc) == null) {
							return;
						}
						Vec3 to = track.getBoundingBox().getCenter().subtract(mc.player.getEyePosition());
						mc.player.setYRot((float) Math.toDegrees(Math.atan2(-to.x, to.z)));
						mc.player.setXRot((float) -Math.toDegrees(Math.atan2(to.y, Math.hypot(to.x, to.z))));
						if (n == 10) {
							heliHp = ((net.minecraft.world.entity.LivingEntity) track).getHealth();
						}
						if (n >= 10) {
							Trigger.fireAircraft(dev.rubymod.entity.AircraftType.Weapon.CANNON);
						}
						if (n == 20) {
							shot(mc, "heli-gun");
						}
					});
				}
				then(10, mc -> {
					float hp = ((net.minecraft.world.entity.LivingEntity) track).getHealth();
					log("heli chin gun: tank hp {} -> {} (look pitch {})", heliHp, hp, Math.round(mc.player.getXRot()));
					heliHp = hp;
					ClientPlayNetworking.send(new Payloads.AircraftCycle());
				});
				for (int i = 0; i < 4; i++) {
					then(8, mc -> {
						Vec3 to = track.getBoundingBox().getCenter().subtract(mc.player.getEyePosition());
						mc.player.setYRot((float) Math.toDegrees(Math.atan2(-to.x, to.z)));
						mc.player.setXRot((float) -Math.toDegrees(Math.atan2(to.y, Math.hypot(to.x, to.z))));
						Trigger.fireAircraft(dev.rubymod.entity.AircraftType.Weapon.ROCKETS);
					});
				}
				then(3, mc -> shot(mc, "heli-rockets"));
				then(40, mc -> log("heli rockets: tank hp {} -> {}, weapon {}", heliHp, ((net.minecraft.world.entity.LivingEntity) track).getHealth(),
						aircraft(mc).selectedWeapon()));
				then(5, mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_BACK));
				then(15, mc -> shot(mc, "heli-third"));
			}
			case "zoom" -> {
				then(5, mc -> {
					command(mc, "execute as @p at @s run tp @s ~ ~ ~ 0 0");
					command(mc, "execute at @p run summon rubymod:attack_heli ~ ~ ~3 {Rotation:[0f,0f]}");
					command(mc, "execute at @p run summon rubymod:tank ~ ~ ~90 {Rotation:[180f,0f]}");
				});
				then(10, mc -> command(mc, "ride @p mount @e[type=rubymod:attack_heli,limit=1,sort=nearest]"));
				then(10, mc -> {
					mc.player.setYRot(0);
					mc.player.setXRot(8);
					mc.options.keyJump.setDown(true);
				});
				then(25, mc -> mc.options.keyJump.setDown(false));
				then(30, mc -> shot(mc, "zoom-1x"));
				then(2, mc -> {
					for (int i = 0; i < 3; i++) {
						mc.mouseHandler.onScroll(mc.getWindow().handle(), 0, 1);
					}
					log("zoom after 3 scrolls up: {}x, hotbar slot {}", Vehicles.zoom, mc.player.getInventory().getSelectedSlot());
				});
				then(20, mc -> {
					log("zoomed fov {}", Math.round(mc.gameRenderer.mainCamera().getFov()));
					shot(mc, "zoom-8x");
					float before = mc.player.getYRot();
					mc.player.turn(100, 0);
					log("mouse turn at 8x: {} degrees (unzoomed would be 15)", String.format("%.2f", mc.player.getYRot() - before));
				});
				then(2, mc -> {
					mc.mouseHandler.onScroll(mc.getWindow().handle(), 0, -1);
					log("zoom after 1 scroll down: {}x", Vehicles.zoom);
				});
				then(5, mc -> command(mc, "ride @p dismount"));
				then(5, mc -> log("zoom after getting out: {}x", Vehicles.zoom));
				// Handheld: aim the Lancer and zoom.
				then(5, mc -> {
					command(mc, "give @p rubymod:lancer");
					mc.player.getInventory().setSelectedSlot(0);
				});
				then(10, mc -> {
					mc.player.getInventory().setSelectedSlot(java.util.stream.IntStream.range(0, 9)
							.filter(i -> mc.player.getInventory().getItem(i).getItem() instanceof dev.rubymod.item.LockOnLauncherItem).findFirst().orElse(0));
				});
				then(5, mc -> aim(mc, true));
				then(15, mc -> {
					int slot = mc.player.getInventory().getSelectedSlot();
					mc.mouseHandler.onScroll(mc.getWindow().handle(), 0, 1);
					mc.mouseHandler.onScroll(mc.getWindow().handle(), 0, 1);
					log("lancer zoom: {}x, slot unchanged {}", Vehicles.zoom, slot == mc.player.getInventory().getSelectedSlot());
				});
				then(15, mc -> shot(mc, "zoom-lancer"));
				then(2, mc -> aim(mc, false));
				then(3, mc -> log("lancer lowered: zoom {}x", Vehicles.zoom));
				// Tank: drive and zoom.
				then(5, mc -> command(mc, "ride @p mount @e[type=rubymod:tank,limit=1,sort=nearest]"));
				then(10, mc -> {
					mc.mouseHandler.onScroll(mc.getWindow().handle(), 0, 1);
					log("tank zoom: {}x, riding {}", Vehicles.zoom, mc.player.getVehicle() != null);
				});
				then(15, mc -> shot(mc, "zoom-tank"));
			}
			case "crew" -> {
				// 1. A crash with nobody to blame: the pilot dies with the aircraft.
				then(5, mc -> {
					command(mc, "rubywars phase war");
					command(mc, "gamemode survival @p");
					command(mc, "execute as @p at @s run tp @s ~ ~ ~ 180 0");
					command(mc, "execute at @p run summon rubymod:fighter_jet ~ ~40 ~ {Rotation:[180f,0f]}");
				});
				then(5, mc -> command(mc, "ride @p mount @e[type=rubymod:fighter_jet,limit=1,sort=nearest]"));
				then(5, mc -> aircraft(mc).launch(2.2));
				then(20, mc -> {
					IntegratedServer server = mc.getSingleplayerServer();
					server.execute(() -> {
						var p = server.getPlayerList().getPlayers().get(0);
						if (p.getVehicle() instanceof dev.rubymod.entity.AircraftEntity a) {
							a.hurtServer((net.minecraft.server.level.ServerLevel) p.level(), p.level().damageSources().generic(), 10000.0F);
						}
						log("crew: after the aircraft blew up (no attacker): pilot dead {}, health {}", p.isDeadOrDying(), p.getHealth());
					});
				});
				then(20, mc -> {
					if (mc.player.isDeadOrDying() || mc.gui.screen() instanceof net.minecraft.client.gui.screens.DeathScreen) {
						mc.player.respawn();
					}
				});
				then(10, mc -> {
					// Dying on Battle Day without a Heart eliminates you; bring the test player back.
					command(mc, "rubywars revive " + mc.player.getName().getString());
					command(mc, "gamemode survival @p");
				});
				// 2. Shot down by another player in war: the pilot dies and the shooter gets the kill.
				then(40, mc -> {
					command(mc, "execute as @p at @s run tp @s ~ ~ ~ 180 0");
					command(mc, "execute at @p run summon rubymod:fighter_jet ~ ~40 ~ {Rotation:[180f,0f]}");
				});
				then(5, mc -> command(mc, "ride @p mount @e[type=rubymod:fighter_jet,limit=1,sort=nearest]"));
				then(5, mc -> aircraft(mc).launch(2.2));
				then(20, mc -> {
					IntegratedServer server = mc.getSingleplayerServer();
					server.execute(() -> {
						var p = server.getPlayerList().getPlayers().get(0);
						var shooter = net.fabricmc.fabric.api.entity.FakePlayer.get((net.minecraft.server.level.ServerLevel) p.level(),
								new com.mojang.authlib.GameProfile(java.util.UUID.fromString("00000000-0000-0000-0000-0000000051b2"), "Gunner"));
						dev.rubymod.game.SeasonData.get().player(shooter.getUUID(), "Gunner");
						log("crew: before shot down: riding {}, canHurt {}", p.getVehicle(), dev.rubymod.game.Rules.canHurt(shooter, p));
						if (p.getVehicle() instanceof dev.rubymod.entity.AircraftEntity a) {
							dev.rubymod.game.SpawnShield.clear(p);
							dev.rubymod.game.Armor.hit((net.minecraft.server.level.ServerLevel) p.level(), a, null, shooter, 10000.0F);
						}
						log("crew: shot down by Gunner: riding {}, pilot dead {}, killer {}", p.getVehicle(), p.isDeadOrDying(),
								p.getLastDamageSource() == null ? "none" : p.getLastDamageSource().getEntity() == null ? "none" : p.getLastDamageSource().getEntity().getName().getString());
					});
				});
				then(20, mc -> {
					if (mc.player.isDeadOrDying() || mc.gui.screen() instanceof net.minecraft.client.gui.screens.DeathScreen) {
						mc.player.respawn();
					}
				});
				then(10, mc -> {
					// Dying on Battle Day without a Heart eliminates you; bring the test player back.
					command(mc, "rubywars revive " + mc.player.getName().getString());
					command(mc, "gamemode survival @p");
				});
				// 3. Hit confirmation on an animal: a rifle hit, then a rocket kill.
				then(40, mc -> {
					command(mc, "clear @p");
					command(mc, "give @p rubymod:arr_rifle");
					command(mc, "execute as @p at @s run tp @s ~ ~ ~ 0 0");
					command(mc, "execute at @p run summon minecraft:cow ~ ~ ~8 {NoAI:1b}");
				});
				then(10, mc -> {
					mc.player.getInventory().setSelectedSlot(0);
					ClientState.hitConfirm = null;
				});
				then(5, mc -> {
					for (var e : mc.level.entitiesForRendering()) {
						if (e instanceof net.minecraft.world.entity.animal.cow.Cow) {
							Vec3 to = e.getBoundingBox().getCenter().subtract(mc.player.getEyePosition());
							mc.player.setYRot((float) Math.toDegrees(Math.atan2(-to.x, to.z)));
							mc.player.setXRot((float) -Math.toDegrees(Math.atan2(to.y, Math.hypot(to.x, to.z))));
						}
					}
				});
				then(20, mc -> ClientPlayNetworking.send(new Payloads.Fire()));
				then(4, mc -> {
					var h = ClientState.hitConfirm;
					log("crew: rifle ammo {} (30 before), hit marker {} ms ago", mc.player.getMainHandItem().get(dev.rubymod.registry.ModComponents.AMMO),
							System.currentTimeMillis() - ClientState.hitMarkerAt);
					log("crew: rifle on a cow -> {}", h == null ? "no confirmation" : (h.destroyed() ? "KILLED " : "HIT ") + h.target() + " " + h.percentLeft() + "%");
					shot(mc, "crew-hit-cow");
				});
				then(5, mc -> {
					IntegratedServer server = mc.getSingleplayerServer();
					server.execute(() -> {
						var p = server.getPlayerList().getPlayers().get(0);
						var level = (net.minecraft.server.level.ServerLevel) p.level();
						for (var e : level.getEntitiesOfClass(net.minecraft.world.entity.animal.cow.Cow.class, p.getBoundingBox().inflate(20))) {
							Vec3 from = p.getEyePosition();
							level.addFreshEntity(dev.rubymod.entity.RocketEntity.shell(level, p, from, e.getBoundingBox().getCenter().subtract(from).normalize().scale(2.0), 3.0F));
						}
					});
				});
				then(15, mc -> {
					var h = ClientState.hitConfirm;
					log("crew: rocket on the cow -> {}", h == null ? "no confirmation" : (h.destroyed() ? (h.percentLeft() < 0 ? "KILLED " : "DESTROYED ") : "HIT ") + h.target());
					shot(mc, "crew-kill-cow");
				});
			}
			case "bot" -> {
				then(5, mc -> command(mc, "execute as @p run duel guns bot 2"));
				then(60, mc -> {
					log("bot duel: dim {}, score {}", mc.player.level().dimension().identifier(), botScore(mc));
					IntegratedServer server = mc.getSingleplayerServer();
					server.execute(() -> {
						var p = server.getPlayerList().getPlayers().get(0);
						var bots = p.level().getEntitiesOfClass(dev.rubymod.entity.SoldierEntity.class, p.getBoundingBox().inflate(200));
						log("bot duel server: {} soldiers near, player at {}, first {}", bots.size(), p.blockPosition(), bots.isEmpty() ? "-" : bots.get(0).blockPosition()
								+ " target " + bots.get(0).getTarget() + " removed " + bots.get(0).isRemoved());
					});
					shot(mc, "bot-start");
				});
				// Fight: auto-aim at the bot (the AutoTest tick aims at `track`) and shoot.
				for (int i = 0; i < 480; i++) {
					int n = i;
					then(4, mc -> {
						if (track == null || !track.isAlive()) {
							track = null;
							for (var e : mc.level.entitiesForRendering()) {
								if (e instanceof dev.rubymod.entity.SoldierEntity) {
									track = e;
								}
							}
						}
						if (ClientState.deathInfo != null && System.currentTimeMillis() - ClientState.deathInfoAt < 400 && !botShotKillcam) {
							botShotKillcam = true;
							shot(mc, "bot-killcam");
							log("bot death card: {} (killcam {})", GameHud.deathLine(ClientState.deathInfo), Killcam.active());
						}
						if (mc.player.isSpectator() || track == null) {
							return;
						}
						Integer ammo = mc.player.getMainHandItem().get(dev.rubymod.registry.ModComponents.AMMO);
						if (ammo != null && ammo == 0) {
							ClientPlayNetworking.send(new Payloads.Reload());
						} else if (botShotKillcam && mc.player.hasLineOfSight(track) && n % 3 == 0) { // hold fire until the bot gets a kill
							ClientPlayNetworking.send(new Payloads.Fire());
						}
						if (n % 25 == 0) {
							IntegratedServer server = mc.getSingleplayerServer();
							int botId = track.getId();
							server.execute(() -> {
								var p = server.getPlayerList().getPlayers().get(0);
								if (p.level().getEntity(botId) instanceof dev.rubymod.entity.SoldierEntity b) {
									log("bot server: target {}, hostile to me {}, sees me {}, my mode {}", b.getTarget() == null ? "none" : b.getTarget().getName().getString(),
											b.isHostileTo(p), b.hasLineOfSight(p), p.gameMode.getGameModeForPlayer());
								}
							});
							log("bot duel t{}: score {}, bot hp {} at {} (dist {}), my hp {}, bot target {}", n, botScore(mc), ((net.minecraft.world.entity.LivingEntity) track).getHealth(),
									track.blockPosition(), Math.round(track.distanceTo(mc.player)), mc.player.getHealth(),
									((net.minecraft.world.entity.Mob) track).getTarget());
						}
					});
				}
				then(5, mc -> {
					log("bot duel end: score {}, dim {}", botScore(mc), mc.player.level().dimension().identifier());
					shot(mc, "bot-scoreboard");
					track = null;
				});
				// Update notice: pretend this client has an old modpack.
				then(120, mc -> {
					IntegratedServer server = mc.getSingleplayerServer();
					server.execute(() -> {
						var p = server.getPlayerList().getPlayers().get(0);
						dev.rubymod.game.VersionCheck.onHello(p, "oldbuild");
						dev.rubymod.game.VersionCheck.onJoin(p);
					});
				});
				then(110, mc -> shot(mc, "version-notice"));
			}
			case "thirdguns" -> {
				String[] guns = {"arr_rifle", "service_pistol", "combat_shotgun", "longshot_sniper", "ruby_blaster", "rocket_launcher"};
				then(5, mc -> {
					command(mc, "clear @p");
					for (String gun : guns) {
						command(mc, "give @p rubymod:" + gun);
					}
					command(mc, "execute as @p at @s run tp @s ~ ~ ~ 0 0");
					mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT);
				});
				for (int i = 0; i < guns.length; i++) {
					int slot = i;
					String name = guns[i];
					then(10, mc -> mc.player.getInventory().setSelectedSlot(slot));
					then(12, mc -> shot(mc, "third-" + name));
				}
			}
			case "newstuff" -> {
				// --- No mobs, no hunger
				then(5, mc -> {
					command(mc, "gamemode survival @p");
					command(mc, "difficulty normal");
					command(mc, "execute at @p run summon minecraft:zombie ~3 ~ ~3");
					command(mc, "execute at @p run summon minecraft:cow ~-3 ~ ~3");
					mc.getSingleplayerServer().execute(() -> mc.getSingleplayerServer().getPlayerList().getPlayers().get(0).getFoodData().setFoodLevel(4));
				});
				then(40, mc -> {
					long zombies = mc.level.getEntitiesOfClass(net.minecraft.world.entity.monster.zombie.Zombie.class, mc.player.getBoundingBox().inflate(20)).size();
					long cows = mc.level.getEntitiesOfClass(net.minecraft.world.entity.animal.cow.Cow.class, mc.player.getBoundingBox().inflate(20)).size();
					log("no mobs: zombies {} cows {}, food {}", zombies, cows, mc.player.getFoodData().getFoodLevel());
				});
				// --- Goals
				then(5, mc -> {
					IntegratedServer server = mc.getSingleplayerServer();
					server.execute(() -> {
						var p = server.getPlayerList().getPlayers().get(0);
						dev.rubymod.game.Goals.add(server, p.getUUID(), "heart", 1);
						dev.rubymod.game.Goals.add(server, p.getUUID(), "ruby10", 4);
					});
				});
				then(20, mc -> {
					log("goals: stars {}, first goals {}", ClientState.research == null ? -1 : ClientState.research.points(),
							ClientState.research == null ? "none" : ClientState.research.goals().subList(0, 2));
					shot(mc, "goal-complete");
					mc.gui.setScreen(new ResearchScreen());
				});
				then(10, mc -> shot(mc, "goals-tab"));
				then(2, mc -> mc.gui.setScreen(null));
				// --- Jetpack
				then(5, mc -> {
					command(mc, "item replace entity @p armor.chest with rubymod:jetpack");
					command(mc, "execute as @p at @s run tp @s ~ ~ ~ 0 0");
				});
				then(10, mc -> {
					heliY = mc.player.getY();
					mc.options.keyJump.setDown(true);
				});
				for (int i = 0; i < 6; i++) {
					then(10, mc -> log("jetpack: height +{} fuel bar shown {}", String.format("%.1f", mc.player.getY() - heliY), Jetpack.wearing(mc.player)));
				}
				then(1, mc -> {
					shot(mc, "jetpack-hud");
					mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
				});
				then(6, mc -> shot(mc, "jetpack-back"));
				then(2, mc -> {
					mc.options.keyJump.setDown(false);
					mc.options.setCameraType(CameraType.FIRST_PERSON);
					command(mc, "execute as @p at @s run tp @s ~ -60 ~ 0 0");
				});
				then(30, mc -> log("jetpack: back on the ground, health {}", mc.player.getHealth()));
				// --- Holo Camouflage: a 3-wide wall disguised as grass, 4 blocks ahead
				then(5, mc -> {
					IntegratedServer server = mc.getSingleplayerServer();
					server.execute(() -> {
						var p = server.getPlayerList().getPlayers().get(0);
						var level = (net.minecraft.server.level.ServerLevel) p.level();
						p.teleportTo(level, Math.floor(p.getX()) + 0.5, Math.floor(p.getY()), Math.floor(p.getZ()) + 0.5, java.util.Set.of(), 0, 0, true);
						var base = p.blockPosition().south(4);
						for (int dx = -1; dx <= 1; dx++) {
							for (int dy = 0; dy <= 2; dy++) {
								var pos = base.offset(dx, dy, 0);
								level.setBlockAndUpdate(pos, dev.rubymod.registry.ModBlocks.HOLO_CAMO.defaultBlockState().setValue(dev.rubymod.block.HoloBlock.DISGUISED, true));
								if (level.getBlockEntity(pos) instanceof dev.rubymod.block.HoloBlockEntity holo) {
									holo.setOwner(p.getUUID());
									holo.setDisguise(net.minecraft.world.level.block.Blocks.MOSSY_STONE_BRICKS.defaultBlockState());
								}
							}
						}
						var stranger = net.fabricmc.fabric.api.entity.FakePlayer.get(level,
								new com.mojang.authlib.GameProfile(java.util.UUID.fromString("00000000-0000-0000-0000-0000000051b3"), "Stranger"));
						var shape = level.getBlockState(base).getCollisionShape(level, base, net.minecraft.world.phys.shapes.CollisionContext.of(stranger));
						var mine = level.getBlockState(base).getCollisionShape(level, base, net.minecraft.world.phys.shapes.CollisionContext.of(p));
						log("holo: solid for a stranger {}, solid for its owner {}", !shape.isEmpty(), !mine.isEmpty());
					});
				});
				then(20, mc -> shot(mc, "holo-wall"));
				then(2, mc -> {
					heliY = mc.player.getZ();
					mc.options.keyUp.setDown(true);
				});
				then(40, mc -> {
					mc.options.keyUp.setDown(false);
					log("holo: owner walked from z {} to {} (wall at +4)", String.format("%.1f", heliY), String.format("%.1f", mc.player.getZ()));
				});
			}
			case "attach" -> {
				then(5, mc -> command(mc, "give @a rubymod:arr_rifle[rubymod:attachments=[\"RED_DOT\",\"SUPPRESSOR\",\"GRIP\",\"EXTENDED_MAG\"]]"));
				then(15, mc -> mc.player.getInventory().setSelectedSlot(0));
				then(15, mc -> shot(mc, "attach-hip"));
				then(2, mc -> aim(mc, true));
				then(18, mc -> shot(mc, "attach-aim"));
				then(2, mc -> aim(mc, false));
				then(2, mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT));
				then(12, mc -> shot(mc, "attach-third"));
				then(2, mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
			}
			case "ghostbench" -> then(5, mc -> {
				var air = net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
				var wall = net.minecraft.world.level.block.Blocks.STONE_BRICKS.defaultBlockState();
				java.util.List<Integer> cells = new java.util.ArrayList<>();
				for (int y = 0; y < 8; y++) {
					for (int z = 0; z < 16; z++) {
						for (int x = 0; x < 16; x++) {
							boolean shell = x == 0 || z == 0 || x == 15 || z == 15 || y == 0 || y == 7;
							cells.add(shell ? 0 : -1);
						}
					}
				}
				var data = new dev.rubymod.industry.Blueprints.Data(16, 8, 16, java.util.List.of(wall), cells);
				long t0 = System.nanoTime();
				var shape = dev.rubymod.client.map.BlueprintGhost.shape(data, net.minecraft.core.Direction.NORTH);
				log("ghost shape for {} blocks took {} ms", data.blocks(), (System.nanoTime() - t0) / 1_000_000);
			});
			case "vehicles" -> vehiclesScript();
			case "progress" -> progressScript();
			case "special" -> specialScript();
			case "maps" -> mapsScript();
			case "solo" -> {
				// The four games that used to need two people, played by one.
				then(0, mc -> {
					command(mc, "time set noon");
					command(mc, "difficulty normal");
					command(mc, "gamemode survival @a");
				});
				for (String id : new String[] {"tanks", "air", "hideseek", "infection"}) {
					then(20, mc -> command(mc, "execute as @p run play " + id));
					then(id.equals("tanks") || id.equals("air") ? 560 : 300, mc -> onServer(mc, server -> pg(id).skipLobby()));
					then(60, mc -> command(mc, "effect give @a minecraft:resistance infinite 4 true"));
					then(140, mc -> {
						shot(mc, "solo-" + id + "-start");
						log("{} alone: {} | riding {}", id, pg(id).debugState(), mc.player.getVehicle());
					});
					if (id.equals("hideseek")) {
						then(5, mc -> onServer(mc, server -> pg(id).fastForward(40 * 20 - 5)));
						then(60, mc -> log("golems out: {}", pg(id).debugState()));
						then(200, mc -> {
							shot(mc, "solo-hideseek-golems");
							log("after 10s of golems: {}", pg(id).debugState());
						});
					} else {
						then(300, mc -> {
							shot(mc, "solo-" + id + "-later");
							log("{} 15s on: {}", id, pg(id).debugState());
						});
					}
					then(5, mc -> command(mc, "execute as @p run hub"));
					then(20, mc -> log("{} left: {}", id, pg(id).debugState()));
				}
			}
			case "parkreal" -> parkRealScript();
			case "parkhosts" -> parkHostsScript();
			case "parknew" -> parkNewScript();
			case "parkthrill" -> parkThrillScript();
			case "parkbooth" -> parkBoothScript();
			case "parkpretty" -> parkPrettyScript();
			case "parkbig" -> parkBigScript();
			case "parkfix" -> parkFixScript();
			case "parkfun" -> parkFunScript();
			case "parksplash" -> parkSplashScript();
			case "parkall" -> parkAllScript();
			case "parkcheck" -> parkCheckScript();
			case "parkview" -> parkViewScript(null);
			case "plazalook" -> plazaLookScript();
			case "parknew3" -> parkNew3Script();
			case "parkcheck2" -> parkCheck2Script();
			case "photocheck" -> photoCheckScript();
			case "homecheck" -> homeCheckScript();
			case "traincheck" -> trainCheckScript();
			case "finalcheck" -> finalCheckScript();
			case "trainlook" -> trainLookScript();
			case "streetlook" -> streetLookScript();
			case "parklook" -> parkLookScript();
			case "audit" -> auditScript();
			case "labelcheck" -> labelCheckScript();
			case "recheck" -> recheckScript();
			case "newlook" -> newLookScript();
			case "ridetest" -> rideTestScript();
			case "pickercheck" -> pickerCheckScript();
			case "familycheck" -> familyCheckScript();
			case "hostsweep" -> hostSweepScript();
			case "boatcheck" -> boatCheckScript();
			case "jetcheck" -> jetCheckScript();
			case "aimcheck" -> aimCheckScript();
			case "guardcheck" -> guardCheckScript();
			case "realcheck" -> realCheckScript();
			case "seasonscreens" -> seasonScreensScript();
			case "lightcheck" -> lightCheckScript();
			case "basecheck" -> baseCheckScript();
			case "clips" -> HelpFilms.script();
			case "coveragecheck" -> {
				then(5, mc -> {
					command(mc, "time set noon");
					command(mc, "gamemode survival @a");
				});
				then(100, mc -> onServer(mc, server -> {
					var p = me(server);
					var level = p.level();
					var b = p.blockPosition();
					level.setBlockAndUpdate(b.below(3), dev.rubymod.registry.ModBlocks.RUBY_HEART.defaultBlockState());
					dev.rubymod.game.Claims.onHeartPlaced(level, p, b.below(3));
					var ground = level.getHeightmapPos(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, b.offset(0, 0, 8));
					level.setBlockAndUpdate(ground, dev.rubymod.registry.ModBlocks.SENTRY_TURRET.defaultBlockState());
					var g2 = level.getHeightmapPos(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, b.offset(-6, 0, 4));
					level.setBlockAndUpdate(g2, dev.rubymod.registry.ModBlocks.TESLA_COIL.defaultBlockState());
					var g3 = level.getHeightmapPos(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, b.offset(6, 0, 4));
					level.setBlockAndUpdate(g3, dev.rubymod.registry.ModBlocks.SHIELD_GENERATOR.defaultBlockState());
					p.getInventory().setItem(0, new net.minecraft.world.item.ItemStack(dev.rubymod.registry.ModBlocks.SENTRY_TURRET.asItem()));
					p.getInventory().setSelectedSlot(0);
					p.teleportTo(level, b.getX() + 0.5, b.getY() + 6, b.getZ() - 6.5, java.util.Set.of(), 0, 30, false);
				}));
				then(80, mc -> {
					mc.player.setYRot(0);
					mc.player.setXRot(35);
				});
				then(30, mc -> shot(mc, "coverage"));
				then(20, mc -> mc.stop());
			}
			case "howitworks" -> {
				then(100, mc -> mc.gui.setScreen(new HowItWorksScreen()));
				for (String id : new String[] {"jeep", "breaching_charge", "light_ammo", "security_camera", "range_view", "heart_upgrade", "blueprint_watchtower"}) {
					then(10, mc -> {
						if (mc.gui.screen() instanceof HowItWorksScreen s) {
							s.pick(id);
						}
					});
					then(30, mc -> shot(mc, "howitworks-" + id + "-a"));
					then(40, mc -> shot(mc, "howitworks-" + id + "-b"));
				}
				then(5, mc -> command(mc, "op @a"));
				then(20, mc -> mc.gui.setScreen(new AdminScreen()));
				then(20, mc -> shot(mc, "howitworks-admin"));
				then(5, mc -> mc.gui.setScreen(new RubyMenuScreen()));
				then(20, mc -> shot(mc, "howitworks-menu"));
				then(20, mc -> mc.stop());
			}
			case "bridgecheck" -> bridgeCheckScript();
			case "collapsecheck" -> collapseCheckScript();
			case "skycheck" -> skyCheckScript();
			case "bikecheck" -> bikeCheckScript();
			case "firecheck" -> fireCheckScript();
			case "stormcheck" -> stormCheckScript();
			case "securitycheck" -> securityCheckScript();
			case "rangecheck" -> rangeCheckScript();
			case "grapplecheck" -> grappleCheckScript();
			case "borercheck" -> borerCheckScript();
			case "coasterspace" -> coasterSpaceScript();
			case "coasterride" -> coasterRideScript();
			case "armorycheck" -> armoryCheckScript();
			case "playthrough" -> playthroughScript();
			case "onyourown" -> soloScript();
			case "freshseason" -> freshScript();
			case "veterans" -> veteransScript();
			case "goldline" -> goldLineScript();
			case "showroom" -> showroomScript();
			case "smooth" -> polishScript();
			case "goalsview" -> goalsViewScript();
			case "hudcheck" -> hudCheckScript();
			case "beltyard" -> beltYardScript();
			case "drillgauge" -> drillGaugeScript();
			case "mining" -> miningScript();
			case "manualbelts" -> {
				// The Field Manual's belt page, at two GUI scales (does it all fit?).
				then(40, mc -> {
					ManualScreen m = new ManualScreen();
					mc.gui.setScreen(m);
					m.showPage(10);
				});
				then(20, mc -> shot(mc, "manual-belts"));
				then(5, mc -> ((ManualScreen) mc.gui.screen()).scrollToEnd());
				then(20, mc -> shot(mc, "manual-belts-end"));
				then(5, mc -> {
					((ManualScreen) mc.gui.screen()).showPage(4);
					((ManualScreen) mc.gui.screen()).scrollToEnd();
				});
				then(20, mc -> shot(mc, "manual-rift-end"));
				then(5, mc -> mc.options.guiScale().set(0));
				then(10, mc -> {
					log("done");
					mc.stop();
				});
			}
			case "dronecheck" -> droneCheckScript();
			case "altarcheck" -> altarCheckScript();
			case "homesgone" -> homesGoneScript();
			case "parknew2" -> parkNew2Script();
			case "parkview2" -> parkViewScript(java.util.Set.of("flume", "swings", "mansion"));
			case "parkswan" -> parkSwanScript();
			case "parkducks" -> parkDucksScript();
			case "parktour" -> parkTourScript();
			case "ridesmooth" -> rideSmoothScript();
			case "park" -> {
				// The hub's park: every ride, pad, game and toy.
				then(0, mc -> {
					command(mc, "time set noon");
					command(mc, "gamemode adventure @a");
				});
				then(40, mc -> command(mc, "execute as @p run hub"));
				then(120, mc -> {
					command(mc, "gamemode spectator @a");
					command(mc, "execute as @p at @s run tp @s 0.5 175 6.5 0 90");
				});
				then(80, mc -> shot(mc, "park-overview"));
				then(5, mc -> command(mc, "execute as @p at @s run tp @s 25 140 60 145 30"));
				then(60, mc -> shot(mc, "park-overview-2"));
				then(5, mc -> command(mc, "gamemode adventure @a"));
				// A launch pad.
				then(5, mc -> command(mc, "execute as @p at @s run tp @s 21.5 101 0.5 90 0"));
				then(20, mc -> {
					shot(mc, "park-pad-flying");
					log("pad flight: riding {} at {}", mc.player.getVehicle(), mc.player.position());
				});
				then(80, mc -> log("after the pad: {}", mc.player.position()));
				then(5, mc -> shot(mc, "park-funpark"));
				// The rollercoaster.
				then(5, mc -> command(mc, "execute as @p at @s run tp @s 43.5 101 0.5 270 0"));
				then(100, mc -> {
					shot(mc, "park-coaster");
					log("coaster: riding {} at {}", mc.player.getVehicle(), mc.player.position());
				});
				then(400, mc -> log("after the coaster: riding {} at {}", mc.player.getVehicle(), mc.player.position()));
				// Trampoline.
				then(5, mc -> command(mc, "execute as @p at @s run tp @s 64.5 101 -7.5 0 0"));
				then(14, mc -> {
					shot(mc, "park-trampoline");
					log("trampoline: y {}", mc.player.getY());
				});
				// The shooting gallery: start a round; throw at a target from the server.
				then(40, mc -> command(mc, "execute as @p at @s run tp @s 52.5 101 -1.5 180 10"));
				then(20, mc -> {
					shot(mc, "park-gallery");
					log("gallery: snowballs {}", mc.player.getInventory().countItem(net.minecraft.world.item.Items.SNOWBALL));
				});
				// The tower: slide, zipline.
				then(5, mc -> command(mc, "execute as @p at @s run tp @s 48.5 117 -43.5 90 0"));
				then(40, mc -> {
					shot(mc, "park-slide");
					log("slide: riding {} at {}", mc.player.getVehicle(), mc.player.position());
				});
				then(200, mc -> log("after the slide: {} in water {}", mc.player.position(), mc.player.isInWater()));
				then(5, mc -> command(mc, "execute as @p at @s run tp @s 40.5 117 -43.5 270 10"));
				then(40, mc -> {
					shot(mc, "park-zip");
					log("zip: riding {} at {}", mc.player.getVehicle(), mc.player.position());
				});
				then(160, mc -> log("after the zip: {}", mc.player.position()));
				// The cannon.
				then(5, mc -> command(mc, "execute as @p at @s run tp @s 0.5 101 20.5 160 0"));
				then(90, mc -> {
					shot(mc, "park-cannon");
					log("cannon: riding {} at {}", mc.player.getVehicle(), mc.player.position());
				});
				then(80, mc -> log("after the cannon: {} in water {}", mc.player.position(), mc.player.isInWater()));
				// Toys, fireworks, a bench, the jukebox, a fished catch, a swing.
				then(5, mc -> command(mc, "execute as @p at @s run tp @s 0.5 101 7.5 180 10"));
				then(10, mc -> onServer(mc, server -> {
					var me = me(server);
					var hub = server.getLevel(dev.rubymod.game.Hub.HUB);
					dev.rubymod.game.hub.HubPark.useBlock(me, new net.minecraft.core.BlockPos(3, 101, 10), hub.getBlockState(new net.minecraft.core.BlockPos(3, 101, 10)));
					dev.rubymod.game.hub.HubPark.useBlock(me, new net.minecraft.core.BlockPos(-6, 102, -4), hub.getBlockState(new net.minecraft.core.BlockPos(-6, 102, -4)));
					log("toys: chicken {} confetti {} ball {}", me.getInventory().countItem(net.minecraft.world.item.Items.CHICKEN), me.getInventory().countItem(net.minecraft.world.item.Items.FIREWORK_STAR), me.getInventory().countItem(net.minecraft.world.item.Items.SLIME_BALL));
				}));
				then(40, mc -> shot(mc, "park-fireworks"));
				then(5, mc -> onServer(mc, server -> {
					var me = me(server);
					var hub = server.getLevel(dev.rubymod.game.Hub.HUB);
					var pos = new net.minecraft.core.BlockPos(13, 101, 4);
					dev.rubymod.game.hub.HubPark.useBlock(me, pos, hub.getBlockState(pos));
					log("bench: riding {}", me.getVehicle());
				}));
				then(20, mc -> command(mc, "ride @p dismount"));
				then(5, mc -> onServer(mc, server -> {
					var me = me(server);
					var hub = server.getLevel(dev.rubymod.game.Hub.HUB);
					var item = new net.minecraft.world.entity.item.ItemEntity(hub, -1.5, 100.5, 52.5, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.COD));
					hub.addFreshEntity(item);
					log("fished: {} toy {}", item.getItem().getHoverName().getString(), dev.rubymod.game.hub.HubGames.isToy(item.getItem()));
					log("critters: {}", hub.getEntities((net.minecraft.world.entity.Entity) null, new net.minecraft.world.phys.AABB(-60, 60, -60, 60, 150, 60),
							e -> e.entityTags().contains("rubymod_critter")).stream().map(e -> e.getType().toShortString()).toList());
				}));
				then(5, mc -> command(mc, "execute as @p at @s run tp @s -46.5 102 -36.5 180 5"));
				then(30, mc -> onServer(mc, server -> {
					var me = me(server);
					var hub = server.getLevel(dev.rubymod.game.Hub.HUB);
					var pos = new net.minecraft.core.BlockPos(-46, 102, -40);
					dev.rubymod.game.hub.HubPark.useBlock(me, pos, hub.getBlockState(pos));
					log("stage busy {}", dev.rubymod.game.hub.HubGames.stageBusy());
				}));
				then(40, mc -> shot(mc, "park-stage"));
				// Mini golf: stand on the first tee.
				then(5, mc -> command(mc, "execute as @p at @s run tp @s -53.5 101 36.5 90 30"));
				then(30, mc -> {
					shot(mc, "park-golf");
					onServer(mc, server -> log("golf balls: {}", server.getLevel(dev.rubymod.game.Hub.HUB).getEntities((net.minecraft.world.entity.Entity) null,
							new net.minecraft.world.phys.AABB(-60, 95, 30, -30, 110, 60), e -> e.entityTags().contains("rubymod_golf_ball")).size()));
				});
				// Swings.
				then(5, mc -> command(mc, "execute as @p at @s run tp @s 7.5 101 59.5 0 0"));
				then(20, mc -> onServer(mc, server -> {
					var me = me(server);
					var hub = server.getLevel(dev.rubymod.game.Hub.HUB);
					var seats = hub.getEntities(net.minecraft.world.entity.EntityTypes.INTERACTION, new net.minecraft.world.phys.AABB(4, 95, 58, 11, 110, 67), x -> true);
					log("swing seats {}", seats.size());
					if (!seats.isEmpty()) {
						me.startRiding(seats.get(0), true, true);
					}
				}));
				then(120, mc -> {
					shot(mc, "park-swing");
					log("swinging: {}", mc.player.position());
				});
				then(5, mc -> command(mc, "ride @p dismount"));
				// Parkour: fall off, back to the checkpoint.
				then(5, mc -> command(mc, "execute as @p at @s run tp @s -21.5 103 -35.5 180 10"));
				then(30, mc -> shot(mc, "park-parkour"));
				then(5, mc -> command(mc, "execute as @p at @s run tp @s -21.5 95 -50.5 180 10"));
				then(20, mc -> log("after falling off the parkour: {}", mc.player.position()));
				then(5, mc -> command(mc, "execute as @p at @s run tp @s -45.5 101 -27.5 180 0"));
				then(30, mc -> shot(mc, "park-photo"));
			}
			case "help" -> {
				// Instructions: up the first time ever, hidden after that, N brings them back (and that's remembered).
				then(0, mc -> {
					try {
						java.nio.file.Files.deleteIfExists(net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir().resolve("rubywars_help.txt"));
					} catch (java.io.IOException e) {
						throw new RuntimeException(e);
					}
				});
				for (int round = 1; round <= 2; round++) {
					int n = round;
					then(20, mc -> command(mc, "execute as @p run play koth"));
					then(140, mc -> {
						shot(mc, "help-lobby-" + n);
						log("lobby visit {}: card on screen {}", n, HowToCard.bottom() > 0);
					});
					then(5, mc -> command(mc, "execute as @p run hub"));
				}
				then(20, mc -> command(mc, "execute as @p run play koth"));
				then(100, mc -> HowToCard.helpKey(mc));
				then(20, mc -> {
					shot(mc, "help-pressed-n");
					log("after N: card on screen {}", HowToCard.bottom() > 0);
				});
				then(5, mc -> command(mc, "execute as @p run hub"));
				then(20, mc -> command(mc, "execute as @p run play koth"));
				then(140, mc -> {
					log("visit after turning it on: card on screen {}", HowToCard.bottom() > 0);
					try {
						log("help file: {}", java.nio.file.Files.readAllLines(net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir().resolve("rubywars_help.txt")));
					} catch (java.io.IOException e) {
						throw new RuntimeException(e);
					}
				});
				then(5, mc -> command(mc, "execute as @p run hub"));
			}
			case "howto" -> {
				// The lobby's how-to card, the titles that fit the screen, and the vehicle displays.
				then(0, mc -> command(mc, "difficulty normal"));
				then(20, mc -> command(mc, "execute as @p run play koth"));
				then(160, mc -> shot(mc, "howto-lobby"));
				then(40, mc -> onServer(mc, server -> pg("koth").skipLobby()));
				then(15, mc -> shot(mc, "howto-countdown"));
				then(45, mc -> shot(mc, "howto-roundstart"));
				then(60, mc -> onServer(mc, server -> dev.rubymod.game.Alerts.title(me(server), "THE BOTS WIN THIS ROUND",
						"A bot was the last one standing. Try again, and this time stay inside the zone as it closes in!", net.minecraft.ChatFormatting.RED)));
				then(25, mc -> shot(mc, "howto-longtitle"));
				then(5, mc -> command(mc, "execute as @p run hub"));
				then(20, mc -> command(mc, "execute as @p run play tanks"));
				then(560, mc -> onServer(mc, server -> pg("tanks").skipLobby()));
				then(200, mc -> shot(mc, "howto-tank"));
				then(5, mc -> command(mc, "execute as @p run hub"));
				then(20, mc -> command(mc, "execute as @p run play air"));
				then(560, mc -> onServer(mc, server -> pg("air").skipLobby()));
				then(200, mc -> shot(mc, "howto-air"));
				then(5, mc -> command(mc, "execute as @p run hub"));
			}
			case "strikes" -> strikesScript();
			case "planes" -> planesScript();
			case "showcase" -> showcaseScript();
			case "industry" -> industryScript();
			case "yard" -> yardScript();
			default -> {
				gunsScript();
				tourScript();
				vehiclesScript();
				planesScript();
			}
		}
		then(20, mc -> {
			log("done");
			mc.stop();
		});
	}

	/** Each party game's second and third maps, from above; then the hub's podium and a how-to card. */
	private static void mapsScript() {
		then(0, mc -> {
			command(mc, "time set noon");
			command(mc, "gamemode creative @a");
		});
		String[][] games = {{"koth", "34"}, {"ctf", "46"}, {"gungame", "34"}, {"tanks", "70"}};
		for (String[] game : games) {
			for (int round = 1; round <= 2; round++) {
				int n = round;
				then(20, mc -> command(mc, "execute as @p run play " + game[0]));
				// The arena builds a little at a time.
				then(game[0].equals("tanks") ? 500 : 260, mc -> {
					command(mc, "gamemode spectator @a");
					command(mc, "execute as @p at @s run tp @s ~ ~" + game[1] + " ~ 0 90");
				});
				then(40, mc -> {
					shot(mc, "maps-" + game[0] + "-" + n);
					log("{}: {}", game[0], pg(game[0]).debugState());
				});
				then(5, mc -> command(mc, "execute as @p run hub"));
			}
		}
		// The podium (someone has to have some XP first).
		then(20, mc -> onServer(mc, server -> {
			var me = me(server);
			dev.rubymod.game.Stats.addXp(me.getUUID(), me.getName().getString(), 4000);
			dev.rubymod.game.Stats.addXp(java.util.UUID.nameUUIDFromBytes("a".getBytes()), "Notch", 2500);
			dev.rubymod.game.Stats.addXp(java.util.UUID.nameUUIDFromBytes("b".getBytes()), "jeb_", 900);
			dev.rubymod.game.Cosmetics.select(me, "set_ocean");
		}));
		then(5, mc -> {
			command(mc, "gamemode adventure @a");
			command(mc, "execute as @p at @s run tp @s 11.5 102 2.5 -90 -5");
		});
		then(260, mc -> {
			shot(mc, "maps-podium");
			onServer(mc, server -> log("podium statues: {}", server.getLevel(dev.rubymod.game.Hub.HUB).getEntities((net.minecraft.world.entity.Entity) null,
					new net.minecraft.world.phys.AABB(14, 100, -4, 24, 110, 8), e -> e.entityTags().contains("rubymod_hub_podium")).size()));
		});
		then(5, mc -> ProfileScreen.data = null);
		then(5, mc -> mc.gui.setScreen(new ProfileScreen()));
		then(60, mc -> shot(mc, "maps-profile"));
		then(5, mc -> mc.gui.setScreen(null));
		// A how-to card.
		then(5, mc -> command(mc, "execute as @p run play convoy"));
		then(60, mc -> mc.gui.setScreen(null));
		then(30, mc -> shot(mc, "maps-howto"));
		then(5, mc -> command(mc, "execute as @p run hub"));
	}

	/** The hub's gallery and war room, a ruby meteor, the convoy's horn and blackout, Horde's vote. */
	private static void specialScript() {
		then(0, mc -> {
			command(mc, "time set noon");
			command(mc, "gamemode creative @a");
		});
		// A meteor, out in the world.
		then(40, mc -> onServer(mc, server -> {
			var at = dev.rubymod.game.BattleDirector.meteor(server.overworld());
			log("meteor at {}", at);
			if (at != null) {
				me(server).teleportTo(server.overworld(), at.getX() + 9.5, at.getY() + 9, at.getZ() + 0.5, java.util.Set.of(), 90, 40, true);
			}
		}));
		then(60, mc -> shot(mc, "special-meteor"));
		// The hub: something in the gallery, and the war room's table.
		then(5, mc -> command(mc, "execute as @p run hub"));
		then(60, mc -> onServer(mc, server -> {
			var hub = server.getLevel(dev.rubymod.game.Hub.HUB);
			dev.rubymod.game.Hub.showcase(hub, new net.minecraft.core.BlockPos(-7, dev.rubymod.game.Hub.FLOOR, -7), 15, 31, "Tester", "Fountain");
		}));
		then(10, mc -> command(mc, "execute as @p at @s run tp @s -18.5 103 6.5 90 -5"));
		then(60, mc -> shot(mc, "special-gallery"));
		then(5, mc -> command(mc, "execute as @p at @s run tp @s 0.5 102 -4.5 180 25"));
		then(60, mc -> {
			shot(mc, "special-warroom");
			onServer(mc, server -> {
				var hub = server.getLevel(dev.rubymod.game.Hub.HUB);
				log("war room displays: {}", hub.getEntities((net.minecraft.world.entity.Entity) null, new net.minecraft.world.phys.AABB(-4, 100, -13, 4, 106, -5),
						e -> e.entityTags().contains("rubymod_hub_war")).size());
			});
		});
		// The convoy: the horn, then into Ember Town's blackout.
		then(5, mc -> command(mc, "gamemode survival @a"));
		then(5, mc -> command(mc, "execute as @p run play convoy"));
		then(80, mc -> {
			if (mc.gui.screen() instanceof dev.rubymod.client.convoy.ConvoyScreen s) {
				s.pick(1);
			}
		});
		for (int i = 0; i < 14; i++) {
			then(40, mc -> log("waiting: {}", dev.rubymod.game.convoy.Convoy.debugState()));
		}
		then(5, mc -> onServer(mc, server -> {
			var me = me(server);
			me.addEffect(new net.minecraft.world.effect.MobEffectInstance(net.minecraft.world.effect.MobEffects.RESISTANCE, -1, 4, false, false));
			dev.rubymod.game.convoy.Convoy.testSkip(server, "start");
		}));
		then(60, mc -> onServer(mc, server -> dev.rubymod.game.convoy.Convoy.testSkip(server, "goto:60")));
		then(120, mc -> onServer(mc, server -> {
			var me = me(server);
			log("horn in kit: {}, used: {}, again: {} | {}", me.getInventory().countItem(net.minecraft.world.item.Items.GOAT_HORN),
					dev.rubymod.game.convoy.Convoy.useItem(me, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.GOAT_HORN)),
					dev.rubymod.game.convoy.Convoy.useItem(me, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.GOAT_HORN)),
					dev.rubymod.game.convoy.Convoy.debugState());
		}));
		then(20, mc -> shot(mc, "special-horn"));
		then(5, mc -> onServer(mc, server -> dev.rubymod.game.convoy.Convoy.testSkip(server, "goto:" + (202 + 112))));
		then(100, mc -> {
			shot(mc, "special-blackout");
			onServer(mc, server -> log("blackout: darkness {} | {}", me(server).hasEffect(net.minecraft.world.effect.MobEffects.DARKNESS),
					dev.rubymod.game.convoy.Convoy.debugState()));
		});
		then(5, mc -> command(mc, "execute as @p at @s run tp @s ~30 ~ ~"));
		then(40, mc -> onServer(mc, server -> log("away from the truck: darkness {}", me(server).hasEffect(net.minecraft.world.effect.MobEffects.DARKNESS))));
		then(5, mc -> command(mc, "execute as @p run hub"));
		// Horde: no vote before a Brute wave; the command answers.
		then(40, mc -> command(mc, "execute as @p run play horde"));
		then(100, mc -> onServer(mc, server -> log("horde vote with none open: {}", dev.rubymod.game.Horde.vote(me(server), "guns"))));
		then(5, mc -> command(mc, "execute as @p run hub"));
	}

	/** Look at a point (client side, as a player would). */
	private static void lookAt(Minecraft mc, net.minecraft.world.phys.Vec3 at) {
		var d = at.subtract(mc.player.getEyePosition());
		mc.player.setYRot((float) Math.toDegrees(Math.atan2(-d.x, d.z)));
		mc.player.setXRot((float) -Math.toDegrees(Math.atan2(d.y, Math.sqrt(d.x * d.x + d.z * d.z))));
	}

	private static void clickBlock(Minecraft mc, net.minecraft.core.BlockPos pos) {
		lookAt(mc, net.minecraft.world.phys.Vec3.atCenterOf(pos));
		mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, new net.minecraft.world.phys.BlockHitResult(net.minecraft.world.phys.Vec3.atCenterOf(pos),
				net.minecraft.core.Direction.UP, pos, false));
	}

	/** The inventory slot holding the item with this name, or -1. */
	private static int slotOf(Minecraft mc, String name) {
		for (int i = 0; i < 36; i++) {
			if (mc.player.getInventory().getItem(i).getHoverName().getString().equals(name)) {
				return i;
			}
		}
		return -1;
	}

	private static int slotOf(Minecraft mc, net.minecraft.world.item.Item item) {
		for (int i = 0; i < 9; i++) {
			if (mc.player.getInventory().getItem(i).is(item)) {
				return i;
			}
		}
		return -1;
	}

	private static final StringBuilder RIDE_TRACE = new StringBuilder();

	/** A flight from the plaza, traced tick by tick on the client to see whether it moves evenly. */
	private static void rideSmoothScript() {
		then(0, mc -> command(mc, "time set noon"));
		then(40, mc -> command(mc, "execute as @p run hub"));
		then(140, mc -> command(mc, "execute as @p at @s run tp @s 18.5 101 0.5 90 0"));
		then(10, mc -> command(mc, "execute as @p at @s run tp @s 21.5 101 0.5 90 0"));
		for (int i = 0; i < 60; i++) {
			then(1, mc -> {
				var v = mc.player.getVehicle();
				RIDE_TRACE.append(String.format(java.util.Locale.ROOT, "%.2f/%.2f%s ", mc.player.getX(), mc.player.getY(), v == null ? "-" : ""));
			});
		}
		then(1, mc -> log("ride trace: {}", RIDE_TRACE));
	}

	/** Photos of every part of the hub park from above, to judge how it looks. */
	private static void parkTourScript() {
		String[][] views = {
			{"overview", "75 145 75", "5 100 5"},
			{"plaza", "22 115 22", "0 101 0"},
			{"funpark", "80 116 26", "56 101 0"},
			{"funpark2", "56 108 -26", "56 101 4"},
			{"coaster", "34 112 -2", "22 104 -22"},
			{"tower", "64 118 -26", "44 106 -44"},
			{"pond", "20 113 76", "0 101 56"},
			{"golf", "-22 114 66", "-46 100 44"},
			{"stage", "-28 112 -16", "-46 101 -34"},
			{"parkour", "-6 118 -46", "-22 104 -70"},
			{"gallery", "-24 108 18", "-41 100 6"},
			{"cannon", "8 106 26", "0 101 18"},
			{"close-train", "41 104 5", "42 101 0"},
			{"close-carousel", "56 104 15", "63 102 10"},
			{"close-ducks", "49.5 102.5 -2", "49 102 -8"},
			{"close-rink", "51 105 4", "51 101 12"},
			{"close-golf", "-50 106 30", "-44 101 40"},
			{"close-golf2", "-50 106 58", "-44 101 46"},
			{"close-stage", "-46 105 -26", "-46 103 -40"},
			{"close-village", "-6 106 40", "4 101 52"},
		};
		then(0, mc -> {
			command(mc, "time set noon");
			command(mc, "gamerule doDaylightCycle false");
		});
		then(40, mc -> command(mc, "execute as @p run hub"));
		then(160, mc -> command(mc, "gamemode creative @p"));
		for (String[] v : views) {
			then(20, mc -> { mc.player.getAbilities().flying = true; command(mc, "execute in rubymod:hub run tp @p " + v[1] + " facing " + v[2]); });
			then(70, mc -> shot(mc, "tour-" + v[0]));
		}
	}

	/** Right-click the host villager nearest {@code at}, as a player would. */
	private static void talk(Minecraft mc, double x, double y, double z) {
		var box = new net.minecraft.world.phys.AABB(x - 2, y - 1, z - 2, x + 2, y + 3, z + 2);
		var hosts = mc.level.getEntitiesOfClass(net.minecraft.world.entity.npc.villager.Villager.class, box);
		log("talk: hosts near ({}, {}, {}): {}", x, y, z, hosts.size());
		if (!hosts.isEmpty()) {
			var v = hosts.get(0);
			lookAt(mc, v.getEyePosition());
			mc.gameMode.interact(mc.player, v, new net.minecraft.world.phys.EntityHitResult(v), InteractionHand.MAIN_HAND);
		}
	}

	/** Press button {@code key} on the host card that's open (logging what it offers). */
	private static void press(Minecraft mc, String key) {
		if (mc.gui.screen() instanceof HostScreen h) {
			log("card: {} buttons {}", h.host(), h.keys());
			int i = h.keys().indexOf(key);
			h.pick(i < 0 ? 0 : i);
		} else {
			log("card: NO CARD (screen {})", mc.gui.screen() == null ? "none" : mc.gui.screen().getClass().getSimpleName());
		}
	}

	private static void host(Minecraft mc, String tp, double x, double y, double z) {
		command(mc, "execute in rubymod:hub run tp @p " + tp);
	}

	private static void parkDucksScript() {
		then(0, mc -> command(mc, "gamemode adventure @a"));
		then(40, mc -> command(mc, "execute as @p run hub"));
		then(160, mc -> {
		});
		// Dot: the duck shoot.
		then(10, mc -> command(mc, "execute in rubymod:hub run tp @p 53.0 101 -1.5 135 0"));
		then(20, mc -> talk(mc, 54.5, 101, -2.5));
		then(10, mc -> press(mc, "play"));
		then(10, mc -> command(mc, "execute in rubymod:hub run tp @p 49.5 101 -2.5 180 0"));
		then(10, mc -> log("ducks: snowballs {} at {}", mc.player.getInventory().countItem(net.minecraft.world.item.Items.SNOWBALL), mc.player.blockPosition()));
		for (int k = 0; k < 6; k++) {
			then(8, mc -> {
				var ducks = mc.level.getEntitiesOfClass(net.minecraft.world.entity.Display.ItemDisplay.class,
						new net.minecraft.world.phys.AABB(44, 101, -11, 54, 106, -6), d -> d.getXRot() < 10);
				int slot = slotOf(mc, net.minecraft.world.item.Items.SNOWBALL);
				log("ducks: {} up, snowball slot {}, pos {}", ducks.size(), slot, ducks.isEmpty() ? "-" : ducks.get(0).position());
				if (!ducks.isEmpty() && slot >= 0) {
					mc.player.getInventory().setSelectedSlot(slot);
					var d = ducks.get(0);
					lookAt(mc, d.position().add(0, 0.6, 0));
				}
			});
			then(2, mc -> mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND));
		}
		then(20, mc -> shot(mc, "host-ducks"));
		then(40, mc -> onServer(mc, server -> {
			var hub = server.getLevel(dev.rubymod.game.Hub.HUB);
			int n = 0;
			for (var e : hub.getAllEntities()) {
				if (e instanceof net.minecraft.world.entity.Display.ItemDisplay) {
					n++;
				}
			}
			log("server item displays in the hub: {}", n);
			var all = hub.getEntitiesOfClass(net.minecraft.world.entity.Display.ItemDisplay.class, new net.minecraft.world.phys.AABB(40, 95, -15, 60, 110, 0));
			for (var d : all) {
				log("server display {} at {} item {}", d.getId(), d.position(), d.getItemStack().get(net.minecraft.core.component.DataComponents.ITEM_MODEL));
			}
			log("client displays near: {}", mc.level.getEntitiesOfClass(net.minecraft.world.entity.Display.ItemDisplay.class, new net.minecraft.world.phys.AABB(40, 95, -15, 60, 110, 0)).size());
		}));
	}

	private static void parkSwanScript() {
		then(0, mc -> command(mc, "gamemode adventure @a"));
		then(40, mc -> command(mc, "execute as @p run hub"));
		then(160, mc -> {
		});
		// A swan boat.
		then(5, mc -> command(mc, "execute in rubymod:hub run tp @p -7.5 101 48.5 90 20"));
		then(40, mc -> {
			var boats = mc.level.getEntitiesOfClass(net.minecraft.world.entity.vehicle.boat.AbstractBoat.class, mc.player.getBoundingBox().inflate(8));
			log("swans: boats near {}", boats.size());
			if (!boats.isEmpty()) {
				var b = boats.get(0);
				lookAt(mc, b.position());
				mc.gameMode.interact(mc.player, b, new net.minecraft.world.phys.EntityHitResult(b), InteractionHand.MAIN_HAND);
			}
		});
		then(10, mc -> {
			log("swans: riding {}", mc.player.isPassenger());
			mc.options.keyUp.setDown(true);
		});
		then(30, mc -> {
			mc.options.keyUp.setDown(false);
			log("swans: paddled to {}", mc.player.position());
			shot(mc, "new-swan");
		});
		then(5, mc -> command(mc, "ride @p dismount"));
		then(5, mc -> command(mc, "gamemode creative @p"));
		then(20, mc -> {
			mc.player.getAbilities().flying = true;
			command(mc, "execute in rubymod:hub run tp @p -10 104 46 facing -3 101 52");
		});
		then(60, mc -> shot(mc, "swan-view"));
	}

	private static void tpHub(Minecraft mc, String where) {
		command(mc, "execute in rubymod:hub run tp @p " + where);
	}

	/** The Thrill Zone, the booths, the Speedway, pets and the seasons. */
	private static void parkThrillScript() {
		then(0, mc -> {
			command(mc, "time set noon");
			command(mc, "gamemode adventure @a");
		});
		then(40, mc -> command(mc, "execute as @p run hub"));
		// The Drop Tower, all the way.
		then(160, mc -> tpHub(mc, "93.5 101 33.5 90 0"));
		then(30, mc -> talk(mc, 93.5, 101, 35.5));
		then(20, mc -> press(mc, "play"));
		then(10, mc -> log("drop: riding {}", mc.player.isPassenger()));
		then(260, mc -> {
			log("drop: at {}", mc.player.position());
			shot(mc, "thrill-drop-top");
		});
		then(200, mc -> log("drop: after riding {} at {}", mc.player.isPassenger(), mc.player.blockPosition()));
		// The Pirate Ship, part of the way.
		then(5, mc -> tpHub(mc, "79.5 101 38.5 180 0"));
		then(30, mc -> talk(mc, 79.5, 101, 36.5));
		then(20, mc -> press(mc, "play"));
		then(10, mc -> log("ship: riding {}", mc.player.isPassenger()));
		then(330, mc -> {
			log("ship: at {}", mc.player.position());
			shot(mc, "thrill-ship");
		});
		then(5, mc -> command(mc, "ride @p dismount"));
		then(10, mc -> log("ship: off at {}", mc.player.blockPosition()));
		// Teacups.
		then(5, mc -> tpHub(mc, "66.5 101 40.5 0 0"));
		then(30, mc -> talk(mc, 66.5, 101, 42.5));
		then(20, mc -> press(mc, "play"));
		then(60, mc -> {
			log("cups: riding {}", mc.player.isPassenger());
			shot(mc, "thrill-cups");
		});
		then(5, mc -> command(mc, "ride @p dismount"));
		// The balloon.
		then(5, mc -> tpHub(mc, "97.5 101 34.5 0 0"));
		then(30, mc -> talk(mc, 97.5, 101, 36.5));
		then(20, mc -> press(mc, "play"));
		then(10, mc -> log("balloon: riding {}", mc.player.isPassenger()));
		then(500, mc -> {
			log("balloon: at {}", mc.player.position());
			shot(mc, "thrill-balloon");
		});
		then(5, mc -> command(mc, "ride @p dismount"));
		// High Striker: mallet, power bar, swing at the top.
		then(10, mc -> tpHub(mc, "82.5 101 51.5 180 0"));
		then(30, mc -> talk(mc, 80.5, 101, 51.5));
		then(20, mc -> press(mc, "play"));
		then(10, mc -> {
			log("striker: holding {}", mc.player.getMainHandItem().getHoverName().getString());
			mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);
		});
		then(18, mc -> mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND));
		then(10, mc -> shot(mc, "thrill-striker"));
		then(10, mc -> log("striker: teddy {}", mc.player.getInventory().countItem(net.minecraft.world.item.Items.STICK)));
		// Hoop Shot.
		then(10, mc -> tpHub(mc, "88.0 101 50.5 0 0"));
		then(30, mc -> talk(mc, 85.5, 101, 51.5));
		then(20, mc -> press(mc, "play"));
		for (int i = 0; i < 6; i++) {
			then(12, mc -> {
				lookAt(mc, new net.minecraft.world.phys.Vec3(88.0, 106.8, 54.4));
				mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);
			});
		}
		then(30, mc -> shot(mc, "thrill-hoops"));
		// Ring Toss.
		then(10, mc -> tpHub(mc, "93.0 101 50.5 0 0"));
		then(30, mc -> talk(mc, 90.5, 101, 51.5));
		then(20, mc -> press(mc, "play"));
		for (int i = 0; i < 6; i++) {
			then(12, mc -> {
				lookAt(mc, new net.minecraft.world.phys.Vec3(93.0, 102.65, 54.0));
				mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);
			});
		}
		then(30, mc -> shot(mc, "thrill-rings"));
		// Whack-a-Mole.
		then(10, mc -> tpHub(mc, "97.5 101 51.8 0 40"));
		then(30, mc -> talk(mc, 95.5, 101, 51.5));
		then(20, mc -> press(mc, "play"));
		for (int i = 0; i < 40; i++) {
			then(5, mc -> {
				var moles = mc.level.getEntitiesOfClass(net.minecraft.world.entity.Display.ItemDisplay.class, new net.minecraft.world.phys.AABB(95.5, 101.7, 52.5, 99.5, 103, 55.5));
				for (var m : moles) {
					var hits = mc.level.getEntitiesOfClass(net.minecraft.world.entity.Interaction.class, new net.minecraft.world.phys.AABB(m.getX() - 0.3, 101.5, m.getZ() - 0.3, m.getX() + 0.3, 103, m.getZ() + 0.3));
					if (!hits.isEmpty()) {
						lookAt(mc, hits.get(0).position().add(0, 0.4, 0));
						mc.gameMode.attack(mc.player, hits.get(0));
						break;
					}
				}
			});
		}
		then(10, mc -> shot(mc, "thrill-moles"));
		then(500, mc -> log("booths: teddies {}", mc.player.getInventory().countItem(net.minecraft.world.item.Items.STICK)));
		// Penny: a puppy.
		then(10, mc -> tpHub(mc, "8.5 101 9.5 0 0"));
		then(30, mc -> talk(mc, 8.5, 101, 11.5));
		then(20, mc -> press(mc, "wolf"));
		then(40, mc -> log("pets: wolves near {}", mc.level.getEntitiesOfClass(net.minecraft.world.entity.animal.wolf.Wolf.class, mc.player.getBoundingBox().inflate(6)).size()));
		// The Speedway: a race on our own.
		then(10, mc -> tpHub(mc, "-86.5 101 2.5 180 0"));
		then(40, mc -> talk(mc, -86.5, 101, 0.5));
		then(20, mc -> press(mc, "play"));
		then(20, mc -> {
			log("karts: riding {} at {}", mc.player.isPassenger(), mc.player.position());
			shot(mc, "speedway-grid");
		});
		then(400, mc -> mc.options.keyUp.setDown(true));
		then(40, mc -> {
			mc.options.keyUp.setDown(false);
			log("karts: drove to {}", mc.player.position());
			shot(mc, "speedway-drive");
		});
		then(5, mc -> command(mc, "ride @p dismount"));
		// Photos, including the seasons.
		String[][] views = {
			{"speedway", "-60 122 30", "-88 101 6"},
			{"thrill", "112 125 70", "84 103 40"},
			{"booths", "90 106 44", "90 102 54"},
		};
		then(5, mc -> command(mc, "gamemode creative @p"));
		for (String[] v : views) {
			then(20, mc -> {
				mc.player.getAbilities().flying = true;
				tpHub(mc, v[1] + " facing " + v[2]);
			});
			then(60, mc -> shot(mc, "view-" + v[0]));
		}
		for (String season : new String[] {"winter", "halloween"}) {
			then(10, mc -> onServer(mc, server -> {
				System.setProperty("rubywars.season", season);
				dev.rubymod.game.hub.HubPark.build(server.getLevel(dev.rubymod.game.Hub.HUB));
			}));
			then(60, mc -> {
				mc.player.getAbilities().flying = true;
				tpHub(mc, "-1 106 9 facing -9 102 1");
			});
			then(60, mc -> shot(mc, "season-" + season));
		}
		then(10, mc -> onServer(mc, server -> {
			System.clearProperty("rubywars.season");
			dev.rubymod.game.hub.HubPark.build(server.getLevel(dev.rubymod.game.Hub.HUB));
		}));
	}

	private static void parkBoothScript() {
		then(0, mc -> command(mc, "gamemode adventure @a"));
		then(40, mc -> command(mc, "execute as @p run hub"));
		then(160, mc -> {
		});
		// Hoop Shot.
		then(10, mc -> tpHub(mc, "88.0 101 50.5 0 0"));
		then(30, mc -> talk(mc, 85.5, 101, 51.5));
		then(20, mc -> press(mc, "play"));
		for (int i = 0; i < 6; i++) {
			then(12, mc -> {
				lookAt(mc, new net.minecraft.world.phys.Vec3(88.0, 106.8, 54.4));
				mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);
			});
		}
		then(30, mc -> shot(mc, "thrill-hoops"));
		// Ring Toss.
		then(10, mc -> tpHub(mc, "93.0 101 50.5 0 0"));
		then(30, mc -> talk(mc, 90.5, 101, 51.5));
		then(20, mc -> press(mc, "play"));
		for (int i = 0; i < 6; i++) {
			then(12, mc -> {
				lookAt(mc, new net.minecraft.world.phys.Vec3(93.0, 102.65, 54.0));
				mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);
			});
		}
		then(30, mc -> shot(mc, "thrill-rings"));
		then(5, mc -> command(mc, "gamemode creative @p"));
		for (String season : new String[] {"winter", "halloween"}) {
			then(10, mc -> onServer(mc, server -> {
				System.setProperty("rubywars.season", season);
				dev.rubymod.game.hub.HubPark.build(server.getLevel(dev.rubymod.game.Hub.HUB));
			}));
			then(60, mc -> {
				mc.player.getAbilities().flying = true;
				tpHub(mc, "-1 106 9 facing -9 102 1");
			});
			then(60, mc -> shot(mc, "season-" + season));
		}
		then(10, mc -> onServer(mc, server -> {
			System.clearProperty("rubywars.season");
			dev.rubymod.game.hub.HubPark.build(server.getLevel(dev.rubymod.game.Hub.HUB));
		}));
	}

	private static void ride(String name, int[] checks) {
	}

	/** Checks after fixes: items going back, the Haunted Mansion, Free Fall, the Prize Shelf; photos. */
	private static void parkFixScript() {
		then(0, mc -> {
			command(mc, "time set noon");
			command(mc, "gamemode adventure @a");
		});
		then(40, mc -> command(mc, "execute as @p run hub"));
		then(160, mc -> tpHub(mc, "-43.5 101 55.0 180 0"));
		then(80, mc -> talk(mc, -43.5, 101, 57.5));
		then(30, mc -> press(mc, "play"));
		then(30, mc -> log("items: holding at golf {}", mc.player.getMainHandItem().getHoverName().getString()));
		then(5, mc -> tpHub(mc, "0.5 101 8.5 180 0"));
		then(60, mc -> log("items: holding on the plaza '{}' sticks {}", mc.player.getMainHandItem().getHoverName().getString(),
				mc.player.getInventory().countItem(net.minecraft.world.item.Items.STICK)));
		// Hoop Shot, to win a prize for the shelf.
		then(10, mc -> tpHub(mc, "88.0 101 50.5 0 0"));
		then(80, mc -> talk(mc, 85.5, 101, 51.5));
		then(30, mc -> press(mc, "play"));
		for (int i = 0; i < 10; i++) {
			then(12, mc -> {
				lookAt(mc, new net.minecraft.world.phys.Vec3(88.0, 103.8, 54.4));
				mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);
			});
		}
		then(560, mc -> log("prize: round over"));
		// The Haunted Mansion again.
		then(5, mc -> tpHub(mc, "29.5 101 36.0 0 0"));
		then(80, mc -> talk(mc, 30.5, 101, 37.5));
		then(30, mc -> press(mc, "play"));
		for (int i = 0; i < 14; i++) {
			int n = i;
			then(100, mc -> {
				log("mansion {}: riding {} at {}", n, mc.player.isPassenger(), mc.player.position());
				shot(mc, "fix-mansion-" + n);
			});
		}
		then(200, mc -> log("mansion: after riding {} at {}", mc.player.isPassenger(), mc.player.position()));
		// Free Fall.
		then(5, mc -> tpHub(mc, "40.5 127 -43.5 270 20"));
		then(60, mc -> log("freefall: riding {}", mc.player.isPassenger()));
		then(14, mc -> shot(mc, "fix-freefall"));
		then(120, mc -> log("freefall: after riding {} at {}", mc.player.isPassenger(), mc.player.position()));
		String[][] views = {
			{"mansion", "24 116 22", "44 104 40"},
			{"speedway", "-62 126 -24", "-96 101 6"},
			{"water", "70 124 -16", "44 108 -44"},
			{"coaster", "-24 118 -54", "-12 104 -30"},
			{"bigwheel", "62 110 14", "62 110 -8"},
			{"shelf", "11.5 103 9", "11.5 102 13"},
		};
		then(5, mc -> command(mc, "gamemode creative @p"));
		for (String[] v : views) {
			then(20, mc -> {
				mc.player.getAbilities().flying = true;
				tpHub(mc, v[1] + " facing " + v[2]);
			});
			then(120, mc -> shot(mc, "fix-view-" + v[0]));
		}
	}

	/** Coaster Workshop, Toyland (Toy Blaster, petting zoo), the gadgets, the pony, the night show. */
	private static void parkNew2Script() {
		then(0, mc -> {
			command(mc, "time set noon");
			command(mc, "gamemode adventure @a");
		});
		then(40, mc -> command(mc, "execute as @p run play coasters"));
		then(300, mc -> log("coasters: {} at {}", pg("coasters").debugState(), mc.player.position()));
		String[] build = {"Straight", "Hill Up", "Drop Down", "Turn Left", "Loop!", "Launch", "Turn Left", "Hill Up", "Drop Down", "Turn Left", "Straight",
			"Turn Left"};
		for (String piece : build) {
			then(12, mc -> {
				int slot = slotOf(mc, piece);
				if (slot >= 0 && slot < 9) {
					mc.player.getInventory().setSelectedSlot(slot);
				}
			});
			then(4, mc -> mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND));
		}
		then(10, mc -> shot(mc, "new-coaster-built"));
		then(5, mc -> {
			int slot = slotOf(mc, "Ride!");
			if (slot >= 0 && slot < 9) {
				mc.player.getInventory().setSelectedSlot(slot);
			}
		});
		then(4, mc -> mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND));
		for (int i = 0; i < 8; i++) {
			int n = i;
			then(25, mc -> {
				log("coaster ride {}: riding {} at {}", n, mc.player.isPassenger(), mc.player.position());
				if (n == 4) {
					mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
				}
				shot(mc, "new-coaster-ride-" + n);
			});
		}
		then(5, mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
		then(200, mc -> {
			log("coaster after: riding {}", mc.player.isPassenger());
			command(mc, "gamemode spectator @p");
		});
		then(10, mc -> command(mc, "tp @p -110030 120 -40 facing -110000 101 0"));
		then(80, mc -> shot(mc, "new-coaster-overview"));
		then(5, mc -> command(mc, "gamemode adventure @p"));
		then(10, mc -> command(mc, "execute as @p run hub"));
		// Toyland: the Toy Blaster.
		then(160, mc -> tpHub(mc, "-3.5 101 44.5 90 0"));
		then(60, mc -> talk(mc, -5.5, 101, 47.5));
		then(30, mc -> press(mc, "play"));
		for (int i = 0; i < 24; i++) {
			int n = i;
			then(30, mc -> {
				mc.player.setYRot(mc.player.getYRot() + (n % 2 == 0 ? 40 : -40));
				mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);
				if (n % 4 == 0) {
					shot(mc, "new-blaster-" + n);
				}
			});
		}
		then(400, mc -> log("blaster after: riding {} at {}", mc.player.isPassenger(), mc.player.position()));
		// The petting zoo.
		then(5, mc -> tpHub(mc, "16.5 101 63.5 90 0"));
		then(60, mc -> talk(mc, 16.5, 101, 66.5));
		then(30, mc -> press(mc, "play"));
		then(20, mc -> {
			var animals = mc.level.getEntitiesOfClass(net.minecraft.world.entity.animal.Animal.class, mc.player.getBoundingBox().inflate(14));
			log("zoo: {} animals nearby", animals.size());
			if (!animals.isEmpty()) {
				var a = animals.get(0);
				lookAt(mc, a.position().add(0, 0.5, 0));
				mc.gameMode.interact(mc.player, a, new net.minecraft.world.phys.EntityHitResult(a), InteractionHand.MAIN_HAND);
			}
		});
		then(10, mc -> shot(mc, "new-zoo"));
		then(5, mc -> tpHub(mc, "14.5 108 50.5 facing 24 101 66"));
		then(40, mc -> shot(mc, "new-zoo-overview"));
		// Gadgets.
		then(5, mc -> tpHub(mc, "4.5 101 9.5 0 0"));
		then(60, mc -> talk(mc, 4.5, 101, 11.5));
		then(30, mc -> press(mc, "gadgets"));
		then(20, mc -> {
			int slot = slotOf(mc, "Paint Splat Gun");
			if (slot >= 0 && slot < 9) {
				mc.player.getInventory().setSelectedSlot(slot);
			}
			mc.player.setXRot(40);
		});
		then(5, mc -> mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND));
		then(12, mc -> mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND));
		then(10, mc -> shot(mc, "new-paint"));
		then(5, mc -> {
			int slot = slotOf(mc, "Grappling Hook");
			if (slot >= 0 && slot < 9) {
				mc.player.getInventory().setSelectedSlot(slot);
			}
			mc.player.setXRot(-5);
			mc.player.setYRot(180);
		});
		then(5, mc -> {
			double y0 = mc.player.getY();
			mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);
			log("grapple: from {}", mc.player.position());
		});
		then(12, mc -> log("grapple: now {}", mc.player.position()));
		then(40, mc -> {
			int slot = slotOf(mc, "Morph Wand");
			if (slot >= 0 && slot < 9) {
				mc.player.getInventory().setSelectedSlot(slot);
			}
		});
		then(5, mc -> mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND));
		then(20, mc -> {
			shot(mc, "new-morph-1st");
			mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT);
		});
		then(20, mc -> shot(mc, "new-morph-3rd"));
		then(5, mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
		// A pony.
		then(5, mc -> tpHub(mc, "8.5 101 9.5 0 0"));
		then(40, mc -> talk(mc, 8.5, 101, 11.5));
		then(30, mc -> press(mc, "pony"));
		then(40, mc -> {
			mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
			shot(mc, "new-pony");
		});
		then(5, mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
		// The night show.
		then(5, mc -> command(mc, "time set 13000"));
		then(5, mc -> tpHub(mc, "0.5 101 -10.5 facing 0.5 118 30"));
		for (int i = 0; i < 4; i++) {
			int n = i;
			then(60, mc -> shot(mc, "new-night-" + n));
		}
		then(5, mc -> {
			command(mc, "gamemode creative @p");
			mc.player.getAbilities().flying = true;
			tpHub(mc, "60 135 -60 facing 60 105 -10");
		});
		then(100, mc -> shot(mc, "new-night-coaster"));
	}

	private static net.fabricmc.fabric.api.entity.FakePlayer pieBuddy(net.minecraft.server.MinecraftServer server, int n) {
		return net.fabricmc.fabric.api.entity.FakePlayer.get(server.getLevel(dev.rubymod.game.Duels.ARENA),
				new com.mojang.authlib.GameProfile(java.util.UUID.fromString("00000000-0000-0000-0000-00000000p1e" .replace("p", "0") + n), "PieBuddy" + n));
	}

	/** Pie Mystery with two stand-ins. */
	private static void familyCheckScript() {
		then(40, mc -> tpHub(mc, "0.5 101 8.5"));
		then(200, mc -> command(mc, "execute as @p run play pie"));
		then(20, mc -> onServer(mc, server -> {
			dev.rubymod.game.party.PartyGames.addTestPlayer(pg("pie"), pieBuddy(server, 1));
			dev.rubymod.game.party.PartyGames.addTestPlayer(pg("pie"), pieBuddy(server, 2));
		}));
		for (int i = 0; i < 20; i++) {
			then(i == 0 ? 10 : 40, mc -> onServer(mc, server -> pg("pie").skipLobby()));
		}
		then(60, mc -> {
			log("family: pie started {}", pg("pie").debugState());
			shot(mc, "fam-pie");
		});
		then(20, mc -> onServer(mc, server -> {
			for (String line : ((dev.rubymod.game.party.PieMystery) pg("pie")).testRound()) {
				log("family: pie {}", line);
			}
		}));
		then(60, mc -> {
			log("family: pie after {}", pg("pie").debugState());
			onServer(mc, server -> {
				for (int n = 1; n <= 2; n++) {
					if (pg("pie").contains(pieBuddy(server, n))) {
						pg("pie").leave(pieBuddy(server, n));
					}
				}
			});
			command(mc, "execute as @p run hub");
		});
	}

	/** Where Home Street, the museum, the aquarium and the butterfly house were; and the Plunge's beach. */
	private static void homesGoneScript() {
		then(300, mc -> onServer(mc, server -> {
			var hub = server.getLevel(dev.rubymod.game.Hub.HUB);
			int f = dev.rubymod.game.hub.HubPark.FLOOR;
			int[][] homes = {{-62, -52, 28}, {-62, -95, 28}, {-46, -108, 16}};
			int solid = 0;
			for (int[] c : homes) {
				for (int x = c[0] - c[2]; x <= c[0] + c[2]; x += 2) {
					for (int z = c[1] - c[2]; z <= c[1] + c[2]; z += 2) {
						if (Math.hypot(x - c[0], z - c[1]) <= c[2]) {
							for (int y = f - 10; y <= f + 20; y++) {
								if (!hub.getBlockState(new net.minecraft.core.BlockPos(x, y, z)).isAir()) {
									solid++;
								}
							}
						}
					}
				}
			}
			log("homesgone: solid blocks left where the housing island was (every 2nd column): {}", solid);
			log("homesgone: plunge beach ground {} at {}", hub.getBlockState(new net.minecraft.core.BlockPos(100, f, -130)), new net.minecraft.core.BlockPos(100, f, -130));
			log("homesgone: aquarium spot {} / {}", hub.getBlockState(new net.minecraft.core.BlockPos(0, f + 1, -151)), hub.getBlockState(new net.minecraft.core.BlockPos(-2, f + 2, -151)));
			log("homesgone: butterfly house spot {}", hub.getBlockState(new net.minecraft.core.BlockPos(7, f + 3, 83)));
			log("homesgone: catch board spot {}", hub.getBlockState(new net.minecraft.core.BlockPos(12, f + 2, -144)));
		}));
		then(5, mc -> tpHub(mc, "-62.5 160 -20.5 facing -62 100 -70"));
		then(140, mc -> shot(mc, "hg-homes"));
		then(5, mc -> tpHub(mc, "100.5 140 -100.5 facing 100 100 -130"));
		then(140, mc -> shot(mc, "hg-plunge"));
	}


	/** The Altar of Echoes, every page. */
	private static void altarCheckScript() {
		then(300, mc -> command(mc, "execute as @p run play rift"));
		then(260, mc -> onServer(mc, server -> dev.rubymod.game.rift.RiftMeta.sendTo(me(server))));
		then(10, mc -> dev.rubymod.client.rift.RiftClient.reopen());
		for (int i = 0; i < 4; i++) {
			int n = i;
			then(15, mc -> {
				if (mc.gui.screen() instanceof dev.rubymod.client.rift.ThresholdScreen ts) {
					ts.page(n);
				} else {
					log("altar: no screen ({})", mc.gui.screen());
				}
			});
			then(10, mc -> shot(mc, "altar-" + n));
		}
	}

	private static String droneLine(Minecraft mc) {
		var cam = mc.getCameraEntity();
		return "camera " + (cam == null ? "none" : cam.getClass().getSimpleName()) + (cam != null && cam != mc.player ? " at " + cam.blockPosition() : "")
				+ ", player at " + mc.player.blockPosition() + ", flying " + DronePilot.flying() + ", drones in pocket "
				+ mc.player.getInventory().countItem(dev.rubymod.registry.ModItems.SCOUT_DRONE);
	}

	/** The Scout Drone: launch, fly with the keys, spot an enemy (glow), bring it home, then get it shot down. */
	private static void droneCheckScript() {
		then(5, mc -> {
			command(mc, "time set noon");
			command(mc, "gamemode survival @a");
			command(mc, "execute as @p at @s run tp @s ~ ~ ~ 0 0");
		});
		then(200, mc -> onServer(mc, server -> {
			var player = me(server);
			var level = player.level();
			var r = dev.rubymod.entity.SoldierEntity.raider(level, player.blockPosition().offset(0, 0, 30), player.blockPosition(), 0, -1);
			r.setNoAi(true);
			level.addFreshEntity(r);
			player.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, new net.minecraft.world.item.ItemStack(dev.rubymod.registry.ModItems.SCOUT_DRONE));
		}));
		then(20, mc -> mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND));
		then(30, mc -> log("drone: launched: {}", droneLine(mc)));
		then(2, mc -> shot(mc, "drone-1-launch"));
		then(2, mc -> mc.options.keyUp.setDown(true));
		then(40, mc -> {
			mc.options.keyUp.setDown(false);
			log("drone: after W for 2s: {}", droneLine(mc));
		});
		then(2, mc -> mc.options.keyJump.setDown(true));
		then(20, mc -> {
			mc.options.keyJump.setDown(false);
			log("drone: after Space for 1s: {}", droneLine(mc));
		});
		then(2, mc -> mc.player.setXRot(20));
		then(20, mc -> {
			int glowing = 0;
			for (var e : mc.level.entitiesForRendering()) {
				if (e instanceof dev.rubymod.entity.SoldierEntity && DronePilot.glows(e)) {
					glowing++;
				}
			}
			log("drone: soldiers glowing for us: {}; spotted on the map: {}", glowing,
					ClientState.map == null ? -1 : ClientState.map.markers().stream().filter(m -> m.kind() == 7).count());
			shot(mc, "drone-2-view");
		});
		then(2, mc -> {
			mc.player.setYRot(90);
			mc.options.keyUp.setDown(true);
		});
		then(20, mc -> {
			mc.options.keyUp.setDown(false);
			log("drone: turned and flew: {}", droneLine(mc));
			shot(mc, "drone-3-turned");
		});
		// Right-click held down like a real player (Minecraft repeats it): it comes home, and doesn't go straight back up.
		then(2, mc -> mc.options.keyUse.setDown(true));
		then(30, mc -> {
			mc.options.keyUse.setDown(false);
			log("drone: brought home with right-click held: {}", droneLine(mc));
		});
		then(10, mc -> log("drone: after letting go: {}", droneLine(mc)));
		then(5, mc -> {
			mc.player.setYRot(0);
			mc.player.setXRot(0);
			mc.player.getInventory().setSelectedSlot(mc.player.getInventory().findSlotMatchingItem(new net.minecraft.world.item.ItemStack(dev.rubymod.registry.ModItems.SCOUT_DRONE)));
		});
		then(5, mc -> mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND));
		then(30, mc -> log("drone: launched again: {}", droneLine(mc)));
		then(2, mc -> onServer(mc, server -> {
			var player = me(server);
			for (var d : player.level().getEntitiesOfClass(dev.rubymod.entity.ScoutDroneEntity.class, player.getBoundingBox().inflate(100))) {
				d.hurtServer(player.level(), player.level().damageSources().generic(), 1.0F);
			}
		}));
		then(10, mc -> log("drone: just hit: {}", droneLine(mc)));
		then(80, mc -> onServer(mc, server -> {
			var player = me(server);
			log("drone: scout drones left in the world: {}", player.level().getEntitiesOfClass(dev.rubymod.entity.ScoutDroneEntity.class,
					player.getBoundingBox().inflate(100)).size());
		}));
		then(5, mc -> log("drone: after the crash: {}", droneLine(mc)));
	}

		private static void pressTool(String name, int times) {
		for (int i = 0; i < times; i++) {
			then(6, mc -> {
				int slot = slotOf(mc, name);
				if (slot >= 0 && slot < 9) {
					mc.player.getInventory().setSelectedSlot(slot);
				}
			});
			then(3, mc -> mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND));
		}
	}

	private static void coasterInfo(String what) {
		then(10, mc -> onServer(mc, server -> log("coasterspace: {}: {}", what,
				((dev.rubymod.game.party.CoasterWorkshop) pg("coasters")).testInfo(me(server)))));
	}

	private static void press(String piece) {
		then(12, mc -> {
			int slot = slotOf(mc, piece);
			if (slot >= 0 && slot < 9) {
				mc.player.getInventory().setSelectedSlot(slot);
			}
			if (piece.startsWith("Undo")) {
				mc.options.keyShift.setDown(true);
			}
		});
		then(4, mc -> mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND));
		then(4, mc -> {
			mc.options.keyShift.setDown(false);
			if (!piece.startsWith("Undo") && !piece.contains(">>") && !piece.contains("<<")) {
				onServer(mc, server -> log("coasterride: {} (slot {}): {}", piece, slotOf(mc, piece),
						((dev.rubymod.game.party.CoasterWorkshop) pg("coasters")).testInfo(me(server))));
			}
		});
	}

	private static dev.rubymod.game.party.CoasterWorkshop cw() {
		return (dev.rubymod.game.party.CoasterWorkshop) pg("coasters");
	}

	private static void pressStarting(String prefix) {
		then(12, mc -> {
			for (int i = 0; i < 9; i++) {
				if (mc.player.getInventory().getItem(i).getHoverName().getString().startsWith(prefix)) {
					mc.player.getInventory().setSelectedSlot(i);
				}
			}
		});
		then(4, mc -> mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND));
	}

	private static void tpTo(double x, double y, double z, float yaw, float pitch) {
		then(5, mc -> onServer(mc, server -> server.getCommands().performPrefixedCommand(server.createCommandSourceStack(),
				"tp " + me(server).getName().getString() + " " + x + " " + y + " " + z + " " + yaw + " " + pitch)));
	}

	/** Ruby Coaster Park: the spots and the main street, editing pieces, the hologram, a name, laps, and a ride. */
	private static void coasterRideScript() {
		then(40, mc -> {
			command(mc, "time set noon");
			command(mc, "execute as @p run play coasters");
		});
		then(1600, mc -> log("coasterride: {} at {}", pg("coasters").debugState(), mc.player.position()));
		then(10, mc -> onServer(mc, server -> {
			cw().testFreeOthers(me(server));
			log("coasterride: spots {}", cw().spots());
			log("coasterride: info {}", cw().testInfo(me(server)));
			// The family server's coaster, as saved: does it still fit the new spot?
			log("coasterride: old one: {}", cw().testBuild(me(server), "STRAIGHT", "STRAIGHT", "STRAIGHT", "STRAIGHT", "STRAIGHT", "STRAIGHT", "STRAIGHT",
					"RIGHT", "RIGHT", "UP", "UP", "UP", "UP", "UP", "UP", "RIGHT", "BIG_DROP", "HELIX", "RIGHT", "DOWN", "DOWN", "LEFT", "LEFT", "STRAIGHT",
					"STRAIGHT", "LAUNCH", "LAUNCH", "LEFT", "STRAIGHT", "STRAIGHT", "LEFT", "STRAIGHT", "FINISH"));
			log("coasterride: built: {}", cw().testBuild(me(server), "STRAIGHT", "LAUNCH", "CORKSCREW+", "BANK_RIGHT", "SPLASH", "HOPS+", "BANK_RIGHT",
					"UP+", "BIG_DROP", "BANK_RIGHT", "FINISH"));
			log("coasterride: {}", cw().testEdit(me(server), 3, false, "RIGHT+"));
			log("coasterride: {}", cw().testEdit(me(server), 2, true, "LOOP"));
			log("coasterride: {}", cw().testEdit(me(server), 2, false, "REMOVE"));
			log("coasterride: {}", cw().testEdit(me(server), 3, false, "FINISH"));
		}));
		// A name, typed in chat.
		then(5, mc -> onServer(mc, server -> cw().testStartNaming(me(server))));
		then(10, mc -> mc.player.connection.sendChat("Thunder Run"));
		then(20, mc -> onServer(mc, server -> {
			cw().testLapsAndName(me(server), 2, null);
			log("coasterride: named: {}", cw().testInfo(me(server)));
		}));
		// The park.
		then(5, mc -> onServer(mc, server -> {
			var c = cw().testCenter();
			server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "execute in rubymod:arena run tp " + me(server).getName().getString() + " "
					+ (c.getX() + 0.5) + " " + c.getY() + " " + (c.getZ() - 300.5) + " 0 -5");
		}));
		then(60, mc -> shot(mc, "cr-entrance"));
		then(5, mc -> onServer(mc, server -> {
			var c = cw().testCenter();
			server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "execute in rubymod:arena run tp " + me(server).getName().getString() + " "
					+ (c.getX() + 0.5) + " " + c.getY() + " " + (c.getZ() - 120.5) + " 0 0");
		}));
		then(60, mc -> shot(mc, "cr-street"));
		then(5, mc -> onServer(mc, server -> {
			var st = cw().testStation(me(server));
			server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "execute in rubymod:arena run tp " + me(server).getName().getString() + " "
					+ (st.getX() - 6.5) + " " + (st.getY() + 6) + " " + (st.getZ() + 12.5) + " 230 25");
		}));
		then(60, mc -> shot(mc, "cr-spot"));
		// The hologram: an unfinished track, holding a Loop (green, on the end); then piece 2 picked (a swap).
		then(5, mc -> onServer(mc, server -> {
			log("coasterride: short: {}", cw().testBuild(me(server), "STRAIGHT", "LAUNCH", "CORKSCREW"));
			var st = cw().testStation(me(server));
			boolean east = st.getX() > cw().testCenter().getX();
			server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "execute in rubymod:arena run tp " + me(server).getName().getString()
					+ " " + (st.getX() + (east ? 6.5 : -5.5)) + " " + (st.getY() + 7) + " " + (st.getZ() + (east ? 9.5 : -8.5)) + " " + (east ? 240 : 60) + " 20");
		}));
		then(10, mc -> onServer(mc, server -> cw().testHold(me(server), "Loop!")));
		then(40, mc -> shot(mc, "cr-hologram"));
		then(5, mc -> onServer(mc, server -> cw().testSelect(me(server), 1)));
		then(40, mc -> shot(mc, "cr-hologram-swap"));
		then(5, mc -> onServer(mc, server -> {
			cw().testSelect(me(server), -1);
			log("coasterride: rebuilt: {}", cw().testBuild(me(server), "STRAIGHT", "LAUNCH", "LOOP", "STRAIGHT", "CORKSCREW+", "BANK_RIGHT", "SPLASH", "HOPS+", "FINISH"));
			cw().testLapsAndName(me(server), 2, null);
		}));
		// Ride: two laps.
		then(5, mc -> onServer(mc, server -> {
			var st = cw().testStation(me(server));
			server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "execute in rubymod:arena run tp " + me(server).getName().getString() + " "
					+ (st.getX() + 3.5) + " " + st.getY() + " " + (st.getZ() + 2.5) + " 270 0");
		}));
		then(20, mc -> {
			int slot = slotOf(mc, "Ride!");
			if (slot >= 0 && slot < 9) {
				mc.player.getInventory().setSelectedSlot(slot);
			}
		});
		then(4, mc -> mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND));
		then(10, mc -> {
			log("coasterride: aboard {}", mc.player.isPassenger());
			mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
		});
		for (int i = 0; i < 30; i++) {
			int n = i;
			then(20, mc -> {
				onServer(mc, server -> log("coasterride: {} riding {} {}", n, me(server).isPassenger(), cw().testTrains()));
				if (n % 3 == 0) {
					shot(mc, "cr-ride-" + n);
				}
			});
		}
		then(300, mc -> log("coasterride: after: riding {}, {}", mc.player.isPassenger(), mc.level == null ? "" : ""));
		then(5, mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
	}

	/** Coaster Workshop's bigger plots: how far a coaster can go now. */
	private static void coasterSpaceScript() {
		then(40, mc -> command(mc, "execute as @p run play coasters"));
		then(900, mc -> log("coasterspace: {} at {}", pg("coasters").debugState(), mc.player.position()));
		// Start again.
		then(5, mc -> mc.options.keyShift.setDown(true));
		pressTool("Undo (crouch: start again)", 1);
		then(10, mc -> mc.options.keyShift.setDown(false));
		coasterInfo("fresh");
		pressTool("Straight", 30);
		coasterInfo("after 30 straights");
		then(10, mc -> shot(mc, "coaster-space-long"));
		// Start again: a turn, then straight out to the side.
		then(5, mc -> mc.options.keyShift.setDown(true));
		pressTool("Undo (crouch: start again)", 1);
		then(10, mc -> mc.options.keyShift.setDown(false));
		pressTool("Straight", 4);
		pressTool("Turn Left", 1);
		pressTool("Straight", 20);
		coasterInfo("4 straights, a left turn, 20 straights");
		then(10, mc -> shot(mc, "coaster-space-side"));
		// Start again: climbing.
		then(5, mc -> mc.options.keyShift.setDown(true));
		pressTool("Undo (crouch: start again)", 1);
		then(10, mc -> mc.options.keyShift.setDown(false));
		pressTool("Hill Up", 30);
		coasterInfo("30 hills up");
		then(5, mc -> command(mc, "execute as @p at @s run tp @s ~-20 ~45 ~ -90 30"));
		then(40, mc -> shot(mc, "coaster-space-above"));
	}

		/** The Tunnel Borer: ride it into a stone wall, then down; and a Seismic Sensor to look at. */
	private static void borerCheckScript() {
		then(5, mc -> {
			command(mc, "time set noon");
			command(mc, "gamemode survival @a");
			command(mc, "execute as @p at @s run tp @s ~ ~ ~ 0 0");
		});
		then(200, mc -> {
			command(mc, "execute as @p at @s run fill ~-3 ~ ~6 ~3 ~4 ~14 minecraft:stone");
			command(mc, "execute as @p at @s run setblock ~3 ~ ~2 rubymod:seismic_sensor");
		});
		then(20, mc -> onServer(mc, server -> {
			var p = me(server);
			var b = dev.rubymod.registry.ModEntities.TUNNEL_BORER.create(p.level(), net.minecraft.world.entity.EntitySpawnReason.COMMAND);
			b.snapTo(p.getX(), p.getY(), p.getZ() + 2, 0, 0);
			p.level().addFreshEntity(b);
		}));
		then(20, mc -> {
			mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
			shot(mc, "borer-1-parked");
		});
		then(5, mc -> onServer(mc, server -> {
			var p = me(server);
			for (var b : p.level().getEntitiesOfClass(dev.rubymod.entity.TunnelBorerEntity.class, p.getBoundingBox().inflate(10))) {
				log("borer: rode it: {}", p.startRiding(b));
			}
		}));
		then(5, mc -> {
			mc.player.setYRot(0);
			mc.player.setXRot(0);
			mc.options.keyUp.setDown(true);
		});
		then(45, mc -> shot(mc, "borer-1b-grinding"));
		then(55, mc -> {
			mc.options.keyUp.setDown(false);
			log("borer: after driving 5 s: at {}", mc.player.getVehicle() == null ? "not riding" : mc.player.getVehicle().blockPosition());
			shot(mc, "borer-2-tunnel");
		});
		then(5, mc -> {
			mc.player.setXRot(50);
			mc.options.keyUp.setDown(true);
		});
		then(60, mc -> {
			mc.options.keyUp.setDown(false);
			log("borer: after looking down 3 s: at {}", mc.player.getVehicle() == null ? "not riding" : mc.player.getVehicle().blockPosition());
		});
		then(5, mc -> onServer(mc, server -> {
			var p = me(server);
			int air = 0;
			for (int z = 6; z <= 14; z++) {
				for (int x = -1; x <= 1; x++) {
					if (p.level().getBlockState(p.blockPosition().offset(0, 0, 0).atY(-60).offset(x, 0, 0).relative(net.minecraft.core.Direction.SOUTH, 0).offset(0, 0, z - (p.getBlockZ() - 0))).isAir()) {
						air++;
					}
				}
			}
			log("borer: (rough) air in the wall's first row: {}", air);
		}));
		then(5, mc -> {
			mc.player.stopRiding();
			mc.options.setCameraType(CameraType.FIRST_PERSON);
			mc.player.setXRot(10);
		});
		then(20, mc -> shot(mc, "borer-3-out"));
	}

		/** The family season screens: Season Choices, Battle Day ready, and the wrap-up's two pages with the keepsake map. */
	private static void seasonScreensScript() {
		java.util.UUID other = java.util.UUID.fromString("00000000-0000-0000-0000-00000000f00d");
		then(5, mc -> {
			command(mc, "time set noon");
			command(mc, "gamemode survival @a");
		});
		then(200, mc -> onServer(mc, server -> {
			var p = me(server);
			var data = dev.rubymod.game.SeasonData.get();
			data.phase = dev.rubymod.game.Phase.BUILD;
			for (var entry : new String[][] {{p.getUUID().toString(), p.getName().getString()}, {other.toString(), "Sam"}}) {
				var r = data.player(java.util.UUID.fromString(entry[0]), entry[1]);
				var c = new dev.rubymod.game.SeasonData.Claim();
				c.owner = entry[0];
				c.ownerName = entry[1];
				c.dimension = "minecraft:overworld";
				c.x = p.getBlockX() + (entry[1].equals("Sam") ? 60 : 0);
				c.y = p.getBlockY();
				c.z = p.getBlockZ() + 10;
				c.hp = c.maxHp();
				data.claims.put(entry[0], c);
			}
			dev.rubymod.game.SeasonChoices.syncAll(server);
		}));
		then(10, mc -> mc.gui.setScreen(new SeasonChoicesScreen()));
		then(20, mc -> shot(mc, "family-0-choices"));
		then(5, mc -> {
			mc.player.connection.sendCommand("rubywars teams on");
			mc.player.connection.sendCommand("rubywars choose team red");
			mc.player.connection.sendCommand("rubywars choose night yes");
			mc.player.connection.sendCommand("rubywars choose theme walls");
			mc.player.connection.sendCommand("rubywars choose fight no");
		});
		then(30, mc -> shot(mc, "family-1-chosen"));
		then(5, mc -> mc.gui.setScreen(null));
		then(5, mc -> onServer(mc, server -> dev.rubymod.game.BattleDirector.enterPhase(server, dev.rubymod.game.Phase.LOCKDOWN)));
		then(40, mc -> {
			log("family: sitting out at Battle Day: spectator {}", mc.player.isSpectator());
			shot(mc, "family-1b-sitting-out");
		});
		then(5, mc -> onServer(mc, server -> {
			var p = me(server);
			p.setGameMode(net.minecraft.world.level.GameType.SURVIVAL);
			var data = dev.rubymod.game.SeasonData.get();
			for (var r : data.players.values()) {
				r.satOut = false;
				r.eliminated = false;
				r.sitOutChoice = false;
			}
			data.phase = dev.rubymod.game.Phase.BUILD;
		}));
		then(10, mc -> mc.gui.setScreen(new SeasonChoicesScreen()));
		then(5, mc -> mc.gui.setScreen(null));
		then(5, mc -> onServer(mc, server -> {
			var data = dev.rubymod.game.SeasonData.get();
			data.battleReady = true;
			data.phaseEndsAt = 0;
		}));
		then(60, mc -> shot(mc, "family-2-ready"));
		then(5, mc -> onServer(mc, server -> {
			var p = me(server);
			var data = dev.rubymod.game.SeasonData.get();
			data.battleReady = false;
			data.phase = dev.rubymod.game.Phase.ENDED;
			data.winner = p.getName().getString();
			data.battleStartedAt = dev.rubymod.game.SeasonTicker.now() - 75 * 60_000L;
			var me = data.player(p.getUUID());
			me.kills = 2;
			me.defenseHits = 14;
			me.blocksLost = 230;
			var sam = data.player(other);
			sam.eliminated = true;
			sam.finished = 2;
			sam.heartFellAt = dev.rubymod.game.SeasonTicker.now() - 30 * 60_000L;
			dev.rubymod.game.BattleDirector.sendRecap(p);
		}));
		then(40, mc -> shot(mc, "family-3-recap"));
		then(5, mc -> {
			if (mc.gui.screen() instanceof SeasonRecapScreen recap) {
				recap.showPage(1);
			}
			log("family: keepsake map {} saved to {}", dev.rubymod.client.map.Keepsake.ready(), dev.rubymod.client.map.Keepsake.savedTo);
		});
		then(20, mc -> shot(mc, "family-4-base"));
		then(5, mc -> mc.gui.setScreen(null));
	}

		/** Ramming a zombie with the jeep, driving into deep water (out you get), and a landmine drawn where it's seen. */
	private static void realCheckScript() {
		then(5, mc -> {
			command(mc, "time set noon");
			command(mc, "gamemode survival @a");
			command(mc, "kill @e[type=rubymod:target_dummy]");
			command(mc, "kill @e[type=rubymod:soldier]");
			command(mc, "difficulty easy");
			command(mc, "execute as @p at @s run tp @s ~ ~ ~ 0 0");
		});
		then(200, mc -> onServer(mc, server -> {
			var p = me(server);
			var level = (net.minecraft.server.level.ServerLevel) p.level();
			var at = p.blockPosition();
			// A landmine to look at, just ahead and off to the side (out of the jeep's way).
			level.setBlockAndUpdate(at.offset(2, 0, 5), dev.rubymod.registry.ModBlocks.LANDMINE.defaultBlockState());
			var jeep = dev.rubymod.registry.ModEntities.JEEP.create(level, net.minecraft.world.entity.EntitySpawnReason.COMMAND);
			jeep.snapTo(p.getX(), p.getY(), p.getZ(), 0, 0);
			level.addFreshEntity(jeep);
			p.startRiding(jeep);
			var zombie = net.minecraft.world.entity.EntityTypes.HUSK.create(level, net.minecraft.world.entity.EntitySpawnReason.COMMAND);
			zombie.addTag("rubymod_horde");
			zombie.setNoAi(true);
			zombie.snapTo(p.getX(), p.getY(), p.getZ() + 14, 0, 0);
			level.addFreshEntity(zombie);
		}));
		then(10, mc -> {
			mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
			mc.player.setYRot(0);
			mc.player.setXRot(30);
		});
		then(5, mc -> shot(mc, "real-0-mine"));
		then(5, mc -> {
			mc.player.setXRot(5);
			mc.options.keyUp.setDown(true);
		});
		then(50, mc -> onServer(mc, server -> {
			var p = me(server);
			for (var z : p.level().getEntitiesOfClass(net.minecraft.world.entity.monster.zombie.Zombie.class, p.getBoundingBox().inflate(40))) {
				log("real: zombie after the jeep hit it: health {}, alive {}, {} blocks off", z.getHealth(), z.isAlive(), Math.round(z.distanceTo(p)));
			}
		}));
		then(5, mc -> mc.options.keyUp.setDown(false));
		then(30, mc -> onServer(mc, server -> {
			var p = me(server);
			var level = (net.minecraft.server.level.ServerLevel) p.level();
			// A deep pool right ahead.
			var c = p.blockPosition().offset(0, 0, 4);
			for (int x = -3; x <= 3; x++) {
				for (int z = 0; z <= 8; z++) {
					for (int y = -3; y <= 0; y++) {
						level.setBlockAndUpdate(c.offset(x, y, z), net.minecraft.world.level.block.Blocks.WATER.defaultBlockState());
					}
					level.setBlockAndUpdate(c.offset(x, -4, z), net.minecraft.world.level.block.Blocks.STONE.defaultBlockState());
				}
			}
			log("real: still driving before the pool: {}", p.getVehicle() != null);
		}));
		then(5, mc -> mc.options.keyUp.setDown(true));
		then(80, mc -> mc.options.keyUp.setDown(false));
		then(20, mc -> onServer(mc, server -> {
			var p = me(server);
			for (var v : p.level().getEntitiesOfClass(dev.rubymod.entity.VehicleEntity.class, p.getBoundingBox().inflate(20))) {
				log("real: in the pool: jeep flooded {}, me riding {}, my y {}", v.flooded(), p.getVehicle() != null, Math.round(p.getY()));
			}
		}));
		then(5, mc -> shot(mc, "real-1-flooded"));
		then(5, mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
		// Driven off a big drop: the jeep takes a dent.
		then(5, mc -> onServer(mc, server -> {
			var p = me(server);
			var level = (net.minecraft.server.level.ServerLevel) p.level();
			p.teleportTo(p.getX() - 20, -61, p.getZ() - 20);
			var jeep = dev.rubymod.registry.ModEntities.JEEP.create(level, net.minecraft.world.entity.EntitySpawnReason.COMMAND);
			jeep.snapTo(p.getX(), -61 + 20, p.getZ(), 0, 0);
			level.addFreshEntity(jeep);
			p.startRiding(jeep);
		}));
		then(80, mc -> onServer(mc, server -> {
			var p = me(server);
			if (p.getVehicle() instanceof dev.rubymod.entity.VehicleEntity v) {
				log("real: after a 20-block drop: jeep armor {} / {}", v.getHealth(), v.getMaxHealth());
			} else {
				log("real: after the drop: not riding");
			}
		}));
	}

		/** A guard following you climbs into your jeep with you, rides along, and gets out when you do. */
	private static dev.rubymod.entity.SoldierEntity testGuard;

	private static void guardCheckScript() {
		int[] mark = {0};
		then(5, mc -> {
			command(mc, "time set noon");
			command(mc, "gamemode survival @a");
			command(mc, "kill @e[type=rubymod:target_dummy]");
			command(mc, "kill @e[type=rubymod:soldier]");
			command(mc, "kill @e[type=#minecraft:skeletons]");
			command(mc, "kill @e[type=minecraft:zombie]");
		});
		then(200, mc -> onServer(mc, server -> {
			var p = me(server);
			var level = (net.minecraft.server.level.ServerLevel) p.level();
			testGuard = dev.rubymod.entity.SoldierEntity.guard(level, p, p.blockPosition().offset(-3, 0, 0), 0);
			level.addFreshEntity(testGuard);
			testGuard.testFollow(p, null);
			var jeep = dev.rubymod.registry.ModEntities.JEEP.create(level, net.minecraft.world.entity.EntitySpawnReason.COMMAND);
			jeep.snapTo(p.getX() + 2, p.getY(), p.getZ(), 0, 0);
			level.addFreshEntity(jeep);
			p.startRiding(jeep);
		}));
		// (Wait on the server: it can be well behind just after a teleport.)
		then(1, mc -> hold(m -> testGuard != null && testGuard.tickCount > 60, 1200));
		then(1, mc -> onServer(mc, server -> {
			var p = me(server);
			log("guard: in the jeep with me: {} (my vehicle {}, guard's {})", testGuard.getVehicle() != null && testGuard.getVehicle() == p.getVehicle(),
					p.getVehicle(), testGuard.getVehicle());
		}));
		then(5, mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_BACK));
		then(20, mc -> shot(mc, "guard-1-riding"));
		then(5, mc -> {
			mc.options.setCameraType(CameraType.FIRST_PERSON);
			mc.options.keyUp.setDown(true);
		});
		then(60, mc -> mc.options.keyUp.setDown(false));
		then(30, mc -> onServer(mc, server -> {
			var p = me(server);
			log("guard: still riding after driving: {}", testGuard.getVehicle() != null && testGuard.getVehicle() == p.getVehicle());
			mark[0] = testGuard.tickCount;
			p.stopRiding();
		}));
		then(1, mc -> hold(m -> testGuard.tickCount > mark[0] + 40, 1200));
		then(1, mc -> onServer(mc, server -> {
			var p = me(server);
			log("guard: after I got out: riding {}, {} blocks from me", testGuard.getVehicle() != null, Math.round(testGuard.distanceTo(p)));
		}));
		then(5, mc -> shot(mc, "guard-2-out"));
	}

		/** Grenades thrown with a tap and with a full wind-up (how far each lands); the Rangefinder looked through and marked. */
	private static void aimCheckScript() {
		then(5, mc -> {
			command(mc, "time set noon");
			command(mc, "gamemode survival @a");
			command(mc, "clear @p");
			command(mc, "give @p rubymod:smoke_grenade 2");
			command(mc, "execute as @p at @s run tp @s ~ ~ ~ 0 -20");
		});
		for (int[] hold : new int[][] {{2}, {25}}) {
			double[] from = new double[2];
			then(hold[0] == 2 ? 200 : 60, mc -> {
				mc.player.getInventory().setSelectedSlot(0);
				mc.player.setYRot(0);
				mc.player.setXRot(-20);
				from[0] = mc.player.getX();
				from[1] = mc.player.getZ();
				mc.options.keyUse.setDown(true);
			});
			if (hold[0] > 10) {
				then(hold[0] - 4, mc -> shot(mc, "aim-1-windup"));
				then(4, mc -> mc.options.keyUse.setDown(false));
			} else {
				then(hold[0], mc -> mc.options.keyUse.setDown(false));
			}
			then(45, mc -> onServer(mc, server -> {
				var p = me(server);
				for (var g : p.level().getEntitiesOfClass(dev.rubymod.entity.GrenadeEntity.class, p.getBoundingBox().inflate(80))) {
					log("aim: held {} ticks: grenade landed {} blocks away", hold[0], Math.round(Math.hypot(g.getX() - from[0], g.getZ() - from[1])));
				}
			}));
		}
		then(80, mc -> {
			command(mc, "clear @p");
			command(mc, "give @p rubymod:rangefinder");
		});
		then(20, mc -> {
			mc.player.getInventory().setSelectedSlot(0);
			mc.player.setXRot(3);
			mc.options.keyUse.setDown(true);
		});
		then(25, mc -> shot(mc, "aim-2-rangefinder"));
		then(3, mc -> mc.options.keyUse.setDown(false));
		then(10, mc -> onServer(mc, server -> log("aim: rangefinder target {}", dev.rubymod.item.RangefinderItem.target(me(server)))));
		then(40, mc -> mc.gui.setScreen(new dev.rubymod.client.map.MapScreen()));
		then(30, mc -> shot(mc, "aim-3-map"));
		then(5, mc -> mc.gui.setScreen(null));
	}

		/** The jetpack: climb until the landing reserve, drop and let it soften the landing; climb again and float down crouching. */
	private static void jetCheckScript() {
		double[] start = new double[1];
		then(5, mc -> {
			command(mc, "time set noon");
			command(mc, "gamemode survival @a");
			command(mc, "effect clear @a");
			command(mc, "item replace entity @p armor.chest with rubymod:jetpack");
		});
		then(200, mc -> {
			start[0] = mc.player.getY();
			mc.player.jumpFromGround();
		});
		then(2, mc -> mc.options.keyJump.setDown(true));
		then(80, mc -> {
			log("jet: climbed +{} on fuel down to {} (reserve {})", String.format("%.1f", mc.player.getY() - start[0]), mc.player == null ? 0 : Jetpack.fuel(), Jetpack.RESERVE);
			mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
			shot(mc, "jet-1-top");
		});
		then(2, mc -> mc.options.keyJump.setDown(false));
		double[] fastest = {0};
		for (int i = 0; i < 60; i++) {
			then(1, mc -> fastest[0] = Math.min(fastest[0], mc.player.getDeltaMovement().y));
		}
		then(20, mc -> log("jet: dropped (fastest fall {}), landed: health {} fuel {}", String.format("%.2f", fastest[0]), mc.player.getHealth(), Jetpack.fuel()));
		then(60, mc -> {
			start[0] = mc.player.getY();
			mc.player.jumpFromGround();
		});
		then(2, mc -> mc.options.keyJump.setDown(true));
		then(30, mc -> {
			mc.options.keyJump.setDown(false);
			mc.options.keyShift.setDown(true);
		});
		double[] seen = {0, 0};
		for (int i = 0; i < 40; i++) {
			then(1, mc -> {
				seen[0] = Math.min(seen[0], mc.player.getDeltaMovement().y);
				seen[1]++;
			});
		}
		then(1, mc -> shot(mc, "jet-2-floating"));
		then(60, mc -> {
			mc.options.keyShift.setDown(false);
			mc.options.setCameraType(CameraType.FIRST_PERSON);
			log("jet: floating down crouched: fastest fall {}, landed health {}", String.format("%.2f", seen[0]), mc.player.getHealth());
		});
	}

		/** The season Grappling Hook: hook the top of a tall pillar and get pulled up, without hurting yourself. */
	private static void grappleCheckScript() {
		then(5, mc -> {
			command(mc, "time set noon");
			command(mc, "gamemode survival @a");
			command(mc, "effect clear @a");
			command(mc, "execute as @p at @s run tp @s ~ ~ ~ 0 0");
		});
		then(200, mc -> {
			command(mc, "execute as @p at @s run fill ~-3 ~ ~14 ~3 ~20 ~20 minecraft:stone");
			command(mc, "give @p rubymod:grappling_hook");
		});
		then(20, mc -> {
			int hookSlot = mc.player.getInventory().findSlotMatchingItem(new net.minecraft.world.item.ItemStack(dev.rubymod.registry.ModItems.GRAPPLING_HOOK));
			log("grapple: hook in slot {}", hookSlot);
			if (hookSlot >= 0 && hookSlot < 9) {
				mc.player.getInventory().setSelectedSlot(hookSlot);
			}
			var top = new net.minecraft.world.phys.Vec3(mc.player.getX(), mc.player.getY() + 20.5, mc.player.getZ() + 14);
			var d = top.subtract(mc.player.getEyePosition());
			float pitch = (float) -Math.toDegrees(Math.atan2(d.y, Math.hypot(d.x, d.z)));
			mc.player.setYRot(0);
			mc.player.setXRot(pitch);
			log("grapple: start at {} health {}, aiming {} up", mc.player.blockPosition(), mc.player.getHealth(), -pitch);
		});
		then(10, mc -> mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND));
		int[] best = {-999};
		then(1, mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT));
		then(5, mc -> {
			best[0] = Math.max(best[0], mc.player.getBlockY());
			log("grapple: on the rope at {}", mc.player.position());
			shot(mc, "grapple-0-rope");
		});
		then(2, mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
		for (int i = 0; i < 26; i++) {
			then(2, mc -> best[0] = Math.max(best[0], mc.player.getBlockY()));
		}
		then(2, mc -> shot(mc, "grapple-1-flying"));
		then(100, mc -> log("grapple: highest {}, landed at {}, health {}, hook damage {}", best[0], mc.player.blockPosition(), mc.player.getHealth(),
				mc.player.getMainHandItem().getDamageValue()));
	}

	/** The range view (O): a Shield Generator's bubble, a SAM Site's and a Radar's reach, a Sentry Turret's ring. */
	private static void rangeCheckScript() {
		then(5, mc -> {
			command(mc, "time set noon");
			command(mc, "gamemode creative @a");
			command(mc, "execute as @p at @s run tp @s ~400 ~ ~-300 0 0");
		});
		then(200, mc -> onServer(mc, server -> {
			var p = me(server);
			var level = p.level();
			var base = p.blockPosition();
			level.setBlockAndUpdate(base.offset(0, 0, 14), dev.rubymod.registry.ModBlocks.RUBY_HEART.defaultBlockState());
			dev.rubymod.game.Claims.onHeartPlaced(level, p, base.offset(0, 0, 14));
			level.setBlockAndUpdate(base.offset(0, 0, 10), dev.rubymod.registry.ModBlocks.SHIELD_GENERATOR.defaultBlockState());
			level.setBlockAndUpdate(base.offset(-8, 0, 18), dev.rubymod.registry.ModBlocks.SAM_SITE.defaultBlockState());
			level.setBlockAndUpdate(base.offset(8, 0, 18), dev.rubymod.registry.ModBlocks.RADAR_STATION.defaultBlockState());
			level.setBlockAndUpdate(base.offset(6, 0, 6), dev.rubymod.registry.ModBlocks.SENTRY_TURRET.defaultBlockState());
			p.getInventory().setItem(p.getInventory().getSelectedSlot(), net.minecraft.world.item.ItemStack.EMPTY);
		}));
		then(100, mc -> {
			mc.player.setXRot(10);
			shot(mc, "ranges-1-off");
			DefenseRangeView.toggle();
		});
		then(60, mc -> {
			log("ranges: on {}, drawing {}", DefenseRangeView.on(), DefenseRangeView.count());
			shot(mc, "ranges-2-on");
		});
		then(5, mc -> mc.gui.setScreen(new SettingsScreen()));
		then(20, mc -> shot(mc, "ranges-2b-settings"));
		then(5, mc -> mc.gui.setScreen(null));
		then(5, mc -> {
			mc.player.getAbilities().flying = true;
			command(mc, "execute as @p at @s run tp @s ~-26 ~22 ~-8 -60 30");
		});
		then(40, mc -> shot(mc, "ranges-3-above"));
		then(5, mc -> command(mc, "execute as @p at @s run tp @s ~-60 ~40 ~-60 -45 20"));
		then(40, mc -> shot(mc, "ranges-3b-far"));
		then(5, mc -> {
			mc.player.getAbilities().flying = false;
			command(mc, "execute as @p at @s run tp @s ~86 ~-62 ~82 0 -10");
		});
		then(40, mc -> shot(mc, "ranges-4-inside"));
		then(5, mc -> DefenseRangeView.toggle());
		then(40, mc -> {
			log("ranges: off again: on {}, drawing {}", DefenseRangeView.on(), DefenseRangeView.count());
			shot(mc, "ranges-5-hidden");
		});
	}

		/** Base security: two cameras and a Monitor (watch, next camera, step away), a laser, a keycard door. */
	private static void securityCheckScript() {
		then(5, mc -> {
			command(mc, "time set noon");
			command(mc, "gamemode survival @a");
			command(mc, "execute as @p at @s run tp @s ~300 ~ ~300 0 0");
		});
		then(200, mc -> onServer(mc, server -> {
			var p = me(server);
			var level = p.level();
			var base = p.blockPosition();
			var heart = base.offset(0, 0, 8);
			level.setBlockAndUpdate(heart, dev.rubymod.registry.ModBlocks.RUBY_HEART.defaultBlockState());
			dev.rubymod.game.Claims.onHeartPlaced(level, p, heart);
			log("security: claim {}", dev.rubymod.game.SeasonData.get().claimOf(p.getUUID()) != null);
			level.setBlockAndUpdate(base.offset(2, 0, 2), dev.rubymod.registry.ModBlocks.MONITOR.defaultBlockState());
			// Three cameras round the yard, each looking in at it: on a west post, on an east post, and up on a north post.
			var cam = dev.rubymod.registry.ModBlocks.SECURITY_CAMERA.defaultBlockState();
			for (var post : new net.minecraft.core.BlockPos[] {base.offset(-7, 0, 4), base.offset(9, 0, 1), base.offset(1, 0, -7)}) {
				for (int y = 0; y < 5; y++) {
					level.setBlockAndUpdate(post.above(y), net.minecraft.world.level.block.Blocks.STONE_BRICKS.defaultBlockState());
				}
			}
			level.setBlockAndUpdate(base.offset(-6, 4, 4), cam.setValue(dev.rubymod.block.SecurityCameraBlock.FACING, net.minecraft.core.Direction.EAST));
			level.setBlockAndUpdate(base.offset(8, 3, 1), cam.setValue(dev.rubymod.block.SecurityCameraBlock.FACING, net.minecraft.core.Direction.WEST));
			level.setBlockAndUpdate(base.offset(1, 4, -6), cam.setValue(dev.rubymod.block.SecurityCameraBlock.FACING, net.minecraft.core.Direction.SOUTH));
			level.setBlockAndUpdate(base.offset(-3, 1, 4), dev.rubymod.registry.ModBlocks.LASER_TRIPWIRE.defaultBlockState()
					.setValue(dev.rubymod.block.LaserTripwireBlock.FACING, net.minecraft.core.Direction.EAST));
			var door = dev.rubymod.registry.ModBlocks.KEYCARD_DOOR.defaultBlockState();
			level.setBlockAndUpdate(base.offset(-2, 0, 2), door);
			level.setBlockAndUpdate(base.offset(-2, 1, 2), door.setValue(net.minecraft.world.level.block.DoorBlock.HALF,
					net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER));
		}));
		then(60, mc -> {
			mc.player.setXRot(15);
			shot(mc, "security-1-blocks");
		});
		then(5, mc -> onServer(mc, server -> {
			var p = me(server);
			var claim = dev.rubymod.game.SeasonData.get().claimAt(dev.rubymod.game.Rules.dim(p.level()), p.getBlockX() + 2, p.getBlockZ() + 2);
			log("security: monitor's claim {}, cameras {}, block {}", claim == null ? "none" : claim.ownerName,
					claim == null ? -1 : dev.rubymod.game.BaseSecurity.inClaim(p.level(), claim, dev.rubymod.block.DefenseBlock.Kind.CAMERA, p.blockPosition()).size(),
					p.level().getBlockState(p.blockPosition().offset(2, 0, 2)).getBlock());
			dev.rubymod.game.BaseSecurity.watch(p, p.level(), p.blockPosition().offset(2, 0, 2));
		}));
		then(30, mc -> log("security: watching {} camera {} looking {} {}", DronePilot.flying(), mc.getCameraEntity() == null ? "none" : mc.getCameraEntity().blockPosition(),
				Math.round(mc.player.getYRot()), Math.round(mc.player.getXRot())));
		then(10, mc -> shot(mc, "security-2-camera1"));
		// One click, one camera: a second "use" while the button's still down (Minecraft repeats it while held) does nothing.
		then(5, mc -> {
			DronePilot.useKey();
			DronePilot.useKey();
		});
		then(20, mc -> log("security: next camera {} looking {} {}", mc.getCameraEntity() == null ? "none" : mc.getCameraEntity().blockPosition(),
				Math.round(mc.player.getYRot()), Math.round(mc.player.getXRot())));
		then(10, mc -> shot(mc, "security-3-camera2"));
		float[] faced = new float[1];
		then(5, mc -> DronePilot.useKey());
		then(20, mc -> {
			faced[0] = mc.player.getYRot();
			log("security: third camera {} looking {} {}", mc.getCameraEntity() == null ? "none" : mc.getCameraEntity().blockPosition(),
					Math.round(mc.player.getYRot()), Math.round(mc.player.getXRot()));
			// Try to look right round behind the camera: it stops at the edge of what it can see.
			mc.player.setYRot(mc.player.getYRot() + 170);
		});
		then(10, mc -> {
			log("security: tried to turn 170 round, got {} (it stops at 75)", Math.round(net.minecraft.util.Mth.wrapDegrees(mc.player.getYRot() - faced[0])));
			shot(mc, "security-4-camera3");
		});
		then(5, mc -> DronePilot.useKey());
		then(20, mc -> log("security: back round to camera {}", mc.getCameraEntity() == null ? "none" : mc.getCameraEntity().blockPosition()));
		then(5, mc -> mc.options.keyShift.setDown(true));
		then(10, mc -> mc.options.keyShift.setDown(false));
		then(20, mc -> log("security: stepped away: watching {}, camera is the player {}", DronePilot.flying(), mc.getCameraEntity() == mc.player));
	}

		/** Battle Day storms: a sandstorm in the Red Desert corner, a blizzard in the Snow Plateau corner. */
	private static void stormCheckScript() {
		then(5, mc -> {
			command(mc, "time set noon");
			command(mc, "gamemode creative @a");
		});
		// The Red Desert: the corner whose theme says so (x and z both negative on this map).
		then(200, mc -> {
			command(mc, "execute as @p run tp @s -330 -60 -330 45 0");
			onServer(mc, server -> dev.rubymod.game.Storms.force(dev.rubymod.world.WarzoneTerrain.THEME_DESERT));
		});
		then(100, mc -> {
			log("storm: desert: theme {}, inside {}, fog {}", dev.rubymod.game.Storms.theme(),
					dev.rubymod.game.Storms.inStorm(mc.level, mc.player.getX(), mc.player.getZ()), StormClient.thickness());
			shot(mc, "storm-1-sandstorm");
		});
		then(5, mc -> {
			command(mc, "execute as @p run tp @s 330 -60 -330 135 0");
			onServer(mc, server -> dev.rubymod.game.Storms.force(dev.rubymod.world.WarzoneTerrain.THEME_SNOW));
		});
		then(40, mc -> log("storm: blizzard, walking in: fog {}", StormClient.thickness()));
		then(60, mc -> {
			log("storm: blizzard: inside {}, fog {}", dev.rubymod.game.Storms.inStorm(mc.level, mc.player.getX(), mc.player.getZ()), StormClient.thickness());
			shot(mc, "storm-2-blizzard");
		});
		then(5, mc -> command(mc, "execute as @p run tp @s -330 -60 -330 45 0"));
		then(60, mc -> {
			log("storm: the desert, now the blizzard's elsewhere: inside {}, fog {}", dev.rubymod.game.Storms.inStorm(mc.level, mc.player.getX(), mc.player.getZ()),
					StormClient.thickness());
			shot(mc, "storm-3-clear");
			onServer(mc, server -> dev.rubymod.game.Storms.force(null));
		});
	}

		/** The flamethrower on a wooden wall, and a fire bomb on the grass (outside any claim). */
	private static void fireCheckScript() {
		then(5, mc -> {
			command(mc, "time set noon");
			command(mc, "gamemode survival @a");
			command(mc, "execute as @p at @s run tp @s ~-200 ~ ~-150 0 0");
		});
		then(200, mc -> {
			command(mc, "execute as @p at @s run fill ~-3 ~ ~5 ~3 ~3 ~5 minecraft:oak_planks");
			command(mc, "give @p rubymod:flamethrower");
			command(mc, "give @p rubymod:fire_bomb 3");
		});
		then(20, mc -> {
			for (int i = 0; i < 9; i++) {
				if (mc.player.getInventory().getItem(i).is(dev.rubymod.registry.ModItems.FLAMETHROWER)) {
					mc.player.getInventory().setSelectedSlot(i);
				}
			}
			mc.player.setXRot(10);
			mc.options.keyUse.setDown(true);
		});
		then(40, mc -> shot(mc, "fire-1-spraying"));
		then(20, mc -> {
			mc.options.keyUse.setDown(false);
			int fires = 0;
			for (int x = -4; x <= 4; x++) {
				for (int y = -1; y <= 4; y++) {
					for (int z = 0; z <= 6; z++) {
						if (mc.level.getBlockState(mc.player.blockPosition().offset(x, y, z)).is(net.minecraft.world.level.block.Blocks.FIRE)) {
							fires++;
						}
					}
				}
			}
			log("fire: after 3 s of flamethrower: {} fires, fuel used {}", fires, mc.player.getMainHandItem().getDamageValue());
		});
		then(5, mc -> {
			for (int i = 0; i < 9; i++) {
				if (mc.player.getInventory().getItem(i).is(dev.rubymod.registry.ModItems.FIRE_BOMB)) {
					mc.player.getInventory().setSelectedSlot(i);
				}
			}
			mc.player.setYRot(180);
			mc.player.setXRot(-20);
		});
		then(5, mc -> mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND));
		then(40, mc -> {
			int fires = 0;
			for (int x = -6; x <= 6; x++) {
				for (int y = -2; y <= 2; y++) {
					for (int z = -16; z <= -2; z++) {
						if (mc.level.getBlockState(mc.player.blockPosition().offset(x, y, z)).is(net.minecraft.world.level.block.Blocks.FIRE)) {
							fires++;
						}
					}
				}
			}
			log("fire: fire bomb: {} fires where it landed, bombs left {}", fires, mc.player.getMainHandItem().getCount());
			shot(mc, "fire-2-bomb");
		});
	}

		/** The Dirt Bike and the Quad against the jeep: three seconds flat out each, on flat ground. */
	private static void bikeCheckScript() {
		then(5, mc -> {
			command(mc, "time set noon");
			command(mc, "gamemode survival @a");
			command(mc, "execute as @p at @s run tp @s ~100 ~ ~-300 0 0");
		});
		String[] kinds = {"jeep", "quad", "dirt_bike"};
		for (String kind : kinds) {
			then(kind.equals("jeep") ? 200 : 20, mc -> onServer(mc, server -> {
				var p = me(server);
				p.stopRiding();
				var type = switch (kind) {
					case "jeep" -> dev.rubymod.registry.ModEntities.JEEP;
					case "quad" -> dev.rubymod.registry.ModEntities.QUAD;
					default -> dev.rubymod.registry.ModEntities.DIRT_BIKE;
				};
				var v = type.create(p.level(), net.minecraft.world.entity.EntitySpawnReason.COMMAND);
				v.snapTo(p.getX(), p.getY(), p.getZ(), 0, 0);
				p.level().addFreshEntity(v);
				p.startRiding(v);
			}));
			double[] start = new double[1];
			then(10, mc -> {
				mc.player.setYRot(0);
				start[0] = mc.player.getZ();
				mc.options.keyUp.setDown(true);
			});
			then(60, mc -> {
				mc.options.keyUp.setDown(false);
				log("bike: {}: {} blocks in 3 s", kind, Math.round(mc.player.getZ() - start[0]));
				mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
			});
			then(15, mc -> shot(mc, "bike-" + kind));
			then(5, mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
		}
		// The Dirt Bike leaning into a turn, then pulling a wheelie.
		then(5, mc -> {
			mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
			mc.options.keyUp.setDown(true);
		});
		then(30, mc -> {
			log("bike: speed after 1.5 s from rolling: {}", mc.player.getVehicle() instanceof dev.rubymod.entity.LightVehicleEntity b ? b.bikeSpeed() : -1);
			mc.options.keyLeft.setDown(true);
		});
		then(9, mc -> mc.player.setYRot(mc.player.getVehicle() == null ? 0 : mc.player.getVehicle().getYRot()));
		then(1, mc -> {
			log("bike: leaning {} degrees", mc.player.getVehicle() instanceof dev.rubymod.entity.LightVehicleEntity b ? b.lean(1) : 0);
			shot(mc, "bike-lean");
		});
		then(2, mc -> {
			mc.options.keyLeft.setDown(false);
			mc.player.setYRot(mc.player.getVehicle() == null ? 0 : mc.player.getVehicle().getYRot());
		});
		then(15, mc -> mc.options.keyJump.setDown(true));
		then(12, mc -> shot(mc, "bike-wheelie"));
		then(2, mc -> {
			mc.options.keyJump.setDown(false);
			mc.options.keyUp.setDown(false);
			mc.options.keyDown.setDown(true);
		});
		then(20, mc -> {
			mc.options.keyDown.setDown(false);
			log("bike: speed after braking 1 s: {}", mc.player.getVehicle() instanceof dev.rubymod.entity.LightVehicleEntity b ? b.bikeSpeed() : -1);
			mc.options.setCameraType(CameraType.FIRST_PERSON);
		});
	}

		/** The Battle Day sky: red, ash, flashes on the horizon; then back to normal. */
	private static void skyCheckScript() {
		then(5, mc -> {
			command(mc, "time set noon");
			command(mc, "gamemode creative @a");
			command(mc, "execute as @p at @s run tp @s ~ ~ ~ 30 -8");
		});
		then(200, mc -> shot(mc, "sky-0-normal"));
		then(5, mc -> BattleSky.forced = true);
		then(140, mc -> {
			log("sky: Battle Day sky on: redness {}", BattleSky.redness());
			shot(mc, "sky-1-battle-noon");
		});
		then(5, mc -> command(mc, "time set 12500"));
		then(60, mc -> shot(mc, "sky-2-battle-dusk"));
		then(5, mc -> {
			BattleSky.forced = false;
			command(mc, "time set noon");
		});
		then(120, mc -> log("sky: off again: redness {}", BattleSky.redness()));
	}

		/** A wooden building hit low on one side by a mortar: the walls and roof left hanging come down. */
	private static void collapseCheckScript() {
		then(5, mc -> {
			command(mc, "time set noon");
			command(mc, "gamemode creative @a");
			command(mc, "execute as @p at @s run tp @s ~-150 ~ ~150");
		});
		then(200, mc -> onServer(mc, server -> {
			var p = me(server);
			var level = p.level();
			// A two-storey wooden building on stilts (logs at the corners), with a floor and a roof, 12 blocks away.
			var at = p.blockPosition().offset(-3, 0, -20);
			for (int x = 0; x <= 6; x++) {
				for (int z = 0; z <= 6; z++) {
					boolean corner = (x == 0 || x == 6) && (z == 0 || z == 6);
					for (int y = 0; y <= 3; y++) {
						if (corner) {
							level.setBlockAndUpdate(at.offset(x, y, z), net.minecraft.world.level.block.Blocks.OAK_LOG.defaultBlockState());
						}
					}
					level.setBlockAndUpdate(at.offset(x, 4, z), net.minecraft.world.level.block.Blocks.SPRUCE_PLANKS.defaultBlockState());
					boolean edge = x == 0 || x == 6 || z == 0 || z == 6;
					for (int y = 5; y <= 7; y++) {
						if (edge) {
							level.setBlockAndUpdate(at.offset(x, y, z), (y == 6 && (x == 3 || z == 3)) ? net.minecraft.world.level.block.Blocks.GLASS.defaultBlockState()
									: net.minecraft.world.level.block.Blocks.OAK_PLANKS.defaultBlockState());
						}
					}
					level.setBlockAndUpdate(at.offset(x, 8, z), net.minecraft.world.level.block.Blocks.DARK_OAK_PLANKS.defaultBlockState());
				}
			}
		}));
		then(20, mc -> command(mc, "execute as @p at @s run tp @s ~ ~ ~ facing ~ ~5 ~-17"));
		then(40, mc -> shot(mc, "collapse-1-before"));
		then(5, mc -> onServer(mc, server -> {
			var p = me(server);
			var at = p.blockPosition().offset(-3, 0, -20);
			var level = p.level();
			// Two shells on the near stilts.
			for (var hit : new net.minecraft.core.BlockPos[] {at.offset(6, 1, 6), at.offset(0, 1, 6), at.offset(6, 1, 0), at.offset(0, 1, 0)}) {
				var shell = dev.rubymod.registry.ModEntities.MORTAR_SHELL.create(level, net.minecraft.world.entity.EntitySpawnReason.COMMAND);
				dev.rubymod.game.Explosions.explode(level, shell, hit.getX() + 0.5, hit.getY() + 0.5, hit.getZ() + 0.5, 4.5F, true);
			}
			log("collapse: falling blocks {}", level.getEntitiesOfClass(net.minecraft.world.entity.item.FallingBlockEntity.class, p.getBoundingBox().inflate(30)).size());
		}));
		then(3, mc -> shot(mc, "collapse-2-falling"));
		then(14, mc -> shot(mc, "collapse-2b-landing"));
		then(46, mc -> {
			int left = 0;
			var at = mc.player.blockPosition().offset(-3, 0, -20);
			for (int x = 0; x <= 6; x++) {
				for (int z = 0; z <= 6; z++) {
					for (int y = 4; y <= 8; y++) {
						if (!mc.level.getBlockState(at.offset(x, y, z)).isAir()) {
							left++;
						}
					}
				}
			}
			log("collapse: blocks still up in the air afterwards: {}", left);
			shot(mc, "collapse-3-after");
		});
	}

		private static net.minecraft.core.BlockPos bridgeAt;

	private static String bridgeLine(net.minecraft.server.level.ServerLevel level) {
		var b = bridgeAt;
		int up = 0;
		int down = 0;
		for (int x = -1; x <= 1; x++) {
			for (int k = 1; k <= 4; k++) {
				if (level.getBlockState(b.offset(x, 1 + k, 4)).is(net.minecraft.world.level.block.Blocks.OAK_PLANKS)) {
					up++;
				}
				if (level.getBlockState(b.offset(x, 1, 4 + k)).is(net.minecraft.world.level.block.Blocks.OAK_PLANKS)) {
					down++;
				}
			}
		}
		return "standing " + up + " of 12, lying " + down + " of 12";
	}

	/** A lever drawbridge (Ruby Bearing) and a sliding gate (Ruby Piston). */
	private static void bridgeCheckScript() {
		then(5, mc -> {
			command(mc, "time set noon");
			command(mc, "gamemode creative @a");
			command(mc, "execute as @p at @s run tp @s ~60 ~ ~-60");
		});
		then(200, mc -> onServer(mc, server -> {
			var p = me(server);
			var level = p.level();
			var b = p.blockPosition().offset(0, 0, 6);
			bridgeAt = b;
			for (int x = -6; x <= 12; x++) {
				for (int y = 1; y <= 7; y++) {
					for (int z = 0; z <= 12; z++) {
						level.setBlockAndUpdate(b.offset(x, y, z), net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
					}
				}
			}
			// The bridge: three wide (x), five high, standing at z+4; the bearing at its west end, facing east along the hinge.
			for (int x = -1; x <= 1; x++) {
				for (int y = 1; y <= 5; y++) {
					level.setBlockAndUpdate(b.offset(x, y, 4), net.minecraft.world.level.block.Blocks.OAK_PLANKS.defaultBlockState());
				}
			}
			level.setBlockAndUpdate(b.offset(-2, 1, 4), dev.rubymod.registry.ModBlocks.RUBY_BEARING.defaultBlockState()
					.setValue(dev.rubymod.block.RubyMoverBlock.FACING, net.minecraft.core.Direction.EAST));
			level.setBlockAndUpdate(b.offset(-3, 1, 4), net.minecraft.world.level.block.Blocks.LEVER.defaultBlockState()
					.setValue(net.minecraft.world.level.block.LeverBlock.FACE, net.minecraft.world.level.block.state.properties.AttachFace.WALL)
					.setValue(net.minecraft.world.level.block.LeverBlock.FACING, net.minecraft.core.Direction.WEST));
			// The gate: a Ruby Piston facing east, a 1 x 3 column in front of it.
			level.setBlockAndUpdate(b.offset(6, 1, 0), dev.rubymod.registry.ModBlocks.RUBY_PISTON.defaultBlockState()
					.setValue(dev.rubymod.block.RubyMoverBlock.FACING, net.minecraft.core.Direction.EAST));
			for (int y = 1; y <= 3; y++) {
				level.setBlockAndUpdate(b.offset(7, y, 0), net.minecraft.world.level.block.Blocks.IRON_BLOCK.defaultBlockState());
			}
			level.setBlockAndUpdate(b.offset(5, 1, 0), net.minecraft.world.level.block.Blocks.LEVER.defaultBlockState()
					.setValue(net.minecraft.world.level.block.LeverBlock.FACE, net.minecraft.world.level.block.state.properties.AttachFace.WALL)
					.setValue(net.minecraft.world.level.block.LeverBlock.FACING, net.minecraft.core.Direction.WEST));
		}));
		then(20, mc -> {
			command(mc, "execute as @p at @s run tp @s ~-9 ~4 ~10 facing ~ ~2 ~10");
			onServer(mc, server -> log("bridge: built: {}", bridgeLine(me(server).level())));
		});
		then(30, mc -> shot(mc, "bridge-1-up"));
		java.util.function.Consumer<net.minecraft.core.BlockPos> pull = lever -> onServer(Minecraft.getInstance(), server -> {
			var level = me(server).level();
			var st = level.getBlockState(lever);
			((net.minecraft.world.level.block.LeverBlock) net.minecraft.world.level.block.Blocks.LEVER).pull(st, level, lever, null);
		});
		then(5, mc -> pull.accept(bridgeAt.offset(-3, 1, 4)));
		then(16, mc -> shot(mc, "bridge-2-swinging"));
		then(110, mc -> onServer(mc, server -> log("bridge: lever on: {}", bridgeLine(me(server).level()))));
		then(5, mc -> shot(mc, "bridge-3-down"));
		then(5, mc -> pull.accept(bridgeAt.offset(-3, 1, 4)));
		then(130, mc -> onServer(mc, server -> log("bridge: lever off: {}", bridgeLine(me(server).level()))));
		then(5, mc -> pull.accept(bridgeAt.offset(5, 1, 0)));
		then(130, mc -> onServer(mc, server -> {
			var level = me(server).level();
			log("gate: pushed: iron at x+7 {}, at x+10 {}", level.getBlockState(bridgeAt.offset(7, 2, 0)).getBlock(), level.getBlockState(bridgeAt.offset(10, 2, 0)).getBlock());
		}));
		then(5, mc -> pull.accept(bridgeAt.offset(5, 1, 0)));
		then(130, mc -> onServer(mc, server -> {
			var level = me(server).level();
			log("gate: back: iron at x+7 {}, at x+10 {}", level.getBlockState(bridgeAt.offset(7, 2, 0)).getBlock(), level.getBlockState(bridgeAt.offset(10, 2, 0)).getBlock());
		}));
	}

		private static net.minecraft.core.BlockPos baseAt;

	/** Moving base parts: a piston's push setting, a lift that carries the player, and a Keycard Reader gate. */
	private static void baseCheckScript() {
		then(5, mc -> {
			command(mc, "time set noon");
			command(mc, "gamemode survival @a");
			command(mc, "execute as @p at @s run tp @s ~-60 ~ ~60");
		});
		then(200, mc -> onServer(mc, server -> {
			var p = me(server);
			var level = p.level();
			var b = p.blockPosition();
			baseAt = b;
			for (int x = -2; x <= 16; x++) {
				for (int y = 1; y <= 8; y++) {
					for (int z = -2; z <= 12; z++) {
						level.setBlockAndUpdate(b.offset(x, y, z), net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
					}
				}
			}
			var east = net.minecraft.core.Direction.EAST;
			var lever = net.minecraft.world.level.block.Blocks.LEVER.defaultBlockState()
					.setValue(net.minecraft.world.level.block.LeverBlock.FACE, net.minecraft.world.level.block.state.properties.AttachFace.WALL)
					.setValue(net.minecraft.world.level.block.LeverBlock.FACING, net.minecraft.core.Direction.WEST);
			// 1. A gate pushed five blocks (the setting).
			level.setBlockAndUpdate(b.offset(2, 1, 2), dev.rubymod.registry.ModBlocks.RUBY_PISTON.defaultBlockState()
					.setValue(dev.rubymod.block.RubyMoverBlock.FACING, east).setValue(dev.rubymod.block.RubyMoverBlock.DISTANCE, 5));
			for (int y = 1; y <= 3; y++) {
				level.setBlockAndUpdate(b.offset(3, y, 2), net.minecraft.world.level.block.Blocks.IRON_BLOCK.defaultBlockState());
			}
			level.setBlockAndUpdate(b.offset(1, 1, 2), lever);
			// 2. A lift: a piston facing up, a 3 x 1 iron platform on it, a lever on its west side.
			level.setBlockAndUpdate(b.offset(4, 1, 8), dev.rubymod.registry.ModBlocks.RUBY_PISTON.defaultBlockState()
					.setValue(dev.rubymod.block.RubyMoverBlock.FACING, net.minecraft.core.Direction.UP));
			for (int x = 3; x <= 5; x++) {
				level.setBlockAndUpdate(b.offset(x, 2, 8), net.minecraft.world.level.block.Blocks.IRON_BLOCK.defaultBlockState());
			}
			level.setBlockAndUpdate(b.offset(3, 1, 8), lever);
			// 3. A reader gate: a piston facing east, a 1 x 3 wall, the Keycard Reader on top of the piston.
			level.setBlockAndUpdate(b.offset(10, 1, 2), dev.rubymod.registry.ModBlocks.RUBY_PISTON.defaultBlockState()
					.setValue(dev.rubymod.block.RubyMoverBlock.FACING, east).setValue(dev.rubymod.block.RubyMoverBlock.DISTANCE, 2));
			for (int y = 1; y <= 3; y++) {
				level.setBlockAndUpdate(b.offset(11, y, 2), net.minecraft.world.level.block.Blocks.IRON_BLOCK.defaultBlockState());
			}
			level.setBlockAndUpdate(b.offset(10, 2, 2), dev.rubymod.registry.ModBlocks.KEYCARD_READER.defaultBlockState());
		}));
		java.util.function.Consumer<net.minecraft.core.BlockPos> pull = at -> onServer(Minecraft.getInstance(), server -> {
			var level = me(server).level();
			((net.minecraft.world.level.block.LeverBlock) net.minecraft.world.level.block.Blocks.LEVER).pull(level.getBlockState(at), level, at, null);
		});
		// 1.
		then(80, mc -> pull.accept(baseAt.offset(1, 1, 2)));
		then(110, mc -> onServer(mc, server -> {
			var level = me(server).level();
			log("base: gate set to 5: iron at +3 {}, at +8 {}", level.getBlockState(baseAt.offset(3, 2, 2)).getBlock(), level.getBlockState(baseAt.offset(8, 2, 2)).getBlock());
		}));
		// 2.
		then(5, mc -> command(mc, "execute as @p run tp @s " + (baseAt.getX() + 4.5) + " " + (baseAt.getY() + 3) + " " + (baseAt.getZ() + 8.5) + " 0 20"));
		double[] before = new double[1];
		then(30, mc -> {
			before[0] = mc.player.getY();
			pull.accept(baseAt.offset(3, 1, 8));
		});
		then(20, mc -> shot(mc, "base-1-lift-rising"));
		then(100, mc -> onServer(mc, server -> {
			var level = me(server).level();
			log("base: lift: player went from y {} to {}, platform now at +5 {}", before[0], me(server).getY(),
					level.getBlockState(baseAt.offset(4, 5, 8)).getBlock());
		}));
		// 3.
		then(5, mc -> onServer(mc, server -> {
			var p = me(server);
			p.teleportTo(p.level(), baseAt.getX() + 8.5, baseAt.getY() + 1, baseAt.getZ() + 4.5, java.util.Set.of(), 30, 10, false);
			log("base: reader swipe: {}", dev.rubymod.block.KeycardReaderBlock.swipe(p.level(), baseAt.offset(10, 2, 2), p));
		}));
		then(80, mc -> {
			shot(mc, "base-2-reader-open");
			onServer(mc, server -> log("base: reader gate open: iron at +11 {}, at +13 {}", me(server).level().getBlockState(baseAt.offset(11, 2, 2)).getBlock(),
					me(server).level().getBlockState(baseAt.offset(13, 2, 2)).getBlock()));
		});
		then(200, mc -> onServer(mc, server -> log("base: reader gate shut again: iron at +11 {}, at +13 {}",
				me(server).level().getBlockState(baseAt.offset(11, 2, 2)).getBlock(), me(server).level().getBlockState(baseAt.offset(13, 2, 2)).getBlock())));
	}

		/** Dynamic lights at night (flares, muzzle flashes), Night Battle searchlights, and night-vision goggles. */
	private static void lightCheckScript() {
		then(5, mc -> {
			command(mc, "gamemode creative @a");
			command(mc, "time set 18000");
			command(mc, "execute as @p at @s run tp @s ~200 ~ ~200 0 10");
			log("light: LambDynamicLights loaded: {}", net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("lambdynlights"));
		});
		then(200, mc -> {
			command(mc, "time set 18000");
			shot(mc, "light-0-dark");
		});
		then(5, mc -> command(mc, "item replace entity @p weapon.mainhand with minecraft:torch"));
		then(30, mc -> {
			mc.player.setXRot(40);
		});
		then(10, mc -> shot(mc, "light-0b-torch"));
		then(5, mc -> {
			command(mc, "item replace entity @p weapon.mainhand with minecraft:air");
			mc.player.setXRot(40);
		});
		// Two flares hanging close, ahead.
		then(5, mc -> onServer(mc, server -> {
			var p = me(server);
			var look = p.getLookAngle();
			dev.rubymod.entity.LightEntity.flare(p.level(), p.position().add(look.x * 3, 6, look.z * 3));
			dev.rubymod.entity.LightEntity.flare(p.level(), p.position().add(look.x * 14 + 5, 7, look.z * 14));
		}));
		then(40, mc -> {
			for (var f : mc.level.getEntitiesOfClass(dev.rubymod.entity.LightEntity.class, mc.player.getBoundingBox().inflate(40))) {
				log("light: flare on the client at {} ({} blocks up)", f.blockPosition(), Math.round(f.getY() - mc.player.getY()));
			}
			shot(mc, "light-1-flares");
		});
		// A burst from a rifle (muzzle flashes light the ground).
		then(5, mc -> {
			command(mc, "kill @e[type=rubymod:illumination_flare]");
			command(mc, "give @p rubymod:arr_rifle");
			command(mc, "give @p rubymod:heavy_ammo 64");
		});
		then(20, mc -> {
			for (int i = 0; i < 9; i++) {
				if (mc.player.getInventory().getItem(i).is(dev.rubymod.registry.ModItems.ARR_RIFLE)) {
					mc.player.getInventory().setSelectedSlot(i);
				}
			}
			mc.player.setXRot(25);
		});
		for (int i = 0; i < 6; i++) {
			then(2, mc -> onServer(mc, server -> {
				var p = me(server);
				var gun = p.getMainHandItem();
				if (gun.getItem() instanceof dev.rubymod.gun.GunItem g) {
					gun.set(dev.rubymod.registry.ModComponents.AMMO, 30);
					dev.rubymod.gun.Gunfire.forget(p.getUUID());
					dev.rubymod.gun.Gunfire.tryFire(p.level(), p, gun, g);
				}
			}));
		}
		then(1, mc -> {
			log("light: muzzle flashes around: {}", mc.level.getEntitiesOfClass(dev.rubymod.entity.LightEntity.class, mc.player.getBoundingBox().inflate(4)).size());
			shot(mc, "light-2-muzzle");
		});
		// Night Battle by a base: searchlights.
		then(10, mc -> onServer(mc, server -> {
			var p = me(server);
			var heart = p.blockPosition().offset(0, 0, 25);
			p.level().setBlockAndUpdate(heart, dev.rubymod.registry.ModBlocks.RUBY_HEART.defaultBlockState());
			dev.rubymod.game.Claims.onHeartPlaced(p.level(), p, heart);
			dev.rubymod.game.NightBattle.forced = true;
		}));
		then(80, mc -> {
			int beams = 0;
			for (var e : mc.level.getEntitiesOfClass(net.minecraft.world.entity.Display.BlockDisplay.class, mc.player.getBoundingBox().inflate(60))) {
				beams++;
			}
			log("light: block displays near (searchlight beams): {}", beams);
			command(mc, "execute as @p at @s run tp @s ~ ~ ~-12 0 -25");
		});
		then(30, mc -> shot(mc, "light-3-searchlights"));
		// Goggles on.
		then(5, mc -> command(mc, "item replace entity @p armor.head with rubymod:night_goggles"));
		then(60, mc -> {
			log("light: goggles: night vision {}", mc.player.hasEffect(net.minecraft.world.effect.MobEffects.NIGHT_VISION));
			shot(mc, "light-4-goggles");
		});
		then(5, mc -> {
			command(mc, "item replace entity @p armor.head with minecraft:air");
			onServer(mc, server -> dev.rubymod.game.NightBattle.forced = false);
			command(mc, "time set noon");
		});
	}

		private static net.minecraft.core.BlockPos poolAt;

	private static dev.rubymod.entity.BoatEntity boatNear(net.minecraft.server.MinecraftServer server, net.minecraft.world.entity.EntityType<dev.rubymod.entity.BoatEntity> type) {
		var p = me(server);
		for (var b : p.level().getEntitiesOfClass(dev.rubymod.entity.BoatEntity.class, p.getBoundingBox().inflate(80), b -> b.getType() == type)) {
			return b;
		}
		return null;
	}

	/** War boats: a patrol boat under way, the gunboat's deck gun, and a landing craft putting a jeep on a beach. */
	private static void boatCheckScript() {
		then(5, mc -> {
			command(mc, "time set noon");
			command(mc, "gamemode creative @a");
			command(mc, "execute as @p at @s run tp @s ~-250 ~ ~-250");
			for (String t : new String[] {"patrol_boat", "gunboat", "landing_craft", "jeep"}) {
				command(mc, "kill @e[type=rubymod:" + t + "]");
			}
		});
		// A pool: 40 long (x), 16 wide, 3 deep; grass beyond its east end for a beach.
		then(200, mc -> onServer(mc, server -> {
			var p = me(server);
			var level = p.level();
			var b = p.blockPosition();
			poolAt = b;
			for (int x = 0; x <= 40; x++) {
				for (int z = 0; z <= 16; z++) {
					for (int y = -3; y <= -1; y++) {
						level.setBlock(b.offset(x, y, z), net.minecraft.world.level.block.Blocks.WATER.defaultBlockState(), 2);
					}
					for (int y = 0; y <= 4; y++) {
						level.setBlock(b.offset(x, y, z), net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 2);
					}
				}
			}
			var boat = dev.rubymod.registry.ModEntities.PATROL_BOAT.create(level, net.minecraft.world.entity.EntitySpawnReason.COMMAND);
			boat.snapTo(b.getX() + 4.5, b.getY() - 0.4, b.getZ() + 4.5, -90, 0);
			level.addFreshEntity(boat);
			p.startRiding(boat);
		}));
		double[] start = new double[2];
		then(20, mc -> {
			mc.player.setYRot(-90);
			start[0] = mc.player.getX();
			start[1] = mc.player.getY();
			mc.options.keyUp.setDown(true);
		});
		then(60, mc -> {
			mc.options.keyUp.setDown(false);
			log("boat: patrol boat: {} blocks in 3 s, riding {}, height change {}", Math.round(mc.player.getX() - start[0]), mc.player.isPassenger(),
					String.format("%.2f", mc.player.getY() - start[1]));
			mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
		});
		then(10, mc -> shot(mc, "boat-1-patrol"));
		then(40, mc -> onServer(mc, server -> {
			var b = boatNear(server, dev.rubymod.registry.ModEntities.PATROL_BOAT);
			log("boat: afloat after drifting: {} (y {}, water top {})", b != null && b.afloat(), b == null ? 0 : String.format("%.2f", b.getY()), poolAt.getY());
		}));
		// The gunboat.
		then(5, mc -> onServer(mc, server -> {
			var p = me(server);
			p.stopRiding();
			var g = dev.rubymod.registry.ModEntities.GUNBOAT.create(p.level(), net.minecraft.world.entity.EntitySpawnReason.COMMAND);
			g.snapTo(poolAt.getX() + 12.5, poolAt.getY() - 0.4, poolAt.getZ() + 10.5, -90, 0);
			p.level().addFreshEntity(g);
			p.startRiding(g);
		}));
		then(40, mc -> {
			mc.player.setYRot(-90);
			mc.player.setXRot(-5);
		});
		then(60, mc -> mc.player.getInventory().setSelectedSlot(0));
		then(3, mc -> {
			onServer(mc, server -> {
				var p = me(server);
				if (p.getVehicle() instanceof dev.rubymod.entity.BoatEntity g) {
					int before = p.level().getEntitiesOfClass(dev.rubymod.entity.RocketEntity.class, p.getBoundingBox().inflate(60)).size();
					g.fireCannon(p);
					int after = p.level().getEntitiesOfClass(dev.rubymod.entity.RocketEntity.class, p.getBoundingBox().inflate(60)).size();
					log("boat: gunboat fired (server): shells {} -> {}", before, after);
				}
			});
			shot(mc, "boat-2-gunboat");
		});
		// The landing craft: a jeep aboard, across, and onto the beach.
		then(30, mc -> onServer(mc, server -> {
			var p = me(server);
			p.stopRiding();
			var level = p.level();
			var craft = dev.rubymod.registry.ModEntities.LANDING_CRAFT.create(level, net.minecraft.world.entity.EntitySpawnReason.COMMAND);
			craft.snapTo(poolAt.getX() + 20.5, poolAt.getY() - 0.4, poolAt.getZ() + 4.5, -90, 0);
			level.addFreshEntity(craft);
			craft.ramp(level, true, null);
			var jeep = dev.rubymod.registry.ModEntities.JEEP.create(level, net.minecraft.world.entity.EntitySpawnReason.COMMAND);
			jeep.snapTo(craft.getX() + 2.2, craft.getY() + 0.6, craft.getZ(), -90, 0);
			level.addFreshEntity(jeep);
		}));
		then(20, mc -> onServer(mc, server -> {
			var craft = boatNear(server, dev.rubymod.registry.ModEntities.LANDING_CRAFT);
			log("boat: landing craft: jeep aboard {}", craft != null && craft.cargo() != null);
			if (craft != null) {
				craft.ramp(me(server).level(), false, null);
				me(server).startRiding(craft);
			}
		}));
		then(20, mc -> {
			mc.player.setYRot(-90);
			mc.options.keyUp.setDown(true);
		});
		then(120, mc -> {
			mc.options.keyUp.setDown(false);
			shot(mc, "boat-3-landing-crossing");
		});
		then(40, mc -> onServer(mc, server -> {
			var craft = boatNear(server, dev.rubymod.registry.ModEntities.LANDING_CRAFT);
			if (craft != null) {
				log("boat: landing craft at x +{} (beach at +41)", Math.round(craft.getX() - poolAt.getX()));
				craft.ramp(me(server).level(), true, me(server));
				var jeeps = me(server).level().getEntitiesOfClass(dev.rubymod.entity.VehicleEntity.class, craft.getBoundingBox().inflate(12),
						v -> v.getType() == dev.rubymod.registry.ModEntities.JEEP);
				for (var j : jeeps) {
					log("boat: jeep after the ramp: aboard {}, at x +{} y {} (ground {})", j.isPassenger(), Math.round(j.getX() - poolAt.getX()),
							String.format("%.1f", j.getY()), poolAt.getY());
				}
			}
		}));
		then(10, mc -> onServer(mc, server -> {
			me(server).stopRiding();
			var c = poolAt;
			me(server).teleportTo(me(server).level(), c.getX() + 46.5, c.getY() + 1, c.getZ() + 12.5, java.util.Set.of(), 140, 20, false);
		}));
		then(30, mc -> {
			mc.options.setCameraType(CameraType.FIRST_PERSON);
			shot(mc, "boat-4-beach");
		});
		then(5, mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
	}

		/** Every host in the park: walk up, press each of their buttons, and see nothing breaks. */
	private static void hostSweepScript() {
		then(0, mc -> {
			command(mc, "time set noon");
			command(mc, "gamemode adventure @a");
		});
		then(300, mc -> log("hostsweep: start"));
		for (int i = 0; i < 45; i++) {
			int n = i;
			then(10, mc -> onServer(mc, server -> {
				String h = dev.rubymod.game.hub.HubHosts.testHost(n);
				if (h == null) {
					return;
				}
				String[] f = h.split("[|]");
				var p = me(server);
				p.teleportTo(server.getLevel(dev.rubymod.game.Hub.HUB), Double.parseDouble(f[2]) + 1.5, Double.parseDouble(f[3]), Double.parseDouble(f[4]),
						java.util.Set.of(), 0, 0, true);
			}));
			then(40, mc -> onServer(mc, server -> {
				String h = dev.rubymod.game.hub.HubHosts.testHost(n);
				if (h == null) {
					return;
				}
				var p = me(server);
				log("hostsweep: {} {} -> {}", n, h.split("[|]")[1], dev.rubymod.game.hub.HubHosts.testPress(n, p));
			}));
			then(60, mc -> {
				if (mc.gui.screen() != null) {
					mc.gui.screen().onClose();
				}
				if (mc.level != null && !mc.level.dimension().identifier().getPath().equals("hub")) {
					log("hostsweep: back from {}", mc.level.dimension().identifier());
					command(mc, "execute as @p run hub");
				}
				onServer(mc, server -> me(server).stopRiding());
			});
		}
		then(200, mc -> log("hostsweep: done"));
	}

	/** The game picker on a small screen: every party game there, scrolling if need be. */
	private static void pickerCheckScript() {
		then(40, mc -> tpHub(mc, "0.5 101 12.5 facing 0.5 103 16"));
		then(200, mc -> {
			mc.options.guiScale().set(4);
			mc.resizeGui();
		});
		then(20, mc -> mc.gui.setScreen(new ModeScreen()));
		then(40, mc -> shot(mc, "pk-1"));
		then(5, mc -> {
			if (mc.gui.screen() != null) {
				mc.gui.screen().mouseScrolled(mc.getWindow().getGuiScaledWidth() * 0.75, mc.getWindow().getGuiScaledHeight() / 2.0, 0, -1);
				mc.gui.screen().mouseScrolled(mc.getWindow().getGuiScaledWidth() * 0.75, mc.getWindow().getGuiScaledHeight() / 2.0, 0, -1);
				mc.gui.screen().mouseScrolled(mc.getWindow().getGuiScaledWidth() * 0.75, mc.getWindow().getGuiScaledHeight() / 2.0, 0, -1);
				mc.gui.screen().mouseScrolled(mc.getWindow().getGuiScaledWidth() * 0.75, mc.getWindow().getGuiScaledHeight() / 2.0, 0, -1);
				mc.gui.screen().mouseScrolled(mc.getWindow().getGuiScaledWidth() * 0.75, mc.getWindow().getGuiScaledHeight() / 2.0, 0, -1);
			}
			log("picker: screen {}", mc.gui.screen() == null ? "none" : mc.gui.screen().getClass().getSimpleName());
		});
		then(10, mc -> shot(mc, "pk-2"));
		then(5, mc -> {
			mc.options.guiScale().set(0);
			mc.resizeGui();
		});
		then(20, mc -> shot(mc, "pk-3"));
		// The Fun Park gate's new hosts, and the park with Lighter park on, then off.
		then(5, mc -> {
			mc.gui.setScreen(null);
			tpHub(mc, "45.5 101 2.5 facing 52.5 102 2.5");
		});
		then(80, mc -> shot(mc, "pk-gate"));
		then(5, mc -> tpHub(mc, "0.5 115 0.5 facing 60 101 10"));
		then(60, mc -> shot(mc, "pk-full"));
		then(5, mc -> LighterPark.toggle());
		then(20, mc -> {
			log("picker: lighter park {}", LighterPark.on());
			shot(mc, "pk-light");
		});
		then(5, mc -> LighterPark.toggle());
	}

	/** The plunge and the cable car, closely: where the rider is, every few ticks. */
	private static void rideTestScript() {
		then(0, mc -> command(mc, "time set noon"));
		then(40, mc -> tpHub(mc, "4.5 101 13.5"));
		then(200, mc -> talk(mc, 4.5, 101, 11.5));
		then(20, mc -> {
			if (mc.gui.screen() != null) {
				mc.gui.screen().onClose();
			}
			tpHub(mc, "-10.5 101 -12.5");
		});
		then(60, mc -> {
			var vs = mc.level.getEntitiesOfClass(net.minecraft.world.entity.npc.villager.Villager.class, mc.player.getBoundingBox().inflate(40),
					v -> v.getCustomName() != null && v.getCustomName().getString().contains("Gil"));
			log("ridetest: gil first {}", vs.isEmpty() ? "none" : vs.get(0).position());
			for (var v : mc.level.getEntitiesOfClass(net.minecraft.world.entity.npc.villager.Villager.class, mc.player.getBoundingBox().inflate(30))) {
				log("ridetest: villager {} at {}", v.getCustomName() == null ? "?" : v.getCustomName().getString(), v.position());
			}
			if (!vs.isEmpty()) {
				var g = vs.get(0);
				tpHub(mc, (g.getX() + 1.5) + " " + g.getY() + " " + g.getZ() + " facing " + g.getX() + " " + (g.getY() + 1.5) + " " + g.getZ());
			}
		});
		then(40, mc -> {
			var vs = mc.level.getEntitiesOfClass(net.minecraft.world.entity.npc.villager.Villager.class, mc.player.getBoundingBox().inflate(4),
					v -> v.getCustomName() != null && v.getCustomName().getString().contains("Gil"));
			if (!vs.isEmpty()) {
				mc.gameMode.interact(mc.player, vs.get(0), new net.minecraft.world.phys.EntityHitResult(vs.get(0)), InteractionHand.MAIN_HAND);
			}
		});
		then(20, mc -> press(mc, "play"));
		then(200, mc -> log("ridetest cable first: riding {} at {}", mc.player.isPassenger(), mc.player.position()));
		then(5, mc -> mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_BACK));
		then(5, mc -> shot(mc, "rt-cable1"));
		then(5, mc -> mc.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON));
		then(300, mc -> log("ridetest cable first: riding {} at {}", mc.player.isPassenger(), mc.player.position()));
		then(40, mc -> tpHub(mc, "103.5 101 -126.5"));
		then(100, mc -> talk(mc, 102.5, 101, -128.5));
		then(20, mc -> press(mc, "play"));
		for (int k = 0; k < 70; k++) {
			then(4, mc -> log("ridetest plunge: riding {} at {} msg {}", mc.player.isPassenger(), mc.player.position(), ""));
		}
		then(5, mc -> {
			var vs = mc.level.getEntitiesOfClass(net.minecraft.world.entity.npc.villager.Villager.class, new net.minecraft.world.phys.AABB(-40, 90, -40, 10, 110, 10),
					v -> v.getCustomName() != null && v.getCustomName().getString().contains("Gil"));
			log("ridetest: gil {}", vs.isEmpty() ? "none" : vs.get(0).position());
			if (!vs.isEmpty()) {
				var g = vs.get(0);
				tpHub(mc, (g.getX() + 1.5) + " " + g.getY() + " " + g.getZ() + " facing " + g.getX() + " " + (g.getY() + 1.5) + " " + g.getZ());
			}
		});
		then(60, mc -> {
			var vs = mc.level.getEntitiesOfClass(net.minecraft.world.entity.npc.villager.Villager.class, mc.player.getBoundingBox().inflate(4),
					v -> v.getCustomName() != null && v.getCustomName().getString().contains("Gil"));
			if (!vs.isEmpty()) {
				mc.gameMode.interact(mc.player, vs.get(0), new net.minecraft.world.phys.EntityHitResult(vs.get(0)), InteractionHand.MAIN_HAND);
			}
		});
		then(20, mc -> press(mc, "play"));
		for (int k = 0; k < 12; k++) {
			then(30, mc -> log("ridetest cable: riding {} at {}", mc.player.isPassenger(), mc.player.position()));
		}
		then(5, mc -> {
			mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_BACK);
		});
		then(5, mc -> shot(mc, "rt-cable"));
		then(5, mc -> {
			mc.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON);
			tpHub(mc, "-12.5 101 -9.5 facing -14 102.5 -9.5");
		});
		then(200, mc -> talk(mc, -14.0, 101, -9.5));
		then(30, mc -> press(mc, "play"));
		then(100, mc -> log("ridetest cable last: riding {} at {}", mc.player.isPassenger(), mc.player.position()));
	}

	/** The eight new things: bridges, cable car, bandstand, buskers, eggs, gardens, Rubi, the rainbow, the plunge, the tunnel, the parade. */
	private static void newLookScript() {
		then(0, mc -> command(mc, "time set noon"));
		String[][] views = {{"28 106 6 facing 34 101 -2", "n01-bridge"}, {"-6 108 -6 facing -14 108 -14", "n02-cabletower"},
			{"-30 118 -20 facing -50 112 -30", "n03-cable"}, {"56 107 -88 facing 66 103 -98", "n04-bandstand"}, {"-60 103 -91 facing -57 102 -94", "n05-busker"},
			{"5 103 12 facing 0 102 0", "n06-plaza"}, {"-82 103 -55 facing -82 102 -58", "n07-garden"}, {"-80 102 -63 facing -81 102 -66", "n08-starter"},
			{"96 108 -118 facing 116 96 -131", "n09-plunge"}, {"130 80 -120 facing 120 72 -132", "n10-pool"}, {"-74 126 -26 facing -84 122 -37", "n11-tunnel"},
			{"0 150 30 facing -20 100 -40", "n12-overview"}};
		then(40, mc -> tpHub(mc, "0.5 101 8.5"));
		then(200, mc -> command(mc, "gamemode creative @a"));
		then(20, mc -> {
			mc.player.getAbilities().flying = true;
			mc.player.onUpdateAbilities();
			tpHub(mc, views[0][0]);
		});
		for (int k = 0; k < views.length; k++) {
			int n = k;
			then(80, mc -> {
				mc.player.getAbilities().flying = true;
				shot(mc, views[n][1]);
				if (n + 1 < views.length) {
					tpHub(mc, views[n + 1][0]);
				}
			});
		}
		// The nearest golden egg: go and pick it up.
		then(5, mc -> {
			net.minecraft.world.entity.Display.ItemDisplay best = null;
			for (var e : mc.level.entitiesForRendering()) {
				if (e instanceof net.minecraft.world.entity.Display.ItemDisplay d
						&& String.valueOf(d.getItemStack().get(net.minecraft.core.component.DataComponents.ITEM_MODEL)).contains("golden_egg")
						&& (best == null || d.distanceTo(mc.player) < best.distanceTo(mc.player))) {
					best = d;
				}
			}
			log("newlook: egg {}", best == null ? "none" : best.position());
			if (best != null) {
				tpHub(mc, (best.getX() + 2.5) + " " + (best.getY() + 1) + " " + best.getZ() + " facing " + best.getX() + " " + best.getY() + " " + best.getZ());
				EGG[0] = best.position();
			}
		});
		then(40, mc -> shot(mc, "n13-egg"));
		then(5, mc -> {
			command(mc, "gamemode adventure @a");
			if (EGG[0] != null) {
				tpHub(mc, EGG[0].x + " " + (EGG[0].y - 0.3) + " " + EGG[0].z);
			}
		});
		then(30, mc -> log("newlook: after the egg, holding {}", mc.player.getMainHandItem().getHoverName().getString()));
		// Rubi: a hug.
		then(5, mc -> tpHub(mc, "0.5 101 8.5"));
		then(60, mc -> {
			var hugs = mc.level.getEntitiesOfClass(net.minecraft.world.entity.Interaction.class, mc.player.getBoundingBox().inflate(25));
			log("newlook: rubi hug boxes {}", hugs.size());
			if (!hugs.isEmpty()) {
				var h = hugs.get(0);
				tpHub(mc, (h.getX() + 2) + " 101 " + h.getZ() + " facing " + h.getX() + " 102.5 " + h.getZ());
			}
		});
		then(20, mc -> {
			var hugs = mc.level.getEntitiesOfClass(net.minecraft.world.entity.Interaction.class, mc.player.getBoundingBox().inflate(6));
			if (!hugs.isEmpty()) {
				mc.gameMode.interact(mc.player, hugs.get(0), new net.minecraft.world.phys.EntityHitResult(hugs.get(0)), InteractionHand.MAIN_HAND);
			}
		});
		then(15, mc -> shot(mc, "n14-rubi"));
		// The cable car.
		then(5, mc -> tpHub(mc, "-8.5 101 -14.5"));
		then(60, mc -> {
			var vs = mc.level.getEntitiesOfClass(net.minecraft.world.entity.npc.villager.Villager.class, mc.player.getBoundingBox().inflate(14),
					v -> v.getCustomName() != null && v.getCustomName().getString().contains("Gil"));
			log("newlook: gil {}", vs.size());
			if (!vs.isEmpty()) {
				mc.gameMode.interact(mc.player, vs.get(0), new net.minecraft.world.phys.EntityHitResult(vs.get(0)), InteractionHand.MAIN_HAND);
			}
		});
		then(20, mc -> press(mc, "play"));
		then(200, mc -> {
			log("newlook: cable riding {} at {}", mc.player.isPassenger(), mc.player.position());
			mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_BACK);
		});
		then(10, mc -> shot(mc, "n15-cableride"));
		then(5, mc -> mc.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON));
		then(260, mc -> log("newlook: cable riding {} at {}", mc.player.isPassenger(), mc.player.position()));
		// The plunge.
		then(5, mc -> tpHub(mc, "103.5 101 -126.5"));
		then(60, mc -> talk(mc, 102.5, 101, -128.5));
		then(20, mc -> press(mc, "play"));
		then(120, mc -> {
			log("newlook: plunge riding {} at {}", mc.player.isPassenger(), mc.player.position());
			mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_BACK);
		});
		then(40, mc -> shot(mc, "n16-plunge-edge"));
		then(30, mc -> {
			log("newlook: plunge at {}", mc.player.position());
			shot(mc, "n17-plunge-drop");
		});
		then(40, mc -> {
			log("newlook: plunge at {}", mc.player.position());
			shot(mc, "n18-plunge-pool");
			mc.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON);
		});
		// The parade, at night.
		then(400, mc -> {
			log("newlook: plunge done riding {} at {}", mc.player.isPassenger(), mc.player.position());
			command(mc, "time set 13600");
			command(mc, "gamemode creative @a");
		});
		then(20, mc -> {
			mc.player.getAbilities().flying = true;
			mc.player.onUpdateAbilities();
			tpHub(mc, "-70 107 -42 facing -80 102 -52");
		});
		then(500, mc -> shot(mc, "n19-parade"));
		then(5, mc -> tpHub(mc, "-62 107 -62 facing -62 102 -80"));
		then(200, mc -> shot(mc, "n20-parade2"));
		then(5, mc -> {
			command(mc, "gamemode adventure @a");
			tpHub(mc, "-57.5 101 -89.5");
		});
		then(40, mc -> talk(mc, -56.5, 101, -91.5));
		then(20, mc -> press(mc, "ride"));
		then(60, mc -> {
			log("newlook: float riding {} at {}", mc.player.isPassenger(), mc.player.position());
			mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_BACK);
		});
		then(10, mc -> shot(mc, "n21-float"));
		then(5, mc -> mc.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON));
	}

	private static final net.minecraft.world.phys.Vec3[] EGG = new net.minecraft.world.phys.Vec3[1];

	/** Another look at the spots that were fixed. */
	private static void recheckScript() {
		then(0, mc -> command(mc, "time set noon"));
		String[][] views = {{"-61 104 -70 facing -68 107 -86", "r1-signs"}, {"-61 104 -100 facing -68 107 -106", "r2-signs2"},
			{"-69 102 -106 facing -78 102 -106", "r3-costume"}, {"-70 102 -79 facing -79 102 -79", "r4-icecream"}, {"-54 102 -107 facing -42 102 -107", "r5-museum"},
			{"112 112 -146 facing 100 101 -130", "r6-beach"}, {"96 103 -140 facing 100 102 -128", "r7-beach2"}, {"-81 103 -55 facing -81 103 -59", "r8-forsale"}};
		then(40, mc -> tpHub(mc, "0.5 101 8.5"));
		then(200, mc -> command(mc, "gamemode creative @a"));
		then(20, mc -> {
			mc.player.getAbilities().flying = true;
			mc.player.onUpdateAbilities();
			tpHub(mc, views[0][0]);
		});
		for (int k = 0; k < views.length; k++) {
			int n = k;
			then(80, mc -> {
				mc.player.getAbilities().flying = true;
				shot(mc, views[n][1]);
				var eye = net.minecraft.core.BlockPos.containing(mc.player.getEyePosition());
				log("recheck {}: at {} block {} loaded {} dim {}", views[n][1], mc.player.position(), mc.level.getBlockState(eye), mc.level.isLoaded(eye),
						mc.level.dimension());
				if (n + 1 < views.length) {
					tpHub(mc, views[n + 1][0]);
				}
			});
		}
	}

	/** Are the park's labels there, and drawn? */
	private static void labelCheckScript() {
		then(40, mc -> tpHub(mc, "0.5 101 8.5"));
		then(200, mc -> command(mc, "gamemode creative @a"));
		then(20, mc -> {
			mc.player.getAbilities().flying = true;
			mc.player.onUpdateAbilities();
			tpHub(mc, "-62 103 -78 facing -68 107 -78");
		});
		then(100, mc -> {
			var ds = mc.level.getEntitiesOfClass(net.minecraft.world.entity.Display.TextDisplay.class, mc.player.getBoundingBox().inflate(30));
			log("labels near: {}", ds.size());
			for (var d : ds) {
				log("label at {} text '{}' render {}", d.position(), d.getText().getString().replace('\n', '/'),
						d.isInvisible());
			}
			shot(mc, "lc-main");
		});
	}

	/** A close look round everything: each area at eye level and from above, inside buildings, under islands, and at night. */
	private static void auditScript() {
		then(0, mc -> command(mc, "time set noon"));
		String[][] views = {
			{"0.5 102.6 14 facing 0.5 103 0", "a01-spawn"}, {"-12 103 4 facing 4 102 6", "a02-plaza-w"}, {"14 103 -6 facing 0 102 8", "a03-plaza-e"},
			{"0 125 30 facing 0 100 0", "a04-plaza-air"},
			{"40 104 6 facing 56 103 2", "a05-funpark"}, {"70 104 30 facing 84 104 40", "a06-thrill"}, {"56 125 40 facing 70 100 10", "a07-funpark-air"},
			{"44 104 -60 facing 54 104 -80", "a08-splash"}, {"30 125 -60 facing 40 100 -110", "a09-splash-air"}, {"0 104 -130 facing 8 103 -145", "a10-village"},
			{"86 112 -112 facing 100 101 -130", "a11-beach"},
			{"6 104 38 facing 6 104 60", "a12-toyland"}, {"-6 104 76 facing -9 105 87", "a13-helter"}, {"24 104 36 facing 40 106 44", "a14-haunted"},
			{"-30 104 46 facing -44 102 50", "a15-golf"}, {"-90 106 -30 facing -110 102 -10", "a16-speedway"}, {"-22 104 -30 facing -22 106 -50", "a17-parkour"},
			{"-62 103 -44 facing -62 103 -60", "a18-homest"}, {"-80 104 -50 facing -80 104 -60", "a19-house"}, {"-81 102 -63 facing -81 102 -60", "a20-inside"},
			{"-62 103 -70 facing -62 103 -110", "a21-mainst"}, {"-70 102 -78 facing -78 102 -78", "a22-icecream-in"}, {"-70 102 -92 facing -78 102 -92", "a23-cafe-in"},
			{"-70 102 -106 facing -78 102 -106", "a24-costume-in"}, {"-48 102 -84 facing -48 102 -76", "a25-fern-in"}, {"-50 102 -107 facing -48 102 -116", "a26-museum-in"},
			{"-48 102 -103 facing -48 102 -97", "a27-museum-tank"}, {"-62 104 -22 facing -62 103 -32", "a28-square"},
			{"60 80 -20 facing 56 99 0", "a29-under"}, {"-62 80 -60 facing -62 99 -75", "a30-under2"}, {"-30 120 1 facing -28 120 10", "a31-station"},
			{"20 140 -20 facing -40 100 -60", "a32-overview"}};
		then(40, mc -> tpHub(mc, "0.5 101 8.5"));
		then(200, mc -> command(mc, "gamemode creative @a"));
		then(20, mc -> {
			mc.player.getAbilities().flying = true;
			mc.player.onUpdateAbilities();
			tpHub(mc, views[0][0]);
		});
		for (int k = 0; k < views.length; k++) {
			int n = k;
			then(80, mc -> {
				mc.player.getAbilities().flying = true;
				shot(mc, views[n][1]);
				if (n + 1 < views.length) {
					tpHub(mc, views[n + 1][0]);
				}
			});
		}
		then(5, mc -> {
			command(mc, "time set midnight");
			tpHub(mc, "0.5 104 16 facing 0.5 103 0");
		});
		String[][] night = {{"0.5 104 16 facing 0.5 103 0", "a40-night-plaza"}, {"-62 106 -20 facing -62 103 -60", "a41-night-home"},
			{"-62 104 -70 facing -62 103 -110", "a42-night-main"}, {"40 115 20 facing 70 100 20", "a43-night-funpark"}, {"0 140 60 facing 0 100 -40", "a44-night-air"}};
		for (int k = 0; k < night.length; k++) {
			int n = k;
			then(k == 0 ? 200 : 80, mc -> {
				shot(mc, night[n][1]);
				if (n + 1 < night.length) {
					tpHub(mc, night[n + 1][0]);
				}
			});
		}
	}

	/** The whole park dressed up: waterfalls, undersides, the ruby, the square, the dome, houses, the sky, and at night. */
	private static void parkLookScript() {
		then(0, mc -> command(mc, "time set noon"));
		String[][] views = {{"-144 82 9 facing -155 70 3", "pl-fall"}, {"-108 82 -50 facing -116 70 -44", "pl-fall2"}, {"-40 125 -10 facing -28 120 2", "pl-track"}, {"-80 128 -25 facing -95 120 -44", "pl-track2"}, {"70 72 20 facing 56 96 2", "pl-under"},
			{"7 104 7 facing 0.5 105 0.5", "pl-ruby"}, {"-62 108 -17 facing -62 101 -31", "pl-square"}, {"-74 104 -38 facing -69 108 -25", "pl-clock"},
			{"-28 116 -107 facing -48 110 -107", "pl-dome"}, {"-80 104 -48 facing -80 104 -62", "pl-house"}, 
			{"0 135 0 facing 150 125 30", "pl-sky"}, {"20 118 30 facing 40 100 -10", "pl-park"},
			{"-62 106 -62 facing -62 104 -100", "pl-mainst"}, {"56 112 24 facing 70 100 36", "pl-rides"}, {"64 108 -2 facing 76 100 10", "pl-rides2"}};
		then(40, mc -> tpHub(mc, "0.5 101 8.5"));
		then(200, mc -> command(mc, "gamemode creative @a"));
		then(20, mc -> {
			mc.player.getAbilities().flying = true;
			mc.player.onUpdateAbilities();
			tpHub(mc, views[0][0]);
		});
		for (int k = 0; k < views.length; k++) {
			int n = k;
			then(100, mc -> {
				mc.player.getAbilities().flying = true;
				shot(mc, views[n][1]);
				if (n + 1 < views.length) {
					tpHub(mc, views[n + 1][0]);
				}
			});
		}
		then(5, mc -> {
			command(mc, "time set midnight");
			tpHub(mc, "0 128 50 facing 0 108 -20");
		});
		then(300, mc -> shot(mc, "pl-night"));
		then(5, mc -> tpHub(mc, "-62 108 -17 facing -62 101 -40"));
		then(100, mc -> shot(mc, "pl-night-street"));
		then(5, mc -> tpHub(mc, "40 110 40 facing 0 120 0"));
		then(100, mc -> shot(mc, "pl-night-rail"));
	}

	/** How the streets look: shop fronts, houses, the museum, the beach, the bus. */
	private static void streetLookScript() {
		then(0, mc -> command(mc, "time set noon"));
		String[][] views = {{"-61 104 -68 facing -72 102 -92", "sl-main"}, {"-61 102 -79 facing -68 103 -79", "sl-icecream"},
			{"-61 102 -93 facing -68 103 -93", "sl-cafe"}, {"-65 104 -107 facing -56 106 -107", "sl-museum"},
			{"-68 104 -51 facing -80 103 -62", "sl-houses"}, {"-61 102 -79 facing -56 103 -79", "sl-fern"}, {"86 108 -118 facing 100 101 -130", "sl-beach"},
			{"-62 115 -30 facing -62 101 -60", "sl-street-air"}};
		then(40, mc -> tpHub(mc, "0.5 101 8.5"));
		then(200, mc -> command(mc, "gamemode creative @a"));
		then(20, mc -> {
			mc.player.getAbilities().flying = true;
			mc.player.onUpdateAbilities();
			tpHub(mc, views[0][0]);
		});
		for (int k = 0; k < views.length; k++) {
			int n = k;
			then(100, mc -> {
				mc.player.getAbilities().flying = true;
				shot(mc, views[n][1]);
				if (n + 1 < views.length) {
					tpHub(mc, views[n + 1][0]);
				}
			});
		}
		then(5, mc -> tpHub(mc, "-60.5 101 -43.5 facing -60.5 102 -45.5"));
		then(20, mc -> command(mc, "gamemode adventure @a"));
		then(40, mc -> talk(mc, -60.5, 101, -45.5));
		then(20, mc -> press(mc, "play"));
		then(140, mc -> {
			mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_FRONT);
			log("streetlook: bus riding {}", mc.player.isPassenger());
		});
		then(10, mc -> shot(mc, "sl-bus"));
		then(5, mc -> mc.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON));
	}

	/** How the railway looks: stations, bends and trestles from outside, then a ride. */
	private static void trainLookScript() {
		then(0, mc -> {
			command(mc, "time set noon");
			command(mc, "gamemode spectator @a");
		});
		String[][] views = {{"-18 124 -6 facing -28 120 2", "tl-plaza"}, {"-40 126 48 facing -40 120 60", "tl-golf"},
			{"18 126 60 facing 6 120 46", "tl-toyland"}, {"-96 140 -10 facing -116 120 -28", "tl-uturn"}, {"64 118 -16 facing 48 112 -24", "tl-trestle"},
			{"64 124 -54 facing 54 120 -60", "tl-splash"}, {"-56 126 -24 facing -60 120 -34", "tl-home"}};
		then(40, mc -> tpHub(mc, "0.5 101 8.5"));
		then(200, mc -> command(mc, "gamemode creative @a"));
		then(20, mc -> {
			mc.player.getAbilities().flying = true;
			mc.player.onUpdateAbilities();
			tpHub(mc, views[0][0]);
		});
		for (int k = 0; k < views.length; k++) {
			int n = k;
			then(100, mc -> {
				mc.player.getAbilities().flying = true;
				shot(mc, views[n][1]);
				if (n + 1 < views.length) {
					tpHub(mc, views[n + 1][0]);
				}
			});
		}
		then(5, mc -> tpHub(mc, "-18.5 101 1.5"));
		then(20, mc -> command(mc, "gamemode adventure @a"));
		then(200, mc -> {
			var vs = mc.level.getEntitiesOfClass(net.minecraft.world.entity.npc.villager.Villager.class, mc.player.getBoundingBox().inflate(40),
					v -> v.getCustomName() != null && v.getCustomName().getString().contains("Conductor"));
			log("trainlook: conductors near {}", vs.size());
			if (!vs.isEmpty()) {
				var v = vs.get(0);
				lookAt(mc, v.getEyePosition());
				mc.gameMode.interact(mc.player, v, new net.minecraft.world.phys.EntityHitResult(v), InteractionHand.MAIN_HAND);
			}
		});
		then(20, mc -> press(mc, "play"));
		then(40, mc -> {
			mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_FRONT);
			mc.player.setYRot(mc.player.getYRot() + 30);
		});
		then(10, mc -> shot(mc, "tl-ride-wait"));
		then(5, mc -> mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_BACK));
		for (int k = 0; k < 4; k++) {
			int n = k;
			then(120, mc -> {
				log("trainlook: riding {} at {}", mc.player.isPassenger(), mc.player.position());
				shot(mc, "tl-ride-" + n);
			});
		}
		then(5, mc -> mc.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON));
		then(10, mc -> shot(mc, "tl-ride-first"));
	}

	/** The fixes: ice cream with something in your hand, a hat seen from the front, a Sky Tour, off the train at Mini Golf, Pie Mystery's lobby. */
	private static void finalCheckScript() {
		then(0, mc -> {
			command(mc, "time set noon");
			command(mc, "gamemode adventure @a");
			command(mc, "give @p minecraft:stick");
		});
		then(40, mc -> tpHub(mc, "-73.5 101 -80.5 facing -75 101 -81"));
		then(240, mc -> mc.player.getInventory().setSelectedSlot(slotOf(mc, net.minecraft.world.item.Items.STICK) < 9 ? Math.max(0, slotOf(mc, net.minecraft.world.item.Items.STICK)) : 0));
		for (int k = 0; k < 3; k++) {
			int z = -82 + k * 2;
			then(15, mc -> clickBlock(mc, new net.minecraft.core.BlockPos(-75, 101, z)));
		}
		then(10, mc -> {
			log("icecream: holding {}", mc.player.getMainHandItem().getHoverName().getString());
			lookAt(mc, mc.player.getEyePosition().add(-1, -0.6, 0.3));
		});
		then(10, mc -> shot(mc, "fc-cone"));
		then(5, mc -> {
			if (System.getenv("CONE_ONLY") != null) {
				mc.stop();
			}
		});
		// The hat.
		then(5, mc -> tpHub(mc, "-70.5 101 -108.5 facing -72.5 102 -110.5"));
		then(80, mc -> talk(mc, -72.5, 101, -110.5));
		then(30, mc -> press(mc, "hat"));
		then(20, mc -> {
			if (mc.gui.screen() != null) {
				mc.gui.screen().onClose();
			}
		});
		then(10, mc -> talk(mc, -72.5, 101, -110.5));
		then(30, mc -> press(mc, "hat"));
		then(20, mc -> {
			if (mc.gui.screen() != null) {
				mc.gui.screen().onClose();
			}
			log("costume: head {}", mc.player.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.HEAD).getHoverName().getString());
			tpHub(mc, "-62.5 101 -98.5 facing -62.5 101 -90");
			mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_FRONT);
		});
		then(40, mc -> shot(mc, "fc-hat"));
		then(5, mc -> mc.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON));
		// A Sky Tour.
		then(5, mc -> tpHub(mc, "-2.5 101 13.0 facing -2.5 102 15.5"));
		then(60, mc -> talk(mc, -2.5, 101, 15.5));
		then(20, mc -> press(mc, "play"));
		then(300, mc -> {
			log("tour: riding {} at {}", mc.player.isPassenger(), mc.player.position());
			mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_BACK);
		});
		then(30, mc -> shot(mc, "fc-tour"));
		then(5, mc -> mc.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON));
		then(300, mc -> {
			log("tour: riding {} at {}", mc.player.isPassenger(), mc.player.position());
			shot(mc, "fc-tour2");
		});
		then(5, mc -> mc.options.keyShift.setDown(true));
		then(10, mc -> mc.options.keyShift.setDown(false));
		then(30, mc -> log("tour: hopped off, riding {} at {}", mc.player.isPassenger(), mc.player.position()));
		// The train, off at Mini Golf.
		then(5, mc -> tpHub(mc, "-8.5 101 -7.5 facing -8.5 102 -9.5"));
		then(60, mc -> talk(mc, -8.5, 101, -9.5));
		then(20, mc -> press(mc, "play"));
		then(500, mc -> log("train: riding {} at {}", mc.player.isPassenger(), mc.player.position()));
		then(5, mc -> mc.options.keyShift.setDown(true));
		then(10, mc -> mc.options.keyShift.setDown(false));
		then(40, mc -> {
			log("train: got off, riding {} at {}", mc.player.isPassenger(), mc.player.position());
			shot(mc, "fc-trainoff");
		});
		// Pie Mystery: into its lobby.
		then(5, mc -> command(mc, "execute as @p run play pie"));
		then(200, mc -> log("pie: {}", pg("pie").debugState()));
		then(5, mc -> shot(mc, "fc-pie"));
	}

	/** The Park Train (on at the plaza, off at Mini Golf), and a costume seen from the front. */
	private static void trainCheckScript() {
		then(0, mc -> {
			command(mc, "time set noon");
			command(mc, "gamemode adventure @a");
		});
		then(40, mc -> tpHub(mc, "-70.5 101 -100.5 facing -72.5 102 -110.5"));
		then(60, mc -> tpHub(mc, "-70.5 101 -108.5 facing -72.5 102 -110.5"));
		then(30, mc -> talk(mc, -72.5, 101, -110.5));
		then(20, mc -> press(mc, "hat"));
		then(10, mc -> {
			if (mc.gui.screen() != null) {
				mc.gui.screen().onClose();
			}
			talk(mc, -72.5, 101, -110.5);
		});
		then(20, mc -> press(mc, "hat"));
		then(10, mc -> {
			if (mc.gui.screen() != null) {
				mc.gui.screen().onClose();
			}
			tpHub(mc, "-62.5 101 -98.5 facing -62.5 101 -90");
			mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_FRONT);
		});
		then(30, mc -> shot(mc, "tc-crown"));
		then(5, mc -> mc.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON));
		then(5, mc -> tpHub(mc, "-8.5 101 -7.5 facing -8.5 102 -9.5"));
		then(60, mc -> talk(mc, -8.5, 101, -9.5));
		then(20, mc -> press(mc, "play"));
		for (int k = 0; k < 8; k++) {
			int n = k;
			then(100, mc -> {
				log("train {}: riding {} at {}", n, mc.player.isPassenger(), mc.player.position());
				if (n == 2 || n == 5) {
					mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_BACK);
				}
			});
			then(5, mc -> {
				shot(mc, "tc-ride-" + n);
				mc.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON);
			});
		}
		then(5, mc -> mc.options.keyShift.setDown(true));
		then(10, mc -> mc.options.keyShift.setDown(false));
		then(20, mc -> {
			log("train: got off, riding {} at {}", mc.player.isPassenger(), mc.player.position());
			shot(mc, "tc-off");
		});
		then(5, mc -> command(mc, "gamemode spectator @p"));
		then(5, mc -> tpHub(mc, "20 150 -40 facing 0 120 10"));
		then(80, mc -> shot(mc, "tc-air"));
	}

	/** Home Street, Main Street, the museum and Fossil Beach. */
	private static void homeCheckScript() {
		then(0, mc -> {
			command(mc, "time set noon");
			command(mc, "gamemode spectator @a");
		});
		then(40, mc -> tpHub(mc, "-62 165 -78 facing -62 100 -77"));
		then(120, mc -> shot(mc, "hc-air"));
		then(5, mc -> tpHub(mc, "-62 125 -20 facing -62 100 -75"));
		then(60, mc -> shot(mc, "hc-air2"));
		then(5, mc -> tpHub(mc, "120 130 -150 facing 98 100 -128"));
		then(60, mc -> shot(mc, "hc-beach-air"));
		then(5, mc -> {
			command(mc, "gamemode adventure @a");
			tpHub(mc, "-78.5 101 -55.5 facing -78.5 102 -58");
		});
		then(40, mc -> clickBlock(mc, new net.minecraft.core.BlockPos(-78, 102, -58)));
		then(30, mc -> shot(mc, "hc-house"));
		// The furniture shop.
		then(5, mc -> tpHub(mc, "-54.5 101 -80.5 facing -45 101 -80"));
		then(40, mc -> shot(mc, "hc-shop"));
		then(5, mc -> tpHub(mc, "-52.5 101 -85.5 facing -52 101 -87"));
		then(20, mc -> clickBlock(mc, new net.minecraft.core.BlockPos(-52, 101, -87)));
		then(10, mc -> clickBlock(mc, new net.minecraft.core.BlockPos(-46, 101, -87)));
		then(10, mc -> log("shop: chair slot {} sofa slot {}", slotOf(mc, "Wooden Chair"), slotOf(mc, "Blue Sofa")));
		then(5, mc -> tpHub(mc, "-40.5 101 -85.5 facing -39 101.5 -85"));
		then(20, mc -> clickBlock(mc, new net.minecraft.core.BlockPos(-39, 101, -85)));
		then(10, mc -> log("shop: paint slot {}", slotOf(mc, "Pink Wall Paint")));
		// Furnish house 0 (x -85..-77, z -67..-59).
		then(5, mc -> tpHub(mc, "-79.5 101 -60.5 facing -82 100.5 -64"));
		String[] put = {"Wooden Chair", "Blue Sofa"};
		int[][] where = {{-82, -63}, {-82, -65}};
		for (int k = 0; k < put.length; k++) {
			String name = put[k];
			int[] w = where[k];
			then(20, mc -> {
				int slot = slotOf(mc, name);
				if (slot >= 0 && slot < 9) {
					mc.player.getInventory().setSelectedSlot(slot);
				}
			});
			then(5, mc -> clickBlock(mc, new net.minecraft.core.BlockPos(w[0], 100, w[1])));
			then(10, mc -> log("house: {} at {} -> {}", name, w[0] + "," + w[1], mc.level.getBlockState(new net.minecraft.core.BlockPos(w[0], 101, w[1]))));
		}
		then(10, mc -> {
			int slot = slotOf(mc, "Pink Wall Paint");
			if (slot >= 0 && slot < 9) {
				mc.player.getInventory().setSelectedSlot(slot);
			}
		});
		then(5, mc -> clickBlock(mc, new net.minecraft.core.BlockPos(-85, 102, -63)));
		then(20, mc -> {
			log("house: wall now {}", mc.level.getBlockState(new net.minecraft.core.BlockPos(-85, 102, -64)));
			shot(mc, "hc-inside");
		});
		// Ice cream.
		then(5, mc -> tpHub(mc, "-73.5 101 -80.5 facing -75 101 -81"));
		for (int k = 0; k < 3; k++) {
			int z = -82 + k * 2;
			then(15, mc -> clickBlock(mc, new net.minecraft.core.BlockPos(-75, 101, z)));
		}
		then(10, mc -> {
			log("icecream: holding {}", mc.player.getMainHandItem().getHoverName().getString());
			lookAt(mc, mc.player.getEyePosition().add(-1, -0.4, 0));
		});
		then(10, mc -> shot(mc, "hc-icecream"));
		then(5, mc -> mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND));
		then(10, mc -> log("icecream: after a bite {}", mc.player.getMainHandItem().getHoverName().getString()));
		// Café and costumes.
		then(5, mc -> tpHub(mc, "-74.5 101 -92.5 facing -77.5 102 -92.5"));
		then(40, mc -> talk(mc, -77.5, 101, -92.5));
		then(20, mc -> press(mc, "cocoa"));
		then(15, mc -> {
			log("cafe: holding {}", mc.player.getMainHandItem().getHoverName().getString());
			shot(mc, "hc-cafe");
		});
		then(5, mc -> tpHub(mc, "-70.5 101 -108.5 facing -72.5 102 -110.5"));
		then(40, mc -> talk(mc, -72.5, 101, -110.5));
		then(20, mc -> press(mc, "hat"));
		then(15, mc -> {
			if (mc.gui.screen() != null) {
				mc.gui.screen().onClose();
			}
			talk(mc, -72.5, 101, -110.5);
		});
		then(20, mc -> press(mc, "outfit"));
		then(15, mc -> {
			if (mc.gui.screen() != null) {
				mc.gui.screen().onClose();
			}
			log("costume: head {} chest {}", mc.player.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.HEAD).getHoverName().getString(),
					mc.player.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST).getHoverName().getString());
			mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_FRONT);
		});
		then(20, mc -> shot(mc, "hc-costume"));
		then(5, mc -> mc.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON));
		// The museum: a shovel, then Fossil Beach.
		then(5, mc -> tpHub(mc, "-53.5 101 -107.5 facing -51.5 102 -107.5"));
		then(40, mc -> talk(mc, -51.5, 101, -107.5));
		then(20, mc -> press(mc, "shovel"));
		then(10, mc -> {
			if (mc.gui.screen() != null) {
				mc.gui.screen().onClose();
			}
			tpHub(mc, "-48.5 101 -104.5 facing -48.5 102 -116");
		});
		then(40, mc -> shot(mc, "hc-fossilhall"));
		then(5, mc -> tpHub(mc, "-48.5 101 -102.5 facing -48.5 102 -96"));
		then(40, mc -> shot(mc, "hc-tank"));
		then(5, mc -> tpHub(mc, "100.5 101 -130.5"));
		then(60, mc -> {
			net.minecraft.core.BlockPos found = null;
			for (int x = 88; x <= 112 && found == null; x++) {
				for (int z = -142; z <= -118 && found == null; z++) {
					var bp = new net.minecraft.core.BlockPos(x, 100, z);
					if (mc.level.getBlockState(bp).is(net.minecraft.world.level.block.Blocks.SUSPICIOUS_SAND)) {
						found = bp;
					}
				}
			}
			log("beach: dig spot {}", found);
			DIG[0] = found;
			int slot = slotOf(mc, "Fossil Shovel");
			if (slot >= 0 && slot < 9) {
				mc.player.getInventory().setSelectedSlot(slot);
			}
			if (found != null) {
				tpHub(mc, (found.getX() + 1.5) + " 101 " + (found.getZ() + 0.5));
			}
		});
		for (int k = 0; k < 4; k++) {
			then(15, mc -> {
				if (DIG[0] != null) {
					clickBlock(mc, DIG[0]);
				}
			});
		}
		then(20, mc -> {
			int n = 0;
			for (int i = 0; i < 36; i++) {
				if (mc.player.getInventory().getItem(i).getHoverName().getString().contains("(fossil)")) {
					n++;
				}
			}
			log("beach: fossils held {}", n);
			shot(mc, "hc-beach");
		});
		then(5, mc -> tpHub(mc, "-53.5 101 -107.5 facing -51.5 102 -107.5"));
		then(40, mc -> talk(mc, -51.5, 101, -107.5));
		then(20, mc -> press(mc, "give"));
		then(20, mc -> {
			if (mc.gui.screen() != null) {
				mc.gui.screen().onClose();
			}
			tpHub(mc, "-48.5 101 -114.5 facing -54 101.5 -118");
		});
		then(40, mc -> shot(mc, "hc-donated"));
		// The bus.
		then(5, mc -> tpHub(mc, "-60.5 101 -43.5 facing -60.5 102 -45.5"));
		then(40, mc -> talk(mc, -60.5, 101, -45.5));
		then(20, mc -> press(mc, "play"));
		then(140, mc -> {
			log("bus: riding {} at {}", mc.player.isPassenger(), mc.player.position());
			mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_BACK);
		});
		then(60, mc -> shot(mc, "hc-bus"));
		then(200, mc -> {
			log("bus: riding {} at {}", mc.player.isPassenger(), mc.player.position());
			shot(mc, "hc-bus2");
			mc.options.setCameraType(net.minecraft.client.CameraType.FIRST_PERSON);
		});
	}

	private static final net.minecraft.core.BlockPos[] DIG = new net.minecraft.core.BlockPos[1];

	/** The photo wall, the Park Map, finishing a coaster. */
	private static void photoCheckScript() {
		then(0, mc -> {
			command(mc, "time set noon");
			command(mc, "gamemode adventure @a");
		});
		then(40, mc -> command(mc, "execute as @p run hub"));
		then(160, mc -> {
			int slot = slotOf(mc, "Park Map");
			if (slot >= 0 && slot < 9) {
				mc.player.getInventory().setSelectedSlot(slot);
			}
		});
		then(10, mc -> mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND));
		then(60, mc -> shot(mc, "pc-map"));
		then(5, mc -> {
			if (mc.gui.screen() != null) {
				mc.gui.screen().onClose();
			}
		});
		then(10, mc -> tpHub(mc, "4.5 101 9.5 0 0"));
		then(60, mc -> talk(mc, 4.5, 101, 11.5));
		then(30, mc -> press(mc, "gadgets"));
		then(20, mc -> {
			int slot = slotOf(mc, "Toy Camera");
			if (slot >= 0 && slot < 9) {
				mc.player.getInventory().setSelectedSlot(slot);
			}
			tpHub(mc, "40 104 -10 facing 60 106 10");
		});
		then(40, mc -> mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND));
		then(60, mc -> {
			tpHub(mc, "-5.5 102 17.0 facing -5.5 102.5 20");
			var frames = mc.level.getEntitiesOfClass(net.minecraft.world.entity.decoration.ItemFrame.class, mc.player.getBoundingBox().inflate(8));
			log("photo frames near the wall: {}", frames.size());
		});
		then(40, mc -> shot(mc, "pc-wall"));
		then(5, mc -> command(mc, "execute as @p run play coasters"));
		then(300, mc -> log("coasters: {}", pg("coasters").debugState()));
		String[] build = {"Undo (crouch: start again)", "Straight", "Turn Left", "More pieces >>", "Helix", "Finish the Circuit"};
		for (String piece : build) {
			then(12, mc -> {
				int slot = slotOf(mc, piece);
				if (slot >= 0 && slot < 9) {
					mc.player.getInventory().setSelectedSlot(slot);
				}
				if (piece.startsWith("Undo")) {
					mc.options.keyShift.setDown(true);
				}
			});
			then(4, mc -> mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND));
			then(6, mc -> {
				mc.options.keyShift.setDown(false);
				shot(mc, "pc-piece-" + piece.charAt(0));
			});
		}
		then(5, mc -> command(mc, "gamemode spectator @p"));
		then(5, mc -> command(mc, "execute in rubymod:arena run tp @p -110000 95 -165 facing -110000 66 -138"));
		then(60, mc -> shot(mc, "pc-coaster"));
	}

	/** Everything that hadn't been checked: photos, the capsule, fishing, butterflies, books, the map, the new board and coaster bits. */
	private static void parkCheck2Script() {
		then(0, mc -> {
			command(mc, "time set noon");
			command(mc, "gamemode adventure @a");
		});
		then(40, mc -> command(mc, "execute as @p run hub"));
		then(160, mc -> {
			int slot = slotOf(mc, "Park Map");
			if (slot >= 0 && slot < 9) {
				mc.player.getInventory().setSelectedSlot(slot);
			}
		});
		then(10, mc -> mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND));
		then(90, mc -> shot(mc, "c2-map"));
		then(5, mc -> {
			if (mc.gui.screen() != null) {
				mc.gui.screen().onClose();
			}
		});
		then(10, mc -> tpHub(mc, "4.5 101 9.5 0 0"));
		then(60, mc -> talk(mc, 4.5, 101, 11.5));
		then(30, mc -> press(mc, "gadgets"));
		then(20, mc -> {
			int slot = slotOf(mc, "Toy Camera");
			if (slot >= 0 && slot < 9) {
				mc.player.getInventory().setSelectedSlot(slot);
			}
			tpHub(mc, "40 104 -10 facing 60 106 10");
		});
		then(40, mc -> mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND));
		then(60, mc -> tpHub(mc, "-5.5 102 16.5 facing -5.5 102.5 20"));
		then(40, mc -> shot(mc, "c2-photowall"));
		then(5, mc -> {
			int slot = slotOf(mc, "Grappling Hook");
			if (slot >= 0 && slot < 9) {
				mc.player.getInventory().setSelectedSlot(slot);
			}
			tpHub(mc, "10.5 101 5.5 facing 19.5 110 12.5");
		});
		then(20, mc -> {
			log("grapple: from {}", mc.player.position());
			mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);
		});
		then(10, mc -> log("grapple: now {}", mc.player.position()));
		then(60, mc -> tpHub(mc, "35.5 127 -109.5 0 40"));
		for (int i = 0; i < 8; i++) {
			int n = i;
			then(12, mc -> log("capsule {}: at {}", n, mc.player.position()));
		}
		then(40, mc -> {
			log("capsule: landed at {} in water {}", mc.player.position(), mc.player.isInWater());
			shot(mc, "c2-capsule");
		});
		then(10, mc -> tpHub(mc, "5.5 101 -140.5 180 0"));
		then(60, mc -> talk(mc, 5.5, 101, -142.5));
		then(30, mc -> press(mc, "rod"));
		// (fishing is gone)
		then(15, mc -> shot(mc, "c2-fishbar"));
		then(5, mc -> mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND));
		then(20, mc -> log("fish: holding {}", mc.player.getMainHandItem().getHoverName().getString()));
		then(20, mc -> talk(mc, 5.5, 101, -142.5));
		then(30, mc -> press(mc, "book"));
		then(20, mc -> shot(mc, "c2-fishbook"));
		then(5, mc -> {
			if (mc.gui.screen() != null) {
				mc.gui.screen().onClose();
			}
		});
		then(10, mc -> tpHub(mc, "13.5 101 76.5 0 0"));
		then(60, mc -> talk(mc, 13.5, 101, 78.5));
		then(30, mc -> press(mc, "net"));
		then(10, mc -> tpHub(mc, "0.5 101 0.5 0 0"));
		then(60, mc -> {
			int slot = slotOf(mc, "Butterfly Net");
			if (slot >= 0 && slot < 9) {
				mc.player.getInventory().setSelectedSlot(slot);
			}
			net.minecraft.world.entity.Display.ItemDisplay best = null;
			for (var d : mc.level.getEntitiesOfClass(net.minecraft.world.entity.Display.ItemDisplay.class, mc.player.getBoundingBox().inflate(30))) {
				var id = d.getItemStack().get(net.minecraft.core.component.DataComponents.ITEM_MODEL);
				if (id != null && id.getPath().contains("butterfly") && (best == null || d.distanceTo(mc.player) < best.distanceTo(mc.player))) {
					best = d;
				}
			}
			log("butterfly: nearest {}", best == null ? "none" : best.position());
			if (best != null) {
				command(mc, String.format(java.util.Locale.ROOT, "execute in rubymod:hub run tp @p %.2f %.2f %.2f", best.getX() - 1.5, best.getY() - 1.0, best.getZ()));
			}
		});
		then(3, mc -> {
			for (var d : mc.level.getEntitiesOfClass(net.minecraft.world.entity.Display.ItemDisplay.class, mc.player.getBoundingBox().inflate(6))) {
				var id = d.getItemStack().get(net.minecraft.core.component.DataComponents.ITEM_MODEL);
				if (id != null && id.getPath().contains("butterfly")) {
					lookAt(mc, d.position());
					break;
				}
			}
			mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);
		});
		then(10, mc -> shot(mc, "c2-butterfly"));
		then(5, mc -> tpHub(mc, "13.5 101 76.5 0 0"));
		then(60, mc -> talk(mc, 13.5, 101, 78.5));
		then(30, mc -> press(mc, "book"));
		then(20, mc -> shot(mc, "c2-butterflybook"));
		then(5, mc -> {
			if (mc.gui.screen() != null) {
				mc.gui.screen().onClose();
			}
		});
		then(10, mc -> tpHub(mc, "-3.5 101 44.5 90 0"));
		then(60, mc -> talk(mc, -5.5, 101, 47.5));
		then(30, mc -> press(mc, "play"));
		for (int i = 0; i < 6; i++) {
			int n = i;
			then(60, mc -> {
				mc.player.setYRot(mc.player.getYRot() + 60);
				shot(mc, "c2-blaster-" + n);
			});
		}
		then(5, mc -> mc.options.keyShift.setDown(true));
		then(10, mc -> mc.options.keyShift.setDown(false));
		then(20, mc -> tpHub(mc, "95.5 101 0.5 270 0"));
		then(60, mc -> talk(mc, 96.5, 101, 0.5));
		then(40, mc -> press(mc, "play"));
		then(10, mc -> {
			mc.options.keyUp.setDown(true);
			mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
		});
		then(25, mc -> shot(mc, "c2-bumper"));
		then(5, mc -> {
			mc.options.keyUp.setDown(false);
			mc.options.setCameraType(CameraType.FIRST_PERSON);
			mc.options.keyShift.setDown(true);
		});
		then(10, mc -> mc.options.keyShift.setDown(false));
		then(20, mc -> tpHub(mc, "-5.5 117 87.5 90 10"));
		for (int i = 0; i < 3; i++) {
			int n = i;
			then(35, mc -> shot(mc, "c2-helter-" + n));
		}
		then(120, mc -> {
			command(mc, "time set 14000");
			command(mc, "gamemode creative @p");
		});
		then(5, mc -> {
			mc.player.getAbilities().flying = true;
			tpHub(mc, "70 125 -60 facing 100 110 -10");
		});
		then(140, mc -> shot(mc, "c2-night"));
		then(5, mc -> {
			command(mc, "time set noon");
			command(mc, "gamemode adventure @p");
		});
		then(10, mc -> command(mc, "execute as @p run play coasters"));
		then(300, mc -> log("coasters: {}", pg("coasters").debugState()));
		String[] build = {"Undo (crouch: start again)", "More pieces >>", "Big Drop", "Helix", "Tunnel", "Launch", "Track Colour", "Track Colour", "Finish the Circuit"};
		for (String piece : build) {
			then(12, mc -> {
				int slot = slotOf(mc, piece);
				if (slot >= 0 && slot < 9) {
					mc.player.getInventory().setSelectedSlot(slot);
				}
				if (piece.startsWith("Undo")) {
					mc.options.keyShift.setDown(true);
				}
			});
			then(4, mc -> {
				mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);
				log("piece {}: slot {}", piece, slotOf(mc, piece));
			});
			then(4, mc -> mc.options.keyShift.setDown(false));
		}
		then(10, mc -> shot(mc, "c2-coaster-built"));
		then(5, mc -> {
			int slot = slotOf(mc, "Ride!");
			if (slot >= 0 && slot < 9) {
				mc.player.getInventory().setSelectedSlot(slot);
			}
		});
		then(4, mc -> mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND));
		for (int i = 0; i < 5; i++) {
			int n = i;
			then(30, mc -> {
				mc.options.setCameraType(n >= 2 ? CameraType.THIRD_PERSON_BACK : CameraType.FIRST_PERSON);
				shot(mc, "c2-coaster-ride-" + n);
			});
		}
		then(5, mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
		then(300, mc -> command(mc, "execute as @p run play board"));
		then(400, mc -> log("board: {}", pg("board").debugState()));
		then(10, mc -> {
			int slot = slotOf(mc, "Roll the Dice!");
			if (slot >= 0 && slot < 9) {
				mc.player.getInventory().setSelectedSlot(slot);
			}
			mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);
		});
		then(20, mc -> shot(mc, "c2-board-dice"));
		then(80, mc -> {
			int slot = slotOf(mc, "Bird" + (char) 39 + "s-eye View");
			if (slot >= 0 && slot < 9) {
				mc.player.getInventory().setSelectedSlot(slot);
			}
			mc.player.setXRot(70);
		});
		then(5, mc -> mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND));
		then(30, mc -> shot(mc, "c2-board-birdseye"));
		for (int i = 0; i < 40; i++) {
			int n = i;
			then(30, mc -> {
				int slot = slotOf(mc, "Roll the Dice!");
				if (slot >= 0 && slot < 9) {
					mc.player.getInventory().setSelectedSlot(slot);
					mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);
				}
				if (n % 8 == 0) {
					log("board {}: {}", n, pg("board").debugState());
					shot(mc, "c2-board-" + n);
				}
			});
		}
	}

	/** Party Board, River Rapids, Twister Mouse, Helter Skelter, the drop capsule, fishing, butterflies, the camera. */
	private static void parkNew3Script() {
		then(0, mc -> {
			command(mc, "time set noon");
			command(mc, "gamemode adventure @a");
		});
		// The camera first (on the plaza), then the rides, then the board game.
		then(40, mc -> command(mc, "execute as @p run hub"));
		then(160, mc -> tpHub(mc, "4.5 101 9.5 0 0"));
		then(60, mc -> talk(mc, 4.5, 101, 11.5));
		then(30, mc -> press(mc, "gadgets"));
		then(20, mc -> {
			int slot = slotOf(mc, "Toy Camera");
			if (slot >= 0 && slot < 9) {
				mc.player.getInventory().setSelectedSlot(slot);
			}
			tpHub(mc, "0.5 102 -6.5 facing 20 108 -30");
		});
		then(30, mc -> mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND));
		then(60, mc -> {
			log("camera: photo {}", slotOf(mc, "Photo by " + mc.player.getName().getString()));
			tpHub(mc, "-5.5 101 15.5 facing -5.5 102.5 20");
		});
		then(40, mc -> shot(mc, "n3-photowall"));
		// River Rapids.
		then(5, mc -> tpHub(mc, "37.5 101 -128.5 180 0"));
		then(80, mc -> talk(mc, 37.5, 101, -130.0));
		then(30, mc -> press(mc, "play"));
		for (int i = 0; i < 6; i++) {
			int n = i;
			then(70, mc -> {
				log("rapids {}: riding {} at {}", n, mc.player.isPassenger(), mc.player.position());
				if (n == 3) {
					mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
				}
				shot(mc, "n3-rapids-" + n);
			});
		}
		then(5, mc -> {
			mc.options.setCameraType(CameraType.FIRST_PERSON);
			mc.options.keyShift.setDown(true);
		});
		then(10, mc -> mc.options.keyShift.setDown(false));
		// Twister Mouse.
		then(20, mc -> tpHub(mc, "38.5 101 76.5 180 0"));
		then(80, mc -> talk(mc, 38.5, 101, 74.5));
		then(30, mc -> press(mc, "play"));
		for (int i = 0; i < 6; i++) {
			int n = i;
			then(60, mc -> {
				log("mouse {}: riding {} at {}", n, mc.player.isPassenger(), mc.player.position());
				if (n == 3) {
					mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
				}
				shot(mc, "n3-mouse-" + n);
			});
		}
		then(5, mc -> {
			mc.options.setCameraType(CameraType.FIRST_PERSON);
			mc.options.keyShift.setDown(true);
		});
		then(10, mc -> mc.options.keyShift.setDown(false));
		// Helter Skelter: onto the mat at the top.
		then(20, mc -> tpHub(mc, "-5.5 117 87.5 90 10"));
		for (int i = 0; i < 5; i++) {
			int n = i;
			then(30, mc -> {
				log("helter {}: riding {} at {}", n, mc.player.isPassenger(), mc.player.position());
				shot(mc, "n3-helter-" + n);
			});
		}
		// The drop capsule.
		then(60, mc -> tpHub(mc, "35.5 127 -109.5 0 40"));
		for (int i = 0; i < 6; i++) {
			int n = i;
			then(15, mc -> {
				log("capsule {}: at {}", n, mc.player.position());
				if (n == 4) {
					shot(mc, "n3-capsule");
				}
			});
		}
		then(40, mc -> log("capsule: landed at {} in water {}", mc.player.position(), mc.player.isInWater()));
		// Fishing: the book. Butterflies: a net.
		then(5, mc -> tpHub(mc, "5.5 101 -140.5 180 0"));
		then(60, mc -> talk(mc, 5.5, 101, -142.5));
		then(30, mc -> press(mc, "book"));
		then(10, mc -> tpHub(mc, "1.5 102 -146.5 facing 1.5 102 -151"));
		then(40, mc -> shot(mc, "n3-aquarium"));
		then(5, mc -> tpHub(mc, "13.5 101 76.5 0 0"));
		then(60, mc -> talk(mc, 13.5, 101, 78.5));
		then(30, mc -> press(mc, "net"));
		then(10, mc -> tpHub(mc, "11.5 106 74.5 facing 11.5 102 84"));
		then(40, mc -> shot(mc, "n3-butterflygarden"));
		then(5, mc -> tpHub(mc, "-4.5 103 -4.5 facing 4 102 4"));
		then(40, mc -> shot(mc, "n3-plaza-butterflies"));
		// Party Board.
		then(10, mc -> command(mc, "execute as @p run play board"));
		then(400, mc -> log("board: {}", pg("board").debugState()));
		for (int i = 0; i < 30; i++) {
			int n = i;
			then(40, mc -> {
				int slot = slotOf(mc, "Roll the Dice!");
				if (slot >= 0 && slot < 9) {
					mc.player.getInventory().setSelectedSlot(slot);
					mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);
				}
				if (n % 5 == 0) {
					log("board {}: {}", n, pg("board").debugState());
					shot(mc, "n3-board-" + n);
				}
			});
		}
		then(5, mc -> {
			command(mc, "gamemode spectator @p");
			command(mc, "execute in rubymod:arena run tp @p -115000 95 -30 facing -115000 65 0");
		});
		then(60, mc -> shot(mc, "n3-board-overview"));
	}

	/** The plaza's ground, close up, all the way round. */
	private static void plazaLookScript() {
		then(0, mc -> {
			command(mc, "time set noon");
			command(mc, "gamemode creative @a");
		});
		then(40, mc -> command(mc, "execute as @p run hub"));
		then(160, mc -> mc.player.getAbilities().flying = true);
		for (int i = 0; i < 8; i++) {
			double a = i * Math.PI / 4;
			int n = i;
			then(20, mc -> tpHub(mc, String.format(java.util.Locale.ROOT, "%.1f 104 %.1f facing %.1f 100.5 %.1f", Math.cos(a) * 20, Math.sin(a) * 20,
					Math.cos(a) * 8, Math.sin(a) * 8)));
			then(60, mc -> shot(mc, "plaza-" + n));
		}
		then(20, mc -> tpHub(mc, "0.5 160 0.5 facing 0.5 100 0.6"));
		then(80, mc -> shot(mc, "plaza-top"));
	}

	/** Every ride, from the rider's seat: a first-person photo every couple of seconds. */
	private static void parkViewScript(java.util.Set<String> only) {
		then(0, mc -> {
			command(mc, "time set noon");
			command(mc, "gamemode adventure @a");
		});
		then(40, mc -> command(mc, "execute as @p run hub"));
		then(160, mc -> log("start"));
		// name, where to stand, host x y z, button, photos, ticks between
		Object[][] rides = {
			{"coaster", "54.5 101 -13.5 180 0", 54.5, -15.5, "play", 14, 40},
			{"flume", "47.5 101 -97.5 270 0", 48.5, -97.5, "play", 16, 45},
			{"mansion", "29.5 101 36.0 0 0", 30.5, 37.5, "play", 14, 60},
			{"swings", "86.5 101 16.5 180 0", 86.5, 14.5, "play", 8, 60},
			{"wheel", "59.5 101 -1.5 180 0", 59.5, -3.5, "play", 6, 60},
			{"carousel", "54.5 101 14.5 180 0", 54.5, 12.5, "play", 4, 50},
			{"ship", "79.5 101 38.5 180 0", 79.5, 36.5, "play", 6, 60},
			{"cups", "62.5 101 44.5 180 0", 62.5, 42.5, "play", 4, 60},
			{"drop", "93.5 101 37.5 180 0", 93.5, 35.5, "drop", 6, 60},
			{"skyzip", "16.5 101 17.5 180 0", 16.5, 15.5, "play", 8, 60},
			{"river", "30.5 101 -91.5 180 0", 30.5, -93.5, "river", 6, 60},
		};
		for (Object[] r : rides) {
			if (only != null && !only.contains((String) r[0])) {
				continue;
			}
			then(5, mc -> tpHub(mc, (String) r[1]));
			then(70, mc -> talk(mc, (double) r[2], 101, (double) r[3]));
			then(30, mc -> press(mc, (String) r[4]));
			for (int i = 0; i < (int) r[5]; i++) {
				int n = i;
				then((int) r[6], mc -> {
					log("view {} {}: riding {} at {}", r[0], n, mc.player.isPassenger(), mc.player.position());
					shot(mc, "view-" + r[0] + "-" + n);
				});
			}
			then(5, mc -> mc.options.keyShift.setDown(true));
			then(10, mc -> mc.options.keyShift.setDown(false));
			then(30, mc -> log("view {}: done, riding {}", r[0], mc.player.isPassenger()));
		}
		// The slides: off the top of the tower.
		String[][] slides = only != null ? new String[0][] : new String[][] {{"twister", "34.5 127 -99.5 90 0"}, {"freefall", "26.5 127 -99.5 270 0"}, {"raft", "30.5 127 -95.5 0 0"}};
		for (String[] sl : slides) {
			then(5, mc -> tpHub(mc, sl[1]));
			for (int i = 0; i < 8; i++) {
				int n = i;
				then(20, mc -> shot(mc, "view-" + sl[0] + "-" + n));
			}
			then(150, mc -> log("view {}: done", sl[0]));
		}
		// Karts: drive a bit.
		then(5, mc -> tpHub(mc, "95.5 101 0.5 270 0"));
		then(70, mc -> talk(mc, 96.5, 101, 0.5));
		then(30, mc -> press(mc, "play"));
		then(10, mc -> mc.options.keyUp.setDown(true));
		for (int i = 0; i < 3; i++) {
			int n = i;
			then(20, mc -> shot(mc, "view-bumper-" + n));
		}
		then(5, mc -> mc.options.keyUp.setDown(false));
	}

	/** The Park Map screen, the bumper cars and the dark bits of the mansion. */
	private static void parkCheckScript() {
		then(0, mc -> {
			command(mc, "time set noon");
			command(mc, "gamemode adventure @a");
		});
		then(40, mc -> command(mc, "execute as @p run hub"));
		then(160, mc -> {
			int slot = slotOf(mc, "Park Map");
			log("map slot {}", slot);
			if (slot >= 0 && slot < 9) {
				mc.player.getInventory().setSelectedSlot(slot);
			}
		});
		then(10, mc -> mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND));
		then(90, mc -> {
			log("map: {}", mc.gui.screen() instanceof TravelScreen t ? t.ids() : "NO SCREEN");
			shot(mc, "check-map");
		});
		then(10, mc -> {
			if (mc.gui.screen() != null) {
				mc.gui.screen().onClose();
			}
		});
		then(5, mc -> tpHub(mc, "95.5 101 0.5 270 0"));
		then(60, mc -> talk(mc, 96.5, 101, 0.5));
		then(40, mc -> press(mc, "play"));
		then(10, mc -> {
			mc.options.keyUp.setDown(true);
			mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
		});
		then(20, mc -> mc.options.keyLeft.setDown(true));
		then(20, mc -> {
			mc.options.keyLeft.setDown(false);
			shot(mc, "check-bumper-1");
		});
		then(20, mc -> shot(mc, "check-bumper-2"));
		then(5, mc -> {
			mc.options.keyUp.setDown(false);
			mc.options.setCameraType(CameraType.FIRST_PERSON);
			mc.options.keyShift.setDown(true);
		});
		then(20, mc -> mc.options.keyShift.setDown(false));
		then(10, mc -> log("bumper: after riding {}", mc.player.isPassenger()));
		then(5, mc -> tpHub(mc, "29.5 101 36.0 0 0"));
		then(80, mc -> talk(mc, 30.5, 101, 37.5));
		then(30, mc -> press(mc, "play"));
		for (int i = 0; i < 2; i++) {
			int n = i;
			then(50, mc -> shot(mc, "check-mansion-" + n));
		}
	}

	/** The ice Speedway, Sky Rings, the new toys, the Park Map, the Haunted Mansion and the bumper cars again. */
	private static void parkAllScript() {
		then(0, mc -> {
			command(mc, "time set noon");
			command(mc, "gamemode adventure @a");
		});
		then(40, mc -> command(mc, "execute as @p run hub"));
		// The Park Map, from the Fun Park's travel pad.
		then(160, mc -> tpHub(mc, "42.5 101 6.5 0 0"));
		then(40, mc -> {
			if (mc.gui.screen() instanceof TravelScreen t) {
				log("map: {}", t.ids());
			} else {
				log("map: NO SCREEN");
			}
			shot(mc, "all-map");
		});
		then(20, mc -> {
			if (mc.gui.screen() instanceof TravelScreen t) {
				t.pick(t.ids().indexOf("speedway"));
			}
		});
		then(160, mc -> log("map: flew to {}", mc.player.position()));
		// The Speedway: race the computer karts.
		then(10, mc -> tpHub(mc, "-106.5 101 -33.5 180 0"));
		then(60, mc -> talk(mc, -106.5, 101, -35.5));
		then(30, mc -> press(mc, "bots"));
		then(20, mc -> log("kart: riding {} passengers {}", mc.player.getVehicle(), mc.player.getVehicle() == null ? 0 : mc.player.getVehicle().getPassengers().size()));
		then(5, mc -> shot(mc, "all-kart-grid"));
		then(420, mc -> onServer(mc, server -> log("karts at GO: {}", dev.rubymod.game.hub.Speedway.debug(server.getLevel(dev.rubymod.game.Hub.HUB)))));
		then(5, mc -> mc.options.keyUp.setDown(true));
		for (int i = 0; i < 12; i++) {
			int n = i;
			then(30, mc -> {
				mc.options.keyRight.setDown(n % 3 == 1);
				onServer(mc, server -> log("karts {}: {}", n, dev.rubymod.game.hub.Speedway.debug(server.getLevel(dev.rubymod.game.Hub.HUB))));
				if (n % 3 == 0) {
					shot(mc, "all-kart-" + n);
				}
				if (n == 4) {
					mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
				}
				if (n == 6) {
					mc.options.setCameraType(CameraType.FIRST_PERSON);
				}
			});
		}
		then(5, mc -> {
			mc.options.keyUp.setDown(false);
			mc.options.keyRight.setDown(false);
			mc.options.keyShift.setDown(true);
		});
		then(15, mc -> mc.options.keyShift.setDown(false));
		then(20, mc -> log("kart: after riding {} at {}", mc.player.isPassenger(), mc.player.position()));
		// Sky Rings.
		then(5, mc -> tpHub(mc, "-15.5 101 -4.5 90 0"));
		then(60, mc -> talk(mc, -16.5, 101, -4.5));
		then(30, mc -> press(mc, "play"));
		for (int i = 0; i < 10; i++) {
			int n = i;
			then(20, mc -> {
				if (n == 5) {
					lookAt(mc, new net.minecraft.world.phys.Vec3(-7.5, 162, -35.5));
				}
				log("rings {}: at {} flying {} chest {}", n, mc.player.position(), mc.player.isFallFlying(),
						mc.player.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST).getHoverName().getString());
				if (n % 3 == 2) {
					shot(mc, "all-rings-" + n);
				}
			});
		}
		then(300, mc -> log("rings: after at {} chest {}", mc.player.position(),
				mc.player.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST).getHoverName().getString()));
		// The new toys.
		then(5, mc -> tpHub(mc, "4.5 101 9.5 0 0"));
		then(60, mc -> talk(mc, 4.5, 101, 11.5));
		then(30, mc -> press(mc, "outdoor"));
		then(20, mc -> talk(mc, 4.5, 101, 11.5));
		then(30, mc -> press(mc, "silly"));
		then(20, mc -> {
			StringBuilder b = new StringBuilder();
			for (int i = 0; i < 36; i++) {
				var st = mc.player.getInventory().getItem(i);
				if (!st.isEmpty()) {
					b.append(st.getHoverName().getString()).append(" x").append(st.getCount()).append(", ");
				}
			}
			log("toys: {}", b);
			mc.player.setYRot(180);
			mc.player.setXRot(-10);
		});
		String[] toys = {"Kite", "Bubble Wand", "Frisbee", "Beach Ball", "Water Balloon", "Whoopee Cushion"};
		for (String t : toys) {
			then(10, mc -> {
				int slot = slotOf(mc, t);
				if (slot >= 0 && slot < 9) {
					mc.player.getInventory().setSelectedSlot(slot);
				}
			});
			then(5, mc -> mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND));
			then(25, mc -> shot(mc, "all-toy-" + t.replace(' ', '-')));
		}
		then(10, mc -> {
			int slot = slotOf(mc, "Pogo Stick");
			if (slot >= 0 && slot < 9) {
				mc.player.getInventory().setSelectedSlot(slot);
			}
		});
		then(15, mc -> log("pogo: y {}", mc.player.getY()));
		then(7, mc -> log("pogo: y {}", mc.player.getY()));
		then(7, mc -> log("pogo: y {}", mc.player.getY()));
		then(5, mc -> {
			int slot = slotOf(mc, "Sparkler");
			if (slot >= 0 && slot < 9) {
				mc.player.getInventory().setSelectedSlot(slot);
			}
		});
		then(20, mc -> shot(mc, "all-toy-sparkler"));
		then(5, mc -> {
			int slot = slotOf(mc, "Kite");
			if (slot >= 0 && slot < 9) {
				mc.player.getInventory().setSelectedSlot(slot);
			}
			mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
			mc.player.setXRot(-25);
		});
		then(40, mc -> shot(mc, "all-toy-kite-3rd"));
		then(5, mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
		// The Haunted Mansion.
		then(5, mc -> tpHub(mc, "29.5 101 36.0 0 0"));
		then(80, mc -> talk(mc, 30.5, 101, 37.5));
		then(30, mc -> press(mc, "play"));
		for (int i = 0; i < 12; i++) {
			int n = i;
			then(100, mc -> {
				log("mansion {}: riding {} at {}", n, mc.player.isPassenger(), mc.player.position());
				shot(mc, "all-mansion-" + n);
			});
		}
		then(400, mc -> log("mansion: after riding {} at {}", mc.player.isPassenger(), mc.player.position()));
		// Bumper cars, in third person.
		then(5, mc -> tpHub(mc, "95.5 101 0.5 270 0"));
		then(60, mc -> talk(mc, 96.5, 101, 0.5));
		then(40, mc -> press(mc, "play"));
		then(10, mc -> {
			mc.options.keyUp.setDown(true);
			mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
		});
		then(20, mc -> mc.options.keyLeft.setDown(true));
		then(20, mc -> {
			mc.options.keyLeft.setDown(false);
			shot(mc, "all-bumper-3rd");
		});
		then(20, mc -> shot(mc, "all-bumper-3rd-2"));
		then(5, mc -> {
			mc.options.keyUp.setDown(false);
			mc.options.setCameraType(CameraType.FIRST_PERSON);
		});
		String[][] views = {
			{"speedway", "-110 150 -70", "-110 100 0"},
			{"speedway-2", "-60 125 30", "-110 100 0"},
			{"rings", "0 175 60", "40 140 -40"},
			{"plaza", "-30 125 -30", "0 101 0"},
			{"mansion", "20 120 70", "44 105 40"},
		};
		then(5, mc -> command(mc, "gamemode creative @p"));
		for (String[] v : views) {
			then(20, mc -> {
				mc.player.getAbilities().flying = true;
				tpHub(mc, v[1] + " facing " + v[2]);
			});
			then(140, mc -> shot(mc, "all-view-" + v[0]));
		}
	}

	/** Splash Island (the flume, the tower's slides), and the Swings and the Slingshot again. */
	private static void parkSplashScript() {
		then(0, mc -> {
			command(mc, "time set noon");
			command(mc, "gamemode adventure @a");
		});
		then(40, mc -> command(mc, "execute as @p run hub"));
		// The Swings.
		then(160, mc -> tpHub(mc, "86.5 101 16.5 180 0"));
		then(60, mc -> talk(mc, 86.5, 101, 14.5));
		then(30, mc -> press(mc, "play"));
		then(20, mc -> log("swings: riding {}", mc.player.isPassenger()));
		for (int i = 0; i < 6; i++) {
			int n = i;
			then(100, mc -> {
				log("swings {}: riding {} at {}", n, mc.player.isPassenger(), mc.player.position());
				mc.options.setCameraType(n % 2 == 1 ? CameraType.THIRD_PERSON_BACK : CameraType.FIRST_PERSON);
			});
			then(10, mc -> shot(mc, "splash-swings-" + n));
		}
		then(5, mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
		then(400, mc -> log("swings: after riding {} at {}", mc.player.isPassenger(), mc.player.position()));
		// The Slingshot.
		then(5, mc -> tpHub(mc, "88.5 101 15.5 0 0"));
		then(60, mc -> talk(mc, 88.0, 101, 17.0));
		then(30, mc -> press(mc, "play"));
		for (int i = 0; i < 10; i++) {
			int n = i;
			then(15, mc -> {
				log("sling {}: at {}", n, mc.player.position());
				if (n == 5) {
					shot(mc, "splash-sling-up");
				}
			});
		}
		then(160, mc -> log("sling: landed at {} on ground {}", mc.player.position(), mc.player.onGround()));
		// Flume Falls.
		then(5, mc -> tpHub(mc, "47.5 101 -97.5 270 0"));
		then(80, mc -> talk(mc, 48.5, 101, -97.5));
		then(30, mc -> press(mc, "play"));
		for (int i = 0; i < 30; i++) {
			int n = i;
			then(40, mc -> {
				log("flume {}: riding {} at {}", n, mc.player.isPassenger(), mc.player.position());
				shot(mc, "splash-flume-" + n);
			});
		}
		then(200, mc -> log("flume: after riding {} at {}", mc.player.isPassenger(), mc.player.position()));
		// The Twister, off the tower.
		then(5, mc -> tpHub(mc, "29.5 101 -94.5 180 0"));
		then(80, mc -> talk(mc, 30.5, 101, -93.5));
		then(30, mc -> press(mc, "top"));
		then(40, mc -> {
			log("tower: at {}", mc.player.position());
			tpHub(mc, "34.5 127 -99.5 90 0");
		});
		for (int i = 0; i < 8; i++) {
			int n = i;
			then(30, mc -> {
				log("twister {}: riding {} at {}", n, mc.player.isPassenger(), mc.player.position());
				shot(mc, "splash-twister-" + n);
			});
		}
		then(200, mc -> log("twister: after riding {} at {}", mc.player.isPassenger(), mc.player.position()));
		String[][] views = {
			{"island", "40 160 -30", "44 100 -104"},
			{"island-2", "110 150 -160", "44 100 -100"},
			{"flume", "110 130 -70", "80 110 -105"},
			{"mountain", "60 125 -140", "88 115 -112"},
			{"bridge", "60 108 -70", "75 101 -83"},
			{"pond", "-10 115 -110", "8 100 -134"},
			{"waterpark", "0 125 -70", "30 105 -100"},
		};
		then(5, mc -> command(mc, "gamemode creative @p"));
		for (String[] v : views) {
			then(20, mc -> {
				mc.player.getAbilities().flying = true;
				tpHub(mc, v[1] + " facing " + v[2]);
			});
			then(140, mc -> shot(mc, "splash-view-" + v[0]));
		}
	}

	/** The big Fun Park: bumper boats, the Swings, the Slingshot, the launched coaster. */
	private static void parkFunScript() {
		then(0, mc -> {
			command(mc, "time set noon");
			command(mc, "gamemode adventure @a");
		});
		then(40, mc -> command(mc, "execute as @p run hub"));
		// Bumper cars: drive a lap of the rink.
		then(160, mc -> tpHub(mc, "95.5 101 0.5 270 0"));
		then(80, mc -> talk(mc, 96.5, 101, 0.5));
		then(30, mc -> press(mc, "play"));
		then(20, mc -> {
			log("bumper: riding {} passengers {}", mc.player.getVehicle(), mc.player.getVehicle() == null ? 0 : mc.player.getVehicle().getPassengers().size());
			mc.options.keyUp.setDown(true);
		});
		then(30, mc -> shot(mc, "fun-bumper-1"));
		then(10, mc -> mc.options.keyLeft.setDown(true));
		then(25, mc -> mc.options.keyLeft.setDown(false));
		then(30, mc -> {
			shot(mc, "fun-bumper-2");
			log("bumper: at {}", mc.player.position());
			mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
		});
		then(20, mc -> shot(mc, "fun-bumper-3rd"));
		then(5, mc -> {
			mc.options.setCameraType(CameraType.FIRST_PERSON);
			mc.options.keyUp.setDown(false);
			mc.options.keyShift.setDown(true);
		});
		then(10, mc -> mc.options.keyShift.setDown(false));
		then(20, mc -> log("bumper: after riding {} at {}", mc.player.isPassenger(), mc.player.position()));
		// The Swings.
		then(5, mc -> tpHub(mc, "86.5 101 16.5 180 0"));
		then(60, mc -> talk(mc, 86.5, 101, 14.5));
		then(30, mc -> press(mc, "play"));
		then(20, mc -> log("swings: riding {}", mc.player.isPassenger()));
		for (int i = 0; i < 9; i++) {
			int n = i;
			then(100, mc -> {
				log("swings {}: riding {} at {}", n, mc.player.isPassenger(), mc.player.position());
				if (n == 4) {
					mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
				}
				if (n == 5) {
					mc.options.setCameraType(CameraType.FIRST_PERSON);
				}
				shot(mc, "fun-swings-" + n);
			});
		}
		then(250, mc -> log("swings: after riding {} at {}", mc.player.isPassenger(), mc.player.position()));
		// The Slingshot.
		then(5, mc -> tpHub(mc, "88.5 101 15.5 0 0"));
		then(60, mc -> talk(mc, 88.0, 101, 17.0));
		then(30, mc -> press(mc, "play"));
		then(40, mc -> shot(mc, "fun-sling-ready"));
		for (int i = 0; i < 8; i++) {
			int n = i;
			then(20, mc -> {
				log("sling {}: at {}", n, mc.player.position());
				if (n == 3) {
					mc.player.setXRot(60);
					shot(mc, "fun-sling-up");
				}
			});
		}
		then(200, mc -> log("sling: landed at {} on ground {}", mc.player.position(), mc.player.onGround()));
		// The Ruby Rocket.
		then(5, mc -> tpHub(mc, "54.5 101 -13.5 180 0"));
		then(60, mc -> talk(mc, 54.5, 101, -15.5));
		then(30, mc -> press(mc, "play"));
		then(10, mc -> log("coaster: riding {}", mc.player.isPassenger()));
		for (int i = 0; i < 24; i++) {
			int n = i;
			then(20, mc -> onServer(mc, server -> log("coaster {}: {} at {}", n, dev.rubymod.game.hub.Coaster.debug(), me(server).position())));
			if (i % 2 == 1) {
				then(1, mc -> shot(mc, "fun-coaster-" + n));
			}
		}
		then(5, mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_BACK));
		for (int i = 0; i < 6; i++) {
			int n = i;
			then(20, mc -> {
				onServer(mc, server -> log("coaster 3rd {}: {}", n, dev.rubymod.game.hub.Coaster.debug()));
				shot(mc, "fun-coaster-3rd-" + n);
			});
		}
		then(5, mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
		then(400, mc -> onServer(mc, server -> log("coaster: after {} riding {} at {}", dev.rubymod.game.hub.Coaster.debug(), me(server).isPassenger(), me(server).position())));
		String[][] views = {
			{"funpark", "40 150 -60", "86 100 10"},
			{"funpark-2", "140 140 70", "86 100 10"},
			{"bumper", "110 115 -24", "110 101 0"},
			{"swings", "70 112 -12", "84 105 2"},
			{"tophat", "70 120 -50", "98 120 -20"},
			{"helix", "10 110 -10", "33 100 6"},
			{"dive", "40 90 60", "62 90 40"},
			{"stage", "110 112 50", "110 102 22"},
		};
		then(5, mc -> command(mc, "gamemode creative @p"));
		for (String[] v : views) {
			then(20, mc -> {
				mc.player.getAbilities().flying = true;
				tpHub(mc, v[1] + " facing " + v[2]);
			});
			then(120, mc -> shot(mc, "fun-view-" + v[0]));
		}
	}

	/** The rebuilt rides: the Haunted Mansion, the Speedway with computer karts, the water park, the Sky Zip, the new coaster. */
	private static void parkBigScript() {
		then(0, mc -> {
			command(mc, "time set noon");
			command(mc, "gamemode adventure @a");
		});
		then(40, mc -> command(mc, "execute as @p run hub"));
		// Items go back: a putter at golf, then off to the plaza.
		then(160, mc -> tpHub(mc, "-43.5 101 56.0 180 0"));
		then(30, mc -> talk(mc, -43.5, 101, 57.5));
		then(20, mc -> press(mc, "play"));
		then(20, mc -> log("items: putters at golf {}", mc.player.getInventory().countItem(net.minecraft.world.item.Items.STICK)));
		then(5, mc -> tpHub(mc, "0.5 101 8.5 180 0"));
		then(40, mc -> log("items: putters on the plaza {}", mc.player.getInventory().countItem(net.minecraft.world.item.Items.STICK)));
		// The coaster, all the way round (photos at the loop and in the tunnel).
		then(5, mc -> tpHub(mc, "46.5 101 0.0 0 0"));
		then(30, mc -> talk(mc, 46.5, 101, 2.5));
		then(20, mc -> press(mc, "play"));
		for (int i = 0; i < 12; i++) {
			int n = i;
			then(40, mc -> log("coaster {}: riding {} at {}", n, mc.player.isPassenger(), mc.player.position()));
			if (i == 5 || i == 7 || i == 9) {
				then(1, mc -> shot(mc, "big-coaster-" + n));
			}
		}
		then(200, mc -> log("coaster: after riding {} at {}", mc.player.isPassenger(), mc.player.blockPosition()));
		// The Haunted Mansion.
		then(5, mc -> tpHub(mc, "29.5 101 36.0 0 0"));
		then(30, mc -> talk(mc, 30.5, 101, 37.5));
		then(20, mc -> press(mc, "play"));
		for (int i = 0; i < 16; i++) {
			int n = i;
			then(90, mc -> {
				log("mansion {}: riding {} at {}", n, mc.player.isPassenger(), mc.player.position());
				shot(mc, "big-mansion-" + n);
			});
		}
		then(200, mc -> log("mansion: after riding {} at {}", mc.player.isPassenger(), mc.player.blockPosition()));
		// Splash Tower: up with Lulu, down the Twister; the Free Fall; the lazy river.
		then(5, mc -> tpHub(mc, "44.5 101 -35.5 180 0"));
		then(30, mc -> talk(mc, 44.5, 101, -37.5));
		then(20, mc -> press(mc, "top"));
		then(20, mc -> {
			log("water: at the top {}", mc.player.blockPosition());
			tpHub(mc, "48.5 127 -43.5");
		});
		then(40, mc -> log("twister: riding {}", mc.player.isPassenger()));
		then(40, mc -> shot(mc, "big-twister"));
		then(160, mc -> log("twister: after riding {} at {}", mc.player.isPassenger(), mc.player.blockPosition()));
		then(5, mc -> tpHub(mc, "40.5 127 -43.5"));
		then(40, mc -> log("freefall: riding {}", mc.player.isPassenger()));
		then(20, mc -> shot(mc, "big-freefall"));
		then(120, mc -> log("freefall: after riding {} at {}", mc.player.isPassenger(), mc.player.blockPosition()));
		then(5, mc -> tpHub(mc, "44.5 127 -39.5"));
		then(90, mc -> log("raft: riding {}", mc.player.isPassenger()));
		then(60, mc -> shot(mc, "big-raft"));
		then(200, mc -> log("raft: after riding {} at {}", mc.player.isPassenger(), mc.player.blockPosition()));
		then(5, mc -> tpHub(mc, "44.5 101 -35.5 180 0"));
		then(30, mc -> talk(mc, 44.5, 101, -37.5));
		then(20, mc -> press(mc, "river"));
		then(140, mc -> {
			log("river: riding {} at {}", mc.player.isPassenger(), mc.player.position());
			shot(mc, "big-river");
		});
		then(5, mc -> command(mc, "ride @p dismount"));
		// The Sky Zip.
		then(10, mc -> tpHub(mc, "16.5 101 13.5 0 0"));
		then(30, mc -> talk(mc, 16.5, 101, 15.5));
		then(20, mc -> press(mc, "play"));
		for (int i = 0; i < 6; i++) {
			int n = i;
			then(120, mc -> {
				log("skyzip {}: riding {} at {}", n, mc.player.isPassenger(), mc.player.position());
				if (n == 2) {
					shot(mc, "big-skyzip");
				}
			});
		}
		then(200, mc -> log("skyzip: after riding {} at {}", mc.player.isPassenger(), mc.player.blockPosition()));
		// The Speedway, with computer karts.
		then(10, mc -> tpHub(mc, "-98.5 101 18.5 0 0"));
		then(40, mc -> talk(mc, -98.5, 101, 20.5));
		then(20, mc -> press(mc, "bots"));
		then(440, mc -> onServer(mc, server -> log("karts at GO: {}", dev.rubymod.game.hub.Speedway.debug(server.getLevel(dev.rubymod.game.Hub.HUB)))));
		for (int i = 0; i < 8; i++) {
			int n = i;
			then(60, mc -> onServer(mc, server -> log("karts {}: {}", n, dev.rubymod.game.hub.Speedway.debug(server.getLevel(dev.rubymod.game.Hub.HUB)))));
			if (i == 3) {
				then(1, mc -> shot(mc, "big-karts"));
			}
		}
		then(5, mc -> command(mc, "ride @p dismount"));
		// Photos of the new builds.
		String[][] views = {
			{"mansion", "24 116 22", "44 104 40"},
			{"speedway", "-62 126 -24", "-96 101 6"},
			{"water", "70 124 -16", "44 108 -44"},
			{"coaster", "-24 118 -54", "-12 104 -30"},
			{"bigwheel", "62 110 14", "62 110 -8"},
			{"shelf", "11.5 103 9", "11.5 102 13"},
		};
		then(5, mc -> command(mc, "gamemode creative @p"));
		for (String[] v : views) {
			then(20, mc -> {
				mc.player.getAbilities().flying = true;
				tpHub(mc, v[1] + " facing " + v[2]);
			});
			then(70, mc -> shot(mc, "big-view-" + v[0]));
		}
	}

	/** The park by day and by night, for judging how it looks. */
	private static void parkPrettyScript() {
		String[][] views = {
			{"sky", "40 150 140", "10 100 0"},
			{"midway", "47 104 2.5", "66 102 2.5"},
			{"thrill", "70 112 22", "86 102 44"},
			{"speedway", "-70 110 -10", "-88 101 6"},
			{"spooky", "28 108 30", "44 102 40"},
			{"plaza", "-14 108 18", "4 102 -4"},
			{"islets", "50 98 10", "36 92 24"},
			{"landing", "44.5 102.6 5.5", "52 102 2"},
		};
		then(0, mc -> {
			command(mc, "time set noon");
			command(mc, "gamerule doDaylightCycle false");
		});
		then(40, mc -> command(mc, "execute as @p run hub"));
		then(160, mc -> command(mc, "gamemode creative @p"));
		for (String when : new String[] {"day", "night"}) {
			then(10, mc -> command(mc, when.equals("day") ? "time set noon" : "time set midnight"));
			for (String[] v : views) {
				then(20, mc -> {
					mc.player.getAbilities().flying = true;
					tpHub(mc, v[1] + " facing " + v[2]);
				});
				then(90, mc -> shot(mc, when + "-" + v[0]));
			}
		}
	}

	/** The newer park things: the Park Map, the Ghost Train, the flume, swan boats, Coach Kit; and photos of them. */
	private static void parkNewScript() {
		then(0, mc -> {
			command(mc, "time set noon");
			command(mc, "gamemode adventure @a");
		});
		then(40, mc -> command(mc, "execute as @p run hub"));
		// The Park Map in the hotbar: right-click it.
		then(160, mc -> {
			int slot = slotOf(mc, net.minecraft.world.item.Items.PAPER);
			log("map: slot {} name {}", slot, slot < 0 ? "-" : mc.player.getInventory().getItem(slot).getHoverName().getString());
			if (slot >= 0) {
				mc.player.getInventory().setSelectedSlot(slot);
			}
		});
		then(5, mc -> mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND));
		then(20, mc -> {
			log("map: screen {}", mc.gui.screen() == null ? "none" : mc.gui.screen().getClass().getSimpleName());
			if (mc.gui.screen() instanceof TravelScreen t) {
				log("map: places {}", t.ids());
				t.pick(t.ids().indexOf("spooky"));
			}
		});
		then(120, mc -> log("map: landed at {}", mc.player.blockPosition()));
		then(5, mc -> shot(mc, "new-spooky-arrive"));
		// The Ghost Train, all the way through.
		then(5, mc -> talk(mc, 33.5, 101, 41.5));
		then(20, mc -> press(mc, "play"));
		then(10, mc -> log("ghost: riding {}", mc.player.isPassenger()));
		then(140, mc -> {
			log("ghost: at {}", mc.player.position());
			shot(mc, "new-ghost-1");
		});
		then(60, mc -> shot(mc, "new-ghost-2"));
		then(90, mc -> shot(mc, "new-ghost-3"));
		then(90, mc -> shot(mc, "new-ghost-4"));
		then(300, mc -> log("ghost: after riding {} at {}", mc.player.isPassenger(), mc.player.blockPosition()));
		// The flume.
		then(5, mc -> command(mc, "execute in rubymod:hub run tp @p -4.5 101 -57.5 90 0"));
		then(30, mc -> talk(mc, -3.5, 101, -56.5));
		then(20, mc -> press(mc, "play"));
		then(10, mc -> log("flume: riding {}", mc.player.isPassenger()));
		then(200, mc -> {
			log("flume: at {}", mc.player.position());
			shot(mc, "new-flume-top");
		});
		then(220, mc -> shot(mc, "new-flume-drop"));
		then(400, mc -> log("flume: after riding {} at {}", mc.player.isPassenger(), mc.player.blockPosition()));
		// A swan boat.
		then(5, mc -> command(mc, "execute in rubymod:hub run tp @p -7.5 101 48.5 90 20"));
		then(40, mc -> {
			var boats = mc.level.getEntitiesOfClass(net.minecraft.world.entity.vehicle.boat.AbstractBoat.class, mc.player.getBoundingBox().inflate(8));
			log("swans: boats near {}", boats.size());
			if (!boats.isEmpty()) {
				var b = boats.get(0);
				lookAt(mc, b.position());
				mc.gameMode.interact(mc.player, b, new net.minecraft.world.phys.EntityHitResult(b), InteractionHand.MAIN_HAND);
			}
		});
		then(10, mc -> {
			log("swans: riding {}", mc.player.isPassenger());
			mc.options.keyUp.setDown(true);
		});
		then(30, mc -> {
			mc.options.keyUp.setDown(false);
			log("swans: paddled to {}", mc.player.position());
			shot(mc, "new-swan");
		});
		then(5, mc -> command(mc, "ride @p dismount"));
		// Coach Kit (on our own: not enough players, which is fine).
		then(5, mc -> command(mc, "execute in rubymod:hub run tp @p -3.5 101 9.5 0 0"));
		then(30, mc -> talk(mc, -3.5, 101, 11.5));
		then(20, mc -> press(mc, "TAG"));
		then(20, mc -> shot(mc, "new-kit"));
		then(420, mc -> log("kit: done waiting"));
		// Photos.
		String[][] views = {
			{"plaza-arrows", "0.5 108 14", "0.5 101 0"},
			{"plaza-lights", "0 109 -2", "0 103 14"},
			{"spooky", "24 116 52", "44 102 40"},
			{"spooky-house", "30 105 46", "42 103 42"},
			{"flume", "-14 116 -50", "6 104 -63"},
			{"flume-drop", "4 106 -48", "6 104 -55"},
			{"swans", "-12 106 44", "-2 101 52"},
		};
		then(5, mc -> command(mc, "gamemode creative @p"));
		for (String[] v : views) {
			then(20, mc -> {
				mc.player.getAbilities().flying = true;
				command(mc, "execute in rubymod:hub run tp @p " + v[1] + " facing " + v[2]);
			});
			then(60, mc -> shot(mc, "new-view-" + v[0]));
		}
	}

	/** Every park host, clicked and played, the way a player would. */
	private static void parkHostsScript() {
		then(0, mc -> {
			command(mc, "time set noon");
			command(mc, "gamemode adventure @a");
		});
		then(40, mc -> command(mc, "execute as @p run hub"));
		// Tilly: toys.
		then(160, mc -> command(mc, "execute in rubymod:hub run tp @p 4.5 101 9.0 0 0"));
		then(40, mc -> talk(mc, 4.5, 101, 11.5));
		then(30, mc -> press(mc, "play"));
		then(10, mc -> log("toys: chicken {} snowballs {}", mc.player.getInventory().countItem(net.minecraft.world.item.Items.CHICKEN),
				mc.player.getInventory().countItem(net.minecraft.world.item.Items.SNOWBALL)));
		// Rita: the coaster, all the way round.
		then(5, mc -> command(mc, "execute in rubymod:hub run tp @p 46.5 101 0.0 0 0"));
		then(30, mc -> talk(mc, 46.5, 101, 2.5));
		then(10, mc -> shot(mc, "host-card"));
		then(5, mc -> press(mc, "play"));
		then(10, mc -> log("coaster: riding {}", mc.player.isPassenger()));
		then(140, mc -> {
			log("coaster: lift at {}", mc.player.position());
			shot(mc, "host-coaster-lift");
		});
		then(160, mc -> {
			log("coaster: running at {}", mc.player.position());
			shot(mc, "host-coaster-drop");
		});
		then(120, mc -> shot(mc, "host-coaster-loop"));
		then(400, mc -> log("coaster: after the ride riding {} at {}", mc.player.isPassenger(), mc.player.blockPosition()));
		// Wally: the Big Wheel.
		then(5, mc -> command(mc, "execute in rubymod:hub run tp @p 59.5 101 -1.5 180 0"));
		then(20, mc -> talk(mc, 59.5, 101, -3.5));
		then(10, mc -> press(mc, "play"));
		then(200, mc -> log("wheel: riding {} at {}", mc.player.isPassenger(), mc.player.position()));
		then(240, mc -> {
			log("wheel: later at {}", mc.player.position());
			shot(mc, "host-wheel");
		});
		then(5, mc -> command(mc, "ride @p dismount"));
		then(10, mc -> log("wheel: got off at {}", mc.player.blockPosition()));
		// Cora: the carousel.
		then(5, mc -> command(mc, "execute in rubymod:hub run tp @p 56.0 101 9.5 270 0"));
		then(20, mc -> talk(mc, 57.5, 101, 9.5));
		then(10, mc -> press(mc, "play"));
		then(60, mc -> {
			log("carousel: riding {} at {}", mc.player.isPassenger(), mc.player.position());
			shot(mc, "host-carousel");
		});
		then(5, mc -> command(mc, "ride @p dismount"));
		// Buzz: bumper cars, driven with W.
		then(10, mc -> command(mc, "execute in rubymod:hub run tp @p 49.5 101 5.0 0 0"));
		then(20, mc -> talk(mc, 49.5, 101, 6.5));
		then(10, mc -> press(mc, "play"));
		then(10, mc -> {
			log("bumper: riding {} at {}", mc.player.isPassenger(), mc.player.position());
			mc.options.keyUp.setDown(true);
		});
		then(30, mc -> {
			mc.options.keyUp.setDown(false);
			log("bumper: drove to {}", mc.player.position());
			shot(mc, "host-bumper");
		});
		then(5, mc -> command(mc, "ride @p dismount"));
		// Dot: the duck shoot.
		then(10, mc -> command(mc, "execute in rubymod:hub run tp @p 53.0 101 -1.5 135 0"));
		then(20, mc -> talk(mc, 54.5, 101, -2.5));
		then(10, mc -> press(mc, "play"));
		then(10, mc -> command(mc, "execute in rubymod:hub run tp @p 49.5 101 -2.5 180 0"));
		then(10, mc -> log("ducks: snowballs {} at {}", mc.player.getInventory().countItem(net.minecraft.world.item.Items.SNOWBALL), mc.player.blockPosition()));
		for (int k = 0; k < 6; k++) {
			then(8, mc -> {
				var ducks = mc.level.getEntitiesOfClass(net.minecraft.world.entity.Display.ItemDisplay.class,
						new net.minecraft.world.phys.AABB(44, 101, -11, 54, 106, -6), d -> d.getXRot() < 10);
				int slot = slotOf(mc, net.minecraft.world.item.Items.SNOWBALL);
				log("ducks: {} up, snowball slot {}, pos {}", ducks.size(), slot, ducks.isEmpty() ? "-" : ducks.get(0).position());
				if (!ducks.isEmpty() && slot >= 0) {
					mc.player.getInventory().setSelectedSlot(slot);
					var d = ducks.get(0);
					lookAt(mc, d.position().add(0, 0.6, 0));
				}
			});
			then(2, mc -> mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND));
		}
		then(20, mc -> shot(mc, "host-ducks"));
		// Gus: mini golf, putting with the power bar.
		then(10, mc -> command(mc, "execute in rubymod:hub run tp @p -43.5 101 56.0 180 0"));
		then(20, mc -> talk(mc, -43.5, 101, 57.5));
		then(10, mc -> press(mc, "play"));
		then(20, mc -> {
			log("golf: at {} holding {}", mc.player.blockPosition(), mc.player.getMainHandItem().getHoverName().getString());
			mc.player.setYRot(-90);
			mc.player.setXRot(30);
			mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);
		});
		then(14, mc -> {
			shot(mc, "host-golf-power");
			mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);
		});
		then(60, mc -> {
			var balls = mc.level.getEntitiesOfClass(net.minecraft.world.entity.Interaction.class, mc.player.getBoundingBox().inflate(25));
			log("golf: ball at {}", balls.isEmpty() ? "none" : balls.get(0).position());
			shot(mc, "host-golf");
		});
		// Lulu: up the tower, down the slide.
		then(10, mc -> command(mc, "execute in rubymod:hub run tp @p 45.5 101 -38.0 180 0"));
		then(20, mc -> talk(mc, 45.5, 101, -39.5));
		then(10, mc -> press(mc, "play"));
		then(20, mc -> log("tower: at {}", mc.player.blockPosition()));
		then(5, mc -> command(mc, "execute in rubymod:hub run tp @p 48.5 117 -43.5"));
		then(30, mc -> {
			log("slide: riding {}", mc.player.isPassenger());
			shot(mc, "host-slide");
		});
		then(160, mc -> log("slide: ended at {}", mc.player.blockPosition()));
		// Finn: a rod.
		then(10, mc -> command(mc, "execute in rubymod:hub run tp @p -3.5 101 46.0 180 0"));
		then(20, mc -> talk(mc, -3.5, 101, 44.5));
		then(10, mc -> press(mc, "play"));
		then(10, mc -> log("fishing: holding {}", mc.player.getMainHandItem().getHoverName().getString()));
		// DJ Remy: pick a song.
		then(10, mc -> command(mc, "execute in rubymod:hub run tp @p -45.5 102 -39.0 180 -10"));
		then(20, mc -> talk(mc, -45.5, 102, -41.5));
		then(10, mc -> press(mc, "3"));
		then(10, mc -> onServer(mc, server -> log("dj: stage busy {}", dev.rubymod.game.hub.HubGames.stageBusy())));
		then(5, mc -> command(mc, "execute in rubymod:hub run tp @p -45.5 101 -28.0 180 -15"));
		then(60, mc -> shot(mc, "host-stage"));
		// Pip: parkour.
		then(10, mc -> command(mc, "execute in rubymod:hub run tp @p -20.5 103 -33.0 180 0"));
		then(20, mc -> talk(mc, -20.5, 103, -34.5));
		then(10, mc -> press(mc, "play"));
		then(10, mc -> log("parkour: at {}", mc.player.blockPosition()));
	}

	/** The hub park, played as a player would: clicks, throws and punches from the client. */
	private static void parkRealScript() {
		then(0, mc -> {
			command(mc, "time set noon");
			command(mc, "gamemode adventure @a");
		});
		then(40, mc -> command(mc, "execute as @p run hub"));
		then(140, mc -> command(mc, "execute as @p at @s run tp @s 3.5 101 8.5 0 0"));
		then(20, mc -> clickBlock(mc, new net.minecraft.core.BlockPos(3, 101, 10)));
		then(20, mc -> log("toy chest: chicken {} confetti {} ball {}", mc.player.getInventory().countItem(net.minecraft.world.item.Items.CHICKEN),
				mc.player.getInventory().countItem(net.minecraft.world.item.Items.FIREWORK_STAR), mc.player.getInventory().countItem(net.minecraft.world.item.Items.SLIME_BALL)));
		then(5, mc -> {
			int slot = slotOf(mc, net.minecraft.world.item.Items.SLIME_BALL);
			log("ball slot {}", slot);
			if (slot >= 0) {
				mc.player.getInventory().setSelectedSlot(slot);
			}
		});
		then(5, mc -> mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND));
		then(10, mc -> log("bouncy ball displays near: {}", mc.level.getEntitiesOfClass(net.minecraft.world.entity.Display.BlockDisplay.class,
				mc.player.getBoundingBox().inflate(12)).size()));
		then(5, mc -> command(mc, "execute as @p at @s run tp @s 11.5 101 4.5 90 0"));
		then(10, mc -> clickBlock(mc, new net.minecraft.core.BlockPos(13, 101, 4)));
		then(10, mc -> log("bench: passenger {}", mc.player.isPassenger()));
		then(5, mc -> command(mc, "ride @p dismount"));
		then(5, mc -> command(mc, "execute as @p at @s run tp @s -6.5 101 -2.5 180 0"));
		then(10, mc -> clickBlock(mc, new net.minecraft.core.BlockPos(-6, 102, -4)));
		then(20, mc -> shot(mc, "real-fireworks"));
		then(5, mc -> command(mc, "execute as @p at @s run tp @s 52.5 101 -1.5 180 0"));
		then(20, mc -> log("gallery: snowballs {}", mc.player.getInventory().countItem(net.minecraft.world.item.Items.SNOWBALL)));
		then(5, mc -> command(mc, "execute as @p at @s run tp @s 52.5 101 -3.5 180 0"));
		for (int shot = 0; shot < 3; shot++) {
			then(10, mc -> {
				net.minecraft.core.BlockPos target = null;
				for (int x = 46; x <= 58 && target == null; x++) {
					for (int y = 101; y <= 105; y++) {
						if (mc.level.getBlockState(new net.minecraft.core.BlockPos(x, y, -12)).is(net.minecraft.world.level.block.Blocks.TARGET)) {
							target = new net.minecraft.core.BlockPos(x, y, -12);
							break;
						}
					}
				}
				log("aiming at target {}", target);
				int slot = slotOf(mc, net.minecraft.world.item.Items.SNOWBALL);
				if (target != null && slot >= 0) {
					mc.player.getInventory().setSelectedSlot(slot);
					lookAt(mc, net.minecraft.world.phys.Vec3.atCenterOf(target).add(0, 0.6, 0.5));
				}
			});
			then(3, mc -> mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND));
			then(25, mc -> log("after a throw: snowballs left {}", mc.player.getInventory().countItem(net.minecraft.world.item.Items.SNOWBALL)));
		}
		then(5, mc -> shot(mc, "real-gallery"));
		then(5, mc -> command(mc, "execute as @p at @s run tp @s -53.5 101 36.5 90 30"));
		then(30, mc -> {
			var balls = mc.level.getEntitiesOfClass(net.minecraft.world.entity.Interaction.class, mc.player.getBoundingBox().inflate(4));
			log("golf: hitboxes near {}", balls.size());
		});
		then(5, mc -> command(mc, "execute as @p at @s run tp @s -54.0 101 36.5 270 30"));
		then(10, mc -> {
			var balls = mc.level.getEntitiesOfClass(net.minecraft.world.entity.Interaction.class, mc.player.getBoundingBox().inflate(4));
			if (!balls.isEmpty()) {
				var ball = balls.get(0);
				lookAt(mc, ball.position().add(0, 0.2, 0));
				mc.gameMode.attack(mc.player, ball);
				log("golf: punched the ball at {}", ball.position());
			}
		});
		then(40, mc -> {
			var balls = mc.level.getEntitiesOfClass(net.minecraft.world.entity.Interaction.class, mc.player.getBoundingBox().inflate(20));
			log("golf: ball now at {}", balls.isEmpty() ? "gone" : balls.get(0).position());
			shot(mc, "real-golf");
		});
		then(5, mc -> command(mc, "execute as @p at @s run tp @s -1.5 101 44.5 180 0"));
		then(10, mc -> clickBlock(mc, new net.minecraft.core.BlockPos(-2, 101, 45)));
		then(10, mc -> {
			int slot = slotOf(mc, net.minecraft.world.item.Items.FISHING_ROD);
			log("fishing: rod slot {}", slot);
			if (slot >= 0) {
				mc.player.getInventory().setSelectedSlot(slot);
			}
		});
		then(5, mc -> command(mc, "execute as @p at @s run tp @s -0.5 101 48.5 0 20"));
		then(10, mc -> mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND));
		then(40, mc -> log("fishing: hook {} in water {}", mc.player.fishing == null ? "none" : mc.player.fishing.position(),
				mc.player.fishing != null && mc.player.fishing.isInWater()));
		then(5, mc -> shot(mc, "real-fishing"));
		then(5, mc -> command(mc, "execute as @p at @s run tp @s -46.5 102 -38.5 180 10"));
		then(20, mc -> clickBlock(mc, new net.minecraft.core.BlockPos(-46, 102, -40)));
		then(10, mc -> onServer(mc, server -> log("jukebox: stage busy {}", dev.rubymod.game.hub.HubGames.stageBusy())));
		then(5, mc -> command(mc, "execute as @p at @s run tp @s 6.5 101 60.5 0 30"));
		then(20, mc -> {
			var seats = mc.level.getEntitiesOfClass(net.minecraft.world.entity.Interaction.class, mc.player.getBoundingBox().inflate(5));
			log("swing seats near {}", seats.size());
			if (!seats.isEmpty()) {
				lookAt(mc, seats.get(0).position());
				mc.gameMode.interact(mc.player, seats.get(0), new net.minecraft.world.phys.EntityHitResult(seats.get(0)), InteractionHand.MAIN_HAND);
			}
		});
		then(40, mc -> log("swing: passenger {}", mc.player.isPassenger()));
		then(30, mc -> shot(mc, "real-swing"));
		then(5, mc -> command(mc, "ride @p dismount"));
		// Island to island: the Fun Park's travel pad, then straight to the Pond.
		then(20, mc -> command(mc, "execute as @p at @s run tp @s 39.5 101 6.5 90 20"));
		then(10, mc -> command(mc, "execute as @p at @s run tp @s 42.5 101 6.5 90 20"));
		then(20, mc -> {
			log("travel: screen {}", mc.gui.screen() == null ? "none" : mc.gui.screen().getClass().getSimpleName());
			shot(mc, "real-travel");
		});
		then(5, mc -> {
			if (mc.gui.screen() instanceof TravelScreen t) {
				log("travel: places {}", t.ids());
				t.pick(t.ids().indexOf("pond"));
			}
		});
		then(15, mc -> shot(mc, "real-travel-flying"));
		then(100, mc -> log("travel: landed at {} riding {}", mc.player.blockPosition(), mc.player.isPassenger()));
		// The gallery island's new pad.
		then(5, mc -> command(mc, "execute as @p at @s run tp @s -41.5 100 -0.5 180 20"));
		then(10, mc -> command(mc, "execute as @p at @s run tp @s -40.5 99 -2.5 180 20"));
		then(20, mc -> {
			log("gallery pad: screen {}", mc.gui.screen() == null ? "none" : mc.gui.screen().getClass().getSimpleName());
			shot(mc, "real-gallerypad");
		});
		then(5, mc -> {
			if (mc.gui.screen() instanceof TravelScreen t) {
				t.pick(t.ids().indexOf("plaza"));
			}
		});
		then(100, mc -> log("gallery pad: landed at {}", mc.player.blockPosition()));
	}

	/** Levels and XP, armor sets (lent in the hub, and over real armor), the profile, the game picker, the simple tank and aircraft displays. */
	private static void progressScript() {
		then(0, mc -> {
			command(mc, "time set noon");
			command(mc, "gamemode survival @a");
		});
		then(40, mc -> command(mc, "execute as @p run hub"));
		then(60, mc -> onServer(mc, server -> {
			var me = me(server);
			String n = me.getName().getString();
			dev.rubymod.game.Stats.Record r = dev.rubymod.game.Stats.get(me);
			log("level at the start: {} xp {}", dev.rubymod.game.Stats.level(r.xp)[0], r.xp);
			dev.rubymod.game.Stats.won(me.getUUID(), n, "gungame");
			dev.rubymod.game.Stats.horde(me.getUUID(), n, 11, 40, 2);
			dev.rubymod.game.Stats.convoy(me.getUUID(), n, 5, true, 30, 2, 754);
			dev.rubymod.game.Stats.rift(me.getUUID(), n, 9, true);
			dev.rubymod.game.Stats.addXp(me.getUUID(), n, 2600);
			log("level now: {} xp {} unlocked {}", dev.rubymod.game.Stats.level(r.xp)[0], r.xp, r.unlocked);
		}));
		then(30, mc -> shot(mc, "progress-levelup"));
		then(5, mc -> mc.gui.setScreen(new ProfileScreen()));
		then(120, mc -> shot(mc, "progress-profile"));
		String[] sets = {"set_shadow", "set_hauler", "set_riftwalker", "set_legion", "set_frost", "set_breaker", "set_ranger", "set_recruit"};
		then(5, mc -> {
			mc.gui.setScreen(null);
			mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT);
			command(mc, "execute as @p at @s run tp @s ~ ~ ~ ~ 10");
		});
		for (String set : sets) {
			then(5, mc -> ClientPlayNetworking.send(new dev.rubymod.net.MorePayloads.CosmeticSelect(set)));
			then(25, mc -> shot(mc, "progress-" + set));
		}
		then(5, mc -> onServer(mc, server -> {
			var me = me(server);
			log("lent in the hub: {} {}", me.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST),
					me.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST).get(net.minecraft.core.component.DataComponents.EQUIPPABLE));
		}));
		// Real armor keeps its numbers and takes the set's look.
		then(5, mc -> {
			command(mc, "item replace entity @p armor.chest with minecraft:diamond_chestplate");
			command(mc, "item replace entity @p armor.head with minecraft:iron_helmet");
		});
		then(30, mc -> {
			shot(mc, "progress-real-armor");
			onServer(mc, server -> {
				var me = me(server);
				var chest = me.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST);
				log("real armor: {} asset {} armor value {}", chest, chest.get(net.minecraft.core.component.DataComponents.EQUIPPABLE).assetId(), me.getArmorValue());
			});
		});
		then(5, mc -> ClientPlayNetworking.send(new dev.rubymod.net.MorePayloads.CosmeticSelect("none:ARMOR")));
		then(30, mc -> {
			shot(mc, "progress-no-set");
			onServer(mc, server -> {
				var me = me(server);
				var chest = me.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST);
				log("set off: {} asset {} legs '{}' inventory {}", chest, chest.get(net.minecraft.core.component.DataComponents.EQUIPPABLE).assetId(),
						me.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.LEGS), me.getInventory().getContainerSize());
			});
		});
		then(5, mc -> {
			mc.options.setCameraType(CameraType.FIRST_PERSON);
			mc.gui.setScreen(new ModeScreen());
		});
		then(30, mc -> shot(mc, "progress-picker"));
		// The convoy on Hard, with the gold truck.
		then(5, mc -> {
			mc.gui.setScreen(null);
			ClientPlayNetworking.send(new dev.rubymod.net.MorePayloads.CosmeticSelect("paint_gold"));
		});
		then(10, mc -> ClientPlayNetworking.send(new dev.rubymod.net.MorePayloads.ModeSelect("convoy:hard")));
		for (int i = 0; i < 12; i++) {
			then(40, mc -> onServer(mc, server -> log("convoy: {} | {}", dev.rubymod.game.convoy.Convoy.status(), dev.rubymod.game.convoy.Convoy.debugState())));
		}
		then(5, mc -> {
			mc.gui.setScreen(null);
			mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
		});
		then(30, mc -> shot(mc, "progress-gold-truck"));
		then(5, mc -> {
			mc.options.setCameraType(CameraType.FIRST_PERSON);
			command(mc, "execute as @p run hub");
		});
		// The simple displays, out in the open.
		then(40, mc -> command(mc, "execute as @p run play rubywars"));
		then(60, mc -> {
			command(mc, "gamemode creative @a");
			command(mc, "execute as @p at @s run tp @s ~ 200 ~");
			command(mc, "execute at @p run fill ~-6 198 ~-6 ~6 198 ~90 minecraft:stone");
		});
		then(20, mc -> command(mc, "execute at @p run summon rubymod:tank ~ ~ ~8 {Rotation:[0f,0f]}"));
		then(10, mc -> command(mc, "ride @p mount @e[type=rubymod:tank,limit=1,sort=nearest]"));
		then(40, mc -> shot(mc, "progress-tank-hud"));
		then(5, mc -> command(mc, "ride @p dismount"));
		then(5, mc -> command(mc, "kill @e[type=rubymod:tank]"));
		then(5, mc -> command(mc, "execute at @p run summon rubymod:fighter_jet ~ ~ ~6 {Rotation:[0f,0f]}"));
		then(10, mc -> command(mc, "ride @p mount @e[type=rubymod:fighter_jet,limit=1,sort=nearest]"));
		then(40, mc -> shot(mc, "progress-jet-hud"));
		then(5, mc -> command(mc, "ride @p dismount"));
	}

	private static final String[] GUNS = {"service_pistol", "arr_rifle", "combat_shotgun", "longshot_sniper", "ruby_blaster", "rocket_launcher"};

	private static void gunsScript() {
		then(5, mc -> {
			for (String gun : GUNS) {
				command(mc, "give @a rubymod:" + gun);
			}
		});
		for (int i = 0; i < GUNS.length; i++) {
			int slot = i;
			String name = GUNS[i];
			then(15, mc -> mc.player.getInventory().setSelectedSlot(slot));
			then(15, mc -> shot(mc, "gun-" + name + "-hold"));
			then(2, mc -> aim(mc, true));
			then(18, mc -> shot(mc, "gun-" + name + "-aim"));
			then(2, mc -> aim(mc, false));
			then(2, mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT));
			then(12, mc -> shot(mc, "gun-" + name + "-third"));
			then(2, mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
		}
		// Fire the rifle: the trigger is left-click (a Fire packet).
		then(5, mc -> {
			mc.player.getInventory().setSelectedSlot(1);
			command(mc, "gamemode survival @a");
			command(mc, "give @a rubymod:heavy_ammo 64");
		});
		then(10, mc -> ClientPlayNetworking.send(new Payloads.Fire()));
		then(2, mc -> shot(mc, "gun-rifle-firing"));
		then(10, mc -> log("rifle ammo after one shot: {}", mc.player.getMainHandItem().get(ModComponents.AMMO)));
		then(2, mc -> command(mc, "gamemode creative @a"));
	}

	/** First-person gun poses for tuning: hip, aimed, mid-reload (mag out, mag in), firing, sprinting; then the hotbar. */
	private static void viewScript() {
		String[] guns = {"arr_rifle", "service_pistol", "combat_shotgun", "longshot_sniper", "ruby_blaster", "rocket_launcher", "skyhammer", "lancer"};
		then(5, mc -> {
			for (String gun : guns) {
				command(mc, "give @a rubymod:" + gun);
			}
			command(mc, "execute as @p at @s run tp @s ~ ~ ~ 0 0");
		});
		for (int i = 0; i < guns.length; i++) {
			int slot = i;
			String name = guns[i];
			then(12, mc -> mc.player.getInventory().setSelectedSlot(slot));
			then(14, mc -> shot(mc, "view-" + name + "-hip"));
			if (!name.equals("longshot_sniper")) {
				then(2, mc -> aim(mc, true));
				then(14, mc -> shot(mc, "view-" + name + "-aim"));
				then(2, mc -> aim(mc, false));
			}
			then(8, mc -> {
				ClientState.reloadTicks = 40;
				ClientState.reloadStartedAt = System.currentTimeMillis() - 500;
			});
			then(1, mc -> shot(mc, "view-" + name + "-reload1"));
			then(1, mc -> ClientState.reloadStartedAt = System.currentTimeMillis() - 1300);
			then(1, mc -> shot(mc, "view-" + name + "-reload2"));
			then(1, mc -> ClientState.reloadTicks = 0);
			then(6, mc -> dev.rubymod.client.gun.GunView.onShot());
			then(1, mc -> shot(mc, "view-" + name + "-fire"));
			then(6, mc -> dev.rubymod.client.gun.GunView.debugSprint = true);
			then(12, mc -> shot(mc, "view-" + name + "-sprint"));
			then(1, mc -> dev.rubymod.client.gun.GunView.debugSprint = false);
		}
		then(5, mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT));
		then(14, mc -> shot(mc, "view-third"));
		then(2, mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
		then(2, mc -> {
			for (String item : new String[] {"tank", "jeep", "fighter_jet", "attack_jet", "bomber", "attack_heli", "heavy_aa_gun", "railgun",
					"frag_grenade", "c4", "rocket", "light_ammo", "heavy_ammo", "ruby", "rangefinder", "breaching_charge", "architect_wand",
					"ruby_drill", "combustion_generator", "vault", "red_dot_sight", "suppressor"}) {
				command(mc, "give @a rubymod:" + item);
			}
		});
		then(4, mc -> command(mc, "gamemode survival @a"));
		then(10, mc -> mc.gui.setScreen(new net.minecraft.client.gui.screens.inventory.InventoryScreen(mc.player)));
		then(12, mc -> shot(mc, "view-inventory"));
		then(2, mc -> {
			mc.gui.setScreen(null);
			command(mc, "gamemode creative @a");
		});
	}

	/** Squads, map, markers, look-at, guards, raiders, research, paint, blueprint ghost. */
	private static void featuresScript() {
		then(3, mc -> log("map chunks known at start: {}", dev.rubymod.client.map.MapCache.size()));
		then(5, mc -> {
			command(mc, "rubywars reset confirm");
			command(mc, "rubywars start");
			command(mc, "execute as @p at @s run tp @s ~ ~ ~ 0 10");
			command(mc, "waypoint add Rally Point");
		});
		then(10, mc -> {
			IntegratedServer server = mc.getSingleplayerServer();
			server.execute(() -> {
				var player = server.getPlayerList().getPlayers().get(0);
				var level = player.level();
				net.minecraft.core.BlockPos base = player.blockPosition();
				// A guard, a squad of raiders, a generator to look at, a painted tank.
				var guard = dev.rubymod.entity.SoldierEntity.guard(level, player, base.offset(-3, 0, 6), dev.rubymod.entity.SoldierEntity.RIFLEMAN);
				level.addFreshEntity(guard);
				var at = dev.rubymod.entity.SoldierEntity.guard(level, player, base.offset(3, 0, 6), dev.rubymod.entity.SoldierEntity.AT_GUNNER);
				level.addFreshEntity(at);
				for (int i = 0; i < 3; i++) {
					var r = dev.rubymod.entity.SoldierEntity.raider(level, base.offset(-4 + i * 4, 0, 22), base, i == 2 ? 1 : 0, -1);
					r.setNoAi(true);
					level.addFreshEntity(r);
				}
				level.setBlockAndUpdate(base.offset(0, 0, 3), dev.rubymod.registry.ModBlocks.COMBUSTION_GENERATOR.defaultBlockState());
				level.setBlockAndUpdate(base.offset(3, 0, 9), dev.rubymod.registry.ModBlocks.FLAK_CANNON.defaultBlockState());
				level.setBlockAndUpdate(base.offset(-3, 0, 9), dev.rubymod.registry.ModBlocks.SAM_SITE.defaultBlockState());
				level.setBlockAndUpdate(base.offset(0, 0, 10), dev.rubymod.registry.ModBlocks.SENTRY_TURRET.defaultBlockState());
				if (level.getBlockEntity(base.offset(0, 0, 3)) instanceof dev.rubymod.industry.MachineBlockEntity m) {
					m.setOwner(player.getUUID());
				}
				var tank = dev.rubymod.registry.ModEntities.TANK.create(level, net.minecraft.world.entity.EntitySpawnReason.COMMAND);
				tank.snapTo(base.getX() + 10, base.getY(), base.getZ() + 14, 200, 0);
				tank.setPaint(1);
				level.addFreshEntity(tank);
				var jeep = dev.rubymod.registry.ModEntities.JEEP.create(level, net.minecraft.world.entity.EntitySpawnReason.COMMAND);
				jeep.snapTo(base.getX() - 10, base.getY(), base.getZ() + 14, 160, 0);
				jeep.setPaint(5);
				level.addFreshEntity(jeep);
				dev.rubymod.game.Research.addPoints(player.getUUID(), 6);
				dev.rubymod.game.Research.sync(player);
				// A blueprint of a little 3x3 tower.
				for (var p : net.minecraft.core.BlockPos.betweenClosed(base.offset(20, 0, 0), base.offset(22, 3, 2))) {
					level.setBlockAndUpdate(p, net.minecraft.world.level.block.Blocks.STONE_BRICKS.defaultBlockState());
				}
				var data = dev.rubymod.industry.Blueprints.capture(level, base.offset(20, 0, 0), base.offset(22, 3, 2));
				var paper = new net.minecraft.world.item.ItemStack(dev.rubymod.registry.ModItems.BLUEPRINT);
				paper.set(ModComponents.BLUEPRINT, data);
				player.getInventory().setItem(8, paper);
			});
		});
		then(30, mc -> {
			long now = System.currentTimeMillis();
			ClientState.KILLS.addFirst(new ClientState.Kill(new Payloads.KillFeed("Raven", mc.player.getName().getString(), "Longshot Sniper", true), now));
			ClientState.KILLS.addFirst(new ClientState.Kill(new Payloads.KillFeed(mc.player.getName().getString(), "Ghost", "AR-R Rifle", false), now));
			ClientState.KILLS.addFirst(new ClientState.Kill(new Payloads.KillFeed("Ghost", "Raven", "Sentry Turret", false), now));
		});
		then(10, mc -> shot(mc, "features-overview"));
		for (int i = 0; i < 3; i++) {
			then(40, mc -> log("fps {} (minimap {})", mc.getFps(), dev.rubymod.client.map.Minimap.enabled));
		}
		then(1, mc -> dev.rubymod.client.map.Minimap.enabled = false);
		for (int i = 0; i < 3; i++) {
			then(40, mc -> log("fps {} (minimap {})", mc.getFps(), dev.rubymod.client.map.Minimap.enabled));
		}
		then(1, mc -> dev.rubymod.client.map.Minimap.enabled = true);
		then(2, mc -> command(mc, "execute as @p at @s run tp @s ~ ~ ~ 0 21"));
		then(20, mc -> shot(mc, "features-look-machine"));
		then(2, mc -> command(mc, "execute as @p at @s run tp @s ~ ~ ~ 26.5 5"));
		then(20, mc -> shot(mc, "features-look-guard"));
		then(2, mc -> command(mc, "execute as @p at @s run tp @s ~ ~ ~ 0 15"));
		then(5, mc -> dev.rubymod.client.map.Pinger.ping(mc));
		then(30, mc -> shot(mc, "features-ping"));
		then(2, mc -> {
			mc.player.getInventory().setSelectedSlot(8);
			command(mc, "execute as @p at @s run tp @s ~ ~ ~ 0 50");
		});
		then(20, mc -> shot(mc, "features-blueprint-ghost"));
		then(2, mc -> {
			var manual = new ManualScreen();
			manual.showPage(2);
			mc.gui.setScreen(manual);
		});
		then(12, mc -> shot(mc, "features-manual"));
		then(2, mc -> mc.gui.setScreen(new SquadScreen()));
		then(12, mc -> shot(mc, "features-squad"));
		then(2, mc -> {
			mc.gui.setScreen(null);
			mc.player.connection.sendCommand("squad create Ruby Raiders");
		});
		then(40, mc -> mc.gui.setScreen(new SquadScreen()));
		then(12, mc -> shot(mc, "features-squad-member"));
		then(2, mc -> mc.gui.setScreen(new ResearchScreen()));
		then(12, mc -> shot(mc, "features-research"));
		then(2, mc -> mc.player.connection.sendCommand("waypoint at 40 -30 Forward Base"));
		then(30, mc -> log("waypoints: {}", ClientState.map.markers().stream().filter(m -> m.kind() == 0).map(m -> m.name() + "@" + m.x() + "," + m.z()).toList()));
		then(2, mc -> mc.gui.setScreen(new dev.rubymod.client.map.MapScreen()));
		then(12, mc -> shot(mc, "features-map"));
		then(2, mc -> mc.gui.setScreen(null));
		then(2, mc -> command(mc, "execute as @p at @s run tp @s ~ ~4 ~-6 0 25"));
		then(20, mc -> shot(mc, "features-paint"));
		then(2, mc -> {
			IntegratedServer server = mc.getSingleplayerServer();
			server.execute(() -> {
				var player = server.getPlayerList().getPlayers().get(0);
				var drone = dev.rubymod.entity.ReconDroneEntity.launch(player.level(), player);
				player.level().addFreshEntity(drone);
				var r = dev.rubymod.entity.SoldierEntity.raider(player.level(), player.blockPosition().offset(30, 0, -20), player.blockPosition(), 0, -1);
				r.setNoAi(true);
				player.level().addFreshEntity(r);
			});
		});
		then(120, mc -> {
			long spotted = ClientState.map == null ? -1 : ClientState.map.markers().stream().filter(m -> m.kind() == 7).count();
			log("recon drone: {} enemies spotted on the map", spotted);
			IntegratedServer server = mc.getSingleplayerServer();
			server.execute(() -> {
				var player = server.getPlayerList().getPlayers().get(0);
				for (var d : player.level().getEntitiesOfClass(dev.rubymod.entity.ReconDroneEntity.class, player.getBoundingBox().inflate(100))) {
					log("drone at {} (player at {})", d.blockPosition(), player.blockPosition());
				}
			});
			for (var e : mc.level.entitiesForRendering()) {
				if (e instanceof dev.rubymod.entity.ReconDroneEntity d) {
					var rel = d.position().subtract(mc.player.getEyePosition());
					mc.player.setYRot((float) Math.toDegrees(Math.atan2(-rel.x, rel.z)));
					mc.player.setXRot((float) -Math.toDegrees(Math.atan2(rel.y, Math.hypot(rel.x, rel.z))));
				}
			}
		});
		then(2, mc -> shot(mc, "features-drone"));
	}

	/** A real raid on a defended base: Heart, a sentry turret, two guards. Logs the fight every 10 seconds. */
	/** Building: the Armory's ready-made plans, a round tower from the wand, a cracked wall, a Constructor set to repair. */
	private static void buildingScript() {
		then(5, mc -> {
			command(mc, "rubywars reset confirm");
			command(mc, "rubywars start");
		});
		then(40, mc -> onServer(mc, server -> {
			var p = me(server);
			var level = server.overworld();
			var top = level.getHeightmapPos(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, p.blockPosition().offset(90, 0, 90));
			// The training world has no ground out here: make some.
			var heart = new net.minecraft.core.BlockPos(top.getX(), Math.max(level.getMinY() + 4, top.getY()), top.getZ());
			for (var q : net.minecraft.core.BlockPos.betweenClosed(heart.offset(-20, -1, -36), heart.offset(20, -1, 20))) {
				level.setBlockAndUpdate(q, net.minecraft.world.level.block.Blocks.SMOOTH_STONE.defaultBlockState());
			}
			for (var q : net.minecraft.core.BlockPos.betweenClosed(heart.offset(-20, 0, -36), heart.offset(20, 12, 20))) {
				level.setBlockAndUpdate(q, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
			}
			level.setBlockAndUpdate(heart, dev.rubymod.registry.ModBlocks.RUBY_HEART.defaultBlockState());
			dev.rubymod.game.Claims.onHeartPlaced(level, p, heart);
			heartAt = heart;
			p.teleportTo(level, heart.getX() + 0.5, heart.getY(), heart.getZ() - 14.5, java.util.Set.<net.minecraft.world.entity.Relative>of(), 0, 15, true);
			dev.rubymod.industry.Grid.deposit(p.getUUID(), 500_000L);
		}));
		then(100, mc -> onServer(mc, server -> dev.rubymod.game.Shop.open(me(server), dev.rubymod.game.Shop.pageIndex("Building"))));
		then(140, mc -> shot(mc, "build-armory"));
		then(5, mc -> mc.player.closeContainer());
		then(20, mc -> mc.gui.setScreen(null));
		// The wand's round tower.
		then(5, mc -> {
			command(mc, "give @p rubymod:architect_wand");
			command(mc, "item replace entity @p weapon.offhand with minecraft:stone_bricks 64");
		});
		then(10, mc -> onServer(mc, server -> {
			var p = me(server);
			for (int i = 0; i < 9; i++) {
				if (p.getInventory().getItem(i).is(dev.rubymod.registry.ModItems.ARCHITECT_WAND)) {
					p.getInventory().setSelectedSlot(i);
				}
			}
			var stack = p.getMainHandItem();
			stack.set(dev.rubymod.registry.ModComponents.WAND_MODE, dev.rubymod.item.BuildShapes.Mode.TOWER.ordinal());
			stack.set(dev.rubymod.registry.ModComponents.CORNER, heartAt.offset(-12, 0, -8));
		}));
		then(15, mc -> shot(mc, "build-wand-tower-preview"));
		then(2, mc -> onServer(mc, server -> {
			var p = me(server);
			var at = heartAt.offset(-6, 4, -2);
			var hit = new net.minecraft.world.phys.BlockHitResult(net.minecraft.world.phys.Vec3.atCenterOf(at), net.minecraft.core.Direction.UP, at, false);
			p.getMainHandItem().useOn(new net.minecraft.world.item.context.UseOnContext(p, net.minecraft.world.InteractionHand.MAIN_HAND, hit));
		}));
		then(20, mc -> shot(mc, "build-wand-tower"));
		// A Concrete Wall with two blasts in it: cracks, and the look panel.
		then(5, mc -> onServer(mc, server -> {
			var level = server.overworld();
			var wall = heartAt.offset(6, 0, -30);
			for (int i = 0; i < 3; i++) {
				level.setBlockAndUpdate(wall.offset(i, 0, 0), dev.rubymod.registry.ModBlocks.CONCRETE_WALL.defaultBlockState());
				level.setBlockAndUpdate(wall.offset(i, 1, 0), dev.rubymod.registry.ModBlocks.CONCRETE_WALL.defaultBlockState());
			}
			dev.rubymod.game.Explosions.filter(level, java.util.List.of(wall.offset(1, 0, 0)), 3.0F);
			dev.rubymod.game.Explosions.filter(level, java.util.List.of(wall.offset(1, 0, 0)), 3.0F);
			dev.rubymod.game.Explosions.filter(level, java.util.List.of(wall.offset(2, 1, 0)), 3.0F);
			me(server).teleportTo(level, wall.getX() + 1.5, wall.getY(), wall.getZ() - 2.5, java.util.Set.<net.minecraft.world.entity.Relative>of(), 0, 25, true);
		}));
		then(10, mc -> lookAt(mc, net.minecraft.world.phys.Vec3.atCenterOf(heartAt.offset(7, 0, -30))));
		then(40, mc -> {
			var look = ClientState.look;
			log("look panel (wall): {}", look == null ? "nothing" : look.lines());
			shot(mc, "build-wall-cracks");
		});
		// A Constructor with a copy of that wall: set to repair.
		then(5, mc -> onServer(mc, server -> {
			var level = server.overworld();
			var p = me(server);
			var wall = heartAt.offset(6, 0, -30);
			var con = heartAt.offset(2, 0, -12);
			level.setBlockAndUpdate(con, dev.rubymod.registry.ModBlocks.CONSTRUCTOR.defaultBlockState());
			dev.rubymod.registry.ModBlocks.CONSTRUCTOR.setPlacedBy(level, con, level.getBlockState(con), p, new net.minecraft.world.item.ItemStack(dev.rubymod.registry.ModBlocks.CONSTRUCTOR));
			if (level.getBlockEntity(con) instanceof dev.rubymod.industry.MachineBlockEntity m) {
				var copy = new net.minecraft.world.item.ItemStack(dev.rubymod.registry.ModItems.BLUEPRINT);
				copy.set(dev.rubymod.registry.ModComponents.BLUEPRINT, dev.rubymod.industry.Blueprints.capture(level, wall, wall.offset(2, 1, 0)));
				copy.set(dev.rubymod.registry.ModComponents.BLUEPRINT_AT, wall);
				m.setItem(0, copy);
				m.toggleRepair();
			}
			p.teleportTo(level, con.getX() + 0.5, con.getY(), con.getZ() - 2.5, java.util.Set.<net.minecraft.world.entity.Relative>of(), 0, 30, true);
		}));
		then(10, mc -> clickBlock(mc, heartAt.offset(2, 0, -12)));
		then(25, mc -> shot(mc, "build-constructor-repair"));
		then(5, mc -> mc.player.closeContainer());
	}

	/** Name tags: the server tells the game to hide other players' names in a season, and to show them in the hub. */
	private static void nameTagScript() {
		then(5, mc -> log("nametags: before the season, hidden {}", dev.rubymod.game.NameTags.clientHidden));
		then(5, mc -> {
			command(mc, "rubywars reset confirm");
			command(mc, "rubywars start");
		});
		then(80, mc -> log("nametags: in a season, hidden {}", dev.rubymod.game.NameTags.clientHidden));
		then(5, mc -> onServer(mc, server -> log("nametags: going to the hub: {}", dev.rubymod.game.Hub.go(me(server), "hub"))));
		then(300, mc -> log("nametags: in the hub ({}), hidden {}", mc.level.dimension().identifier(), dev.rubymod.game.NameTags.clientHidden));
		then(10, mc -> mc.stop());
	}

	/** The Walker Mech from outside: front, three-quarter and side views, parked and mid-stride. */
	private static void mechLookScript() {
		then(5, mc -> {
			command(mc, "time set noon");
			command(mc, "gamemode creative @a");
			command(mc, "execute as @p at @s run tp @s ~ ~ ~ 0 0");
		});
		then(200, mc -> {
			command(mc, "execute as @p at @s run fill ~-12 ~ ~-4 ~12 ~10 ~30 minecraft:air");
			command(mc, "execute as @p at @s run fill ~-12 ~-1 ~-4 ~12 ~-1 ~30 minecraft:grass_block");
		});
		then(20, mc -> onServer(mc, server -> {
			var p = me(server);
			var m = dev.rubymod.registry.ModEntities.WALKER_MECH.create(p.level(), net.minecraft.world.entity.EntitySpawnReason.COMMAND);
			m.snapTo(p.getX(), p.getY(), p.getZ() + 10, 0, 0);
			p.level().addFreshEntity(m);
			lookMech = m;
		}));
		// Front three-quarter, front, side, back three-quarter.
		double[][] views = {{-5, 2, 17}, {0, 1.5, 19}, {8, 1.5, 10}, {-6, 3, 4}};
		for (int i = 0; i < views.length; i++) {
			double[] v = views[i];
			int n = i + 1;
			then(30, mc -> onServer(mc, server -> {
				var p = me(server);
				var m = lookMech;
				p.teleportTo(p.level(), m.getX() + v[0], m.getY() + v[1], m.getZ() + v[2] - 10 + 0, java.util.Set.of(), 0, 0, true);
			}));
			then(15, mc -> {
				if (lookMech != null) {
					lookAt(mc, lookMech.position().add(0, 2.6, 0));
				}
			});
			then(10, mc -> shot(mc, "mechlook-" + n));
		}
		// Mid-stride: it walks along (moved a little every tick), seen from the side.
		then(5, mc -> onServer(mc, server -> me(server).teleportTo(server.overworld(), lookMech.getX() + 9, lookMech.getY() + 1.5, lookMech.getZ() + 3,
				java.util.Set.of(), 90, 0, true)));
		for (int t = 0; t < 40; t++) {
			int k = t;
			then(1, mc -> {
				onServer(mc, server -> lookMech.setPos(lookMech.getX(), lookMech.getY(), lookMech.getZ() + 0.11));
				if (k == 22 || k == 33) {
					lookAt(mc, lookMech.position().add(0, 2.6, 0));
					shot(mc, "mechlook-walk-" + k);
				}
			});
		}
		then(10, mc -> {
			mc.stop();
		});
	}

	private static dev.rubymod.entity.WalkerMechEntity lookMech;

	/** The Walker Mech as its pilot sees it: first person, real keys (click, Space, W into a wall), at real targets. */
	private static void mechPilotScript() {
		then(5, mc -> {
			command(mc, "time set noon");
			command(mc, "difficulty easy");
			command(mc, "gamemode survival @a");
			command(mc, "execute as @p at @s run tp @s ~ ~ ~ 0 0");
		});
		then(200, mc -> {
			command(mc, "execute as @p at @s run fill ~-8 ~ ~-4 ~8 ~8 ~34 minecraft:air");
			command(mc, "execute as @p at @s run fill ~-8 ~-1 ~-4 ~8 ~-1 ~34 minecraft:grass_block");
			command(mc, "execute as @p at @s run fill ~-3 ~ ~30 ~3 ~5 ~31 minecraft:stone_bricks");
		});
		then(20, mc -> onServer(mc, server -> {
			var p = me(server);
			var m = dev.rubymod.registry.ModEntities.WALKER_MECH.create(p.level(), net.minecraft.world.entity.EntitySpawnReason.COMMAND);
			m.snapTo(p.getX(), p.getY(), p.getZ() + 3, 0, 0);
			p.level().addFreshEntity(m);
			log("mechpilot: rode it: {}", p.startRiding(m));
			for (int i = 0; i < 3; i++) {
				var z = net.minecraft.world.entity.EntityTypes.PIG.create(p.level(), net.minecraft.world.entity.EntitySpawnReason.COMMAND);
				z.snapTo(p.getX() - 2 + i * 2, p.getY(), p.getZ() + 18, 180, 0);
				z.setNoAi(true);
				p.level().addFreshEntity(z);
			}
		}));
		then(200, mc -> {
			mc.options.setCameraType(CameraType.FIRST_PERSON);
			mc.player.setYRot(0);
			mc.player.setXRot(8);
		});
		then(20, mc -> {
			var cam = mc.gameRenderer.mainCamera().position();
			var v = mc.player.getVehicle();
			log("mechpilot: camera {} feet {} eye-above-feet {}", cam, v == null ? null : v.position(), v == null ? -1 : cam.y - v.getY());
			shot(mc, "mechpilot-1-first-person");
		});
		then(2, mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_BACK));
		then(10, mc -> shot(mc, "mechpilot-2-third-person"));
		then(2, mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
		then(5, mc -> {
			var z = closest(mc, e -> e instanceof net.minecraft.world.entity.animal.pig.Pig);
			if (z != null) {
				lookAt(mc, z.position().add(0, 1, 0));
			}
			log("mechpilot: aiming at a pig {} (health {}), crosshair hits {}", z != null, z == null ? -1 : ((net.minecraft.world.entity.LivingEntity) z).getHealth(),
					mc.hitResult == null ? null : mc.hitResult.getType() + (mc.hitResult instanceof net.minecraft.world.phys.EntityHitResult eh ? " " + eh.getEntity().getType() : ""));
		});
		then(5, mc -> onServer(mc, server -> {
			var p = me(server);
			if (p.getVehicle() instanceof dev.rubymod.entity.WalkerMechEntity w) {
				log("mechpilot: one round: fired {}", w.fireGun(p));
			}
		}));
		then(5, mc -> onServer(mc, server -> log("mechpilot: after one round, pigs (left to right) {}",
				me(server).level().getEntitiesOfClass(net.minecraft.world.entity.animal.pig.Pig.class, me(server).getBoundingBox().inflate(40)).stream()
						.sorted(java.util.Comparator.comparingDouble(e -> e.getX())).map(e -> e.getX() + ": " + e.getHealth()).toList())));
		then(1, mc -> mc.options.keyAttack.setDown(true));
		then(10, mc -> shot(mc, "mechpilot-3-firing"));
		then(1, mc -> onServer(mc, server -> {
			var p = me(server);
			if (p.getVehicle() instanceof dev.rubymod.entity.WalkerMechEntity w) {
				var pig = p.level().getEntitiesOfClass(net.minecraft.world.entity.animal.pig.Pig.class, p.getBoundingBox().inflate(40));
				log("mechpilot: server crosshair {} muzzle {} eye {} look {} pigs {}", w.crosshair(p), w.gunMuzzle(), p.getEyePosition(), p.getLookAngle(),
						pig.stream().map(e -> e.position() + " box " + e.getBoundingBox() + " clip " + e.getBoundingBox().inflate(0.3).clip(p.getEyePosition(), p.getEyePosition().add(p.getLookAngle().scale(40))).isPresent() + " pickable " + e.isPickable()).toList());
			}
		}));
		then(30, mc -> {
			mc.options.keyAttack.setDown(false);
			onServer(mc, server -> log("mechpilot: server side, released: heat {}, firing {}, pigs {}",
					me(server).getVehicle() instanceof dev.rubymod.entity.WalkerMechEntity w ? w.heat() : -1,
					me(server).getVehicle() instanceof dev.rubymod.entity.WalkerMechEntity w2 && w2.firing(),
					me(server).level().getEntitiesOfClass(net.minecraft.world.entity.animal.pig.Pig.class, me(server).getBoundingBox().inflate(40)).stream()
							.map(e -> e.getHealth()).toList()));
			var z = closest(mc, e -> e instanceof net.minecraft.world.entity.animal.pig.Pig);
			log("mechpilot: after 2 s of fire: nearest pig health {}, heat {}", z == null ? -1 : ((net.minecraft.world.entity.LivingEntity) z).getHealth(),
					mc.player.getVehicle() instanceof dev.rubymod.entity.WalkerMechEntity w ? w.heat() : -1);
		});
		then(5, mc -> mc.options.keyJump.setDown(true));
		then(3, mc -> mc.options.keyJump.setDown(false));
		then(6, mc -> shot(mc, "mechpilot-4-rockets"));
		then(30, mc -> {
			log("mechpilot: after Space: pod reload {}, heat {}, pigs left {}",
					mc.player.getVehicle() instanceof dev.rubymod.entity.WalkerMechEntity w ? w.podReload() : -1,
					mc.player.getVehicle() instanceof dev.rubymod.entity.WalkerMechEntity w2 ? w2.heat() : -1,
					mc.level.getEntitiesOfClass(net.minecraft.world.entity.animal.pig.Pig.class, mc.player.getBoundingBox().inflate(40)).size());
		});
		// Turning on the spot, then walking into the wall.
		then(2, mc -> mc.options.keyRight.setDown(true));
		then(20, mc -> {
			mc.options.keyRight.setDown(false);
			log("mechpilot: turned right for 1 s: mech yaw {}", mc.player.getVehicle() == null ? 0 : mc.player.getVehicle().getYRot());
		});
		then(2, mc -> mc.options.keyLeft.setDown(true));
		then(20, mc -> mc.options.keyLeft.setDown(false));
		then(5, mc -> {
			mc.player.setYRot(mc.player.getVehicle() == null ? 0 : mc.player.getVehicle().getYRot());
			mc.player.setXRot(10);
			mc.options.keyUp.setDown(true);
		});
		then(40, mc -> {
			var v = mc.player.getVehicle();
			log("mechpilot: walking 2 s: at {}", v == null ? null : v.position());
			shot(mc, "mechpilot-5-walking");
		});
		then(100, mc -> {
			var v = mc.player.getVehicle();
			log("mechpilot: walking 7 s: at {}", v == null ? null : v.position());
			shot(mc, "mechpilot-6-at-wall");
			mc.options.keyUp.setDown(false);
		});
		then(5, mc -> onServer(mc, server -> {
			var p = me(server);
			int left = 0;
			for (var pos : net.minecraft.core.BlockPos.betweenClosed(p.blockPosition().offset(-8, -6, -8), p.blockPosition().offset(8, 6, 12))) {
				left += p.level().getBlockState(pos).is(net.minecraft.world.level.block.Blocks.STONE_BRICKS) ? 1 : 0;
			}
			log("mechpilot: stone bricks left near it: {} of 84", left);
		}));
		then(20, mc -> mc.stop());
	}

	/** The Stone Titan: it rises, walks, rears up to stomp, throws a boulder, and falls (rubies shared out). */
	private static void titanCheckScript() {
		then(5, mc -> {
			command(mc, "rubywars reset confirm");
			command(mc, "rubywars start");
			command(mc, "time set noon");
			command(mc, "gamemode survival @a");
		});
		then(400, mc -> onServer(mc, server -> {
			var p = me(server);
			var level = server.overworld();
			var spot = level.getHeightmapPos(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, p.blockPosition().offset(0, 0, 24));
			String error = dev.rubymod.game.WorldEvents.begin(server, java.util.List.of(p), dev.rubymod.game.WorldEvents.Kind.TITAN, spot, 0);
			log("titan: {} at {}", error == null ? "told" : error, spot.toShortString());
			p.teleportTo(level, spot.getX() + 0.5, spot.getY() + 1, spot.getZ() - 22.5, java.util.Set.<net.minecraft.world.entity.Relative>of(), 0, -12, true);
		}));
		then(50, mc -> onServer(mc, server -> {
			var t = dev.rubymod.game.WorldEvents.titanForTest(server.overworld());
			log("titan: risen {}, health {} / {}", t != null && t.isAlive(), t == null ? -1 : t.getHealth(), t == null ? -1 : t.getMaxHealth());
		}));
		then(5, mc -> {
			var t = nearestTitan(mc);
			if (t != null) {
				lookAt(mc, t.position().add(0, 5, 0));
			}
			shot(mc, "titan-1-risen");
		});
		then(120, mc -> {
			var t = nearestTitan(mc);
			if (t != null) {
				lookAt(mc, t.position().add(0, 5, 0));
				log("titan: walking, at {}, action {}", t.blockPosition().toShortString(), t.action());
			}
			shot(mc, "titan-2-walking");
		});
		// Up close: it rears up to stomp.
		then(5, mc -> onServer(mc, server -> {
			var t = dev.rubymod.game.WorldEvents.titanForTest(server.overworld());
			var p = me(server);
			if (t != null) {
				var front = t.position().add(net.minecraft.world.phys.Vec3.directionFromRotation(0, t.getYRot()).scale(5));
				p.teleportTo(server.overworld(), front.x, t.getY() + 0.5, front.z, java.util.Set.<net.minecraft.world.entity.Relative>of(), t.getYRot() + 180, -40, true);
			}
		}));
		then(14, mc -> {
			var t = nearestTitan(mc);
			if (t != null) {
				log("titan: close by, action {}, windup {}", t.action(), t.windup());
			}
			shot(mc, "titan-3-stomp-windup");
		});
		then(30, mc -> log("titan: after the stomp, my health {}", mc.player.getHealth()));
		// Further off: it raises an arm and throws a boulder.
		then(5, mc -> onServer(mc, server -> {
			var t = dev.rubymod.game.WorldEvents.titanForTest(server.overworld());
			var p = me(server);
			p.setHealth(p.getMaxHealth());
			if (t != null) {
				var off = t.position().add(net.minecraft.world.phys.Vec3.directionFromRotation(0, t.getYRot() + 40).scale(18));
				p.teleportTo(server.overworld(), off.x, t.getY() + 1, off.z, java.util.Set.<net.minecraft.world.entity.Relative>of(), 0, 0, true);
			}
		}));
		then(5, mc -> {
			var t = nearestTitan(mc);
			if (t != null) {
				lookAt(mc, t.position().add(0, 5, 0));
			}
		});
		for (int i = 0; i < 12; i++) {
			then(5, mc -> {
				var t = nearestTitan(mc);
				if (t != null && t.action() == 2 && t.windup() > 0.6F && !thrown) {
					thrown = true;
					lookAt(mc, t.position().add(0, 5, 0));
					shot(mc, "titan-4-throw-windup");
				}
			});
		}
		then(12, mc -> {
			var rock = closest(mc, e -> e instanceof dev.rubymod.entity.TitanBoulderEntity);
			log("titan: a boulder in the air: {}", rock != null);
			if (rock != null) {
				lookAt(mc, rock.position());
			}
			shot(mc, "titan-5-boulder");
		});
		then(40, mc -> log("titan: after the boulder, my health {}", mc.player.getHealth()));
		// Hit from behind (its core), then felled.
		then(5, mc -> onServer(mc, server -> {
			var t = dev.rubymod.game.WorldEvents.titanForTest(server.overworld());
			var p = me(server);
			if (t != null) {
				var back = t.position().add(net.minecraft.world.phys.Vec3.directionFromRotation(0, t.yBodyRot).scale(-9));
				p.teleportTo(server.overworld(), back.x, t.getY() + 1, back.z, java.util.Set.<net.minecraft.world.entity.Relative>of(), t.yBodyRot, -20, true);
				log("titan: bank before {}", dev.rubymod.industry.Grid.rubies(p.getUUID()));
				t.hurtServer(server.overworld(), server.overworld().damageSources().playerAttack(p), 5000);
			}
		}));
		then(10, mc -> {
			var t = nearestTitan(mc);
			if (t != null) {
				lookAt(mc, t.position().add(0, 3, 0));
			}
			shot(mc, "titan-6-falling");
		});
		then(40, mc -> onServer(mc, server -> log("titan: event over {}, bank after {}", dev.rubymod.game.WorldEvents.kind() == null,
				dev.rubymod.industry.Grid.rubies(me(server).getUUID()))));
		then(10, mc -> shot(mc, "titan-7-after"));
		then(20, mc -> mc.stop());
	}

	private static boolean thrown;

	private static net.minecraft.world.entity.Entity closest(Minecraft mc, java.util.function.Predicate<net.minecraft.world.entity.Entity> which) {
		net.minecraft.world.entity.Entity best = null;
		for (var e : mc.level.entitiesForRendering()) {
			if (e != mc.player && which.test(e) && (best == null || e.distanceToSqr(mc.player) < best.distanceToSqr(mc.player))) {
				best = e;
			}
		}
		return best;
	}

	private static dev.rubymod.entity.TitanEntity nearestTitan(Minecraft mc) {
		return closest(mc, e -> e instanceof dev.rubymod.entity.TitanEntity) instanceof dev.rubymod.entity.TitanEntity t ? t : null;
	}

	/** World events: the Supply Cache told, opened and looked at; then the Ruby Shrine held. */
	private static void eventsScript() {
		then(5, mc -> {
			command(mc, "rubywars reset confirm");
			command(mc, "rubywars start");
		});
		then(40, mc -> onServer(mc, server -> {
			var p = me(server);
			var level = server.overworld();
			var spot = level.getHeightmapPos(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, p.blockPosition().offset(0, 0, 12));
			String error = dev.rubymod.game.WorldEvents.begin(server, java.util.List.of(p), dev.rubymod.game.WorldEvents.Kind.CACHE, spot, 4000);
			log("cache: {} at {}", error == null ? "told" : error, spot.toShortString());
			p.teleportTo(level, spot.getX() + 0.5, spot.getY() + 1, spot.getZ() - 7.5, java.util.Set.<net.minecraft.world.entity.Relative>of(), 0, 25, true);
		}));
		then(30, mc -> shot(mc, "event-told"));
		then(5, mc -> onServer(mc, server -> {
			var at = dev.rubymod.game.WorldEvents.at();
			me(server).teleportTo(server.overworld(), at.getX() + 0.5, at.getY() + 2, at.getZ() - 70.5, java.util.Set.<net.minecraft.world.entity.Relative>of(), 0, 0, true);
		}));
		then(100, mc -> lookAt(mc, net.minecraft.world.phys.Vec3.atCenterOf(dev.rubymod.game.WorldEvents.at().above(14))));
		then(20, mc -> shot(mc, "event-beam"));
		then(5, mc -> onServer(mc, server -> {
			var at = dev.rubymod.game.WorldEvents.at();
			me(server).teleportTo(server.overworld(), at.getX() + 0.5, at.getY() + 1, at.getZ() - 7.5, java.util.Set.<net.minecraft.world.entity.Relative>of(), 0, 25, true);
		}));
		then(120, mc -> shot(mc, "event-cache"));
		then(5, mc -> onServer(mc, server -> {
			var p = me(server);
			var at = dev.rubymod.game.WorldEvents.at();
			log("cache open: {}, chests with loot: {}", dev.rubymod.game.WorldEvents.isOpen(), dev.rubymod.game.WorldEvents.chestsLeftForTest(server.overworld()));
			p.teleportTo(server.overworld(), at.getX() + 0.5, at.getY(), at.getZ() - 1.5, java.util.Set.<net.minecraft.world.entity.Relative>of(), 0, 60, true);
		}));
		then(15, mc -> clickBlock(mc, dev.rubymod.game.WorldEvents.at()));
		then(20, mc -> shot(mc, "event-cache-chest"));
		then(5, mc -> {
			mc.player.closeContainer();
			onServer(mc, server -> {
				dev.rubymod.game.WorldEvents.stop(server);
				var p = me(server);
				var level = server.overworld();
				var spot = level.getHeightmapPos(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, p.blockPosition().offset(20, 0, 0));
				String error = dev.rubymod.game.WorldEvents.begin(server, java.util.List.of(p), dev.rubymod.game.WorldEvents.Kind.SHRINE, spot, 3000);
				log("shrine: {} at {}", error == null ? "told" : error, spot.toShortString());
				p.teleportTo(level, spot.getX() + 0.5, spot.getY(), spot.getZ() - 3.5, java.util.Set.<net.minecraft.world.entity.Relative>of(), 0, 20, true);
			});
		});
		then(240, mc -> shot(mc, "event-shrine"));
		then(5, mc -> onServer(mc, server -> {
			log("shrine bank: {}", dev.rubymod.industry.Grid.rubies(me(server).getUUID()));
			dev.rubymod.game.WorldEvents.stop(server);
		}));
		then(20, mc -> shot(mc, "event-over"));
		// Its icon on the map, and over the spot.
		then(5, mc -> onServer(mc, server -> {
			var p = me(server);
			var spot = server.overworld().getHeightmapPos(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
					p.blockPosition().offset(-30, 0, 30));
			dev.rubymod.game.WorldEvents.begin(server, java.util.List.of(p), dev.rubymod.game.WorldEvents.Kind.CACHE, spot, 90_000L);
		}));
		then(60, mc -> mc.gui.setScreen(new dev.rubymod.client.map.MapScreen()));
		then(30, mc -> shot(mc, "event-map"));
		then(5, mc -> {
			mc.gui.setScreen(null);
			lookAt(mc, net.minecraft.world.phys.Vec3.atCenterOf(dev.rubymod.game.WorldEvents.at()));
		});
		then(30, mc -> shot(mc, "event-marker"));
		then(5, mc -> onServer(mc, server -> dev.rubymod.game.WorldEvents.stop(server)));
		// A Ruby Meteor on its way: its little marker over the spot, and on the map.
		then(5, mc -> onServer(mc, server -> {
			var p = me(server);
			var spot = server.overworld().getHeightmapPos(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
					p.blockPosition().offset(30, 0, 30));
			dev.rubymod.game.WorldEvents.begin(server, java.util.List.of(p), dev.rubymod.game.WorldEvents.Kind.METEOR, spot, 90_000L);
		}));
		then(40, mc -> lookAt(mc, net.minecraft.world.phys.Vec3.atCenterOf(dev.rubymod.game.WorldEvents.at())));
		then(20, mc -> shot(mc, "event-meteor-marker"));
		then(5, mc -> mc.gui.setScreen(new dev.rubymod.client.map.MapScreen()));
		then(30, mc -> shot(mc, "event-meteor-map"));
		then(5, mc -> {
			mc.gui.setScreen(null);
			onServer(mc, server -> dev.rubymod.game.WorldEvents.stop(server));
		});
		// The Practice Dummy: a Heart, a loaded Sentry Turret, a dummy in front of it.
		then(10, mc -> onServer(mc, server -> {
			var p = me(server);
			var level = server.overworld();
			var heart = level.getHeightmapPos(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, p.blockPosition().offset(90, 0, 90));
			for (var q : net.minecraft.core.BlockPos.betweenClosed(heart.offset(-12, -1, -12), heart.offset(12, -1, 12))) {
				level.setBlockAndUpdate(q, net.minecraft.world.level.block.Blocks.SMOOTH_STONE.defaultBlockState());
			}
			for (var q : net.minecraft.core.BlockPos.betweenClosed(heart.offset(-12, 0, -12), heart.offset(12, 5, 12))) {
				level.setBlockAndUpdate(q, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
			}
			level.setBlockAndUpdate(heart, dev.rubymod.registry.ModBlocks.RUBY_HEART.defaultBlockState());
			dev.rubymod.game.Claims.onHeartPlaced(level, p, heart);
			heartAt = heart;
			var turret = heart.offset(-3, 0, -6);
			level.setBlockAndUpdate(turret, dev.rubymod.registry.ModBlocks.SENTRY_TURRET.defaultBlockState());
			if (level.getBlockEntity(turret) instanceof dev.rubymod.block.DefenseBlockEntity d) {
				d.ammo = 100;
			}
			String error = dev.rubymod.game.Practice.place(p, level, heart.offset(3, 0, -6));
			log("practice dummy: {}", error == null ? "up" : error);
			p.getInventory().setItem(4, new net.minecraft.world.item.ItemStack(dev.rubymod.registry.ModItems.PRACTICE_DUMMY));
			p.teleportTo(level, heart.getX() + 0.5, heart.getY(), heart.getZ() - 13.5, java.util.Set.<net.minecraft.world.entity.Relative>of(), 0, 10, true);
		}));
		then(10, mc -> lookAt(mc, net.minecraft.world.phys.Vec3.atCenterOf(heartAt.offset(0, 1, -6))));
		then(80, mc -> shot(mc, "practice-firing"));
		then(1200, mc -> shot(mc, "practice-report"));
		// The Ruby Shrine's carpet ring, from a little above.
		then(5, mc -> onServer(mc, server -> {
			var p = me(server);
			var spot = server.overworld().getHeightmapPos(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
					p.blockPosition().offset(0, 0, 24));
			dev.rubymod.game.WorldEvents.begin(server, java.util.List.of(p), dev.rubymod.game.WorldEvents.Kind.SHRINE, spot, 2000);
			p.teleportTo(server.overworld(), spot.getX() + 0.5, spot.getY() + 7, spot.getZ() - 11.5, java.util.Set.<net.minecraft.world.entity.Relative>of(), 0, 32, true);
		}));
		then(100, mc -> shot(mc, "shrine-ring"));
		then(5, mc -> onServer(mc, server -> {
			var at = dev.rubymod.game.WorldEvents.at();
			me(server).teleportTo(server.overworld(), at.getX() + 2.5, at.getY(), at.getZ() + 0.5, java.util.Set.<net.minecraft.world.entity.Relative>of(), 0, 10, true);
		}));
		then(80, mc -> shot(mc, "shrine-holding"));
		then(5, mc -> onServer(mc, server -> dev.rubymod.game.WorldEvents.stop(server)));
		// A Battle Day supply drop: told, then landed.
		then(5, mc -> command(mc, "rubywars phase war"));
		then(40, mc -> onServer(mc, server -> {
			var p = me(server);
			var spot = server.overworld().getHeightmapPos(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
					p.blockPosition().offset(0, 0, 30));
			dev.rubymod.game.SupplyDrops.incomingAt(server.overworld(), spot, 6000);
			p.teleportTo(server.overworld(), spot.getX() + 0.5, spot.getY(), spot.getZ() - 14.5, java.util.Set.<net.minecraft.world.entity.Relative>of(), 0, -15, true);
		}));
		then(60, mc -> shot(mc, "drop-told"));
		then(140, mc -> shot(mc, "drop-landed"));
		then(5, mc -> mc.gui.setScreen(new dev.rubymod.client.map.MapScreen()));
		then(30, mc -> shot(mc, "drop-map"));
		then(5, mc -> {
			mc.gui.setScreen(null);
			onServer(mc, server -> dev.rubymod.game.SupplyDrops.clear(server));
		});
	}

	/** The Armory's pages (do they fit?), turning a page in the same screen, the Drill keeping its finds and a belt to a chest. */
	private static void armoryCheckScript() {
		then(5, mc -> {
			command(mc, "rubywars reset confirm");
			command(mc, "rubywars start");
			command(mc, "gamemode survival @a");
			command(mc, "give @a rubymod:ruby 30");
			command(mc, "time set noon");
		});
		then(40, mc -> {
			IntegratedServer server = mc.getSingleplayerServer();
			server.execute(() -> Shop.open(server.getPlayerList().getPlayers().get(0), 0));
		});
		for (int page = 0; page < Shop.pageCount(); page++) {
			int p = page;
			then(p == 0 ? 15 : 5, mc -> {
				if (p > 0 && mc.gui.screen() instanceof ArmoryScreen armory) {
					lastScreen = mc.gui.screen();
					mc.gameMode.handleInventoryButtonClick(armory.getMenu().containerId, 100 + p);
				}
			});
			then(40, mc -> {
				if (mc.gui.screen() instanceof ArmoryScreen armory) {
					log("armorycheck: tab {} ({}) showing {}, same screen {}", p, Shop.pageName(p), armory.getMenu().page(), p == 0 || mc.gui.screen() == lastScreen);
					if (p > 0) {
						armory.selected = p == 1 ? 1 : 0;
					}
				}
			});
			then(5, mc -> shot(mc, "armory-tab-" + p));
		}
		// Buy a rifle, then its ammo, with the buttons.
		then(5, mc -> {
			if (mc.gui.screen() instanceof ArmoryScreen armory) {
				mc.gameMode.handleInventoryButtonClick(armory.getMenu().containerId, 101);
			}
		});
		then(40, mc -> {
			if (mc.gui.screen() instanceof ArmoryScreen armory) {
				mc.gameMode.handleInventoryButtonClick(armory.getMenu().containerId, 1000);
			}
		});
		then(20, mc -> {
			if (mc.gui.screen() instanceof ArmoryScreen armory) {
				mc.gameMode.handleInventoryButtonClick(armory.getMenu().containerId, 2000);
			}
		});
		then(40, mc -> log("armorycheck: bought: pistols {}, light ammo {}", mc.player.getInventory().countItem(dev.rubymod.registry.ModItems.SERVICE_PISTOL),
				mc.player.getInventory().countItem(dev.rubymod.registry.ModItems.LIGHT_AMMO)));
		then(2, mc -> mc.player.closeContainer());
		// The Drill: one feeding a belt into a chest, one beside a Trade Depot (which shouldn't get anything).
		then(10, mc -> onServer(mc, server -> {
			var p = me(server);
			var level = p.level();
			var b = p.blockPosition().offset(3, 0, 3);
			for (var q : net.minecraft.core.BlockPos.betweenClosed(b.offset(-1, 0, -1), b.offset(6, 2, 4))) {
				level.setBlockAndUpdate(q, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
			}
			dev.rubymod.industry.Grid.account(p.getUUID()).charge = 10_000_000L;
			level.setBlockAndUpdate(b, dev.rubymod.registry.ModBlocks.RUBY_DRILL.defaultBlockState());
			level.setBlockAndUpdate(b.east(), dev.rubymod.registry.ModBlocks.CONVEYOR.defaultBlockState()
					.setValue(dev.rubymod.industry.ConveyorBlock.FACING, net.minecraft.core.Direction.EAST));
			level.setBlockAndUpdate(b.east(2), net.minecraft.world.level.block.Blocks.CHEST.defaultBlockState());
			level.setBlockAndUpdate(b.south(3), dev.rubymod.registry.ModBlocks.RUBY_DRILL.defaultBlockState());
			level.setBlockAndUpdate(b.south(3).east(), dev.rubymod.registry.ModBlocks.TRADE_DEPOT.defaultBlockState());
			for (var q : new net.minecraft.core.BlockPos[] {b, b.south(3), b.south(3).east()}) {
				if (level.getBlockEntity(q) instanceof dev.rubymod.industry.MachineBlockEntity m) {
					m.setOwner(p.getUUID());
					m.setTier(5);
				}
			}
			drillAt = b;
		}));
		then(900, mc -> onServer(mc, server -> {
			var level = me(server).level();
			int inDrill = 0;
			int inDrill2 = 0;
			int inChest = 0;
			int inDepot = 0;
			if (level.getBlockEntity(drillAt) instanceof net.minecraft.world.Container c) {
				for (int i = 0; i < c.getContainerSize(); i++) {
					inDrill += c.getItem(i).getCount();
				}
			}
			if (level.getBlockEntity(drillAt.south(3)) instanceof net.minecraft.world.Container c) {
				for (int i = 0; i < c.getContainerSize(); i++) {
					inDrill2 += c.getItem(i).getCount();
				}
			}
			if (level.getBlockEntity(drillAt.east(2)) instanceof net.minecraft.world.Container c) {
				for (int i = 0; i < c.getContainerSize(); i++) {
					inChest += c.getItem(i).getCount();
				}
			}
			if (level.getBlockEntity(drillAt.south(3).east()) instanceof dev.rubymod.industry.MachineBlockEntity d) {
				inDepot = d.status();
			}
			log("armorycheck: drill with a belt holds {}, its chest {}; drill beside a depot holds {} (depot status {})", inDrill, inChest, inDrill2, inDepot);
			// The depot: dirt and a stick go in and sell.
			if (level.getBlockEntity(drillAt.south(3).east()) instanceof dev.rubymod.industry.MachineBlockEntity d) {
				d.setItem(0, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.DIRT, 8));
				d.setItem(1, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.STICK, 8));
				bankBefore = dev.rubymod.industry.Grid.milliRubies(me(server).getUUID());
			}
		}));
		then(100, mc -> onServer(mc, server -> log("armorycheck: depot sold dirt and sticks: bank {} -> {} milli-rubies", bankBefore,
				dev.rubymod.industry.Grid.milliRubies(me(server).getUUID()))));
	}

	private static net.minecraft.core.BlockPos heartAt;

	private static int countIn(net.minecraft.server.level.ServerLevel level, net.minecraft.core.BlockPos pos) {
		int n = 0;
		if (level.getBlockEntity(pos) instanceof net.minecraft.world.Container c) {
			for (int i = 0; i < c.getContainerSize(); i++) {
				n += c.getItem(i).getCount();
			}
		}
		return n;
	}

	/** A quick season, start to finish: Heart, starter base, drill to chest, Armory buys, a raid, Battle Day, a winner. */
	private static void playthroughScript() {
		then(5, mc -> {
			command(mc, "rubywars reset confirm");
			command(mc, "play rubywars");
		});
		then(60, mc -> {
			command(mc, "rubywars start");
			command(mc, "gamemode survival @a");
			command(mc, "time set 1000");
			command(mc, "execute in minecraft:overworld run tp @p 260 200 260");
		});
		then(80, mc -> onServer(mc, server -> {
			var p = me(server);
			var level = (net.minecraft.server.level.ServerLevel) p.level();
			int x = p.getBlockX();
			int z = p.getBlockZ();
			// The test world may have no ground out here (a training world): make some.
			int y = Math.max(level.getMinY() + 4, level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z));
			for (var q : net.minecraft.core.BlockPos.betweenClosed(x - 20, y - 1, z - 20, x + 20, y - 1, z + 20)) {
				level.setBlockAndUpdate(q, net.minecraft.world.level.block.Blocks.GRASS_BLOCK.defaultBlockState());
			}
			for (var q : net.minecraft.core.BlockPos.betweenClosed(x - 20, y, z - 20, x + 20, y + 6, z + 20)) {
				level.setBlockAndUpdate(q, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
			}
			p.teleportTo(x + 0.5, y, z - 4.5);
			heartAt = new net.minecraft.core.BlockPos(x, y, z);
			log("playthrough: phase {}, in {}", dev.rubymod.game.SeasonData.get().phase, level.dimension().identifier());
			level.setBlockAndUpdate(heartAt, dev.rubymod.registry.ModBlocks.RUBY_HEART.defaultBlockState());
			dev.rubymod.game.Claims.onHeartPlaced(level, p, heartAt);
			var claim = dev.rubymod.game.SeasonData.get().claimOf(p.getUUID());
			log("playthrough: heart placed: claim {}", claim == null ? "none" : "tier " + claim.tier + " radius " + claim.radius());
		}));
		then(40, mc -> {
			mc.player.setYRot(0);
			mc.player.setXRot(35);
		});
		then(20, mc -> shot(mc, "pt-starter-base"));
		then(1600, mc -> onServer(mc, server -> {
			var level = (net.minecraft.server.level.ServerLevel) me(server).level();
			var drill = heartAt.offset(0, 0, 3);
			log("playthrough: starter base: drill {}, belt {}, chest {}; drill holds {}, chest holds {}; bank {}",
					level.getBlockState(drill).getBlock().getName().getString(), level.getBlockState(drill.east()).getBlock().getName().getString(),
					level.getBlockState(drill.east(2)).getBlock().getName().getString(), countIn(level, drill), countIn(level, drill.east(2)),
					dev.rubymod.industry.Grid.rubies(me(server).getUUID()));
			Shop.open(me(server), 0);
		}));
		// The Armory: upgrade the Heart (first tab), then a Sentry Turret (Defenses).
		then(40, mc -> {
			if (mc.gui.screen() instanceof ArmoryScreen armory) {
				mc.gameMode.handleInventoryButtonClick(armory.getMenu().containerId, 1000);
			}
		});
		then(40, mc -> onServer(mc, server -> {
			var claim = dev.rubymod.game.SeasonData.get().claimOf(me(server).getUUID());
			log("playthrough: after the Heart upgrade: tier {}, bank {}", claim == null ? 0 : claim.tier, dev.rubymod.industry.Grid.rubies(me(server).getUUID()));
		}));
		then(5, mc -> {
			if (mc.gui.screen() instanceof ArmoryScreen armory) {
				mc.gameMode.handleInventoryButtonClick(armory.getMenu().containerId, 104);
			}
		});
		then(40, mc -> {
			if (mc.gui.screen() instanceof ArmoryScreen armory) {
				for (int i = 0; i < 45; i++) {
					if (armory.getMenu().display(i).is(dev.rubymod.registry.ModBlocks.SENTRY_TURRET.asItem())) {
						armory.selected = i;
						mc.gameMode.handleInventoryButtonClick(armory.getMenu().containerId, 1000 + i);
					}
				}
			}
		});
		then(30, mc -> shot(mc, "pt-armory"));
		then(10, mc -> {
			log("playthrough: bought a sentry turret: {}", mc.player.getInventory().countItem(dev.rubymod.registry.ModBlocks.SENTRY_TURRET.asItem()));
			mc.player.closeContainer();
		});
		// A world event.
		then(10, mc -> onServer(mc, server -> {
			String error = dev.rubymod.game.WorldEvents.begin(server, java.util.List.of(me(server)), dev.rubymod.game.WorldEvents.Kind.CACHE, null, 2000);
			log("playthrough: supply cache: {}", error == null ? "told" : error);
		}));
		then(200, mc -> onServer(mc, server -> {
			log("playthrough: cache open {}, chests {}", dev.rubymod.game.WorldEvents.isOpen(), dev.rubymod.game.WorldEvents.chestsLeftForTest(server.overworld()));
			dev.rubymod.game.WorldEvents.stop(server);
		}));
		// Battle Day, straight through.
		then(40, mc -> command(mc, "rubywars battle 5"));
		then(200, mc -> onServer(mc, server -> log("playthrough: battle: {}", dev.rubymod.game.SeasonData.get().phase)));
		for (String phase : new String[] {"war", "sudden_death", "final_circle"}) {
			then(60, mc -> command(mc, "rubywars phase " + phase));
			then(60, mc -> onServer(mc, server -> log("playthrough: phase now {}, alive {}", dev.rubymod.game.SeasonData.get().phase,
					dev.rubymod.game.BattleDirector.aliveCount())));
		}
		then(20, mc -> onServer(mc, server -> {
			var p = me(server);
			log("playthrough: before dying: party game {}, horde {}, rift {}, convoy {}, health {}, mode {}, in {}",
					dev.rubymod.game.party.PartyGames.of(p), dev.rubymod.game.Horde.playing(p), dev.rubymod.game.rift.Rift.playing(p),
					dev.rubymod.game.convoy.Convoy.playing(p), p.getHealth(), p.gameMode.getGameModeForPlayer(), p.level().dimension().identifier());
		}));
		then(5, mc -> command(mc, "kill @p"));
		then(40, mc -> onServer(mc, server -> log("playthrough: after dying: alive {}, phase {}, health {}", dev.rubymod.game.BattleDirector.aliveCount(),
				dev.rubymod.game.SeasonData.get().phase, me(server).getHealth())));
		then(200, mc -> onServer(mc, server -> log("playthrough: end: phase {}, winner {}", dev.rubymod.game.SeasonData.get().phase,
				dev.rubymod.game.SeasonData.get().winner)));
		then(10, mc -> shot(mc, "pt-end"));
	}

	/** Everyone on their own: squads off, the respawn line, watching when you're out, the wrap-up card, and Ride! in the plaza. */
	private static void soloScript() {
		then(5, mc -> {
			command(mc, "rubywars reset confirm");
			command(mc, "play rubywars");
		});
		then(60, mc -> {
			command(mc, "rubywars start");
			command(mc, "gamemode survival @a");
			command(mc, "time set 1000");
			command(mc, "execute in minecraft:overworld run tp @p 260 200 260");
		});
		then(80, mc -> onServer(mc, server -> {
			var p = me(server);
			var level = (net.minecraft.server.level.ServerLevel) p.level();
			int x = p.getBlockX();
			int z = p.getBlockZ();
			int y = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
			for (var q : net.minecraft.core.BlockPos.betweenClosed(x - 8, y - 1, z - 8, x + 8, y - 1, z + 8)) {
				level.setBlockAndUpdate(q, net.minecraft.world.level.block.Blocks.GRASS_BLOCK.defaultBlockState());
			}
			for (var q : net.minecraft.core.BlockPos.betweenClosed(x - 8, y, z - 8, x + 8, y + 6, z + 8)) {
				level.setBlockAndUpdate(q, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
			}
			p.teleportTo(x + 0.5, y, z - 4.5);
			heartAt = new net.minecraft.core.BlockPos(x, y, z);
			level.setBlockAndUpdate(heartAt, dev.rubymod.registry.ModBlocks.RUBY_HEART.defaultBlockState());
			dev.rubymod.game.Claims.onHeartPlaced(level, p, heartAt);
			log("solo: squads on? {}; /squad create says: {}", dev.rubymod.game.Squads.enabled(), dev.rubymod.game.Squads.create(p, "Test Team"));
		}));
		then(40, mc -> command(mc, "rubywars battle 5"));
		then(60, mc -> command(mc, "rubywars phase war"));
		then(60, mc -> log("solo: war: respawn line {}", ClientState.hud == null ? -1 : ClientState.hud.respawn()));
		then(5, mc -> shot(mc, "solo-respawn-on"));
		then(5, mc -> onServer(mc, server -> {
			var claim = dev.rubymod.game.SeasonData.get().claimOf(me(server).getUUID());
			claim.destroyed = true;
		}));
		then(60, mc -> log("solo: heart gone: respawn line {}", ClientState.hud == null ? -1 : ClientState.hud.respawn()));
		then(5, mc -> shot(mc, "solo-last-life"));
		then(5, mc -> onServer(mc, server -> dev.rubymod.game.SeasonData.get().claimOf(me(server).getUUID()).destroyed = false));
		then(5, mc -> command(mc, "rubywars phase sudden_death"));
		then(60, mc -> log("solo: sudden death: respawn line {}", ClientState.hud == null ? -1 : ClientState.hud.respawn()));
		then(5, mc -> shot(mc, "solo-no-respawns"));
		// Knocked out: spectating, with someone else (offline) still in so the battle goes on.
		then(5, mc -> onServer(mc, server -> {
			dev.rubymod.game.SeasonData.get().player(SOLO_RIVAL, "Sam");
			dev.rubymod.game.SeasonData.get().player(SOLO_RIVAL_2, "Alex");
			var r = dev.rubymod.game.SeasonData.get().player(me(server).getUUID());
			r.eliminated = true;
			r.finished = 2;
			me(server).setGameMode(net.minecraft.world.level.GameType.SPECTATOR);
		}));
		then(60, mc -> mc.player.connection.sendCommand("rubywars watch next"));
		then(30, mc -> {
			log("solo: spectating: phase {}, eliminated on HUD {}", ClientState.phase(), ClientState.hud.eliminated());
			shot(mc, "solo-spectating");
		});
		// Back in, and the rival goes out: the season ends and the wrap-up card opens.
		then(5, mc -> onServer(mc, server -> {
			var r = dev.rubymod.game.SeasonData.get().player(me(server).getUUID());
			r.eliminated = false;
			r.finished = 0;
			r.kills = 3;
			r.bestKillstreak = 2;
			me(server).setGameMode(net.minecraft.world.level.GameType.SURVIVAL);
			var sam = dev.rubymod.game.SeasonData.get().players.get(SOLO_RIVAL.toString());
			sam.heartsDestroyed = 1;
			dev.rubymod.game.BattleDirector.eliminate(server, SOLO_RIVAL_2, dev.rubymod.game.SeasonData.get().players.get(SOLO_RIVAL_2.toString()), "test");
			dev.rubymod.game.BattleDirector.eliminate(server, SOLO_RIVAL, sam, "test");
		}));
		then(60, mc -> {
			log("solo: end: phase {}, winner {}, recap open {}", ClientState.phase(), dev.rubymod.game.SeasonData.get().winner,
					mc.gui.screen() instanceof SeasonRecapScreen);
			shot(mc, "solo-recap");
			mc.gui.setScreen(null);
		});
		then(20, mc -> mc.player.connection.sendCommand("rubywars recap"));
		then(30, mc -> {
			log("solo: recap after /rubywars recap: {}", mc.gui.screen() instanceof SeasonRecapScreen);
			mc.gui.setScreen(null);
		});
		// Coaster Park: Ride! in the plaza lists the coasters; picking one puts you on it.
		then(20, mc -> {
			command(mc, "time set noon");
			command(mc, "execute as @p run play coasters");
		});
		then(4000, mc -> log("solo: coasters: {}", pg("coasters").debugState()));
		then(10, mc -> onServer(mc, server -> {
			log("solo: built: {}", cw().testBuild(me(server), "STRAIGHT", "UP", "BIG_DROP", "RIGHT", "RIGHT", "STRAIGHT", "RIGHT", "RIGHT"));
			var at = cw().testPlaza();
			me(server).teleportTo(at.x, at.y, at.z);
		}));
		then(40, mc -> onServer(mc, server -> log("solo: Ride! in the plaza put me on a train? {} (want false: a list)", cw().testPressRide(me(server)))));
		then(10, mc -> mc.gui.setScreen(new net.minecraft.client.gui.screens.ChatScreen("", false)));
		then(20, mc -> shot(mc, "solo-coaster-picker"));
		then(5, mc -> mc.gui.setScreen(null));
		then(5, mc -> onServer(mc, server -> soloSpot = cw().testSpot(me(server))));
		then(10, mc -> mc.player.connection.sendCommand("rubywars ride " + soloSpot));
		then(80, mc -> onServer(mc, server -> log("solo: after /rubywars ride: riding {}", cw().testRiding(me(server)))));
		then(10, mc -> shot(mc, "solo-coaster-ride"));
	}

	/** A new season: the starter base on bumpy ground, the death screen, a fresh start, the Hall of Champions, the between-seasons card. */
	private static void freshScript() {
		then(5, mc -> {
			command(mc, "rubywars reset confirm");
			command(mc, "play rubywars");
		});
		then(60, mc -> {
			command(mc, "rubywars start");
			command(mc, "gamemode survival @a");
			command(mc, "time set 1000");
		});
		then(60, mc -> onServer(mc, server -> {
			var p = me(server);
			var level = server.overworld();
			var spawn = level.getRespawnData().pos();
			int x = spawn.getX() + 40;
			int z = spawn.getZ() + 40;
			int y = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
			heartAt = new net.minecraft.core.BlockPos(x, y, z);
			// Bumps: a boulder, a hole, a mound, water, a log where pieces go.
			level.setBlockAndUpdate(heartAt.offset(0, 0, 3), net.minecraft.world.level.block.Blocks.STONE.defaultBlockState());
			level.setBlockAndUpdate(heartAt.offset(0, 1, 3), net.minecraft.world.level.block.Blocks.STONE.defaultBlockState());
			level.setBlockAndUpdate(heartAt.offset(-2, -1, 3), net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
			level.setBlockAndUpdate(heartAt.offset(-2, -2, 3), net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
			level.setBlockAndUpdate(heartAt.offset(5, 0, 3), net.minecraft.world.level.block.Blocks.DIRT.defaultBlockState());
			level.setBlockAndUpdate(heartAt.offset(5, 1, 3), net.minecraft.world.level.block.Blocks.DIRT.defaultBlockState());
			level.setBlockAndUpdate(heartAt.offset(3, -1, 5), net.minecraft.world.level.block.Blocks.WATER.defaultBlockState());
			level.setBlockAndUpdate(heartAt.offset(0, 0, -3), net.minecraft.world.level.block.Blocks.OAK_LOG.defaultBlockState());
			p.teleportTo(level, x + 0.5, y, z - 5.5, java.util.Set.<net.minecraft.world.entity.Relative>of(), 0, 30, true);
			level.setBlockAndUpdate(heartAt, dev.rubymod.registry.ModBlocks.RUBY_HEART.defaultBlockState());
			dev.rubymod.game.Claims.onHeartPlaced(level, p, heartAt);
			int machines = 0;
			for (var item : new net.minecraft.world.item.Item[] {dev.rubymod.registry.ModBlocks.SOLAR_PANEL.asItem(), dev.rubymod.registry.ModBlocks.RUBY_DRILL.asItem(),
					dev.rubymod.registry.ModBlocks.TRADE_DEPOT.asItem(), dev.rubymod.registry.ModBlocks.VAULT.asItem(), dev.rubymod.registry.ModBlocks.ARMORY.asItem()}) {
				machines += p.getInventory().countItem(item);
			}
			log("fresh: starter base on bumpy ground: pieces left in the inventory {} (want 0); drill {}, belt {}, chest {}, armory {}", machines,
					level.getBlockState(heartAt.offset(0, 0, 3)).getBlock().getName().getString(),
					level.getBlockState(heartAt.offset(1, 0, 3)).getBlock().getName().getString(),
					level.getBlockState(heartAt.offset(2, 0, 3)).getBlock().getName().getString(),
					level.getBlockState(heartAt.offset(0, 0, -3)).getBlock().getName().getString());
		}));
		then(40, mc -> shot(mc, "fresh-starter-base"));
		// Battle Day: the death screen says the same as the line under the timer.
		then(5, mc -> command(mc, "rubywars battle 5"));
		then(60, mc -> command(mc, "rubywars phase war"));
		then(60, mc -> command(mc, "kill @p"));
		then(30, mc -> {
			log("fresh: death screen open {}", mc.gui.screen() instanceof net.minecraft.client.gui.screens.DeathScreen);
			shot(mc, "fresh-death-screen");
		});
		then(5, mc -> mc.player.respawn());
		// Something to lose, then a new season.
		then(60, mc -> {
			command(mc, "give @p minecraft:diamond 5");
			command(mc, "give @p rubymod:arr_rifle");
		});
		then(20, mc -> onServer(mc, server -> me(server).getEnderChestInventory().setItem(0, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.EMERALD, 3))));
		then(20, mc -> onServer(mc, server -> log("fresh: before the reset: {} diamonds, ender chest {}", me(server).getInventory().countItem(net.minecraft.world.item.Items.DIAMOND),
				me(server).getEnderChestInventory().getItem(0))));
		then(5, mc -> command(mc, "rubywars reset confirm"));
		then(40, mc -> onServer(mc, server -> {
			var p = me(server);
			log("fresh: after the reset: season {} {}, inventory empty {}, ender chest empty {}, at {}, mode {}", dev.rubymod.game.SeasonData.get().season,
					dev.rubymod.game.SeasonData.get().phase, p.getInventory().isEmpty(), p.getEnderChestInventory().isEmpty(), p.blockPosition(),
					p.gameMode.getGameModeForPlayer());
			dev.rubymod.game.SeasonData.get().pastChampions.add("Season 7: Sam");
			dev.rubymod.game.SeasonData.get().pastChampions.add("Season 8: Alex");
		}));
		then(20, mc -> shot(mc, "fresh-after-reset"));
		// The hub: the Hall of Champions, and the HUD's Ruby Wars panels gone.
		then(5, mc -> onServer(mc, server -> log("fresh: to the hub: {}", dev.rubymod.game.Hub.go(me(server), "hub"))));
		then(100, mc -> onServer(mc, server -> {
			var hub = server.getLevel(dev.rubymod.game.Hub.HUB);
			me(server).teleportTo(hub, -8.5, dev.rubymod.game.Hub.FLOOR + 1, 4.5, java.util.Set.<net.minecraft.world.entity.Relative>of(), 180, 5, true);
		}));
		then(80, mc -> {
			log("fresh: in the hub: Ruby Wars HUD shows? {}", ClientState.inRubyWarsWorld());
			shot(mc, "fresh-hall");
		});
		// Back into Ruby Wars between seasons: the card.
		then(5, mc -> onServer(mc, server -> log("fresh: back to Ruby Wars: {}", dev.rubymod.game.Hub.go(me(server), "rubywars"))));
		then(120, mc -> shot(mc, "fresh-between-seasons"));
		// A party game: no Ruby Wars panels there either (even while it's being set up).
		then(5, mc -> onServer(mc, server -> log("fresh: to King of the Hill: {}", dev.rubymod.game.Hub.go(me(server), "game:koth"))));
		then(60, mc -> {
			log("fresh: in a party game: Ruby Wars HUD shows? {}", ClientState.inRubyWarsWorld());
			shot(mc, "fresh-party");
		});
	}

	/** Veteran stars, Ruby Heart looks, victory fireworks, champion statues, and a season's end counting it all. */
	private static void veteransScript() {
		then(5, mc -> {
			command(mc, "rubywars reset everything confirm");
			command(mc, "play rubywars");
		});
		then(60, mc -> {
			command(mc, "rubywars start");
			command(mc, "gamemode survival @a");
			command(mc, "time set 1000");
		});
		then(60, mc -> onServer(mc, server -> {
			var p = me(server);
			var level = server.overworld();
			int x = p.getBlockX();
			int z = p.getBlockZ() + 6;
			int y = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
			heartAt = new net.minecraft.core.BlockPos(x, y, z);
			level.setBlockAndUpdate(heartAt, dev.rubymod.registry.ModBlocks.RUBY_HEART.defaultBlockState());
			dev.rubymod.game.Claims.onHeartPlaced(level, p, heartAt);
			p.teleportTo(level, x + 0.5, y, z - 3.5, java.util.Set.<net.minecraft.world.entity.Relative>of(), 0, 25, true);
			log("vet: heart placed, look {}", level.getBlockState(heartAt).getValue(dev.rubymod.block.RubyHeartBlock.LOOK));
			// A veteran of three seasons, with a win and an award.
			var r = dev.rubymod.game.Stats.get(p);
			r.seasonsPlayed = 3;
			r.seasonsWon = 1;
			r.awardsWon = 1;
			dev.rubymod.game.Cosmetics.checkUnlocks(p);
			dev.rubymod.game.Veterans.syncAll(server);
			log("vet: unlocked hearts/fireworks: {}", r.unlocked.stream().filter(u -> u.startsWith("heart_") || u.startsWith("fw_")).sorted().toList());
			log("vet: selected heart {}, firework {}", r.heart, r.firework);
			log("vet: server name: {}", p.getDisplayName().getString());
		}));
		then(30, mc -> {
			log("vet: client name: {}", mc.player.getDisplayName().getString());
			mc.player.connection.sendChat("Hello from a veteran!");
		});
		then(10, mc -> onServer(mc, server -> log("vet: lava heart: {}", dev.rubymod.game.Cosmetics.select(me(server), "heart_lava"))));
		then(20, mc -> onServer(mc, server -> log("vet: heart look now {}", server.overworld().getBlockState(heartAt).getValue(dev.rubymod.block.RubyHeartBlock.LOOK))));
		then(20, mc -> {
			mc.gui.setScreen(new net.minecraft.client.gui.screens.ChatScreen("", false));
		});
		then(20, mc -> shot(mc, "vet-heart-and-chat"));
		then(5, mc -> mc.gui.setScreen(null));
		for (String look : new String[] {"heart_frost", "heart_emerald", "heart_crystal", "heart_shadow", "heart_gold"}) {
			then(10, mc -> onServer(mc, server -> dev.rubymod.game.Cosmetics.select(me(server), look)));
			then(15, mc -> shot(mc, "vet-" + look));
		}
		then(5, mc -> mc.gui.setScreen(new ProfileScreen()));
		then(40, mc -> shot(mc, "vet-profile"));
		then(5, mc -> ProfileScreen.testTab(4));
		then(10, mc -> shot(mc, "vet-profile-hearts"));
		then(5, mc -> ProfileScreen.testTab(5));
		then(10, mc -> shot(mc, "vet-profile-fireworks"));
		then(5, mc -> mc.gui.setScreen(null));
		// Fireworks: pick one (a preview goes up), then a win.
		then(5, mc -> onServer(mc, server -> log("vet: rainbow fireworks: {}", dev.rubymod.game.Cosmetics.select(me(server), "fw_rainbow"))));
		then(5, mc -> mc.player.setXRot(-40));
		then(10, mc -> onServer(mc, server -> dev.rubymod.game.Celebrations.win(server, me(server).getUUID())));
		then(48, mc -> shot(mc, "vet-fireworks"));
		then(5, mc -> onServer(mc, server -> log("vet: health after the fireworks {}", me(server).getHealth())));
		// A season ending: seasons played goes up, and the champion's show.
		then(5, mc -> onServer(mc, server -> {
			dev.rubymod.game.SeasonData.get().player(SOLO_RIVAL, "Sam");
		}));
		then(5, mc -> command(mc, "rubywars battle 5"));
		then(60, mc -> command(mc, "rubywars phase war"));
		then(40, mc -> onServer(mc, server -> {
			var sam = dev.rubymod.game.SeasonData.get().players.get(SOLO_RIVAL.toString());
			dev.rubymod.game.BattleDirector.eliminate(server, SOLO_RIVAL, sam, "test");
		}));
		then(60, mc -> {
			onServer(mc, server -> log("vet: season over: phase {}, winner {}, seasons played {}, seasons won {}, champions {}",
					dev.rubymod.game.SeasonData.get().phase, dev.rubymod.game.SeasonData.get().winner, dev.rubymod.game.Stats.get(me(server)).seasonsPlayed,
					dev.rubymod.game.Stats.get(me(server)).seasonsWon, dev.rubymod.game.SeasonData.get().pastChampions));
			mc.gui.setScreen(null);
		});
		// The Hall of Champions, with a statue.
		then(5, mc -> onServer(mc, server -> {
			dev.rubymod.game.SeasonData.get().pastChampions.add(0, "Season 0: Sam");
			log("vet: to the hub: {}", dev.rubymod.game.Hub.go(me(server), "hub"));
		}));
		then(80, mc -> onServer(mc, server -> {
			var hub = server.getLevel(dev.rubymod.game.Hub.HUB);
			me(server).teleportTo(hub, -3.5, dev.rubymod.game.Hub.FLOOR + 1, 5.5, java.util.Set.<net.minecraft.world.entity.Relative>of(), 145, 5, true);
		}));
		then(260, mc -> shot(mc, "vet-hall"));
	}

	/** Toasts, the compact guide, the Ruby Wars menu, Settings, Admin, machines at work, a belt ramp, the trip fade, goal advancements. */
	private static net.minecraft.core.BlockPos yard;
	private static net.minecraft.world.phys.Vec3 rideFrom = net.minecraft.world.phys.Vec3.ZERO;

	/**
	 * A belt yard: Loaders feeding a curve and a Splitter (two chests), a Belt Tunnel under a wall, a down ramp off a
	 * ledge, and a line stopped by redstone; a player stands right beside the belts. Logs what reached each chest
	 * (and that the player picked nothing up), with screenshots from above and close up.
	 */
	private static void beltYardScript() {
		then(5, mc -> {
			command(mc, "rubywars reset everything confirm");
			command(mc, "play rubywars");
		});
		then(60, mc -> {
			command(mc, "rubywars start");
			command(mc, "gamemode creative @a");
			command(mc, "time set 1000");
			command(mc, "gamerule doMobSpawning false");
		});
		then(60, mc -> onServer(mc, server -> {
			var p = me(server);
			var level = server.overworld();
			int x0 = p.getBlockX() + 3;
			int z0 = p.getBlockZ() + 14;
			int y0 = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x0, z0);
			yard = new net.minecraft.core.BlockPos(x0, y0, z0);
			var Y = yard;
			var stone = net.minecraft.world.level.block.Blocks.SMOOTH_STONE.defaultBlockState();
			var air = net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
			for (var q : net.minecraft.core.BlockPos.betweenClosed(Y.offset(-6, -1, -10), Y.offset(16, -1, 3))) {
				level.setBlockAndUpdate(q, stone);
			}
			for (var q : net.minecraft.core.BlockPos.betweenClosed(Y.offset(-6, 0, -10), Y.offset(16, 4, 3))) {
				level.setBlockAndUpdate(q, air);
			}
			var F = dev.rubymod.industry.ConveyorBlock.FACING;
			var N = net.minecraft.core.Direction.NORTH;
			var S = net.minecraft.core.Direction.SOUTH;
			var W = net.minecraft.core.Direction.WEST;
			var belt = dev.rubymod.registry.ModBlocks.CONVEYOR.defaultBlockState();
			var loader = dev.rubymod.registry.ModBlocks.BELT_LOADER.defaultBlockState();
			java.util.function.BiConsumer<net.minecraft.core.BlockPos, net.minecraft.world.item.Item> source = (at, item) -> {
				level.setBlockAndUpdate(at, net.minecraft.world.level.block.Blocks.CHEST.defaultBlockState());
				if (level.getBlockEntity(at) instanceof net.minecraft.world.level.block.entity.ChestBlockEntity chest) {
					chest.setItem(0, new net.minecraft.world.item.ItemStack(item, 64));
				}
				level.setBlockAndUpdate(at.north(), loader.setValue(dev.rubymod.industry.BeltLoaderBlock.FACING, N));
			};
			java.util.function.Consumer<net.minecraft.core.BlockPos> sink = at -> level.setBlockAndUpdate(at, net.minecraft.world.level.block.Blocks.CHEST.defaultBlockState());
			// 1. North, a curve to the west, a Splitter sharing between two chests.
			source.accept(Y, net.minecraft.world.item.Items.COBBLESTONE);
			level.setBlockAndUpdate(Y.offset(0, 0, -2), belt.setValue(F, N));
			level.setBlockAndUpdate(Y.offset(0, 0, -3), belt.setValue(F, N));
			level.setBlockAndUpdate(Y.offset(0, 0, -4), belt.setValue(F, W));
			level.setBlockAndUpdate(Y.offset(-1, 0, -4), belt.setValue(F, W));
			level.setBlockAndUpdate(Y.offset(-2, 0, -4), belt.setValue(F, W));
			level.setBlockAndUpdate(Y.offset(-3, 0, -4), dev.rubymod.registry.ModBlocks.BELT_SPLITTER.defaultBlockState().setValue(F, W));
			level.setBlockAndUpdate(Y.offset(-3, 0, -3), belt.setValue(F, S));
			sink.accept(Y.offset(-3, 0, -2));
			level.setBlockAndUpdate(Y.offset(-3, 0, -5), belt.setValue(F, N));
			sink.accept(Y.offset(-3, 0, -6));
			// 2. A Belt Tunnel under a wall.
			source.accept(Y.offset(4, 0, 0), net.minecraft.world.item.Items.RAW_GOLD);
			level.setBlockAndUpdate(Y.offset(4, 0, -2), belt.setValue(F, N));
			var tunnel = dev.rubymod.registry.ModBlocks.BELT_TUNNEL.defaultBlockState().setValue(dev.rubymod.industry.BeltTunnelBlock.FACING, N);
			level.setBlockAndUpdate(Y.offset(4, 0, -3), tunnel);
			for (var q : net.minecraft.core.BlockPos.betweenClosed(Y.offset(3, 0, -5), Y.offset(5, 2, -4))) {
				level.setBlockAndUpdate(q, net.minecraft.world.level.block.Blocks.STONE_BRICKS.defaultBlockState());
			}
			level.setBlockAndUpdate(Y.offset(4, 0, -6), tunnel.setValue(dev.rubymod.industry.BeltTunnelBlock.EXIT, true));
			level.setBlockAndUpdate(Y.offset(4, 0, -7), belt.setValue(F, N));
			sink.accept(Y.offset(4, 0, -8));
			// 3. Off a ledge and down a ramp.
			for (var q : net.minecraft.core.BlockPos.betweenClosed(Y.offset(8, 0, -2), Y.offset(8, 0, 0))) {
				level.setBlockAndUpdate(q, stone);
			}
			source.accept(Y.offset(8, 1, 0), net.minecraft.world.item.Items.RAW_IRON);
			level.setBlockAndUpdate(Y.offset(8, 1, -2), belt.setValue(F, N));
			level.setBlockAndUpdate(Y.offset(8, 0, -3), dev.rubymod.registry.ModBlocks.BELT_RAMP.defaultBlockState().setValue(F, N)
					.setValue(dev.rubymod.industry.BeltRampBlock.DOWN, true));
			level.setBlockAndUpdate(Y.offset(8, 0, -4), belt.setValue(F, N));
			sink.accept(Y.offset(8, 0, -5));
			// 4. A line stopped by redstone.
			source.accept(Y.offset(12, 0, 0), net.minecraft.world.item.Items.COAL);
			for (int i = 2; i <= 4; i++) {
				level.setBlockAndUpdate(Y.offset(12, 0, -i), belt.setValue(F, N));
			}
			sink.accept(Y.offset(12, 0, -5));
			level.setBlockAndUpdate(Y.offset(13, 0, -3), net.minecraft.world.level.block.Blocks.REDSTONE_BLOCK.defaultBlockState());
			// Stand right beside the first line (close enough to pick things up, if belts let you).
			p.getInventory().clearContent();
			p.teleportTo(level, Y.getX() + 1.5, Y.getY(), Y.getZ() - 2.5, java.util.Set.<net.minecraft.world.entity.Relative>of(), 90, 30, true);
		}));
		then(30, mc -> {
			command(mc, "gamemode survival @a");
		});
		then(120, mc -> shot(mc, "belts-beside"));
		then(5, mc -> onServer(mc, server -> {
			var p = me(server);
			p.teleportTo(server.overworld(), yard.getX() + 4.5, yard.getY() + 9, yard.getZ() + 3.5, java.util.Set.<net.minecraft.world.entity.Relative>of(), 180, 62, true);
			p.getAbilities().flying = true;
			p.onUpdateAbilities();
		}));
		then(5, mc -> command(mc, "gamemode creative @a"));
		then(60, mc -> shot(mc, "belts-above"));
		then(5, mc -> onServer(mc, server -> {
			var p = me(server);
			p.teleportTo(server.overworld(), yard.getX() - 0.5, yard.getY() + 2.2, yard.getZ() - 1.5, java.util.Set.<net.minecraft.world.entity.Relative>of(), 200, 55, true);
		}));
		then(40, mc -> shot(mc, "belts-curve"));
		then(5, mc -> onServer(mc, server -> {
			var p = me(server);
			p.teleportTo(server.overworld(), yard.getX() + 11.5, yard.getY() + 2.4, yard.getZ() - 2.5, java.util.Set.<net.minecraft.world.entity.Relative>of(), 110, 35, true);
		}));
		then(40, mc -> shot(mc, "belts-ramp"));
		then(5, mc -> onServer(mc, server -> {
			var p = me(server);
			p.teleportTo(server.overworld(), yard.getX() + 6.5, yard.getY() + 2.2, yard.getZ() - 1.0, java.util.Set.<net.minecraft.world.entity.Relative>of(), 150, 40, true);
		}));
		then(40, mc -> shot(mc, "belts-tunnel"));
		then(200, mc -> onServer(mc, server -> {
			var level = server.overworld();
			java.util.function.Function<net.minecraft.core.BlockPos, String> in = at -> {
				if (!(level.getBlockEntity(at) instanceof net.minecraft.world.level.block.entity.ChestBlockEntity chest)) {
					return "no chest";
				}
				int n = 0;
				for (int i = 0; i < chest.getContainerSize(); i++) {
					n += chest.getItem(i).getCount();
				}
				return String.valueOf(n);
			};
			var p = me(server);
			int grabbed = p.getInventory().countItem(net.minecraft.world.item.Items.COBBLESTONE);
			log("belts: splitter left chest {}, right chest {}; tunnel chest {}; ramp chest {}; stopped line chest {}; player picked up {}",
					in.apply(yard.offset(-3, 0, -2)), in.apply(yard.offset(-3, 0, -6)), in.apply(yard.offset(4, 0, -8)), in.apply(yard.offset(8, 0, -5)),
					in.apply(yard.offset(12, 0, -5)), grabbed);
			int onBelts = level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class, new net.minecraft.world.phys.AABB(yard).inflate(20)).size();
			log("belts: {} item entities in the yard", onBelts);
			level.setBlockAndUpdate(yard.offset(13, 0, -3), net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
		}));
		then(200, mc -> onServer(mc, server -> {
			var level = server.overworld();
			int n = 0;
			if (level.getBlockEntity(yard.offset(12, 0, -5)) instanceof net.minecraft.world.level.block.entity.ChestBlockEntity chest) {
				for (int i = 0; i < chest.getContainerSize(); i++) {
					n += chest.getItem(i).getCount();
				}
			}
			log("belts: after the redstone came off, the stopped line delivered {}", n);
			// A long belt to ride (east), for the stepping-off check.
			for (int x = -5; x <= 12; x++) {
				level.setBlockAndUpdate(yard.offset(x, 0, 2), dev.rubymod.registry.ModBlocks.CONVEYOR.defaultBlockState()
						.setValue(dev.rubymod.industry.ConveyorBlock.FACING, net.minecraft.core.Direction.EAST));
			}
		}));
		then(5, mc -> shot(mc, "belts-end"));
		then(5, mc -> command(mc, "gamemode survival @a"));
		then(5, mc -> onServer(mc, server -> {
			var p = me(server);
			p.getAbilities().flying = false;
			p.onUpdateAbilities();
			p.teleportTo(server.overworld(), yard.getX() - 4.5, yard.getY() + 0.3, yard.getZ() + 2.5, java.util.Set.<net.minecraft.world.entity.Relative>of(), -90, 10, true);
		}));
		then(20, mc -> rideFrom = mc.player.position());
		then(40, mc -> {
			var now = mc.player.position();
			log("belts: standing still on a belt for 2 seconds carried the player {} blocks east ({} sideways)",
					String.format("%.2f", now.x - rideFrom.x), String.format("%.2f", now.z - rideFrom.z));
			rideFrom = now;
			// Jump off to the side (south).
			mc.player.setDeltaMovement(0, 0.42, 0.3);
		});
		then(3, mc -> mc.player.setDeltaMovement(mc.player.getDeltaMovement().x, mc.player.getDeltaMovement().y, 0.3));
		then(20, mc -> {
			var now = mc.player.position();
			double offBy = now.z - (yard.getZ() + 3.0);
			log("belts: jumping sideways took the player {} blocks off the belt ({})", String.format("%.2f", offBy), offBy > 0 ? "off it" : "still on it");
		});
		then(10, mc -> {
			log("done");
			mc.stop();
		});
	}

	/** The corner panels with big numbers, at a few GUI scales (text inside its panel, nothing squeezed). */
	/** A powered drill as a player builds it: does its screen and the look-at panel show the grid? */
	private static void drillGaugeScript() {
		then(5, mc -> {
			command(mc, "rubywars reset everything confirm");
			command(mc, "play rubywars");
		});
		then(60, mc -> {
			command(mc, "rubywars start");
			command(mc, "gamemode survival @a");
			command(mc, "time set 1000");
		});
		then(60, mc -> onServer(mc, server -> {
			var p = me(server);
			var level = server.overworld();
			int x = p.getBlockX();
			int z = p.getBlockZ() + 5;
			int y = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
			heartAt = new net.minecraft.core.BlockPos(x, y, z);
			level.setBlockAndUpdate(heartAt, dev.rubymod.registry.ModBlocks.RUBY_HEART.defaultBlockState());
			dev.rubymod.game.Claims.onHeartPlaced(level, p, heartAt);
			var kinds = new net.minecraft.world.level.block.Block[] {dev.rubymod.registry.ModBlocks.COMBUSTION_GENERATOR,
					dev.rubymod.registry.ModBlocks.BATTERY, dev.rubymod.registry.ModBlocks.RUBY_DRILL};
			for (int i = 0; i < kinds.length; i++) {
				var at = heartAt.offset(-2 + i * 2, 0, -3);
				level.setBlockAndUpdate(at, kinds[i].defaultBlockState());
				kinds[i].setPlacedBy(level, at, level.getBlockState(at), p, new net.minecraft.world.item.ItemStack(kinds[i]));
				if (i == 0 && level.getBlockEntity(at) instanceof dev.rubymod.industry.MachineBlockEntity be) {
					be.setItem(0, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.COAL, 32));
				}
			}
			p.teleportTo(level, heartAt.getX() + 2.5, heartAt.getY(), heartAt.getZ() - 5.5, java.util.Set.<net.minecraft.world.entity.Relative>of(), 0, 25, true);
		}));
		then(200, mc -> onServer(mc, server -> {
			var id = me(server).getUUID();
			log("grid on the server: {} / {} charge, +{}/s -{}/s", dev.rubymod.industry.Grid.charge(id), dev.rubymod.industry.Grid.capacity(id),
					dev.rubymod.industry.Grid.producedPerSecond(id), dev.rubymod.industry.Grid.consumedPerSecond(id));
			if (server.overworld().getBlockEntity(heartAt.offset(2, 0, -3)) instanceof dev.rubymod.industry.MachineBlockEntity be) {
				log("drill: owner is me {}, status {}", be.owner().equals(id), be.status());
			}
		}));
		then(5, mc -> clickBlock(mc, heartAt.offset(2, 0, -3)));
		then(20, mc -> {
			if (mc.player.containerMenu instanceof dev.rubymod.industry.MachineMenu m) {
				log("drill screen: {} / {} charge, status {}", m.wide(5, 6), m.wide(7, 8), m.get(14));
			} else {
				log("drill screen: didn't open ({})", mc.gui.screen());
			}
			shot(mc, "drill-screen");
		});
		then(5, mc -> mc.player.closeContainer());
		then(5, mc -> lookAt(mc, net.minecraft.world.phys.Vec3.atCenterOf(heartAt.offset(2, 0, -3))));
		then(30, mc -> {
			var look = ClientState.look;
			log("look panel: {}", look == null ? "nothing" : look.lines() + " bar " + look.bar());
			shot(mc, "drill-look");
		});
		then(5, mc -> lookAt(mc, net.minecraft.world.phys.Vec3.atCenterOf(heartAt.offset(0, 0, -3))));
		then(30, mc -> {
			var look = ClientState.look;
			log("look panel (battery): {}", look == null ? "nothing" : look.lines() + " bar " + look.bar());
			shot(mc, "battery-look");
		});
		then(5, mc -> clickBlock(mc, heartAt.offset(0, 0, -3)));
		then(20, mc -> shot(mc, "battery-screen"));
		then(5, mc -> mc.player.closeContainer());
		// A full drill (stopped), and a belt with things on it.
		then(5, mc -> onServer(mc, server -> {
			var p = me(server);
			var level = server.overworld();
			var at = heartAt.offset(6, 0, -3);
			level.setBlockAndUpdate(at, dev.rubymod.registry.ModBlocks.RUBY_DRILL.defaultBlockState());
			dev.rubymod.registry.ModBlocks.RUBY_DRILL.setPlacedBy(level, at, level.getBlockState(at), p, new net.minecraft.world.item.ItemStack(dev.rubymod.registry.ModBlocks.RUBY_DRILL));
			if (level.getBlockEntity(at) instanceof dev.rubymod.industry.MachineBlockEntity be) {
				for (int i = 0; i < be.getContainerSize(); i++) {
					be.setItem(i, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.COBBLESTONE, 64));
				}
			}
			for (int x = -6; x <= -3; x++) {
				level.setBlockAndUpdate(heartAt.offset(x, 0, -6), dev.rubymod.registry.ModBlocks.CONVEYOR.defaultBlockState()
						.setValue(dev.rubymod.industry.ConveyorBlock.FACING, net.minecraft.core.Direction.EAST));
			}
			level.setBlockAndUpdate(heartAt.offset(-2, 0, -6), net.minecraft.world.level.block.Blocks.CHEST.defaultBlockState());
			for (int i = 0; i < 4; i++) {
				var it = new net.minecraft.world.entity.item.ItemEntity(level, heartAt.getX() - 5.5 + i * 0.2, heartAt.getY() + 0.2, heartAt.getZ() - 5.5,
						new net.minecraft.world.item.ItemStack(i % 2 == 0 ? net.minecraft.world.item.Items.RAW_IRON : net.minecraft.world.item.Items.COAL, 3));
				level.addFreshEntity(it);
			}
		}));
		then(5, mc -> onServer(mc, server -> me(server).teleportTo(server.overworld(), heartAt.getX() - 4.5, heartAt.getY(), heartAt.getZ() - 8.5,
				java.util.Set.<net.minecraft.world.entity.Relative>of(), 0, 40, true)));
		then(10, mc -> lookAt(mc, net.minecraft.world.phys.Vec3.atCenterOf(heartAt.offset(-5, 0, -6)).add(0, -0.4, 0)));
		then(25, mc -> {
			var look = ClientState.look;
			log("look panel (belt): {}", look == null ? "nothing" : look.lines());
			shot(mc, "belt-look");
		});
		then(60, mc -> {
			log("base list: {} machines, stopped: {}", ClientState.base.size(), ClientState.base.stream().filter(ClientState.BaseMachine::stopped).count());
			var e = ClientState.economy;
			if (e != null) {
				log("forecast: {} | night: {} | parts: {}", PowerText.forecast(e.charge(), e.capacity(), e.produced(), e.consumed()),
						PowerText.night(e.charge(), e.produced(), e.consumed()), PowerText.breakdown());
			}
			shot(mc, "minimap-dot");
			mc.gui.setScreen(new RubyMenuScreen());
		});
		then(15, mc -> shot(mc, "ruby-menu"));
		then(5, mc -> mc.gui.setScreen(new BaseScreen()));
		then(15, mc -> shot(mc, "my-base"));
		then(5, mc -> {
			ManualScreen m = new ManualScreen();
			mc.gui.setScreen(m);
			m.showPage(9);
		});
		then(15, mc -> shot(mc, "manual-power"));
		then(5, mc -> {
			mc.gui.setScreen(null);
			onServer(mc, server -> me(server).teleportTo(server.overworld(), heartAt.getX() + 2.5, heartAt.getY(), heartAt.getZ() - 5.5,
					java.util.Set.<net.minecraft.world.entity.Relative>of(), 0, 25, true));
		});
		then(10, mc -> clickBlock(mc, heartAt.offset(2, 0, -3)));
		then(20, mc -> shot(mc, "drill-screen-finds"));
		then(5, mc -> {
			log("done");
			mc.stop();
		});
	}

	/** The mining and making screens: drill buttons, Refinery, Assembler, Ore Silo, the pick, a geode, My Base and the Manual pages. */
	private static void miningScript() {
		then(5, mc -> {
			command(mc, "rubywars reset everything confirm");
			command(mc, "play rubywars");
		});
		then(60, mc -> {
			command(mc, "rubywars start");
			command(mc, "gamemode survival @a");
			command(mc, "time set 1000");
		});
		then(60, mc -> onServer(mc, server -> {
			var p = me(server);
			var level = server.overworld();
			int x = p.getBlockX();
			int z = p.getBlockZ() + 5;
			int y = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
			heartAt = new net.minecraft.core.BlockPos(x, y, z);
			for (var q : net.minecraft.core.BlockPos.betweenClosed(heartAt.offset(-6, 0, -8), heartAt.offset(6, 3, -2))) {
				level.setBlockAndUpdate(q, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
			}
			for (var q : net.minecraft.core.BlockPos.betweenClosed(heartAt.offset(-6, -1, -8), heartAt.offset(6, -1, -2))) {
				level.setBlockAndUpdate(q, net.minecraft.world.level.block.Blocks.GRASS_BLOCK.defaultBlockState());
			}
			level.setBlockAndUpdate(heartAt, dev.rubymod.registry.ModBlocks.RUBY_HEART.defaultBlockState());
			dev.rubymod.game.Claims.onHeartPlaced(level, p, heartAt);
			var kinds = new net.minecraft.world.level.block.Block[] {dev.rubymod.registry.ModBlocks.COMBUSTION_GENERATOR, dev.rubymod.registry.ModBlocks.RUBY_DRILL,
					dev.rubymod.registry.ModBlocks.ORE_REFINERY, dev.rubymod.registry.ModBlocks.ASSEMBLER, dev.rubymod.registry.ModBlocks.ORE_SILO};
			for (int i = 0; i < kinds.length; i++) {
				var at = heartAt.offset(-4 + i * 2, 0, -3);
				level.setBlockAndUpdate(at, kinds[i].defaultBlockState());
				kinds[i].setPlacedBy(level, at, level.getBlockState(at), p, new net.minecraft.world.item.ItemStack(kinds[i]));
				var be = level.getBlockEntity(at);
				if (be instanceof dev.rubymod.industry.MachineBlockEntity m) {
					switch (m.kind()) {
						case COMBUSTION_GENERATOR -> m.setItem(0, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.COAL, 64));
						case RUBY_DRILL -> {
							m.setTier(3);
							m.cycleFocus(2);
							m.toggleStone();
							m.setItem(0, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.RAW_GOLD, 7));
						}
						case ORE_REFINERY -> {
							m.setItem(0, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.COAL, 20));
							m.setItem(1, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.SAND, 20));
						}
						case ASSEMBLER -> m.setRecipe(8, null);
						default -> {
						}
					}
				} else if (be instanceof dev.rubymod.industry.SiloBlockEntity silo) {
					for (int k = 0; k < 37; k++) {
						silo.put(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.RAW_IRON, 64));
					}
				}
			}
			// Silos behind the drill (it fills it) and the Refinery (coal for it).
			for (int k = 0; k < 2; k++) {
				var at = heartAt.offset(-2 + k * 2, 0, -2);
				level.setBlockAndUpdate(at, dev.rubymod.registry.ModBlocks.ORE_SILO.defaultBlockState());
				var silo = (dev.rubymod.industry.SiloBlockEntity) level.getBlockEntity(at);
				silo.setOwner(p.getUUID());
				if (k == 1) {
					silo.put(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.COAL, 64));
				}
			}
			// Some ore under the drill, and Ruby Ore for the pick to find.
			for (int k = 0; k < 30; k++) {
				level.setBlockAndUpdate(heartAt.offset(-2 + k % 5 - 2, -1 - k / 25, -3 + k / 5 % 5 - 2), net.minecraft.world.level.block.Blocks.GOLD_ORE.defaultBlockState());
			}
			level.setBlockAndUpdate(heartAt.offset(3, -2, -7), dev.rubymod.registry.ModBlocks.RUBY_ORE.defaultBlockState());
			p.getInventory().clearContent();
			p.getInventory().setItem(0, new net.minecraft.world.item.ItemStack(dev.rubymod.registry.ModItems.PROSPECTOR_PICK));
			p.getInventory().setItem(1, new net.minecraft.world.item.ItemStack(dev.rubymod.registry.ModItems.GEODE, 3));
			p.getInventory().setItem(2, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.RAW_GOLD, 5));
			p.getInventory().setItem(3, new net.minecraft.world.item.ItemStack(dev.rubymod.registry.ModBlocks.ORE_SILO));
			p.getInventory().setItem(4, new net.minecraft.world.item.ItemStack(dev.rubymod.registry.ModBlocks.ASSEMBLER));
			p.getInventory().setSelectedSlot(0);
			p.teleportTo(level, heartAt.getX() + 0.5, heartAt.getY(), heartAt.getZ() - 8.5, java.util.Set.<net.minecraft.world.entity.Relative>of(), 0, 20, true);
		}));
		then(400, mc -> lookAt(mc, net.minecraft.world.phys.Vec3.atCenterOf(heartAt.offset(0, 0, -3))));
		then(20, mc -> shot(mc, "mining-row"));
		then(5, mc -> onServer(mc, server -> me(server).teleportTo(server.overworld(), heartAt.getX() + 3.5, heartAt.getY(), heartAt.getZ() - 6.0,
				java.util.Set.<net.minecraft.world.entity.Relative>of(), 0, 20, true)));
		then(10, mc -> lookAt(mc, net.minecraft.world.phys.Vec3.atCenterOf(heartAt.offset(4, 0, -3))));
		then(60, mc -> {
			var look = ClientState.look;
			log("look panel (silo): {}", look == null ? "nothing" : look.lines());
			shot(mc, "silo-look");
		});
		then(5, mc -> onServer(mc, server -> me(server).teleportTo(server.overworld(), heartAt.getX() - 1.5, heartAt.getY(), heartAt.getZ() - 6.0,
				java.util.Set.<net.minecraft.world.entity.Relative>of(), 0, 20, true)));
		then(10, mc -> lookAt(mc, net.minecraft.world.phys.Vec3.atCenterOf(heartAt.offset(-2, 0, -3))));
		then(60, mc -> {
			var look = ClientState.look;
			log("look panel (drill): {}", look == null ? "nothing" : look.lines());
			shot(mc, "drill-look-new");
		});
		then(5, mc -> onServer(mc, server -> me(server).teleportTo(server.overworld(), heartAt.getX() + 1.5, heartAt.getY(), heartAt.getZ() - 1.5,
				java.util.Set.<net.minecraft.world.entity.Relative>of(), 0, 20, true)));
		then(10, mc -> lookAt(mc, net.minecraft.world.phys.Vec3.atCenterOf(heartAt.offset(0, 0, -2))));
		then(60, mc -> {
			var look = ClientState.look;
			log("look panel (feeding silo): {}", look == null ? "nothing" : look.lines());
			shot(mc, "silo-feeds");
		});
		then(5, mc -> onServer(mc, server -> me(server).teleportTo(server.overworld(), heartAt.getX() + 4.5, heartAt.getY(), heartAt.getZ() - 5.2,
				java.util.Set.<net.minecraft.world.entity.Relative>of(), 0, 10, true)));
		then(15, mc -> lookAt(mc, net.minecraft.world.phys.Vec3.atCenterOf(heartAt.offset(4, 0, -3)).add(0, -0.15, -0.5)));
		then(15, mc -> shot(mc, "silo-window"));
		for (int i = 1; i <= 3; i++) {
			int x = -4 + i * 2;
			String name = new String[] {"", "drill-screen-new", "refinery-screen", "assembler-screen"}[i];
			then(5, mc -> onServer(mc, server -> me(server).teleportTo(server.overworld(), heartAt.getX() + x + 0.5, heartAt.getY(), heartAt.getZ() - 5.5,
					java.util.Set.<net.minecraft.world.entity.Relative>of(), 0, 30, true)));
			then(10, mc -> clickBlock(mc, heartAt.offset(x, 0, -3)));
			then(20, mc -> shot(mc, name));
			if (i == 3) {
				then(2, mc -> ((MachineScreen) mc.gui.screen()).openPicker());
				then(10, mc -> shot(mc, "assembler-picker"));
			}
			then(5, mc -> mc.player.closeContainer());
		}
		// The pick and a geode.
		then(5, mc -> onServer(mc, server -> {
			var p = me(server);
			p.teleportTo(server.overworld(), heartAt.getX() + 0.5, heartAt.getY(), heartAt.getZ() - 5.5, java.util.Set.<net.minecraft.world.entity.Relative>of(), 0, 20, true);
		}));
		then(10, mc -> onServer(mc, server -> {
			var p = me(server);
			p.getInventory().setSelectedSlot(0);
			p.getInventory().getSelectedItem().getItem().use(server.overworld(), p, net.minecraft.world.InteractionHand.MAIN_HAND);
		}));
		then(6, mc -> shot(mc, "pick-message"));
		then(30, mc -> onServer(mc, server -> {
			var p = me(server);
			p.getInventory().setSelectedSlot(1);
			p.setShiftKeyDown(true);
			p.getInventory().getSelectedItem().getItem().use(server.overworld(), p, net.minecraft.world.InteractionHand.MAIN_HAND);
			p.setShiftKeyDown(false);
		}));
		then(6, mc -> shot(mc, "geode-message"));
		then(40, mc -> onServer(mc, server -> {
			var p = me(server);
			p.getInventory().setSelectedSlot(0);
			p.setShiftKeyDown(true);
			p.getInventory().getSelectedItem().getItem().use(server.overworld(), p, net.minecraft.world.InteractionHand.MAIN_HAND);
			p.setShiftKeyDown(false);
		}));
		then(6, mc -> shot(mc, "pick-mode"));
		// Back from being away: what the machines made, told once.
		then(10, mc -> onServer(mc, server -> {
			var id = me(server).getUUID();
			dev.rubymod.industry.AwayTime.made(id, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.RAW_IRON, 41));
			dev.rubymod.industry.AwayTime.made(id, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.COAL, 12));
			dev.rubymod.industry.AwayTime.made(id, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.IRON_INGOT, 8));
			dev.rubymod.industry.AwayTime.made(id, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.GUNPOWDER, 6));
			dev.rubymod.industry.AwayTime.sold(id, 5000);
		}));
		then(70, mc -> shot(mc, "away-note"));
		then(60, mc -> {
			log("made: {} | silos: {} | rocks: {} | away: {}", ClientState.made, ClientState.silos, ClientState.rocks, ClientState.away);
			mc.gui.setScreen(new BaseScreen());
		});
		then(15, mc -> shot(mc, "my-base-made"));
		then(5, mc -> {
			ManualScreen m = new ManualScreen();
			mc.gui.setScreen(m);
			m.showPage(11);
		});
		then(15, mc -> shot(mc, "manual-mining"));
		then(5, mc -> ((ManualScreen) mc.gui.screen()).showPage(12));
		then(15, mc -> shot(mc, "manual-rocks"));
		then(5, mc -> mc.gui.setScreen(new net.minecraft.client.gui.screens.inventory.InventoryScreen(mc.player)));
		then(15, mc -> shot(mc, "mining-items"));
		then(5, mc -> {
			log("done");
			mc.stop();
		});
	}

	private static void hudCheckScript() {
		then(5, mc -> {
			command(mc, "rubywars reset everything confirm");
			command(mc, "play rubywars");
		});
		then(60, mc -> {
			command(mc, "rubywars start");
			command(mc, "gamemode survival @a");
			command(mc, "time set 1000");
		});
		then(60, mc -> onServer(mc, server -> {
			var p = me(server);
			var level = server.overworld();
			int x = p.getBlockX();
			int z = p.getBlockZ() + 5;
			int y = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
			heartAt = new net.minecraft.core.BlockPos(x, y, z);
			level.setBlockAndUpdate(heartAt, dev.rubymod.registry.ModBlocks.RUBY_HEART.defaultBlockState());
			dev.rubymod.game.Claims.onHeartPlaced(level, p, heartAt);
			dev.rubymod.industry.Grid.deposit(p.getUUID(), 123_456_000L);
			p.getInventory().add(new net.minecraft.world.item.ItemStack(dev.rubymod.registry.ModItems.RUBY, 64));
			p.getInventory().add(new net.minecraft.world.item.ItemStack(dev.rubymod.registry.ModItems.RUBY, 64));
			p.teleportTo(level, x + 0.5, y, z - 4.5, java.util.Set.<net.minecraft.world.entity.Relative>of(), 0, 25, true);
		}));
		then(200, mc -> shot(mc, "hud-auto"));
		then(5, mc -> mc.options.guiScale().set(2));
		then(20, mc -> shot(mc, "hud-scale2"));
		then(5, mc -> mc.options.guiScale().set(4));
		then(20, mc -> shot(mc, "hud-scale4"));
		then(5, mc -> {
			ClientSettings.guide = "full";
			mc.options.guiScale().set(3);
		});
		then(20, mc -> shot(mc, "hud-scale3-full"));
		then(5, mc -> mc.options.guiScale().set(2));
		then(20, mc -> shot(mc, "hud-scale2-full"));
		// Battle Day: the banners stack, the column steps under them if it has to.
		then(5, mc -> {
			ClientSettings.guide = "compact";
			onServer(mc, server -> dev.rubymod.game.BattleDirector.enterPhase(server, dev.rubymod.game.Phase.WAR));
		});
		then(80, mc -> {
			long now = System.currentTimeMillis();
			ClientState.KILLS.addFirst(new ClientState.Kill(new Payloads.KillFeed("Raven", mc.player.getName().getString(), "Longshot Sniper", true), now));
			ClientState.KILLS.addFirst(new ClientState.Kill(new Payloads.KillFeed(mc.player.getName().getString(), "Ghost", "AR-R Rifle", false), now));
		});
		then(10, mc -> shot(mc, "hud-battle-scale2"));
		then(5, mc -> mc.options.guiScale().set(4));
		then(20, mc -> shot(mc, "hud-battle-scale4"));
		then(5, mc -> mc.options.guiScale().set(0));
		then(10, mc -> {
			log("done");
			mc.stop();
		});
	}

	/** The J screen's Goals tab: headings, progress bars, scrolling. */
	private static void goalsViewScript() {
		then(5, mc -> {
			command(mc, "rubywars reset everything confirm");
			command(mc, "play rubywars");
		});
		then(60, mc -> command(mc, "rubywars start"));
		then(60, mc -> onServer(mc, server -> {
			var id = me(server).getUUID();
			dev.rubymod.game.Goals.add(server, id, "heart", 1);
			dev.rubymod.game.Goals.add(server, id, "ruby10", 6);
			dev.rubymod.game.Goals.add(server, id, "sell100", 40);
			dev.rubymod.game.Goals.add(server, id, "defense5", 2);
			dev.rubymod.game.Goals.add(server, id, "sail", 120);
		}));
		then(40, mc -> mc.gui.setScreen(ResearchScreen.goalsTab()));
		then(30, mc -> shot(mc, "goals-top"));
		then(5, mc -> mc.gui.screen().mouseScrolled(mc.getWindow().getGuiScaledWidth() / 2.0, mc.getWindow().getGuiScaledHeight() / 2.0, 0, -30));
		then(20, mc -> shot(mc, "goals-bottom"));
		then(10, mc -> {
			log("done");
			mc.stop();
		});
	}

	private static void polishScript() {
		then(5, mc -> {
			command(mc, "rubywars reset everything confirm");
			command(mc, "play rubywars");
		});
		then(60, mc -> {
			command(mc, "rubywars start");
			command(mc, "gamemode survival @a");
			command(mc, "time set 1000");
		});
		then(60, mc -> onServer(mc, server -> {
			var p = me(server);
			var level = server.overworld();
			int x = p.getBlockX();
			int z = p.getBlockZ() + 5;
			int y = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
			heartAt = new net.minecraft.core.BlockPos(x, y, z);
			level.setBlockAndUpdate(heartAt, dev.rubymod.registry.ModBlocks.RUBY_HEART.defaultBlockState());
			dev.rubymod.game.Claims.onHeartPlaced(level, p, heartAt);
			p.teleportTo(level, x + 0.5, y, z - 4.5, java.util.Set.<net.minecraft.world.entity.Relative>of(), 0, 25, true);
		}));
		then(30, mc -> shot(mc, "polish-toasts"));
		then(400, mc -> shot(mc, "polish-guide-compact"));
		then(5, mc -> onServer(mc, server -> {
			dev.rubymod.game.Alerts.toast(me(server), "minecraft:nether_star", "Goal done! +★", "Build a Ruby Drill (spend stars: J)", dev.rubymod.game.Alerts.GOLD);
			dev.rubymod.game.Alerts.toast(me(server), "rubymod:ruby_heart", "New Ruby Heart look!", "Frosted Heart (press I to use it)", dev.rubymod.game.Alerts.PURPLE);
		}));
		then(40, mc -> shot(mc, "polish-toast"));
		then(5, mc -> onServer(mc, server -> {
			var level = server.overworld();
			var drill = level.getBlockState(heartAt.offset(0, 0, 3));
			var holder = server.getAdvancements().get(dev.rubymod.RubyMod.id("goals/heart"));
			log("polish: drill {} lit {}; heart goal advancement done {}", drill.getBlock().getName().getString(),
					drill.hasProperty(dev.rubymod.industry.MachineBlock.LIT) && drill.getValue(dev.rubymod.industry.MachineBlock.LIT),
					holder != null && me(server).getAdvancements().getOrStartProgress(holder).isDone());
			// A belt, a ramp up, and a belt at the top, with a cobblestone dropped on the first.
			var b0 = heartAt.offset(-6, 0, 0);
			var east = net.minecraft.core.Direction.EAST;
			level.setBlockAndUpdate(b0, dev.rubymod.registry.ModBlocks.CONVEYOR.defaultBlockState().setValue(dev.rubymod.industry.ConveyorBlock.FACING, east));
			level.setBlockAndUpdate(b0.east(), dev.rubymod.registry.ModBlocks.BELT_RAMP.defaultBlockState().setValue(dev.rubymod.industry.ConveyorBlock.FACING, east));
			level.setBlockAndUpdate(b0.east(2).above(), dev.rubymod.registry.ModBlocks.CONVEYOR.defaultBlockState().setValue(dev.rubymod.industry.ConveyorBlock.FACING, east));
			level.setBlockAndUpdate(b0.east(2), net.minecraft.world.level.block.Blocks.STONE.defaultBlockState());
			level.setBlockAndUpdate(b0.east(3).above(), net.minecraft.world.level.block.Blocks.CHEST.defaultBlockState());
			var drop = new net.minecraft.world.entity.item.ItemEntity(level, b0.getX() + 0.5, b0.getY() + 0.3, b0.getZ() + 0.5,
					new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.COBBLESTONE, 3));
			drop.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
			level.addFreshEntity(drop);
		}));
		then(200, mc -> onServer(mc, server -> {
			var chest = (net.minecraft.world.Container) server.overworld().getBlockEntity(heartAt.offset(-3, 1, 0));
			log("polish: up the belt ramp into the chest at the top: {}", chest == null ? "no chest" : chest.getItem(0));
		}));
		then(5, mc -> mc.gui.setScreen(new RubyMenuScreen()));
		then(20, mc -> shot(mc, "polish-menu"));
		then(5, mc -> mc.gui.setScreen(new SettingsScreen()));
		then(20, mc -> shot(mc, "polish-settings"));
		then(5, mc -> mc.gui.setScreen(new AdminScreen()));
		then(20, mc -> shot(mc, "polish-admin"));
		then(5, mc -> mc.gui.setScreen(null));
		then(5, mc -> onServer(mc, server -> log("polish: to the hub: {}", dev.rubymod.game.Hub.go(me(server), "hub"))));
		then(6, mc -> shot(mc, "polish-fade"));
		then(60, mc -> shot(mc, "polish-hub"));
	}

	/** Every vehicle model side by side (the tank for comparison), boats on a pool, then the Armory's vehicle icons. */
	private static void showroomScript() {
		then(5, mc -> {
			command(mc, "rubywars reset everything confirm");
			command(mc, "play rubywars");
		});
		then(60, mc -> {
			command(mc, "gamemode creative @a");
			command(mc, "time set 1000");
		});
		then(40, mc -> onServer(mc, server -> {
			var p = me(server);
			var level = server.overworld();
			int x = p.getBlockX();
			int z = p.getBlockZ();
			int y = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
			lineAt = new net.minecraft.core.BlockPos(x, y, z);
			for (var q : net.minecraft.core.BlockPos.betweenClosed(x - 14, y - 2, z - 4, x + 14, y - 1, z + 22)) {
				level.setBlockAndUpdate(q, net.minecraft.world.level.block.Blocks.SMOOTH_STONE.defaultBlockState());
			}
			for (var q : net.minecraft.core.BlockPos.betweenClosed(x - 14, y, z - 4, x + 14, y + 8, z + 22)) {
				level.setBlockAndUpdate(q, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
			}
			// A pool for the boats.
			for (var q : net.minecraft.core.BlockPos.betweenClosed(x - 14, y - 1, z + 10, x + 14, y - 1, z + 22)) {
				level.setBlockAndUpdate(q, net.minecraft.world.level.block.Blocks.WATER.defaultBlockState());
			}
			String[][] land = {{"rubymod:tank", "-9"}, {"rubymod:tunnel_borer", "-3"}, {"rubymod:dirt_bike", "2"}, {"rubymod:quad", "5"}, {"rubymod:jeep", "9"}};
			for (String[] v : land) {
				server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(),
						"summon " + v[0] + " " + (x + Integer.parseInt(v[1])) + " " + y + " " + (z + 4) + " {Rotation:[200f,0f]}");
			}
			String[][] sea = {{"rubymod:patrol_boat", "-8"}, {"rubymod:gunboat", "0"}, {"rubymod:landing_craft", "9"}};
			for (String[] v : sea) {
				server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(),
						"summon " + v[0] + " " + (x + Integer.parseInt(v[1])) + " " + (y - 0.4) + " " + (z + 16) + " {Rotation:[160f,0f]}");
			}
			p.teleportTo(level, x + 0.5, y + 3, z - 3.5, java.util.Set.<net.minecraft.world.entity.Relative>of(), 0, 18, true);
			p.getAbilities().flying = true;
			p.onUpdateAbilities();
		}));
		then(80, mc -> shot(mc, "show-land"));
		then(5, mc -> onServer(mc, server -> me(server).teleportTo(server.overworld(), lineAt.getX() + 0.5, lineAt.getY() + 7, lineAt.getZ() + 2.5,
				java.util.Set.<net.minecraft.world.entity.Relative>of(), 0, 30, true)));
		then(40, mc -> shot(mc, "show-sea"));
		then(5, mc -> onServer(mc, server -> me(server).teleportTo(server.overworld(), lineAt.getX() - 2.5, lineAt.getY() + 1.6, lineAt.getZ() + 8.5,
				java.util.Set.<net.minecraft.world.entity.Relative>of(), 160, 12, true)));
		then(40, mc -> shot(mc, "show-close"));
		// The security blocks in a row (after a pause: the world's busy saving just now).
		then(400, mc -> onServer(mc, server -> {
			var level = server.overworld();
			String[] blocks = {"keycard_reader", "laser_tripwire", "monitor", "security_camera", "seismic_sensor", "ruby_bearing", "ruby_piston"};
			for (int i = 0; i < blocks.length; i++) {
				level.setBlockAndUpdate(lineAt.offset(-7 + i * 2, 0, 0), net.minecraft.core.registries.BuiltInRegistries.BLOCK.getValue(
						dev.rubymod.RubyMod.id(blocks[i])).defaultBlockState());
			}
			var door = dev.rubymod.registry.ModBlocks.KEYCARD_DOOR.defaultBlockState();
			level.setBlockAndUpdate(lineAt.offset(7, 0, 0), door);
			level.setBlockAndUpdate(lineAt.offset(7, 1, 0), door.setValue(net.minecraft.world.level.block.DoorBlock.HALF,
					net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER));
			me(server).teleportTo(level, lineAt.getX() + 0.5, lineAt.getY() + 1.2, lineAt.getZ() - 4.5,
					java.util.Set.<net.minecraft.world.entity.Relative>of(), 0, 12, true);
		}));
		then(120, mc -> shot(mc, "show-security"));
		// Icons, in survival so the hotbar shows them, and the flamethrower in hand.
		then(5, mc -> command(mc, "gamemode survival @a"));
		then(10, mc -> onServer(mc, server -> {
			String[] icons = {"flamethrower", "grappling_hook", "night_goggles", "keycard", "fire_bomb", "tunnel_borer", "dirt_bike", "quad", "gunboat"};
			for (int i = 0; i < icons.length; i++) {
				me(server).getInventory().setItem(i, new net.minecraft.world.item.ItemStack(
						net.minecraft.core.registries.BuiltInRegistries.ITEM.getValue(dev.rubymod.RubyMod.id(icons[i]))));
			}
			String[] more = {"patrol_boat", "landing_craft", "keycard_door", "keycard_reader", "laser_tripwire", "monitor", "security_camera", "seismic_sensor",
					"ruby_bearing", "ruby_piston", "belt_loader", "belt_sorter"};
			for (int i = 0; i < more.length; i++) {
				me(server).getInventory().setItem(9 + i, new net.minecraft.world.item.ItemStack(
						net.minecraft.core.registries.BuiltInRegistries.ITEM.getValue(dev.rubymod.RubyMod.id(more[i]))));
			}
			me(server).getInventory().setSelectedSlot(0);
		}));
		then(120, mc -> shot(mc, "show-hand"));
		then(5, mc -> mc.gui.setScreen(new net.minecraft.client.gui.screens.inventory.InventoryScreen(mc.player)));
		then(30, mc -> shot(mc, "show-icons"));
	}

	private static net.minecraft.core.BlockPos lineAt;

	/**
	 * A gold line: a chest of raw gold and coal, a Belt Loader onto a belt, a Belt Sorter sending the coal off to the
	 * furnace's fuel, the gold on round to its top slot, and a Loader taking the ingots on to the Trade Depot.
	 */
	private static void goldLineScript() {
		then(5, mc -> {
			command(mc, "rubywars reset everything confirm");
			command(mc, "play rubywars");
		});
		then(60, mc -> {
			command(mc, "gamemode creative @a");
			command(mc, "time set 1000");
		});
		then(40, mc -> onServer(mc, server -> {
			var p = me(server);
			var level = server.overworld();
			int x = p.getBlockX() + 2;
			int z = p.getBlockZ() - 2;
			int y = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
			lineAt = new net.minecraft.core.BlockPos(x, y, z);
			for (var q : net.minecraft.core.BlockPos.betweenClosed(x - 2, y - 1, z - 5, x + 7, y - 1, z + 2)) {
				level.setBlockAndUpdate(q, net.minecraft.world.level.block.Blocks.SMOOTH_STONE.defaultBlockState());
			}
			for (var q : net.minecraft.core.BlockPos.betweenClosed(x - 2, y, z - 5, x + 7, y + 4, z + 2)) {
				level.setBlockAndUpdate(q, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
			}
			var E = net.minecraft.core.Direction.EAST;
			var N = net.minecraft.core.Direction.NORTH;
			var W = net.minecraft.core.Direction.WEST;
			java.util.function.BiConsumer<net.minecraft.core.BlockPos, net.minecraft.core.Direction> belt = (q, d) -> level.setBlockAndUpdate(q,
					dev.rubymod.registry.ModBlocks.CONVEYOR.defaultBlockState().setValue(dev.rubymod.industry.ConveyorBlock.FACING, d));
			// The chest, and a Loader taking anything out of it.
			level.setBlockAndUpdate(lineAt, net.minecraft.world.level.block.Blocks.CHEST.defaultBlockState());
			var chest = (net.minecraft.world.Container) level.getBlockEntity(lineAt);
			chest.setItem(0, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.RAW_GOLD, 12));
			chest.setItem(1, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.COAL, 4));
			level.setBlockAndUpdate(lineAt.east(), dev.rubymod.registry.ModBlocks.BELT_LOADER.defaultBlockState().setValue(dev.rubymod.industry.BeltLoaderBlock.FACING, E));
			belt.accept(lineAt.east(2), E);
			// The Sorter: coal turns left (north) to the furnace's fuel; the gold goes on round to its top... side.
			level.setBlockAndUpdate(lineAt.east(3), dev.rubymod.registry.ModBlocks.BELT_SORTER.defaultBlockState().setValue(dev.rubymod.industry.ConveyorBlock.FACING, E));
			((dev.rubymod.industry.FilterBlockEntity) level.getBlockEntity(lineAt.east(3))).setFilter(new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.COAL));
			belt.accept(lineAt.east(3).north(), N);
			var furnacePos = lineAt.east(3).north(2);
			level.setBlockAndUpdate(furnacePos, net.minecraft.world.level.block.Blocks.FURNACE.defaultBlockState());
			belt.accept(lineAt.east(4), N);
			belt.accept(lineAt.east(4).north(), N);
			belt.accept(lineAt.east(4).north(2), W);
			// Ingots out the other side, on to the Trade Depot.
			level.setBlockAndUpdate(furnacePos.west(), dev.rubymod.registry.ModBlocks.BELT_LOADER.defaultBlockState().setValue(dev.rubymod.industry.BeltLoaderBlock.FACING, W));
			belt.accept(furnacePos.west(2), W);
			var depotPos = furnacePos.west(3);
			level.setBlockAndUpdate(depotPos, dev.rubymod.registry.ModBlocks.TRADE_DEPOT.defaultBlockState());
			((dev.rubymod.industry.MachineBlockEntity) level.getBlockEntity(depotPos)).setOwner(p.getUUID());
			p.teleportTo(level, x + 2.5, y + 5, z + 3.5, java.util.Set.<net.minecraft.world.entity.Relative>of(), 180, 55, true);
			p.getAbilities().flying = true;
			p.onUpdateAbilities();
			log("gold: line built at {}; bank {}", lineAt, dev.rubymod.industry.Grid.milliRubies(p.getUUID()));
		}));
		then(200, mc -> shot(mc, "gold-line-running"));
		then(1400, mc -> onServer(mc, server -> {
			var level = server.overworld();
			var chest = (net.minecraft.world.Container) level.getBlockEntity(lineAt);
			var furnace = (net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity) level.getBlockEntity(lineAt.east(3).north(2));
			log("gold: after 80 s: chest {} / {}, furnace in {} fuel {} out {}, bank {} milli-rubies", chest.getItem(0), chest.getItem(1), furnace.getItem(0),
					furnace.getItem(1), furnace.getItem(2), dev.rubymod.industry.Grid.milliRubies(me(server).getUUID()));
		}));
		then(5, mc -> shot(mc, "gold-line-later"));
		// The Trade Depot's screen: the next-ruby bar, with a preview of what's in your hand.
		then(5, mc -> onServer(mc, server -> {
			var p = me(server);
			p.getInventory().setItem(0, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.GOLD_INGOT, 16));
			p.openMenu((dev.rubymod.industry.MachineBlockEntity) server.overworld().getBlockEntity(lineAt.east(3).north(2).west(3)));
		}));
		then(30, mc -> shot(mc, "gold-depot-screen"));
		then(5, mc -> {
			if (mc.gui.screen() instanceof MachineScreen screen) {
				// Pick up the ingots: the bar shows what they'd make.
				mc.gameMode.handleContainerInput(screen.getMenu().containerId, 9 + 27, 0, net.minecraft.world.inventory.ContainerInput.PICKUP, mc.player);
			}
		});
		then(15, mc -> shot(mc, "gold-depot-preview"));
	}

	private static volatile int soloSpot;
	private static final java.util.UUID SOLO_RIVAL_2 = java.util.UUID.fromString("00000000-0000-0000-0000-00000000005b");
	private static final java.util.UUID SOLO_RIVAL = java.util.UUID.fromString("00000000-0000-0000-0000-00000000005a");
	private static Object lastScreen;
	private static net.minecraft.core.BlockPos drillAt;
	private static long bankBefore;

	/** Armory pages (research locks), a backpack, a War Grave after dying. */
	private static void gearScript() {
		then(5, mc -> {
			command(mc, "rubywars reset confirm");
			command(mc, "rubywars start");
			command(mc, "gamemode survival @a");
			command(mc, "give @a rubymod:field_pack");
			command(mc, "give @a rubymod:ruby 20");
			command(mc, "give @a rubymod:arr_rifle");
		});
		for (int page = 0; page < 4; page++) {
			int p = page;
			then(15, mc -> {
				IntegratedServer server = mc.getSingleplayerServer();
				server.execute(() -> Shop.open(server.getPlayerList().getPlayers().get(0), p));
			});
			then(10, mc -> {
				if (mc.gui.screen() instanceof ArmoryScreen armory) {
					armory.selected = p == 0 ? 1 : 0;
				}
			});
			then(5, mc -> shot(mc, "gear-armory-" + p));
			then(2, mc -> mc.player.closeContainer());
		}
		then(5, mc -> {
			int slot = mc.player.getInventory().findSlotMatchingItem(new net.minecraft.world.item.ItemStack(dev.rubymod.registry.ModItems.FIELD_PACK));
			if (slot >= 0 && slot < 9) {
				mc.player.getInventory().setSelectedSlot(slot);
			}
		});
		then(5, mc -> mc.gameMode.useItem(mc.player, net.minecraft.world.InteractionHand.MAIN_HAND));
		then(15, mc -> shot(mc, "gear-backpack"));
		then(2, mc -> mc.player.closeContainer());
		then(2, mc -> command(mc, "effect clear @a"));
		then(2, mc -> {
			IntegratedServer server = mc.getSingleplayerServer();
			server.execute(() -> server.getPlayerList().getPlayers().get(0).setHealth(4.0F));
		});
		then(10, mc -> shot(mc, "gear-lowhealth"));
		then(2, mc -> {
			command(mc, "gamerule keep_inventory false");
			command(mc, "gamerule keepInventory false");
		});
		then(5, mc -> {
			IntegratedServer server = mc.getSingleplayerServer();
			server.execute(() -> {
				var player = server.getPlayerList().getPlayers().get(0);
				player.hurtServer(player.level(), player.damageSources().genericKill(), 1000.0F);
				log("player dead: {}", player.isDeadOrDying());
			});
		});
		then(10, mc -> {
			ClientState.lastDeath = new Payloads.KillFeed("Raven", mc.player.getName().getString(), "Longshot Sniper", true);
			ClientState.lastDeathAt = System.currentTimeMillis();
		});
		then(25, mc -> shot(mc, "gear-deathscreen"));
		then(5, mc -> {
			if (mc.player.isDeadOrDying()) {
				mc.player.respawn();
			}
		});
		then(40, mc -> {
			IntegratedServer server = mc.getSingleplayerServer();
			server.execute(() -> {
				var player = server.getPlayerList().getPlayers().get(0);
				log("grave block: {}", player.level().getBlockState(new net.minecraft.core.BlockPos(0, -61, 0)));
				player.teleportTo(0.5, -61, -2.5);
				player.setYRot(0);
				player.setXRot(35);
			});
		});
		then(20, mc -> shot(mc, "gear-grave"));
	}

	/** Rifle fire into a stone wall: debris, sparks, bullet holes. */
	private static void impactScript() {
		then(5, mc -> {
			command(mc, "execute as @p at @s run tp @s ~ ~ ~ 180 0");
			command(mc, "execute at @p run fill ~-3 ~ ~-6 ~3 ~3 ~-6 minecraft:stone_bricks");
			command(mc, "give @a rubymod:arr_rifle");
			command(mc, "give @a rubymod:heavy_ammo 64");
		});
		then(10, mc -> mc.player.getInventory().setSelectedSlot(0));
		for (int i = 0; i < 12; i++) {
			int n = i;
			then(4, mc -> {
				mc.player.setYRot(180 + (n % 4 - 1.5F) * 6);
				mc.player.setXRot((n / 4 - 1) * 6);
				ClientPlayNetworking.send(new Payloads.Fire());
			});
		}
		then(1, mc -> shot(mc, "impact-firing"));
		then(20, mc -> {
			mc.player.setYRot(180);
			mc.player.setXRot(0);
		});
		then(10, mc -> shot(mc, "impact-holes"));
	}

	/** A guard told to follow keeps up as the player walks off. */
	private static void followScript() {
		then(5, mc -> {
			IntegratedServer server = mc.getSingleplayerServer();
			server.execute(() -> {
				var player = server.getPlayerList().getPlayers().get(0);
				var guard = dev.rubymod.entity.SoldierEntity.guard(player.level(), player, player.blockPosition().offset(2, 0, 0), 0);
				player.level().addFreshEntity(guard);
				guard.interact(player, net.minecraft.world.InteractionHand.MAIN_HAND, guard.position());
				log("guard following: {}", guard.following());
			});
		});
		for (int step = 1; step <= 3; step++) {
			int n = step;
			then(10, mc -> command(mc, "execute as @p at @s run tp @s ~ ~ ~" + 8 + " 0 0"));
			then(100, mc -> {
				IntegratedServer server = mc.getSingleplayerServer();
				server.execute(() -> {
					var player = server.getPlayerList().getPlayers().get(0);
					for (var gd : player.level().getEntitiesOfClass(dev.rubymod.entity.SoldierEntity.class, player.getBoundingBox().inflate(80))) {
						log("step {}: guard {} blocks away", n, Math.round(gd.distanceTo(player)));
					}
				});
			});
		}
		then(5, mc -> shot(mc, "follow"));
	}

	/** Autopilot bombing run: level the bomber, look down at a tank, release when IN REACH, check the hit. */
	private static void bombRunScript() {
		then(5, mc -> {
			command(mc, "rubywars phase war");
			command(mc, "execute as @p at @s run tp @s ~ ~ ~ 0 0");
			command(mc, "execute at @p run summon rubymod:tank ~ ~ ~70 {Rotation:[0f,0f]}");
			command(mc, "execute at @p run summon rubymod:bomber ~ ~50 ~-60 {Rotation:[0f,0f]}");
		});
		then(5, mc -> command(mc, "ride @p mount @e[type=rubymod:bomber,limit=1,sort=nearest]"));
		then(5, mc -> {
			var a = aircraft(mc);
			if (a == null) {
				log("FAIL: could not board the bomber");
				return;
			}
			a.launch(2.4);
			mc.options.keyUp.setDown(true);
			mc.player.setYRot(0);
			mc.player.setXRot(0);
			for (var e : mc.level.entitiesForRendering()) {
				if (e instanceof dev.rubymod.entity.VehicleEntity v) {
					track = v;
				}
			}
		});
		then(4, mc -> {
			Vehicles.toggleAutopilot(mc);
			log("autopilot {} at altitude {}", Vehicles.autopilot, Math.round(Vehicles.autopilotAltitude));
		});
		// Every few ticks: look at the tank; drop when the HUD says it's in reach.
		for (int i = 0; i < 60; i++) {
			int n = i;
			then(3, mc -> {
				var a = aircraft(mc);
				if (a == null || track == null) {
					return;
				}
				Vec3 rel = track.position().subtract(mc.player.getEyePosition());
				float yaw = (float) Math.toDegrees(Math.atan2(-rel.x, rel.z));
				float pitch = (float) -Math.toDegrees(Math.atan2(rel.y, Math.hypot(rel.x, rel.z)));
				Vehicles.freeYaw = net.minecraft.util.Mth.wrapDegrees(yaw - mc.player.getYRot());
				Vehicles.freePitch = Math.min(89.0F, pitch - mc.player.getXRot());
				Vec3 t = Targeting.aimPoint;
				Vec3 impact = Targeting.bombImpact;
				if (t != null && impact != null) {
					double alt = Math.max(1.0, a.getY() - t.y);
					double fall = Math.sqrt(2.0 * alt / 0.08);
					double reach = 0.5 * dev.rubymod.entity.BombEntity.MAX_STEER * fall * fall * 0.55 + 4.0;
					double miss = Math.hypot(impact.x - t.x, impact.z - t.z);
					if (n % 5 == 0) {
						log("t{} alt {} miss {} reach {} pitch {} plane pitch {} speed {} y {} ap {}", n, Math.round(alt), Math.round(miss), Math.round(reach),
								Math.round(mc.player.getXRot()), Math.round(a.getXRot()), Math.round(a.speed() * 72), Math.round(a.getY()), Vehicles.autopilot);
					}
					if (miss <= reach && a.ammo(dev.rubymod.entity.AircraftType.Weapon.BOMBS) > 0 && n % 2 == 0 && dropped < 3) {
						if (dropped == 0) {
							shot(mc, "bombrun-release");
						}
						dropped++;
						Trigger.fireAircraft(dev.rubymod.entity.AircraftType.Weapon.BOMBS);
					}
				}
			});
		}
		then(60, mc -> {
			log("bomb run: dropped {}, tank {}", dropped, track == null ? "none" : track.isAlive()
					? "alive, hp " + ((net.minecraft.world.entity.LivingEntity) track).getHealth() : "destroyed");
			mc.options.keyUp.setDown(false);
		});
	}

	private static net.fabricmc.fabric.api.entity.FakePlayer opponent;

	/** Fake opponent "Sibling" on the server, created once. */
	private static void startDuel(Minecraft mc, dev.rubymod.game.Duels.Mode mode, int kills) {
		IntegratedServer server = mc.getSingleplayerServer();
		server.execute(() -> {
			var p = server.getPlayerList().getPlayers().get(0);
			if (opponent == null) {
				opponent = net.fabricmc.fabric.api.entity.FakePlayer.get(p.level(),
						new com.mojang.authlib.GameProfile(java.util.UUID.fromString("00000000-0000-0000-0000-0000000051b1"), "Sibling"));
			}
			dev.rubymod.game.Duels.startForTest(p, opponent, mode, kills);
		});
	}

	private static void killOpponent(Minecraft mc) {
		IntegratedServer server = mc.getSingleplayerServer();
		server.execute(() -> {
			var p = server.getPlayerList().getPlayers().get(0);
			dev.rubymod.game.Duels.onDeath(opponent, p.damageSources().playerAttack(p));
		});
	}

	private static void overview(Minecraft mc, int height, int back) {
		IntegratedServer server = mc.getSingleplayerServer();
		server.execute(() -> {
			var p = server.getPlayerList().getPlayers().get(0);
			p.stopRiding();
			p.setGameMode(net.minecraft.world.level.GameType.SPECTATOR);
			double cx = Math.round(p.getX() / 5000.0) * 5000.0;
			p.teleportTo((net.minecraft.server.level.ServerLevel) p.level(), cx, 65 + height, -back, java.util.Set.of(), 0, 35, true);
		});
	}

	private static void duelScript() {
		then(5, mc -> {
			command(mc, "give @p rubymod:ruby 7");
			startDuel(mc, dev.rubymod.game.Duels.Mode.GUNS, 2);
		});
		then(60, mc -> {
			log("duel guns: dim {} gamemode {} rifle {} ruby {} y {}", mc.player.level().dimension().identifier(), mc.gameMode.getPlayerMode(),
					mc.player.getInventory().countItem(dev.rubymod.registry.ModItems.ARR_RIFLE), mc.player.getInventory().countItem(dev.rubymod.registry.ModItems.RUBY),
					Math.round(mc.player.getY()));
			shot(mc, "duel-guns-spawn");
		});
		then(5, mc -> killOpponent(mc));
		then(10, mc -> shot(mc, "duel-guns-plus1"));
		then(40, mc -> command(mc, "kill @p"));
		then(10, mc -> {
			log("duel after real death: gamemode {} alive {} health {}", mc.gameMode.getPlayerMode(), mc.player.isAlive(), mc.player.getHealth());
			shot(mc, "duel-guns-killed");
		});
		then(70, mc -> log("duel respawned: gamemode {} rifle {} pos {}", mc.gameMode.getPlayerMode(),
				mc.player.getInventory().countItem(dev.rubymod.registry.ModItems.ARR_RIFLE), mc.player.blockPosition()));
		then(5, mc -> overview(mc, 22, 44));
		then(40, mc -> shot(mc, "duel-guns-overview"));
		then(5, mc -> killOpponent(mc));
		then(10, mc -> shot(mc, "duel-guns-victory"));
		then(110, mc -> log("duel over: dim {} gamemode {} ruby {} rifle {}", mc.player.level().dimension().identifier(), mc.gameMode.getPlayerMode(),
				mc.player.getInventory().countItem(dev.rubymod.registry.ModItems.RUBY), mc.player.getInventory().countItem(dev.rubymod.registry.ModItems.ARR_RIFLE)));

		then(10, mc -> startDuel(mc, dev.rubymod.game.Duels.Mode.VEHICLES, 10));
		then(80, mc -> {
			log("duel vehicles: riding {}", mc.player.getVehicle());
			shot(mc, "duel-vehicles-spawn");
			mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
		});
		then(15, mc -> shot(mc, "duel-vehicles-third"));
		then(5, mc -> {
			mc.options.setCameraType(CameraType.FIRST_PERSON);
			overview(mc, 45, 160);
		});
		then(60, mc -> shot(mc, "duel-vehicles-overview"));
		then(5, mc -> command(mc, "execute as @p run duel leave"));
		then(20, mc -> log("duel left: dim {} ruby {}", mc.player.level().dimension().identifier(), mc.player.getInventory().countItem(dev.rubymod.registry.ModItems.RUBY)));

		then(10, mc -> startDuel(mc, dev.rubymod.game.Duels.Mode.PLANES, 10));
		then(80, mc -> {
			log("duel planes: riding {}", mc.player.getVehicle());
			shot(mc, "duel-planes-spawn");
			mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
		});
		then(15, mc -> shot(mc, "duel-planes-third"));
		then(5, mc -> {
			mc.options.setCameraType(CameraType.FIRST_PERSON);
			overview(mc, 30, 330);
		});
		then(60, mc -> shot(mc, "duel-planes-overview"));
		then(5, mc -> command(mc, "execute as @p run duel leave"));
		then(20, mc -> {
			log("duel left planes: dim {} ruby {} gamemode {}", mc.player.level().dimension().identifier(),
					mc.player.getInventory().countItem(dev.rubymod.registry.ModItems.RUBY), mc.gameMode.getPlayerMode());
			command(mc, "execute as @p run duel");
		});
		then(20, mc -> shot(mc, "duel-help"));
	}

	private static int dropped;
	private static boolean botShotKillcam;

	private static String botScore(Minecraft mc) {
		IntegratedServer server = mc.getSingleplayerServer();
		var p = server.getPlayerList().getPlayers().get(0);
		return String.valueOf(dev.rubymod.game.Duels.score(p));
	}
	private static double heliY;
	private static float heliHp;

	private static void tourScript() {
		then(5, mc -> {
			command(mc, "rubywars reset confirm");
			command(mc, "rubywars start");
			String[] blocks = {"ruby_block", "ruby_ore", "deepslate_ruby_ore", "ruby_heart", "armory", "sandbags", "concrete_wall",
					"reinforced_concrete", "sentry_turret", "missile_interceptor", "radar_station", "alarm_block", "mortar", "missile_silo",
					"landmine", "barbed_wire"};
			for (int i = 0; i < blocks.length; i++) {
				command(mc, "execute at @p run setblock ~" + (i - 4) + " ~ ~5 rubymod:" + blocks[i]);
			}
		});
		then(20, mc -> shot(mc, "tour-blocks"));
		then(5, mc -> {
			command(mc, "rubywars phase war");
			IntegratedServer server = mc.getSingleplayerServer();
			server.execute(() -> Shop.open(server.getPlayerList().getPlayers().get(0), 0));
		});
		then(25, mc -> shot(mc, "tour-armory"));
		then(5, mc -> mc.player.closeContainer());
		then(5, mc -> {
			command(mc, "execute as @p run rubywars kit");
			mc.player.getInventory().setSelectedSlot(1);
		});
		then(10, mc -> mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT));
		then(15, mc -> shot(mc, "tour-kit-armor"));
		then(2, mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
	}

	private static void vehiclesScript() {
		then(5, mc -> {
			command(mc, "execute as @p at @s run tp @s ~ ~ ~ 180 15");
			command(mc, "execute at @p run summon rubymod:tank ~-5 ~ ~-10 {Rotation:[150f,0f]}");
			command(mc, "execute at @p run summon rubymod:jeep ~5 ~ ~-9 {Rotation:[210f,0f]}");
		});
		then(20, mc -> shot(mc, "vehicles-front"));
		then(2, mc -> command(mc, "execute as @p at @s run tp @s ~-14 ~4 ~-6 -125 20"));
		then(15, mc -> shot(mc, "vehicles-side"));
		then(2, mc -> {
			mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
			command(mc, "ride @p mount @e[type=rubymod:tank,limit=1,sort=nearest]");
		});
		then(10, mc -> {
			if (mc.player.getVehicle() == null) {
				log("FAIL: could not mount the tank");
				return;
			}
			start = mc.player.getVehicle().position();
			mc.options.keyUp.setDown(true);
			mc.player.setYRot(mc.player.getYRot() + 60);
		});
		then(40, mc -> {
			mc.options.keyUp.setDown(false);
			if (mc.player.getVehicle() != null && start != null) {
				log("tank drove {} blocks", String.format("%.1f", mc.player.getVehicle().position().distanceTo(start)));
			}
		});
		then(15, mc -> shot(mc, "vehicles-turret-aim"));
		then(2, mc -> ClientPlayNetworking.send(new Payloads.VehicleFire()));
		then(3, mc -> shot(mc, "vehicles-tank-firing"));
		then(30, mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
		then(10, mc -> shot(mc, "vehicles-tank-first-person"));
		then(15, mc -> command(mc, "ride @p dismount"));
		then(10, mc -> command(mc, "ride @p mount @e[type=rubymod:jeep,limit=1,sort=nearest]"));
		then(5, mc -> {
			mc.player.setXRot(5);
			mc.player.setYRot(mc.player.getVehicle() != null ? mc.player.getVehicle().getYRot() : 0);
		});
		then(20, mc -> {
			log("jeep eye {} above jeep, local {}, jeep yaw {}, player yaw {}", String.format("%.2f", mc.player.getEyeY() - mc.player.getVehicle().getY()),
					mc.player.position().subtract(mc.player.getVehicle().position()), mc.player.getVehicle().getYRot(), mc.player.getYRot());
			shot(mc, "vehicles-jeep-first-person");
		});
		then(2, mc -> mc.player.setYRot(mc.player.getYRot() + 180));
		then(5, mc -> shot(mc, "vehicles-jeep-first-person-b"));
		then(5, mc -> command(mc, "ride @p dismount"));

		then(40, mc -> {
			mc.options.setCameraType(CameraType.FIRST_PERSON);
			command(mc, "kill @e[type=rubymod:tank]");
			command(mc, "kill @e[type=rubymod:jeep]");
		});
		// Air strike flyover over a spot ahead of the player.
		then(20, mc -> {
			IntegratedServer server = mc.getSingleplayerServer();
			server.execute(() -> {
				var player = server.getPlayerList().getPlayers().get(0);
				var level = (net.minecraft.server.level.ServerLevel) player.level();
				Vec3 target = player.position().add(0, 0, 22);
				level.addFreshEntity(dev.rubymod.entity.AircraftEntity.airStrike(level, player, target, 90.0F));
			});
			command(mc, "execute as @p at @s run tp @s ~ ~ ~-8 0 -10");
		});
		then(40, mc -> shot(mc, "airstrike-flyover"));
		then(25, mc -> shot(mc, "airstrike-impact"));
		then(2, mc -> mc.options.setCameraType(CameraType.FIRST_PERSON));
	}

	private static Vec3 origin;

	/** Teleport relative to the training ground origin (the spawn point). */
	private static void tpTo(Minecraft mc, double dx, double dy, double dz, float yaw, float pitch) {
		command(mc, String.format(java.util.Locale.ROOT, "tp @p %.2f %.2f %.2f %.1f %.1f", origin.x + dx, origin.y + dy, origin.z + dz, yaw, pitch));
	}

	/** Tour of the training world built by /rubywars training (run in the "Ruby Wars Training" save). */
	private static void trainingScript() {
		then(0, mc -> {
			var level = mc.getSingleplayerServer().overworld();
			origin = net.minecraft.world.phys.Vec3.atBottomCenterOf(level.getRespawnData().pos());
			command(mc, "gamemode creative @a");
			log("training origin {}", origin);
		});
		then(10, mc -> tpTo(mc, 0, 14, -22, 0, 25));
		then(30, mc -> shot(mc, "training-overview"));
		then(2, mc -> tpTo(mc, 30, 40, -50, 20, 22));
		then(30, mc -> shot(mc, "training-overview-high"));
		// Gun range: stand on the firing line, shoot a 10 m target with the rifle.
		then(2, mc -> {
			tpTo(mc, -40.5, 0, -3, 0, 2);
			command(mc, "clear @a");
			command(mc, "give @a rubymod:arr_rifle");
			command(mc, "give @a rubymod:heavy_ammo 64");
			command(mc, "give @a rubymod:service_pistol");
			command(mc, "give @a rubymod:light_ammo 64");
		});
		then(30, mc -> {
			shot(mc, "training-gunrange");
			mc.player.getInventory().setSelectedSlot(0);
			command(mc, "gamemode survival @a");
		});
		then(5, mc -> ClientPlayNetworking.send(new Payloads.Reload()));
		then(50, mc -> {
			// Aim at the nearest dummy's chest.
			for (var e : mc.level.entitiesForRendering()) {
				if (e instanceof dev.rubymod.entity.TargetDummyEntity && e.distanceTo(mc.player) < 16) {
					track = e;
				}
			}
			log("gun range target: {}", track == null ? "none" : track.position());
		});
		for (int i = 0; i < 4; i++) {
			then(5, mc -> ClientPlayNetworking.send(new Payloads.Fire()));
		}
		then(10, mc -> {
			log("dummy label after 4 shots: {}", track == null ? "-" : track.getCustomName().getString());
			track = null;
		});
		then(5, mc -> shot(mc, "training-dummy-hit"));
		// Block damage walls: pistol into the dirt and planks.
		then(5, mc -> {
			tpTo(mc, -61.5, 0, 12, 180, -8);
			mc.player.getInventory().setSelectedSlot(2);
		});
		then(10, mc -> ClientPlayNetworking.send(new Payloads.Reload()));
		then(40, mc -> mc.player.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, new Vec3(origin.x - 62.5, origin.y + 1.5, origin.z + 20.5)));
		then(3, mc -> ClientPlayNetworking.send(new Payloads.Fire()));
		then(8, mc -> ClientPlayNetworking.send(new Payloads.Fire()));
		then(8, mc -> shot(mc, "training-wall-cracked"));
		then(8, mc -> ClientPlayNetworking.send(new Payloads.Fire()));
		then(10, mc -> {
			var pos = net.minecraft.core.BlockPos.containing(origin.x - 62.5, origin.y + 1.5, origin.z + 20.5);
			log("dirt wall block after 3 pistol hits: {}", mc.level.getBlockState(pos));
			shot(mc, "training-wall-holed");
			command(mc, "gamemode creative @a");
		});
		then(5, mc -> tpTo(mc, 37, 6, -14, 0, 20));
		then(30, mc -> shot(mc, "training-vehicle-yard"));
		then(2, mc -> tpTo(mc, 4, 8, 92, -60, 18));
		then(30, mc -> shot(mc, "training-apron"));
		then(2, mc -> tpTo(mc, 40, 25, 225, 0, 35));
		then(30, mc -> shot(mc, "training-bombing-range"));
		// Taxi the parked fighter to the runway and take off.
		then(2, mc -> tpTo(mc, 16, 0, 106, 180, 10));
		then(20, mc -> command(mc, "ride @p mount @e[type=rubymod:fighter_jet,limit=1,sort=nearest]"));
		then(10, mc -> {
			var a = aircraft(mc);
			if (a == null) {
				log("FAIL: could not board the parked fighter");
				return;
			}
			runwayStart = a.position();
			mc.player.setYRot(90);
			mc.player.setXRot(0);
			mc.options.keyUp.setDown(true);
		});
		then(12, mc -> mc.options.keyUp.setDown(false));
		then(60, mc -> {
			var a = aircraft(mc);
			if (a != null) {
				log("taxi: moved {} blocks, speed {} km/h, heading {}", String.format("%.1f", a.position().distanceTo(runwayStart)),
						Math.round(a.speed() * 72), Math.round(a.getYRot()));
				shot(mc, "training-taxi");
			}
		});
		// Turn onto the runway centerline (left turn toward south) with the A key.
		then(2, mc -> mc.options.keyLeft.setDown(true));
		then(30, mc -> {
			mc.options.keyLeft.setDown(false);
			var a = aircraft(mc);
			if (a != null) {
				log("after steering left: heading {}, at x {} z {}", Math.round(a.getYRot()), String.format("%.1f", a.getX() - origin.x),
						String.format("%.1f", a.getZ() - origin.z));
			}
		});
		then(40, mc -> {
			var a = aircraft(mc);
			if (a != null) {
				log("rolling: heading {}, speed {} km/h, at x {} z {}", Math.round(a.getYRot()), Math.round(a.speed() * 72),
						String.format("%.1f", a.getX() - origin.x), String.format("%.1f", a.getZ() - origin.z));
			}
			mc.options.keyDown.setDown(true); // Brake to a stop.
		});
		then(60, mc -> {
			mc.options.keyDown.setDown(false);
			var a = aircraft(mc);
			if (a != null) {
				log("after braking: speed {} km/h", Math.round(a.speed() * 72));
			}
			command(mc, "ride @p dismount");
		});
		then(10, mc -> shot(mc, "training-after-taxi"));
	}

	/** The training world's Industry Yard: the yard, the Constructor at work, and machine screens. */
	private static void yardScript() {
		then(0, mc -> {
			var level = mc.getSingleplayerServer().overworld();
			origin = Vec3.atBottomCenterOf(level.getRespawnData().pos());
			command(mc, "gamemode creative @a");
		});
		then(5, mc -> command(mc, String.format(java.util.Locale.ROOT, "tp @p %.1f %.1f %.1f facing %.1f %.1f %.1f", origin.x, origin.y + 9,
				origin.z - 6, origin.x, origin.y, origin.z - 26)));
		then(1, mc -> mc.player.getAbilities().flying = true);
		then(30, mc -> shot(mc, "yard-overview"));
		then(2, mc -> command(mc, String.format(java.util.Locale.ROOT, "tp @p %.1f %.1f %.1f facing %.1f %.1f %.1f", origin.x, origin.y + 7,
				origin.z - 32, origin.x, origin.y + 2, origin.z - 44)));
		then(1, mc -> mc.player.getAbilities().flying = true);
		then(30, mc -> shot(mc, "yard-north"));
		then(2, mc -> command(mc, String.format(java.util.Locale.ROOT, "tp @p %.1f %.1f %.1f facing %.1f %.1f %.1f", origin.x - 11, origin.y + 3,
				origin.z - 19, origin.x - 11, origin.y, origin.z - 24)));
		then(1, mc -> mc.player.getAbilities().flying = true);
		then(25, mc -> shot(mc, "yard-ore-line"));
		then(2, mc -> command(mc, String.format(java.util.Locale.ROOT, "tp @p %.1f %.1f %.1f facing %.1f %.1f %.1f", origin.x + 22, origin.y + 6,
				origin.z - 22, origin.x + 16, origin.y, origin.z - 29)));
		then(1, mc -> mc.player.getAbilities().flying = true);
		then(240, mc -> shot(mc, "yard-constructor-building"));
		then(200, mc -> command(mc, String.format(java.util.Locale.ROOT, "tp @p %.1f %.1f %.1f facing %.1f %.1f %.1f", origin.x - 11, origin.y + 2,
				origin.z - 21, origin.x - 11, origin.y, origin.z - 24)));
		for (int i = 0; i < 4; i++) {
			then(i == 0 ? 5 : 100, mc -> {
				IntegratedServer server = mc.getSingleplayerServer();
				server.execute(() -> {
					var level = server.overworld();
					StringBuilder sb = new StringBuilder();
					for (int x : new int[] {-15, -14, -9}) {
						if (level.getBlockEntity(net.minecraft.core.BlockPos.containing(origin.x + x, origin.y, origin.z - 24))
								instanceof dev.rubymod.industry.MachineBlockEntity be) {
							sb.append(be.kind()).append('[');
							for (int k = 0; k < be.getContainerSize(); k++) {
								if (!be.getItem(k).isEmpty()) {
									sb.append(be.getItem(k)).append(' ');
								}
							}
							sb.append("] ");
						}
					}
					var items = level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
							new net.minecraft.world.phys.AABB(origin.x - 16, origin.y - 1, origin.z - 26, origin.x - 8, origin.y + 2, origin.z - 22));
					sb.append("items on belt: ");
					items.forEach(it -> sb.append(it.getItem()).append(String.format(java.util.Locale.ROOT, "@%.1f ", it.getX() - origin.x)));
					sb.append(" bank ").append(dev.rubymod.industry.Grid.milliRubies(new java.util.UUID(0, 0)));
					log("ore line: {}", sb);
				});
			});
		}
		then(5, mc -> shot(mc, "yard-conveyor"));
		for (int[] m : new int[][] {{16, -24}, {-6, -24}, {-9, -24}, {-30, -24}, {-15, -24}}) {
			then(5, mc -> {
				command(mc, String.format(java.util.Locale.ROOT, "tp @p %.1f %.1f %.1f", origin.x + m[0], origin.y, origin.z + m[1] + 2.5));
				IntegratedServer server = mc.getSingleplayerServer();
				server.execute(() -> {
					var p = server.getPlayerList().getPlayers().get(0);
					var pos = net.minecraft.core.BlockPos.containing(origin.x + m[0], origin.y, origin.z + m[1]);
					if (p.level().getBlockEntity(pos) instanceof dev.rubymod.industry.MachineBlockEntity be) {
						p.openMenu(be);
					} else {
						log("no machine at {}", pos);
					}
				});
			});
			then(20, mc -> shot(mc, "yard-screen-" + m[0]));
			then(2, mc -> mc.player.closeContainer());
		}
	}

	/** The industry machines, their screen, the Heavy AA Gun, and the Architect's Wand. */
	private static void industryScript() {
		String[] machines = {"combustion_generator", "solar_panel", "battery", "ruby_drill", "ore_refinery", "ammo_factory", "trade_depot",
				"vault", "shield_generator", "point_defense", "constructor"};
		then(5, mc -> {
			origin = mc.player.position();
			command(mc, "gamemode creative @a");
			command(mc, "execute at @p run fill ~-12 ~ ~-4 ~24 ~12 ~20 minecraft:air");
			command(mc, "execute at @p run fill ~-12 ~-1 ~-4 ~24 ~-1 ~20 minecraft:smooth_stone");
			for (int i = 0; i < machines.length; i++) {
				command(mc, String.format(java.util.Locale.ROOT, "setblock %d %d %d rubymod:%s[facing=north]", (int) Math.floor(origin.x) - 5 + i * 2,
						(int) Math.floor(origin.y), (int) Math.floor(origin.z) + 6, machines[i]));
			}
		});
		then(10, mc -> command(mc, String.format(java.util.Locale.ROOT, "tp @p %.1f %.1f %.1f facing %.1f %.1f %.1f", origin.x + 5, origin.y + 3,
				origin.z - 2, origin.x + 5, origin.y + 0.5, origin.z + 6.5)));
		then(1, mc -> mc.player.getAbilities().flying = true);
		then(25, mc -> shot(mc, "industry-machines"));
		then(2, mc -> command(mc, String.format(java.util.Locale.ROOT, "tp @p %.1f %.1f %.1f facing %.1f %.1f %.1f", origin.x - 3, origin.y + 1.5,
				origin.z + 3, origin.x - 1, origin.y + 0.5, origin.z + 6.5)));
		then(1, mc -> mc.player.getAbilities().flying = true);
		then(20, mc -> shot(mc, "industry-close"));
		// Open each kind of machine screen.
		for (int i : new int[] {0, 3, 4, 5, 7, 10}) {
			int index = i;
			then(5, mc -> {
				IntegratedServer server = mc.getSingleplayerServer();
				java.util.UUID me = mc.player.getUUID();
				server.execute(() -> {
					// This player (not whoever's first on the list), stood right in front of the machine so the screen stays open.
					var p = server.getPlayerList().getPlayer(me);
					var pos = net.minecraft.core.BlockPos.containing(Math.floor(origin.x) - 5 + index * 2, Math.floor(origin.y), Math.floor(origin.z) + 6);
					if (p == null) {
						log("industry: no player to open {}", machines[index]);
						return;
					}
					p.teleportTo(pos.getX() + 0.5, pos.getY(), pos.getZ() - 1.5);
					if (p.level().getBlockEntity(pos) instanceof dev.rubymod.industry.MachineBlockEntity be) {
						if (index == 0) {
							be.setItem(0, new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.COAL, 12));
						}
						p.openMenu(be);
					} else {
						log("industry: no machine at {} for {} ({})", pos.toShortString(), machines[index], p.level().getBlockState(pos));
					}
				});
			});
			then(1, mc -> hold(m -> m.player.containerMenu instanceof dev.rubymod.industry.MachineMenu, 200));
			then(10, mc -> shot(mc, "industry-screen-" + machines[index]));
			then(2, mc -> mc.player.closeContainer());
		}
		// Architect's Wand: a hollow room of stone bricks.
		then(5, mc -> {
			command(mc, "clear @a");
			command(mc, "give @a rubymod:architect_wand");
			command(mc, "item replace entity @p weapon.offhand with minecraft:stone_bricks 64");
			command(mc, String.format(java.util.Locale.ROOT, "tp @p %.1f %.1f %.1f facing %.1f %.1f %.1f", origin.x + 10, origin.y + 6, origin.z - 3,
					origin.x + 14, origin.y, origin.z + 4));
		});
		then(10, mc -> {
			mc.player.getInventory().setSelectedSlot(0);
			IntegratedServer server = mc.getSingleplayerServer();
			server.execute(() -> {
				var p = server.getPlayerList().getPlayers().get(0);
				var stack = p.getMainHandItem();
				stack.set(dev.rubymod.registry.ModComponents.WAND_MODE, dev.rubymod.item.BuildShapes.Mode.ROOM.ordinal());
				stack.set(dev.rubymod.registry.ModComponents.CORNER, net.minecraft.core.BlockPos.containing(origin.x + 10, origin.y, origin.z + 2));
			});
		});
		then(15, mc -> shot(mc, "industry-wand-preview"));
		then(2, mc -> {
			IntegratedServer server = mc.getSingleplayerServer();
			server.execute(() -> {
				var p = server.getPlayerList().getPlayers().get(0);
				var hit = new net.minecraft.world.phys.BlockHitResult(new Vec3(origin.x + 16, origin.y - 0.5, origin.z + 8), net.minecraft.core.Direction.UP,
						net.minecraft.core.BlockPos.containing(origin.x + 16, origin.y - 1, origin.z + 8), false);
				p.getMainHandItem().useOn(new net.minecraft.world.item.context.UseOnContext(p, net.minecraft.world.InteractionHand.MAIN_HAND, hit));
			});
		});
		then(15, mc -> shot(mc, "industry-wand-room"));
		// Heavy AA Gun against a drone.
		then(5, mc -> {
			command(mc, String.format(java.util.Locale.ROOT, "summon rubymod:heavy_aa_gun %.1f %.1f %.1f {Rotation:[0f,0f]}", origin.x, origin.y, origin.z - 2));
			IntegratedServer server = mc.getSingleplayerServer();
			server.execute(() -> {
				var level = (net.minecraft.server.level.ServerLevel) server.getPlayerList().getPlayers().get(0).level();
				level.addFreshEntity(dev.rubymod.entity.AircraftEntity.targetDrone(level, new Vec3(origin.x, origin.y + 40, origin.z + 60), 30));
			});
			command(mc, String.format(java.util.Locale.ROOT, "tp @p %.1f %.1f %.1f facing %.1f %.1f %.1f", origin.x + 5, origin.y + 2, origin.z - 8,
					origin.x, origin.y + 1, origin.z - 2));
		});
		then(15, mc -> {
			mc.player.getAbilities().flying = true;
			shot(mc, "industry-aa-gun");
		});
		then(2, mc -> command(mc, "ride @p mount @e[type=rubymod:heavy_aa_gun,limit=1,sort=nearest]"));
		then(10, mc -> {
			double best = Double.MAX_VALUE;
			for (var e : mc.level.entitiesForRendering()) {
				if (e instanceof dev.rubymod.entity.AircraftEntity d && !d.isVehicle() && d.distanceTo(mc.player) < best) {
					best = d.distanceTo(mc.player);
					track = d;
				}
			}
			mc.options.keyAttack.setDown(true);
		});
		then(20, mc -> {
			shot(mc, "industry-aa-firing");
			IntegratedServer server = mc.getSingleplayerServer();
			int id = track == null ? -1 : track.getId();
			server.execute(() -> {
				var p = server.getPlayerList().getPlayers().get(0);
				if (p.getVehicle() instanceof dev.rubymod.entity.HeavyAAGunEntity gun && p.level().getEntity(id) instanceof net.minecraft.world.entity.Entity d) {
					Vec3 to = d.getBoundingBox().getCenter().subtract(gun.position().add(0, 1.5, 0));
					log("AA aim: gun yaw {} pitch {} (player {} {}), to drone yaw {} pitch {} dist {}, ammo {}", gun.turretYaw(), gun.gunPitch(),
							p.getYHeadRot(), p.getXRot(), Math.toDegrees(Math.atan2(-to.x, to.z)),
							-Math.toDegrees(Math.atan2(to.y, Math.hypot(to.x, to.z))), to.length(), gun.ammo());
				} else {
					log("AA aim: not riding ({}) or no drone {}", p.getVehicle(), id);
				}
			});
		});
		then(60, mc -> {
			mc.options.keyAttack.setDown(false);
			log("drone after Heavy AA: {}", track == null ? "none" : track.isAlive() ? "alive, hp " + ((net.minecraft.world.entity.LivingEntity) track).getHealth() : "destroyed");
			track = null;
			mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
		});
		then(15, mc -> shot(mc, "industry-aa-third"));
		then(5, mc -> {
			mc.options.setCameraType(CameraType.FIRST_PERSON);
			command(mc, "ride @p dismount");
		});

		// Railgun vs a tank.
		then(10, mc -> {
			command(mc, "kill @e[type=rubymod:heavy_aa_gun]");
			command(mc, String.format(java.util.Locale.ROOT, "summon rubymod:railgun %.1f %.1f %.1f {Rotation:[0f,0f]}", origin.x, origin.y, origin.z - 2));
			command(mc, String.format(java.util.Locale.ROOT, "summon rubymod:tank %.1f %.1f %.1f {Rotation:[90f,0f]}", origin.x, origin.y, origin.z + 40));
			command(mc, "gamemode survival @a");
			IntegratedServer server = mc.getSingleplayerServer();
			server.execute(() -> {
				var p = server.getPlayerList().getPlayers().get(0);
				dev.rubymod.industry.Grid.account(p.getUUID()).charge = 9000;
			});
		});
		then(10, mc -> command(mc, "ride @p mount @e[type=rubymod:railgun,limit=1,sort=nearest]"));
		then(10, mc -> {
			for (var e : mc.level.entitiesForRendering()) {
				if (e instanceof dev.rubymod.entity.VehicleEntity v) {
					track = v;
				}
			}
		});
		then(25, mc -> shot(mc, "industry-railgun-sight"));
		then(2, mc -> ClientPlayNetworking.send(new Payloads.VehicleFire()));
		then(2, mc -> shot(mc, "industry-railgun-beam"));
		then(20, mc -> {
			log("tank after railgun: {}", track == null ? "none" : track.isAlive() ? "hp " + ((net.minecraft.world.entity.LivingEntity) track).getHealth() : "destroyed");
			track = null;
			command(mc, "ride @p dismount");
			command(mc, "gamemode creative @a");
		});

		// Tesla Coil vs a zombie, and an Elevator ride.
		then(10, mc -> {
			command(mc, String.format(java.util.Locale.ROOT, "setblock %d %d %d rubymod:tesla_coil", (int) Math.floor(origin.x) - 8,
					(int) Math.floor(origin.y), (int) Math.floor(origin.z) - 2));
			command(mc, String.format(java.util.Locale.ROOT, "summon husk %.1f %.1f %.1f {NoAI:1b}", origin.x - 12, origin.y, origin.z - 2));
			IntegratedServer server = mc.getSingleplayerServer();
			server.execute(() -> dev.rubymod.industry.Grid.account(new java.util.UUID(0, 0)).charge = 9000);
			command(mc, String.format(java.util.Locale.ROOT, "setblock %d %d %d rubymod:elevator", (int) Math.floor(origin.x) + 8,
					(int) Math.floor(origin.y) - 1, (int) Math.floor(origin.z) - 6));
			command(mc, String.format(java.util.Locale.ROOT, "setblock %d %d %d rubymod:elevator", (int) Math.floor(origin.x) + 8,
					(int) Math.floor(origin.y) + 9, (int) Math.floor(origin.z) - 6));
			command(mc, String.format(java.util.Locale.ROOT, "tp @p %.1f %.1f %.1f facing %.1f %.1f %.1f", origin.x - 4, origin.y + 1, origin.z - 6,
					origin.x - 10, origin.y + 1, origin.z - 2));
		});
		then(1, mc -> mc.player.getAbilities().flying = false);
		then(12, mc -> shot(mc, "industry-tesla"));
		then(30, mc -> {
			boolean found = false;
			for (var e : mc.level.entitiesForRendering()) {
				if (e instanceof net.minecraft.world.entity.monster.zombie.Zombie z) {
					log("husk near the tesla coil: hp {} (20 max)", z.getHealth());
					found = true;
				}
			}
			if (!found) {
				log("husk near the tesla coil: gone (zapped to death)");
			}
			command(mc, String.format(java.util.Locale.ROOT, "tp @p %.1f %.1f %.1f", origin.x + 8.5, origin.y + 2, origin.z - 5.5));
		});
		then(10, mc -> {
			command(mc, "execute at @p run setblock ~ ~-1 ~ rubymod:elevator");
			command(mc, "execute at @p run setblock ~ ~9 ~ rubymod:elevator");
		});
		then(10, mc -> {
			start = mc.player.position();
			ClientPlayNetworking.send(new Payloads.Elevator(true));
		});
		then(10, mc -> log("elevator ride: {} -> {}", String.format("%.1f", start.y), String.format("%.1f", mc.player.getY())));
	}

	/** Screenshots of every aircraft model, parked and flying, and the helicopter flown. */
	private static void showcaseScript() {
		then(5, mc -> {
			origin = mc.player.position();
			mc.options.fov().set(30);
			command(mc, "gamemode creative @a");
			command(mc, "execute at @p run fill ~-40 ~ ~-10 ~40 ~20 ~60 minecraft:air");
			command(mc, "execute at @p run fill ~-40 ~-1 ~-10 ~40 ~-1 ~60 minecraft:gray_concrete");
		});
		String[] types = {"fighter_jet", "attack_jet", "bomber", "attack_heli"};
		for (String type : types) {
			then(10, mc -> {
				command(mc, "kill @e[type=rubymod:fighter_jet]");
				command(mc, "kill @e[type=rubymod:attack_jet]");
				command(mc, "kill @e[type=rubymod:bomber]");
				command(mc, "kill @e[type=rubymod:attack_heli]");
				command(mc, String.format(java.util.Locale.ROOT, "summon rubymod:%s %.1f %.1f %.1f {Rotation:[0f,0f]}", type, origin.x, origin.y, origin.z + 20));
			});
			double far = type.equals("bomber") ? 1.6 : 1.0;
			then(15, mc -> command(mc, String.format(java.util.Locale.ROOT, "tp @p %.1f %.1f %.1f facing %.1f %.1f %.1f",
					origin.x - 11 * far, origin.y + 4 * far, origin.z + 20 + 13 * far, origin.x, origin.y + 1.5, origin.z + 20)));
			then(20, mc -> shot(mc, "showcase-" + type + "-front"));
			then(2, mc -> command(mc, String.format(java.util.Locale.ROOT, "tp @p %.1f %.1f %.1f facing %.1f %.1f %.1f",
					origin.x + 10 * far, origin.y + 7 * far, origin.z + 20 - 10 * far, origin.x, origin.y + 1, origin.z + 20)));
			then(1, mc -> mc.player.getAbilities().flying = true);
			then(19, mc -> {
				shot(mc, "showcase-" + type + "-rear");
				for (var e : mc.level.entitiesForRendering()) {
					if (e instanceof dev.rubymod.entity.AircraftEntity a) {
						log("rear view: camera at {} rot {} {}, aircraft at {}", mc.player.position(), mc.player.getYRot(), mc.player.getXRot(), a.position());
					}
				}
			});
			then(2, mc -> command(mc, String.format(java.util.Locale.ROOT, "tp @p %.1f %.1f %.1f facing %.1f %.1f %.1f",
					origin.x + 18 * far, origin.y + 1.5, origin.z + 20, origin.x, origin.y + 1.5, origin.z + 20)));
			then(20, mc -> shot(mc, "showcase-" + type + "-side"));
		}
		then(1, mc -> mc.options.fov().set(70));
		then(5, mc -> command(mc, String.format(java.util.Locale.ROOT, "tp @p %.1f %.1f %.1f facing %.1f %.1f %.1f",
				origin.x - 8, origin.y, origin.z + 20, origin.x, origin.y + 1, origin.z + 20)));
		// Fly the helicopter: climb, then forward.
		then(2, mc -> command(mc, "ride @p mount @e[type=rubymod:attack_heli,limit=1,sort=nearest]"));
		then(10, mc -> {
			var a = aircraft(mc);
			if (a == null) {
				log("FAIL: could not board the helicopter");
				return;
			}
			start = a.position();
			mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
			mc.options.keyUp.setDown(true);
			mc.player.setXRot(10);
		});
		then(50, mc -> {
			var a = aircraft(mc);
			if (a != null) {
				log("heli climbed {} blocks in 50 ticks", String.format("%.1f", a.getY() - start.y));
			}
			mc.options.keyUp.setDown(false);
			mc.player.setXRot(35);
		});
		then(40, mc -> {
			var a = aircraft(mc);
			if (a != null) {
				log("heli forward flight: speed {} km/h, altitude change {}", Math.round(a.speed() * 72), String.format("%.1f", a.getY() - start.y));
			}
			shot(mc, "showcase-heli-flying");
			mc.options.setCameraType(CameraType.FIRST_PERSON);
		});
		then(10, mc -> shot(mc, "showcase-heli-hud"));
		then(5, mc -> {
			mc.player.setXRot(10);
			ClientPlayNetworking.send(new Payloads.AircraftCycle());
		});
		then(5, mc -> Trigger.fireAircraft(dev.rubymod.entity.AircraftType.Weapon.ROCKETS));
		then(3, mc -> {
			mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
			shot(mc, "showcase-heli-rockets");
		});
		then(20, mc -> {
			mc.options.setCameraType(CameraType.FIRST_PERSON);
			command(mc, "ride @p dismount");
		});
		// A fighter flying past at speed: afterburner and contrails.
		then(10, mc -> {
			command(mc, "kill @e[type=rubymod:attack_heli]");
			command(mc, "execute as @p at @s run tp @s ~ ~ ~ 90 5");
			IntegratedServer server = mc.getSingleplayerServer();
			server.execute(() -> {
				var p = server.getPlayerList().getPlayers().get(0);
				var level = (net.minecraft.server.level.ServerLevel) p.level();
				level.addFreshEntity(dev.rubymod.entity.AircraftEntity.targetDrone(level, p.position().add(-30, 8, 0), 20));
			});
		});
		then(30, mc -> shot(mc, "showcase-drone-flyby"));
	}

	/** Entity the player keeps looking at (the pilot steers by looking). */
	private static net.minecraft.world.entity.Entity track;
	private static int liftoffTick;
	private static Vec3 runwayStart;

	private static dev.rubymod.entity.AircraftEntity aircraft(Minecraft mc) {
		return mc.player.getVehicle() instanceof dev.rubymod.entity.AircraftEntity a ? a : null;
	}

	private static void planesScript() {
		// A 9-wide, 320-long runway heading south (+Z) from the player, with the air above it cleared.
		then(5, mc -> {
			command(mc, "execute as @p at @s run tp @s ~ ~ ~ 0 0");
			for (int z = 0; z < 720; z += 40) {
				command(mc, "execute at @p run fill ~-7 ~ ~" + z + " ~7 ~14 ~" + (z + 39) + " minecraft:air");
				command(mc, "execute at @p run fill ~-7 ~-1 ~" + z + " ~7 ~-1 ~" + (z + 39) + " minecraft:smooth_stone");
				command(mc, "execute at @p run fill ~-4 ~-1 ~" + z + " ~4 ~-1 ~" + (z + 39) + " minecraft:gray_concrete");
			}
			command(mc, "execute at @p run summon rubymod:fighter_jet ~ ~ ~4 {Rotation:[0f,0f]}");
		});
		then(20, mc -> {
			mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
			command(mc, "execute as @p at @s run tp @s ~-6 ~3 ~-4 -40 15");
		});
		then(10, mc -> shot(mc, "planes-fighter-parked"));
		then(2, mc -> command(mc, "ride @p mount @e[type=rubymod:fighter_jet,limit=1,sort=nearest]"));
		then(10, mc -> {
			var a = aircraft(mc);
			if (a == null) {
				log("FAIL: could not board the fighter");
				return;
			}
			mc.options.setCameraType(CameraType.FIRST_PERSON);
			runwayStart = a.position();
			liftoffTick = -1;
			mc.player.setYRot(0);
			mc.player.setXRot(0);
			mc.options.keyUp.setDown(true);
		});
		then(15, mc -> shot(mc, "planes-hud-taxi"));
		// Takeoff roll: hold the nose level until rotate speed, then pull up.
		for (int i = 0; i < 40; i++) {
			int n = i;
			then(10, mc -> {
				var a = aircraft(mc);
				if (a == null) {
					return;
				}
				mc.player.setYRot(0);
				boolean rotate = a.speed() >= a.kind().rotateSpeed();
				mc.player.setXRot(rotate ? -14 : 0);
				if (liftoffTick < 0 && !a.onGround()) {
					liftoffTick = n;
					log("fighter lifted off after {} blocks of runway at {} km/h", String.format("%.0f", a.position().distanceTo(runwayStart)),
							Math.round(a.speed() * 72));
				}
				if (n % 4 == 3) {
					log("takeoff t={}: speed {} km/h, throttle {}, on ground {}, alt +{}", (n + 1) * 10, Math.round(a.speed() * 72),
							String.format("%.2f", a.throttle()), a.onGround(), String.format("%.1f", a.getY() - runwayStart.y));
				}
				if (n == 20) {
					shot(mc, "planes-hud-rotate");
				}
			});
		}
		then(5, mc -> {
			var a = aircraft(mc);
			if (a != null && liftoffTick < 0) {
				log("FAIL: fighter never left the runway (speed {} km/h)", Math.round(a.speed() * 72));
			}
		});
		then(20, mc -> {
			mc.player.setXRot(-5);
			shot(mc, "planes-hud-climb");
		});
		// Air-to-air: a target drone ahead, switch to missiles, lock, fire.
		then(5, mc -> {
			var a = aircraft(mc);
			if (a == null) {
				return;
			}
			IntegratedServer server = mc.getSingleplayerServer();
			Vec3 center = a.position().add(a.forward().multiply(1, 0, 1).normalize().scale(100)).add(0, 12, 0);
			server.execute(() -> {
				var level = (net.minecraft.server.level.ServerLevel) server.getPlayerList().getPlayers().get(0).level();
				level.addFreshEntity(dev.rubymod.entity.AircraftEntity.targetDrone(level, center, 25));
			});
			ClientPlayNetworking.send(new Payloads.AircraftCycle());
		});
		then(10, mc -> {
			for (var e : mc.level.entitiesForRendering()) {
				if (e instanceof dev.rubymod.entity.AircraftEntity d && d != aircraft(mc)) {
					track = d;
				}
			}
			var a = aircraft(mc);
			log("drone found: {}, selected weapon {}", track != null, a == null ? null : a.selectedWeapon());
		});
		then(25, mc -> {
			log("seeker: candidate {}, lock ticks {}, locked {}", Targeting.candidate == null ? "none" : Targeting.candidate.name(),
					Targeting.lockTicks, Targeting.locked(dev.rubymod.entity.AircraftType.Weapon.AAM));
			shot(mc, "planes-hud-lock");
			Trigger.fireAircraft(dev.rubymod.entity.AircraftType.Weapon.AAM);
		});
		then(6, mc -> shot(mc, "planes-missile-away"));
		then(40, mc -> {
			log("drone after missile: {}", track == null ? "none" : track.isAlive() ? "alive, hp " + ((net.minecraft.world.entity.LivingEntity) track).getHealth() : "destroyed");
			track = null;
			mc.options.keyUp.setDown(false);
			command(mc, "ride @p dismount");
			command(mc, "kill @e[type=rubymod:fighter_jet]");
		});

		// Attack jet: in the air over the runway, AGM lock on a parked tank.
		then(20, mc -> {
			command(mc, "execute at @p run summon rubymod:tank ~ ~ ~");
			command(mc, "execute as @p at @s run tp @s ~ ~ ~ 0 0");
		});
		then(5, mc -> {
			command(mc, "execute at @p run summon rubymod:attack_jet ~ ~45 ~-110 {Rotation:[0f,0f]}");
		});
		then(5, mc -> command(mc, "ride @p mount @e[type=rubymod:attack_jet,limit=1,sort=nearest]"));
		then(5, mc -> {
			var a = aircraft(mc);
			if (a == null) {
				log("FAIL: could not board the attack jet");
				return;
			}
			a.launch(2.6);
			mc.options.keyUp.setDown(true);
			ClientPlayNetworking.send(new Payloads.AircraftCycle());
			for (var e : mc.level.entitiesForRendering()) {
				if (e instanceof dev.rubymod.entity.VehicleEntity v) {
					track = v;
				}
			}
		});
		then(30, mc -> {
			var a = aircraft(mc);
			log("attack jet: weapon {}, seeker {}, locked {}, speed {} km/h", a == null ? null : a.selectedWeapon(),
					Targeting.candidate == null ? "none" : Targeting.candidate.name(),
					Targeting.locked(dev.rubymod.entity.AircraftType.Weapon.AGM), a == null ? 0 : Math.round(a.speed() * 72));
			shot(mc, "planes-hud-agm");
			Trigger.fireAircraft(dev.rubymod.entity.AircraftType.Weapon.AGM);
		});
		then(70, mc -> {
			log("tank after AGM: {}", track == null ? "none" : track.isAlive() ? "alive, hp " + ((net.minecraft.world.entity.LivingEntity) track).getHealth() : "destroyed");
			track = null;
			mc.options.keyUp.setDown(false);
			command(mc, "ride @p dismount");
			command(mc, "kill @e[type=rubymod:attack_jet]");
			command(mc, "kill @e[type=rubymod:tank]");
		});

		// Bomber: level flight, bombs selected, CCIP pipper.
		then(20, mc -> command(mc, "execute as @p at @s run tp @s ~ ~ ~ 0 0"));
		then(5, mc -> command(mc, "execute at @p run summon rubymod:bomber ~ ~40 ~-60 {Rotation:[0f,0f]}"));
		then(5, mc -> command(mc, "ride @p mount @e[type=rubymod:bomber,limit=1,sort=nearest]"));
		then(5, mc -> {
			var a = aircraft(mc);
			if (a == null) {
				log("FAIL: could not board the bomber");
				return;
			}
			a.launch(2.4);
			mc.options.keyUp.setDown(true);
			mc.player.setYRot(0);
			mc.player.setXRot(25);
		});
		then(30, mc -> {
			var a = aircraft(mc);
			log("bomber: weapon {}, CCIP {}, speed {} km/h", a == null ? null : a.selectedWeapon(), Targeting.bombImpact, a == null ? 0 : Math.round(a.speed() * 72));
			shot(mc, "planes-hud-ccip");
			Trigger.fireAircraft(dev.rubymod.entity.AircraftType.Weapon.BOMBS);
		});
		then(4, mc -> Trigger.fireAircraft(dev.rubymod.entity.AircraftType.Weapon.BOMBS));
		then(30, mc -> {
			mc.options.keyUp.setDown(false);
			mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
		});
		then(10, mc -> shot(mc, "planes-bomber-third"));
		then(5, mc -> {
			mc.options.setCameraType(CameraType.FIRST_PERSON);
			command(mc, "ride @p dismount");
			command(mc, "kill @e[type=rubymod:bomber]");
		});

		// Handheld launchers: Skyhammer vs a drone, Lancer vs a tank.
		then(20, mc -> {
			command(mc, "clear @a");
			command(mc, "give @a rubymod:skyhammer");
			command(mc, "give @a rubymod:aa_missile 4");
			command(mc, "execute as @p at @s positioned over world_surface run tp @s ~ ~ ~ 0 -25");
			IntegratedServer server = mc.getSingleplayerServer();
			server.execute(() -> {
				var p = server.getPlayerList().getPlayers().get(0);
				Vec3 center = Vec3.atBottomCenterOf(p.level().getHeightmapPos(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE,
						p.blockPosition())).add(0, 35, 60);
				var level = (net.minecraft.server.level.ServerLevel) p.level();
				boolean added = level.addFreshEntity(dev.rubymod.entity.AircraftEntity.targetDrone(level, center, 30));
				log("skyhammer drone added {} at {} (player at {})", added, center, p.position());
			});
		});
		then(30, mc -> {
			mc.player.getInventory().setSelectedSlot(0);
			for (var e : mc.level.entitiesForRendering()) {
				if (e instanceof dev.rubymod.entity.AircraftEntity d && !d.isVehicle()) {
					track = d;
				}
			}
			aim(mc, true);
		});
		then(40, mc -> {
			log("skyhammer: candidate {}, lock ticks {}, locked {}", LauncherSeeker.candidate == null ? "none" : LauncherSeeker.candidate.name(),
					LauncherSeeker.lockTicks, LauncherSeeker.locked());
			shot(mc, "launcher-skyhammer-lock");
			ClientPlayNetworking.send(new Payloads.LauncherFire(LauncherSeeker.locked() ? LauncherSeeker.candidate.id() : -1));
		});
		then(8, mc -> shot(mc, "launcher-skyhammer-fired"));
		then(70, mc -> {
			aim(mc, false);
			log("drone after Skyhammer: {}", track == null ? "none" : track.isAlive() ? "alive, hp " + ((net.minecraft.world.entity.LivingEntity) track).getHealth() : "destroyed");
			track = null;
			command(mc, "kill @e[type=rubymod:fighter_jet]");
			command(mc, "clear @a");
			command(mc, "give @a rubymod:lancer");
			command(mc, "give @a rubymod:at_missile 4");
			command(mc, "execute as @p at @s positioned over world_surface run tp @s ~ ~ ~ 0 5");
			command(mc, "execute at @p positioned ~ ~ ~45 positioned over world_surface run summon rubymod:tank ~ ~ ~ {Rotation:[90f,0f]}");
		});
		then(20, mc -> {
			mc.player.getInventory().setSelectedSlot(0);
			for (var e : mc.level.entitiesForRendering()) {
				if (e instanceof dev.rubymod.entity.VehicleEntity v) {
					track = v;
				}
			}
			aim(mc, true);
		});
		then(40, mc -> {
			log("lancer: candidate {}, locked {}", LauncherSeeker.candidate == null ? "none" : LauncherSeeker.candidate.name(),
					LauncherSeeker.locked());
			shot(mc, "launcher-lancer-lock");
			ClientPlayNetworking.send(new Payloads.LauncherFire(LauncherSeeker.locked() ? LauncherSeeker.candidate.id() : -1));
		});
		then(25, mc -> {
			track = null; // stop following so the camera can watch the dive
			shot(mc, "launcher-lancer-climb");
		});
		for (int i = 0; i < 8; i++) {
			then(10, mc -> {
				for (var e : mc.level.entitiesForRendering()) {
					if (e instanceof dev.rubymod.entity.RocketEntity r) {
						log("lancer missile at {} vel {} target {}", r.position(), r.getDeltaMovement(), r.targetId());
					}
				}
			});
		}
		then(20, mc -> {
			aim(mc, false);
			for (var e : mc.level.entitiesForRendering()) {
				if (e instanceof dev.rubymod.entity.VehicleEntity v) {
					log("tank after Lancer: hp {}", v.getHealth());
				}
			}
			command(mc, "gamemode creative @a");
			command(mc, "kill @e[type=rubymod:tank]");
		});

		// Crash check: fly a fighter into a stone wall.
		then(20, mc -> {
			command(mc, "execute as @p at @s run tp @s ~ ~ ~ 0 0");
			command(mc, "execute at @p run fill ~-10 ~0 ~40 ~10 ~40 ~41 minecraft:stone");
			log("crash test wall at z {} y {}..{}", Math.round(mc.player.getZ() + 40), Math.round(mc.player.getY() + 20), Math.round(mc.player.getY() + 40));
			command(mc, "execute at @p run summon rubymod:fighter_jet ~ ~30 ~ {Rotation:[0f,0f]}");
		});
		then(5, mc -> command(mc, "ride @p mount @e[type=rubymod:fighter_jet,limit=1,sort=nearest]"));
		then(10, mc -> {
			var a = aircraft(mc);
			if (a == null) {
				log("FAIL: crash test could not board the fighter");
				return;
			}
			a.launch(3.0);
			mc.player.setYRot(0);
			mc.player.setXRot(0);
		});
		for (int i = 0; i < 6; i++) {
			then(8, mc -> {
				var a = aircraft(mc);
				if (a != null) {
					log("crash test flying: pos {} speed {} pitch {} collided {}", a.position(), String.format("%.2f", a.speed()), a.getXRot(), a.horizontalCollision);
				}
			});
		}
		then(12, mc -> {
			var a = aircraft(mc);
			log("crash test: {}", a == null ? "pilot thrown clear (aircraft destroyed)" : "still flying at z+" + Math.round(a.getZ()));
			command(mc, "ride @p dismount");
			command(mc, "kill @e[type=rubymod:fighter_jet]");
		});
	}

	private static net.minecraft.core.BlockPos house;

	private static void strikesScript() {
		// A hollow cobblestone house 26 blocks south of the player, watched from the north.
		then(5, mc -> {
			command(mc, "rubywars phase war");
			IntegratedServer server = mc.getSingleplayerServer();
			server.execute(() -> {
				var player = server.getPlayerList().getPlayers().get(0);
				var level = player.level();
				house = player.blockPosition().offset(-4, 0, 22);
				for (var pos : net.minecraft.core.BlockPos.betweenClosed(house, house.offset(8, 6, 8))) {
					boolean shell = pos.getX() == house.getX() || pos.getX() == house.getX() + 8 || pos.getZ() == house.getZ()
							|| pos.getZ() == house.getZ() + 8 || pos.getY() == house.getY() + 6;
					level.setBlockAndUpdate(pos, shell ? net.minecraft.world.level.block.Blocks.COBBLESTONE.defaultBlockState()
							: net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
				}
				log("house built at {}", house);
			});
			command(mc, "execute as @p at @s run tp @s ~ ~6 ~-6 0 12");
		});
		then(20, mc -> {
			shot(mc, "strike-before");
			countHouse(mc, "before strikes");
		});
		then(2, mc -> {
			IntegratedServer server = mc.getSingleplayerServer();
			server.execute(() -> {
				var player = server.getPlayerList().getPlayers().get(0);
				var level = (net.minecraft.server.level.ServerLevel) player.level();
				Vec3 target = Vec3.atCenterOf(house.offset(4, 0, 4));
				level.addFreshEntity(dev.rubymod.entity.AircraftEntity.airStrike(level, player, target, 90.0F));
			});
		});
		for (int t = 30; t <= 90; t += 15) {
			int at = t;
			then(15, mc -> shot(mc, "strike-air-" + at));
		}
		then(40, mc -> countHouse(mc, "after air strike"));
		then(5, mc -> {
			IntegratedServer server = mc.getSingleplayerServer();
			server.execute(() -> {
				var player = server.getPlayerList().getPlayers().get(0);
				var level = (net.minecraft.server.level.ServerLevel) player.level();
				var mortarPos = house.offset(12, 0, -48);
				level.setBlockAndUpdate(mortarPos, dev.rubymod.registry.ModBlocks.MORTAR.defaultBlockState());
				dev.rubymod.item.RangefinderItem.mark(player, house.offset(4, 0, 4));
				dev.rubymod.game.HeavyWeapons.fireMortar(level, player, mortarPos, new net.minecraft.world.item.ItemStack(dev.rubymod.registry.ModItems.MORTAR_SHELL, 5));
			});
		});
		for (int t = 20; t <= 100; t += 20) {
			int at = t;
			then(20, mc -> shot(mc, "strike-mortar-" + at));
		}
		then(20, mc -> countHouse(mc, "after mortar"));
	}

	private static void countHouse(Minecraft mc, String label) {
		IntegratedServer server = mc.getSingleplayerServer();
		server.execute(() -> {
			var level = server.getPlayerList().getPlayers().get(0).level();
			int count = 0;
			for (var pos : net.minecraft.core.BlockPos.betweenClosed(house, house.offset(8, 6, 8))) {
				if (!level.getBlockState(pos).isAir()) {
					count++;
				}
			}
			log("house blocks {}: {}", label, count);
		});
	}

	// ----- Runner -----

	private static void tick(Minecraft mc) {
		if (mc.player == null || mc.level == null || mc.getSingleplayerServer() == null && !String.valueOf(System.getenv("RUBYMOD_AUTOTEST")).startsWith("join")) {
			// Still on a menu: report which one, so a stuck launch can be diagnosed.
			if (++waiting % 100 == 0) {
				String screen = mc.gui.screen() == null ? "none" : mc.gui.screen().getClass().getName();
				log("waiting on screen {}", screen);
				shot(mc, "waiting-" + waiting);
				if (waiting >= 1200) {
					log("gave up waiting");
					mc.stop();
				}
			}
			return;
		}
		if (holdUntil != null) {
			if (holdUntil.test(mc) || --holdLeft <= 0) {
				holdUntil = null;
			} else {
				return;
			}
		}
		tick++;
		if (track != null && track.isAlive()) {
			Vec3 aimAt = track.getBoundingBox().getCenter();
			if (mc.player.getVehicle() instanceof dev.rubymod.entity.HeavyAAGunEntity) {
				// Lead the target like the gun sight does.
				Vec3 vel = new Vec3(track.getX() - track.xo, track.getY() - track.yo, track.getZ() - track.zo);
				double t = aimAt.distanceTo(mc.player.getEyePosition()) / dev.rubymod.entity.HeavyAAGunEntity.SHELL_SPEED;
				aimAt = aimAt.add(vel.scale(t)).add(0, 0.5 * 0.03 * t * t, 0);
			}
			Vec3 to = aimAt.subtract(mc.player.getEyePosition());
			mc.player.setYRot((float) Math.toDegrees(Math.atan2(-to.x, to.z)));
			mc.player.setXRot((float) -Math.toDegrees(Math.atan2(to.y, Math.sqrt(to.x * to.x + to.z * to.z))));
		}
		HelpFilms.tick(mc);
		while (cursor < STEPS.size() && STEPS.get(cursor).tick() <= tick) {
			try {
				STEPS.get(cursor).action().accept(mc);
			} catch (RuntimeException e) {
				RubyMod.LOGGER.error("[autotest] step at tick {} failed", STEPS.get(cursor).tick(), e);
			}
			cursor++;
		}
	}
}
