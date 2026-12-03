package dev.rubymod.game;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import dev.rubymod.block.DefenseBlock;
import dev.rubymod.block.DefenseBlockEntity;
import dev.rubymod.industry.MachineBlockEntity;
import dev.rubymod.industry.MachineKind;
import dev.rubymod.net.MorePayloads;
import dev.rubymod.net.Net;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;

/**
 * "What does each defense cover?": press O (the range view), or hold a defense (a turret, Tesla Coil, air defense,
 * sensor or Shield Generator) in your own base, and every defense there shows its reach, drawn on your screen only
 * ({@code DefenseRangeView} on the client). Red rings on the ground: what turrets and Tesla Coils hit. Blue domes: what
 * shoots down aircraft and missiles. Yellow rings: what sensors notice. Pink: the Shield's bubble. Your own base (or
 * your squad's) only, never anyone else's.
 */
public final class DefenseCoverage {
	private DefenseCoverage() {
	}

	public static final int GROUND = 0xFF4040;
	public static final int AIR = 0x40A0FF;
	public static final int SENSOR = 0xFFD040;
	public static final int SHIELD = 0xFF4D88;

	/** One defense's reach: where, how far, and which kind of outline. */
	public record Reach(Vec3 at, double range, int color, String name) {
	}

	private static final Set<UUID> TOLD = new HashSet<>();
	private static final Map<UUID, List<Reach>> CACHE = new HashMap<>();
	private static final Map<UUID, Long> CACHED_AT = new HashMap<>();

	/** Is this a defense you'd want to see the reach of? */
	public static boolean isDefense(ItemStack stack) {
		if (!(stack.getItem() instanceof BlockItem bi)) {
			return false;
		}
		if (bi.getBlock() instanceof DefenseBlock db) {
			return DefenseBlockEntity.reach(db.kind()) > 0;
		}
		if (bi.getBlock() instanceof dev.rubymod.industry.MachineBlock mb) {
			return mb.kind() == MachineKind.SHIELD_GENERATOR || mb.kind() == MachineKind.POINT_DEFENSE || mb.kind() == MachineKind.TESLA_COIL;
		}
		return false;
	}

	/** Every defense in this base, and its reach. */
	public static List<Reach> scan(ServerLevel level, SeasonData.Claim claim) {
		List<Reach> out = new ArrayList<>();
		BlockPos heart = claim.pos();
		int r = claim.radius();
		for (int cx = (heart.getX() - r) >> 4; cx <= (heart.getX() + r) >> 4; cx++) {
			for (int cz = (heart.getZ() - r) >> 4; cz <= (heart.getZ() + r) >> 4; cz++) {
				if (!level.hasChunk(cx, cz)) {
					continue;
				}
				for (BlockEntity be : level.getChunk(cx, cz).getBlockEntities().values()) {
					BlockPos pos = be.getBlockPos();
					if (SeasonData.get().claimAt(Rules.dim(level), pos.getX(), pos.getZ()) != claim) {
						continue;
					}
					Vec3 at = Vec3.atCenterOf(pos);
					if (be instanceof DefenseBlockEntity && be.getBlockState().getBlock() instanceof DefenseBlock db) {
						double range = DefenseBlockEntity.reach(db.kind());
						if (range > 0) {
							int color = switch (db.kind()) {
								case INTERCEPTOR, FLAK, SAM -> AIR;
								case RADAR, SEISMIC, ALARM -> SENSOR;
								default -> GROUND;
							};
							out.add(new Reach(at, range, color, be.getBlockState().getBlock().getName().getString()));
						}
					} else if (be instanceof MachineBlockEntity m) {
						MachineKind k = m.kind();
						int color = k == MachineKind.SHIELD_GENERATOR ? SHIELD : k == MachineKind.POINT_DEFENSE ? AIR : k == MachineKind.TESLA_COIL ? GROUND : 0;
						if (color != 0) {
							out.add(new Reach(at, k.radius(m.tier()), color, be.getBlockState().getBlock().getName().getString()));
						}
					}
				}
			}
		}
		return out;
	}

	/** Who has the range view switched on (the key: see it without holding anything). */
	private static final Set<UUID> SHOWING = new HashSet<>();
	/** Who we've sent ranges to and not yet told to hide them. */
	private static final Set<UUID> SENT = new HashSet<>();

	/** The range view key: on (your base's ranges show wherever you are near it) or off. */
	public static void toggle(ServerPlayer p, boolean on) {
		if (!on) {
			SHOWING.remove(p.getUUID());
			p.sendOverlayMessage(Component.literal("Defense ranges hidden").withStyle(ChatFormatting.GRAY));
			return;
		}
		SHOWING.add(p.getUUID());
		CACHED_AT.remove(p.getUUID());
		SeasonData.Claim claim = viewing(p);
		p.sendOverlayMessage(claim == null ? Component.literal("You need a base of your own (or your squad's) to see its defense ranges.").withStyle(ChatFormatting.YELLOW)
				: Component.literal(LEGEND).withStyle(ChatFormatting.AQUA));
		if (claim != null) {
			Goals.add(p.level().getServer(), p.getUUID(), "coverage", 1);
		}
	}

	private static final String LEGEND = "Pink: Shield bubble  |  Blue: air defense  |  Red: turrets  |  Yellow: sensors";

	/** Which base's ranges this player sees: the one they're standing in if it's theirs (or their squad's), else their own. */
	public static SeasonData.Claim viewing(ServerPlayer p) {
		SeasonData.Claim here = Rules.baseAt(p.level(), p.blockPosition());
		if (here != null && !here.destroyed && here.canUse(p.getUUID())) {
			return here;
		}
		SeasonData.Claim mine = SeasonData.get().claimOf(p.getUUID());
		return mine != null && !mine.destroyed && Rules.dim(p.level()).equals(mine.dimension) ? mine : null;
	}

	/**
	 * Twice a second: send the ranges to anyone with the range view on, or holding a defense in their own base (the words
	 * once a second, while holding one). The client draws them (only that player sees them).
	 */
	public static void tick(MinecraftServer server, boolean second) {
		for (ServerPlayer p : server.getPlayerList().getPlayers()) {
			UUID id = p.getUUID();
			SeasonData.Claim claim = null;
			boolean holding = false;
			if (!p.isSpectator() && p.level() instanceof ServerLevel) {
				claim = viewing(p);
				SeasonData.Claim here = Rules.baseAt(p.level(), p.blockPosition());
				holding = claim != null && claim == here && isDefense(p.getMainHandItem());
				if (!holding && !SHOWING.contains(id)) {
					claim = null;
				}
			}
			if (claim == null) {
				if (SENT.remove(id)) {
					Net.send(p, new MorePayloads.DefenseRanges(List.of()));
				}
				continue;
			}
			ServerLevel level = (ServerLevel) p.level();
			long now = server.getTickCount();
			List<Reach> reach = CACHE.get(id);
			boolean fresh = reach == null || now - CACHED_AT.getOrDefault(id, -1000L) > 100;
			if (fresh) {
				reach = scan(level, claim);
				CACHE.put(id, reach);
				CACHED_AT.put(id, now);
			}
			if (fresh || second || SENT.add(id)) {
				List<MorePayloads.DefenseRange> out = new ArrayList<>();
				for (Reach r : reach) {
					out.add(new MorePayloads.DefenseRange(r.at().x, r.at().y, r.at().z, (float) r.range(), r.color()));
				}
				Net.send(p, new MorePayloads.DefenseRanges(out));
				SENT.add(id);
			}
			if (holding) {
				if (second) {
					p.sendSystemMessage(Component.literal(reach.isEmpty() ? "No defenses in this base yet: place one and its reach shows here." : LEGEND)
							.withStyle(ChatFormatting.GRAY), true);
				}
				if (TOLD.add(id)) {
					p.sendSystemMessage(Component.literal("Holding a defense shows what your defenses cover (only you see it). Gaps are where attackers get in! "
							+ "Press O to keep them showing.").withStyle(ChatFormatting.AQUA));
				}
				if (!reach.isEmpty()) {
					Goals.add(server, id, "coverage", 1);
				}
			}
		}
	}

	public static void forget(UUID player) {
		SHOWING.remove(player);
		SENT.remove(player);
		CACHE.remove(player);
		CACHED_AT.remove(player);
	}
}
