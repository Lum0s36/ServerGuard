package dev.lum0s36.serverguard;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Per-player summaries for the audit log (server thread only). Creative building is summed up and
 * written once the player was idle for {@link #IDLE_MS}; client-cheat heuristics are counted and
 * reported the same way. Heuristics only hint, they prove nothing.
 */
public final class Activity {
	private static final long IDLE_MS = 30_000L;
	private static final long HELD_MS = 120_000L;
	private static final long UNSURE_MS = 500L;
	private static final long SUSPECT_MAX_MS = 300_000L;
	private static final double BLIND_ANGLE = 35.0;
	private static final int FAST_PLACE_PER_SECOND = 10;
	private static final int MIN_AUTOTOOL = 4;
	private static final int MIN_BLIND = 3;
	private static final int MAX_KINDS = 10;
	private static final int MIN_NOSWING = 3;
	private static final int MIN_MULTI_BREAK = 2;
	private static final int MIN_AIR = 3;
	private static final int MIN_FAR = 2;
	private static final int MIN_MULTI_ACTION = 3;
	private static final int MULTI_PLACE_PER_TICK = 3;
	private static final double FAR_REACH = 6.5;

	private static final Map<UUID, Tracker> TRACKERS = new HashMap<>();

	private Activity() {
	}

	private static final class Tracker {
		final ServerPlayer player;
		final Map<String, int[]> placed = new HashMap<>();
		final Map<String, int[]> broken = new HashMap<>();
		long buildLast;
		long suspectFirst;
		long suspectLast;
		int autoTool;
		int blind;
		int doorBlind;
		int fastPlace;
		int maxPerSecond;
		long rateWindow;
		int rateCount;
		int switchTick = -10;
		int pendingSwing = -1;
		int lastBreakTick = -10;
		BlockPos lastBreakPos = BlockPos.ZERO;
		int placeTick = -10;
		int placeInTick;
		int noSwing;
		int multiBreak;
		int multiPlace;
		int badCursor;
		int airPlace;
		int farUse;
		int multiAction;
		ItemStack switchedFrom = ItemStack.EMPTY;
		String lastEnchantSig = "";
		long lastEnchantAt;
		/** Stacks the creative screen took out of a slot; putting them back is no new item. */
		final List<Held> held = new ArrayList<>();
		final List<Held> unsure = new ArrayList<>();
		final Map<String, int[]> taken = new HashMap<>();
		long takenLast;

		Tracker(ServerPlayer player) {
			this.player = player;
		}
	}

	private record Held(ItemStack stack, long at, int baseline) {
	}

	private static Tracker of(ServerPlayer p) {
		Tracker t = TRACKERS.computeIfAbsent(p.getUUID(), k -> new Tracker(p));
		return t;
	}

	private static boolean on() {
		return GuardConfig.get().auditLog;
	}

	private static boolean creative(ServerPlayer p) {
		return p.hasInfiniteMaterials();
	}

	private static String id(Block b) {
		return BuiltInRegistries.BLOCK.getKey(b).getPath();
	}

	private static void count(Map<String, int[]> m, String key) {
		m.computeIfAbsent(key, k -> new int[1])[0]++;
	}

	/** Block placed by a player (BlockItem.place succeeded). */
	public static void placed(ServerPlayer p, Block block) {
		if (!on()) {
			return;
		}
		long now = System.currentTimeMillis();
		Tracker t = of(p);
		if (creative(p)) {
			count(t.placed, mode(p) + " " + id(block));
			t.buildLast = now;
			return;
		}
		int tick = p.level().getServer().getTickCount();
		if (tick != t.placeTick) {
			t.placeTick = tick;
			t.placeInTick = 0;
		}
		if (++t.placeInTick == MULTI_PLACE_PER_TICK) {
			t.multiPlace++;
			suspect(t, now);
		}
		if (now - t.rateWindow >= 1000L) {
			t.rateWindow = now;
			t.rateCount = 0;
		}
		if (++t.rateCount == FAST_PLACE_PER_SECOND + 1) {
			t.fastPlace++;
			suspect(t, now);
		}
		t.maxPerSecond = Math.max(t.maxPerSecond, t.rateCount);
	}

	/** Block broken by a player. */
	public static void broken(ServerPlayer p, Block block) {
		if (on() && creative(p)) {
			Tracker t = of(p);
			count(t.broken, mode(p) + " " + id(block));
			t.buildLast = System.currentTimeMillis();
		}
	}

	/** Hotbar slot is about to change: remember the old stack for the AutoTool check. */
	public static void switching(ServerPlayer p) {
		if (on()) {
			Tracker t = of(p);
			t.switchTick = p.level().getServer().getTickCount();
			t.switchedFrom = p.getInventory().getSelectedItem();
		}
	}

	/** Player starts breaking a block: a better tool switched in during the same or previous tick is AutoTool-like. */
	public static void startDestroy(ServerPlayer p, BlockPos pos) {
		if (!on() || creative(p)) {
			return;
		}
		Tracker t = of(p);
		int tick = p.level().getServer().getTickCount();
		long now = System.currentTimeMillis();
		t.pendingSwing = tick;
		if (tick == t.lastBreakTick && !pos.equals(t.lastBreakPos)) {
			t.multiBreak++;
			suspect(t, now);
		}
		t.lastBreakTick = tick;
		t.lastBreakPos = pos.immutable();
		if (p.isUsingItem()) {
			t.multiAction++;
			suspect(t, now);
		}
		if (tick - t.switchTick > 1) {
			return;
		}
		t.switchTick = -10;
		BlockState state = p.level().getBlockState(pos);
		if (p.getMainHandItem().getDestroySpeed(state) > t.switchedFrom.getDestroySpeed(state)) {
			t.autoTool++;
			suspect(t, System.currentTimeMillis());
		}
	}

	/** Block interaction whose hit point is far off the line of sight (printer, scaffold, AutoDoors). */
	public static void interact(ServerPlayer p, BlockHitResult hit) {
		if (!on()) {
			return;
		}
		Tracker t = of(p);
		long now = System.currentTimeMillis();
		Vec3 loc = hit.getLocation();
		BlockPos bp = hit.getBlockPos();
		double cx = loc.x - bp.getX();
		double cy = loc.y - bp.getY();
		double cz = loc.z - bp.getZ();
		if (cx < -0.001 || cx > 1.001 || cy < -0.001 || cy > 1.001 || cz < -0.001 || cz > 1.001) {
			t.badCursor++;
			suspect(t, now);
		}
		if (!creative(p) && p.level().getBlockState(bp).isAir()) {
			t.airPlace++;
			suspect(t, now);
		}
		if (p.isUsingItem()) {
			t.multiAction++;
			suspect(t, now);
		}
		Vec3 to = loc.subtract(p.getEyePosition());
		if (to.length() > FAR_REACH) {
			t.farUse++;
			suspect(t, now);
		}
		if (to.length() < 1.0) {
			return;
		}
		double dot = to.normalize().dot(p.getLookAngle());
		if (Math.toDegrees(Math.acos(Math.max(-1.0, Math.min(1.0, dot)))) <= BLIND_ANGLE) {
			return;
		}
		t.blind++;
		Block b = p.level().getBlockState(bp).getBlock();
		if (b instanceof DoorBlock || b instanceof TrapDoorBlock || b instanceof FenceGateBlock) {
			t.doorBlind++;
		}
		suspect(t, now);
	}

	/**
	 * Enchanted item from the creative inventory (taken or dropped), with levels. The client also sends slot
	 * packets when the player only moves items he already owns, so a stack that was just removed from a slot
	 * or that vanishes from another slot a moment later is not counted as new.
	 */
	public static void creativeItem(ServerPlayer p, int slot, ItemStack stack) {
		if (!on()) {
			return;
		}
		Tracker t = of(p);
		long now = System.currentTimeMillis();
		t.held.removeIf(h -> now - h.at > HELD_MS);
		ItemStack before = ItemStack.EMPTY;
		if (slot >= 0 && slot < p.inventoryMenu.slots.size()) {
			before = p.inventoryMenu.getSlot(slot).getItem();
		}
		boolean same = !before.isEmpty() && ItemIds.same(before, stack);
		if (!before.isEmpty() && !same) {
			t.held.add(new Held(before.copy(), now, 0));
			if (t.held.size() > 16) {
				t.held.removeFirst();
			}
		}
		if (stack.isEmpty() || same && stack.getCount() <= before.getCount()) {
			return;
		}
		for (Iterator<Held> it = t.held.iterator(); it.hasNext();) {
			if (ItemIds.same(it.next().stack, stack)) {
				it.remove();
				return;
			}
		}
		int owned = owned(p, stack);
		if (owned > 0 && slot >= 0) {
			// another copy exists: a move (source cleared right after) or a middle-click copy
			t.unsure.add(new Held(stack.copy(), now + UNSURE_MS, owned));
			return;
		}
		report(p, t, stack, slot < 0, now);
	}

	/** Creative pick-block / pick-entity (middle click) that spawned a new item into the hand. */
	public static void picked(ServerPlayer p, ItemStack stack) {
		if (!on() || stack.isEmpty() || p.getInventory().findSlotMatchingItem(stack) != -1) {
			return;
		}
		report(p, of(p), stack, false, System.currentTimeMillis());
	}

	/** JEI cheat packets (give item, set hotbar slot). */
	public static boolean isJeiCheat(net.minecraft.resources.Identifier id) {
		return "jei".equals(id.getNamespace()) && (id.getPath().equals("give_item_stack") || id.getPath().equals("set_hotbar_item_stack"));
	}

	/** An item JEI hands out through its own packet. Logged at once, like any other cheated item. */
	public static void jeiCheat(ServerPlayer p, net.minecraft.network.protocol.common.custom.CustomPacketPayload payload) {
		if (!on()) {
			return;
		}
		ItemStack stack = ItemStack.EMPTY;
		for (var f : payload.getClass().getDeclaredFields()) {
			if (f.getType() == ItemStack.class) {
				try {
					f.setAccessible(true);
					stack = (ItemStack) f.get(payload);
				} catch (ReflectiveOperationException e) {
					DebugLog.error("JEI payload", e);
				}
			}
		}
		String ench = describe(stack.getEnchantments());
		Audit.publish(true, "ITEMS " + Audit.who(p) + " via JEI cheat packet " + payload.type().id().getPath() + ": " + stack.getCount() + "x "
			+ BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath() + (ench.isEmpty() ? "" : " [" + ench + "]"));
	}

	private static int owned(ServerPlayer p, ItemStack stack) {
		int n = 0;
		var inv = p.getInventory();
		for (int i = 0; i < inv.getContainerSize(); i++) {
			ItemStack s = inv.getItem(i);
			if (ItemIds.same(s, stack)) {
				n += s.getCount();
			}
		}
		return n;
	}

	private static void report(ServerPlayer p, Tracker t, ItemStack stack, boolean drop, long now) {
		String ench = describe(stack.getEnchantments());
		ItemEnchantments stored = stack.getOrDefault(DataComponents.STORED_ENCHANTMENTS, ItemEnchantments.EMPTY);
		if (!stored.isEmpty()) {
			ench += (ench.isEmpty() ? "" : "; ") + "stored " + describe(stored);
		}
		String item = BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
		if (ench.isEmpty()) {
			t.taken.computeIfAbsent((drop ? "dropped " : "took ") + item, k -> new int[1])[0] += stack.getCount();
			t.takenLast = now;
			return;
		}
		String sig = (drop ? "drop " : "take ") + item + ench;
		boolean repeat = sig.equals(t.lastEnchantSig) && now - t.lastEnchantAt < IDLE_MS;
		t.lastEnchantSig = sig;
		t.lastEnchantAt = now;
		if (!repeat) {
			Audit.event(p, (drop ? "dropped" : "took") + " enchanted item from creative menu (cheated): "
				+ stack.getCount() + "x " + item + " [" + ench + "]");
		}
	}

	private static String describe(ItemEnchantments e) {
		List<String> out = new ArrayList<>();
		for (var en : e.entrySet()) {
			String name = en.getKey().unwrapKey().map(k -> k.identifier().getPath()).orElse("?");
			int lvl = en.getIntValue();
			out.add(name + " " + lvl + (lvl > en.getKey().value().getMaxLevel() ? " (above vanilla max)" : ""));
		}
		return String.join(", ", out);
	}

	private static String mode(ServerPlayer p) {
		return p.gameMode.getGameModeForPlayer().name();
	}

	private static void suspect(Tracker t, long now) {
		if (t.suspectFirst == 0) {
			t.suspectFirst = now;
		}
		t.suspectLast = now;
	}

	/** The client sent its arm swing (ServerboundPunchPacket). */
	public static void swung(ServerPlayer p) {
		Tracker t = TRACKERS.get(p.getUUID());
		if (t != null) {
			t.pendingSwing = -1;
		}
	}

	/** Server thread, every tick: a started block break without arm swing is NoSwingBreak-like. */
	public static void tick(int tick, long now) {
		for (Tracker t : TRACKERS.values()) {
			if (t.pendingSwing >= 0 && tick - t.pendingSwing >= 3) {
				t.pendingSwing = -1;
				t.noSwing++;
				suspect(t, now);
			}
			for (Iterator<Held> it = t.unsure.iterator(); it.hasNext();) {
				Held h = it.next();
				if (now >= h.at) {
					it.remove();
					if (owned(t.player, h.stack) > h.baseline) {
						report(t.player, t, h.stack, false, now);
					}
				}
			}
			if (tick % 20 == 0) {
				flush(t, now, false);
			}
		}
	}

	/** Player left: write everything pending. */
	public static void leave(ServerPlayer p) {
		Tracker t = TRACKERS.remove(p.getUUID());
		if (t != null) {
			flush(t, Long.MAX_VALUE, true);
		}
	}

	/** Server stopping. */
	public static void flushAll() {
		for (Iterator<Tracker> it = TRACKERS.values().iterator(); it.hasNext();) {
			flush(it.next(), Long.MAX_VALUE, true);
			it.remove();
		}
	}

	private static void flush(Tracker t, long now, boolean force) {
		if (t.buildLast != 0 && (force || now - t.buildLast >= IDLE_MS)) {
			writeBuild(t);
		}
		if (t.takenLast != 0 && (force || now - t.takenLast >= IDLE_MS)) {
			writeTaken(t);
		}
		if (t.suspectFirst != 0 && (force || now - t.suspectLast >= IDLE_MS || now - t.suspectFirst >= SUSPECT_MAX_MS)) {
			writeSuspect(t);
		}
	}

	private static void writeBuild(Tracker t) {
		Map<String, StringBuilder> lines = new HashMap<>();
		for (boolean place : new boolean[] {true, false}) {
			Map<String, Map<String, Integer>> byMode = new HashMap<>();
			for (var e : (place ? t.placed : t.broken).entrySet()) {
				int sp = e.getKey().indexOf(' ');
				byMode.computeIfAbsent(e.getKey().substring(0, sp), k -> new HashMap<>())
					.put(e.getKey().substring(sp + 1), e.getValue()[0]);
			}
			for (var m : byMode.entrySet()) {
				int total = m.getValue().values().stream().mapToInt(Integer::intValue).sum();
				StringBuilder sb = lines.computeIfAbsent(m.getKey(), k -> new StringBuilder());
				sb.append(sb.length() > 0 ? ", " : "").append(place ? "placed " : "broke ").append(total)
					.append(" blocks (").append(top(m.getValue())).append(')');
			}
		}
		for (var e : lines.entrySet()) {
			Audit.publish(true, "BUILD " + Audit.who(t.player) + " in " + e.getKey() + " mode (cheated): " + Audit.clean(e.getValue().toString()));
		}
		t.placed.clear();
		t.broken.clear();
		t.buildLast = 0;
	}

	private static void writeTaken(Tracker t) {
		Map<String, Integer> took = new HashMap<>();
		Map<String, Integer> dropped = new HashMap<>();
		for (var e : t.taken.entrySet()) {
			boolean drop = e.getKey().startsWith("dropped ");
			(drop ? dropped : took).put(e.getKey().substring(drop ? 8 : 5), e.getValue()[0]);
		}
		StringBuilder sb = new StringBuilder();
		if (!took.isEmpty()) {
			sb.append("took ").append(top(took));
		}
		if (!dropped.isEmpty()) {
			sb.append(sb.length() > 0 ? "; " : "").append("dropped ").append(top(dropped));
		}
		Audit.publish(true, "ITEMS " + Audit.who(t.player) + " from creative menu (cheated): " + Audit.clean(sb.toString()));
		t.taken.clear();
		t.takenLast = 0;
	}

	private static String top(Map<String, Integer> kinds) {
		List<Map.Entry<String, Integer>> list = new ArrayList<>(kinds.entrySet());
		list.sort((a, b) -> b.getValue() - a.getValue());
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i < list.size() && i < MAX_KINDS; i++) {
			sb.append(i > 0 ? ", " : "").append(list.get(i).getKey()).append(" x").append(list.get(i).getValue());
		}
		if (list.size() > MAX_KINDS) {
			sb.append(", +").append(list.size() - MAX_KINDS).append(" more");
		}
		return sb.toString();
	}

	private static void writeSuspect(Tracker t) {
		List<String> hints = new ArrayList<>();
		if (t.autoTool >= MIN_AUTOTOOL) {
			hints.add(t.autoTool + "x better tool switched in right before breaking (AutoTool-like)");
		}
		if (t.doorBlind >= MIN_BLIND) {
			hints.add(t.doorBlind + "x door/trapdoor/gate used without looking at it (AutoDoors-like)");
		}
		if (t.blind - t.doorBlind >= MIN_BLIND) {
			hints.add((t.blind - t.doorBlind) + "x block used without looking at it (printer/scaffold/schematic-like)");
		}
		if (t.noSwing >= MIN_NOSWING) {
			hints.add(t.noSwing + "x block break started without arm swing (NoSwingBreak-like)");
		}
		if (t.multiBreak >= MIN_MULTI_BREAK) {
			hints.add(t.multiBreak + "x several different blocks broken in one tick (MultiBreak/Nuker-like)");
		}
		if (t.multiPlace > 0) {
			hints.add(t.multiPlace + "x " + MULTI_PLACE_PER_TICK + "+ blocks placed in one tick (MultiPlace-like)");
		}
		if (t.badCursor > 0) {
			hints.add(t.badCursor + "x hit point outside the clicked block (InvalidPlaceCursor, modified packets)");
		}
		if (t.airPlace >= MIN_AIR) {
			hints.add(t.airPlace + "x block used against air (AirPlace-like)");
		}
		if (t.farUse >= MIN_FAR) {
			hints.add(t.farUse + "x block used from more than " + FAR_REACH + " blocks away (FarPlace/reach-like)");
		}
		if (t.multiAction >= MIN_MULTI_ACTION) {
			hints.add(t.multiAction + "x block action while using an item (MultiActions-like)");
		}
		if (t.fastPlace > 0) {
			hints.add(t.fastPlace + "x more than " + FAST_PLACE_PER_SECOND + " blocks placed in one second, max " + t.maxPerSecond + "/s (fast build, WorldEdit/schematic-like)");
		}
		if (!hints.isEmpty()) {
			Audit.publish(true, "SUSPECT " + Audit.who(t.player) + " possible client cheat: " + String.join("; ", hints));
		} else {
			DebugLog.debug("Below threshold for " + t.player.getGameProfile().name() + ": autoTool=" + t.autoTool + " blind=" + t.blind
				+ " doorBlind=" + t.doorBlind + " fastPlace=" + t.fastPlace + " noSwing=" + t.noSwing + " multiBreak=" + t.multiBreak
				+ " multiPlace=" + t.multiPlace + " badCursor=" + t.badCursor + " air=" + t.airPlace + " far=" + t.farUse
				+ " multiAction=" + t.multiAction);
		}
		t.suspectFirst = 0;
		t.suspectLast = 0;
		t.autoTool = 0;
		t.blind = 0;
		t.doorBlind = 0;
		t.fastPlace = 0;
		t.maxPerSecond = 0;
		t.noSwing = 0;
		t.multiBreak = 0;
		t.multiPlace = 0;
		t.badCursor = 0;
		t.airPlace = 0;
		t.farUse = 0;
		t.multiAction = 0;
	}
}
