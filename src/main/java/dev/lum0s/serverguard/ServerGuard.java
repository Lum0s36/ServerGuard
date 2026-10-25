package dev.lum0s.serverguard;

import java.nio.file.Files;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Mod entrypoint. */
public class ServerGuard implements ModInitializer {
	public static final String MOD_ID = "serverguard";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	private static volatile MinecraftServer server;

	/** Running server, null before start. */
	public static MinecraftServer server() {
		return server;
	}

	@Override
	public void onInitialize() {
		ServerLifecycleEvents.SERVER_STARTED.register(s -> server = s);
		ServerLifecycleEvents.SERVER_STOPPING.register(s -> {
			if (Guard.testMode()) {
				Guard.setTestMode(s, false);
			}
			server = null;
		});
		GuardConfig.load();
		TrustedIps.load();
		ServerTickEvents.END_SERVER_TICK.register(server -> {
			if (server.getTickCount() % 1200 == 0) {
				Guard.cleanup();
			}
			if (server.getTickCount() % 20 == 0) {
				// test script trigger: file present = test mode on
				boolean flag = Files.exists(Guard.testFlag());
				if (flag != Guard.testMode()) {
					Guard.setTestMode(server, flag);
				}
			}
		});
		CommandRegistrationCallback.EVENT.register((d, ctx, sel) -> d.register(Commands.literal("serverguard")
			.requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
			.then(Commands.literal("status").executes(c -> {
				c.getSource().sendSuccess(() -> Component.literal(Guard.status()), false);
				return 1;
			}))
			.then(Commands.literal("testmode")
				.then(Commands.literal("on").executes(c -> {
					Guard.setTestMode(c.getSource().getServer(), true);
					return 1;
				}))
				.then(Commands.literal("off").executes(c -> {
					Guard.setTestMode(c.getSource().getServer(), false);
					return 1;
				})))
			.then(Commands.literal("reset").executes(c -> {
				Guard.reset();
				c.getSource().sendSuccess(() -> Component.literal("Temp blocks and lockdown cleared"), true);
				return 1;
			}))));
		LOGGER.info("ServerGuard active");
	}
}
