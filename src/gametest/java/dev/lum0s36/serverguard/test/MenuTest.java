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

	/** Position of the n-th (0-based) button whose text equals the label, in screen order. */
	private static int[] findNth(ClientGameTestContext ctx, String label, int n) {
		return ctx.computeOnClient(mc -> {
			double scale = mc.getWindow().getGuiScale();
			List<AbstractWidget> all = new ArrayList<>();
			collect(mc.gui.screen(), all);
			int seen = 0;
			for (AbstractWidget w : all) {
				if (w instanceof AbstractButton && w.visible && w.getMessage().getString().equals(label) && seen++ == n) {
					return new int[] {(int) ((w.getX() + w.getWidth() / 2.0) * scale), (int) ((w.getY() + w.getHeight() / 2.0) * scale)};
				}
			}
			return null;
		});
	}

	private static void clickNth(ClientGameTestContext ctx, String label, int n) {
		int[] at = findNth(ctx, label, n);
		check(at != null, "no widget #" + n + " with text '" + label + "'");
		ctx.getInput().setCursorPos(at[0], at[1]);
		ctx.waitTicks(2);
		ctx.getInput().pressMouse(1);
		ctx.waitTicks(10);
	}

	/** Click into the first text field of the screen and type. */
	private static void typeInField(ClientGameTestContext ctx, String text) {
		int[] at = ctx.computeOnClient(mc -> {
			double scale = mc.getWindow().getGuiScale();
			List<AbstractWidget> all = new ArrayList<>();
			collect(mc.gui.screen(), all);
			for (AbstractWidget w : all) {
				if (w instanceof net.minecraft.client.gui.components.EditBox) {
					return new int[] {(int) ((w.getX() + w.getWidth() / 2.0) * scale), (int) ((w.getY() + w.getHeight() / 2.0) * scale)};
				}
			}
			return null;
		});
		check(at != null, "no text field on the screen");
		ctx.getInput().setCursorPos(at[0], at[1]);
		ctx.waitTicks(2);
		ctx.getInput().pressMouse(1);
		ctx.waitTicks(3);
		ctx.getInput().typeChars(text);
		ctx.waitTicks(3);
	}

	private static void click(ClientGameTestContext ctx, String label) {
		int[] at = find(ctx, label);
		check(at != null, "no widget with text '" + label + "' on the current screen");
		ctx.getInput().setCursorPos(at[0], at[1]);
		ctx.waitTicks(2);
		ctx.getInput().pressMouse(1);
		ctx.waitTicks(10);
	}

	/** Long dialogs scroll: bring the buttons at the end into view. */
	private static void scrollDown(ClientGameTestContext ctx) {
		ctx.getInput().setCursorPos(ctx.computeOnClient(mc -> mc.getWindow().getWidth() / 2), ctx.computeOnClient(mc -> mc.getWindow().getHeight() / 2));
		ctx.waitTicks(2);
		ctx.getInput().scroll(-20);
		ctx.waitTicks(5);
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

				// your own details have no action buttons; the dialog must still be sent
				click(ctx, "Player0");
				ctx.takeScreenshot("menu_player_self");
				check(ctx.computeOnClient(mc -> mc.gui.screen() instanceof DialogScreen<?> && mc.getConnection() != null), "own details must open and keep the connection");
				click(ctx, "Back");
				click(ctx, "Alice");
				ctx.takeScreenshot("menu_player_alice");
				check(find(ctx, "Permanent (5 years)") != null, "the ban duration must default to permanent (5 years)");
				click(ctx, "Ban duration");
				ctx.takeScreenshot("menu_duration_1h");
				check(find(ctx, "1 hour") != null, "the duration button must cycle on from permanent to 1 hour");
				scrollDown(ctx);
				ctx.takeScreenshot("menu_player_alice_buttons");
				click(ctx, "Ban");
				ctx.takeScreenshot("menu_confirm_ban");
				click(ctx, "Ban");
				ctx.waitTicks(10);
				ctx.takeScreenshot("menu_banned");
				boolean banned = server.computeOnServer(s -> s.getPlayerList().getBans().isBanned(alice));
				System.out.println("[MENUTEST] Alice banned: " + banned);
				check(banned, "Alice must be banned after confirming");
				check(!server.computeOnServer(s -> s.getPlayerList().getWhiteList().isWhiteListed(alice)), "a ban must take the player off the whitelist");
				long left = server.computeOnServer(s -> s.getPlayerList().getBans().get(alice).getExpires().getTime() - System.currentTimeMillis());
				System.out.println("[MENUTEST] Alice ban runs for ms: " + left);
				check(left > 55 * 60_000L && left <= 60 * 60_000L, "a 1 hour ban must expire in about one hour");

				// the ban shows its details in the name ban list, with an Unban button next to the name
				click(ctx, "OK");
				click(ctx, "Back");
				click(ctx, "Name bans");
				ctx.takeScreenshot("menu_name_bans");
				check(find(ctx, "Unban") != null, "the name ban list must have an Unban button per entry");
				click(ctx, "Alice");
				ctx.takeScreenshot("menu_ban_details");
				click(ctx, "Back");
				click(ctx, "Back");
				click(ctx, "Players");
				check(find(ctx, "Alice") == null, "a banned player is not in the player list");
				ctx.takeScreenshot("menu_players_disabled");

				// search: the banned player shows up once, as a ban entry with Unban
				click(ctx, "Back");
				click(ctx, "Search");
				ctx.takeScreenshot("menu_search_form");
				typeInField(ctx, "ali");
				click(ctx, "Search");
				ctx.takeScreenshot("menu_search_banned");
				check(find(ctx, "Unban") != null, "a banned player must show Unban in the search result");
				check(findNth(ctx, "Unban", 1) == null && find(ctx, "Alice") != null, "the player must appear once");
				click(ctx, "Unban");
				click(ctx, "Unban");
				ctx.takeScreenshot("menu_search_unbanned");
				click(ctx, "OK");
				ctx.takeScreenshot("menu_search_after_unban");
				check(find(ctx, "Unban") == null && find(ctx, "Ban") != null, "after the unban the result must be a normal player row");
				boolean stillBanned = server.computeOnServer(s -> s.getPlayerList().getBans().isBanned(alice));
				check(!stillBanned, "Alice must be unbanned");
				click(ctx, "Search again");
				click(ctx, "Back");
				click(ctx, "Players");

				// the input line of the ban list finds players the server does not know and bans them
				click(ctx, "Back");
				click(ctx, "Name bans");
				ctx.takeScreenshot("menu_namebans_input");
				typeInField(ctx, "Zed");
				click(ctx, "Search");
				ctx.takeScreenshot("menu_search_unknown");
				click(ctx, "Ban");
				ctx.takeScreenshot("menu_ban_unknown_confirm");
				click(ctx, "Ban");
				ctx.takeScreenshot("menu_ban_unknown_done");
				NameAndId zed = NameAndId.createOffline("Zed");
				check(server.computeOnServer(s -> s.getPlayerList().getBans().isBanned(zed)), "a name the server does not know must be bannable from the search");
				click(ctx, "OK");
				click(ctx, "Search again");
				click(ctx, "Back");
				click(ctx, "Players");

				// whitelist: add on top with an input, remove per entry (also in the player list)
				ctx.takeScreenshot("menu_players_wl");
				click(ctx, "Back");
				click(ctx, "Whitelist");
				ctx.takeScreenshot("menu_whitelist");
				typeInField(ctx, "Carol");
				click(ctx, "Whitelist add");
				ctx.takeScreenshot("menu_whitelist_added");
				NameAndId carol = NameAndId.createOffline("Carol");
				check(server.computeOnServer(s -> s.getPlayerList().getWhiteList().isWhiteListed(carol)), "Whitelist add must whitelist Carol");
				click(ctx, "OK");
				ctx.takeScreenshot("menu_whitelist_list");
				clickNth(ctx, "Remove", 1);
				ctx.takeScreenshot("menu_whitelist_removed");
				check(!server.computeOnServer(s -> s.getPlayerList().getWhiteList().isWhiteListed(carol)), "WL remove must take Carol off the whitelist");
				click(ctx, "OK");
				ctx.getInput().pressKey(InputConstants.KEY_ESCAPE);
				ctx.waitTicks(5);
				click(ctx, "Players");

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
				check(find(ctx, "Vergessen") != null, "the menu must be German when the client language is German");

				ctx.takeScreenshot("de_confirm_ban");
				ctx.runOnClient(mc -> {
					mc.options.languageCode = "en_us";
					mc.getLanguageManager().setSelected("en_us");
					mc.options.broadcastOptions();
					mc.reloadResourcePacks();
				});
				ctx.waitTicks(80);

				// Forget removes an offline player from the list, after a confirmation
				while (ctx.computeOnClient(mc -> mc.gui.screen() != null)) {
					ctx.getInput().pressKey(InputConstants.KEY_ESCAPE);
					ctx.waitTicks(5);
				}
				pause(ctx);
				click(ctx, "ServerGuard");
				click(ctx, "Players");
				clickNth(ctx, "Forget", 2);
				ctx.takeScreenshot("menu_forget_confirm");
				click(ctx, "Forget");
				ctx.takeScreenshot("menu_forgotten");
				click(ctx, "OK");
				check(find(ctx, "Bob") == null, "a forgotten player must leave the list");

				System.out.println("[MENUTEST] me=" + me + " done");
			}
		}
	}
}
