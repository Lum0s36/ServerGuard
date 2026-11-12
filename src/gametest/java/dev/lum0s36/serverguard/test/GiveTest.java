package dev.lum0s36.serverguard.test;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestDedicatedServerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** An operator's /give (what JEI sends too) must show up in the audit log, feedback gamerules off. */
public final class GiveTest implements FabricClientGameTest {
	/** Same id and shape as JEI's give packet, so the test needs no JEI. */
	private record JeiGive(ItemStack itemStack) implements CustomPacketPayload {
		static final Type<JeiGive> TYPE = new Type<>(Identifier.fromNamespaceAndPath("jei", "give_item_stack"));
		static final StreamCodec<RegistryFriendlyByteBuf, JeiGive> CODEC = StreamCodec.composite(ItemStack.STREAM_CODEC, JeiGive::itemStack, JeiGive::new);

		@Override
		public Type<JeiGive> type() {
			return TYPE;
		}
	}

	static {
		PayloadTypeRegistry.serverboundPlay().register(JeiGive.TYPE, JeiGive.CODEC);
		// like JEI: a receiver makes the Fabric API cancel the vanilla handler and re-run it on the server thread
		net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.registerGlobalReceiver(JeiGive.TYPE, (payload, context) -> { });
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

	@Override
	public void runTest(ClientGameTestContext ctx) {
		try (TestDedicatedServerContext server = ctx.worldBuilder().createServer()) {
			try (TestDedicatedServerConnection conn = server.connect()) {
				UUID me = ctx.computeOnClient(mc -> mc.player.getUUID());
				Files.writeString(FabricLoader.getInstance().getConfigDir().resolve("serverguard-admins.json"), "{\"admins\":[\"" + me + "\"]}");
				server.runOnServer(s -> {
					dev.lum0s36.serverguard.Admins.load();
					s.getPlayerList().op(new NameAndId(s.getPlayerList().getPlayers().get(0).getGameProfile()));
				});
				ctx.waitTicks(60);
				ctx.runOnClient(mc -> mc.player.connection.sendCommand("gamerule send_command_feedback false"));
				ctx.runOnClient(mc -> mc.player.connection.sendCommand("gamerule log_admin_commands false"));
				ctx.waitTicks(10);
				ctx.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(true));
				ctx.runOnClient(mc -> mc.player.connection.sendCommand("give @a minecraft:diamond 3"));
				ctx.waitTicks(20);
				String log = chat(ctx);
				System.out.println("[GIVETEST] chat: " + log.replace('\n', '|'));
				boolean seen = log.contains("/give @a minecraft:diamond 3");
				System.out.println("[GIVETEST] give logged: " + seen);
				if (!seen) {
					throw new AssertionError("/give must be audited");
				}
				ctx.runOnClient(mc -> mc.gui.hud.getChat().clearMessages(true));
				ctx.runOnClient(mc -> net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new JeiGive(new ItemStack(Items.NETHERITE_SWORD, 1))));
				ctx.waitTicks(20);
				String jei = chat(ctx);
				System.out.println("[GIVETEST] jei chat: " + jei.replace('\n', '|'));
				if (!jei.contains("via JEI cheat packet give_item_stack: 1x netherite_sword")) {
					throw new AssertionError("a JEI give packet must be audited");
				}
			}
		} catch (IOException e) {
			throw new AssertionError(e);
		}
	}
}
