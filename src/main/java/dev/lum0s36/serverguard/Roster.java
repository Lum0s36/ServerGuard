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
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.server.players.ServerOpListEntry;
import net.minecraft.server.players.UserWhiteListEntry;
import net.minecraft.stats.ServerStatsCounter;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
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
		/** First join seen by this mod, 0 = unknown (then the age of the player data file is used). */
		long firstSeen;
		/** Hidden from the list until the player joins again (cleaning up bots and long gone players). */
		boolean forgotten;
		/** Time of the last name unban, 0 = never. */
		long unbannedAt;
		/** An operator the anti-cheat only talks to, never kicks or bans (set by an admin, only matters with grimPunishOps). */
		boolean acProtected;
		/** Offences found by the anti-cheat (Punish) and the time of the last one. */
		int grimOffences;
		long grimLast;
		/** Addresses the player joined from, the newest last (admins see them: Ban IP and the banned-IP list). */
		List<String> ips;
	}

	/** One line of the player list. */
	/** unbannedAt is 0 unless the player was unbanned within the last three days. */
	public record Row(UUID id, String name, boolean online, int op, boolean admin, boolean whitelisted, long lastSeen, long unbannedAt) {
	}

	/** Play time in ticks and block counts of the statistics; -1 = no statistics. */
	public record Stat(long playTicks, long placed, long mined) {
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

	public static synchronized boolean acProtected(UUID id) {
		Known k = KNOWN.get(id);
		return k != null && k.acProtected;
	}

	public static synchronized void setAcProtected(NameAndId id, boolean on) {
		Known k = KNOWN.computeIfAbsent(id.id(), x -> new Known());
		if (k.name == null) {
			k.name = id.name();
		}
		k.acProtected = on;
		save();
	}

	/** Counts one anti-cheat offence of the player (starting again after {@code forgiveDays} without one) and returns the new count. */
	public static synchronized int grimOffence(NameAndId id, int forgiveDays) {
		Known k = KNOWN.computeIfAbsent(id.id(), x -> new Known());
		if (k.name == null) {
			k.name = id.name();
		}
		long now = System.currentTimeMillis();
		if (k.grimLast != 0 && now - k.grimLast > forgiveDays * 86_400_000L) {
			k.grimOffences = 0;
		}
		k.grimOffences++;
		k.grimLast = now;
		save();
		return k.grimOffences;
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
		// players known from before this was recorded stay "unknown": no file time says when they first joined
		if (k.firstSeen == 0 && k.lastSeen == 0) {
			k.firstSeen = System.currentTimeMillis();
		}
		k.lastSeen = System.currentTimeMillis();
		k.forgotten = false;
		if (p.connection != null) {
			addIp(k, Guard.ipOf(p.connection.getRemoteAddress()));
		}
		save();
	}

	/** Hide an offline player from the list until they join again. */
	public static synchronized void forget(UUID id) {
		Known k = KNOWN.computeIfAbsent(id, x -> new Known());
		k.forgotten = true;
		save();
	}

	/** Addresses the player joined from, newest last. */
	public static synchronized List<String> ips(UUID id) {
		Known k = KNOWN.get(id);
		return k == null || k.ips == null ? List.of() : new ArrayList<>(k.ips);
	}

	/** When this server first saw the player join; 0 = unknown (joined before the mod recorded it). */
	public static synchronized long firstSeen(UUID id) {
		Known k = KNOWN.get(id);
		return k == null ? 0 : k.firstSeen;
	}

	/** Statistics of the player (live for online players, the file for the others), or null. */
	public static Stat stats(MinecraftServer server, UUID id) {
		try {
			ServerPlayer online = server.getPlayerList().getPlayer(id);
			Path file = server.getWorldPath(LevelResource.PLAYER_STATS_DIR).resolve(id + ".json");
			ServerStatsCounter c = online != null ? server.getPlayerList().getPlayerStats(online)
				: Files.isRegularFile(file) ? new ServerStatsCounter(server, file) : null;
			if (c == null) {
				return null;
			}
			long placed = 0;
			for (Item item : BuiltInRegistries.ITEM) {
				if (item instanceof BlockItem) {
					placed += c.getValue(Stats.ITEM_USED, item);
				}
			}
			long mined = 0;
			for (var block : BuiltInRegistries.BLOCK) {
				mined += c.getValue(Stats.BLOCK_MINED, block);
			}
			return new Stat(c.getValue(Stats.CUSTOM, Stats.PLAY_TIME), placed, mined);
		} catch (RuntimeException e) {
			DebugLog.error("Statistics of " + id + " not readable", e);
			return null;
		}
	}

	public static List<Row> rows(MinecraftServer server, ServerPlayer viewer) {
		return rows(server, viewer, false);
	}

	/** Rebuild the list (server thread). Admins show as operator level 4 unless the viewer is an admin (null = everything). Banned players only with withBanned. */
	public static synchronized List<Row> rows(MinecraftServer server, ServerPlayer viewer, boolean withBanned) {
		Map<UUID, String> names = new HashMap<>();
		Map<UUID, Long> seen = new HashMap<>();
		Map<UUID, Boolean> whitelisted = new HashMap<>();
		Map<UUID, Long> unbanned = new HashMap<>();
		Map<UUID, Integer> ops = new HashMap<>();
		Map<UUID, Boolean> forgotten = new HashMap<>();

		KNOWN.forEach((id, k) -> {
			if (k.name != null) {
				names.put(id, k.name);
			}
			seen.put(id, k.lastSeen);
			if (k.forgotten) {
				forgotten.put(id, true);
			}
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
			if (!withBanned && server.getPlayerList().getBans().isBanned(new NameAndId(id, e.getValue()))) {
				continue; // banned players are only in the ban list
			}
			ServerPlayer online = server.getPlayerList().getPlayer(id);
			if (online == null && forgotten.containsKey(id)) {
				continue;
			}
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
