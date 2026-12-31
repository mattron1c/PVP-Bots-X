package org.altarsmp.pbx.menu;

import net.minecraft.ChatFormatting;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.ClientboundShowDialogPacket;
import net.minecraft.server.dialog.ActionButton;
import net.minecraft.server.dialog.CommonButtonData;
import net.minecraft.server.dialog.CommonDialogData;
import net.minecraft.server.dialog.DialogAction;
import net.minecraft.server.dialog.MultiActionDialog;
import net.minecraft.server.dialog.action.StaticAction;
import net.minecraft.server.dialog.body.DialogBody;
import net.minecraft.server.dialog.body.PlainMessage;
import net.minecraft.server.level.ServerPlayer;
import org.altarsmp.pbx.PbxMod;
import org.altarsmp.pbx.bot.Bot;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Vanilla dialog screens (1.21.6+). Players without the mod installed still get
 * a real menu: the server builds it and every button runs a /pbx command.
 * Players with the mod get the textured screens instead.
 */
public final class Dialogs {
    private Dialogs() {
    }

    private static ActionButton button(String label, String tooltip, String command) {
        return new ActionButton(new CommonButtonData(Component.literal(label),
                tooltip == null ? Optional.empty() : Optional.of(Component.literal(tooltip)), 150),
                Optional.of(new StaticAction(new ClickEvent.RunCommand(command))));
    }

    private static void show(ServerPlayer player, String title, List<DialogBody> body, List<ActionButton> buttons, int columns) {
        CommonDialogData common = new CommonDialogData(Component.literal(title).withStyle(ChatFormatting.GOLD),
                Optional.empty(), true, false, DialogAction.CLOSE, body, List.of());
        MultiActionDialog dialog = new MultiActionDialog(common, buttons,
                Optional.of(new ActionButton(new CommonButtonData(Component.literal("Close"), 150), Optional.empty())), columns);
        player.connection.send(new ClientboundShowDialogPacket(Holder.direct(dialog)));
    }

    private static PlainMessage text(String s) {
        return new PlainMessage(Component.literal(s), 300);
    }

    public static void controlPanel(ServerPlayer player) {
        List<DialogBody> body = new ArrayList<>();
        body.add(text(PbxMod.bots().count() + " bot(s) online - " + PbxMod.skins().poolSize() + " random skins ready."));
        List<ActionButton> b = new ArrayList<>();
        b.add(button("Spawn Random Bot", "A bot with a random real player's skin", "/pbx spawn random"));
        b.add(button("Spawn Mace Bot", null, "/pbx spawn random mace"));
        b.add(button("Spawn Elytra Mace Bot", null, "/pbx spawn random elytra-mace"));
        b.add(button("Spawn Crystal Bot", null, "/pbx spawn random crystal"));
        b.add(button("Spawn Sword Bot", null, "/pbx spawn random sword"));
        b.add(button("Spawn Spear Bot", null, "/pbx spawn random spear"));
        b.add(button("Spawn 5 Random", null, "/pbx mass 5 random"));
        b.add(button("Duel Nearest Bot", null, "/pbx duel near"));
        b.add(button("All: Follow Me", null, "/pbx order all follow"));
        b.add(button("All: Hold Here", null, "/pbx order all hold"));
        b.add(button("All: Stop", null, "/pbx order all none"));
        b.add(button("Despawn All", "Removes every bot", "/pbx clear"));
        int shown = 0;
        for (Bot bot : PbxMod.bots().all()) {
            if (shown++ >= 18) break;
            String hp = bot.alive() ? String.format(" %.0f❤", bot.entity().getHealth()) : " (dead)";
            b.add(button(bot.name + hp, bot.kit + " / " + bot.difficulty.label + " / " + bot.mode.label,
                    "/pbx dialog " + bot.name));
        }
        show(player, "PVPBOTSX Control", body, b, 3);
    }

    /** Team menu for players without the mod: missions and teams as buttons. */
    public static void teamPanel(ServerPlayer player) {
        List<DialogBody> body = new ArrayList<>();
        var ms = org.altarsmp.pbx.ai.mission.Missions.missions();
        body.add(text(org.altarsmp.pbx.ai.mission.Missions.areas().size() + " area(s), " + ms.size() + " mission(s). "
                + "Make areas with /pbx mission area pos1, pos2, create <name>; assign with /pbx mission assign <area> <team> <type> [travel]."));
        for (var m : ms) {
            body.add(text(m.area + ": team " + m.team + " - " + m.type.label + ", " + m.travel.label + " - "
                    + (m.active ? m.status : "inactive")));
        }
        List<ActionButton> b = new ArrayList<>();
        for (var m : ms) {
            if (b.size() >= 24) break;
            b.add(m.active ? button("Stop " + m.area, m.type.label + " for " + m.team, "/pbx mission stop " + m.area)
                    : button("Start " + m.area, m.type.label + " for " + m.team, "/pbx mission start " + m.area));
        }
        b.add(button("List missions", null, "/pbx mission list"));
        b.add(button("List areas", null, "/pbx mission area list"));
        b.add(button("List sub-teams", null, "/pbx subteam list"));
        b.add(button("Squads", null, "/pbx squads"));
        show(player, "PVPBOTSX Teams", body, b, 3);
    }

    /** The bot's own dialogue, opened by right-clicking it. */
    public static void botDialogue(ServerPlayer player, Bot bot) {
        List<DialogBody> body = new ArrayList<>();
        String line = switch (bot.brain().state()) {
            case FIGHT, MOB -> "Busy right now. Make it quick.";
            case FOLLOW -> "Right behind you.";
            case IDLE -> "What are your orders?";
            default -> "Yes?";
        };
        body.add(text("\"" + line + "\""));
        body.add(text(bot.kit + " kit  |  " + bot.difficulty.label + "  |  " + bot.mode.label
                + "  |  K/D " + bot.stats.kills + "/" + bot.stats.deaths));
        String n = bot.name;
        List<ActionButton> b = new ArrayList<>();
        b.add(button("Follow me", null, "/pbx order " + n + " follow"));
        b.add(button("Hold here", null, "/pbx order " + n + " hold"));
        b.add(button("Stand down", null, "/pbx order " + n + " none"));
        b.add(button("Fight me", "Starts a duel", "/pbx duel " + n));
        b.add(button("Guard this spot", null, "/pbx guard " + n));
        b.add(button("New random skin", null, "/pbx skin " + n + " random"));
        b.add(button("Mode: Hostile", null, "/pbx mode " + n + " hostile"));
        b.add(button("Mode: Neutral", null, "/pbx mode " + n + " neutral"));
        b.add(button("Mode: Peaceful", null, "/pbx mode " + n + " peaceful"));
        b.add(button("Kit: Mace", null, "/pbx kit apply " + n + " mace"));
        b.add(button("Kit: Crystal", null, "/pbx kit apply " + n + " crystal"));
        b.add(button("Kit: Sword", null, "/pbx kit apply " + n + " sword"));
        b.add(button("Difficulty: Elite", null, "/pbx difficulty " + n + " elite"));
        b.add(button("Difficulty: Normal", null, "/pbx difficulty " + n + " normal"));
        b.add(button("Dismiss", "Despawns this bot", "/pbx despawn " + n));
        show(player, bot.name, body, b, 3);
    }
}
