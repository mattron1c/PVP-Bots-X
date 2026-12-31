package org.altarsmp.pbx.client;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import org.altarsmp.pbx.PbxMod;
import org.altarsmp.pbx.bot.ClientBrand;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Who shows which client logo. The server sends the list; the logos are glyphs of the pbx:badges font. */
public final class Badges {
    private Badges() {
    }

    private static Map<UUID, ClientBrand> brands = new HashMap<>();
    private static final Map<ClientBrand, Component> GLYPHS = new EnumMap<>(ClientBrand.class);
    /** Same tag in, same tag out: names are asked for every frame. */
    private static final Map<UUID, Component[]> CACHE = new HashMap<>();
    public static boolean enabled = true;

    static {
        Style font = Style.EMPTY.withFont(new FontDescription.Resource(Identifier.fromNamespaceAndPath(PbxMod.ID, "badges"))).withColor(0xFFFFFF);
        String[] code = {"", "\ue001", "\ue002", "\ue003", "\ue004", "\ue005"};
        for (ClientBrand b : ClientBrand.values()) {
            if (b != ClientBrand.NONE) GLYPHS.put(b, Component.literal(code[b.ordinal()] + "\ue000").withStyle(font));
        }
    }

    public static boolean none() {
        return !enabled || brands.isEmpty();
    }

    public static ClientBrand of(UUID id) {
        return brands.getOrDefault(id, ClientBrand.NONE);
    }

    public static Component decorate(UUID id, Component name) {
        ClientBrand b = brands.get(id);
        if (b == null || b == ClientBrand.NONE || name == null) return null;
        Component[] c = CACHE.get(id);
        if (c != null && c[0].equals(name)) return c[1];
        Component out = Component.empty().append(GLYPHS.get(b)).append(name);
        CACHE.put(id, new Component[]{name, out});
        return out;
    }

    static void accept(String json) {
        Map<UUID, ClientBrand> m = new HashMap<>();
        JsonObject o = JsonParser.parseString(json).getAsJsonObject();
        for (Map.Entry<String, JsonElement> e : o.entrySet()) {
            ClientBrand b = ClientBrand.parse(e.getValue().getAsString());
            if (b != null && b != ClientBrand.NONE) m.put(UUID.fromString(e.getKey()), b);
        }
        brands = m;
        CACHE.clear();
    }

    static void clear() {
        brands = new HashMap<>();
        CACHE.clear();
    }
}
