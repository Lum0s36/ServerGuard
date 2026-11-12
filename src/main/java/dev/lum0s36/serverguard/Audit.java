package dev.lum0s36.serverguard;

import com.mojang.brigadier.ParseResults;
import java.util.ArrayDeque;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.ChatFormatting;
import net.minecraft.server.MinecraftServer;

/**
 * Console-only audit trail. Written with the plain logger, so it never reaches any player,
 * regardless of op level, sendCommandFeedback, logAdminCommands or commandBlockOutput.
 */
public final class Audit {
	private static final int MAX_LEN = 500;

	private Audit() {
	}

	private static boolean on() {
		return GuardConfig.get().auditLog;
	}

	/** Every command a player sends, before vanilla runs it. */
	public static void command(ParseResults<CommandSourceStack> parse, String command) {
		if (!on()) {
			return;
		}
		CommandSourceStack src = parse.getContext().getSource();
		ServerPlayer p = src.getPlayer();
		if (p == null) {
			return;
		}
		boolean rejected = parse.getReader().canRead() || !parse.getExceptions().isEmpty();
		String line = "CMD " + who(p) + " /" + clean(command)
			+ (rejected ? " [REJECTED: unknown, invalid or no permission]" : "")
			+ (command.contains("enchant") ? " [ENCHANTED ITEM]" : "");
		publish(rejected, line);
	}

	/** Anything else worth a line: command block edits, denied actions, illegal input. */
	public static void event(ServerPlayer p, String what) {
		if (on()) {
			publish(true, "ALERT " + who(p) + " " + clean(what));
		}
	}

	public static String who(ServerPlayer p) {
		String ip = p.connection != null ? Guard.ipOf(p.connection.getRemoteAddress()) : null;
		return p.getGameProfile().name() + " (" + p.getUUID() + ", ip " + ip + ", op " + (Admins.isAdmin(p) ? "ADMIN" : String.valueOf(Access.opLevel(p))) + ", "
			+ p.level().dimension().identifier() + " " + p.blockPosition().toShortString() + ")";
	}

	/**
	 * One audit line: server console and log file, plus the chat of online ServerGuard admins. Nobody
	 * else gets it, not even operators of level 4. Any thread.
	 */
	public static void publish(boolean warn, String line) {
		if (warn) {
			ServerGuard.LOGGER.warn(line);
		} else {
			ServerGuard.LOGGER.info(line);
		}
		MinecraftServer s = ServerGuard.server();
		if (s == null) {
			return;
		}
		s.execute(() -> deliver(s, "SG", line, ChatFormatting.GRAY));
	}

	/** One line for the admin chat. */
	private record Line(long seq, long time, String tag, String msg, ChatFormatting color) {
	}

	private static final int KEEP = 500;
	private static final ArrayDeque<Line> BUFFER = new ArrayDeque<>();
	private static long seq;

	/** Position in the line buffer; lines after it are the ones an admin missed. */
	public static synchronized long mark() {
		return seq;
	}

	/**
	 * Server thread: every audit line is kept for a while and sent to the admins whose chat log is on. The
	 * others get what they missed when they switch it on again ({@link #replay}).
	 */
	public static void deliver(MinecraftServer s, String tag, String msg, ChatFormatting color) {
		synchronized (Audit.class) {
			BUFFER.addLast(new Line(++seq, System.currentTimeMillis(), tag, msg, color));
			if (BUFFER.size() > KEEP) {
				BUFFER.removeFirst();
			}
		}
		Component text = Component.literal("[" + tag + "] " + msg).withStyle(color);
		for (ServerPlayer p : s.getPlayerList().getPlayers()) {
			if (Access.seesLog(p)) {
				p.sendSystemMessage(text);
			}
		}
	}

	/** Shows an admin the lines since {@code since} (with time) that the hidden log kept back. */
	public static synchronized void replay(ServerPlayer p, long since) {
		for (Line l : BUFFER) {
			if (l.seq > since) {
				String time = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.ROOT).format(new java.util.Date(l.time));
				p.sendSystemMessage(Component.literal("[" + l.tag + " " + time + "] " + l.msg).withStyle(l.color));
			}
		}
	}

	/** No control characters (log forging), bounded length. */
	public static String clean(String s) {
		StringBuilder b = new StringBuilder(Math.min(s.length(), MAX_LEN) + 8);
		for (int i = 0; i < s.length() && b.length() < MAX_LEN; i++) {
			char c = s.charAt(i);
			b.append(c < 32 || c == 127 ? '?' : c);
		}
		if (s.length() > MAX_LEN) {
			b.append("...(").append(s.length()).append(" chars)");
		}
		return b.toString();
	}
}
