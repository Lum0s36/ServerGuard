package dev.lum0s36.serverguard.mixin;

import dev.lum0s36.serverguard.Activity;
import dev.lum0s36.serverguard.DebugLog;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * JEI with cheats on and JEI installed on the server hands out items through its own packets, not
 * through /give. Vanilla's handler is empty (the Fabric API dispatches the payload), so this only
 * looks at the packet and never changes it. Runs on the netty thread; the log work is queued.
 */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class CheatPayloadMixin {
	@Inject(method = "handleCustomPayload", at = @At("HEAD"))
	private void serverguard$cheatPayload(ServerboundCustomPayloadPacket packet, CallbackInfo ci) {
		ServerGamePacketListenerImpl self = (ServerGamePacketListenerImpl) (Object) this;
		DebugLog.guard("cheat payload", () -> {
			var id = packet.payload().type().id();
			if ("jei".equals(id.getNamespace())) {
				DebugLog.debug("JEI payload " + id + " from " + self.player.getGameProfile().name());
			}
			if (Activity.isJeiCheat(id)) {
				self.player.level().getServer().execute(() -> DebugLog.guard("cheat payload log", () -> Activity.jeiCheat(self.player, packet.payload())));
			}
		});
	}
}
