package dev.lum0s36.serverguard.mixin;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.lum0s36.serverguard.Hierarchy;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.commands.BanIpCommands;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** /ban-ip: admins and the console only. */
@Mixin(BanIpCommands.class)
public abstract class BanIpRankMixin {
	@Inject(method = "banIp", at = @At("HEAD"))
	private static void serverguard$rank(CommandSourceStack source, String ip, Component reason, CallbackInfoReturnable<Integer> cir) throws CommandSyntaxException {
		Hierarchy.adminOnly(source);
		Hierarchy.check(source, source.getServer().getPlayerList().getPlayersWithAddress(ip).stream().map(ServerPlayer::nameAndId).toList(), false);
	}
}
