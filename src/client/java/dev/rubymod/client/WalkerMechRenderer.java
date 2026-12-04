package dev.rubymod.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;

import dev.rubymod.entity.WalkerMechEntity;
import dev.rubymod.registry.ModBlocks;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.block.BlockModelRenderState;
import net.minecraft.client.renderer.block.BlockModelResolver;
import net.minecraft.client.renderer.block.model.BlockDisplayContext;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.util.Mth;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RedstoneLampBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Draws the Walker Mech from scaled blocks, jointed like a real walker: thighs that swing from the hips, knees that bend
 * as each foot lifts, feet that stay flat, and a body that dips with every step. The upper body (cockpit with its window,
 * chest core, armour plates, the glowing vents on its back, exhaust stacks and an antenna) swings round after the
 * pilot's view; the minigun arm (right) and the rocket pod (left shoulder) tilt with the pilot's aim. The minigun's
 * barrels spin up while it fires, with a muzzle flash; the pod shows its four rockets while it's loaded. The armour takes
 * the vehicle's Paint Kit colours. The core and vents glow hot while it's overheated, the arms jab forward when it
 * punches, and it flashes red when hit.
 * <p>
 * Its pilot, looking out in first person, sees through it: the cockpit, body and rocket pod aren't drawn for them, only
 * the legs below and the minigun at the side, so the view is clear.
 */
public class WalkerMechRenderer extends EntityRenderer<WalkerMechEntity, WalkerMechRenderer.State> {
	private static final BlockDisplayContext CONTEXT = BlockDisplayContext.create();
	private static final int GLOW = 0xF000F0;

	// The blocks it's made of (slots in the render state).
	private static final int PLATE = 0;
	private static final int TRIM = 1;
	private static final int DARK = 2;
	private static final int STEEL = 3;
	private static final int GLASS = 4;
	private static final int VENT = 5;
	private static final int CORE = 6;
	private static final int RUBY = 7;
	private static final int FLASH = 8;
	private static final int LIGHT = 9;
	private static final int ROCKET = 10;
	private static final int JOINT = 11;
	private static final int SLOTS = 12;

	/** Armour plates for each Paint Kit scheme (Woodland, Desert, Arctic, Urban, Night, Ruby). */
	private static final BlockState[] PLATES = {
			Blocks.CONCRETE.pick(DyeColor.GREEN).defaultBlockState(),
			Blocks.SMOOTH_SANDSTONE.defaultBlockState(),
			Blocks.CONCRETE.pick(DyeColor.WHITE).defaultBlockState(),
			Blocks.CONCRETE.pick(DyeColor.LIGHT_GRAY).defaultBlockState(),
			Blocks.CONCRETE.pick(DyeColor.BLACK).defaultBlockState(),
			Blocks.CONCRETE.pick(DyeColor.RED).defaultBlockState()};
	private static final BlockState RED = Blocks.CONCRETE.pick(DyeColor.RED).defaultBlockState();
	private static final BlockState YELLOW = Blocks.CONCRETE.pick(DyeColor.YELLOW).defaultBlockState();

	/** Leg lengths: hip to knee, knee to ankle. */
	private static final float THIGH = 1.05F;
	private static final float SHIN = 1.35F;
	private static final float HIP_Y = THIGH + SHIN + 0.35F;
	private static final float LEG_X = 0.95F;

	private final BlockModelResolver blocks;

	public WalkerMechRenderer(EntityRendererProvider.Context context) {
		super(context);
		this.shadowRadius = 1.5F;
		this.blocks = context.getBlockModelResolver();
	}

	public static final class State extends EntityRenderState {
		float yaw;
		float torso;
		float phase;
		float gait;
		float punch;
		float pitch;
		float spin;
		boolean flash;
		boolean loaded;
		boolean hot;
		boolean hurt;
		/** Drawn for its own pilot in first person (only the legs and the minigun). */
		boolean pilotView;
		final BlockModelRenderState[] models = new BlockModelRenderState[SLOTS];
	}

	@Override
	public State createRenderState() {
		return new State();
	}

	@Override
	public void extractRenderState(WalkerMechEntity entity, State state, float partialTicks) {
		super.extractRenderState(entity, state, partialTicks);
		state.yaw = Mth.rotLerp(partialTicks, entity.yRotO, entity.getYRot());
		state.torso = entity.torsoYaw();
		double stride = Mth.lerp(partialTicks, entity.strideO, entity.stride);
		state.phase = (float) (stride / WalkerMechEntity.STEP * Math.PI);
		state.gait = Mth.lerp(partialTicks, entity.gaitO, entity.gait);
		float since = entity.sincePunch() + partialTicks;
		state.punch = since < 8 ? (float) Math.sin(since / 8 * Math.PI) * 0.8F : 0;
		state.pitch = entity.aimPitch();
		state.spin = Mth.lerp(partialTicks, entity.barrelSpinO, entity.barrelSpin);
		state.flash = entity.firing() && entity.tickCount % 2 == 0;
		state.loaded = entity.podReload() == 0;
		state.hot = entity.overheated();
		state.hurt = entity.hurtTime > 0;
		Minecraft mc = Minecraft.getInstance();
		state.pilotView = mc.player != null && entity.hasPassenger(mc.player) && mc.options.getCameraType().isFirstPerson();
		int paint = Math.floorMod(entity.paint(), PLATES.length);
		BlockState[] look = {
				PLATES[paint],
				paint == 5 ? YELLOW : RED,
				Blocks.POLISHED_DEEPSLATE.defaultBlockState(),
				Blocks.IRON_BLOCK.defaultBlockState(),
				Blocks.STAINED_GLASS.pick(DyeColor.LIGHT_BLUE).defaultBlockState(),
				state.hot ? Blocks.SHROOMLIGHT.defaultBlockState() : Blocks.MAGMA_BLOCK.defaultBlockState(),
				state.hot ? Blocks.SHROOMLIGHT.defaultBlockState() : Blocks.REDSTONE_LAMP.defaultBlockState().setValue(RedstoneLampBlock.LIT, true),
				ModBlocks.RUBY_BLOCK.defaultBlockState(),
				Blocks.OCHRE_FROGLIGHT.defaultBlockState(),
				Blocks.SEA_LANTERN.defaultBlockState(),
				Blocks.CONCRETE.pick(DyeColor.WHITE).defaultBlockState(),
				Blocks.POLISHED_BASALT.defaultBlockState()};
		for (int i = 0; i < SLOTS; i++) {
			if (state.models[i] == null) {
				state.models[i] = new BlockModelRenderState();
			}
			blocks.update(state.models[i], look[i], CONTEXT);
		}
	}

	// ----- Drawing -----

	private PoseStack pose;
	private SubmitNodeCollector collector;
	private State state;
	private int overlay;

	/** A block from (x0, y0, z0) to (x1, y1, z1) in the current frame. */
	private void box(int slot, float x0, float y0, float z0, float x1, float y1, float z1) {
		boolean glow = slot == CORE || slot == VENT || slot == FLASH || slot == LIGHT || slot == RUBY;
		pose.pushPose();
		pose.translate(x0, y0, z0);
		pose.scale(x1 - x0, y1 - y0, z1 - z0);
		state.models[slot].submit(pose, collector, glow ? GLOW : state.lightCoords, overlay, state.outlineColor);
		pose.popPose();
	}

	/** A block centred on (cx, cy, cz). */
	private void cube(int slot, float cx, float cy, float cz, float sx, float sy, float sz) {
		box(slot, cx - sx / 2, cy - sy / 2, cz - sz / 2, cx + sx / 2, cy + sy / 2, cz + sz / 2);
	}

	private void rotate(Axis axis, float degrees, float px, float py, float pz) {
		pose.translate(px, py, pz);
		pose.rotateDegrees(axis, degrees);
		pose.translate(-px, -py, -pz);
	}

	@Override
	public void submit(State state, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
		this.pose = pose;
		this.collector = collector;
		this.state = state;
		this.overlay = state.hurt ? OverlayTexture.pack(OverlayTexture.u(0.0F), OverlayTexture.v(true)) : OverlayTexture.NO_OVERLAY;

		// The walk: each thigh swings from the hip and the knee bends while that foot comes forward.
		float g = state.gait;
		float leftThigh = -26 * g * (float) Math.sin(state.phase);
		float rightThigh = -leftThigh;
		float leftKnee = 40 * g * Math.max(0, (float) Math.cos(state.phase));
		float rightKnee = 40 * g * Math.max(0, -(float) Math.cos(state.phase));
		// The body dips so the lower foot stays on the ground.
		float drop = HIP_Y - 0.35F - Math.max(reach(leftThigh, leftKnee), reach(rightThigh, rightKnee));

		pose.pushPose();
		pose.translate(0, -drop, 0);
		pose.pushPose();
		pose.rotateDegrees(Axis.YP, -state.yaw);
		leg(LEG_X, leftThigh, leftKnee);
		leg(-LEG_X, rightThigh, rightKnee);
		// Hips.
		cube(DARK, 0, HIP_Y - 0.05F, 0, 2.0F, 0.5F, 0.9F);
		cube(TRIM, 0, HIP_Y - 0.05F, 0.47F, 0.7F, 0.3F, 0.06F);
		pose.popPose();

		pose.pushPose();
		pose.rotateDegrees(Axis.YP, -state.torso);
		if (!state.pilotView) {
			body();
		}
		gunArm();
		if (!state.pilotView) {
			// (From the cockpit it'd only peek in at the edge of the view.)
			pod();
		}
		pose.popPose();
		pose.popPose();
		super.submit(state, pose, collector, camera);
		this.pose = null;
		this.collector = null;
		this.state = null;
	}

	/** How far below the hip a leg's ankle reaches. */
	private static float reach(float thigh, float knee) {
		return THIGH * (float) Math.cos(Math.toRadians(thigh)) + SHIN * (float) Math.cos(Math.toRadians(thigh + knee));
	}

	/** One leg at x: thigh from the hip, shin from the knee, and a flat foot. */
	private void leg(float x, float thigh, float knee) {
		float knee0 = HIP_Y - THIGH;
		float ankle = knee0 - SHIN;
		float side = Math.signum(x);
		pose.pushPose();
		rotate(Axis.XP, thigh, 0, HIP_Y, 0);
		// Hip joint and thigh.
		cube(JOINT, x, HIP_Y, 0, 0.75F, 0.7F, 0.7F);
		box(STEEL, x - 0.28F, knee0, -0.26F, x + 0.28F, HIP_Y - 0.1F, 0.26F);
		box(PLATE, x - 0.34F, knee0 + 0.2F, 0.2F, x + 0.34F, HIP_Y - 0.15F, 0.36F);
		box(PLATE, x + side * 0.28F - (side > 0 ? 0 : 0.08F), knee0 + 0.15F, -0.22F, x + side * 0.28F + (side > 0 ? 0.08F : 0), HIP_Y - 0.2F, 0.22F);
		// Knee, shin with its armour, piston at the back.
		rotate(Axis.XP, knee, 0, knee0, 0);
		cube(JOINT, x, knee0, 0, 0.62F, 0.55F, 0.62F);
		cube(PLATE, x, knee0 + 0.05F, 0.33F, 0.5F, 0.5F, 0.18F);
		box(DARK, x - 0.24F, ankle, -0.24F, x + 0.24F, knee0, 0.24F);
		box(PLATE, x - 0.31F, ankle + 0.25F, 0.2F, x + 0.31F, knee0 - 0.2F, 0.36F);
		box(TRIM, x - 0.31F, ankle + 0.55F, 0.36F, x + 0.31F, ankle + 0.68F, 0.38F);
		box(STEEL, x - 0.08F, ankle + 0.2F, -0.38F, x + 0.08F, knee0 - 0.1F, -0.24F);
		// Ankle and foot (kept flat whatever the leg does).
		rotate(Axis.XP, -(thigh + knee), 0, ankle, 0);
		cube(JOINT, x, ankle, 0, 0.45F, 0.4F, 0.45F);
		box(DARK, x - 0.45F, ankle - 0.35F, -0.6F, x + 0.45F, ankle - 0.1F, 0.75F);
		box(STEEL, x - 0.48F, ankle - 0.35F, 0.75F, x + 0.48F, ankle - 0.15F, 1.0F);
		box(STEEL, x - 0.3F, ankle - 0.35F, -0.8F, x + 0.3F, ankle - 0.17F, -0.6F);
		box(PLATE, x - 0.38F, ankle - 0.1F, -0.3F, x + 0.38F, ankle + 0.02F, 0.65F);
		pose.popPose();
	}

	/** The upper body: torso, cockpit, core, vents, stacks, shoulders and antenna. */
	private void body() {
		float y = HIP_Y + 0.2F;
		// Torso: a dark frame with armour plates over it.
		box(DARK, -1.0F, y, -0.8F, 1.0F, y + 1.3F, 0.75F);
		box(PLATE, -1.15F, y + 0.25F, -0.7F, 1.15F, y + 1.35F, 0.85F);
		box(TRIM, -1.16F, y + 0.25F, 0.85F, 1.16F, y + 0.38F, 0.88F);
		// The chest core (it glows hot when it overheats), in a dark surround.
		box(DARK, -0.45F, y + 0.45F, 0.85F, 0.45F, y + 1.1F, 0.9F);
		box(CORE, -0.32F, y + 0.53F, 0.88F, 0.32F, y + 1.02F, 0.94F);
		// Cockpit on top, pushed forward, with its window; two lamps on the corners of the chest.
		float c = y + 1.3F;
		box(PLATE, -0.85F, c, -0.55F, 0.85F, c + 1.05F, 0.95F);
		box(DARK, -0.9F, c + 1.0F, -0.6F, 0.9F, c + 1.12F, 1.0F);
		box(GLASS, -0.7F, c + 0.15F, 0.95F, 0.7F, c + 0.8F, 1.02F);
		box(DARK, -0.85F, c + 0.07F, 0.94F, 0.85F, c + 0.15F, 1.03F);
		box(DARK, -0.06F, c + 0.15F, 0.95F, 0.06F, c + 0.8F, 1.04F);
		box(LIGHT, -0.97F, y + 1.12F, 0.85F, -0.72F, y + 1.27F, 0.93F);
		box(LIGHT, 0.72F, y + 1.12F, 0.85F, 0.97F, y + 1.27F, 0.93F);
		// The vents on its back (its weak spot), with slats over them, and two exhaust stacks.
		box(VENT, -0.75F, y + 0.4F, -0.8F, 0.75F, y + 1.2F, -0.76F);
		for (int i = 0; i < 3; i++) {
			float sy = y + 0.5F + i * 0.27F;
			box(DARK, -0.8F, sy, -0.86F, 0.8F, sy + 0.08F, -0.78F);
		}
		box(STEEL, -0.62F, c - 0.2F, -0.85F, -0.38F, c + 1.15F, -0.6F);
		box(STEEL, 0.38F, c - 0.2F, -0.85F, 0.62F, c + 1.15F, -0.6F);
		box(DARK, -0.64F, c + 1.15F, -0.87F, -0.36F, c + 1.25F, -0.58F);
		box(DARK, 0.36F, c + 1.15F, -0.87F, 0.64F, c + 1.25F, -0.58F);
		// Shoulders.
		box(PLATE, -1.75F, y + 0.95F, -0.5F, -1.1F, y + 1.6F, 0.5F);
		box(TRIM, -1.76F, y + 1.35F, -0.51F, -1.1F, y + 1.45F, 0.51F);
		box(PLATE, 1.1F, y + 0.95F, -0.55F, 1.2F, y + 1.5F, 0.45F);
		// Antenna with a ruby on top.
		box(STEEL, 0.55F, c + 1.1F, -0.4F, 0.63F, c + 2.0F, -0.32F);
		cube(RUBY, 0.59F, c + 2.05F, -0.36F, 0.2F, 0.2F, 0.2F);
	}

	/** The minigun on the right arm: tilts with the aim, jabs forward on a punch, barrels spin while it fires. */
	private void gunArm() {
		var sh = WalkerMechEntity.GUN_SHOULDER;
		float x = (float) sh.x;
		float y = (float) sh.y;
		pose.pushPose();
		pose.translate(0, 0, state.punch);
		rotate(Axis.XP, state.pitch, x, y, (float) sh.z);
		// Shoulder joint and upper arm.
		cube(JOINT, x, y, 0, 0.55F, 0.55F, 0.55F);
		box(STEEL, x - 0.22F, y - 0.65F, -0.2F, x + 0.22F, y, 0.2F);
		// The gun body, an ammo drum on the outside, and a handle on top.
		float gy = y - 0.6F;
		box(DARK, x - 0.3F, gy - 0.27F, -0.35F, x + 0.3F, gy + 0.27F, 1.4F);
		box(PLATE, x - 0.33F, gy - 0.2F, -0.2F, x + 0.33F, gy + 0.2F, 0.9F);
		box(TRIM, x - 0.34F, gy - 0.05F, 0.9F, x + 0.34F, gy + 0.05F, 1.0F);
		box(PLATE, x - 0.55F, gy - 0.25F, 0.0F, x - 0.3F, gy + 0.25F, 0.7F);
		box(STEEL, x - 0.06F, gy + 0.27F, 0.2F, x + 0.06F, gy + 0.42F, 0.9F);
		// Six barrels round a spindle, spinning.
		pose.pushPose();
		rotate(Axis.ZP, state.spin, x, gy, 0);
		box(STEEL, x - 0.05F, gy - 0.05F, 1.4F, x + 0.05F, gy + 0.05F, 2.55F);
		for (int i = 0; i < 6; i++) {
			double a = i * Math.PI / 3;
			float bx = x + (float) Math.cos(a) * 0.14F;
			float by = gy + (float) Math.sin(a) * 0.14F;
			box(DARK, bx - 0.05F, by - 0.05F, 1.4F, bx + 0.05F, by + 0.05F, 2.6F);
		}
		cube(STEEL, x, gy, 1.65F, 0.42F, 0.42F, 0.1F);
		cube(STEEL, x, gy, 2.45F, 0.4F, 0.4F, 0.1F);
		pose.popPose();
		if (state.flash) {
			cube(FLASH, x, gy, 2.75F, 0.3F, 0.3F, 0.3F);
		}
		pose.popPose();
	}

	/** The rocket pod on the left shoulder: four tubes, showing their rockets while it's loaded. */
	private void pod() {
		var sh = WalkerMechEntity.POD_SHOULDER;
		float x = (float) sh.x;
		float y = (float) sh.y;
		pose.pushPose();
		pose.translate(0, 0, state.punch * 0.4F);
		rotate(Axis.XP, state.pitch, x, y, (float) sh.z);
		cube(JOINT, x - 0.35F, y - 0.15F, -0.1F, 0.4F, 0.5F, 0.5F);
		box(PLATE, x - 0.42F, y - 0.42F, -0.65F, x + 0.42F, y + 0.42F, 0.95F);
		box(TRIM, x - 0.43F, y + 0.2F, -0.66F, x + 0.43F, y + 0.3F, 0.96F);
		box(DARK, x - 0.36F, y - 0.36F, 0.95F, x + 0.36F, y + 0.36F, 0.98F);
		for (int i = 0; i < 4; i++) {
			float tx = x + (i % 2 == 0 ? -0.17F : 0.17F);
			float ty = y + (i < 2 ? 0.17F : -0.17F);
			box(STEEL, tx - 0.13F, ty - 0.13F, 0.97F, tx + 0.13F, ty + 0.13F, 1.02F);
			if (state.loaded) {
				box(ROCKET, tx - 0.08F, ty - 0.08F, 0.98F, tx + 0.08F, ty + 0.08F, 1.12F);
				box(TRIM, tx - 0.05F, ty - 0.05F, 1.1F, tx + 0.05F, ty + 0.05F, 1.17F);
			} else {
				box(DARK, tx - 0.09F, ty - 0.09F, 0.99F, tx + 0.09F, ty + 0.09F, 1.03F);
			}
		}
		pose.popPose();
	}
}
