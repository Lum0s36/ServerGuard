package dev.lum0s36.serverguard.test;

import com.mojang.blaze3d.platform.InputConstants;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Date;
import java.util.Optional;
import java.util.List;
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
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.common.ServerboundCustomClickActionPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.server.permissions.PermissionLevel;
import net.minecraft.server.players.IpBanListEntry;
import net.minecraft.server.players.NameAndId;
import net.minecraft.server.players.ServerOpListEntry;
import net.minecraft.server.players.UserBanListEntry;
import net.minecraft.server.players.UserWhiteListEntry;
import net.minecraft.world.level.GameType;

/**
 * Admin = every permission, hidden from operators; deop only downwards; unban buttons.
 * One client plays all roles in turn (not op / admin / operator level 4).
 */
public final class AdminTest implements FabricClientGameTest {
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
		check(at != null, "no button '" + label + "'");
		ctx.getInput().setCursorPos(at[0], at[1]);
		ctx.waitTicks(2);
		ctx.getInput().pressMouse(1);
		ctx.waitTicks(10);
	}

	private static void esc(ClientGameTestContext ctx) {
		ctx.getInput().pressKey(InputConstants.KEY_ESCAPE);
		ctx.waitTicks(5);
	}

	private static void closeScreens(ClientGameTestContext ctx) {
		for (int i = 0; i < 6 && ctx.computeOnClient(mc -> mc.gui.screen() != null); i++) {
			esc(ctx);
		}
	}

	private static void openPlayers(ClientGameTestContext ctx) {
		closeScreens(ctx);
		esc(ctx);
		click(ctx, "ServerGuard");
		click(ctx, "Players");
	}

	private static void writeAdmins(UUID... ids) {
		StringBuilder sb = new StringBuilder("{\"admins\":[");
		for (int i = 0; i < ids.length; i++) {
			sb.append(i > 0 ? "," : "").append('"').append(ids[i]).append('"');
		}
		try {
			Files.writeString(FabricLoader.getInstance().getConfigDir().resolve("serverguard-admins.json"), sb.append("]}").toString());
		} catch (IOException e) {
			throw new AssertionError(e);
		}
	}

	@SuppressWarnings("unchecked")
	private static String chat(ClientGameTestContext ctx) {
		return ctx.computeOnClient(mc -> {
			try {
				java.lang.reflect.Field f = mc.gui.hud.getChat().getClass().getDeclaredField("allMessages");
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

	private static void cmd(ClientGameTestContext ctx, String command) {
		ctx.runOnClient(mc -> mc.player.connection.sendCommand(command));
		ctx.waitTicks(10);
	}

	@Override
	public void runTest(ClientGameTestContext ctx) {
		try (TestDedicatedServerContext server = ctx.worldBuilder().createServer()) {
			try (TestDedicatedServerConnection conn = server.connect()) {
				UUID me = ctx.computeOnClient(mc -> mc.player.getUUID());
				NameAndId alice = NameAndId.createOffline("Alice");
				NameAndId bob = NameAndId.createOffline("Bob");
				NameAndId carol = NameAndId.createOffline("Carol");
				NameAndId dave = NameAndId.createOffline("Dave");
				NameAndId eve = NameAndId.createOffline("Eve");
				server.runOnServer(s -> {
					var list = s.getPlayerList();
					// the test machine has no internet: let the server resolve these names from its cache
					s.services().nameToIdCache().add(alice);
					s.services().nameToIdCache().add(bob);
					s.services().nameToIdCache().add(carol);
					s.services().nameToIdCache().add(dave);
					s.services().nameToIdCache().add(eve);
					s.getPlayerList().getWhiteList().add(new UserWhiteListEntry(eve));
					s.getPlayerList().getOps().add(new ServerOpListEntry(dave, LevelBasedPermissionSet.forLevel(PermissionLevel.OWNERS), false));
					s.getPlayerList().getWhiteList().add(new UserWhiteListEntry(dave));
					list.getWhiteList().add(new UserWhiteListEntry(alice));
					list.getOps().add(new ServerOpListEntry(bob, LevelBasedPermissionSet.forLevel(PermissionLevel.OWNERS), false));
					list.getOps().add(new ServerOpListEntry(carol, LevelBasedPermissionSet.forLevel(PermissionLevel.ADMINS), false));
					// Alice is an admin and also listed as operator of level 3: an operator must not be able to deop her
					list.getOps().add(new ServerOpListEntry(alice, LevelBasedPermissionSet.forLevel(PermissionLevel.ADMINS), false));
				});
				ctx.waitTicks(40);

				// A: no rights at all: a vanilla op command is refused
				cmd(ctx, "gamemode creative");
				GameType gm = server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).gameMode.getGameModeForPlayer());
				System.out.println("[ADMINTEST] A plain player after /gamemode creative: " + gm);
				check(gm != GameType.CREATIVE, "a player without rights must not change the game mode");

				// B: admin without being an operator: every vanilla command works, operators of any level can be deopped
				writeAdmins(me, alice.id());
				server.runOnServer(s -> dev.lum0s36.serverguard.Admins.load());
				ctx.waitTicks(40);
				cmd(ctx, "gamemode creative");
				gm = server.computeOnServer(s -> s.getPlayerList().getPlayers().get(0).gameMode.getGameModeForPlayer());
				System.out.println("[ADMINTEST] B admin after /gamemode creative: " + gm);
				check(gm == GameType.CREATIVE, "an admin must be able to use vanilla op commands");
				boolean isOp = server.computeOnServer(s -> s.getPlayerList().isOp(new NameAndId(s.getPlayerList().getPlayers().get(0).getGameProfile())));
				check(!isOp, "the admin must not be an operator");
				openPlayers(ctx);
				ctx.takeScreenshot("admin_sees_admins");
				check(find(ctx, "ADMIN") != null, "an admin sees admins marked in the player list");
				click(ctx, "Alice");
				ctx.takeScreenshot("admin_sees_alice_op5");
				closeScreens(ctx);
				cmd(ctx, "deop Bob");
				boolean bobOp = server.computeOnServer(s -> s.getPlayerList().isOp(bob));
				System.out.println("[ADMINTEST] B Bob (level 4) still op after admin /deop: " + bobOp);
				check(!bobOp, "an admin must be able to deop an operator of level 4");
				server.runOnServer(s -> s.getPlayerList().getOps().add(new ServerOpListEntry(bob, LevelBasedPermissionSet.forLevel(PermissionLevel.OWNERS), false)));

				// B2: an admin can also ban the last known address of an offline player, and sees the banned IPs with presumed players
				server.runOnServer(s -> dev.lum0s36.serverguard.Roster.rememberIp(alice.id(), "Alice", "10.1.2.3"));
				openPlayers(ctx);
				click(ctx, "Alice");
				ctx.takeScreenshot("admin_ban_ip_offline");
				check(find(ctx, "Ban IP") != null, "an admin must get Ban IP for an offline player with a known address");
				click(ctx, "Ban IP");
				click(ctx, "Ban IP");
				check(server.computeOnServer(s -> s.getPlayerList().getIpBans().isBanned("10.1.2.3")), "the admin's Ban IP must ban the last known address");
				closeScreens(ctx);
				esc(ctx);
				click(ctx, "ServerGuard");
				click(ctx, "IP-Bans");
				ctx.takeScreenshot("admin_banned_ips");
				check(find(ctx, "10.1.2.3 (Alice)") != null, "an admin sees banned IPs with the presumed player names");
				click(ctx, "10.1.2.3");
				click(ctx, "Remove ban");
				check(!server.computeOnServer(s -> s.getPlayerList().getIpBans().isBanned("10.1.2.3")), "unban from the admin IP list");
				closeScreens(ctx);

				// C: operator of level 4, not admin: deop only downwards, admins are invisible
				writeAdmins(alice.id());
				server.runOnServer(s -> {
					dev.lum0s36.serverguard.Admins.load();
					s.getPlayerList().op(new NameAndId(s.getPlayerList().getPlayers().get(0).getGameProfile()));
					s.getPlayerList().getBans().add(new UserBanListEntry(bob, new Date(), "test", null, "ban list test"));
					s.getPlayerList().getIpBans().add(new IpBanListEntry("10.9.8.7", new Date(), "test", null, "ip ban list test"));
				});
				ctx.waitTicks(40);
				cmd(ctx, "deop Bob");
				check(server.computeOnServer(s -> s.getPlayerList().isOp(bob)), "an operator of level 4 must not deop another one of level 4");
				cmd(ctx, "deop Alice");
				check(server.computeOnServer(s -> s.getPlayerList().isOp(alice)), "an operator must not deop an admin");
				cmd(ctx, "deop Carol");
				boolean carolOp = server.computeOnServer(s -> s.getPlayerList().isOp(carol));
				System.out.println("[ADMINTEST] C Carol (level 3) still op after /deop by level 4: " + carolOp);
				check(!carolOp, "an operator of level 4 must be able to deop one of level 3");
				ctx.takeScreenshot("deop_downwards");

				// IP bans and unbans are for admins only
				cmd(ctx, "ban-ip 10.9.8.9");
				check(!server.computeOnServer(s -> s.getPlayerList().getIpBans().isBanned("10.9.8.9")), "/ban-ip is admin only");
				cmd(ctx, "pardon-ip 10.9.8.7");
				check(server.computeOnServer(s -> s.getPlayerList().getIpBans().isBanned("10.9.8.7")), "/pardon-ip is admin only");
				CompoundTag forged = new CompoundTag();
				forged.putString("kind", "ip");
				forged.putString("target", "10.9.8.7");
				ctx.runOnClient(mc -> mc.getConnection().send(new ServerboundCustomClickActionPacket(
					Identifier.fromNamespaceAndPath("serverguard", "do_unban"), Optional.of(forged))));
				ctx.waitTicks(20);
				check(server.computeOnServer(s -> s.getPlayerList().getIpBans().isBanned("10.9.8.7")), "a forged IP unban click must do nothing");

				// /serverguard admin: console and admins only
				cmd(ctx, "serverguard admin add " + eve.id());
				check(!dev.lum0s36.serverguard.Admins.isAdminUuid(eve.id()), "an operator of level 4 must not be able to make an admin");
				server.runCommand("serverguard admin add " + eve.id());
				ctx.waitTicks(5);
				check(dev.lum0s36.serverguard.Admins.isAdminUuid(eve.id()), "the console must be able to add an admin");
				server.runCommand("serverguard admin remove " + eve.id());
				ctx.waitTicks(5);
				check(!dev.lum0s36.serverguard.Admins.isAdminUuid(eve.id()), "the console must be able to remove an admin");
				check(dev.lum0s36.serverguard.Admins.isAdminUuid(alice.id()), "removing Eve must leave the other admins alone");

				// the same downwards rule for ban (commands)
				cmd(ctx, "ban Dave");
				check(!server.computeOnServer(s -> s.getPlayerList().getBans().isBanned(dave)), "an operator of level 4 must not ban another one");
				cmd(ctx, "ban Alice");
				check(!server.computeOnServer(s -> s.getPlayerList().getBans().isBanned(alice)), "an operator must not ban an admin");
				cmd(ctx, "ban Carol");
				check(server.computeOnServer(s -> s.getPlayerList().getBans().isBanned(carol)), "an operator of level 4 must be able to ban a lower one");
				server.runOnServer(s -> s.getPlayerList().getBans().remove(carol));
				// kick: level 4 may kick an admin, but not an equal operator; level 3 may not kick an admin
				boolean[] rules = server.computeOnServer(s -> new boolean[] {
					dev.lum0s36.serverguard.Hierarchy.allowed(s, 4, alice, true),
					dev.lum0s36.serverguard.Hierarchy.allowed(s, 4, alice, false),
					dev.lum0s36.serverguard.Hierarchy.allowed(s, 4, dave, true),
					dev.lum0s36.serverguard.Hierarchy.allowed(s, 3, alice, true),
					dev.lum0s36.serverguard.Hierarchy.allowed(s, 4, carol, false)});
				System.out.println("[ADMINTEST] C rules kick-admin/ban-admin/kick-equal/op3-kick-admin/ban-lower: " + java.util.Arrays.toString(rules));
				check(rules[0] && !rules[1] && !rules[2] && !rules[3] && rules[4], "kick/ban rank rules");

				openPlayers(ctx);
				ctx.takeScreenshot("op4_player_list");
				check(find(ctx, "Alice [OP 4]") != null, "an operator must see the admin disguised as operator level 4");
				check(find(ctx, "ADMIN") == null, "an operator must not see an admin mark");
				check(find(ctx, "Bob") == null, "a banned player must not be in the player list");
				click(ctx, "Alice");
				ctx.takeScreenshot("op4_sees_admin_as_op4");
				check(find(ctx, "Ban") == null, "no ban button on the admin (looks like an equal operator)");
				click(ctx, "Back");
				click(ctx, "Dave");
				ctx.takeScreenshot("op4_cannot_act_on_op4");
				check(find(ctx, "Ban") == null && find(ctx, "Kick") == null, "no kick or ban buttons for an operator on an equal operator");
				click(ctx, "Back");
				click(ctx, "Eve");
				ctx.takeScreenshot("op4_player_eve");
				check(find(ctx, "Ban") != null && find(ctx, "Ban duration") != null, "an operator of level 4 can ban a lower player and picks the duration");
				check(find(ctx, "Ban IP") == null, "an operator of level 4 gets no Ban IP button");
				closeScreens(ctx);

				// D: unban buttons (name and IP)
				closeScreens(ctx);
				esc(ctx);
				click(ctx, "ServerGuard");
				click(ctx, "Name-Bans");
				ctx.takeScreenshot("namebans_list");
				click(ctx, "Bob");
				ctx.takeScreenshot("unban_confirm");
				click(ctx, "Remove ban");
				boolean stillBanned = server.computeOnServer(s -> s.getPlayerList().getBans().isBanned(bob));
				System.out.println("[ADMINTEST] D Bob still banned: " + stillBanned);
				check(!stillBanned, "the unban button must remove the name ban");
				ctx.takeScreenshot("unban_done");
				click(ctx, "OK");
				closeScreens(ctx);
				esc(ctx);
				click(ctx, "ServerGuard");
				ctx.takeScreenshot("op4_menu_no_ip_bans");
				check(find(ctx, "IP-Bans") == null && find(ctx, "Name-Bans") != null, "an operator of level 4 gets no IP ban list in the menu");
				check(server.computeOnServer(s -> s.getPlayerList().getIpBans().isBanned("10.9.8.7")), "the IP ban must still be there");

				// the unbanned player is back in the player list, marked as recently unbanned
				closeScreens(ctx);
				esc(ctx);
				click(ctx, "ServerGuard");
				click(ctx, "Players");
				ctx.takeScreenshot("recently_unbanned");
				check(find(ctx, "Bob [OP 4] [recently unbanned]") != null, "an unbanned player must be listed with the recently unbanned mark");
				closeScreens(ctx);

				// E: the menu is cut to the operator level: 2 = player list only, 3 = plus ban lists to look at
				server.runOnServer(s -> s.getPlayerList().getBans().add(new UserBanListEntry(carol, new Date(), "test", null, "tier test")));
				// /serverguard status|testmode|reset need operator level 2, the menu is open to level 1
				server.runOnServer(s -> s.getPlayerList().getOps().add(new ServerOpListEntry(
					new NameAndId(s.getPlayerList().getPlayers().get(0).getGameProfile()), LevelBasedPermissionSet.forLevel(PermissionLevel.MODERATORS), false)));
				ctx.waitTicks(40);
				closeScreens(ctx);
				ctx.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(true));
				cmd(ctx, "serverguard status");
				check(!chat(ctx).contains("tracked IPs"), "an operator of level 1 must not use /serverguard status");
				server.runOnServer(s -> s.getPlayerList().getOps().add(new ServerOpListEntry(
					new NameAndId(s.getPlayerList().getPlayers().get(0).getGameProfile()), LevelBasedPermissionSet.forLevel(PermissionLevel.GAMEMASTERS), false)));
				ctx.waitTicks(40);
				closeScreens(ctx);
				ctx.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(true));
				cmd(ctx, "serverguard status");
				check(chat(ctx).contains("tracked IPs"), "an operator of level 2 may use /serverguard status");
				closeScreens(ctx);
				esc(ctx);
				click(ctx, "ServerGuard");
				ctx.takeScreenshot("tier_op2");
				check(find(ctx, "Players") != null && find(ctx, "Name-Bans") == null && find(ctx, "IP-Bans") == null, "an operator of level 2 gets the player list only");
				closeScreens(ctx);
				server.runOnServer(s -> s.getPlayerList().getOps().add(new ServerOpListEntry(
					new NameAndId(s.getPlayerList().getPlayers().get(0).getGameProfile()), LevelBasedPermissionSet.forLevel(PermissionLevel.ADMINS), false)));
				ctx.waitTicks(40);
				esc(ctx);
				click(ctx, "ServerGuard");
				click(ctx, "Name-Bans");
				ctx.takeScreenshot("tier_op3_banlist");
				check(find(ctx, "Carol") == null, "an operator of level 3 only looks at the ban list, no unban button");
				click(ctx, "Back");
				click(ctx, "Players");
				check(find(ctx, "Carol") == null, "a banned player must not be in the player list");
				click(ctx, "Dave");
				check(find(ctx, "Ban") == null && find(ctx, "Kick") == null, "an operator of level 3 has no kick or ban buttons in the menu");
				System.out.println("[ADMINTEST] done");
			}
		}
	}
}
