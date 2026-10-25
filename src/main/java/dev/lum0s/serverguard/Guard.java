package dev.lum0s.serverguard;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Date;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.server.players.IpBanList;
import net.minecraft.server.players.IpBanListEntry;

/** Core logic: flood throttle (netty threads) and IP bans (server thread). */
public final class Guard {
	private static final ConcurrentHashMap<String, IpState> STATES = new ConcurrentHashMap<>();
	private static final AtomicLong DROPPED = new AtomicLong();
	private static final AtomicLong BANNED = new AtomicLong();
	private static final AtomicLong BLOCKED_IPS = new AtomicLong();

	private static final Pattern BOT_NAME = Pattern.compile("^[A-Za-z]{3,}_?\\d{3,}$|^[A-Za-z0-9_]{14,}$|^\\d+[A-Za-z_]*$");

	private static final Set<String> TEST_BANS = ConcurrentHashMap.newKeySet();
	private static volatile long testUntil;

	private static final Object GLOBAL = new Object();
	private static long globalSecond;
	private static int globalCount;
	private static volatile long lockdownUntil;

	private Guard() {
	}

	/** Per-IP counters. */
	private static final class IpState {
		long windowStart;
		int logins;
		int pings;
		int strikes;
		long blockedUntil;
		long lastSeen;
	}

	/** Address to IP string, null if not an inet address. */
	public static String ipOf(SocketAddress a) {
		if (a instanceof InetSocketAddress s && s.getAddress() != null) {
			return s.getAddress().getHostAddress();
		}
		return null;
	}

	/** Loopback, LAN and configured IPs are never throttled or banned. */
	public static boolean isExempt(String ip) {
		try {
			InetAddress a = InetAddress.getByName(ip);
			if (GuardConfig.get().exemptLocal && !testMode() && (a.isLoopbackAddress() || a.isSiteLocalAddress() || a.isLinkLocalAddress() || a.isAnyLocalAddress())) {
				return true;
			}
		} catch (Exception e) {
			return true;
		}
		return GuardConfig.get().exemptIps.contains(ip);
	}

	/** Netty thread: true = drop this connection silently. */
	public static boolean dropHandshake(MinecraftServer server, SocketAddress addr, boolean statusPing) {
		String ip = ipOf(addr);
		if (ip == null || isExempt(ip)) {
			return false;
		}
		try {
			if (server.getPlayerList().getIpBans().isBanned(ip)) {
				DROPPED.incrementAndGet();
				return true;
			}
		} catch (RuntimeException e) {
			// concurrent list access, vanilla decides later
		}
		GuardConfig c = GuardConfig.get();
		if (!c.floodProtection || TrustedIps.contains(ip)) {
			return false;
		}
		long now = System.currentTimeMillis();
		if (lockdownActive(now, c)) {
			DROPPED.incrementAndGet();
			return true;
		}
		if (STATES.size() >= c.maxTrackedIps && !STATES.containsKey(ip)) {
			DROPPED.incrementAndGet();
			return true;
		}
		IpState s = STATES.computeIfAbsent(ip, k -> new IpState());
		boolean escalate = false;
		boolean drop = false;
		synchronized (s) {
			s.lastSeen = now;
			if (now < s.blockedUntil) {
				drop = true;
			} else {
				if (now - s.windowStart > c.windowSeconds * 1000L) {
					s.windowStart = now;
					s.logins = 0;
					s.pings = 0;
				}
				if (statusPing) {
					s.pings++;
				} else {
					s.logins++;
				}
				if (s.logins > c.maxLoginsPerWindow || s.pings > c.maxPingsPerWindow) {
					s.strikes++;
					s.blockedUntil = now + c.tempBlockMinutes * 60_000L * (1L << Math.min(s.strikes - 1, 10));
					s.logins = 0;
					s.pings = 0;
					drop = true;
					escalate = c.strikesBeforeBan > 0 && s.strikes >= c.strikesBeforeBan;
					BLOCKED_IPS.incrementAndGet();
					ServerGuard.LOGGER.warn("Flood from {} (strike {}), blocked {} min", ip, s.strikes,
						(s.blockedUntil - now) / 60_000L);
				}
			}
		}
		if (drop) {
			DROPPED.incrementAndGet();
			if (escalate) {
				ban(server, ip, "ServerGuard: repeated connection flood");
			}
		}
		return drop;
	}

	/** Global rate of untrusted connections; true while lockdown is active. */
	private static boolean lockdownActive(long now, GuardConfig c) {
		if (now < lockdownUntil) {
			return true;
		}
		synchronized (GLOBAL) {
			long sec = now / 1000L;
			if (sec != globalSecond) {
				globalSecond = sec;
				globalCount = 0;
			}
			if (++globalCount > c.lockdownPerSecond) {
				lockdownUntil = now + c.lockdownSeconds * 1000L;
				ServerGuard.LOGGER.warn("Connection flood: lockdown for {} s, only trusted IPs get in", c.lockdownSeconds);
				return true;
			}
		}
		return false;
	}

	/** Server thread: login attempt of a name that is not whitelisted. */
	public static void onUnlisted(MinecraftServer server, SocketAddress addr, String name) {
		GuardConfig c = GuardConfig.get();
		String ip = ipOf(addr);
		if (!c.banUnlisted || ip == null || isExempt(ip)) {
			return;
		}
		if (c.protectTrustedIps && TrustedIps.contains(ip)) {
			alert(server, "Login attempt of " + name + " from trusted IP " + ip + ": not whitelisted, no ban");
			return;
		}
		String why = "not whitelisted (" + name + ")" + (BOT_NAME.matcher(name).matches() ? ", likely bot" : "");
		alert(server, "Login attempt of " + name + " from " + ip + (BOT_NAME.matcher(name).matches() ? " (likely bot)" : "")
			+ " -> banned: not whitelisted");
		ban(server, ip, "ServerGuard: " + why);
	}

	/** Log (any thread) and tell online ops in-game. */
	public static void alert(MinecraftServer server, String msg) {
		ServerGuard.LOGGER.warn(msg);
		MinecraftServer s = server != null ? server : ServerGuard.server();
		if (s == null) {
			return;
		}
		s.execute(() -> {
			Component text = Component.literal("[ServerGuard] " + msg).withStyle(ChatFormatting.GOLD);
			for (var p : s.getPlayerList().getPlayers()) {
				if (s.getPlayerList().isOp(new NameAndId(p.getGameProfile()))) {
					p.sendSystemMessage(text);
				}
			}
		});
	}

	/** Server thread: login attempt of a whitelisted name. */
	public static void onListed(SocketAddress addr) {
		String ip = ipOf(addr);
		if (ip != null && !isExempt(ip)) {
			TrustedIps.touch(ip);
		}
	}

	/** Add IP to the vanilla ban list (any thread). */
	public static void ban(MinecraftServer server, String ip, String reason) {
		server.execute(() -> {
			IpBanList list = server.getPlayerList().getIpBans();
			if (list.isBanned(ip)) {
				return;
			}
			int h = GuardConfig.get().banHours;
			Date now = new Date();
			Date expires = h > 0 ? new Date(now.getTime() + h * 3_600_000L) : null;
			list.add(new IpBanListEntry(ip, now, "ServerGuard", expires, reason));
			try {
				list.save();
			} catch (Exception e) {
				ServerGuard.LOGGER.warn("Ban list save failed", e);
			}
			BANNED.incrementAndGet();
			ServerGuard.LOGGER.warn("Banned IP {}: {}", ip, reason);
		});
	}

	/** Trigger file of the test script: exists = test mode on. */
	public static Path testFlag() {
		return FabricLoader.getInstance().getConfigDir().resolve("serverguard-test.flag");
	}

	/** True while test mode makes loopback/LAN subject to the guard. */
	public static boolean testMode() {
		return System.currentTimeMillis() < testUntil;
	}

	/** Runtime only, never saved: local IPs are guarded for up to 15 min; off pardons the IPs banned meanwhile. */
	public static void setTestMode(MinecraftServer server, boolean on) {
		if (on) {
			testUntil = System.currentTimeMillis() + 15 * 60_000L;
			alert(server, "Test mode ON (15 min max): local IPs are guarded");
			return;
		}
		testUntil = 0;
		try {
			Files.deleteIfExists(testFlag());
		} catch (IOException e) {
			ServerGuard.LOGGER.warn("Test flag delete failed", e);
		}
		IpBanList list = server.getPlayerList().getIpBans();
		for (String ip : TEST_BANS) {
			list.remove(ip);
		}
		try {
			list.save();
		} catch (Exception e) {
			ServerGuard.LOGGER.warn("Ban list save failed", e);
		}
		alert(server, "Test mode OFF: " + TEST_BANS.size() + " test ban(s) pardoned, blocks cleared");
		TEST_BANS.clear();
		STATES.clear();
		lockdownUntil = 0;
	}

	/** Server thread, occasional: drop idle entries. */
	public static void cleanup() {
		MinecraftServer srv = ServerGuard.server();
		if (srv != null && testUntil != 0 && !testMode()) {
			setTestMode(srv, false);
		}
		long now = System.currentTimeMillis();
		STATES.values().removeIf(s -> {
			synchronized (s) {
				return now > s.blockedUntil && now - s.lastSeen > 600_000L;
			}
		});
		TrustedIps.prune();
	}

	public static String status() {
		long left = Math.max(0, (lockdownUntil - System.currentTimeMillis()) / 1000L);
		return "tracked IPs: " + STATES.size() + ", trusted IPs: " + TrustedIps.size()
			+ ", dropped connections: " + DROPPED.get() + ", flood blocks: " + BLOCKED_IPS.get()
			+ ", IP bans since start: " + BANNED.get() + ", lockdown: " + (left > 0 ? left + " s left" : "off") + ", test mode: " + (testMode() ? "ON" : "off");
	}

	/** Clear temp blocks and lockdown. */
	public static void reset() {
		STATES.clear();
		lockdownUntil = 0;
	}
}
