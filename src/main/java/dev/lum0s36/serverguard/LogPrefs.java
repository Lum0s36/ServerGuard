package dev.lum0s36.serverguard;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.loader.api.FabricLoader;

/** Admins who switched the log in their chat off (`config/serverguard-logoff.json`). The console always logs. */
public final class LogPrefs {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Set<UUID> OFF = new HashSet<>();
	/** Audit buffer position when an admin switched off (lost on restart: then everything kept is replayed). */
	private static final java.util.Map<UUID, Long> SINCE = new java.util.HashMap<>();

	private LogPrefs() {
	}

	/** File layout. */
	private static final class FileData {
		List<String> off = new ArrayList<>();
	}

	private static Path file() {
		return FabricLoader.getInstance().getConfigDir().resolve("serverguard-logoff.json");
	}

	public static synchronized void load() {
		OFF.clear();
		Path f = file();
		if (!Files.exists(f)) {
			return;
		}
		try {
			FileData d = GSON.fromJson(Files.readString(f), FileData.class);
			if (d != null && d.off != null) {
				for (String s : d.off) {
					try {
						OFF.add(UUID.fromString(s));
					} catch (IllegalArgumentException ignored) {
					}
				}
			}
		} catch (IOException | RuntimeException e) {
			DebugLog.error("Log preferences load failed, all admins get the log", e);
		}
	}

	/** Any thread. */
	public static synchronized boolean off(UUID id) {
		return OFF.contains(id);
	}

	/** Switches the chat log of the admin; switching on shows what was missed meanwhile. */
	public static synchronized void set(net.minecraft.server.level.ServerPlayer p, boolean on) {
		UUID id = p.getUUID();
		if (on ? !OFF.remove(id) : !OFF.add(id)) {
			return;
		}
		if (on) {
			Audit.replay(p, SINCE.getOrDefault(id, 0L));
			SINCE.remove(id);
		} else {
			SINCE.put(id, Audit.mark());
		}
		FileData d = new FileData();
		OFF.forEach(u -> d.off.add(u.toString()));
		try {
			Files.writeString(file(), GSON.toJson(d));
		} catch (IOException e) {
			DebugLog.error("Log preferences save failed", e);
		}
	}
}
