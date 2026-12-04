package dev.rubymod.game;

import java.util.List;
import java.util.Map;

import dev.rubymod.net.MorePayloads;
import dev.rubymod.net.Net;

import net.minecraft.server.level.ServerPlayer;

/**
 * The how-to card: three pictures and three sentences, so nobody has to be told the rules. It's up while you wait in
 * a game's lobby (and for the first seconds after joining the Horde, the Rift or the convoy), and gone when the round starts.
 */
public final class HowTo {
	/** mode -> title, then three "item|sentence" lines. */
	private static final Map<String, List<String>> CARDS = Map.ofEntries(
			Map.entry("gungame", List.of("Gun Game", "rubymod:arr_rifle|Every kill gives you the next weapon.",
					"rubymod:ruby_sword|The last one is the Golden Blade: one kill with it wins.", "minecraft:iron_sword|Get stabbed and you drop back a weapon.")),
			Map.entry("hideseek", List.of("Hide & Seek", "minecraft:barrel|Hiders: right-click a block to look like it, then stand still.",
					"minecraft:iron_sword|Seekers: hit anything that looks out of place.", "minecraft:feather|Hiders: use the feather to taunt for bonus points.")),
			Map.entry("infection", List.of("Infection", "minecraft:zombie_head|Zombies: catch a survivor and they join you.",
					"rubymod:combat_shotgun|Survivors: hold out for four minutes.", "rubymod:ruby_minigun|The last survivor gets a minigun.")),
			Map.entry("koth", List.of("King of the Hill", "minecraft:gold_block|Stand on the gold to score. First to 75 wins.",
					"minecraft:clock|The gold shrinks, then moves, every minute.", "minecraft:lightning_rod|Step off when lightning is on its way!")),
			Map.entry("ctf", List.of("Capture the Flag", "minecraft:red_wool|Grab their flag and carry it back to yours.",
					"rubymod:sandbags|You get 20 seconds to build defences first.", "minecraft:iron_bars|Right-click the ground with the Instant Barricade.")),
			Map.entry("tanks", List.of("Tank Battle", "rubymod:tank|W A S D to drive. Aim with the mouse, click to fire.",
					"minecraft:anvil|Pick-ups (if they're on): drive over them for repair, rapid fire, mines.", "minecraft:stone_bricks|You can drive straight through walls and trees.")),
			Map.entry("air", List.of("Air Battle", "rubymod:fighter_jet|Hold W to speed up, then look up to take off.",
					"minecraft:nether_star|Rings (if they're on): fly through to rearm and repair.", "minecraft:gold_ingot|The Ace glows, and is worth two knockouts.")),
			Map.entry("skyrace", List.of("Sky Race", "rubymod:jetpack|Go through every ring, in order, for two laps.",
					"minecraft:lime_concrete|Green rings give you a boost.", "minecraft:amethyst_shard|The purple ghost is the record run: beat it!")),
			Map.entry("build", List.of("Build Battle", "minecraft:grass_block|Five minutes to build the theme on your plot.",
					"minecraft:lime_wool|Then rate everyone's build with the wool in your hand.", "minecraft:firework_rocket|The best build wins!")),
			Map.entry("machines", List.of("War Machines", "minecraft:lodestone|Build round the Helm (the lodestone): that's your seat.",
					"minecraft:blast_furnace|Blast Furnace = engine, Dispenser = cannon, Dropper = rocket pods. Heavy blocks are tough but slow.",
					"minecraft:dispenser|Then battle: W/S drive, A/D turn, click to fire. Lose the Helm and you're out!")),
			Map.entry("coasters", List.of("Ruby Coaster Park", "minecraft:rail|This spot is yours: right-click pieces in your hotbar to build.",
					"minecraft:paper|Next page (the paper) for more pieces, and tools: change any piece, name it, laps.",
					"minecraft:minecart|Press Ride! at any station to ride. Friends can hop on the same train.")),
			Map.entry("board", List.of("Party Board", "minecraft:slime_ball|On your turn, right-click the dice to roll.",
					"minecraft:gold_block|Pass the gold star with 20 coins to buy it. Most stars wins!",
					"minecraft:firework_rocket|After every round: a quick minigame for 10 coins.")),
			Map.entry("pie", List.of("Pie Mystery", "minecraft:pumpkin_pie|One of you is the secret Prankster, pieing people!",
					"minecraft:paper|Grab the paper ?s round town: each is a clue. The Detective hears them all.",
					"minecraft:compass|Detective: point your glass at the Prankster and right-click to catch them.")),
			Map.entry("rush", List.of("Ruby Rush", "minecraft:chest|Drop in and grab gear from the chests.",
					"minecraft:red_stained_glass|Stay inside the zone as it closes in.", "minecraft:golden_helmet|Last one standing wins.")),
			Map.entry("horde", List.of("Co-op Horde", "rubymod:ruby_block|Protect the Ruby Core, wave after wave.",
					"rubymod:ruby|Spend the team's rubies at the Armory between waves.", "minecraft:golden_apple|Stand by a downed teammate to get them back up.")),
			Map.entry("rift", List.of("Ruby Rift", "minecraft:iron_door|Clear each room, then choose a relic.",
					"minecraft:nether_star|Some pairs of relics make a COMBO.", "minecraft:ender_pearl|Press F to use your ability.")),
			Map.entry("convoy", List.of("Ruby Convoy", "rubymod:jeep|Stay near the truck: it only moves with someone close.",
					"minecraft:iron_ingot|Crouch beside the truck to repair it.", "minecraft:goat_horn|Right-click the Truck Horn to knock enemies back.")));

	private HowTo() {
	}

	/** Show this mode's card to the player for that many seconds. */
	public static void show(ServerPlayer player, String mode, int seconds) {
		List<String> card = CARDS.get(mode);
		if (card != null) {
			Net.send(player, new MorePayloads.HowTo(card.get(0), card.subList(1, card.size()), seconds));
		}
	}

	/** Take the card down (the round is starting); the help key can still bring it back. */
	public static void hide(ServerPlayer player) {
		Net.send(player, new MorePayloads.HowTo("", List.of(), 0));
	}

	/** The player left the game: its card is gone. */
	public static void forget(ServerPlayer player) {
		Net.send(player, new MorePayloads.HowTo("", List.of(), -1));
	}
}
