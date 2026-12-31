package org.altarsmp.pbx.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;

import java.util.function.Consumer;

/** A one-line text box in the theme's own font. */
final class Field {
    private String value = "";
    private int cursor, anchor, first;
    private final int max;
    final String hint;
    private boolean focused;
    private long touched;
    Consumer<String> changed;
    Runnable enter;

    Field(int max, String hint) {
        this.max = max;
        this.hint = hint;
    }

    String getValue() {
        return value;
    }

    void setValue(String s) {
        value = s.length() > max ? s.substring(0, max) : s;
        cursor = anchor = value.length();
        first = 0;
    }

    boolean isFocused() {
        return focused;
    }

    void setFocused(boolean on) {
        focused = on;
        touched = System.currentTimeMillis();
        if (on) {
            anchor = 0;
            cursor = value.length();
        } else anchor = cursor;
    }

    private void insert(String s) {
        int a = Math.min(cursor, anchor), b = Math.max(cursor, anchor);
        StringBuilder clean = new StringBuilder();
        for (char c : s.toCharArray()) if (c >= 32 && c != 127 && c != 167) clean.append(c);
        int room = max - (value.length() - (b - a));
        if (clean.length() > room) clean.setLength(Math.max(0, room));
        value = value.substring(0, a) + clean + value.substring(b);
        cursor = anchor = a + clean.length();
        if (changed != null) changed.accept(value);
    }

    private int word(int dir) {
        int i = cursor;
        if (dir < 0) {
            while (i > 0 && value.charAt(i - 1) == ' ') i--;
            while (i > 0 && value.charAt(i - 1) != ' ') i--;
        } else {
            while (i < value.length() && value.charAt(i) != ' ') i++;
            while (i < value.length() && value.charAt(i) == ' ') i++;
        }
        return i;
    }

    private void move(int to, boolean select) {
        cursor = Math.max(0, Math.min(value.length(), to));
        if (!select) anchor = cursor;
    }

    boolean key(KeyEvent e) {
        touched = System.currentTimeMillis();
        Minecraft mc = Minecraft.getInstance();
        if (e.isSelectAll()) {
            anchor = 0;
            cursor = value.length();
            return true;
        }
        if (e.isCopy() || e.isCut()) {
            String sel = value.substring(Math.min(cursor, anchor), Math.max(cursor, anchor));
            if (!sel.isEmpty()) mc.keyboardHandler.setClipboard(sel);
            if (e.isCut()) insert("");
            return true;
        }
        if (e.isPaste()) {
            insert(mc.keyboardHandler.getClipboard());
            return true;
        }
        boolean ctrl = e.hasControlDown(), shift = e.hasShiftDown();
        switch (e.key()) {
            case 259 -> {
                if (cursor == anchor) anchor = ctrl ? word(-1) : Math.max(0, cursor - 1);
                insert("");
            }
            case 261 -> {
                if (cursor == anchor) anchor = ctrl ? word(1) : Math.min(value.length(), cursor + 1);
                insert("");
            }
            case 263 -> move(ctrl ? word(-1) : cursor - 1, shift);
            case 262 -> move(ctrl ? word(1) : cursor + 1, shift);
            case 268 -> move(0, shift);
            case 269 -> move(value.length(), shift);
            case 257, 335 -> {
                if (enter == null) return false;
                enter.run();
            }
            default -> {
                // Swallow plain keys so typing a "b" doesn't close the menu.
                return !ctrl && e.key() >= 32 && e.key() < 256;
            }
        }
        return true;
    }

    boolean type(CharacterEvent e) {
        if (!e.isAllowedChatCharacter()) return false;
        touched = System.currentTimeMillis();
        insert(e.codepointAsString());
        return true;
    }

    void clickAt(int dx) {
        int i = first;
        while (i < value.length() && Ui.width(Ui.raw(value.substring(first, i + 1))) - 2 < dx) i++;
        cursor = anchor = i;
        touched = System.currentTimeMillis();
    }

    void draw(GuiGraphicsExtractor g, int x, int y, int w, int h) {
        int ty = y + (h - 8) / 2 + 1;
        if (value.isEmpty() && !focused) {
            Ui.text(g, Ui.fitted(hint, w), x, ty, Ui.alpha(Ui.MUTED, 0.75f));
            return;
        }
        if (first > cursor) first = cursor;
        while (first < cursor && Ui.width(Ui.raw(value.substring(first, cursor))) > w - 2) first++;
        String shown = value.substring(first);
        while (!shown.isEmpty() && Ui.width(Ui.raw(shown)) > w) shown = shown.substring(0, shown.length() - 1);
        if (focused && cursor != anchor) {
            int a = Math.max(first, Math.min(cursor, anchor)), b = Math.min(first + shown.length(), Math.max(cursor, anchor));
            if (b > a) Ui.fill(g, x + Ui.width(Ui.raw(value.substring(first, a))), ty - 2, Ui.width(Ui.raw(value.substring(a, b))) + 1, 11, Ui.alpha(Ui.ACCENT, 0.45f));
        }
        Ui.text(g, Ui.raw(shown), x, ty, Ui.TEXT);
        if (focused && (System.currentTimeMillis() - touched) % 1000 < 550) {
            int cx = x + Ui.width(Ui.raw(value.substring(first, Math.min(cursor, first + shown.length()))));
            Ui.fill(g, cx, ty - 1, 1, 10, Ui.ACCENT);
        }
    }
}
