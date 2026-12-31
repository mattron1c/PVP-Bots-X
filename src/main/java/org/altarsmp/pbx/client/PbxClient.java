package org.altarsmp.pbx.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.altarsmp.pbx.PbxMod;
import org.altarsmp.pbx.net.PbxNet;

/** Client side: key binds, custom screens, the bot HUD card and snapshot sync. */
public final class PbxClient implements ClientModInitializer {

    private static final KeyMapping.Category CATEGORY = KeyMapping.Category.register(Identifier.fromNamespaceAndPath(PbxMod.ID, "main"));
    public static final KeyMapping MENU = new KeyMapping("key.pbx.menu", InputConstants.KEY_B, CATEGORY);
    public static final KeyMapping TALK = new KeyMapping("key.pbx.talk", InputConstants.KEY_V, CATEGORY);
    public static final KeyMapping HUD = new KeyMapping("key.pbx.hud", InputConstants.KEY_H, CATEGORY);

    public static boolean hudEnabled = true;
    private static int ticks;
    private static int refreshIn = -1;
    private static long lastRequest;

    @Override
    public void onInitializeClient() {
        KeyMappingHelper.registerKeyMapping(MENU);
        KeyMappingHelper.registerKeyMapping(TALK);
        KeyMappingHelper.registerKeyMapping(HUD);

        ClientPlayNetworking.registerGlobalReceiver(PbxNet.Snapshot.TYPE, (payload, ctx) -> ClientState.accept(payload.json()));
        ClientPlayNetworking.registerGlobalReceiver(PbxNet.Open.TYPE, (payload, ctx) -> open(payload.screen(), payload.botId()));

        if (Boolean.getBoolean("pbx.smoke")) {
            try {
                Class.forName("org.altarsmp.pbx.dev.Smoke").getMethod("register").invoke(null);
            } catch (ReflectiveOperationException e) {
                PbxMod.LOG.warn("PBX: no smoke test in this build");
            }
        }
        ClientTickEvents.END_CLIENT_TICK.register(PbxClient::tick);
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath(PbxMod.ID, "bot_card"), BotHud::render);
    }

    /** Opens the menu on a page by name (BOTS, SPAWN, TEAMS ...). */
    public static void openPage(String page) {
        PbxScreen.Page p = PbxScreen.Page.valueOf(page);
        Minecraft.getInstance().gui.setScreen(switch (p) {
            case TEAMS, MISSIONS, SUB_TEAMS, RELATIONS -> TeamScreen.at(p);
            default -> ControlCenterScreen.at(p);
        });
    }

    public static void open(String screen, String botId) {
        Minecraft mc = Minecraft.getInstance();
        if ("dialogue".equals(screen) && botId != null && !botId.isEmpty()) mc.gui.setScreen(new BotDialogueScreen(botId));
        else if ("team".equals(screen)) mc.gui.setScreen(new TeamScreen());
        else mc.gui.setScreen(new ControlCenterScreen(botId));
    }

    private static boolean serverHasMod() {
        try {
            return ClientPlayNetworking.canSend(PbxNet.Request.TYPE);
        } catch (Throwable t) {
            return false;
        }
    }

    public static void request() {
        if (Minecraft.getInstance().getConnection() == null || !serverHasMod()) return;
        lastRequest = System.currentTimeMillis();
        ClientPlayNetworking.send(new PbxNet.Request("snapshot"));
    }

    /** Sends "/<command>" to the server and refreshes the snapshot shortly after. */
    public static void command(String command) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.getConnection() == null) return;
        mc.getConnection().sendCommand(command);
        refreshIn = 4;
    }

    private static void tick(Minecraft mc) {
        ticks++;
        if (mc.player == null) return;
        while (MENU.consumeClick()) {
            if (serverHasMod()) {
                request();
                mc.gui.setScreen(new ControlCenterScreen(null));
            } else {
                // Vanilla-dialog fallback works on servers without the mod's networking (still needs /pbx).
                mc.getConnection().sendCommand("pbx menu");
            }
        }
        while (TALK.consumeClick()) {
            Player bot = BotHud.focused(mc, 24);
            if (bot != null) command("pbx dialog " + bot.getGameProfile().name());
            else mc.player.sendOverlayMessage(Component.literal("Look at a bot to talk to it."));
        }
        while (HUD.consumeClick()) {
            hudEnabled = !hudEnabled;
            mc.player.sendOverlayMessage(Component.literal("Bot HUD card " + (hudEnabled ? "on" : "off")));
        }
        if (refreshIn > 0 && --refreshIn == 0) request();
        long now = System.currentTimeMillis();
        if (mc.gui.screen() instanceof PbxScreen && now - lastRequest > 1000) request();
        else if (hudEnabled && mc.gui.screen() == null && ticks % 10 == 0 && now - lastRequest > 2000 && BotHud.focused(mc, 32) != null) request();
    }

    static Vec3 look(Minecraft mc) {
        return mc.player.getViewVector(1f);
    }
}
