package dev.rubymod.client;

import java.nio.file.Files;
import java.nio.file.Path;

import dev.rubymod.RubyMod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.ServerList;

/**
 * "Ruby Wars (home)" in the multiplayer list: the family server straight over the home network, next to the usual entry
 * (which goes out to the internet and back in, and drops or stutters more). Added once; if someone deletes it, it stays gone.
 */
final class HomeServer {
	static final String NAME = "Ruby Wars (home)";
	static final String ADDRESS = "192.168.0.115";

	private HomeServer() {
	}

	static void addOnce(Minecraft mc) {
		try {
			Path done = mc.gameDirectory.toPath().resolve("config").resolve("rubywars-home-server.txt");
			if (Files.exists(done)) {
				return;
			}
			ServerList list = new ServerList(mc);
			list.load();
			if (list.get(ADDRESS) == null) {
				list.add(new ServerData(NAME, ADDRESS, ServerData.Type.OTHER), false);
				// Just under the usual Ruby Wars entry (or at the top if there's none).
				int at = 0;
				for (int i = 0; i < list.size() - 1; i++) {
					if (list.get(i).name.startsWith("Ruby Wars")) {
						at = i + 1;
						break;
					}
				}
				for (int i = list.size() - 1; i > at; i--) {
					list.swap(i, i - 1);
				}
				list.save();
			}
			Files.createDirectories(done.getParent());
			Files.writeString(done, "Added \"" + NAME + "\" (" + ADDRESS + ") to the multiplayer list. Delete this file to have it added again.\n");
		} catch (Exception e) {
			RubyMod.LOGGER.warn("Couldn't add the home server to the multiplayer list", e);
		}
	}
}
