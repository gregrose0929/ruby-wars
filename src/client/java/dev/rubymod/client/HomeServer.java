package dev.rubymod.client;

import dev.rubymod.RubyMod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.ServerList;

/**
 * One pack added a "Ruby Wars (home)" entry to everyone's multiplayer list; the family wants just the one Ruby Wars entry,
 * so it's taken back out (only that entry, by its name and address; nothing else in the list is touched).
 */
final class HomeServer {
	private static final String NAME = "Ruby Wars (home)";
	private static final String ADDRESS = "192.168.0.115";

	private HomeServer() {
	}

	static void removeIfThere(Minecraft mc) {
		try {
			ServerList list = new ServerList(mc);
			list.load();
			ServerData home = list.get(ADDRESS);
			if (home != null && NAME.equals(home.name)) {
				list.remove(home);
				list.save();
			}
		} catch (Exception e) {
			RubyMod.LOGGER.warn("Couldn't tidy the multiplayer list", e);
		}
	}
}
