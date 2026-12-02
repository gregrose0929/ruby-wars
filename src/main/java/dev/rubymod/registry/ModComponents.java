package dev.rubymod.registry;

import java.util.List;

import com.mojang.serialization.Codec;

import dev.rubymod.RubyMod;

import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.codec.ByteBufCodecs;

public class ModComponents {
	/** Rounds left in a gun's magazine. */
	public static final DataComponentType<Integer> AMMO = Registry.register(
			BuiltInRegistries.DATA_COMPONENT_TYPE,
			RubyMod.id("ammo"),
			DataComponentType.<Integer>builder().persistent(Codec.INT).networkSynchronized(ByteBufCodecs.VAR_INT).build());

	/** Attachments fitted to a gun (names of {@link dev.rubymod.gun.Attachment} values). */
	public static final DataComponentType<List<String>> ATTACHMENTS = Registry.register(
			BuiltInRegistries.DATA_COMPONENT_TYPE,
			RubyMod.id("attachments"),
			DataComponentType.<List<String>>builder().persistent(Codec.STRING.listOf())
					.networkSynchronized(ByteBufCodecs.STRING_UTF8.apply(ByteBufCodecs.list())).build());

	/** A fused weapon's traits (names of {@link dev.rubymod.gun.Trait} values), and "LEGEND:<name>" for a named legendary. */
	public static final DataComponentType<List<String>> TRAITS = Registry.register(
			BuiltInRegistries.DATA_COMPONENT_TYPE,
			RubyMod.id("traits"),
			DataComponentType.<List<String>>builder().persistent(Codec.STRING.listOf())
					.networkSynchronized(ByteBufCodecs.STRING_UTF8.apply(ByteBufCodecs.list())).build());

	/** A Ruby Rift charm (one use; the name of a RiftCharms.Charm). */
	public static final DataComponentType<String> CHARM = Registry.register(
			BuiltInRegistries.DATA_COMPONENT_TYPE,
			RubyMod.id("rift_charm"),
			DataComponentType.<String>builder().persistent(Codec.STRING).networkSynchronized(ByteBufCodecs.STRING_UTF8).build());

	/** A machine's upgrade tier, kept on the item when it's picked up. */
	public static final DataComponentType<Integer> MACHINE_TIER = Registry.register(
			BuiltInRegistries.DATA_COMPONENT_TYPE,
			RubyMod.id("machine_tier"),
			DataComponentType.<Integer>builder().persistent(Codec.INT).networkSynchronized(ByteBufCodecs.VAR_INT).build());

	/** A copied structure on a Blueprint. */
	public static final DataComponentType<dev.rubymod.industry.Blueprints.Data> BLUEPRINT = Registry.register(
			BuiltInRegistries.DATA_COMPONENT_TYPE,
			RubyMod.id("blueprint"),
			DataComponentType.<dev.rubymod.industry.Blueprints.Data>builder().persistent(dev.rubymod.industry.Blueprints.Data.CODEC)
					.networkSynchronized(dev.rubymod.industry.Blueprints.Data.STREAM_CODEC).build());

	/** First corner picked with a Blueprint or the Architect's Wand. */
	/** Where a Blueprint was copied (its lowest corner), so a Constructor can repair it in place. */
	public static final DataComponentType<net.minecraft.core.BlockPos> BLUEPRINT_AT = Registry.register(
			BuiltInRegistries.DATA_COMPONENT_TYPE,
			RubyMod.id("blueprint_at"),
			DataComponentType.<net.minecraft.core.BlockPos>builder().persistent(net.minecraft.core.BlockPos.CODEC)
					.networkSynchronized(net.minecraft.core.BlockPos.STREAM_CODEC).build());

	public static final DataComponentType<net.minecraft.core.BlockPos> CORNER = Registry.register(
			BuiltInRegistries.DATA_COMPONENT_TYPE,
			RubyMod.id("corner"),
			DataComponentType.<net.minecraft.core.BlockPos>builder().persistent(net.minecraft.core.BlockPos.CODEC)
					.networkSynchronized(net.minecraft.core.BlockPos.STREAM_CODEC).build());

	/** Architect's Wand shape (index into ArchitectWandItem.Mode). */
	public static final DataComponentType<Integer> WAND_MODE = Registry.register(
			BuiltInRegistries.DATA_COMPONENT_TYPE,
			RubyMod.id("wand_mode"),
			DataComponentType.<Integer>builder().persistent(Codec.INT).networkSynchronized(ByteBufCodecs.VAR_INT).build());

	/** What a Remote Control's buttons work (see RemoteControlItem.Link). */
	public static final DataComponentType<List<String>> REMOTE_LINKS = Registry.register(
			BuiltInRegistries.DATA_COMPONENT_TYPE,
			RubyMod.id("remote_links"),
			DataComponentType.<List<String>>builder().persistent(Codec.STRING.listOf())
					.networkSynchronized(ByteBufCodecs.STRING_UTF8.apply(ByteBufCodecs.list())).build());

	/** The Remote Control button it's on (0 to 3). */
	public static final DataComponentType<Integer> REMOTE_BUTTON = Registry.register(
			BuiltInRegistries.DATA_COMPONENT_TYPE,
			RubyMod.id("remote_button"),
			DataComponentType.<Integer>builder().persistent(Codec.INT).networkSynchronized(ByteBufCodecs.VAR_INT).build());

	public static void initialize() {
	}
}
