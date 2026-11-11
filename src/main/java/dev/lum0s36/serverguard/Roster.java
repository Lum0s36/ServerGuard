package dev.lum0s36.serverguard;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.server.players.ServerOpListEntry;
import net.minecraft.server.players.UserWhiteListEntry;
import net.minecraft.world.level.storage.LevelResource;

/**
 * Every player the server knows: online now, joined once (this file and the world's player data),
 * whitelisted or operator. Sorted online first, then offline by last seen.
 */
public final class Roster {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Map<UUID, Known> KNOWN = new HashMap<>();

	private Roster() {
	}

	/** Stored per player. */
	private static final class Known {
		String name;
		long lastSeen;
		/** Time of the last name unban, 0 = never. */
		long unbannedAt;
		/** Addresses the player joined from, the newest last (admins see them: Ban IP and the banned-IP list). */
		List<String> ips;
	}

	/** One line of the player list. */
	/** unbannedAt is 0 unless the player was unbanned within the last three days. */
	public record Row(UUID id, String name, boolean online, int op, boolean admin, boolean whitelisted, long lastSeen, long unbannedAt) {
	}

	private static final long RECENT_MS = 3L * 24 * 3600 * 1000;


	private static Path file() {
		return FabricLoader.getInstance().getConfigDir().resolve("serverguard-players.json");
	}

	public static synchronized void load() {
		try (Reader r = Files.exists(file()) ? Files.newBufferedReader(file()) : null) {
			if (r != null) {
				Map<UUID, Known> m = GSON.fromJson(r, new TypeToken<Map<UUID, Known>>() { }.getType());
				if (m != null) {
					KNOWN.putAll(m);
				}
			}
		} catch (IOException | RuntimeException e) {
			DebugLog.error("Player roster load failed", e);
		}
	}

	private static void save() {
		try {
			Files.writeString(file(), GSON.toJson(KNOWN));
		} catch (IOException | RuntimeException e) {
			DebugLog.error("Player roster save failed", e);
		}
	}

	/** A name ban was lifted (menu, /pardon, any other way): remember it, the list marks the player for three days. */
	public static synchronized void unbanned(NameAndId id) {
		Known k = KNOWN.computeIfAbsent(id.id(), x -> new Known());
		if (k.name == null) {
			k.name = id.name();
		}
		k.unbannedAt = System.currentTimeMillis();
		save();
	}

	private static void addIp(Known k, String ip) {
		if (ip == null) {
			return;
		}
		if (k.ips == null) {
			k.ips = new ArrayList<>();
		}
		k.ips.remove(ip);
		k.ips.add(ip);
		while (k.ips.size() > 8) {
			k.ips.remove(0);
		}
	}

	/** An address a player was seen on (join, or imported data). */
	public static synchronized void rememberIp(UUID id, String name, String ip) {
		Known k = KNOWN.computeIfAbsent(id, x -> new Known());
		if (k.name == null) {
			k.name = name;
		}
		addIp(k, ip);
		save();
	}

	/** Newest address of the player, or null. */
	public static synchronized String lastIp(UUID id) {
		Known k = KNOWN.get(id);
		return k == null || k.ips == null || k.ips.isEmpty() ? null : k.ips.get(k.ips.size() - 1);
	}

	/** Players that joined from this address: presumed to belong together. */
	public static synchronized List<String> namesForIp(String ip) {
		List<String> names = new ArrayList<>();
		for (Known k : KNOWN.values()) {
			if (k.name != null && k.ips != null && k.ips.contains(ip)) {
				names.add(k.name);
			}
		}
		names.sort(String.CASE_INSENSITIVE_ORDER);
		return names;
	}

	/** Join or leave: remember name, time and address. */
	public static synchronized void seen(ServerPlayer p) {
		Known k = KNOWN.computeIfAbsent(p.getUUID(), id -> new Known());
		k.name = p.getGameProfile().name();
		k.lastSeen = System.currentTimeMillis();
		if (p.connection != null) {
			addIp(k, Guard.ipOf(p.connection.getRemoteAddress()));
		}
		save();
	}

	/** Rebuild the list (server thread). Admins show as operator level 4 unless the viewer is an admin (null = everything). */
	public static synchronized List<Row> rows(MinecraftServer server, ServerPlayer viewer) {
		Map<UUID, String> names = new HashMap<>();
		Map<UUID, Long> seen = new HashMap<>();
		Map<UUID, Boolean> whitelisted = new HashMap<>();
		Map<UUID, Long> unbanned = new HashMap<>();
		Map<UUID, Integer> ops = new HashMap<>();

		KNOWN.forEach((id, k) -> {
			if (k.name != null) {
				names.put(id, k.name);
			}
			seen.put(id, k.lastSeen);
			if (k.unbannedAt > 0 && System.currentTimeMillis() - k.unbannedAt <= RECENT_MS) {
				unbanned.put(id, k.unbannedAt);
			}
		});
		for (UserWhiteListEntry e : server.getPlayerList().getWhiteList().getEntries()) {
			NameAndId u = e.getUser();
			if (u != null) {
				names.putIfAbsent(u.id(), u.name());
				whitelisted.put(u.id(), true);
			}
		}
		for (ServerOpListEntry e : server.getPlayerList().getOps().getEntries()) {
			NameAndId u = e.getUser();
			if (u != null) {
				names.putIfAbsent(u.id(), u.name());
				ops.put(u.id(), e.permissions().level().id());
			}
		}
		Path data = server.getWorldPath(LevelResource.PLAYER_DATA_DIR);
		if (Files.isDirectory(data)) {
			try (Stream<Path> files = Files.list(data)) {
				files.filter(f -> f.getFileName().toString().endsWith(".dat")).forEach(f -> {
					String n = f.getFileName().toString();
					try {
						UUID id = UUID.fromString(n.substring(0, n.length() - 4));
						names.putIfAbsent(id, server.services().nameToIdCache().get(id).map(NameAndId::name).orElse(n.substring(0, 8)));
						seen.merge(id, Files.getLastModifiedTime(f).toMillis(), Math::max);
					} catch (IllegalArgumentException | IOException e) {
						// not a player file
					}
				});
			} catch (IOException e) {
				DebugLog.error("Player data folder not readable", e);
			}
		}
		List<Row> rows = new ArrayList<>();
		for (ServerPlayer p : server.getPlayerList().getPlayers()) {
			names.put(p.getUUID(), p.getGameProfile().name());
		}
		for (Map.Entry<UUID, String> e : names.entrySet()) {
			UUID id = e.getKey();
			if (server.getPlayerList().getBans().isBanned(new NameAndId(id, e.getValue()))) {
				continue; // banned players are only in the ban list
			}
			ServerPlayer online = server.getPlayerList().getPlayer(id);
			boolean wl = whitelisted.containsKey(id);
			int op = online != null ? Access.opLevel(online) : ops.getOrDefault(id, 0);
			boolean admin = Admins.isAdmin(id, e.getValue());
			rows.add(new Row(id, e.getValue(), online != null, admin ? 5 : op, admin, wl,
				online != null ? System.currentTimeMillis() : seen.getOrDefault(id, 0L), unbanned.getOrDefault(id, 0L)));
		}
		if (viewer != null && !Admins.isAdmin(viewer)) {
			// an operator sees an admin as an ordinary operator of level 4
			rows.replaceAll(r -> r.admin() ? new Row(r.id(), r.name(), r.online(), 4, false, r.whitelisted(), r.lastSeen(), r.unbannedAt()) : r);
		}
		rows.sort(Comparator.comparing(Row::online).reversed()
			.thenComparing(Comparator.comparingLong(Row::lastSeen).reversed())
			.thenComparing(r -> r.name().toLowerCase(Locale.ROOT)));
		return rows;
	}
}
