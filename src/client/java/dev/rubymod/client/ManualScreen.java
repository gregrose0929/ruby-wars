package dev.rubymod.client;

import java.util.List;

import dev.rubymod.client.ui.Ui;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.item.ItemStack;

/** The Field Manual (Y): short pages on everything Ruby Wars adds, so nobody has to read the README. */
public class ManualScreen extends Screen {
	private record Page(String title, String... lines) {
	}

	private static final String ROCKS = "Rock Collection";
	private static final int ROCK_COLS = 4;
	private static final int ROCK_H = 28;

	private static final List<Page> PAGES = List.of(
			new Page("Getting Started",
					"New? Try Free Roam first (H): every gun, vehicle and aircraft to play with, nothing to lose.",
					"In Ruby Wars, place your Ruby Heart: a starter base appears around it, with an Armory and a Ruby Drill that digs ore into a chest.",
					"Upgrade your Heart at the Armory (the first tab, Your Heart): a bigger claim, more health and more drills. 20 rubies, then 60.",
					"Buy defenses at the Armory before Battle Day, spend stars on upgrades (J) for tanks and jets, and grow your base. Watch for world events: they're worth leaving home for.",
					"The NEXT STEP panel (left of the screen) and the GUIDE tab (J) show what to do next, step by step."),
			new Page("The Hub",
					"Joining the server puts you in the hub. Walk into a portal to play: Ruby Wars (red), the Ruby Rift (pink), the Ruby Convoy (orange), "
							+ "Co-op Horde (green) or the party games (purple, behind you).",
					"Press H any time to switch games, or use /hub and /play rubywars|horde.",
					"Press I for your profile: your stats, and cosmetics you've earned: armor looks, trails, kill effects, truck paint, Ruby Heart looks and victory fireworks.",
					"Each Ruby Wars season you play puts a gold star after your name. More seasons unlock new Heart looks; winners get a statue in the Hall of Champions.",
					"Leaving Ruby Wars saves where you were and everything you carry; going back puts it all back.",
					"On Battle Day everyone still in the season is called back into Ruby Wars."),
			new Page("Party Games",
					"The purple portal in the hub (or H) has quick games, and Free Roam: a playground with every gun, weapon, vehicle and aircraft "
							+ "(the big red button resets it). Rounds keep going until you leave.",
					"Gun Game: a new weapon every kill. Hide & Seek: turn into a block! Infection: don't get caught by the zombies.",
					"Capture the Flag, Tank Battle and Air Battle: Red vs Blue. King of the Hill: hold the gold zone. Sky Race: jetpack, elytra and ice boat races.",
					"Build Battle: build the theme, then vote. War Machines: build your own war machine, then battle! Ruby Rush: a quick battle royale on a mini island.",
					"Party Board: a board game with minigames. Pie Mystery: catch the secret Prankster. Coaster Workshop: build a roller coaster (see Coaster Park)."),
			new Page("Co-op Horde",
					"Build a base together and protect the Ruby Core in the middle from waves of monsters. You get 2 minutes to build first.",
					"Kills and cleared waves fill the team's ruby bank. Spend it at the Armory by the Core: guns, walls, turrets, mines, Tesla Coils...",
					"Monsters smash through walls, so build strong ones. Better gear unlocks as you clear waves.",
					"Teammate down? Crouch next to them for 3 seconds to bring them back. Everyone gets one Second Wind per game.",
					"Brutes every 5th wave, fog on waves 4, 9..., an enemy gunship on waves 7, 12... (flak, SAMs, Skyhammers).",
					"Pick Easy, Normal or Hard when you start (H)."),
			new Page("Ruby Rift",
					"A co-op roguelike for 1-4: fight room to room through three acts, and after every room pick 1 of 3 relics.",
					"The map is different every run: three rooms a floor, paths that cross. Hover a room to see what it is, and plan your route.",
					"Find the three Rift Keys (beat a Burning Elite, steal 100 gold in a Vault Heist, take one at a Ruby Spring) to open a secret fourth act.",
					"Relics change how you play: lightning, napalm, ice, drones, clones, black holes... Two elements on two teammates can make a Bond relic.",
					"COMBOS: some pairs of relics switch on a bonus power by themselves (cards that would complete one say COMBO!). "
							+ "At the Arsenal, fuse two weapons; 12 pairs make a named legendary with its own special move.",
					"Your ability (pick it at the Altar of Echoes): press F (or Z). B pings what you look at for your team.",
					"Bosses change every run (each act has its own few). Hover the boss at the top of the map to see what waits.",
					"Between runs, Rift Shards buy loadouts and new relics at the Altar of Echoes (J in the Threshold). Heat makes it harder for more.",
					"Gunmen get tougher each act: Recruits (a red laser warns you before they fire), then Troopers, then Commandos."),
			new Page("Ruby Convoy",
					"Co-op for 1-4: get the Ruby Truck from the mine to the vault through five stages. Pick your job first (Gunner, Demolition, Marksman, Mechanic).",
					"The truck only drives while someone stays close, and stops while enemies crowd it. It never rolls back.",
					"Crouch next to it to repair it. Right-click the top of it to ride: the roof gun hits harder.",
					"Watch for Sappers (TNT heads) running at it, and Rocketeers aiming a red laser at it: shoot them first! Red circles: get out of them.",
					"Each stage has a job: shoot the fallen logs, wreck the tanks, guard the bridge builders, dig out of the avalanche, beat the Iron Dreadnought.",
					"Depots: repairs, jeeps, tanks and a helicopter, and everyone picks an upgrade (J if you closed it). Wrecked? A spare truck restarts the stage."),
			new Page("The Season",
					"Build until everyone's ready, then survive one Battle Day. You each have your own base: the last one standing wins (or the last team, "
							+ "if the admin turns teams on for the season: same colour, same side).",
					"Place your Ruby Heart to claim land: nobody else can build there, and you're safe inside it until Battle Day. Outside the bases you can fight, and a visitor in someone else's base can be hurt there.",
					"Battle Day: Lockdown (bases still safe: last touches, get in position), Open War (PvP, bases open, Hearts can be worn down by anything: Breaching Charges hit hardest; you respawn at your Heart, and a supply drop every 15 minutes: told 30 seconds ahead, with a beam over the spot), "
							+ "Sudden Death (Hearts shatter, the border closes on the final circle), Final Circle. The final circle is somewhere different each season: it's on your map (K) from Open War, and the top of the screen says if you're outside it.",
					"Respawns: in Lockdown and Open War you come back at your Heart while it stands (the line under the timer says so). "
							+ "Heart gone, or Sudden Death: your next death knocks you out.",
					"Knocked out? Watch: click for the next player, right-click for the one before, crouch to fly free. Or press H and play party games in the hub.",
					"Battle Day is a family appointment: it starts when the admin starts it (once everyone who wants to fight is on), and its clock pauses whenever nobody's on. "
							+ "Have to go during Sudden Death? You sit the rest out (you didn't lose). If nobody fought at all, it's no contest.",
					"When the season ends, everyone gets a wrap-up card: the winner, an award for everyone, and a \"Your base\" page with how your base held up and a "
							+ "keepsake map of the season (saved in your screenshots folder). /rubywars recap shows it again. "
							+ "Every winner goes up in the Hall of Champions, in the hub beside the path to Ruby Wars.",
					"Each new season starts fresh: a fresh island, and everyone begins again with nothing in Ruby Wars (the hub and other games keep their things).",
					"Mine Ruby Ore deep underground (or in the Ruby Crater) and spend rubies at an Armory.",
					"No monsters and no hunger: just build and stay alive. Battle Day comes when the admin starts it.",
					"Season Choices (Ruby Wars menu): fight on Battle Day or sit it out (your base stays safe), vote on a Night Battle, and choose what your base is famous for. If the admin turns teams on, you pick a team there too."),
			new Page("The Armory",
					"Right-click an Armory. The tabs down the left are kinds of things: Your Heart, Guns, Ammo, Explosives, Defenses, Air Defense, "
							+ "Vehicles, Aircraft, Machines, Building, Security, Gear and Support.",
					"Click a card to see what it does and costs, then Buy. Shift-click a card to buy it at once. Prices are green when you can afford them.",
					"Guns have a Buy ammo button. Locked things say which upgrade unlocks them: Open upgrades (or J) to spend your stars.",
					"It spends the rubies you carry first, then your bank."),
			new Page("Machines & Belts",
					"Your machines share your power: generators and solar panels fill it, Battery Banks hold more (see Power). Look at any machine to see how it's doing.",
					"A Ruby Drill keeps what it digs until you collect it, and stops when it's full. A conveyor belt or an Ore Silo next to it takes its finds away.",
					"While you're away, drills, Refineries, Assemblers and Trade Depots keep working at half speed (up to 20 minutes' worth, even when nobody's on the server), filling the silos next to them and sending things along their belts. When you're back, one note says what they made, and so does My Base.",
					"Belts run the way their yellow arrows point and feed whatever is at the end: a chest, a Refinery, a Trade Depot.",
					"The Trade Depot buys anything, and sells whatever a belt brings it. Its screen shows how close you are to your next ruby.",
					"Stopped? The machine's screen says why and what to do (No power, Full, Needs fuel...)."),
			new Page("Power",
					"All your machines share one supply of power (charge), wherever they are. Only you can put Ruby Wars equipment in your base, and nobody else's machines use your power.",
					"A Mk I Solar Panel makes 20 charge a second while the sun is on it, and nothing at night. A Mk I Combustion Generator makes 60 a second, day and night, while it has coal, charcoal, wood or lava.",
					"A Mk I Ruby Drill uses 20 a second. One panel keeps one drill going by day; for nights, store power in a Battery Bank (20,000 more charge each) or burn fuel.",
					"Your base holds 10,000 charge to start. If machines use everything you make, nothing is left to store: add a generator or more panels.",
					"The bolt bar at the top left shows how full your power is, and what it's gaining or losing. My Base in the Ruby Wars menu (M) lists every machine, what's stopped and why, and how long your power lasts.",
					"Stopped machines show as small amber dots on your minimap."),
			new Page("Belts & Sorting",
					"Belts curve by themselves: point one at the side of another and that one bends round. One joining a line that already runs on stays straight (a merge).",
					"Things on a belt are the belt's: nobody grabs them walking past, and they never vanish. A full chest at the end makes the line wait, machines too.",
					"You can walk or jump off a belt any time (stand still and it carries you; crouch to stay put). Redstone stops a belt: a lever, a button, any signal.",
					"Belt Loader: against a chest, furnace or machine, it takes things out onto the belt in front. Right-click it with an item to take only that.",
					"Belt Sorter: turns one kind of item off to its side (right-click with an item to choose). Belt Splitter: shares things between its left and right.",
					"Belt Tunnel: two facing the same way, up to 7 blocks apart, carry things under walls and floors. Belt Ramp: up a level (empty hand: switch to down).",
					"Furnaces work with belts from any side: things to cook go in the top, fuel underneath. A Loader on a furnace takes only what's cooked.",
					"Ruby Wrench: right-click a machine or belt to turn it; crouch to pick it up (it keeps its tier and settings, like a drill's Find or an Assembler's recipe; an Ore Silo keeps what's in it). Do it again on the next belt to take the whole line. Hoppers and comparators work with machines."),
			new Page("Mining & Making",
					"Prospector's Pick: right-click and it chimes (higher when you're closer) and sparkles toward the nearest Ruby Ore within 16 blocks, and says if you're warmer or colder. Crouch and right-click to look for Diamonds or any ore instead. Ruby Ore is found below Y 0.",
					"Ruby Drill buttons: Find (All, Metals or Gems: more of those, less of the rest) and Stone (Leave: plain rock stays in the hole, so the drill fills up slower). Right-click Find to go back.",
					"Where you drill matters: ore in the ground nearby comes up more often, and so do some biomes' minerals (badlands: gold, mountains: emeralds, dripstone caves: copper, the deep dark: diamonds). The drill's screen says what the ground is rich in.",
					"Crouch and right-click a drill (or any machine that makes things) with an empty hand to take everything it has made. Look at a machine to see if there's anything to collect.",
					"Ore Refinery: ore in, double out. It also cooks anything a furnace can (sand to glass, logs to charcoal, food), and coal with sand in the slot below makes gunpowder. Its screen says what it's making.",
					"Assembler: click the recipe to pick one from a grid, then feed it the parts (empty slots show faintly what goes there): ingots into blocks, torches (coal or charcoal), rails, TNT and more. Parts the new recipe can't use come back to you. Belts can feed it like any machine.",
					"Ore Silo: holds 128 stacks of one thing. Right-click with an item to put it in (click twice quickly for all of it), with an empty hand to take a stack (crouch: one). Belts and hoppers work with it, its window shows what's inside, and it keeps what it holds when you pick it up.",
					"Silos and machines, no belts needed: a drill fills the silos touching it, and each empty silo takes the first kind of thing that comes, so put a few round a drill and they sort what it digs. A Refinery or Assembler takes what it needs from a silo touching it (a silo of raw iron against a Refinery, say). Look at a silo or machine to see what it feeds or fills.",
					"Geodes turn up now and then from drills and from mining stone. Right-click one to crack it open, or crouch and right-click to crack the whole stack.",
					"My Base (M menu) shows what your machines have made this season and what's in your silos."),
			new Page(ROCKS,
					"Every mineral you find in Ruby Wars fills in a spot here (it just has to be in your inventory). Hover over one to see where it comes from. Your collection stays from season to season. Find all 16 for a little show and the Geode Glitter firework."),
			new Page("Defenses",
					"All base defenses follow one rule: they go for monsters any time, and enemy players from Open War.",
					"Try them out any time with a Practice Dummy (Armory, Defenses): put it up in your base and for a minute your Sentry Turrets and Tesla Coils fire on it, then you're told what hit it. Nothing is used up.",
					"Sentry Turrets and Flak Cannons load with Heavy Ammo (right-click them). Interceptors and SAM Sites recharge with rubies.",
					"Tesla Coils, Shield Generators and Point Defense Guns run on your power grid.",
					"Press O to see how far your base's defenses reach (only you see it; press O again to hide it): the Shield's pink bubble, blue domes for air defense (SAM, Flak, Interceptor), red rings for turrets and Tesla Coils, yellow rings for sensors like the Radar. Holding a defense in your base shows them too. A legend under the minimap says what each colour is (the Range view is in Settings too).",
					"Walls: sandbags < glass < concrete < blast doors < reinforced concrete. Buildings that lose their supports fall down."),
			new Page("Vehicles & Boats",
					"Right-click the ground (or water, for boats) with a vehicle to put it down. Right-click it to get in, Sneak to get out.",
					"Jeeps, dirt bikes and quads are quick; tanks are slow and tough. The Tunnel Borer digs under enemy walls. The Walker Mech strides over low walls and punches through the rest (Space: rockets; watch its heat). Its back vents are its weak spot. The Submarine dives (look down) and fires torpedoes; its sonar shows what's in the water but makes you glow too. Depth Charges hunt it from above. The Air Pump drains a sealed room underwater for an undersea base.",
					"Patrol Boat, Gunboat (it has a deck gun), Landing Craft: drive a jeep aboard, then Space drops the ramp on a beach.",
					"Jets need a runway (or a long flat road) to take off. An Airfield Pad repairs and rearms aircraft parked near it."),
			new Page("Battle Day Extras",
					"The admin can make Battle Day a night battle: searchlights sweep, flares light up the sky, and Night-Vision Goggles help you see.",
					"Sandstorms and blizzards roll over the desert and snow corners on Battle Day: you can't see far, and aircraft slow down.",
					"Shelled buildings come down: knock out the supports and everything above them falls."),
			new Page("Security & Moving Parts",
					"Keycard Doors open only for you (or whoever holds your keycard). A Keycard Reader powers redstone for a few seconds.",
					"Security Cameras show on a Monitor. Laser Tripwires, Seismic Sensors and Alarm Blocks warn you about intruders.",
					"The Ruby Bearing swings a drawbridge or gate; the Ruby Piston slides a wall or gate. They move every block of the kind touching their plate; right-click with an empty hand to see what (it sparkles).",
					"Door Panels make hangar doors (a wall of them) and roof hatches (a floor of them): power one, or use a Remote Control, and they all open. Lift Platforms rise with whatever is parked on them, even up through an open hatch.",
					"Remote Control: crouch + right-click a Door Panel, Lift Platform or Redstone Receiver to link it to a button (up to four things a button). Right-click to press; crouch + right-click the air for the next button.",
					"Elevators: stand on one and jump to go up to the next; sneak to go down."),
			new Page("Coaster Park",
					"The Coaster Workshop (H, or Bolt in the hub) is Ruby Coaster Park: everyone gets their own spot on the main street, kept for good.",
					"Right-click the pieces in your hotbar to build; the paper turns the page. A blue preview shows where a piece would go.",
					"Pick a Piece (page 4) to change any piece: a piece tool swaps it, Undo takes it out, Edit mode: Insert puts one in before it.",
					"Name your coaster, set its laps, copy a friend's. Ride!: at a station it rides that coaster; anywhere else it lists every coaster to pick from. Friends can hop on the same train."),
			new Page("The Map",
					"An island, the same every season. The Ruby Crater sits in the middle, full of ruby ore close to the surface.",
					"A ring of mountains surrounds it, with a pass toward each corner. Four rivers run out to the sea between the corners.",
					"Each corner has a flat meadow for a base: Green Hills, Pine Woods, Red Desert and Snow Plateau.",
					"The world border hugs the island."),
			new Page("Controls",
					"Left-click fire, hold right-click to aim, R reload.",
					"B: ping a spot on your map, or spot the enemy under your crosshair.",
					"/duel guns|vehicles|planes <player>: a 1v1 test duel in the arena, first to 10 kills. You get your own gear back after.",
					"M: the Ruby Wars menu (map, guide, profile, this manual, games, settings).  H: choose a game.  K: map.  U: minimap on/off.  O: your defense ranges.  J: guide, goals & upgrades.  I: profile.  Y: this manual.",
					"Settings (M): what the HUD shows, the guide's size, the minimap's size, toasts and the look-at panel.  In the Armory, number keys pick a tab and Enter buys.",
					"N: show or hide the how-to card for a game or vehicle.  Comma (in the hub): the park map, fly anywhere.  F9 (aircraft): full instruments.",
					"Knocked out on Battle Day: click to watch the next player, right-click the one before, crouch to fly free.",
					"In vehicles: W/S, A/D, Space (smoke / flares), Left Alt free look. Aircraft: R weapon, scroll zoom, T designate, X flares, Z autopilot, C weapon cam, G gear. Bombs: look at the target, release on IN REACH. Helicopter: WASD fly, Space/Ctrl up/down, the mouse aims."),
			new Page("Economy",
					"Generators and solar panels fill your power grid. A Ruby Drill keeps what it digs (open it to collect, or run a conveyor belt to a chest); "
							+ "the Ore Refinery doubles ore; the Trade Depot sells anything into your bank.",
					"The Vault holds rubies and pays interest. Shop purchases come out of your bank automatically.",
					"Upgrade machines Mk I to Mk V. Your Heart's tier sets how many drills you can own (1, then 2/4/6).",
					"A Vault blown open on Battle Day spills a quarter of its owner's bank."),
			new Page("Upgrades",
					"Advanced Armory gear starts locked. Press J: the GUIDE tab walks you through the season; the GOALS tab lists things to do, each worth 1 or 2 stars.",
					"Build up your base, make rubies, go to world events, fight on Battle Day, drive, fly and sail... Each goal counts once.",
					"Spend stars on the UPGRADES tab. You can't afford everything, so pick the upgrades that suit how you play."),
			new Page("World Events",
					"While you build, something worth having turns up out between the bases every so often, even when you play on your own (a Ruby Shrine waits until two or more of you are on). Everyone is told two minutes ahead (in the hub too, with a button to go back), it's on your map (K) with its time left, and a beacon's beam in its colour marks the spot.",
					"Supply Cache: a ring of chests full of Armory gear and rubies round a glass case. The case opens into a big chest 2 minutes later, and fresh supplies land 5 minutes in, so it's worth staying (or coming late). After 8 minutes it crumbles and what's left spills out.",
					"Ruby Shrine: stand inside its ring of magenta carpet alone and a ruby goes into your bank every 5 seconds (everyone in it glows). Anyone else in it and it's contested. Whoever holds it longest gets 15 more (the banner shows who's ahead).",
					"Ruby Meteor: comes down on the spot, full of ruby ore and blocks.",
					"Stone Titan: a giant rises out of the ground and walks the open land (never near a base). Anyone can fight it, and when it falls its rubies go into everyone's bank by how much damage each did; whoever did the most gets a crate of Armory gear too. It rears up before it stomps (get clear of its feet) and raises an arm before it throws a boulder (sidestep it). The glowing ruby on its back is its weak spot. After 10 minutes it walks off. It leaves you alone in a base.",
					"You can fight out there (in the build phase you're only safe in your own base), and what you carry waits in your War Grave if you fall."),
			new Page("Gear",
					"Backpacks hold 27 or 54 slots.",
					"Recon Drones mark enemies for you. Paint Kits respray vehicles.",
					"Guard Contracts hire a Rifleman or AT Gunner. Right-click a guard: follow / hold post. Sneak + right-click: pack up.",
					"When you die your gear waits in a War Grave: only you can open it for 5 minutes.",
					"Blueprints copy a structure; hold one to see where a Constructor would build it. The Armory sells ready-made ones too (Watchtower, Bunker, Gatehouse, Wall Section). "
							+ "Your own Blueprints come with you to each new season (just the designs: you gather the blocks again).",
					"A Constructor with a Blueprint of your own base can repair it: press Build in front to switch to Repair in place, and it fills holes back in where they were (inside your base, never removing anything).",
					"Architect's Wand shapes: line, wall, floor, solid box, hollow room, round tower, dome and staircase (sneak + right-click to switch).",
					"Walls: Sandbags fall to one blast, Reinforced Glass takes 2, Concrete Wall 4, Reinforced Concrete 6 (and grenades can't hurt it). Cruise missiles break any of them. A damaged wall cracks, and looking at it says how many blasts it's taken (crouch and look at any wall to see its strength).",
					"Jetpack (wear it): hold Space in the air to fly; it refuels on the ground.",
					"Holo Camo: right-click it with any block to disguise it. You walk through it; enemies hit a wall."));

	private int page;
	private final long opened = System.currentTimeMillis();
	private long turned = System.currentTimeMillis();

	public ManualScreen() {
		super(Component.literal("Field Manual"));
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	private int w() {
		return Math.min(360, width - 16);
	}

	private int h() {
		return Math.min(224, height - 16);
	}

	private int navW() {
		return 96;
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partial) {
		super.extractRenderState(g, mouseX, mouseY, partial);
		float in = Ui.ease(opened, 240);
		Ui.dim(g, width, height, in);
		int w = w();
		int h = h();
		int x = (width - w) / 2;
		int y = (height - h) / 2 + Math.round((1 - in) * 8);
		Ui.panel(g, x, y, w, h);
		Ui.heading(g, "Field Manual", x + 10, y + 9, Ui.TEXT, 1.0F, false);
		String count = (page + 1) + " of " + PAGES.size();
		Ui.text(g, count, x + w - 10 - font.width(count), y + 9, Ui.MUTED);
		// The pages, down the left.
		int nx = x + 6;
		int ny = y + 24;
		int rowH = Math.min(13, (h - 32) / PAGES.size());
		Ui.inset(g, nx, ny - 2, navW(), PAGES.size() * rowH + 4);
		for (int i = 0; i < PAGES.size(); i++) {
			int ty = ny + i * rowH;
			boolean on = i == page;
			boolean over = Ui.inside(mouseX, mouseY, nx + 2, ty, navW() - 4, rowH);
			float hv = Ui.hover("manual:" + i, over && !on);
			if (on) {
				g.fill(nx + 2, ty, nx + navW() - 2, ty + rowH - 1, 0x40E0294A);
				g.fill(nx + 2, ty, nx + 4, ty + rowH - 1, Ui.RUBY);
			} else if (hv > 0) {
				g.fill(nx + 2, ty, nx + navW() - 2, ty + rowH - 1, Ui.alpha(0x20FFFFFF, hv));
			}
			int color = on ? Ui.TEXT : Ui.mix(Ui.MUTED, Ui.DIM, hv);
			if (rowH >= 10) {
				Ui.text(g, PAGES.get(i).title(), nx + 8, ty + (rowH - 8) / 2, navW() - 12, color);
			} else {
				// A long list on a small screen: smaller letters, so the names don't run into each other.
				g.pose().pushMatrix();
				g.pose().translate(nx + 8, ty + Math.max(0, (rowH - 6) / 2));
				g.pose().scale(0.75F, 0.75F);
				Ui.text(g, PAGES.get(i).title(), 0, 0, Math.round((navW() - 12) / 0.75F), color);
				g.pose().popMatrix();
			}
		}
		// The page.
		Page p = PAGES.get(page);
		float turn = Ui.ease(turned, 180);
		int tx = x + navW() + 16;
		int ty = y + 26;
		int tw = x + w - 10 - tx;
		Ui.heading(g, p.title(), tx + Math.round((1 - turn) * 6), ty, Ui.alpha(Ui.GOLD, turn), 1.0F, false);
		ty += 15;
		// The text scrolls (mouse wheel) when a page is longer than the panel.
		int top = ty;
		int bottom = y + h - 14;
		int total = 0;
		for (String line : p.lines()) {
			total += font.split(Component.literal(line), tw).size() * 10 + 4;
		}
		boolean rocks = p.title().equals(ROCKS);
		if (rocks) {
			total += 12 + (dev.rubymod.game.Minerals.ALL.size() + ROCK_COLS - 1) / ROCK_COLS * ROCK_H;
		}
		scrollMax = Math.max(0, total - 4 - (bottom - top));
		scroll = Math.max(0, Math.min(scroll, scrollMax));
		g.enableScissor(tx - 2, top - 1, x + w - 6, bottom);
		ty = top - scroll;
		for (String line : p.lines()) {
			for (FormattedCharSequence seq : font.split(Component.literal(line), tw)) {
				if (ty >= top - 1 && ty <= bottom - 8) { // whole lines only
					g.text(font, seq, tx, ty, Ui.alpha(Ui.DIM, turn), false);
				}
				ty += 10;
			}
			ty += 4;
		}
		if (rocks) {
			drawRocks(g, tx, ty, tw, top, bottom, mouseX, mouseY, turn);
		}
		g.disableScissor();
		if (scrollMax > 0) {
			String hint = scroll < scrollMax ? "Scroll for more" : "Scroll back up";
			Ui.text(g, hint, x + w - 10 - font.width(hint), y + h - 12, Ui.MUTED);
		}
	}

	/** The Rock Collection: found minerals in colour with their names, the rest dark until you find them. */
	private void drawRocks(GuiGraphicsExtractor g, int tx, int ty, int tw, int top, int bottom, int mouseX, int mouseY, float turn) {
		var all = dev.rubymod.game.Minerals.ALL;
		long found = all.stream().filter(m -> ClientState.rocks.contains(m.id())).count();
		if (ty >= top - 1 && ty <= bottom - 8) {
			g.text(font, found + " of " + all.size() + " found", tx, ty, Ui.alpha(found == all.size() ? Ui.GREEN : Ui.GOLD, turn), false);
		}
		ty += 12;
		int cw = tw / ROCK_COLS;
		for (int i = 0; i < all.size(); i++) {
			var m = all.get(i);
			int cx = tx + (i % ROCK_COLS) * cw;
			int cy = ty + (i / ROCK_COLS) * ROCK_H;
			if (cy + ROCK_H < top || cy > bottom) {
				continue;
			}
			boolean have = ClientState.rocks.contains(m.id());
			ItemStack stack = new ItemStack(m.item());
			int ix = cx + (cw - 16) / 2;
			Ui.inset(g, ix - 2, cy - 2, 20, 20);
			g.item(stack, ix, cy);
			if (!have) {
				g.fill(ix, cy, ix + 16, cy + 16, 0xD0181B21);
			}
			String name = have ? stack.getHoverName().getString() : "???";
			g.pose().pushMatrix();
			int nw = Math.round(Math.min(font.width(name), (cw - 4) / 0.75F) * 0.75F);
			g.pose().translate(cx + (cw - nw) / 2.0F, cy + 19);
			g.pose().scale(0.75F, 0.75F);
			g.text(font, Ui.fit(name, (int) ((cw - 4) / 0.75F)), 0, 0, Ui.alpha(have ? Ui.TEXT : Ui.MUTED, turn), false);
			g.pose().popMatrix();
			if (Ui.inside(mouseX, mouseY, cx, cy - 2, cw, ROCK_H) && mouseY >= top && mouseY <= bottom) {
				g.setComponentTooltipForNextFrame(font, java.util.List.of(
						Component.literal(have ? stack.getHoverName().getString() : "Not found yet").withStyle(have ? net.minecraft.ChatFormatting.GOLD : net.minecraft.ChatFormatting.GRAY),
						Component.literal(m.where()).withStyle(net.minecraft.ChatFormatting.GRAY)), mouseX, mouseY);
			}
		}
	}

	/** How far this page's text is scrolled, and how far it can go. */
	private int scroll;
	private int scrollMax;

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
		if (scrollMax > 0) {
			scroll = Math.max(0, Math.min(scrollMax, scroll - (int) (scrollY * 20)));
			return true;
		}
		return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubled) {
		int w = w();
		int h = h();
		int x = (width - w) / 2;
		int y = (height - h) / 2;
		int rowH = Math.min(13, (h - 32) / PAGES.size());
		for (int i = 0; i < PAGES.size(); i++) {
			int ty = y + 24 + i * rowH;
			if (Ui.inside(event.x(), event.y(), x + 8, ty, navW() - 4, rowH)) {
				if (page != i) {
					page = i;
					scroll = 0;
					turned = System.currentTimeMillis();
				}
				return true;
			}
		}
		return super.mouseClicked(event, doubled);
	}

	/** Test hook. */
	public void showPage(int page) {
		this.page = Math.max(0, Math.min(PAGES.size() - 1, page));
		scroll = 0;
	}

	/** Test hook. */
	public void scrollToEnd() {
		scroll = Integer.MAX_VALUE;
	}
}
