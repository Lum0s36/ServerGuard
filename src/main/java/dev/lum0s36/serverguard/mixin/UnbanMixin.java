package dev.lum0s36.serverguard.mixin;

import dev.lum0s36.serverguard.DebugLog;
import dev.lum0s36.serverguard.Roster;
import net.minecraft.server.players.NameAndId;
import net.minecraft.server.players.UserBanList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Every name unban (menu, /pardon, other mods) marks the player as recently unbanned. */
@Mixin(UserBanList.class)
public abstract class UnbanMixin {
	@Inject(method = "remove(Lnet/minecraft/server/players/NameAndId;)Z", at = @At("RETURN"))
	private void serverguard$unbanned(NameAndId user, CallbackInfoReturnable<Boolean> cir) {
		if (cir.getReturnValueZ()) {
			DebugLog.guard("unban mark", () -> Roster.unbanned(user));
		}
	}
}
