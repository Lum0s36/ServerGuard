package dev.lum0s36.serverguard;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.server.players.NameAndId;

/** Who may do what: ADMIN (operator level 5, the console's rights) above operator level 4 above the rest. */
public final class Access {
	/** While set, permission lookups return the real operator level instead of the admin rights. */
	private static final ThreadLocal<Boolean> RAW = ThreadLocal.withInitial(() -> false);

	private Access() {
	}

	/** True while {@link #realLevel} asks: the permission hook must not answer with admin rights. */
	public static boolean raw() {
		return RAW.get();
	}

	/** Operator level 0-4 from the ops list, ignoring the admin role. */
	public static int realLevel(MinecraftServer server, NameAndId id) {
		RAW.set(true);
		try {
			return server.getProfilePermissions(id).level().id();
		} finally {
			RAW.set(false);
		}
	}

	/** Operator level 0-4 of an online player, ignoring the admin role. */
	public static int opLevel(ServerPlayer p) {
		return realLevel(p.level().getServer(), p.nameAndId());
	}

	/**
	 * What the menu offers: 0 nothing, 1 player list (operators 1-2), 2 plus the ban lists to look at
	 * (operator 3), 3 plus kick, ban and unban (operator 4 and admins).
	 */
	public static int tier(ServerPlayer p) {
		if (Admins.isAdmin(p)) {
			return 3;
		}
		int l = opLevel(p);
		return l >= 4 ? 3 : l == 3 ? 2 : l >= 1 ? 1 : 0;
	}

	/** The menu is for every operator, cut to the tier; admins have everything. */
	public static boolean canMenu(ServerPlayer p) {
		return tier(p) >= 1;
	}

	/** The server log in chat: admins only (unless they switched it off), an operator of level 4 does not get it. */
	public static boolean seesLog(ServerPlayer p) {
		return Admins.isAdmin(p) && !LogPrefs.off(p.getUUID());
	}

	/** True for commands of an admin (also after `/execute as`) and of the server console. */
	public static boolean unrestricted(CommandSourceStack src) {
		PermissionSet perms = src.permissions();
		if (perms instanceof AdminPermissions) {
			return true;
		}
		return src.getEntity() == null && perms instanceof LevelBasedPermissionSet l && l.level().id() >= 4;
	}

	/** Operator level of the source: 4 for admin and console, else its level. */
	public static int sourceLevel(CommandSourceStack src) {
		return src.permissions() instanceof LevelBasedPermissionSet l ? l.level().id() : 0;
	}
}
