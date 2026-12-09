package dev.lum0s36.serverguard.test;

import com.mojang.blaze3d.platform.InputConstants;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.events.ContainerEventHandler;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.common.ServerboundCustomClickActionPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.players.NameAndId;
import net.minecraft.server.players.UserWhiteListEntry;

/**
 * Rights of the menu on a dedicated server: no entry without rights, forged clicks do nothing, the
 * entry follows op/deop, the log goes to admins only, admins are protected from operators.
 */
public final class AccessTest implements FabricClientGameTest {
	private static void check(boolean ok, String what) {
		if (!ok) {
			throw new AssertionError(what);
		}
	}

	private static void collect(GuiEventListener l, List<AbstractWidget> out) {
		if (l instanceof AbstractWidget w) {
			out.add(w);
		}
		if (l instanceof ContainerEventHandler c) {
			for (GuiEventListener child : c.children()) {
				collect(child, out);
			}
		}
	}

	private static int[] find(ClientGameTestContext ctx, String label) {
		return ctx.computeOnClient(mc -> {
			if (mc.gui.screen() == null) {
				return null;
			}
			double scale = mc.getWindow().getGuiScale();
			List<AbstractWidget> all = new ArrayList<>();
			collect(mc.gui.screen(), all);
			for (AbstractWidget w : all) {
				if (w instanceof AbstractButton && w.visible && w.getMessage().getString().contains(label)) {
					return new int[] {(int) ((w.getX() + w.getWidth() / 2.0) * scale), (int) ((w.getY() + w.getHeight() / 2.0) * scale)};
				}
			}
			return null;
		});
	}

	private static void click(ClientGameTestContext ctx, String label) {
		int[] at = find(ctx, label);
		check(at != null, "no button '" + label + "'");
		ctx.getInput().setCursorPos(at[0], at[1]);
		ctx.waitTicks(2);
		ctx.getInput().pressMouse(1);
		ctx.waitTicks(10);
	}

	/** Open the pause menu, report whether the ServerGuard entry is there, leave with ESC. */
	private static boolean entryVisible(ClientGameTestContext ctx, String shot) {
		ctx.getInput().pressKey(InputConstants.KEY_ESCAPE);
		ctx.waitTicks(5);
		check(ctx.computeOnClient(mc -> mc.gui.screen() instanceof PauseScreen), "ESC must open the pause menu");
		ctx.runOnClient(mc -> mc.gui.toastManager().clear());
		if (shot != null) {
			ctx.takeScreenshot(shot);
		}
		boolean seen = find(ctx, "ServerGuard") != null;
		ctx.getInput().pressKey(InputConstants.KEY_ESCAPE);
		ctx.waitTicks(5);
		return seen;
	}

	@SuppressWarnings("unchecked")
	private static String chat(ClientGameTestContext ctx) throws ReflectiveOperationException {
		return ctx.computeOnClient(mc -> {
			Field f = mc.gui.hud.getChat().getClass().getDeclaredField("allMessages");
			f.setAccessible(true);
			StringBuilder sb = new StringBuilder();
			for (Object m : (List<Object>) f.get(mc.gui.hud.getChat())) {
				Object content = m.getClass().getMethod("content").invoke(m);
				sb.append(content).append('\n');
			}
			return sb.toString();
		});
	}

	private static void writeAdmins(UUID... ids) throws IOException {
		Path file = FabricLoader.getInstance().getConfigDir().resolve("serverguard-admins.json");
		StringBuilder sb = new StringBuilder("{\"admins\":[");
		for (int i = 0; i < ids.length; i++) {
			sb.append(i > 0 ? "," : "").append('"').append(ids[i]).append('"');
		}
		Files.writeString(file, sb.append("]}").toString());
	}

	@Override
	public void runTest(ClientGameTestContext ctx) {
		try {
			run(ctx);
		} catch (ReflectiveOperationException e) {
			throw new AssertionError(e);
		}
	}

	private void run(ClientGameTestContext ctx) throws ReflectiveOperationException {
		try (TestDedicatedServerContext server = ctx.worldBuilder().createServer()) {
			try (TestDedicatedServerConnection conn = server.connect()) {
				UUID me = ctx.computeOnClient(mc -> mc.player.getUUID());
				NameAndId alice = NameAndId.createOffline("Alice");
				server.runOnServer(s -> s.getPlayerList().getWhiteList().add(new UserWhiteListEntry(alice)));
				ctx.waitTicks(60);

				// 1. no rights: no entry, a forged click does nothing
				check(!entryVisible(ctx, "pause_plain"), "a player without rights must not see the ServerGuard entry");
				CompoundTag payload = new CompoundTag();
				payload.putString("id", alice.id().toString());
				payload.putString("reason", "forged");
				ctx.runOnClient(mc -> mc.getConnection().send(new ServerboundCustomClickActionPacket(
					Identifier.fromNamespaceAndPath("serverguard", "do_ban"), Optional.of(payload))));
				ctx.waitTicks(20);
				boolean banned = server.computeOnServer(s -> s.getPlayerList().getBans().isBanned(alice));
				System.out.println("[ACCESSTEST] forged ban applied: " + banned);
				check(!banned, "a forged click without rights must not ban anybody");

				// 2. operator level 4: entry appears, deop removes it again
				server.runOnServer(s -> s.getPlayerList().op(new NameAndId(s.getPlayerList().getPlayers().get(0).getGameProfile())));
				ctx.waitTicks(40);
				check(entryVisible(ctx, null), "level-4 operator must see the entry");
				server.runOnServer(s -> s.getPlayerList().deop(new NameAndId(s.getPlayerList().getPlayers().get(0).getGameProfile())));
				ctx.waitTicks(40);
				check(!entryVisible(ctx, null), "the entry must disappear after deop");

				// 3. operator level 4 does not get the log in chat
				server.runOnServer(s -> s.getPlayerList().op(new NameAndId(s.getPlayerList().getPlayers().get(0).getGameProfile())));
				ctx.waitTicks(40);
				ctx.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(true));
				ctx.runOnClient(mc -> mc.player.connection.sendCommand("list"));
				ctx.waitTicks(20);
				String opChat = chat(ctx);
				System.out.println("[ACCESSTEST] op4 chat has [SG]: " + opChat.contains("[SG]"));
				check(!opChat.contains("[SG]"), "an operator of level 4 must not receive the server log");

				// 4. operators of level 4 see an admin disguised as operator level 4
				try {
					writeAdmins(alice.id());
				} catch (IOException e) {
					throw new AssertionError(e);
				}
				server.runOnServer(s -> dev.lum0s36.serverguard.Admins.load());
				ctx.getInput().pressKey(InputConstants.KEY_ESCAPE);
				ctx.waitTicks(5);
				click(ctx, "ServerGuard");
				click(ctx, "Players");
				ctx.takeScreenshot("player_admin_hidden");
				check(find(ctx, "Alice [OP 4]") != null && find(ctx, "ADMIN") == null, "an operator sees an admin only as an ordinary operator of level 4");
				// ESC in a sub-list is its Back button, so leave every dialog and the pause menu
				while (ctx.computeOnClient(mc -> mc.gui.screen() != null)) {
					ctx.getInput().pressKey(InputConstants.KEY_ESCAPE);
					ctx.waitTicks(5);
				}

				// 5. admin without operator rights: entry, log in chat
				try {
					writeAdmins(me);
				} catch (IOException e) {
					throw new AssertionError(e);
				}
				server.runOnServer(s -> {
					dev.lum0s36.serverguard.Admins.load();
					s.getPlayerList().deop(new NameAndId(s.getPlayerList().getPlayers().get(0).getGameProfile()));
				});
				ctx.waitTicks(40);
				check(entryVisible(ctx, "pause_admin"), "an admin must see the entry without being an operator");
				ctx.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(true));
				ctx.runOnClient(mc -> mc.player.connection.sendCommand("list"));
				ctx.waitTicks(20);
				ctx.runOnClient(mc -> mc.gui.toastManager().clear());
				String adminChat = chat(ctx);
				System.out.println("[ACCESSTEST] admin chat: " + adminChat.replace('\n', '|'));
				check(adminChat.contains("[SG]") && adminChat.contains("CMD"), "an admin must receive the server log in chat");
				ctx.takeScreenshot("admin_chat");

				// 6. only an admin gets the rank buttons: OP 1-4, ADMIN, Deop on the details of a player
				ctx.getInput().pressKey(InputConstants.KEY_ESCAPE);
				ctx.waitTicks(5);
				click(ctx, "ServerGuard");
				click(ctx, "Players");
				click(ctx, "Alice");
				ctx.getInput().setCursorPos(ctx.computeOnClient(mc -> mc.getWindow().getWidth() / 2), ctx.computeOnClient(mc -> mc.getWindow().getHeight() / 2));
				ctx.waitTicks(2);
				ctx.getInput().scroll(-20);
				ctx.waitTicks(5);
				ctx.takeScreenshot("admin_rank_buttons");
				check(find(ctx, "OP 1") != null && find(ctx, "ADMIN") != null, "an admin must see the rank buttons");
				click(ctx, "OP 2");
				click(ctx, "OK");
				int level = server.computeOnServer(s -> s.getPlayerList().getOps().get(alice).permissions().level().id());
				check(level == 2, "OP 2 must make Alice operator level 2");
				ctx.takeScreenshot("admin_rank_done");
				System.out.println("[ACCESSTEST] done");
			}
		}
	}
}
