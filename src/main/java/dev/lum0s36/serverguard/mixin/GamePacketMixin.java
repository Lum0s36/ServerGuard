package dev.lum0s36.serverguard.mixin;

import dev.lum0s36.serverguard.Activity;
import dev.lum0s36.serverguard.Audit;
import dev.lum0s36.serverguard.DebugLog;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundPunchPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.network.protocol.game.ServerboundSetCommandBlockPacket;
import net.minecraft.network.protocol.game.ServerboundSetCommandMinecartPacket;
import net.minecraft.network.protocol.game.ServerboundSetCreativeModeSlotPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.util.StringUtil;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Audit of client packets. Most handlers are entered once on the netty thread (then re-queued), so
 * every hook except the chat check returns unless it runs on the server thread. Hooks never throw:
 * a bug of the mod goes to serverguard.log instead of disconnecting the player.
 */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class GamePacketMixin {
	@Shadow
	public ServerPlayer player;

	private boolean serverguard$serverThread() {
		return player.level().getServer().isSameThread();
	}

	@Inject(method = "handleSetCommandBlock", at = @At("HEAD"))
	private void serverguard$cmdBlock(ServerboundSetCommandBlockPacket packet, CallbackInfo ci) {
		DebugLog.guard("handleSetCommandBlock", () -> {
			if (serverguard$serverThread()) {
				Audit.event(player, (player.canUseGameMasterBlocks() ? "edits" : "tried to edit (denied)")
					+ " command block at " + packet.getPos().toShortString() + ": " + packet.getCommand());
			}
		});
	}

	@Inject(method = "handleSetCommandMinecart", at = @At("HEAD"))
	private void serverguard$cmdMinecart(ServerboundSetCommandMinecartPacket packet, CallbackInfo ci) {
		DebugLog.guard("handleSetCommandMinecart", () -> {
			if (serverguard$serverThread()) {
				Audit.event(player, (player.canUseGameMasterBlocks() ? "edits" : "tried to edit (denied)")
					+ " command minecart: " + packet.getCommand());
			}
		});
	}

	@Inject(method = "handleSetCreativeModeSlot", at = @At("HEAD"))
	private void serverguard$creativeSlot(ServerboundSetCreativeModeSlotPacket packet, CallbackInfo ci) {
		DebugLog.guard("handleSetCreativeModeSlot", () -> {
			if (serverguard$serverThread() && player.hasInfiniteMaterials()) {
				Activity.creativeItem(player, packet.slotNum(), packet.itemStack());
			}
		});
	}

	@Inject(method = "tryPickItem", at = @At("HEAD"))
	private void serverguard$pick(ItemStack stack, CallbackInfo ci) {
		DebugLog.guard("tryPickItem", () -> {
			if (player.hasInfiniteMaterials()) {
				Activity.picked(player, stack);
			}
		});
	}

	@Inject(method = "handleSetCarriedItem", at = @At("HEAD"))
	private void serverguard$switch(ServerboundSetCarriedItemPacket packet, CallbackInfo ci) {
		DebugLog.guard("handleSetCarriedItem", () -> {
			if (serverguard$serverThread() && packet.getSlot() != player.getInventory().getSelectedSlot()) {
				Activity.switching(player);
			}
		});
	}

	@Inject(method = "handlePlayerAction", at = @At("HEAD"))
	private void serverguard$action(ServerboundPlayerActionPacket packet, CallbackInfo ci) {
		DebugLog.guard("handlePlayerAction", () -> {
			if (serverguard$serverThread() && packet.getAction() == ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK) {
				Activity.startDestroy(player, packet.getPos());
			}
		});
	}

	@Inject(method = "handlePunch", at = @At("HEAD"))
	private void serverguard$punch(ServerboundPunchPacket packet, CallbackInfo ci) {
		DebugLog.guard("handlePunch", () -> {
			if (serverguard$serverThread()) {
				Activity.swung(player);
			}
		});
	}

	@Inject(method = "handleUseItemOn", at = @At("HEAD"))
	private void serverguard$useOn(ServerboundUseItemOnPacket packet, CallbackInfo ci) {
		DebugLog.guard("handleUseItemOn", () -> {
			if (serverguard$serverThread()) {
				Activity.interact(player, packet.hitResult());
			}
		});
	}

	@Inject(method = "tryHandleChat", at = @At("HEAD"))
	private void serverguard$illegalChat(String message, boolean isCommand, Runnable handler, CallbackInfo ci) {
		DebugLog.guard("tryHandleChat", () -> {
			for (int i = 0; i < message.length(); i++) {
				if (!StringUtil.isAllowedChatCharacter(message.charAt(i))) {
					Audit.event(player, "sent illegal characters in " + (isCommand ? "command" : "chat") + ": " + message);
					return;
				}
			}
		});
	}
}
