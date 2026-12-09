package dev.lum0s36.serverguard;

import ac.grim.grimac.api.GrimAPIProvider;
import ac.grim.grimac.api.event.events.FlagEvent;
import ac.grim.grimac.api.event.ListenerPriority;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * Optional bridge to Grim Anticheat (soft dependency, only touched when the mod `grimac` is loaded; keep
 * every Grim type inside this class). Grim flags arrive on netty threads, are counted per player and check
 * and written as one aggregated `SUSPECT GRIM` line once the flags stop. Log only: the flag is never
 * cancelled and the player is not told.
 */
public final class GrimLink {
	private static final long IDLE_MS = 10_000L;
	private static final long MAX_MS = 60_000L;
	private static final int MAX_TRACKED = 2000;

	private static final Map<String, Agg> FLAGS = new ConcurrentHashMap<>();
	private static boolean active;

	private GrimLink() {
	}

	private static final class Agg {
		final UUID id;
		final String name;
		final String check;
		final long first;
		long last;
		int count;
		double maxVl;
		String verbose = "";

		Agg(UUID id, String name, String check, long now) {
			this.id = id;
			this.name = name;
			this.check = check;
			this.first = now;
		}
	}

	/** Server started: Grim has finished its own initialisation by now. */
	public static void init() {
		try {
			var api = GrimAPIProvider.get();
			var plugin = api.getGrimPlugin(ServerGuard.MOD_ID);
			api.getEventBus().get(FlagEvent.class).onFlagSupplier(plugin, (user, check, verbose, cancelled) -> {
				try {
					record(user.getUniqueId(), user.getName(), check.getCheckName(), check.getViolations(), verbose);
				} catch (Throwable t) {
					DebugLog.error("Grim flag hook failed", t);
				}
				// observe only
				return cancelled;
			}, ListenerPriority.MONITOR, true);
			active = true;
			ServerGuard.LOGGER.info("Grim Anticheat found ({}): flags are written to the audit log", api.getGrimVersion());
		} catch (Throwable t) {
			DebugLog.error("Grim link failed", t);
		}
	}

	private static void record(UUID id, String name, String check, double vl, java.util.function.Supplier<String> verbose) {
		if (!GuardConfig.get().grimLink || FLAGS.size() >= MAX_TRACKED && !FLAGS.containsKey(id + check)) {
			return;
		}
		Punish.flag(id, check);
		long now = System.currentTimeMillis();
		Agg a = FLAGS.computeIfAbsent(id + check, k -> new Agg(id, name, check, now));
		synchronized (a) {
			a.last = now;
			a.count++;
			a.maxVl = Math.max(a.maxVl, vl);
			if (a.verbose.isEmpty()) {
				a.verbose = verbose.get();
			}
		}
	}

	/** Server thread, every second: write what has gone quiet. */
	public static void tick(MinecraftServer server) {
		if (!active) {
			return;
		}
		long now = System.currentTimeMillis();
		for (Iterator<Agg> it = FLAGS.values().iterator(); it.hasNext();) {
			Agg a = it.next();
			synchronized (a) {
				if (now - a.last >= IDLE_MS || now - a.first >= MAX_MS) {
					it.remove();
					write(server, a);
				}
			}
		}
	}

	/** Server stopping: write everything pending. */
	public static void flushAll(MinecraftServer server) {
		for (Agg a : FLAGS.values()) {
			write(server, a);
		}
		FLAGS.clear();
	}

	private static void write(MinecraftServer server, Agg a) {
		ServerPlayer p = server.getPlayerList().getPlayer(a.id);
		String who = p != null ? Audit.who(p) : Audit.clean(a.name) + " (" + a.id + ", offline)";
		String verbose = a.verbose.isBlank() ? "" : " [" + a.verbose.strip() + "]";
		Audit.publish(true, "SUSPECT GRIM " + who + " " + Audit.clean(a.check) + " x" + a.count + ", vl " + String.format(java.util.Locale.ROOT, "%.1f", a.maxVl)
			+ Audit.clean(verbose));
	}
}
