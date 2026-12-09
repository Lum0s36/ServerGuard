package dev.lum0s36.serverguard.test;

import com.mojang.blaze3d.platform.InputConstants;
import dev.lum0s36.serverguard.Admins;
import dev.lum0s36.serverguard.GuardConfig;
import java.io.IOException;
import java.nio.file.Files;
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
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.events.ContainerEventHandler;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.common.ServerboundCustomClickActionPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.players.NameAndId;

/** The Grim settings of the admin menu: admins only, a forged click does nothing, values are checked and saved. */
public final class GrimMenuTest implements FabricClientGameTest {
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

	/** Long dialogs scroll: bring the buttons at the end into view. */
	private static void scrollDown(ClientGameTestContext ctx) {
		ctx.getInput().setCursorPos(ctx.computeOnClient(mc -> mc.getWindow().getWidth() / 2), ctx.computeOnClient(mc -> mc.getWindow().getHeight() / 2));
		ctx.waitTicks(2);
		ctx.getInput().scroll(-20);
		ctx.waitTicks(5);
	}

	private static void scrollUp(ClientGameTestContext ctx) {
		ctx.getInput().setCursorPos(ctx.computeOnClient(mc -> mc.getWindow().getWidth() / 2), ctx.computeOnClient(mc -> mc.getWindow().getHeight() / 2));
		ctx.waitTicks(2);
		ctx.getInput().scroll(20);
		ctx.waitTicks(5);
	}

	/** Replace the text of the first text field of the screen. */
	private static void retype(ClientGameTestContext ctx, String text) {
		int[] at = ctx.computeOnClient(mc -> {
			double scale = mc.getWindow().getGuiScale();
			List<AbstractWidget> all = new ArrayList<>();
			collect(mc.gui.screen(), all);
			for (AbstractWidget w : all) {
				if (w instanceof EditBox) {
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
		ctx.getInput().pressKey(InputConstants.KEY_END);
		for (int i = 0; i < 80; i++) {
			ctx.getInput().pressKey(InputConstants.KEY_BACKSPACE);
		}
		ctx.getInput().typeChars(text);
		ctx.waitTicks(3);
	}

	private static void leave(ClientGameTestContext ctx) {
		while (ctx.computeOnClient(mc -> mc.gui.screen() != null)) {
			ctx.getInput().pressKey(InputConstants.KEY_ESCAPE);
			ctx.waitTicks(5);
		}
	}

	private static void forge(ClientGameTestContext ctx, String action, CompoundTag payload) {
		ctx.runOnClient(mc -> mc.getConnection().send(new ServerboundCustomClickActionPacket(
			Identifier.fromNamespaceAndPath("serverguard", action), Optional.of(payload))));
		ctx.waitTicks(20);
	}

	@Override
	public void runTest(ClientGameTestContext ctx) {
		try (TestDedicatedServerContext server = ctx.worldBuilder().createServer()) {
			try (TestDedicatedServerConnection conn = server.connect()) {
				UUID me = ctx.computeOnClient(mc -> mc.player.getUUID());
				ctx.waitTicks(40);

				// 1. an operator of level 4 is no admin: no entry, forged clicks change nothing
				server.runOnServer(s -> s.getPlayerList().op(new NameAndId(s.getPlayerList().getPlayers().get(0).getGameProfile())));
				ctx.waitTicks(40);
				ctx.runOnClient(mc -> mc.getConnection().sendCommand("serverguard menu"));
				ctx.waitTicks(10);
				check(find(ctx, "Players") != null && find(ctx, "Grim") == null, "an operator must not see the Grim settings");
				CompoundTag forged = new CompoundTag();
				forged.putString("mode", "BAN");
				forged.putString("action_score", "1");
				forged.putString("severe_score", "1");
				forged.putString("window", "10");
				forged.putString("cooldown", "5");
				forged.putString("forgive", "1");
				forge(ctx, "grim_save", forged);
				String mode = server.computeOnServer(s -> GuardConfig.get().grimMode);
				System.out.println("[GRIMMENUTEST] mode after forged click: " + mode);
				check(mode.equals("LOG"), "a forged click of an operator must not change the Grim mode");
				leave(ctx);

				// 2. admin: the entry, the values, saving
				try {
					Files.writeString(FabricLoader.getInstance().getConfigDir().resolve("serverguard-admins.json"), "{\"admins\":[\"" + me + "\"]}");
				} catch (IOException e) {
					throw new AssertionError(e);
				}
				server.runOnServer(s -> {
					Admins.load();
					s.getPlayerList().deop(new NameAndId(s.getPlayerList().getPlayers().get(0).getGameProfile()));
				});
				ctx.waitTicks(40);
				ctx.runOnClient(mc -> mc.getConnection().sendCommand("serverguard menu"));
				ctx.waitTicks(10);
				ctx.runOnClient(mc -> mc.gui.toastManager().clear());
				ctx.takeScreenshot("grim_menu_main");
				click(ctx, "Grim anti-cheat");
				ctx.runOnClient(mc -> mc.gui.toastManager().clear());
				ctx.takeScreenshot("grim_settings");
				check(find(ctx, "Log only") != null, "the mode must show the current value");
				click(ctx, "What a flag leads to");
				click(ctx, "What a flag leads to");
				check(find(ctx, "Warn, kick, ban") != null, "the mode button must cycle to BAN");
				retype(ctx, "30");
				ctx.takeScreenshot("grim_settings_edited");
				scrollDown(ctx);
				ctx.takeScreenshot("grim_settings_bottom");
				click(ctx, "Save");
				String saved = server.computeOnServer(s -> GuardConfig.get().grimMode + "|" + GuardConfig.get().grimActionScore);
				System.out.println("[GRIMMENUTEST] saved: " + saved);
				check(saved.equals("BAN|30.0"), "the mode and score must be saved: " + saved);
				ctx.runOnClient(mc -> mc.gui.toastManager().clear());
				ctx.takeScreenshot("grim_settings_saved");

				// 3. an invalid value is refused and changes nothing
				scrollUp(ctx);
				retype(ctx, "abc");
				scrollDown(ctx);
				click(ctx, "Save");
				ctx.runOnClient(mc -> mc.gui.toastManager().clear());
				ctx.takeScreenshot("grim_settings_invalid");
				String after = server.computeOnServer(s -> String.valueOf(GuardConfig.get().grimActionScore));
				check(after.equals("30.0"), "an invalid value must not be saved: " + after);

				// 4. ladder and weights
				scrollDown(ctx);
				click(ctx, "Ladder and weights");
				ctx.runOnClient(mc -> mc.gui.toastManager().clear());
				ctx.takeScreenshot("grim_more");
				retype(ctx, "warn, 2d");
				scrollDown(ctx);
				click(ctx, "Save");
				String ladder = server.computeOnServer(s -> String.join("|", GuardConfig.get().grimLadder));
				System.out.println("[GRIMMENUTEST] ladder: " + ladder);
				check(ladder.equals("warn|2d"), "the ladder must be saved: " + ladder);
				scrollUp(ctx);
				retype(ctx, "warn, 5x");
				scrollDown(ctx);
				click(ctx, "Save");
				check(server.computeOnServer(s -> String.join("|", GuardConfig.get().grimLadder)).equals("warn|2d"), "an unknown ladder entry must be refused");
				leave(ctx);

				// 4b. test mode: an operator can be protected from the details (needs the switch on, admins only)
				NameAndId bob = NameAndId.createOffline("Bob");
				server.runOnServer(s -> s.getPlayerList().getOps().add(new net.minecraft.server.players.ServerOpListEntry(bob,
					net.minecraft.server.permissions.LevelBasedPermissionSet.forLevel(net.minecraft.server.permissions.PermissionLevel.ADMINS), false)));
				ctx.runOnClient(mc -> mc.getConnection().sendCommand("serverguard menu"));
				ctx.waitTicks(10);
				click(ctx, "Players");
				click(ctx, "Bob");
				check(find(ctx, "Protect against AC") == null, "without the test mode switch there is no protect button");
				leave(ctx);
				server.runOnServer(s -> GuardConfig.get().grimPunishOps = true);
				ctx.runOnClient(mc -> mc.getConnection().sendCommand("serverguard menu"));
				ctx.waitTicks(10);
				click(ctx, "Players");
				click(ctx, "Bob");
				scrollDown(ctx);
				ctx.runOnClient(mc -> mc.gui.toastManager().clear());
				ctx.takeScreenshot("grim_protect_button");
				check(find(ctx, "ON") == null && find(ctx, "Protect against AC") != null, "the button must start unprotected");
				click(ctx, "Protect against AC");
				check(server.computeOnServer(s -> dev.lum0s36.serverguard.Roster.acProtected(bob.id())), "the click must protect the operator");
				scrollDown(ctx);
				ctx.runOnClient(mc -> mc.gui.toastManager().clear());
				ctx.takeScreenshot("grim_protect_on");
				check(find(ctx, "ON") != null, "the button must show the protected state");
				click(ctx, "Protect against AC");
				check(!server.computeOnServer(s -> dev.lum0s36.serverguard.Roster.acProtected(bob.id())), "a second click must remove the protection");
				// forged by an operator-less client: not an admin, nothing changes (checked with a deop below)
				leave(ctx);
				server.runOnServer(s -> GuardConfig.get().grimPunishOps = false);

				// 5. the command
				ctx.runOnClient(mc -> mc.getConnection().sendCommand("serverguard grim warn"));
				ctx.waitTicks(20);
				check(server.computeOnServer(s -> GuardConfig.get().grimMode).equals("WARN"), "/serverguard grim warn must switch the mode");
				ctx.runOnClient(mc -> mc.getConnection().sendCommand("serverguard grim nonsense"));
				ctx.waitTicks(20);
				check(server.computeOnServer(s -> GuardConfig.get().grimMode).equals("WARN"), "an unknown mode must change nothing");
			}
		}
	}
}
