package dev.lum0s36.serverguard.mixin;

import dev.lum0s36.serverguard.Access;
import dev.lum0s36.serverguard.AdminPermissions;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.gamerules.GameRules;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Vanilla shows the commands of operators to all operators ("[Name: ...]"). The commands of an admin
 * go to the console and to other admins only, so no operator learns that someone holds admin rights.
 */
@Mixin(CommandSourceStack.class)
public abstract class CommandSourceMixin {
	@Inject(method = "broadcastToAdmins", at = @At("HEAD"), cancellable = true)
	private void serverguard$adminCommands(Component message, CallbackInfo ci) {
		CommandSourceStack self = (CommandSourceStack) (Object) this;
		if (!(self.permissions() instanceof AdminPermissions)) {
			return;
		}
		ci.cancel();
		Component broadcast = Component.translatable("chat.type.admin", self.getDisplayName(), message).withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC);
		var rules = self.getLevel().getGameRules();
		if (rules.get(GameRules.SEND_COMMAND_FEEDBACK)) {
			for (ServerPlayer p : self.getServer().getPlayerList().getPlayers()) {
				if (p != self.getEntity() && dev.lum0s36.serverguard.Admins.isAdmin(p)) {
					p.sendSystemMessage(broadcast);
				}
			}
		}
		if (rules.get(GameRules.LOG_ADMIN_COMMANDS)) {
			self.getServer().sendSystemMessage(broadcast);
		}
	}
}
