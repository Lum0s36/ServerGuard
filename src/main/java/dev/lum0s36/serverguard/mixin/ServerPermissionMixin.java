package dev.lum0s36.serverguard.mixin;

import dev.lum0s36.serverguard.Access;
import dev.lum0s36.serverguard.AdminPermissions;
import dev.lum0s36.serverguard.Admins;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.server.players.NameAndId;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * ServerGuard admins have every permission, like the console: vanilla commands, command blocks and
 * every mod that asks the player's permission level (WorldEdit and the like). Everything that asks
 * `ServerPlayer.permissions()` ends here.
 */
@Mixin(MinecraftServer.class)
public abstract class ServerPermissionMixin {
	@Inject(method = "getProfilePermissions", at = @At("HEAD"), cancellable = true)
	private void serverguard$admin(NameAndId id, CallbackInfoReturnable<LevelBasedPermissionSet> cir) {
		if (!Access.raw() && Admins.isAdmin(id.id(), id.name())) {
			cir.setReturnValue(AdminPermissions.INSTANCE);
		}
	}
}
