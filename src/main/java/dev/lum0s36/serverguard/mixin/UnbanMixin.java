package dev.lum0s36.serverguard.mixin;

import dev.lum0s36.serverguard.DebugLog;
import dev.lum0s36.serverguard.Roster;
import net.minecraft.server.players.NameAndId;
import dev.lum0s36.serverguard.ServerGuard;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.players.UserBanList;
import net.minecraft.server.players.UserBanListEntry;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Every name unban (menu, /pardon, other mods) marks the player as recently unbanned; every name ban takes the player off the whitelist. */
@Mixin(UserBanList.class)
public abstract class UnbanMixin {
	@Inject(method = "remove(Lnet/minecraft/server/players/NameAndId;)Z", at = @At("RETURN"))
	private void serverguard$unbanned(NameAndId user, CallbackInfoReturnable<Boolean> cir) {
		if (cir.getReturnValueZ()) {
			DebugLog.guard("unban mark", () -> Roster.unbanned(user));
		}
	}

	@Inject(method = "add(Lnet/minecraft/server/players/UserBanListEntry;)Z", at = @At("RETURN"))
	private void serverguard$unlist(UserBanListEntry entry, CallbackInfoReturnable<Boolean> cir) {
		if (cir.getReturnValueZ() && entry.getUser() != null) {
			DebugLog.guard("ban whitelist", () -> {
				MinecraftServer server = ServerGuard.server();
				if (server != null) {
					server.getPlayerList().getWhiteList().remove(entry.getUser());
				}
			});
		}
	}
}
