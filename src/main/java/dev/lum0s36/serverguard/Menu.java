package dev.lum0s36.serverguard;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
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
import net.minecraft.server.dialog.input.SingleOptionInput;
import net.minecraft.server.dialog.input.TextInput;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.IpBanList;
import net.minecraft.server.players.IpBanListEntry;
import net.minecraft.server.players.NameAndId;
import net.minecraft.server.players.UserBanList;
import net.minecraft.server.players.UserBanListEntry;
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
		if (Admins.isAdmin(p)) {
			actions.add(button(Lang.c(p, "menu.ip_bans"), 200, "ip_bans", null));
		}
		if (Access.tier(p) >= 2) {
			actions.add(button(Lang.c(p, "menu.name_bans"), 200, "name_bans", null));
		}
		actions.add(button(Lang.c(p, "menu.players"), 200, "players", null));
		if (Admins.isAdmin(p)) {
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

	private static void banList(ServerPlayer p, boolean ip, int page) {
		List<Ban> bans = bans(p.level().getServer(), ip);
		int pages = Math.max(1, (bans.size() + PAGE - 1) / PAGE);
		page = Math.max(0, Math.min(page, pages - 1));
		String self = ip ? "ip_bans" : "name_bans";
		List<DialogBody> body = new ArrayList<>();
		boolean canUnban = Access.tier(p) >= 3;
		body.add(line(Component.literal(bans.isEmpty() ? Lang.get(p, "bans.none")
			: (canUnban ? Lang.get(p, "bans.hint") + "\n" : "") + Lang.get(p, "players.page", page + 1, pages))));
		List<ActionButton> actions = new ArrayList<>();
		for (int i = page * PAGE; i < bans.size() && i < (page + 1) * PAGE; i++) {
			Ban b = bans.get(i);
			String reason = b.reason == null || b.reason.isBlank() ? Lang.get(p, "bans.no_reason") : b.reason;
			if (!canUnban) {
				body.add(line(Component.literal(banText(p, b))));
				continue;
			}
			CompoundTag with = tag("kind", ip ? "ip" : "name");
			with.putString("target", b.key);
			with.putInt("page", page);
			String label = b.target + " - " + reason;
			String tip = banText(p, b);
			if (ip && Admins.isAdmin(p)) {
				List<String> names = Roster.namesForIp(b.target);
				String who = names.isEmpty() ? "?" : String.join(", ", names);
				label = b.target + " (" + who + ")";
				tip += "\n" + Lang.get(p, "bans.names", who);
			}
			actions.add(new ActionButton(new CommonButtonData(Component.literal(shorten(Audit.clean(label), 44)),
				Optional.of(Component.literal(tip)), 280), Optional.of(new CustomAll(id("unban"), Optional.of(with)))));
		}
		if (page > 0) {
			CompoundTag with = new CompoundTag();
			with.putInt("page", page - 1);
			actions.add(button(Lang.c(p, "menu.prev"), 280, self, with));
		}
		if (page < pages - 1) {
			CompoundTag with = new CompoundTag();
			with.putInt("page", page + 1);
			actions.add(button(Lang.c(p, "menu.next"), 280, self, with));
		}
		actions.add(back(p, "menu", null));
		show(p, new MultiActionDialog(common(Lang.c(p, ip ? "bans.ip.title" : "bans.name.title", bans.size()), body, List.of()), actions, Optional.empty(), 1));
	}

	private static Ban findBan(MinecraftServer s, boolean ip, String key) {
		for (Ban b : bans(s, ip)) {
			if (b.key.equals(key)) {
				return b;
			}
		}
		return null;
	}

	private static void confirmUnban(ServerPlayer p, CompoundTag t, int page) {
		boolean ip = t.getStringOr("kind", "").equals("ip");
		String key = t.getStringOr("target", "");
		Ban b = findBan(p.level().getServer(), ip, key);
		String self = ip ? "ip_bans" : "name_bans";
		CompoundTag back = new CompoundTag();
		back.putInt("page", page);
		if (b == null) {
			done(p, Component.literal(Lang.get(p, "denied.unban")).withStyle(ChatFormatting.RED), self, page);
			return;
		}
		CompoundTag yes = tag("kind", ip ? "ip" : "name");
		yes.putString("target", key);
		yes.putInt("page", page);
		show(p, new ConfirmationDialog(common(Lang.c(p, "confirm.unban.title"), List.of(line(Component.literal(banText(p, b)))), List.of()),
			button(Lang.c(p, "button.unban"), 140, "do_unban", yes),
			button(Lang.c(p, "menu.cancel"), 140, self, back)));
	}

	private static void doUnban(ServerPlayer p, CompoundTag t, int page) {
		MinecraftServer s = p.level().getServer();
		boolean ip = t.getStringOr("kind", "").equals("ip");
		String key = t.getStringOr("target", "");
		String self = ip ? "ip_bans" : "name_bans";
		Ban b = findBan(s, ip, key);
		if (b == null) {
			done(p, Component.literal(Lang.get(p, "denied.unban")).withStyle(ChatFormatting.RED), self, page);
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
		done(p, Lang.c(p, "result.unbanned", b.target), self, page);
	}

	private static void players(ServerPlayer p, int page) {
		List<Roster.Row> rows = Roster.rows(p.level().getServer(), p);
		int pages = Math.max(1, (rows.size() + PAGE - 1) / PAGE);
		page = Math.max(0, Math.min(page, pages - 1));
		long online = rows.stream().filter(Roster.Row::online).count();
		List<DialogBody> body = new ArrayList<>();
		body.add(line(Lang.c(p, "players.page", page + 1, pages)));
		if (rows.isEmpty()) {
			body.add(line(Lang.c(p, "players.empty")));
		}
		List<ActionButton> actions = new ArrayList<>();
		for (int i = page * PAGE; i < rows.size() && i < (page + 1) * PAGE; i++) {
			Roster.Row r = rows.get(i);
			MutableComponent label = Component.literal(r.online() ? "● " : "○ ").withStyle(r.online() ? ChatFormatting.GREEN : ChatFormatting.DARK_GRAY)
				.append(Component.literal(r.name()).withStyle(r.online() ? ChatFormatting.WHITE : ChatFormatting.GRAY));
			if (r.admin()) {
				label.append(Component.literal(" [ADMIN]").withStyle(ChatFormatting.RED));
			} else if (r.op() > 0) {
				label.append(Component.literal(" [OP " + r.op() + "]").withStyle(ChatFormatting.GOLD));
			}
			if (r.unbannedAt() > 0) {
				label.append(Component.literal(" [" + Lang.get(p, "player.tag.unbanned") + "]").withStyle(ChatFormatting.AQUA));
			}
			CompoundTag with = tag("id", r.id().toString());
			with.putInt("page", page);
			actions.add(button(label, 240, "player", with));
		}
		if (page > 0) {
			CompoundTag with = new CompoundTag();
			with.putInt("page", page - 1);
			actions.add(button(Lang.c(p, "menu.prev"), 240, "players", with));
		}
		if (page < pages - 1) {
			CompoundTag with = new CompoundTag();
			with.putInt("page", page + 1);
			actions.add(button(Lang.c(p, "menu.next"), 240, "players", with));
		}
		actions.add(back(p, "menu", null));
		show(p, new MultiActionDialog(common(Lang.c(p, "players.title", online, rows.size()), body, List.of()), actions, Optional.empty(), 1));
	}

	private static Roster.Row find(ServerPlayer p, String uuid) {
		try {
			UUID id = UUID.fromString(uuid);
			for (Roster.Row r : Roster.rows(p.level().getServer(), p)) {
				if (r.id().equals(id)) {
					return r;
				}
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

	private static void player(ServerPlayer p, Roster.Row r, int page) {
		// the buttons follow what the target looks like, never what it is: an admin is shown as operator 4,
		// so Kick is offered on every equal operator (the click then decides) and Ban on none of them
		boolean adminViewer = Admins.isAdmin(p);
		int actor = adminViewer ? 5 : Access.opLevel(p);
		boolean self = r.id().equals(p.getUUID());
		boolean actions3 = Access.tier(p) >= 3 && !self;
		boolean showKick = actions3 && r.online() && (adminViewer || r.op() <= actor);
		boolean showBan = actions3 && (adminViewer || r.op() < actor);
		List<DialogBody> body = new ArrayList<>();
		String seen = r.online() ? Lang.get(p, "player.online") : r.lastSeen() == 0 ? Lang.get(p, "player.unknown_time") : date(r.lastSeen());
		body.add(line(Component.literal(String.join("\n",
			Lang.get(p, "player.line.uuid", r.id()),
			Lang.get(p, "player.line.status", Lang.get(p, r.online() ? "player.online" : "player.offline")),
			Lang.get(p, "player.line.op", r.admin() ? "5 (ADMIN)" : String.valueOf(r.op())),
			Lang.get(p, "player.line.whitelist", Lang.get(p, r.whitelisted() ? "player.yes" : "player.no")),
			Lang.get(p, "player.line.admin", Lang.get(p, r.admin() ? "player.yes" : "player.no")),
			Lang.get(p, "player.line.seen", seen),
			r.unbannedAt() > 0 ? Lang.get(p, "player.line.unbanned", date(r.unbannedAt())) : "").strip())));
		List<Input> inputs = List.of();
		List<ActionButton> actions = new ArrayList<>();
		CompoundTag with = tag("id", r.id().toString());
		with.putInt("page", page);
		if (self && Access.tier(p) >= 3) {
			body.add(line(Component.literal(Lang.get(p, "denied.self")).withStyle(ChatFormatting.RED)));
		} else if (Access.tier(p) >= 3 && !showKick && !showBan) {
			body.add(line(Component.literal(Lang.get(p, "denied.rank")).withStyle(ChatFormatting.RED)));
		}
		if (showKick || showBan) {
			Input reason = new Input("reason", new TextInput(300, Lang.c(p, "player.reason"), true, "", REASON_MAX, Optional.empty()));
			inputs = showBan ? List.of(reason, durationInput(p)) : List.of(reason);
			if (showKick) {
				actions.add(button(Lang.c(p, "button.kick"), 140, "kick", with));
			}
			if (showBan) {
				actions.add(button(Lang.c(p, "button.ban"), 140, "ban", with));
				if (adminViewer && (r.online() || Roster.lastIp(r.id()) != null)) {
					actions.add(button(Lang.c(p, "button.ban_ip"), 140, "ban_ip", with));
				}
			}
		}
		CompoundTag backTag = new CompoundTag();
		backTag.putInt("page", page);
		show(p, new MultiActionDialog(common(Lang.c(p, "player.title", r.name()), body, inputs),
			actions.isEmpty() ? List.of(back(p, "players", backTag)) : actions, actions.isEmpty() ? Optional.empty() : Optional.of(back(p, "players", backTag)), 3));
	}

	private static void confirm(ServerPlayer p, Roster.Row r, String action, String reason, String duration, String address, int page) {
		boolean ip = action.equals("ban_ip");
		CompoundTag yes = tag("id", r.id().toString());
		yes.putString("reason", reason);
		yes.putString("duration", duration);
		yes.putInt("page", page);
		CompoundTag no = tag("id", r.id().toString());
		no.putInt("page", page);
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
		show(p, new MultiActionDialog(common(Lang.c(p, "menu.title"), List.of(line(text)), List.of()),
			List.of(button(Lang.c(p, "menu.ok"), 200, backAction, with)), Optional.empty(), 1));
	}

	// ---- clicks ----

	/** A dialog button of ours was clicked (server thread). Always answers, the client waits for it. */
	public static void click(ServerPlayer p, Identifier id, Optional<Tag> payload) {
		int need = switch (id.getPath()) {
			case "menu", "players", "player" -> 1;
			case "ip_bans", "name_bans" -> 2;
			case "log" -> 3;
			case "unban", "do_unban", "kick", "ban", "ban_ip", "do_ban", "do_ban_ip" -> 3;
			default -> 99;
		};
		CompoundTag t = payload.filter(CompoundTag.class::isInstance).map(CompoundTag.class::cast).orElseGet(CompoundTag::new);
		String path = id.getPath();
		boolean ipOnly = path.equals("ip_bans") || path.equals("log") || path.equals("ban_ip") || path.equals("do_ban_ip")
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
			case "player" -> {
				Roster.Row r = find(p, t.getStringOr("id", ""));
				if (r == null) {
					done(p, Lang.c(p, "denied.unknown").withStyle(ChatFormatting.RED), page);
				} else {
					player(p, r, page);
				}
			}
			case "kick", "ban", "ban_ip", "do_ban", "do_ban_ip" -> act(p, id.getPath(), t, page);
			default -> clear(p);
		}
	}

	private static String reasonOf(ServerPlayer p, CompoundTag t, String fallbackKey) {
		String r = Audit.clean(t.getStringOr("reason", "").strip());
		r = r.length() > REASON_MAX ? r.substring(0, REASON_MAX) : r;
		return r.isBlank() ? Lang.get(p, fallbackKey) : r;
	}

	private static void act(ServerPlayer p, String action, CompoundTag t, int page) {
		MinecraftServer s = p.level().getServer();
		Roster.Row r = find(p, t.getStringOr("id", ""));
		if (r == null) {
			done(p, Lang.c(p, "denied.unknown").withStyle(ChatFormatting.RED), page);
			return;
		}
		String denied = deny(p, r, action.equals("kick"));
		ServerPlayer target = s.getPlayerList().getPlayer(r.id());
		boolean adminActor = Admins.isAdmin(p);
		boolean needsOnline = action.equals("kick") || action.endsWith("ban_ip") && !adminActor;
		if (denied == null && needsOnline && target == null) {
			denied = "denied.offline";
		}
		// an admin may also ban the last known address of an offline player
		String ip = target != null ? Guard.ipOf(target.connection.getRemoteAddress()) : adminActor ? Roster.lastIp(r.id()) : null;
		if (denied == null && action.endsWith("ban_ip")) {
			String mine = Guard.ipOf(p.connection.getRemoteAddress());
			if (ip == null) {
				denied = target == null ? "denied.no_ip" : "denied.unknown";
			} else if (ip.equals(mine)) {
				denied = "denied.shared_ip";
			}
		}
		if (denied != null) {
			Audit.event(p, "was refused " + action + " on " + r.name() + " (" + denied + ")");
			done(p, Component.literal(Lang.get(p, denied)).withStyle(ChatFormatting.RED), page);
			return;
		}
		switch (action) {
			case "ban", "ban_ip" -> confirm(p, r, action, reasonOf(p, t, "player.default_reason"), durationOf(t), ip, page);
			case "kick" -> {
				String reason = reasonOf(p, t, "player.kick_reason");
				target.connection.disconnect(Component.literal(reason));
				Audit.event(p, "kicked " + r.name() + " (" + r.id() + ") via menu: " + reason);
				done(p, Lang.c(p, "result.kicked", r.name()), page);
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
				done(p, Lang.c(p, "result.banned", r.name()), page);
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
				done(p, Lang.c(p, "result.banned_ip", r.name()), page);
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
