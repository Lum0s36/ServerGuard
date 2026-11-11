package dev.lum0s36.serverguard;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import net.fabricmc.loader.api.FabricLoader;

/**
 * Error and debug log of the mod itself. File only (`serverguard.log` in the server root), never the
 * console and never a player. Errors are always written, debug lines only with `debugLog` in the config.
 */
public final class DebugLog {
	private static final long MAX_BYTES = 5L * 1024 * 1024;
	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");
	private static final Object LOCK = new Object();
	private static boolean failureReported;

	private DebugLog() {
	}

	/** Log file in the server root. */
	public static Path file() {
		return FabricLoader.getInstance().getGameDir().resolve("serverguard.log");
	}

	public static void error(String msg, Throwable t) {
		write("ERROR", msg + (t == null ? "" : "\n" + trace(t)));
	}

	public static void warn(String msg) {
		write("WARN", msg);
	}

	public static void debug(String msg) {
		if (GuardConfig.get().debugLog) {
			write("DEBUG", msg);
		}
	}

	/** Run a hook so that a bug of the mod can never break the server: errors go to the file. */
	public static void guard(String where, Runnable r) {
		try {
			r.run();
		} catch (Throwable t) {
			error("Hook failed: " + where, t);
		}
	}

	private static String trace(Throwable t) {
		StringWriter w = new StringWriter();
		t.printStackTrace(new PrintWriter(w));
		return w.toString().stripTrailing();
	}

	private static void write(String level, String msg) {
		String line = LocalDateTime.now().format(TIME) + " [" + level + "] [" + Thread.currentThread().getName() + "] "
			+ msg.replace("\r", "") + System.lineSeparator();
		synchronized (LOCK) {
			try {
				Path f = file();
				if (Files.exists(f) && Files.size(f) > MAX_BYTES) {
					Files.move(f, f.resolveSibling("serverguard.log.1"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
				}
				Files.writeString(f, line, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
			} catch (IOException | RuntimeException e) {
				if (!failureReported) {
					failureReported = true;
					ServerGuard.LOGGER.warn("serverguard.log is not writable: {}", e.toString());
				}
			}
		}
	}
}
