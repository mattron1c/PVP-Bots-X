package org.altarsmp.pbx.cmd;

import net.minecraft.commands.CommandSourceStack;

/** The menu's way into the same kit import the command uses. */
public final class KitImport {
    private KitImport() {
    }

    /** @return an error, or null when the kit was saved */
    public static String run(CommandSourceStack src, String name, String code) {
        return PracticeCommands.importKit(src, name, code);
    }
}
