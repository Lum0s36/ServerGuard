package dev.lum0s36.serverguard;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.enchantment.ItemEnchantments;

/**
 * Dupe detection. Valuable single items (tools, armor, anything enchanted) get an id in their custom data. Two
 * stacks with the same id at the same time are a clone: copied in creative, duplicated by an exploit. Stackable
 * items get no id (it would stop them from stacking). Only inventories, ender chests, carried stacks and dropped
 * items of loaded players and worlds are scanned, not chests in the world. Log only.
 */
public final class ItemIds {
	private static final String KEY = "serverguard_id";
	private static final long REPEAT_MS = 600_000L;
	private static Set<String> previous = new HashSet<>();
	private static final Map<String, Long> REPORTED = new HashMap<>();

	private ItemIds() {
	}

	private record Spot(String where, boolean creative) {
	}

	/** Items worth tracking: single items that are damageable or enchanted. */
	private static boolean tracked(ItemStack s) {
		return !s.isEmpty() && s.getMaxStackSize() == 1 && (s.isDamageableItem() || !s.getEnchantments().isEmpty()
			|| !s.getOrDefault(DataComponents.STORED_ENCHANTMENTS, ItemEnchantments.EMPTY).isEmpty());
	}

	private static String idOf(ItemStack s) {
		CustomData d = s.get(DataComponents.CUSTOM_DATA);
		return d == null ? "" : d.copyTag().getStringOr(KEY, "");
	}

	/** Same item and components, ignoring our id (the client may send a stack from before the id was set). */
	public static boolean same(ItemStack a, ItemStack b) {
		return ItemStack.isSameItemSameComponents(strip(a), strip(b));
	}

	private static ItemStack strip(ItemStack s) {
		if (idOf(s).isEmpty()) {
			return s;
		}
		ItemStack c = s.copy();
		CustomData.update(DataComponents.CUSTOM_DATA, c, tag -> tag.remove(KEY));
		return c;
	}

	/** Server thread, every couple of seconds. */
	public static void scan(MinecraftServer server) {
		if (!GuardConfig.get().dupeCheck) {
			return;
		}
		Map<String, List<Spot>> found = new HashMap<>();
		Map<String, ItemStack> sample = new HashMap<>();
		for (ServerPlayer p : server.getPlayerList().getPlayers()) {
			boolean cre = p.hasInfiniteMaterials();
			String who = p.getGameProfile().name();
			visit(found, sample, p.getInventory(), who + " inventory slot ", cre, true);
			visit(found, sample, p.getEnderChestInventory(), who + " ender chest slot ", cre, true);
			ItemStack carried = p.containerMenu.getCarried();
			if (tracked(carried) && !idOf(carried).isEmpty()) {
				add(found, sample, idOf(carried), carried, new Spot(who + " cursor", cre));
			}
		}
		for (ServerLevel level : server.getAllLevels()) {
			for (Entity e : level.getAllEntities()) {
				if (e instanceof ItemEntity ie && tracked(ie.getItem()) && !idOf(ie.getItem()).isEmpty()) {
					add(found, sample, idOf(ie.getItem()), ie.getItem(), new Spot("dropped at " + level.dimension().identifier() + " "
						+ ie.blockPosition().toShortString(), false));
				}
			}
		}
		Set<String> now = new HashSet<>();
		long t = System.currentTimeMillis();
		REPORTED.values().removeIf(at -> t - at > REPEAT_MS);
		for (var e : found.entrySet()) {
			if (e.getValue().size() < 2) {
				continue;
			}
			now.add(e.getKey());
			// the same id twice in two scans in a row: a move between slots can look like a clone for a moment
			if (previous.contains(e.getKey()) && !REPORTED.containsKey(e.getKey())) {
				REPORTED.put(e.getKey(), t);
				report(e.getKey(), e.getValue(), sample.get(e.getKey()));
			}
		}
		previous = now;
	}

	private static void visit(Map<String, List<Spot>> found, Map<String, ItemStack> sample, Container c, String where, boolean cre, boolean assign) {
		for (int i = 0; i < c.getContainerSize(); i++) {
			ItemStack s = c.getItem(i);
			if (!tracked(s)) {
				continue;
			}
			String id = idOf(s);
			if (id.isEmpty()) {
				id = UUID.randomUUID().toString();
				String fresh = id;
				CustomData.update(DataComponents.CUSTOM_DATA, s, tag -> tag.putString(KEY, fresh));
			}
			add(found, sample, id, s, new Spot(where + i, cre));
		}
	}

	private static void add(Map<String, List<Spot>> found, Map<String, ItemStack> sample, String id, ItemStack s, Spot spot) {
		found.computeIfAbsent(id, k -> new ArrayList<>()).add(spot);
		sample.putIfAbsent(id, s);
	}

	private static void report(String id, List<Spot> spots, ItemStack s) {
		StringBuilder where = new StringBuilder();
		for (Spot sp : spots) {
			where.append(where.length() > 0 ? "; " : "").append(sp.where).append(sp.creative ? " (creative)" : "");
		}
		String enchants = s.getEnchantments().isEmpty() ? "" : " with " + s.getEnchantments().size() + " enchantments";
		Audit.publish(true, "DUPE (cheated): item id " + id + " " + BuiltInRegistries.ITEM.getKey(s.getItem()).getPath() + enchants
			+ " exists " + spots.size() + " times: " + Audit.clean(where.toString()));
	}
}
