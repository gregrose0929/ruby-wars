package dev.rubymod.game;

import dev.rubymod.registry.ModItems;

import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Item;

/**
 * Ruby Armor's own protection, on top of what its armor points stop: every piece worn blocks another tenth of each hit
 * (a full set, two fifths), so someone in a full set lasts about twice as long as in diamond. Fire gets through it
 * (Fire Bombs and the flamethrower are the way to beat it), and so does anything armor never stops (falling, drowning).
 */
public final class RubyArmor {
	/** How much of each hit one piece blocks. */
	public static final float PER_PIECE = 0.10F;

	private RubyArmor() {
	}

	/** How many pieces of Ruby Armor this one has on. */
	public static int pieces(LivingEntity e) {
		int n = 0;
		n += is(e, EquipmentSlot.HEAD, ModItems.RUBY_HELMET);
		n += is(e, EquipmentSlot.CHEST, ModItems.RUBY_CHESTPLATE);
		n += is(e, EquipmentSlot.LEGS, ModItems.RUBY_LEGGINGS);
		n += is(e, EquipmentSlot.FEET, ModItems.RUBY_BOOTS);
		return n;
	}

	private static int is(LivingEntity e, EquipmentSlot slot, Item item) {
		return e.getItemBySlot(slot).is(item) ? 1 : 0;
	}

	/** The damage left after armor, with Ruby Armor's own share taken off. */
	public static float afterArmor(LivingEntity e, DamageSource source, float damage) {
		if (damage <= 0 || source.is(DamageTypeTags.BYPASSES_ARMOR) || source.is(DamageTypeTags.IS_FIRE)) {
			return damage;
		}
		int n = pieces(e);
		return n == 0 ? damage : damage * (1.0F - PER_PIECE * n);
	}
}
