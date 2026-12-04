package dev.rubymod.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import dev.rubymod.game.RubyArmor;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;

/** Ruby Armor blocks a share of each hit on top of its armor points (see {@link RubyArmor}). */
@Mixin(LivingEntity.class)
public abstract class RubyArmorMixin {
	@Inject(method = "getDamageAfterArmorAbsorb", at = @At("RETURN"), cancellable = true)
	private void rubymod$rubyArmor(DamageSource source, float damage, CallbackInfoReturnable<Float> cir) {
		cir.setReturnValue(RubyArmor.afterArmor((LivingEntity) (Object) this, source, cir.getReturnValueF()));
	}
}
