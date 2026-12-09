package dev.lum0s36.serverguard;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.UserBanList;
import net.minecraft.server.players.UserBanListEntry;

/**
 * What ServerGuard does with Grim flags, by the mode an admin chose: LOG only logs, WARN tells the player
 * in chat, BAN climbs a ladder (warn, kick, bans of growing length). Every flag adds the weight of its check
 * to a score that counts for a sliding window; when it reaches {@code grimActionScore} the score is spent
 * and the player's next ladder step is taken. A heavy score skips steps. Operators and admins are never
 * touched. No Grim types here, so the class also loads without Grim.
 */
public final class Punish {
	public enum Mode {
		LOG, WARN, BAN
	}

	private static final int MAX_EVENTS = 500;
	/** "perm" is five years, like in the menu. */
	private static final long PERM_HOURS = 43800L;
	private static final Map<UUID, State> STATES = new HashMap<>();

	private Punish() {
	}

	private static final class State {
		/** {time, weight} per flag, oldest first. */
		final ArrayDeque<double[]> events = new ArrayDeque<>();
		long lastAction;
	}

	public static Mode mode() {
		String m = GuardConfig.get().grimMode;
		try {
			return Mode.valueOf(m.toUpperCase(Locale.ROOT));
		} catch (RuntimeException e) {
			return Mode.LOG;
		}
	}

	/** Weight of one flag of this check, by its lower-case name; unknown checks get the default. */
	public static double weight(String check) {
		GuardConfig c = GuardConfig.get();
		Double w = c.grimWeights.get(check.toLowerCase(Locale.ROOT));
		return w != null ? w : c.grimDefaultWeight;
	}

	/** Any thread (Grim's netty threads): adds a flag to the score; a due action runs on the server thread. */
	public static void flag(UUID id, String check) {
		GuardConfig c = GuardConfig.get();
		if (mode() == Mode.LOG) {
			return;
		}
		MinecraftServer server = ServerGuard.server();
		if (server == null) {
			return;
		}
		long now = System.currentTimeMillis();
		double score;
		boolean act;
		synchronized (STATES) {
			State s = STATES.computeIfAbsent(id, k -> new State());
			s.events.addLast(new double[] {now, weight(check)});
			while (s.events.size() > MAX_EVENTS || !s.events.isEmpty() && now - s.events.peekFirst()[0] > c.grimWindowSeconds * 1000L) {
				s.events.removeFirst();
			}
			score = s.events.stream().mapToDouble(e -> e[1]).sum();
			act = score >= c.grimActionScore && now - s.lastAction >= c.grimActionCooldownSeconds * 1000L;
			if (act) {
				s.lastAction = now;
				s.events.clear();
			}
		}
		if (act) {
			server.execute(() -> DebugLog.guard("grim action", () -> act(server, id, check, score)));
		}
	}

	/** Index into the ladder for the n-th offence (1-based); a heavy score skips steps. */
	public static int step(int offence, double score, GuardConfig c) {
		int skip = (score >= c.grimSevereScore ? 1 : 0) + (score >= 2 * c.grimSevereScore ? 1 : 0);
		return Math.clamp(offence - 1 + skip, 0, c.grimLadder.size() - 1);
	}

	/** Hours of a ladder entry such as "1d", "2w", "1m", "perm"; -1 for "warn" and "kick" (and anything unreadable). */
	public static long hours(String entry) {
		String e = entry.toLowerCase(Locale.ROOT).strip();
		if (e.equals("perm")) {
			return PERM_HOURS;
		}
		if (e.length() < 2) {
			return -1;
		}
		try {
			long n = Long.parseLong(e.substring(0, e.length() - 1));
			long unit = switch (e.charAt(e.length() - 1)) {
				case 'h' -> 1;
				case 'd' -> 24;
				case 'w' -> 168;
				case 'm' -> 720;
				default -> -1;
			};
			return unit < 0 || n < 1 ? -1 : Math.min(n * unit, PERM_HOURS);
		} catch (NumberFormatException ex) {
			return -1;
		}
	}

	/** Ladder text "warn, kick, 1d, 1w, perm" to a list; null if empty, too long or an entry is unknown. */
	public static List<String> parseLadder(String text) {
		List<String> out = new ArrayList<>();
		for (String e : text.toLowerCase(Locale.ROOT).split("[,\\s]+")) {
			if (e.isEmpty()) {
				continue;
			}
			if (!e.equals("warn") && !e.equals("kick") && hours(e) < 0) {
				return null;
			}
			out.add(e);
		}
		return out.isEmpty() || out.size() > 12 ? null : out;
	}

	/** Weights text "reach=2, timer=1.5" to a map; null if an entry is malformed or outside 0..1000. Empty text = no weights. */
	public static Map<String, Double> parseWeights(String text) {
		Map<String, Double> out = new LinkedHashMap<>();
		for (String part : text.split(",")) {
			if (part.isBlank()) {
				continue;
			}
			String[] kv = part.split("=", 2);
			String name = kv[0].strip().toLowerCase(Locale.ROOT);
			if (kv.length != 2 || !name.matches("[a-z0-9_.-]{1,64}") || out.size() >= 200) {
				return null;
			}
			try {
				double w = Double.parseDouble(kv[1].strip());
				if (!(w >= 0 && w <= 1000)) {
					return null;
				}
				out.put(name, w);
			} catch (NumberFormatException e) {
				return null;
			}
		}
		return out;
	}

	public static String formatWeights(Map<String, Double> weights) {
		StringBuilder sb = new StringBuilder();
		weights.forEach((k, v) -> sb.append(sb.isEmpty() ? "" : ", ").append(k).append('=').append(number(v)));
		return sb.toString();
	}

	/** 2.0 as "2", 0.5 as "0.5". */
	public static String number(double v) {
		return v == Math.rint(v) && Math.abs(v) < 1e9 ? String.valueOf((long) v) : String.valueOf(v);
	}

	/** Server thread. */
	private static void act(MinecraftServer server, UUID id, String check, double score) {
		ServerPlayer p = server.getPlayerList().getPlayer(id);
		GuardConfig c = GuardConfig.get();
		if (p == null || Admins.isAdmin(p)) {
			return;
		}
		boolean op = Access.opLevel(p) > 0;
		if (op && !c.grimPunishOps) {
			return;
		}
		String entry = "warn";
		int offence = 0;
		if (mode() == Mode.BAN) {
			offence = Roster.grimOffence(p.nameAndId(), c.grimForgiveDays);
			entry = c.grimLadder.get(step(offence, score, c));
		}
		String what = String.format(Locale.ROOT, "score %.1f, last check %s, offence %d, step %s", score, Audit.clean(check), offence, Audit.clean(entry));
		long hours = hours(entry);
		if (op && Roster.acProtected(id)) {
			// a protected operator only hears what would have happened
			String did = hours > 0 ? Lang.get(p, "grim.act.ban", entry) : Lang.get(p, entry.equalsIgnoreCase("kick") ? "grim.act.kick" : "grim.act.warn");
			Audit.publish(false, "GRIM PROTECTED " + Audit.who(p) + " would have been " + (hours > 0 ? "banned for " + entry : entry.equalsIgnoreCase("kick") ? "kicked" : "warned") + ", " + what);
			p.sendSystemMessage(Lang.c(p, "grim.protected", did).withStyle(ChatFormatting.RED));
			return;
		}
		UserBanList bans = server.getPlayerList().getBans();
		if (hours > 0 && !bans.isBanned(p.nameAndId())) {
			String reason = String.format(Locale.ROOT, Lang.en("grim.ban_reason"), check);
			bans.add(new UserBanListEntry(p.nameAndId(), new Date(), "ServerGuard", new Date(System.currentTimeMillis() + hours * 3_600_000L), reason));
			try {
				bans.save();
			} catch (java.io.IOException | RuntimeException e) {
				DebugLog.error("Ban list save failed", e);
			}
			Audit.publish(true, "GRIM BANNED " + Audit.who(p) + " for " + entry + ", " + what);
			p.connection.disconnect(Component.translatable("multiplayer.disconnect.banned.reason", Lang.get(p, "grim.ban_reason", check)));
		} else if (entry.equalsIgnoreCase("kick")) {
			Audit.publish(true, "GRIM KICKED " + Audit.who(p) + ", " + what);
			p.connection.disconnect(Lang.c(p, "grim.kick"));
		} else {
			Audit.publish(false, "GRIM WARNED " + Audit.who(p) + ", " + what);
			p.sendSystemMessage(Lang.c(p, "grim.warn").withStyle(ChatFormatting.RED));
		}
	}

	/** Player left or the server stops: the score is forgotten (the offence count is kept in the roster). */
	public static void forget(UUID id) {
		synchronized (STATES) {
			STATES.remove(id);
		}
	}
}
