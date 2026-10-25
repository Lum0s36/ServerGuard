package dev.lum0s.serverguard;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.fabricmc.loader.api.FabricLoader;

/** IPs of whitelisted players (ip -> last seen ms), persisted in `config/serverguard-trusted.json`. */
public final class TrustedIps {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final long DAY = 86_400_000L;
	private static final ConcurrentHashMap<String, Long> MAP = new ConcurrentHashMap<>();

	private TrustedIps() {
	}

	private static Path file() {
		return FabricLoader.getInstance().getConfigDir().resolve("serverguard-trusted.json");
	}

	public static void load() {
		try {
			if (Files.exists(file())) {
				Map<String, Long> m = GSON.fromJson(Files.readString(file()), new TypeToken<HashMap<String, Long>>() { }.getType());
				if (m != null) {
					MAP.putAll(m);
				}
			}
		} catch (IOException | RuntimeException e) {
			ServerGuard.LOGGER.warn("Trusted IP load failed", e);
		}
		prune();
	}

	public static boolean contains(String ip) {
		return MAP.containsKey(ip);
	}

	public static int size() {
		return MAP.size();
	}

	/** Mark IP as trusted; saves when new or older than one day. */
	public static void touch(String ip) {
		long now = System.currentTimeMillis();
		Long old = MAP.put(ip, now);
		if (old == null || now - old > DAY) {
			save();
		}
	}

	public static void prune() {
		long limit = System.currentTimeMillis() - GuardConfig.get().trustDays * DAY;
		if (MAP.values().removeIf(t -> t < limit)) {
			save();
		}
	}

	private static synchronized void save() {
		try {
			Files.writeString(file(), GSON.toJson(new HashMap<>(MAP)));
		} catch (IOException e) {
			ServerGuard.LOGGER.warn("Trusted IP save failed", e);
		}
	}
}
