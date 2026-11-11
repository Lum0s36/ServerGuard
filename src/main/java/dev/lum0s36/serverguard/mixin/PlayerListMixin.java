package dev.lum0s36.serverguard.mixin;

import dev.lum0s36.serverguard.Guard;
import java.net.SocketAddress;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Hook before vanilla login checks: ban IP of non-whitelisted names, remember IPs of whitelisted ones. */
@Mixin(PlayerList.class)
public abstract class PlayerListMixin {
	@Shadow
	@Final
	private MinecraftServer server;

	@Shadow
	public abstract boolean isUsingWhitelist();

	@Shadow
	public abstract boolean isWhiteListed(NameAndId id);

	@Inject(method = "canPlayerLogin", at = @At("HEAD"))
	private void serverguard$login(SocketAddress addr, NameAndId id, CallbackInfoReturnable<Component> cir) {
		if (isUsingWhitelist() && !isWhiteListed(id)) {
			Guard.onUnlisted(server, addr, id.name());
		} else {
			Guard.onListed(addr);
		}
	}
}
