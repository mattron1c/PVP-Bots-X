package org.altarsmp.pbx.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.architectury.event.events.client.ClientGuiEvent;
import dev.architectury.event.events.client.ClientTickEvent;
import dev.architectury.networking.NetworkManager;
import dev.architectury.registry.client.keymappings.KeyMappingRegistry;
import net.fabricmc.api.ClientModInitializer;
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
        KeyMappingRegistry.register(MENU);
        KeyMappingRegistry.register(TALK);
        KeyMappingRegistry.register(HUD);

        NetworkManager.registerReceiver(NetworkManager.Side.S2C, PbxNet.Snapshot.TYPE, PbxNet.castCodec(PbxNet.Snapshot.CODEC),
                (payload, ctx) -> ctx.queue(() -> ClientState.accept(payload.json())));
        NetworkManager.registerReceiver(NetworkManager.Side.S2C, PbxNet.Open.TYPE, PbxNet.castCodec(PbxNet.Open.CODEC),
                (payload, ctx) -> ctx.queue(() -> open(payload.screen(), payload.botId())));

        ClientTickEvent.CLIENT_POST.register(PbxClient::tick);
        ClientGuiEvent.RENDER_HUD.register(BotHud::render);
    }

    public static void open(String screen, String botId) {
        Minecraft mc = Minecraft.getInstance();
        if ("dialogue".equals(screen) && botId != null && !botId.isEmpty()) mc.setScreen(new BotDialogueScreen(botId));
        else if ("team".equals(screen)) mc.setScreen(new TeamScreen());
        else mc.setScreen(new ControlCenterScreen(botId));
    }

    private static boolean serverHasMod() {
        try {
            return NetworkManager.canServerReceive(PbxNet.Request.TYPE);
        } catch (Throwable t) {
            return false;
        }
    }

    public static void request() {
        if (Minecraft.getInstance().getConnection() == null || !serverHasMod()) return;
        lastRequest = System.currentTimeMillis();
        NetworkManager.sendToServer(new PbxNet.Request("snapshot"));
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
                mc.setScreen(new ControlCenterScreen(null));
            } else {
                // Vanilla-dialog fallback works on servers without the mod's networking (still needs /pbx).
                mc.getConnection().sendCommand("pbx menu");
            }
        }
        while (TALK.consumeClick()) {
            Player bot = BotHud.focused(mc, 24);
            if (bot != null) command("pbx dialog " + bot.getGameProfile().name());
            else mc.player.displayClientMessage(Component.literal("Look at a bot to talk to it."), true);
        }
        while (HUD.consumeClick()) {
            hudEnabled = !hudEnabled;
            mc.player.displayClientMessage(Component.literal("Bot HUD card " + (hudEnabled ? "on" : "off")), true);
        }
        if (refreshIn > 0 && --refreshIn == 0) request();
        long now = System.currentTimeMillis();
        if (mc.screen instanceof PbxScreen && now - lastRequest > 1000) request();
        else if (hudEnabled && mc.screen == null && ticks % 10 == 0 && now - lastRequest > 2000 && BotHud.focused(mc, 32) != null) request();
    }

    static Vec3 look(Minecraft mc) {
        return mc.player.getViewVector(1f);
    }
}
