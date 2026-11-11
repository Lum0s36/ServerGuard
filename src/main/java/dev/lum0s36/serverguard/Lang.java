package dev.lum0s36.serverguard;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;

/**
 * Server-side translations (`assets/serverguard/lang/*.json`). The menu is sent as plain text, so the
 * client needs no mod; the language comes from the client settings of the player (German or English).
 */
public final class Lang {
	private static final Map<String, Map<String, String>> LANGS = new HashMap<>();

	static {
		load("en_us");
		load("de_de");
	}

	private Lang() {
	}

	private static void load(String code) {
		try (InputStream in = Lang.class.getResourceAsStream("/assets/serverguard/lang/" + code + ".json")) {
			if (in != null) {
				Map<String, String> m = new Gson().fromJson(new InputStreamReader(in, StandardCharsets.UTF_8),
					new TypeToken<Map<String, String>>() { }.getType());
				LANGS.put(code, m);
			}
		} catch (IOException | RuntimeException e) {
			DebugLog.error("Language file " + code + " failed to load", e);
		}
	}

	/** Text in the language of the player; falls back to English, then to the key. */
	public static String get(ServerPlayer p, String key, Object... args) {
		String lang = p.clientInformation().language().toLowerCase(Locale.ROOT);
		Map<String, String> m = LANGS.get(lang.startsWith("de") ? "de_de" : "en_us");
		String t = m != null ? m.get(key) : null;
		if (t == null && LANGS.get("en_us") != null) {
			t = LANGS.get("en_us").get(key);
		}
		if (t == null) {
			return key;
		}
		try {
			return args.length == 0 ? t : String.format(Locale.ROOT, t, args);
		} catch (RuntimeException e) {
			return t;
		}
	}

	/** English text, for sources without a player (console, command blocks). */
	public static String en(String key) {
		Map<String, String> m = LANGS.get("en_us");
		return m != null && m.containsKey(key) ? m.get(key) : key;
	}

	public static MutableComponent c(ServerPlayer p, String key, Object... args) {
		return Component.literal(get(p, key, args));
	}
}
