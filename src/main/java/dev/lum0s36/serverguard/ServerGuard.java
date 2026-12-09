package dev.lum0s36.serverguard;

import java.nio.file.Files;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.permission.v1.PermissionContext;
import net.fabricmc.fabric.api.permission.v1.PermissionEvents;
import net.fabricmc.fabric.api.permission.v1.PermissionNode;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.players.NameAndId;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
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

	/** Operator level 2 and up; admins always pass. */
	private static boolean gamemaster(net.minecraft.commands.CommandSourceStack src) {
		return src.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER);
	}

	/**
	 * `/serverguard admin add|remove <uuid or name>`: console, rcon and admins only (the command is not even
	 * suggested to anybody else). No feedback goes to operators; the change is announced to the console and admins.
	 */
	private static int setLog(net.minecraft.server.level.ServerPlayer p, boolean on) {
		LogPrefs.set(p, on);
		Audit.event(p, "switched the chat log " + (on ? "on" : "off"));
		p.sendSystemMessage(Lang.c(p, on ? "log.on" : "log.off"));
		return 1;
	}

	private static int setGrimMode(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
		String arg = StringArgumentType.getString(c, "mode").toUpperCase(java.util.Locale.ROOT);
		Punish.Mode mode;
		try {
			mode = Punish.Mode.valueOf(arg);
		} catch (IllegalArgumentException e) {
			throw new SimpleCommandExceptionType(Component.literal("Unknown mode '" + arg.toLowerCase(java.util.Locale.ROOT) + "': log, warn or ban")).create();
		}
		GuardConfig.get().grimMode = mode.name();
		GuardConfig.save();
		Audit.publish(false, "GRIM mode set to " + mode + " by " + c.getSource().getTextName());
		c.getSource().sendSuccess(() -> Component.literal("Grim mode: " + mode), false);
		return 1;
	}

	private static int setAdmin(CommandContext<CommandSourceStack> c, boolean add) throws CommandSyntaxException {
		CommandSourceStack src = c.getSource();
		MinecraftServer server = src.getServer();
		String arg = StringArgumentType.getString(c, "player");
		UUID id;
		String name;
		try {
			id = UUID.fromString(arg);
			name = server.services().nameToIdCache().get(id).map(NameAndId::name).orElse(arg);
		} catch (IllegalArgumentException e) {
			var online = server.getPlayerList().getPlayerByName(arg);
			Optional<NameAndId> known = online != null ? Optional.of(online.nameAndId()) : server.services().nameToIdCache().get(arg);
			if (known.isEmpty()) {
				throw new SimpleCommandExceptionType(Component.literal("Unknown player '" + arg + "': give a UUID, or the name of a player who has been on the server")).create();
			}
			id = known.get().id();
			name = known.get().name();
		}
		boolean changed = add ? Admins.add(id) : Admins.remove(id, name);
		String text = (add ? "Admin added: " : "Admin removed: ") + name + " (" + id + ")";
		if (!changed) {
			throw new SimpleCommandExceptionType(Component.literal(add ? name + " is already an admin" : name + " is not an admin (list the entries with /serverguard admin list)")).create();
		}
		Audit.publish(true, "ADMIN " + text + " by " + src.getTextName());
		src.sendSuccess(() -> Component.literal(text), false);
		return 1;
	}

	@Override
	public void onInitialize() {
		ServerLifecycleEvents.SERVER_STARTED.register(s -> {
			server = s;
			if (FabricLoader.getInstance().isModLoaded("grimac")) {
				GrimLink.init();
			}
		});
		ServerLifecycleEvents.SERVER_STOPPING.register(s -> {
			DebugLog.guard("flush", Activity::flushAll);
			if (FabricLoader.getInstance().isModLoaded("grimac")) {
				DebugLog.guard("grim flush", () -> GrimLink.flushAll(s));
			}
			if (Guard.testMode()) {
				Guard.setTestMode(s, false);
			}
			server = null;
		});
		PlayerBlockBreakEvents.AFTER.register((level, player, pos, state, be) -> {
			if (player instanceof ServerPlayer p) {
				DebugLog.guard("block break", () -> Activity.broken(p, state.getBlock()));
			}
		});
		ServerPlayConnectionEvents.JOIN.register((handler, sender, s) -> DebugLog.guard("join", () -> {
			Roster.seen(handler.getPlayer());
			Menu.syncTags(s, true);
		}));
		ServerLifecycleEvents.END_DATA_PACK_RELOAD.register((s, resources, success) -> DebugLog.guard("reload", () -> Menu.syncTags(s, true)));
		ServerPlayConnectionEvents.DISCONNECT.register((handler, s) -> DebugLog.guard("disconnect", () -> {
			Activity.leave(handler.getPlayer());
			Punish.forget(handler.getPlayer().getUUID());
			Roster.seen(handler.getPlayer());
		}));
		// mods that use the Fabric permission API: an admin has every permission
		PermissionEvents.ON_REQUEST.register(new PermissionEvents.OnRequest() {
			@Override
			public <T> T handlePermissionRequest(PermissionContext ctx, PermissionNode<T> node) {
				if (Admins.isAdminUuid(ctx.uuid())) {
					try {
						return node.cast(Boolean.TRUE);
					} catch (IllegalArgumentException e) {
						return null;
					}
				}
				return null;
			}
		});
		GuardConfig.load();
		Admins.load();
		LogPrefs.load();
		Roster.load();
		TrustedIps.load();
		ServerTickEvents.END_SERVER_TICK.register(server -> {
			DebugLog.guard("activity tick", () -> Activity.tick(server.getTickCount(), System.currentTimeMillis()));
			if (server.getTickCount() % 40 == 0) {
				DebugLog.guard("item ids", () -> ItemIds.scan(server));
			}
			if (server.getTickCount() % 1200 == 0) {
				Guard.cleanup();
			}
			if (server.getTickCount() % 20 == 0) {
				if (FabricLoader.getInstance().isModLoaded("grimac")) {
					DebugLog.guard("grim tick", () -> GrimLink.tick(server));
				}
				// test script trigger: file present = test mode on
				DebugLog.guard("menu tags", () -> Menu.syncTags(server, false));
				boolean flag = Files.exists(Guard.testFlag());
				if (flag != Guard.testMode()) {
					Guard.setTestMode(server, flag);
				}
			}
		});
		CommandRegistrationCallback.EVENT.register((d, ctx, sel) -> d.register(Commands.literal("serverguard")
			.requires(src -> src.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER)
				|| src.getPlayer() != null && Access.canMenu(src.getPlayer()))
			.then(Commands.literal("menu").requires(src -> src.getPlayer() != null && Access.canMenu(src.getPlayer())).executes(c -> {
				Menu.open(c.getSource().getPlayerOrException());
				return 1;
			}))
			.then(Commands.literal("log").requires(src -> src.getPlayer() != null && Admins.isAdmin(src.getPlayer()))
				.executes(c -> setLog(c.getSource().getPlayerOrException(), LogPrefs.off(c.getSource().getPlayerOrException().getUUID())))
				.then(Commands.literal("on").executes(c -> setLog(c.getSource().getPlayerOrException(), true)))
				.then(Commands.literal("off").executes(c -> setLog(c.getSource().getPlayerOrException(), false))))
			.then(Commands.literal("grim").requires(Access::unrestricted)
				.executes(c -> {
					c.getSource().sendSuccess(() -> Component.literal("Grim mode: " + Punish.mode()), false);
					return 1;
				})
				.then(Commands.argument("mode", StringArgumentType.word()).suggests((c, b) -> net.minecraft.commands.SharedSuggestionProvider.suggest(java.util.List.of("log", "warn", "ban"), b))
					.executes(c -> setGrimMode(c))))
			.then(Commands.literal("admin").requires(Access::unrestricted)
				.then(Commands.literal("list").executes(c -> {
					java.util.List<String> all = Admins.entries();
					c.getSource().sendSuccess(() -> Component.literal("ServerGuard admins (" + all.size() + "): " + String.join(", ", all)), false);
					return all.size();
				}))
				.then(Commands.literal("reload").executes(c -> {
					Admins.load();
					c.getSource().sendSuccess(() -> Component.literal("Admin list reloaded: " + Admins.size() + " entries"), false);
					return Admins.size();
				}))
				.then(Commands.literal("add").then(Commands.argument("player", StringArgumentType.word()).executes(c -> setAdmin(c, true))))
				.then(Commands.literal("remove").then(Commands.argument("player", StringArgumentType.word()).executes(c -> setAdmin(c, false)))))
			.then(Commands.literal("status").requires(ServerGuard::gamemaster).executes(c -> {
				c.getSource().sendSuccess(() -> Component.literal(Guard.status()), false);
				return 1;
			}))
			.then(Commands.literal("testmode").requires(ServerGuard::gamemaster)
				.then(Commands.literal("on").executes(c -> {
					Guard.setTestMode(c.getSource().getServer(), true);
					return 1;
				}))
				.then(Commands.literal("off").executes(c -> {
					Guard.setTestMode(c.getSource().getServer(), false);
					return 1;
				})))
			.then(Commands.literal("reset").requires(ServerGuard::gamemaster).executes(c -> {
				Guard.reset();
				c.getSource().sendSuccess(() -> Component.literal("Temp blocks and lockdown cleared"), true);
				return 1;
			}))));
		DebugLog.debug("Started, config: " + new com.google.gson.Gson().toJson(GuardConfig.get()));
		LOGGER.info("ServerGuard active");
	}
}
