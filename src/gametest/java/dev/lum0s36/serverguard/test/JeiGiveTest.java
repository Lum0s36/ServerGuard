package dev.lum0s36.serverguard.test;

import com.mojang.blaze3d.platform.InputConstants;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.util.List;
import java.util.UUID;
import mezz.jei.common.Internal;
import mezz.jei.common.config.GiveMode;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.item.ItemStack;

/**
 * The real JEI flow on a dedicated server with JEI installed: survival, operator or admin, both feedback
 * gamerules off, JEI cheat mode on. An item taken from the JEI list into the inventory and one put into
 * the hotbar (hover + number key) must both reach the audit log. Needs -PextraMods=<JEI jar>.
 */
public final class JeiGiveTest implements FabricClientGameTest {
	private static void check(boolean ok, String what) {
		if (!ok) {
			throw new AssertionError(what);
		}
	}

	@SuppressWarnings("unchecked")
	private static String chat(ClientGameTestContext ctx) {
		return ctx.computeOnClient(mc -> {
			try {
				Field f = mc.gui.hud.getChat().getClass().getDeclaredField("allMessages");
				f.setAccessible(true);
				StringBuilder sb = new StringBuilder();
				for (Object m : (List<Object>) f.get(mc.gui.hud.getChat())) {
					sb.append(m.getClass().getMethod("content").invoke(m)).append('\n');
				}
				return sb.toString();
			} catch (ReflectiveOperationException e) {
				throw new AssertionError(e);
			}
		});
	}

	private static void setConfig(Object config, String method, Object value) {
		try {
			Object holder = config.getClass().getMethod(method).invoke(config);
			var set = holder.getClass().getMethod("set", Object.class);
			set.setAccessible(true);
			set.invoke(holder, value);
		} catch (ReflectiveOperationException e) {
			throw new AssertionError(e);
		}
	}

	/** Cursor position (window pixels) over a JEI list entry, found by hovering candidate spots. */
	private static int[] findIngredient(ClientGameTestContext ctx) {
		int[] size = ctx.computeOnClient(mc -> new int[] {mc.getWindow().getGuiScaledWidth(), mc.getWindow().getGuiScale()});
		for (int y = 40; y < 200; y += 18) {
			for (int x = size[0] - 40; x > size[0] - 200; x -= 18) {
				ctx.getInput().setCursorPos(x * size[1], y * size[1]);
				ctx.waitTicks(2);
				boolean hit = ctx.computeOnClient(mc -> Internal.getJeiRuntime().getIngredientListOverlay().getIngredientUnderMouse().isPresent());
				if (hit) {
					return new int[] {x * size[1], y * size[1]};
				}
			}
		}
		throw new AssertionError("no JEI list entry found");
	}

	@Override
	public void runTest(ClientGameTestContext ctx) {
		try (TestDedicatedServerContext server = ctx.worldBuilder().createServer()) {
			try (TestDedicatedServerConnection conn = server.connect()) {
				UUID me = ctx.computeOnClient(mc -> mc.player.getUUID());
				check(server.computeOnServer(s -> FabricLoader.getInstance().isModLoaded("jei")), "JEI must be loaded on the server");
				ctx.waitTicks(60);
				server.runOnServer(s -> {
					ServerPlayer p = s.getPlayerList().getPlayers().get(0);
					s.getPlayerList().op(new NameAndId(p.getGameProfile()));
				});
				server.runCommand("gamemode survival @a");
				server.runCommand("gamerule send_command_feedback false");
				server.runCommand("gamerule log_admin_commands false");
				ctx.waitTicks(20);
				ctx.runOnClient(mc -> {
					var toggles = Internal.getClientToggleState();
					toggles.setCheatItemsEnabled(true);
					toggles.setOverlayEnabled(true);
					// IConfigValue sits in JEI's nested config jar, which is not on the compile classpath: reflection
					var config = Internal.getClientConfigs().getClientConfig();
					setConfig(config, "giveMode", GiveMode.MOUSE_PICKUP);
					setConfig(config, "cheatToHotbarUsingHotkeysEnabled", true);
					mc.gui.setScreen(new InventoryScreen(mc.player));
				});
				ctx.waitTicks(20);
				ctx.runOnClient(mc -> mc.gui.toastManager().clear());

				scenario(ctx, server, "op4", false, me);

				try {
					Files.writeString(FabricLoader.getInstance().getConfigDir().resolve("serverguard-admins.json"), "{\"admins\":[\"" + me + "\"]}");
				} catch (IOException e) {
					throw new AssertionError(e);
				}
				server.runOnServer(s -> dev.lum0s36.serverguard.Admins.load());
				ctx.waitTicks(20);
				scenario(ctx, server, "admin", true, me);
			}
		}
	}

	private static void scenario(ClientGameTestContext ctx, TestDedicatedServerContext server, String label, boolean chatToo, UUID me) {
		ctx.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(true));
		check(ctx.computeOnClient(mc -> mc.gui.screen() instanceof InventoryScreen), label + ": inventory screen must be open");
		check(ctx.computeOnClient(mc -> Internal.getClientToggleState().isCheatItemsEnabled()), label + ": JEI cheat mode must be on");
		int[] at = findIngredient(ctx);
		long before = dev.lum0s36.serverguard.Audit.mark();

		// 1. click the list entry: JEI puts the stack on the cursor, a click on an empty slot drops it into the inventory
		ctx.getInput().setCursorPos(at[0], at[1]);
		ctx.waitTicks(2);
		ctx.getInput().pressMouse(1);
		ctx.waitTicks(20);
		boolean carried = server.computeOnServer(s -> !s.getPlayerList().getPlayers().get(0).containerMenu.getCarried().isEmpty());
		System.out.println("[JEITEST] " + label + " carried on server: " + carried);
		check(carried, label + ": JEI must have given the item (cheat mode permission?)");
		int[] slot = ctx.computeOnClient(mc -> {
			var screen = (InventoryScreen) mc.gui.screen();
			var props = Internal.getJeiRuntime().getScreenHelper().getGuiProperties(screen).orElseThrow();
			var s = screen.getMenu().slots.stream().filter(x -> x.index >= 9 && x.index < 36 && !x.hasItem()).findFirst().orElseThrow();
			double scale = mc.getWindow().getGuiScale();
			return new int[] {(int) ((props.guiLeft() + s.x + 8) * scale), (int) ((props.guiTop() + s.y + 8) * scale)};
		});
		ctx.getInput().setCursorPos(slot[0], slot[1]);
		ctx.waitTicks(2);
		ctx.getInput().pressMouse(1);
		ctx.waitTicks(20);
		boolean inInv = server.computeOnServer(s -> !s.getPlayerList().getPlayers().get(0).getInventory().isEmpty());
		System.out.println("[JEITEST] " + label + " item in inventory: " + inInv);
		check(inInv, label + ": the item must be in the inventory");
		long afterInv = dev.lum0s36.serverguard.Audit.mark();
		System.out.println("[JEITEST] " + label + " audit lines after inventory give: " + (afterInv - before));
		check(afterInv > before, label + ": the inventory give must be audited");

		// 2. hover a list entry and press 1: JEI sets hotbar slot 1
		findIngredient(ctx);
		System.out.println("[JEITEST] " + label + " before hotbar key: hover " + ctx.computeOnClient(mc -> Internal.getJeiRuntime().getIngredientListOverlay().getIngredientUnderMouse().isPresent())
			+ ", cheat " + ctx.computeOnClient(mc -> Internal.getClientToggleState().isCheatItemsEnabled())
			+ ", hotkeys " + ctx.computeOnClient(mc -> {
				try {
					Object h = Internal.getClientConfigs().getClientConfig().getClass().getMethod("cheatToHotbarUsingHotkeysEnabled").invoke(Internal.getClientConfigs().getClientConfig());
					return String.valueOf(h.getClass().getMethod("get").invoke(h));
				} catch (ReflectiveOperationException e) {
					return e.toString();
				}
			}) + ", key " + ctx.computeOnClient(mc -> mc.options.keyHotbarSlots[1].getName() + "/" + mc.options.keyHotbarSlots[1].saveString()));
		ctx.getInput().pressKey(InputConstants.KEY_2);
		ctx.waitTicks(20);
		long afterHotbar = dev.lum0s36.serverguard.Audit.mark();
		ItemStack hot = server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).getInventory().getItem(1).copy());
		System.out.println("[JEITEST] " + label + " hotbar slot 2: " + hot + ", audit lines after hotbar: " + (afterHotbar - afterInv));
		check(!hot.isEmpty(), label + ": JEI must have set the hotbar slot");
		check(afterHotbar > afterInv, label + ": the hotbar give must be audited");
		if (chatToo) {
			String log = chat(ctx);
			System.out.println("[JEITEST] " + label + " chat: " + log.replace('\n', '|'));
			check(log.contains("give_item_stack") && log.contains("set_hotbar_item_stack"), label + ": admin chat must show both JEI lines");
		}
		ctx.runOnClient(mc -> mc.gui.toastManager().clear());
		ctx.takeScreenshot("jei_" + label);
	}
}
