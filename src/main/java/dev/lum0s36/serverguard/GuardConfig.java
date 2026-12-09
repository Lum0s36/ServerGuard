package dev.lum0s36.serverguard;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.fabricmc.loader.api.FabricLoader;

/** Config `config/serverguard.json`, loaded once at startup. */
public final class GuardConfig {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static GuardConfig instance = new GuardConfig();

	/** IP-ban every login attempt of a non-whitelisted name. */
	public boolean banUnlisted = true;
	/** Ban length in hours, 0 = permanent. */
	public int banHours = 0;
	/** Never auto-ban IPs that logged in as whitelisted player. */
	public boolean protectTrustedIps = true;
	/** Days until a trusted IP is forgotten. */
	public int trustDays = 90;
	/** Loopback and LAN addresses are never throttled or banned. Turn off only to test from the same network. */
	public boolean exemptLocal = true;
	/** Extra IPs that are never throttled or auto-banned. */
	public List<String> exemptIps = new ArrayList<>();

	/** Console-only audit log of all player commands and anomalies. Never sent to players. */
	public boolean auditLog = true;

	/** Write flags of Grim Anticheat (if installed) to the audit log. */
	public boolean grimLink = true;

	/** What Grim flags lead to: LOG (audit line only), WARN (also a chat warning to the player), BAN (the ladder {@link #grimLadder}). Admin setting. */
	public String grimMode = "LOG";
	/** Test mode: operators are punished like players (admins never are); an admin can protect single operators in their details. */
	public boolean grimPunishOps = false;
	/** Seconds a Grim flag counts towards the score of a player. */
	public int grimWindowSeconds = 600;
	/** Score that triggers the next step of the ladder; it is spent then. */
	public double grimActionScore = 20;
	/** Score that skips one ladder step (twice this score: two steps). */
	public double grimSevereScore = 60;
	/** Seconds between two steps for the same player. */
	public int grimActionCooldownSeconds = 60;
	/** Days without an offence until the offence count of a player starts again. */
	public int grimForgiveDays = 60;
	/** Steps in mode BAN: "warn", "kick", or a ban length "<n>h|d|w|m" or "perm" (5 years). Offence n takes entry n, the last one repeats. */
	public List<String> grimLadder = new ArrayList<>(List.of("warn", "kick", "1d", "1w", "1m", "perm"));
	/** Score of one flag of a check that is not in {@link #grimWeights}. */
	public double grimDefaultWeight = 1.0;
	/** Score of one flag by lower-case check name: movement checks are noisy (lag), combat and exploit checks are not. */
	public Map<String, Double> grimWeights = defaultWeights();

	/** Give damageable and enchanted single items an id and log clones of it as DUPE. */
	public boolean dupeCheck = true;

	/** Verbose debug lines in serverguard.log (server root, file only). Errors are always written there. */
	public boolean debugLog = false;

	/** Flood protection on/off. */
	public boolean floodProtection = true;
	/** Rate window per IP in seconds. */
	public int windowSeconds = 10;
	/** Max handshakes (login) per IP and window. */
	public int maxLoginsPerWindow = 6;
	/** Max handshakes (server list ping) per IP and window. */
	public int maxPingsPerWindow = 20;
	/** First temp block in minutes, doubles per strike. */
	public int tempBlockMinutes = 10;
	/** Strikes (temp blocks) until the IP gets a real ban-ip. 0 = never. */
	public int strikesBeforeBan = 3;
	/** Global new connections per second from unknown IPs that trigger lockdown. */
	public int lockdownPerSecond = 40;
	/** Lockdown length in seconds; only trusted/exempt IPs get in. */
	public int lockdownSeconds = 60;
	/** Max tracked IPs (memory cap). */
	public int maxTrackedIps = 50000;

	private static Map<String, Double> defaultWeights() {
		Map<String, Double> m = new LinkedHashMap<>();
		m.put("simulation", 0.5);
		m.put("velocity", 0.5);
		m.put("reach", 2.0);
		m.put("hitboxes", 2.0);
		m.put("timer", 2.0);
		m.put("phase", 3.0);
		m.put("exploit", 3.0);
		return m;
	}

	public static GuardConfig get() {
		return instance;
	}

	public static void load() {
		Path file = FabricLoader.getInstance().getConfigDir().resolve("serverguard.json");
		try {
			if (Files.exists(file)) {
				GuardConfig c = GSON.fromJson(Files.readString(file), GuardConfig.class);
				if (c != null) {
					instance = c;
				}
			}
			instance.sanitize();
			Files.writeString(file, GSON.toJson(instance));
		} catch (IOException | RuntimeException e) {
			DebugLog.error("Config load failed, using defaults", e);
			instance = new GuardConfig();
		}
	}

	/** Writes the current values (settings changed in game). */
	public static synchronized void save() {
		try {
			instance.sanitize();
			Files.writeString(FabricLoader.getInstance().getConfigDir().resolve("serverguard.json"), GSON.toJson(instance));
		} catch (IOException | RuntimeException e) {
			DebugLog.error("Config save failed", e);
		}
	}

	private void sanitize() {
		banHours = Math.clamp(banHours, 0, 24 * 365);
		trustDays = Math.clamp(trustDays, 1, 3650);
		windowSeconds = Math.clamp(windowSeconds, 1, 300);
		maxLoginsPerWindow = Math.clamp(maxLoginsPerWindow, 1, 1000);
		maxPingsPerWindow = Math.clamp(maxPingsPerWindow, 1, 1000);
		tempBlockMinutes = Math.clamp(tempBlockMinutes, 1, 10080);
		strikesBeforeBan = Math.clamp(strikesBeforeBan, 0, 100);
		lockdownPerSecond = Math.clamp(lockdownPerSecond, 5, 100000);
		lockdownSeconds = Math.clamp(lockdownSeconds, 5, 3600);
		maxTrackedIps = Math.clamp(maxTrackedIps, 1000, 1000000);
		grimWindowSeconds = Math.clamp(grimWindowSeconds, 10, 86400);
		grimActionScore = Math.clamp(grimActionScore, 1, 100000);
		grimSevereScore = Math.clamp(grimSevereScore, grimActionScore, 1000000);
		grimActionCooldownSeconds = Math.clamp(grimActionCooldownSeconds, 5, 3600);
		grimForgiveDays = Math.clamp(grimForgiveDays, 1, 3650);
		if (grimLadder == null || grimLadder.isEmpty()) {
			grimLadder = new ArrayList<>(List.of("warn", "kick", "1d", "1w", "1m", "perm"));
		}
		grimDefaultWeight = Math.clamp(grimDefaultWeight, 0, 1000);
		if (grimMode == null) {
			grimMode = "LOG";
		}
		if (grimWeights == null) {
			grimWeights = defaultWeights();
		}
		if (exemptIps == null) {
			exemptIps = new ArrayList<>();
		}
	}
}
