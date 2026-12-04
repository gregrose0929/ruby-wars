package dev.rubymod.game;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import dev.rubymod.gun.GunItem;
import dev.rubymod.industry.Grid;
import dev.rubymod.registry.ModBlocks;
import dev.rubymod.registry.ModComponents;
import dev.rubymod.registry.ModItems;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import net.minecraft.util.Mth;

/**
 * Build-phase world events: something worth going for, out where nobody's base is, so players meet out in the open
 * (and fight: PvP is on outside bases in the build phase, and what you carry waits in your War Grave if you fall).
 * Each is told to everyone in Ruby Wars two minutes ahead, with a marker on the map and a beam of light over the
 * spot, and it's put somewhere between everyone's bases so nobody starts much closer than the rest.
 * <ul>
 * <li>Supply Cache: a ring of chests full of Armory gear and rubies, round a sealed glass case. The case opens into a
 * big chest two minutes later, and fresh supplies land in a few of the ring chests five minutes in, so it's worth
 * staying (or coming late). It crumbles after eight minutes, spilling whatever's left.</li>
 * <li>Ruby Shrine: stand in its ring with nobody else in it and rubies go into your bank every few seconds (everyone in
 * it glows). Two or more in it and it's contested: nobody gets anything. Whoever held it longest gets a bonus.</li>
 * <li>Ruby Meteor: comes down on the spot, full of ruby ore and blocks.</li>
 * <li>Stone Titan: a giant rises out of the ground and walks the open land (never near a base). Anyone can fight it;
 * when it falls its rubies are shared out by how much damage each did, and whoever did the most gets a prize too. It
 * stomps (after rearing up) and throws boulders (after raising an arm); the ruby core on its back is its weak spot.
 * After ten minutes it walks off.</li>
 * </ul>
 * Events come while anyone is in Ruby Wars (a Ruby Shrine, a contest between you, needs {@link #shrinePlayers()} on), about
 * every {@code worldEventMinutes} of that time. Missing one costs nothing. Not saved: a restart ends it (a cache
 * left standing stays as a few free chests).
 */
public final class WorldEvents {
	public enum Kind {
		CACHE("Supply Cache", ChatFormatting.AQUA, 0xFF5FC8E8, 8),
		SHRINE("Ruby Shrine", ChatFormatting.LIGHT_PURPLE, 0xFFE05AF0, 9),
		METEOR("Ruby Meteor", ChatFormatting.RED, 0xFFFF5050, 10),
		TITAN("Stone Titan", ChatFormatting.GOLD, 0xFFE0A040, 12);

		public final String title;
		final ChatFormatting chat;
		final int color;
		/** Its marker on the map (see the client's Markers). */
		final int marker;

		Kind(String title, ChatFormatting chat, int color, int marker) {
			this.title = title;
			this.chat = chat;
			this.color = color;
			this.marker = marker;
		}
	}

	/** How long before it opens it's told (ms). */
	private static final long WARNING = 2 * 60_000L;
	private static final long CACHE_OPEN = 8 * 60_000L;
	private static final long SHRINE_OPEN = 4 * 60_000L;
	private static final int SHRINE_RADIUS = 6;
	/** A rubies to the bank this often while you hold the shrine alone (seconds). */
	private static final int SHRINE_EVERY = 5;
	private static final int SHRINE_BONUS = 15;
	private static final int CACHE_RADIUS = 3;
	/** The cache's big chest opens this long after the rest; fresh supplies land this long in. */
	private static final long BIG_CHEST = 2 * 60_000L;
	private static final long REFILL = 5 * 60_000L;
	/** How long the Titan walks before it goes off into the hills. */
	private static final long TITAN_TIME = 10 * 60_000L;
	/** The Titan's rubies: this many, and this many more for each player who fought it; the top fighter's prize on top. */
	public static final int TITAN_POOL = 40;
	public static final int TITAN_POOL_EACH = 15;
	public static final int TITAN_PRIZE = 10;
	private static UUID titanId;
	private static dev.rubymod.entity.TitanEntity titanRef;
	private static BlockPos titanMark;
	/** Damage done to the Titan, by player. */
	private static final Map<UUID, Float> TITAN_DAMAGE = new HashMap<>();
	private static final net.minecraft.server.level.ServerBossEvent TITAN_BAR = new net.minecraft.server.level.ServerBossEvent(UUID.randomUUID(),
			Component.literal("STONE TITAN").withStyle(ChatFormatting.BOLD), net.minecraft.world.BossEvent.BossBarColor.YELLOW,
			net.minecraft.world.BossEvent.BossBarOverlay.NOTCHED_10);

	private static Kind kind;
	private static BlockPos at;
	private static long opensAt;
	private static long endsAt;
	private static boolean open;
	private static boolean warnedEnd;
	private static boolean warned30;
	private static boolean bigOpen;
	private static boolean refilled;
	private static long openedAt;

	/** How many need to be on for a Ruby Shrine (it's a contest between you: never fewer than two). */
	public static int shrinePlayers() {
		return Math.max(2, GameConfig.get().worldEventMinPlayers);
	}

	/** The season clock was paused while the server wasn't ticking: the event waits that much longer too. */
	public static void shift(long ms) {
		if (kind == null) {
			return;
		}
		opensAt += ms;
		if (open) {
			openedAt += ms;
		}
		if (endsAt != Long.MAX_VALUE) {
			endsAt += ms;
		}
	}
	/** Time with enough players on since the last event (ms): the first comes ten minutes in. */
	private static long played;
	private static int rotation;
	/** For tests: added to the clock. */
	private static long skew;
	/** What the event built over, to put back after. */
	private static final Map<BlockPos, BlockState> RESTORE = new LinkedHashMap<>();
	private static final List<BlockPos> CHESTS = new ArrayList<>();
	/** What the event itself put where (so a block a player puts in its space isn't counted as the event's). */
	private static final Map<BlockPos, BlockState> PLACED = new HashMap<>();
	/** Chunks kept loaded while it's on (so its chests and countdown work with nobody near). */
	private static final Set<Long> FORCED = new HashSet<>();
	private static final Set<UUID> CAME = new HashSet<>();
	/** Shrine: seconds each player has held it alone. */
	private static final Map<UUID, Integer> HELD = new HashMap<>();
	private static UUID holder;
	private static boolean contested;

	private WorldEvents() {
	}

	private static long now() {
		return System.currentTimeMillis() + skew;
	}

	public static Kind kind() {
		return kind;
	}

	public static BlockPos at() {
		return at;
	}

	public static boolean isOpen() {
		return open;
	}

	/** Everyone in Ruby Wars right now (not in the hub, a duel, Horde or the other games). */
	public static List<ServerPlayer> inRubyWars(MinecraftServer server) {
		List<ServerPlayer> out = new ArrayList<>();
		for (ServerPlayer p : server.getPlayerList().getPlayers()) {
			if (Hub.where(p) == Hub.Where.RUBY_WARS && !p.isSpectator()) {
				out.add(p);
			}
		}
		return out;
	}

	/** Every tick: once a second, run things. */
	public static void tick(MinecraftServer server) {
		if (server.getTickCount() % 20 == 0) {
			tickSecond(server, inRubyWars(server));
		}
	}

	/** Once a second, with these players in Ruby Wars (tests pass their own). */
	public static void tickSecond(MinecraftServer server, List<ServerPlayer> players) {
		SeasonData data = SeasonData.get();
		boolean building = data.phase == Phase.BUILD && data.pausedRemaining < 0;
		if (kind != null && data.phase == Phase.BUILD && data.pausedRemaining >= 0) {
			// Paused: the event waits (it carries on from where it was once the game's back on).
			opensAt += 1000;
			if (open) {
				openedAt += 1000;
			}
			if (endsAt != Long.MAX_VALUE) {
				endsAt += 1000;
			}
			return;
		}
		if (kind != null && !building) {
			finish(server, players, "");
			return;
		}
		if (kind == null) {
			// Supply Caches and Meteors come to anyone playing, even on their own; the Shrine (a contest to hold it alone)
			// waits until enough of you are on.
			if (!building || players.isEmpty() || GameConfig.get().worldEventMinutes <= 0) {
				return;
			}
			played += 1000;
			long every = GameConfig.get().worldEventMinutes * 60_000L;
			if (played >= Math.min(every, 10 * 60_000L) && (played >= every || rotation == 0)) {
				Kind next = Kind.values()[rotation % Kind.values().length];
				if (next == Kind.SHRINE && players.size() < shrinePlayers()) {
					rotation++;
					next = Kind.values()[rotation % Kind.values().length];
				}
				if (begin(server, players, next, null, WARNING) == null) {
					played = 0;
					rotation++;
				} else {
					played -= 60_000L; // nowhere free just now: try again in a minute
				}
			}
			return;
		}
		ServerLevel level = server.overworld();
		long t = now();
		if (!(open && kind == Kind.TITAN)) {
			beam(level);
		}
		if (!open && !warned30 && opensAt - t <= 30_000L) {
			warned30 = true;
			for (ServerPlayer p : players) {
				p.sendSystemMessage(Component.literal("The " + kind.title + " opens in 30 seconds!").withStyle(kind.chat));
				p.level().playSound(null, p.blockPosition(), SoundEvents.NOTE_BLOCK_BELL.value(), SoundSource.PLAYERS, 0.9F, 1.2F);
			}
		}
		if (!open && t >= opensAt) {
			openUp(server, players);
		}
		if (open) {
			switch (kind) {
				case CACHE -> tickCache(server, players, t);
				case SHRINE -> tickShrine(server, players);
				case METEOR -> {
				}
				case TITAN -> tickTitan(server, players, t);
			}
			if (kind == null) {
				return;
			}
			if (kind != null && !warnedEnd && endsAt - t <= 60_000L && kind == Kind.CACHE) {
				warnedEnd = true;
				tell(players, Component.literal("The Supply Cache crumbles in a minute, with whatever's still in it.").withStyle(ChatFormatting.GRAY));
			}
			if (kind != null && t >= endsAt) {
				finish(server, players, kind == Kind.SHRINE ? shrineResult(server, players) : "The Supply Cache crumbled away.");
				return;
			}
		}
		status(players, t);
	}

	/**
	 * Start one: told now, opening in {@code warning} ms. {@code where} null: pick a fair spot. Returns why not, or null.
	 */
	public static String begin(MinecraftServer server, List<ServerPlayer> players, Kind what, BlockPos where, long warning) {
		if (kind != null) {
			return "A " + kind.title + " is already on.";
		}
		ServerLevel level = server.overworld();
		BlockPos spot = where != null ? where : pickSpot(level, players);
		if (spot == null) {
			return "Couldn't find a free spot away from everyone's bases.";
		}
		kind = what;
		at = spot.immutable();
		toldAt = now();
		opensAt = now() + warning;
		endsAt = Long.MAX_VALUE;
		open = false;
		warnedEnd = false;
		warned30 = warning <= 30_000L;
		bigOpen = false;
		refilled = false;
		CAME.clear();
		HELD.clear();
		holder = null;
		contested = false;
		int seconds = (int) (warning / 1000);
		Waypoints.global(what.title, at, what.marker, seconds + 10 * 60);
		String when = seconds >= 60 ? "in " + (seconds + 30) / 60 + " minute" + ((seconds + 30) / 60 == 1 ? "" : "s") : "now";
		String what2 = switch (what) {
			case CACHE -> "Armory gear and rubies";
			case SHRINE -> "hold it alone for rubies";
			case METEOR -> "full of rubies";
			case TITAN -> "fight it for a share of its rubies";
		};
		for (ServerPlayer p : players) {
			Alerts.title(p, what.title.toUpperCase(java.util.Locale.ROOT), when + " at " + at.getX() + ", " + at.getZ() + " (on your map: K)", what.chat);
			// One line: the title, the banner and the map say the rest.
			p.sendSystemMessage(Component.literal("★ " + what.title + (seconds >= 60 ? " in " + (seconds + 30) / 60 + " min" : " now") + " at " + at.getX() + ", "
					+ at.getZ() + ": " + what2).withStyle(what.chat));
			p.level().playSound(null, p.blockPosition(), SoundEvents.BELL_BLOCK, SoundSource.PLAYERS, 1.0F, 0.8F);
		}
		// Everyone elsewhere (the hub, a duel, the other games) hears about it too.
		for (ServerPlayer p : server.getPlayerList().getPlayers()) {
			if (!players.contains(p)) {
				p.sendSystemMessage(Component.literal("★ In Ruby Wars: a " + what.title + " " + (seconds >= 60 ? "opens " + when : "is on") + " at "
						+ at.getX() + ", " + at.getZ() + ". ").withStyle(what.chat)
						.append(Component.literal("[Go to Ruby Wars]").withStyle(style -> style.withColor(ChatFormatting.GREEN).withBold(true)
								.withClickEvent(new net.minecraft.network.chat.ClickEvent.RunCommand("/play rubywars"))
								.withHoverEvent(new net.minecraft.network.chat.HoverEvent.ShowText(Component.literal("Back to where you were in Ruby Wars"))))));
			}
		}
		force(level);
		beacon(level);
		save(server);
		dev.rubymod.RubyMod.LOGGER.info("World event: {} at {} (opens in {}s)", what.title, at.toShortString(), seconds);
		return null;
	}

	/** Somewhere between everyone's bases (their Hearts, or where they are), on dry land, clear of every claim. */
	public static BlockPos pickSpot(ServerLevel level, List<ServerPlayer> players) {
		SeasonData data = SeasonData.get();
		double cx = 0;
		double cz = 0;
		int n = 0;
		for (ServerPlayer p : players) {
			SeasonData.Claim claim = data.claimOf(p.getUUID());
			if (claim != null && !claim.destroyed) {
				cx += claim.x;
				cz += claim.z;
			} else {
				cx += p.getX();
				cz += p.getZ();
			}
			n++;
		}
		WorldBorder border = level.getWorldBorder();
		if (n == 0) {
			cx = border.getCenterX();
			cz = border.getCenterZ();
		} else {
			cx /= n;
			cz /= n;
		}
		RandomSource random = level.getRandom();
		BlockPos spawn = level.getRespawnData().pos();
		for (int tries = 0; tries < 120; tries++) {
			// Near the middle of everyone first; then (all water round there, say) anywhere on the map.
			boolean near = tries < 60;
			double r = near ? 30 + random.nextDouble() * 70 + tries * 4 : random.nextDouble() * border.getSize() * 0.4;
			double a = random.nextDouble() * Math.PI * 2;
			int x = (int) Math.round((near ? cx : border.getCenterX()) + Math.cos(a) * r);
			int z = (int) Math.round((near ? cz : border.getCenterZ()) + Math.sin(a) * r);
			if (Math.abs(x - border.getCenterX()) > border.getSize() / 2 - 40 || Math.abs(z - border.getCenterZ()) > border.getSize() / 2 - 40) {
				continue;
			}
			if (Math.abs(x - spawn.getX()) < 48 && Math.abs(z - spawn.getZ()) < 48) {
				continue;
			}
			boolean free = true;
			for (SeasonData.Claim claim : data.claims.values()) {
				if (!claim.destroyed && Math.abs(claim.x - x) < claim.radius() + 30 && Math.abs(claim.z - z) < claim.radius() + 30) {
					free = false;
					break;
				}
			}
			if (!free) {
				continue;
			}
			level.getChunk(x >> 4, z >> 4);
			BlockPos top = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, new BlockPos(x, 0, z));
			boolean things = false;
			for (BlockPos p : BlockPos.betweenClosed(top.offset(-4, -3, -4), top.offset(4, 4, 4))) {
				if (level.getBlockEntity(p) != null) {
					things = true; // someone's chest, sign or machine: not here
					break;
				}
			}
			if (!things && level.getFluidState(top.below()).isEmpty() && level.getFluidState(top).isEmpty() && top.getY() > level.getMinY()
					&& !level.getBlockState(top.below()).isAir()) {
				return top;
			}
		}
		return null;
	}

	/**
	 * A beacon's beam over the spot, in the event's colour (seen from anywhere it's in view): a beacon in the ground
	 * on a little iron pyramid, under a pane of stained glass. All put back afterwards, and nobody can mine it.
	 */
	private static void beacon(ServerLevel level) {
		for (int dx = -1; dx <= 1; dx++) {
			for (int dz = -1; dz <= 1; dz++) {
				put(level, at.offset(dx, -2, dz), Blocks.IRON_BLOCK.defaultBlockState());
			}
		}
		put(level, at.below(), Blocks.BEACON.defaultBlockState());
		put(level, at, switch (kind) {
			case CACHE -> Blocks.STAINED_GLASS.pick(net.minecraft.world.item.DyeColor.LIGHT_BLUE).defaultBlockState();
			case SHRINE -> Blocks.STAINED_GLASS.pick(net.minecraft.world.item.DyeColor.MAGENTA).defaultBlockState();
			case METEOR -> Blocks.STAINED_GLASS.pick(net.minecraft.world.item.DyeColor.RED).defaultBlockState();
			case TITAN -> Blocks.STAINED_GLASS.pick(net.minecraft.world.item.DyeColor.ORANGE).defaultBlockState();
		});
		// Nothing over it to block the beam (leaves, a branch).
		for (int y = 1; y < 40; y++) {
			BlockPos above = at.above(y);
			if (!level.getBlockState(above).isAir() && (level.getBlockState(above).canOcclude() || level.getBlockState(above).is(net.minecraft.tags.BlockTags.LEAVES))) {
				put(level, above, Blocks.AIR.defaultBlockState());
			}
		}
	}

	/** Part of a world event's build (not its chests): nobody can break it, by hand or with explosives. */
	public static boolean protects(net.minecraft.world.level.Level level, BlockPos pos) {
		return kind != null && level instanceof ServerLevel server && server == server.getServer().overworld() && !CHESTS.contains(pos)
				&& PLACED.get(pos) != null && PLACED.get(pos) == level.getBlockState(pos);
	}

	/** Particles: a few sparks up the beam, and the shrine's ring. */
	private static void beam(ServerLevel level) {
		for (int y = 2; y < 30; y += 6) {
			level.sendParticles(ParticleTypes.END_ROD, true, false, at.getX() + 0.5, at.getY() + y, at.getZ() + 0.5, 1, 0.1, 0.5, 0.1, 0.0);
		}
		if (kind == Kind.SHRINE) {
			int dots = 36;
			for (int i = 0; i < dots; i++) {
				double a = i * Math.PI * 2 / dots;
				level.sendParticles(open ? (contested ? ParticleTypes.ANGRY_VILLAGER : ParticleTypes.WITCH) : ParticleTypes.END_ROD, true, false,
						at.getX() + 0.5 + Math.cos(a) * SHRINE_RADIUS, at.getY() + 0.3, at.getZ() + 0.5 + Math.sin(a) * SHRINE_RADIUS, 1, 0, 0.05, 0, 0);
			}
		}
	}

	/** When the event was announced (it opening straight after doesn't say it all again). */
	private static long toldAt;

	private static void openUp(MinecraftServer server, List<ServerPlayer> players) {
		ServerLevel level = server.overworld();
		open = true;
		boolean justTold = now() - toldAt < 5000;
		dev.rubymod.RubyMod.LOGGER.info("World event open: {} at {}", kind.title, at.toShortString());
		switch (kind) {
			case CACHE -> {
				buildCache(level);
				save(server);
				openedAt = now();
				endsAt = openedAt + CACHE_OPEN;
				if (!justTold) {
					tell(players, Component.literal("\u2605 Supply Cache open at " + at.getX() + ", " + at.getZ() + ": the big chest opens in 2 min")
							.withStyle(ChatFormatting.AQUA));
				}
				level.playSound(null, at, SoundEvents.CHEST_OPEN, SoundSource.BLOCKS, 4.0F, 0.6F);
			}
			case SHRINE -> {
				buildShrine(level);
				save(server);
				endsAt = now() + SHRINE_OPEN;
				if (!justTold) {
					tell(players, Component.literal("\u2605 Ruby Shrine lit at " + at.getX() + ", " + at.getZ() + ": hold it alone for rubies")
							.withStyle(ChatFormatting.LIGHT_PURPLE));
				}
			}
			case TITAN -> {
				undo(level); // the beacon goes: the Titan rises out of the ground there
				save(server);
				openedAt = now();
				endsAt = openedAt + TITAN_TIME;
				dev.rubymod.entity.TitanEntity titan = dev.rubymod.registry.ModEntities.TITAN.create(level, net.minecraft.world.entity.EntitySpawnReason.EVENT);
				if (titan == null) {
					finish(server, players, "");
					return;
				}
				TITAN_DAMAGE.clear();
				titan.snapTo(at.getX() + 0.5, at.getY(), at.getZ() + 0.5, level.getRandom().nextFloat() * 360, 0);
				titan.setUp(at, players.size());
				titan.shareDamage(TITAN_DAMAGE);
				titanId = titan.getUUID();
				titanRef = titan;
				level.addFreshEntity(titan);
				level.playSound(null, at, SoundEvents.WARDEN_EMERGE, SoundSource.HOSTILE, 4.0F, 0.6F);
				level.sendParticles(new net.minecraft.core.particles.BlockParticleOption(ParticleTypes.BLOCK, Blocks.STONE.defaultBlockState()), at.getX() + 0.5,
						at.getY() + 1, at.getZ() + 0.5, 200, 2.5, 2, 2.5, 0.3);
				Explosions.shake(level, Vec3.atCenterOf(at), 1.5F, 30);
				if (!justTold) {
					tell(players, Component.literal("\u2605 A Stone Titan has risen at " + at.getX() + ", " + at.getZ() + ": fight it for a share of its rubies")
							.withStyle(ChatFormatting.GOLD));
				}
			}
			case METEOR -> {
				undo(level); // the beacon goes; the crater stays
				forget(server);
				BlockPos c = BattleDirector.meteorAt(level, at);
				unforce(level);
				Waypoints.clearGlobal(at);
				kind = null; // the meteor says the rest itself, and its crater stays
				at = null;
				open = false;
				if (c == null) {
					dev.rubymod.RubyMod.LOGGER.warn("World event: the meteor couldn't come down");
				}
				return;
			}
		}
		for (ServerPlayer p : players) {
			p.level().playSound(null, p.blockPosition(), SoundEvents.FIREWORK_ROCKET_LARGE_BLAST_FAR, SoundSource.PLAYERS, 0.8F, 0.8F);
			if (!near(p, 24) && !justTold) {
				Alerts.title(p, kind.title.toUpperCase(java.util.Locale.ROOT) + (kind == Kind.TITAN ? " HAS RISEN" : " IS OPEN"), at.getX() + ", " + at.getZ(), kind.chat);
			}
		}
	}

	// ----- Building and tidying -----

	/** Set a block, remembering what was there (once). */
	private static void put(ServerLevel level, BlockPos pos, BlockState state) {
		RESTORE.putIfAbsent(pos.immutable(), level.getBlockState(pos));
		level.setBlockAndUpdate(pos, state);
		if (state.isAir()) {
			PLACED.remove(pos.immutable());
		} else {
			PLACED.put(pos.immutable(), level.getBlockState(pos));
		}
	}

	/** Keep the chunks under the event loaded until it's over. */
	private static void force(ServerLevel level) {
		for (int dx = -4; dx <= 4; dx += 8) {
			for (int dz = -4; dz <= 4; dz += 8) {
				int cx = (at.getX() + dx) >> 4;
				int cz = (at.getZ() + dz) >> 4;
				if (FORCED.add(((long) cx << 32) | (cz & 0xFFFFFFFFL))) {
					level.setChunkForced(cx, cz, true);
				}
			}
		}
	}

	private static void unforce(ServerLevel level) {
		for (long chunk : FORCED) {
			level.setChunkForced((int) (chunk >> 32), (int) chunk, false);
		}
		FORCED.clear();
	}

	private static void platform(ServerLevel level, int radius) {
		for (int dx = -radius; dx <= radius; dx++) {
			for (int dz = -radius; dz <= radius; dz++) {
				if (dx == 0 && dz == 0) {
					continue; // the beacon and its glass
				}
				BlockPos floor = at.offset(dx, -1, dz);
				boolean edge = Math.abs(dx) == radius || Math.abs(dz) == radius;
				put(level, floor, edge ? Blocks.POLISHED_BLACKSTONE_BRICKS.defaultBlockState() : Blocks.POLISHED_BLACKSTONE.defaultBlockState());
				for (int y = 0; y < 4; y++) {
					BlockPos above = at.offset(dx, y, dz);
					if (!level.getBlockState(above).isAir()) {
						put(level, above, Blocks.AIR.defaultBlockState());
					}
				}
			}
		}
	}

	private static void buildCache(ServerLevel level) {
		RandomSource random = level.getRandom();
		platform(level, CACHE_RADIUS);
		int[][] ring = {{3, 0}, {-3, 0}, {0, 3}, {0, -3}, {2, 2}, {-2, -2}, {2, -2}, {-2, 2}};
		for (int[] c : new int[][] {{3, 3}, {-3, 3}, {3, -3}, {-3, -3}}) {
			put(level, at.offset(c[0], 0, c[1]), ModBlocks.RUBY_BLOCK.defaultBlockState());
			put(level, at.offset(c[0], 1, c[1]), Blocks.LANTERN.defaultBlockState());
		}
		CHESTS.clear();
		for (int i = 0; i < 6; i++) {
			int[] c = ring[i];
			chest(level, at.offset(c[0], 0, c[1]), ringLoot(random));
		}
	}

	private static void chest(ServerLevel level, BlockPos pos, List<ItemStack> loot) {
		put(level, pos, Blocks.CHEST.defaultBlockState());
		if (level.getBlockEntity(pos) instanceof ChestBlockEntity chest) {
			RandomSource random = level.getRandom();
			for (ItemStack stack : loot) {
				int slot = random.nextInt(chest.getContainerSize());
				for (int k = 0; k < chest.getContainerSize() && !chest.getItem(slot).isEmpty(); k++) {
					slot = (slot + 1) % chest.getContainerSize();
				}
				chest.setItem(slot, stack);
			}
			CHESTS.add(pos.immutable());
		}
	}

	/** A ring chest: some rubies, and a weapon or what it shoots, or grenades, or a golden apple. */
	static List<ItemStack> ringLoot(RandomSource random) {
		List<ItemStack> loot = new ArrayList<>();
		loot.add(new ItemStack(ModItems.RUBY, 3 + random.nextInt(6)));
		Item[][] picks = {
				{ModItems.ARR_RIFLE, ModItems.HEAVY_AMMO},
				{ModItems.LONGSHOT_SNIPER, ModItems.SNIPER_ROUND},
				{ModItems.RUBY_BLASTER, ModItems.RUBY_CELL},
				{ModItems.ROCKET_LAUNCHER, ModItems.ROCKET}};
		switch (random.nextInt(4)) {
			case 0 -> {
				Item[] pick = picks[random.nextInt(picks.length)];
				ItemStack gun = new ItemStack(pick[0]);
				if (pick[0] instanceof GunItem g) {
					gun.set(ModComponents.AMMO, g.stats().magazine());
				}
				loot.add(gun);
				loot.add(new ItemStack(pick[1], Math.min(pick[1].getDefaultMaxStackSize(), 6 + random.nextInt(10))));
			}
			case 1 -> {
				Item[] pick = picks[random.nextInt(picks.length)];
				loot.add(new ItemStack(pick[1], Math.min(pick[1].getDefaultMaxStackSize(), 12 + random.nextInt(16))));
			}
			case 2 -> loot.add(new ItemStack(random.nextBoolean() ? ModItems.FRAG_GRENADE : ModItems.SMOKE_GRENADE, 2 + random.nextInt(3)));
			default -> loot.add(new ItemStack(Items.GOLDEN_APPLE, 1 + random.nextInt(2)));
		}
		return loot;
	}

	private static void buildShrine(ServerLevel level) {
		platform(level, 2);
		put(level, at.offset(2, 0, 2), Blocks.AMETHYST_CLUSTER.defaultBlockState());
		put(level, at.offset(-2, 0, 2), Blocks.AMETHYST_CLUSTER.defaultBlockState());
		put(level, at.offset(2, 0, -2), Blocks.AMETHYST_CLUSTER.defaultBlockState());
		put(level, at.offset(-2, 0, -2), Blocks.AMETHYST_CLUSTER.defaultBlockState());
		ring(level);
	}

	/** The shrine's edge, laid on the ground in magenta carpet, so it's plain where you have to stand (put back after). */
	private static void ring(ServerLevel level) {
		Set<BlockPos> done = new HashSet<>();
		int steps = 96;
		for (int i = 0; i < steps; i++) {
			double a = i * Math.PI * 2 / steps;
			int x = at.getX() + (int) Math.round(Math.cos(a) * SHRINE_RADIUS);
			int z = at.getZ() + (int) Math.round(Math.sin(a) * SHRINE_RADIUS);
			// The ground near the shrine's own height (not the top of a tree), within a few blocks up or down.
			BlockPos spot = null;
			for (int dy = 3; dy >= -3 && spot == null; dy--) {
				BlockPos p = new BlockPos(x, at.getY() + dy, z);
				BlockState here = level.getBlockState(p);
				if ((here.isAir() || here.canBeReplaced()) && here.getFluidState().isEmpty() && !here.is(net.minecraft.tags.BlockTags.LEAVES)
						&& level.getBlockState(p.below()).isFaceSturdy(level, p.below(), net.minecraft.core.Direction.UP)) {
					spot = p;
				}
			}
			if (spot != null && done.add(spot)) {
				put(level, spot, Blocks.CARPET.pick(net.minecraft.world.item.DyeColor.MAGENTA).defaultBlockState());
			}
		}
	}

	public static int ringForTest(ServerLevel level) {
		int n = 0;
		for (var e : PLACED.entrySet()) {
			if (e.getValue().getBlock() == Blocks.CARPET.pick(net.minecraft.world.item.DyeColor.MAGENTA) && level.getBlockState(e.getKey()) == e.getValue()) {
				n++;
			}
		}
		return n;
	}

	/** Over: put the ground back as it was (what's left in the cache goes with it). */
	private static void finish(MinecraftServer server, List<ServerPlayer> players, String message) {
		ServerLevel level = server.overworld();
		// A Titan still walking goes off into the hills.
		var walker = titan(level);
		if (walker != null && walker.isAlive()) {
			level.sendParticles(ParticleTypes.POOF, walker.getX(), walker.getY() + 4, walker.getZ(), 80, 1.5, 3, 1.5, 0.05);
			walker.discard();
		}
		titanId = null;
		titanRef = null;
		TITAN_BAR.removeAllPlayers();
		if (titanMark != null) {
			Waypoints.clearGlobal(titanMark);
			titanMark = null;
		}
		dev.rubymod.RubyMod.LOGGER.info("World event over: {} ({})", kind == null ? "-" : kind.title, message.isEmpty() ? "ended" : message);
		// What's left spills out (anyone can grab it), then the ground goes back as it was.
		for (BlockPos pos : CHESTS) {
			if (level.getBlockEntity(pos) instanceof ChestBlockEntity chest) {
				net.minecraft.world.Containers.dropContents(level, pos, chest);
				chest.clearContent();
			}
		}
		if (!RESTORE.isEmpty() && at != null) {
			level.sendParticles(ParticleTypes.POOF, at.getX() + 0.5, at.getY() + 0.5, at.getZ() + 0.5, 40, 2, 0.5, 2, 0.02);
		}
		undo(level);
		unforce(level);
		forget(server);
		if (at != null) {
			Waypoints.clearGlobal(at);
		}
		if (!message.isEmpty()) {
			tell(players, Component.literal(message).withStyle(ChatFormatting.GRAY));
		}
		for (ServerPlayer p : players) {
			dev.rubymod.net.Net.send(p, new dev.rubymod.net.MorePayloads.EventStatus("", 0));
		}
		kind = null;
		at = null;
		open = false;
	}

	/** Put back everything the event built over. */
	private static void undo(ServerLevel level) {
		List<Map.Entry<BlockPos, BlockState>> list = new ArrayList<>(RESTORE.entrySet());
		java.util.Collections.reverse(list);
		RESTORE.clear();
		CHESTS.clear();
		PLACED.clear();
		for (var e : list) {
			level.setBlockAndUpdate(e.getKey(), e.getValue());
		}
	}

	// ----- While it's on -----

	private static boolean near(ServerPlayer p, int radius) {
		return p.level() == p.level().getServer().overworld() && Math.abs(p.getX() - (at.getX() + 0.5)) <= radius + 0.5
				&& Math.abs(p.getZ() - (at.getZ() + 0.5)) <= radius + 0.5 && Math.abs(p.getY() - at.getY()) < 4;
	}

	private static void tickCache(MinecraftServer server, List<ServerPlayer> players, long t) {
		for (ServerPlayer p : players) {
			if (near(p, CACHE_RADIUS + 2) && CAME.add(p.getUUID())) {
				Goals.add(server, p.getUUID(), "cache", 1);
			}
		}
		ServerLevel level = server.overworld();
		RandomSource random = level.getRandom();
		if (!bigOpen && t - openedAt >= BIG_CHEST) {
			// The glass case opens into the big chest.
			bigOpen = true;
			chest(level, at, BattleDirector.supplyLoot(random));
			save(server);
			level.playSound(null, at, SoundEvents.CHEST_OPEN, SoundSource.BLOCKS, 4.0F, 0.5F);
			level.sendParticles(ParticleTypes.TOTEM_OF_UNDYING, at.getX() + 0.5, at.getY() + 1, at.getZ() + 0.5, 40, 0.5, 0.8, 0.5, 0.3);
			tell(players, Component.literal("The big chest in the Supply Cache is open!").withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD));
			for (ServerPlayer p : players) {
				p.level().playSound(null, p.blockPosition(), SoundEvents.NOTE_BLOCK_BELL.value(), SoundSource.PLAYERS, 0.9F, 1.5F);
			}
		}
		if (!refilled && t - openedAt >= REFILL) {
			// Fresh supplies in three of the ring chests.
			refilled = true;
			List<BlockPos> ring = new ArrayList<>(CHESTS);
			ring.remove(at);
			java.util.Collections.shuffle(ring, new java.util.Random(random.nextLong()));
			for (BlockPos pos : ring.subList(0, Math.min(3, ring.size()))) {
				if (level.getBlockEntity(pos) instanceof ChestBlockEntity chest) {
					for (ItemStack stack : ringLoot(random)) {
						for (int slot = 0; slot < chest.getContainerSize(); slot++) {
							if (chest.getItem(slot).isEmpty()) {
								chest.setItem(slot, stack);
								break;
							}
						}
					}
					level.sendParticles(ParticleTypes.CLOUD, pos.getX() + 0.5, pos.getY() + 1.2, pos.getZ() + 0.5, 12, 0.3, 0.3, 0.3, 0.02);
				}
			}
			level.playSound(null, at, SoundEvents.FIREWORK_ROCKET_BLAST, SoundSource.BLOCKS, 3.0F, 1.0F);
			tell(players, Component.literal("Fresh supplies just landed in the Supply Cache!").withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD));
		}
		if (bigOpen && refilled && chestsLeft(level) == 0 && endsAt - t > 30_000L) {
			endsAt = t + 30_000L; // all taken: it goes soon after
			warnedEnd = true;
		}
	}

	private static int chestsLeft(ServerLevel level) {
		int left = 0;
		for (BlockPos pos : CHESTS) {
			if (level.getBlockEntity(pos) instanceof ChestBlockEntity chest && !chest.isEmpty()) {
				left++;
			}
		}
		return left;
	}

	private static void tickShrine(MinecraftServer server, List<ServerPlayer> players) {
		List<ServerPlayer> in = new ArrayList<>();
		for (ServerPlayer p : players) {
			if (near(p, SHRINE_RADIUS) && p.isAlive()) {
				in.add(p);
				p.addEffect(new MobEffectInstance(MobEffects.GLOWING, 40, 0, false, false));
			}
		}
		contested = in.size() > 1;
		UUID was = holder;
		holder = in.size() == 1 ? in.get(0).getUUID() : null;
		if (holder != null) {
			ServerPlayer p = in.get(0);
			int held = HELD.merge(holder, 1, Integer::sum);
			if (held % SHRINE_EVERY == 0) {
				Grid.deposit(holder, 1000L);
				p.sendOverlayMessage(Component.literal("+1 ruby: you hold the Ruby Shrine").withStyle(ChatFormatting.LIGHT_PURPLE));
				p.level().playSound(null, p.blockPosition(), SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.8F, 1.4F);
			}
			if (!holder.equals(was)) {
				tell(players, Component.literal(p.getName().getString() + " holds the Ruby Shrine!").withStyle(ChatFormatting.LIGHT_PURPLE));
			}
		}
	}

	/** The shrine's over: whoever held it longest gets the bonus. */
	private static String shrineResult(MinecraftServer server, List<ServerPlayer> players) {
		UUID best = null;
		int most = 0;
		for (var e : HELD.entrySet()) {
			if (e.getValue() > most) {
				best = e.getKey();
				most = e.getValue();
			}
		}
		if (best == null) {
			return "The Ruby Shrine went dark. Nobody held it.";
		}
		Grid.deposit(best, SHRINE_BONUS * 1000L);
		Goals.add(server, best, "shrine", 1);
		var record = SeasonData.get().players.get(best.toString());
		String name = record == null || record.name.isEmpty() ? "Someone" : record.name;
		ServerPlayer winner = server.getPlayerList().getPlayer(best);
		if (winner != null) {
			winner.level().playSound(null, winner.blockPosition(), SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundSource.PLAYERS, 0.8F, 1.0F);
		}
		return "The Ruby Shrine went dark. " + name + " held it longest (" + most + "s) and gets " + SHRINE_BONUS + " bonus rubies!";
	}

	// ----- The Stone Titan -----

	/** Is this the Titan the world event is running? */
	public static boolean isTitan(UUID id) {
		return id != null && id.equals(titanId) && kind == Kind.TITAN;
	}

	/** The Titan, if it's loaded. */
	private static dev.rubymod.entity.TitanEntity titan(ServerLevel level) {
		if (titanId == null) {
			return null;
		}
		if (level.getEntity(titanId) instanceof dev.rubymod.entity.TitanEntity e) {
			titanRef = e;
			return e;
		}
		return titanRef != null && !titanRef.isRemoved() ? titanRef : null;
	}

	public static dev.rubymod.entity.TitanEntity titanForTest(ServerLevel level) {
		return titan(level);
	}

	private static void tickTitan(MinecraftServer server, List<ServerPlayer> players, long t) {
		ServerLevel level = server.overworld();
		dev.rubymod.entity.TitanEntity titan = titan(level);
		if (titan == null) {
			// Unloaded with nobody near (it waits where it is), or gone.
			if (titanRef != null && titanRef.isRemoved() && titanRef.getRemovalReason() != null && titanRef.getRemovalReason().shouldSave()) {
				return;
			}
			if (titanRef != null && titanRef.isDeadOrDying()) {
				finish(server, players, titanDown(server, players, titanRef));
			} else {
				finish(server, players, "The Stone Titan is gone.");
			}
			return;
		}
		titan.shareDamage(TITAN_DAMAGE);
		titan.setHome(at);
		if (titan.isDeadOrDying()) {
			finish(server, players, titanDown(server, players, titan));
			return;
		}
		// Its health bar, for everyone near it.
		TITAN_BAR.setProgress(Mth.clamp(titan.getHealth() / titan.getMaxHealth(), 0, 1));
		for (ServerPlayer p : server.getPlayerList().getPlayers()) {
			boolean near = p.level() == level && p.distanceToSqr(titan) < 96 * 96;
			if (near) {
				TITAN_BAR.addPlayer(p);
			} else {
				TITAN_BAR.removePlayer(p);
			}
		}
		if (!warnedEnd && endsAt - t <= 60_000L) {
			warnedEnd = true;
			tell(players, Component.literal("The Stone Titan walks off into the hills in a minute.").withStyle(ChatFormatting.GRAY));
		}
		if (t >= endsAt) {
			finish(server, players, "The Stone Titan walked off into the hills.");
		}
	}

	/**
	 * Each fighter's rubies from a Titan: the pool split by the damage each did (at least 2 each), and the prize on top
	 * for whoever did the most.
	 */
	public static Map<UUID, Integer> titanShares(Map<UUID, Float> damage) {
		Map<UUID, Integer> out = new LinkedHashMap<>();
		float total = 0;
		UUID top = null;
		for (var e : damage.entrySet()) {
			if (e.getValue() > 0) {
				total += e.getValue();
				if (top == null || e.getValue() > damage.get(top)) {
					top = e.getKey();
				}
			}
		}
		if (top == null) {
			return out;
		}
		int pool = TITAN_POOL + TITAN_POOL_EACH * (int) damage.values().stream().filter(v -> v > 0).count();
		List<Map.Entry<UUID, Float>> list = new ArrayList<>(damage.entrySet());
		list.sort((a, b) -> Float.compare(b.getValue(), a.getValue()));
		for (var e : list) {
			if (e.getValue() <= 0) {
				continue;
			}
			int share = Math.max(2, (int) Math.floor(pool * e.getValue() / total));
			out.put(e.getKey(), share + (e.getKey().equals(top) ? TITAN_PRIZE : 0));
		}
		return out;
	}

	/** The Titan fell: rubies into everyone's bank by the damage they did, the prize to the top fighter, and a burst of rubies on the ground. */
	private static String titanDown(MinecraftServer server, List<ServerPlayer> players, dev.rubymod.entity.TitanEntity titan) {
		ServerLevel level = server.overworld();
		Vec3 body = titan.position();
		level.playSound(null, body.x, body.y, body.z, SoundEvents.GENERIC_EXPLODE.value(), SoundSource.HOSTILE, 4.0F, 0.5F);
		level.playSound(null, body.x, body.y, body.z, SoundEvents.AMETHYST_BLOCK_BREAK, SoundSource.HOSTILE, 4.0F, 0.5F);
		level.sendParticles(new net.minecraft.core.particles.BlockParticleOption(ParticleTypes.BLOCK, ModBlocks.RUBY_BLOCK.defaultBlockState()), body.x,
				body.y + 4, body.z, 200, 1.5, 3, 1.5, 0.4);
		level.sendParticles(new net.minecraft.core.particles.BlockParticleOption(ParticleTypes.BLOCK, Blocks.STONE.defaultBlockState()), body.x,
				body.y + 4, body.z, 200, 1.5, 3, 1.5, 0.4);
		Explosions.shake(level, body, 1.5F, 20);
		// Some rubies spill on the ground for anyone quick.
		for (int i = 0; i < 6; i++) {
			var drop = new net.minecraft.world.entity.item.ItemEntity(level, body.x, body.y + 2, body.z, new ItemStack(ModItems.RUBY, 1));
			drop.setDeltaMovement((level.getRandom().nextDouble() - 0.5) * 0.5, 0.4, (level.getRandom().nextDouble() - 0.5) * 0.5);
			level.addFreshEntity(drop);
		}
		Map<UUID, Integer> shares = titanShares(TITAN_DAMAGE);
		if (shares.isEmpty()) {
			return "The Stone Titan crumbled to rubble. Nobody fought it.";
		}
		float total = 0;
		for (float v : TITAN_DAMAGE.values()) {
			total += Math.max(0, v);
		}
		List<String> parts = new ArrayList<>();
		boolean first = true;
		for (var e : shares.entrySet()) {
			UUID id = e.getKey();
			Grid.deposit(id, e.getValue() * 1000L);
			ServerPlayer p = server.getPlayerList().getPlayer(id);
			var record = SeasonData.get().players.get(id.toString());
			String n = p != null ? p.getName().getString() : record == null || record.name.isEmpty() ? "someone" : record.name;
			int pct = Math.round(100 * TITAN_DAMAGE.getOrDefault(id, 0F) / total);
			parts.add(n + " " + pct + "% (+" + e.getValue() + ")");
			if (first) {
				// The top fighter's prize: a crate's worth of Armory gear.
				if (p != null) {
					for (ItemStack stack : BattleDirector.supplyLoot(level.getRandom())) {
						if (!p.getInventory().add(stack)) {
							p.drop(stack, false, net.minecraft.util.Prediction.SERVER_ONLY);
						}
					}
					p.level().playSound(null, p.blockPosition(), SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundSource.PLAYERS, 0.8F, 1.0F);
				}
				first = false;
			}
			if (p != null) {
				p.sendOverlayMessage(Component.literal("+" + e.getValue() + " rubies from the Stone Titan").withStyle(ChatFormatting.GOLD));
			}
		}
		return "The Stone Titan fell! " + String.join(", ", parts) + ". " + parts.get(0).split(" ")[0] + " did the most and gets the prize.";
	}

	/** The banner along the top: what, where, how far, and how long. */
	private static void status(List<ServerPlayer> players, long t) {
		if (kind == null) {
			return;
		}
		if (kind == Kind.TITAN && open) {
			titanStatus(players, t);
			return;
		}
		int left = kind == Kind.CACHE && open && !players.isEmpty() ? chestsLeft(players.get(0).level().getServer().overworld()) : 0;
		long ms = !open ? opensAt - t : endsAt == Long.MAX_VALUE ? 0 : endsAt - t;
		Waypoints.global(kind.title + (ms > 0 ? " " + clock(ms) : ""), at, kind.marker, (int) (ms / 1000) + 60);
		String leaders = kind == Kind.SHRINE && open && !players.isEmpty() ? leaders(players.get(0).level().getServer()) : "";
		for (ServerPlayer p : players) {
			String where;
			int dist = Integer.MAX_VALUE;
			if (p.level() == p.level().getServer().overworld()) {
				double dx = at.getX() + 0.5 - p.getX();
				double dz = at.getZ() + 0.5 - p.getZ();
				dist = (int) Math.round(Math.sqrt(dx * dx + dz * dz));
				where = dist < 12 ? "here" : dist + " m " + compass(dx, dz);
			} else {
				where = at.getX() + ", " + at.getZ();
			}
			String text;
			if (!open) {
				text = kind.title.toUpperCase(java.util.Locale.ROOT) + " in " + clock(opensAt - t) + "   " + where;
			} else if (kind == Kind.CACHE) {
				String next = !bigOpen ? "big chest in " + clock(openedAt + BIG_CHEST - t)
						: !refilled ? left + (left == 1 ? " chest" : " chests") + " left, more in " + clock(openedAt + REFILL - t)
						: left + (left == 1 ? " chest" : " chests") + " left";
				text = "SUPPLY CACHE   " + next + "   " + where + "   " + clock(endsAt - t);
			} else {
				String who = contested ? "CONTESTED" : holder == null ? "nobody holds it" : holder.equals(p.getUUID())
						? "yours, ruby in " + (SHRINE_EVERY - HELD.getOrDefault(holder, 0) % SHRINE_EVERY) + "s"
						: "held by " + name(p.level().getServer(), holder);
				// Close by, who's held it longest (the race for the bonus); further off, how to get there.
				// Close by, a second line: who's held it longest (the race for the bonus).
				text = "RUBY SHRINE  " + who + "  " + (dist < 40 ? clock(endsAt - t) : where + "  " + clock(endsAt - t))
						+ (dist < 40 && !leaders.isEmpty() ? "\nLongest: " + leaders : "");
			}
			dev.rubymod.net.Net.send(p, new dev.rubymod.net.MorePayloads.EventStatus(text, kind.color));
		}
	}

	/** The banner while the Titan walks, and its marker on the map (which goes where it goes). */
	private static void titanStatus(List<ServerPlayer> players, long t) {
		if (players.isEmpty()) {
			return;
		}
		ServerLevel level = players.get(0).level().getServer().overworld();
		dev.rubymod.entity.TitanEntity titan = titan(level);
		BlockPos where = titan == null ? at : titan.blockPosition();
		if (titanMark != null && !titanMark.equals(where)) {
			Waypoints.clearGlobal(titanMark);
		}
		titanMark = where;
		Waypoints.global(kind.title + " " + clock(endsAt - t), where, kind.marker, (int) ((endsAt - t) / 1000) + 60);
		float total = 0;
		for (float v : TITAN_DAMAGE.values()) {
			total += Math.max(0, v);
		}
		int health = titan == null ? 0 : Math.round(100 * titan.getHealth() / titan.getMaxHealth());
		for (ServerPlayer p : players) {
			String dist;
			if (p.level() == level) {
				double dx = where.getX() + 0.5 - p.getX();
				double dz = where.getZ() + 0.5 - p.getZ();
				int d = (int) Math.round(Math.sqrt(dx * dx + dz * dz));
				dist = d < 16 ? "here" : d + " m " + compass(dx, dz);
			} else {
				dist = where.getX() + ", " + where.getZ();
			}
			float mine = TITAN_DAMAGE.getOrDefault(p.getUUID(), 0F);
			String share = mine > 0 && total > 0 ? "   you: " + Math.round(100 * mine / total) + "% of the damage" : "";
			dev.rubymod.net.Net.send(p, new dev.rubymod.net.MorePayloads.EventStatus("STONE TITAN  " + health + "%" + share + "   " + dist + "   " + clock(endsAt - t),
					kind.color));
		}
	}

	/** "Alice 1:20, Bob 0:40": who's held the shrine longest so far (top two). */
	private static String leaders(MinecraftServer server) {
		List<Map.Entry<UUID, Integer>> list = new ArrayList<>(HELD.entrySet());
		list.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
		List<String> out = new ArrayList<>();
		for (var e : list.subList(0, Math.min(2, list.size()))) {
			var record = SeasonData.get().players.get(e.getKey().toString());
			String n = server.getPlayerList().getPlayer(e.getKey()) instanceof ServerPlayer p ? p.getName().getString()
					: record == null || record.name.isEmpty() ? "someone" : record.name;
			out.add(n + " " + clock(e.getValue() * 1000L));
		}
		return String.join(", ", out);
	}

	public static String leadersForTest(MinecraftServer server) {
		return leaders(server);
	}

	// ----- Saved, so a crash can't leave an event's build behind -----

	private static java.nio.file.Path file(MinecraftServer server) {
		return server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).resolve("rubywars").resolve("world_event.txt");
	}

	/** What the event has built over (and the chunks it holds), written down as it goes. */
	private static void save(MinecraftServer server) {
		List<String> lines = new ArrayList<>();
		for (long chunk : FORCED) {
			lines.add("chunk " + (int) (chunk >> 32) + " " + (int) chunk);
		}
		for (BlockPos pos : CHESTS) {
			lines.add("chest " + pos.getX() + " " + pos.getY() + " " + pos.getZ());
		}
		for (var e : RESTORE.entrySet()) {
			BlockPos pos = e.getKey();
			lines.add("block " + pos.getX() + " " + pos.getY() + " " + pos.getZ() + " "
					+ net.minecraft.commands.arguments.blocks.BlockStateParser.serialize(e.getValue()));
		}
		try {
			java.nio.file.Files.createDirectories(file(server).getParent());
			SafeFiles.writeLines(file(server), lines);
		} catch (java.io.IOException ex) {
			dev.rubymod.RubyMod.LOGGER.warn("Couldn't write down the world event", ex);
		}
	}

	private static void forget(MinecraftServer server) {
		try {
			java.nio.file.Files.deleteIfExists(file(server));
		} catch (java.io.IOException ex) {
			dev.rubymod.RubyMod.LOGGER.warn("Couldn't clear the world event file", ex);
		}
	}

	/** On start: an event the server went down in the middle of (a crash) is tidied away, as if it had ended. */
	public static void recover(MinecraftServer server) {
		java.nio.file.Path f = file(server);
		if (!java.nio.file.Files.exists(f)) {
			return;
		}
		ServerLevel level = server.overworld();
		int blocks = 0;
		try {
			List<String> lines = java.nio.file.Files.readAllLines(f);
			var lookup = level.holderLookup(net.minecraft.core.registries.Registries.BLOCK);
			for (String line : lines) {
				String[] w = line.split(" ", 5);
				if (w[0].equals("chest") && level.getBlockEntity(new BlockPos(Integer.parseInt(w[1]), Integer.parseInt(w[2]), Integer.parseInt(w[3])))
						instanceof ChestBlockEntity chest) {
					chest.clearContent();
				}
			}
			java.util.Collections.reverse(lines);
			for (String line : lines) {
				String[] w = line.split(" ", 5);
				try {
					if (w[0].equals("block")) {
						BlockState state = net.minecraft.commands.arguments.blocks.BlockStateParser.parseForBlock(lookup, w[4], false).blockState();
						level.setBlockAndUpdate(new BlockPos(Integer.parseInt(w[1]), Integer.parseInt(w[2]), Integer.parseInt(w[3])), state);
						blocks++;
					} else if (w[0].equals("chunk")) {
						level.setChunkForced(Integer.parseInt(w[1]), Integer.parseInt(w[2]), false);
					}
				} catch (Exception ex) {
					dev.rubymod.RubyMod.LOGGER.warn("World event tidy-up: skipped '{}'", line);
				}
			}
		} catch (java.io.IOException ex) {
			dev.rubymod.RubyMod.LOGGER.warn("Couldn't read the world event file", ex);
		}
		forget(server);
		dev.rubymod.RubyMod.LOGGER.info("Tidied away a world event left from before the restart ({} blocks put back)", blocks);
	}

	private static String name(MinecraftServer server, UUID id) {
		ServerPlayer p = server.getPlayerList().getPlayer(id);
		return p == null ? "someone" : p.getName().getString();
	}

	private static String clock(long ms) {
		long s = Math.max(0, (ms + 999) / 1000);
		return s / 60 + ":" + (s % 60 < 10 ? "0" : "") + s % 60;
	}

	private static String compass(double dx, double dz) {
		double angle = Math.toDegrees(Math.atan2(dz, dx));
		String[] names = {"E", "SE", "S", "SW", "W", "NW", "N", "NE"};
		return names[Math.floorMod(Math.round((float) angle / 45.0F), 8)];
	}

	private static void tell(List<ServerPlayer> players, Component message) {
		for (ServerPlayer p : players) {
			p.sendSystemMessage(message);
		}
	}

	/** For /rubywars status: what's on and where (empty when nothing is). */
	public static String describe() {
		if (kind == null || at == null) {
			return "";
		}
		long t = now();
		String when = !open ? "opens in " + clock(opensAt - t) : endsAt == Long.MAX_VALUE ? "on now" : clock(endsAt - t) + " left";
		return kind.title + " at " + at.getX() + ", " + at.getZ() + " (" + when + ")";
	}

	// ----- For tests and admins -----

	/** End whatever's on now (ground put back). */
	public static void stop(MinecraftServer server) {
		if (kind != null) {
			finish(server, inRubyWars(server), "");
		}
	}

	/** Move the clock on (tests). */
	public static void advance(long ms) {
		skew += ms;
	}

	public static int chestsLeftForTest(ServerLevel level) {
		return chestsLeft(level);
	}

	public static void reset() {
		RESTORE.clear();
		CHESTS.clear();
		PLACED.clear();
		FORCED.clear();
		CAME.clear();
		HELD.clear();
		bigOpen = false;
		refilled = false;
		kind = null;
		at = null;
		open = false;
		played = 0;
		rotation = 0;
		skew = 0;
	}
}
