package dev.rubymod.client.map;

import org.joml.Vector3fc;

import dev.rubymod.client.ClientState;
import dev.rubymod.net.MorePayloads;

import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;

import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * Markers in the world: waypoints, your grave, pings, supply drops and Hearts as
 * diamonds with a name and distance (pinned to the screen edge when off to the
 * side), and squadmates' names with health bars, visible through walls.
 */
public class Markers implements HudElement {
	@Override
	public void extractRenderState(GuiGraphicsExtractor g, DeltaTracker delta) {
		Minecraft mc = Minecraft.getInstance();
		MorePayloads.MapSync map = ClientState.map;
		if (mc.player == null || map == null || !ClientState.inRubyWarsWorld() || dev.rubymod.client.GameHud.menuOpen()) {
			return;
		}
		Camera camera = mc.gameRenderer.mainCamera();
		Font font = mc.font;
		int w = g.guiWidth();
		int h = g.guiHeight();
		Vec3 eye = camera.position();
		long now = System.currentTimeMillis();
		for (MorePayloads.Marker m : map.markers()) {
			Vec3 at = new Vec3(m.x() + 0.5, m.y() + 1.2, m.z() + 0.5);
			double dist = at.distanceTo(eye);
			if (m.kind() == 4 && dist < 24 || m.kind() == 1 && dist < 3) {
				continue; // standing at it
			}
			int color = color(m.kind());
			if (m.kind() == 2 && (now / 250) % 2 == 0) {
				color = 0xFFFFE070;
			}
			float[] s = project(camera, at, w, h);
			boolean edge = s == null || s[0] < 8 || s[0] > w - 8 || s[1] < 8 || s[1] > h - 8;
			if (s == null) {
				s = behind(camera, at, w, h);
			}
			int x = Mth.clamp(Math.round(s[0]), 10, w - 10);
			int y = Mth.clamp(Math.round(s[1]), 18, h - 30);
			var icon = icon(m.kind());
			boolean meteor = m.kind() == 10;
			if (meteor) {
				meteor(g, x, y);
			} else if (icon.isEmpty()) {
				diamond(g, x, y, color);
			} else {
				g.item(icon, x - 8, y - 8);
			}
			if (!edge || m.kind() == 2 || meteor || !icon.isEmpty()) {
				String label = m.name() + "  " + Math.round(dist) + "m";
				int tw = font.width(label);
				if (dev.rubymod.client.HowToCard.overlaps(x - tw / 2 - 4, y - 19, x + tw / 2 + 4, y - 6)) {
					continue; // not over the how-to card's words
				}
				g.fill(x - tw / 2 - 4, y - 19, x + tw / 2 + 4, y - 6, 0x90000000);
				g.centeredText(font, label, x, y - 16, color);
			}
		}
		for (MorePayloads.Mate mate : map.mates()) {
			Vec3 at = new Vec3(mate.x(), mate.y() + 2.3, mate.z());
			float[] s = project(camera, at, w, h);
			if (s == null) {
				continue;
			}
			int x = Math.round(s[0]);
			int y = Math.round(s[1]);
			String label = mate.name() + "  " + Math.round(at.distanceTo(eye)) + "m";
			int tw = font.width(label);
			if (dev.rubymod.client.HowToCard.overlaps(x - tw / 2 - 4, y - 14, x + tw / 2 + 4, y + 2)) {
				continue;
			}
			g.fill(x - tw / 2 - 4, y - 14, x + tw / 2 + 4, y + 2, 0x90000000);
			g.centeredText(font, label, x, y - 11, 0xFF7CF59A);
			int bar = Math.max(1, Math.round((tw + 4) * Mth.clamp(mate.health(), 0, 1)));
			g.fill(x - tw / 2 - 2, y - 1, x - tw / 2 - 2 + bar, y + 1, mate.health() > 0.5F ? 0xFF5BE37D : mate.health() > 0.25F ? 0xFFFFB040 : 0xFFFF4040);
		}
	}

	public static int color(byte kind) {
		return switch (kind) {
			case 1 -> 0xFFFFD040;    // grave
			case 2 -> 0xFFFFFFFF;    // ping
			case 3 -> 0xFF40E0FF;    // supply drop
			case 4 -> 0xFFFF3D6E;    // your Heart
			case 5 -> 0xFF5BE37D;    // squad Heart
			case 7 -> 0xFFFF2A2A;    // spotted enemy
			case 8 -> 0xFF5FC8E8;    // world event: Supply Cache
			case 9 -> 0xFFE05AF0;    // world event: Ruby Shrine
			case 10 -> 0xFFFF5050;   // world event: Ruby Meteor
			case 11 -> 0xFFFF7A30;   // your Rangefinder target
			case 12 -> 0xFFE0A040;   // world event: Stone Titan
			default -> 0xFF6FB6FF;   // waypoint
		};
	}

	/** World events are drawn as what they are (a chest, a crystal, ruby ore); everything else as a dot. */
	/**
	 * The Ruby Meteor's marker: a little falling rock (a red head, an orange and yellow tail up to the right), about
	 * half the size of an item picture, centred on ({@code x}, {@code y}).
	 */
	public static void meteor(GuiGraphicsExtractor g, int x, int y) {
		// The tail, fading as it goes.
		g.fill(x + 5, y - 6, x + 6, y - 5, 0x80FFE080);
		g.fill(x + 4, y - 5, x + 5, y - 4, 0xC0FFD040);
		g.fill(x + 3, y - 4, x + 4, y - 3, 0xE0FFB030);
		g.fill(x + 2, y - 3, x + 4, y - 2, 0xFFFF8C2A);
		g.fill(x + 1, y - 2, x + 3, y - 1, 0xFFFF7020);
		// The rock: a dark edge, ruby red, a bright glint.
		g.fill(x - 3, y - 2, x + 2, y + 3, 0xFF2A0A10);
		g.fill(x - 2, y - 1, x + 1, y + 2, 0xFFE0303A);
		g.fill(x - 2, y - 1, x - 1, y, 0xFFFF9A9A);
	}

	public static net.minecraft.world.item.ItemStack icon(byte kind) {
		return switch (kind) {
			case 3 -> new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.BARREL);
			case 8 -> new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.CHEST);
			case 9 -> new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.AMETHYST_CLUSTER);
			case 11 -> new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.TARGET);
			case 12 -> new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.CHISELED_STONE_BRICKS);
			case 10 -> net.minecraft.world.item.ItemStack.EMPTY; // drawn small by meteor() instead
			default -> net.minecraft.world.item.ItemStack.EMPTY;
		};
	}

	public static String compass(float yaw) {
		String[] names = {"S", "SW", "W", "NW", "N", "NE", "E", "SE"};
		return names[Math.floorMod(Math.round(yaw / 45.0F), 8)];
	}

	private static void diamond(GuiGraphicsExtractor g, int x, int y, int color) {
		for (int i = 0; i <= 4; i++) {
			g.fill(x - i, y - 5 + i, x + i + 1, y - 4 + i, 0xFF101010);
			g.fill(x - i, y + 5 - i, x + i + 1, y + 6 - i, 0xFF101010);
		}
		for (int i = 0; i <= 3; i++) {
			g.fill(x - i, y - 3 + i, x + i + 1, y - 2 + i, color);
			g.fill(x - i, y + 3 - i, x + i + 1, y + 4 - i, color);
		}
	}

	/** Screen position of a world point, or null if it's behind you. */
	public static float[] project(Camera camera, Vec3 world, int w, int h) {
		Vec3 rel = world.subtract(camera.position());
		Vector3fc f = camera.forwardVector();
		Vector3fc u = camera.upVector();
		Vector3fc l = camera.leftVector();
		double z = rel.x * f.x() + rel.y * f.y() + rel.z * f.z();
		if (z < 0.1) {
			return null;
		}
		double x = rel.x * l.x() + rel.y * l.y() + rel.z * l.z();
		double y = rel.x * u.x() + rel.y * u.y() + rel.z * u.z();
		double scale = (h / 2.0) / Math.tan(Math.toRadians(camera.getFov() / 2.0));
		return new float[] {(float) (w / 2.0 - x / z * scale), (float) (h / 2.0 - y / z * scale)};
	}

	/** For points behind you: the screen edge in their direction. */
	private static float[] behind(Camera camera, Vec3 world, int w, int h) {
		Vec3 rel = world.subtract(camera.position());
		Vector3fc l = camera.leftVector();
		double x = rel.x * l.x() + rel.y * l.y() + rel.z * l.z();
		return new float[] {x > 0 ? 0 : w, h * 0.5F};
	}
}
