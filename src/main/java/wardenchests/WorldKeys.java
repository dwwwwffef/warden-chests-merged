package wardenchests;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** One spelling for "server|namespace:dimension#anarchy" and for "x,y,z", old saves included. */
final class WorldKeys {
    private static final Pattern ANARCHY = Pattern.compile("#(\\d+|\\?)$");

    private WorldKeys() {
    }

    static String server(String address) {
        String server = address.trim().toLowerCase(Locale.ROOT);
        if (server.endsWith(":25565")) {
            server = server.substring(0, server.length() - 6);
        }
        return server.endsWith(".") ? server.substring(0, server.length() - 1) : server;
    }

    static String canonical(String key) {
        if (key == null || key.isBlank()) {
            return "";
        }
        String rest = key.trim();
        String anarchy = "";
        Matcher m = ANARCHY.matcher(rest);
        if (m.find()) {
            anarchy = m.group();
            rest = rest.substring(0, m.start());
        }
        int bar = rest.indexOf('|');
        String server = bar < 0 ? rest : rest.substring(0, bar);
        // A key saved without a dimension is taken to be the overworld, where the city is.
        String dimension = bar < 0 ? "" : rest.substring(bar + 1).trim().toLowerCase(Locale.ROOT);
        if (dimension.isEmpty()) {
            dimension = "minecraft:overworld";
        } else if (!dimension.contains(":")) {
            dimension = "minecraft:" + dimension;
        }
        return server(server) + "|" + dimension + anarchy;
    }

    /** "x,y,z" for any of the old spellings, or null when it cannot be read. */
    static String spot(String text) {
        if (text == null) {
            return null;
        }
        String[] parts = text.substring(text.lastIndexOf('@') + 1).trim().split("[,;\\s]+");
        if (parts.length != 3) {
            return null;
        }
        try {
            return ChestConfig.spot((int) Math.floor(Double.parseDouble(parts[0])),
                    (int) Math.floor(Double.parseDouble(parts[1])), (int) Math.floor(Double.parseDouble(parts[2])));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** "world@x,y,z" in the current spelling; anything unreadable is returned unchanged. */
    static String scoped(String entry) {
        String spot = spot(entry);
        if (spot == null) {
            return entry;
        }
        int at = entry.lastIndexOf('@');
        return at < 0 ? spot : canonical(entry.substring(0, at)) + "@" + spot;
    }
}
