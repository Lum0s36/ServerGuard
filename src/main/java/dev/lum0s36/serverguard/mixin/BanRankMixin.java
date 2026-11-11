package dev.lum0s36.serverguard.mixin;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.lum0s36.serverguard.Hierarchy;
import java.util.Collection;
import net.minecraft.server.players.NameAndId;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.commands.BanPlayerCommands;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** /ban: Only downwards, see Hierarchy. */
@Mixin(BanPlayerCommands.class)
public abstract class BanRankMixin {
	@Inject(method = "banPlayers", at = @At("HEAD"))
	private static void serverguard$rank(CommandSourceStack source, Collection<NameAndId> players, Component reason, CallbackInfoReturnable<Integer> cir) throws CommandSyntaxException {
		Hierarchy.check(source, players, false);
	}
}
