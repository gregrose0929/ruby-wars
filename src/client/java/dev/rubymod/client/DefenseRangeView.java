package dev.rubymod.client;

import java.util.List;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;

import dev.rubymod.game.DefenseCoverage;
import dev.rubymod.net.MorePayloads;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.world.phys.Vec3;

/**
 * The range view: your base's defenses and how far each reaches, drawn on your screen only. Press O to switch it on
 * or off (or hold a defense in your base: it shows while you hold it). The Shield Generator: a see-through pink
 * bubble with a grid. Air defense (SAM, Flak, Interceptor, Point Defense): a blue wire dome. Turrets and Tesla Coils:
 * a red ring round them. Sensors (Radar, Seismic Sensor, Alarm): a yellow ring. The server sends what to draw.
 */
public final class DefenseRangeView {
	private DefenseRangeView() {
	}

	/** The O key's setting (the server also shows them while you hold a defense in your base). */
	private static boolean on;
	private static List<MorePayloads.DefenseRange> ranges = List.of();

	public static boolean on() {
		return on;
	}

	/** How many ranges are showing (for the tests). */
	public static int count() {
		return ranges.size();
	}

	public static void register() {
		ClientPlayNetworking.registerGlobalReceiver(MorePayloads.DefenseRanges.TYPE, (payload, context) -> ranges = payload.ranges());
		net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
			on = false;
			ranges = List.of();
		});
	}

	public static void toggle() {
		on = !on;
		if (!on) {
			ranges = List.of(); // gone straight away (they come back from the server if you're holding a defense)
		}
		ClientPlayNetworking.send(new MorePayloads.RangeView(on));
	}

	public static void render(LevelRenderContext context) {
		Minecraft mc = Minecraft.getInstance();
		List<MorePayloads.DefenseRange> list = ranges;
		if (mc.player == null || list.isEmpty()) {
			return;
		}
		Vec3 cam = mc.gameRenderer.mainCamera().position();
		var pose = context.poseStack();
		for (MorePayloads.DefenseRange r : list) {
			pose.pushPose();
			pose.translate(r.x() - cam.x, r.y() - cam.y, r.z() - cam.z);
			float range = r.range();
			int rgb = r.color() & 0xFFFFFF;
			if (rgb == DefenseCoverage.SHIELD) {
				// The bubble: a faint skin, then a grid over it.
				context.submitNodeCollector().submitCustomGeometry(pose, RenderTypes.debugQuads(), (p, vc) -> skin(vc, p, range, 0x26 << 24 | rgb));
				context.submitNodeCollector().submitCustomGeometry(pose, RenderTypes.linesTranslucentNoDepthWrite(),
						(p, vc) -> grid(vc, p, range, 12, 18, 0xB0 << 24 | rgb));
			} else if (rgb == DefenseCoverage.AIR) {
				context.submitNodeCollector().submitCustomGeometry(pose, RenderTypes.linesTranslucentNoDepthWrite(),
						(p, vc) -> grid(vc, p, range, 6, 12, 0x90 << 24 | rgb));
			} else {
				// A ring round it: a low see-through fence from the floor it stands on.
				context.submitNodeCollector().submitCustomGeometry(pose, RenderTypes.debugQuads(), (p, vc) -> fence(vc, p, range, 0x30 << 24 | rgb));
				context.submitNodeCollector().submitCustomGeometry(pose, RenderTypes.linesTranslucentNoDepthWrite(), (p, vc) -> {
					ring(vc, p, range, -0.45F, 0xD0 << 24 | rgb);
					ring(vc, p, range, 2.05F, 0xD0 << 24 | rgb);
				});
			}
			pose.popPose();
		}
	}

	private static int segments(float range) {
		return (int) Math.max(32, Math.min(160, range * 1.5F));
	}

	/** The see-through skin of a ball this big round the centre. */
	private static void skin(VertexConsumer vc, PoseStack.Pose p, float range, int color) {
		int lon = segments(range) / 2;
		int lat = Math.max(12, lon / 2);
		for (int i = 0; i < lat; i++) {
			double a0 = -Math.PI / 2 + Math.PI * i / lat;
			double a1 = -Math.PI / 2 + Math.PI * (i + 1) / lat;
			for (int j = 0; j < lon; j++) {
				double b0 = Math.PI * 2 * j / lon;
				double b1 = Math.PI * 2 * (j + 1) / lon;
				point(vc, p, range, a0, b0, color);
				point(vc, p, range, a0, b1, color);
				point(vc, p, range, a1, b1, color);
				point(vc, p, range, a1, b0, color);
			}
		}
	}

	private static void point(VertexConsumer vc, PoseStack.Pose p, float range, double lat, double lon, int color) {
		vc.addVertex(p, (float) (Math.cos(lat) * Math.cos(lon) * range), (float) (Math.sin(lat) * range), (float) (Math.cos(lat) * Math.sin(lon) * range))
				.setColor(color);
	}

	/** Lines round a ball: rings of latitude (this many from bottom to top) and lines of longitude (this many round). */
	private static void grid(VertexConsumer vc, PoseStack.Pose p, float range, int rings, int meridians, int color) {
		int n = segments(range);
		for (int i = 1; i < rings; i++) {
			double lat = -Math.PI / 2 + Math.PI * i / rings;
			float y = (float) (Math.sin(lat) * range);
			float rr = (float) (Math.cos(lat) * range);
			for (int j = 0; j < n; j++) {
				double b0 = Math.PI * 2 * j / n;
				double b1 = Math.PI * 2 * (j + 1) / n;
				line(vc, p, (float) Math.cos(b0) * rr, y, (float) Math.sin(b0) * rr, (float) Math.cos(b1) * rr, y, (float) Math.sin(b1) * rr, color);
			}
		}
		int half = n / 2;
		for (int m = 0; m < meridians; m++) {
			double lon = Math.PI * 2 * m / meridians;
			for (int i = 0; i < half; i++) {
				double a0 = -Math.PI / 2 + Math.PI * i / half;
				double a1 = -Math.PI / 2 + Math.PI * (i + 1) / half;
				line(vc, p, (float) (Math.cos(a0) * Math.cos(lon) * range), (float) (Math.sin(a0) * range), (float) (Math.cos(a0) * Math.sin(lon) * range),
						(float) (Math.cos(a1) * Math.cos(lon) * range), (float) (Math.sin(a1) * range), (float) (Math.cos(a1) * Math.sin(lon) * range), color);
			}
		}
	}

	/** A flat ring this far out, at this height above the centre. */
	private static void ring(VertexConsumer vc, PoseStack.Pose p, float range, float y, int color) {
		int n = segments(range);
		for (int j = 0; j < n; j++) {
			double b0 = Math.PI * 2 * j / n;
			double b1 = Math.PI * 2 * (j + 1) / n;
			line(vc, p, (float) Math.cos(b0) * range, y, (float) Math.sin(b0) * range, (float) Math.cos(b1) * range, y, (float) Math.sin(b1) * range, color);
		}
	}

	/** A see-through fence round the centre, from its floor two and a half blocks up. */
	private static void fence(VertexConsumer vc, PoseStack.Pose p, float range, int color) {
		int n = segments(range);
		for (int j = 0; j < n; j++) {
			double b0 = Math.PI * 2 * j / n;
			double b1 = Math.PI * 2 * (j + 1) / n;
			float x0 = (float) Math.cos(b0) * range;
			float z0 = (float) Math.sin(b0) * range;
			float x1 = (float) Math.cos(b1) * range;
			float z1 = (float) Math.sin(b1) * range;
			vc.addVertex(p, x0, -0.45F, z0).setColor(color);
			vc.addVertex(p, x1, -0.45F, z1).setColor(color);
			vc.addVertex(p, x1, 2.05F, z1).setColor(color);
			vc.addVertex(p, x0, 2.05F, z0).setColor(color);
		}
	}

	private static void line(VertexConsumer vc, PoseStack.Pose p, float x0, float y0, float z0, float x1, float y1, float z1, int color) {
		float dx = x1 - x0;
		float dy = y1 - y0;
		float dz = z1 - z0;
		float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
		if (len < 1.0E-4F) {
			return;
		}
		dx /= len;
		dy /= len;
		dz /= len;
		vc.addVertex(p, x0, y0, z0).setColor(color).setNormal(p, dx, dy, dz).setLineWidth(2.0F);
		vc.addVertex(p, x1, y1, z1).setColor(color).setNormal(p, dx, dy, dz).setLineWidth(2.0F);
	}
}
