package dev.rubymod.client;

import java.util.ArrayList;
import java.util.List;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;

import dev.rubymod.entity.WarMachineEntity;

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
import net.minecraft.world.level.block.state.BlockState;

/** Draws a War Machine: each of its blocks, where it sits round the Helm, turned with the machine (flashing red when hit). */
public class WarMachineRenderer extends EntityRenderer<WarMachineEntity, WarMachineRenderer.State> {
	private static final BlockDisplayContext CONTEXT = BlockDisplayContext.create();
	private final BlockModelResolver blocks;

	public WarMachineRenderer(EntityRendererProvider.Context context) {
		super(context);
		this.shadowRadius = 1.5F;
		this.blocks = context.getBlockModelResolver();
	}

	public static final class State extends EntityRenderState {
		float yaw;
		boolean hurt;
		final List<int[]> places = new ArrayList<>();
		final List<BlockModelRenderState> models = new ArrayList<>();
	}

	@Override
	public State createRenderState() {
		return new State();
	}

	@Override
	public void extractRenderState(WarMachineEntity entity, State state, float partialTicks) {
		super.extractRenderState(entity, state, partialTicks);
		state.yaw = Mth.rotLerp(partialTicks, entity.yRotO, entity.getYRot());
		state.hurt = entity.hurtTime > 0;
		List<int[]> places = entity.blockPlaces();
		List<BlockState> states = entity.blockStates();
		state.places.clear();
		while (state.models.size() < states.size()) {
			state.models.add(new BlockModelRenderState());
		}
		for (int i = 0; i < states.size(); i++) {
			state.places.add(places.get(i));
			blocks.update(state.models.get(i), states.get(i), CONTEXT);
		}
	}

	@Override
	public void submit(State state, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
		pose.pushPose();
		pose.rotateDegrees(Axis.YP, -state.yaw);
		int overlay = state.hurt ? OverlayTexture.pack(OverlayTexture.u(0.0F), OverlayTexture.v(true)) : OverlayTexture.NO_OVERLAY;
		for (int i = 0; i < state.places.size(); i++) {
			int[] p = state.places.get(i);
			pose.pushPose();
			pose.translate(p[0] - 0.5F, p[1], p[2] - 0.5F);
			state.models.get(i).submit(pose, collector, state.lightCoords, overlay, state.outlineColor);
			pose.popPose();
		}
		pose.popPose();
		super.submit(state, pose, collector, camera);
	}
}
