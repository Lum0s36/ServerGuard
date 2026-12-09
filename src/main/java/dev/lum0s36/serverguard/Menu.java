package dev.lum0s36.serverguard;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import com.google.common.net.InetAddresses;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.protocol.common.ClientboundClearDialogPacket;
import net.minecraft.network.protocol.common.ClientboundUpdateTagsPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dialog.ActionButton;
import net.minecraft.server.dialog.CommonButtonData;
import net.minecraft.server.dialog.CommonDialogData;
import net.minecraft.server.dialog.ConfirmationDialog;
import net.minecraft.server.dialog.Dialog;
import net.minecraft.server.dialog.DialogAction;
import net.minecraft.server.dialog.Input;
import net.minecraft.server.dialog.MultiActionDialog;
import net.minecraft.server.dialog.action.CustomAll;
import net.minecraft.server.dialog.body.DialogBody;
import net.minecraft.server.dialog.body.PlainMessage;
import net.minecraft.server.dialog.input.BooleanInput;
import net.minecraft.server.dialog.input.SingleOptionInput;
import net.minecraft.server.dialog.input.TextInput;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.server.permissions.PermissionLevel;
import net.minecraft.server.players.IpBanList;
import net.minecraft.server.players.IpBanListEntry;
import net.minecraft.server.players.NameAndId;
import net.minecraft.server.players.UserBanList;
import net.minecraft.server.players.UserBanListEntry;
import net.minecraft.server.players.UserWhiteListEntry;
import net.minecraft.tags.DialogTags;
import net.minecraft.tags.TagNetworkSerialization;

/**
 * The ServerGuard menu, built from vanilla dialogs: no client mod. Entry in the pause menu (the
 * vanilla "pause_screen_additions" slot, sent only to admins and operators of level 4) and
 * `/serverguard menu`. Every click is checked again on the server; clients can send any click.
 */
public final class Menu {
	private static final ResourceKey<Dialog> MENU = ResourceKey.create(Registries.DIALOG, Identifier.fromNamespaceAndPath(ServerGuard.MOD_ID, "menu"));
	private static final int PAGE = 30;
	private static final Pattern PLAYER_NAME = Pattern.compile("[A-Za-z0-9_.]{1,16}");
	private static final int LIST_MAX = 100;
	private static final int REASON_MAX = 128;
	/** Ban durations, ascending; the last one is the default ("permanent" = 5 years). */
	private static final String[] DURATIONS = {"1h", "1d", "3d", "1w", "1m", "3m", "perm"};
	private static final long[] DURATION_HOURS = {1, 24, 72, 168, 720, 2160, 43800};
	private static final ResourceKey<Dialog> MENU_OPS = ResourceKey.create(Registries.DIALOG, Identifier.fromNamespaceAndPath(ServerGuard.MOD_ID, "menu_ops"));
	private static final ResourceKey<Dialog> MENU_BASIC = ResourceKey.create(Registries.DIALOG, Identifier.fromNamespaceAndPath(ServerGuard.MOD_ID, "menu_basic"));
	private static final Map<UUID, Integer> TAG_SENT = new HashMap<>();
	private static final Map<UUID, Boolean> ADMIN_SEEN = new HashMap<>();

	private Menu() {
	}

	private static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath(ServerGuard.MOD_ID, path);
	}

	// ---- pause menu entry ----

	/** Server thread, about once a second: show or hide the pause-menu entry as the rights change. */
	public static void syncTags(MinecraftServer server, boolean force) {
		for (ServerPlayer p : server.getPlayerList().getPlayers()) {
			boolean adm = Admins.isAdmin(p);
			Boolean wasAdmin = ADMIN_SEEN.put(p.getUUID(), adm);
			if (wasAdmin != null && wasAdmin != adm) {
				server.getPlayerList().sendPlayerPermissionLevel(p);
				server.getCommands().sendCommands(p);
			}
			int tier = Access.tier(p);
			int shown = Admins.isAdmin(p) ? 3 : tier >= 2 ? 2 : tier;
			Integer last = TAG_SENT.get(p.getUUID());
			if (shown > 0 && (force || last == null || last != shown) || shown == 0 && last != null && last > 0) {
				sendTag(server, p, shown);
			}
			TAG_SENT.put(p.getUUID(), shown);
		}
		TAG_SENT.keySet().removeIf(u -> server.getPlayerList().getPlayer(u) == null);
		ADMIN_SEEN.keySet().removeIf(u -> server.getPlayerList().getPlayer(u) == null);
	}

	/** shown: 0 no entry, 1 players only (operators 1-2), 2 name bans and players (operators 3-4), 3 everything (admins). */
	private static void sendTag(MinecraftServer server, ServerPlayer p, int shown) {
		Registry<Dialog> reg = server.registryAccess().lookupOrThrow(Registries.DIALOG);
		Optional<Holder.Reference<Dialog>> menu = reg.get(MENU);
		Optional<Holder.Reference<Dialog>> basic = reg.get(MENU_BASIC);
		Optional<Holder.Reference<Dialog>> ops = reg.get(MENU_OPS);
		if (menu.isEmpty() || basic.isEmpty() || ops.isEmpty()) {
			DebugLog.warn("Dialogs serverguard:menu / menu_ops / menu_basic are not in the registry, pause menu entry unavailable");
			return;
		}
		IntList ids = new IntArrayList();
		reg.get(DialogTags.PAUSE_SCREEN_ADDITIONS).ifPresent(set -> set.forEach(h -> {
			if (h.value() != menu.get().value() && h.value() != basic.get().value() && h.value() != ops.get().value()) {
				ids.add(reg.getId(h.value()));
			}
		}));
		if (shown > 0) {
			ids.add(reg.getId((shown == 1 ? basic : shown == 2 ? ops : menu).get().value()));
		}
		p.connection.send(new ClientboundUpdateTagsPacket(Map.of(Registries.DIALOG,
			new TagNetworkSerialization.NetworkPayload(Map.of(DialogTags.PAUSE_SCREEN_ADDITIONS.location(), ids)))));
		DebugLog.debug("Pause menu entry " + shown + " for " + p.getGameProfile().name());
	}

	// ---- dialog helpers ----

	private static void show(ServerPlayer p, Dialog d) {
		p.openDialog(Holder.direct(d));
	}

	private static void clear(ServerPlayer p) {
		p.connection.send(ClientboundClearDialogPacket.INSTANCE);
	}

	private static CommonDialogData common(Component title, List<DialogBody> body, List<Input> inputs) {
		return new CommonDialogData(title, Optional.empty(), true, false, DialogAction.WAIT_FOR_RESPONSE, body, inputs);
	}

	private static ActionButton button(Component label, int width, String action, CompoundTag with) {
		return new ActionButton(new CommonButtonData(label, width), Optional.of(new CustomAll(id(action), Optional.ofNullable(with))));
	}

	private static CompoundTag tag(String key, String value) {
		CompoundTag t = new CompoundTag();
		t.putString(key, value);
		return t;
	}

	private static DialogBody line(Component c) {
		return new PlainMessage(c, 300);
	}

	private static String date(long ms) {
		return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(new Date(ms));
	}

	// ---- screens ----

	/** Main menu (command entry; the pause-menu entry shows the static datapack twin of it). */
	public static void open(ServerPlayer p) {
		if (!Access.canMenu(p)) {
			Audit.event(p, "tried to open the ServerGuard menu without permission");
			p.sendSystemMessage(Lang.c(p, "menu.denied").withStyle(ChatFormatting.RED));
			return;
		}
		List<ActionButton> actions = new ArrayList<>();
		actions.add(button(Lang.c(p, "menu.search"), 200, "search_form", null));
		if (Admins.isAdmin(p)) {
			actions.add(button(Lang.c(p, "menu.ip_bans"), 200, "ip_bans", null));
		}
		if (Access.tier(p) >= 2) {
			actions.add(button(Lang.c(p, "menu.name_bans"), 200, "name_bans", null));
			actions.add(button(Lang.c(p, "menu.whitelist"), 200, "whitelist", null));
		}
		actions.add(button(Lang.c(p, "menu.players"), 200, "players", null));
		if (Admins.isAdmin(p)) {
			actions.add(button(Lang.c(p, "menu.grim"), 200, "grim", null));
			actions.add(button(Lang.c(p, LogPrefs.off(p.getUUID()) ? "menu.log_off" : "menu.log_on"), 200, "log", null));
		}
		show(p, new MultiActionDialog(common(Component.literal(Lang.get(p, "menu.title")), List.of(), List.of()), actions, Optional.empty(), 1));
	}

	private static ActionButton back(ServerPlayer p, String action, CompoundTag with) {
		return button(Lang.c(p, "menu.back"), 200, action, with);
	}

	private record Ban(String target, String key, String reason, String source, long created, Date expires) {
	}

	private static List<Ban> bans(MinecraftServer s, boolean ip) {
		List<Ban> bans = new ArrayList<>();
		if (ip) {
			s.getPlayerList().getIpBans().getEntries().forEach(e -> bans.add(
				new Ban(String.valueOf(e.getUser()), String.valueOf(e.getUser()), e.getReason(), e.getSource(), e.getCreated().getTime(), e.getExpires())));
		} else {
			s.getPlayerList().getBans().getEntries().forEach(e -> bans.add(
				new Ban(e.getUser() == null ? "?" : e.getUser().name(), e.getUser() == null ? "" : e.getUser().id().toString(),
					e.getReason(), e.getSource(), e.getCreated().getTime(), e.getExpires())));
		}
		bans.sort((a, b) -> Long.compare(b.created, a.created));
		return bans;
	}

	private static String banText(ServerPlayer p, Ban b) {
		String until = b.expires == null ? Lang.get(p, "bans.forever") : Lang.get(p, "bans.until", date(b.expires.getTime()));
		String reason = b.reason == null || b.reason.isBlank() ? Lang.get(p, "bans.no_reason") : b.reason;
		return Audit.clean(Lang.get(p, "bans.entry", b.target, reason, b.source, date(b.created), until));
	}

	private static String shorten(String s, int max) {
		return s.length() <= max ? s : s.substring(0, max - 3) + "...";
	}

	/** Where a details screen returns to: only our own lists. */
	private static String fromOf(CompoundTag t) {
		String f = t.getStringOr("from", "players");
		return f.equals("name_bans") || f.equals("ip_bans") || f.equals("search") || f.equals("whitelist") ? f : "players";
	}

	private static void banList(ServerPlayer p, boolean ip, int page) {
		List<Ban> bans = bans(p.level().getServer(), ip);
		int pages = Math.max(1, (bans.size() + PAGE - 1) / PAGE);
		page = Math.max(0, Math.min(page, pages - 1));
		String self = ip ? "ip_bans" : "name_bans";
		List<DialogBody> body = new ArrayList<>();
		boolean canUnban = Access.tier(p) >= 3;
		body.add(line(Component.literal(bans.isEmpty() ? Lang.get(p, "bans.none")
			: Lang.get(p, "bans.hint") + "\n" + Lang.get(p, "players.page", page + 1, pages))));
		List<ActionButton> actions = new ArrayList<>();
		// the input on top searches players and addresses (also those the server does not know: they can be banned from the result)
		Input query = new Input("query", new TextInput(300, Lang.c(p, "search.field"), true, "", 64, Optional.empty()));
		actions.add(button(Lang.c(p, "button.search_go"), canUnban ? 200 : 280, "search", null));
		if (canUnban) {
			CompoundTag again = new CompoundTag();
			again.putInt("page", page);
			actions.add(button(Lang.c(p, "button.refresh"), 80, self, again));
		}
		for (int i = page * PAGE; i < bans.size() && i < (page + 1) * PAGE; i++) {
			Ban b = bans.get(i);
			String reason = b.reason == null || b.reason.isBlank() ? Lang.get(p, "bans.no_reason") : b.reason;
			String label = b.target + " - " + reason;
			String tip = banText(p, b);
			if (ip && Admins.isAdmin(p)) {
				List<String> names = Roster.namesForIp(b.target);
				String who = names.isEmpty() ? "?" : String.join(", ", names);
				label = b.target + " (" + who + ")";
				tip += "\n" + Lang.get(p, "bans.names", who);
			}
			CompoundTag detail = tag("target", b.key);
			detail.putString("from", self);
			detail.putInt("page", page);
			if (!ip) {
				detail.putString("id", b.key);
			}
			actions.add(new ActionButton(new CommonButtonData(Component.literal(shorten(Audit.clean(label), 34)),
				Optional.of(Component.literal(tip)), canUnban ? 200 : 280), Optional.of(new CustomAll(id(ip ? "ip_detail" : "player"), Optional.of(detail)))));
			if (canUnban) {
				CompoundTag with = tag("kind", ip ? "ip" : "name");
				with.putString("target", b.key);
				with.putInt("page", page);
				actions.add(button(Lang.c(p, ip ? "button.unban_ip" : "button.unban"), 80, "unban", with));
			}
		}
		int columns = canUnban ? 2 : 1;
		List<ActionButton> nav = new ArrayList<>();
		if (page > 0) {
			CompoundTag with = new CompoundTag();
			with.putInt("page", page - 1);
			nav.add(button(Lang.c(p, "menu.prev"), 280, self, with));
		}
		if (page < pages - 1) {
			CompoundTag with = new CompoundTag();
			with.putInt("page", page + 1);
			nav.add(button(Lang.c(p, "menu.next"), 280, self, with));
		}
		withNav(actions, nav);
		show(p, new MultiActionDialog(common(Lang.c(p, ip ? "bans.ip.title" : "bans.name.title", bans.size()), body, List.of(query)),
			actions, Optional.of(back(p, "menu", null)), columns));
	}

	/** Page buttons are the last grid cells, so every row of entries stays full. */
	private static void withNav(List<ActionButton> actions, List<ActionButton> nav) {
		actions.addAll(nav);
	}

	/** Copies where a screen came from (list, page, search text) into a payload, so every Back and every result returns there. */
	private static CompoundTag keep(CompoundTag from, CompoundTag to) {
		to.putInt("page", from.getIntOr("page", 0));
		to.putString("from", fromOf(from));
		String q = from.getStringOr("q", "");
		if (!q.isEmpty()) {
			to.putString("q", q);
		}
		return to;
	}

	private static void doneBack(ServerPlayer p, Component text, CompoundTag t) {
		done(p, text, fromOf(t), keep(t, new CompoundTag()));
	}

	/**
	 * A button that cannot be used: greyed out, does nothing (the click redraws the screen named by
	 * backAction) and says why in its tooltip. No reason = a working button.
	 */
	private static ActionButton btn(ServerPlayer p, Component label, int width, String action, CompoundTag with, String why, String backAction) {
		return btn(p, label, width, action, with, why, backAction, null);
	}

	/** As above; tipKey (or null) is the tooltip of the working button. */
	private static ActionButton btn(ServerPlayer p, Component label, int width, String action, CompoundTag with, String why, String backAction, String tipKey) {
		if (why == null) {
			return tipKey == null ? button(label, width, action, with) : new ActionButton(new CommonButtonData(label, Optional.of(Lang.c(p, tipKey)), width),
				Optional.of(new CustomAll(id(action), Optional.ofNullable(with))));
		}
		CompoundTag w = with.copy();
		w.putString("back", backAction);
		return new ActionButton(new CommonButtonData(Component.literal(label.getString()).withStyle(ChatFormatting.DARK_GRAY),
			Optional.of(Lang.c(p, why)), width), Optional.of(new CustomAll(id("noop"), Optional.of(w))));
	}

	/**
	 * Translation key of the reason why the viewer cannot do the action on the row, or null. Follows what
	 * the target looks like (an admin is shown as operator 4), never what it is.
	 */
	private static String why(ServerPlayer p, Roster.Row r, Ban ban, String action) {
		boolean admin = Admins.isAdmin(p);
		int actor = admin ? 5 : Access.opLevel(p);
		boolean self = r.id().equals(p.getUUID());
		boolean lower = admin || r.op() < actor;
		MinecraftServer s = p.level().getServer();
		switch (action) {
			case "kick":
				return self ? "denied.self" : ban != null ? "why.banned" : !r.online() ? "denied.offline" : admin || r.op() <= actor ? null : "denied.rank";
			case "ban":
				return self ? "denied.self" : ban != null ? "why.banned" : lower ? null : "denied.rank";
			case "forget":
				return self ? "denied.self" : ban != null ? "why.banned" : r.online() ? "denied.online" : lower ? null : "denied.rank";
			case "unban":
				return ban == null ? "why.not_banned" : null;
			case "ban_ip": {
				if (self) {
					return "denied.self";
				}
				ServerPlayer target = s.getPlayerList().getPlayer(r.id());
				String ip = target != null ? Guard.ipOf(target.connection.getRemoteAddress()) : Roster.lastIp(r.id());
				return ip == null ? "denied.no_ip" : findBan(s, true, ip) != null ? "why.ip_banned"
					: ip.equals(Guard.ipOf(p.connection.getRemoteAddress())) ? "denied.shared_ip" : null;
			}
			case "wl_remove":
				return self ? "denied.self" : r.whitelisted() ? null : "why.not_whitelisted";
			case "op_admin":
				return self ? "denied.self" : r.admin() ? "why.already_admin" : null;
			case "deop":
				return self ? "denied.self" : !r.admin() && r.op() == 0 ? "why.not_op" : null;
			default: // op1 - op4
				return self ? "denied.self" : !r.admin() && r.op() == action.charAt(2) - '0' ? "why.rank_same" : null;
		}
	}

	private static MutableComponent playerLabel(ServerPlayer p, Roster.Row r, boolean banned) {
		MutableComponent label = Component.literal(r.online() ? "● " : "○ ").withStyle(r.online() ? ChatFormatting.GREEN : ChatFormatting.DARK_GRAY)
			.append(Component.literal(r.name()).withStyle(r.online() ? ChatFormatting.WHITE : ChatFormatting.GRAY));
		if (r.admin()) {
			label.append(Component.literal(" [ADMIN]").withStyle(ChatFormatting.RED));
		} else if (r.op() > 0) {
			label.append(Component.literal(" [OP " + r.op() + "]").withStyle(ChatFormatting.GOLD));
		}
		if (banned) {
			label.append(Component.literal(" [" + Lang.get(p, "player.tag.banned") + "]").withStyle(ChatFormatting.RED));
		} else if (r.unbannedAt() > 0) {
			label.append(Component.literal(" [" + Lang.get(p, "player.tag.unbanned") + "]").withStyle(ChatFormatting.AQUA));
		}
		return label;
	}

	/** One row of a list: the name (details) and, for operators of level 4, Kick / Ban or Unban / Forget. */
	private static void playerRow(ServerPlayer p, List<ActionButton> actions, Roster.Row r, Ban ban, CompoundTag with, boolean quick, String backAction) {
		actions.add(button(playerLabel(p, r, ban != null), quick ? 170 : 240, "player", with));
		if (!quick) {
			return;
		}
		actions.add(btn(p, Lang.c(p, "button.kick"), 46, "kick", with, why(p, r, ban, "kick"), backAction));
		if (ban == null) {
			actions.add(btn(p, Lang.c(p, "button.ban"), 46, "ban", with, why(p, r, null, "ban"), backAction));
		} else {
			CompoundTag un = keep(with, tag("kind", "name"));
			un.putString("target", r.id().toString());
			actions.add(button(Lang.c(p, "button.unban"), 66, "unban", un));
		}
		actions.add(btn(p, Lang.c(p, "button.forget"), 60, "forget", with, why(p, r, ban, "forget"), backAction));
		actions.add(btn(p, Lang.c(p, "button.wl_remove_short"), 40, "wl_remove", with, why(p, r, ban, "wl_remove"), backAction, "button.wl_remove"));
	}

	private static Ban findBan(MinecraftServer s, boolean ip, String key) {
		for (Ban b : bans(s, ip)) {
			if (b.key.equals(key)) {
				return b;
			}
		}
		return null;
	}

	/** Where the unban flow returns to: the search result, or the list the entry came from. */
	private static String unbanBack(CompoundTag t, boolean ip) {
		String from = fromOf(t);
		return from.equals("search") ? from : ip ? "ip_bans" : "name_bans";
	}

	private static void confirmUnban(ServerPlayer p, CompoundTag t, int page) {
		boolean ip = t.getStringOr("kind", "").equals("ip");
		String key = t.getStringOr("target", "");
		Ban b = findBan(p.level().getServer(), ip, key);
		String self = unbanBack(t, ip);
		CompoundTag back = keep(t, new CompoundTag());
		if (b == null) {
			done(p, Component.literal(Lang.get(p, "denied.unban")).withStyle(ChatFormatting.RED), self, back);
			return;
		}
		CompoundTag yes = keep(t, tag("kind", ip ? "ip" : "name"));
		yes.putString("target", key);
		show(p, new ConfirmationDialog(common(Lang.c(p, "confirm.unban.title"), List.of(line(Component.literal(banText(p, b)))), List.of()),
			button(Lang.c(p, "button.unban"), 140, "do_unban", yes),
			button(Lang.c(p, "menu.cancel"), 140, self, back)));
	}

	private static void doUnban(ServerPlayer p, CompoundTag t, int page) {
		MinecraftServer s = p.level().getServer();
		boolean ip = t.getStringOr("kind", "").equals("ip");
		String key = t.getStringOr("target", "");
		String self = unbanBack(t, ip);
		CompoundTag back = keep(t, new CompoundTag());
		Ban b = findBan(s, ip, key);
		if (b == null) {
			done(p, Component.literal(Lang.get(p, "denied.unban")).withStyle(ChatFormatting.RED), self, back);
			return;
		}
		if (ip) {
			s.getPlayerList().getIpBans().remove(key);
			save(s.getPlayerList().getIpBans()::save);
		} else {
			UserBanList list = s.getPlayerList().getBans();
			for (UserBanListEntry e : new ArrayList<>(list.getEntries())) {
				if (e.getUser() != null && e.getUser().id().toString().equals(key)) {
					list.remove(e.getUser());
				}
			}
			save(list::save);
		}
		Audit.event(p, "removed " + (ip ? "IP" : "name") + " ban of " + b.target + " via menu");
		done(p, Lang.c(p, "result.unbanned", b.target), self, back);
	}

	private static void players(ServerPlayer p, int page) {
		List<Roster.Row> rows = Roster.rows(p.level().getServer(), p);
		int pages = Math.max(1, (rows.size() + PAGE - 1) / PAGE);
		page = Math.max(0, Math.min(page, pages - 1));
		long online = rows.stream().filter(Roster.Row::online).count();
		boolean quick = Access.tier(p) >= 3;
		List<DialogBody> body = new ArrayList<>();
		body.add(line(Lang.c(p, "players.page", page + 1, pages)));
		if (rows.isEmpty()) {
			body.add(line(Lang.c(p, "players.empty")));
		}
		List<ActionButton> actions = new ArrayList<>();
		for (int i = page * PAGE; i < rows.size() && i < (page + 1) * PAGE; i++) {
			Roster.Row r = rows.get(i);
			CompoundTag with = tag("id", r.id().toString());
			with.putInt("page", page);
			playerRow(p, actions, r, null, with, quick, "players");
		}
		int columns = quick ? 5 : 1;
		List<ActionButton> nav = new ArrayList<>();
		if (page > 0) {
			CompoundTag with = new CompoundTag();
			with.putInt("page", page - 1);
			nav.add(button(Lang.c(p, "menu.prev"), 170, "players", with));
		}
		if (page < pages - 1) {
			CompoundTag with = new CompoundTag();
			with.putInt("page", page + 1);
			nav.add(button(Lang.c(p, "menu.next"), 170, "players", with));
		}
		withNav(actions, nav);
		show(p, new MultiActionDialog(common(Lang.c(p, "players.title", online, rows.size()), body, List.of()),
			actions, Optional.of(back(p, "menu", null)), columns));
	}

	// ---- whitelist ----

	private static void whitelist(ServerPlayer p, int page) {
		List<NameAndId> users = new ArrayList<>();
		for (UserWhiteListEntry e : p.level().getServer().getPlayerList().getWhiteList().getEntries()) {
			if (e.getUser() != null) {
				users.add(e.getUser());
			}
		}
		users.sort(Comparator.comparing(u -> u.name().toLowerCase(Locale.ROOT)));
		boolean quick = Access.tier(p) >= 3;
		int pages = Math.max(1, (users.size() + PAGE - 1) / PAGE);
		page = Math.max(0, Math.min(page, pages - 1));
		List<DialogBody> body = new ArrayList<>();
		body.add(line(Component.literal((quick ? Lang.get(p, "whitelist.hint") + "\n" : "") + Lang.get(p, "players.page", page + 1, pages))));
		List<Input> inputs = quick ? List.of(new Input("name", new TextInput(300, Lang.c(p, "whitelist.field"), true, "", 16, Optional.empty()))) : List.of();
		List<ActionButton> actions = new ArrayList<>();
		CompoundTag pageTag = new CompoundTag();
		pageTag.putInt("page", page);
		if (quick) {
			// first, on top: the add button belongs to the input above the list
			actions.add(button(Lang.c(p, "button.wl_add"), 200, "wl_add", pageTag));
			actions.add(button(Lang.c(p, "button.wl_reload"), 90, "wl_reload", pageTag));
		}
		for (int i = page * PAGE; i < users.size() && i < (page + 1) * PAGE; i++) {
			NameAndId u = users.get(i);
			CompoundTag with = tag("id", u.id().toString());
			with.putInt("page", page);
			with.putString("from", "whitelist");
			actions.add(button(Component.literal(Audit.clean(u.name())), quick ? 200 : 280, "player", with));
			if (quick) {
				actions.add(button(Lang.c(p, "button.remove"), 90, "wl_remove", with));
			}
		}
		List<ActionButton> nav = new ArrayList<>();
		if (page > 0) {
			CompoundTag with = new CompoundTag();
			with.putInt("page", page - 1);
			nav.add(button(Lang.c(p, "menu.prev"), 200, "whitelist", with));
		}
		if (page < pages - 1) {
			CompoundTag with = new CompoundTag();
			with.putInt("page", page + 1);
			nav.add(button(Lang.c(p, "menu.next"), 200, "whitelist", with));
		}
		withNav(actions, nav);
		show(p, new MultiActionDialog(common(Lang.c(p, "whitelist.title", users.size()), body, inputs),
			actions, Optional.of(back(p, "menu", null)), quick ? 2 : 1));
	}

	/** Online player, else Mojang (online mode, like the vanilla commands) or the offline UUID of the name as typed. */
	private static Optional<NameAndId> resolveName(MinecraftServer s, String name) {
		ServerPlayer online = s.getPlayerList().getPlayerByName(name);
		if (online != null) {
			return Optional.of(online.nameAndId());
		}
		return s.usesAuthentication() ? s.services().nameToIdCache().get(name) : Optional.of(NameAndId.createOffline(name));
	}

	/** A roster row for someone the roster does not list (never seen here), for the rank checks. */
	private static Roster.Row rowFor(MinecraftServer s, NameAndId nid) {
		ServerPlayer online = s.getPlayerList().getPlayer(nid.id());
		boolean admin = Admins.isAdmin(nid.id(), nid.name());
		int op = online != null ? Access.opLevel(online) : Access.realLevel(s, nid);
		return new Roster.Row(nid.id(), nid.name(), online != null, admin ? 5 : op, admin, s.getPlayerList().getWhiteList().isWhiteListed(nid), 0, 0);
	}

	private static void whitelistAdd(ServerPlayer p, CompoundTag t) {
		MinecraftServer s = p.level().getServer();
		String name = t.getStringOr("name", "").strip();
		CompoundTag back = new CompoundTag();
		back.putInt("page", t.getIntOr("page", 0));
		if (!PLAYER_NAME.matcher(name).matches()) {
			done(p, Lang.c(p, "denied.wl_name").withStyle(ChatFormatting.RED), "whitelist", back);
			return;
		}
		Optional<NameAndId> known = resolveName(s, name);
		if (known.isEmpty()) {
			done(p, Lang.c(p, "denied.wl_unknown", name).withStyle(ChatFormatting.RED), "whitelist", back);
			return;
		}
		NameAndId nid = known.get();
		if (s.getPlayerList().getBans().isBanned(nid)) {
			done(p, Lang.c(p, "denied.wl_banned", nid.name()).withStyle(ChatFormatting.RED), "whitelist", back);
		} else if (!s.getPlayerList().getWhiteList().add(new UserWhiteListEntry(nid))) {
			done(p, Lang.c(p, "denied.wl_has", nid.name()).withStyle(ChatFormatting.RED), "whitelist", back);
		} else {
			Audit.event(p, "added " + nid.name() + " (" + nid.id() + ") to the whitelist via menu");
			done(p, Lang.c(p, "result.wl_added", nid.name()), "whitelist", back);
		}
	}

	private static void whitelistRemove(ServerPlayer p, CompoundTag t) {
		MinecraftServer s = p.level().getServer();
		Roster.Row r = find(p, t.getStringOr("id", ""));
		if (r == null) {
			doneBack(p, Lang.c(p, "denied.unknown").withStyle(ChatFormatting.RED), t);
			return;
		}
		String denied = why(p, r, null, "wl_remove");
		if (denied != null) {
			doneBack(p, Lang.c(p, denied).withStyle(ChatFormatting.RED), t);
			return;
		}
		s.getPlayerList().getWhiteList().remove(new NameAndId(r.id(), r.name()));
		ServerPlayer target = s.getPlayerList().getPlayer(r.id());
		// like /whitelist remove with enforce-whitelist, but only where the kick rule (downwards) allows it
		if (target != null && s.isEnforceWhitelist() && s.isUsingWhitelist() && deny(p, r, true) == null) {
			target.connection.disconnect(Component.translatable("multiplayer.disconnect.not_whitelisted"));
		}
		Audit.event(p, "removed " + r.name() + " (" + r.id() + ") from the whitelist via menu");
		doneBack(p, Lang.c(p, "result.wl_removed", r.name()), t);
	}

	// ---- ban someone the server does not know ----

	private static List<Input> banInputs(ServerPlayer p) {
		Input reason = new Input("reason", new TextInput(300, Lang.c(p, "player.reason"), true, "", REASON_MAX, Optional.empty()));
		return List.of(reason, durationInput(p));
	}

	private static void banNew(ServerPlayer p, CompoundTag t) {
		MinecraftServer s = p.level().getServer();
		String name = t.getStringOr("nm", "");
		if (!PLAYER_NAME.matcher(name).matches()) {
			doneBack(p, Lang.c(p, "denied.wl_name").withStyle(ChatFormatting.RED), t);
			return;
		}
		Optional<NameAndId> nid = resolveName(s, name);
		if (nid.isEmpty()) {
			doneBack(p, Lang.c(p, "denied.wl_unknown", name).withStyle(ChatFormatting.RED), t);
			return;
		}
		NameAndId n = nid.get();
		String denied = s.getPlayerList().getBans().isBanned(n) ? "why.banned" : deny(p, rowFor(s, n), false);
		if (denied != null) {
			Audit.event(p, "was refused ban on " + n.name() + " (" + denied + ")");
			doneBack(p, Component.literal(Lang.get(p, denied)).withStyle(ChatFormatting.RED), t);
			return;
		}
		CompoundTag yes = keep(t, tag("nm", n.name()));
		yes.putString("uid", n.id().toString());
		show(p, new ConfirmationDialog(common(Lang.c(p, "confirm.ban.title", n.name()), List.of(line(Lang.c(p, "confirm.ban_new.body", n.id()))), banInputs(p)),
			button(Lang.c(p, "button.ban"), 140, "do_ban_new", yes),
			button(Lang.c(p, "menu.cancel"), 140, "search", keep(t, new CompoundTag()))));
	}

	private static void doBanNew(ServerPlayer p, CompoundTag t) {
		MinecraftServer s = p.level().getServer();
		String name = t.getStringOr("nm", "");
		Optional<NameAndId> nid = PLAYER_NAME.matcher(name).matches() ? resolveName(s, name) : Optional.empty();
		// the UUID comes from the client: it must be the one the name resolves to
		if (nid.isEmpty() || !nid.get().id().toString().equals(t.getStringOr("uid", ""))) {
			doneBack(p, Lang.c(p, "denied.unknown").withStyle(ChatFormatting.RED), t);
			return;
		}
		NameAndId n = nid.get();
		String denied = s.getPlayerList().getBans().isBanned(n) ? "why.banned" : deny(p, rowFor(s, n), false);
		if (denied != null) {
			Audit.event(p, "was refused ban on " + n.name() + " (" + denied + ")");
			doneBack(p, Component.literal(Lang.get(p, denied)).withStyle(ChatFormatting.RED), t);
			return;
		}
		String reason = reasonOf(p, t, "player.default_reason");
		UserBanList bans = s.getPlayerList().getBans();
		bans.add(new UserBanListEntry(n, new Date(), p.getGameProfile().name(), expiry(durationOf(t)), reason));
		save(bans::save);
		ServerPlayer target = s.getPlayerList().getPlayer(n.id());
		if (target != null) {
			target.connection.disconnect(Component.translatable("multiplayer.disconnect.banned.reason", reason));
		}
		Audit.event(p, "banned name " + n.name() + " (" + n.id() + ") via menu, not in the roster: " + reason);
		doneBack(p, Lang.c(p, "result.banned", n.name()), t);
	}

	private static void banNewIp(ServerPlayer p, CompoundTag t) {
		MinecraftServer s = p.level().getServer();
		String raw = t.getStringOr("ip", "");
		if (!InetAddresses.isInetAddress(raw)) {
			doneBack(p, Lang.c(p, "denied.ip_invalid").withStyle(ChatFormatting.RED), t);
			return;
		}
		String ip = InetAddresses.forString(raw).getHostAddress();
		String denied = findBan(s, true, ip) != null ? "why.ip_banned" : ip.equals(Guard.ipOf(p.connection.getRemoteAddress())) ? "denied.shared_ip" : null;
		if (denied != null) {
			Audit.event(p, "was refused ban IP " + ip + " (" + denied + ")");
			doneBack(p, Component.literal(Lang.get(p, denied)).withStyle(ChatFormatting.RED), t);
			return;
		}
		CompoundTag yes = keep(t, tag("ip", ip));
		show(p, new ConfirmationDialog(common(Lang.c(p, "confirm.ban_ip.title", ip), List.of(line(Lang.c(p, "confirm.ban_ip_new.body", ip))), banInputs(p)),
			button(Lang.c(p, "button.ban_ip"), 140, "do_ban_new_ip", yes),
			button(Lang.c(p, "menu.cancel"), 140, "search", keep(t, new CompoundTag()))));
	}

	private static void doBanNewIp(ServerPlayer p, CompoundTag t) {
		MinecraftServer s = p.level().getServer();
		String raw = t.getStringOr("ip", "");
		if (!InetAddresses.isInetAddress(raw)) {
			doneBack(p, Lang.c(p, "denied.ip_invalid").withStyle(ChatFormatting.RED), t);
			return;
		}
		String ip = InetAddresses.forString(raw).getHostAddress();
		if (findBan(s, true, ip) != null || ip.equals(Guard.ipOf(p.connection.getRemoteAddress()))) {
			doneBack(p, Component.literal(Lang.get(p, findBan(s, true, ip) != null ? "why.ip_banned" : "denied.shared_ip")).withStyle(ChatFormatting.RED), t);
			return;
		}
		String reason = reasonOf(p, t, "player.default_reason");
		IpBanList ips = s.getPlayerList().getIpBans();
		ips.add(new IpBanListEntry(ip, new Date(), p.getGameProfile().name(), expiry(durationOf(t)), reason));
		save(ips::save);
		for (ServerPlayer q : new ArrayList<>(s.getPlayerList().getPlayersWithAddress(ip))) {
			q.connection.disconnect(Component.translatable("multiplayer.disconnect.banned_ip.reason", reason));
		}
		Audit.event(p, "banned IP " + ip + " via menu, typed in: " + reason);
		doneBack(p, Lang.c(p, "result.banned_ip_addr", ip), t);
	}

	// ---- search ----

	private static void searchForm(ServerPlayer p, String q) {
		String hint = Lang.get(p, Admins.isAdmin(p) ? "search.hint_admin" : "search.hint");
		Input field = new Input("query", new TextInput(300, Lang.c(p, "search.field"), true, Audit.clean(q), 64, Optional.empty()));
		show(p, new MultiActionDialog(common(Lang.c(p, "search.title"), List.of(line(Component.literal(hint))), List.of(field)),
			List.of(button(Lang.c(p, "button.search"), 200, "search", null)), Optional.of(back(p, "menu", null)), 1));
	}

	private static boolean contains(String text, String needle) {
		return text != null && text.toLowerCase(Locale.ROOT).contains(needle);
	}

	/**
	 * Players and ban lists in one list, every player once: a banned player shows as a ban entry (Unban),
	 * everyone else with the usual buttons. Name, UUID; admins also match addresses (also IP bans).
	 */
	private static void searchResults(ServerPlayer p, String query) {
		String q = Audit.clean(query == null ? "" : query).strip();
		if (q.isEmpty()) {
			searchForm(p, "");
			return;
		}
		String needle = q.toLowerCase(Locale.ROOT);
		// UUIDs and addresses only match when the text looks like one: a "6" must not hit every UUID or IP with a 6 in it
		boolean uuidLike = needle.length() >= 6 && needle.matches("[0-9a-f-]+");
		boolean ipLike = needle.matches("[0-9a-f:.]+") && (needle.contains(".") || needle.contains(":"));
		MinecraftServer s = p.level().getServer();
		int tier = Access.tier(p);
		boolean admin = Admins.isAdmin(p);
		boolean quick = tier >= 3;
		Map<String, Ban> nameBans = new HashMap<>();
		if (tier >= 2) {
			for (Ban b : bans(s, false)) {
				if (!b.key.isEmpty()) {
					nameBans.put(b.key, b);
				}
			}
		}
		List<Roster.Row> found = new ArrayList<>();
		java.util.Set<UUID> seen = new java.util.HashSet<>();
		for (Roster.Row r : Roster.rows(s, p, tier >= 2)) {
			boolean hit = contains(r.name(), needle) || uuidLike && contains(r.id().toString(), needle)
				|| admin && ipLike && Roster.ips(r.id()).stream().anyMatch(ip -> contains(ip, needle));
			if (hit && seen.add(r.id())) {
				found.add(r);
			}
		}
		for (Ban b : nameBans.values()) {
			if ((contains(b.target, needle) || uuidLike && contains(b.key, needle)) && !seen.contains(UUID.fromString(b.key))) {
				Roster.Row r = find(p, b.key);
				if (r != null && seen.add(r.id())) {
					found.add(r);
				}
			}
		}
		List<Ban> ipHits = new ArrayList<>();
		if (admin) {
			for (Ban b : bans(s, true)) {
				if (ipLike && contains(b.target, needle) || Roster.namesForIp(b.target).stream().anyMatch(n -> contains(n, needle))) {
					ipHits.add(b);
				}
			}
		}
		int total = found.size() + ipHits.size();
		List<ActionButton> actions = new ArrayList<>();
		int shown = 0;
		for (Roster.Row r : found) {
			if (shown++ >= PAGE) {
				break;
			}
			CompoundTag with = tag("id", r.id().toString());
			with.putInt("page", 0);
			with.putString("from", "search");
			with.putString("q", q);
			playerRow(p, actions, r, nameBans.get(r.id().toString()), with, quick, "search");
		}
		for (Ban b : ipHits) {
			if (shown++ >= PAGE) {
				break;
			}
			List<String> names = Roster.namesForIp(b.target);
			CompoundTag with = tag("target", b.key);
			with.putInt("page", 0);
			with.putString("from", "search");
			with.putString("q", q);
			String label = b.target + " (" + (names.isEmpty() ? "?" : String.join(", ", names)) + ")";
			actions.add(button(Component.literal(shorten(Audit.clean(label), 30) + " [IP]"), 170, "ip_detail", with));
			CompoundTag un = keep(with, tag("kind", "ip"));
			un.putString("target", b.key);
			actions.add(btn(p, Lang.c(p, "button.kick"), 46, "kick", with, "why.ip_entry", "search"));
			actions.add(button(Lang.c(p, "button.unban_ip"), 80, "unban", un));
			actions.add(btn(p, Lang.c(p, "button.forget"), 60, "forget", with, "why.ip_entry", "search"));
			actions.add(btn(p, Lang.c(p, "button.wl_remove_short"), 40, "wl_remove", with, "why.ip_entry", "search"));
		}
		if (quick) {
			boolean exact = found.stream().anyMatch(r -> r.name().equalsIgnoreCase(q));
			CompoundTag with = new CompoundTag();
			with.putInt("page", 0);
			with.putString("from", "search");
			with.putString("q", q);
			if (!exact && PLAYER_NAME.matcher(q).matches()) {
				with.putString("nm", q);
				actions.add(btn(p, Component.literal("+ " + q), 170, "noop", with, "why.not_known", "search"));
				actions.add(btn(p, Lang.c(p, "button.kick"), 46, "kick", with, "denied.offline", "search"));
				actions.add(button(Lang.c(p, "button.ban"), 66, "ban_new", with));
				actions.add(btn(p, Lang.c(p, "button.forget"), 60, "forget", with, "why.not_known", "search"));
				actions.add(btn(p, Lang.c(p, "button.wl_remove_short"), 40, "wl_remove", with, "why.not_whitelisted", "search"));
			}
			if (admin && InetAddresses.isInetAddress(q) && findBan(s, true, q) == null) {
				CompoundTag ipTag = with.copy();
				ipTag.putString("ip", q);
				actions.add(btn(p, Component.literal("+ " + q + " [IP]"), 170, "noop", ipTag, "why.address", "search"));
				actions.add(btn(p, Lang.c(p, "button.kick"), 46, "kick", ipTag, "why.address", "search"));
				actions.add(button(Lang.c(p, "button.ban_ip"), 66, "ban_new_ip", ipTag));
				actions.add(btn(p, Lang.c(p, "button.forget"), 60, "forget", ipTag, "why.address", "search"));
				actions.add(btn(p, Lang.c(p, "button.wl_remove_short"), 40, "wl_remove", ipTag, "why.address", "search"));
			}
		}
		List<DialogBody> body = new ArrayList<>();
		body.add(line(Component.literal(total == 0 ? Lang.get(p, "search.none", q) : Lang.get(p, "search.count", total)
			+ (total > PAGE ? "\n" + Lang.get(p, "search.more", PAGE) : ""))));
		CompoundTag backTag = tag("q", q);
		show(p, new MultiActionDialog(common(Lang.c(p, "search.results", q), body, List.of()),
			actions.isEmpty() ? List.of(button(Lang.c(p, "button.search_again"), 200, "search_form", backTag)) : actions,
			actions.isEmpty() ? Optional.empty() : Optional.of(button(Lang.c(p, "button.search_again"), 200, "search_form", backTag)), quick ? 5 : 1));
	}

	private static Roster.Row find(ServerPlayer p, String uuid) {
		try {
			UUID id = UUID.fromString(uuid);
			MinecraftServer s = p.level().getServer();
			for (Roster.Row r : Roster.rows(s, p, true)) {
				if (r.id().equals(id)) {
					return r;
				}
			}
			// banned and never seen here: only the ban list knows the name
			Ban b = findBan(s, false, uuid);
			if (b != null) {
				return new Roster.Row(id, b.target, false, 0, false, false, 0, 0);
			}
		} catch (IllegalArgumentException e) {
			// forged payload
		}
		return null;
	}

	private static String durationOf(CompoundTag t) {
		String d = t.getStringOr("duration", "perm");
		for (String known : DURATIONS) {
			if (known.equals(d)) {
				return d;
			}
		}
		return "perm";
	}

	private static Date expiry(String duration) {
		for (int i = 0; i < DURATIONS.length; i++) {
			if (DURATIONS[i].equals(duration)) {
				return new Date(System.currentTimeMillis() + DURATION_HOURS[i] * 3_600_000L);
			}
		}
		return new Date(System.currentTimeMillis() + DURATION_HOURS[DURATIONS.length - 1] * 3_600_000L);
	}

	private static Input durationInput(ServerPlayer p) {
		List<SingleOptionInput.Entry> entries = new ArrayList<>();
		for (String d : DURATIONS) {
			entries.add(new SingleOptionInput.Entry(d, Optional.of(Lang.c(p, "duration." + d)), d.equals("perm")));
		}
		return new Input("duration", new SingleOptionInput(300, entries, Lang.c(p, "player.duration"), true));
	}

	/**
	 * Translation key of the reason why p must not kick (or ban) r, or null. Same downwards rule as
	 * the commands (see Hierarchy): admins are unrestricted, everyone else only acts on a lower level.
	 */
	private static String deny(ServerPlayer p, Roster.Row r, boolean kick) {
		if (r.id().equals(p.getUUID())) {
			return "denied.self";
		}
		if (Admins.isAdmin(p)) {
			return null;
		}
		MinecraftServer server = p.level().getServer();
		return Hierarchy.allowed(server, Access.opLevel(p), new NameAndId(r.id(), r.name()), kick) ? null : "denied.rank";
	}

	private static String playtime(long ticks) {
		long minutes = ticks / 20 / 60;
		return minutes / 60 + " h " + minutes % 60 + " min";
	}

	private static String banBlock(ServerPlayer p, Ban b) {
		String reason = b.reason == null || b.reason.isBlank() ? Lang.get(p, "bans.no_reason") : b.reason;
		return String.join("\n",
			Lang.get(p, "ban.line.since", date(b.created)),
			Lang.get(p, "ban.line.until", b.expires == null ? Lang.get(p, "bans.forever") : date(b.expires.getTime())),
			Lang.get(p, "ban.line.by", Audit.clean(b.source)),
			Lang.get(p, "ban.line.reason", Audit.clean(reason)));
	}

	private static void player(ServerPlayer p, Roster.Row r, CompoundTag t) {
		// the buttons follow what the target looks like, never what it is: an admin is shown as operator 4,
		// so Kick is offered on every equal operator (the click then decides) and Ban on none of them
		MinecraftServer s = p.level().getServer();
		boolean adminViewer = Admins.isAdmin(p);
		String from = fromOf(t);
		Ban ban = findBan(s, false, r.id().toString());
		List<DialogBody> body = new ArrayList<>();
		long first = Roster.firstSeen(r.id());
		String seen = r.online() ? Lang.get(p, "player.online") : r.lastSeen() == 0 ? Lang.get(p, "player.unknown_time") : date(r.lastSeen());
		Roster.Stat st = Roster.stats(s, r.id());
		List<String> lines = new ArrayList<>(List.of(
			Lang.get(p, "player.line.uuid", r.id()),
			Lang.get(p, "player.line.status", Lang.get(p, r.online() ? "player.online" : "player.offline"))
				+ " | " + Lang.get(p, "player.line.op", r.admin() ? "5 (ADMIN)" : String.valueOf(r.op())),
			Lang.get(p, "player.line.whitelist", Lang.get(p, r.whitelisted() ? "player.yes" : "player.no"))
				+ " | " + Lang.get(p, "player.line.admin", Lang.get(p, r.admin() ? "player.yes" : "player.no")),
			Lang.get(p, "player.line.first", first == 0 ? Lang.get(p, "player.unknown_time") : date(first)),
			Lang.get(p, "player.line.seen", seen),
			Lang.get(p, "player.line.playtime", st == null ? Lang.get(p, "player.unknown_time") : playtime(st.playTicks())),
			Lang.get(p, "player.line.blocks", st == null ? Lang.get(p, "player.unknown_time") : st.placed() + " / " + st.mined())));
		if (r.unbannedAt() > 0) {
			lines.add(Lang.get(p, "player.line.unbanned", date(r.unbannedAt())));
		}
		if (adminViewer) {
			List<String> ips = Roster.ips(r.id());
			if (!ips.isEmpty()) {
				lines.add(Lang.get(p, "player.line.ips", String.join(", ", ips)));
			}
		}
		body.add(line(Component.literal(String.join("\n", lines))));
		if (ban != null) {
			body.add(line(Component.literal(Lang.get(p, "ban.heading") + "\n" + banBlock(p, ban)).withStyle(ChatFormatting.RED)));
		}
		List<Input> inputs = List.of();
		List<ActionButton> actions = new ArrayList<>();
		CompoundTag with = keep(t, tag("id", r.id().toString()));
		if (Access.tier(p) >= 3) {
			String wKick = why(p, r, ban, "kick");
			String wBan = why(p, r, ban, "ban");
			if (wKick == null || wBan == null) {
				Input reason = new Input("reason", new TextInput(300, Lang.c(p, "player.reason"), true, "", REASON_MAX, Optional.empty()));
				inputs = wBan == null ? List.of(reason, durationInput(p)) : List.of(reason);
			}
			actions.add(btn(p, Lang.c(p, "button.kick"), 90, "kick", with, wKick, "player"));
			actions.add(btn(p, Lang.c(p, "button.ban"), 90, "ban", with, wBan, "player"));
			if (adminViewer) {
				actions.add(btn(p, Lang.c(p, "button.ban_ip"), 90, "ban_ip", with, why(p, r, ban, "ban_ip"), "player"));
			}
			actions.add(btn(p, Lang.c(p, "button.forget"), 90, "forget", with, why(p, r, ban, "forget"), "player"));
			actions.add(btn(p, Lang.c(p, "button.wl_remove_mid"), 90, "wl_remove", with, why(p, r, ban, "wl_remove"), "player"));
			CompoundTag un = keep(t, tag("kind", "name"));
			un.putString("target", r.id().toString());
			un.putString("id", r.id().toString());
			actions.add(btn(p, Lang.c(p, "button.unban"), 90, "unban", un, why(p, r, ban, "unban"), "player"));
			if (adminViewer) {
				for (int level = 1; level <= 4; level++) {
					actions.add(btn(p, Component.literal("OP " + level), 90, "op" + level, with, why(p, r, ban, "op" + level), "player"));
				}
				actions.add(btn(p, Component.literal("ADMIN"), 90, "op_admin", with, why(p, r, ban, "op_admin"), "player"));
				actions.add(btn(p, Lang.c(p, "button.deop"), 90, "deop", with, why(p, r, ban, "deop"), "player"));
				if (GuardConfig.get().grimPunishOps && !r.admin() && r.op() >= 1) {
					actions.add(button(Lang.c(p, Roster.acProtected(r.id()) ? "button.ac_protected" : "button.ac_unprotected"), 280, "ac_protect", with));
				}
			}
		}
		ActionButton exit = back(p, from, keep(t, new CompoundTag()));
		show(p, new MultiActionDialog(common(Lang.c(p, "player.title", r.name()), body, inputs),
			actions.isEmpty() ? List.of(exit) : actions, actions.isEmpty() ? Optional.empty() : Optional.of(exit), 3));
	}

	/** Details of an IP ban (admins only): address, presumed players, ban data. */
	private static void ipDetail(ServerPlayer p, String ip, CompoundTag t) {
		Ban b = findBan(p.level().getServer(), true, ip);
		String from = fromOf(t).equals("search") ? "search" : "ip_bans";
		CompoundTag backTag = keep(t, new CompoundTag());
		if (b == null) {
			done(p, Lang.c(p, "denied.unban").withStyle(ChatFormatting.RED), from, backTag);
			return;
		}
		List<String> names = Roster.namesForIp(ip);
		List<DialogBody> body = List.of(
			line(Component.literal(Lang.get(p, "ip.line.address", Audit.clean(ip)) + "\n"
				+ Lang.get(p, "bans.names", names.isEmpty() ? "?" : Audit.clean(String.join(", ", names))))),
			line(Component.literal(Lang.get(p, "ban.heading") + "\n" + banBlock(p, b)).withStyle(ChatFormatting.RED)));
		CompoundTag un = keep(t, tag("kind", "ip"));
		un.putString("target", b.key);
		show(p, new MultiActionDialog(common(Lang.c(p, "ip.title", ip), body, List.of()),
			List.of(button(Lang.c(p, "button.unban_ip"), 200, "unban", un)), Optional.of(back(p, from, backTag)), 1));
	}

	private static void confirmForget(ServerPlayer p, Roster.Row r, CompoundTag t) {
		CompoundTag yes = keep(t, tag("id", r.id().toString()));
		CompoundTag no = keep(t, tag("id", r.id().toString()));
		show(p, new ConfirmationDialog(common(Lang.c(p, "confirm.forget.title", r.name()), List.of(line(Lang.c(p, "confirm.forget.body"))), List.of()),
			button(Lang.c(p, "button.forget"), 140, "do_forget", yes),
			button(Lang.c(p, "menu.cancel"), 140, "player", no)));
	}

	/** OP 1-4, ADMIN and Deop: admins only, never on themselves. */
	private static void rank(ServerPlayer p, String action, CompoundTag t) {
		MinecraftServer s = p.level().getServer();
		Roster.Row r = find(p, t.getStringOr("id", ""));
		if (r == null) {
			doneBack(p, Lang.c(p, "denied.unknown").withStyle(ChatFormatting.RED), t);
			return;
		}
		String denied = why(p, r, null, action);
		if (denied != null) {
			doneBack(p, Lang.c(p, denied).withStyle(ChatFormatting.RED), t);
			return;
		}
		NameAndId nid = new NameAndId(r.id(), r.name());
		String result;
		switch (action) {
			case "op_admin" -> {
				Admins.add(r.id());
				result = "ADMIN";
			}
			case "deop" -> {
				Admins.remove(r.id(), r.name());
				s.getPlayerList().deop(nid);
				result = Lang.get(p, "rank.none");
			}
			default -> {
				int level = action.charAt(2) - '0';
				Admins.remove(r.id(), r.name());
				s.getPlayerList().op(nid, Optional.of(LevelBasedPermissionSet.forLevel(PermissionLevel.byId(level))), Optional.empty());
				result = "OP " + level;
			}
		}
		syncTags(s, false);
		Audit.event(p, "set the rank of " + r.name() + " (" + r.id() + ") to " + result + " via menu");
		done(p, Lang.c(p, "result.rank", r.name(), result), "player", keep(t, tag("id", r.id().toString())));
	}

	private static void confirm(ServerPlayer p, Roster.Row r, String action, String reason, String duration, String address, CompoundTag t) {
		boolean ip = action.equals("ban_ip");
		CompoundTag yes = keep(t, tag("id", r.id().toString()));
		yes.putString("reason", reason);
		yes.putString("duration", duration);
		CompoundTag no = keep(t, tag("id", r.id().toString()));
		Component text = Component.literal((ip ? Lang.get(p, "confirm.ban_ip.body", address, reason) : Lang.get(p, "confirm.ban.body", reason))
			+ "\n" + Lang.get(p, "confirm.duration", Lang.get(p, "duration." + duration)));
		show(p, new ConfirmationDialog(common(Lang.c(p, ip ? "confirm.ban_ip.title" : "confirm.ban.title", r.name()), List.of(line(text)), List.of()),
			button(Lang.c(p, ip ? "button.ban_ip" : "button.ban"), 140, "do_" + action, yes),
			button(Lang.c(p, "menu.cancel"), 140, "player", no)));
	}

	private static void done(ServerPlayer p, Component text, int page) {
		done(p, text, "players", page);
	}

	private static void done(ServerPlayer p, Component text, String backAction, int page) {
		CompoundTag with = new CompoundTag();
		with.putInt("page", page);
		done(p, text, backAction, with);
	}

	private static void done(ServerPlayer p, Component text, String backAction, CompoundTag with) {
		show(p, new MultiActionDialog(common(Lang.c(p, "menu.title"), List.of(line(text)), List.of()),
			List.of(button(Lang.c(p, "menu.ok"), 200, backAction, with)), Optional.empty(), 1));
	}

	// ---- Grim settings (admins) ----

	private static Input field(ServerPlayer p, String id, String labelKey, String value) {
		return new Input(id, new TextInput(300, Lang.c(p, labelKey), true, value, 400, Optional.empty()));
	}

	/** Mode and thresholds of the Grim anti-cheat (notice: a line above, e.g. "saved" or what was wrong). */
	private static void grim(ServerPlayer p, Component notice) {
		GuardConfig c = GuardConfig.get();
		List<DialogBody> body = new ArrayList<>();
		if (notice != null) {
			body.add(line(notice));
		}
		body.add(line(Lang.c(p, net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("grimac") ? "grim.found" : "grim.missing")));
		List<SingleOptionInput.Entry> modes = new ArrayList<>();
		for (Punish.Mode m : Punish.Mode.values()) {
			modes.add(new SingleOptionInput.Entry(m.name(), Optional.of(Lang.c(p, "grim.mode." + m.name())), m == Punish.mode()));
		}
		List<Input> inputs = List.of(
			new Input("mode", new SingleOptionInput(300, modes, Lang.c(p, "grim.f.mode"), true)),
			field(p, "action_score", "grim.f.action_score", Punish.number(c.grimActionScore)),
			field(p, "severe_score", "grim.f.severe_score", Punish.number(c.grimSevereScore)),
			field(p, "window", "grim.f.window", String.valueOf(c.grimWindowSeconds)),
			field(p, "cooldown", "grim.f.cooldown", String.valueOf(c.grimActionCooldownSeconds)),
			field(p, "forgive", "grim.f.forgive", String.valueOf(c.grimForgiveDays)),
			new Input("ops", new BooleanInput(Lang.c(p, "grim.f.ops"), c.grimPunishOps, "true", "false")));
		show(p, new MultiActionDialog(common(Lang.c(p, "grim.title"), body, inputs),
			List.of(button(Lang.c(p, "grim.save"), 200, "grim_save", null), button(Lang.c(p, "grim.more"), 200, "grim_more", null)),
			Optional.of(back(p, "menu", null)), 1));
	}

	/** Ladder and check weights. */
	private static void grimMore(ServerPlayer p, Component notice) {
		GuardConfig c = GuardConfig.get();
		List<DialogBody> body = new ArrayList<>();
		if (notice != null) {
			body.add(line(notice));
		}
		body.add(line(Lang.c(p, "grim.more.hint")));
		List<Input> inputs = List.of(
			field(p, "ladder", "grim.f.ladder", String.join(", ", c.grimLadder)),
			field(p, "default_weight", "grim.f.default_weight", Punish.number(c.grimDefaultWeight)),
			field(p, "weights", "grim.f.weights", Punish.formatWeights(c.grimWeights)));
		show(p, new MultiActionDialog(common(Lang.c(p, "grim.more.title"), body, inputs),
			List.of(button(Lang.c(p, "grim.save"), 200, "grim_more_save", null)), Optional.of(back(p, "grim", null)), 1));
	}

	/** A number in [min, max] from the text of an input, NaN if it is none. */
	private static double number(CompoundTag t, String key, double min, double max) {
		try {
			double v = Double.parseDouble(t.getStringOr(key, "").strip().replace(',', '.'));
			return v >= min && v <= max ? v : Double.NaN;
		} catch (NumberFormatException e) {
			return Double.NaN;
		}
	}

	/** Details button of an operator: protect him from anti-cheat kicks and bans (or not). Admins only, rechecked here. */
	private static void acProtect(ServerPlayer p, CompoundTag t) {
		Roster.Row r = find(p, t.getStringOr("id", ""));
		if (r == null || r.admin() || r.op() < 1 || !GuardConfig.get().grimPunishOps) {
			doneBack(p, Lang.c(p, "denied.unknown").withStyle(ChatFormatting.RED), t);
			return;
		}
		boolean on = !Roster.acProtected(r.id());
		Roster.setAcProtected(new NameAndId(r.id(), r.name()), on);
		Audit.event(p, (on ? "protected " : "unprotected ") + r.name() + " (" + r.id() + ") against anti-cheat kicks and bans via menu");
		player(p, r, t);
	}

	private static void grimSave(ServerPlayer p, CompoundTag t) {
		double action = number(t, "action_score", 1, 100000);
		double severe = number(t, "severe_score", 1, 1000000);
		double window = number(t, "window", 10, 86400);
		double cooldown = number(t, "cooldown", 5, 3600);
		double forgive = number(t, "forgive", 1, 3650);
		String bad = Double.isNaN(action) ? "grim.f.action_score" : Double.isNaN(severe) || severe < action ? "grim.f.severe_score" : Double.isNaN(window) ? "grim.f.window"
			: Double.isNaN(cooldown) ? "grim.f.cooldown" : Double.isNaN(forgive) ? "grim.f.forgive" : null;
		if (bad != null) {
			grim(p, Lang.c(p, "grim.invalid", Lang.get(p, bad)).withStyle(ChatFormatting.RED));
			return;
		}
		GuardConfig c = GuardConfig.get();
		Punish.Mode mode;
		try {
			mode = Punish.Mode.valueOf(t.getStringOr("mode", "LOG").toUpperCase(Locale.ROOT));
		} catch (IllegalArgumentException e) {
			grim(p, Lang.c(p, "grim.invalid", Lang.get(p, "grim.f.mode")).withStyle(ChatFormatting.RED));
			return;
		}
		c.grimMode = mode.name();
		c.grimActionScore = action;
		c.grimSevereScore = severe;
		c.grimWindowSeconds = (int) window;
		c.grimActionCooldownSeconds = (int) cooldown;
		c.grimForgiveDays = (int) forgive;
		c.grimPunishOps = t.getStringOr("ops", "").equals("true") || t.getBooleanOr("ops", false);
		GuardConfig.save();
		Audit.event(p, "changed the Grim settings via menu: mode " + mode + ", action score " + Punish.number(action) + ", severe score " + Punish.number(severe)
			+ ", window " + (int) window + " s, cooldown " + (int) cooldown + " s, forgive " + (int) forgive + " days, punish operators " + c.grimPunishOps);
		grim(p, Lang.c(p, "grim.saved").withStyle(ChatFormatting.GREEN));
	}

	private static void grimMoreSave(ServerPlayer p, CompoundTag t) {
		List<String> ladder = Punish.parseLadder(t.getStringOr("ladder", ""));
		double def = number(t, "default_weight", 0, 1000);
		Map<String, Double> weights = Punish.parseWeights(t.getStringOr("weights", ""));
		String bad = ladder == null ? "grim.f.ladder" : Double.isNaN(def) ? "grim.f.default_weight" : weights == null ? "grim.f.weights" : null;
		if (bad != null) {
			grimMore(p, Lang.c(p, "grim.invalid", Lang.get(p, bad)).withStyle(ChatFormatting.RED));
			return;
		}
		GuardConfig c = GuardConfig.get();
		c.grimLadder = ladder;
		c.grimDefaultWeight = def;
		c.grimWeights = weights;
		GuardConfig.save();
		Audit.event(p, "changed the Grim ladder and weights via menu: ladder " + String.join(",", ladder) + ", default weight " + Punish.number(def)
			+ ", weights " + Audit.clean(Punish.formatWeights(weights)));
		grimMore(p, Lang.c(p, "grim.saved").withStyle(ChatFormatting.GREEN));
	}

	// ---- clicks ----

	/** A dialog button of ours was clicked (server thread). Always answers, the client waits for it. */
	public static void click(ServerPlayer p, Identifier id, Optional<Tag> payload) {
		int need = switch (id.getPath()) {
			case "menu", "players", "player", "noop", "search", "search_form" -> 1;
			case "ip_bans", "name_bans", "ip_detail", "whitelist" -> 2;
			case "log", "grim", "grim_save", "grim_more", "grim_more_save" -> 3;
			case "unban", "do_unban", "kick", "ban", "ban_ip", "do_ban", "do_ban_ip", "forget", "do_forget", "wl_add", "wl_remove", "wl_reload",
				"ban_new", "do_ban_new", "ban_new_ip", "do_ban_new_ip",
				"op1", "op2", "op3", "op4", "op_admin", "deop", "ac_protect" -> 3;
			default -> 99;
		};
		CompoundTag t = payload.filter(CompoundTag.class::isInstance).map(CompoundTag.class::cast).orElseGet(CompoundTag::new);
		String path = id.getPath();
		boolean adminOnly = path.startsWith("op") || path.equals("deop") || path.equals("ac_protect");
		boolean ipOnly = adminOnly || path.equals("ban_new_ip") || path.equals("do_ban_new_ip") || path.equals("ip_bans") || path.equals("ip_detail") || path.equals("log") || path.startsWith("grim") || path.equals("ban_ip") || path.equals("do_ban_ip")
			|| (path.equals("unban") || path.equals("do_unban")) && t.getStringOr("kind", "").equals("ip");
		if (Access.tier(p) < need || ipOnly && !Admins.isAdmin(p)) {
			Audit.event(p, "sent ServerGuard menu click above their rights: " + id);
			p.sendSystemMessage(Lang.c(p, "menu.denied").withStyle(ChatFormatting.RED));
			clear(p);
			return;
		}
		int page = t.getIntOr("page", 0);
		switch (id.getPath()) {
			case "menu" -> open(p);
			case "ip_bans" -> banList(p, true, page);
			case "name_bans" -> banList(p, false, page);
			case "unban" -> confirmUnban(p, t, page);
			case "do_unban" -> doUnban(p, t, page);
			case "players" -> players(p, page);
			case "log" -> {
				LogPrefs.set(p, LogPrefs.off(p.getUUID()));
				Audit.event(p, "switched the chat log " + (LogPrefs.off(p.getUUID()) ? "off" : "on"));
				open(p);
			}
			case "ac_protect" -> acProtect(p, t);
			case "grim" -> grim(p, null);
			case "grim_save" -> grimSave(p, t);
			case "grim_more" -> grimMore(p, null);
			case "grim_more_save" -> grimMoreSave(p, t);
			case "player" -> {
				Roster.Row r = find(p, t.getStringOr("id", ""));
				if (r == null) {
					done(p, Lang.c(p, "denied.unknown").withStyle(ChatFormatting.RED), page);
				} else {
					player(p, r, t);
				}
			}
			case "ip_detail" -> ipDetail(p, t.getStringOr("target", ""), t);
			case "whitelist" -> whitelist(p, page);
			case "ban_new" -> banNew(p, t);
			case "do_ban_new" -> doBanNew(p, t);
			case "ban_new_ip" -> banNewIp(p, t);
			case "do_ban_new_ip" -> doBanNewIp(p, t);
			case "wl_add" -> whitelistAdd(p, t);
			case "wl_remove" -> whitelistRemove(p, t);
			case "wl_reload" -> {
				p.level().getServer().getPlayerList().reloadWhiteList();
				Audit.event(p, "reloaded the whitelist via menu");
				whitelist(p, page);
			}
			case "search" -> searchResults(p, t.contains("query") ? t.getStringOr("query", "") : t.getStringOr("q", ""));
			case "search_form" -> searchForm(p, t.getStringOr("q", ""));
			case "noop" -> {
				switch (t.getStringOr("back", "")) {
					case "search" -> searchResults(p, t.getStringOr("q", ""));
					case "player" -> {
						Roster.Row r = find(p, t.getStringOr("id", ""));
						if (r == null) {
							clear(p);
						} else {
							player(p, r, t);
						}
					}
					case "name_bans" -> banList(p, false, page);
					case "whitelist" -> whitelist(p, page);
					case "ip_bans" -> {
						if (Admins.isAdmin(p)) {
							banList(p, true, page);
						} else {
							clear(p);
						}
					}
					default -> players(p, page);
				}
			}
			case "forget", "do_forget" -> forget(p, id.getPath(), t);
			case "op1", "op2", "op3", "op4", "op_admin", "deop" -> rank(p, id.getPath(), t);
			case "kick", "ban", "ban_ip", "do_ban", "do_ban_ip" -> act(p, id.getPath(), t);
			default -> clear(p);
		}
	}

	private static void forget(ServerPlayer p, String action, CompoundTag t) {
		Roster.Row r = find(p, t.getStringOr("id", ""));
		if (r == null) {
			doneBack(p, Lang.c(p, "denied.unknown").withStyle(ChatFormatting.RED), t);
			return;
		}
		String denied = deny(p, r, false);
		if (denied == null && p.level().getServer().getPlayerList().getPlayer(r.id()) != null) {
			denied = "denied.online";
		}
		if (denied == null && findBan(p.level().getServer(), false, r.id().toString()) != null) {
			denied = "why.banned";
		}
		if (denied != null) {
			Audit.event(p, "was refused forget on " + r.name() + " (" + denied + ")");
			doneBack(p, Component.literal(Lang.get(p, denied)).withStyle(ChatFormatting.RED), t);
		} else if (action.equals("forget")) {
			confirmForget(p, r, t);
		} else {
			Roster.forget(r.id());
			Audit.event(p, "removed " + r.name() + " (" + r.id() + ") from the player list via menu");
			doneBack(p, Lang.c(p, "result.forgotten", r.name()), t);
		}
	}

	private static String reasonOf(ServerPlayer p, CompoundTag t, String fallbackKey) {
		String r = Audit.clean(t.getStringOr("reason", "").strip());
		r = r.length() > REASON_MAX ? r.substring(0, REASON_MAX) : r;
		return r.isBlank() ? Lang.get(p, fallbackKey) : r;
	}

	private static void act(ServerPlayer p, String action, CompoundTag t) {
		MinecraftServer s = p.level().getServer();
		Roster.Row r = find(p, t.getStringOr("id", ""));
		if (r == null) {
			doneBack(p, Lang.c(p, "denied.unknown").withStyle(ChatFormatting.RED), t);
			return;
		}
		String denied = deny(p, r, action.equals("kick"));
		ServerPlayer target = s.getPlayerList().getPlayer(r.id());
		boolean adminActor = Admins.isAdmin(p);
		boolean needsOnline = action.equals("kick") || action.endsWith("ban_ip") && !adminActor;
		if (denied == null && needsOnline && target == null) {
			denied = "denied.offline";
		}
		if (denied == null && !action.endsWith("ban_ip") && findBan(s, false, r.id().toString()) != null && !action.equals("do_ban")) {
			denied = "why.banned";
		}
		// an admin may also ban the last known address of an offline player
		String ip = target != null ? Guard.ipOf(target.connection.getRemoteAddress()) : adminActor ? Roster.lastIp(r.id()) : null;
		if (denied == null && action.endsWith("ban_ip")) {
			String mine = Guard.ipOf(p.connection.getRemoteAddress());
			if (ip == null) {
				denied = target == null ? "denied.no_ip" : "denied.unknown";
			} else if (ip.equals(mine)) {
				denied = "denied.shared_ip";
			} else if (findBan(s, true, ip) != null) {
				denied = "why.ip_banned";
			}
		}
		if (denied != null) {
			Audit.event(p, "was refused " + action + " on " + r.name() + " (" + denied + ")");
			doneBack(p, Component.literal(Lang.get(p, denied)).withStyle(ChatFormatting.RED), t);
			return;
		}
		switch (action) {
			case "ban", "ban_ip" -> confirm(p, r, action, reasonOf(p, t, "player.default_reason"), durationOf(t), ip, t);
			case "kick" -> {
				String reason = reasonOf(p, t, "player.kick_reason");
				target.connection.disconnect(Component.literal(reason));
				Audit.event(p, "kicked " + r.name() + " (" + r.id() + ") via menu: " + reason);
				doneBack(p, Lang.c(p, "result.kicked", r.name()), t);
			}
			case "do_ban" -> {
				String reason = reasonOf(p, t, "player.default_reason");
				UserBanList bans = s.getPlayerList().getBans();
				bans.add(new UserBanListEntry(new NameAndId(r.id(), r.name()), new Date(), p.getGameProfile().name(), expiry(durationOf(t)), reason));
				save(bans::save);
				if (target != null) {
					target.connection.disconnect(Component.translatable("multiplayer.disconnect.banned.reason", reason));
				}
				Audit.event(p, "banned name " + r.name() + " (" + r.id() + ") via menu: " + reason);
				doneBack(p, Lang.c(p, "result.banned", r.name()), t);
			}
			case "do_ban_ip" -> {
				String reason = reasonOf(p, t, "player.default_reason");
				IpBanList ips = s.getPlayerList().getIpBans();
				ips.add(new IpBanListEntry(ip, new Date(), p.getGameProfile().name(), expiry(durationOf(t)), reason));
				save(ips::save);
				for (ServerPlayer q : new ArrayList<>(s.getPlayerList().getPlayersWithAddress(ip))) {
					q.connection.disconnect(Component.translatable("multiplayer.disconnect.banned_ip.reason", reason));
				}
				Audit.event(p, "banned IP " + ip + " of " + r.name() + " (" + r.id() + ") via menu: " + reason);
				doneBack(p, Lang.c(p, "result.banned_ip", r.name()), t);
			}
			default -> clear(p);
		}
	}

	private interface Saver {
		void run() throws IOException;
	}

	private static void save(Saver s) {
		try {
			s.run();
		} catch (IOException | RuntimeException e) {
			DebugLog.error("Ban list save failed", e);
		}
	}
}
