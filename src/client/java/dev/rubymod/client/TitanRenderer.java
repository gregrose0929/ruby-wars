package dev.rubymod.client;

import java.util.ArrayList;
import java.util.List;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;

import dev.rubymod.entity.TitanBoulderEntity;
import dev.rubymod.entity.TitanEntity;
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
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Draws the Stone Titan from scaled blocks: stone legs and arms that swing as it walks, a mossy stone-brick body with
 * ruby crystals growing out of its chest and shoulders, a carved head with glowing eyes, and the glowing ruby core on
 * its back (its weak spot). It rears up and lifts a foot before a stomp, raises an arm over its head before it throws,
 * flashes red when hit, and topples when it falls.
 */
public class TitanRenderer extends EntityRenderer<TitanEntity, TitanRenderer.State> {
	private static final BlockDisplayContext CONTEXT = BlockDisplayContext.create();
	private static final int GLOW = 0xF000F0;

	private enum Group { LEFT_LEG, RIGHT_LEG, BODY, LEFT_ARM, RIGHT_ARM }

	/** One block of the body: block, size, offset of its corner from the feet (facing +z), its group, and whether it glows. */
	private record Part(BlockState block, float sx, float sy, float sz, float ox, float oy, float oz, Group group, boolean glow) {
		Part(BlockState block, float sx, float sy, float sz, float ox, float oy, float oz, Group group) {
			this(block, sx, sy, sz, ox, oy, oz, group, false);
		}
	}

	private static final float HIP = 4.6F;
	private static final float SHOULDER = 8.2F;

	private static final BlockState STONE = Blocks.STONE.defaultBlockState();
	private static final BlockState BRICK = Blocks.STONE_BRICKS.defaultBlockState();
	private static final BlockState MOSSY = Blocks.MOSSY_STONE_BRICKS.defaultBlockState();
	private static final BlockState CRACKED = Blocks.CRACKED_STONE_BRICKS.defaultBlockState();
	private static final BlockState DARK = Blocks.COBBLED_DEEPSLATE.defaultBlockState();
	private static final BlockState CARVED = Blocks.CHISELED_STONE_BRICKS.defaultBlockState();
	private static final BlockState RUBY = ModBlocks.RUBY_BLOCK.defaultBlockState();
	private static final BlockState EYE = Blocks.SHROOMLIGHT.defaultBlockState();

	private static final List<Part> BODY = List.of(
			// Legs and feet.
			new Part(STONE, 1.3F, 4.4F, 1.4F, -2.0F, 0.4F, -0.7F, Group.LEFT_LEG),
			new Part(DARK, 1.6F, 0.6F, 2.0F, -2.15F, 0.0F, -0.8F, Group.LEFT_LEG),
			new Part(STONE, 1.3F, 4.4F, 1.4F, 0.7F, 0.4F, -0.7F, Group.RIGHT_LEG),
			new Part(DARK, 1.6F, 0.6F, 2.0F, 0.55F, 0.0F, -0.8F, Group.RIGHT_LEG),
			// Hips, body, chest crystals, back core.
			new Part(DARK, 3.2F, 1.0F, 1.7F, -1.6F, 4.3F, -0.85F, Group.BODY),
			new Part(BRICK, 3.6F, 3.3F, 2.1F, -1.8F, 5.2F, -1.05F, Group.BODY),
			new Part(MOSSY, 1.4F, 1.2F, 0.1F, -1.5F, 5.5F, 1.04F, Group.BODY),
			new Part(CRACKED, 1.2F, 1.0F, 0.1F, 0.4F, 7.0F, -1.14F, Group.BODY),
			new Part(RUBY, 0.6F, 0.6F, 0.5F, 0.3F, 6.9F, 0.9F, Group.BODY, true),
			new Part(RUBY, 0.4F, 0.8F, 0.4F, -0.7F, 7.3F, 0.95F, Group.BODY, true),
			new Part(RUBY, 1.3F, 1.3F, 0.5F, -0.65F, 6.0F, -1.45F, Group.BODY, true),
			// Shoulders, with ruby growing out of them.
			new Part(BRICK, 1.2F, 1.2F, 1.4F, -3.0F, 7.6F, -0.7F, Group.BODY),
			new Part(BRICK, 1.2F, 1.2F, 1.4F, 1.8F, 7.6F, -0.7F, Group.BODY),
			new Part(RUBY, 0.5F, 0.9F, 0.5F, -2.7F, 8.8F, -0.3F, Group.BODY, true),
			new Part(RUBY, 0.4F, 0.6F, 0.4F, 2.2F, 8.8F, 0.0F, Group.BODY, true),
			// Head and eyes.
			new Part(CARVED, 1.7F, 1.6F, 1.7F, -0.85F, 8.5F, -0.85F, Group.BODY),
			new Part(EYE, 0.35F, 0.22F, 0.05F, -0.6F, 9.3F, 0.84F, Group.BODY, true),
			new Part(EYE, 0.35F, 0.22F, 0.05F, 0.25F, 9.3F, 0.84F, Group.BODY, true),
			// Arms and fists.
			new Part(STONE, 1.0F, 3.9F, 1.1F, -3.1F, 4.5F, -0.55F, Group.LEFT_ARM),
			new Part(DARK, 1.4F, 1.3F, 1.4F, -3.3F, 3.5F, -0.7F, Group.LEFT_ARM),
			new Part(STONE, 1.0F, 3.9F, 1.1F, 2.1F, 4.5F, -0.55F, Group.RIGHT_ARM),
			new Part(DARK, 1.4F, 1.3F, 1.4F, 1.9F, 3.5F, -0.7F, Group.RIGHT_ARM));

	private final BlockModelResolver blocks;

	public TitanRenderer(EntityRendererProvider.Context context) {
		super(context);
		this.shadowRadius = 2.2F;
		this.blocks = context.getBlockModelResolver();
	}

	public static final class State extends EntityRenderState {
		float yaw;
		float swing;
		int action;
		float windup;
		float fall;
		boolean hurt;
		final List<BlockModelRenderState> models = new ArrayList<>();
	}

	@Override
	public State createRenderState() {
		return new State();
	}

	@Override
	public void extractRenderState(TitanEntity entity, State state, float partialTicks) {
		super.extractRenderState(entity, state, partialTicks);
		state.yaw = Mth.rotLerp(partialTicks, entity.yBodyRotO, entity.yBodyRot);
		float pos = entity.walkAnimation.position(partialTicks);
		float speed = Math.min(1.0F, entity.walkAnimation.speed(partialTicks) * 1.5F);
		state.swing = (float) Math.sin(pos * 0.45) * 28 * speed;
		state.action = entity.action();
		state.windup = entity.windup();
		state.fall = entity.deathTime > 0 ? Math.min(90, (entity.deathTime + partialTicks) * 5) : 0;
		state.hurt = entity.hurtTime > 0 || entity.deathTime > 0;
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
		float leftLeg = state.swing;
		float rightLeg = -state.swing;
		float leftArm = -state.swing * 0.8F;
		float rightArm = state.swing * 0.8F;
		float lean = 0;
		if (state.action == 1) {
			// Rearing up to stomp: the right foot comes up, the arms go up, it leans back.
			rightLeg = -45 * state.windup;
			leftArm = -70 * state.windup;
			rightArm = -70 * state.windup;
			lean = -8 * state.windup;
		} else if (state.action == 2) {
			// The right arm swings up over its head with the boulder.
			rightArm = -165 * state.windup;
			lean = -4 * state.windup;
		}
		pose.pushPose();
		pose.rotateDegrees(Axis.YP, -state.yaw);
		if (state.fall > 0) {
			// It topples forward.
			pose.rotateDegrees(Axis.XP, state.fall);
		}
		for (int i = 0; i < BODY.size(); i++) {
			Part p = BODY.get(i);
			pose.pushPose();
			float angle = switch (p.group()) {
				case LEFT_LEG -> leftLeg;
				case RIGHT_LEG -> rightLeg;
				case LEFT_ARM -> leftArm;
				case RIGHT_ARM -> rightArm;
				case BODY -> 0;
			};
			float pivot = p.group() == Group.LEFT_LEG || p.group() == Group.RIGHT_LEG ? HIP : SHOULDER;
			if (p.group() != Group.LEFT_LEG && p.group() != Group.RIGHT_LEG && lean != 0) {
				pose.translate(0, HIP, 0);
				pose.rotateDegrees(Axis.XP, lean);
				pose.translate(0, -HIP, 0);
			}
			if (angle != 0) {
				pose.translate(0, pivot, 0);
				pose.rotateDegrees(Axis.XP, angle);
				pose.translate(0, -pivot, 0);
			}
			pose.translate(p.ox(), p.oy(), p.oz());
			pose.scale(p.sx(), p.sy(), p.sz());
			state.models.get(i).submit(pose, collector, p.glow() ? GLOW : state.lightCoords, overlay, state.outlineColor);
			pose.popPose();
		}
		if (state.action == 2) {
			// The boulder in its raised hand.
			pose.pushPose();
			pose.translate(0, SHOULDER, 0);
			pose.rotateDegrees(Axis.XP, rightArm);
			pose.translate(0, -SHOULDER, 0);
			pose.translate(1.85F, 2.6F, -0.75F);
			pose.scale(1.5F, 1.5F, 1.5F);
			state.models.get(1).submit(pose, collector, state.lightCoords, OverlayTexture.NO_OVERLAY, state.outlineColor);
			pose.popPose();
		}
		pose.popPose();
		super.submit(state, pose, collector, camera);
	}

	/** The Titan's boulder: a tumbling lump of rock. */
	public static class Boulder extends EntityRenderer<TitanBoulderEntity, Boulder.BState> {
		private final BlockModelResolver blocks;

		public Boulder(EntityRendererProvider.Context context) {
			super(context);
			this.shadowRadius = 0.6F;
			this.blocks = context.getBlockModelResolver();
		}

		public static final class BState extends EntityRenderState {
			float spin;
			final BlockModelRenderState rock = new BlockModelRenderState();
			final BlockModelRenderState lump = new BlockModelRenderState();
		}

		@Override
		public BState createRenderState() {
			return new BState();
		}

		@Override
		public void extractRenderState(TitanBoulderEntity entity, BState state, float partialTicks) {
			super.extractRenderState(entity, state, partialTicks);
			state.spin = (entity.tickCount + partialTicks) * 14;
			blocks.update(state.rock, Blocks.COBBLESTONE.defaultBlockState(), CONTEXT);
			blocks.update(state.lump, Blocks.MOSSY_COBBLESTONE.defaultBlockState(), CONTEXT);
		}

		@Override
		public void submit(BState state, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
			pose.pushPose();
			pose.translate(0, 0.5F, 0);
			pose.rotateDegrees(Axis.XP, state.spin);
			pose.rotateDegrees(Axis.ZP, state.spin * 0.6F);
			pose.pushPose();
			pose.translate(-0.6F, -0.6F, -0.6F);
			pose.scale(1.2F, 1.2F, 1.2F);
			state.rock.submit(pose, collector, state.lightCoords, OverlayTexture.NO_OVERLAY, state.outlineColor);
			pose.popPose();
			pose.translate(-0.35F, 0.3F, -0.5F);
			pose.scale(0.7F, 0.5F, 0.8F);
			state.lump.submit(pose, collector, state.lightCoords, OverlayTexture.NO_OVERLAY, state.outlineColor);
			pose.popPose();
			super.submit(state, pose, collector, camera);
		}
	}
}
