package dev.lum0s36.serverguard.mixin;

import dev.lum0s36.serverguard.Access;
import java.util.Collection;
import java.util.List;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.commands.BanListCommands;
import net.minecraft.server.players.BanListEntry;
import net.minecraft.server.players.IpBanListEntry;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** /banlist: the IP bans are for admins and the console only; operators get the list without them. */
@Mixin(BanListCommands.class)
public abstract class BanListMixin {
	@Inject(method = "showList", at = @At("HEAD"), cancellable = true)
	private static void serverguard$noIps(CommandSourceStack source, Collection<? extends BanListEntry<?>> list, CallbackInfoReturnable<Integer> cir) {
		if (Access.unrestricted(source)) {
			return;
		}
		List<? extends BanListEntry<?>> shown = list.stream().filter(e -> !(e instanceof IpBanListEntry)).toList();
		if (shown.size() == list.size()) {
			return;
		}
		if (shown.isEmpty()) {
			source.sendSuccess(() -> Component.translatable("commands.banlist.none"), false);
		} else {
			source.sendSuccess(() -> Component.translatable("commands.banlist.list", shown.size()), false);
			for (BanListEntry<?> entry : shown) {
				source.sendSuccess(() -> Component.translatable("commands.banlist.entry", entry.getDisplayName(), entry.getSource(), entry.getReasonMessage()), false);
			}
		}
		cir.setReturnValue(shown.size());
	}
}
