package dev.rubymod.client;

import java.util.ArrayList;
import java.util.List;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;

import dev.rubymod.entity.SubmarineEntity;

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
import net.minecraft.world.level.block.state.BlockState;

/**
 * Draws the Submarine from scaled blocks: a long grey hull with a red stripe, a rounded nose and tail, the conning tower
 * with its windows and periscope, dive planes, tail fins and a propeller that spins while it moves. It tips nose up or
 * down as it climbs or dives, and flashes red when hit.
 */
public class SubmarineRenderer extends EntityRenderer<SubmarineEntity, SubmarineRenderer.State> {
	private static final BlockDisplayContext CONTEXT = BlockDisplayContext.create();

	/** One block of the body: block, size, offset (x across, y up from the keel, z forward), and whether it's the propeller. */
	private record Part(BlockState block, float sx, float sy, float sz, float ox, float oy, float oz, boolean prop) {
		Part(BlockState block, float sx, float sy, float sz, float ox, float oy, float oz) {
			this(block, sx, sy, sz, ox, oy, oz, false);
		}
	}

	private static final BlockState HULL = Blocks.CONCRETE.pick(DyeColor.GRAY).defaultBlockState();
	private static final BlockState LIGHT = Blocks.CONCRETE.pick(DyeColor.LIGHT_GRAY).defaultBlockState();
	private static final BlockState DARK = Blocks.POLISHED_DEEPSLATE.defaultBlockState();
	private static final BlockState RED = Blocks.CONCRETE.pick(DyeColor.RED).defaultBlockState();
	private static final BlockState GLASS = Blocks.STAINED_GLASS.pick(DyeColor.LIGHT_BLUE).defaultBlockState();
	private static final BlockState BRASS = Blocks.GOLD_BLOCK.defaultBlockState();

	private static final List<Part> BODY = List.of(
			// Hull, nose, tail.
			new Part(HULL, 1.6F, 1.3F, 5.0F, -0.8F, 0.0F, -2.5F),
			new Part(RED, 1.64F, 0.16F, 5.04F, -0.82F, 0.5F, -2.52F),
			new Part(HULL, 1.2F, 1.0F, 0.6F, -0.6F, 0.15F, 2.5F),
			new Part(LIGHT, 0.7F, 0.6F, 0.4F, -0.35F, 0.35F, 3.1F),
			new Part(HULL, 1.1F, 0.9F, 0.6F, -0.55F, 0.2F, -3.1F),
			// Torpedo tubes in the nose.
			new Part(DARK, 0.25F, 0.25F, 0.05F, -0.45F, 0.3F, 3.09F),
			new Part(DARK, 0.25F, 0.25F, 0.05F, 0.2F, 0.3F, 3.09F),
			// Conning tower, windows, periscope.
			new Part(HULL, 0.8F, 1.0F, 1.5F, -0.4F, 1.3F, -0.3F),
			new Part(GLASS, 0.6F, 0.3F, 0.06F, -0.3F, 1.85F, 1.2F),
			new Part(DARK, 0.84F, 0.1F, 1.54F, -0.42F, 2.25F, -0.32F),
			new Part(DARK, 0.14F, 0.9F, 0.14F, -0.07F, 2.3F, 0.7F),
			new Part(DARK, 0.14F, 0.14F, 0.35F, -0.07F, 3.06F, 0.7F),
			// Dive planes, tail fins.
			new Part(DARK, 2.8F, 0.1F, 0.5F, -1.4F, 0.65F, 1.5F),
			new Part(DARK, 2.4F, 0.1F, 0.5F, -1.2F, 0.6F, -3.2F),
			new Part(DARK, 0.1F, 1.4F, 0.5F, -0.05F, 0.0F, -3.3F),
			// Propeller (spins).
			new Part(BRASS, 1.0F, 0.18F, 0.08F, -0.5F, 0.56F, -3.55F, true),
			new Part(BRASS, 0.18F, 1.0F, 0.08F, -0.09F, 0.14F, -3.55F, true));

	private final BlockModelResolver blocks;

	public SubmarineRenderer(EntityRendererProvider.Context context) {
		super(context);
		this.shadowRadius = 1.2F;
		this.blocks = context.getBlockModelResolver();
	}

	public static final class State extends EntityRenderState {
		float yaw;
		float tilt;
		float spin;
		boolean hurt;
		final List<BlockModelRenderState> models = new ArrayList<>();
	}

	@Override
	public State createRenderState() {
		return new State();
	}

	@Override
	public void extractRenderState(SubmarineEntity entity, State state, float partialTicks) {
		super.extractRenderState(entity, state, partialTicks);
		state.yaw = Mth.rotLerp(partialTicks, entity.yRotO, entity.getYRot());
		state.tilt = entity.tilt();
		double moved = Math.sqrt((entity.getX() - entity.xo) * (entity.getX() - entity.xo) + (entity.getZ() - entity.zo) * (entity.getZ() - entity.zo));
		state.spin = (entity.tickCount + partialTicks) * (float) Math.min(40, moved * 160);
		state.hurt = entity.hurtTime > 0;
		while (state.models.size() < BODY.size()) {
			state.models.add(new BlockModelRenderState());
		}
		for (int i = 0; i < BODY.size(); i++) {
			blocks.update(state.models.get(i), BODY.get(i).block(), CONTEXT);
		}
	}

	@Override
	public void submit(State state, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
		int overlay = state.hurt ? OverlayTexture.pack(OverlayTexture.u(0.0F), OverlayTexture.v(true)) : OverlayTexture.NO_OVERLAY;
		pose.pushPose();
		pose.rotateDegrees(Axis.YP, -state.yaw);
		pose.translate(0, 0.65F, 0);
		pose.rotateDegrees(Axis.XP, -state.tilt);
		pose.translate(0, -0.65F, 0);
		for (int i = 0; i < BODY.size(); i++) {
			Part p = BODY.get(i);
			pose.pushPose();
			if (p.prop()) {
				// Round the propeller's hub.
				pose.translate(0, 0.65F, 0);
				pose.rotateDegrees(Axis.ZP, state.spin);
				pose.translate(0, -0.65F, 0);
			}
			pose.translate(p.ox(), p.oy(), p.oz());
			pose.scale(p.sx(), p.sy(), p.sz());
			state.models.get(i).submit(pose, collector, state.lightCoords, overlay, state.outlineColor);
			pose.popPose();
		}
		pose.popPose();
		super.submit(state, pose, collector, camera);
	}
}
