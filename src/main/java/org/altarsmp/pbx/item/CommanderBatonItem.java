package org.altarsmp.pbx.item;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import org.altarsmp.pbx.PbxMod;
import org.altarsmp.pbx.bot.Bot;
import org.altarsmp.pbx.bot.BotManager;
import org.altarsmp.pbx.bot.Order;
import org.altarsmp.pbx.cmd.PbxCommands;
import org.altarsmp.pbx.menu.Dialogs;
import org.altarsmp.pbx.net.PbxNet;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Field command for squads.
 * <ul>
 *   <li>Right-click a bot: talk to it (dialogue menu).</li>
 *   <li>Sneak + right-click a bot: add/remove it from your selection.</li>
 *   <li>Right-click a block: selected bots march there.</li>
 *   <li>Right-click the air at a creature: selected bots attack it.
 *       At nothing: selected bots follow you. Sneak: clear the selection.</li>
 * </ul>
 */
public final class CommanderBatonItem extends net.minecraft.world.item.Item {

    private static final Map<UUID, Set<UUID>> SELECTION = new HashMap<>();

    public CommanderBatonItem(Properties properties) {
        super(properties);
    }

    public static Set<UUID> selection(Player p) {
        return SELECTION.computeIfAbsent(p.getUUID(), k -> new LinkedHashSet<>());
    }

    private static boolean allowed(Player p) {
        return p instanceof ServerPlayer sp && PbxNet.allowed(sp);
    }

    private void pulse(Player player, ItemStack stack) {
        if (player.level() instanceof ServerLevel sl) {
            sl.playSound(null, player.blockPosition(), net.minecraft.sounds.SoundEvents.NOTE_BLOCK_BELL.value(),
                    net.minecraft.sounds.SoundSource.PLAYERS, 0.4f, 1.6f);
        }
    }

    @Override
    public InteractionResult interactLivingEntity(ItemStack stack, Player player, LivingEntity target, InteractionHand hand) {
        Bot bot = BotManager.of(target);
        if (bot == null || player.level().isClientSide()) return bot == null ? InteractionResult.PASS : InteractionResult.SUCCESS;
        if (!allowed(player)) return InteractionResult.FAIL;
        ServerPlayer sp = (ServerPlayer) player;
        if (player.isShiftKeyDown()) {
            Set<UUID> sel = selection(player);
            boolean added = sel.add(bot.id);
            if (!added) sel.remove(bot.id);
            sp.sendOverlayMessage(Component.literal((added ? "Selected " : "Deselected ") + bot.name + " (" + sel.size() + " selected)")
                    .withStyle(added ? ChatFormatting.GREEN : ChatFormatting.GRAY));
        } else if (PbxNet.hasMod(sp)) {
            PbxNet.open(sp, "dialogue", bot.id.toString());
        } else {
            Dialogs.botDialogue(sp, bot);
        }
        pulse(player, stack);
        return InteractionResult.SUCCESS;
    }

    @Override
    public InteractionResult useOn(UseOnContext ctx) {
        Player player = ctx.getPlayer();
        if (player == null || ctx.getLevel().isClientSide()) return InteractionResult.SUCCESS;
        if (!allowed(player)) return InteractionResult.FAIL;
        Set<UUID> sel = selection(player);
        if (sel.isEmpty()) {
            player.sendOverlayMessage(Component.literal("Sneak-right-click bots to select them first.").withStyle(ChatFormatting.GRAY));
            return InteractionResult.SUCCESS;
        }
        Vec3 at = Vec3.atBottomCenterOf(ctx.getClickedPos().above());
        int n = 0;
        for (UUID id : sel) {
            Bot b = PbxMod.bots().get(id);
            if (b == null) continue;
            b.order.type = player.isShiftKeyDown() ? Order.Type.HOLD : Order.Type.MARCH;
            b.order.x = at.x;
            b.order.y = at.y;
            b.order.z = at.z;
            n++;
        }
        player.sendOverlayMessage(Component.literal(n + " bot(s) " + (player.isShiftKeyDown() ? "holding" : "marching to") + " "
                + ctx.getClickedPos().above().toShortString()).withStyle(ChatFormatting.YELLOW));
        pulse(player, ctx.getItemInHand());
        return InteractionResult.SUCCESS;
    }

    @Override
    public InteractionResult use(Level level, Player player, InteractionHand hand) {
        if (level.isClientSide()) return InteractionResult.SUCCESS;
        if (!allowed(player)) return InteractionResult.FAIL;
        ItemStack stack = player.getItemInHand(hand);
        Set<UUID> sel = selection(player);
        if (player.isShiftKeyDown()) {
            if (sel.isEmpty()) {
                PbxCommands.menu(((ServerPlayer) player).createCommandSourceStack());
            } else {
                sel.clear();
                player.sendOverlayMessage(Component.literal("Selection cleared.").withStyle(ChatFormatting.GRAY));
            }
            return InteractionResult.SUCCESS;
        }
        if (sel.isEmpty()) {
            PbxCommands.menu(((ServerPlayer) player).createCommandSourceStack());
            return InteractionResult.SUCCESS;
        }
        LivingEntity aimed = raycast(player, 64);
        int n = 0;
        for (UUID id : sel) {
            Bot b = PbxMod.bots().get(id);
            if (b == null) continue;
            if (aimed != null && BotManager.of(aimed) != b) {
                b.order.type = Order.Type.ATTACK;
                b.order.subject = aimed.getUUID();
                b.brain().hunt(aimed.getUUID(), 20 * 120);
            } else {
                b.order.type = Order.Type.FOLLOW;
                b.order.subject = player.getUUID();
            }
            n++;
        }
        player.sendOverlayMessage(Component.literal(n + " bot(s) " + (aimed != null ? "attacking " + aimed.getName().getString() : "following you"))
                .withStyle(aimed != null ? ChatFormatting.RED : ChatFormatting.AQUA));
        pulse(player, stack);
        return InteractionResult.SUCCESS;
    }

    private static LivingEntity raycast(Player player, double range) {
        Vec3 eye = player.getEyePosition();
        Vec3 look = player.getViewVector(1f);
        Vec3 end = eye.add(look.scale(range));
        AABB box = player.getBoundingBox().expandTowards(look.scale(range)).inflate(1);
        EntityHitResult hit = net.minecraft.world.entity.projectile.ProjectileUtil.getEntityHitResult(player.level(), player, eye, end, box,
                e -> e instanceof LivingEntity && e.isAlive() && e != player, 0.3f);
        Entity e = hit == null ? null : hit.getEntity();
        return e instanceof LivingEntity le ? le : null;
    }
}
