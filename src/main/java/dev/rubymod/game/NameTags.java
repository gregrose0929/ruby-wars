package dev.rubymod.game;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import dev.rubymod.game.party.PartyGame;
import dev.rubymod.game.party.PartyGames;
import dev.rubymod.net.MorePayloads;
import dev.rubymod.net.Net;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * No name tags over other players' heads where it's a fight: in the Ruby Wars world while a season's on (build phase
 * and Battle Day; not the lobby before it or after it's over), in duels, and in a round of the
 * competitive party games (Gun Game, Tank Battle, Air Battle, Capture the Flag, King of the Hill, Infection, Ruby Rush,
 * War Machines, Hide &amp; Seek). Teammates still see each other's names (Battle Day teams, Red and Blue). Names stay up
 * in the hub, in the co-op modes (Horde, the Rift, the Convoy) and in the friendly party games (Build Battle, the
 * Coaster Workshop, Free Roam, the Party Board, Sky Race, Pie Mystery, the Town).
 * <p>
 * The server works out, for each player, whether names are hidden and whose stay up, and tells their game when that
 * changes; the game leaves the tags off (see the client's AvatarRendererMixin).
 */
public final class NameTags {
	/** The party games where names come off during a round. */
	public static final Set<String> COMPETITIVE = Set.of("gungame", "tanks", "air", "ctf", "koth", "infection", "rush", "machines", "hideseek");

	private static final Map<UUID, MorePayloads.NameTags> SENT = new HashMap<>();

	/** On the client: names are hidden, except for these players (teammates). */
	public static boolean clientHidden;
	public static final Set<UUID> CLIENT_SHOWN = new java.util.HashSet<>();

	private NameTags() {
	}

	/** Should this player see other players' name tags hidden right now? */
	public static boolean hidden(ServerPlayer player) {
		if (Horde.playing(player) || dev.rubymod.game.rift.Rift.playing(player) || dev.rubymod.game.convoy.Convoy.playing(player)) {
			return false;
		}
		PartyGame game = PartyGames.of(player);
		if (game != null) {
			return game.inRound() && COMPETITIVE.contains(game.id);
		}
		if (Duels.inDuel(player)) {
			return true;
		}
		Phase phase = SeasonData.get().phase;
		return Hub.inRubyWarsWorld(player) && phase != Phase.LOBBY && phase != Phase.ENDED;
	}

	/** Whose names this player still sees while they're hidden: their teammates. */
	public static List<UUID> shown(ServerPlayer player) {
		PartyGame game = PartyGames.of(player);
		if (game != null) {
			return game.teammates(player);
		}
		return new ArrayList<>(Squads.mates(player.getUUID()));
	}

	public static MorePayloads.NameTags payload(ServerPlayer player) {
		boolean hidden = hidden(player);
		List<String> shown = new ArrayList<>();
		if (hidden) {
			for (UUID id : shown(player)) {
				shown.add(id.toString());
			}
		}
		return new MorePayloads.NameTags(hidden, shown);
	}

	/** Twice a second: tell each player's game when their rule changes. */
	public static void tick(MinecraftServer server) {
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			var now = payload(player);
			if (!now.equals(SENT.get(player.getUUID()))) {
				SENT.put(player.getUUID(), now);
				Net.send(player, now);
			}
		}
		SENT.keySet().removeIf(id -> server.getPlayerList().getPlayer(id) == null);
	}

	/** On the client, from the server. */
	public static void receive(boolean hidden, List<String> shown) {
		clientHidden = hidden;
		CLIENT_SHOWN.clear();
		for (String s : shown) {
			try {
				CLIENT_SHOWN.add(UUID.fromString(s));
			} catch (IllegalArgumentException ignored) {
				// A bad id is skipped.
			}
		}
	}

	/** On the client: is this other player's name tag hidden? */
	public static boolean hides(net.minecraft.world.entity.player.Player other) {
		return clientHidden && !CLIENT_SHOWN.contains(other.getUUID());
	}

	/** When a player leaves: forget what they were sent (so they're sent it fresh next time). */
	public static void forget(UUID player) {
		SENT.remove(player);
	}
}
