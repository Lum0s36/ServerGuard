package dev.lum0s36.serverguard;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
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
		if (exemptIps == null) {
			exemptIps = new ArrayList<>();
		}
	}
}
