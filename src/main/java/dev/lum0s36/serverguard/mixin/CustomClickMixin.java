package dev.lum0s36.serverguard.mixin;

import dev.lum0s36.serverguard.DebugLog;
import dev.lum0s36.serverguard.Menu;
import net.minecraft.network.protocol.common.ServerboundCustomClickActionPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Vanilla passes dialog button clicks to the server without the player. Ours need the player, so
 * clicks with the serverguard namespace are taken here. The handler runs once on the netty thread
 * (vanilla re-queues it) and once on the server thread; only the second one acts.
 */
@Mixin(ServerCommonPacketListenerImpl.class)
public abstract class CustomClickMixin {
	@Shadow
	@org.spongepowered.asm.mixin.Final
	protected MinecraftServer server;

	@Inject(method = "handleCustomClickAction", at = @At("HEAD"), cancellable = true)
	private void serverguard$click(ServerboundCustomClickActionPacket packet, CallbackInfo ci) {
		if (!"serverguard".equals(packet.id().getNamespace())) {
			return;
		}
		if (!server.isSameThread()) {
			return;
		}
		ci.cancel();
		if ((Object) this instanceof ServerGamePacketListenerImpl game) {
			DebugLog.guard("menu click " + packet.id(), () -> Menu.click(game.player, packet.id(), packet.payload()));
		}
	}
}
