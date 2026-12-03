package dev.rubymod.client;

import java.util.HashMap;
import java.util.Map;

import dev.rubymod.entity.ScoutDroneEntity;
import dev.rubymod.net.MorePayloads;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Input;

/**
 * Flying a Scout Drone: the camera is the drone's, W A S D / Space / Shift fly it (your own legs stay still), the mouse
 * turns it, right-click brings it home. Also the glow on whatever a squad drone spotted.
 */
public final class DronePilot {
	private DronePilot() {
	}

	/** The drone being flown (its entity id), or -1. */
	private static int droneId = -1;
	/** Ticks we've been waiting for the drone to turn up on this side. */
	private static int waiting;
	/** The movement keys this tick (taken from the player, who doesn't move while flying). */
	static Input keys = Input.EMPTY;
	private static boolean recall;
	private static CameraType cameraBefore;
	/** Watching a base's security cameras (not flying a drone). */
	private static boolean camera;
	private static boolean exitSent;
	/**
	 * A flight just ended with right-click still held: it does nothing until the button's let go. (Held, Minecraft
	 * "uses" what's in your hand every few ticks, and the drone that just came home is in your hand: it'd launch again.)
	 */
	private static boolean swallowUse;
	/** Watching cameras: right-click's down (one click, one camera: holding it doesn't flick through them). */
	private static boolean useHeld;
	/** The camera being watched: where its view is from, and which way it faces (its view stays within 75 degrees of that). */
	private static net.minecraft.world.phys.Vec3 camAt;
	private static float camYaw;
	/** Which way you were looking before you sat down at the Monitor (you look that way again after). */
	private static float lookYaw;
	private static float lookPitch;
	private static final float CAM_TURN = 75.0F;
	/** Entity id -> when its glow ends (client ms). */
	private static final Map<Integer, Long> GLOWING = new HashMap<>();

	public static void takeKeys(Input in) {
		keys = in;
	}

	public static boolean flying() {
		return droneId >= 0;
	}

	public static void register() {
		ClientPlayNetworking.registerGlobalReceiver(MorePayloads.DroneView.TYPE, (payload, context) -> view(context.client(), payload.entityId(), payload.camera()));
		ClientPlayNetworking.registerGlobalReceiver(MorePayloads.StormState.TYPE, (payload, context) -> dev.rubymod.game.Storms.set(payload.theme()));
		ClientPlayNetworking.registerGlobalReceiver(MorePayloads.DroneGlow.TYPE, (payload, context) -> {
			long until = System.currentTimeMillis() + payload.seconds() * 1000L;
			for (int id : payload.ids()) {
				GLOWING.put(id, until);
			}
		});
	}

	private static void view(Minecraft mc, int id, boolean cam) {
		if (id < 0) {
			stop(mc);
			return;
		}
		if (cam && droneId < 0 && mc.player != null) {
			lookYaw = mc.player.getYRot();
			lookPitch = mc.player.getXRot();
		}
		if (cam) {
			useHeld = true; // the click on the Monitor that got you here
			camAt = null;
		}
		camera = cam;
		exitSent = false;
		droneId = id;
		waiting = 0;
		recall = false;
	}

	static void stop(Minecraft mc) {
		if (droneId >= 0) {
			swallowUse = true;
		}
		if (droneId >= 0 && camera && mc.player != null) {
			setLook(mc.player, lookYaw, lookPitch);
		}
		if (droneId >= 0 && mc.player != null) {
			mc.setCameraEntity(mc.player);
			if (cameraBefore != null) {
				mc.options.setCameraType(cameraBefore);
			}
		}
		droneId = -1;
		cameraBefore = null;
		keys = Input.EMPTY;
	}

	/** Right-click while flying: bring it home (instead of using whatever's in your hand). */
	public static boolean useKey() {
		if (!flying()) {
			if (swallowUse) {
				if (Minecraft.getInstance().options.keyUse.isDown()) {
					return true; // still the click that brought it home
				}
				swallowUse = false;
			}
			return false;
		}
		if (camera) {
			// One click, one camera: Minecraft "uses" again every few ticks while it's held, which flicked past cameras.
			if (!useHeld) {
				recall = true;
			}
			useHeld = true;
			return true;
		}
		recall = true;
		return true;
	}

	/** Q while flying: bring it home too (instead of dropping what's in your hand where you're standing). */
	public static boolean dropKey() {
		if (!flying()) {
			return false;
		}
		recall = true;
		return true;
	}

	public static void tick(Minecraft mc) {
		if (swallowUse && !flying() && !mc.options.keyUse.isDown()) {
			swallowUse = false;
		}
		if (!flying()) {
			return;
		}
		if (mc.player == null || mc.level == null) {
			droneId = -1;
			return;
		}
		Entity drone = mc.level.getEntity(droneId);
		if (drone == null || !camera && !(drone instanceof ScoutDroneEntity)) {
			// Not here yet (just launched), or gone without a word: give up after a couple of seconds.
			if (++waiting > 40) {
				stop(mc);
			}
			return;
		}
		if (mc.getCameraEntity() != drone) {
			cameraBefore = mc.options.getCameraType();
			mc.options.setCameraType(CameraType.FIRST_PERSON);
			mc.setCameraEntity(drone);
		}
		if (camera) {
			if (!mc.options.keyUse.isDown()) {
				useHeld = false;
			}
			// A camera we haven't looked through yet (just sat down, or switched): look the way it faces, a little down.
			if (camAt == null || camAt.distanceToSqr(drone.position()) > 0.01) {
				camAt = drone.position();
				net.minecraft.world.level.block.state.BlockState there = mc.level.getBlockState(net.minecraft.core.BlockPos.containing(camAt));
				camYaw = there.hasProperty(dev.rubymod.block.SecurityCameraBlock.FACING)
						? there.getValue(dev.rubymod.block.SecurityCameraBlock.FACING).toYRot() : drone.getYRot();
				setLook(mc.player, camYaw, dev.rubymod.game.BaseSecurity.CAMERA_PITCH);
			}
			// Watching cameras: right-click for the next one, crouch to step away.
			if (keys.shift() && !exitSent) {
				exitSent = true;
				ClientPlayNetworking.send(new MorePayloads.CameraInput(false, true));
			} else if (recall) {
				ClientPlayNetworking.send(new MorePayloads.CameraInput(true, false));
			}
			recall = false;
			return;
		}
		float forward = (keys.forward() ? 1 : 0) - (keys.backward() ? 1 : 0);
		float strafe = (keys.right() ? 1 : 0) - (keys.left() ? 1 : 0);
		float up = (keys.jump() ? 1 : 0) - (keys.shift() ? 1 : 0);
		ClientPlayNetworking.send(new MorePayloads.DroneInput(forward, strafe, up, mc.player.getYRot(), mc.player.getXRot(), recall));
		recall = false;
	}

	/** Watching a camera: keep the view within the camera's sight (it can't see behind itself or into its own wall). */
	public static void clampCameraLook(net.minecraft.world.entity.player.Player player) {
		if (!flying() || !camera || camAt == null) {
			return;
		}
		player.setYRot(clampYaw(player.getYRot()));
		player.yRotO = clampYaw(player.yRotO);
		player.setXRot(net.minecraft.util.Mth.clamp(player.getXRot(), -30.0F, 80.0F));
		player.xRotO = net.minecraft.util.Mth.clamp(player.xRotO, -30.0F, 80.0F);
	}

	private static float clampYaw(float yaw) {
		float off = net.minecraft.util.Mth.wrapDegrees(yaw - camYaw);
		return yaw - off + net.minecraft.util.Mth.clamp(off, -CAM_TURN, CAM_TURN);
	}

	private static void setLook(net.minecraft.world.entity.player.Player player, float yaw, float pitch) {
		player.setYRot(yaw);
		player.yRotO = yaw;
		player.setYHeadRot(yaw);
		player.setXRot(pitch);
		player.xRotO = pitch;
	}

	/** Should this entity glow for us (a drone spotted it)? */
	public static boolean glows(Entity e) {
		if (GLOWING.isEmpty()) {
			return false;
		}
		Long until = GLOWING.get(e.getId());
		if (until == null) {
			return false;
		}
		if (until < System.currentTimeMillis()) {
			GLOWING.remove(e.getId());
			return false;
		}
		return true;
	}
}
