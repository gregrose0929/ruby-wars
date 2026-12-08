package dev.rubymod.client;

import com.mojang.blaze3d.platform.InputConstants;

import dev.rubymod.RubyMod;
import dev.rubymod.entity.VehicleEntity;
import dev.rubymod.net.Payloads;
import dev.rubymod.registry.ModBlocks;
import dev.rubymod.registry.ModEntities;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.ThrownItemRenderer;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvents;

public class RubyModClient implements ClientModInitializer {
	public static final KeyMapping.Category CATEGORY = KeyMapping.Category.register(RubyMod.id("ruby_wars"));
	public static KeyMapping reloadKey;

	/** T in the cockpit: designate a target (shares its default key with chat; see MinecraftMixin). */
	public static KeyMapping designateKey;
	public static KeyMapping autopilotKey;
	public static KeyMapping flaresKey;

	@Override
	public void onInitializeClient() {
		ClientSettings.load();
		net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents.CLIENT_STARTED.register(HomeServer::removeIfThere);
		// Every Ruby Wars block says what it does when you hover it, in any inventory (the ".desc" lines in the language file).
		net.fabricmc.fabric.api.client.item.v1.ItemTooltipCallback.EVENT.register((stack, context, flag, lines) -> {
			String key = stack.getItem().getDescriptionId() + ".desc";
			if (key.startsWith("block.rubymod.") || key.startsWith("item.rubymod.")) {
				if (net.minecraft.locale.Language.getInstance().has(key)) {
					lines.add(Math.min(1, lines.size()), net.minecraft.network.chat.Component.translatable(key).withStyle(net.minecraft.ChatFormatting.GRAY));
				}
			}
		});
		dev.rubymod.client.model.GunModel.registerLayers();
		dev.rubymod.client.mixin.SpecialModelRenderersAccessor.rubymod$idMapper().put(RubyMod.id("gun"),
				dev.rubymod.client.gun.GunItemRenderer.Unbaked.MAP_CODEC);
		dev.rubymod.client.mixin.SpecialModelRenderersAccessor.rubymod$idMapper().put(RubyMod.id("model_icon"),
				dev.rubymod.client.gun.ModelIconRenderer.Unbaked.MAP_CODEC);
		reloadKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.rubymod.reload", InputConstants.KEY_R, CATEGORY));
		designateKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.rubymod.designate", InputConstants.KEY_T, CATEGORY));
		KeyMapping weaponCamKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.rubymod.weapon_cam", InputConstants.KEY_C, CATEGORY));
		KeyMapping gearKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.rubymod.landing_gear", InputConstants.KEY_G, CATEGORY));
		dev.rubymod.entity.AircraftEntity.crashReporter = severity -> ClientPlayNetworking.send(new Payloads.AircraftCrash((float) severity));
		dev.rubymod.entity.AircraftEntity.rotorLift = () -> {
			var mc = net.minecraft.client.Minecraft.getInstance();
			if (mc.gui.screen() != null) {
				return 0;
			}
			return mc.options.keyJump.isDown() ? 1 : mc.options.keySprint.isDown() ? -1 : 0;
		};
		KeyMapping pingKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.rubymod.ping", InputConstants.KEY_B, CATEGORY));
		KeyMapping mapKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.rubymod.map", InputConstants.KEY_K, CATEGORY));
		KeyMapping researchKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.rubymod.research", InputConstants.KEY_J, CATEGORY));
		KeyMapping minimapKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.rubymod.minimap", InputConstants.KEY_U, CATEGORY));
		KeyMapping rangesKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.rubymod.defense_ranges", InputConstants.KEY_O, CATEGORY));
		KeyMapping manualKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.rubymod.manual", InputConstants.KEY_Y, CATEGORY));
		// The Ruby Wars menu: the map, guide, profile, manual, games and settings in one place (the squad screen's in there too).
		KeyMapping menuKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.rubymod.menu", InputConstants.KEY_M, CATEGORY));
		KeyMapping modesKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.rubymod.modes", InputConstants.KEY_H, CATEGORY));
		KeyMapping profileKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.rubymod.profile_menu", InputConstants.KEY_I, CATEGORY));
		KeyMapping instrumentsKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.rubymod.instruments", InputConstants.KEY_F9, CATEGORY));
		KeyMapping helpKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.rubymod.help", InputConstants.KEY_N, CATEGORY));
		KeyMapping parkMapKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.rubymod.park_map", InputConstants.KEY_COMMA, CATEGORY));
		autopilotKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.rubymod.autopilot", InputConstants.KEY_Z, CATEGORY));
		flaresKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.rubymod.flares", InputConstants.KEY_X, CATEGORY));
		KeyMapping freeLookKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.rubymod.free_look", InputConstants.KEY_LALT, CATEGORY));

		// In the Rift the swap-hands key (F, right by WASD) is your ability: taken before the game would swap your hands.
		ClientTickEvents.START_CLIENT_TICK.register(client -> {
			// Knocked out on Battle Day: click watches the next player still in, right-click the one before.
			if (client.player != null && client.gui.screen() == null && ClientState.hud != null && ClientState.hud.eliminated()
					&& client.player.isSpectator() && ClientState.inRubyWarsWorld() && ClientState.phase().isBattle()) {
				while (client.options.keyAttack.consumeClick()) {
					client.player.connection.sendCommand("rubywars watch next");
				}
				while (client.options.keyUse.consumeClick()) {
					client.player.connection.sendCommand("rubywars watch prev");
				}
			}
			if (client.player != null && dev.rubymod.client.rift.RiftClient.active() && client.gui.screen() == null) {
				while (client.options.keySwapOffhand.consumeClick()) {
					ClientPlayNetworking.send(new dev.rubymod.net.MorePayloads.RiftChoice("ability", "active"));
				}
			}
		});
		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			DronePilot.tick(client);
			StormClient.tick(client);
			BattleSky.tick(client);
			dev.rubymod.client.rift.RiftClient.tick(client);
			while (reloadKey.consumeClick()) {
				if (Targeting.piloting(client) != null) {
					ClientPlayNetworking.send(new Payloads.AircraftCycle());
				} else if (client.player != null) {
					ClientPlayNetworking.send(new Payloads.Reload());
				}
			}
			Vehicles.tick(client, freeLookKey.isDown());
			Killcam.tick(client);
			Jetpack.tick(client);
			dev.rubymod.client.map.MapCache.tick(client);
			EngineSounds.tick(client);
			dev.rubymod.client.map.LookPanel.tick(client);
			while (pingKey.consumeClick()) {
				dev.rubymod.client.map.Pinger.ping(client);
			}
			while (rangesKey.consumeClick()) {
				DefenseRangeView.toggle();
			}
			while (minimapKey.consumeClick()) {
				dev.rubymod.client.map.Minimap.enabled = !dev.rubymod.client.map.Minimap.enabled;
				ClientSettings.save();
			}
			while (manualKey.consumeClick()) {
				if (client.player != null && client.gui.screen() == null) {
					client.gui.setScreen(new ManualScreen());
				}
			}
			while (parkMapKey.consumeClick()) {
				if (client.player != null && client.gui.screen() == null) {
					net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new dev.rubymod.net.MorePayloads.TravelAsk("key"));
				}
			}
			while (helpKey.consumeClick()) {
				if (client.gui.screen() == null) {
					HowToCard.helpKey(client);
				}
			}
			while (instrumentsKey.consumeClick()) {
				PilotHud.fullInstruments = !PilotHud.fullInstruments;
				if (client.player != null) {
					client.player.sendOverlayMessage(net.minecraft.network.chat.Component.literal(PilotHud.fullInstruments
							? "Full flight instruments: on" : "Full flight instruments: off (the simple cockpit)"));
				}
			}
			while (profileKey.consumeClick()) {
				if (client.player != null && client.gui.screen() == null) {
					client.gui.setScreen(new ProfileScreen());
				}
			}
			while (modesKey.consumeClick()) {
				if (client.player != null && client.gui.screen() == null) {
					client.gui.setScreen(new ModeScreen());
				}
			}
			while (menuKey.consumeClick()) {
				if (client.player != null && client.gui.screen() == null) {
					client.gui.setScreen(new RubyMenuScreen());
				}
			}
			while (autopilotKey.consumeClick()) {
				// In the Rift, Z also works for your ability (F is the main key); anywhere else, the aircraft autopilot.
				if (dev.rubymod.client.rift.RiftClient.active() && client.gui.screen() == null) {
					ClientPlayNetworking.send(new dev.rubymod.net.MorePayloads.RiftChoice("ability", "active"));
				} else {
					Vehicles.toggleAutopilot(client);
				}
			}
			while (flaresKey.consumeClick()) {
				if (Targeting.piloting(client) != null) {
					ClientPlayNetworking.send(new Payloads.AircraftFlares());
				}
			}
			while (researchKey.consumeClick()) {
				if (client.player != null && client.gui.screen() == null && !dev.rubymod.client.rift.RiftClient.reopen()
						&& !dev.rubymod.client.convoy.ConvoyClient.reopen()) {
					client.gui.setScreen(new ResearchScreen());
				}
			}
			while (mapKey.consumeClick()) {
				if (client.player != null && client.gui.screen() == null) {
					client.gui.setScreen(new dev.rubymod.client.map.MapScreen());
				}
			}
			if (Targeting.piloting(client) != null) {
				// In the cockpit T designates (instead of opening chat; Enter still opens chat).
				while (designateKey.consumeClick()) {
					Designation.designate(client);
				}
				while (weaponCamKey.consumeClick()) {
					Designation.toggleCam(client);
				}
			}
			Designation.tick(client);
			while (gearKey.consumeClick()) {
				if (Targeting.piloting(client) != null) {
					ClientPlayNetworking.send(new Payloads.AircraftGear());
				}
			}
			Targeting.tick(client);
			LauncherSeeker.tick(client);
			BuildPreview.tick(client);
			Trigger.tick(client);
			if (client.player != null && ClientState.shakeTicks > 0) {
				ClientState.shakeTicks--;
				float s = ClientState.shake * (ClientState.shakeTicks / 20.0F + 0.2F);
				var random = client.player.getRandom();
				client.player.setXRot(client.player.getXRot() + (random.nextFloat() - 0.5F) * s);
				client.player.setYRot(client.player.getYRot() + (random.nextFloat() - 0.5F) * s);
				if (ClientState.shakeTicks == 0) {
					ClientState.shake = 0;
				}
			}
		});

		ClientPlayNetworking.registerGlobalReceiver(Payloads.Recoil.TYPE, (payload, context) -> {
			dev.rubymod.client.gun.GunView.onShot();
			var player = context.player();
			player.setXRot(Math.max(-90, player.getXRot() - payload.pitch()));
			player.setYRot(player.getYRot() + payload.yaw());
		});
		ClientPlayNetworking.registerGlobalReceiver(dev.rubymod.net.MorePayloads.BorderPlan.TYPE, (payload, context) -> ClientState.borderPlan = payload);
		ClientPlayNetworking.registerGlobalReceiver(dev.rubymod.net.MorePayloads.EventStatus.TYPE, (payload, context) -> {
			ClientState.event = payload;
			ClientState.eventAt = System.currentTimeMillis();
		});
		ClientPlayNetworking.registerGlobalReceiver(dev.rubymod.net.MorePayloads.RaceMap.TYPE, (payload, context) -> {
			ClientState.race = payload;
			ClientState.raceAt = System.currentTimeMillis();
		});
		ClientPlayNetworking.registerGlobalReceiver(dev.rubymod.net.MorePayloads.CombatTagged.TYPE, (payload, context) ->
				ClientState.combatUntil = System.currentTimeMillis() + payload.seconds() * 1000L);
		ClientPlayNetworking.registerGlobalReceiver(dev.rubymod.net.MorePayloads.MapSync.TYPE, (payload, context) -> ClientState.map = payload);
		ClientPlayNetworking.registerGlobalReceiver(dev.rubymod.net.MorePayloads.ResearchSync.TYPE, (payload, context) -> ClientState.research = payload);
		ClientPlayNetworking.registerGlobalReceiver(dev.rubymod.net.MorePayloads.ModeInfo.TYPE, (payload, context) -> ModeScreen.info = payload);
		ClientPlayNetworking.registerGlobalReceiver(dev.rubymod.net.MorePayloads.HordeShopSync.TYPE, (payload, context) -> HordeShopScreen.show(payload));
		ClientPlayNetworking.registerGlobalReceiver(dev.rubymod.net.MorePayloads.ProfileSync.TYPE, (payload, context) -> ProfileScreen.data = payload);
		ClientPlayNetworking.registerGlobalReceiver(dev.rubymod.net.MorePayloads.HowTo.TYPE, (payload, context) -> HowToCard.show(payload));
		ClientPlayNetworking.registerGlobalReceiver(dev.rubymod.net.MorePayloads.Title.TYPE, (payload, context) -> BigTitle.show(payload));
		ClientPlayNetworking.registerGlobalReceiver(dev.rubymod.net.MorePayloads.OpenModes.TYPE, (payload, context) -> {
			if (context.client().gui.screen() == null) {
				context.client().gui.setScreen(new ModeScreen());
			}
		});
		ClientPlayNetworking.registerGlobalReceiver(dev.rubymod.net.MorePayloads.BaseSync.TYPE, (payload, context) -> ClientState.base(payload.rows()));
		ClientPlayNetworking.registerGlobalReceiver(dev.rubymod.net.MorePayloads.LookInfo.TYPE, (payload, context) -> {
			ClientState.look = payload;
			ClientState.lookAt = System.currentTimeMillis();
		});
		net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents.COLLECT_SUBMITS.register(dev.rubymod.client.map.BlueprintGhost::render);
		net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents.COLLECT_SUBMITS.register(dev.rubymod.client.gun.BulletHoles::render);
		net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents.COLLECT_SUBMITS.register(dev.rubymod.client.map.ClaimBorders::render);
		net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents.COLLECT_SUBMITS.register(AirWalls::render);
		net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents.COLLECT_SUBMITS.register(DefenseRangeView::render);
		ClientPlayNetworking.registerGlobalReceiver(dev.rubymod.net.MorePayloads.BulletHole.TYPE, (payload, context) ->
				dev.rubymod.client.gun.BulletHoles.add(payload));
		ClientPlayNetworking.registerGlobalReceiver(Payloads.ReloadState.TYPE, (payload, context) -> {
			ClientState.reloadTicks = payload.ticks();
			ClientState.reloadStartedAt = System.currentTimeMillis();
		});
		ClientPlayNetworking.registerGlobalReceiver(Payloads.HitMarker.TYPE, (payload, context) -> {
			ClientState.hitMarkerAt = System.currentTimeMillis();
			ClientState.hitHeadshot = payload.headshot();
			ClientState.hitKill = payload.kill();
			float pitch = payload.kill() ? 0.6F : payload.headshot() ? 1.8F : 1.3F;
			context.client().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.ARROW_HIT_PLAYER, pitch, 0.5F));
		});
		ClientPlayNetworking.registerGlobalReceiver(Payloads.HudSync.TYPE, (payload, context) -> {
			ClientState.hud = payload;
			ClientState.hudReceivedAt = System.currentTimeMillis();
		});
		ClientPlayNetworking.registerGlobalReceiver(Payloads.Radar.TYPE, (payload, context) -> {
			ClientState.radar = payload;
			ClientState.radarReceivedAt = System.currentTimeMillis();
		});
		ClientPlayNetworking.registerGlobalReceiver(Payloads.KillFeed.TYPE, (payload, context) -> {
			ClientState.KILLS.addFirst(new ClientState.Kill(payload, System.currentTimeMillis()));
			if (context.player() != null && payload.victim().equals(context.player().getName().getString())) {
				ClientState.lastDeath = payload;
				ClientState.lastDeathAt = System.currentTimeMillis();
			}
			while (ClientState.KILLS.size() > 5) {
				ClientState.KILLS.removeLast();
			}
		});
		ClientPlayNetworking.registerGlobalReceiver(Payloads.DamageFrom.TYPE, (payload, context) -> {
			ClientState.damagedAt = System.currentTimeMillis();
			ClientState.damageX = payload.x();
			ClientState.damageZ = payload.z();
		});
		ClientPlayNetworking.registerGlobalReceiver(Payloads.Economy.TYPE, (payload, context) -> ClientState.economy = payload);
		ClientPlayNetworking.registerGlobalReceiver(Payloads.Contacts.TYPE, (payload, context) -> Contacts.receive(payload));
		ClientPlayNetworking.registerGlobalReceiver(Payloads.HitConfirm.TYPE, (payload, context) -> {
			ClientState.hitConfirm = payload;
			ClientState.hitConfirmAt = System.currentTimeMillis();
		});
		ClientPlayNetworking.registerGlobalReceiver(Payloads.Shake.TYPE, (payload, context) -> {
			ClientState.shake = Math.max(ClientState.shake, payload.strength());
			ClientState.shakeTicks = Math.max(ClientState.shakeTicks, payload.ticks());
		});
		ClientPlayConnectionEvents.JOIN.register((handler, sender, client) ->
				ClientPlayNetworking.send(new dev.rubymod.net.MorePayloads.Hello(RubyMod.BUILD_ID)));
		ClientPlayNetworking.registerGlobalReceiver(dev.rubymod.net.MorePayloads.DeathInfo.TYPE, (payload, context) -> {
			ClientState.deathInfo = payload;
			ClientState.deathInfoAt = System.currentTimeMillis();
			Killcam.start(context.client(), payload.killerId());
		});
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
			dev.rubymod.client.map.MapCache.save();
			ClientState.reset();
		});

		HudElementRegistry.addLast(RubyMod.id("markers"), new dev.rubymod.client.map.Markers());
		HudElementRegistry.addLast(RubyMod.id("hud"), new GameHud());
		HudElementRegistry.addLast(RubyMod.id("zoom"), new ZoomHud());
		HudElementRegistry.addLast(RubyMod.id("how_to"), new HowToCard());
		HudElementRegistry.addFirst(RubyMod.id("night_goggles"), new GogglesHud());
		HudElementRegistry.addLast(RubyMod.id("big_title"), new BigTitle());
		HudElementRegistry.addLast(RubyMod.id("jetpack"), new Jetpack.Hud());
		HudElementRegistry.addLast(RubyMod.id("aim"), new AimHud());
		net.fabricmc.fabric.api.client.rendering.v1.ModelLayerRegistry.registerModelLayer(Jetpack.LAYER, Jetpack::layer);
		net.fabricmc.fabric.api.client.rendering.v1.LivingEntityRenderLayerRegistrationCallback.EVENT.register((type, renderer, helper, context) -> {
			if (renderer instanceof net.minecraft.client.renderer.entity.player.AvatarRenderer<?> avatar) {
				@SuppressWarnings("unchecked")
				var parent = (net.minecraft.client.renderer.entity.RenderLayerParent<net.minecraft.client.renderer.entity.state.AvatarRenderState,
						net.minecraft.client.model.player.PlayerModel>) (Object) avatar;
				helper.register(new Jetpack.Layer(parent, context.bakeLayer(Jetpack.LAYER)));
			}
		});
		HudElementRegistry.addLast(RubyMod.id("minimap"), new dev.rubymod.client.map.Minimap());
		HudElementRegistry.addLast(RubyMod.id("range_legend"), new DefenseRangeView.Legend());
		HudElementRegistry.addLast(RubyMod.id("look"), new dev.rubymod.client.map.LookPanel());
		HudElementRegistry.addLast(RubyMod.id("travel_fade"), new TravelFade());
		HudElementRegistry.addLast(RubyMod.id("pilot_hud"), new PilotHud());
		HudElementRegistry.addLast(RubyMod.id("vehicle_hud"), new VehicleHud());
		HudElementRegistry.addLast(RubyMod.id("launcher_seeker"), new LauncherSeeker());
		HudElementRegistry.addLast(RubyMod.id("rift"), new dev.rubymod.client.rift.RiftClient.Hud());
		dev.rubymod.client.rift.RiftClient.register();
		HudElementRegistry.addLast(RubyMod.id("convoy"), new dev.rubymod.client.convoy.ConvoyClient.Hud());
		dev.rubymod.client.convoy.ConvoyClient.register();
		dev.rubymod.client.TravelScreen.register();
		dev.rubymod.client.PhotoClient.register();
		dev.rubymod.client.BookScreen.register();
		dev.rubymod.client.HostScreen.register();
		dev.rubymod.client.SeasonRecapScreen.register();
		dev.rubymod.client.SeasonChoicesScreen.register();
		RubyToast.register();
		net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.registerGlobalReceiver(dev.rubymod.net.MorePayloads.VeteranSync.TYPE,
				(p, c) -> dev.rubymod.game.Veterans.receive(p.lines()));
		net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.registerGlobalReceiver(dev.rubymod.net.MorePayloads.NameTags.TYPE,
				(p, c) -> dev.rubymod.game.NameTags.receive(p.hidden(), p.shown()));
		net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.DISCONNECT.register(
				(handler, client) -> dev.rubymod.game.NameTags.receive(false, java.util.List.of()));
		// In a vehicle the vehicle HUD replaces the hotbar, hearts, hunger, armor, air and XP.
		for (var element : java.util.List.of(VanillaHudElements.HOTBAR, VanillaHudElements.HEALTH_BAR, VanillaHudElements.FOOD_BAR,
				VanillaHudElements.ARMOR_BAR, VanillaHudElements.AIR_BAR, VanillaHudElements.EXPERIENCE_LEVEL, VanillaHudElements.INFO_BAR,
				VanillaHudElements.HELD_ITEM_TOOLTIP)) {
			HudElementRegistry.replaceElement(element, vanilla -> (g, delta) -> {
				if (!Vehicles.inVehicle(Minecraft.getInstance())) {
					vanilla.extractRenderState(g, delta);
				}
			});
		}
		// The pilot HUD shows hull %, so hide the rows of vanilla mount hearts while flying.
		HudElementRegistry.replaceElement(VanillaHudElements.MOUNT_HEALTH,
				vanilla -> (g, delta) -> {
					if (!Vehicles.inVehicle(Minecraft.getInstance())) {
						vanilla.extractRenderState(g, delta);
					}
				});
		AutoTest.register();

		EntityRendererRegistry.register(ModEntities.FRAG_GRENADE, ThrownItemRenderer::new);
		EntityRendererRegistry.register(ModEntities.SMOKE_GRENADE, ThrownItemRenderer::new);
		EntityRendererRegistry.register(ModEntities.FIRE_BOMB, ThrownItemRenderer::new);
		EntityRendererRegistry.register(ModEntities.AIR_STRIKE_FLARE, context -> new ThrownItemRenderer<>(context, 1.0F, true));
		EntityRendererRegistry.register(ModEntities.BREACHING_CHARGE, ThrownItemRenderer::new);
		EntityRendererRegistry.register(ModEntities.JEEP, VehicleRenderer::new);
		EntityRendererRegistry.register(ModEntities.TANK, VehicleRenderer::new);
		net.minecraft.client.gui.screens.MenuScreens.register(dev.rubymod.registry.ModMenus.MACHINE, MachineScreen::new);
		net.minecraft.client.gui.screens.MenuScreens.register(dev.rubymod.registry.ModMenus.ARMORY, ArmoryScreen::new);
		AircraftRenderer.registerLayers();
		VehicleRenderer.registerLayers();
		ModelVehicleRenderer.registerLayers();
		net.fabricmc.fabric.api.client.rendering.v1.BlockEntityRendererRegistry.register(dev.rubymod.registry.ModBlockEntities.DEFENSE, SentryRenderer::new);
		net.fabricmc.fabric.api.client.rendering.v1.BlockEntityRendererRegistry.register(dev.rubymod.registry.ModBlockEntities.HOLO, HoloRenderer::new);
		net.fabricmc.fabric.api.client.rendering.v1.BlockEntityRendererRegistry.register(dev.rubymod.registry.ModBlockEntities.MINE, MineRenderer::new);
		net.fabricmc.fabric.api.client.rendering.v1.BlockEntityRendererRegistry.register(dev.rubymod.registry.ModBlockEntities.SILO, SiloRenderer::new);
		DroneRenderer.registerLayer();
		EntityRendererRegistry.register(ModEntities.SOLDIER, SoldierRenderer::new);
		EntityRendererRegistry.register(ModEntities.RECON_DRONE, DroneRenderer::new);
		EntityRendererRegistry.register(ModEntities.SCOUT_DRONE, ctx -> new DroneRenderer(ctx, 0.6F));
		EntityRendererRegistry.register(ModEntities.TUNNEL_BORER, BorerRenderer::new);
		EntityRendererRegistry.register(ModEntities.WALKER_MECH, WalkerMechRenderer::new);
		EntityRendererRegistry.register(ModEntities.SUBMARINE, SubmarineRenderer::new);
		EntityRendererRegistry.register(ModEntities.TITAN, TitanRenderer::new);
		EntityRendererRegistry.register(ModEntities.TITAN_BOULDER, TitanRenderer.Boulder::new);
		EntityRendererRegistry.register(ModEntities.DEPTH_CHARGE, ThrownItemRenderer::new);
		EntityRendererRegistry.register(ModEntities.DIRT_BIKE, LightVehicleRenderer::new);
		EntityRendererRegistry.register(ModEntities.PATROL_BOAT, BoatRenderer::new);
		EntityRendererRegistry.register(ModEntities.GUNBOAT, BoatRenderer::new);
		EntityRendererRegistry.register(ModEntities.LANDING_CRAFT, BoatRenderer::new);
		EntityRendererRegistry.register(ModEntities.WAR_MACHINE, WarMachineRenderer::new);
		EntityRendererRegistry.register(ModEntities.QUAD, LightVehicleRenderer::new);
		DronePilot.register();
		DefenseRangeView.register();
		HeavyAAGunRenderer.registerLayer();
		EntityRendererRegistry.register(ModEntities.HEAVY_AA_GUN, HeavyAAGunRenderer::new);
		EntityRendererRegistry.register(ModEntities.RAILGUN, HeavyAAGunRenderer::railgun);
		EntityRendererRegistry.register(ModEntities.FIGHTER_JET, AircraftRenderer::new);
		EntityRendererRegistry.register(ModEntities.ATTACK_JET, AircraftRenderer::new);
		EntityRendererRegistry.register(ModEntities.BOMBER, AircraftRenderer::new);
		EntityRendererRegistry.register(ModEntities.ATTACK_HELI, AircraftRenderer::new);
		EntityRendererRegistry.register(ModEntities.STICKY_CHARGE, ThrownItemRenderer::new);
		EntityRendererRegistry.register(ModEntities.WRECK, InvisibleRenderer::new);
		EntityRendererRegistry.register(ModEntities.MUZZLE_FLASH, InvisibleRenderer::new);
		EntityRendererRegistry.register(ModEntities.ILLUMINATION_FLARE, InvisibleRenderer::new);
		EntityRendererRegistry.register(ModEntities.TARGET_DUMMY, net.minecraft.client.renderer.entity.ArmorStandRenderer::new);
		EntityRendererRegistry.register(ModEntities.ROCKET,
				context -> new ProjectileModelRenderer<>(context, r -> r.isShell() ? ModBlocks.TANK_SHELL_MODEL : ModBlocks.ROCKET_MODEL, 1.6F));
		EntityRendererRegistry.register(ModEntities.MORTAR_SHELL, context -> new ProjectileModelRenderer<>(context, e -> ModBlocks.MORTAR_SHELL_MODEL, 1.4F));
		EntityRendererRegistry.register(ModEntities.CRUISE_MISSILE, context -> new ProjectileModelRenderer<>(context, e -> ModBlocks.CRUISE_MISSILE_MODEL, 2.2F));
		EntityRendererRegistry.register(ModEntities.BOMB, context -> new ProjectileModelRenderer<>(context, e -> ModBlocks.BOMB_MODEL, 1.6F));
	}
}
