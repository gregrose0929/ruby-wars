package dev.rubymod.game;

import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.lang.management.MemoryUsage;

import dev.rubymod.RubyMod;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

/**
 * A line in the server log every 5 minutes while someone's on: how much memory the server is using, how much is still
 * in use right after Java last cleaned up (the number that climbs if something is holding on to memory), and the loaded
 * chunks and entities in each world. For spotting a server running short of memory before it lags or crashes.
 */
public final class MemoryReport {
	private static final int EVERY = 20 * 60 * 5;

	private MemoryReport() {
	}

	public static void tick(MinecraftServer server) {
		if (server.getTickCount() % EVERY != 0 || server.getPlayerList().getPlayerCount() == 0) {
			return;
		}
		Runtime rt = Runtime.getRuntime();
		long mb = 1024 * 1024;
		long used = (rt.totalMemory() - rt.freeMemory()) / mb;
		long max = rt.maxMemory() / mb;
		// The old generation right after its last collection: what's really being kept.
		long kept = -1;
		for (MemoryPoolMXBean pool : ManagementFactory.getMemoryPoolMXBeans()) {
			MemoryUsage after = pool.getCollectionUsage();
			if (pool.getType() == MemoryType.HEAP && after != null && pool.getName().contains("Old")) {
				kept = after.getUsed() / mb;
			}
		}
		StringBuilder worlds = new StringBuilder();
		for (ServerLevel level : server.getAllLevels()) {
			int chunks = level.getChunkSource().getLoadedChunksCount();
			int entities = 0;
			for (var e : level.getAllEntities()) {
				entities++;
			}
			if (chunks > 0 || entities > 0) {
				worlds.append("  ").append(level.dimension().identifier().getPath()).append(": ").append(chunks).append(" chunks, ")
						.append(entities).append(" entities");
			}
		}
		RubyMod.LOGGER.info("[memory] {} / {} MB in use, {} MB kept after cleanup, {} players.{}", used, max, kept,
				server.getPlayerList().getPlayerCount(), worlds);
	}
}
