package dev.lum0s36.serverguard.mixin;

import com.mojang.brigadier.ParseResults;
import dev.lum0s36.serverguard.Audit;
import dev.lum0s36.serverguard.DebugLog;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Audit every player command, independent of feedback gamerules. */
@Mixin(Commands.class)
public abstract class CommandsMixin {
	@Inject(method = "performCommand", at = @At("HEAD"))
	private void serverguard$audit(ParseResults<CommandSourceStack> parse, String command, CallbackInfo ci) {
		DebugLog.guard("performCommand", () -> Audit.command(parse, command));
	}
}
