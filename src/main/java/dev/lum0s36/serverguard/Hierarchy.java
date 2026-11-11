package dev.lum0s36.serverguard;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import java.util.Collection;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;

/**
 * Rank rule for deop, kick and ban: only downwards. An operator may act on a player of a strictly
 * lower level (non-operators are level 0, an admin counts as level 5). The one exception: an
 * operator of level 4 may kick an admin, but not ban one. Admins and the console are unrestricted.
 * The refusal says the same for an admin as for an equal operator, so it does not name the reason.
 */
public final class Hierarchy {
	private Hierarchy() {
	}

	/** 0-4 from the ops list, 5 for an admin. */
	public static int level(MinecraftServer server, NameAndId target) {
		return Admins.isAdmin(target.id(), target.name()) ? 5 : Access.realLevel(server, target);
	}

	/** May an actor of this operator level kick (or, with kick false, ban) the target? */
	public static boolean allowed(MinecraftServer server, int actorLevel, NameAndId target, boolean kick) {
		int t = level(server, target);
		return t < actorLevel || kick && t >= 5 && actorLevel >= 4;
	}

	/** IP bans and unbans: admins and the console only. */
	public static void adminOnly(CommandSourceStack source) throws CommandSyntaxException {
		if (!Access.unrestricted(source)) {
			ServerPlayer p = source.getPlayer();
			throw new SimpleCommandExceptionType(Component.literal(p != null ? Lang.get(p, "denied.admin_only") : Lang.en("denied.admin_only"))).create();
		}
	}

	/** Throws the refusal if the source may not kick/ban one of the targets. */
	public static void check(CommandSourceStack source, Collection<NameAndId> targets, boolean kick) throws CommandSyntaxException {
		if (Access.unrestricted(source)) {
			return;
		}
		int actor = Access.sourceLevel(source);
		for (NameAndId t : targets) {
			if (!allowed(source.getServer(), actor, t, kick)) {
				ServerPlayer p = source.getPlayer();
				String text = p != null ? Lang.get(p, "denied.rank") : Lang.en("denied.rank");
				throw new SimpleCommandExceptionType(Component.literal(text)).create();
			}
		}
	}
}
