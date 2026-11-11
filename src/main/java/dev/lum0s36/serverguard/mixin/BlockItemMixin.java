package dev.lum0s36.serverguard.mixin;

import dev.lum0s36.serverguard.Activity;
import dev.lum0s36.serverguard.DebugLog;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Counts successful block placements per player for the audit summary. */
@Mixin(BlockItem.class)
public abstract class BlockItemMixin {
	@Inject(method = "place", at = @At("RETURN"))
	private void serverguard$placed(BlockPlaceContext context, CallbackInfoReturnable<InteractionResult> cir) {
		if (context.getPlayer() instanceof ServerPlayer p && cir.getReturnValue().consumesAction()) {
			DebugLog.guard("BlockItem.place", () -> Activity.placed(p, ((BlockItem) (Object) this).getBlock()));
		}
	}
}
