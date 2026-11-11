package dev.lum0s36.serverguard.mixin;

import dev.lum0s36.serverguard.Guard;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.handshake.ClientIntent;
import net.minecraft.network.protocol.handshake.ClientIntentionPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerHandshakePacketListenerImpl;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Flood throttle and banned-IP drop before any login work. */
@Mixin(ServerHandshakePacketListenerImpl.class)
public abstract class HandshakeMixin {
	@Shadow
	@Final
	private MinecraftServer server;
	@Shadow
	@Final
	private Connection connection;

	@Inject(method = "handleIntention", at = @At("HEAD"), cancellable = true)
	private void serverguard$check(ClientIntentionPacket packet, CallbackInfo ci) {
		if (Guard.dropHandshake(server, connection.getRemoteAddress(), packet.intention() == ClientIntent.STATUS)) {
			connection.disconnect(Component.empty());
			ci.cancel();
		}
	}
}
