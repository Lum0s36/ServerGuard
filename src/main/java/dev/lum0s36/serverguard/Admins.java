package dev.lum0s36.serverguard;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * The ServerGuard ADMIN role (operator level 5): everything the server console may do. It is not an
 * operator and cannot be granted in game: the list is `config/serverguard-admins.json`, edited by
 * whoever has file access to the server. Entries are UUIDs; names only count while the server runs
 * in online mode. The role is hidden from operators of level 1-4 everywhere.
 */
public final class Admins {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static volatile Set<UUID> uuids = Set.of();
	private static volatile Set<String> names = Set.of();
	/** The entries as written in the file (UUIDs and names). */
	private static volatile List<String> raw = List.of();

	private Admins() {
	}

	/** File layout. */
	private static final class FileData {
		/** UUIDs (recommended) or player names. */
		List<String> admins = new ArrayList<>();
	}

	private static Path file() {
		return FabricLoader.getInstance().getConfigDir().resolve("serverguard-admins.json");
	}

	public static void load() {
		Path f = file();
		try {
			FileData d = new FileData();
			if (Files.exists(f)) {
				FileData read = GSON.fromJson(Files.readString(f), FileData.class);
				if (read != null && read.admins != null) {
					d = read;
				}
			} else {
				Files.writeString(f, GSON.toJson(d));
			}
			apply(d.admins);
		} catch (IOException | RuntimeException e) {
			DebugLog.error("Admin list load failed, nobody is admin", e);
			uuids = Set.of();
			names = Set.of();
			raw = List.of();
		}
	}

	private static void apply(List<String> entries) {
		List<String> clean = new ArrayList<>();
		Set<UUID> ids = new HashSet<>();
		Set<String> ns = new HashSet<>();
		for (String s : entries) {
			if (s == null || s.isBlank()) {
				continue;
			}
			clean.add(s.trim());
			try {
				ids.add(UUID.fromString(s.trim()));
			} catch (IllegalArgumentException e) {
				ns.add(s.trim().toLowerCase(Locale.ROOT));
			}
		}
		raw = clean;
		uuids = ids;
		names = ns;
	}

	private static void save(List<String> entries) throws IOException {
		FileData d = new FileData();
		d.admins = new ArrayList<>(entries);
		Files.writeString(file(), GSON.toJson(d));
	}

	/** Make the player an admin (written to the file). False if already one. */
	public static synchronized boolean add(UUID id) {
		if (uuids.contains(id)) {
			return false;
		}
		List<String> next = new ArrayList<>(raw);
		next.add(id.toString());
		return store(next);
	}

	/** Take the admin role away: the UUID entry and a name entry of the same player. */
	public static synchronized boolean remove(UUID id, String name) {
		List<String> next = new ArrayList<>(raw);
		boolean changed = next.removeIf(s -> s.equalsIgnoreCase(id.toString()) || name != null && s.equalsIgnoreCase(name));
		return changed && store(next);
	}

	private static boolean store(List<String> next) {
		try {
			save(next);
			apply(next);
			return true;
		} catch (IOException | RuntimeException e) {
			DebugLog.error("Admin list save failed", e);
			return false;
		}
	}

	/** The entries as written in the file. */
	public static List<String> entries() {
		return raw;
	}

	/** Any thread. */
	public static boolean isAdmin(UUID id, String name) {
		if (uuids.contains(id)) {
			return true;
		}
		Set<String> n = names;
		if (n.isEmpty() || name == null) {
			return false;
		}
		MinecraftServer s = ServerGuard.server();
		return s != null && s.usesAuthentication() && n.contains(name.toLowerCase(Locale.ROOT));
	}

	public static boolean isAdmin(ServerPlayer p) {
		return isAdmin(p.getUUID(), p.getGameProfile().name());
	}

	/** UUID entries only (permission checks that have no name at hand). */
	public static boolean isAdminUuid(UUID id) {
		return uuids.contains(id);
	}

	public static int size() {
		return uuids.size() + names.size();
	}
}
