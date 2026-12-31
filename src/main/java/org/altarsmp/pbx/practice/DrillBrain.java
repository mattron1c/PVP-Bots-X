package org.altarsmp.pbx.practice;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import org.altarsmp.pbx.ai.Aim;
import org.altarsmp.pbx.ai.Body;
import org.altarsmp.pbx.ai.Nav;
import org.altarsmp.pbx.bot.Bot;
import org.altarsmp.pbx.bot.Difficulty;
import org.altarsmp.pbx.core.BotPlayer;

import java.util.concurrent.ThreadLocalRandom;

/** The simple brains of practice dummies: one behaviour each, nothing else getting in the way of the drill. */
public final class DrillBrain {
    private int side = 1, flip, pearl = 60, pause;
    private float lean;

    public void tick(Bot bot, Body body, Aim aim, Nav nav, Drill.Role role, ServerPlayer trainee) {
        BotPlayer p = body.p();
        body.stop();
        if (trainee == null || !trainee.isAlive() || trainee.level() != p.level()) {
            body.apply();
            return;
        }
        double dx = trainee.getX() - p.getX(), dz = trainee.getZ() - p.getZ(), d = Math.max(0.01, Math.hypot(dx, dz));
        dx /= d;
        dz /= d;
        ThreadLocalRandom r = ThreadLocalRandom.current();
        if (--flip <= 0) {
            flip = 8 + r.nextInt(28);
            if (r.nextInt(100) < 75) side = -side;
            lean = r.nextFloat() * 1.2f - 0.6f;
        }
        switch (role) {
            case WALKER -> {
                aim.at(body, trainee, Difficulty.HARD);
                // Straight at you, like someone who keeps getting hit but won't stop coming.
                if (d > 1.6) body.moveToward(dx, dz, 1f);
                body.sprint(d > 3.5);
            }
            case STRAFER -> {
                aim.at(body, trainee, Difficulty.HARD);
                double in = d > 4.2 ? 0.9 : d < 2.2 ? -0.7 : lean * 0.5;
                body.moveToward(-dz * side + dx * in, dx * side + dz * in, 1f);
                body.sprint(true);
                if (p.onGround() && r.nextInt(22) == 0) body.jump();
            }
            case BLOCKER -> {
                aim.at(body, trainee, Difficulty.HARD);
                body.offhand(s -> s.is(Items.SHIELD));
                if (d > 3) body.moveToward(dx, dz, 1f);
                else body.moveToward(-dz * side, dx * side, 0.6f);
                boolean down = p.getCooldowns().isOnCooldown(p.getOffhandItem());
                if (pause > 0) pause--;
                else if (!down && !body.using()) body.use(InteractionHand.OFF_HAND);
                // Peeks out now and then: a shield that never comes down teaches nothing.
                if (body.using() && d < 3 && r.nextInt(50) == 0) {
                    body.stopUsing();
                    body.equip(s -> s.is(net.minecraft.tags.ItemTags.SWORDS));
                    pause = 12;
                }
                if (pause == 6 && d < 3.2 && body.charge() > 0.85f) body.attack(trainee);
            }
            case RUNNER -> {
                nav.flee(body, trainee.position(), true);
                if (p.onGround() && d < 14 && r.nextInt(9) == 0) body.jump();
                if (--pearl <= 0 && d < 7 && body.has(Items.ENDER_PEARL)) {
                    double yaw = Math.toDegrees(Math.atan2(dx, -dz)) + (r.nextInt(70) - 35);
                    body.look((float) yaw, -28f);
                    if (body.equip(Items.ENDER_PEARL)) body.use(InteractionHand.MAIN_HAND);
                    pearl = 90 + r.nextInt(80);
                }
            }
            case STATUE -> aim.at(body, trainee, Difficulty.HARD);
        }
        body.apply();
    }

    static Vec3 toward(Vec3 from, Vec3 to) {
        return to.subtract(from).normalize();
    }
}
