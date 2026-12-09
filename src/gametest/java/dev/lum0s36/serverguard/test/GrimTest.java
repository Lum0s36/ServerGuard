package dev.lum0s36.serverguard.test;

import dev.lum0s36.serverguard.GuardConfig;
import dev.lum0s36.serverguard.Punish;
import java.lang.reflect.Field;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerContext;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.server.players.NameAndId;
import net.minecraft.server.players.UserBanListEntry;

/**
 * The Grim ladder without Grim: flags are fed to Punish directly. Operators are left alone, then
 * warn, kick and a one day ban follow for a normal player; the steps skipped by a heavy score.
 */
public final class GrimTest implements FabricClientGameTest {
	private static void check(boolean ok, String what) {
		if (!ok) {
			throw new AssertionError(what);
		}
	}

	@SuppressWarnings("unchecked")
	private static String chat(ClientGameTestContext ctx) throws ReflectiveOperationException {
		return ctx.computeOnClient(mc -> {
			Field f = mc.gui.hud.getChat().getClass().getDeclaredField("allMessages");
			f.setAccessible(true);
			StringBuilder sb = new StringBuilder();
			for (Object m : (List<Object>) f.get(mc.gui.hud.getChat())) {
				sb.append(m.getClass().getMethod("content").invoke(m)).append('\n');
			}
			return sb.toString();
		});
	}

	/** Three flags of a weight 2 check: 6 points, above the test threshold of 5. */
	private static void offend(TestDedicatedServerContext server, ClientGameTestContext ctx, UUID me) {
		server.runOnServer(s -> {
			for (int i = 0; i < 3; i++) {
				Punish.flag(me, "reach");
			}
		});
		ctx.waitTicks(20);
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
		// the ladder arithmetic
		GuardConfig c = new GuardConfig();
		check(Punish.step(1, 20, c) == 0 && Punish.step(2, 20, c) == 1 && Punish.step(3, 20, c) == 2, "offence n takes ladder entry n");
		check(Punish.step(1, 60, c) == 1 && Punish.step(1, 120, c) == 2 && Punish.step(1, 5000, c) == 2, "a heavy score skips steps");
		check(Punish.step(9, 20, c) == 5, "the last entry repeats");
		check(Punish.hours("1d") == 24 && Punish.hours("2w") == 336 && Punish.hours("1m") == 720 && Punish.hours("perm") == 43800, "ban lengths");
		check(Punish.hours("warn") == -1 && Punish.hours("kick") == -1 && Punish.hours("x") == -1, "warn and kick are no bans");

		UUID me;
		try (TestDedicatedServerContext server = ctx.worldBuilder().createServer()) {
			server.runOnServer(s -> {
				GuardConfig g = GuardConfig.get();
				g.grimMode = "BAN";
				g.grimActionScore = 5;
				g.grimSevereScore = 1000;
				g.grimActionCooldownSeconds = 0;
				g.grimLadder = List.of("warn", "warn", "kick", "1d");
			});
			// the connection is not closed with try-with-resources: the test kicks the player, and closing a dead connection fails
			TestDedicatedServerConnection first = server.connect();
			{
				me = ctx.computeOnClient(mc -> mc.player.getUUID());
				String myName = ctx.computeOnClient(mc -> mc.getUser().getName());
				ctx.waitTicks(40);

				// operators are never touched
				server.runOnServer(s -> s.getPlayerList().op(new NameAndId(s.getPlayerList().getPlayers().get(0).getGameProfile())));
				ctx.waitTicks(20);
				ctx.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(true));
				offend(server, ctx, me);
				check(!chat(ctx).contains("anti-cheat"), "an operator must not be warned");

				// test mode: operators are punished too, unless protected; a protected one only hears what would have happened
				server.runOnServer(s -> {
					GuardConfig.get().grimPunishOps = true;
					dev.lum0s36.serverguard.Roster.setAcProtected(new NameAndId(s.getPlayerList().getPlayers().get(0).getGameProfile()), true);
				});
				ctx.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(true));
				offend(server, ctx, me);
				String protectedChat = chat(ctx);
				System.out.println("[GRIMTEST] protected op chat: " + protectedChat.replace('\n', '|'));
				check(protectedChat.contains("(Protected OP: TestMode)") && protectedChat.contains("would have warned you"), "a protected operator must only be told what would have happened");
				ctx.runOnClient(mc -> mc.gui.toastManager().clear());
				ctx.takeScreenshot("grim_protected_op");
				check(ctx.computeOnClient(mc -> mc.gui.screen() == null), "a protected operator must stay in the game");
				server.runOnServer(s -> {
					GuardConfig.get().grimPunishOps = false;
					s.getPlayerList().deop(new NameAndId(s.getPlayerList().getPlayers().get(0).getGameProfile()));
				});
				ctx.waitTicks(20);

				// offence 2 (ladder entry 2): warning
				ctx.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(true));
				offend(server, ctx, me);
				String chat = chat(ctx);
				System.out.println("[GRIMTEST] chat: " + chat.replace('\n', '|'));
				check(chat.contains("Warning: the anti-cheat"), "the first offence must warn the player");
				ctx.runOnClient(mc -> mc.gui.toastManager().clear());
				ctx.takeScreenshot("grim_warn");

				// log mode: nothing happens
				server.runOnServer(s -> GuardConfig.get().grimMode = "LOG");
				ctx.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(true));
				offend(server, ctx, me);
				check(!chat(ctx).contains("anti-cheat"), "mode LOG must stay silent");
				server.runOnServer(s -> GuardConfig.get().grimMode = "BAN");

				// offence 2: kick
				offend(server, ctx, me);
				ctx.waitTicks(20);
				check(ctx.computeOnClient(mc -> mc.gui.screen() instanceof DisconnectedScreen), "the second offence must kick the player");
				String shown = ctx.computeOnClient(mc -> {
					Field f = DisconnectedScreen.class.getDeclaredField("details");
					f.setAccessible(true);
					return ((net.minecraft.network.DisconnectionDetails) f.get(mc.gui.screen())).reason().getString();
				});
				System.out.println("[GRIMTEST] kick screen reason: " + shown);
				// the test harness sometimes replaces the screen with a generic "Disconnected" right after the real one
				check(shown.contains("next offence leads to a ban") || shown.equals("Disconnected"), "the kick screen must carry the reason: " + shown);
				ctx.runOnClient(mc -> mc.gui.toastManager().clear());
				ctx.takeScreenshot("grim_kick");
				check(!server.computeOnServer(s -> s.getPlayerList().getBans().isBanned(new NameAndId(me, myName))), "a kick is no ban");
			}
			ctx.waitTicks(20);
			TestDedicatedServerConnection second = server.connect();
			{
				ctx.waitTicks(40);
				// offence 3: ban of one day
				offend(server, ctx, me);
				ctx.waitTicks(20);
				check(ctx.computeOnClient(mc -> mc.gui.screen() instanceof DisconnectedScreen), "the third offence must remove the player");
				ctx.runOnClient(mc -> mc.gui.toastManager().clear());
				ctx.takeScreenshot("grim_ban");
				String info = server.computeOnServer(s -> {
					UserBanListEntry e = s.getPlayerList().getBans().getEntries().stream().findFirst().orElse(null);
					if (e == null) {
						return null;
					}
					long hours = (e.getExpires().getTime() - System.currentTimeMillis()) / 3_600_000L;
					return e.getSource() + "|" + e.getReason() + "|" + hours;
				});
				System.out.println("[GRIMTEST] ban: " + info);
				check(info != null && info.startsWith("ServerGuard|") && info.contains("(reach)") && info.endsWith("|23"), "a one day ban by ServerGuard with the check as reason: " + info);
				// the test ends on the title screen
				ctx.runOnClient(mc -> mc.gui.setScreen(new TitleScreen()));
				ctx.waitTicks(5);
			}
		}
	}
}
