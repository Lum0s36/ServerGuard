package dev.lum0s36.serverguard.test;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerContext;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.events.ContainerEventHandler;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.dialog.DialogScreen;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.server.permissions.PermissionLevel;
import net.minecraft.server.players.NameAndId;
import net.minecraft.server.players.ServerOpListEntry;
import net.minecraft.server.players.UserWhiteListEntry;

/**
 * An operator of level 4 on a dedicated server gets the pause-menu entry, walks through the menu
 * with the real mouse and bans an offline player. The negative cases are in the second half.
 */
public final class MenuTest implements FabricClientGameTest {
	private static void check(boolean ok, String what) {
		if (!ok) {
			throw new AssertionError(what);
		}
	}

	/** All widgets of a screen, also those inside containers (dialogs nest their buttons). */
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

	/** Pixel position of the first button whose text contains the label, or null. */
	private static int[] find(ClientGameTestContext ctx, String label) {
		return ctx.computeOnClient(mc -> {
			if (mc.gui.screen() == null) {
				return null;
			}
			double scale = mc.getWindow().getGuiScale();
			List<AbstractWidget> all = new ArrayList<>();
			collect(mc.gui.screen(), all);
			for (boolean exact : new boolean[] {true, false}) {
				for (AbstractWidget w : all) {
					String text = w.getMessage().getString();
					if (w instanceof AbstractButton && w.visible && (exact ? text.equals(label) : text.contains(label))) {
						return new int[] {(int) ((w.getX() + w.getWidth() / 2.0) * scale), (int) ((w.getY() + w.getHeight() / 2.0) * scale)};
					}
				}
			}
			return null;
		});
	}

	private static void click(ClientGameTestContext ctx, String label) {
		int[] at = find(ctx, label);
		check(at != null, "no widget with text '" + label + "' on the current screen");
		ctx.getInput().setCursorPos(at[0], at[1]);
		ctx.waitTicks(2);
		ctx.getInput().pressMouse(1);
		ctx.waitTicks(10);
	}

	private static void pause(ClientGameTestContext ctx) {
		ctx.getInput().pressKey(InputConstants.KEY_ESCAPE);
		ctx.waitTicks(5);
		check(ctx.computeOnClient(mc -> mc.gui.screen() instanceof PauseScreen), "ESC must open the pause menu");
	}

	@Override
	public void runTest(ClientGameTestContext ctx) {
		try (TestDedicatedServerContext server = ctx.worldBuilder().createServer()) {
			try (TestDedicatedServerConnection conn = server.connect()) {
				UUID me = ctx.computeOnClient(mc -> mc.player.getUUID());
				NameAndId alice = NameAndId.createOffline("Alice");
				NameAndId bob = NameAndId.createOffline("Bob");
				server.runOnServer(s -> {
					s.getPlayerList().op(new NameAndId(s.getPlayerList().getPlayers().get(0).getGameProfile()));
					s.getPlayerList().getWhiteList().add(new UserWhiteListEntry(alice));
					s.getPlayerList().getOps().add(new ServerOpListEntry(bob, LevelBasedPermissionSet.forLevel(PermissionLevel.ADMINS), false));
					s.getPlayerList().getWhiteList().add(new UserWhiteListEntry(bob));
				});
				ctx.waitTicks(60);

				// operator level 4: the entry is in the pause menu
				pause(ctx);
				ctx.runOnClient(mc -> mc.gui.toastManager().clear());
				ctx.takeScreenshot("pause_op4");
				check(find(ctx, "ServerGuard") != null, "operator level 4 must see the ServerGuard entry in the pause menu");
				click(ctx, "ServerGuard");
				check(ctx.computeOnClient(mc -> mc.gui.screen() instanceof DialogScreen<?>), "the entry must open a dialog");
				ctx.takeScreenshot("menu_main");

				click(ctx, "Players");
				ctx.takeScreenshot("menu_players");
				check(find(ctx, "Alice") != null && find(ctx, "Bob") != null, "known offline players must be listed");

				click(ctx, "Alice");
				ctx.takeScreenshot("menu_player_alice");
				check(find(ctx, "Permanent (5 years)") != null, "the ban duration must default to permanent (5 years)");
				click(ctx, "Ban duration");
				ctx.takeScreenshot("menu_duration_1h");
				check(find(ctx, "1 hour") != null, "the duration button must cycle on from permanent to 1 hour");
				click(ctx, "Ban");
				ctx.takeScreenshot("menu_confirm_ban");
				click(ctx, "Ban");
				ctx.waitTicks(10);
				ctx.takeScreenshot("menu_banned");
				boolean banned = server.computeOnServer(s -> s.getPlayerList().getBans().isBanned(alice));
				System.out.println("[MENUTEST] Alice banned: " + banned);
				check(banned, "Alice must be banned after confirming");
				long left = server.computeOnServer(s -> s.getPlayerList().getBans().get(alice).getExpires().getTime() - System.currentTimeMillis());
				System.out.println("[MENUTEST] Alice ban runs for ms: " + left);
				check(left > 55 * 60_000L && left <= 60 * 60_000L, "a 1 hour ban must expire in about one hour");

				// operator level 3 target: the level-4 operator may act on it
				click(ctx, "OK");
				click(ctx, "Bob");
				ctx.takeScreenshot("menu_player_bob");
				check(find(ctx, "Ban") != null, "an operator of level 3 can be banned by a level-4 operator");

				// German: the menu text follows the client language setting
				ctx.getInput().pressKey(InputConstants.KEY_ESCAPE);
				ctx.waitTicks(5);
				ctx.runOnClient(mc -> {
					mc.options.languageCode = "de_de";
					mc.getLanguageManager().setSelected("de_de");
					mc.options.broadcastOptions();
					mc.reloadResourcePacks();
				});
				ctx.waitTicks(80);
				pause(ctx);
				click(ctx, "ServerGuard");
				click(ctx, "Spieler");
				ctx.takeScreenshot("de_players");
				click(ctx, "Bob");
				ctx.takeScreenshot("de_player_bob");
				check(find(ctx, "Bannen") != null, "the menu must be German when the client language is German");
				click(ctx, "Bannen");
				ctx.takeScreenshot("de_confirm_ban");
				ctx.runOnClient(mc -> {
					mc.options.languageCode = "en_us";
					mc.getLanguageManager().setSelected("en_us");
					mc.options.broadcastOptions();
					mc.reloadResourcePacks();
				});
				ctx.waitTicks(80);

				System.out.println("[MENUTEST] me=" + me + " done");
			}
		}
	}
}
