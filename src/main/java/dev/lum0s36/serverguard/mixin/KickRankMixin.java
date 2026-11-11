package dev.lum0s36.serverguard.mixin;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.lum0s36.serverguard.Hierarchy;
import java.util.Collection;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.commands.KickCommand;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** /kick: Only downwards, see Hierarchy. */
@Mixin(KickCommand.class)
public abstract class KickRankMixin {
	@Inject(method = "kickPlayers", at = @At("HEAD"))
	private static void serverguard$rank(CommandSourceStack source, Collection<ServerPlayer> players, Component reason, CallbackInfoReturnable<Integer> cir) throws CommandSyntaxException {
		Hierarchy.check(source, players.stream().map(ServerPlayer::nameAndId).toList(), true);
	}
}
