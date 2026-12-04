package dev.rubymod.client;

import java.util.ArrayList;
import java.util.List;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;

import dev.rubymod.entity.WalkerMechEntity;
import dev.rubymod.registry.ModBlocks;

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
 * Draws the Walker Mech from scaled blocks: two legs that stride as it walks, hips that turn with the legs, and an upper
 * body (hull, cockpit, minigun arm, rocket pod, the glowing vents on its back) that swings round after the pilot's view.
 * The core glows hot while it's overheated, the arms jab forward when it punches, and it flashes red when hit.
 */
public class WalkerMechRenderer extends EntityRenderer<WalkerMechEntity, WalkerMechRenderer.State> {
	private static final BlockDisplayContext CONTEXT = BlockDisplayContext.create();

	/** Which part of the mech a block belongs to. */
	private enum Group { LEFT_LEG, RIGHT_LEG, HIPS, UPPER, ARM, CORE }

	/** One block of the body: block, size, offset from the feet (before turning). */
	private record Part(BlockState block, float sx, float sy, float sz, float ox, float oy, float oz, Group group) {
	}

	private static final BlockState HULL = Blocks.CONCRETE.pick(DyeColor.LIGHT_GRAY).defaultBlockState();
	private static final BlockState STEEL = Blocks.IRON_BLOCK.defaultBlockState();
	private static final BlockState DARK = Blocks.POLISHED_DEEPSLATE.defaultBlockState();
	private static final BlockState RED = Blocks.CONCRETE.pick(DyeColor.RED).defaultBlockState();
	private static final BlockState GLASS = Blocks.STAINED_GLASS.pick(DyeColor.LIGHT_BLUE).defaultBlockState();
	private static final BlockState VENT = Blocks.MAGMA_BLOCK.defaultBlockState();
	private static final BlockState CORE_COLD = Blocks.REDSTONE_LAMP.defaultBlockState().setValue(RedstoneLampBlock.LIT, true);
	private static final BlockState CORE_HOT = Blocks.SHROOMLIGHT.defaultBlockState();

	private static final List<Part> BODY = List.of(
			// Legs and feet.
			new Part(STEEL, 0.75F, 2.2F, 0.75F, -1.35F, 0.25F, -0.38F, Group.LEFT_LEG),
			new Part(STEEL, 0.75F, 2.2F, 0.75F, 0.6F, 0.25F, -0.38F, Group.RIGHT_LEG),
			new Part(DARK, 1.0F, 0.35F, 1.3F, -1.47F, 0.0F, -0.5F, Group.LEFT_LEG),
			new Part(DARK, 1.0F, 0.35F, 1.3F, 0.48F, 0.0F, -0.5F, Group.RIGHT_LEG),
			// Hips.
			new Part(DARK, 2.8F, 0.6F, 1.3F, -1.4F, 2.3F, -0.65F, Group.HIPS),
			// Hull, cockpit glass, and the vents on the back.
			new Part(HULL, 3.0F, 2.1F, 2.4F, -1.5F, 2.8F, -1.2F, Group.UPPER),
			new Part(GLASS, 1.7F, 0.7F, 0.12F, -0.85F, 4.0F, 1.2F, Group.UPPER),
			new Part(VENT, 1.8F, 1.0F, 0.14F, -0.9F, 3.2F, -1.33F, Group.UPPER),
			new Part(DARK, 1.8F, 0.12F, 0.16F, -0.9F, 3.55F, -1.36F, Group.UPPER),
			new Part(DARK, 1.8F, 0.12F, 0.16F, -0.9F, 3.85F, -1.36F, Group.UPPER),
			// Shoulders.
			new Part(STEEL, 0.95F, 0.95F, 0.95F, -2.4F, 4.0F, -0.48F, Group.UPPER),
			new Part(STEEL, 0.95F, 0.95F, 0.95F, 1.45F, 4.0F, -0.48F, Group.UPPER),
			// Minigun arm (left) and rocket pod (right).
			new Part(DARK, 0.45F, 0.45F, 2.3F, -2.15F, 3.25F, -0.6F, Group.ARM),
			new Part(DARK, 0.25F, 0.25F, 0.5F, -2.05F, 3.35F, 1.7F, Group.ARM),
			new Part(RED, 0.95F, 0.95F, 1.4F, 1.45F, 3.0F, -0.5F, Group.ARM),
			new Part(DARK, 0.7F, 0.7F, 0.1F, 1.57F, 3.12F, 0.9F, Group.ARM),
			// Antenna with a ruby on top.
			new Part(Blocks.END_ROD.defaultBlockState(), 0.3F, 1.2F, 0.3F, 0.7F, 4.9F, -0.6F, Group.UPPER),
			new Part(ModBlocks.RUBY_BLOCK.defaultBlockState(), 0.35F, 0.35F, 0.35F, 0.68F, 6.0F, -0.62F, Group.UPPER),
			// The core (glows hot when it overheats).
			new Part(CORE_COLD, 0.9F, 0.9F, 0.12F, -0.45F, 3.0F, 1.21F, Group.CORE));

	private final BlockModelResolver blocks;

	public WalkerMechRenderer(EntityRendererProvider.Context context) {
		super(context);
		this.shadowRadius = 1.4F;
		this.blocks = context.getBlockModelResolver();
	}

	public static final class State extends EntityRenderState {
		float yaw;
		float torso;
		float swing;
		float punch;
		boolean hurt;
		final List<BlockModelRenderState> models = new ArrayList<>();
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
		state.swing = (float) Math.sin(stride / 1.7 * Math.PI) * 0.45F;
		float since = entity.sincePunch() + partialTicks;
		state.punch = since < 8 ? (float) Math.sin(since / 8 * Math.PI) * 0.8F : 0;
		state.hurt = entity.hurtTime > 0;
		boolean hot = entity.overheated();
		while (state.models.size() < BODY.size()) {
			state.models.add(new BlockModelRenderState());
		}
		for (int i = 0; i < BODY.size(); i++) {
			Part p = BODY.get(i);
			blocks.update(state.models.get(i), p.group() == Group.CORE && hot ? CORE_HOT : p.block(), CONTEXT);
		}
	}

	@Override
	public void submit(State state, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
		int overlay = state.hurt ? OverlayTexture.pack(OverlayTexture.u(0.0F), OverlayTexture.v(true)) : OverlayTexture.NO_OVERLAY;
		for (int i = 0; i < BODY.size(); i++) {
			Part p = BODY.get(i);
			boolean upper = p.group() == Group.UPPER || p.group() == Group.ARM || p.group() == Group.CORE;
			float dz = 0;
			float lift = 0;
			if (p.group() == Group.LEFT_LEG || p.group() == Group.RIGHT_LEG) {
				float s = p.group() == Group.LEFT_LEG ? state.swing : -state.swing;
				dz = s;
				lift = Math.max(0, s) * 0.3F;
			} else if (p.group() == Group.ARM) {
				dz = state.punch;
			}
			// The hips and body bob a little with each step.
			float bob = p.group() == Group.LEFT_LEG || p.group() == Group.RIGHT_LEG ? 0 : Math.abs(state.swing) * 0.12F;
			pose.pushPose();
			pose.rotateDegrees(Axis.YP, -(upper ? state.torso : state.yaw));
			pose.translate(p.ox(), p.oy() + lift - bob, p.oz() + dz);
			pose.scale(p.sx(), p.sy(), p.sz());
			state.models.get(i).submit(pose, collector, state.lightCoords, overlay, state.outlineColor);
			pose.popPose();
		}
		super.submit(state, pose, collector, camera);
	}
}
