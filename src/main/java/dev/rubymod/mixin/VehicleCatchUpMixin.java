package dev.rubymod.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;

/**
 * Minecraft throws back any vehicle move that lands more than 10 blocks from where the server last had it ("moved too
 * quickly!") and snaps the vehicle back. After a short hiccup in the connection a whole second or two of a tank's or
 * plane's driving arrives at once, every move is past that line, and the driver is yanked back to where they were. For
 * Ruby Wars' own vehicles the line is 64 blocks instead, so a hiccup just catches up.
 */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class VehicleCatchUpMixin {
	private static final double CATCH_UP = 64.0 * 64.0;

	@Shadow
	public ServerPlayer player;

	@ModifyConstant(method = "handleMoveVehicle", constant = @Constant(doubleValue = 100.0))
	private double rubymod$letOurVehiclesCatchUp(double limit) {
		Entity vehicle = player.getRootVehicle();
		if (vehicle instanceof dev.rubymod.entity.VehicleEntity || vehicle instanceof dev.rubymod.entity.AircraftEntity) {
			return CATCH_UP;
		}
		return limit;
	}
}
