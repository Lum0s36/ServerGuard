package dev.lum0s36.serverguard.mixin;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.lum0s36.serverguard.Hierarchy;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.commands.PardonIpCommand;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** /pardon-ip: admins and the console only. */
@Mixin(PardonIpCommand.class)
public abstract class PardonIpMixin {
	@Inject(method = "unban", at = @At("HEAD"))
	private static void serverguard$adminOnly(CommandSourceStack source, String ip, CallbackInfoReturnable<Integer> cir) throws CommandSyntaxException {
		Hierarchy.adminOnly(source);
	}
}
