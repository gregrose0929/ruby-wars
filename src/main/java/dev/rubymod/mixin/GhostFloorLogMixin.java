package dev.rubymod.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.rubymod.RubyMod;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;

/**
 * Minecraft logs "standing on air - force-sending blocks below" when a player's game says they're standing on something
 * the server finds nothing solid under, but not where. This adds the world, the spot, the blocks under their feet and
 * anything solid they might be on (a vehicle, a boat), so the cause can be found from the log.
 */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class GhostFloorLogMixin {
	@Shadow
	public ServerPlayer player;
	@Shadow
	private int tickCount;
	@Shadow
	private int lastSupportedBlocksSend;

	@Inject(method = "forceSendPlayerSupportBlocks", at = @At("HEAD"))
	private void rubymod$sayWhere(CallbackInfo ci) {
		if (tickCount < lastSupportedBlocksSend + 200) {
			return; // Minecraft only re-sends (and logs) every 10 seconds
		}
		AABB box = player.getBoundingBox();
		BlockPos under = BlockPos.containing(player.getX(), box.minY - 0.01, player.getZ());
		StringBuilder below = new StringBuilder();
		for (int dy = 0; dy < 2; dy++) {
			BlockPos p = under.below(dy);
			below.append(dy == 0 ? "" : ", ").append(dy == 0 ? "under " : "then ")
					.append(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(player.level().getBlockState(p).getBlock()));
		}
		StringBuilder solid = new StringBuilder();
		for (Entity e : player.level().getEntities(player, box.expandTowards(0, -0.6, 0).inflate(0.3), e -> e.canBeCollidedWith(player))) {
			solid.append(solid.isEmpty() ? "" : ", ").append(net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).getPath());
		}
		var party = dev.rubymod.game.party.PartyGames.of(player);
		String game = party == null ? null : party.id;
		RubyMod.LOGGER.info("[ghost floor] {} in {} at {} {} {}{}: {}{}{}", player.getPlainTextName(), player.level().dimension().identifier(),
				String.format(java.util.Locale.ROOT, "%.1f", player.getX()), String.format(java.util.Locale.ROOT, "%.2f", player.getY()),
				String.format(java.util.Locale.ROOT, "%.1f", player.getZ()), game == null ? "" : " (" + game + ")", below,
				solid.isEmpty() ? "" : "; on/near " + solid, player.getVehicle() != null ? "; riding " + player.getVehicle().getType() : "");
	}
}
