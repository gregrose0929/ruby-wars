package dev.rubymod.net;

import java.util.List;

import dev.rubymod.RubyMod;

import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;

import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** Packets for the map, waypoints, squads, look-at info and research. */
public final class MorePayloads {
	private MorePayloads() {
	}

	/** A map marker. kind: 0 waypoint, 1 grave, 2 ping, 3 supply drop, 4 your Heart, 5 squadmate's Heart, 7 spotted enemy, 8 Supply Cache, 9 Ruby Shrine, 10 Ruby Meteor (6 is no longer used). */
	public record Marker(String name, int x, int y, int z, byte kind) {
		public static final StreamCodec<RegistryFriendlyByteBuf, Marker> CODEC = StreamCodec.composite(
				ByteBufCodecs.STRING_UTF8, Marker::name,
				ByteBufCodecs.VAR_INT, Marker::x,
				ByteBufCodecs.VAR_INT, Marker::y,
				ByteBufCodecs.VAR_INT, Marker::z,
				ByteBufCodecs.BYTE, Marker::kind,
				Marker::new);
	}

	/** A squadmate: where they are and how healthy (0..1). */
	public record Mate(String name, float x, float y, float z, float health) {
		public static final StreamCodec<RegistryFriendlyByteBuf, Mate> CODEC = StreamCodec.composite(
				ByteBufCodecs.STRING_UTF8, Mate::name,
				ByteBufCodecs.FLOAT, Mate::x,
				ByteBufCodecs.FLOAT, Mate::y,
				ByteBufCodecs.FLOAT, Mate::z,
				ByteBufCodecs.FLOAT, Mate::health,
				Mate::new);
	}

	/** A claim on the map. relation: 0 yours, 1 your squad's, 2 someone else's. */
	public record ClaimInfo(String name, int x, int z, int radius, byte relation) {
		public static final StreamCodec<RegistryFriendlyByteBuf, ClaimInfo> CODEC = StreamCodec.composite(
				ByteBufCodecs.STRING_UTF8, ClaimInfo::name,
				ByteBufCodecs.VAR_INT, ClaimInfo::x,
				ByteBufCodecs.VAR_INT, ClaimInfo::z,
				ByteBufCodecs.VAR_INT, ClaimInfo::radius,
				ByteBufCodecs.BYTE, ClaimInfo::relation,
				ClaimInfo::new);
	}

	/** Server -> client, every second: everything the minimap and waypoint markers show. */
	public record MapSync(String squad, List<Marker> markers, List<Mate> mates, List<ClaimInfo> claims) implements CustomPacketPayload {
		public static final Type<MapSync> TYPE = new Type<>(RubyMod.id("map_sync"));
		public static final StreamCodec<RegistryFriendlyByteBuf, MapSync> CODEC = StreamCodec.composite(
				ByteBufCodecs.STRING_UTF8, MapSync::squad,
				Marker.CODEC.apply(ByteBufCodecs.list()), MapSync::markers,
				Mate.CODEC.apply(ByteBufCodecs.list()), MapSync::mates,
				ClaimInfo.CODEC.apply(ByteBufCodecs.list()), MapSync::claims,
				MapSync::new);

		@Override
		public Type<MapSync> type() {
			return TYPE;
		}
	}

	/** Client -> server: ping this spot for your squad. */
	public record Ping(int x, int y, int z, int entityId) implements CustomPacketPayload {
		public static final Type<Ping> TYPE = new Type<>(RubyMod.id("ping"));
		public static final StreamCodec<RegistryFriendlyByteBuf, Ping> CODEC = StreamCodec.composite(
				ByteBufCodecs.VAR_INT, Ping::x, ByteBufCodecs.VAR_INT, Ping::y, ByteBufCodecs.VAR_INT, Ping::z, ByteBufCodecs.VAR_INT, Ping::entityId,
				Ping::new);

		@Override
		public Type<Ping> type() {
			return TYPE;
		}
	}

	/** Client -> server: what's this? (a block, or an entity when entityId >= 0). */
	public record LookQuery(BlockPos pos, int entityId) implements CustomPacketPayload {
		public static final Type<LookQuery> TYPE = new Type<>(RubyMod.id("look_query"));
		public static final StreamCodec<RegistryFriendlyByteBuf, LookQuery> CODEC = StreamCodec.composite(
				BlockPos.STREAM_CODEC, LookQuery::pos, ByteBufCodecs.VAR_INT, LookQuery::entityId, LookQuery::new);

		@Override
		public Type<LookQuery> type() {
			return TYPE;
		}
	}

	/** Server -> client: lines for the look-at panel (first line is the title). bar: 0..1 health/charge bar, or -1. */
	public record LookInfo(BlockPos pos, int entityId, List<String> lines, float bar, int color) implements CustomPacketPayload {
		public static final Type<LookInfo> TYPE = new Type<>(RubyMod.id("look_info"));
		public static final StreamCodec<RegistryFriendlyByteBuf, LookInfo> CODEC = StreamCodec.composite(
				BlockPos.STREAM_CODEC, LookInfo::pos,
				ByteBufCodecs.VAR_INT, LookInfo::entityId,
				ByteBufCodecs.STRING_UTF8.apply(ByteBufCodecs.list()), LookInfo::lines,
				ByteBufCodecs.FLOAT, LookInfo::bar,
				ByteBufCodecs.INT, LookInfo::color,
				LookInfo::new);

		@Override
		public Type<LookInfo> type() {
			return TYPE;
		}
	}

	/** Server -> client: your base's machines, one row each (see BaseMachines.rows). */
	public record BaseSync(List<String> rows) implements CustomPacketPayload {
		public static final Type<BaseSync> TYPE = new Type<>(RubyMod.id("base_sync"));
		public static final StreamCodec<RegistryFriendlyByteBuf, BaseSync> CODEC = StreamCodec.composite(
				ByteBufCodecs.STRING_UTF8.apply(ByteBufCodecs.list()), BaseSync::rows,
				BaseSync::new);

		@Override
		public Type<BaseSync> type() {
			return TYPE;
		}
	}

	/** Server -> client: research points to spend and what's unlocked. */
	/** Stars to spend, unlocked nodes, and goals as "id|title|progress|target|stars|done". */
	public record ResearchSync(int points, List<String> unlocked, List<String> goals) implements CustomPacketPayload {
		public static final Type<ResearchSync> TYPE = new Type<>(RubyMod.id("research_sync"));
		public static final StreamCodec<RegistryFriendlyByteBuf, ResearchSync> CODEC = StreamCodec.composite(
				ByteBufCodecs.VAR_INT, ResearchSync::points,
				ByteBufCodecs.STRING_UTF8.apply(ByteBufCodecs.list()), ResearchSync::unlocked,
				ByteBufCodecs.STRING_UTF8.apply(ByteBufCodecs.list()), ResearchSync::goals,
				ResearchSync::new);

		@Override
		public Type<ResearchSync> type() {
			return TYPE;
		}
	}

	/** Client -> server: unlock a research node. */
	public record ResearchUnlock(String node) implements CustomPacketPayload {
		public static final Type<ResearchUnlock> TYPE = new Type<>(RubyMod.id("research_unlock"));
		public static final StreamCodec<RegistryFriendlyByteBuf, ResearchUnlock> CODEC = StreamCodec.composite(
				ByteBufCodecs.STRING_UTF8, ResearchUnlock::node, ResearchUnlock::new);

		@Override
		public Type<ResearchUnlock> type() {
			return TYPE;
		}
	}

	/** Client -> server: switch game ("rubywars", "horde", "hub"), or "" just to ask for the game picker's info. */
	public record ModeSelect(String mode) implements CustomPacketPayload {
		public static final Type<ModeSelect> TYPE = new Type<>(RubyMod.id("mode_select"));
		public static final StreamCodec<RegistryFriendlyByteBuf, ModeSelect> CODEC = StreamCodec.composite(
				ByteBufCodecs.STRING_UTF8, ModeSelect::mode, ModeSelect::new);

		@Override
		public Type<ModeSelect> type() {
			return TYPE;
		}
	}

	/** Server -> client: the Horde Armory: team bank, waves cleared and "id|category|name|icon|price|wave|about" per item (open: show the screen). */
	public record HordeShopSync(boolean open, int bank, int cleared, List<String> entries) implements CustomPacketPayload {
		public static final Type<HordeShopSync> TYPE = new Type<>(RubyMod.id("horde_shop"));
		public static final StreamCodec<RegistryFriendlyByteBuf, HordeShopSync> CODEC = StreamCodec.composite(
				ByteBufCodecs.BOOL, HordeShopSync::open,
				ByteBufCodecs.VAR_INT, HordeShopSync::bank,
				ByteBufCodecs.VAR_INT, HordeShopSync::cleared,
				ByteBufCodecs.STRING_UTF8.apply(ByteBufCodecs.list()), HordeShopSync::entries,
				HordeShopSync::new);

		@Override
		public Type<HordeShopSync> type() {
			return TYPE;
		}
	}

	/** Server -> client: open the game picker (walking into the hub's Party Games portal). */
	public record OpenModes() implements CustomPacketPayload {
		public static final Type<OpenModes> TYPE = new Type<>(RubyMod.id("open_modes"));
		public static final StreamCodec<RegistryFriendlyByteBuf, OpenModes> CODEC = StreamCodec.unit(new OpenModes());

		@Override
		public Type<OpenModes> type() {
			return TYPE;
		}
	}

	/** Client -> server: send me my profile. */
	public record ProfileRequest() implements CustomPacketPayload {
		public static final Type<ProfileRequest> TYPE = new Type<>(RubyMod.id("profile_request"));
		public static final StreamCodec<RegistryFriendlyByteBuf, ProfileRequest> CODEC = StreamCodec.unit(new ProfileRequest());

		@Override
		public Type<ProfileRequest> type() {
			return TYPE;
		}
	}

	/** Server -> client: a toast in the corner (an item icon, a title, a line under it, the accent colour). */
	public record Note(String icon, String title, String body, int color) implements CustomPacketPayload {
		public static final Type<Note> TYPE = new Type<>(RubyMod.id("note"));
		public static final StreamCodec<RegistryFriendlyByteBuf, Note> CODEC = StreamCodec.composite(
				ByteBufCodecs.STRING_UTF8, Note::icon,
				ByteBufCodecs.STRING_UTF8, Note::title,
				ByteBufCodecs.STRING_UTF8, Note::body,
				ByteBufCodecs.INT, Note::color,
				Note::new);

		@Override
		public Type<Note> type() {
			return TYPE;
		}
	}

	/** Server -> client: a big announcement and the line under it, drawn to fit the screen (see BigTitle). */
	public record Title(String title, String subtitle, int color) implements CustomPacketPayload {
		public static final Type<Title> TYPE = new Type<>(RubyMod.id("title"));
		public static final StreamCodec<RegistryFriendlyByteBuf, Title> CODEC = StreamCodec.composite(
				ByteBufCodecs.STRING_UTF8, Title::title,
				ByteBufCodecs.STRING_UTF8, Title::subtitle,
				ByteBufCodecs.VAR_INT, Title::color,
				Title::new);

		@Override
		public Type<Title> type() {
			return TYPE;
		}
	}

	/** Server -> client: a game's how-to card (its title, "item|sentence" lines, and how many seconds to show it; none takes it down). */
	public record HowTo(String title, List<String> lines, int seconds) implements CustomPacketPayload {
		public static final Type<HowTo> TYPE = new Type<>(RubyMod.id("how_to"));
		public static final StreamCodec<RegistryFriendlyByteBuf, HowTo> CODEC = StreamCodec.composite(
				ByteBufCodecs.STRING_UTF8, HowTo::title,
				ByteBufCodecs.STRING_UTF8.apply(ByteBufCodecs.list()), HowTo::lines,
				ByteBufCodecs.VAR_INT, HowTo::seconds,
				HowTo::new);

		@Override
		public Type<HowTo> type() {
			return TYPE;
		}
	}

	/** Server -> client: profile stats ("label|value") and cosmetics ("id|kind|name|icon|how|unlocked|wearing"). */
	public record ProfileSync(List<String> stats, List<String> cosmetics) implements CustomPacketPayload {
		public static final Type<ProfileSync> TYPE = new Type<>(RubyMod.id("profile_sync"));
		public static final StreamCodec<RegistryFriendlyByteBuf, ProfileSync> CODEC = StreamCodec.composite(
				ByteBufCodecs.STRING_UTF8.apply(ByteBufCodecs.list()), ProfileSync::stats,
				ByteBufCodecs.STRING_UTF8.apply(ByteBufCodecs.list()), ProfileSync::cosmetics,
				ProfileSync::new);

		@Override
		public Type<ProfileSync> type() {
			return TYPE;
		}
	}

	/** Client -> server: wear a cosmetic ("none:HAT" etc. to take one off). */
	public record CosmeticSelect(String id) implements CustomPacketPayload {
		public static final Type<CosmeticSelect> TYPE = new Type<>(RubyMod.id("cosmetic_select"));
		public static final StreamCodec<RegistryFriendlyByteBuf, CosmeticSelect> CODEC = StreamCodec.composite(
				ByteBufCodecs.STRING_UTF8, CosmeticSelect::id, CosmeticSelect::new);

		@Override
		public Type<CosmeticSelect> type() {
			return TYPE;
		}
	}

	/** Server -> client: the Sky Race minimap: ring x,z pairs, the next ring, other racers' x,z pairs. */
	public record RaceMap(List<Integer> rings, int next, List<Integer> racers) implements CustomPacketPayload {
		public static final Type<RaceMap> TYPE = new Type<>(RubyMod.id("race_map"));
		public static final StreamCodec<RegistryFriendlyByteBuf, RaceMap> CODEC = StreamCodec.composite(
				ByteBufCodecs.VAR_INT.apply(ByteBufCodecs.list()), RaceMap::rings,
				ByteBufCodecs.VAR_INT, RaceMap::next,
				ByteBufCodecs.VAR_INT.apply(ByteBufCodecs.list()), RaceMap::racers,
				RaceMap::new);

		@Override
		public Type<RaceMap> type() {
			return TYPE;
		}
	}

	/** Server -> client: open (or refresh) a Ruby Rift screen: "map", "offer", "shop", "event", or "close". */
	public record RiftScreen(String kind, List<String> lines) implements CustomPacketPayload {
		public static final Type<RiftScreen> TYPE = new Type<>(RubyMod.id("rift_screen"));
		public static final StreamCodec<RegistryFriendlyByteBuf, RiftScreen> CODEC = StreamCodec.composite(
				ByteBufCodecs.STRING_UTF8, RiftScreen::kind,
				ByteBufCodecs.STRING_UTF8.apply(ByteBufCodecs.list()), RiftScreen::lines,
				RiftScreen::new);

		@Override
		public Type<RiftScreen> type() {
			return TYPE;
		}
	}

	/** Client -> server: a Ruby Rift choice: "vote" (map node), "pick" (relic), "buy", "reroll", "event", "ability" (jump, blink). */
	public record RiftChoice(String kind, String id) implements CustomPacketPayload {
		public static final Type<RiftChoice> TYPE = new Type<>(RubyMod.id("rift_choice"));
		public static final StreamCodec<RegistryFriendlyByteBuf, RiftChoice> CODEC = StreamCodec.composite(
				ByteBufCodecs.STRING_UTF8, RiftChoice::kind,
				ByteBufCodecs.STRING_UTF8, RiftChoice::id,
				RiftChoice::new);

		@Override
		public Type<RiftChoice> type() {
			return TYPE;
		}
	}

	/** Server -> client: the Ruby Rift HUD: a header line, the team's gold, your relics ("id|icon|TIER") and the team ("name|hp|max|down"). Empty header: no HUD. */
	public record RiftHud(String header, int gold, List<String> relics, List<String> team) implements CustomPacketPayload {
		public static final Type<RiftHud> TYPE = new Type<>(RubyMod.id("rift_hud"));
		public static final StreamCodec<RegistryFriendlyByteBuf, RiftHud> CODEC = StreamCodec.composite(
				ByteBufCodecs.STRING_UTF8, RiftHud::header,
				ByteBufCodecs.VAR_INT, RiftHud::gold,
				ByteBufCodecs.STRING_UTF8.apply(ByteBufCodecs.list()), RiftHud::relics,
				ByteBufCodecs.STRING_UTF8.apply(ByteBufCodecs.list()), RiftHud::team,
				RiftHud::new);

		@Override
		public Type<RiftHud> type() {
			return TYPE;
		}
	}

	/** Server -> client: a floating damage number where you hit something. */
	public record DamageNumber(float x, float y, float z, float amount, int color) implements CustomPacketPayload {
		public static final Type<DamageNumber> TYPE = new Type<>(RubyMod.id("damage_number"));
		public static final StreamCodec<RegistryFriendlyByteBuf, DamageNumber> CODEC = StreamCodec.composite(
				ByteBufCodecs.FLOAT, DamageNumber::x,
				ByteBufCodecs.FLOAT, DamageNumber::y,
				ByteBufCodecs.FLOAT, DamageNumber::z,
				ByteBufCodecs.FLOAT, DamageNumber::amount,
				ByteBufCodecs.INT, DamageNumber::color,
				DamageNumber::new);

		@Override
		public Type<DamageNumber> type() {
			return TYPE;
		}
	}

	/** Server -> client: a screen effect: "flash" (a colour wash), "slowmo" (a cold vignette), "rewind", "relic:<item id>" (the big item pop). */
	public record ScreenFx(String kind, int color, int ticks) implements CustomPacketPayload {
		public static final Type<ScreenFx> TYPE = new Type<>(RubyMod.id("screen_fx"));
		public static final StreamCodec<RegistryFriendlyByteBuf, ScreenFx> CODEC = StreamCodec.composite(
				ByteBufCodecs.STRING_UTF8, ScreenFx::kind,
				ByteBufCodecs.INT, ScreenFx::color,
				ByteBufCodecs.VAR_INT, ScreenFx::ticks,
				ScreenFx::new);

		@Override
		public Type<ScreenFx> type() {
			return TYPE;
		}
	}

	/** Client -> server: buy this from the Horde Armory. */
	public record HordeBuy(String id) implements CustomPacketPayload {
		public static final Type<HordeBuy> TYPE = new Type<>(RubyMod.id("horde_buy"));
		public static final StreamCodec<RegistryFriendlyByteBuf, HordeBuy> CODEC = StreamCodec.composite(
				ByteBufCodecs.STRING_UTF8, HordeBuy::id, HordeBuy::new);

		@Override
		public Type<HordeBuy> type() {
			return TYPE;
		}
	}

	/** Server -> client: where you are (Hub.Where) and one "id|title|status" line per game, for the game picker. */
	public record ModeInfo(String where, List<String> modes) implements CustomPacketPayload {
		public static final Type<ModeInfo> TYPE = new Type<>(RubyMod.id("mode_info"));
		public static final StreamCodec<RegistryFriendlyByteBuf, ModeInfo> CODEC = StreamCodec.composite(
				ByteBufCodecs.STRING_UTF8, ModeInfo::where,
				ByteBufCodecs.STRING_UTF8.apply(ByteBufCodecs.list()), ModeInfo::modes,
				ModeInfo::new);

		@Override
		public Type<ModeInfo> type() {
			return TYPE;
		}
	}

	/** Server -> client: a bullet hole at this point on a block face (size: 0 small, 1 normal, 2 large). */
	public record BulletHole(float x, float y, float z, byte face, byte size) implements CustomPacketPayload {
		public static final Type<BulletHole> TYPE = new Type<>(RubyMod.id("bullet_hole"));
		public static final StreamCodec<RegistryFriendlyByteBuf, BulletHole> CODEC = StreamCodec.composite(
				ByteBufCodecs.FLOAT, BulletHole::x, ByteBufCodecs.FLOAT, BulletHole::y, ByteBufCodecs.FLOAT, BulletHole::z,
				ByteBufCodecs.BYTE, BulletHole::face, ByteBufCodecs.BYTE, BulletHole::size, BulletHole::new);

		@Override
		public Type<BulletHole> type() {
			return TYPE;
		}
	}

	/** Server -> client: you're in combat for this many seconds (don't log out). */
	public record CombatTagged(int seconds) implements CustomPacketPayload {
		public static final Type<CombatTagged> TYPE = new Type<>(RubyMod.id("combat_tagged"));
		public static final StreamCodec<RegistryFriendlyByteBuf, CombatTagged> CODEC = StreamCodec.composite(
				ByteBufCodecs.VAR_INT, CombatTagged::seconds, CombatTagged::new);

		@Override
		public Type<CombatTagged> type() {
			return TYPE;
		}
	}

	/** Server -> client, every second on Battle Day: where the final circle is (its middle and size), and whether to show it. */
	public record BorderPlan(int x, int z, int size, boolean show) implements CustomPacketPayload {
		public static final Type<BorderPlan> TYPE = new Type<>(RubyMod.id("border_plan"));
		public static final StreamCodec<RegistryFriendlyByteBuf, BorderPlan> CODEC = StreamCodec.composite(
				ByteBufCodecs.VAR_INT, BorderPlan::x, ByteBufCodecs.VAR_INT, BorderPlan::z, ByteBufCodecs.VAR_INT, BorderPlan::size,
				ByteBufCodecs.BOOL, BorderPlan::show, BorderPlan::new);

		@Override
		public Type<BorderPlan> type() {
			return TYPE;
		}
	}

	/** Server -> client, every second while a world event is on: the banner along the top (empty text: it's over). */
	public record EventStatus(String text, int color) implements CustomPacketPayload {
		public static final Type<EventStatus> TYPE = new Type<>(RubyMod.id("event_status"));
		public static final StreamCodec<RegistryFriendlyByteBuf, EventStatus> CODEC = StreamCodec.composite(
				ByteBufCodecs.STRING_UTF8, EventStatus::text, ByteBufCodecs.INT, EventStatus::color, EventStatus::new);

		@Override
		public Type<EventStatus> type() {
			return TYPE;
		}
	}

	/** Client -> server: autopilot on (holding this heading and altitude) or off. */
	public record Autopilot(boolean on, float heading, float altitude) implements CustomPacketPayload {
		public static final Type<Autopilot> TYPE = new Type<>(RubyMod.id("autopilot"));
		public static final StreamCodec<RegistryFriendlyByteBuf, Autopilot> CODEC = StreamCodec.composite(
				ByteBufCodecs.BOOL, Autopilot::on, ByteBufCodecs.FLOAT, Autopilot::heading, ByteBufCodecs.FLOAT, Autopilot::altitude, Autopilot::new);

		@Override
		public Type<Autopilot> type() {
			return TYPE;
		}
	}

	/** Server to client: you're flying this Scout Drone (its entity id): look through it. -1: back to your own eyes. */
	public record DroneView(int entityId, boolean camera) implements CustomPacketPayload {
		public static final Type<DroneView> TYPE = new Type<>(RubyMod.id("drone_view"));
		public static final StreamCodec<RegistryFriendlyByteBuf, DroneView> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_INT, DroneView::entityId,
				ByteBufCodecs.BOOL, DroneView::camera, DroneView::new);

		@Override
		public Type<DroneView> type() {
			return TYPE;
		}
	}

	/** Client to server, every tick while flying a Scout Drone: the keys (-1..1), where you're looking, and "bring it home". */
	public record DroneInput(float forward, float strafe, float up, float yaw, float pitch, boolean recall) implements CustomPacketPayload {
		public static final Type<DroneInput> TYPE = new Type<>(RubyMod.id("drone_input"));
		public static final StreamCodec<RegistryFriendlyByteBuf, DroneInput> CODEC = StreamCodec.composite(ByteBufCodecs.FLOAT, DroneInput::forward,
				ByteBufCodecs.FLOAT, DroneInput::strafe, ByteBufCodecs.FLOAT, DroneInput::up, ByteBufCodecs.FLOAT, DroneInput::yaw, ByteBufCodecs.FLOAT,
				DroneInput::pitch, ByteBufCodecs.BOOL, DroneInput::recall, DroneInput::new);

		@Override
		public Type<DroneInput> type() {
			return TYPE;
		}
	}

	/** Server to client: the Battle Day storm blowing now (a WarzoneTerrain theme, or -1). */
	public record StormState(int theme) implements CustomPacketPayload {
		public static final Type<StormState> TYPE = new Type<>(RubyMod.id("storm_state"));
		public static final StreamCodec<RegistryFriendlyByteBuf, StormState> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_INT, StormState::theme, StormState::new);

		@Override
		public Type<StormState> type() {
			return TYPE;
		}
	}

	/** Client to server, watching a base's cameras: next camera, or step away. */
	public record CameraInput(boolean next, boolean exit) implements CustomPacketPayload {
		public static final Type<CameraInput> TYPE = new Type<>(RubyMod.id("camera_input"));
		public static final StreamCodec<RegistryFriendlyByteBuf, CameraInput> CODEC = StreamCodec.composite(ByteBufCodecs.BOOL, CameraInput::next,
				ByteBufCodecs.BOOL, CameraInput::exit, CameraInput::new);

		@Override
		public Type<CameraInput> type() {
			return TYPE;
		}
	}

	/** One defense's reach, for the range view: where it is, how far it reaches, and its colour (which also says its shape). */
	public record DefenseRange(double x, double y, double z, float range, int color) {
		public static final StreamCodec<RegistryFriendlyByteBuf, DefenseRange> CODEC = StreamCodec.composite(ByteBufCodecs.DOUBLE, DefenseRange::x,
				ByteBufCodecs.DOUBLE, DefenseRange::y, ByteBufCodecs.DOUBLE, DefenseRange::z, ByteBufCodecs.FLOAT, DefenseRange::range, ByteBufCodecs.INT,
				DefenseRange::color, DefenseRange::new);
	}

	/** Server to client: your base's defenses and how far each reaches (empty: hide the range view). */
	public record DefenseRanges(List<DefenseRange> ranges) implements CustomPacketPayload {
		public static final Type<DefenseRanges> TYPE = new Type<>(RubyMod.id("defense_ranges"));
		public static final StreamCodec<RegistryFriendlyByteBuf, DefenseRanges> CODEC = StreamCodec.composite(
				DefenseRange.CODEC.apply(ByteBufCodecs.list()), DefenseRanges::ranges, DefenseRanges::new);

		@Override
		public Type<DefenseRanges> type() {
			return TYPE;
		}
	}

	/** Client to server: the range view key, on or off. */
	public record RangeView(boolean on) implements CustomPacketPayload {
		public static final Type<RangeView> TYPE = new Type<>(RubyMod.id("range_view"));
		public static final StreamCodec<RegistryFriendlyByteBuf, RangeView> CODEC = StreamCodec.composite(ByteBufCodecs.BOOL, RangeView::on, RangeView::new);

		@Override
		public Type<RangeView> type() {
			return TYPE;
		}
	}

	/** Server to client: a drone spotted these (entity ids): they glow for you for this many seconds. */
	public record DroneGlow(List<Integer> ids, int seconds) implements CustomPacketPayload {
		public static final Type<DroneGlow> TYPE = new Type<>(RubyMod.id("drone_glow"));
		public static final StreamCodec<RegistryFriendlyByteBuf, DroneGlow> CODEC = StreamCodec.composite(
				ByteBufCodecs.VAR_INT.apply(ByteBufCodecs.list()), DroneGlow::ids, ByteBufCodecs.VAR_INT, DroneGlow::seconds, DroneGlow::new);

		@Override
		public Type<DroneGlow> type() {
			return TYPE;
		}
	}

	/** Client to server: the jetpack started or stopped firing. */
	public record JetpackThrust(boolean on) implements CustomPacketPayload {
		public static final Type<JetpackThrust> TYPE = new Type<>(RubyMod.id("jetpack_thrust"));
		public static final StreamCodec<RegistryFriendlyByteBuf, JetpackThrust> CODEC = StreamCodec.composite(ByteBufCodecs.BOOL, JetpackThrust::on, JetpackThrust::new);

		@Override
		public Type<JetpackThrust> type() {
			return TYPE;
		}
	}

	/** Client to server on join: which build of the mod this player has. */
	public record Hello(String build) implements CustomPacketPayload {
		public static final Type<Hello> TYPE = new Type<>(RubyMod.id("hello"));
		public static final StreamCodec<RegistryFriendlyByteBuf, Hello> CODEC = StreamCodec.composite(ByteBufCodecs.STRING_UTF8, Hello::build, Hello::new);

		@Override
		public Type<Hello> type() {
			return TYPE;
		}
	}

	/** Server to a player who just died: who got them, with what, from how far (killerId for the killcam, -1 if none). */
	public record DeathInfo(String killer, String weapon, int distance, int killerId, boolean headshot) implements CustomPacketPayload {
		public static final Type<DeathInfo> TYPE = new Type<>(RubyMod.id("death_info"));
		public static final StreamCodec<RegistryFriendlyByteBuf, DeathInfo> CODEC = StreamCodec.composite(
				ByteBufCodecs.STRING_UTF8, DeathInfo::killer, ByteBufCodecs.STRING_UTF8, DeathInfo::weapon, ByteBufCodecs.VAR_INT, DeathInfo::distance,
				ByteBufCodecs.VAR_INT, DeathInfo::killerId, ByteBufCodecs.BOOL, DeathInfo::headshot, DeathInfo::new);

		@Override
		public Type<DeathInfo> type() {
			return TYPE;
		}
	}

	/**
	 * Server -> client: the Ruby Convoy HUD. Empty header: no HUD. nums: progress (0-1), truck hp, max hp, shield, status
	 * (0 moving, 1 nobody near, 2 contested, 3 blocked, 4 depot, 5 getting ready, 6 wrecked, 7 delivered, 8 failed),
	 * objective bar (-1: none), truck x, y, z, spare trucks, seconds left (-1: none), stage (0-4).
	 * team: "name|hp|max|down|role".
	 */
	public record ConvoyHud(String header, List<Float> nums, String objective, List<String> team) implements CustomPacketPayload {
		public static final Type<ConvoyHud> TYPE = new Type<>(RubyMod.id("convoy_hud"));
		public static final StreamCodec<RegistryFriendlyByteBuf, ConvoyHud> CODEC = StreamCodec.composite(
				ByteBufCodecs.STRING_UTF8, ConvoyHud::header,
				ByteBufCodecs.FLOAT.apply(ByteBufCodecs.list()), ConvoyHud::nums,
				ByteBufCodecs.STRING_UTF8, ConvoyHud::objective,
				ByteBufCodecs.STRING_UTF8.apply(ByteBufCodecs.list()), ConvoyHud::team,
				ConvoyHud::new);

		@Override
		public Type<ConvoyHud> type() {
			return TYPE;
		}
	}

	/** Server -> client: cards to pick one of ("role" or "upgrade"; "close" shuts the screen). Cards: "id|title|about|icon|color". */
	public record ConvoyCards(String kind, String title, List<String> cards) implements CustomPacketPayload {
		public static final Type<ConvoyCards> TYPE = new Type<>(RubyMod.id("convoy_cards"));
		public static final StreamCodec<RegistryFriendlyByteBuf, ConvoyCards> CODEC = StreamCodec.composite(
				ByteBufCodecs.STRING_UTF8, ConvoyCards::kind,
				ByteBufCodecs.STRING_UTF8, ConvoyCards::title,
				ByteBufCodecs.STRING_UTF8.apply(ByteBufCodecs.list()), ConvoyCards::cards,
				ConvoyCards::new);

		@Override
		public Type<ConvoyCards> type() {
			return TYPE;
		}
	}

	/** Client -> server: the card picked ("role" or "upgrade", and its id). */
	public record ConvoyPick(String kind, String id) implements CustomPacketPayload {
		public static final Type<ConvoyPick> TYPE = new Type<>(RubyMod.id("convoy_pick"));
		public static final StreamCodec<RegistryFriendlyByteBuf, ConvoyPick> CODEC = StreamCodec.composite(
				ByteBufCodecs.STRING_UTF8, ConvoyPick::kind,
				ByteBufCodecs.STRING_UTF8, ConvoyPick::id,
				ConvoyPick::new);

		@Override
		public Type<ConvoyPick> type() {
			return TYPE;
		}
	}

	/** Server -> client: open the hub travel menu. Each place is "id|name|about|icon item id". */
	public record TravelMenu(List<String> places) implements CustomPacketPayload {
		public static final Type<TravelMenu> TYPE = new Type<>(RubyMod.id("travel_menu"));
		public static final StreamCodec<RegistryFriendlyByteBuf, TravelMenu> CODEC = StreamCodec.composite(
				ByteBufCodecs.STRING_UTF8.apply(ByteBufCodecs.list()), TravelMenu::places,
				TravelMenu::new);

		@Override
		public Type<TravelMenu> type() {
			return TYPE;
		}
	}

	/** Client -> server: fly to this place. */
	public record TravelPick(String id) implements CustomPacketPayload {
		public static final Type<TravelPick> TYPE = new Type<>(RubyMod.id("travel_pick"));
		public static final StreamCodec<RegistryFriendlyByteBuf, TravelPick> CODEC = StreamCodec.composite(
				ByteBufCodecs.STRING_UTF8, TravelPick::id,
				TravelPick::new);

		@Override
		public Type<TravelPick> type() {
			return TYPE;
		}
	}

	/** Server -> client: a park host's card. buttons: "key|label" each (the first is the big one). */
	public record HostCard(String host, String title, String body, String icon, int color, List<String> buttons) implements CustomPacketPayload {
		public static final Type<HostCard> TYPE = new Type<>(RubyMod.id("host_card"));
		public static final StreamCodec<RegistryFriendlyByteBuf, HostCard> CODEC = StreamCodec.composite(
				ByteBufCodecs.STRING_UTF8, HostCard::host,
				ByteBufCodecs.STRING_UTF8, HostCard::title,
				ByteBufCodecs.STRING_UTF8, HostCard::body,
				ByteBufCodecs.STRING_UTF8, HostCard::icon,
				ByteBufCodecs.INT, HostCard::color,
				ByteBufCodecs.STRING_UTF8.apply(ByteBufCodecs.list()), HostCard::buttons,
				HostCard::new);

		@Override
		public Type<HostCard> type() {
			return TYPE;
		}
	}

	/** Client -> server: a button on a host's card. */
	public record HostPick(String host, String key) implements CustomPacketPayload {
		public static final Type<HostPick> TYPE = new Type<>(RubyMod.id("host_pick"));
		public static final StreamCodec<RegistryFriendlyByteBuf, HostPick> CODEC = StreamCodec.composite(
				ByteBufCodecs.STRING_UTF8, HostPick::host,
				ByteBufCodecs.STRING_UTF8, HostPick::key,
				HostPick::new);

		@Override
		public Type<HostPick> type() {
			return TYPE;
		}
	}

	/** Client -> server: the Park Map key (open the hub's travel menu). */
	/** Server -> client: a collection book to show (fish, butterflies): each entry "name|icon|caught|about". */
	public record BookScreen(String title, List<String> entries) implements CustomPacketPayload {
		public static final Type<BookScreen> TYPE = new Type<>(RubyMod.id("book_screen"));
		public static final StreamCodec<RegistryFriendlyByteBuf, BookScreen> CODEC = StreamCodec.composite(
				ByteBufCodecs.STRING_UTF8, BookScreen::title,
				ByteBufCodecs.STRING_UTF8.apply(ByteBufCodecs.list()), BookScreen::entries,
				BookScreen::new);

		@Override
		public Type<BookScreen> type() {
			return TYPE;
		}
	}

	/** Server -> client: take a photo now (the Toy Camera). */
	public record PhotoAsk(String by) implements CustomPacketPayload {
		public static final Type<PhotoAsk> TYPE = new Type<>(RubyMod.id("photo_ask"));
		public static final StreamCodec<RegistryFriendlyByteBuf, PhotoAsk> CODEC = StreamCodec.composite(
				ByteBufCodecs.STRING_UTF8, PhotoAsk::by,
				PhotoAsk::new);

		@Override
		public Type<PhotoAsk> type() {
			return TYPE;
		}
	}

	/** Client -> server: the photo, as 128 x 128 map colours. */
	public record PhotoData(byte[] pixels) implements CustomPacketPayload {
		public static final Type<PhotoData> TYPE = new Type<>(RubyMod.id("photo_data"));
		public static final StreamCodec<RegistryFriendlyByteBuf, PhotoData> CODEC = StreamCodec.composite(
				ByteBufCodecs.byteArray(16384), PhotoData::pixels,
				PhotoData::new);

		@Override
		public Type<PhotoData> type() {
			return TYPE;
		}
	}

	public record TravelAsk(String where) implements CustomPacketPayload {
		public static final Type<TravelAsk> TYPE = new Type<>(RubyMod.id("travel_ask"));
		public static final StreamCodec<RegistryFriendlyByteBuf, TravelAsk> CODEC = StreamCodec.composite(
				ByteBufCodecs.STRING_UTF8, TravelAsk::where,
				TravelAsk::new);

		@Override
		public Type<TravelAsk> type() {
			return TYPE;
		}
	}

	/**
	 * Server -> client: the season wrap-up card. awards: "title|who|detail|item id" each; mine: "label|value" each.
	 */
	/** The Season Choices screen: your picks, whether Battle Day's choices are still open, and how everyone's picked. */
	public record ChoicesState(String team, int night, String theme, boolean open, String summary, boolean sitOut, boolean teams) implements CustomPacketPayload {
		public static final Type<ChoicesState> TYPE = new Type<>(RubyMod.id("choices_state"));
		public static final StreamCodec<RegistryFriendlyByteBuf, ChoicesState> CODEC = StreamCodec.composite(
				ByteBufCodecs.STRING_UTF8, ChoicesState::team,
				ByteBufCodecs.VAR_INT, ChoicesState::night,
				ByteBufCodecs.STRING_UTF8, ChoicesState::theme,
				ByteBufCodecs.BOOL, ChoicesState::open,
				ByteBufCodecs.STRING_UTF8, ChoicesState::summary,
				ByteBufCodecs.BOOL, ChoicesState::sitOut,
				ByteBufCodecs.BOOL, ChoicesState::teams,
				ChoicesState::new);

		@Override
		public Type<ChoicesState> type() {
			return TYPE;
		}
	}

	public record SeasonRecap(String title, String winner, List<String> awards, List<String> mine) implements CustomPacketPayload {
		public static final Type<SeasonRecap> TYPE = new Type<>(RubyMod.id("season_recap"));
		public static final StreamCodec<RegistryFriendlyByteBuf, SeasonRecap> CODEC = StreamCodec.composite(
				ByteBufCodecs.STRING_UTF8, SeasonRecap::title,
				ByteBufCodecs.STRING_UTF8, SeasonRecap::winner,
				ByteBufCodecs.STRING_UTF8.apply(ByteBufCodecs.list()), SeasonRecap::awards,
				ByteBufCodecs.STRING_UTF8.apply(ByteBufCodecs.list()), SeasonRecap::mine,
				SeasonRecap::new);

		@Override
		public Type<SeasonRecap> type() {
			return TYPE;
		}
	}

	/** Server -> client: everyone's Ruby Wars seasons played (veteran stars), "uuid|seasons" each. */
	public record VeteranSync(List<String> lines) implements CustomPacketPayload {
		public static final Type<VeteranSync> TYPE = new Type<>(RubyMod.id("veteran_sync"));
		public static final StreamCodec<RegistryFriendlyByteBuf, VeteranSync> CODEC = StreamCodec.composite(
				ByteBufCodecs.STRING_UTF8.apply(ByteBufCodecs.list()), VeteranSync::lines,
				VeteranSync::new);

		@Override
		public Type<VeteranSync> type() {
			return TYPE;
		}
	}

	/** Server to client: other players' name tags are hidden here (a fight), except for these (teammates). See NameTags. */
	public record NameTags(boolean hidden, List<String> shown) implements CustomPacketPayload {
		public static final Type<NameTags> TYPE = new Type<>(RubyMod.id("name_tags"));
		public static final StreamCodec<RegistryFriendlyByteBuf, NameTags> CODEC = StreamCodec.composite(
				ByteBufCodecs.BOOL, NameTags::hidden,
				ByteBufCodecs.STRING_UTF8.apply(ByteBufCodecs.list()), NameTags::shown,
				NameTags::new);

		@Override
		public Type<NameTags> type() {
			return TYPE;
		}
	}

	public static void register() {
		PayloadTypeRegistry.clientboundPlay().register(Note.TYPE, Note.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(VeteranSync.TYPE, VeteranSync.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(NameTags.TYPE, NameTags.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(SeasonRecap.TYPE, SeasonRecap.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(ChoicesState.TYPE, ChoicesState.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(TravelAsk.TYPE, TravelAsk.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(PhotoAsk.TYPE, PhotoAsk.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(BookScreen.TYPE, BookScreen.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(PhotoData.TYPE, PhotoData.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(HostCard.TYPE, HostCard.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(HostPick.TYPE, HostPick.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(TravelMenu.TYPE, TravelMenu.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(TravelPick.TYPE, TravelPick.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(ConvoyHud.TYPE, ConvoyHud.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(ConvoyCards.TYPE, ConvoyCards.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(ConvoyPick.TYPE, ConvoyPick.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(Hello.TYPE, Hello.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(JetpackThrust.TYPE, JetpackThrust.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(DroneView.TYPE, DroneView.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(DroneInput.TYPE, DroneInput.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(DroneGlow.TYPE, DroneGlow.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(DefenseRanges.TYPE, DefenseRanges.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(RangeView.TYPE, RangeView.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(CameraInput.TYPE, CameraInput.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(StormState.TYPE, StormState.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(DeathInfo.TYPE, DeathInfo.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(Autopilot.TYPE, Autopilot.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(EventStatus.TYPE, EventStatus.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(BorderPlan.TYPE, BorderPlan.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(CombatTagged.TYPE, CombatTagged.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(BulletHole.TYPE, BulletHole.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(Ping.TYPE, Ping.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(LookQuery.TYPE, LookQuery.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(ResearchUnlock.TYPE, ResearchUnlock.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(MapSync.TYPE, MapSync.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(LookInfo.TYPE, LookInfo.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(BaseSync.TYPE, BaseSync.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(ResearchSync.TYPE, ResearchSync.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(ModeSelect.TYPE, ModeSelect.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(ModeInfo.TYPE, ModeInfo.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(HordeShopSync.TYPE, HordeShopSync.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(OpenModes.TYPE, OpenModes.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(ProfileRequest.TYPE, ProfileRequest.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(ProfileSync.TYPE, ProfileSync.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(HowTo.TYPE, HowTo.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(Title.TYPE, Title.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(CosmeticSelect.TYPE, CosmeticSelect.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(HordeBuy.TYPE, HordeBuy.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(RaceMap.TYPE, RaceMap.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(RiftScreen.TYPE, RiftScreen.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(RiftChoice.TYPE, RiftChoice.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(RiftHud.TYPE, RiftHud.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(DamageNumber.TYPE, DamageNumber.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(ScreenFx.TYPE, ScreenFx.CODEC);
	}
}
