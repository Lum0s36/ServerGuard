package dev.lum0s36.serverguard.mixin;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import dev.lum0s36.serverguard.Access;
import dev.lum0s36.serverguard.Admins;
import dev.lum0s36.serverguard.Lang;
import java.util.Collection;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.commands.DeOpCommands;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Deop only downwards: an operator cannot deop an operator of the same or a higher level. Admins and
 * the console are unrestricted. An admin is never revealed: as a target it looks like "not an
 * operator", the same answer as for any player.
 */
@Mixin(DeOpCommands.class)
public abstract class DeOpMixin {
	@Inject(method = "deopPlayers", at = @At("HEAD"), cancellable = true)
	private static void serverguard$downwardsOnly(CommandSourceStack source, Collection<NameAndId> players, CallbackInfoReturnable<Integer> cir) throws CommandSyntaxException {
		if (Access.unrestricted(source)) {
			return;
		}
		MinecraftServer server = source.getServer();
		PlayerList list = server.getPlayerList();
		int actor = Access.sourceLevel(source);
		int count = 0;
		boolean refused = false;
		for (NameAndId target : players) {
			if (Admins.isAdmin(target.id(), target.name()) || !list.isOp(target)) {
				continue;
			}
			if (Access.realLevel(server, target) >= actor) {
				refused = true;
				continue;
			}
			list.deop(target);
			count++;
			source.sendSuccess(() -> Component.translatable("commands.deop.success", target.name()), true);
		}
		if (count == 0) {
			ServerPlayer p = source.getPlayer();
			String text = refused ? (p != null ? Lang.get(p, "deop.denied") : Lang.en("deop.denied")) : null;
			throw new SimpleCommandExceptionType(text != null ? Component.literal(text) : Component.translatable("commands.deop.failed")).create();
		}
		server.kickUnlistedPlayers();
		cir.setReturnValue(count);
	}
}
