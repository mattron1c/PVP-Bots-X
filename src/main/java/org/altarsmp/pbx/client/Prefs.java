package org.altarsmp.pbx.client;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;
import org.altarsmp.pbx.PbxMod;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** How this client likes its menu (config/pbx/client.json). Nothing in here touches the server. */
public final class Prefs {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public String theme = "glass";
    /** Which version of the menu wrote this file; 0 = before the glass look. */
    public int made;
    /** How dark the glass is, in percent. */
    public int glass = 62;
    /** "" = the theme's own font. */
    public String font = "";
    /** 0 = the theme's own accent. */
    public int accent = 0;
    /** -1 = the theme's own corners. */
    public int radius = -1;
    /** "auto" (the theme decides), "wide" or "icons". */
    public String sidebar = "auto";
    /** -1 smaller, 0 automatic, 1 bigger. */
    public int size = 0;
    /** 0 none, 1 normal, 2 quick. */
    public int motion = 1;
    public boolean blur = true;
    public boolean backdrop = true;
    public boolean uiSounds = true;
    public int soundVolume = 60;
    public boolean music = true;
    public int musicVolume = 35;
    /** "theme" follows the theme. */
    public String track = "theme";
    /** Bots further away than this are drawn without armour, items and outer skin layer (0 = always in full). */
    public int simpleBots = 64;
    /** Bots further away than this are not drawn (0 = drawn as far as the game does). */
    public int hideBots = 0;
    public boolean badges = true;
    public boolean hud = true;
    public boolean practiceHud = true;
    /** HUD card positions as a share of the free screen space. */
    public double hudX = 1, hudY = 0, practiceX = 0, practiceY = 0.35;
    public List<String> favourites = new ArrayList<>();
    // What the practice page was last set to.
    public String practiceKit = "default", practiceDifficulty = "normal";
    public int practiceRounds = 5;
    public boolean practiceArena = true, practiceAdaptive = true;

    private static Prefs current;

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("pbx").resolve("client.json");
    }

    public static Prefs get() {
        if (current == null) {
            try {
                if (Files.exists(file())) current = GSON.fromJson(Files.readString(file()), Prefs.class);
            } catch (Exception e) {
                PbxMod.LOG.warn("PBX: could not read client.json, using defaults", e);
            }
            boolean fresh = current == null;
            if (fresh) current = new Prefs();
            if (current.made < 14) {
                // "One" was the default before: whoever never chose a theme gets the new one.
                if ("one".equals(current.theme)) current.theme = "glass";
                current.made = 14;
                if (!fresh) current.save();
            }
            if (current.favourites == null) current.favourites = new ArrayList<>();
            current.apply();
        }
        return current;
    }

    public void save() {
        apply();
        try {
            Files.createDirectories(file().getParent());
            Files.writeString(file(), GSON.toJson(this));
        } catch (Exception e) {
            PbxMod.LOG.warn("PBX: could not save client.json", e);
        }
    }

    private void apply() {
        Badges.enabled = badges;
        FarBots.set(this);
        PbxClient.hudEnabled = hud;
        Ui.use(Theme.byId(theme), this);
    }

    public void favourite(String key) {
        if (!favourites.remove(key)) favourites.add(key);
        save();
    }
}
