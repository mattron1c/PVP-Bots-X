package org.altarsmp.pbx.item;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.phys.Vec3;
import org.altarsmp.pbx.PbxMod;
import org.altarsmp.pbx.bot.Bot;
import org.altarsmp.pbx.bot.BotManager;
import org.altarsmp.pbx.net.PbxNet;

/** Right-click a block to summon a random bot (random real skin, random kit) owned by you. */
public final class BotSummonerItem extends net.minecraft.world.item.Item {

    public BotSummonerItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult useOn(UseOnContext ctx) {
        if (ctx.getLevel().isClientSide() || !(ctx.getPlayer() instanceof ServerPlayer sp)) return InteractionResult.SUCCESS;
        if (!PbxNet.allowed(sp)) return InteractionResult.FAIL;
        BotManager.SpawnRequest r = new BotManager.SpawnRequest();
        r.name = "random";
        r.level = (ServerLevel) ctx.getLevel();
        r.pos = Vec3.atBottomCenterOf(ctx.getClickedPos().above());
        r.yaw = sp.getYRot() + 180f;
        r.kit = "random";
        r.owner = sp.getUUID();
        try {
            Bot b = PbxMod.bots().spawn(r);
            sp.sendOverlayMessage(Component.literal("Summoned " + b.name + " (" + b.kit + ")").withStyle(ChatFormatting.LIGHT_PURPLE));
            sp.getCooldowns().addCooldown(ctx.getItemInHand(), 5);
            if (!sp.isCreative()) ctx.getItemInHand().shrink(1);
        } catch (Exception e) {
            sp.sendOverlayMessage(Component.literal(e.getMessage()).withStyle(ChatFormatting.RED));
        }
        return InteractionResult.SUCCESS;
    }
}
