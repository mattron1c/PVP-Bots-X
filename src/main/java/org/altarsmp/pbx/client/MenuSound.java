package org.altarsmp.pbx.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import org.altarsmp.pbx.PbxMod;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Clicks, ticks and the menu's own music. The music fades in when the menu opens and out when it closes. */
final class MenuSound {
    private MenuSound() {
    }

    record Track(String id, String label, String hint) {
    }

    static final List<Track> TRACKS = List.of(
            new Track("night", "Night Shift", "Slow and warm, soft keys and a lazy beat"),
            new Track("neon", "Neon Grid", "Synth arpeggios for late evenings"),
            new Track("daybreak", "Daybreak", "Calm bells and wide chords"),
            new Track("arena", "Arena", "Drums and bass before a fight"));

    private static final Map<String, SoundEvent> EVENTS = new HashMap<>();

    private static SoundEvent event(String name) {
        return EVENTS.computeIfAbsent(name, n -> SoundEvent.createVariableRangeEvent(Identifier.fromNamespaceAndPath(PbxMod.ID, n)));
    }

    static void play(String name, float pitch) {
        Prefs p = Prefs.get();
        if (!p.uiSounds || p.soundVolume <= 0) return;
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(event("ui." + name), pitch, p.soundVolume / 100f));
    }

    private static final class Song extends AbstractTickableSoundInstance {
        final String id;
        boolean wanted = true;

        Song(String id) {
            super(event("music." + id), SoundSource.UI, SoundInstance.createUnseededRandom());
            this.id = id;
            looping = true;
            delay = 0;
            relative = true;
            attenuation = SoundInstance.Attenuation.NONE;
            volume = 0.001f;
        }

        @Override
        public boolean canStartSilent() {
            return true;
        }

        @Override
        public void tick() {
            float full = Prefs.get().musicVolume / 100f;
            volume = wanted ? Math.min(full, volume + Math.max(0.004f, full / 30f)) : volume - Math.max(0.006f, full / 14f);
            if (volume <= 0) stop();
        }
    }

    private static Song song;
    private static int lastTick;

    static String current() {
        Prefs p = Prefs.get();
        return p.track.equals("theme") ? Ui.theme.track : p.track;
    }

    /** Called every client tick with whether one of our screens is open. */
    static void tick(Minecraft mc, boolean menuOpen) {
        Prefs p = Prefs.get();
        boolean want = menuOpen && p.music && p.musicVolume > 0;
        String id = current();
        if (song != null && (song.isStopped() || (!mc.getSoundManager().isActive(song) && mc.player != null && ++lastTick > 40))) {
            song = null;
            lastTick = 0;
        }
        if (song != null) {
            song.wanted = want && song.id.equals(id);
            if (!song.wanted || mc.getSoundManager().isActive(song)) lastTick = 0;
        } else if (want) {
            mc.getMusicManager().stopPlaying();
            song = new Song(id);
            lastTick = 0;
            mc.getSoundManager().play(song);
        }
    }

    static void stopNow(Minecraft mc) {
        if (song != null) mc.getSoundManager().stop(song);
        song = null;
    }
}
